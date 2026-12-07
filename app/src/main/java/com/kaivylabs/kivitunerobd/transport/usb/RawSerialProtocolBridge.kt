package com.kaivylabs.kivitunerobd.transport.usb

import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.RawKlineProtocols
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure-Kotlin protocol bridge wrapping a raw USB serial transport ([UsbSerialTransport] or test stub)
 * so non-ELM327 interfaces (GM ALDL 8192 baud for Opel Blazer and Direct USB K-Line KKL/L9637D)
 * speak cleanly through [com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session].
 */
class RawSerialProtocolBridge(
    private val rawTransport: ObdTransport,
    private val profile: VehicleProtocolProfile,
    private val customAdx: AdxProfile? = null,
    private val baudRate: Int = customAdx?.baudRate ?: profile.defaultBaud ?: 8192,
    private val responseTimeoutMs: Long = 1_200L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.USB_RAW_SERIAL
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 64,
        supportsMultiPidRequests = false,
        displayName = "USB Raw (${profile.id} @ ${baudRate}bps)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val cmdBuffer = StringBuilder()

    override suspend fun open() {
        rawTransport.open()
        if (rawTransport is UsbSerialTransport) {
            rawTransport.configureBaud(baudRate)
            if (profile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
                // ISO 14230-2 25ms low / 25ms high Fast-Init pulse followed by StartCommunication (0x81).
                rawTransport.setBreak(true)
                delay(25L)
                rawTransport.setBreak(false)
                delay(25L)
                runCatching {
                    val startPkt = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket()
                    exchangeBinary(startPkt, 600L)
                }
            }
        }
        isOpen = true
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isOpen) throw TransportClosedException("Raw USB bridge is closed.")
        for (b in bytes) {
            val ch = (b.toInt() and 0xFF).toChar()
            if (ch == '\r') {
                val cmd = cmdBuffer.toString().trim()
                cmdBuffer.clear()
                handleBridgeCommand(cmd)
            } else if (ch != '\n') {
                cmdBuffer.append(ch)
            }
        }
    }

    override suspend fun close() {
        isOpen = false
        runCatching { rawTransport.close() }
        _incomingBytes.close()
    }

    private suspend fun handleBridgeCommand(rawCmd: String) {
        if (rawCmd.isEmpty()) {
            emitAscii("STOPPED\r>")
            return
        }
        val upper = rawCmd.uppercase().replace(" ", "")
        when {
            upper.startsWith("AT") -> emitAscii(handleVirtualAt(upper) + "\r>")
            profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> handleAldlCommand(upper)
            else -> handleRawKlineCommand(upper)
        }
    }

    private fun handleVirtualAt(cmd: String): String = when {
        cmd == "ATZ" || cmd == "ATWS" -> "kiviTunerOBD USB Bridge (${baudRate}bps)"
        cmd == "ATI" -> "USB-RAW-${profile.id}-${baudRate}"
        cmd == "AT@1" -> "Direct FTDI/Serial Interface"
        cmd == "ATRV" -> "--"
        cmd == "ATDPN" -> if (profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER) "0" else "5"
        cmd == "ATDP" -> if (profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER) {
            "GM ALDL ${baudRate} baud (Direct USB)"
        } else {
            "ISO 14230 KWP2000 Direct (${baudRate} baud)"
        }
        cmd == "ATQQ" -> "?"
        cmd.startsWith("AT") -> "OK"
        else -> "?"
    }

    private suspend fun handleAldlCommand(upper: String) {
        when (upper) {
            "ALDL_POLL", "0100", "ALDL_DTC" -> {
                val req = customAdx?.requestBytes ?: GmAldlProtocol.buildMode1Request()
                val raw = exchangeBinary(req, responseTimeoutMs)
                val frame = GmAldlProtocol.stripEchoAndExtractFrame(raw, req)
                if (frame != null) {
                    val hex = frame.joinToString(" ") { hex2(it.toInt()) }
                    emitAscii("ALDL $hex\r>")
                } else {
                    emitAscii("NO DATA\r>")
                }
            }
            "ALDL_CLEAR", "04" -> {
                val req = GmAldlProtocol.buildClearDtcRequest()
                runCatching { exchangeBinary(req, 600L) }
                emitAscii("44\r>")
            }
            else -> emitAscii("NO DATA\r>")
        }
    }

    private suspend fun handleRawKlineCommand(upper: String) {
        val hexSource = when (upper) {
            "KLINE_POLL" -> "0100"
            "KLINE_DTC" -> "03"
            "KLINE_CLEAR" -> "04"
            else -> upper
        }
        val serviceBytes = parseHexBytes(hexSource)
        if (serviceBytes.isEmpty()) {
            emitAscii("?\r>")
            return
        }
        val frame = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, serviceBytes)
        val rawReply = exchangeBinary(frame, responseTimeoutMs)
        val replyNoEcho = if (rawReply.size >= frame.size && rawReply.copyOfRange(0, frame.size).contentEquals(frame)) {
            rawReply.copyOfRange(frame.size, rawReply.size)
        } else {
            rawReply
        }
        val payload = RawKlineProtocols.Kwp2000Direct.extractPayload(replyNoEcho)
        if (payload != null && payload.isNotEmpty()) {
            val hex = payload.joinToString(" ") { hex2(it.toInt()) }
            val cs = RawKlineProtocols.Kwp2000Direct.checksum(byteArrayOf(0x48, 0x6B, 0x10) + payload)
            emitAscii("48 6B 10 $hex ${hex2(cs)}\r>")
        } else {
            emitAscii("NO DATA\r>")
        }
    }

    private suspend fun exchangeBinary(tx: ByteArray, timeoutMs: Long): ByteArray {
        while (rawTransport.incomingBytes.tryReceive().isSuccess) {
            // Drain stale RX bytes before half-duplex exchange.
        }
        rawTransport.write(tx)
        val collected = ByteArrayOutputStream()
        withTimeoutOrNull(timeoutMs) {
            while (true) {
                val chunk = rawTransport.incomingBytes.receiveCatching().getOrNull() ?: break
                collected.write(chunk)
                val current = collected.toByteArray()
                if (profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER) {
                    if (GmAldlProtocol.stripEchoAndExtractFrame(current, tx) != null) break
                } else {
                    val hasEcho = current.size >= tx.size &&
                        current.copyOfRange(0, tx.size).contentEquals(tx)
                    val candidate = if (hasEcho) current.copyOfRange(tx.size, current.size) else current
                    if (RawKlineProtocols.Kwp2000Direct.extractPayload(candidate) != null) break
                }
            }
        }
        return collected.toByteArray()
    }

    private fun parseHexBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        if (clean.length < 2 || clean.length % 2 != 0 ||
            !clean.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }
        ) {
            return ByteArray(0)
        }
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    private fun emitAscii(text: String) {
        if (isOpen) {
            _incomingBytes.trySend(text.toByteArray(Charsets.US_ASCII))
        }
    }

    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')

    private companion object {
        val nextGeneration = AtomicLong(0L)
    }
}

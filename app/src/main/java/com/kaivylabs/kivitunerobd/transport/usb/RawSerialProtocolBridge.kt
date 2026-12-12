package com.kaivylabs.kivitunerobd.transport.usb

import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxDefinitionParser
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.RawKlineProtocols
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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

    private val _incomingBytes = Channel<ByteArray>(1)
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
        try {
            rawTransport.open()
            if (rawTransport is UsbSerialTransport) {
                rawTransport.configureBaud(baudRate)
                if (profile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
                    initializeKline(rawTransport)
                }
            }
            isOpen = true
        } catch (error: Exception) {
            withContext(NonCancellable) { runCatching { rawTransport.close() } }
            throw error
        }
    }

    private suspend fun initializeKline(usb: UsbSerialTransport) {
        var breakAsserted = false
        try {
            withContext(NonCancellable) { breakAsserted = usb.setBreak(true) }
            if (!breakAsserted) throw IOException("USB adapter cannot assert the K-Line fast-init break.")
            delay(25L)
        } finally {
            if (breakAsserted) {
                withContext(NonCancellable) {
                    if (!usb.setBreak(false)) throw IOException("USB adapter could not release the K-Line fast-init break.")
                }
            }
        }
        delay(25L)
        val request = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket()
        val response = exchangeBinary(request, 600L) { extractKlineReply(it, request, requestedService = 0x81) }
        if (response == null || response.payload.size < 3 || response.payload[0] != 0xC1.toByte()) {
            throw IOException("No valid KWP2000 StartCommunication response after fast init.")
        }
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
                val req = if (upper == "ALDL_DTC") GmAldlProtocol.buildMode1Request()
                    else customAdx?.requestBytes ?: GmAldlProtocol.buildMode1Request()
                if (!AdxDefinitionParser.isReadOnlyRequest(req)) {
                    emitAscii("?\r>")
                    return
                }
                val frame = exchangeBinary(req, responseTimeoutMs) { raw ->
                    GmAldlProtocol.stripEchoAndExtractFrame(raw, req) { candidate ->
                        candidate[0] == req[0] && candidate[2] == req[2] && candidate.size >= 5
                    }
                }
                val response = frame?.joinToString(" ") { hex2(it.toInt()) }
                emitAscii(if (response == null) "NO DATA\r>" else "ALDL $response\r>")
            }
            "ALDL_CLEAR", "04" -> {
                // The diagnostic service verifies the effect with another Mode 1 read.
                rawTransport.write(GmAldlProtocol.buildClearDtcRequest())
                emitAscii("NO DATA\r>")
            }
            else -> emitAscii("NO DATA\r>")
        }
    }

    private data class KlineReply(val sourceAddress: Byte, val payload: ByteArray)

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
        val reply = exchangeBinary(frame, responseTimeoutMs) { raw ->
            extractKlineReply(raw, frame, requestedService = serviceBytes[0].toInt() and 0xFF)
        }
        if (reply != null) {
            val hex = reply.payload.joinToString(" ") { hex2(it.toInt()) }
            val cs = RawKlineProtocols.Kwp2000Direct.checksum(byteArrayOf(0x48, 0x6B, reply.sourceAddress) + reply.payload)
            emitAscii("48 6B ${hex2(reply.sourceAddress.toInt())} $hex ${hex2(cs)}\r>")
        } else {
            emitAscii("NO DATA\r>")
        }
    }

    private fun extractKlineReply(raw: ByteArray, request: ByteArray, requestedService: Int): KlineReply? {
        val echoBytes = minOf(raw.size, request.size)
        val hasEcho = (0 until echoBytes).all { raw[it] == request[it] }
        val start = if (hasEcho) request.size else 0
        for (index in start..(raw.size - 5)) {
            val format = raw[index].toInt() and 0xFF
            if ((format and 0x80) == 0 || raw[index + 1] != request[2]) continue
            val inlineLength = format and 0x3F
            val width = if (inlineLength == 0) 4 else 3
            val payloadLength = if (inlineLength == 0) raw[index + 3].toInt() and 0xFF else inlineLength
            val end = index + width + payloadLength + 1
            if (payloadLength == 0 || end > raw.size) continue
            val frame = raw.copyOfRange(index, end)
            val payload = RawKlineProtocols.Kwp2000Direct.extractPayload(frame) ?: continue
            val positive = payload.firstOrNull() == (requestedService + 0x40).toByte()
            val negative = payload.size == 3 && payload[0] == 0x7F.toByte() &&
                payload[1] == requestedService.toByte() && payload[2] != 0x78.toByte()
            if (positive || negative) return KlineReply(frame[2], payload)
        }
        return null
    }

    private suspend fun <T> exchangeBinary(
        tx: ByteArray,
        timeoutMs: Long,
        decode: (ByteArray) -> T?
    ): T? {
        var drained = 0
        while (drained < MAX_RAW_READ_CHUNKS && rawTransport.incomingBytes.tryReceive().isSuccess) drained++
        rawTransport.write(tx)
        val collected = ByteArrayOutputStream()
        return withTimeoutOrNull(timeoutMs) {
            for (chunk in rawTransport.incomingBytes) {
                if (chunk.size > MAX_RAW_RESPONSE_BYTES - collected.size()) {
                    throw IOException("USB diagnostic response exceeded the supported size.")
                }
                collected.write(chunk)
                val reply = decode(collected.toByteArray())
                if (reply != null) return@withTimeoutOrNull reply
            }
            throw TransportClosedException("USB diagnostic link closed while reading the response.")
        }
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
            if (_incomingBytes.trySend(text.toByteArray(Charsets.US_ASCII)).isFailure) {
                throw TransportClosedException("USB bridge could not queue a response.")
            }
        }
    }

    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')

    private companion object {
        val nextGeneration = AtomicLong(0L)
        const val MAX_RAW_READ_CHUNKS = 64
        const val MAX_RAW_RESPONSE_BYTES = 8192
    }
}

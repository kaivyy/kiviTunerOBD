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
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure-Kotlin protocol bridge wrapping a raw USB serial transport ([UsbSerialTransport] or test stub)
 * so non-ELM327 interfaces (GM ALDL 8192 baud for Opel Blazer and Direct USB K-Line KKL/L9637D
 * for ISO 14230 KWP2000 or Honda PGM-FI Keihin motorcycles) speak cleanly through
 * [com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session].
 */
class RawSerialProtocolBridge(
    private val rawTransport: ObdTransport,
    private val profile: VehicleProtocolProfile,
    private val customAdx: AdxProfile? = null,
    private val baudRate: Int = customAdx?.baudRate ?: profile.defaultBaud ?: 8192,
    private val responseTimeoutMs: Long = 1_200L,
    private val breakController: (suspend (Boolean) -> Boolean)? =
        (rawTransport as? UsbSerialTransport)?.let { usb -> { enabled -> usb.setBreak(enabled) } },
    private val applyHardwareDelays: Boolean = rawTransport is UsbSerialTransport,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : ObdTransport {

    private enum class DirectKlineDialect {
        ISO_14230,
        HONDA_KEIHIN
    }

    private val _incomingBytes = Channel<ByteArray>(16)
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

    @Volatile
    private var klineDialect: DirectKlineDialect = DirectKlineDialect.ISO_14230

    @Volatile
    private var isoTargetAddress: Int = 0x33

    @Volatile
    private var isoPhysicalAddress: Int? = null

    @Volatile
    private var activeHondaTableId: Int? = null

    private var cachedHondaTelemetry: RawKlineProtocols.HondaKeihin.HondaTableTelemetry? = null
    private var cachedHondaAtMs: Long = 0L

    override suspend fun open() {
        try {
            rawTransport.open()
            if (rawTransport is UsbSerialTransport) {
                rawTransport.configureBaud(baudRate)
            }
            if (profile == VehicleProtocolProfile.RAW_KLINE_DIRECT && breakController != null) {
                initializeKline(breakController)
            }
            isOpen = true
        } catch (error: Exception) {
            withContext(NonCancellable) { runCatching { rawTransport.close() } }
            throw error
        }
    }

    private suspend fun initializeKline(setBreakLine: suspend (Boolean) -> Boolean) {
        suspend fun pauseIfHardware(ms: Long) {
            if (applyHardwareDelays && ms > 0L) delay(ms)
        }

        suspend fun tryIso14230Target(targetAddr: Int, timeoutMs: Long): Boolean {
            val req = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket(targetAddr = targetAddr)
            val resp = exchangeBinary(req, timeoutMs) { extractKlineReply(it, req, requestedService = 0x81) }
            if (resp != null && resp.payload.size >= 3 && resp.payload[0] == 0xC1.toByte()) {
                klineDialect = DirectKlineDialect.ISO_14230
                isoTargetAddress = targetAddr
                isoPhysicalAddress = resp.sourceAddress.toInt() and 0xFF
                return true
            }
            return false
        }

        // Let K-Line rest idle high (Tidle) before starting fast-init break timing.
        pauseIfHardware(RawKlineProtocols.HondaKeihin.IDLE_BEFORE_BREAK_MS)

        // Stage 1: Universal ISO 14230 KWP2000 Direct Fast-Init (25ms low / 25ms high -> functional 0x33).
        sendFastInitPulse(setBreakLine, lowMs = 25L, highMs = 25L, pause = ::pauseIfHardware)
        if (tryIso14230Target(0x33, 650L)) return

        // Stage 2: Honda PGM-FI / Keihin K-Line (Beat FI K25/K81, Vario, Scoopy, CB/CBR: 70ms low / 120ms high).
        pauseIfHardware(RawKlineProtocols.HondaKeihin.IDLE_BEFORE_BREAK_MS)
        sendFastInitPulse(
            setBreakLine,
            lowMs = RawKlineProtocols.HondaKeihin.WAKE_LOW_MS,
            highMs = RawKlineProtocols.HondaKeihin.WAKE_HIGH_MS,
            pause = ::pauseIfHardware
        )
        // Wakeup FE 04 72 8C may or may not echo an 0E 04 72 7C ack depending on Keihin ROM revision.
        exchangeBinary(RawKlineProtocols.HondaKeihin.WAKEUP_PACKET, 300L) { raw ->
            RawKlineProtocols.HondaKeihin.extractReply(
                raw = raw,
                request = RawKlineProtocols.HondaKeihin.WAKEUP_PACKET,
                expectedCommand = 0x72
            )
        }
        pauseIfHardware(100L)
        val hondaInitResp = exchangeBinary(RawKlineProtocols.HondaKeihin.INIT_PACKET, 700L) { raw ->
            RawKlineProtocols.HondaKeihin.extractReply(
                raw = raw,
                request = RawKlineProtocols.HondaKeihin.INIT_PACKET,
                expectedCommand = 0x00
            )
        }
        if (hondaInitResp != null) {
            klineDialect = DirectKlineDialect.HONDA_KEIHIN
            return
        }

        // Stage 3: Universal ISO 14230 physical ECM addresses (0x11, 0x10, 0x12) for Asian/Euro K-Line ECUs.
        pauseIfHardware(RawKlineProtocols.HondaKeihin.IDLE_BEFORE_BREAK_MS)
        sendFastInitPulse(setBreakLine, lowMs = 25L, highMs = 25L, pause = ::pauseIfHardware)
        for (physAddr in listOf(0x11, 0x10, 0x12)) {
            if (tryIso14230Target(physAddr, 320L)) return
        }

        throw IOException(
            "No valid KWP2000 or Honda PGM-FI StartCommunication response after fast init " +
                "(checked ISO-14230 0x33/0x11/0x10/0x12 and Honda K-Line 70ms at ${baudRate}bps)."
        )
    }

    private suspend fun sendFastInitPulse(
        setBreakLine: suspend (Boolean) -> Boolean,
        lowMs: Long,
        highMs: Long,
        pause: suspend (Long) -> Unit
    ) {
        var breakAsserted = false
        try {
            withContext(NonCancellable) { breakAsserted = setBreakLine(true) }
            if (!breakAsserted) throw IOException("USB adapter cannot assert the K-Line fast-init break.")
            pause(lowMs)
        } finally {
            if (breakAsserted) {
                withContext(NonCancellable) {
                    if (!setBreakLine(false)) throw IOException("USB adapter could not release the K-Line fast-init break.")
                }
            }
        }
        pause(highMs)
        drainIncomingBytes()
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
            klineDialect == DirectKlineDialect.HONDA_KEIHIN -> handleHondaKlineCommand(upper)
            else -> handleRawKlineCommand(upper)
        }
    }

    private fun handleVirtualAt(cmd: String): String = when {
        cmd == "ATZ" || cmd == "ATWS" -> "kiviTunerOBD USB Bridge (${baudRate}bps)"
        cmd == "ATI" -> "USB-RAW-${profile.id}-${baudRate}"
        cmd == "AT@1" -> "Direct FTDI/Serial Interface"
        cmd == "ATRV" -> "--"
        cmd == "ATDPN" -> if (profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER) "0" else "5"
        cmd == "ATDP" -> when {
            profile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> "GM ALDL ${baudRate} baud (Direct USB)"
            klineDialect == DirectKlineDialect.HONDA_KEIHIN -> "Honda PGM-FI Keihin K-Line (${baudRate} baud)"
            else -> "ISO 14230 KWP2000 Direct (${baudRate} baud)"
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
                val minReplySize = if (customAdx != null) 5 else 8
                val frame = exchangeBinary(req, responseTimeoutMs) { raw ->
                    GmAldlProtocol.stripEchoAndExtractFrame(raw, req) { candidate ->
                        candidate[0] == req[0] &&
                            candidate[2] == req[2] &&
                            candidate.size >= minReplySize &&
                            !candidate.contentEquals(req)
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

    private suspend fun handleHondaKlineCommand(upper: String) {
        when {
            upper == "HONDA_DTC" || upper == "KLINE_DTC" || upper == "03" -> {
                var reply: ByteArray? = null
                for (dtcCmd in listOf(0x74, 0x73)) {
                    val req = RawKlineProtocols.HondaKeihin.readDtcPacket(dtcCmd, 0x01)
                    reply = exchangeBinary(req, responseTimeoutMs) { raw ->
                        RawKlineProtocols.HondaKeihin.extractReply(raw, req, expectedCommand = dtcCmd, expectedSub = 0x01)
                    }
                    if (reply != null) break
                }
                if (reply == null) {
                    emitAscii("NO DATA\r>")
                } else if (upper == "HONDA_DTC") {
                    val hasDtcs = RawKlineProtocols.HondaKeihin.decodeDtcFrame(reply, 0L).isNotEmpty()
                    val body = if (hasDtcs) {
                        reply.joinToString(" ") { hex2(it.toInt()) }
                    } else {
                        "NONE"
                    }
                    emitAscii("HONDA_DTC $body\r>")
                } else {
                    val dtcs = RawKlineProtocols.HondaKeihin.decodeDtcFrame(reply, 0L)
                    val outPayload = if (dtcs.isEmpty()) byteArrayOf(0x43, 0x00) else byteArrayOf(0x43, 0x00, 0x00)
                    emitAscii(formatIsoResponseFrame(0x10, outPayload) + "\r>")
                }
            }
            upper == "KLINE_CLEAR" || upper == "04" -> {
                val req = RawKlineProtocols.HondaKeihin.clearDtcPacket()
                val reply = exchangeBinary(req, responseTimeoutMs) { raw ->
                    RawKlineProtocols.HondaKeihin.extractReply(raw, req, expectedCommand = 0x60)
                }
                if (reply != null) {
                    cachedHondaTelemetry = null
                    emitAscii(formatIsoResponseFrame(0x10, byteArrayOf(0x44)) + "\r>")
                } else {
                    emitAscii("NO DATA\r>")
                }
            }
            upper == "3E" -> {
                val table = fetchHondaLiveTable(forceFresh = true)
                if (table != null) {
                    emitAscii(formatIsoResponseFrame(0x10, byteArrayOf(0x7E)) + "\r>")
                } else {
                    emitAscii("NO DATA\r>")
                }
            }
            upper == "KLINE_POLL" || upper == "0100" -> {
                val telemetry = fetchHondaLiveTable(forceFresh = true)
                if (telemetry == null) {
                    emitAscii("NO DATA\r>")
                    return
                }
                var mask = 0
                for (pid in telemetry.supportedMode01Block00Pids()) {
                    if (pid in 1..32) mask = mask or (1 shl (32 - pid))
                }
                if (telemetry.hasBlock40Pids()) mask = mask or 0x00000001 // PID 0x20 next-block flag
                val payload = byteArrayOf(
                    0x41, 0x00,
                    ((mask ushr 24) and 0xFF).toByte(),
                    ((mask ushr 16) and 0xFF).toByte(),
                    ((mask ushr 8) and 0xFF).toByte(),
                    (mask and 0xFF).toByte()
                )
                emitAscii(formatIsoResponseFrame(0x10, payload) + "\r>")
            }
            upper == "0120" -> {
                val telemetry = cachedHondaTelemetry ?: fetchHondaLiveTable(forceFresh = false)
                val lastByte: Byte = if (telemetry?.hasBlock40Pids() == true) 0x01 else 0x00
                emitAscii(formatIsoResponseFrame(0x10, byteArrayOf(0x41, 0x20, 0x00, 0x00, 0x00, lastByte)) + "\r>")
            }
            upper == "0140" -> {
                val telemetry = cachedHondaTelemetry ?: fetchHondaLiveTable(forceFresh = false)
                val firstByte: Byte = if (telemetry?.batteryVoltage != null) 0x40 else 0x00 // PID 0x42
                emitAscii(formatIsoResponseFrame(0x10, byteArrayOf(0x41, 0x40, firstByte, 0x00, 0x00, 0x00)) + "\r>")
            }
            upper.startsWith("01") && upper.length == 4 -> {
                val pid = upper.substring(2, 4).toIntOrNull(16)
                if (pid == null) {
                    emitAscii("?\r>")
                    return
                }
                val telemetry = fetchHondaLiveTable(forceFresh = false)
                val payload = telemetry?.let { encodeHondaMode01Payload(pid, it) }
                if (payload != null) {
                    emitAscii(formatIsoResponseFrame(0x10, payload) + "\r>")
                } else {
                    emitAscii("NO DATA\r>")
                }
            }
            else -> emitAscii("NO DATA\r>")
        }
    }

    private suspend fun fetchHondaLiveTable(
        forceFresh: Boolean
    ): RawKlineProtocols.HondaKeihin.HondaTableTelemetry? {
        val now = clockMs()
        val existing = cachedHondaTelemetry
        if (!forceFresh && existing != null && (now - cachedHondaAtMs) < HONDA_TABLE_CACHE_MS) {
            return existing
        }
        val candidates = activeHondaTableId?.let { listOf(it) }
            ?: RawKlineProtocols.HondaKeihin.LIVE_TABLE_CANDIDATES
        for (tableId in candidates) {
            val req = RawKlineProtocols.HondaKeihin.readTablePacket(tableId)
            val reply = exchangeBinary(req, responseTimeoutMs) { raw ->
                RawKlineProtocols.HondaKeihin.extractReply(raw, req, expectedCommand = 0x71, expectedSub = tableId)
            } ?: continue
            val decoded = RawKlineProtocols.HondaKeihin.decodeLiveTable(tableId, reply) ?: continue
            activeHondaTableId = tableId
            cachedHondaTelemetry = decoded
            cachedHondaAtMs = clockMs()
            return decoded
        }
        return null
    }

    private fun encodeHondaMode01Payload(
        pid: Int,
        t: RawKlineProtocols.HondaKeihin.HondaTableTelemetry
    ): ByteArray? = when (pid) {
        0x05 -> t.ectC?.let { ect ->
            byteArrayOf(0x41, 0x05, (ect + 40.0).roundToInt().coerceIn(0, 255).toByte())
        }
        0x0B -> t.mapKpa?.let { map ->
            byteArrayOf(0x41, 0x0B, map.roundToInt().coerceIn(0, 255).toByte())
        }
        0x0C -> t.rpm?.let { rpm ->
            val raw = (rpm * 4.0).roundToInt().coerceIn(0, 65_535)
            byteArrayOf(0x41, 0x0C, ((raw ushr 8) and 0xFF).toByte(), (raw and 0xFF).toByte())
        }
        0x0E -> t.timingDeg?.let { timing ->
            val raw = ((timing + 64.0) * 2.0).roundToInt().coerceIn(0, 255)
            byteArrayOf(0x41, 0x0E, raw.toByte())
        }
        0x0F -> t.iatC?.let { iat ->
            byteArrayOf(0x41, 0x0F, (iat + 40.0).roundToInt().coerceIn(0, 255).toByte())
        }
        0x11 -> t.tpsPercent?.let { tps ->
            byteArrayOf(0x41, 0x11, (tps * 255.0 / 100.0).roundToInt().coerceIn(0, 255).toByte())
        }
        0x42 -> t.batteryVoltage?.let { volts ->
            val mv = (volts * 1000.0).roundToInt().coerceIn(0, 65_535)
            byteArrayOf(0x41, 0x42, ((mv ushr 8) and 0xFF).toByte(), (mv and 0xFF).toByte())
        }
        else -> null
    }

    private suspend fun handleRawKlineCommand(upper: String) {
        if (upper == "HONDA_DTC") {
            emitAscii("NOT_HONDA\r>")
            return
        }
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
        val serviceId = serviceBytes[0].toInt() and 0xFF
        val targetAddr = if (serviceId in 0x01..0x0A || serviceId == 0x3E) {
            isoTargetAddress
        } else {
            isoPhysicalAddress ?: isoTargetAddress
        }
        val frame = RawKlineProtocols.Kwp2000Direct.buildFrame(targetAddr, 0xF1, serviceBytes)
        val reply = exchangeBinary(frame, responseTimeoutMs) { raw ->
            extractKlineReply(raw, frame, requestedService = serviceBytes[0].toInt() and 0xFF)
        }
        if (reply != null) {
            emitAscii(formatIsoResponseFrame(reply.sourceAddress.toInt(), reply.payload) + "\r>")
        } else {
            emitAscii("NO DATA\r>")
        }
    }

    private fun formatIsoResponseFrame(sourceAddress: Int, payload: ByteArray): String {
        val hex = payload.joinToString(" ") { hex2(it.toInt()) }
        val cs = RawKlineProtocols.Kwp2000Direct.checksum(
            byteArrayOf(0x48, 0x6B, sourceAddress.toByte()) + payload
        )
        return "48 6B ${hex2(sourceAddress)} $hex ${hex2(cs)}"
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

    private fun drainIncomingBytes() {
        var drained = 0
        while (drained < MAX_RAW_READ_CHUNKS && rawTransport.incomingBytes.tryReceive().isSuccess) {
            drained++
        }
    }

    private suspend fun <T> exchangeBinary(
        tx: ByteArray,
        timeoutMs: Long,
        decode: (ByteArray) -> T?
    ): T? {
        drainIncomingBytes()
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
        const val HONDA_TABLE_CACHE_MS = 65L
    }
}

package com.kaivylabs.kivitunerobd.transport.simulator

import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay

enum class SimulatorProfile {
    CAN11_DUAL_ECU,
    CAN29_SINGLE_ECU,
    LEGACY_ISO9141,
    NO_DATA,
    BUS_INIT_ERROR,
    SEARCHING_PREFIX,
    MISSING_PROMPT_RESYNC,
    MISSING_PROMPT_UNRESPONSIVE,
    MALFORMED_HEX,
    CLONE_IGNORES_ECHO,
    CLONE_FAKE_OK,
    LOW_VOLTAGE_PIN16,
    MID_STREAM_DISCONNECT
}

/**
 * Deterministic byte-stream ELM327 simulator implementing [ObdTransport].
 * Exercises prompt framing, chunking, AT state transitions, multi-ECU ISO-TP, failure modes,
 * and optional live 28-second drive-cycle telemetry when [dynamicTelemetry] is true.
 */
class SimulatedElmTransport(
    private val profile: SimulatorProfile = SimulatorProfile.CAN11_DUAL_ECU,
    private val chunkSizeBytes: Int = 20,
    private val chunkDelayMs: Long = 0L,
    private val dynamicTelemetry: Boolean = false,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.SIMULATOR
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = chunkSizeBytes.coerceAtLeast(1),
        supportsMultiPidRequests = profile == SimulatorProfile.CAN11_DUAL_ECU ||
            profile == SimulatorProfile.CAN29_SINGLE_ECU,
        displayName = "Simulated ELM327 (${profile.name})"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val commandLineBuffer = StringBuilder()
    private var echoEnabled = true
    private var headersEnabled = false
    private var spacesEnabled = true
    private var linefeedsEnabled = false
    private var selectedProtocol = '0'
    private var storedDtcCleared = false
    private var missingPromptInjected = false
    private var commandCount = 0
    private var openedAtMs = 0L

    override suspend fun open() {
        openedAtMs = clockMs()
        isOpen = true
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isOpen) throw TransportClosedException("Simulator transport is not open")
        for (b in bytes) {
            val ch = (b.toInt() and 0xFF).toChar()
            if (ch == '\r') {
                val cmd = commandLineBuffer.toString().trim()
                commandLineBuffer.clear()
                handleCommand(cmd)
            } else if (ch != '\n') {
                commandLineBuffer.append(ch)
            }
        }
    }

    override suspend fun close() {
        if (!isOpen) return
        isOpen = false
        _incomingBytes.close()
    }

    private suspend fun handleCommand(rawCmd: String) {
        commandCount++

        if (profile == SimulatorProfile.MID_STREAM_DISCONNECT && commandCount >= 6) {
            emitChunked("7E8 04 41 ")
            close()
            return
        }

        // Bare '\r' sent during Elm327Session timeout recovery
        if (rawCmd.isEmpty()) {
            if (profile == SimulatorProfile.MISSING_PROMPT_UNRESPONSIVE) {
                return
            }
            emitChunked("STOPPED\r\r>")
            return
        }

        val upper = rawCmd.uppercase().replace(" ", "")
        val replyBody = when {
            upper.startsWith("AT") -> handleAtCommand(upper)
            else -> handleObdCommand(upper)
        }

        val lineEnding = if (linefeedsEnabled) "\r\n" else "\r"
        val echoPrefix = if (echoEnabled || profile == SimulatorProfile.CLONE_IGNORES_ECHO) {
            "$rawCmd$lineEnding"
        } else {
            ""
        }

        // Inject missing-prompt fault on the first Mode 01 sensor query (`010C`) after init.
        if ((profile == SimulatorProfile.MISSING_PROMPT_RESYNC ||
                profile == SimulatorProfile.MISSING_PROMPT_UNRESPONSIVE) &&
            !missingPromptInjected &&
            upper == "010C"
        ) {
            missingPromptInjected = true
            emitChunked("${echoPrefix}SEARCHING...")
            return
        }

        val fullReply = buildString {
            append(echoPrefix)
            append(replyBody.replace("\n", lineEnding))
            if (!endsWith(lineEnding)) {
                append(lineEnding)
            }
            append('>')
        }
        emitChunked(fullReply)
    }

    private fun handleAtCommand(cmd: String): String {
        return when {
            cmd == "ATZ" || cmd == "ATWS" -> {
                echoEnabled = true
                headersEnabled = false
                spacesEnabled = true
                linefeedsEnabled = false
                if (profile == SimulatorProfile.CLONE_FAKE_OK) "ELM327 v2.1" else "ELM327 v1.5"
            }
            cmd == "ATD" -> {
                echoEnabled = true
                headersEnabled = false
                spacesEnabled = true
                linefeedsEnabled = false
                selectedProtocol = '0'
                "OK"
            }
            cmd == "ATE0" -> {
                echoEnabled = profile == SimulatorProfile.CLONE_IGNORES_ECHO
                "OK"
            }
            cmd == "ATE1" -> {
                echoEnabled = true
                "OK"
            }
            cmd == "ATL0" -> {
                linefeedsEnabled = false
                "OK"
            }
            cmd == "ATL1" -> {
                linefeedsEnabled = true
                "OK"
            }
            cmd == "ATS0" -> {
                spacesEnabled = false
                "OK"
            }
            cmd == "ATS1" -> {
                spacesEnabled = true
                "OK"
            }
            cmd == "ATH0" -> {
                headersEnabled = false
                "OK"
            }
            cmd == "ATH1" -> {
                headersEnabled = true
                "OK"
            }
            cmd.startsWith("ATAT") -> "OK"
            cmd == "ATCAF0" || cmd == "ATCAF1" || cmd == "ATAL" || cmd == "ATPC" -> "OK"
            (cmd.startsWith("ATSP") || cmd.startsWith("ATTP")) && cmd.length == 5 -> {
                selectedProtocol = cmd[4]
                "OK"
            }
            cmd == "ATI" -> if (profile == SimulatorProfile.CLONE_FAKE_OK) "ELM327 v2.1" else "ELM327 v1.5"
            cmd == "AT@1" -> "OBDII to RS232 Interpreter"
            cmd == "ATRV" -> when {
                profile == SimulatorProfile.LOW_VOLTAGE_PIN16 -> "8.4V"
                dynamicTelemetry -> String.format(Locale.US, "%.1fV", sampleDynamicSnapshot().voltage)
                else -> "14.2V"
            }
            cmd == "ATDPN" -> when (profile) {
                SimulatorProfile.CAN29_SINGLE_ECU -> "A7"
                SimulatorProfile.LEGACY_ISO9141 -> "A3"
                else -> "A6"
            }
            cmd == "ATDP" -> when (profile) {
                SimulatorProfile.CAN29_SINGLE_ECU -> "AUTO, ISO 15765-4 (CAN 29/500)"
                SimulatorProfile.LEGACY_ISO9141 -> "AUTO, ISO 9141-2"
                else -> "AUTO, ISO 15765-4 (CAN 11/500)"
            }
            cmd == "ATQQ" -> if (profile == SimulatorProfile.CLONE_FAKE_OK) "OK" else "?"
            else -> "?"
        }
    }

    private fun handleObdCommand(cmd: String): String {
        if (profile == SimulatorProfile.NO_DATA) return "NO DATA"
        if (profile == SimulatorProfile.BUS_INIT_ERROR) return "BUS INIT: ...ERROR"
        if (profile == SimulatorProfile.LOW_VOLTAGE_PIN16) return "UNABLE TO CONNECT"
        if (profile == SimulatorProfile.MALFORMED_HEX && cmd != "0100") return "7E8 ZZ <DATA ERROR"

        val prefix = if (profile == SimulatorProfile.SEARCHING_PREFIX && cmd == "0100") {
            "SEARCHING...\n"
        } else {
            ""
        }

        val body = when (profile) {
            SimulatorProfile.CAN29_SINGLE_ECU -> can29Reply(cmd)
            SimulatorProfile.LEGACY_ISO9141 -> legacyIso9141Reply(cmd)
            else -> can11DualEcuReply(cmd)
        }
        return "$prefix$body"
    }

    private fun can11DualEcuReply(cmd: String): String = when (cmd) {
        "0100" -> if (headersEnabled) {
            "7E8 06 41 00 BE 3F B8 13\n7E9 06 41 00 88 18 00 01"
        } else {
            "41 00 BE 3F B8 13\n41 00 88 18 00 01"
        }
        "0120" -> "7E8 06 41 20 80 03 E0 01"
        "0140" -> "7E8 06 41 40 7C 00 80 10"
        "0101" -> {
            val a = if (storedDtcCleared) "00" else "81"
            val d = if (storedDtcCleared) "EB" else "00"
            "7E8 06 41 01 $a 07 EB $d"
        }
        "0104", "0105", "0106", "0107", "010B", "010C", "010D", "010E",
        "010F", "0110", "0111", "0132", "0142", "015C", "01A6" -> {
            val pid = cmd.substring(2, 4).toInt(16)
            val data = sensorBytesForPid(pid)
            if (data != null) {
                formatCan11IsoTpLines("7E8", listOf(0x41, pid) + data)
            } else {
                "NO DATA"
            }
        }
        "011C" -> "7E8 03 41 1C 01"
        "0151" -> "7E8 03 41 51 01"
        "020000" -> "7E8 07 42 00 00 68 18 00 00"
        "020200" -> if (storedDtcCleared) "NO DATA" else "7E8 05 42 02 00 03 00"
        "020C00" -> if (storedDtcCleared) "NO DATA" else "7E8 05 42 0C 00 1A F8"
        "03" -> if (storedDtcCleared) {
            "7E8 02 43 00"
        } else {
            "7E8 04 43 01 03 00\n7E9 04 43 01 07 30"
        }
        "07" -> if (storedDtcCleared) "7E8 02 47 00" else "7E8 04 47 01 04 20"
        "0A" -> "7E8 04 4A 01 03 00"
        "04" -> {
            storedDtcCleared = true
            "7E8 01 44\n7E9 01 44"
        }
        "0600" -> "7E8 06 46 00 00 00 80 00"
        "0621" -> "7E8 10 0B 46 21 01 0B 0C 80\n7E8 21 09 C4 11 94 AA AA AA"
        "0900" -> "7E8 06 49 00 54 40 00 00"
        "0902" -> {
            "7E8 10 14 49 02 01 4A 54 44\n" +
                "7E8 21 4B 4E 33 44 55 35 41\n" +
                "7E8 22 30 31 32 33 34 35 36"
        }
        "0904" -> {
            "7E8 10 13 49 04 01 38 39 36\n" +
                "7E8 21 36 33 30 56 31 32 30\n" +
                "7E8 22 30 30 30 30 30 30 AA"
        }
        "0906" -> "7E8 07 49 06 01 A1 B2 C3 D4"
        "090A" -> {
            "7E8 10 17 49 0A 01 45 43 4D\n" +
                "7E8 21 2D 45 6E 67 69 6E 65\n" +
                "7E8 22 43 6F 6E 74 72 6F 6C\n" +
                "7E8 23 20 20 20 00 00 00 00"
        }
        else -> if (cmd.startsWith("01") && cmd.length in 6..14 && cmd.length % 2 == 0) {
            buildMultiPidCan11Reply(cmd)
        } else {
            "NO DATA"
        }
    }

    private fun can29Reply(cmd: String): String = when (cmd) {
        "0100" -> "18 DA F1 10 06 41 00 BE 3E B8 11"
        "010C" -> "18 DA F1 10 04 41 0C 0B B8"
        "03" -> "18 DA F1 10 04 43 01 04 56"
        "0902" -> {
            "18 DA F1 10 10 14 49 02 01 4A 54 44\n" +
                "18 DA F1 10 21 4B 4E 33 44 55 35 41\n" +
                "18 DA F1 10 22 30 31 32 33 34 35 36"
        }
        else -> "NO DATA"
    }

    private fun legacyIso9141Reply(cmd: String): String = when (cmd) {
        "0100" -> legacyFrame("48 6B 10 41 00 BE 3E B8 11")
        "010C" -> legacyFrame("48 6B 10 41 0C 0B B8")
        "03" -> legacyFrame("48 6B 10 43 01 33 00 00 00 00")
        "050101" -> legacyFrame("48 6B 10 45 01 01 5A 32 82")
        else -> "NO DATA"
    }

    private fun legacyFrame(hexBody: String): String {
        val bytes = hexBody.split(' ').map { it.toInt(16) }
        val checksum = bytes.sum() and 0xFF
        return "$hexBody ${checksum.toString(16).uppercase().padStart(2, '0')}"
    }

    private data class DynamicDriveState(
        val rpm: Double,
        val speedKmh: Double,
        val ectC: Double,
        val iatC: Double,
        val oilTempC: Double,
        val mapKpa: Double,
        val mafGs: Double,
        val tpsPercent: Double,
        val loadPercent: Double,
        val stftPercent: Double,
        val ltftPercent: Double,
        val timingDeg: Double,
        val voltage: Double
    )

    private fun sampleDynamicSnapshot(): DynamicDriveState {
        val elapsedMs = (clockMs() - openedAtMs).coerceAtLeast(0L)
        val t = (elapsedMs % 28_000L) / 1000.0
        val ripple = sin(t * 2.0 * PI / 3.5)

        return when {
            t < 4.0 -> DynamicDriveState(
                rpm = 760.0 + ripple * 28.0,
                speedKmh = 0.0,
                ectC = 86.0 + t * 0.4,
                iatC = 33.0,
                oilTempC = 89.0,
                mapKpa = 31.0 + ripple * 1.5,
                mafGs = 2.85 + ripple * 0.15,
                tpsPercent = 11.4,
                loadPercent = 24.5 + ripple * 1.2,
                stftPercent = -1.8 + ripple * 0.9,
                ltftPercent = 3.1,
                timingDeg = 12.0 + ripple * 1.5,
                voltage = 14.15
            )
            t < 14.0 -> {
                val u = (t - 4.0) / 10.0
                val gearRpm = when {
                    t < 8.0 -> 1400.0 + ((t - 4.0) / 4.0) * 2850.0
                    t < 11.5 -> 2400.0 + ((t - 8.0) / 3.5) * 1900.0
                    else -> 2550.0 + ((t - 11.5) / 2.5) * 1050.0
                }
                DynamicDriveState(
                    rpm = gearRpm + ripple * 45.0,
                    speedKmh = u * 92.0,
                    ectC = 87.6 + u * 3.2,
                    iatC = 33.0 + u * 3.5,
                    oilTempC = 90.0 + u * 4.5,
                    mapKpa = 58.0 + sin(u * PI) * 38.0,
                    mafGs = 12.0 + sin(u * PI) * 34.0,
                    tpsPercent = 32.0 + sin(u * PI) * 34.0,
                    loadPercent = 48.0 + sin(u * PI) * 30.0,
                    stftPercent = -2.4 + ripple * 2.1,
                    ltftPercent = 3.1,
                    timingDeg = 22.0 + u * 10.0,
                    voltage = 14.32
                )
            }
            t < 21.0 -> DynamicDriveState(
                rpm = 2420.0 + ripple * 55.0,
                speedKmh = 90.0 + ripple * 2.5,
                ectC = 90.5 + ripple * 0.4,
                iatC = 35.0,
                oilTempC = 94.0,
                mapKpa = 46.0 + ripple * 3.0,
                mafGs = 16.4 + ripple * 0.9,
                tpsPercent = 23.5 + ripple * 1.5,
                loadPercent = 35.0 + ripple * 2.5,
                stftPercent = 0.8 + ripple * 1.2,
                ltftPercent = 2.8,
                timingDeg = 31.0 + ripple * 1.5,
                voltage = 14.28
            )
            else -> {
                val d = (t - 21.0) / 7.0
                DynamicDriveState(
                    rpm = (2420.0 * (1.0 - d) + 760.0 * d) + ripple * 30.0,
                    speedKmh = 90.0 * (1.0 - d),
                    ectC = 90.2 - d * 3.8,
                    iatC = 34.5 - d * 1.2,
                    oilTempC = 93.5 - d * 3.0,
                    mapKpa = 24.0 + d * 7.0,
                    mafGs = 3.4 + (1.0 - d) * 6.0,
                    tpsPercent = 9.5 + d * 1.8,
                    loadPercent = 16.0 + d * 8.0,
                    stftPercent = 1.2 - d * 2.6,
                    ltftPercent = 3.0,
                    timingDeg = 16.0 - d * 4.0,
                    voltage = 14.18
                )
            }
        }
    }

    private fun sensorBytesForPid(pid: Int): List<Int>? {
        if (!dynamicTelemetry) {
            return when (pid) {
                0x04 -> listOf(0x3F)
                0x05 -> listOf(0x80)
                0x06 -> listOf(0x7D)
                0x07 -> listOf(0x84)
                0x0B -> listOf(0x20)
                0x0C -> listOf(0x0B, 0xB8)
                0x0D -> listOf(0x00)
                0x0F -> listOf(0x4A)
                0x10 -> listOf(0x01, 0x18)
                0x11 -> listOf(0x1C)
                0x32 -> listOf(0xFF, 0xF0)
                0x42 -> listOf(0x37, 0x78)
                0x5C -> listOf(0x84)
                0xA6 -> listOf(0x00, 0x0F, 0x42, 0x40)
                else -> null
            }
        }
        val d = sampleDynamicSnapshot()
        return when (pid) {
            0x04 -> listOf((d.loadPercent * 255.0 / 100.0).roundToInt().coerceIn(0, 255))
            0x05 -> listOf((d.ectC + 40.0).roundToInt().coerceIn(0, 255))
            0x06 -> listOf((d.stftPercent * 128.0 / 100.0 + 128.0).roundToInt().coerceIn(0, 255))
            0x07 -> listOf((d.ltftPercent * 128.0 / 100.0 + 128.0).roundToInt().coerceIn(0, 255))
            0x0B -> listOf(d.mapKpa.roundToInt().coerceIn(0, 255))
            0x0C -> {
                val raw = (d.rpm * 4.0).roundToInt().coerceIn(0, 65_535)
                listOf((raw ushr 8) and 0xFF, raw and 0xFF)
            }
            0x0D -> listOf(d.speedKmh.roundToInt().coerceIn(0, 255))
            0x0E -> listOf(((d.timingDeg + 64.0) * 2.0).roundToInt().coerceIn(0, 255))
            0x0F -> listOf((d.iatC + 40.0).roundToInt().coerceIn(0, 255))
            0x10 -> {
                val raw = (d.mafGs * 100.0).roundToInt().coerceIn(0, 65_535)
                listOf((raw ushr 8) and 0xFF, raw and 0xFF)
            }
            0x11 -> listOf((d.tpsPercent * 255.0 / 100.0).roundToInt().coerceIn(0, 255))
            0x32 -> listOf(0xFF, 0xF0)
            0x42 -> {
                val mv = (d.voltage * 1000.0).roundToInt().coerceIn(0, 65_535)
                listOf((mv ushr 8) and 0xFF, mv and 0xFF)
            }
            0x5C -> listOf((d.oilTempC + 40.0).roundToInt().coerceIn(0, 255))
            0xA6 -> listOf(0x00, 0x0F, 0x42, 0x40)
            else -> null
        }
    }

    private fun buildMultiPidCan11Reply(cmd: String): String {
        val pidCount = (cmd.length - 2) / 2
        val payload = ArrayList<Int>(16)
        payload += 0x41
        var matched = 0
        for (i in 0 until pidCount) {
            val hexPair = cmd.substring(2 + i * 2, 4 + i * 2)
            val pid = hexPair.toIntOrNull(16) ?: return "NO DATA"
            val bytes = sensorBytesForPid(pid) ?: continue
            payload += pid
            payload.addAll(bytes)
            matched++
        }
        return if (matched == 0) "NO DATA" else formatCan11IsoTpLines("7E8", payload)
    }

    private fun formatCan11IsoTpLines(ecu: String, payload: List<Int>): String {
        if (payload.size <= 7) {
            val lenHex = hex2(payload.size)
            val dataHex = payload.joinToString(" ") { hex2(it) }
            return "$ecu $lenHex $dataHex"
        }
        val lines = mutableListOf<String>()
        val ffLenHi = 0x10 or ((payload.size ushr 8) and 0x0F)
        val ffLenLo = payload.size and 0xFF
        val ffData = payload.take(6).joinToString(" ") { hex2(it) }
        lines += "$ecu ${hex2(ffLenHi)} ${hex2(ffLenLo)} $ffData"

        var offset = 6
        var seq = 1
        while (offset < payload.size) {
            val chunk = payload.subList(offset, minOf(offset + 7, payload.size))
            val padded = ArrayList<Int>(7)
            padded.addAll(chunk)
            while (padded.size < 7) padded += 0xAA
            val pci = 0x20 or (seq and 0x0F)
            lines += "$ecu ${hex2(pci)} ${padded.joinToString(" ") { hex2(it) }}"
            offset += 7
            seq = (seq + 1) and 0x0F
        }
        return lines.joinToString("\n")
    }

    private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')

    private suspend fun emitChunked(text: String) {
        val raw = text.toByteArray(Charsets.US_ASCII)
        val step = chunkSizeBytes.coerceAtLeast(1)
        var offset = 0
        while (offset < raw.size && isOpen) {
            val end = minOf(offset + step, raw.size)
            _incomingBytes.trySend(raw.copyOfRange(offset, end))
            offset = end
            if (chunkDelayMs > 0L && offset < raw.size) {
                delay(chunkDelayMs)
            }
        }
    }

    private companion object {
        val nextGeneration = AtomicLong(0L)
    }
}

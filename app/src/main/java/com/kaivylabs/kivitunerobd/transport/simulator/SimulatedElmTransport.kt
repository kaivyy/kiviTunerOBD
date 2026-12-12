package com.kaivylabs.kivitunerobd.transport.simulator

import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay

enum class SimulatorProfile {
    CAN11_DUAL_ECU,
    CAN29_SINGLE_ECU,
    LEGACY_ISO9141,
    JOBD_TOYOTA_KLINE,
    UDS_EV_BMS,
    GM_ALDL_OPEL_BLAZER,
    J1939_HEAVY_DUTY,
    DOIP_MODERN_UDS,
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
    private var activeHeader: String? = null
    private var activeCanPriority: String? = null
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
                activeHeader = null
                activeCanPriority = null
                if (profile == SimulatorProfile.CLONE_FAKE_OK) "ELM327 v2.1" else "ELM327 v1.5"
            }
            cmd == "ATD" -> {
                echoEnabled = true
                headersEnabled = false
                spacesEnabled = true
                linefeedsEnabled = false
                selectedProtocol = '0'
                activeHeader = null
                activeCanPriority = null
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
            cmd.startsWith("ATSH") -> {
                activeHeader = cmd.removePrefix("ATSH").ifEmpty { null }
                "OK"
            }
            cmd.startsWith("ATCP") -> {
                activeCanPriority = cmd.removePrefix("ATCP").ifEmpty { null }
                "OK"
            }
            cmd == "ATBI" || cmd.startsWith("ATKW") || cmd.startsWith("ATSW") ||
                cmd.startsWith("ATIB") || cmd.startsWith("ATIIA") ||
                cmd.startsWith("ATWM") || cmd.startsWith("ATST") || cmd.startsWith("ATCRA") ||
                cmd == "ATALDL8192" || cmd == "ATKLINE10400" || cmd == "ATDOIP" -> "OK"
            cmd == "ATBD" -> "61 01 44 82 0B B8 3C 22 20 8E"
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
                SimulatorProfile.JOBD_TOYOTA_KLINE -> "A4"
                SimulatorProfile.J1939_HEAVY_DUTY -> "AA"
                SimulatorProfile.GM_ALDL_OPEL_BLAZER -> "0"
                else -> "A6"
            }
            cmd == "ATDP" -> when (profile) {
                SimulatorProfile.CAN29_SINGLE_ECU -> "AUTO, ISO 15765-4 (CAN 29/500)"
                SimulatorProfile.LEGACY_ISO9141 -> "AUTO, ISO 9141-2"
                SimulatorProfile.JOBD_TOYOTA_KLINE -> "ISO 14230-4 (KWP2000 JOBD 9600)"
                SimulatorProfile.UDS_EV_BMS -> "ISO 15765-4 (UDS / ZEVonUDS CAN)"
                SimulatorProfile.GM_ALDL_OPEL_BLAZER -> "GM ALDL 8192 baud (Opel Blazer)"
                SimulatorProfile.J1939_HEAVY_DUTY -> "SAE J1939 CAN (29-bit, 250k)"
                SimulatorProfile.DOIP_MODERN_UDS -> "DoIP ISO 13400-2 (Ethernet UDS)"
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
            SimulatorProfile.JOBD_TOYOTA_KLINE -> jobdToyotaReply(cmd)
            SimulatorProfile.UDS_EV_BMS -> udsEvReply(cmd)
            SimulatorProfile.GM_ALDL_OPEL_BLAZER -> gmAldlReply(cmd)
            SimulatorProfile.J1939_HEAVY_DUTY -> j1939Reply(cmd)
            SimulatorProfile.DOIP_MODERN_UDS -> doipUdsReply(cmd)
            else -> can11DualEcuReply(cmd)
        }
        return "$prefix$body"
    }

    private fun can11DualEcuReply(cmd: String): String {
        if (activeHeader == "7E1") {
            return when (cmd) {
                "03" -> if (storedDtcCleared) "7E9 02 43 00" else "7E9 04 43 01 07 30"
                "07" -> if (storedDtcCleared) "7E9 02 47 00" else "7E9 04 47 01 07 41"
                "0A" -> "7E9 02 4A 00"
                "19020D", "190209", "190208" -> if (storedDtcCleared) {
                    "7E9 03 59 02 0D"
                } else {
                    formatCan11IsoTpLines(
                        "7E9",
                        listOf(0x59, 0x02, 0x0D, 0x07, 0x30, 0x00, 0x09, 0x07, 0x41, 0x00, 0x04)
                    )
                }
                else -> "NO DATA"
            }
        }
        return when (cmd) {
        "0100" -> if (headersEnabled) {
            "7E8 06 41 00 BE 3F B8 13\n7E9 06 41 00 88 18 00 01"
        } else {
            "41 00 BE 3F B8 13\n41 00 88 18 00 01"
        }
        "0120" -> "7E8 06 41 20 90 03 E0 01"
        "0140" -> "7E8 06 41 40 7C 00 80 10"
        "0101" -> {
            val a = if (storedDtcCleared) "00" else "81"
            val d = if (storedDtcCleared) "EB" else "00"
            "7E8 06 41 01 $a 07 EB $d"
        }
        "0104", "0105", "0106", "0107", "010B", "010C", "010D", "010E",
        "010F", "0110", "0111", "0124", "0132", "0142", "0144", "015C", "01A6" -> {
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
    }

    private fun can29Reply(cmd: String): String {
        if (activeHeader == "DA18F1" && (activeCanPriority == null || activeCanPriority == "18")) {
            return when (cmd) {
                "03" -> if (storedDtcCleared) "18 DA F1 18 02 43 00" else "18 DA F1 18 04 43 01 07 15"
                "07" -> "18 DA F1 18 02 47 00"
                "0A" -> "18 DA F1 18 02 4A 00"
                "19020D" -> "18 DA F1 18 03 7F 19 31"
                "190209", "190208" -> if (storedDtcCleared) {
                    "18 DA F1 18 03 59 02 09"
                } else {
                    "18 DA F1 18 07 59 02 09 07 15 00 09"
                }
                else -> "NO DATA"
            }
        }
        return when (cmd) {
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

    private fun jobdToyotaReply(cmd: String): String {
        val d = if (dynamicTelemetry) sampleDynamicSnapshot() else DynamicDriveState(
            rpm = 820.0, speedKmh = 0.0, ectC = 86.0, iatC = 32.0, oilTempC = 88.0,
            mapKpa = 31.0, mafGs = 2.9, tpsPercent = 12.0, loadPercent = 25.0,
            stftPercent = -1.5, ltftPercent = 2.4, timingDeg = 12.0, voltage = 14.1
        )
        return when (cmd) {
            // Real older JOBD ECUs reject standard 0100 and speak Mode 21xx + Mode 13.
            "0100" -> "NO DATA"
            "2101" -> {
                val loadB = (d.loadPercent * 255.0 / 100.0).roundToInt().coerceIn(0, 255)
                val ectB = (d.ectC + 40.0).roundToInt().coerceIn(0, 255)
                val rpmRaw = (d.rpm * 4.0).roundToInt().coerceIn(0, 65_535)
                val spdB = d.speedKmh.roundToInt().coerceIn(0, 255)
                val mapB = d.mapKpa.roundToInt().coerceIn(0, 255)
                val tpsB = (d.tpsPercent * 255.0 / 100.0).roundToInt().coerceIn(0, 255)
                val voltB = (d.voltage * 10.0).roundToInt().coerceIn(0, 255)
                legacyFrame(
                    "8A F1 13 61 01 ${hex2(loadB)} ${hex2(ectB)} ${hex2(rpmRaw ushr 8)} ${hex2(rpmRaw)} " +
                        "${hex2(spdB)} ${hex2(mapB)} ${hex2(tpsB)} ${hex2(voltB)}"
                )
            }
            "2103" -> {
                val iatB = (d.iatC + 40.0).roundToInt().coerceIn(0, 255)
                val timB = ((d.timingDeg + 64.0) * 2.0).roundToInt().coerceIn(0, 255)
                val stftB = (d.stftPercent * 128.0 / 100.0 + 128.0).roundToInt().coerceIn(0, 255)
                legacyFrame("85 F1 13 61 03 ${hex2(iatB)} ${hex2(timB)} ${hex2(stftB)}")
            }
            "2104" -> {
                val ltftB = (d.ltftPercent * 128.0 / 100.0 + 128.0).roundToInt().coerceIn(0, 255)
                val mafRaw = (d.mafGs * 100.0).roundToInt().coerceIn(0, 65_535)
                legacyFrame("85 F1 13 61 04 ${hex2(ltftB)} ${hex2(mafRaw ushr 8)} ${hex2(mafRaw)}")
            }
            "13" -> if (storedDtcCleared) {
                legacyFrame("83 F1 13 53 00 00")
            } else {
                legacyFrame("85 F1 13 53 01 15 03 00")
            }
            "04" -> legacyFrame("83 F1 13 7F 04 11")
            "14FF00" -> {
                storedDtcCleared = true
                legacyFrame("81 F1 13 54")
            }
            else -> "NO DATA"
        }
    }

    private fun udsEvReply(cmd: String): String {
        val elapsedSec = if (dynamicTelemetry) ((clockMs() - openedAtMs).coerceAtLeast(0L) % 28_000L) / 1000.0 else 0.0
        val wave = sin(elapsedSec * 2.0 * PI / 28.0)
        val socPct = (76.0 - (elapsedSec * 0.08)).coerceIn(20.0, 99.0)
        val packVolts = 358.0 + wave * 6.5
        val packAmps = 22.0 + wave * 65.0 // positive discharge, negative regen
        val speedKmh = if (dynamicTelemetry) sampleDynamicSnapshot().speedKmh else 0.0

        return when (cmd) {
            "0100" -> "NO DATA"
            "1001" -> "7E8 02 50 01"
            "1003" -> "7E8 02 50 03"
            "3E80" -> "7E8 02 7E 00"
            "22F45B" -> "7E8 04 62 F4 5B ${hex2((socPct * 255.0 / 100.0).roundToInt())}"
            "22F490" -> "7E8 04 62 F4 90 F5" // 96% SoH
            "22F491" -> {
                val mv = (packVolts * 10.0).roundToInt().coerceIn(0, 65_535)
                "7E8 05 62 F4 91 ${hex2(mv ushr 8)} ${hex2(mv)}"
            }
            "22F492" -> {
                val da = (packAmps * 10.0).roundToInt().coerceIn(-32_000, 32_000) and 0xFFFF
                "7E8 05 62 F4 92 ${hex2(da ushr 8)} ${hex2(da)}"
            }
            "22F493" -> "7E8 04 62 F4 93 ${hex2(33 + 40)}"
            "22F494" -> "7E8 05 62 F4 94 0F 50" // 3.920V
            "22F495" -> "7E8 05 62 F4 95 0F 32" // 3.890V
            "22F40D" -> "7E8 04 62 F4 0D ${hex2(speedKmh.roundToInt().coerceIn(0, 255))}"
            "22F442" -> "7E8 05 62 F4 42 36 B0" // 14.000V aux
            "22F190" -> formatCan11IsoTpLines("7E8", listOf(0x62, 0xF1, 0x90) + "5YJ3E1EA1PF000123".map { it.code })
            "19020D", "190209" -> if (storedDtcCleared) {
                "7E8 03 59 02 FF"
            } else {
                formatCan11IsoTpLines(
                    "7E8",
                    listOf(0x59, 0x02, 0xFF, 0x0A, 0xA6, 0x13, 0x89, 0xC1, 0x00, 0x00, 0x24)
                )
            }
            "14FFFFFF", "04" -> {
                storedDtcCleared = true
                "7E8 01 54"
            }
            else -> "NO DATA"
        }
    }

    private fun gmAldlReply(cmd: String): String {
        if (cmd == "ALDL_CLEAR" || cmd == "04") {
            storedDtcCleared = true
            return "NO DATA"
        }
        if (cmd != "ALDL_POLL" && cmd != "0100" && cmd != "ALDL_DTC") {
            return "NO DATA"
        }
        val d = if (dynamicTelemetry) sampleDynamicSnapshot() else DynamicDriveState(
            rpm = 850.0, speedKmh = 0.0, ectC = 88.0, iatC = 34.0, oilTempC = 90.0,
            mapKpa = 34.0, mafGs = 3.1, tpsPercent = 11.5, loadPercent = 24.0,
            stftPercent = 0.0, ltftPercent = 2.0, timingDeg = 12.0, voltage = 13.9
        )
        val frame = ByteArray(26)
        frame[0] = 0xF4.toByte()
        frame[1] = (23 + 0x55).toByte() // payload length 23 (mode + 22 data bytes)
        frame[2] = 0x01
        val p = 3
        frame[p + 4] = (d.rpm / 25.0).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 5] = d.speedKmh.roundToInt().coerceIn(0, 255).toByte()
        frame[p + 6] = ((d.ectC + 40.0) / 0.75).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 7] = ((d.iatC + 40.0) / 0.75).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 8] = (d.tpsPercent * 255.0 / 100.0).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 9] = ((d.mapKpa - 10.0) / 0.4).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 10] = (d.voltage * 10.0).roundToInt().coerceIn(0, 255).toByte()
        frame[p + 11] = 102.toByte() // ~0.45V O2
        frame[p + 12] = 32.toByte() // 32 IAC steps
        frame[p + 13] = ((d.timingDeg / 0.35) + 64.0).roundToInt().coerceIn(0, 255).toByte()
        val injRaw = (2.85 / 0.01526).roundToInt().coerceIn(0, 65_535)
        frame[p + 14] = (injRaw ushr 8).toByte()
        frame[p + 15] = (injRaw and 0xFF).toByte()
        frame[p + 16] = 2.toByte() // 0.5 deg knock
        frame[p + 18] = if (storedDtcCleared) 0x00 else 0x01 // GM-13
        frame[p + 19] = if (storedDtcCleared) 0x00 else 0x04 // GM-35
        var sum = 0
        for (i in 0 until frame.size - 1) sum = (sum + (frame[i].toInt() and 0xFF)) and 0xFF
        frame[frame.size - 1] = ((256 - sum) and 0xFF).toByte()
        return "ALDL " + frame.joinToString(" ") { hex2(it.toInt()) }
    }

    private fun j1939Reply(cmd: String): String {
        val d = if (dynamicTelemetry) sampleDynamicSnapshot() else DynamicDriveState(
            rpm = 700.0, speedKmh = 0.0, ectC = 82.0, iatC = 32.0, oilTempC = 86.0,
            mapKpa = 105.0, mafGs = 8.0, tpsPercent = 15.0, loadPercent = 30.0,
            stftPercent = 0.0, ltftPercent = 0.0, timingDeg = 10.0, voltage = 24.4
        )
        return when (cmd) {
            "04F000" -> {
                val rpmRaw = (d.rpm / 0.125).roundToInt().coerceIn(0, 65_535)
                val trqB = (d.loadPercent.roundToInt() + 125).coerceIn(0, 250)
                "18F00400 FF FF ${hex2(trqB)} ${hex2(rpmRaw and 0xFF)} ${hex2(rpmRaw ushr 8)} FF FF FF"
            }
            "EEFE00" -> {
                val ectB = (d.ectC + 40.0).roundToInt().coerceIn(0, 250)
                val oilRaw = ((d.oilTempC + 273.0) / 0.03125).roundToInt().coerceIn(0, 65_535)
                "18FEEE00 ${hex2(ectB)} FF ${hex2(oilRaw and 0xFF)} ${hex2(oilRaw ushr 8)} FF FF FF FF"
            }
            "F1FE00" -> {
                val spdRaw = (d.speedKmh * 256.0).roundToInt().coerceIn(0, 65_535)
                "18FEF100 FF ${hex2(spdRaw and 0xFF)} ${hex2(spdRaw ushr 8)} FF FF FF FF FF"
            }
            "EFFE00" -> "18FEEF00 7D FF FF 6E FF FF FF FF" // Fuel P 500 kPa, Oil P 440 kPa
            "F6FE00" -> {
                val boostB = (d.mapKpa / 2.0).roundToInt().coerceIn(0, 250)
                val iatB = (d.iatC + 40.0).roundToInt().coerceIn(0, 250)
                "18FEF600 FF ${hex2(boostB)} ${hex2(iatB)} FF FF FF FF FF"
            }
            "F7FE00" -> {
                val vRaw = ((24.4) / 0.05).roundToInt()
                "18FEF700 FF FF FF FF ${hex2(vRaw and 0xFF)} ${hex2(vRaw ushr 8)} FF FF"
            }
            "CAFE00" -> if (storedDtcCleared) {
                "18FECA00 00 FF 00 00 00 00 FF FF"
            } else {
                // MIL ON (0x40), SPN 100 (0x64 0x00) FMI 1 (0x01) OC 2
                "18FECA00 40 FF 64 00 01 02 FF FF"
            }
            "CBFE00" -> if (storedDtcCleared) {
                "18FECB00 00 FF 00 00 00 00 FF FF"
            } else {
                "18FECB00 00 FF 6E 00 00 01 FF FF"
            }
            "D3FE00" -> {
                storedDtcCleared = true
                "18E8F900 00 FF FF FF F9 D3 FE 00"
            }
            else -> "NO DATA"
        }
    }

    private fun doipUdsReply(cmd: String): String {
        val d = if (dynamicTelemetry) sampleDynamicSnapshot() else DynamicDriveState(
            rpm = 950.0, speedKmh = 0.0, ectC = 89.0, iatC = 32.0, oilTempC = 92.0,
            mapKpa = 36.0, mafGs = 3.2, tpsPercent = 13.0, loadPercent = 27.0,
            stftPercent = -0.5, ltftPercent = 1.2, timingDeg = 14.0, voltage = 14.2, lambda = 1.0
        )
        return when (cmd) {
            "22F40C" -> {
                val raw = (d.rpm * 4.0).roundToInt().coerceIn(0, 65_535)
                "7E8 05 62 F4 0C ${hex2(raw ushr 8)} ${hex2(raw)}"
            }
            "22F405" -> "7E8 04 62 F4 05 ${hex2((d.ectC + 40.0).roundToInt())}"
            "22F190" -> formatCan11IsoTpLines("7E8", listOf(0x62, 0xF1, 0x90) + "WBA8E9C50GK001340".map { it.code })
            else -> udsEvReply(cmd)
        }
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
        val voltage: Double,
        val lambda: Double = 1.0
    )

    private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
        if (edge1 <= edge0) return if (x >= edge1) 1.0 else 0.0
        val u = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
        return u * u * (3.0 - 2.0 * u)
    }

    private fun smoothPulse(
        t: Double,
        riseStart: Double,
        riseEnd: Double,
        fallStart: Double,
        fallEnd: Double
    ): Double = smoothstep(riseStart, riseEnd, t) * (1.0 - smoothstep(fallStart, fallEnd, t))

    private fun sampleDynamicSnapshot(): DynamicDriveState {
        val elapsedMs = (clockMs() - openedAtMs).coerceAtLeast(0L)
        val t = (elapsedMs % 28_000L) / 1000.0
        val phase = 2.0 * PI * t / 28.0

        val accel = smoothPulse(t, 2.5, 6.0, 13.0, 16.5)
        val cruise = smoothPulse(t, 12.5, 16.0, 20.5, 25.5)
        val speedEnv = smoothPulse(t, 2.5, 13.5, 20.0, 26.5)
        val shift1Dip = exp(-((t - 7.3) / 0.55) * ((t - 7.3) / 0.55)) * 880.0
        val shift2Dip = exp(-((t - 11.1) / 0.55) * ((t - 11.1) / 0.55)) * 720.0

        return DynamicDriveState(
            rpm = (760.0 + accel * 2850.0 + cruise * 1650.0 - shift1Dip - shift2Dip + sin(phase * 7.0) * 24.0)
                .coerceAtLeast(700.0),
            speedKmh = (speedEnv * 92.0 + cruise * sin(phase * 4.0) * 1.6)
                .coerceAtLeast(0.0),
            ectC = 86.5 + 4.0 * smoothPulse(t, 3.0, 15.0, 21.0, 27.5),
            iatC = 33.0 + 3.0 * smoothPulse(t, 4.0, 16.0, 21.0, 27.5),
            oilTempC = 89.5 + 5.0 * smoothPulse(t, 4.0, 17.0, 21.5, 27.5),
            mapKpa = 31.0 + accel * 64.0 + cruise * 18.0 + sin(phase * 5.0) * 2.0,
            mafGs = 2.9 + accel * 40.0 + cruise * 13.5 + sin(phase * 6.0) * 0.6,
            tpsPercent = 11.5 + accel * 48.0 + cruise * 14.0 + sin(phase * 4.0) * 2.2,
            loadPercent = 24.0 + accel * 54.0 + cruise * 15.0 + sin(phase * 5.0) * 2.5,
            stftPercent = -0.8 - accel * 2.2 + cruise * 1.6 + sin(phase * 4.0) * 1.4,
            ltftPercent = 2.8 + 0.6 * sin(phase),
            timingDeg = 12.0 + accel * 16.0 + cruise * 18.0 + sin(phase * 5.0) * 1.2,
            voltage = 14.15 + 0.18 * smoothPulse(t, 2.5, 7.0, 20.0, 26.5) + 0.03 * sin(phase * 3.0),
            lambda = (1.0 - accel * 0.14 + (1.0 - accel - cruise).coerceAtLeast(0.0) * 0.02 + sin(phase * 6.0) * 0.015)
                .coerceIn(0.75, 1.15)
        )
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
                0x24 -> listOf(0x80, 0x00, 0x80, 0x00)
                0x32 -> listOf(0xFF, 0xF0)
                0x42 -> listOf(0x37, 0x78)
                0x44 -> listOf(0x80, 0x00)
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
            0x24 -> {
                val eqRaw = (d.lambda * 65536.0 / 2.0).roundToInt().coerceIn(0, 65_535)
                listOf((eqRaw ushr 8) and 0xFF, eqRaw and 0xFF, 0x80, 0x00)
            }
            0x32 -> listOf(0xFF, 0xF0)
            0x42 -> {
                val mv = (d.voltage * 1000.0).roundToInt().coerceIn(0, 65_535)
                listOf((mv ushr 8) and 0xFF, mv and 0xFF)
            }
            0x44 -> {
                val eqRaw = (d.lambda * 65536.0 / 2.0).roundToInt().coerceIn(0, 65_535)
                listOf((eqRaw ushr 8) and 0xFF, eqRaw and 0xFF)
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

package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameDecoder
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameSnapshot
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.UdsAndZevEngine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessDecoder
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessReport
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.EcuInfoRecord
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.IptCounter
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.VehicleInfoDecoder
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class TcmScanStatus {
    RESPONDED,
    NO_RESPONSE,
    UNSUPPORTED_BUS
}

data class TcmScanResult(
    val status: TcmScanStatus,
    val targetRequestHeader: String?,
    val expectedResponseHeader: String?,
    val respondingEcus: List<String>,
    val stored: List<DtcRecord>,
    val pending: List<DtcRecord>,
    val permanent: List<DtcRecord>,
    val usedUdsFallback: Boolean,
    val modeNotes: List<String>,
    val scannedAtMs: Long
) {
    val allCodes: List<DtcRecord>
        get() = stored + pending + permanent

    val totalCount: Int
        get() = stored.size + pending.size + permanent.size
}

data class DtcScanResult(
    val stored: List<DtcRecord>,
    val pending: List<DtcRecord>,
    val permanent: List<DtcRecord>,
    val milOn: Boolean?,
    val ecuReportedDtcCount: Int?,
    val modeNotes: List<String>,
    val scannedAtMs: Long
) {
    val allCodes: List<DtcRecord>
        get() = stored + pending + permanent

    val totalCount: Int
        get() = stored.size + pending.size + permanent.size
}

data class ClearDtcResult(
    val clearedAtMs: Long,
    val respondingEcus: List<String>
)

data class Mode06Result(
    val supportedMids: Set<Int>,
    val tests: List<OnBoardMonitorTest>,
    val queriedAtMs: Long
)

data class Mode05Result(
    val tests: List<O2MonitorResult>,
    val note: String?,
    val queriedAtMs: Long
)

data class VehicleInfoResult(
    val vin: String?,
    val vinEcu: String?,
    val calibrationIds: List<EcuInfoRecord>,
    val cvns: List<EcuInfoRecord>,
    val ecuNames: List<EcuInfoRecord>,
    val queriedAtMs: Long,
    val obdStandard: String? = null,
    val fuelType: String? = null,
    val iptCounters: List<IptCounter> = emptyList()
) {
    val summaryCalibrationId: String?
        get() = calibrationIds.firstOrNull()?.values?.firstOrNull()

    val summaryCvn: String?
        get() = cvns.firstOrNull()?.values?.firstOrNull()
}

/**
 * Pure-Kotlin orchestrator for on-demand OBD-II diagnostic services (Modes 01/02/03/04/05/06/07/09/0A).
 * Serializes through [Elm327Session.withPollingSuspended] so live telemetry polling never collides with scans.
 */
class DiagnosticService(
    private val session: Elm327Session,
    private val protocolFamily: ProtocolFamily,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val clearSettleDelayMs: Long = 250L,
    private val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    private val customAdx: AdxProfile? = null,
    private val customInitCommands: List<String> = emptyList(),
    private val negotiatedInitCommands: List<String> = emptyList()
) {
    suspend fun scanDtcs(): ObdOutcome<DtcScanResult> = session.withPollingSuspended {
        val now = clockMs()
        when (vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> return@withPollingSuspended scanAldlDtcs(now)
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY -> return@withPollingSuspended scanJ1939Dtcs(now)
            VehicleProtocolProfile.UDS_EV_ZEVON_UDS,
            VehicleProtocolProfile.DOIP_ETHERNET_UDS -> return@withPollingSuspended scanUdsDtcs(now)
            else -> Unit
        }

        val notes = mutableListOf<String>()

        var stored = emptyList<DtcRecord>()
        var pending = emptyList<DtcRecord>()
        var permanent = emptyList<DtcRecord>()
        var succeededModes = 0
        var lastError: ObdOutcome<Nothing>? = null

        when (val res03 = queryMessages("03", requestedService = 0x03)) {
            is ObdOutcome.Success -> {
                stored = DtcDecoder.decodeModeResponse(res03.value, DtcStatus.STORED, protocolFamily, now)
                succeededModes++
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res03
            is ObdOutcome.NoData -> succeededModes++
            is ObdOutcome.Timeout -> if (!res03.resynced) return@withPollingSuspended res03 else {
                lastError = res03
                notes += "Mode 03 timed out."
            }
            is ObdOutcome.AdapterError, is ObdOutcome.NegativeResponse, is ObdOutcome.ParseFailure -> {
                lastError = res03
                notes += "Mode 03 unavailable: ${describeOutcomeFailure(res03)}."
            }
        }

        when (val res07 = queryMessages("07", requestedService = 0x07)) {
            is ObdOutcome.Success -> {
                pending = DtcDecoder.decodeModeResponse(res07.value, DtcStatus.PENDING, protocolFamily, now)
                succeededModes++
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res07
            is ObdOutcome.NoData -> succeededModes++
            is ObdOutcome.NegativeResponse -> {
                succeededModes++
                notes += "Mode 07 (Pending) not supported by ECU."
            }
            is ObdOutcome.Timeout -> if (!res07.resynced) return@withPollingSuspended res07 else {
                notes += "Mode 07 timed out."
            }
            else -> notes += "Mode 07 unavailable: ${describeOutcomeFailure(res07)}."
        }

        when (val res0A = queryMessages("0A", requestedService = 0x0A)) {
            is ObdOutcome.Success -> {
                permanent = DtcDecoder.decodeModeResponse(res0A.value, DtcStatus.PERMANENT, protocolFamily, now)
                succeededModes++
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res0A
            is ObdOutcome.NoData -> succeededModes++
            is ObdOutcome.NegativeResponse -> {
                succeededModes++
                notes += "Mode 0A (Permanent) not supported by this ECU (SAE J1979 pre-2010)."
            }
            is ObdOutcome.Timeout -> if (!res0A.resynced) return@withPollingSuspended res0A else {
                notes += "Mode 0A timed out."
            }
            else -> notes += "Mode 0A unavailable: ${describeOutcomeFailure(res0A)}."
        }

        if (succeededModes == 0 && lastError != null) {
            if (vehicleProfile.group == com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup.JOBD_JAPAN) {
                return@withPollingSuspended scanJobdLegacyDtcs(now, notes)
            }
            return@withPollingSuspended lastError
        }

        if (stored.isEmpty() && vehicleProfile.group == com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup.JOBD_JAPAN) {
            val jobdFallback = scanJobdLegacyDtcs(now, notes)
            if (jobdFallback is ObdOutcome.Success && jobdFallback.value.stored.isNotEmpty()) {
                stored = jobdFallback.value.stored
            }
        }

        var milOn: Boolean? = null
        var ecuDtcCount: Int? = null
        val milOutcome = queryMessages("0101", requestedService = 0x01)
        if (milOutcome is ObdOutcome.Success) {
            val readiness = ReadinessDecoder.decode(milOutcome.value, expectedPid = 0x01)
            if (readiness != null) {
                milOn = readiness.milOn
                ecuDtcCount = readiness.confirmedDtcCount
            }
        } else if (milOutcome is ObdOutcome.TransportFailure) {
            return@withPollingSuspended milOutcome
        }

        ObdOutcome.Success(
            DtcScanResult(
                stored = stored,
                pending = pending,
                permanent = permanent,
                milOn = milOn,
                ecuReportedDtcCount = ecuDtcCount,
                modeNotes = notes,
                scannedAtMs = now
            )
        )
    }

    suspend fun clearDtcs(): ObdOutcome<ClearDtcResult> = session.withPollingSuspended {
        val clearCmd = when (vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> "ALDL_CLEAR"
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY -> J1939Decoder.requestPgnCommand(J1939Decoder.PGN_DM11)
            VehicleProtocolProfile.UDS_EV_ZEVON_UDS,
            VehicleProtocolProfile.DOIP_ETHERNET_UDS -> UdsAndZevEngine.CLEAR_DTC_CMD
            else -> "04"
        }
        val rawOutcome = session.executeRaw(clearCmd, timeoutMs = 6_000L)
        if (rawOutcome !is ObdOutcome.Success) {
            @Suppress("UNCHECKED_CAST")
            return@withPollingSuspended rawOutcome as ObdOutcome<ClearDtcResult>
        }

        val lines = ElmResponseNormalizer.normalizeLines(rawOutcome.value, clearCmd)
        ElmResponseNormalizer.classifyAdapterError(lines, rawOutcome.value)?.let { err ->
            if (vehicleProfile.group == com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup.JOBD_JAPAN && clearCmd == "04") {
                val jobdClear = session.executeRaw("14", timeoutMs = 6_000L)
                if (jobdClear is ObdOutcome.Success) {
                    return@withPollingSuspended ObdOutcome.Success(ClearDtcResult(clockMs(), listOf("JOBD-ECU")))
                }
            }
            return@withPollingSuspended err
        }

        val messages = IsoTpReassembler.parseAndReassemble(lines, protocolFamily)
        val positiveEcus = messages
            .filter {
                val sid = it.payload.firstOrNull()?.toInt()?.and(0xFF)
                sid == 0x44 || sid == 0x54
            }
            .map { it.ecuAddress }
            .distinct()

        if (positiveEcus.isNotEmpty() ||
            vehicleProfile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER ||
            vehicleProfile == VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY
        ) {
            if (clearSettleDelayMs > 0L) {
                delay(clearSettleDelayMs)
            }
            return@withPollingSuspended ObdOutcome.Success(
                ClearDtcResult(
                    clearedAtMs = clockMs(),
                    respondingEcus = positiveEcus.ifEmpty { listOf(vehicleProfile.dtcModeLabel()) }
                )
            )
        }

        val expectedClearSid = if (clearCmd.startsWith("14")) 0x14 else 0x04
        IsoTpReassembler.extractNegativeResponse(messages, requestedService = expectedClearSid)?.let { nrc ->
            return@withPollingSuspended nrc
        }

        // Some legacy adapters return bare OK without echoing 44.
        if (lines.any { it.equals("OK", ignoreCase = true) }) {
            return@withPollingSuspended ObdOutcome.Success(
                ClearDtcResult(
                    clearedAtMs = clockMs(),
                    respondingEcus = emptyList()
                )
            )
        }

        ObdOutcome.ParseFailure("ECU did not acknowledge Mode 04 clear command", rawOutcome.value)
    }

    suspend fun readFreezeFrame(frameIndex: Int = 0): ObdOutcome<FreezeFrameSnapshot> =
        session.withPollingSuspended {
            val now = clockMs()
            val frameHex = (frameIndex and 0xFF).toString(16).uppercase().padStart(2, '0')
            var triggerDtc: Pair<String, String>? = null

            when (val dtcOutcome = queryMessages("0202$frameHex", requestedService = 0x02)) {
                is ObdOutcome.Success -> {
                    triggerDtc = FreezeFrameDecoder.decodeTriggerDtc(dtcOutcome.value, expectedFrame = frameIndex)
                }
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended dtcOutcome
                is ObdOutcome.Timeout -> if (!dtcOutcome.resynced) return@withPollingSuspended dtcOutcome
                is ObdOutcome.NegativeResponse -> return@withPollingSuspended dtcOutcome
                else -> Unit
            }

            val candidatePids = discoverFreezeFramePids(frameIndex, frameHex)
                ?: return@withPollingSuspended ObdOutcome.TransportFailure("Transport closed while probing freeze frame PIDs")

            val pidsToRead = if (candidatePids.isNotEmpty()) {
                candidatePids
                    .filter { it != 0x02 && PidCatalog.find(it) != null }
                    .take(24)
            } else {
                DEFAULT_FREEZE_FRAME_PIDS
            }

            val readings = mutableListOf<DecodedPidReading>()
            var ecuAddress = triggerDtc?.first ?: "7E8"

            for (pid in pidsToRead) {
                val pidHex = (pid and 0xFF).toString(16).uppercase().padStart(2, '0')
                when (val outcome = queryMessages("02$pidHex$frameHex", requestedService = 0x02, timeoutMs = 4_000L)) {
                    is ObdOutcome.Success -> {
                        val decoded = FreezeFrameDecoder.decodePid(pid, frameIndex, outcome.value, now)
                        if (decoded.isNotEmpty()) {
                            if (ecuAddress == "7E8" && decoded.first().ecuAddress.isNotBlank()) {
                                ecuAddress = decoded.first().ecuAddress
                            }
                            readings += decoded
                        }
                    }
                    is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended outcome
                    is ObdOutcome.Timeout -> if (!outcome.resynced) return@withPollingSuspended outcome
                    else -> Unit
                }
            }

            if (triggerDtc == null && readings.isEmpty()) {
                return@withPollingSuspended ObdOutcome.NoData("No freeze frame recorded for frame $frameIndex")
            }

            ObdOutcome.Success(
                FreezeFrameSnapshot(
                    frameIndex = frameIndex,
                    triggerDtc = triggerDtc?.second,
                    ecuAddress = ecuAddress,
                    readings = readings
                )
            )
        }

    suspend fun readReadiness(thisDriveCycle: Boolean = false): ObdOutcome<ReadinessReport> =
        session.withPollingSuspended {
            val expectedPid = if (thisDriveCycle) 0x41 else 0x01
            val cmd = if (thisDriveCycle) "0141" else "0101"
            when (val res = queryMessages(cmd, requestedService = 0x01)) {
                is ObdOutcome.Success -> {
                    val decoded = ReadinessDecoder.decode(res.value, expectedPid = expectedPid)
                    if (decoded != null) {
                        ObdOutcome.Success(decoded)
                    } else {
                        ObdOutcome.ParseFailure("Missing readiness bitmap in Mode 01 response", "")
                    }
                }
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    res as ObdOutcome<ReadinessReport>
                }
            }
        }

    suspend fun readOnBoardMonitors(): ObdOutcome<Mode06Result> = session.withPollingSuspended {
        val now = clockMs()
        val supportedMids = linkedSetOf<Int>()
        var anyBitmapResponse = false
        var firstFailure: ObdOutcome<Nothing>? = null

        var base = 0x00
        while (base <= 0xE0) {
            val cmd = "06${base.toString(16).uppercase().padStart(2, '0')}"
            when (val res = queryMessages(cmd, requestedService = 0x06, timeoutMs = 5_000L)) {
                is ObdOutcome.Success -> {
                    anyBitmapResponse = true
                    val block = SupportedPidDecoder.decodeBitmap(
                        messages = res.value,
                        expectedResponseMode = 0x46,
                        blockBasePid = base
                    )
                    supportedMids += block.supportedPids
                    if (!block.hasNextBlock) break
                    base += 0x20
                }
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res else {
                    if (firstFailure == null) firstFailure = res
                    break
                }
                is ObdOutcome.NoData, is ObdOutcome.AdapterError, is ObdOutcome.NegativeResponse, is ObdOutcome.ParseFailure -> {
                    if (firstFailure == null) firstFailure = res
                    break
                }
            }
        }

        val queryMids = supportedMids
            .filter { it % 0x20 != 0 }
            .ifEmpty { if (anyBitmapResponse) emptyList() else FALLBACK_MODE06_MIDS }

        val decodeMode06: (List<EcuMessage>) -> List<OnBoardMonitorTest> = { msgs ->
            if (protocolFamily == ProtocolFamily.LEGACY) {
                Mode06Decoder.decodeLegacy(msgs)
            } else {
                Mode06Decoder.decode(msgs)
            }
        }

        val collectedTests = mutableListOf<OnBoardMonitorTest>()
        for (mid in queryMids.take(24)) {
            val cmd = "06${mid.toString(16).uppercase().padStart(2, '0')}"
            when (val res = queryMessages(cmd, requestedService = 0x06, timeoutMs = 5_000L)) {
                is ObdOutcome.Success -> collectedTests += decodeMode06(res.value)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }

        // Some ECUs advertise Catalyst/Misfire MIDs differently or omit block link bits; probe common MIDs once if empty.
        if (collectedTests.isEmpty() && anyBitmapResponse) {
            for (mid in FALLBACK_MODE06_MIDS) {
                if (mid in queryMids) continue
                val cmd = "06${mid.toString(16).uppercase().padStart(2, '0')}"
                when (val res = queryMessages(cmd, requestedService = 0x06, timeoutMs = 4_000L)) {
                    is ObdOutcome.Success -> collectedTests += decodeMode06(res.value)
                    is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                    is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                    else -> Unit
                }
            }
        }

        if (collectedTests.isEmpty() && !anyBitmapResponse && firstFailure != null) {
            return@withPollingSuspended firstFailure
        }

        ObdOutcome.Success(
            Mode06Result(
                supportedMids = supportedMids,
                tests = collectedTests,
                queriedAtMs = now
            )
        )
    }

    suspend fun readO2MonitorTests(): ObdOutcome<Mode05Result> = session.withPollingSuspended {
        val now = clockMs()
        if (protocolFamily == ProtocolFamily.CAN_11BIT || protocolFamily == ProtocolFamily.CAN_29BIT) {
            return@withPollingSuspended ObdOutcome.Success(
                Mode05Result(
                    tests = emptyList(),
                    note = "Mode 05 applies only to non-CAN legacy buses (ISO 9141 / KWP2000). On CAN vehicles, inspect O2 monitors under Mode 06 (On-Board Monitors).",
                    queriedAtMs = now
                )
            )
        }

        // Discover present O2 sensors via PID 0113 when supported, defaulting to Sensor 1 (0x01).
        val sensorIds = mutableListOf<Int>()
        when (val res0113 = queryMessages("0113", requestedService = 0x01, timeoutMs = 3_000L)) {
            is ObdOutcome.Success -> {
                val mask = res0113.value
                    .firstOrNull { it.payload.size >= 3 && (it.payload[0].toInt() and 0xFF) == 0x41 && (it.payload[1].toInt() and 0xFF) == 0x13 }
                    ?.let { it.payload[2].toInt() and 0xFF } ?: 0
                for (bit in 0..7) {
                    if ((mask and (1 shl bit)) != 0) {
                        sensorIds += 1 shl bit
                    }
                }
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res0113
            is ObdOutcome.Timeout -> if (!res0113.resynced) return@withPollingSuspended res0113
            else -> Unit
        }
        val targetSensors = sensorIds.take(4).ifEmpty { listOf(0x01) }

        val results = mutableListOf<O2MonitorResult>()
        for (sensor in targetSensors) {
            val sensorHex = sensor.toString(16).uppercase().padStart(2, '0')
            for (tid in 0x01..0x0A) {
                val tidHex = tid.toString(16).uppercase().padStart(2, '0')
                val cmd = "05$tidHex$sensorHex"
                when (val res = queryMessages(cmd, requestedService = 0x05, timeoutMs = 4_000L)) {
                    is ObdOutcome.Success -> results += Mode05Decoder.decode(res.value)
                    is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                    is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                    else -> Unit
                }
            }
        }

        ObdOutcome.Success(
            Mode05Result(
                tests = results,
                note = if (results.isEmpty()) "No legacy Mode 05 O2 sensor test IDs returned by ECU." else null,
                queriedAtMs = now
            )
        )
    }

    suspend fun readVehicleInfo(): ObdOutcome<VehicleInfoResult> = session.withPollingSuspended {
        val now = clockMs()
        var supportedInfoTypes: Set<Int>? = null
        when (val res0900 = queryMessages("0900", requestedService = 0x09, timeoutMs = 5_000L)) {
            is ObdOutcome.Success -> {
                supportedInfoTypes = SupportedPidDecoder.decodeBitmap(
                    messages = res0900.value,
                    expectedResponseMode = 0x49,
                    blockBasePid = 0x00
                ).supportedPids
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res0900
            is ObdOutcome.Timeout -> if (!res0900.resynced) return@withPollingSuspended res0900
            else -> Unit
        }

        fun shouldQuery(infoType: Int): Boolean =
            supportedInfoTypes == null || infoType in supportedInfoTypes

        var vinPair: Pair<String, String>? = null
        if (shouldQuery(0x02)) {
            when (val res = queryMessages("0902", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> vinPair = VehicleInfoDecoder.decodeVin(res.value)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }
        if (vinPair == null && (vehicleProfile == VehicleProtocolProfile.UDS_EV_ZEVON_UDS || vehicleProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS)) {
            when (val res = queryMessages("22F190", requestedService = 0x22, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> {
                    res.value.firstOrNull {
                        it.payload.size >= 20 &&
                            (it.payload[0].toInt() and 0xFF) == 0x62 &&
                            (it.payload[1].toInt() and 0xFF) == 0xF1 &&
                            (it.payload[2].toInt() and 0xFF) == 0x90
                    }?.let { msg ->
                        val vinStr = msg.payload.copyOfRange(3, 20).toString(Charsets.US_ASCII).trim('\u0000', ' ')
                        if (vinStr.length == 17) vinPair = msg.ecuAddress to vinStr
                    }
                }
                else -> Unit
            }
        }

        var calIds = emptyList<EcuInfoRecord>()
        if (shouldQuery(0x04)) {
            when (val res = queryMessages("0904", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> calIds = VehicleInfoDecoder.decodeCalibrationIds(res.value)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }

        var cvns = emptyList<EcuInfoRecord>()
        if (shouldQuery(0x06)) {
            when (val res = queryMessages("0906", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> cvns = VehicleInfoDecoder.decodeCvns(res.value)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }

        var ecuNames = emptyList<EcuInfoRecord>()
        if (shouldQuery(0x0A)) {
            when (val res = queryMessages("090A", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> ecuNames = VehicleInfoDecoder.decodeEcuNames(res.value)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }

        var iptCounters = emptyList<IptCounter>()
        if (supportedInfoTypes != null && 0x08 in supportedInfoTypes) {
            when (val res = queryMessages("0908", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> iptCounters = VehicleInfoDecoder.decodeInUsePerformanceTracking(res.value, 0x08)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        } else if (supportedInfoTypes != null && 0x0B in supportedInfoTypes) {
            when (val res = queryMessages("090B", requestedService = 0x09, timeoutMs = 6_000L)) {
                is ObdOutcome.Success -> iptCounters = VehicleInfoDecoder.decodeInUsePerformanceTracking(res.value, 0x0B)
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
                is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
                else -> Unit
            }
        }

        var obdStandard: String? = null
        when (val res = queryMessages("011C", requestedService = 0x01, timeoutMs = 4_000L)) {
            is ObdOutcome.Success -> obdStandard = VehicleInfoDecoder.decodeObdStandard(res.value)
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
            is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
            else -> Unit
        }

        var fuelType: String? = null
        when (val res = queryMessages("0151", requestedService = 0x01, timeoutMs = 4_000L)) {
            is ObdOutcome.Success -> fuelType = VehicleInfoDecoder.decodeFuelType(res.value)
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res
            is ObdOutcome.Timeout -> if (!res.resynced) return@withPollingSuspended res
            else -> Unit
        }

        ObdOutcome.Success(
            VehicleInfoResult(
                vin = vinPair?.second,
                vinEcu = vinPair?.first,
                calibrationIds = calIds,
                cvns = cvns,
                ecuNames = ecuNames,
                queriedAtMs = now,
                obdStandard = obdStandard,
                fuelType = fuelType,
                iptCounters = iptCounters
            )
        )
    }

    /**
     * Read-only physical TCM scan on CAN buses (`7E1 -> 7E9` for 11-bit CAN, `18DA18F1 -> 18DAF118` for 29-bit CAN).
     * Never enters programming/extended sessions, never requests SecurityAccess, never executes routines,
     * and always restores the default ECM/profile header before releasing the session lock.
     */
    suspend fun scanTcmReadOnly(): ObdOutcome<TcmScanResult> = session.withPollingSuspended {
        val now = clockMs()
        val isNonCanProfile = vehicleProfile == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER ||
            vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT ||
            vehicleProfile == VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY ||
            vehicleProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
        if (isNonCanProfile || (protocolFamily != ProtocolFamily.CAN_11BIT && protocolFamily != ProtocolFamily.CAN_29BIT)) {
            return@withPollingSuspended ObdOutcome.Success(
                TcmScanResult(
                    status = TcmScanStatus.UNSUPPORTED_BUS,
                    targetRequestHeader = null,
                    expectedResponseHeader = null,
                    respondingEcus = emptyList(),
                    stored = emptyList(),
                    pending = emptyList(),
                    permanent = emptyList(),
                    usedUdsFallback = false,
                    modeNotes = listOf(
                        "Direct physical TCM scan requires ISO 15765-4 CAN (11-bit or 29-bit). " +
                            "Non-CAN K-Line/J1850/ALDL/J1939/DoIP buses were not probed."
                    ),
                    scannedAtMs = now
                )
            )
        }

        val (requestHeader, expectedResponseHeader, setupCommands) = if (protocolFamily == ProtocolFamily.CAN_29BIT) {
            Triple("18DA18F1", "18DAF118", listOf("ATCP18", "ATSHDA18F1"))
        } else {
            Triple("7E1", "7E9", listOf("ATSH7E1"))
        }

        val notes = mutableListOf<String>()
        var headerTouched = false
        try {
            for (setupCmd in setupCommands) {
                when (val setupOutcome = session.executeRaw(setupCmd, timeoutMs = 3_000L)) {
                    is ObdOutcome.TransportFailure -> return@withPollingSuspended setupOutcome
                    is ObdOutcome.Timeout -> {
                        headerTouched = true
                        if (!setupOutcome.resynced) return@withPollingSuspended setupOutcome
                        notes += "Adapter timed out configuring $setupCmd."
                        return@withPollingSuspended ObdOutcome.Success(
                            TcmScanResult(
                                status = TcmScanStatus.NO_RESPONSE,
                                targetRequestHeader = requestHeader,
                                expectedResponseHeader = expectedResponseHeader,
                                respondingEcus = emptyList(),
                                stored = emptyList(),
                                pending = emptyList(),
                                permanent = emptyList(),
                                usedUdsFallback = false,
                                modeNotes = notes,
                                scannedAtMs = now
                            )
                        )
                    }
                    is ObdOutcome.Success -> {
                        headerTouched = true
                        val lines = ElmResponseNormalizer.normalizeLines(setupOutcome.value, setupCmd)
                        val err = ElmResponseNormalizer.classifyAdapterError(lines, setupOutcome.value)
                        if (err != null && !lines.any { it.equals("OK", ignoreCase = true) }) {
                            notes += "Adapter rejected $setupCmd."
                            return@withPollingSuspended ObdOutcome.Success(
                                TcmScanResult(
                                    status = TcmScanStatus.NO_RESPONSE,
                                    targetRequestHeader = requestHeader,
                                    expectedResponseHeader = expectedResponseHeader,
                                    respondingEcus = emptyList(),
                                    stored = emptyList(),
                                    pending = emptyList(),
                                    permanent = emptyList(),
                                    usedUdsFallback = false,
                                    modeNotes = notes,
                                    scannedAtMs = now
                                )
                            )
                        }
                    }
                    else -> Unit
                }
            }

            val stored = mutableListOf<DtcRecord>()
            val pending = mutableListOf<DtcRecord>()
            val permanent = mutableListOf<DtcRecord>()
            val respondingEcus = linkedSetOf<String>()
            var tcmResponded = false
            var obdModeResponded = false
            var usedUdsFallback = false
            var sawNonTcmWarning = false

            fun filterTcm(messages: List<EcuMessage>): List<EcuMessage> {
                val exact = messages.filter { it.ecuAddress.equals(expectedResponseHeader, ignoreCase = true) }
                if (exact.isNotEmpty()) return exact
                val otherConcrete = messages.filter { it.ecuAddress != "DEFAULT" && it.ecuAddress.isNotBlank() }
                if (otherConcrete.isNotEmpty()) {
                    if (!sawNonTcmWarning) {
                        sawNonTcmWarning = true
                        val others = otherConcrete.map { it.ecuAddress }.distinct().joinToString(", ")
                        notes += "Received frames from $others instead of $expectedResponseHeader (adapter may have ignored ATSH)."
                    }
                    return emptyList()
                }
                return messages
            }

            val modeQueries = listOf(
                Triple("03", 0x03, DtcStatus.STORED),
                Triple("07", 0x07, DtcStatus.PENDING),
                Triple("0A", 0x0A, DtcStatus.PERMANENT)
            )
            for ((cmd, reqSid, status) in modeQueries) {
                val outcome = queryMessages(cmd, requestedService = reqSid, timeoutMs = 4_500L)
                when (outcome) {
                    is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable ->
                        return@withPollingSuspended outcome
                    is ObdOutcome.Timeout -> if (!outcome.resynced) {
                        return@withPollingSuspended outcome
                    } else {
                        notes += "Mode $cmd timed out."
                    }
                    is ObdOutcome.Success -> {
                        val expectedPosSid = (reqSid + 0x40) and 0xFF
                        val tcmMessages = filterTcm(outcome.value)
                            .filter { it.payload.isNotEmpty() && (it.payload[0].toInt() and 0xFF) == expectedPosSid }
                        if (tcmMessages.isNotEmpty()) {
                            tcmResponded = true
                            obdModeResponded = true
                            tcmMessages.forEach { msg -> respondingEcus += msg.ecuAddress }
                            val decoded = DtcDecoder.decodeModeResponse(tcmMessages, status, protocolFamily, now)
                            when (status) {
                                DtcStatus.STORED -> stored += decoded
                                DtcStatus.PENDING -> pending += decoded
                                DtcStatus.PERMANENT -> permanent += decoded
                            }
                        }
                    }
                    else -> Unit
                }
            }

            val seenKeys = (stored + pending + permanent)
                .map { it.ecuAddress.uppercase() to it.code.substringBefore('-').uppercase() }
                .toMutableSet()

            // Always try safe Default-Session UDS 0x19 02 so TCMs that disable generic Mode 03 or add UDS-only faults are covered.
            val (udsCmd, udsOutcome) = queryUdsDtcsWithMaskFallback(timeoutMs = 4_500L, notes = notes)
            when (udsOutcome) {
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable ->
                    return@withPollingSuspended udsOutcome
                is ObdOutcome.Timeout -> if (!udsOutcome.resynced) {
                    return@withPollingSuspended udsOutcome
                } else {
                    notes += "UDS $udsCmd timed out."
                }
                is ObdOutcome.NegativeResponse -> {
                    if (udsOutcome.ecuAddress.equals(expectedResponseHeader, ignoreCase = true) ||
                        udsOutcome.ecuAddress == "DEFAULT"
                    ) {
                        tcmResponded = true
                        respondingEcus += udsOutcome.ecuAddress
                        notes += "TCM rejected UDS $udsCmd: ${udsOutcome.description}."
                    }
                }
                is ObdOutcome.Success -> {
                    val tcmMessages = filterTcm(udsOutcome.value)
                        .filter {
                            it.payload.size >= 3 &&
                                (it.payload[0].toInt() and 0xFF) == 0x59 &&
                                (it.payload[1].toInt() and 0xFF) == 0x02
                        }
                    if (tcmMessages.isNotEmpty()) {
                        tcmResponded = true
                        usedUdsFallback = true
                        tcmMessages.forEach { msg -> respondingEcus += msg.ecuAddress }
                        val decoded = UdsAndZevEngine.decodeUdsDtcs(tcmMessages, now)
                        for (rec in decoded.records) {
                            val key = rec.ecuAddress.uppercase() to rec.code.substringBefore('-').uppercase()
                            if (seenKeys.add(key)) {
                                if (rec.status == DtcStatus.PENDING) {
                                    pending += rec
                                } else {
                                    stored += rec
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }

            if (obdModeResponded && usedUdsFallback) {
                notes += "Queried TCM via Mode 03/07/0A and Default-Session UDS $udsCmd (read-only)."
            } else if (usedUdsFallback) {
                notes += "Queried TCM via Default-Session UDS $udsCmd (read-only)."
            } else if (obdModeResponded) {
                notes += "Queried TCM via physical OBD-II Mode 03/07/0A (read-only)."
            } else if (!tcmResponded && !sawNonTcmWarning) {
                notes += "No response from physical TCM $expectedResponseHeader. " +
                    "Transmission telemetry/DTCs may be integrated in ECM, manual transmission, behind SGW/MS-CAN, or use another OEM header."
            }

            ObdOutcome.Success(
                TcmScanResult(
                    status = if (tcmResponded) TcmScanStatus.RESPONDED else TcmScanStatus.NO_RESPONSE,
                    targetRequestHeader = requestHeader,
                    expectedResponseHeader = expectedResponseHeader,
                    respondingEcus = respondingEcus.toList(),
                    stored = stored,
                    pending = pending,
                    permanent = permanent,
                    usedUdsFallback = usedUdsFallback,
                    modeNotes = notes.distinct(),
                    scannedAtMs = now
                )
            )
        } finally {
            if (headerTouched) {
                withContext(NonCancellable) {
                    restoreDefaultElmHeader(
                        session = session,
                        protocolFamily = protocolFamily,
                        vehicleProfile = vehicleProfile,
                        customInitCommands = customInitCommands,
                        timeoutMs = 3_000L,
                        negotiatedInitCommands = negotiatedInitCommands
                    )
                }
            }
        }
    }

    private suspend fun scanJobdLegacyDtcs(now: Long, notes: MutableList<String>): ObdOutcome<DtcScanResult> {
        val stored = mutableListOf<DtcRecord>()
        when (val res13 = queryMessages("13", requestedService = 0x13)) {
            is ObdOutcome.Success -> stored += JobdMode21Engine.decodeJobdDtcs(0x13, res13.value, now)
            is ObdOutcome.TransportFailure -> return res13
            else -> Unit
        }
        if (stored.isEmpty()) {
            when (val res18 = queryMessages("1800FF00", requestedService = 0x18)) {
                is ObdOutcome.Success -> stored += JobdMode21Engine.decodeJobdDtcs(0x18, res18.value, now)
                is ObdOutcome.TransportFailure -> return res18
                else -> Unit
            }
        }
        notes += "Scanned JOBD K-Line legacy fault modes (Mode 13 / 18)."
        return ObdOutcome.Success(
            DtcScanResult(
                stored = stored,
                pending = emptyList(),
                permanent = emptyList(),
                milOn = stored.isNotEmpty(),
                ecuReportedDtcCount = stored.size,
                modeNotes = notes,
                scannedAtMs = now
            )
        )
    }

    private suspend fun scanUdsDtcs(now: Long): ObdOutcome<DtcScanResult> {
        val notes = mutableListOf("UDS ISO 14229 Service 0x19 (3-byte DTC + FTB)")
        val (usedCmd, res) = queryUdsDtcsWithMaskFallback(notes = notes)
        if (res is ObdOutcome.Success) {
            val decoded = UdsAndZevEngine.decodeUdsDtcs(res.value, now)
            val stored = decoded.records.filter { it.status == DtcStatus.STORED }
            val pending = decoded.records.filter { it.status == DtcStatus.PENDING }
            if (usedCmd != UdsAndZevEngine.READ_DTC_BY_MASK_CMD) {
                notes += "Succeeded with narrower mask ($usedCmd)."
            }
            return ObdOutcome.Success(
                DtcScanResult(
                    stored = stored,
                    pending = pending,
                    permanent = emptyList(),
                    milOn = decoded.milOn,
                    ecuReportedDtcCount = decoded.records.size,
                    modeNotes = notes.distinct(),
                    scannedAtMs = now
                )
            )
        }
        if (res is ObdOutcome.TransportFailure || res is ObdOutcome.VehicleUnreachable) return res
        // Fallback to classic Mode 03 if ECU lacks UDS 0x19.
        val res03 = queryMessages("03", requestedService = 0x03)
        return when (res03) {
            is ObdOutcome.Success -> {
                val stored = DtcDecoder.decodeModeResponse(res03.value, DtcStatus.STORED, protocolFamily, now)
                ObdOutcome.Success(DtcScanResult(stored, emptyList(), emptyList(), stored.isNotEmpty(), stored.size, notes.distinct(), now))
            }
            is ObdOutcome.NoData -> ObdOutcome.Success(DtcScanResult(emptyList(), emptyList(), emptyList(), false, 0, notes.distinct(), now))
            else -> {
                @Suppress("UNCHECKED_CAST")
                res03 as ObdOutcome<DtcScanResult>
            }
        }
    }

    private suspend fun queryUdsDtcsWithMaskFallback(
        timeoutMs: Long = 6_000L,
        notes: MutableList<String>? = null
    ): Pair<String, ObdOutcome<List<EcuMessage>>> {
        val candidates = listOf(UdsAndZevEngine.READ_DTC_BY_MASK_CMD, "190209", "190208")
        var lastCmd = candidates.first()
        var lastOutcome: ObdOutcome<List<EcuMessage>> = ObdOutcome.NoData("")
        for ((index, cmd) in candidates.withIndex()) {
            lastCmd = cmd
            val outcome = queryMessages(cmd, requestedService = 0x19, timeoutMs = timeoutMs)
            lastOutcome = outcome
            if (outcome is ObdOutcome.NegativeResponse && outcome.nrc == 0x31 && index < candidates.lastIndex) {
                notes?.add("ECU rejected UDS mask ${cmd.takeLast(2)} (NRC 0x31); retrying narrower mask.")
                continue
            }
            return cmd to outcome
        }
        return lastCmd to lastOutcome
    }

    private suspend fun scanJ1939Dtcs(now: Long): ObdOutcome<DtcScanResult> {
        val dm1Cmd = J1939Decoder.requestPgnCommand(J1939Decoder.PGN_DM1)
        val dm1Res = session.executeRaw(dm1Cmd, timeoutMs = 5_000L)
        if (dm1Res is ObdOutcome.TransportFailure) return dm1Res
        val dm1Lines = (dm1Res as? ObdOutcome.Success)?.let { ElmResponseNormalizer.normalizeLines(it.value, dm1Cmd) }.orEmpty()
        val decodedDm1 = J1939Decoder.decodeLines(dm1Lines, now)

        val dm2Cmd = J1939Decoder.requestPgnCommand(J1939Decoder.PGN_DM2)
        val dm2Res = session.executeRaw(dm2Cmd, timeoutMs = 5_000L)
        val dm2Lines = (dm2Res as? ObdOutcome.Success)?.let { ElmResponseNormalizer.normalizeLines(it.value, dm2Cmd) }.orEmpty()
        val decodedDm2 = J1939Decoder.decodeLines(dm2Lines, now)

        return ObdOutcome.Success(
            DtcScanResult(
                stored = decodedDm1.dm1Dtcs,
                pending = decodedDm2.dm2Dtcs,
                permanent = emptyList(),
                milOn = decodedDm1.milOn,
                ecuReportedDtcCount = decodedDm1.dm1Dtcs.size + decodedDm2.dm2Dtcs.size,
                modeNotes = listOf("SAE J1939-73 DM1 (Active) & DM2 (Previously Active) SPN/FMI scan"),
                scannedAtMs = now
            )
        )
    }

    private suspend fun scanAldlDtcs(now: Long): ObdOutcome<DtcScanResult> {
        val res = session.executeRaw("ALDL_DTC", timeoutMs = 5_000L)
        if (res !is ObdOutcome.Success) {
            @Suppress("UNCHECKED_CAST")
            return res as ObdOutcome<DtcScanResult>
        }
        val hexBody = ElmResponseNormalizer.normalizeLines(res.value, "ALDL_DTC")
            .firstOrNull { it.startsWith("ALDL", ignoreCase = true) }
            ?.removePrefix("ALDL")
            ?.trim()
            .orEmpty()
        val frame = hexBody.split(Regex("\\s+")).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        val decoded = GmAldlProtocol.decodeOpelBlazerFrame(frame, now, customAdx)
        return ObdOutcome.Success(
            DtcScanResult(
                stored = decoded.dtcs,
                pending = emptyList(),
                permanent = emptyList(),
                milOn = decoded.milOn,
                ecuReportedDtcCount = decoded.dtcs.size,
                modeNotes = listOf("GM ALDL 8192 baud Mode 1 malfunction flags (Opel Blazer / Delco)"),
                scannedAtMs = now
            )
        )
    }

    private suspend fun discoverFreezeFramePids(frameIndex: Int, frameHex: String): Set<Int>? {
        val supported = linkedSetOf<Int>()
        for (base in listOf(0x00, 0x20, 0x40)) {
            val baseHex = base.toString(16).uppercase().padStart(2, '0')
            when (val res = queryMessages("02$baseHex$frameHex", requestedService = 0x02, timeoutMs = 4_000L)) {
                is ObdOutcome.Success -> {
                    val block = SupportedPidDecoder.decodeBitmap(
                        messages = res.value,
                        expectedResponseMode = 0x42,
                        blockBasePid = base,
                        hasFrameEchoByte = true
                    )
                    supported += block.supportedPids
                    if (!block.hasNextBlock) break
                }
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return null
                else -> break
            }
        }
        return supported
    }

    private suspend fun queryMessages(
        command: String,
        requestedService: Int,
        timeoutMs: Long = 6_000L
    ): ObdOutcome<List<EcuMessage>> {
        val rawOutcome = session.executeRaw(command, timeoutMs = timeoutMs)
        if (rawOutcome !is ObdOutcome.Success) {
            @Suppress("UNCHECKED_CAST")
            return rawOutcome as ObdOutcome<List<EcuMessage>>
        }

        val lines = ElmResponseNormalizer.normalizeLines(rawOutcome.value, command)
        ElmResponseNormalizer.classifyAdapterError(lines, rawOutcome.value)?.let { err ->
            return err
        }

        val messages = IsoTpReassembler.parseAndReassemble(lines, protocolFamily)
        val expectedSid = (requestedService + 0x40) and 0xFF
        val hasPositive = messages.any {
            it.payload.isNotEmpty() && (it.payload[0].toInt() and 0xFF) == expectedSid
        }
        if (!hasPositive) {
            IsoTpReassembler.extractNegativeResponse(messages, requestedService)?.let { nrc ->
                return nrc
            }
        }

        if (messages.isEmpty()) {
            return ObdOutcome.ParseFailure("No decodable OBD-II response frames", rawOutcome.value)
        }
        return ObdOutcome.Success(messages)
    }

    companion object {
        private val DEFAULT_FREEZE_FRAME_PIDS = listOf(0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11)
        private val FALLBACK_MODE06_MIDS = listOf(0x01, 0x02, 0x21, 0xA1)

        fun describeOutcomeFailure(outcome: ObdOutcome<*>): String = when (outcome) {
            is ObdOutcome.Success -> "OK"
            is ObdOutcome.NoData -> "No data returned by ECU"
            is ObdOutcome.VehicleUnreachable -> "Vehicle bus unreachable"
            is ObdOutcome.AdapterError -> "Adapter error (${outcome.token})"
            is ObdOutcome.NegativeResponse ->
                "ECU ${outcome.ecuAddress} rejected service: ${outcome.description}"
            is ObdOutcome.ParseFailure -> outcome.reason
            is ObdOutcome.TransportFailure -> outcome.reason
            is ObdOutcome.Timeout ->
                if (outcome.resynced) "Command ${outcome.command} timed out (adapter resynced)"
                else "Command ${outcome.command} timed out"
        }
    }
}

internal suspend fun restoreDefaultElmHeader(
    session: Elm327Session,
    protocolFamily: ProtocolFamily,
    vehicleProfile: VehicleProtocolProfile,
    customInitCommands: List<String>,
    timeoutMs: Long,
    negotiatedInitCommands: List<String> = emptyList()
) {
    val effectiveCommands = negotiatedInitCommands.ifEmpty {
        (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
    }
    val combinedHeaderCommands = effectiveCommands
        .filter { it.startsWith("ATSH") || it.startsWith("ATCP") }
    if (combinedHeaderCommands.isNotEmpty()) {
        for (cmd in combinedHeaderCommands) {
            runCatching { session.executeRaw(cmd, timeoutMs = timeoutMs) }
        }
    } else if (protocolFamily == ProtocolFamily.CAN_29BIT) {
        runCatching { session.executeRaw("ATCP18", timeoutMs = timeoutMs) }
        runCatching { session.executeRaw("ATSHDB33F1", timeoutMs = timeoutMs) }
    } else if (protocolFamily == ProtocolFamily.CAN_11BIT) {
        runCatching { session.executeRaw("ATSH7DF", timeoutMs = timeoutMs) }
    }
}

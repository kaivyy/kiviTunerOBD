package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameDecoder
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameSnapshot
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939DecodeResult
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.RawKlineProtocols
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
    private val customInitCommands: List<String> = emptyList(),
    private val negotiatedInitCommands: List<String> = emptyList(),
    private val supportsKwpServices: Boolean = protocolFamily == ProtocolFamily.LEGACY,
    private val protocol: ObdProtocol = ObdProtocol.AUTO,
    private val respondingEcus: Set<String> = emptySet()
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
        val observedEcus = linkedSetOf<String>().apply { addAll(respondingEcus) }

        if (vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
            val rawHonda = queryHondaDirectDtcs(now)
            if (rawHonda != null) return@withPollingSuspended rawHonda
        }

        val canTryKwpLegacy = supportsKwpServices &&
            protocolFamily != ProtocolFamily.CAN_11BIT &&
            protocolFamily != ProtocolFamily.CAN_29BIT

        val storedOutcome = queryMessages("03", requestedService = 0x03)
        if (storedOutcome !is ObdOutcome.Success) {
            val isFatalTransportError = storedOutcome is ObdOutcome.TransportFailure ||
                storedOutcome is ObdOutcome.VehicleUnreachable ||
                (storedOutcome is ObdOutcome.Timeout && !storedOutcome.resynced)
            if (canTryKwpLegacy && !isFatalTransportError) {
                notes += "Mode 03 unavailable: ${describeOutcomeFailure(storedOutcome)}."
                val legacyRes = scanJobdLegacyDtcs(now, notes)
                if (legacyRes is ObdOutcome.TransportFailure ||
                    legacyRes is ObdOutcome.VehicleUnreachable ||
                    (legacyRes is ObdOutcome.Timeout && !legacyRes.resynced)
                ) {
                    return@withPollingSuspended legacyRes
                }
                if (legacyRes is ObdOutcome.Success && legacyRes.value.totalCount > 0) {
                    return@withPollingSuspended legacyRes
                }
                val physicalRes = tryPhysicalKlineDtcFallback(now, notes, observedEcus, tryObdModes = true)
                if (physicalRes is ObdOutcome.TransportFailure ||
                    physicalRes is ObdOutcome.VehicleUnreachable ||
                    (physicalRes is ObdOutcome.Timeout && !physicalRes.resynced)
                ) {
                    return@withPollingSuspended physicalRes
                }
                if (physicalRes is ObdOutcome.Success && physicalRes.value.totalCount > 0) {
                    return@withPollingSuspended physicalRes
                }
                if (legacyRes is ObdOutcome.Success) {
                    return@withPollingSuspended legacyRes
                }
                if (physicalRes is ObdOutcome.Success) {
                    return@withPollingSuspended physicalRes
                }
                if (storedOutcome is ObdOutcome.NoData) {
                    val res07 = queryMessages("07", requestedService = 0x07)
                    if (res07 is ObdOutcome.TransportFailure ||
                        res07 is ObdOutcome.VehicleUnreachable ||
                        (res07 is ObdOutcome.Timeout && !res07.resynced)
                    ) {
                        return@withPollingSuspended res07
                    }
                    if (res07 is ObdOutcome.Success) {
                        val pendingOnly = DtcDecoder.decodeModeResponse(res07.value, DtcStatus.PENDING, protocolFamily, now)
                        if (pendingOnly.isNotEmpty()) {
                            var milOn: Boolean? = null
                            var ecuDtcCount: Int? = null
                            val milOutcome = queryMessages("0101", requestedService = 0x01)
                            if (milOutcome is ObdOutcome.Success) {
                                ReadinessDecoder.decode(milOutcome.value, expectedPid = 0x01)?.let { readiness ->
                                    milOn = readiness.milOn
                                    ecuDtcCount = readiness.confirmedDtcCount
                                }
                            } else if (milOutcome is ObdOutcome.TransportFailure ||
                                (milOutcome is ObdOutcome.Timeout && !milOutcome.resynced)
                            ) {
                                return@withPollingSuspended milOutcome
                            }
                            return@withPollingSuspended ObdOutcome.Success(
                                DtcScanResult(
                                    stored = emptyList(),
                                    pending = pendingOnly,
                                    permanent = emptyList(),
                                    milOn = milOn,
                                    ecuReportedDtcCount = ecuDtcCount,
                                    modeNotes = notes.distinct(),
                                    scannedAtMs = now
                                )
                            )
                        }
                    }
                }
                if (vehicleProfile.group == ProtocolGroup.JOBD_JAPAN ||
                    vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT
                ) {
                    return@withPollingSuspended legacyRes
                }
            }
            if (storedOutcome is ObdOutcome.NegativeResponse &&
                (protocolFamily == ProtocolFamily.CAN_11BIT || protocolFamily == ProtocolFamily.CAN_29BIT)
            ) {
                observedEcus += storedOutcome.ecuAddress
                val (usedCmd, udsRes) = queryUdsDtcsWithPhysicalFallback(
                    observedEcus = observedEcus,
                    timeoutMs = 4_500L,
                    notes = notes,
                    includeBroadMasks = true
                )
                if (udsRes is ObdOutcome.TransportFailure ||
                    (udsRes is ObdOutcome.Timeout && !udsRes.resynced)
                ) {
                    return@withPollingSuspended udsRes.asFailure()
                }
                if (udsRes is ObdOutcome.Success) {
                    val valid = filterValidUdsDtcMessages(udsRes.value)
                    if (valid.isNotEmpty()) {
                        val decoded = UdsAndZevEngine.decodeUdsDtcs(valid, now)
                        notes += "Mode 03 rejected (${describeOutcomeFailure(storedOutcome)}); queried Default-Session UDS $usedCmd."
                        return@withPollingSuspended ObdOutcome.Success(
                            DtcScanResult(
                                stored = decoded.records.filter { it.status == DtcStatus.STORED },
                                pending = decoded.records.filter { it.status == DtcStatus.PENDING },
                                permanent = emptyList(),
                                milOn = decoded.milOn,
                                ecuReportedDtcCount = decoded.records.size,
                                modeNotes = notes.distinct(),
                                scannedAtMs = now
                            )
                        )
                    }
                }
            }
            return@withPollingSuspended storedOutcome.asFailure()
        }

        storedOutcome.value.forEach { observedEcus += it.ecuAddress }
        var stored = DtcDecoder.decodeModeResponse(storedOutcome.value, DtcStatus.STORED, protocolFamily, now)
        var pending = emptyList<DtcRecord>()
        var permanent = emptyList<DtcRecord>()

        when (val res07 = queryMessages("07", requestedService = 0x07)) {
            is ObdOutcome.Success -> {
                res07.value.forEach { observedEcus += it.ecuAddress }
                pending = DtcDecoder.decodeModeResponse(res07.value, DtcStatus.PENDING, protocolFamily, now)
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res07
            is ObdOutcome.Timeout -> if (!res07.resynced) return@withPollingSuspended res07 else {
                notes += "Mode 07 timed out."
            }
            else -> notes += "Mode 07 unavailable: ${describeOutcomeFailure(res07)}."
        }

        when (val res0A = queryMessages("0A", requestedService = 0x0A)) {
            is ObdOutcome.Success -> {
                res0A.value.forEach { observedEcus += it.ecuAddress }
                permanent = DtcDecoder.decodeModeResponse(res0A.value, DtcStatus.PERMANENT, protocolFamily, now)
            }
            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return@withPollingSuspended res0A
            is ObdOutcome.Timeout -> if (!res0A.resynced) return@withPollingSuspended res0A else {
                notes += "Mode 0A timed out."
            }
            else -> notes += "Mode 0A unavailable: ${describeOutcomeFailure(res0A)}."
        }

        var milOn: Boolean? = null
        var ecuDtcCount: Int? = null
        val milOutcome = queryMessages("0101", requestedService = 0x01)
        if (milOutcome is ObdOutcome.Success) {
            milOutcome.value.forEach { observedEcus += it.ecuAddress }
            val readiness = ReadinessDecoder.decode(milOutcome.value, expectedPid = 0x01)
            if (readiness != null) {
                milOn = readiness.milOn
                ecuDtcCount = readiness.confirmedDtcCount
            }
        } else if (milOutcome is ObdOutcome.TransportFailure ||
            (milOutcome is ObdOutcome.Timeout && !milOutcome.resynced)
        ) {
            return@withPollingSuspended milOutcome
        }

        val milOrCountActive = milOn == true || (ecuDtcCount ?: 0) > 0
        val noObdCodesFound = stored.isEmpty() && pending.isEmpty() && permanent.isEmpty()
        if ((vehicleProfile.group == ProtocolGroup.JOBD_JAPAN && stored.isEmpty()) ||
            (noObdCodesFound && canTryKwpLegacy)
        ) {
            val jobdFallback = scanJobdLegacyDtcs(now, notes)
            if (jobdFallback is ObdOutcome.Success) {
                stored = (stored + jobdFallback.value.stored).distinctBy { it.ecuAddress to it.code }
                pending = (pending + jobdFallback.value.pending).distinctBy { it.ecuAddress to it.code }
            } else if (jobdFallback is ObdOutcome.TransportFailure ||
                (jobdFallback is ObdOutcome.Timeout && !jobdFallback.resynced)
            ) {
                return@withPollingSuspended jobdFallback.asFailure()
            }
            if (stored.isEmpty() && pending.isEmpty()) {
                val physicalFallback = tryPhysicalKlineDtcFallback(now, notes, observedEcus, tryObdModes = true)
                if (physicalFallback is ObdOutcome.Success && physicalFallback.value.totalCount > 0) {
                    stored = (stored + physicalFallback.value.stored).distinctBy { it.ecuAddress to it.code }
                    pending = (pending + physicalFallback.value.pending).distinctBy { it.ecuAddress to it.code }
                } else if (physicalFallback is ObdOutcome.TransportFailure ||
                    physicalFallback is ObdOutcome.VehicleUnreachable ||
                    (physicalFallback is ObdOutcome.Timeout && !physicalFallback.resynced)
                ) {
                    return@withPollingSuspended physicalFallback.asFailure()
                }
            }
        }

        if (stored.isEmpty() && pending.isEmpty() && permanent.isEmpty() &&
            (protocolFamily == ProtocolFamily.CAN_11BIT || protocolFamily == ProtocolFamily.CAN_29BIT)
        ) {
            val udsTimeoutMs = if (milOrCountActive) 4_500L else 2_500L
            val (usedCmd, udsRes) = queryUdsDtcsWithPhysicalFallback(
                observedEcus = observedEcus,
                timeoutMs = udsTimeoutMs,
                notes = notes,
                includeBroadMasks = milOrCountActive
            )
            if (udsRes is ObdOutcome.TransportFailure ||
                (udsRes is ObdOutcome.Timeout && !udsRes.resynced)
            ) {
                return@withPollingSuspended udsRes.asFailure()
            }
            if (udsRes is ObdOutcome.Success) {
                val valid = filterValidUdsDtcMessages(udsRes.value)
                if (valid.isNotEmpty()) {
                    val decoded = UdsAndZevEngine.decodeUdsDtcs(valid, now)
                    if (decoded.records.isNotEmpty()) {
                        stored = decoded.records.filter { it.status == DtcStatus.STORED }
                        pending = decoded.records.filter { it.status == DtcStatus.PENDING }
                        notes += if (milOrCountActive) {
                            "Mode 03/07/0A reported 0 codes while MIL/0101 was active; read via UDS $usedCmd."
                        } else {
                            "Mode 03/07/0A reported 0 codes; read via Default-Session UDS $usedCmd."
                        }
                    }
                }
            }
        }

        if (stored.isEmpty() && pending.isEmpty() && permanent.isEmpty() && milOrCountActive) {
            notes += "ECU reported MIL ON / ${ecuDtcCount ?: 0} fault(s) in PID 0101, " +
                "but Mode 03/07/0A and fallback scans returned 0 codes. Try the matching JOBD/UDS profile, " +
                "scan Transmission (TCM), or verify the adapter supports multi-frame responses."
        }

        ObdOutcome.Success(
            DtcScanResult(
                stored = stored,
                pending = pending,
                permanent = permanent,
                milOn = milOn,
                ecuReportedDtcCount = ecuDtcCount,
                modeNotes = notes.distinct(),
                scannedAtMs = now
            )
        )
    }

    suspend fun clearDtcs(): ObdOutcome<ClearDtcResult> = session.withPollingSuspended {
        when (vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> return@withPollingSuspended clearAldlDtcs()
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY -> return@withPollingSuspended clearJ1939Dtcs()
            else -> Unit
        }

        val usesUds = vehicleProfile == VehicleProtocolProfile.UDS_EV_ZEVON_UDS ||
            vehicleProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
        val result = if (usesUds) {
            queryClearAcknowledgements(UdsAndZevEngine.CLEAR_DTC_CMD, 0x14)
        } else {
            val conventional = queryClearAcknowledgements("04", 0x04)
            val explicitlyUnsupported =
                (conventional is ObdOutcome.NegativeResponse && conventional.nrc in setOf(0x11, 0x12)) ||
                    (conventional is ObdOutcome.AdapterError && conventional.token == "?")
            if ((vehicleProfile.group == ProtocolGroup.JOBD_JAPAN ||
                    vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT ||
                    protocolFamily == ProtocolFamily.LEGACY) &&
                supportsKwpServices && explicitlyUnsupported
            ) {
                val primaryClear = queryClearAcknowledgements("14FF00", 0x14)
                if (primaryClear is ObdOutcome.NegativeResponse && primaryClear.nrc == 0x31) {
                    queryClearAcknowledgements("140000", 0x14)
                } else {
                    primaryClear
                }
            } else {
                conventional
            }
        }
        if (result !is ObdOutcome.Success) return@withPollingSuspended result.asFailure()
        confirmedClear(result.value)
    }

    private suspend fun queryClearAcknowledgements(
        command: String,
        requestedService: Int
    ): ObdOutcome<List<String>> {
        val raw = session.executeRaw(command, timeoutMs = 6_000L)
        if (raw !is ObdOutcome.Success) return raw.asFailure()

        val lines = ElmResponseNormalizer.normalizeLines(raw.value, command)
        ElmResponseNormalizer.classifyAdapterError(lines, raw.value)?.let { return it }
        val messages = IsoTpReassembler.parseCompleteMessages(lines, protocolFamily)
        val positiveSid = (requestedService + 0x40).toByte()
        val matchingEcus = messages.filter { msg ->
            val payload = msg.payload
            payload.firstOrNull() == positiveSid && (
                payload.size == 1 ||
                    (command == "14FF00" && payload.size == 3 &&
                        (payload[1].toInt() and 0xFF) == 0xFF && payload[2] == 0.toByte()) ||
                    (command == "140000" && payload.size == 3 &&
                        payload[1] == 0.toByte() && payload[2] == 0.toByte())
                )
        }.map { it.ecuAddress }.distinct()
        if (matchingEcus.isNotEmpty()) return ObdOutcome.Success(matchingEcus)

        return IsoTpReassembler.extractNegativeResponse(messages, requestedService)
            ?: ObdOutcome.ParseFailure("ECU did not confirm the clear request", raw.value)
    }

    private suspend fun clearJ1939Dtcs(): ObdOutcome<ClearDtcResult> {
        val command = J1939Decoder.requestPgnCommand(J1939Decoder.PGN_DM11)
        val raw = session.executeRaw(command, timeoutMs = 6_000L)
        if (raw !is ObdOutcome.Success) return raw.asFailure()

        val lines = ElmResponseNormalizer.normalizeLines(raw.value, command)
        ElmResponseNormalizer.classifyAdapterError(lines, raw.value)?.let { return it }
        val matched = J1939Decoder.parseLines(lines).filter { frame ->
            val bytes = frame.data
            if (frame.header.pgn != 0xE800 || bytes.size != 8) return@filter false
            val acknowledgedPgn = (bytes[5].toInt() and 0xFF) or
                ((bytes[6].toInt() and 0xFF) shl 8) or ((bytes[7].toInt() and 0xFF) shl 16)
            acknowledgedPgn == J1939Decoder.PGN_DM11
        }
        val confirmedEcus = matched.filter { it.data[0] == 0.toByte() }
            .map { "J1939-" + it.header.sourceAddress.toString(16).uppercase().padStart(2, '0') }
            .distinct()
        if (confirmedEcus.isNotEmpty()) return confirmedClear(confirmedEcus)

        val reason = if (matched.isNotEmpty()) "J1939 ECU rejected DM11" else "J1939 ECU did not confirm DM11"
        return ObdOutcome.ParseFailure(reason, raw.value)
    }

    private suspend fun clearAldlDtcs(): ObdOutcome<ClearDtcResult> {
        val before = scanAldlDtcs(clockMs())
        if (before !is ObdOutcome.Success) return before.asFailure()

        val ecuAddresses = before.value.stored.map { it.ecuAddress }.distinct()
        if (ecuAddresses.isEmpty()) {
            return ObdOutcome.ParseFailure("GM ALDL reported no stored codes to clear", "")
        }

        val sent = session.executeRaw("ALDL_CLEAR", timeoutMs = 6_000L)
        if (sent !is ObdOutcome.Success) return sent.asFailure()
        val lines = ElmResponseNormalizer.normalizeLines(sent.value, "ALDL_CLEAR")
        val adapterError = ElmResponseNormalizer.classifyAdapterError(lines, sent.value)
        if (adapterError != null && adapterError !is ObdOutcome.NoData) return adapterError

        // Some ALDL ECUs provide no distinct ACK. Verify the change using a fresh read of the same ECM.
        if (clearSettleDelayMs > 0L) delay(clearSettleDelayMs)
        val after = scanAldlDtcs(clockMs())
        if (after !is ObdOutcome.Success) return after.asFailure()
        if (after.value.stored.isNotEmpty()) {
            return ObdOutcome.ParseFailure("GM ALDL still reports stored codes after the clear request", "")
        }
        return ObdOutcome.Success(ClearDtcResult(clockMs(), ecuAddresses))
    }

    private suspend fun confirmedClear(ecus: List<String>): ObdOutcome.Success<ClearDtcResult> {
        if (clearSettleDelayMs > 0L) delay(clearSettleDelayMs)
        return ObdOutcome.Success(ClearDtcResult(clockMs(), ecus))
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
                headerTouched = true
                when (val setupOutcome = session.executeRaw(setupCmd, timeoutMs = 3_000L)) {
                    is ObdOutcome.TransportFailure -> return@withPollingSuspended setupOutcome
                    is ObdOutcome.Timeout -> {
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
                        if (!setupOutcome.acknowledgesElmSetting(setupCmd)) {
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
                    else -> return@withPollingSuspended setupOutcome.asFailure()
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
                if (messages.isNotEmpty() && !sawNonTcmWarning) {
                    sawNonTcmWarning = true
                    if (otherConcrete.isNotEmpty()) {
                        val others = otherConcrete.map { it.ecuAddress }.distinct().joinToString(", ")
                        notes += "Received frames from $others instead of $expectedResponseHeader (adapter may have ignored ATSH)."
                    } else {
                        notes += "Adapter omitted the response address, so the TCM source could not be verified."
                    }
                }
                return emptyList()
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
                    if (udsOutcome.ecuAddress.equals(expectedResponseHeader, ignoreCase = true)) {
                        tcmResponded = true
                        respondingEcus += udsOutcome.ecuAddress
                        notes += "TCM rejected UDS $udsCmd: ${udsOutcome.description}."
                    }
                }
                is ObdOutcome.Success -> {
                    val tcmMessages = filterTcm(udsOutcome.value)
                        .filter {
                            it.payload.size >= 3 && (it.payload.size - 3) % 4 == 0 &&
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
                    val restored = restoreDefaultElmHeader(
                        session = session,
                        protocolFamily = protocolFamily,
                        vehicleProfile = vehicleProfile,
                        customInitCommands = customInitCommands,
                        timeoutMs = 3_000L,
                        negotiatedInitCommands = negotiatedInitCommands,
                        protocol = protocol
                    )
                    if (!restored) session.closeUnusableTransport()
                }
            }
        }
    }

    private suspend fun scanJobdLegacyDtcs(now: Long, notes: MutableList<String>): ObdOutcome<DtcScanResult> {
        val legacyModes = listOf(
            "13" to 0x13,
            "1300" to 0x13,
            "13FF00" to 0x13,
            "130000" to 0x13,
            "13FFFF" to 0x13,
            "1800FF00" to 0x18,
            "1801FF00" to 0x18,
            "1802FF00" to 0x18,
            "18000000" to 0x18,
            "18020000" to 0x18,
            "1800FFFF" to 0x18,
            "1801FFFF" to 0x18,
            "1802FFFF" to 0x18,
            "17FF00" to 0x17
        )
        var confirmed = false
        var mode13Confirmed = false
        var mode13Unsupported = false
        var mode18Unsupported = false
        var lastFailure: ObdOutcome<Nothing>? = null
        val records = mutableListOf<DtcRecord>()
        for ((command, service) in legacyModes) {
            if (service == 0x13 && command != "13" && (mode13Confirmed || mode13Unsupported)) continue
            if (service == 0x18 && mode18Unsupported) continue
            when (val outcome = queryMessages(command, requestedService = service)) {
                is ObdOutcome.Success -> {
                    val valid = JobdMode21Engine.filterValidJobdDtcMessages(service, outcome.value)
                    if (valid.isNotEmpty()) {
                        confirmed = true
                        if (service == 0x13) mode13Confirmed = true
                        records += JobdMode21Engine.decodeJobdDtcs(service, valid, now)
                        if (records.isNotEmpty()) break
                    } else {
                        lastFailure = ObdOutcome.ParseFailure("Invalid JOBD diagnostic trouble code response", "")
                    }
                }
                is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return outcome.asFailure()
                is ObdOutcome.Timeout -> {
                    if (!outcome.resynced) return outcome
                    lastFailure = outcome
                }
                is ObdOutcome.NegativeResponse -> {
                    if (outcome.nrc == 0x11) {
                        if (service == 0x13) mode13Unsupported = true
                        if (service == 0x18) mode18Unsupported = true
                    }
                    lastFailure = outcome
                }
                else -> lastFailure = outcome.asFailure()
            }
        }
        if (!confirmed) return lastFailure ?: ObdOutcome.NoData("No JOBD DTC reply.")
        notes += "Scanned JOBD K-Line legacy fault modes (Mode 13 / 17 / 18)."
        return ObdOutcome.Success(
            DtcScanResult(
                stored = records.filter { it.status == DtcStatus.STORED },
                pending = records.filter { it.status == DtcStatus.PENDING },
                permanent = emptyList(),
                milOn = null,
                ecuReportedDtcCount = null,
                modeNotes = notes,
                scannedAtMs = now
            )
        )
    }

    private suspend fun tryPhysicalKlineDtcFallback(
        now: Long,
        notes: MutableList<String>,
        observedEcus: Set<String>,
        tryObdModes: Boolean
    ): ObdOutcome<DtcScanResult>? {
        if (vehicleProfile.transportMode != ProtocolTransportMode.ELM327 ||
            protocolFamily != ProtocolFamily.LEGACY
        ) {
            return null
        }
        val effectiveCommands = negotiatedInitCommands.ifEmpty {
            (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
        }
        val activeHeader = effectiveCommands
            .lastOrNull { it.startsWith("ATSH", ignoreCase = true) }
            ?.uppercase()
            ?.replace(" ", "")
        val hasRestorableDefault = activeHeader != null || defaultLegacyFunctionalHeader(protocol) != null
        if (!hasRestorableDefault) return null

        val isFunctional = activeHeader == null ||
            activeHeader in setOf("ATSHC133F1", "ATSH8133F1", "ATSH686AF1", "ATSH616AF1")
        val candidateHeaders = buildList {
            if (isFunctional) {
                val ecuAddresses = observedEcus
                    .map { it.trim().uppercase() }
                    .filter {
                        it.length == 2 &&
                            it.all { ch -> ch in '0'..'9' || ch in 'A'..'F' } &&
                            it !in setOf("33", "6A", "F1", "00", "FF")
                    }
                    .distinct()
                    .take(2)
                    .ifEmpty { listOf("10") }
                for (ecu in ecuAddresses) {
                    add("ATSH81${ecu}F1")
                    if (protocol.isKwp || protocol == ObdProtocol.AUTO) {
                        add("ATSH80${ecu}F1")
                    }
                }
            } else if (activeHeader.length == 10 && activeHeader.endsWith("F1")) {
                val prefix = activeHeader.substring(0, 6)
                val ecu = activeHeader.substring(6, 8)
                if (ecu != "33") {
                    if (prefix == "ATSH81") add("ATSH80${ecu}F1")
                    else if (prefix == "ATSH80") add("ATSH81${ecu}F1")
                }
            }
        }.filterNot { it == activeHeader }.distinct()
        if (candidateHeaders.isEmpty()) return null

        var headerTouched = false
        var bestEmptySuccess: ObdOutcome.Success<DtcScanResult>? = null
        try {
            for (hdr in candidateHeaders) {
                when (val sw = session.executeRaw(hdr, timeoutMs = 2_500L)) {
                    is ObdOutcome.TransportFailure -> return sw
                    is ObdOutcome.Timeout -> if (!sw.resynced) return sw else break
                    is ObdOutcome.Success -> if (!sw.acknowledgesElmSetting(hdr)) break
                    else -> break
                }
                headerTouched = true

                if (tryObdModes && isFunctional && hdr.startsWith("ATSH81")) {
                    val physStored = mutableListOf<DtcRecord>()
                    val physPending = mutableListOf<DtcRecord>()
                    for ((cmd, sid, status) in listOf(
                        Triple("03", 0x03, DtcStatus.STORED),
                        Triple("07", 0x07, DtcStatus.PENDING)
                    )) {
                        when (val res = queryMessages(cmd, requestedService = sid, timeoutMs = 4_000L)) {
                            is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return res.asFailure()
                            is ObdOutcome.Timeout -> if (!res.resynced) return res
                            is ObdOutcome.Success -> {
                                val decoded = DtcDecoder.decodeModeResponse(res.value, status, protocolFamily, now)
                                if (status == DtcStatus.STORED) physStored += decoded else physPending += decoded
                            }
                            else -> Unit
                        }
                    }
                    if (physStored.isNotEmpty() || physPending.isNotEmpty()) {
                        notes += "Read K-Line OBD DTCs via physical header $hdr."
                        return ObdOutcome.Success(
                            DtcScanResult(
                                stored = physStored.distinctBy { it.ecuAddress to it.code },
                                pending = physPending.distinctBy { it.ecuAddress to it.code },
                                permanent = emptyList(),
                                milOn = null,
                                ecuReportedDtcCount = null,
                                modeNotes = notes.distinct(),
                                scannedAtMs = now
                            )
                        )
                    }
                }

                when (val kwpRes = scanJobdLegacyDtcs(now, notes)) {
                    is ObdOutcome.TransportFailure, is ObdOutcome.VehicleUnreachable -> return kwpRes
                    is ObdOutcome.Timeout -> if (!kwpRes.resynced) return kwpRes
                    is ObdOutcome.Success -> {
                        if (kwpRes.value.totalCount > 0) {
                            notes += "Read K-Line DTCs via physical header $hdr."
                            return ObdOutcome.Success(kwpRes.value.copy(modeNotes = notes.distinct()))
                        }
                        if (bestEmptySuccess == null) bestEmptySuccess = kwpRes
                    }
                    else -> Unit
                }
            }
            return bestEmptySuccess
        } finally {
            if (headerTouched) {
                withContext(NonCancellable) {
                    val restored = restoreDefaultElmHeader(
                        session = session,
                        protocolFamily = protocolFamily,
                        vehicleProfile = vehicleProfile,
                        customInitCommands = customInitCommands,
                        timeoutMs = 3_000L,
                        negotiatedInitCommands = negotiatedInitCommands,
                        protocol = protocol
                    )
                    if (!restored) session.closeUnusableTransport()
                }
            }
        }
    }

    private fun filterValidUdsDtcMessages(messages: List<EcuMessage>): List<EcuMessage> =
        messages.filter { msg ->
            val payload = msg.payload
            payload.size >= 3 && payload[1] == 0x02.toByte() && (payload.size - 3) % 4 == 0
        }

    private suspend fun queryUdsDtcsWithPhysicalFallback(
        observedEcus: Set<String>,
        timeoutMs: Long = 4_500L,
        notes: MutableList<String>? = null,
        includeBroadMasks: Boolean = false
    ): Pair<String, ObdOutcome<List<EcuMessage>>> {
        val primary = queryUdsDtcsWithMaskFallback(
            timeoutMs = timeoutMs,
            notes = notes,
            includeBroadMasks = includeBroadMasks
        )
        val primaryRes = primary.second
        if (primaryRes is ObdOutcome.TransportFailure ||
            (primaryRes is ObdOutcome.Timeout && !primaryRes.resynced)
        ) {
            return primary
        }
        if (primaryRes is ObdOutcome.Success) {
            val valid = filterValidUdsDtcMessages(primaryRes.value)
            if (valid.any { it.payload.size >= 7 }) {
                return primary
            }
        }

        if (vehicleProfile.transportMode != ProtocolTransportMode.ELM327 ||
            (protocolFamily != ProtocolFamily.CAN_11BIT && protocolFamily != ProtocolFamily.CAN_29BIT)
        ) {
            return primary
        }
        val effectiveCommands = negotiatedInitCommands.ifEmpty {
            (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
        }
        val activeHeader = effectiveCommands
            .lastOrNull { it.startsWith("ATSH", ignoreCase = true) }
            ?.uppercase()
            ?.replace(" ", "")
        val isFunctionalCan = activeHeader == null || activeHeader == "ATSH7DF" || activeHeader == "ATSHDB33F1"
        if (!isFunctionalCan) return primary

        val setupCommands = if (protocolFamily == ProtocolFamily.CAN_29BIT) {
            val ecuByte = observedEcus
                .map { it.trim().uppercase() }
                .firstOrNull { it.length == 8 && it.startsWith("18DAF1") && it != "18DAF118" }
                ?.takeLast(2)
                ?: "10"
            listOf("ATCP18", "ATSHDA${ecuByte}F1")
        } else {
            val physicalReqId = observedEcus
                .map { it.trim().uppercase() }
                .firstOrNull { it.length == 3 && it != "7E9" && it.toIntOrNull(16) in 0x7E8..0x7EF }
                ?.toIntOrNull(16)
                ?.let { (it - 8).toString(16).uppercase().padStart(3, '0') }
                ?: "7E0"
            listOf("ATSH$physicalReqId")
        }

        var headerTouched = false
        try {
            for (cmd in setupCommands) {
                when (val sw = session.executeRaw(cmd, timeoutMs = 2_500L)) {
                    is ObdOutcome.TransportFailure -> return primary.first to sw
                    is ObdOutcome.Timeout -> if (!sw.resynced) return primary.first to sw else return primary
                    is ObdOutcome.Success -> if (!sw.acknowledgesElmSetting(cmd)) return primary
                    else -> return primary
                }
                headerTouched = true
            }
            val phys = queryUdsDtcsWithMaskFallback(
                timeoutMs = timeoutMs,
                notes = notes,
                includeBroadMasks = includeBroadMasks
            )
            val physRes = phys.second
            if (physRes is ObdOutcome.TransportFailure ||
                (physRes is ObdOutcome.Timeout && !physRes.resynced)
            ) {
                return phys
            }
            if (physRes is ObdOutcome.Success && filterValidUdsDtcMessages(physRes.value).any { it.payload.size >= 7 }) {
                return phys
            }
            return if (primaryRes is ObdOutcome.Success) primary else phys
        } finally {
            if (headerTouched) {
                withContext(NonCancellable) {
                    val restored = restoreDefaultElmHeader(
                        session = session,
                        protocolFamily = protocolFamily,
                        vehicleProfile = vehicleProfile,
                        customInitCommands = customInitCommands,
                        timeoutMs = 3_000L,
                        negotiatedInitCommands = negotiatedInitCommands,
                        protocol = protocol
                    )
                    if (!restored) session.closeUnusableTransport()
                }
            }
        }
    }

    private suspend fun scanUdsDtcs(now: Long): ObdOutcome<DtcScanResult> {
        val notes = mutableListOf("UDS ISO 14229 Service 0x19 (3-byte DTC + FTB)")
        val (usedCmd, res) = queryUdsDtcsWithMaskFallback(notes = notes)
        if (res is ObdOutcome.Success) {
            val valid = res.value.filter { msg ->
                val payload = msg.payload
                payload.size >= 3 && payload[1] == 0x02.toByte() && (payload.size - 3) % 4 == 0
            }
            if (valid.isEmpty()) return ObdOutcome.ParseFailure("Invalid UDS trouble code response", "")
            val decoded = UdsAndZevEngine.decodeUdsDtcs(valid, now)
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
            else -> {
                @Suppress("UNCHECKED_CAST")
                res03 as ObdOutcome<DtcScanResult>
            }
        }
    }

    private suspend fun queryUdsDtcsWithMaskFallback(
        timeoutMs: Long = 6_000L,
        notes: MutableList<String>? = null,
        includeBroadMasks: Boolean = false
    ): Pair<String, ObdOutcome<List<EcuMessage>>> {
        val candidates = listOf(UdsAndZevEngine.READ_DTC_BY_MASK_CMD, "190209", "190208")
        var lastCmd = candidates.first()
        var lastOutcome: ObdOutcome<List<EcuMessage>> = ObdOutcome.NoData("")
        var emptySuccess: Pair<String, ObdOutcome<List<EcuMessage>>>? = null
        for ((index, cmd) in candidates.withIndex()) {
            lastCmd = cmd
            val outcome = queryMessages(cmd, requestedService = 0x19, timeoutMs = timeoutMs)
            lastOutcome = outcome
            if (outcome is ObdOutcome.NegativeResponse) {
                if (outcome.nrc == 0x11) return cmd to outcome
                if ((outcome.nrc == 0x31 || outcome.nrc == 0x12) && index < candidates.lastIndex) {
                    val nrcHex = outcome.nrc.toString(16).uppercase().padStart(2, '0')
                    notes?.add("ECU rejected UDS mask ${cmd.takeLast(2)} (NRC 0x$nrcHex); retrying narrower mask.")
                    continue
                }
                return cmd to outcome
            }
            if (outcome is ObdOutcome.Success) {
                val valid = filterValidUdsDtcMessages(outcome.value)
                if (valid.any { it.payload.size >= 7 }) return cmd to outcome
                if (valid.isNotEmpty() && emptySuccess == null) emptySuccess = cmd to outcome
                break
            }
            return cmd to outcome
        }
        if (emptySuccess != null) {
            val broadMasks = if (includeBroadMasks) listOf("19020F", "19022F", "1902FF") else listOf("19020F")
            for (cmd in broadMasks) {
                val outcome = queryMessages(cmd, requestedService = 0x19, timeoutMs = timeoutMs)
                if (outcome is ObdOutcome.TransportFailure || (outcome is ObdOutcome.Timeout && !outcome.resynced)) {
                    return cmd to outcome
                }
                if (outcome is ObdOutcome.NegativeResponse && outcome.nrc == 0x11) break
                if (outcome is ObdOutcome.Success && filterValidUdsDtcMessages(outcome.value).any { it.payload.size >= 7 }) {
                    return cmd to outcome
                }
            }
            return emptySuccess
        }
        return lastCmd to lastOutcome
    }

    private suspend fun scanJ1939Dtcs(now: Long): ObdOutcome<DtcScanResult> {
        val dm1 = queryJ1939FaultFrames(J1939Decoder.PGN_DM1, now)
        if (dm1 !is ObdOutcome.Success) return dm1.asFailure()

        val dm2 = queryJ1939FaultFrames(J1939Decoder.PGN_DM2, now)
        if (dm2 is ObdOutcome.TransportFailure || dm2 is ObdOutcome.VehicleUnreachable ||
            (dm2 is ObdOutcome.Timeout && !dm2.resynced)
        ) return dm2.asFailure()

        val notes = mutableListOf("SAE J1939-73 DM1 (Active) & DM2 (Previously Active) SPN/FMI scan")
        val previousFaults = if (dm2 is ObdOutcome.Success) {
            dm2.value.dm2Dtcs
        } else {
            notes += "DM2 unavailable: ${describeOutcomeFailure(dm2)}."
            emptyList()
        }
        return ObdOutcome.Success(
            DtcScanResult(
                stored = dm1.value.dm1Dtcs,
                pending = previousFaults,
                permanent = emptyList(),
                milOn = dm1.value.milOn,
                ecuReportedDtcCount = null,
                modeNotes = notes,
                scannedAtMs = now
            )
        )
    }

    private suspend fun queryJ1939FaultFrames(
        pgn: Int,
        now: Long
    ): ObdOutcome<J1939DecodeResult> {
        val command = J1939Decoder.requestPgnCommand(pgn)
        val response = session.executeRaw(command, timeoutMs = 5_000L)
        if (response !is ObdOutcome.Success) return response.asFailure()
        val lines = ElmResponseNormalizer.normalizeLines(response.value, command)
        ElmResponseNormalizer.classifyAdapterError(lines, response.value)?.let { return it }
        if (J1939Decoder.parseLines(lines).none { it.header.pgn == pgn && it.data.size >= 6 }) {
            return ObdOutcome.ParseFailure("No usable J1939 fault frame for the requested message", response.value)
        }
        return ObdOutcome.Success(J1939Decoder.decodeLines(lines, now))
    }

    private suspend fun scanAldlDtcs(now: Long): ObdOutcome<DtcScanResult> {
        val res = session.executeRaw("ALDL_DTC", timeoutMs = 5_000L)
        if (res !is ObdOutcome.Success) return res.asFailure()

        val lines = ElmResponseNormalizer.normalizeLines(res.value, "ALDL_DTC")
        ElmResponseNormalizer.classifyAdapterError(lines, res.value)?.let { return it }
        val parsed = lines.asSequence()
            .filter { it.startsWith("ALDL ", ignoreCase = true) }
            .mapNotNull { line ->
                val tokens = line.substringAfter(' ').trim().split(Regex("\\s+"))
                val bytes = tokens.mapNotNull { it.takeIf { token -> token.length == 2 }?.toIntOrNull(16) }
                if (bytes.any { it !in 0..0xFF } || bytes.size != tokens.size) null
                else bytes.map { it.toByte() }.toByteArray()
            }
            .firstOrNull { frame ->
                frame.size >= 25 && (frame[0].toInt() and 0xFF) == GmAldlProtocol.DEFAULT_ECM_ID &&
                    frame[2] == 0x01.toByte() && (frame[1].toInt() and 0xFF) - 0x55 + 3 == frame.size &&
                    GmAldlProtocol.verifyChecksum(frame)
            } ?: return ObdOutcome.ParseFailure("No valid GM ALDL fault-data response", res.value)
        val decoded = GmAldlProtocol.decodeOpelBlazerFrame(parsed, now)
        return ObdOutcome.Success(
            DtcScanResult(
                stored = decoded.dtcs,
                pending = emptyList(),
                permanent = emptyList(),
                milOn = decoded.milOn,
                ecuReportedDtcCount = null,
                modeNotes = listOf("GM ALDL 8192 baud Mode 1 malfunction flags (Opel Blazer / Delco)"),
                scannedAtMs = now
            )
        )
    }

    private suspend fun queryHondaDirectDtcs(now: Long): ObdOutcome<DtcScanResult>? {
        val rawRes = session.executeRaw("HONDA_DTC", timeoutMs = 4_000L)
        if (rawRes !is ObdOutcome.Success) {
            return if (rawRes is ObdOutcome.TransportFailure || (rawRes is ObdOutcome.Timeout && !rawRes.resynced)) {
                rawRes.asFailure()
            } else {
                null
            }
        }
        val lines = ElmResponseNormalizer.normalizeLines(rawRes.value, "HONDA_DTC")
        if (ElmResponseNormalizer.classifyAdapterError(lines, rawRes.value) != null) return null
        val dtcLine = lines.firstOrNull { it.startsWith("HONDA_DTC", ignoreCase = true) } ?: return null
        val hexPart = dtcLine.removePrefix("HONDA_DTC").trim()
        val stored = if (hexPart.equals("NONE", ignoreCase = true) || hexPart.isEmpty()) {
            emptyList()
        } else {
            val tokens = hexPart.split(Regex("\\s+"))
            val frame = tokens.mapNotNull { it.takeIf { t -> t.length == 2 }?.toIntOrNull(16)?.toByte() }.toByteArray()
            RawKlineProtocols.HondaKeihin.decodeDtcFrame(frame, now)
        }
        return ObdOutcome.Success(
            DtcScanResult(
                stored = stored,
                pending = emptyList(),
                permanent = emptyList(),
                milOn = stored.isNotEmpty(),
                ecuReportedDtcCount = stored.size,
                modeNotes = listOf("Honda PGM-FI Keihin 10400 baud K-Line blink table (0x74/0x73)"),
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

        val messages = IsoTpReassembler.parseCompleteMessages(lines, protocolFamily)
        val expectedSid = (requestedService + 0x40).toByte()
        val readsGenericDtcs = requestedService == 0x03 || requestedService == 0x07 || requestedService == 0x0A
        val matchingSid = messages.filter { it.payload.firstOrNull() == expectedSid }
        val positive = if (!readsGenericDtcs) {
            matchingSid
        } else if (matchingSid.size > 1 &&
            matchingSid.all { it.framing == WireFraming.BARE || it.framing == WireFraming.LEGACY_HEADER }
        ) {
            val sidInt = expectedSid.toInt() and 0xFF
            matchingSid.groupBy { it.ecuAddress }.values.flatMap { ecuMsgs ->
                when {
                    ecuMsgs.all { DtcDecoder.hasCompleteCodeList(it, protocolFamily) } -> ecuMsgs
                    ecuMsgs.size > 1 && DtcDecoder.hasCompleteMultiFrameGroup(ecuMsgs, sidInt, protocolFamily) -> ecuMsgs
                    else -> ecuMsgs.filter { DtcDecoder.hasCompleteCodeList(it, protocolFamily) }
                }
            }
        } else {
            matchingSid.filter { DtcDecoder.hasCompleteCodeList(it, protocolFamily) }
        }
        if (positive.isNotEmpty()) return ObdOutcome.Success(positive)
        return IsoTpReassembler.extractNegativeResponse(messages, requestedService)
            ?: ObdOutcome.ParseFailure("No complete response for diagnostic command $command", rawOutcome.value)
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

private fun defaultLegacyFunctionalHeader(protocol: ObdProtocol): String? = when (protocol) {
    ObdProtocol.ISO_14230_4_KWP_5BAUD,
    ObdProtocol.ISO_14230_4_KWP_FAST -> "ATSHC133F1"
    ObdProtocol.SAE_J1850_PWM -> "ATSH616AF1"
    ObdProtocol.SAE_J1850_VPW,
    ObdProtocol.ISO_9141_2 -> "ATSH686AF1"
    else -> null
}

internal suspend fun restoreDefaultElmHeader(
    session: Elm327Session,
    protocolFamily: ProtocolFamily,
    vehicleProfile: VehicleProtocolProfile,
    customInitCommands: List<String>,
    timeoutMs: Long,
    negotiatedInitCommands: List<String> = emptyList(),
    protocol: ObdProtocol = ObdProtocol.AUTO
): Boolean {
    val effectiveCommands = negotiatedInitCommands.ifEmpty {
        (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
    }
    val defaultHeader = effectiveCommands.lastOrNull { it.startsWith("ATSH") }
    val defaultPriority = effectiveCommands.lastOrNull { it.startsWith("ATCP") }
    val restore = when (protocolFamily) {
        ProtocolFamily.CAN_29BIT -> listOf(defaultPriority ?: "ATCP18", defaultHeader ?: "ATSHDB33F1")
        ProtocolFamily.CAN_11BIT -> listOf(defaultHeader ?: "ATSH7DF")
        ProtocolFamily.LEGACY -> listOf(defaultHeader ?: defaultLegacyFunctionalHeader(protocol) ?: return false)
        else -> listOf(defaultHeader ?: return false)
    }
    return restore.all { cmd -> session.executeRaw(cmd, timeoutMs = timeoutMs).acknowledgesElmSetting(cmd) }
}

private fun ObdOutcome<String>.acknowledgesElmSetting(command: String): Boolean {
    if (this !is ObdOutcome.Success) return false
    val lines = ElmResponseNormalizer.normalizeLines(value, command)
    return lines.any { it.equals("OK", ignoreCase = true) } &&
        ElmResponseNormalizer.classifyAdapterError(lines, value) == null
}

@Suppress("UNCHECKED_CAST")
private fun ObdOutcome<*>.asFailure(): ObdOutcome<Nothing> {
    check(this !is ObdOutcome.Success)
    return this as ObdOutcome<Nothing>
}

package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ObdbProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup
import com.kaivylabs.kivitunerobd.diagnostic.protocol.UdsAndZevEngine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PollingScope {
    PAUSED,
    DASHBOARD,
    LIVE_DATA
}

/**
 * Cooperative live telemetry scheduler supporting visibility scopes, priority weighting,
 * optional CAN multi-PID batching with automatic single-PID fallback, 3-strike PID dropping,
 * and periodic ATRV voltage sampling.
 */
class LivePollingEngine(
    private val session: Elm327Session,
    private val protocol: ObdProtocol,
    private val store: LiveTelemetryStore,
    private val supportsMultiPid: Boolean = true,
    private val pollTimeoutMs: Long = 1_500L,
    private val atrvIntervalMs: Long = 5_000L,
    private val minUiEmitIntervalMs: Long = 65L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onReadingsDecoded: (List<DecodedPidReading>) -> Unit = {},
    private val onLinkLost: (String) -> Unit = {},
    private val vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    private val customAdx: AdxProfile? = null,
    private val customObdb: ObdbProfile? = null,
    private val customAdxProvider: () -> AdxProfile? = { customAdx },
    private val customObdbProvider: () -> ObdbProfile? = { customObdb },
    private val customInitCommands: List<String> = emptyList(),
    private val mode01AdvertisedPids: Set<Int>? = null,
    private val negotiatedInitCommands: List<String> = emptyList()
) {
    private val _snapshot = MutableStateFlow(store.snapshot())
    val snapshot: StateFlow<LiveTelemetrySnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var currentScope: PollingScope = PollingScope.DASHBOARD

    @Volatile
    private var selectedLivePids: Set<Int> = emptySet()

    private val protocolSupportsMultiPid: Boolean =
        protocol.family == ProtocolFamily.CAN_11BIT || protocol.family == ProtocolFamily.CAN_29BIT

    @Volatile
    private var multiPidAllowed: Boolean = supportsMultiPid && protocolSupportsMultiPid

    @Volatile
    private var cycleDelayMs: Long = 60L

    @Volatile
    private var activeAtrvIntervalMs: Long = atrvIntervalMs

    @Volatile
    private var maxBatchSizeCap: Int = MAX_MULTI_PID_BATCH

    @Volatile
    private var hasPendingUiSnapshot: Boolean = false

    @Volatile
    private var lastUiEmitMonoMs: Long = 0L

    private var loopJob: Job? = null

    fun setScope(scope: PollingScope) {
        currentScope = scope
    }

    fun setSelectedLivePids(pids: Set<Int>) {
        selectedLivePids = pids
    }

    fun updatePollingConfig(preset: PollingRatePreset, enableMultiPid: Boolean) {
        cycleDelayMs = preset.cycleDelayMs
        activeAtrvIntervalMs = preset.atrvIntervalMs
        maxBatchSizeCap = preset.maxBatchSize.coerceIn(1, 6)
        multiPidAllowed = enableMultiPid && supportsMultiPid && protocolSupportsMultiPid
    }

    private fun markSnapshotDirtyAndEmitIfDue(force: Boolean = false) {
        hasPendingUiSnapshot = true
        val nowMono = System.nanoTime() / 1_000_000L
        if (force || lastUiEmitMonoMs == 0L || (nowMono - lastUiEmitMonoMs) >= minUiEmitIntervalMs) {
            _snapshot.value = store.snapshot()
            lastUiEmitMonoMs = nowMono
            hasPendingUiSnapshot = false
        }
    }

    fun start(scope: CoroutineScope) {
        if (loopJob?.isActive == true) return
        _snapshot.value = store.snapshot()
        lastUiEmitMonoMs = 0L
        hasPendingUiSnapshot = false
        loopJob = scope.launch(Dispatchers.IO) {
            val lastPolledMs = mutableMapOf<Int, Long>()
            var lastKeepaliveMs = clockMs()
            var lastAtrvMs = 0L
            var consecutiveTransportErrors = 0
            var extendedCursor = 0
            var consecutiveJobdMode21Misses = 0
            var jobdMode21Disabled = false

            while (isActive) {
                if (currentScope == PollingScope.PAUSED || session.isPollingSuspended.value) {
                    if (hasPendingUiSnapshot) {
                        markSnapshotDirtyAndEmitIfDue(force = true)
                    }
                    if (currentScope == PollingScope.PAUSED &&
                        !session.isPollingSuspended.value &&
                        protocol.family == ProtocolFamily.LEGACY &&
                        (clockMs() - lastKeepaliveMs) >= LEGACY_KEEPALIVE_INTERVAL_MS
                    ) {
                        val kaCmd = if (vehicleProfile.group == ProtocolGroup.JOBD_JAPAN) "3E" else "0100"
                        when (val kaRes = session.executeRaw(kaCmd, timeoutMs = pollTimeoutMs)) {
                            is ObdOutcome.TransportFailure -> {
                                onLinkLost(kaRes.reason)
                                break
                            }
                            else -> lastKeepaliveMs = clockMs()
                        }
                    } else {
                        delay(120L)
                    }
                    continue
                }
                lastKeepaliveMs = clockMs()

                val now = clockMs()
                if (now - lastAtrvMs >= activeAtrvIntervalMs) {
                    when (val voltRes = session.executeRaw("ATRV", timeoutMs = pollTimeoutMs)) {
                        is ObdOutcome.Success -> {
                            ElmResponseNormalizer.parseVoltage(voltRes.value)?.let { volts ->
                                store.recordAdapterVoltage(volts, clockMs())
                                markSnapshotDirtyAndEmitIfDue(force = false)
                            }
                            lastAtrvMs = clockMs()
                            consecutiveTransportErrors = 0
                        }
                        is ObdOutcome.TransportFailure -> {
                            onLinkLost(voltRes.reason)
                            break
                        }
                        is ObdOutcome.Timeout -> {
                            if (!voltRes.resynced || ++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter stopped responding during voltage read.")
                                break
                            }
                        }
                        else -> lastAtrvMs = clockMs()
                    }
                }

                val candidates = resolveCandidates()
                val mode01Candidates = candidates.filterTo(linkedSetOf()) { pid ->
                    pid in 0x01..0xFF && (mode01AdvertisedPids == null || pid in mode01AdvertisedPids)
                }
                val activeCustomObdb = customObdbProvider()
                val hasCustomCommands = activeCustomObdb?.commands?.isNotEmpty() == true
                val usesExtendedCycle = vehicleProfile != VehicleProtocolProfile.OBD2_AUTO &&
                    vehicleProfile != VehicleProtocolProfile.MOTORCYCLE_EURO5_CAN
                if (candidates.isEmpty() && !usesExtendedCycle && !hasCustomCommands) {
                    delay(200L)
                    continue
                }

                if (usesExtendedCycle) {
                    val skipJobdMode21 = vehicleProfile.group == ProtocolGroup.JOBD_JAPAN && jobdMode21Disabled
                    if (!skipJobdMode21) {
                        when (val extStatus = pollExtendedProfileStep(extendedCursor++)) {
                            PollStepStatus.FATAL -> break
                            PollStepStatus.TIMEOUT -> {
                                if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                    onLinkLost("Adapter timed out during extended protocol polling.")
                                    break
                                }
                            }
                            PollStepStatus.TRANSIENT -> {
                                if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                    onLinkLost("Adapter bus errors persisted during extended protocol polling.")
                                    break
                                }
                            }
                            PollStepStatus.OK -> {
                                consecutiveTransportErrors = 0
                                if (vehicleProfile.group == ProtocolGroup.JOBD_JAPAN) {
                                    consecutiveJobdMode21Misses = 0
                                }
                            }
                            PollStepStatus.MISS -> {
                                consecutiveTransportErrors = 0
                                if (vehicleProfile.group == ProtocolGroup.JOBD_JAPAN && mode01Candidates.isNotEmpty()) {
                                    if (++consecutiveJobdMode21Misses >= JobdMode21Engine.defaultLocalPids.size) {
                                        jobdMode21Disabled = true
                                    }
                                }
                            }
                        }
                    }
                    if (hasCustomCommands) {
                        when (pollCustomObdbStep(extendedCursor, activeCustomObdb)) {
                            PollStepStatus.FATAL -> break
                            PollStepStatus.TIMEOUT -> {
                                if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                    onLinkLost("Adapter timed out during OBDb polling.")
                                    break
                                }
                            }
                            PollStepStatus.TRANSIENT -> {
                                if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                    onLinkLost("Adapter bus errors persisted during OBDb polling.")
                                    break
                                }
                            }
                            PollStepStatus.OK, PollStepStatus.MISS -> consecutiveTransportErrors = 0
                        }
                    }
                    // Skip redundant Mode 01 cycles when no real Mode 01 sensor PIDs were advertised.
                    if (mode01Candidates.isEmpty() || !vehicleProfile.supportsMode01Fallback) {
                        delay(cycleDelayMs)
                        continue
                    }
                } else if (hasCustomCommands && (extendedCursor++ % 4 == 0)) {
                    if (pollCustomObdbStep(extendedCursor, activeCustomObdb) == PollStepStatus.FATAL) break
                }

                if (mode01Candidates.isEmpty()) {
                    delay(120L)
                    continue
                }

                val batchSize = if (multiPidAllowed && mode01Candidates.size > 1) maxBatchSizeCap else 1
                val batch = PriorityPollScheduler.selectNextPids(
                    candidates = mode01Candidates,
                    lastPolledMs = lastPolledMs,
                    nowMs = clockMs(),
                    maxBatchSize = batchSize
                )
                if (batch.isEmpty()) {
                    delay(100L)
                    continue
                }

                val stepTimestamp = clockMs()
                if (batch.size > 1) {
                    val cmd = "01" + batch.joinToString("") { it.toHex2() }
                    when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
                        is ObdOutcome.Success -> {
                            val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                            val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                            if (err != null) {
                                if (err is ObdOutcome.AdapterError) {
                                    handleTransientAdapterError(err.token)
                                } else {
                                    // ECU or adapter rejected multi-PID; fall back cleanly to single-PID.
                                    multiPidAllowed = false
                                    when (pollSinglePid(batch.first(), lastPolledMs)) {
                                        PollStepStatus.FATAL -> break
                                        PollStepStatus.OK -> consecutiveTransportErrors = 0
                                        else -> Unit
                                    }
                                }
                            } else {
                                val msgs = IsoTpReassembler.parseAndReassemble(lines, protocol.family)
                                val decoded = PidCatalog.decodeMultiPidMode01(batch, msgs, stepTimestamp)
                                if (decoded.isEmpty()) {
                                    multiPidAllowed = false
                                    if (pollSinglePid(batch.first(), lastPolledMs) == PollStepStatus.FATAL) {
                                        break
                                    }
                                } else {
                                    consecutiveTransportErrors = 0
                                    decoded.forEach { lastPolledMs[it.pid] = stepTimestamp }
                                    store.recordReadings(decoded, stepTimestamp)
                                    onReadingsDecoded(decoded)
                                    markSnapshotDirtyAndEmitIfDue(force = false)
                                }
                            }
                        }
                        is ObdOutcome.TransportFailure -> {
                            onLinkLost(res.reason)
                            break
                        }
                        is ObdOutcome.Timeout -> {
                            if (!res.resynced || ++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter timed out during live telemetry polling.")
                                break
                            }
                        }
                        else -> {
                            multiPidAllowed = false
                        }
                    }
                } else {
                    when (pollSinglePid(batch.first(), lastPolledMs)) {
                        PollStepStatus.FATAL -> break
                        PollStepStatus.TIMEOUT -> {
                            if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter timed out repeatedly.")
                                break
                            }
                        }
                        PollStepStatus.TRANSIENT -> {
                            if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter bus errors persisted during polling.")
                                break
                            }
                        }
                        PollStepStatus.OK -> consecutiveTransportErrors = 0
                        PollStepStatus.MISS -> consecutiveTransportErrors = 0
                    }
                }

                delay(cycleDelayMs)
            }
        }
    }

    suspend fun stop() {
        val job = loopJob
        loopJob = null
        job?.cancel()
        runCatching { job?.join() }
        if (hasPendingUiSnapshot) {
            _snapshot.value = store.snapshot()
            hasPendingUiSnapshot = false
        }
    }

    private enum class PollStepStatus { OK, MISS, TRANSIENT, TIMEOUT, FATAL }

    private suspend fun pollSinglePid(
        pid: Int,
        lastPolledMs: MutableMap<Int, Long>
    ): PollStepStatus {
        val cmd = "01${pid.toHex2()}"
        val now = clockMs()
        lastPolledMs[pid] = now
        return when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                if (err is ObdOutcome.AdapterError) {
                    val fatalMsg = handleTransientAdapterError(err.token)
                    if (fatalMsg != null) {
                        onLinkLost(fatalMsg)
                        PollStepStatus.FATAL
                    } else {
                        PollStepStatus.TRANSIENT
                    }
                } else if (err != null) {
                    store.recordMiss(pid)
                    markSnapshotDirtyAndEmitIfDue(force = false)
                    PollStepStatus.MISS
                } else {
                    val msgs = IsoTpReassembler.parseAndReassemble(lines, protocol.family)
                    val decoded = PidCatalog.decodeMode01(pid, msgs, clockMs())
                    if (decoded.isNotEmpty()) {
                        store.recordReadings(decoded, clockMs())
                        onReadingsDecoded(decoded)
                        markSnapshotDirtyAndEmitIfDue(force = false)
                        PollStepStatus.OK
                    } else {
                        val nrc = IsoTpReassembler.extractNegativeResponse(msgs, 0x01)?.nrc
                        if (nrc == 0x21 || nrc == 0x78) {
                            delay(80L)
                            PollStepStatus.TRANSIENT
                        } else {
                            store.recordMiss(pid)
                            markSnapshotDirtyAndEmitIfDue(force = false)
                            PollStepStatus.MISS
                        }
                    }
                }
            }
            is ObdOutcome.TransportFailure -> {
                onLinkLost(res.reason)
                PollStepStatus.FATAL
            }
            is ObdOutcome.Timeout -> {
                if (!res.resynced) {
                    onLinkLost("Adapter unresponsive on $cmd.")
                    PollStepStatus.FATAL
                } else {
                    PollStepStatus.TIMEOUT
                }
            }
            else -> {
                store.recordMiss(pid)
                markSnapshotDirtyAndEmitIfDue(force = false)
                PollStepStatus.MISS
            }
        }
    }

    private suspend fun handleTransientAdapterError(token: String): String? {
        return when (token) {
            "STOPPED", "BUS BUSY" -> {
                delay(120L)
                null
            }
            "LV RESET", "BUFFER FULL", "<DATA ERROR", "DATA ERROR", "RX ERROR" -> {
                recoverAdapterWarmStart()
            }
            "CAN ERROR", "BUS ERROR", "FB ERROR" -> {
                recoverProtocolBus()
            }
            else -> null
        }
    }

    private suspend fun recoverAdapterWarmStart(): String? {
        val warmRes = session.executeRaw("ATWS", timeoutMs = pollTimeoutMs)
        if (warmRes is ObdOutcome.TransportFailure) return warmRes.reason
        delay(120L)
        for (cmd in listOf("ATE0", "ATL0", "ATS1", "ATH1", "ATCAF1", "ATAL")) {
            val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)
            if (res is ObdOutcome.TransportFailure) return res.reason
        }
        val protoRes = session.executeRaw("ATSP${protocol.code}", timeoutMs = pollTimeoutMs)
        if (protoRes is ObdOutcome.TransportFailure) return protoRes.reason
        return reapplyExtendedInitCommands()
    }

    private suspend fun recoverProtocolBus(): String? {
        val closeRes = session.executeRaw("ATPC", timeoutMs = pollTimeoutMs)
        if (closeRes is ObdOutcome.TransportFailure) return closeRes.reason
        delay(100L)
        val protoRes = session.executeRaw("ATSP${protocol.code}", timeoutMs = pollTimeoutMs)
        if (protoRes is ObdOutcome.TransportFailure) return protoRes.reason
        return reapplyExtendedInitCommands()
    }

    private suspend fun reapplyExtendedInitCommands(): String? {
        val extras = negotiatedInitCommands.ifEmpty {
            (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
        }
        for (cmd in extras) {
            val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)
            if (res is ObdOutcome.TransportFailure) return res.reason
        }
        return null
    }

    private fun resolveCandidates(): Set<Int> {
        val knownSupported = store.activeCandidates()
            .filter { PidCatalog.find(it) != null }
            .toSet()
        if (knownSupported.isEmpty()) return emptySet()

        return when (currentScope) {
            PollingScope.PAUSED -> emptySet()
            PollingScope.DASHBOARD -> {
                val filtered = knownSupported.intersect(DASHBOARD_PIDS)
                filtered.ifEmpty { knownSupported.take(6).toSet() }
            }
            PollingScope.LIVE_DATA -> {
                val focused = selectedLivePids.intersect(knownSupported)
                if (focused.isNotEmpty()) focused else knownSupported
            }
        }
    }

    private suspend fun pollExtendedProfileStep(cursor: Int): PollStepStatus {
        val ts = clockMs()
        return when (vehicleProfile) {
            VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> {
                when (val res = session.executeRaw("ALDL_POLL", timeoutMs = pollTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> {
                        onLinkLost(res.reason)
                        PollStepStatus.FATAL
                    }
                    is ObdOutcome.Timeout -> {
                        if (!res.resynced) {
                            onLinkLost("Adapter unresponsive on ALDL poll.")
                            PollStepStatus.FATAL
                        } else {
                            PollStepStatus.TIMEOUT
                        }
                    }
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(res.value, "ALDL_POLL")
                        val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                        if (err is ObdOutcome.AdapterError) {
                            val fatalMsg = handleTransientAdapterError(err.token)
                            if (fatalMsg != null) {
                                onLinkLost(fatalMsg)
                                PollStepStatus.FATAL
                            } else {
                                PollStepStatus.TRANSIENT
                            }
                        } else {
                            val hexBody = lines
                                .firstOrNull { it.startsWith("ALDL", ignoreCase = true) }
                                ?.removePrefix("ALDL")
                                ?.trim()
                                ?: return PollStepStatus.MISS
                            val frame = hexBody.split(Regex("\\s+"))
                                .mapNotNull { it.toIntOrNull(16)?.toByte() }
                                .toByteArray()
                            val decoded = GmAldlProtocol.decodeOpelBlazerFrame(frame, ts, customAdxProvider())
                            recordDecodedBatch(decoded.readings, ts)
                            if (decoded.readings.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                        }
                    }
                    else -> PollStepStatus.MISS
                }
            }
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY -> {
                val pgns = J1939Decoder.defaultTelemetryPgns
                val pgn = pgns[cursor % pgns.size]
                val cmd = J1939Decoder.requestPgnCommand(pgn)
                when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> {
                        onLinkLost(res.reason)
                        PollStepStatus.FATAL
                    }
                    is ObdOutcome.Timeout -> {
                        if (!res.resynced) {
                            onLinkLost("Adapter unresponsive on J1939 request.")
                            PollStepStatus.FATAL
                        } else {
                            PollStepStatus.TIMEOUT
                        }
                    }
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                        val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                        if (err is ObdOutcome.AdapterError) {
                            val fatalMsg = handleTransientAdapterError(err.token)
                            if (fatalMsg != null) {
                                onLinkLost(fatalMsg)
                                PollStepStatus.FATAL
                            } else {
                                PollStepStatus.TRANSIENT
                            }
                        } else if (err != null) {
                            PollStepStatus.MISS
                        } else {
                            val decoded = J1939Decoder.decodeLines(lines, ts)
                            recordDecodedBatch(decoded.readings, ts)
                            if (decoded.readings.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                        }
                    }
                    else -> PollStepStatus.MISS
                }
            }
            VehicleProtocolProfile.UDS_EV_ZEVON_UDS, VehicleProtocolProfile.DOIP_ETHERNET_UDS -> {
                if (cursor % 8 == 0) {
                    val tpRes = session.executeRaw(UdsAndZevEngine.TESTER_PRESENT_CMD, timeoutMs = pollTimeoutMs)
                    if (tpRes is ObdOutcome.TransportFailure) {
                        onLinkLost(tpRes.reason)
                        return PollStepStatus.FATAL
                    }
                }
                val dids = if (vehicleProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS) {
                    UdsAndZevEngine.defaultDoipDids
                } else {
                    UdsAndZevEngine.defaultEvDids
                }
                val did = dids[cursor % dids.size]
                val cmd = UdsAndZevEngine.readDidCommand(did)
                when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> {
                        onLinkLost(res.reason)
                        PollStepStatus.FATAL
                    }
                    is ObdOutcome.Timeout -> {
                        if (!res.resynced) {
                            onLinkLost("Adapter unresponsive on UDS $cmd.")
                            PollStepStatus.FATAL
                        } else {
                            PollStepStatus.TIMEOUT
                        }
                    }
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                        val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                        if (err is ObdOutcome.AdapterError) {
                            val fatalMsg = handleTransientAdapterError(err.token)
                            if (fatalMsg != null) {
                                onLinkLost(fatalMsg)
                                PollStepStatus.FATAL
                            } else {
                                PollStepStatus.TRANSIENT
                            }
                        } else if (err != null) {
                            PollStepStatus.MISS
                        } else {
                            val msgs = IsoTpReassembler.parseAndReassemble(lines, protocol.family)
                            val decoded = UdsAndZevEngine.decodeReadDataById(did, msgs, ts).toMutableList()
                            // Compute HV Pack Power (kW) only when Voltage (0xF491) or Current (0xF492) freshly updates.
                            if (decoded.isNotEmpty() && (did == 0xF491 || did == 0xF492)) {
                                val snap = store.snapshot()
                                val hvV = decoded.firstOrNull { it.pid == PidCatalog.EXT_EV_PACK_VOLTAGE }?.value
                                    ?: snap.latestReadings[PidCatalog.EXT_EV_PACK_VOLTAGE]?.value
                                val hvA = decoded.firstOrNull { it.pid == PidCatalog.EXT_EV_PACK_CURRENT }?.value
                                    ?: snap.latestReadings[PidCatalog.EXT_EV_PACK_CURRENT]?.value
                                if (hvV != null && hvA != null) {
                                    decoded += DecodedPidReading(
                                        pid = PidCatalog.EXT_EV_PACK_POWER,
                                        ecuAddress = decoded.first().ecuAddress,
                                        value = (hvV * hvA) / 1000.0,
                                        unitKind = UnitKind.POWER_KW,
                                        timestampMs = ts
                                    )
                                }
                            }
                            recordDecodedBatch(decoded, ts)
                            if (decoded.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                        }
                    }
                    else -> PollStepStatus.MISS
                }
            }
            VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            VehicleProtocolProfile.JOBD_NISSAN_KLINE,
            VehicleProtocolProfile.JOBD_HONDA_MITSUBISHI,
            VehicleProtocolProfile.CUSTOM_ELM_INIT -> {
                val localPids = JobdMode21Engine.defaultLocalPids
                val localPid = localPids[cursor % localPids.size]
                val cmd = "21" + localPid.toHex2()
                when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> {
                        onLinkLost(res.reason)
                        PollStepStatus.FATAL
                    }
                    is ObdOutcome.Timeout -> {
                        if (!res.resynced) {
                            onLinkLost("Adapter unresponsive on JOBD $cmd.")
                            PollStepStatus.FATAL
                        } else {
                            PollStepStatus.TIMEOUT
                        }
                    }
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                        val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                        if (err is ObdOutcome.AdapterError) {
                            val fatalMsg = handleTransientAdapterError(err.token)
                            if (fatalMsg != null) {
                                onLinkLost(fatalMsg)
                                return PollStepStatus.FATAL
                            }
                            return PollStepStatus.TRANSIENT
                        }
                        var decoded = if (err == null) {
                            val msgs = IsoTpReassembler.parseAndReassemble(lines, ProtocolFamily.LEGACY)
                            JobdMode21Engine.decodeMode21(localPid, msgs, ts)
                        } else {
                            emptyList()
                        }
                        if (decoded.isEmpty() && vehicleProfile == VehicleProtocolProfile.JOBD_NISSAN_KLINE) {
                            val atbd = session.executeRaw("ATBD", timeoutMs = pollTimeoutMs)
                            if (atbd is ObdOutcome.Success) {
                                decoded = JobdMode21Engine.decodeNissanSingleByteHeader(atbd.value, localPid, ts)
                            }
                        }
                        recordDecodedBatch(decoded, ts)
                        if (decoded.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                    }
                    else -> PollStepStatus.MISS
                }
            }
            VehicleProtocolProfile.RAW_KLINE_DIRECT -> {
                val rawPids = listOf(0x0C, 0x0D, 0x05, 0x0F, 0x11)
                val targetPid = rawPids[cursor % rawPids.size]
                pollSinglePid(targetPid, mutableMapOf())
            }
            else -> PollStepStatus.MISS
        }
    }

    private suspend fun pollCustomObdbStep(cursor: Int, obdb: ObdbProfile?): PollStepStatus {
        val cmds = obdb?.commands ?: return PollStepStatus.MISS
        if (cmds.isEmpty()) return PollStepStatus.MISS
        val spec = cmds[cursor % cmds.size]
        val ts = clockMs()
        val header = spec.headerHex?.takeIf { obdbHeaderRegex.matches(it) }
        var changedHeader = false
        try {
            if (header != null) {
                val hdrRes = session.executeRaw("ATSH$header", timeoutMs = pollTimeoutMs)
                if (hdrRes is ObdOutcome.TransportFailure) {
                    onLinkLost(hdrRes.reason)
                    return PollStepStatus.FATAL
                }
                changedHeader = true
            }
            return when (val res = session.executeRaw(spec.commandHex, timeoutMs = pollTimeoutMs)) {
                is ObdOutcome.TransportFailure -> {
                    onLinkLost(res.reason)
                    PollStepStatus.FATAL
                }
                is ObdOutcome.Timeout -> {
                    if (!res.resynced) {
                        onLinkLost("Adapter unresponsive on OBDb ${spec.commandHex}.")
                        PollStepStatus.FATAL
                    } else {
                        PollStepStatus.TIMEOUT
                    }
                }
                is ObdOutcome.Success -> {
                    val lines = ElmResponseNormalizer.normalizeLines(res.value, spec.commandHex)
                    val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                    if (err is ObdOutcome.AdapterError) {
                        val fatalMsg = handleTransientAdapterError(err.token)
                        if (fatalMsg != null) {
                            onLinkLost(fatalMsg)
                            PollStepStatus.FATAL
                        } else {
                            PollStepStatus.TRANSIENT
                        }
                    } else if (err != null) {
                        PollStepStatus.MISS
                    } else {
                        val msgs = IsoTpReassembler.parseAndReassemble(lines, protocol.family)
                        val decoded = UdsAndZevEngine.decodeCustomCommand(spec, msgs, ts)
                        recordDecodedBatch(decoded, ts)
                        if (decoded.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                    }
                }
                else -> PollStepStatus.MISS
            }
        } finally {
            if (changedHeader) {
                withContext(NonCancellable) {
                    restoreDefaultElmHeader(
                        session = session,
                        protocolFamily = protocol.family,
                        vehicleProfile = vehicleProfile,
                        customInitCommands = customInitCommands,
                        timeoutMs = pollTimeoutMs,
                        negotiatedInitCommands = negotiatedInitCommands
                    )
                }
            }
        }
    }

    private fun recordDecodedBatch(decoded: List<DecodedPidReading>, ts: Long) {
        if (decoded.isEmpty()) return
        store.recordReadings(decoded, ts)
        onReadingsDecoded(decoded)
        markSnapshotDirtyAndEmitIfDue(force = false)
    }

    private fun Int.toHex2(): String = (this and 0xFF).toString(16).uppercase().padStart(2, '0')

    companion object {
        private const val MAX_MULTI_PID_BATCH = 3
        private const val MAX_LINK_FAILURES = 5
        private const val LEGACY_KEEPALIVE_INTERVAL_MS = 3_500L
        private val obdbHeaderRegex = Regex("^[0-9A-F]{3}([0-9A-F]{3})?$")
        val DASHBOARD_PIDS = setOf(0x0C, 0x0D, 0x05, 0x0F, 0x42, 0x06, 0x0B, 0x10, 0x11, 0x07)
    }
}

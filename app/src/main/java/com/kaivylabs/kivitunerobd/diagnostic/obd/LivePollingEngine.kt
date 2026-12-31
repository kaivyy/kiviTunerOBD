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
import com.kaivylabs.kivitunerobd.diagnostic.protocol.CustomSignalCommand
import com.kaivylabs.kivitunerobd.diagnostic.protocol.GmAldlProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.J1939Decoder
import com.kaivylabs.kivitunerobd.diagnostic.protocol.JobdMode21Engine
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ObdbProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ObdbSignalSetParser
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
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
    private val negotiatedInitCommands: List<String> = emptyList(),
    private val jobdLocalPids: List<Int> = JobdMode21Engine.defaultLocalPids,
    private val monotonicClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val optimizeSingleEcuResponseTimer: Boolean = false,
    private val onMultiPidRejected: () -> Unit = {}
) {
    private val usesJobd = vehicleProfile.group == ProtocolGroup.JOBD_JAPAN
    private val usesRawKlineMode21 = vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT &&
        jobdLocalPids.isNotEmpty()
    private val jobdTesterPresent = protocol.isKwp &&
        ((usesJobd && (0x00 in jobdLocalPids || "ATSW00" in negotiatedInitCommands)) ||
            usesRawKlineMode21)

    private val _snapshot = MutableStateFlow(store.snapshot())
    val snapshot: StateFlow<LiveTelemetrySnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var currentScope: PollingScope = PollingScope.DASHBOARD

    @Volatile
    private var selectedLivePids: Set<Int> = emptySet()

    private val protocolSupportsMultiPid: Boolean =
        protocol.family == ProtocolFamily.CAN_11BIT || protocol.family == ProtocolFamily.CAN_29BIT

    @Volatile
    private var multiPidRejectedByVehicle: Boolean = false

    @Volatile
    private var multiPidAllowed: Boolean = supportsMultiPid && protocolSupportsMultiPid

    @Volatile
    private var cycleDelayMs: Long = 20L

    private enum class FastAtstState { PENDING, APPLIED, REVERTED }

    private val isLegacyTimingProtocol: Boolean =
        protocol.family == ProtocolFamily.LEGACY || protocol.family == ProtocolFamily.UNKNOWN

    private val fastAtstEligible: Boolean = optimizeSingleEcuResponseTimer &&
        isLegacyTimingProtocol &&
        vehicleProfile.transportMode == ProtocolTransportMode.ELM327 &&
        customInitCommands.none { it.startsWith("ATST") }

    private val fastAtstCommand: String = "ATST28"

    private val baselineAtstCommand: String =
        negotiatedInitCommands.lastOrNull { it.startsWith("ATST") } ?: "ATST62"

    @Volatile
    private var fastAtstState: FastAtstState =
        if (fastAtstEligible) FastAtstState.PENDING else FastAtstState.REVERTED

    private var fastAtstIssueStreak: Int = 0
    private var lastWidebandLambdaMonoMs: Long = 0L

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

    private fun disableMultiPidForSession() {
        val newlyRejected = !multiPidRejectedByVehicle
        multiPidRejectedByVehicle = true
        multiPidAllowed = false
        if (newlyRejected) {
            onMultiPidRejected()
        }
    }

    fun updatePollingConfig(preset: PollingRatePreset, enableMultiPid: Boolean) {
        cycleDelayMs = preset.cycleDelayMs
        activeAtrvIntervalMs = preset.atrvIntervalMs
        maxBatchSizeCap = preset.maxBatchSize.coerceIn(1, 6)
        multiPidAllowed = enableMultiPid && supportsMultiPid && protocolSupportsMultiPid && !multiPidRejectedByVehicle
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
            var lastKeepaliveMs = monotonicClockMs()
            var nextTesterPresentMs = 0L
            var lastAtrvMs = 0L
            var consecutiveTransportErrors = 0
            var extendedCursor = 0
            var obdbCursor = 0
            var standardCycles = 0
            var consecutiveJobdMode21Misses = 0
            var nextJobdProbeMs = 0L

            while (isActive) {
                val monotonicMs = monotonicClockMs()
                if (currentScope == PollingScope.PAUSED || session.isPollingSuspended.value) {
                    if (hasPendingUiSnapshot) {
                        markSnapshotDirtyAndEmitIfDue(force = true)
                    }
                    if (currentScope == PollingScope.PAUSED &&
                        !session.isPollingSuspended.value &&
                        protocol.family == ProtocolFamily.LEGACY &&
                        (monotonicMs - lastKeepaliveMs) >= LEGACY_KEEPALIVE_INTERVAL_MS
                    ) {
                        val kaCmd = if (protocol.isKwp && (usesJobd || usesRawKlineMode21)) "3E" else "0100"
                        when (val kaRes = session.executeRaw(kaCmd, timeoutMs = pollTimeoutMs)) {
                            is ObdOutcome.TransportFailure -> {
                                onLinkLost(kaRes.reason)
                                break
                            }
                            is ObdOutcome.Timeout -> if (!kaRes.resynced) {
                                onLinkLost("Adapter stopped responding during keepalive.")
                                break
                            }
                            else -> Unit
                        }
                        lastKeepaliveMs = monotonicClockMs()
                    }
                    delay(120L)
                    continue
                }
                lastKeepaliveMs = monotonicMs
                if (jobdTesterPresent && monotonicMs >= nextTesterPresentMs) {
                    val keepalive = session.executeRaw("3E", timeoutMs = pollTimeoutMs)
                    if (keepalive is ObdOutcome.TransportFailure || keepalive is ObdOutcome.Timeout && !keepalive.resynced) {
                        onLinkLost("Adapter stopped responding during JOBD keepalive.")
                        break
                    }
                    nextTesterPresentMs = monotonicClockMs() + LEGACY_KEEPALIVE_INTERVAL_MS
                }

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
                    val pollExtended = when {
                        usesJobd -> protocol.isKwp && jobdLocalPids.isNotEmpty() && monotonicMs >= nextJobdProbeMs
                        vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT ->
                            usesRawKlineMode21 && mode01Candidates.isEmpty()
                        else -> true
                    }
                    if (pollExtended) {
                        when (val extStatus = pollExtendedProfileStep(extendedCursor++)) {
                            PollStepStatus.FATAL -> break
                            PollStepStatus.TIMEOUT -> {
                                if (!handleFastAtstFeedback(succeeded = false, suspiciousMissOrTimeout = true)) break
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
                                if (jobdTesterPresent) {
                                    nextTesterPresentMs = maxOf(nextTesterPresentMs, monotonicClockMs() + ACTIVE_JOBD_KEEPALIVE_INTERVAL_MS)
                                }
                                if (vehicleProfile.group == ProtocolGroup.JOBD_JAPAN) {
                                    consecutiveJobdMode21Misses = 0
                                }
                                if (!handleFastAtstFeedback(succeeded = true, suspiciousMissOrTimeout = false)) break
                            }
                            PollStepStatus.MISS -> {
                                consecutiveTransportErrors = 0
                                if (!handleFastAtstFeedback(
                                        succeeded = false,
                                        suspiciousMissOrTimeout = usesJobd && mode01Candidates.isEmpty()
                                    )
                                ) {
                                    break
                                }
                                if (usesJobd && mode01Candidates.isNotEmpty() && ++consecutiveJobdMode21Misses >= 3) {
                                    nextJobdProbeMs = monotonicMs + OPTIONAL_JOBD_RETRY_MS
                                    consecutiveJobdMode21Misses = 0
                                }
                            }
                        }
                    }
                    if (hasCustomCommands) {
                        when (pollCustomObdbStep(obdbCursor++, activeCustomObdb)) {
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
                } else if (hasCustomCommands && standardCycles++ % 4 == 0) {
                    if (pollCustomObdbStep(obdbCursor++, activeCustomObdb) == PollStepStatus.FATAL) break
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
                suspend fun pollSingleAndAccount(targetPid: Int): Boolean {
                    val hadPreviousReading = store.hasReading(targetPid)
                    return when (pollSinglePid(targetPid, lastPolledMs)) {
                        PollStepStatus.FATAL -> false
                        PollStepStatus.TIMEOUT -> {
                            if (!handleFastAtstFeedback(succeeded = false, suspiciousMissOrTimeout = true)) {
                                return false
                            }
                            if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter timed out repeatedly.")
                                return false
                            }
                            true
                        }
                        PollStepStatus.TRANSIENT -> {
                            if (++consecutiveTransportErrors >= MAX_LINK_FAILURES) {
                                onLinkLost("Adapter bus errors persisted during polling.")
                                return false
                            }
                            true
                        }
                        PollStepStatus.OK -> {
                            consecutiveTransportErrors = 0
                            handleFastAtstFeedback(succeeded = true, suspiciousMissOrTimeout = false)
                        }
                        PollStepStatus.MISS -> {
                            consecutiveTransportErrors = 0
                            handleFastAtstFeedback(
                                succeeded = false,
                                suspiciousMissOrTimeout = hadPreviousReading || fastAtstState == FastAtstState.APPLIED
                            )
                        }
                    }
                }

                if (batch.size > 1) {
                    val cmd = "01" + batch.joinToString("") { it.toHex2() }
                    when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
                        is ObdOutcome.Success -> {
                            val lines = ElmResponseNormalizer.normalizeLines(res.value, cmd)
                            val err = ElmResponseNormalizer.classifyAdapterError(lines, res.value)
                            if (err != null) {
                                disableMultiPidForSession()
                                if (err is ObdOutcome.AdapterError) {
                                    delay(80L)
                                }
                                if (!pollSingleAndAccount(batch.first())) break
                            } else {
                                val msgs = IsoTpReassembler.parseCompleteMessages(lines, protocol.family)
                                val decoded = PidCatalog.decodeMultiPidMode01(batch, msgs, stepTimestamp)
                                if (decoded.isEmpty()) {
                                    disableMultiPidForSession()
                                    if (!pollSingleAndAccount(batch.first())) break
                                } else {
                                    consecutiveTransportErrors = 0
                                    batch.forEach { lastPolledMs[it] = stepTimestamp }
                                    if (decoded.mapTo(hashSetOf()) { it.pid }.size < batch.size) {
                                        disableMultiPidForSession()
                                    }
                                    recordDecodedBatch(decoded, stepTimestamp)
                                    if (!handleFastAtstFeedback(succeeded = true, suspiciousMissOrTimeout = false)) break
                                }
                            }
                        }
                        is ObdOutcome.TransportFailure -> {
                            disableMultiPidForSession()
                            onLinkLost(res.reason)
                            break
                        }
                        is ObdOutcome.Timeout -> {
                            disableMultiPidForSession()
                            if (!handleFastAtstFeedback(succeeded = false, suspiciousMissOrTimeout = true)) break
                            if (!res.resynced) {
                                onLinkLost("Adapter timed out during live telemetry polling.")
                                break
                            }
                            if (!pollSingleAndAccount(batch.first())) break
                        }
                        else -> {
                            disableMultiPidForSession()
                        }
                    }
                } else {
                    if (!pollSingleAndAccount(batch.first())) break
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
        session.activeFastAtst = null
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
                    val msgs = IsoTpReassembler.parseCompleteMessages(lines, protocol.family)
                    val stepTs = clockMs()
                    val decoded = PidCatalog.decodeMode01(pid, msgs, stepTs)
                    if (decoded.isNotEmpty()) {
                        recordDecodedBatch(decoded, stepTs)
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

    private suspend fun handleFastAtstFeedback(
        succeeded: Boolean,
        suspiciousMissOrTimeout: Boolean
    ): Boolean {
        if (!fastAtstEligible || fastAtstState == FastAtstState.REVERTED) return true
        if (succeeded) {
            fastAtstIssueStreak = 0
            if (fastAtstState == FastAtstState.PENDING) {
                when (val res = session.executeRaw(fastAtstCommand, timeoutMs = pollTimeoutMs)) {
                    is ObdOutcome.TransportFailure -> {
                        onLinkLost(res.reason)
                        return false
                    }
                    is ObdOutcome.Timeout -> {
                        if (!res.resynced) {
                            onLinkLost("Adapter unresponsive during response timer tuning.")
                            return false
                        }
                        fastAtstState = FastAtstState.REVERTED
                        session.activeFastAtst = null
                    }
                    is ObdOutcome.Success -> {
                        val lines = ElmResponseNormalizer.normalizeLines(res.value, fastAtstCommand)
                        val accepted = lines.any { it.equals("OK", ignoreCase = true) } &&
                            ElmResponseNormalizer.classifyAdapterError(lines, res.value) == null
                        if (accepted) {
                            fastAtstState = FastAtstState.APPLIED
                            session.activeFastAtst = fastAtstCommand to baselineAtstCommand
                        } else {
                            fastAtstState = FastAtstState.REVERTED
                            session.activeFastAtst = null
                        }
                    }
                    else -> {
                        fastAtstState = FastAtstState.REVERTED
                        session.activeFastAtst = null
                    }
                }
            }
            return true
        }
        if (suspiciousMissOrTimeout && fastAtstState == FastAtstState.APPLIED && ++fastAtstIssueStreak >= 2) {
            fastAtstState = FastAtstState.REVERTED
            session.activeFastAtst = null
            when (val res = session.executeRaw(baselineAtstCommand, timeoutMs = pollTimeoutMs)) {
                is ObdOutcome.TransportFailure -> {
                    onLinkLost(res.reason)
                    return false
                }
                is ObdOutcome.Timeout -> {
                    if (!res.resynced) {
                        onLinkLost("Adapter unresponsive while restoring response timer.")
                        return false
                    }
                }
                else -> Unit
            }
        }
        return true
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
        return session.withCommandTransaction {
            val ws = session.executeRaw("ATWS", timeoutMs = pollTimeoutMs)
            if (ws is ObdOutcome.TransportFailure) return@withCommandTransaction ws.reason
            if (ws is ObdOutcome.Timeout && !ws.resynced) return@withCommandTransaction "Adapter warm reset failed."
            if (ws is ObdOutcome.Success) {
                delay(350L)
            }
            val commands = listOf("ATE0", "ATL0", "ATS1", "ATH1")
            if (!commands.all { hasAdapterAck(it) }) return@withCommandTransaction "Could not restore adapter framing."
            if (!restoreProtocolSelection()) return@withCommandTransaction "Could not restore the diagnostic protocol."
            session.executeRaw("ATCAF1", timeoutMs = pollTimeoutMs)
            session.executeRaw("ATAL", timeoutMs = pollTimeoutMs)
            reapplyExtendedInitCommands()
        }
    }

    private suspend fun recoverProtocolBus(): String? {
        return session.withCommandTransaction {
            val close = session.executeRaw("ATPC", timeoutMs = pollTimeoutMs)
            if (close is ObdOutcome.TransportFailure || close is ObdOutcome.Timeout && !close.resynced) {
                return@withCommandTransaction "Adapter stopped responding while closing the diagnostic protocol."
            }
            delay(100L)
            if (!restoreProtocolSelection()) return@withCommandTransaction "Could not restore the diagnostic protocol."
            reapplyExtendedInitCommands()
        }
    }

    private suspend fun restoreProtocolSelection(): Boolean {
        if (hasAdapterAck("ATSP${protocol.code}")) return true
        val readback = session.executeRaw("ATDPN", timeoutMs = pollTimeoutMs) as? ObdOutcome.Success ?: return false
        return ElmResponseNormalizer.normalizeLines(readback.value, "ATDPN").any {
            ObdProtocol.matchesAtdpn(it, protocol.code) ||
                (protocol != ObdProtocol.AUTO && ObdProtocol.fromAtdpn(it) == protocol)
        }
    }

    private suspend fun reapplyExtendedInitCommands(): String? {
        if (fastAtstState == FastAtstState.APPLIED) {
            fastAtstState = FastAtstState.REVERTED
            fastAtstIssueStreak = 0
            session.activeFastAtst = null
        }
        val extras = negotiatedInitCommands.ifEmpty {
            (vehicleProfile.defaultElmInitCommands() + customInitCommands).distinct()
        }
        for (cmd in extras) {
            val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)
            if (res is ObdOutcome.TransportFailure) return res.reason
            if (res is ObdOutcome.Timeout && !res.resynced) return "Adapter stopped responding during protocol recovery."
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
                            val msgs = IsoTpReassembler.parseCompleteMessages(lines, protocol.family)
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
            VehicleProtocolProfile.CUSTOM_ELM_INIT -> pollJobdMode21Step(cursor, ts)
            VehicleProtocolProfile.RAW_KLINE_DIRECT -> {
                if (mode01AdvertisedPids?.isEmpty() == true && jobdLocalPids.isNotEmpty()) {
                    pollJobdMode21Step(cursor, ts)
                } else {
                    val rawPids = listOf(0x0C, 0x0D, 0x05, 0x0F, 0x11)
                    val targetPid = rawPids[cursor % rawPids.size]
                    pollSinglePid(targetPid, mutableMapOf())
                }
            }
            else -> PollStepStatus.MISS
        }
    }

    private suspend fun pollJobdMode21Step(cursor: Int, ts: Long): PollStepStatus {
        val localPid = jobdLocalPids[Math.floorMod(cursor, jobdLocalPids.size)]
        val cmd = "21" + localPid.toHex2()
        return when (val res = session.executeRaw(cmd, timeoutMs = pollTimeoutMs)) {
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
                    val msgs = IsoTpReassembler.parseCompleteMessages(lines, ProtocolFamily.LEGACY)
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

    private suspend fun pollCustomObdbStep(cursor: Int, obdb: ObdbProfile?): PollStepStatus {
        val commands = obdb?.commands.orEmpty()
        if (commands.isEmpty()) return PollStepStatus.MISS
        val spec = commands[Math.floorMod(cursor, commands.size)]
        if (!ObdbSignalSetParser.isReadOnlyCommand(spec.commandHex)) return PollStepStatus.MISS
        val header = spec.headerHex
        val settings = when {
            header == null -> emptyList()
            vehicleProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS -> return PollStepStatus.MISS
            !obdbHeaderRegex.matches(header) -> return PollStepStatus.MISS
            protocol.family == ProtocolFamily.CAN_11BIT && header.length == 3 -> listOf("ATSH$header")
            protocol.family == ProtocolFamily.CAN_29BIT && header.length == 8 ->
                listOf("ATCP${header.take(2)}", "ATSH${header.drop(2)}")
            protocol.family == ProtocolFamily.CAN_29BIT && header.length == 6 -> listOf("ATSH$header")
            else -> return PollStepStatus.MISS
        }

        return session.withCommandTransaction {
            var restoreFailed = false
            val status = try {
                val headerReady = settings.all { hasAdapterAck(it) }
                if (!headerReady) PollStepStatus.TRANSIENT else pollCustomReading(spec)
            } finally {
                if (header != null) {
                    restoreFailed = withContext(NonCancellable) {
                        val restored = restoreDefaultElmHeader(
                            session = session,
                            protocolFamily = protocol.family,
                            vehicleProfile = vehicleProfile,
                            customInitCommands = customInitCommands,
                            timeoutMs = pollTimeoutMs,
                            negotiatedInitCommands = negotiatedInitCommands
                        )
                        if (!restored) session.closeUnusableTransport()
                        !restored
                    }
                }
            }
            if (restoreFailed) {
                onLinkLost("Unable to restore the diagnostic address after custom polling.")
                PollStepStatus.FATAL
            } else {
                status
            }
        }
    }

    private suspend fun hasAdapterAck(command: String): Boolean {
        val reply = session.executeRaw(command, timeoutMs = pollTimeoutMs) as? ObdOutcome.Success ?: return false
        val lines = ElmResponseNormalizer.normalizeLines(reply.value, command)
        return lines.any { it.equals("OK", ignoreCase = true) } && ElmResponseNormalizer.classifyAdapterError(lines, reply.value) == null
    }

    private suspend fun pollCustomReading(spec: CustomSignalCommand): PollStepStatus {
        val command = spec.commandHex
        val timestamp = clockMs()
        return when (val reply = session.executeRaw(command, timeoutMs = pollTimeoutMs)) {
            is ObdOutcome.TransportFailure -> {
                onLinkLost(reply.reason)
                PollStepStatus.FATAL
            }
            is ObdOutcome.Timeout -> {
                if (reply.resynced) {
                    PollStepStatus.TIMEOUT
                } else {
                    onLinkLost("Adapter unresponsive during custom polling.")
                    PollStepStatus.FATAL
                }
            }
            is ObdOutcome.Success -> {
                val lines = ElmResponseNormalizer.normalizeLines(reply.value, command)
                when (ElmResponseNormalizer.classifyAdapterError(lines, reply.value)) {
                    null -> {
                        val messages = IsoTpReassembler.parseCompleteMessages(lines, protocol.family)
                        val readings = UdsAndZevEngine.decodeCustomCommand(spec, messages, timestamp)
                        recordDecodedBatch(readings, timestamp)
                        if (readings.isNotEmpty()) PollStepStatus.OK else PollStepStatus.MISS
                    }
                    is ObdOutcome.AdapterError -> PollStepStatus.TRANSIENT
                    else -> PollStepStatus.MISS
                }
            }
            else -> PollStepStatus.MISS
        }
    }

    private fun recordDecodedBatch(decoded: List<DecodedPidReading>, ts: Long) {
        if (decoded.isEmpty()) return
        val augmented = appendComputedAfrIfPresent(decoded)
        store.recordReadings(augmented, ts)
        onReadingsDecoded(augmented)
        markSnapshotDirtyAndEmitIfDue(force = false)
    }

    private fun appendComputedAfrIfPresent(decoded: List<DecodedPidReading>): List<DecodedPidReading> {
        if (decoded.any { it.pid == PidCatalog.EXT_COMPUTED_AFR }) return decoded
        val nowMono = monotonicClockMs()
        val wbReading = decoded.firstOrNull { it.pid in 0x24..0x2B && it.value > 0.0 }
        val cmdReading = decoded.firstOrNull { it.pid == 0x44 && it.value > 0.0 }
        val source = when {
            wbReading != null -> {
                lastWidebandLambdaMonoMs = nowMono
                wbReading
            }
            cmdReading != null &&
                (lastWidebandLambdaMonoMs == 0L || (nowMono - lastWidebandLambdaMonoMs) >= 4_000L) -> cmdReading
            else -> return decoded
        }
        store.registerSupportedPids(listOf(PidCatalog.EXT_COMPUTED_AFR))
        return decoded + DecodedPidReading(
            pid = PidCatalog.EXT_COMPUTED_AFR,
            ecuAddress = source.ecuAddress,
            value = source.value,
            unitKind = UnitKind.LAMBDA,
            timestampMs = source.timestampMs
        )
    }

    private fun Int.toHex2(): String = (this and 0xFF).toString(16).uppercase().padStart(2, '0')

    companion object {
        private const val MAX_MULTI_PID_BATCH = 3
        private const val MAX_LINK_FAILURES = 5
        private const val LEGACY_KEEPALIVE_INTERVAL_MS = 1_600L
        private const val ACTIVE_JOBD_KEEPALIVE_INTERVAL_MS = 2_800L
        private const val OPTIONAL_JOBD_RETRY_MS = 10_000L
        private val obdbHeaderRegex = Regex("(?:[0-9A-F]{3}|[0-9A-F]{6}|[01][0-9A-F]{7})")
        val DASHBOARD_PIDS = setOf(
            0x0C, 0x0D, 0x05, 0x0F, 0x42, 0x06, 0x0B, 0x10, 0x11, 0x07,
            0x24, 0x25, 0x44
        )
    }
}

package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    private val onLinkLost: (String) -> Unit = {}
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
                        when (val kaRes = session.executeRaw("0100", timeoutMs = pollTimeoutMs)) {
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
                if (candidates.isEmpty()) {
                    delay(200L)
                    continue
                }

                val batchSize = if (multiPidAllowed && candidates.size > 1) maxBatchSizeCap else 1
                val batch = PriorityPollScheduler.selectNextPids(
                    candidates = candidates,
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
        return (protoRes as? ObdOutcome.TransportFailure)?.reason
    }

    private suspend fun recoverProtocolBus(): String? {
        val closeRes = session.executeRaw("ATPC", timeoutMs = pollTimeoutMs)
        if (closeRes is ObdOutcome.TransportFailure) return closeRes.reason
        delay(100L)
        val protoRes = session.executeRaw("ATSP${protocol.code}", timeoutMs = pollTimeoutMs)
        return (protoRes as? ObdOutcome.TransportFailure)?.reason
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

    private fun Int.toHex2(): String = (this and 0xFF).toString(16).uppercase().padStart(2, '0')

    companion object {
        private const val MAX_MULTI_PID_BATCH = 3
        private const val MAX_LINK_FAILURES = 5
        private const val LEGACY_KEEPALIVE_INTERVAL_MS = 3_500L
        val DASHBOARD_PIDS = setOf(0x0C, 0x0D, 0x05, 0x0F, 0x42, 0x06, 0x0B, 0x10, 0x11, 0x07)
    }
}

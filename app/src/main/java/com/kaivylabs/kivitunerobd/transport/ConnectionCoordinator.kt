package com.kaivylabs.kivitunerobd.transport

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterCapabilityReport
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterCapabilityVerifier
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterInitReport
import com.kaivylabs.kivitunerobd.diagnostic.elm327.CommandTrace
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure-Kotlin connection lifecycle coordinator managing transport opening, ELM327 initialization,
 * capability verification, bounded reconnects, and clean teardown.
 */
class ConnectionCoordinator(
    private val transportFactory: (ConnectionTarget) -> ObdTransport,
    private val postResetDelayMs: Long = 600L
) {
    private val lifecycleMutex = Mutex()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _activeTarget = MutableStateFlow<ConnectionTarget?>(null)
    val activeTarget: StateFlow<ConnectionTarget?> = _activeTarget.asStateFlow()

    private val _activeSession = MutableStateFlow<Elm327Session?>(null)
    val activeSession: StateFlow<Elm327Session?> = _activeSession.asStateFlow()

    private val _initReport = MutableStateFlow<AdapterInitReport?>(null)
    val initReport: StateFlow<AdapterInitReport?> = _initReport.asStateFlow()

    private val _capabilityReport = MutableStateFlow<AdapterCapabilityReport?>(null)
    val capabilityReport: StateFlow<AdapterCapabilityReport?> = _capabilityReport.asStateFlow()

    private val _commandTraces = MutableStateFlow<List<CommandTrace>>(emptyList())
    val commandTraces: StateFlow<List<CommandTrace>> = _commandTraces.asStateFlow()

    private val _isSimulatedSession = MutableStateFlow(false)
    val isSimulatedSession: StateFlow<Boolean> = _isSimulatedSession.asStateFlow()

    private val _activeProfile = MutableStateFlow(VehicleProtocolProfile.OBD2_AUTO)
    val activeProfile: StateFlow<VehicleProtocolProfile> = _activeProfile.asStateFlow()

    private var activeTransport: ObdTransport? = null
    private var lastTarget: ConnectionTarget? = null
    private var lastProtocol: ObdProtocol = ObdProtocol.AUTO
    private var lastVehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
    private var lastCustomInitCommands: List<String> = emptyList()

    @Volatile
    private var intentionalDisconnect: Boolean = false

    private var lastSessionReadyMonoMs: Long = 0L
    private var consecutiveRapidReconnects: Int = 0

    suspend fun connect(
        target: ConnectionTarget,
        preferredProtocol: ObdProtocol = ObdProtocol.AUTO,
        vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
        customInitCommands: List<String> = emptyList()
    ): ObdOutcome<AdapterInitReport> = lifecycleMutex.withLock {
        intentionalDisconnect = false
        lastSessionReadyMonoMs = 0L
        consecutiveRapidReconnects = 0
        lastTarget = target
        lastProtocol = preferredProtocol
        lastVehicleProfile = vehicleProfile
        lastCustomInitCommands = customInitCommands
        _activeProfile.value = vehicleProfile
        connectInternal(target, preferredProtocol, vehicleProfile, customInitCommands)
    }

    suspend fun disconnect() {
        intentionalDisconnect = true
        lifecycleMutex.withLock {
            intentionalDisconnect = true
            lastSessionReadyMonoMs = 0L
            consecutiveRapidReconnects = 0
            teardownActiveTransport()
            _activeTarget.value = null
            _initReport.value = null
            _capabilityReport.value = null
            _isSimulatedSession.value = false
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    suspend fun reconnectIfAllowed(
        maxAttempts: Int = 2,
        baseDelayMs: Long = 500L,
        expectedSession: Elm327Session? = null
    ): ObdOutcome<AdapterInitReport> = lifecycleMutex.withLock {
        if (expectedSession != null && _activeSession.value !== expectedSession) {
            return@withLock ObdOutcome.TransportFailure("Reconnect skipped: the adapter session has changed.")
        }
        val target = lastTarget
        if (intentionalDisconnect || target == null) {
            return@withLock ObdOutcome.TransportFailure("Reconnect skipped: no active target or user disconnected.")
        }
        val nowMono = System.nanoTime() / 1_000_000L
        if (lastSessionReadyMonoMs > 0L) {
            if ((nowMono - lastSessionReadyMonoMs) >= STABLE_SESSION_MS) {
                consecutiveRapidReconnects = 0
            } else {
                consecutiveRapidReconnects++
                if (consecutiveRapidReconnects > MAX_CONSECUTIVE_RAPID_RECONNECTS) {
                    teardownActiveTransport()
                    val msg = "Adapter link dropped repeatedly after connecting. Check OBD port seating or adapter settings."
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock ObdOutcome.TransportFailure(msg)
                }
            }
        }
        var lastOutcome: ObdOutcome<AdapterInitReport> =
            ObdOutcome.TransportFailure("Reconnect did not execute")
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            if (attempt > 1) delay(baseDelayMs * attempt)
            if (intentionalDisconnect) return@withLock ObdOutcome.TransportFailure("Reconnect cancelled by user.")
            val result = connectInternal(target, lastProtocol, lastVehicleProfile, lastCustomInitCommands)
            if (result is ObdOutcome.Success) {
                return@withLock result
            }
            lastOutcome = result
        }
        lastOutcome
    }

    fun refreshCommandTraces() {
        _activeSession.value?.let { session ->
            _commandTraces.value = session.recentTraces()
        }
    }

    suspend fun runCapabilityCheck(): ObdOutcome<AdapterCapabilityReport> {
        val session = _activeSession.value
            ?: return ObdOutcome.TransportFailure("No active adapter session.")
        val outcome = session.withPollingSuspended { AdapterCapabilityVerifier(session).verify() }
        if (outcome is ObdOutcome.Success) {
            _capabilityReport.value = outcome.value
        }
        _commandTraces.value = session.recentTraces()
        return outcome
    }

    suspend fun sendDiagnosticCommand(command: String): ObdOutcome<String> {
        val session = _activeSession.value
            ?: return ObdOutcome.TransportFailure("No active adapter session.")
        val outcome = session.withPollingSuspended {
            session.executeRaw(command)
        }
        _commandTraces.value = session.recentTraces()
        return outcome
    }

    private suspend fun connectInternal(
        target: ConnectionTarget,
        preferredProtocol: ObdProtocol,
        vehicleProfile: VehicleProtocolProfile,
        customInitCommands: List<String>
    ): ObdOutcome<AdapterInitReport> {
        teardownActiveTransport()
        _activeTarget.value = target
        _initReport.value = null
        _capabilityReport.value = null
        _isSimulatedSession.value = target is ConnectionTarget.Simulator
        _connectionState.value = ConnectionState.Connecting(target.label)

        val transport = try {
            transportFactory(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: "Unable to create adapter transport."
            _connectionState.value = ConnectionState.Error(reason)
            return ObdOutcome.TransportFailure(reason, e)
        }
        activeTransport = transport
        val session = Elm327Session(transport, resyncTimeoutMs = 3_500L)
        val initializer = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                preferredProtocol = preferredProtocol,
                postResetDelayMs = postResetDelayMs,
                enableProtocolScanFallback = vehicleProfile == VehicleProtocolProfile.OBD2_AUTO &&
                    preferredProtocol == ObdProtocol.AUTO,
                vehicleProfile = vehicleProfile,
                customInitCommands = customInitCommands
            )
        )

        val outcome = try {
            withTimeoutOrNull(CONNECTION_TIMEOUT_MS) {
                transport.open()
                initializer.initialize(target.label) { state ->
                    if (state !is ConnectionState.SessionReady) _connectionState.value = state
                }
            } ?: ObdOutcome.TransportFailure("Adapter initialization exceeded the connection timeout.")
        } catch (e: CancellationException) {
            teardownActiveTransport()
            _connectionState.value = ConnectionState.Disconnected
            throw e
        } catch (e: Exception) {
            ObdOutcome.TransportFailure(e.message ?: "Transport setup failed.", e)
        }
        _commandTraces.value = session.recentTraces()

        if (outcome is ObdOutcome.Success && !intentionalDisconnect && transport.isOpen) {
            _initReport.value = outcome.value
            _activeSession.value = session
            lastSessionReadyMonoMs = System.nanoTime() / 1_000_000L
            _connectionState.value = ConnectionState.SessionReady(
                protocolName = outcome.value.protocolDescription ?: outcome.value.protocol.displayName,
                ecuCount = outcome.value.respondingEcus.size
            )
            return outcome
        }
        teardownActiveTransport()
        if (intentionalDisconnect) return ObdOutcome.TransportFailure("Connection cancelled by user.")
        val failure = if (outcome is ObdOutcome.Success) {
            ObdOutcome.TransportFailure("Adapter disconnected before initialization finished.")
        } else {
            outcome
        }
        _connectionState.value = ConnectionState.Error(describeOutcomeError(failure))
        return failure
    }

    private suspend fun teardownActiveTransport() {
        val current = activeTransport
        activeTransport = null
        _activeSession.value = null
        if (current != null) withContext(NonCancellable) { runCatching { current.close() } }
    }

    private companion object {
        const val CONNECTION_TIMEOUT_MS = 150_000L
        const val STABLE_SESSION_MS = 30_000L
        const val MAX_CONSECUTIVE_RAPID_RECONNECTS = 3
    }

    private fun describeOutcomeError(outcome: ObdOutcome<*>): String = when (outcome) {
        is ObdOutcome.NoData -> {
            val hint = outcome.rawResponse.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotBlank() && !it.equals("NO DATA", ignoreCase = true) }
                ?.take(220)
            if (hint != null) "Vehicle ECU did not respond (NO DATA). $hint" else "Vehicle ECU did not respond (NO DATA)."
        }
        is ObdOutcome.VehicleUnreachable -> {
            val hint = outcome.rawResponse.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotBlank() }
                ?.take(220)
            if (hint != null) "Unable to connect to vehicle bus. $hint" else "Unable to connect to vehicle bus."
        }
        is ObdOutcome.AdapterError -> "Adapter error: ${outcome.token}"
        is ObdOutcome.NegativeResponse -> if (outcome.serviceId == 0x01 && (outcome.nrc == 0x11 || outcome.nrc == 0x12)) {
            "ECU rejected Mode 01 (${outcome.description}). For Suzuki/Toyota/Daihatsu K-Line vehicles, select the matching JOBD profile in Settings."
        } else {
            "ECU rejected request: ${outcome.description}"
        }
        is ObdOutcome.ParseFailure -> outcome.reason
        is ObdOutcome.TransportFailure -> outcome.reason
        is ObdOutcome.Timeout -> "Adapter timed out waiting for prompt (${outcome.command})."
        is ObdOutcome.Success -> "Connected"
    }
}

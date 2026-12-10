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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Pure-Kotlin connection lifecycle coordinator managing transport opening, ELM327 initialization,
 * capability verification, bounded reconnects, and clean teardown.
 */
class ConnectionCoordinator(
    private val transportFactory: (ConnectionTarget) -> ObdTransport,
    private val postResetDelayMs: Long = 200L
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

    suspend fun connect(
        target: ConnectionTarget,
        preferredProtocol: ObdProtocol = ObdProtocol.AUTO,
        vehicleProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
        customInitCommands: List<String> = emptyList()
    ): ObdOutcome<AdapterInitReport> = lifecycleMutex.withLock {
        intentionalDisconnect = false
        lastTarget = target
        lastProtocol = preferredProtocol
        lastVehicleProfile = vehicleProfile
        lastCustomInitCommands = customInitCommands
        _activeProfile.value = vehicleProfile
        connectInternal(target, preferredProtocol, vehicleProfile, customInitCommands)
    }

    suspend fun disconnect() {
        lifecycleMutex.withLock {
            intentionalDisconnect = true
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
        baseDelayMs: Long = 500L
    ): ObdOutcome<AdapterInitReport> = lifecycleMutex.withLock {
        val target = lastTarget
        if (intentionalDisconnect || target == null) {
            return@withLock ObdOutcome.TransportFailure("Reconnect skipped: no active target or user disconnected.")
        }
        var lastOutcome: ObdOutcome<AdapterInitReport> =
            ObdOutcome.TransportFailure("Reconnect did not execute")
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            if (intentionalDisconnect) {
                return@withLock ObdOutcome.TransportFailure("Reconnect cancelled by user.")
            }
            if (attempt > 1) {
                delay(baseDelayMs * attempt)
            }
            val result = connectInternal(target, lastProtocol, lastVehicleProfile, lastCustomInitCommands)
            if (result is ObdOutcome.Success) {
                return@withLock result
            }
            lastOutcome = result
        }
        lastOutcome
    }

    suspend fun runCapabilityCheck(): ObdOutcome<AdapterCapabilityReport> {
        val session = _activeSession.value
            ?: return ObdOutcome.TransportFailure("No active adapter session.")
        val protoCode = _initReport.value?.protocol?.code ?: lastVehicleProfile.defaultAtProtocolCode
        val extraRestores = _initReport.value?.negotiatedInitCommands?.takeIf { it.isNotEmpty() }
            ?: (lastVehicleProfile.defaultElmInitCommands() + lastCustomInitCommands).distinct()
        val outcome = session.withPollingSuspended {
            AdapterCapabilityVerifier(
                session = session,
                restoreProtocolCode = protoCode,
                restoreExtraCommands = extraRestores
            ).verify()
        }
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

        val transport = transportFactory(target)
        val generation = transport.generationId
        activeTransport = transport

        try {
            transport.open()
        } catch (e: CancellationException) {
            runCatching { transport.close() }
            throw e
        } catch (t: Throwable) {
            runCatching { transport.close() }
            if (activeTransport?.generationId == generation) {
                _connectionState.value = ConnectionState.Error(t.message ?: "Failed to open transport")
            }
            return ObdOutcome.TransportFailure(t.message ?: "Transport open failed", t)
        }

        val session = Elm327Session(transport)
        _activeSession.value = session
        val initializer = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                preferredProtocol = preferredProtocol,
                postResetDelayMs = postResetDelayMs,
                enableProtocolScanFallback = (
                    vehicleProfile == VehicleProtocolProfile.OBD2_AUTO &&
                        preferredProtocol == ObdProtocol.AUTO
                    ),
                vehicleProfile = vehicleProfile,
                customInitCommands = customInitCommands
            )
        )

        val outcome = initializer.initialize(target.label) { state ->
            if (activeTransport?.generationId == generation && state !is ConnectionState.SessionReady) {
                _connectionState.value = state
            }
        }
        _commandTraces.value = session.recentTraces()

        return when (outcome) {
            is ObdOutcome.Success -> {
                if (activeTransport?.generationId == generation) {
                    _initReport.value = outcome.value
                    _connectionState.value = ConnectionState.SessionReady(
                        protocolName = outcome.value.protocolDescription ?: outcome.value.protocol.displayName,
                        ecuCount = outcome.value.respondingEcus.size
                    )
                }
                outcome
            }
            else -> {
                _connectionState.value = ConnectionState.Error(describeOutcomeError(outcome))
                runCatching { transport.close() }
                if (activeTransport?.generationId == generation) {
                    activeTransport = null
                    _activeSession.value = null
                }
                outcome
            }
        }
    }

    private suspend fun teardownActiveTransport() {
        val current = activeTransport
        activeTransport = null
        _activeSession.value = null
        if (current != null) {
            runCatching { current.close() }
        }
    }

    private fun describeOutcomeError(outcome: ObdOutcome<*>): String = when (outcome) {
        is ObdOutcome.NoData -> "Vehicle ECU did not respond (NO DATA)."
        is ObdOutcome.VehicleUnreachable -> "Unable to connect to vehicle bus."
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

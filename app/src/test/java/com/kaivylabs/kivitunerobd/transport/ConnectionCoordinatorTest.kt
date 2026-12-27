package com.kaivylabs.kivitunerobd.transport

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionCoordinatorTest {

    @Test
    fun stale_polling_callback_leaves_new_connection_open() = runBlocking {
        var opened = 0
        val target = ConnectionTarget.Simulator(SimulatorProfile.CAN11_DUAL_ECU)
        val coordinator = ConnectionCoordinator(
            transportFactory = {
                opened++
                SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
            },
            postResetDelayMs = 0L
        )
        assertTrue(coordinator.connect(target) is ObdOutcome.Success)
        val oldSession = checkNotNull(coordinator.activeSession.value)
        assertTrue(coordinator.connect(target) is ObdOutcome.Success)
        val newSession = coordinator.activeSession.value
        assertTrue(coordinator.reconnectIfAllowed(expectedSession = oldSession) is ObdOutcome.TransportFailure)
        assertEquals(2, opened)
        assertTrue(newSession === coordinator.activeSession.value)
        coordinator.disconnect()
    }

    @Test
    fun connects_runs_capability_check_executes_command_and_disconnects_cleanly() = runBlocking {
        val coordinator = ConnectionCoordinator(
            transportFactory = { target ->
                val profile = (target as ConnectionTarget.Simulator).profile
                SimulatedElmTransport(profile)
            },
            postResetDelayMs = 0L
        )

        val outcome = coordinator.connect(ConnectionTarget.Simulator(SimulatorProfile.CAN11_DUAL_ECU))
        assertTrue(outcome is ObdOutcome.Success)
        assertTrue(coordinator.connectionState.value is ConnectionState.SessionReady)
        assertTrue(coordinator.isSimulatedSession.value)
        assertNotNull(coordinator.initReport.value)
        assertTrue(coordinator.commandTraces.value.isNotEmpty())

        val cap = coordinator.runCapabilityCheck()
        assertTrue(cap is ObdOutcome.Success)
        assertFalse((cap as ObdOutcome.Success).value.flagsFakeOkClone)

        val rpm = coordinator.sendDiagnosticCommand("010C")
        assertTrue(rpm is ObdOutcome.Success)

        coordinator.disconnect()
        assertEquals(ConnectionState.Disconnected, coordinator.connectionState.value)
        assertFalse(coordinator.isSimulatedSession.value)

        // Intentional disconnect prevents automatic reconnect
        val blockedReconnect = coordinator.reconnectIfAllowed()
        assertTrue(blockedReconnect is ObdOutcome.TransportFailure)
    }

    @Test
    fun reconnect_succeeds_after_initial_transient_failure() = runBlocking {
        var attempt = 0
        val coordinator = ConnectionCoordinator(
            transportFactory = {
                attempt++
                if (attempt == 1) {
                    SimulatedElmTransport(SimulatorProfile.NO_DATA)
                } else {
                    SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
                }
            },
            postResetDelayMs = 0L
        )

        val first = coordinator.connect(ConnectionTarget.Simulator(SimulatorProfile.NO_DATA))
        assertTrue(first is ObdOutcome.NoData)
        assertTrue(coordinator.connectionState.value is ConnectionState.Error)

        val retry = coordinator.reconnectIfAllowed(maxAttempts = 2, baseDelayMs = 10L)
        assertTrue(retry is ObdOutcome.Success)
        assertTrue(coordinator.connectionState.value is ConnectionState.SessionReady)
    }

    @Test
    fun session_ready_collector_immediately_sees_active_session_and_init_report() = runBlocking {
        val coordinator = ConnectionCoordinator(
            transportFactory = { SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU) },
            postResetDelayMs = 0L
        )
        var observedSessionPresent = false
        var observedReportPresent = false
        val collectorJob = launch(Dispatchers.Unconfined) {
            coordinator.connectionState.collect { state ->
                if (state is ConnectionState.SessionReady) {
                    observedSessionPresent = coordinator.activeSession.value != null
                    observedReportPresent = coordinator.initReport.value != null
                }
            }
        }

        val outcome = coordinator.connect(ConnectionTarget.Simulator(SimulatorProfile.CAN11_DUAL_ECU))
        assertTrue(outcome is ObdOutcome.Success)
        assertTrue("activeSession must be published before SessionReady", observedSessionPresent)
        assertTrue("initReport must be published before SessionReady", observedReportPresent)

        collectorJob.cancel()
        coordinator.disconnect()
    }

    @Test
    fun reconnect_if_allowed_halts_rapid_reconnect_storm_and_surfaces_error() = runBlocking {
        val coordinator = ConnectionCoordinator(
            transportFactory = { SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU) },
            postResetDelayMs = 0L
        )
        assertTrue(coordinator.connect(ConnectionTarget.Simulator(SimulatorProfile.CAN11_DUAL_ECU)) is ObdOutcome.Success)

        repeat(3) { attempt ->
            val res = coordinator.reconnectIfAllowed(maxAttempts = 1, baseDelayMs = 0L)
            assertTrue("Expected rapid reconnect #${attempt + 1} to succeed", res is ObdOutcome.Success)
        }

        val blocked = coordinator.reconnectIfAllowed(maxAttempts = 1, baseDelayMs = 0L)
        assertTrue("Expected 4th immediate reconnect to halt storm", blocked is ObdOutcome.TransportFailure)
        assertTrue(coordinator.connectionState.value is ConnectionState.Error)
        coordinator.disconnect()
    }
}

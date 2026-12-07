package com.kaivylabs.kivitunerobd.transport.simulator

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterInitReport
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.LivePollingEngine
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetryStore
import com.kaivylabs.kivitunerobd.diagnostic.obd.PidDiscoveryService
import com.kaivylabs.kivitunerobd.diagnostic.obd.PollingScope
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicSimulatorTelemetryTest {

    @Test
    fun `dynamic simulator produces varying coherent drive cycle readings and CAN multi-PID responses`() = runBlocking {
        var fakeClockMs = 1_000L
        val transport = SimulatedElmTransport(
            profile = SimulatorProfile.CAN11_DUAL_ECU,
            dynamicTelemetry = true,
            clockMs = { fakeClockMs }
        )
        transport.open()
        val session = Elm327Session(transport, clockMs = { fakeClockMs })
        val initRes = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("Dynamic Sim")
        assertTrue(initRes is ObdOutcome.Success)

        // Multi-PID request at t = 1s (idle: elapsed = 0ms)
        val idleRaw = (session.executeRaw("010C0D11") as ObdOutcome.Success).value
        val idleMsgs = IsoTpReassembler.parseAndReassemble(
            ElmResponseNormalizer.normalizeLines(idleRaw, "010C0D11"),
            ProtocolFamily.CAN_11BIT
        )
        val idleReadings = PidCatalog.decodeMultiPidMode01(listOf(0x0C, 0x0D, 0x11), idleMsgs, fakeClockMs)
        assertEquals(3, idleReadings.size)
        val idleRpm = idleReadings.first { it.pid == 0x0C }.value
        val idleSpeed = idleReadings.first { it.pid == 0x0D }.value

        // Advance clock 8.5s into acceleration phase (t = 8.5s in 28s cycle)
        fakeClockMs += 8_500L
        val accelRaw = (session.executeRaw("010C0D10110B") as ObdOutcome.Success).value
        val accelMsgs = IsoTpReassembler.parseAndReassemble(
            ElmResponseNormalizer.normalizeLines(accelRaw, "010C0D10110B"),
            ProtocolFamily.CAN_11BIT
        )
        val accelReadings = PidCatalog.decodeMultiPidMode01(
            listOf(0x0C, 0x0D, 0x10, 0x11, 0x0B),
            accelMsgs,
            fakeClockMs
        )
        assertEquals(5, accelReadings.size)
        val accelRpm = accelReadings.first { it.pid == 0x0C }.value
        val accelSpeed = accelReadings.first { it.pid == 0x0D }.value

        assertNotEquals(idleRpm, accelRpm, 100.0)
        assertTrue("Expected accel RPM ($accelRpm) > idle RPM ($idleRpm)", accelRpm > idleRpm + 500.0)
        assertTrue("Expected accel speed ($accelSpeed) > idle speed ($idleSpeed)", accelSpeed > 25.0)
        transport.close()
    }

    @Test
    fun `connection coordinator and live polling engine stream changing rpm and maf`() = runBlocking {
        val fakeClockMs = AtomicLong(1_000L)
        val coordinator = ConnectionCoordinator(
            transportFactory = { target ->
                val sim = target as ConnectionTarget.Simulator
                SimulatedElmTransport(
                    profile = sim.profile,
                    dynamicTelemetry = sim.dynamicTelemetry,
                    clockMs = { fakeClockMs.get() }
                )
            },
            postResetDelayMs = 0L
        )

        var readySession: Elm327Session? = null
        var readyReport: AdapterInitReport? = null
        val stateJob = launch(Dispatchers.Unconfined) {
            coordinator.connectionState.collect { state ->
                if (state is ConnectionState.SessionReady) {
                    readySession = coordinator.activeSession.value
                    readyReport = coordinator.initReport.value
                }
            }
        }

        val outcome = coordinator.connect(
            ConnectionTarget.Simulator(
                profile = SimulatorProfile.CAN11_DUAL_ECU,
                dynamicTelemetry = true
            )
        )
        assertTrue(outcome is ObdOutcome.Success)
        val session = readySession
        val report = readyReport
        assertNotNull("Session must be available when SessionReady fires", session)
        assertNotNull("InitReport must be available when SessionReady fires", report)

        val discovered = PidDiscoveryService.discoverMode01(
            session = session!!,
            protocolFamily = report!!.protocol.family,
            initialBlock00 = report.initialSupportedPids
        )
        assertTrue(0x0C in discovered.pollableSensorPids)
        assertTrue(0x0D in discovered.pollableSensorPids)
        assertTrue(0x10 in discovered.pollableSensorPids)
        assertTrue(0x5C in discovered.pollableSensorPids)

        val store = LiveTelemetryStore()
        store.startSession(discovered.pollableSensorPids)
        val engine = LivePollingEngine(
            session = session,
            protocol = report.protocol,
            store = store,
            supportsMultiPid = true,
            minUiEmitIntervalMs = 0L,
            clockMs = { fakeClockMs.get() }
        ).apply {
            setScope(PollingScope.DASHBOARD)
        }
        engine.start(this)

        var idleSnap = engine.snapshot.value
        for (attempt in 1..80) {
            delay(25L)
            idleSnap = engine.snapshot.value
            val latest = idleSnap.latestReadings
            if (0x0C in latest && 0x0D in latest && 0x10 in latest) break
        }
        val idleRpm = idleSnap.latestReadings[0x0C]?.value ?: error("Idle RPM missing")
        val idleMaf = idleSnap.latestReadings[0x10]?.value ?: error("Idle MAF missing")

        val accelTargetMs = fakeClockMs.addAndGet(8_500L)
        var accelSnap = engine.snapshot.value
        for (attempt in 1..80) {
            delay(25L)
            accelSnap = engine.snapshot.value
            val latest = accelSnap.latestReadings
            if ((latest[0x0C]?.timestampMs ?: 0L) >= accelTargetMs &&
                (latest[0x0D]?.timestampMs ?: 0L) >= accelTargetMs &&
                (latest[0x10]?.timestampMs ?: 0L) >= accelTargetMs
            ) {
                break
            }
        }
        engine.stop()
        stateJob.cancel()
        coordinator.disconnect()

        val accelRpm = accelSnap.latestReadings[0x0C]?.value ?: error("Accel RPM missing")
        val accelSpeed = accelSnap.latestReadings[0x0D]?.value ?: error("Accel speed missing")
        val accelMaf = accelSnap.latestReadings[0x10]?.value ?: error("Accel MAF missing")

        assertTrue("Expected accel RPM ($accelRpm) > idle RPM ($idleRpm)", accelRpm > idleRpm + 500.0)
        assertTrue("Expected accel speed ($accelSpeed) > 25 km/h", accelSpeed > 25.0)
        assertTrue("Expected accel MAF ($accelMaf) > idle MAF ($idleMaf)", accelMaf > idleMaf + 5.0)
    }
}

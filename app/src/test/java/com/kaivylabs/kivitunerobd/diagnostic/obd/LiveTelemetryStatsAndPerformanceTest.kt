package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidDefinition
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTelemetryStatsAndPerformanceTest {

    @Test
    fun `store maintains O(1) min max average stats unit conversion and reset`() {
        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x05))

        store.recordReadings(
            listOf(
                DecodedPidReading(0x0C, "7E8", 800.0, UnitKind.RPM, 1_000L),
                DecodedPidReading(0x05, "7E8", 80.0, UnitKind.TEMP_C, 1_000L)
            ),
            sweepTimestampMs = 1_000L
        )
        store.recordReadings(
            listOf(
                DecodedPidReading(0x0C, "7E8", 2_000.0, UnitKind.RPM, 2_000L),
                DecodedPidReading(0x05, "7E8", 100.0, UnitKind.TEMP_C, 2_000L)
            ),
            sweepTimestampMs = 2_000L
        )
        store.recordReadings(
            listOf(DecodedPidReading(0x0C, "7E8", 1_400.0, UnitKind.RPM, 3_000L)),
            sweepTimestampMs = 3_000L
        )

        val snap = store.snapshot()
        assertTrue(snap.samplesPerSecond > 0.0)

        val rpmStats = snap.statsFor(0x0C, UnitPreferences())!!
        assertEquals(800.0, rpmStats.min, 0.01)
        assertEquals(2_000.0, rpmStats.max, 0.01)
        assertEquals(1_400.0, rpmStats.average, 0.01)
        assertEquals(3, rpmStats.sampleCount)
        assertEquals("RPM", rpmStats.unit)

        val ectStatsF = snap.statsFor(0x05, UnitPreferences(temperature = TemperatureUnit.FAHRENHEIT))!!
        assertEquals(176.0, ectStatsF.min, 0.01) // 80 C
        assertEquals(212.0, ectStatsF.max, 0.01) // 100 C
        assertEquals(194.0, ectStatsF.average, 0.01) // 90 C
        assertEquals("°F", ectStatsF.unit)

        store.resetSessionStats()
        val afterReset = store.snapshot()
        assertNull(afterReset.statsFor(0x0C, UnitPreferences()))
        assertEquals(0.0, afterReset.samplesPerSecond, 0.001)
        assertNotNull(afterReset.latestReadings[0x0C])
    }

    @Test
    fun `polling engine applies dynamic presets and invokes decoded callback`() = runBlocking {
        val transport = SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
        transport.open()
        val session = Elm327Session(transport)
        val initRes = Elm327Initializer(session, ElmInitConfig(postResetDelayMs = 0L)).initialize("Sim")
        assertTrue(initRes is ObdOutcome.Success)

        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x05, 0x0D))

        val decodedEvents = mutableListOf<DecodedPidReading>()
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            onReadingsDecoded = { list ->
                synchronized(decodedEvents) {
                    decodedEvents += list
                }
            }
        )
        engine.updatePollingConfig(PollingRatePreset.PERFORMANCE, enableMultiPid = false)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine.start(scope)
        delay(350L)
        engine.updatePollingConfig(PollingRatePreset.ECONOMY, enableMultiPid = true)
        delay(200L)
        engine.stop()
        scope.cancel()
        transport.close()

        assertTrue("Expected decoded readings via callback", decodedEvents.isNotEmpty())
        assertTrue(engine.snapshot.value.statsByPid.isNotEmpty())
    }

    @Test
    fun `replaceDynamicSupportedPids purges stale custom PIDs while preserving built-in telemetry`() {
        val store = LiveTelemetryStore()
        val oldCustomPid = 0x9001
        val newCustomPid = 0x9002
        val oldDef = PidDefinition(
            pid = oldCustomPid,
            name = "Old Custom Signal",
            shortName = "OLD_C",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decode = { 0.0 }
        )
        val newDef = PidDefinition(
            pid = newCustomPid,
            name = "New Custom Signal",
            shortName = "NEW_C",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decode = { 0.0 }
        )
        try {
            assertTrue(PidCatalog.isBuiltIn(0x0C))
            assertFalse(PidCatalog.isBuiltIn(oldCustomPid))

            PidCatalog.registerDynamicDefinitions(listOf(oldDef))
            store.startSession(setOf(0x0C, oldCustomPid))
            store.recordReadings(
                listOf(
                    DecodedPidReading(0x0C, "7E8", 1250.0, UnitKind.RPM, 1_000L),
                    DecodedPidReading(oldCustomPid, "7E8", 42.0, UnitKind.PERCENT, 1_000L)
                ),
                sweepTimestampMs = 1_000L
            )

            PidCatalog.registerDynamicDefinitions(listOf(newDef))
            store.replaceDynamicSupportedPids(listOf(newCustomPid), PidCatalog::isBuiltIn)

            val snap = store.snapshot()
            assertTrue(0x0C in snap.activeSupportedPids)
            assertNotNull(snap.latestReadings[0x0C])
            assertFalse(oldCustomPid in snap.activeSupportedPids)
            assertNull(snap.latestReadings[oldCustomPid])
            assertNull(snap.statsByPid[oldCustomPid])
            assertTrue(newCustomPid in snap.activeSupportedPids)
        } finally {
            PidCatalog.clearDynamicDefinitions()
        }
    }

    @Test
    fun `snapshot reuses unchanged sensor histories and preserves published values`() {
        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x05))
        store.recordReadings(listOf(DecodedPidReading(0x0C, "7E8", 800.0, UnitKind.RPM, 1_000L)), 1_000L)
        val before = store.snapshot()
        store.recordReadings(listOf(DecodedPidReading(0x05, "7E8", 78.0, UnitKind.TEMP_C, 1_100L)), 1_100L)
        val after = store.snapshot()
        assertSame(before.histories[0x0C], after.histories[0x0C])
        assertSame(before.historyTimestamps[0x0C], after.historyTimestamps[0x0C])
        store.recordReadings(listOf(DecodedPidReading(0x0C, "7E8", 900.0, UnitKind.RPM, 1_200L)), 1_200L)
        assertEquals(listOf(800.0), before.histories[0x0C])
        assertEquals(listOf(800.0, 900.0), store.snapshot().histories[0x0C])
    }

    @Test
    fun `store retains full 70s window prunes older entries and respects sample cap`() {
        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C))

        // Record at 10Hz for 80s (801 samples)
        for (step in 0..800) {
            val ts = 1_000L + step * 100L
            store.recordReadings(
                listOf(DecodedPidReading(0x0C, "7E8", 800.0 + step, UnitKind.RPM, ts)),
                sweepTimestampMs = ts
            )
        }

        val timed = store.snapshot().timedHistoryFor(0x0C, UnitPreferences())
        assertTrue("Expected > 650 samples across 70s window, got ${timed.size}", timed.size >= 690)
        val spanMs = timed.last().timestampMs - timed.first().timestampMs
        assertTrue("Expected retained span >= 60s, got ${spanMs}ms", spanMs >= 60_000L)
        assertTrue("Expected older samples > 70s pruned, span=${spanMs}ms", spanMs <= 70_100L)
    }
}

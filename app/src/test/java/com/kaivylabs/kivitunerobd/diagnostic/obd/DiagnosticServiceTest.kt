package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.readiness.MonitorState
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticServiceTest {

    private suspend fun openInitializedSession(profile: SimulatorProfile): Pair<SimulatedElmTransport, Elm327Session> {
        val transport = SimulatedElmTransport(profile = profile)
        transport.open()
        val session = Elm327Session(transport)
        val initRes = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("Simulated ELM")
        assertTrue("Init failed for $profile: $initRes", initRes is ObdOutcome.Success)
        return transport to session
    }

    @Test
    fun `scanDtcs and clearDtcs handle stored pending and persistent permanent codes`() = runBlocking {
        val (_, session) = openInitializedSession(SimulatorProfile.CAN11_DUAL_ECU)
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT, clockMs = { 5_000L })

        val before = (service.scanDtcs() as ObdOutcome.Success).value
        assertEquals(listOf("P0300", "P0730"), before.stored.map { it.code })
        assertEquals(listOf("7E8", "7E9"), before.stored.map { it.ecuAddress })
        assertEquals(listOf("P0420"), before.pending.map { it.code })
        assertEquals(listOf("P0300"), before.permanent.map { it.code })
        assertEquals(DtcStatus.PERMANENT, before.permanent.first().status)
        assertEquals(true, before.milOn)

        val clearRes = (service.clearDtcs() as ObdOutcome.Success).value
        assertEquals(listOf("7E8", "7E9"), clearRes.respondingEcus)

        val after = (service.scanDtcs() as ObdOutcome.Success).value
        assertTrue(after.stored.isEmpty())
        assertTrue(after.pending.isEmpty())
        assertEquals(listOf("P0300"), after.permanent.map { it.code })
        assertEquals(false, after.milOn)
        assertFalse(session.isPollingSuspended.value)
    }

    @Test
    fun `readFreezeFrame decodes trigger DTC and partial PID readings cleanly`() = runBlocking {
        val (_, session) = openInitializedSession(SimulatorProfile.CAN11_DUAL_ECU)
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT, clockMs = { 9_000L })

        val ff = (service.readFreezeFrame(frameIndex = 0) as ObdOutcome.Success).value
        assertEquals("P0300", ff.triggerDtc)
        assertEquals("7E8", ff.ecuAddress)
        val rpmReading = ff.readings.firstOrNull { it.pid == 0x0C }
        assertNotNull(rpmReading)
        assertEquals(1726.0, rpmReading!!.value, 0.01)
    }

    @Test
    fun `readReadiness decodes MIL status and readiness monitor states`() = runBlocking {
        val (_, session) = openInitializedSession(SimulatorProfile.CAN11_DUAL_ECU)
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT)

        val beforeClear = (service.readReadiness(thisDriveCycle = false) as ObdOutcome.Success).value
        assertTrue(beforeClear.milOn)
        assertTrue(beforeClear.totalSupportedCount > 0)
        assertEquals(beforeClear.totalSupportedCount, beforeClear.readyCount)

        service.clearDtcs()
        val afterClear = (service.readReadiness(thisDriveCycle = false) as ObdOutcome.Success).value
        assertFalse(afterClear.milOn)
        assertTrue(afterClear.readyCount < afterClear.totalSupportedCount)
        assertTrue(afterClear.monitors.any { it.state == MonitorState.INCOMPLETE })
    }

    @Test
    fun `readOnBoardMonitors and readVehicleInfo decode simulated Mode 06 and Mode 09`() = runBlocking {
        val (_, session) = openInitializedSession(SimulatorProfile.CAN11_DUAL_ECU)
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT)

        val mode06 = (service.readOnBoardMonitors() as ObdOutcome.Success).value
        assertTrue(mode06.tests.isNotEmpty())
        assertEquals(0x21, mode06.tests.first().mid)

        val info = (service.readVehicleInfo() as ObdOutcome.Success).value
        assertEquals("JTDKN3DU5A0123456", info.vin)
        assertEquals("896630V120000000", info.summaryCalibrationId)
        assertEquals("A1B2C3D4", info.summaryCvn)
        assertEquals("OBD-II (CARB)", info.obdStandard)
        assertEquals("Gasoline / Petrol", info.fuelType)
        assertTrue(info.ecuNames.isNotEmpty())
    }

    @Test
    fun `readO2MonitorTests separates CAN guidance from legacy ISO9141 tests`() = runBlocking {
        val (_, canSession) = openInitializedSession(SimulatorProfile.CAN11_DUAL_ECU)
        val canService = DiagnosticService(canSession, ProtocolFamily.CAN_11BIT)
        val canMode05 = (canService.readO2MonitorTests() as ObdOutcome.Success).value
        assertTrue(canMode05.tests.isEmpty())
        assertNotNull(canMode05.note)

        val (_, legacySession) = openInitializedSession(SimulatorProfile.LEGACY_ISO9141)
        val legacyService = DiagnosticService(legacySession, ProtocolFamily.LEGACY)
        val legacyMode05 = (legacyService.readO2MonitorTests() as ObdOutcome.Success).value
        assertTrue(legacyMode05.tests.isNotEmpty())
        assertEquals(1, legacyMode05.tests.first().sensorId)
    }
}

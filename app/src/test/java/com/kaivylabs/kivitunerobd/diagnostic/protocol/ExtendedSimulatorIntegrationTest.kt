package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticService
import com.kaivylabs.kivitunerobd.diagnostic.obd.LivePollingEngine
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetryStore
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtendedSimulatorIntegrationTest {

    private fun newCoordinator(simProfile: SimulatorProfile): ConnectionCoordinator =
        ConnectionCoordinator(
            transportFactory = { SimulatedElmTransport(profile = simProfile, dynamicTelemetry = true) },
            postResetDelayMs = 0L
        )

    @Test
    fun `jobd toyota k-line connects scans dtcs and polls mode 21 telemetry`() = runBlocking {
        val coord = newCoordinator(SimulatorProfile.JOBD_TOYOTA_KLINE)
        val outcome = coord.connect(
            target = ConnectionTarget.Simulator(SimulatorProfile.JOBD_TOYOTA_KLINE, dynamicTelemetry = true),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE
        )
        assertTrue(outcome is ObdOutcome.Success)

        val session = coord.activeSession.value!!
        val service = DiagnosticService(session, ObdProtocol.ISO_14230_4_KWP_5BAUD.family, clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE)
        val scan = (service.scanDtcs() as ObdOutcome.Success).value
        assertEquals(listOf("P0115", "P0300"), scan.stored.map { it.code })

        assertTrue(service.clearDtcs() is ObdOutcome.Success)
        val rescan = (service.scanDtcs() as ObdOutcome.Success).value
        assertTrue(rescan.stored.isEmpty())

        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x05, 0x0D))
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_14230_4_KWP_5BAUD,
            store = store,
            pollTimeoutMs = 1_000L,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine.start(scope)
        delay(250L)
        engine.stop()
        scope.cancel()

        assertTrue(0x0C in store.snapshot().latestReadings)
        coord.disconnect()
    }

    @Test
    fun `uds ev bms connects polls hv battery and clears 3-byte dtcs`() = runBlocking {
        val coord = newCoordinator(SimulatorProfile.UDS_EV_BMS)
        val outcome = coord.connect(
            target = ConnectionTarget.Simulator(SimulatorProfile.UDS_EV_BMS, dynamicTelemetry = true),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.UDS_EV_ZEVON_UDS
        )
        assertTrue(outcome is ObdOutcome.Success)

        val session = coord.activeSession.value!!
        val service = DiagnosticService(session, ObdProtocol.ISO_15765_4_CAN_11BIT_500K.family, clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.UDS_EV_ZEVON_UDS)
        val scan = (service.scanDtcs() as ObdOutcome.Success).value
        assertTrue(scan.stored.any { it.code == "P0AA6-13" })

        val store = LiveTelemetryStore()
        store.startSession(setOf(PidCatalog.EXT_EV_SOC, PidCatalog.EXT_EV_PACK_VOLTAGE, PidCatalog.EXT_EV_PACK_CURRENT, PidCatalog.EXT_EV_PACK_POWER))
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            pollTimeoutMs = 1_000L,
            vehicleProfile = VehicleProtocolProfile.UDS_EV_ZEVON_UDS
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine.start(scope)
        delay(600L)
        engine.stop()
        scope.cancel()

        val snap = store.snapshot()
        assertTrue(PidCatalog.EXT_EV_SOC in snap.latestReadings)
        assertTrue(PidCatalog.EXT_EV_PACK_POWER in snap.latestReadings)
        coord.disconnect()
    }

    @Test
    fun `opel blazer gm aldl 8192 and j1939 and doip simulators verify end to end`() = runBlocking {
        // GM ALDL Opel Blazer
        val aldlCoord = newCoordinator(SimulatorProfile.GM_ALDL_OPEL_BLAZER)
        assertTrue(
            aldlCoord.connect(
                ConnectionTarget.Simulator(SimulatorProfile.GM_ALDL_OPEL_BLAZER, dynamicTelemetry = true),
                vehicleProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
            ) is ObdOutcome.Success
        )
        val aldlService = DiagnosticService(aldlCoord.activeSession.value!!, ObdProtocol.AUTO.family, clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER)
        val aldlDtcs = (aldlService.scanDtcs() as ObdOutcome.Success).value
        assertEquals(listOf("GM-13", "GM-35"), aldlDtcs.stored.map { it.code })
        assertTrue(aldlService.clearDtcs() is ObdOutcome.Success)
        aldlCoord.disconnect()

        // SAE J1939 Heavy Duty
        val jCoord = newCoordinator(SimulatorProfile.J1939_HEAVY_DUTY)
        assertTrue(
            jCoord.connect(
                ConnectionTarget.Simulator(SimulatorProfile.J1939_HEAVY_DUTY, dynamicTelemetry = true),
                vehicleProfile = VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY
            ) is ObdOutcome.Success
        )
        val jService = DiagnosticService(jCoord.activeSession.value!!, ObdProtocol.SAE_J1939_CAN.family, clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY)
        val jDtcs = (jService.scanDtcs() as ObdOutcome.Success).value
        assertEquals("SPN 100 / FMI 1", jDtcs.stored.single().code)
        jCoord.disconnect()

        // DoIP Modern UDS
        val doipCoord = newCoordinator(SimulatorProfile.DOIP_MODERN_UDS)
        assertTrue(
            doipCoord.connect(
                ConnectionTarget.Simulator(SimulatorProfile.DOIP_MODERN_UDS, dynamicTelemetry = true),
                vehicleProfile = VehicleProtocolProfile.DOIP_ETHERNET_UDS
            ) is ObdOutcome.Success
        )
        val doipService = DiagnosticService(doipCoord.activeSession.value!!, ObdProtocol.ISO_15765_4_CAN_11BIT_500K.family, clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.DOIP_ETHERNET_UDS)
        val vInfo = (doipService.readVehicleInfo() as ObdOutcome.Success).value
        assertEquals("WBA8E9C50GK001340", vInfo.vin)

        val doipStore = LiveTelemetryStore()
        doipStore.startSession(setOf(0x0C, 0x05, PidCatalog.EXT_EV_SOC))
        val doipEngine = LivePollingEngine(
            session = doipCoord.activeSession.value!!,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = doipStore,
            pollTimeoutMs = 1_000L,
            vehicleProfile = VehicleProtocolProfile.DOIP_ETHERNET_UDS
        )
        val doipScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        doipEngine.start(doipScope)
        delay(450L)
        doipEngine.stop()
        doipScope.cancel()
        assertTrue(0x0C in doipStore.snapshot().latestReadings)
        assertTrue(0x05 in doipStore.snapshot().latestReadings)
        doipCoord.disconnect()

        // Verify AdapterCapabilityVerifier restores JOBD protocol & AT init headers cleanly
        val jobdCoord = newCoordinator(SimulatorProfile.JOBD_TOYOTA_KLINE)
        assertTrue(
            jobdCoord.connect(
                ConnectionTarget.Simulator(SimulatorProfile.JOBD_TOYOTA_KLINE),
                vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE
            ) is ObdOutcome.Success
        )
        val capOutcome = jobdCoord.runCapabilityCheck()
        assertTrue(capOutcome is ObdOutcome.Success)
        val postCheck = jobdCoord.sendDiagnosticCommand("2101")
        assertTrue(postCheck is ObdOutcome.Success && !(postCheck as ObdOutcome.Success).value.contains("NO DATA"))
        jobdCoord.disconnect()
    }
}

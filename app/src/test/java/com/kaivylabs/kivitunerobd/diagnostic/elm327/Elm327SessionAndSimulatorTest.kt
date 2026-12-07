package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode05Decoder
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode06Decoder
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessDecoder
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.VehicleInfoDecoder
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Elm327SessionAndSimulatorTest {

    @Test
    fun dual_ecu_can11_with_5_byte_chunk_drip_completes_full_diagnostic_workflow() = runBlocking {
        val transport = SimulatedElmTransport(
            profile = SimulatorProfile.CAN11_DUAL_ECU,
            chunkSizeBytes = 5
        )
        transport.open()
        val session = Elm327Session(transport)
        val states = mutableListOf<ConnectionState>()
        val initializer = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        )

        val initOutcome = initializer.initialize("SimELM", onStateChange = { states += it })
        assertTrue(initOutcome is ObdOutcome.Success)
        val report = (initOutcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_15765_4_CAN_11BIT_500K, report.protocol)
        assertEquals(setOf("7E8", "7E9"), report.respondingEcus)
        assertEquals(14.2, report.batteryVoltage ?: 0.0, 0.01)
        assertTrue(states.last() is ConnectionState.SessionReady)

        // Read RPM
        val rpmRaw = (session.executeRaw("010C") as ObdOutcome.Success).value
        val rpmMsgs = IsoTpReassembler.parseAndReassemble(
            ElmResponseNormalizer.normalizeLines(rpmRaw, "010C"),
            report.protocol.family
        )
        assertEquals(750.0, PidCatalog.decodeMode01(0x0C, rpmMsgs, 1L).first().value, 0.01)

        // Read Readiness
        val readyRaw = (session.executeRaw("0101") as ObdOutcome.Success).value
        val readyReport = ReadinessDecoder.decode(
            IsoTpReassembler.parseAndReassemble(ElmResponseNormalizer.normalizeLines(readyRaw, "0101"), report.protocol.family)
        )!!
        assertTrue(readyReport.milOn)

        // Read Stored, Pending, Permanent DTCs across 7E8 and 7E9
        val storedBefore = DtcDecoder.decodeModeResponse(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines((session.executeRaw("03") as ObdOutcome.Success).value, "03"),
                report.protocol.family
            ),
            DtcStatus.STORED,
            report.protocol.family,
            1L
        )
        assertEquals(listOf("P0300", "P0730"), storedBefore.map { it.code })

        // Mode 04 Clear keeps Mode 0A Permanent DTCs intact
        val clearRaw = (session.executeRaw("04") as ObdOutcome.Success).value
        val clearMsgs = IsoTpReassembler.parseAndReassemble(
            ElmResponseNormalizer.normalizeLines(clearRaw, "04"),
            report.protocol.family
        )
        assertTrue(clearMsgs.all { (it.payload[0].toInt() and 0xFF) == 0x44 })

        val storedAfter = DtcDecoder.decodeModeResponse(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines((session.executeRaw("03") as ObdOutcome.Success).value, "03"),
                report.protocol.family
            ),
            DtcStatus.STORED,
            report.protocol.family,
            2L
        )
        assertTrue(storedAfter.isEmpty())

        val permAfter = DtcDecoder.decodeModeResponse(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines((session.executeRaw("0A") as ObdOutcome.Success).value, "0A"),
                report.protocol.family
            ),
            DtcStatus.PERMANENT,
            report.protocol.family,
            2L
        )
        assertEquals(listOf("P0300"), permAfter.map { it.code })

        // Mode 06 & Mode 09
        val m06 = Mode06Decoder.decode(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines((session.executeRaw("0621") as ObdOutcome.Success).value, "0621"),
                report.protocol.family
            )
        )
        assertTrue(m06.first().passed)

        val vin = VehicleInfoDecoder.decodeVin(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines((session.executeRaw("0902") as ObdOutcome.Success).value, "0902"),
                report.protocol.family
            )
        )
        assertEquals("7E8" to "JTDKN3DU5A0123456", vin)

        transport.close()
    }

    @Test
    fun can29_and_legacy_iso9141_modes_work_end_to_end() = runBlocking {
        val can29 = SimulatedElmTransport(SimulatorProfile.CAN29_SINGLE_ECU)
        can29.open()
        val can29Session = Elm327Session(can29)
        val can29Report = (Elm327Initializer(can29Session, ElmInitConfig(postResetDelayMs = 0L))
            .initialize("Sim29") as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_15765_4_CAN_29BIT_500K, can29Report.protocol)
        can29.close()

        val legacy = SimulatedElmTransport(SimulatorProfile.LEGACY_ISO9141)
        legacy.open()
        val legacySession = Elm327Session(legacy)
        val legacyReport = (Elm327Initializer(legacySession, ElmInitConfig(postResetDelayMs = 0L))
            .initialize("SimISO") as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_9141_2, legacyReport.protocol)
        val o2Raw = (legacySession.executeRaw("050101") as ObdOutcome.Success).value
        val o2 = Mode05Decoder.decode(
            IsoTpReassembler.parseAndReassemble(
                ElmResponseNormalizer.normalizeLines(o2Raw, "050101"),
                legacyReport.protocol.family
            )
        )
        assertEquals(1, o2.size)
        legacy.close()
    }

    @Test
    fun timeout_resync_recovers_and_unresponsive_timeout_closes_transport() = runBlocking {
        val resyncTransport = SimulatedElmTransport(SimulatorProfile.MISSING_PROMPT_RESYNC)
        resyncTransport.open()
        val resyncSession = Elm327Session(resyncTransport, resyncTimeoutMs = 500L)
        Elm327Initializer(resyncSession, ElmInitConfig(postResetDelayMs = 0L)).initialize("SimResync")

        val timedOut = resyncSession.executeRaw("010C", timeoutMs = 100L)
        assertTrue(timedOut is ObdOutcome.Timeout && timedOut.resynced)
        assertTrue(resyncTransport.isOpen)

        // Subsequent command still succeeds cleanly without stale byte corruption
        val nextRpm = resyncSession.executeRaw("010C", timeoutMs = 500L)
        assertTrue(nextRpm is ObdOutcome.Success)
        resyncTransport.close()

        val deadTransport = SimulatedElmTransport(SimulatorProfile.MISSING_PROMPT_UNRESPONSIVE)
        deadTransport.open()
        val deadSession = Elm327Session(deadTransport, resyncTimeoutMs = 80L)
        Elm327Initializer(deadSession, ElmInitConfig(postResetDelayMs = 0L)).initialize("SimDead")

        val deadOutcome = deadSession.executeRaw("010C", timeoutMs = 80L)
        assertTrue(deadOutcome is ObdOutcome.Timeout && !deadOutcome.resynced)
        assertFalse(deadTransport.isOpen)
    }

    @Test
    fun failure_profiles_and_clone_checks_classify_accurately() = runBlocking {
        // Low voltage < 9V produces VehicleUnreachable with <9.0V hint
        val lowVolt = SimulatedElmTransport(SimulatorProfile.LOW_VOLTAGE_PIN16)
        lowVolt.open()
        val lvOutcome = Elm327Initializer(Elm327Session(lowVolt), ElmInitConfig(postResetDelayMs = 0L))
            .initialize("SimLV")
        assertTrue(lvOutcome is ObdOutcome.VehicleUnreachable)
        assertTrue((lvOutcome as ObdOutcome.VehicleUnreachable).rawResponse.contains("9.0V"))
        lowVolt.close()

        // Clone ignoring ATE0 still succeeds because normalizer strips echo
        val echoClone = SimulatedElmTransport(SimulatorProfile.CLONE_IGNORES_ECHO)
        echoClone.open()
        val echoSession = Elm327Session(echoClone)
        assertTrue(
            Elm327Initializer(echoSession, ElmInitConfig(postResetDelayMs = 0L))
                .initialize("CloneEcho") is ObdOutcome.Success
        )
        echoClone.close()

        // Fake-OK clone detected via ATQQ check
        val fakeClone = SimulatedElmTransport(SimulatorProfile.CLONE_FAKE_OK)
        fakeClone.open()
        val cap = (AdapterCapabilityVerifier(Elm327Session(fakeClone)).verify() as ObdOutcome.Success).value
        assertTrue(cap.flagsFakeOkClone)
        fakeClone.close()

        // Nestable polling suspension guard
        val suspendTransport = SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
        suspendTransport.open()
        val suspendSession = Elm327Session(suspendTransport)
        assertFalse(suspendSession.isPollingSuspended.value)
        suspendSession.withPollingSuspended {
            assertTrue(suspendSession.isPollingSuspended.value)
            suspendSession.withPollingSuspended {
                assertTrue(suspendSession.isPollingSuspended.value)
            }
            assertTrue(suspendSession.isPollingSuspended.value)
        }
        assertFalse(suspendSession.isPollingSuspended.value)
        suspendTransport.close()
    }
}

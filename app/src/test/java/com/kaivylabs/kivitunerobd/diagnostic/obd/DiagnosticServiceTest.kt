package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.diagnostic.readiness.MonitorState
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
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

    private fun kwpHex(vararg bytes: Int): String {
        val cs = bytes.sum() and 0xFF
        return (bytes.toList() + cs).joinToString(" ") { "%02X".format(it and 0xFF) }
    }

    private fun scriptedTransport(
        commands: MutableList<String>,
        handler: (String) -> String
    ): ObdTransport = object : ObdTransport {
        private val ch = Channel<ByteArray>(Channel.UNLIMITED)
        override val incomingBytes: ReceiveChannel<ByteArray> = ch
        override val transportType = TransportType.BLUETOOTH_CLASSIC
        override val capabilities = TransportCapabilities(128, true, "ScriptedTest")
        override var isOpen = false
        override val generationId = 9001L
        override suspend fun open() { isOpen = true }
        override suspend fun close() { isOpen = false; ch.close() }
        override suspend fun write(bytes: ByteArray) {
            val cmd = bytes.toString(Charsets.US_ASCII).trim()
            if (cmd.isNotEmpty()) commands += cmd
            val reply = handler(cmd)
            ch.trySend((if (reply.endsWith(">")) reply else "$reply\r>").toByteArray(Charsets.US_ASCII))
        }
    }

    @Test
    fun `suspended dtc scan restores baseline ATST timer and reapplies fast timer afterward`() = runBlocking {
        val commands = mutableListOf<String>()
        var currentAtst = "ATST62"
        val transport = scriptedTransport(commands) { cmd ->
            val upper = cmd.uppercase().replace(" ", "")
            when {
                upper == "ATRV" -> "12.8V"
                upper.startsWith("ATST") -> {
                    currentAtst = upper
                    "OK"
                }
                upper == "010C" -> kwpHex(0x84, 0xF1, 0x10, 0x41, 0x0C, 0x0B, 0xB8)
                upper == "03" -> kwpHex(0x82, 0xF1, 0x10, 0x43, 0x00)
                // Mode 07 only succeeds if baseline ATST62 was restored before scanDtcs ran.
                upper == "07" -> if (currentAtst == "ATST62") kwpHex(0x84, 0xF1, 0x10, 0x47, 0x01, 0x01, 0x13) else "NO DATA"
                upper == "0A" -> "NO DATA"
                upper == "0101" -> kwpHex(0x86, 0xF1, 0x10, 0x41, 0x01, 0x81, 0x07, 0x65, 0x00)
                else -> "NO DATA"
            }
        }
        transport.open()
        val session = Elm327Session(transport)
        val store = LiveTelemetryStore().apply { startSession(setOf(0x0C)) }
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            store = store,
            supportsMultiPid = false,
            atrvIntervalMs = 60_000L,
            optimizeSingleEcuResponseTimer = true
        ).apply { setScope(PollingScope.DASHBOARD) }
        engine.start(this)

        for (i in 1..80) {
            if (session.activeFastAtst?.first == "ATST28") break
            delay(25L)
        }
        assertEquals("ATST28", session.activeFastAtst?.first)

        val cmdsBeforeScan = commands.size
        val service = DiagnosticService(
            session = session,
            protocolFamily = ProtocolFamily.LEGACY,
            supportsKwpServices = true
        )
        val scan = service.scanDtcs() as ObdOutcome.Success
        engine.stop()

        assertEquals(listOf("P0113"), scan.value.pending.map { it.code })
        val scanSeq = commands.drop(cmdsBeforeScan)
        val restoreIdx = scanSeq.indexOf("ATST62")
        val mode07Idx = scanSeq.indexOf("07")
        val reapplyIdx = scanSeq.lastIndexOf("ATST28")
        assertTrue("Expected ATST62 restore before 07, saw $scanSeq", restoreIdx in 0 until mode07Idx)
        assertTrue("Expected ATST28 reapply after scan, saw $scanSeq", reapplyIdx > mode07Idx)
        assertEquals("ATST28", currentAtst)
        transport.close()
    }

    @Test
    fun `jobd mode 13 count prefixed and mode 1802FF00 fallbacks decode kwp dtcs`() = runBlocking {
        // Case A: ISO 14230-3 Mode 13 with 1-byte DTC count (`53 01 01 13`).
        val t13 = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "7F 03 11"
                "13" -> kwpHex(0x84, 0xF1, 0x13, 0x53, 0x01, 0x01, 0x13)
                else -> "NO DATA"
            }
        }
        t13.open()
        val s13 = DiagnosticService(
            session = Elm327Session(t13),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            supportsKwpServices = true
        )
        val res13 = s13.scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), res13.value.stored.map { it.code })
        t13.close()

        // Case B: Mode 03 empty (`43 00`), Mode 13 unsupported, `1800FF00` empty (`58 00`), `1802FF00` returns DTC.
        val t18 = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> kwpHex(0x82, 0xF1, 0x11, 0x43, 0x00)
                "07", "0A" -> "NO DATA"
                "13" -> "NO DATA"
                "1800FF00" -> kwpHex(0x82, 0xF1, 0x11, 0x58, 0x00)
                "1802FF00" -> kwpHex(0x85, 0xF1, 0x11, 0x58, 0x01, 0x01, 0x13, 0x20)
                "0101" -> kwpHex(0x86, 0xF1, 0x11, 0x41, 0x01, 0x81, 0x07, 0x65, 0x00)
                else -> "NO DATA"
            }
        }
        t18.open()
        val s18 = DiagnosticService(
            session = Elm327Session(t18),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            supportsKwpServices = true
        )
        val res18 = s18.scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), res18.value.pending.map { it.code })
        t18.close()
    }

    @Test
    fun `obd2 auto can falls back to uds 1902 when mil is on and warns if zero codes remain`() = runBlocking {
        // Case A: 03/07/0A return 0 codes while PID 0101 has MIL ON -> falls back to UDS 19020D.
        val tUds = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "7E8 02 43 00"
                "07" -> "7E8 02 47 00"
                "0A" -> "7E8 02 4A 00"
                "0101" -> "7E8 06 41 01 81 07 65 00"
                "19020D" -> "7E8 07 59 02 FF 01 13 00 08"
                else -> "NO DATA"
            }
        }
        tUds.open()
        val resUds = DiagnosticService(Elm327Session(tUds), ProtocolFamily.CAN_11BIT).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), resUds.value.stored.map { it.code })
        assertTrue(resUds.value.milOn == true)
        assertTrue(resUds.value.modeNotes.any { it.contains("UDS 19020D") })
        tUds.close()

        // Case B: UDS fallbacks also return NO DATA -> milOn = true and explicit warning note recorded.
        val tWarn = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "7E8 02 43 00"
                "07" -> "7E8 02 47 00"
                "0A" -> "7E8 02 4A 00"
                "0101" -> "7E8 06 41 01 81 07 65 00"
                else -> "NO DATA"
            }
        }
        tWarn.open()
        val resWarn = DiagnosticService(Elm327Session(tWarn), ProtocolFamily.CAN_11BIT).scanDtcs() as ObdOutcome.Success
        assertEquals(0, resWarn.value.totalCount)
        assertEquals(true, resWarn.value.milOn)
        assertEquals(1, resWarn.value.ecuReportedDtcCount)
        assertTrue(resWarn.value.modeNotes.any { it.contains("MIL ON") && it.contains("PID 0101") })
        tWarn.close()
    }

    @Test
    fun `scanDtcs decodes multiline bare clone mode 03 responses`() = runBlocking {
        val tBare = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "430301230456\r\n4307890000"
                else -> "NO DATA"
            }
        }
        tBare.open()
        val scan = DiagnosticService(Elm327Session(tBare), ProtocolFamily.UNKNOWN).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0123", "P0456", "P0789"), scan.value.stored.map { it.code })
        tBare.close()
    }

    @Test
    fun `obd2 auto kline falls back to kwp 1300 18000000 and mode 07 when mode 03 is unavailable or empty without 0101`() = runBlocking {
        // Case A: Mode 03 returns NO DATA, Mode 13 returns NRC 13 (length), Mode 1300 returns P0113.
        val cmdsA = mutableListOf<String>()
        val tA = scriptedTransport(cmdsA) { cmd ->
            when (cmd) {
                "03" -> "NO DATA"
                "13" -> kwpHex(0x83, 0xF1, 0x10, 0x7F, 0x13, 0x13)
                "1300" -> kwpHex(0x84, 0xF1, 0x10, 0x53, 0x01, 0x01, 0x13)
                else -> "NO DATA"
            }
        }
        tA.open()
        val resA = DiagnosticService(
            session = Elm327Session(tA),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), resA.value.stored.map { it.code })
        assertTrue("1300" in cmdsA)
        tA.close()

        // Case B: Mode 03 returns 43 00 and 0101 returns NO DATA (milOn == null); Mode 13 NRC 11 skips 1300; 18000000 decodes P0108.
        val cmdsB = mutableListOf<String>()
        val tB = scriptedTransport(cmdsB) { cmd ->
            when (cmd) {
                "03" -> kwpHex(0x82, 0xF1, 0x10, 0x43, 0x00)
                "07", "0A", "0101" -> "NO DATA"
                "13" -> kwpHex(0x83, 0xF1, 0x10, 0x7F, 0x13, 0x11)
                "1800FF00" -> kwpHex(0x83, 0xF1, 0x10, 0x7F, 0x18, 0x31)
                "1802FF00" -> "NO DATA"
                "18000000" -> kwpHex(0x85, 0xF1, 0x10, 0x58, 0x01, 0x01, 0x08, 0x60)
                else -> "NO DATA"
            }
        }
        tB.open()
        val resB = DiagnosticService(
            session = Elm327Session(tB),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0108"), resB.value.pending.map { it.code })
        assertFalse("NRC 11 on 13 must skip redundant 1300", "1300" in cmdsB)
        tB.close()

        // Case C: Mode 03 and KWP 13/18 return NO DATA while Mode 07 holds a pending code.
        val tC = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "07" -> kwpHex(0x84, 0xF1, 0x10, 0x47, 0x01, 0x01, 0x13)
                else -> "NO DATA"
            }
        }
        tC.open()
        val resC = DiagnosticService(
            session = Elm327Session(tC),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), resC.value.pending.map { it.code })
        tC.close()
    }

    @Test
    fun `kwp mode 18 decodes multiline split responses and 2-byte statusless responses`() = runBlocking {
        // Case A: K-Line splits 3 DTCs across two 58 frames from ECU 10.
        val tMulti = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "NO DATA"
                "13" -> kwpHex(0x83, 0xF1, 0x10, 0x7F, 0x13, 0x11)
                "1800FF00" -> listOf(
                    kwpHex(0x88, 0xF1, 0x10, 0x58, 0x03, 0x01, 0x13, 0x40, 0x01, 0x08, 0x40),
                    kwpHex(0x84, 0xF1, 0x10, 0x58, 0x03, 0x00, 0x60)
                ).joinToString("\r\n")
                else -> "NO DATA"
            }
        }
        tMulti.open()
        val resMulti = DiagnosticService(
            session = Elm327Session(tMulti),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113", "P0108"), resMulti.value.stored.map { it.code })
        assertEquals(listOf("P0300"), resMulti.value.pending.map { it.code })
        tMulti.close()

        // Case B: Older Denso K-Line 2-byte status-less 58 <count> <hi> <lo> response.
        val tTwoByte = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> "NO DATA"
                "13" -> "NO DATA"
                "1300" -> "NO DATA"
                "1800FF00" -> kwpHex(0x86, 0xF1, 0x10, 0x58, 0x02, 0x01, 0x13, 0x01, 0x08)
                else -> "NO DATA"
            }
        }
        tTwoByte.open()
        val resTwoByte = DiagnosticService(
            session = Elm327Session(tTwoByte),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113", "P0108"), resTwoByte.value.stored.map { it.code })
        tTwoByte.close()
    }

    @Test
    fun `legacy kline multiline count-prefixed mode 03 and clone 1-byte kwp replies decode cleanly`() = runBlocking {
        // Case A: Multi-line LEGACY_HEADER Mode 03 with count=3 across 2 frames.
        val tMulti03 = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> listOf(
                    kwpHex(0x86, 0xF1, 0x10, 0x43, 0x03, 0x01, 0x13, 0x01, 0x08),
                    kwpHex(0x83, 0xF1, 0x10, 0x43, 0x03, 0x00)
                ).joinToString("\r\n")
                else -> "NO DATA"
            }
        }
        tMulti03.open()
        val res03 = DiagnosticService(
            session = Elm327Session(tMulti03),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113", "P0108", "P0300"), res03.value.stored.map { it.code })
        tMulti03.close()

        // Case B: Clone ELM327 omits checksum on 1-byte KWP replies (81 F1 13 53 zero DTCs, 80 F1 10 01 44 clear ACK).
        val tClone = scriptedTransport(mutableListOf()) { cmd ->
            when (cmd) {
                "03" -> kwpHex(0x83, 0xF1, 0x13, 0x7F, 0x03, 0x11)
                "13" -> "81 F1 13 53"
                "04" -> "80 F1 10 01 44"
                else -> "NO DATA"
            }
        }
        tClone.open()
        val cloneService = DiagnosticService(
            session = Elm327Session(tClone),
            protocolFamily = ProtocolFamily.LEGACY,
            clearSettleDelayMs = 0L,
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            supportsKwpServices = true
        )
        val cloneScan = cloneService.scanDtcs() as ObdOutcome.Success
        assertEquals(0, cloneScan.value.totalCount)
        val cloneClear = cloneService.clearDtcs() as ObdOutcome.Success
        assertEquals(listOf("10"), cloneClear.value.respondingEcus)
        tClone.close()
    }

    @Test
    fun `obd2 auto kline switches to physical ATSH8110F1 for 13FF00 and 17FF00 even when 0101 says mil off and restores header`() = runBlocking {
        // Case A: KWP2000 OBD2_AUTO where 03 returns 43 00, 0101 says MIL OFF, and ECU only answers 13FF00 on physical 8110F1.
        val cmdsA = mutableListOf<String>()
        var headerA = "C133F1"
        val tA = scriptedTransport(cmdsA) { cmd ->
            val upper = cmd.uppercase().replace(" ", "")
            when {
                upper.startsWith("ATSH") -> {
                    headerA = upper.removePrefix("ATSH")
                    "OK"
                }
                upper == "03" -> kwpHex(0x82, 0xF1, 0x10, 0x43, 0x00)
                upper == "0101" -> kwpHex(0x86, 0xF1, 0x10, 0x41, 0x01, 0x00, 0x07, 0x65, 0x00)
                upper == "13FF00" && headerA == "8110F1" -> kwpHex(0x84, 0xF1, 0x10, 0x53, 0x01, 0x01, 0x13)
                else -> "NO DATA"
            }
        }
        tA.open()
        val resA = DiagnosticService(
            session = Elm327Session(tA),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true,
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            respondingEcus = setOf("10")
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), resA.value.stored.map { it.code })
        assertTrue("Expected physical ATSH8110F1 probe, saw $cmdsA", "ATSH8110F1" in cmdsA)
        assertEquals("ATSHC133F1", cmdsA.last())
        assertEquals("C133F1", headerA)
        tA.close()

        // Case B: ISO 9141-2 where functional 03 returns NO DATA and physical 8110F1 answers KWP 17FF00 (57).
        val cmdsB = mutableListOf<String>()
        var headerB = "686AF1"
        val tB = scriptedTransport(cmdsB) { cmd ->
            val upper = cmd.uppercase().replace(" ", "")
            when {
                upper.startsWith("ATSH") -> {
                    headerB = upper.removePrefix("ATSH")
                    "OK"
                }
                upper == "17FF00" && headerB == "8110F1" -> kwpHex(0x85, 0xF1, 0x10, 0x57, 0x01, 0x01, 0x08, 0x40)
                else -> "NO DATA"
            }
        }
        tB.open()
        val resB = DiagnosticService(
            session = Elm327Session(tB),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            supportsKwpServices = true,
            protocol = ObdProtocol.ISO_9141_2,
            respondingEcus = setOf("10")
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0108"), resB.value.stored.map { it.code })
        assertEquals("ATSH686AF1", cmdsB.last())
        assertEquals("686AF1", headerB)
        tB.close()
    }

    @Test
    fun `obd2 auto can switches from 7DF to physical ATSH7E0 for UDS 19020F even when 0101 says mil off and restores 7DF`() = runBlocking {
        val cmds = mutableListOf<String>()
        var activeHeader = "7DF"
        val tCan = scriptedTransport(cmds) { cmd ->
            val upper = cmd.uppercase().replace(" ", "")
            when {
                upper.startsWith("ATSH") -> {
                    activeHeader = upper.removePrefix("ATSH")
                    "OK"
                }
                upper == "03" -> "7E8 02 43 00"
                upper == "07" -> "7E8 02 47 00"
                upper == "0A" -> "7E8 02 4A 00"
                upper == "0101" -> "7E8 06 41 01 00 07 65 00"
                upper == "19020D" && activeHeader == "7E0" -> "7E8 03 59 02 FF"
                upper == "19020F" && activeHeader == "7E0" -> "7E8 07 59 02 FF 01 13 00 03"
                else -> "NO DATA"
            }
        }
        tCan.open()
        val res = DiagnosticService(
            session = Elm327Session(tCan),
            protocolFamily = ProtocolFamily.CAN_11BIT,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            respondingEcus = setOf("7E8")
        ).scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), res.value.stored.map { it.code })
        assertTrue("Expected physical ATSH7E0 probe, saw $cmds", "ATSH7E0" in cmds)
        assertEquals("ATSH7DF", cmds.last())
        assertEquals("7DF", activeHeader)
        tCan.close()
    }
}

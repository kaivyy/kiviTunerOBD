package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcCatalog
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcmScanAndAuditFixesTest {

    private val forbiddenWritePrefixes = listOf("1002", "1003", "27", "2E", "31", "04", "14")

    @Test
    fun `can11 read-only TCM scan reads 7E9 DTCs deduplicates UDS overlap and restores 7DF`() = runBlocking {
        val commands = mutableListOf<String>()
        val sim = SimulatedElmTransport(profile = SimulatorProfile.CAN11_DUAL_ECU)
        val wrapper = RecordingElmTransport(sim, commands)
        wrapper.open()
        val session = Elm327Session(wrapper)
        val initRes = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("Sim 11-bit")
        assertTrue(initRes is ObdOutcome.Success)

        commands.clear()
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT, clockMs = { 12_000L })
        val outcome = service.scanTcmReadOnly()
        val result = (outcome as ObdOutcome.Success).value

        assertEquals(TcmScanStatus.RESPONDED, result.status)
        assertEquals("7E1", result.targetRequestHeader)
        assertEquals("7E9", result.expectedResponseHeader)
        assertEquals(listOf("7E9"), result.respondingEcus)
        assertEquals(listOf("P0730"), result.stored.map { it.code })
        assertEquals(listOf("P0741"), result.pending.map { it.code })
        assertTrue(result.permanent.isEmpty())
        assertTrue(result.usedUdsFallback)
        assertFalse(session.isPollingSuspended.value)

        val upperCmds = commands.map { it.uppercase().replace(" ", "") }
        assertTrue(upperCmds.contains("ATSH7E1"))
        assertEquals("ATSH7DF", upperCmds.last())
        assertFalse(
            upperCmds.any { cmd -> forbiddenWritePrefixes.any { prefix -> cmd.startsWith(prefix) } }
        )

        val reportText = DiagnosticReportFormatter.format(
            vehicle = null,
            protocolName = "CAN 11-bit",
            isSimulated = true,
            dtcResult = null,
            readiness = null,
            freezeFrame = null,
            vehicleInfo = null,
            mode06 = null,
            mode05 = null,
            unitPreferences = UnitPreferences(),
            generatedAtMs = 12_000L,
            tcmResult = result
        )
        assertTrue(reportText.contains("Transmission Control Module (TCM - Read-Only)"))
        assertTrue(reportText.contains("P0730 [7E9]"))
        assertTrue(reportText.contains("P0741 [7E9]"))
    }

    @Test
    fun `can29 read-only TCM scan falls back on UDS NRC 31 and restores ATCP18 plus ATSHDB33F1`() = runBlocking {
        val commands = mutableListOf<String>()
        val sim = SimulatedElmTransport(profile = SimulatorProfile.CAN29_SINGLE_ECU)
        val wrapper = RecordingElmTransport(sim, commands)
        wrapper.open()
        val session = Elm327Session(wrapper)
        val initRes = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("Sim 29-bit")
        assertTrue(initRes is ObdOutcome.Success)

        commands.clear()
        val service = DiagnosticService(session, ProtocolFamily.CAN_29BIT, clockMs = { 20_000L })
        val result = (service.scanTcmReadOnly() as ObdOutcome.Success).value

        assertEquals(TcmScanStatus.RESPONDED, result.status)
        assertEquals("18DA18F1", result.targetRequestHeader)
        assertEquals("18DAF118", result.expectedResponseHeader)
        assertEquals(listOf("18DAF118"), result.respondingEcus)
        assertEquals(listOf("P0715"), result.stored.map { it.code })
        assertTrue(result.usedUdsFallback)
        assertTrue(result.modeNotes.any { it.contains("NRC 0x31") })

        val upperCmds = commands.map { it.uppercase().replace(" ", "") }
        assertTrue(upperCmds.contains("ATCP18"))
        assertTrue(upperCmds.contains("ATSHDA18F1"))
        assertTrue(upperCmds.contains("19020D"))
        assertTrue(upperCmds.contains("190209"))
        assertEquals("ATCP18", upperCmds[upperCmds.size - 2])
        assertEquals("ATSHDB33F1", upperCmds.last())
    }

    @Test
    fun `clone adapter ignoring ATSH7E1 and returning 7E8 frames never leaks false TCM DTCs`() = runBlocking {
        val commands = mutableListOf<String>()
        val cloneTransport = ScriptedElmTransport(commands) { cmd ->
            when (cmd) {
                "ATSH7E1", "ATSH7DF" -> "OK"
                "03" -> "7E8 04 43 01 03 00"
                "07" -> "7E8 02 47 00"
                "0A" -> "7E8 02 4A 00"
                "19020D", "190209", "190208" -> "NO DATA"
                else -> "OK"
            }
        }
        cloneTransport.open()
        val session = Elm327Session(cloneTransport)
        val service = DiagnosticService(session, ProtocolFamily.CAN_11BIT, clockMs = { 30_000L })

        val result = (service.scanTcmReadOnly() as ObdOutcome.Success).value
        assertEquals(TcmScanStatus.NO_RESPONSE, result.status)
        assertTrue(result.allCodes.isEmpty())
        assertTrue(result.modeNotes.any { it.contains("7E8") && it.contains("7E9") })
        assertEquals("ATSH7DF", commands.last())
    }

    @Test
    fun `custom header is restored in finally even when command times out`() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedElmTransport(commands, dropAfterCommand = "19020D") { cmd ->
            when (cmd) {
                "ATSH7E1", "ATSH7E0" -> "OK"
                "03", "07", "0A" -> "NO DATA"
                else -> "OK"
            }
        }
        transport.open()
        val session = Elm327Session(transport, resyncTimeoutMs = 200L)
        val service = DiagnosticService(
            session = session,
            protocolFamily = ProtocolFamily.CAN_11BIT,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO,
            customInitCommands = listOf("ATSH7E0")
        )

        val outcome = service.scanTcmReadOnly()
        val result = (outcome as ObdOutcome.Success).value
        assertEquals(TcmScanStatus.NO_RESPONSE, result.status)
        assertTrue(result.modeNotes.any { it.contains("19020D timed out") })
        assertEquals("ATSH7E0", commands.last())
    }

    @Test
    fun `non-CAN buses cleanly report UNSUPPORTED_BUS without transmitting ATSH7E1`() = runBlocking {
        for (profile in listOf(
            SimulatorProfile.LEGACY_ISO9141,
            SimulatorProfile.GM_ALDL_OPEL_BLAZER,
            SimulatorProfile.J1939_HEAVY_DUTY
        )) {
            val commands = mutableListOf<String>()
            val sim = SimulatedElmTransport(profile = profile)
            val wrapper = RecordingElmTransport(sim, commands)
            wrapper.open()
            val session = Elm327Session(wrapper)
            val initOutcome = Elm327Initializer(
                session = session,
                config = ElmInitConfig(
                    postResetDelayMs = 0L,
                    vehicleProfile = when (profile) {
                        SimulatorProfile.GM_ALDL_OPEL_BLAZER -> VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
                        SimulatorProfile.J1939_HEAVY_DUTY -> VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY
                        else -> VehicleProtocolProfile.OBD2_AUTO
                    }
                )
            ).initialize("Non-CAN")
            assertTrue(initOutcome is ObdOutcome.Success)
            val initReport = (initOutcome as ObdOutcome.Success).value
            commands.clear()

            val service = DiagnosticService(
                session = session,
                protocolFamily = initReport.protocol.family,
                vehicleProfile = initReport.vehicleProfile
            )
            val tcmRes = (service.scanTcmReadOnly() as ObdOutcome.Success).value
            assertEquals(TcmScanStatus.UNSUPPORTED_BUS, tcmRes.status)
            assertFalse(commands.any { it.uppercase().replace(" ", "") == "ATSH7E1" })
        }
    }

    @Test
    fun `uds clearDtcs surfaces service 0x14 negative response instead of ParseFailure`() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedElmTransport(commands) { cmd ->
            when (cmd) {
                "14FFFFFF" -> "7E8 03 7F 14 22"
                else -> "OK"
            }
        }
        transport.open()
        val session = Elm327Session(transport)
        val service = DiagnosticService(
            session = session,
            protocolFamily = ProtocolFamily.CAN_11BIT,
            vehicleProfile = VehicleProtocolProfile.UDS_EV_ZEVON_UDS
        )

        val outcome = service.clearDtcs()
        assertTrue(outcome is ObdOutcome.NegativeResponse)
        val nrc = outcome as ObdOutcome.NegativeResponse
        assertEquals("7E8", nrc.ecuAddress)
        assertEquals(0x14, nrc.serviceId)
        assertEquals(0x22, nrc.nrc)
    }

    @Test
    fun `clear requires the requested service positive reply and ignores adapter-only OK`() = runBlocking {
        val transport = ScriptedElmTransport(mutableListOf()) { "OK" }
        transport.open()
        val service = DiagnosticService(Elm327Session(transport), ProtocolFamily.CAN_11BIT, clearSettleDelayMs = 0L)

        assertTrue(service.clearDtcs() is ObdOutcome.ParseFailure)
    }

    @Test
    fun `jobd clear does not retry when the outcome is unconfirmed`() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedElmTransport(commands) { "NO DATA" }
        transport.open()
        val service = DiagnosticService(
            Elm327Session(transport), ProtocolFamily.LEGACY,
            clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
        )

        assertTrue(service.clearDtcs() is ObdOutcome.NoData)
        assertEquals(1, commands.size)
    }

    @Test
    fun `J1939 clear reports the ECU that acknowledges the requested operation`() = runBlocking {
        val transport = ScriptedElmTransport(mutableListOf()) { "18E8F900 00 FF FF FF F9 D3 FE 00" }
        transport.open()
        val service = DiagnosticService(
            Elm327Session(transport), ProtocolFamily.CAN_29BIT,
            clearSettleDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY
        )

        val result = service.clearDtcs() as ObdOutcome.Success
        assertEquals(listOf("J1939-00"), result.value.respondingEcus)
    }

    @Test
    fun `stored fault scan reports absent ECU response even if optional modes return data`() = runBlocking {
        val transport = ScriptedElmTransport(mutableListOf()) { cmd ->
            if (cmd == "07") "7E8 02 47 00" else "NO DATA"
        }
        transport.open()
        val service = DiagnosticService(Elm327Session(transport), ProtocolFamily.CAN_11BIT)

        assertTrue(service.scanDtcs() is ObdOutcome.NoData)
    }

    @Test
    fun `stored fault scan rejects incomplete ISO-TP frames`() = runBlocking {
        val transport = ScriptedElmTransport(mutableListOf()) { cmd ->
            if (cmd == "03") "7E8 10 08 43 03 02 01 02 02" else "NO DATA"
        }
        transport.open()
        val service = DiagnosticService(Elm327Session(transport), ProtocolFamily.CAN_11BIT)

        assertTrue(service.scanDtcs() is ObdOutcome.ParseFailure)
    }

    @Test
    fun `expanded transmission and TCM fault catalog codes resolve cleanly`() {
        assertNotNull(DtcCatalog.describe("P0746"))
        assertNotNull(DtcCatalog.describe("P0841"))
        assertNotNull(DtcCatalog.describe("P2714"))
        assertEquals("Invalid Data Received From TCM", DtcCatalog.describe("U0402"))
    }

    private class RecordingElmTransport(
        private val delegate: ObdTransport,
        private val commandsLog: MutableList<String>
    ) : ObdTransport by delegate {
        private val buffer = StringBuilder()

        override suspend fun write(bytes: ByteArray) {
            for (b in bytes) {
                val ch = (b.toInt() and 0xFF).toChar()
                if (ch == '\r') {
                    val cmd = buffer.toString().trim()
                    buffer.clear()
                    if (cmd.isNotEmpty()) commandsLog += cmd
                } else if (ch != '\n') {
                    buffer.append(ch)
                }
            }
            delegate.write(bytes)
        }
    }

    private class ScriptedElmTransport(
        private val commandsLog: MutableList<String>,
        private val dropAfterCommand: String? = null,
        private val failSingleResync: Boolean = false,
        private val responder: (String) -> String
    ) : ObdTransport {
        private var failedResyncOnce = false
        override val transportType: TransportType = TransportType.SIMULATOR
        override val capabilities: TransportCapabilities = TransportCapabilities(64, false, "Scripted")
        private val channel = Channel<ByteArray>(Channel.UNLIMITED)
        override val incomingBytes: ReceiveChannel<ByteArray> = channel
        override var isOpen: Boolean = false
            private set
        override val generationId: Long = 1L
        private val line = StringBuilder()

        override suspend fun open() {
            isOpen = true
        }

        override suspend fun close() {
            if (!isOpen) return
            isOpen = false
            channel.close()
        }

        override suspend fun write(bytes: ByteArray) {
            for (b in bytes) {
                val ch = (b.toInt() and 0xFF).toChar()
                if (ch == '\r') {
                    val cmd = line.toString().trim()
                    line.clear()
                    if (cmd.isEmpty()) {
                        if (failSingleResync && !failedResyncOnce) {
                            failedResyncOnce = true
                        } else {
                            channel.trySend("STOPPED\r\r>".toByteArray())
                        }
                    } else {
                        commandsLog += cmd
                        val norm = cmd.uppercase().replace(" ", "")
                        if (dropAfterCommand != null && norm == dropAfterCommand) {
                            channel.trySend("SEARCHING...".toByteArray())
                        } else {
                            val body = responder(norm)
                            channel.trySend("$body\r>".toByteArray())
                        }
                    }
                } else if (ch != '\n') {
                    line.append(ch)
                }
            }
        }
    }
}

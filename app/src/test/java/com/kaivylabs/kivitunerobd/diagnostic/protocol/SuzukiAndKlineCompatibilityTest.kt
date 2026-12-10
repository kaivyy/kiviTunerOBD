package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticService
import com.kaivylabs.kivitunerobd.diagnostic.obd.LivePollingEngine
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetryStore
import com.kaivylabs.kivitunerobd.diagnostic.obd.PollingScope
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuzukiAndKlineCompatibilityTest {

    @Test
    fun obd2_auto_rejects_7f_01_11_on_0100_instead_of_false_success_with_only_voltage() = runBlocking {
        val commands = mutableListOf<String>()
        val coordinator = ConnectionCoordinator(
            transportFactory = {
                ScriptedKlineTransport(commands) { cmd, _, _ ->
                    when (cmd) {
                        "ATRV" -> "12.4V"
                        "ATDPN" -> "5"
                        "ATDP" -> "ISO 14230-4 (KWP FAST)"
                        "0100" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x7F, 0x01, 0x11))
                        "010C", "0105" -> "NO DATA"
                        else -> "OK"
                    }
                }
            },
            postResetDelayMs = 0L
        )

        val outcome = coordinator.connect(
            target = ConnectionTarget.BluetoothClassic("00:11:22:33:44:55", "ELM327 v1.5"),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO
        )

        assertTrue("7F 01 11 with no PIDs must not report Success", outcome is ObdOutcome.NegativeResponse)
        val nrc = outcome as ObdOutcome.NegativeResponse
        assertEquals(0x01, nrc.serviceId)
        assertEquals(0x11, nrc.nrc)
        assertTrue(coordinator.connectionState.value is ConnectionState.Error)
        val errMsg = (coordinator.connectionState.value as ConnectionState.Error).message
        assertTrue("Error hint should guide user to JOBD profile", errMsg.contains("JOBD"))
    }

    @Test
    fun obd2_auto_recovers_via_core_pid_probing_when_0100_returns_empty_bitmap_or_no_data() = runBlocking {
        // Case A: 0100 returns empty bitmap 41 00 00 00 00 00, but ECU answers direct PIDs 010C/0105/010D.
        val cmdsA = mutableListOf<String>()
        val transportA = ScriptedKlineTransport(cmdsA) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "13.9V"
                "ATDPN" -> "5"
                "ATDP" -> "ISO 14230-4 (KWP FAST)"
                "0100" -> kwpFrame(0x86, 0xF1, 0x12, listOf(0x41, 0x00, 0x00, 0x00, 0x00, 0x00))
                "010C" -> kwpFrame(0x84, 0xF1, 0x12, listOf(0x41, 0x0C, 0x0B, 0xB8))
                "0105" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x41, 0x05, 0x78))
                "010D" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x41, 0x0D, 0x28))
                else -> "NO DATA"
            }
        }
        transportA.open()
        val resA = Elm327Initializer(
            Elm327Session(transportA),
            ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("APV K-Line A")
        assertTrue(resA is ObdOutcome.Success)
        val reportA = (resA as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_14230_4_KWP_FAST, reportA.protocol)
        assertTrue(setOf(0x0C, 0x05, 0x0D).all { it in reportA.initialSupportedPids })
        transportA.close()

        // Case B: 0100 returns NO DATA while 010C and 0105 reply cleanly over KWP.
        val cmdsB = mutableListOf<String>()
        val transportB = ScriptedKlineTransport(cmdsB) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "14.1V"
                "ATDPN" -> "5"
                "ATDP" -> "ISO 14230-4 (KWP FAST)"
                "0100" -> "NO DATA"
                "010C" -> kwpFrame(0x84, 0xF1, 0x12, listOf(0x41, 0x0C, 0x0C, 0x80))
                "0105" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x41, 0x05, 0x7A))
                else -> "NO DATA"
            }
        }
        transportB.open()
        val resB = Elm327Initializer(
            Elm327Session(transportB),
            ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("APV K-Line B")
        assertTrue(resB is ObdOutcome.Success)
        val reportB = (resB as ObdOutcome.Success).value
        assertTrue(setOf(0x0C, 0x05).all { it in reportB.initialSupportedPids })
        transportB.close()
    }

    @Test
    fun connection_coordinator_protocol_scan_fallback_connects_to_kwp_fast_when_atsp0_fails() = runBlocking {
        val commands = mutableListOf<String>()
        val coordinator = ConnectionCoordinator(
            transportFactory = {
                ScriptedKlineTransport(commands) { cmd, activeProto, _ ->
                    when {
                        cmd == "ATRV" -> "12.8V"
                        cmd == "ATDPN" -> if (activeProto == '5') "5" else "0"
                        cmd == "ATDP" -> if (activeProto == '5') "ISO 14230-4 (KWP FAST)" else "AUTO"
                        cmd == "0100" && activeProto == '5' ->
                            kwpFrame(0x86, 0xF1, 0x11, listOf(0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))
                        cmd == "0100" -> "NO DATA"
                        else -> "OK"
                    }
                }
            },
            postResetDelayMs = 0L
        )

        val outcome = coordinator.connect(
            target = ConnectionTarget.BluetoothClassic("00:11:22:33:44:55", "ELM327 v1.5"),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.OBD2_AUTO
        )

        assertTrue(outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_14230_4_KWP_FAST, report.protocol)
        assertTrue(0x0C in report.initialSupportedPids)
        assertTrue(commands.any { it.uppercase() == "ATTP5" })
    }

    @Test
    fun jobd_suzuki_falls_back_from_7f_01_11_and_probes_alternate_8111f1_header_for_mode_21() = runBlocking {
        val commands = mutableListOf<String>()
        val coordinator = ConnectionCoordinator(
            transportFactory = {
                ScriptedKlineTransport(commands) { cmd, _, header ->
                    when (cmd) {
                        "ATRV" -> "14.1V"
                        "ATDPN" -> "5"
                        "ATDP" -> "ISO 14230-4 (KWP FAST)"
                        "0100" -> kwpFrame(0x83, 0xF1, 0x11, listOf(0x7F, 0x01, 0x11))
                        "010C", "0105" -> "NO DATA"
                        "2101" -> if (header == "8111F1") {
                            kwpFrame(
                                0x8A,
                                0xF1,
                                0x11,
                                listOf(0x61, 0x01, 0x40, 0x7E, 0x0C, 0x80, 0x00, 0x22, 0x20, 0x8D)
                            )
                        } else {
                            "NO DATA"
                        }
                        else -> "NO DATA"
                    }
                }
            },
            postResetDelayMs = 0L
        )

        val outcome = coordinator.connect(
            target = ConnectionTarget.BluetoothClassic("00:11:22:33:44:55", "ELM327 v1.5"),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
        )

        assertTrue(outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertTrue("Negotiated header must record 8111F1", report.negotiatedInitCommands.contains("ATSH8111F1"))
        assertEquals(setOf("11"), report.respondingEcus)

        // Capability verifier & DiagnosticService header restore must preserve AT*8111F1 instead of resetting to 8112F1.
        commands.clear()
        val capOutcome = coordinator.runCapabilityCheck()
        assertTrue(capOutcome is ObdOutcome.Success)
        assertTrue(commands.any { it.uppercase() == "ATSH8111F1" })
        assertFalse(commands.any { it.uppercase() == "ATSH8112F1" })

        val service = DiagnosticService(
            session = coordinator.activeSession.value!!,
            protocolFamily = report.protocol.family,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            negotiatedInitCommands = report.negotiatedInitCommands
        )
        assertTrue(service.scanDtcs() is ObdOutcome.Success)
        coordinator.disconnect()
    }

    @Test
    fun jobd_suzuki_falls_back_to_functional_c133f1_when_physical_headers_do_not_reply() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, _, header ->
            when (cmd) {
                "ATRV" -> "12.9V"
                "ATDPN" -> "5"
                "ATDP" -> "ISO 14230-4 (KWP FAST)"
                "0100" -> if (header == "C133F1") {
                    kwpFrame(0x86, 0xF1, 0x10, listOf(0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))
                } else {
                    "NO DATA"
                }
                else -> "NO DATA"
            }
        }
        transport.open()

        val outcome = Elm327Initializer(
            session = Elm327Session(transport),
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("APV Functional KWP")

        assertTrue(outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertTrue(report.negotiatedInitCommands.contains("ATSHC133F1"))
        assertTrue(0x0C in report.initialSupportedPids)
        transport.close()
    }

    @Test
    fun jobd_suzuki_falls_back_to_kwp_5baud_with_iia13_and_8113f1_for_old_k_line_ecu() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, proto, header ->
            when (cmd) {
                "ATRV" -> "12.7V"
                "ATDPN" -> proto.toString()
                "ATDP" -> "ISO 14230-4 (KWP 5 baud)"
                "2101" -> if (proto == '4' && header == "8113F1") {
                    kwpFrame(0x8A, 0xF1, 0x13, listOf(0x61, 0x01, 0x40, 0x7E, 0x0C, 0x80, 0x00, 0x22, 0x20, 0x8D))
                } else {
                    "NO DATA"
                }
                else -> "NO DATA"
            }
        }
        transport.open()

        val outcome = Elm327Initializer(
            session = Elm327Session(transport),
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("APV 5-baud KWP")

        assertTrue(outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_14230_4_KWP_5BAUD, report.protocol)
        assertTrue(report.negotiatedInitCommands.contains("ATIIA13"))
        assertTrue(report.negotiatedInitCommands.contains("ATSH8113F1"))
        assertEquals(setOf("13"), report.respondingEcus)
        transport.close()
    }

    @Test
    fun jobd_suzuki_falls_back_to_plain_iso_9141_2_with_686af1_header() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, proto, header ->
            when (cmd) {
                "ATRV" -> "13.0V"
                "ATDPN" -> proto.toString()
                "ATDP" -> "ISO 9141-2"
                "0100" -> if (proto == '3' && header == "686AF1") {
                    isoFrame(listOf(0x48, 0x6B, 0x10, 0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))
                } else {
                    "NO DATA"
                }
                else -> "NO DATA"
            }
        }
        transport.open()

        val outcome = Elm327Initializer(
            session = Elm327Session(transport),
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("APV ISO 9141")

        assertTrue(outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_9141_2, report.protocol)
        assertTrue(0x0C in report.initialSupportedPids)
        assertTrue(report.negotiatedInitCommands.contains("ATSH686AF1"))
        transport.close()
    }

    @Test
    fun jobd_suzuki_rejects_negative_response_7f_21_11_on_2101() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "12.5V"
                "ATDPN" -> "5"
                "0100", "010C", "0105" -> "NO DATA"
                "2101" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x7F, 0x21, 0x11))
                else -> "NO DATA"
            }
        }
        transport.open()

        val outcome = Elm327Initializer(
            session = Elm327Session(transport),
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("APV NRC 21")

        assertFalse("7F 21 11 must never yield SessionReady Success", outcome is ObdOutcome.Success)
        assertTrue(outcome is ObdOutcome.NegativeResponse)
        val nrc = outcome as ObdOutcome.NegativeResponse
        assertEquals(0x21, nrc.serviceId)
        assertEquals(0x11, nrc.nrc)
        transport.close()
    }

    @Test
    fun live_polling_separates_pure_mode_21_and_mode_01_jobd_sessions_without_false_drops() = runBlocking {
        // 1) Pure Mode 21 session (no Mode 01 PIDs advertised): never sends 01xx and never 3-strike drops Mode 21 PIDs.
        val cmds21 = mutableListOf<String>()
        val transport21 = ScriptedKlineTransport(cmds21) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "14.1V"
                "2101" -> kwpFrame(0x8A, 0xF1, 0x11, listOf(0x61, 0x01, 0x33, 0x7E, 0x0E, 0x10, 0x00, 0x22, 0x20, 0x8D))
                "2103" -> kwpFrame(0x85, 0xF1, 0x11, listOf(0x61, 0x03, 0x48, 0x98, 0x80))
                "2104" -> kwpFrame(0x85, 0xF1, 0x11, listOf(0x61, 0x04, 0x82, 0x01, 0x20))
                else -> "NO DATA"
            }
        }
        transport21.open()
        val store21 = LiveTelemetryStore()
        val mode21Pids = setOf(0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x42)
        store21.startSession(mode21Pids)
        val engine21 = LivePollingEngine(
            session = Elm327Session(transport21),
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            store = store21,
            pollTimeoutMs = 500L,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            mode01AdvertisedPids = emptySet(),
            negotiatedInitCommands = listOf("ATSH8111F1", "ATWM8111F13E", "ATST62")
        ).apply {
            setScope(PollingScope.DASHBOARD)
        }
        val scope21 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine21.start(scope21)
        delay(450L)
        engine21.stop()
        scope21.cancel()
        transport21.close()

        val snap21 = store21.snapshot()
        assertTrue(0x0C in snap21.latestReadings)
        assertTrue(0x05 in snap21.latestReadings)
        assertTrue("Mode 21 PIDs must not be 3-strike dropped", snap21.droppedUnsupportedPids.isEmpty())
        assertFalse(
            "Pure Mode 21 session must not send Mode 01 sensor requests",
            cmds21.any { it.uppercase().startsWith("01") }
        )

        // 2) Pure Mode 01 JOBD session: disables Mode 21 after 3 misses and keeps polling 010C / 0105 cleanly.
        val cmds01 = mutableListOf<String>()
        val transport01 = ScriptedKlineTransport(cmds01) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "14.2V"
                "010C" -> kwpFrame(0x84, 0xF1, 0x10, listOf(0x41, 0x0C, 0x0F, 0xA0))
                "0105" -> kwpFrame(0x83, 0xF1, 0x10, listOf(0x41, 0x05, 0x7A))
                else -> "NO DATA"
            }
        }
        transport01.open()
        val store01 = LiveTelemetryStore()
        val mode01Pids = setOf(0x0C, 0x05)
        store01.startSession(mode01Pids)
        val engine01 = LivePollingEngine(
            session = Elm327Session(transport01),
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            store = store01,
            pollTimeoutMs = 500L,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            mode01AdvertisedPids = mode01Pids,
            negotiatedInitCommands = listOf("ATSHC133F1", "ATWM8133F13E", "ATST62")
        ).apply {
            setScope(PollingScope.DASHBOARD)
        }
        val scope01 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine01.start(scope01)
        delay(550L)
        engine01.stop()
        scope01.cancel()
        transport01.close()

        val snap01 = store01.snapshot()
        assertEquals(1000.0, snap01.latestReadings[0x0C]?.value ?: -1.0, 0.1)
        assertEquals(82.0, snap01.latestReadings[0x05]?.value ?: -1.0, 0.1)
        assertTrue(snap01.droppedUnsupportedPids.isEmpty())
        val mode21Queries = cmds01.count { it.uppercase().startsWith("21") }
        assertTrue("Mode 21 should stop after one pass when ECU speaks Mode 01 (saw $mode21Queries)", mode21Queries <= 3)
    }

    private fun isoFrame(bytes: List<Int>): String {
        val cs = bytes.sum() and 0xFF
        return (bytes + cs).joinToString(" ") { b ->
            (b and 0xFF).toString(16).uppercase().padStart(2, '0')
        }
    }

    private fun kwpFrame(fmt: Int, tester: Int, ecu: Int, payload: List<Int>): String {
        val all = listOf(fmt, tester, ecu) + payload
        val cs = all.sum() and 0xFF
        return (all + cs).joinToString(" ") { b ->
            (b and 0xFF).toString(16).uppercase().padStart(2, '0')
        }
    }

    private class ScriptedKlineTransport(
        private val commandsLog: MutableList<String>,
        private val responder: (cmd: String, activeProtocolCode: Char, activeHeader: String) -> String
    ) : ObdTransport {
        override val transportType: TransportType = TransportType.SIMULATOR
        override val capabilities: TransportCapabilities = TransportCapabilities(64, false, "ScriptedKline")
        private val channel = Channel<ByteArray>(Channel.UNLIMITED)
        override val incomingBytes: ReceiveChannel<ByteArray> = channel
        override var isOpen: Boolean = false
            private set
        override val generationId: Long = 1L
        private val line = StringBuilder()
        private var activeProtocolCode: Char = '0'
        private var activeHeader: String = "DEFAULT"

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
                        channel.trySend("STOPPED\r\r>".toByteArray())
                    } else {
                        commandsLog += cmd
                        val norm = cmd.uppercase().replace(" ", "")
                        val reply = handleBuiltinOrDelegate(norm)
                        channel.trySend("$reply\r>".toByteArray())
                    }
                } else if (ch != '\n') {
                    line.append(ch)
                }
            }
        }

        private fun handleBuiltinOrDelegate(norm: String): String {
            when {
                norm == "ATZ" || norm == "ATWS" -> {
                    activeProtocolCode = '0'
                    activeHeader = "DEFAULT"
                    return "ELM327 v1.5"
                }
                norm == "ATE0" || norm == "ATL0" || norm == "ATS1" || norm == "ATH1" ||
                    norm == "ATAT1" || norm == "ATCAF1" || norm == "ATAL" || norm == "ATPC" -> return "OK"
                norm == "ATI" -> return "ELM327 v1.5"
                norm == "AT@1" -> return "OBDII to RS232 Interpreter"
                norm == "ATQQ" -> return "?"
                norm.startsWith("ATSP") && norm.length >= 5 -> {
                    activeProtocolCode = norm[4]
                    return "OK"
                }
                norm.startsWith("ATTP") && norm.length >= 5 -> {
                    activeProtocolCode = norm[4]
                    return "OK"
                }
                norm.startsWith("ATSH") && norm.length > 4 -> {
                    activeHeader = norm.removePrefix("ATSH")
                    return "OK"
                }
                norm.startsWith("ATWM") || norm.startsWith("ATST") ||
                    norm.startsWith("ATIB") || norm.startsWith("ATIIA") -> return "OK"
                else -> return responder(norm, activeProtocolCode, activeHeader)
            }
        }
    }
}

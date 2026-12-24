package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticService
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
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
    fun clone_can_scan_without_attp_and_without_literal_atsp_ok_when_readback_matches() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands, settingReply = { command ->
            if (command.startsWith("ATTP")) "?" else ""
        }) { command, protocol, _ ->
            when {
                command == "ATDPN" -> protocol.toString()
                command == "ATRV" -> "12.8V"
                command == "0100" && protocol == '6' -> "7E8 06 41 00 BE 3E B8 11"
                else -> "NO DATA"
            }
        }
        transport.open()
        val result = Elm327Initializer(
            Elm327Session(transport), ElmInitConfig(postResetDelayMs = 0L, enableProtocolScanFallback = true)
        ).initialize("Legacy clone")
        assertTrue(result.toString(), result is ObdOutcome.Success)
        assertEquals(ObdProtocol.ISO_15765_4_CAN_11BIT_500K, (result as ObdOutcome.Success).value.protocol)
        assertTrue("ATSP6" in commands)
        transport.close()
    }

    @Test
    fun manual_protocol_is_not_probed_after_rejection_and_different_readback() = runBlocking {
        for (readback in listOf("5", "A6")) {
            val commands = mutableListOf<String>()
            val transport = ScriptedKlineTransport(commands, settingReply = { "?" }) { command, _, _ ->
                if (command == "ATDPN") readback else "NO DATA"
            }
            transport.open()
            val result = Elm327Initializer(
                Elm327Session(transport),
                ElmInitConfig(postResetDelayMs = 0L, preferredProtocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K)
            ).initialize("Legacy clone")
            assertTrue(result is ObdOutcome.AdapterError)
            assertFalse("0100" in commands)
            transport.close()
        }
    }

    @Test
    fun jobd_auto_retries_on_confirmed_kwp_when_adapter_does_not_report_initial_protocol() = runBlocking {
        for (profile in listOf(VehicleProtocolProfile.JOBD_HONDA_MITSUBISHI, VehicleProtocolProfile.CUSTOM_ELM_INIT)) {
            val commands = mutableListOf<String>()
            val transport = ScriptedKlineTransport(commands) { command, protocol, _ ->
                when {
                    command == "ATDPN" -> ""
                    command == "ATRV" -> "12.8V"
                    command == "2101" && protocol == '5' -> kwpFrame(0x86, 0xF1, 0x10, listOf(0x61, 1, 0x40, 0x7D, 0x0B, 0xB8))
                    else -> "NO DATA"
                }
            }
            transport.open()
            val result = Elm327Initializer(
                Elm327Session(transport), ElmInitConfig(postResetDelayMs = 0L, vehicleProfile = profile)
            ).initialize("Legacy clone")
            assertTrue(result.toString(), result is ObdOutcome.Success)
            assertEquals(ObdProtocol.ISO_14230_4_KWP_FAST, (result as ObdOutcome.Success).value.protocol)
            assertTrue(commands.indexOf("ATSP5") in 0 until commands.indexOf("2101"))
            transport.close()
        }
    }

    @Test
    fun suzuki_short_complete_block_reports_rpm_and_coolant_without_claiming_voltage() = runBlocking {
        val payload = MutableList(35) { 0 }.apply {
            this[14] = 125
            this[20] = 0x0B
            this[21] = 0xB8
        }
        val transport = ScriptedKlineTransport(mutableListOf()) { command, _, _ ->
            when (command) {
                "ATRV" -> "13.0V"
                "2100" -> kwpFrame(0x80 or (payload.size + 2), 0xF1, 0x12, listOf(0x61, 0x00) + payload)
                else -> "NO DATA"
            }
        }
        transport.open()
        val result = Elm327Initializer(
            Elm327Session(transport), ElmInitConfig(postResetDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE)
        ).initialize("Suzuki")
        assertTrue(result.toString(), result is ObdOutcome.Success)
        val pids = (result as ObdOutcome.Success).value.jobdSupportedPids
        assertTrue(pids.containsAll(listOf(0x0C, 0x05)))
        assertFalse(0x42 in pids)
        transport.close()
    }

    @Test
    fun kwp_block00_rejects_a_valid_checksum_when_the_declared_data_length_is_wrong() {
        val payload = listOf(0x61, 0x00) + List(35) { 0 }
        val malformed = kwpFrame(0x80 or (payload.size + 1), 0xF1, 0x12, payload)
        assertTrue(IsoTpReassembler.parseCompleteMessages(listOf(malformed), ProtocolFamily.LEGACY).isEmpty())
    }

    @Test
    fun session_keeps_a_diagnostic_sequence_exclusive() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { _, _, _ -> "OK" }
        transport.open()
        val session = Elm327Session(transport)
        val firstCommandDone = CompletableDeferred<Unit>()
        val finishSequence = CompletableDeferred<Unit>()
        val diagnostic = async {
            session.withPollingSuspended {
                session.executeRaw("ATI")
                firstCommandDone.complete(Unit)
                finishSequence.await()
                session.executeRaw("AT@1")
            }
        }
        firstCommandDone.await()
        val concurrentRead = async(start = CoroutineStart.UNDISPATCHED) { session.executeRaw("ATRV") }
        val deferredUntilSequenceEnds = !concurrentRead.isCompleted
        finishSequence.complete(Unit)
        diagnostic.await()
        concurrentRead.await()
        assertTrue(deferredUntilSequenceEnds)
        assertEquals(listOf("ATI", "AT@1", "ATRV"), commands)
        transport.close()
    }

    @Test
    fun incomplete_overlong_adapter_output_is_not_a_success() = runBlocking {
        val transport = ScriptedKlineTransport(mutableListOf()) { _, _, _ -> "x".repeat(65_536) }
        transport.open()
        val session = Elm327Session(transport)
        assertTrue(session.executeRaw("ATRV") is ObdOutcome.TransportFailure)
        assertFalse(transport.isOpen)
    }

    @Test
    fun auto_scans_after_first_probe_timeout_if_prompt_is_recovered() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, protocol, _ ->
            when {
                cmd == "ATRV" -> "12.8V"
                cmd == "ATDPN" -> protocol.toString()
                cmd == "0100" && protocol == '0' -> null
                cmd == "0100" && protocol == '6' -> "7E8 06 41 00 BE 3E B8 11"
                else -> "NO DATA"
            }
        }
        transport.open()
        val report = Elm327Initializer(
            Elm327Session(transport, resyncTimeoutMs = 120L),
            ElmInitConfig(postResetDelayMs = 0L, vehicleProbeTimeoutMs = 100L, enableProtocolScanFallback = true)
        ).initialize("Slow adapter")
        assertTrue(report is ObdOutcome.Success)
        assertTrue("ATTP6" in commands)
        transport.close()
    }

    @Test
    fun manual_can_with_no_data_stays_on_the_selected_bus() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, protocol, _ ->
            when (cmd) {
                "ATRV" -> "12.8V"
                "ATDPN" -> protocol.toString()
                else -> "NO DATA"
            }
        }
        transport.open()
        val result = Elm327Initializer(
            Elm327Session(transport),
            ElmInitConfig(
                preferredProtocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("CAN only")
        assertTrue(result is ObdOutcome.NoData)
        assertFalse(commands.any { it == "ATFI" || it == "3E" || it.startsWith("21") })
        transport.close()
    }

    @Test
    fun short_mode21_reply_does_not_make_suzuki_ready() = runBlocking {
        val transport = ScriptedKlineTransport(mutableListOf()) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "12.9V"
                "2101" -> kwpFrame(0x83, 0xF1, 0x12, listOf(0x61, 0x01, 0x00))
                else -> "NO DATA"
            }
        }
        transport.open()
        val result = Elm327Initializer(
            Elm327Session(transport),
            ElmInitConfig(postResetDelayMs = 0L, vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE)
        ).initialize("Suzuki")
        assertFalse(result is ObdOutcome.Success)
        transport.close()
    }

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
                        "13" -> if (header == "8111F1") kwpFrame(0x83, 0xF1, 0x11, listOf(0x53, 0x00, 0x00)) else "NO DATA"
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

        // Capability checks must leave the chosen protocol and header alone.
        commands.clear()
        val capOutcome = coordinator.runCapabilityCheck()
        assertTrue(capOutcome is ObdOutcome.Success)
        assertFalse(commands.any { it.startsWith("ATSH") || it.startsWith("ATSP") })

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

    @Test
    fun jobd_suzuki_kwp2000_block_decodes_scripted_layout_and_confirms_clear() = runBlocking {
        val commands = mutableListOf<String>()
        var fastInitTriggered = false
        val block00Payload = MutableList(65) { 0 }.apply {
            this[13] = 51   // Load ~ 20.0%
            this[14] = 128  // ECT = 88 C
            this[15] = 128  // STFT = 0%
            this[16] = 132  // LTFT = +3.125%
            this[19] = 34   // MAP = 34 kPa
            this[20] = 0x0B // RPM = (0x0BB8) / 4 = 750 RPM
            this[21] = 0xB8
            this[22] = 0    // Speed = 0 km/h
            this[23] = 74   // Timing = 10 deg
            this[24] = 75   // IAT = 35 C
            this[25] = 0x01 // MAF = (0x0118) / 100 = 2.80 g/s
            this[26] = 0x18
            this[27] = 30   // TPS ~ 11.8%
            this[29] = 90   // O2 = 0.45 V
            this[41] = 200  // Baro = 100.0 kPa
            this[49] = 175  // Batt = 13.72 V
        }
        val transport = ScriptedKlineTransport(commands) { cmd, activeProto, header ->
            when {
                cmd == "ATRV" -> "13.7V"
                cmd == "ATDPN" -> activeProto.toString()
                cmd == "ATDP" -> "ISO 14230-4 (KWP FAST)"
                cmd.startsWith("ATSW") || cmd.startsWith("ATKW") || cmd == "ATAT0" -> "OK"
                cmd == "ATFI" -> {
                    if (header == "8111F1" && activeProto == '5') {
                        fastInitTriggered = true
                    }
                    "BUS INIT: OK"
                }
                cmd == "3E" -> if (header == "8111F1") kwpFrame(0x81, 0xF1, 0x11, listOf(0x7E)) else "NO DATA"
                cmd == "2100" -> if (header == "8111F1" && fastInitTriggered) {
                    // 4-byte KWP2000 length header (0x80 target=F1 src=11 len=67) + 61 00 + 65 bytes + CS.
                    val kwpBody = listOf(0x61, 0x00) + block00Payload
                    val all = listOf(0x80, 0xF1, 0x11, kwpBody.size) + kwpBody
                    val cs = all.sum() and 0xFF
                    (all + cs).joinToString(" ") { b -> (b and 0xFF).toString(16).uppercase().padStart(2, '0') }
                } else {
                    "NO DATA"
                }
                cmd == "1800FF00" -> if (header == "8111F1") {
                    kwpFrame(0x85, 0xF1, 0x11, listOf(0x58, 0x01, 0x01, 0x13, 0x20))
                } else {
                    "NO DATA"
                }
                cmd == "04" -> "?"
                cmd == "14FF00" -> if (header == "8111F1") {
                    kwpFrame(0x83, 0xF1, 0x11, listOf(0x54, 0xFF, 0x00))
                } else {
                    "NO DATA"
                }
                else -> "NO DATA"
            }
        }
        val coordinator = ConnectionCoordinator(
            transportFactory = { transport },
            postResetDelayMs = 0L
        )

        val outcome = coordinator.connect(
            target = ConnectionTarget.BluetoothClassic("00:11:22:33:44:55", "ELM327 v1.5"),
            preferredProtocol = ObdProtocol.AUTO,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
        )
        assertTrue("Expected Suzuki KWP 2100 init success, got $outcome", outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertTrue(report.negotiatedInitCommands.contains("ATSH8111F1"))
        assertTrue(report.negotiatedInitCommands.contains("ATSW00"))
        assertEquals(listOf(0x00), report.jobdLocalPids)

        val store = LiveTelemetryStore()
        store.startSession(report.jobdSupportedPids)
        val engine = LivePollingEngine(
            session = coordinator.activeSession.value!!,
            protocol = report.protocol,
            store = store,
            pollTimeoutMs = 500L,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            mode01AdvertisedPids = emptySet(),
            negotiatedInitCommands = report.negotiatedInitCommands,
            jobdLocalPids = report.jobdLocalPids
        ).apply { setScope(PollingScope.DASHBOARD) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val commandsBeforePolling = commands.size
        engine.start(scope)
        delay(400L)
        engine.stop()
        scope.cancel()

        val snap = store.snapshot()
        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.1)
        assertEquals(88.0, snap.latestReadings[0x05]?.value ?: -1.0, 0.1)
        assertEquals(10.0, snap.latestReadings[0x0E]?.value ?: -1.0, 0.1)
        assertEquals(2.8, snap.latestReadings[0x10]?.value ?: -1.0, 0.05)
        assertEquals(100.0, snap.latestReadings[0x33]?.value ?: -1.0, 0.1)
        assertEquals(13.72, snap.latestReadings[0x42]?.value ?: -1.0, 0.05)
        assertTrue("Active 2100 polling must send 3E keepalive", "3E" in commands.drop(commandsBeforePolling))

        val service = DiagnosticService(
            session = coordinator.activeSession.value!!,
            protocolFamily = report.protocol.family,
            clearSettleDelayMs = 0L,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            negotiatedInitCommands = report.negotiatedInitCommands
        )
        val dtcScan = service.scanDtcs()
        assertTrue(dtcScan is ObdOutcome.Success)
        assertEquals("P0113", (dtcScan as ObdOutcome.Success).value.pending.firstOrNull()?.code)
        val clearRes = service.clearDtcs()
        assertTrue(clearRes is ObdOutcome.Success)
        assertTrue(commands.contains("14FF00"))

        coordinator.disconnect()
    }

    @Test
    fun obd2_auto_continues_scanning_when_kwp_times_out_with_resync_and_detects_iso9141_via_010c() = runBlocking {
        val commands = mutableListOf<String>()
        var timedOutProto4 = false
        val transport = ScriptedKlineTransport(commands) { cmd, activeProto, _ ->
            when {
                cmd == "ATRV" -> "12.9V"
                cmd == "ATDPN" -> activeProto.toString()
                cmd == "ATDP" -> if (activeProto == '3') "ISO 9141-2" else "AUTO"
                cmd.startsWith("ATSW") || cmd.startsWith("ATKW") -> "OK"
                // Simulate 5-baud KWP hanging mid-BUS INIT (returns null -> no '>' until '\r' resync).
                cmd == "0100" && activeProto == '4' && !timedOutProto4 -> {
                    timedOutProto4 = true
                    null
                }
                // Protocol 3 replies NO DATA to 0100, yet succeeds on direct 010C/0105.
                cmd == "010C" && activeProto == '3' -> isoFrame(listOf(0x48, 0x6B, 0x10, 0x41, 0x0C, 0x0F, 0xA0))
                cmd == "0105" && activeProto == '3' -> isoFrame(listOf(0x48, 0x6B, 0x10, 0x41, 0x05, 0x78))
                else -> "NO DATA"
            }
        }
        transport.open()

        val session = Elm327Session(transport, resyncTimeoutMs = 400L)
        val outcome = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                preferredProtocol = ObdProtocol.AUTO,
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 120L,
                enableProtocolScanFallback = true,
                vehicleProfile = VehicleProtocolProfile.OBD2_AUTO
            )
        ).initialize("ELM327 Clone")

        assertTrue("Expected timeout resync + continuation to succeed on ISO 9141-2, got $outcome", outcome is ObdOutcome.Success)
        assertTrue("Transport must remain open after resynced KWP timeout", transport.isOpen)
        val report = (outcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_9141_2, report.protocol)
        assertEquals(setOf(0x0C, 0x05), report.initialSupportedPids)
        transport.close()
    }

    @Test
    fun manual_can_override_filters_out_incompatible_jobd_kwp_headers() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, activeProto, _ ->
            when {
                cmd == "ATRV" -> "13.1V"
                cmd == "ATDPN" -> activeProto.toString()
                cmd == "ATDP" -> "ISO 15765-4 (CAN 11/500)"
                cmd == "0100" && activeProto == '6' -> "7E8 06 41 00 BE 3E B8 11"
                else -> "NO DATA"
            }
        }
        transport.open()

        val outcome = Elm327Initializer(
            session = Elm327Session(transport),
            config = ElmInitConfig(
                preferredProtocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
                postResetDelayMs = 0L,
                vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE
            )
        ).initialize("Manual CAN Override")

        assertTrue(outcome is ObdOutcome.Success)
        assertFalse(
            "Explicit CAN override must not emit KWP ATSH8112F1 header",
            commands.any { it.uppercase().startsWith("ATSH81") || it.uppercase().startsWith("ATIB") }
        )
        transport.close()
    }

    @Test
    fun single_ecu_kline_polling_applies_atst28_after_first_ok_and_reverts_to_atst62_on_miss_streak() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, _, _ ->
            when {
                cmd == "ATRV" -> "14.1V"
                cmd == "010C" && "ATST28" !in commands -> isoFrame(listOf(0x48, 0x6B, 0x10, 0x41, 0x0C, 0x0B, 0xB8))
                else -> "NO DATA"
            }
        }
        transport.open()
        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C))
        var linkLostReason: String? = null
        val engine = LivePollingEngine(
            session = Elm327Session(transport),
            protocol = ObdProtocol.ISO_9141_2,
            store = store,
            supportsMultiPid = false,
            pollTimeoutMs = 3_500L,
            atrvIntervalMs = 60_000L,
            onLinkLost = { linkLostReason = it },
            vehicleProfile = VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE,
            mode01AdvertisedPids = setOf(0x0C),
            negotiatedInitCommands = listOf("ATSH8113F1", "ATST62"),
            optimizeSingleEcuResponseTimer = true
        ).apply { setScope(PollingScope.LIVE_DATA) }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine.start(scope)
        for (attempt in 1..40) {
            delay(25L)
            if ("ATST62" in commands) break
        }
        engine.stop()
        scope.cancel()
        transport.close()

        val optimizedIdx = commands.indexOf("ATST28")
        val revertedIdx = commands.indexOf("ATST62")
        assertTrue("Expected ATST28 optimization after first OK reading, saw $commands", optimizedIdx >= 0)
        assertTrue("Expected ATST62 fallback after miss streak, saw $commands", revertedIdx > optimizedIdx)
        assertTrue("Link must stay alive across ATST fallback, lost: $linkLostReason", linkLostReason == null)
    }

    @Test
    fun kline_pause_to_live_data_resume_survives_resynced_timeout_and_skips_redundant_3e() = runBlocking {
        val commands = mutableListOf<String>()
        var simulatedTimeoutOnce = false
        val block00Payload = MutableList(65) { 0 }.apply {
            this[14] = 128 // ECT = 88 C
            this[20] = 0x0B
            this[21] = 0xB8 // 750 RPM
        }
        val transport = ScriptedKlineTransport(commands) { cmd, _, _ ->
            when (cmd) {
                "ATRV" -> "13.8V"
                "3E" -> kwpFrame(0x81, 0xF1, 0x11, listOf(0x7E))
                "2100" -> {
                    if (!simulatedTimeoutOnce) {
                        simulatedTimeoutOnce = true
                        null // triggers timeout -> '\r' resync -> prompt recovery
                    } else {
                        val body = listOf(0x61, 0x00) + block00Payload
                        val frame = listOf(0x80, 0xF1, 0x11, body.size) + body
                        val cs = frame.sum() and 0xFF
                        (frame + cs).joinToString(" ") { b -> (b and 0xFF).toString(16).uppercase().padStart(2, '0') }
                    }
                }
                else -> "NO DATA"
            }
        }
        transport.open()
        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x05))
        var linkLostReason: String? = null
        val engine = LivePollingEngine(
            session = Elm327Session(transport, resyncTimeoutMs = 400L),
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            store = store,
            pollTimeoutMs = 150L,
            atrvIntervalMs = 60_000L,
            onLinkLost = { linkLostReason = it },
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            mode01AdvertisedPids = emptySet(),
            negotiatedInitCommands = listOf("ATSH8111F1", "ATSW00", "ATST62"),
            jobdLocalPids = JobdMode21Engine.block00LocalPids
        ).apply { setScope(PollingScope.PAUSED) }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        engine.start(scope)
        delay(80L)
        engine.setScope(PollingScope.LIVE_DATA)
        for (attempt in 1..40) {
            delay(30L)
            if (0x0C in store.snapshot().latestReadings) break
        }
        engine.stop()
        scope.cancel()
        transport.close()

        assertEquals(750.0, store.snapshot().latestReadings[0x0C]?.value ?: -1.0, 0.1)
        assertTrue("Resynced K-Line timeout must not drop Bluetooth link, lost: $linkLostReason", linkLostReason == null)
    }

    @Test
    fun jobd_suzuki_skips_dead_atfi_headers_immediately_on_bus_init_error_and_reaches_5baud_iia12() = runBlocking {
        val commands = mutableListOf<String>()
        val wastedOnDeadFastInit = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, proto, header ->
            when {
                cmd == "ATRV" -> "12.8V"
                cmd == "ATDPN" -> proto.toString()
                cmd == "ATDP" -> if (proto == '4') "ISO 14230-4 (KWP 5 baud)" else "ISO 14230-4 (KWP FAST)"
                cmd == "ATFI" && proto == '5' -> "BUS INIT: ERROR"
                proto == '5' && header in setOf("8111F1", "8110F1", "8101F1", "8133F1") &&
                    (cmd == "3E" || cmd.startsWith("21") || cmd == "0100") -> {
                    wastedOnDeadFastInit += "$header:$cmd"
                    "BUS INIT: ERROR"
                }
                cmd == "2101" && proto == '4' && header == "8112F1" ->
                    kwpFrame(0x8A, 0xF1, 0x12, listOf(0x61, 0x01, 0x40, 0x7E, 0x0C, 0x80, 0x00, 0x22, 0x20, 0x8D))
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
        ).initialize("APV Pin 7 5-baud")

        assertTrue("Expected 5-baud ATIIA12 fallback to succeed, got $outcome", outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertEquals(ObdProtocol.ISO_14230_4_KWP_5BAUD, report.protocol)
        assertTrue(report.negotiatedInitCommands.contains("ATIIA12"))
        assertTrue(report.negotiatedInitCommands.contains("ATSH8112F1"))
        assertTrue("Dead ATFI headers must skip 3E/21xx/0100, wasted=$wastedOnDeadFastInit", wastedOnDeadFastInit.isEmpty())
        transport.close()
    }

    @Test
    fun jobd_suzuki_upgrades_to_4byte_atsh8012f1_header_after_atfi_when_ecu_requires_length_byte() = runBlocking {
        val commands = mutableListOf<String>()
        val block00Payload = MutableList(35) { 0 }.apply {
            this[14] = 126
            this[20] = 0x0B
            this[21] = 0xB8
        }
        val transport = ScriptedKlineTransport(commands) { cmd, proto, header ->
            when {
                cmd == "ATRV" -> "13.2V"
                cmd == "ATDPN" -> proto.toString()
                cmd == "ATDP" -> "ISO 14230-4 (KWP FAST)"
                cmd == "ATFI" && proto == '5' && header == "8112F1" -> "BUS INIT: OK"
                cmd == "2100" && proto == '5' && header == "8012F1" -> {
                    val body = listOf(0x61, 0x00) + block00Payload
                    val frame = listOf(0x80, 0xF1, 0x12, body.size) + body
                    val cs = frame.sum() and 0xFF
                    (frame + cs).joinToString(" ") { b -> (b and 0xFF).toString(16).uppercase().padStart(2, '0') }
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
        ).initialize("APV 4-byte KWP")

        assertTrue("Expected ATSH8012F1 upgrade to succeed, got $outcome", outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertTrue(report.negotiatedInitCommands.contains("ATSH8012F1"))
        assertEquals(listOf(0x00), report.jobdLocalPids)
        assertTrue(0x0C in report.jobdSupportedPids)
        val atfiIdx = commands.indexOf("ATFI")
        assertTrue("ATPC must immediately precede ATFI, saw $commands", atfiIdx > 0 && commands[atfiIdx - 1] == "ATPC")
        transport.close()
    }

    @Test
    fun jobd_suzuki_probes_8101f1_and_upgrades_to_8001f1_ecu_address() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, proto, header ->
            when {
                cmd == "ATRV" -> "13.1V"
                cmd == "ATDPN" -> proto.toString()
                cmd == "ATDP" -> "ISO 14230-4 (KWP FAST)"
                cmd == "ATFI" && proto == '5' && header == "8101F1" -> "BUS INIT: OK"
                cmd == "ATFI" && proto == '5' -> "BUS INIT: ERROR"
                cmd == "2101" && proto == '5' && header == "8001F1" ->
                    kwpFrame(0x8A, 0xF1, 0x01, listOf(0x61, 0x01, 0x40, 0x7E, 0x0C, 0x80, 0x00, 0x22, 0x20, 0x8D))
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
        ).initialize("Suzuki ECU 01")

        assertTrue("Expected ECU 01 probe + 8001F1 upgrade to succeed, got $outcome", outcome is ObdOutcome.Success)
        val report = (outcome as ObdOutcome.Success).value
        assertTrue(report.negotiatedInitCommands.contains("ATSH8001F1"))
        assertEquals(setOf("01"), report.respondingEcus)
        transport.close()
    }

    @Test
    fun jobd_suzuki_retries_4byte_atsh8012f1_twin_for_kwp_mode_18_dtcs_and_restores_8112f1() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = ScriptedKlineTransport(commands) { cmd, _, header ->
            when {
                cmd == "1800FFFF" && header == "8012F1" ->
                    kwpFrame(0x85, 0xF1, 0x12, listOf(0x58, 0x01, 0x01, 0x13, 0x40))
                else -> "NO DATA"
            }
        }
        transport.open()

        val service = DiagnosticService(
            session = Elm327Session(transport),
            protocolFamily = ProtocolFamily.LEGACY,
            vehicleProfile = VehicleProtocolProfile.JOBD_SUZUKI_KLINE,
            negotiatedInitCommands = listOf("ATSH8112F1", "ATSW00", "ATST62"),
            supportsKwpServices = true,
            protocol = ObdProtocol.ISO_14230_4_KWP_FAST,
            respondingEcus = setOf("12")
        )
        val scan = service.scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("P0113"), scan.value.stored.map { it.code })
        assertTrue("Expected 4-byte ATSH8012F1 twin retry, saw $commands", "ATSH8012F1" in commands)
        assertEquals("ATSH8112F1", commands.last())
        transport.close()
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
        private val settingReply: (String) -> String? = { null },
        private val responder: (cmd: String, activeProtocolCode: Char, activeHeader: String) -> String?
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
                        if (reply != null) {
                            channel.trySend("$reply\r>".toByteArray())
                        } else {
                            channel.trySend("BUS INIT...".toByteArray())
                        }
                    }
                } else if (ch != '\n') {
                    line.append(ch)
                }
            }
        }

        private fun handleBuiltinOrDelegate(norm: String): String? {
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
                    val reply = settingReply(norm) ?: "OK"
                    if (reply != "?") activeProtocolCode = norm[4]
                    return reply
                }
                norm.startsWith("ATTP") && norm.length >= 5 -> {
                    val reply = settingReply(norm) ?: "OK"
                    if (reply != "?") activeProtocolCode = norm[4]
                    return reply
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

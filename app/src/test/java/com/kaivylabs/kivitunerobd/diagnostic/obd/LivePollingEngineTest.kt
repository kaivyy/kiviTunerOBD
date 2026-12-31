package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.UserPreferences
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePollingEngineTest {

    @Test
    fun polls_live_pids_falls_back_from_multi_pid_and_drops_unsupported_after_3_misses() = runBlocking {
        val transport = SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
        transport.open()
        val session = Elm327Session(transport)
        val init = (Elm327Initializer(session, ElmInitConfig(postResetDelayMs = 0L))
            .initialize("Sim") as ObdOutcome.Success).value

        val store = LiveTelemetryStore(maxSamplesPerPid = 90)
        // Include 0x99 (not supported by SimulatedElmTransport) to verify 3-strike drop.
        store.startSession(setOf(0x0C, 0x05, 0x42, 0x99))

        val nowClock = AtomicLong(10_000L)
        val engine = LivePollingEngine(
            session = session,
            protocol = init.protocol,
            store = store,
            supportsMultiPid = true,
            atrvIntervalMs = 5_000L,
            clockMs = { nowClock.addAndGet(50L) }
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        // Wait until live RPM, ECT, Voltage, ATRV, and 3-strike drop complete
        var snap = engine.snapshot.value
        for (attempt in 1..40) {
            delay(35L)
            snap = engine.snapshot.value
            if (0x99 in snap.droppedUnsupportedPids &&
                0x0C in snap.latestReadings &&
                0x05 in snap.latestReadings &&
                0x42 in snap.latestReadings &&
                snap.adapterVoltage is TelemetryValue.Available
            ) {
                break
            }
        }
        engine.stop()

        val prefs = UnitPreferences()
        val readNow = nowClock.get()
        val rpmVal = snap.telemetryValueFor(0x0C, readNow, prefs)
        val ectVal = snap.telemetryValueFor(0x05, readNow, prefs)
        val voltVal = snap.telemetryValueFor(0x42, readNow, prefs)
        val droppedVal = snap.telemetryValueFor(0x99, readNow, prefs)

        assertTrue(rpmVal is TelemetryValue.Available && rpmVal.numeric == 750.0)
        assertTrue(ectVal is TelemetryValue.Available && ectVal.numeric == 88.0)
        assertTrue(voltVal is TelemetryValue.Available && voltVal.numeric == 14.2)
        assertTrue(snap.adapterVoltage is TelemetryValue.Available)
        assertTrue(droppedVal is TelemetryValue.Unsupported)

        // Verify stale gating once clock advances past HIGH tier maxAge (2500ms)
        val staleCheck = snap.telemetryValueFor(0x0C, readNow + 5_000L, prefs)
        assertTrue(staleCheck is TelemetryValue.Stale)

        transport.close()
    }

    @Test
    fun bounded_ring_buffer_caps_at_90_and_can_multi_pid_batch_decodes_when_supported() = runBlocking {
        val batchMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "BatchMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 999L
            val commands = mutableListOf<String>()

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                commands += cmd
                val reply = when {
                    cmd == "ATRV" -> "14.1V\r>"
                    cmd.startsWith("01") && cmd.length == 8 -> "7E8 10 08 41 0C 0B B8 0D 50\r7E8 21 05 80 AA AA AA AA AA\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        batchMock.open()
        val session = Elm327Session(batchMock)
        val store = LiveTelemetryStore(maxSamplesPerPid = 90)
        store.startSession(setOf(0x0C, 0x0D, 0x05))

        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            supportsMultiPid = true
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)
        delay(220L)
        engine.stop()

        val snap = engine.snapshot.value
        assertTrue(batchMock.commands.any { it.length == 8 && it.startsWith("01") })
        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
        assertEquals(80.0, snap.latestReadings[0x0D]?.value ?: -1.0, 0.01)
        assertEquals(88.0, snap.latestReadings[0x05]?.value ?: -1.0, 0.01)

        // Verify 90-sample ring cap directly
        repeat(120) { i ->
            store.recordReadings(
                listOf(
                    com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading(
                        pid = 0x0C,
                        ecuAddress = "7E8",
                        value = 700.0 + i,
                        unitKind = com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind.RPM,
                        timestampMs = i.toLong()
                    )
                ),
                sweepTimestampMs = i.toLong()
            )
        }
        assertEquals(90, store.snapshot().histories[0x0C]?.size)
        batchMock.close()
    }

    @Test
    fun multi_ecu_negative_response_does_not_drop_valid_engine_rpm_reading() = runBlocking {
        val multiEcuMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "MultiEcuMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1001L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                val reply = when {
                    cmd == "ATRV" -> "14.1V\r>"
                    cmd == "010C" -> "7E8 03 7F 01 78\r7E8 04 41 0C 0B B8\r7E9 03 7F 01 12\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        multiEcuMock.open()
        val session = Elm327Session(multiEcuMock)
        val store = LiveTelemetryStore(maxSamplesPerPid = 90)
        store.startSession(setOf(0x0C, 0x05))

        val nowClock = AtomicLong(20_000L)
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            supportsMultiPid = false,
            atrvIntervalMs = 5_000L,
            clockMs = { nowClock.addAndGet(50L) }
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        var snap = engine.snapshot.value
        for (attempt in 1..40) {
            delay(35L)
            snap = engine.snapshot.value
            if (0x0C in snap.latestReadings && 0x05 in snap.droppedUnsupportedPids) {
                break
            }
        }
        engine.stop()

        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
        assertTrue(0x0C !in snap.droppedUnsupportedPids)
        assertTrue(0x05 in snap.droppedUnsupportedPids)
        multiEcuMock.close()
    }

    @Test
    fun transient_bus_busy_errors_do_not_drop_valid_pid_and_legacy_paused_sends_keepalive() = runBlocking {
        var rpmCallCount = 0
        val cmdsSeen = mutableListOf<String>()
        val transientMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(64, false, "TransientMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1002L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                cmdsSeen += cmd
                val reply = when (cmd) {
                    "ATRV" -> "13.9V\r>"
                    "ATPC" -> "?\r>"
                    "ATSP3" -> "\r>"
                    "ATDPN" -> "3\r>"
                    "010C" -> {
                        rpmCallCount++
                        when (rpmCallCount) {
                            1 -> "BUS ERROR\r>"
                            in 2..4 -> "BUS BUSY\r>"
                            else -> "48 6B 10 41 0C 0B B8 D3\r>"
                        }
                    }
                    "0100" -> "48 6B 10 41 00 88 00 00 00 8C\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        transientMock.open()
        val session = Elm327Session(transientMock)
        val store = LiveTelemetryStore(maxSamplesPerPid = 90)
        store.startSession(setOf(0x0C))

        val fakeClock = AtomicLong(100_000L)
        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_9141_2,
            store = store,
            supportsMultiPid = false,
            atrvIntervalMs = 60_000L,
            clockMs = { fakeClock.addAndGet(1_200L) },
            monotonicClockMs = { fakeClock.addAndGet(1_200L) }
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        var snap = engine.snapshot.value
        for (i in 1..40) {
            delay(35L)
            snap = engine.snapshot.value
            if (0x0C in snap.latestReadings) break
        }
        assertTrue(rpmCallCount >= 5)
        assertTrue(cmdsSeen.containsAll(listOf("ATPC", "ATSP3", "ATDPN")))
        assertTrue(0x0C !in snap.droppedUnsupportedPids)
        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)

        // Switching to PAUSED on ISO 9141 must periodically send 0100 keepalive
        engine.setScope(PollingScope.PAUSED)
        for (i in 1..25) {
            delay(40L)
            if ("0100" in cmdsSeen) break
        }
        engine.stop()

        assertTrue("Expected legacy keepalive 0100 while paused", cmdsSeen.contains("0100"))
        transientMock.close()
    }

    @Test
    fun derives_ext_afr_preferring_wideband_0124_over_commanded_0144() = runBlocking {
        val afrMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "AfrMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1003L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                val reply = when (cmd) {
                    "ATRV" -> "14.1V\r>"
                    "010C" -> "7E8 04 41 0C 0B B8\r>"
                    // Wideband lambda = 0x7000 * 2 / 65536 = 0.875 -> 12.8625 AFR
                    "0124" -> "7E8 06 41 24 70 00 80 00\r>"
                    // Commanded lambda = 0x8000 * 2 / 65536 = 1.000 -> 14.700 AFR
                    "0144" -> "7E8 04 41 44 80 00\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        afrMock.open()
        val session = Elm327Session(afrMock)
        val store = LiveTelemetryStore(maxSamplesPerPid = 90)
        store.startSession(setOf(0x0C, 0x24, 0x44))

        val engine = LivePollingEngine(
            session = session,
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            supportsMultiPid = false,
            atrvIntervalMs = 60_000L
        ).apply { setScope(PollingScope.DASHBOARD) }
        engine.start(this)

        var snap = engine.snapshot.value
        for (i in 1..40) {
            delay(25L)
            snap = engine.snapshot.value
            if (0x24 in snap.latestReadings && 0x44 in snap.latestReadings &&
                PidCatalog.EXT_COMPUTED_AFR in snap.latestReadings
            ) {
                break
            }
        }
        engine.stop()

        val afrTv = snap.telemetryValueFor(PidCatalog.EXT_COMPUTED_AFR, System.currentTimeMillis(), UnitPreferences())
        assertTrue("Expected dynamic EXT_COMPUTED_AFR on Dashboard scope, got $afrTv", afrTv is TelemetryValue.Available)
        assertEquals(0.875 * 14.7, (afrTv as TelemetryValue.Available).numeric, 0.05)
        assertEquals("AFR", afrTv.unit)
        afrMock.close()
    }

    @Test
    fun can_multi_pid_adapter_error_latches_single_pid_even_after_config_update() = runBlocking {
        assertFalse("Multi-PID batching must default to false for universal compatibility", UserPreferences().multiPidBatchingEnabled)

        for (errorToken in listOf("?", "DATA ERROR", "BUFFER FULL", "CAN ERROR")) {
            val commands = mutableListOf<String>()
            var linkLostReason: String? = null
            var rejectedCount = 0
            val mock = object : ObdTransport {
                private val ch = Channel<ByteArray>(Channel.UNLIMITED)
                override val transportType = TransportType.SIMULATOR
                override val capabilities = TransportCapabilities(256, true, "MultiErrMock")
                override val incomingBytes: ReceiveChannel<ByteArray> = ch
                override var isOpen = false
                override val generationId = 1010L

                override suspend fun open() { isOpen = true }
                override suspend fun close() { isOpen = false; ch.close() }
                override suspend fun write(bytes: ByteArray) {
                    val cmd = bytes.toString(Charsets.US_ASCII).trim()
                    commands += cmd
                    val reply = when {
                        cmd == "ATRV" -> "14.2V\r>"
                        cmd == "ATWS" || cmd == "ATPC" -> "?\r>"
                        cmd in listOf("ATE0", "ATL0", "ATS1", "ATH1", "ATSP6", "ATCAF1", "ATAL") -> "OK\r>"
                        cmd.startsWith("01") && cmd.length > 4 -> "$errorToken\r>"
                        cmd == "010C" -> "7E8 04 41 0C 0B B8\r>"
                        cmd == "010D" -> "7E8 03 41 0D 28\r>"
                        cmd == "0105" -> "7E8 03 41 05 80\r>"
                        else -> "NO DATA\r>"
                    }
                    ch.trySend(reply.toByteArray(Charsets.US_ASCII))
                }
            }
            mock.open()
            val store = LiveTelemetryStore(maxSamplesPerPid = 30)
            store.startSession(setOf(0x0C, 0x0D, 0x05))
            val engine = LivePollingEngine(
                session = Elm327Session(mock),
                protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
                store = store,
                supportsMultiPid = true,
                atrvIntervalMs = 60_000L,
                onLinkLost = { linkLostReason = it },
                onMultiPidRejected = { rejectedCount++ }
            ).apply {
                setScope(PollingScope.LIVE_DATA)
                updatePollingConfig(PollingRatePreset.BALANCED, enableMultiPid = true)
            }

            engine.start(this)
            var snap = engine.snapshot.value
            for (i in 1..40) {
                delay(25L)
                snap = engine.snapshot.value
                if (0x0C in snap.latestReadings && 0x0D in snap.latestReadings && 0x05 in snap.latestReadings) {
                    break
                }
            }
            val multiCountBeforeReconfig = commands.count { it.startsWith("01") && it.length > 4 }
            engine.updatePollingConfig(PollingRatePreset.PERFORMANCE, enableMultiPid = true)
            delay(150L)
            engine.stop()
            mock.close()

            assertNull("Expected no link loss on $errorToken, got $linkLostReason", linkLostReason)
            assertFalse("ATWS must never run on rejected multi-PID ($errorToken): $commands", "ATWS" in commands)
            assertFalse("ATPC must never run on rejected multi-PID ($errorToken): $commands", "ATPC" in commands)
            assertEquals("Expected onMultiPidRejected once on $errorToken", 1, rejectedCount)
            assertEquals("Expected exactly 1 multi-PID attempt on $errorToken, saw $commands", 1, multiCountBeforeReconfig)
            assertEquals(
                "Latch must keep single-PID active after updatePollingConfig",
                1,
                commands.count { it.startsWith("01") && it.length > 4 }
            )
            assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
            assertEquals(40.0, snap.latestReadings[0x0D]?.value ?: -1.0, 0.01)
            assertEquals(88.0, snap.latestReadings[0x05]?.value ?: -1.0, 0.01)
        }
    }

    @Test
    fun can_multi_pid_transport_failure_and_unresynced_timeout_invoke_on_multi_pid_rejected_before_link_lost() = runBlocking {
        for (dropMode in listOf("transport_failure", "unresynced_timeout")) {
            val events = mutableListOf<String>()
            val mock = object : ObdTransport {
                private val ch = Channel<ByteArray>(Channel.UNLIMITED)
                override val transportType = TransportType.SIMULATOR
                override val capabilities = TransportCapabilities(256, true, "MultiDropMock")
                override val incomingBytes: ReceiveChannel<ByteArray> = ch
                override var isOpen = false
                override val generationId = 1015L

                override suspend fun open() { isOpen = true }
                override suspend fun close() { isOpen = false; ch.close() }
                override suspend fun write(bytes: ByteArray) {
                    val cmd = bytes.toString(Charsets.US_ASCII).trim()
                    if (cmd == "ATRV") {
                        ch.trySend("14.1V\r>".toByteArray(Charsets.US_ASCII))
                    } else if (cmd.startsWith("01") && cmd.length > 4 && dropMode == "transport_failure") {
                        throw java.io.IOException("RFCOMM dropped on multi-PID")
                    }
                    // For unresynced_timeout, send nothing so both command and resync time out.
                }
            }
            mock.open()
            val store = LiveTelemetryStore(maxSamplesPerPid = 10)
            store.startSession(setOf(0x0C, 0x0D))
            val engine = LivePollingEngine(
                session = Elm327Session(mock, resyncTimeoutMs = 60L),
                protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
                store = store,
                supportsMultiPid = true,
                pollTimeoutMs = 80L,
                atrvIntervalMs = 60_000L,
                onLinkLost = { events += "linkLost" },
                onMultiPidRejected = { events += "rejected" }
            ).apply {
                setScope(PollingScope.LIVE_DATA)
                updatePollingConfig(PollingRatePreset.BALANCED, enableMultiPid = true)
            }

            engine.start(this)
            for (i in 1..40) {
                delay(25L)
                if ("linkLost" in events) break
            }
            engine.stop()
            mock.close()

            assertEquals("Expected rejected before linkLost for $dropMode, got $events", listOf("rejected", "linkLost"), events)
        }
    }

    @Test
    fun single_pid_bus_error_recovery_accepts_auto_prefixed_atdpn_a6_and_clone_without_atws() = runBlocking {
        for (faultToken in listOf("BUS ERROR", "DATA ERROR")) {
            var faultedOnce = false
            var linkLostReason: String? = null
            val commands = mutableListOf<String>()
            val mock = object : ObdTransport {
                private val ch = Channel<ByteArray>(Channel.UNLIMITED)
                override val transportType = TransportType.SIMULATOR
                override val capabilities = TransportCapabilities(256, true, "SingleRecoveryMock")
                override val incomingBytes: ReceiveChannel<ByteArray> = ch
                override var isOpen = false
                override val generationId = 1016L

                override suspend fun open() { isOpen = true }
                override suspend fun close() { isOpen = false; ch.close() }
                override suspend fun write(bytes: ByteArray) {
                    val cmd = bytes.toString(Charsets.US_ASCII).trim()
                    commands += cmd
                    val reply = when {
                        cmd == "ATRV" -> "14.1V\r>"
                        cmd == "ATWS" -> "?\r>"
                        cmd == "ATPC" -> "?\r>"
                        cmd == "ATSP6" -> "?\r>"
                        cmd == "ATDPN" -> "A6\r>"
                        cmd in listOf("ATE0", "ATL0", "ATS1", "ATH1", "ATCAF1", "ATAL") -> "OK\r>"
                        cmd == "010C" && !faultedOnce -> {
                            faultedOnce = true
                            "$faultToken\r>"
                        }
                        cmd == "010C" -> "7E8 04 41 0C 0B B8\r>"
                        else -> "NO DATA\r>"
                    }
                    ch.trySend(reply.toByteArray(Charsets.US_ASCII))
                }
            }
            mock.open()
            val store = LiveTelemetryStore(maxSamplesPerPid = 10)
            store.startSession(setOf(0x0C))
            val engine = LivePollingEngine(
                session = Elm327Session(mock),
                protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
                store = store,
                supportsMultiPid = false,
                atrvIntervalMs = 60_000L,
                onLinkLost = { linkLostReason = it }
            ).apply { setScope(PollingScope.LIVE_DATA) }

            engine.start(this)
            var snap = engine.snapshot.value
            for (i in 1..40) {
                delay(25L)
                snap = engine.snapshot.value
                if (0x0C in snap.latestReadings) break
            }
            engine.stop()
            mock.close()

            assertNull("Expected single-PID $faultToken recovery to stay connected, got $linkLostReason ($commands)", linkLostReason)
            assertTrue("Expected ATDPN readback during $faultToken recovery, saw $commands", "ATDPN" in commands)
            assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
        }
    }

    @Test
    fun can_multi_pid_resynced_timeout_falls_back_to_single_pid_without_link_loss() = runBlocking {
        val commands = mutableListOf<String>()
        var linkLostReason: String? = null
        val mock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "MultiTimeoutMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1011L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                if (cmd.isEmpty()) {
                    ch.trySend("\r>".toByteArray(Charsets.US_ASCII))
                    return
                }
                commands += cmd
                val reply = when {
                    cmd == "ATRV" -> "14.0V\r>"
                    cmd.startsWith("01") && cmd.length > 4 -> null
                    cmd == "010C" -> "7E8 04 41 0C 0B B8\r>"
                    cmd == "010D" -> "7E8 03 41 0D 3C\r>"
                    else -> "NO DATA\r>"
                }
                if (reply != null) ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        mock.open()
        val store = LiveTelemetryStore(maxSamplesPerPid = 30)
        store.startSession(setOf(0x0C, 0x0D))
        val engine = LivePollingEngine(
            session = Elm327Session(mock, resyncTimeoutMs = 200L),
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            supportsMultiPid = true,
            pollTimeoutMs = 100L,
            atrvIntervalMs = 60_000L,
            onLinkLost = { linkLostReason = it }
        ).apply { setScope(PollingScope.LIVE_DATA) }

        engine.start(this)
        var snap = engine.snapshot.value
        for (i in 1..40) {
            delay(35L)
            snap = engine.snapshot.value
            if (0x0C in snap.latestReadings && 0x0D in snap.latestReadings) break
        }
        engine.stop()
        mock.close()

        assertNull("Link must stay alive after resynced multi-PID timeout", linkLostReason)
        assertEquals(1, commands.count { it.startsWith("01") && it.length > 4 })
        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
        assertEquals(60.0, snap.latestReadings[0x0D]?.value ?: -1.0, 0.01)
    }

    @Test
    fun can_partial_multi_pid_response_latches_single_pid_for_remaining_sensors() = runBlocking {
        val commands = mutableListOf<String>()
        val mock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "PartialMultiMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1012L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                commands += cmd
                val reply = when {
                    cmd == "ATRV" -> "14.1V\r>"
                    cmd.startsWith("01") && cmd.length > 4 -> "7E8 04 41 0C 0B B8\r>"
                    cmd == "010C" -> "7E8 04 41 0C 0B B8\r>"
                    cmd == "010D" -> "7E8 03 41 0D 32\r>"
                    cmd == "0105" -> "7E8 03 41 05 78\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        mock.open()
        val store = LiveTelemetryStore(maxSamplesPerPid = 30)
        store.startSession(setOf(0x0C, 0x0D, 0x05))
        val engine = LivePollingEngine(
            session = Elm327Session(mock),
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = store,
            supportsMultiPid = true,
            atrvIntervalMs = 60_000L
        ).apply { setScope(PollingScope.LIVE_DATA) }

        engine.start(this)
        var snap = engine.snapshot.value
        for (i in 1..40) {
            delay(25L)
            snap = engine.snapshot.value
            if (0x0C in snap.latestReadings && 0x0D in snap.latestReadings && 0x05 in snap.latestReadings) break
        }
        engine.stop()
        mock.close()

        assertEquals(1, commands.count { it.startsWith("01") && it.length > 4 })
        assertEquals(750.0, snap.latestReadings[0x0C]?.value ?: -1.0, 0.01)
        assertEquals(50.0, snap.latestReadings[0x0D]?.value ?: -1.0, 0.01)
        assertEquals(80.0, snap.latestReadings[0x05]?.value ?: -1.0, 0.01)
    }

    @Test
    fun single_ecu_can_never_sends_atst18_and_kline_reverts_atst28_on_unread_pid_misses() = runBlocking {
        val canCommands = mutableListOf<String>()
        val canMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "CanAtstMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1013L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                canCommands += cmd
                val reply = when (cmd) {
                    "ATRV" -> "14.1V\r>"
                    "010C" -> "7E8 04 41 0C 0B B8\r>"
                    else -> "OK\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        canMock.open()
        val canStore = LiveTelemetryStore(maxSamplesPerPid = 10)
        canStore.startSession(setOf(0x0C))
        val canEngine = LivePollingEngine(
            session = Elm327Session(canMock),
            protocol = ObdProtocol.ISO_15765_4_CAN_11BIT_500K,
            store = canStore,
            supportsMultiPid = false,
            atrvIntervalMs = 60_000L,
            optimizeSingleEcuResponseTimer = true
        ).apply { setScope(PollingScope.LIVE_DATA) }
        canEngine.start(this)
        delay(150L)
        canEngine.stop()
        canMock.close()
        assertFalse("CAN must never send aggressive ATST18, saw $canCommands", "ATST18" in canCommands)

        val klineCommands = mutableListOf<String>()
        val klineMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(64, false, "KlineAtstMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 1014L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                klineCommands += cmd
                val fastActive = klineCommands.lastOrNull { it == "ATST28" || it == "ATST62" } == "ATST28"
                val reply = when {
                    cmd == "ATRV" -> "14.0V\r>"
                    cmd == "ATST28" || cmd == "ATST62" -> "OK\r>"
                    cmd == "010C" -> "48 6B 10 41 0C 0B B8 D3\r>"
                    cmd == "010D" && !fastActive -> "48 6B 10 41 0D 28 39\r>"
                    cmd == "0105" && !fastActive -> "48 6B 10 41 05 80 89\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        klineMock.open()
        val klineStore = LiveTelemetryStore(maxSamplesPerPid = 10)
        klineStore.startSession(setOf(0x0C, 0x0D, 0x05))
        val klineEngine = LivePollingEngine(
            session = Elm327Session(klineMock),
            protocol = ObdProtocol.ISO_9141_2,
            store = klineStore,
            supportsMultiPid = false,
            atrvIntervalMs = 60_000L,
            negotiatedInitCommands = listOf("ATST62"),
            optimizeSingleEcuResponseTimer = true
        ).apply { setScope(PollingScope.LIVE_DATA) }
        klineEngine.start(this)
        var kSnap = klineEngine.snapshot.value
        for (i in 1..60) {
            delay(25L)
            kSnap = klineEngine.snapshot.value
            if ("ATST62" in klineCommands && 0x0D in kSnap.latestReadings && 0x05 in kSnap.latestReadings) break
        }
        klineEngine.stop()
        klineMock.close()

        assertTrue("Expected ATST28 on K-Line, saw $klineCommands", "ATST28" in klineCommands)
        assertTrue("Expected ATST62 revert on unread PID misses, saw $klineCommands", "ATST62" in klineCommands)
        assertFalse("010D must not be dropped before ATST62 revert", 0x0D in kSnap.droppedUnsupportedPids)
        assertFalse("0105 must not be dropped before ATST62 revert", 0x05 in kSnap.droppedUnsupportedPids)
        assertEquals(40.0, kSnap.latestReadings[0x0D]?.value ?: -1.0, 0.01)
        assertEquals(88.0, kSnap.latestReadings[0x05]?.value ?: -1.0, 0.01)
    }
}

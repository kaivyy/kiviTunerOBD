package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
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
}

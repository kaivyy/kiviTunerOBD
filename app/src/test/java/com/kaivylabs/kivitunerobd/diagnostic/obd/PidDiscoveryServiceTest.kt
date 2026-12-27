package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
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

class PidDiscoveryServiceTest {

    @Test
    fun discovers_multi_block_0100_0120_0140_and_excludes_bitmap_markers_from_pollables() = runBlocking {
        val transport = SimulatedElmTransport(SimulatorProfile.CAN11_DUAL_ECU)
        transport.open()
        val session = Elm327Session(transport)
        val init = (Elm327Initializer(session, ElmInitConfig(postResetDelayMs = 0L))
            .initialize("Sim") as ObdOutcome.Success).value

        val discovered = PidDiscoveryService.discoverMode01(
            session = session,
            protocolFamily = init.protocol.family,
            initialBlock00 = init.initialSupportedPids
        )

        // Block 0x00 (from 7E8+7E9), Block 0x20 (0x21..0x40), Block 0x40 (0x42..0x46)
        assertTrue(0x0C in discovered.pollableSensorPids)
        assertTrue(0x05 in discovered.pollableSensorPids)
        assertTrue(0x32 in discovered.pollableSensorPids)
        assertTrue(0x24 in discovered.pollableSensorPids)
        assertTrue(0x42 in discovered.pollableSensorPids)
        assertTrue(0x44 in discovered.pollableSensorPids)
        assertFalse(0x00 in discovered.pollableSensorPids)
        assertFalse(0x20 in discovered.pollableSensorPids)
        assertFalse(0x40 in discovered.pollableSensorPids)

        transport.close()
    }

    @Test
    fun supported_pid_decoder_handles_trailing_padding_and_mode09_message_counter() {
        val clioDataMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("4100BE3EA817AA"),
            ProtocolFamily.UNKNOWN
        )
        val clioData = SupportedPidDecoder.decodeBitmap(
            messages = clioDataMsgs,
            expectedResponseMode = 0x41,
            blockBasePid = 0x00
        ).supportedPids
        assertTrue(setOf(0x01, 0x0C, 0x0D, 0x0F, 0x1F).all { it in clioData })

        val clioInfoMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("490055430280AA"),
            ProtocolFamily.UNKNOWN
        )
        val clioInfo = SupportedPidDecoder.decodeBitmap(
            messages = clioInfoMsgs,
            expectedResponseMode = 0x49,
            blockBasePid = 0x00
        ).supportedPids
        assertTrue(setOf(0x02, 0x04, 0x06, 0x08, 0x0A).all { it in clioInfo })

        val mode09DirectMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("4900A5000000"),
            ProtocolFamily.UNKNOWN
        )
        val mode09Direct = SupportedPidDecoder.decodeBitmap(
            messages = mode09DirectMsgs,
            expectedResponseMode = 0x49,
            blockBasePid = 0x00
        ).supportedPids
        assertEquals(setOf(1, 3, 6, 8), mode09Direct)

        val mode09CounterMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("490001F0000000"),
            ProtocolFamily.UNKNOWN
        )
        val mode09Counter = SupportedPidDecoder.decodeBitmap(
            messages = mode09CounterMsgs,
            expectedResponseMode = 0x49,
            blockBasePid = 0x00
        ).supportedPids
        assertEquals(setOf(1, 2, 3, 4), mode09Counter)
    }

    @Test
    fun discover_reports_link_loss_on_unresponsive_timeout_and_probe_core_pids_recovers_empty_bitmap() = runBlocking {
        val deadOn0120 = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "Dead0120Mock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 2001L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                // Intentionally send nothing so 0120 times out without resync.
            }
        }
        deadOn0120.open()
        val deadRes = PidDiscoveryService.discoverMode01(
            session = Elm327Session(deadOn0120, resyncTimeoutMs = 60L),
            protocolFamily = ProtocolFamily.CAN_11BIT,
            initialBlock00 = setOf(0x20),
            timeoutMs = 80L
        )
        assertNotNull("Expected linkLostReason when 0120 times out without resync", deadRes.linkLostReason)
        assertFalse(deadOn0120.isOpen)

        val coreMock = object : ObdTransport {
            private val ch = Channel<ByteArray>(Channel.UNLIMITED)
            override val transportType = TransportType.SIMULATOR
            override val capabilities = TransportCapabilities(256, true, "CoreProbeMock")
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override var isOpen = false
            override val generationId = 2002L

            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                val cmd = bytes.toString(Charsets.US_ASCII).trim()
                val reply = when (cmd) {
                    "010C" -> "7E8 04 41 0C 0B B8\r>"
                    "0105" -> "7E8 03 41 05 80\r>"
                    else -> "NO DATA\r>"
                }
                ch.trySend(reply.toByteArray(Charsets.US_ASCII))
            }
        }
        coreMock.open()
        val core = PidDiscoveryService.probeCorePids(
            session = Elm327Session(coreMock),
            protocolFamily = ProtocolFamily.CAN_11BIT
        )
        coreMock.close()
        assertEquals(setOf(0x0C, 0x05), core.pollableSensorPids)
        assertEquals(setOf(0x0C, 0x05), core.perEcu["7E8"])
    }
}

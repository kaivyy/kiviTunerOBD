package com.kaivylabs.kivitunerobd.transport.doip

import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmResponseNormalizer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipProtocol
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DoipTcpTransportTest {
    @Test
    fun `DoIP response preserves logical ECU address and data beyond the ISO TP length ceiling`() = runBlocking {
        val tester = 0x0E80
        val ecu = 0x1000
        val response = ByteArray(5_000) { it.toByte() }.apply {
            this[0] = 0x62
            this[1] = 0xF1.toByte()
            this[2] = 0x90.toByte()
        }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 3_000
            val peer = async(Dispatchers.IO) {
                server.accept().use { client ->
                    client.soTimeout = 3_000
                    val input = client.getInputStream()
                    val output = client.getOutputStream()
                    assertEquals(DoipProtocol.TYPE_ROUTING_ACTIVATION_REQ, DoipTcpTransport.readSingleDoipFrameBlocking(input)?.payloadType)
                    val activation = byteArrayOf(0x0E, 0x80.toByte(), 0x12, 0x34, 0x10, 0, 0, 0, 0)
                    output.write(DoipProtocol.encodeFrame(DoipProtocol.TYPE_ROUTING_ACTIVATION_RESP, activation))
                    output.flush()
                    val request = DoipTcpTransport.readSingleDoipFrameBlocking(input)?.let(DoipProtocol::parseDiagnosticMessage)
                    assertEquals(tester, request?.sourceAddress)
                    assertEquals(ecu, request?.targetAddress)
                    output.write(DoipProtocol.buildDiagnosticMessage(ecu, tester, response))
                    output.flush()
                }
            }
            val transport = DoipTcpTransport(null, "127.0.0.1", server.localPort, initialEcuAddress = ecu)
            try {
                transport.open()
                val command = "22F190"
                val outcome = Elm327Session(transport).executeRaw(command, timeoutMs = 3_000) as ObdOutcome.Success
                val lines = ElmResponseNormalizer.normalizeLines(outcome.value, command)
                val message = IsoTpReassembler.parseAndReassemble(lines, ProtocolFamily.CAN_11BIT).single()
                assertEquals("1000", message.ecuAddress)
                assertArrayEquals(response, message.payload)
                peer.await()
            } finally {
                transport.close()
            }
        }
    }
}

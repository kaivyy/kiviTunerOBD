package com.kaivylabs.kivitunerobd.transport.wifi

import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiEndpointAndTcpTransportTest {

    @Test
    fun `validator accepts valid IPs and hostnames and rejects invalid inputs`() {
        val valid = WifiEndpointValidator.validate("  http://192.168.0.10/ ", " 35000 ")
        assertTrue(valid.isSuccess)
        assertEquals("192.168.0.10" to 35000, valid.getOrThrow())

        assertTrue(WifiEndpointValidator.validate("", "35000").isFailure)
        assertTrue(WifiEndpointValidator.validate("192.168.0.10", "0").isFailure)
        assertTrue(WifiEndpointValidator.validate("192.168.0.10", "70000").isFailure)
        assertTrue(WifiEndpointValidator.validate("192.168.0.10 bad", "35000").isFailure)
    }

    @Test
    fun `wifi tcp transport initializes ELM327 cleanly over localhost loopback socket`() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort

        val serverThread = thread(isDaemon = true) {
            server.use { srv ->
                srv.accept().use { client ->
                    val input = client.getInputStream()
                    val out = BufferedOutputStream(client.getOutputStream())
                    val cmdBuf = StringBuilder()
                    while (true) {
                        val b = input.read()
                        if (b < 0) break
                        val ch = b.toChar()
                        if (ch == '\r') {
                            val cmd = cmdBuf.toString().trim().uppercase()
                            cmdBuf.clear()
                            val reply = when (cmd) {
                                "ATZ" -> "\rELM327 v1.5\r\r>"
                                "ATE0", "ATL0", "ATS1", "ATH1", "ATAT1", "ATSP0" -> "OK\r\r>"
                                "ATI" -> "ELM327 v1.5\r\r>"
                                "AT@1" -> "OBDII to RS232 Interpreter\r\r>"
                                "ATRV" -> "14.1V\r\r>"
                                "0100" -> "7E8 06 41 00 BE 3E B8 13\r\r>"
                                "ATDPN" -> "A6\r\r>"
                                "ATDP" -> "AUTO, ISO 15765-4 (CAN 11/500)\r\r>"
                                else -> "?\r\r>"
                            }
                            out.write(reply.toByteArray(Charsets.US_ASCII))
                            out.flush()
                        } else if (ch != '\n') {
                            cmdBuf.append(ch)
                        }
                    }
                }
            }
        }

        val transport = WifiTcpTransport(
            context = null,
            host = "127.0.0.1",
            port = port,
            bindToWifiNetwork = false,
            connectTimeoutMs = 3_000L
        )

        transport.open()
        val session = Elm327Session(transport)
        val initOutcome = Elm327Initializer(
            session = session,
            config = ElmInitConfig(postResetDelayMs = 0L)
        ).initialize("Wi-Fi Loopback")

        transport.close()
        serverThread.join(1_500L)

        assertTrue("Expected Success but got $initOutcome", initOutcome is ObdOutcome.Success)
        val report = (initOutcome as ObdOutcome.Success).value
        assertEquals(14.1, report.batteryVoltage!!, 0.01)
        assertTrue(0x0C in report.initialSupportedPids)
    }
}

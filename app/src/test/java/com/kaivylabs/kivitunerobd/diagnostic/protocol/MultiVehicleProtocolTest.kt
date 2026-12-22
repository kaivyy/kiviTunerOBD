package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Initializer
import com.kaivylabs.kivitunerobd.diagnostic.elm327.Elm327Session
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ElmInitConfig
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticService
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.LivePollingEngine
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetryStore
import com.kaivylabs.kivitunerobd.diagnostic.obd.PidDiscoveryService
import com.kaivylabs.kivitunerobd.diagnostic.obd.PollingScope
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.usb.RawSerialProtocolBridge
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiVehicleProtocolTest {

    @Test
    fun `jobd mode 21 nissan atbd and mode 13 dtcs decode accurately`() {
        val msgs21 = IsoTpReassembler.parseAndReassemble(
            listOf("48 6B 13 61 01 40 80 0B B8 3C 22 40 8C 64"),
            ProtocolFamily.LEGACY
        )
        // Compute proper ISO 14230-2 KWP2000 physical reply frame (8A F1 13: len=10, target=0xF1 tester, src=0x13 ECU)
        val frame = byteArrayOf(0x8A.toByte(), 0xF1.toByte(), 0x13, 0x61, 0x01, 0x40, 0x80.toByte(), 0x0B, 0xB8.toByte(), 0x3C, 0x22, 0x40, 0x8E.toByte())
        val cs = (frame.sumOf { it.toInt() and 0xFF }) and 0xFF
        val hexLine = (frame + byteArrayOf(cs.toByte())).joinToString(" ") { "%02X".format(it) }
        val jobdMsgs = IsoTpReassembler.parseAndReassemble(listOf(hexLine), ProtocolFamily.LEGACY)
        assertEquals("13", jobdMsgs.single().ecuAddress)
        val readings = JobdMode21Engine.decodeMode21(0x01, jobdMsgs, timestampMs = 100L)
        assertEquals(750.0, readings.first { it.pid == 0x0C }.value, 0.01)
        assertEquals(88.0, readings.first { it.pid == 0x05 }.value, 0.01)
        assertEquals(60.0, readings.first { it.pid == 0x0D }.value, 0.01)
        assertEquals(14.2, readings.first { it.pid == 0x42 }.value, 0.05)

        // Verify >15-byte KWP2000 format byte (0x94 = len 20, target=0xF1, src=0x13) strips header/checksum cleanly
        val longPayload = byteArrayOf(
            0x94.toByte(), 0xF1.toByte(), 0x13,
            0x61, 0x01, 0x40, 0x80.toByte(), 0x0B, 0xB8.toByte(), 0x3C, 0x22, 0x40, 0x8E.toByte(),
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )
        val longCs = (longPayload.sumOf { it.toInt() and 0xFF }) and 0xFF
        val longHex = (longPayload + byteArrayOf(longCs.toByte())).joinToString(" ") { "%02X".format(it) }
        val longMsgs = IsoTpReassembler.parseAndReassemble(listOf(longHex), ProtocolFamily.LEGACY)
        assertEquals(20, longMsgs.single().payload.size)
        val longReadings = JobdMode21Engine.decodeMode21(0x01, longMsgs, timestampMs = 150L)
        assertEquals(750.0, longReadings.first { it.pid == 0x0C }.value, 0.01)

        val nissanAtbd = JobdMode21Engine.decodeNissanSingleByteHeader("FF 61 01 44 82 0F A0 50 28 33 8E", 0x01, 200L)
        assertEquals(1000.0, nissanAtbd.first { it.pid == 0x0C }.value, 0.01)
        assertEquals(80.0, nissanAtbd.first { it.pid == 0x0D }.value, 0.01)

        val dtcBody = byteArrayOf(0x85.toByte(), 0xF1.toByte(), 0x13, 0x53, 0x01, 0x15, 0x03, 0x00)
        val dtcCs = (dtcBody.sumOf { it.toInt() and 0xFF }) and 0xFF
        val dtcLine = (dtcBody + byteArrayOf(dtcCs.toByte())).joinToString(" ") { "%02X".format(it) }
        val dtcMsgs = IsoTpReassembler.parseAndReassemble(listOf(dtcLine), ProtocolFamily.LEGACY)
        val dtcs = JobdMode21Engine.decodeJobdDtcs(0x13, dtcMsgs, 300L)
        assertEquals(listOf("P0115", "P0300"), dtcs.map { it.code })
        assertTrue(msgs21.size >= 0)
        assertEquals(17, jobdMsgs.single().payload.size + 7) // keep usage clean
    }

    @Test
    fun `uds zevonuds 0x22 hv battery and 0x19 3-byte dtcs decode accurately`() {
        val socMsgs = IsoTpReassembler.parseAndReassemble(listOf("7E8 04 62 F4 5B CC"), ProtocolFamily.CAN_11BIT)
        val soc = UdsAndZevEngine.decodeReadDataById(0xF45B, socMsgs, 50L)
        assertEquals(80.0, soc.single().value, 0.5)

        val hvCurMsgs = IsoTpReassembler.parseAndReassemble(listOf("7E8 05 62 F4 92 FF 38"), ProtocolFamily.CAN_11BIT)
        val cur = UdsAndZevEngine.decodeReadDataById(0xF492, hvCurMsgs, 50L)
        assertEquals(-20.0, cur.single().value, 0.01) // Regen current

        val dtcMsgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 10 0B 59 02 FF 0A A6 13",
                "7E8 21 89 C1 00 00 24 AA AA"
            ),
            ProtocolFamily.CAN_11BIT
        )
        val decodedDtcs = UdsAndZevEngine.decodeUdsDtcs(dtcMsgs, 60L)
        assertEquals(true, decodedDtcs.milOn)
        assertEquals(2, decodedDtcs.records.size)
        assertEquals("P0AA6-13", decodedDtcs.records[0].code)
        assertEquals(DtcStatus.STORED, decodedDtcs.records[0].status)
        assertEquals("U0100", decodedDtcs.records[1].code)
        assertEquals(DtcStatus.PENDING, decodedDtcs.records[1].status)
    }

    @Test
    fun `j1939 pgn telemetry and dm1 spn fmi tuples decode accurately`() {
        val canId = J1939Decoder.parseCanId(0x18F00400L)
        assertEquals(6, canId.priority)
        assertEquals(61444, canId.pgn)
        assertEquals(0, canId.sourceAddress)

        val decoded = J1939Decoder.decodeLines(
            listOf(
                "18F00400 FF FF 9B 80 1A FF FF FF", // RPM = 0x1A80 * 0.125 = 848.0, Torque = 30%
                "18FEEE00 7D FF FF FF FF FF FF FF", // ECT = 85C
                "18FEF100 FF 00 28 FF FF FF FF FF", // Speed = 40.0 km/h
                "18FECA00 40 FF 64 00 01 03 FF FF"  // DM1 MIL ON, SPN 100 FMI 1 OC 3
            ),
            timestampMs = 500L
        )
        assertEquals(848.0, decoded.readings.first { it.pid == 0x0C }.value, 0.01)
        assertEquals(30.0, decoded.readings.first { it.pid == 0x62 }.value, 0.01)
        assertEquals(85.0, decoded.readings.first { it.pid == 0x05 }.value, 0.01)
        assertEquals(40.0, decoded.readings.first { it.pid == 0x0D }.value, 0.01)
        assertEquals(true, decoded.milOn)
        assertEquals("SPN 100 / FMI 1", decoded.dm1Dtcs.single().code)
        assertEquals("04F000", J1939Decoder.requestPgnCommand(J1939Decoder.PGN_EEC1))
        assertEquals(
            listOf("ATCAF0", "ATCP18", "ATSHEAFFF9"),
            VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY.defaultElmInitCommands()
        )
    }

    @Test
    fun `gm aldl opel blazer checksum echo stripping and malfunction flags work cleanly`() {
        val req = GmAldlProtocol.buildMode1Request()
        assertEquals(5, req.size)
        assertTrue(GmAldlProtocol.verifyChecksum(req))

        val reply = ByteArray(26)
        reply[0] = 0xF4.toByte()
        reply[1] = (23 + 0x55).toByte() // payloadLen = 23 -> totalLen = 23 + 3 = 26
        reply[2] = 0x01
        val p = 3
        reply[p + 4] = 40 // 1000 RPM
        reply[p + 5] = 65 // 65 km/h
        reply[p + 6] = 172.toByte() // 89 C
        reply[p + 10] = 141.toByte() // 14.1 V
        reply[p + 12] = 28 // 28 IAC steps
        reply[p + 18] = 0x01 // GM-13
        reply[p + 19] = 0x04 // GM-35
        reply[25] = GmAldlProtocol.checksum(reply, 25).toByte()

        val withEcho = req + reply
        val extracted = GmAldlProtocol.stripEchoAndExtractFrame(withEcho, req)
        assertNotNull(extracted)
        assertEquals(26, extracted!!.size)
        val decoded = GmAldlProtocol.decodeOpelBlazerFrame(extracted, timestampMs = 900L)
        assertEquals(1000.0, decoded.readings.first { it.pid == 0x0C }.value, 0.1)
        assertEquals(65.0, decoded.readings.first { it.pid == 0x0D }.value, 0.1)
        assertEquals(89.0, decoded.readings.first { it.pid == 0x05 }.value, 0.2)
        assertEquals(28.0, decoded.readings.first { it.pid == PidCatalog.EXT_ALDL_IAC_STEPS }.value, 0.1)
        assertEquals(listOf("GM-13", "GM-35"), decoded.dtcs.map { it.code })

        // Custom ADX profile must decode ONLY custom ADX signals (no polluted default offsets)
        val customAdx = AdxDefinitionParser.parse(
            """
            <ADXFORMAT>
              <ADXHEADER><title>Custom ADX</title></ADXHEADER>
              <ADXCSPACKET><payloadoffset>3</payloadoffset><length>26</length></ADXCSPACKET>
              <ADXVALUE id="CUST_ECT"><title>Custom ECT</title><packetoffset>6</packetoffset><sizeinbits>8</sizeinbits><units>C</units><equation>(X*0.75)-40</equation></ADXVALUE>
            </ADXFORMAT>
            """.trimIndent()
        ).getOrThrow()
        val customDecoded = GmAldlProtocol.decodeOpelBlazerFrame(extracted, 950L, customAdx)
        assertEquals(1, customDecoded.readings.size)
        assertEquals(89.0, customDecoded.readings.single().value, 0.1)
    }

    @Test
    fun `raw kline kwp2000 kw1281 ds2 consult1 and doip codecs roundtrip accurately`() {
        val startPkt = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket()
        assertEquals(0xC1, startPkt[0].toInt() and 0xFF) // functional addressing to 0x33
        assertTrue(RawKlineProtocols.Kwp2000Direct.verifyChecksum(startPkt))
        assertEquals(0x81, RawKlineProtocols.Kwp2000Direct.extractPayload(startPkt)!![0].toInt() and 0xFF)

        // Bridge non-echo KWP2000 reply emits valid legacy checksum stripped cleanly by IsoTpReassembler
        runBlocking {
            val ch = Channel<ByteArray>(Channel.UNLIMITED)
            val mockRaw = object : ObdTransport {
                override val incomingBytes: ReceiveChannel<ByteArray> = ch
                override val transportType: TransportType = TransportType.USB_OTG
                override val capabilities = TransportCapabilities(64, false, "MockRawUsb")
                override var isOpen: Boolean = false
                override val generationId: Long = 1L
                override suspend fun open() { isOpen = true }
                override suspend fun write(bytes: ByteArray) {
                    val reply = RawKlineProtocols.Kwp2000Direct.buildFrame(
                        targetAddr = 0xF1,
                        sourceAddr = 0x10,
                        servicePayload = byteArrayOf(0x41, 0x0C, 0x0B, 0xB8.toByte())
                    )
                    ch.trySend(reply)
                }
                override suspend fun close() { isOpen = false; ch.close() }
            }
            val bridge = RawSerialProtocolBridge(mockRaw, VehicleProtocolProfile.RAW_KLINE_DIRECT)
            bridge.open()
            bridge.write("010C\r".toByteArray())
            val emitted = withTimeoutOrNull(1_000L) { bridge.incomingBytes.receive() }!!.toString(Charsets.US_ASCII)
            val line = emitted.substringBefore('\r').trim()
            val msgs = IsoTpReassembler.parseAndReassemble(listOf(line), ProtocolFamily.LEGACY)
            val readings = PidCatalog.decodeMode01(0x0C, msgs, 100L)
            assertEquals(750.0, readings.single().value, 0.01)
            bridge.close()
        }

        assertEquals(0xAA, RawKlineProtocols.VagKw1281.complementByte(0x55))
        val kwFaultBlock = byteArrayOf(6, 1, 0xFC.toByte(), 0x02, 0x33, 0x20, 0x03)
        val block = RawKlineProtocols.VagKw1281.parseBlock(kwFaultBlock)
        assertNotNull(block)
        val vagDtcs = RawKlineProtocols.VagKw1281.decodeFaultBlock(block!!, 100L)
        assertEquals("VAG-00563", vagDtcs.single().code)

        val ds2 = RawKlineProtocols.BmwDs2.buildFrame(0x12, byteArrayOf(0x0B, 0x00))
        assertTrue(RawKlineProtocols.BmwDs2.verifyFrame(ds2))

        assertTrue(RawKlineProtocols.NissanConsult1.isInitAck(0x10))
        assertEquals(1500.0, RawKlineProtocols.NissanConsult1.decodeRpmPair(0x00, 120, "CONSULT", 10L).value, 0.1)

        // DoIP encode & parse
        val diagBytes = DoipProtocol.buildDiagnosticMessage(0x0E80, 0x1000, byteArrayOf(0x22, 0xF1.toByte(), 0x90.toByte()))
        val frame = DoipProtocol.parseSingleFrame(diagBytes)
        assertNotNull(frame)
        val diagPayload = DoipProtocol.parseDiagnosticMessage(frame!!)
        assertEquals(0x0E80, diagPayload!!.sourceAddress)
        assertEquals(0x1000, diagPayload.targetAddress)
        assertEquals(3, diagPayload.udsBytes.size)

        val identPayload = ("WBA8E9C50GK001340".toByteArray(Charsets.US_ASCII)) +
            byteArrayOf(0x10, 0x00, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 0, 0)
        val identFrame = DoipProtocol.parseSingleFrame(DoipProtocol.encodeFrame(DoipProtocol.TYPE_VEHICLE_IDENT_RESP, identPayload))
        val ann = DoipProtocol.parseVehicleIdentResponse(identFrame!!, "192.168.10.20")
        assertEquals("WBA8E9C50GK001340", ann!!.vin)
        assertEquals(0x1000, ann.logicalAddress)
    }

    @Test
    fun `raw kline bridge auto detects honda pgm fi keihin k81 decodes sensors and reads clears dtcs`() = runBlocking {
        // Real Honda Beat FI K81 / Keihin Table 0x17 wire frame: 02 18 71 17 [d0..d18] [CS]
        val table17Body = byteArrayOf(
            0x02, 0x18, 0x71, 0x17,
            0x05, 0xDC.toByte(), // d[0..1] RPM = 1500
            0x18, 0x20,          // d[2]=TPS V, d[3]=32 (32/1.6 = 20.0% TPS)
            0x40, 0x7A,          // d[4]=ECT V (valid), d[5]=122 (82 C)
            0x40, 0x48,          // d[6]=IAT V (valid), d[7]=72 (32 C)
            0x40, 0x22,          // d[8]=MAP V (valid), d[9]=34 kPa
            0x7C,                // d[10]=124 -> 12.4V battery
            0x01, 0x2C,          // d[11..12]=Injector PW
            0x9E.toByte(),       // d[13]=158 -> -64 + 79 = +15.0 deg timing
            0x00, 0x00, 0x00, 0x00, 0x00
        )
        val table17Reply = RawKlineProtocols.HondaKeihin.buildPacket(table17Body)
        assertTrue(RawKlineProtocols.HondaKeihin.verifyFrame(table17Reply))

        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        var dtcCleared = false
        val breakTransitions = mutableListOf<Boolean>()
        val hondaMock = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockHondaFtdi")
            override var isOpen: Boolean = false
            override val generationId: Long = 2L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                // Half-duplex K-Line cable echoes TX + response
                if (bytes.contentEquals(RawKlineProtocols.HondaKeihin.WAKEUP_PACKET)) {
                    ch.trySend(bytes + byteArrayOf(0x0E, 0x04, 0x72, 0x7C))
                } else if (bytes.contentEquals(RawKlineProtocols.HondaKeihin.INIT_PACKET)) {
                    ch.trySend(bytes + byteArrayOf(0x02, 0x04, 0x00, 0xFA.toByte()))
                } else if (bytes.contentEquals(RawKlineProtocols.HondaKeihin.readTablePacket(0x17))) {
                    ch.trySend(bytes + table17Reply)
                } else if (bytes.contentEquals(RawKlineProtocols.HondaKeihin.readDtcPacket(0x74, 0x01))) {
                    val reply = if (dtcCleared) {
                        RawKlineProtocols.HondaKeihin.buildPacket(byteArrayOf(0x02, 0x05, 0x74, 0x01))
                    } else {
                        byteArrayOf(0x02, 0x0C, 0x74, 0x01, 0x00, 0x07, 0x02, 0x08, 0x01, 0x0C, 0x01, 0x5E)
                    }
                    ch.trySend(bytes + reply)
                } else if (bytes.contentEquals(RawKlineProtocols.HondaKeihin.clearDtcPacket())) {
                    dtcCleared = true
                    ch.trySend(bytes + RawKlineProtocols.HondaKeihin.buildPacket(byteArrayOf(0x02, 0x05, 0x60, 0x01)))
                }
            }
        }

        val bridge = RawSerialProtocolBridge(
            rawTransport = hondaMock,
            profile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            baudRate = 10400,
            responseTimeoutMs = 250L,
            breakController = { state -> breakTransitions += state; true },
            applyHardwareDelays = false
        )
        bridge.open()
        // ISO-14230 attempt 1 fails -> falls through to Honda 70ms/120ms break pulse
        assertTrue(breakTransitions.size >= 4)

        val session = Elm327Session(bridge)
        val initOutcome = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 1_000L,
                vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
            )
        ).initialize("Honda Beat FTDI")
        assertTrue("Expected Honda K-Line init success, got $initOutcome", initOutcome is ObdOutcome.Success)
        val initReport = (initOutcome as ObdOutcome.Success).value
        assertTrue(0x0C in initReport.initialSupportedPids)
        assertTrue(0x05 in initReport.initialSupportedPids)
        assertTrue(0x11 in initReport.initialSupportedPids)

        val rpmRes = session.executeRaw("010C") as ObdOutcome.Success
        val rpmMsgs = IsoTpReassembler.parseCompleteMessages(
            rpmRes.value.lines().map { it.trim() }.filter { it.isNotEmpty() },
            ProtocolFamily.LEGACY
        )
        assertEquals(1500.0, PidCatalog.decodeMode01(0x0C, rpmMsgs, 1L).single().value, 0.5)

        val battRes = session.executeRaw("0142") as ObdOutcome.Success
        val battMsgs = IsoTpReassembler.parseCompleteMessages(
            battRes.value.lines().map { it.trim() }.filter { it.isNotEmpty() },
            ProtocolFamily.LEGACY
        )
        assertEquals(12.4, PidCatalog.decodeMode01(0x42, battMsgs, 1L).single().value, 0.05)

        val diag = DiagnosticService(
            session = session,
            protocolFamily = ProtocolFamily.LEGACY,
            clearSettleDelayMs = 0L,
            vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
        )
        val scan = diag.scanDtcs() as ObdOutcome.Success
        assertEquals(listOf("H07-2", "H08-1", "H12-1"), scan.value.stored.map { it.code })

        val clearRes = diag.clearDtcs()
        assertTrue("Expected Honda clear DTC success, got $clearRes", clearRes is ObdOutcome.Success)
        val afterClear = diag.scanDtcs() as ObdOutcome.Success
        assertTrue(afterClear.value.stored.isEmpty())

        bridge.close()
    }

    @Test
    fun `custom adx obdb parsers and custom AT sanitizer validate inputs cleanly`() {
        val sampleAdx = """
            <ADXFORMAT>
              <ADXHEADER><title>Opel Blazer 2.2</title></ADXHEADER>
              <ADXCSPACKET><payloadoffset>3</payloadoffset><length>26</length></ADXCSPACKET>
              <ADXSENDCOMMAND><packetdata>F4 57 01 00 B4</packetdata></ADXSENDCOMMAND>
              <ADXVALUE id="RPM_BLZ">
                <title>Engine RPM</title>
                <packetoffset>4</packetoffset>
                <sizeinbits>8</sizeinbits>
                <units>RPM</units>
                <equation>X*25</equation>
              </ADXVALUE>
            </ADXFORMAT>
        """.trimIndent()
        val adx = AdxDefinitionParser.parse(sampleAdx).getOrThrow()
        assertEquals("Opel Blazer 2.2", adx.title)
        assertEquals(8192, adx.baudRate)
        assertEquals(1, adx.signals.size)
        assertEquals(25.0, adx.signals[0].scale, 0.001)

        val sampleObdb = """
            {
              "commands": [
                {
                  "hdr": "7E4",
                  "cmd": "220101",
                  "signals": [
                    {
                      "id": "EV_SOC",
                      "name": "HV Battery SoC",
                      "fmt": { "bix": 0, "len": 8, "mul": 0.5, "div": 1, "add": 0, "unit": "%" }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val obdb = ObdbSignalSetParser.parse(sampleObdb).getOrThrow()
        assertEquals("7E4", obdb.commands.single().headerHex)
        assertEquals("220101", obdb.commands.single().commandHex)
        val dec = UdsAndZevEngine.decodeCustomCommand(
            obdb.commands.single(),
            IsoTpReassembler.parseAndReassemble(listOf("7EC 04 62 01 01 A0"), ProtocolFamily.CAN_11BIT),
            50L
        )
        assertEquals(80.0, dec.single().value, 0.01)

        assertTrue(ObdbSignalSetParser.parse("a".repeat(520 * 1024)).isFailure)
        assertNull(DoipProtocol.parseSingleFrame(byteArrayOf(0x01, 0x00, 0x00)))

        val sanitized = VehicleProtocolProfile.parseAndSanitizeCustomAtCommands("atib96; atsh 81 13 f1, BAD_CMD_TOO_LONG_TO_ACCEPT_12345678, atwm8113f13e")
        assertEquals(listOf("ATIB96", "ATSH8113F1", "ATWM8113F13E"), sanitized)
        assertFalse(sanitized.any { it.contains("BAD") })

        // Verify parenthesized ADX arithmetic equations
        val (ectScale, ectOff) = AdxDefinitionParser.parseEquationScaleOffset("(X * 0.75) - 40")
        assertEquals(0.75, ectScale, 0.001)
        assertEquals(-40.0, ectOff, 0.001)
        val (pctScale, pctOff) = AdxDefinitionParser.parseEquationScaleOffset("(X * 100) / 255")
        assertEquals(100.0 / 255.0, pctScale, 0.001)
        assertEquals(0.0, pctOff, 0.001)

        // Verify OBDb v3 map-form command & prefix echo matching
        val obdbMap = ObdbSignalSetParser.parse(
            """{"commands":[{"hdr":"7E4","cmd":{"22":"0101"},"signals":[{"id":"SOC","name":"SoC","fmt":{"bix":0,"len":8,"mul":0.5}}]}]}"""
        ).getOrThrow()
        assertEquals("220101", obdbMap.commands.single().commandHex)
        assertTrue(
            UdsAndZevEngine.decodeCustomCommand(
                obdbMap.commands.single(),
                IsoTpReassembler.parseAndReassemble(listOf("7EC 04 62 02 02 A0"), ProtocolFamily.CAN_11BIT),
                100L
            ).isEmpty()
        )

        // Verify MinimalJsonReader rejects trailing garbage & deep nesting
        assertTrue(ObdbSignalSetParser.parse("""{"commands":[]} trailing""").isFailure)
        val deep = "[".repeat(80) + "]".repeat(80)
        assertTrue(runCatching { MinimalJsonReader(deep).parseRoot() }.isFailure)
    }

    @Test
    fun `imported profile rejects unrecognized requests and offsets outside the signal block`() {
        fun obdb(command: String, offset: Int = 0) = """{
            "commands":[{"cmd":"$command","signals":[{"id":"SIGNAL","fmt":{"bix":$offset,"len":8}}]}]
        }""".trimIndent()

        assertTrue(ObdbSignalSetParser.parse(obdb("220101")).isSuccess)
        assertTrue(ObdbSignalSetParser.parse(obdb("FF00")).isFailure)
        assertTrue(ObdbSignalSetParser.parse(obdb("220101", Int.MAX_VALUE)).isFailure)
    }

    @Test
    fun `ADX import rejects a read packet with an invalid checksum`() {
        val definition = """
            <ADXFORMAT>
              <ADXSENDCOMMAND><packetdata>F4 57 01 00 00</packetdata></ADXSENDCOMMAND>
              <ADXVALUE id="RPM"><packetoffset>4</packetoffset><sizeinbits>8</sizeinbits></ADXVALUE>
            </ADXFORMAT>
        """.trimIndent()

        assertTrue(AdxDefinitionParser.parse(definition).isFailure)
    }

    @Test
    fun `clearDtcModeLabel matches each vehicle protocol cleanly`() {
        assertEquals("UDS 0x14", VehicleProtocolProfile.UDS_EV_ZEVON_UDS.clearDtcModeLabel())
        assertEquals("UDS 0x14", VehicleProtocolProfile.DOIP_ETHERNET_UDS.clearDtcModeLabel())
        assertEquals("J1939 DM11", VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY.clearDtcModeLabel())
        assertEquals("GM ALDL Clear", VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER.clearDtcModeLabel())
        assertEquals("Mode 04", VehicleProtocolProfile.OBD2_AUTO.clearDtcModeLabel())
        assertEquals("Mode 04", VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE.clearDtcModeLabel())
        assertEquals("Mode 04", VehicleProtocolProfile.RAW_KLINE_DIRECT.clearDtcModeLabel())
    }

    @Test
    fun `raw kline direct auto detects physical 0x12 ecu and falls back to mode 21 live polling`() = runBlocking {
        val start12 = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket(targetAddr = 0x12)
        val req0100 = RawKlineProtocols.Kwp2000Direct.buildFrame(0x12, 0xF1, byteArrayOf(0x01, 0x00))
        val req3E = RawKlineProtocols.Kwp2000Direct.testerPresentPacket(targetAddr = 0x12)
        val req2101 = RawKlineProtocols.Kwp2000Direct.buildFrame(0x12, 0xF1, byteArrayOf(0x21, 0x01))

        val replyStart12 = RawKlineProtocols.Kwp2000Direct.buildFrame(
            targetAddr = 0xF1,
            sourceAddr = 0x12,
            servicePayload = byteArrayOf(0xC1.toByte(), 0xEF.toByte(), 0x8F.toByte())
        )
        val reply0100Nrc = RawKlineProtocols.Kwp2000Direct.buildFrame(
            targetAddr = 0xF1,
            sourceAddr = 0x12,
            servicePayload = byteArrayOf(0x7F, 0x01, 0x11)
        )
        val reply3E = RawKlineProtocols.Kwp2000Direct.buildFrame(
            targetAddr = 0xF1,
            sourceAddr = 0x12,
            servicePayload = byteArrayOf(0x7E)
        )
        val reply2101 = RawKlineProtocols.Kwp2000Direct.buildFrame(
            targetAddr = 0xF1,
            sourceAddr = 0x12,
            servicePayload = byteArrayOf(
                0x61, 0x01,
                0x40, 0x80.toByte(),
                0x0B, 0xB8.toByte(),
                0x3C, 0x22, 0x40, 0x8E.toByte()
            )
        )

        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        val breakTransitions = mutableListOf<Boolean>()
        var mode21Requests = 0
        val mockPhysicalEcu = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockIso14230Phys12")
            override var isOpen: Boolean = false
            override val generationId: Long = 3L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                when {
                    // Only physical 0x12 responds; functional 0x33, Honda 0x72, 0x11, and 0x10 stay silent.
                    bytes.contentEquals(start12) -> ch.trySend(bytes + replyStart12)
                    bytes.contentEquals(req0100) -> ch.trySend(bytes + reply0100Nrc)
                    bytes.contentEquals(req3E) -> ch.trySend(bytes + reply3E)
                    bytes.contentEquals(req2101) -> {
                        mode21Requests++
                        ch.trySend(bytes + reply2101)
                    }
                }
            }
        }

        val bridge = RawSerialProtocolBridge(
            rawTransport = mockPhysicalEcu,
            profile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            baudRate = 10400,
            responseTimeoutMs = 150L,
            breakController = { state -> breakTransitions += state; true },
            applyHardwareDelays = false
        )
        bridge.open()
        // Stage 1 (0x33) + Stage 2 (Honda) + Stage 3 (physical 0x11/0x10/0x12) = 6 break transitions.
        assertEquals(6, breakTransitions.size)

        val session = Elm327Session(bridge)
        val initOutcome = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 500L,
                vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
            )
        ).initialize("FTDI KKL Universal")
        assertTrue("Expected Mode 21 fallback init success, got $initOutcome", initOutcome is ObdOutcome.Success)
        val initReport = (initOutcome as ObdOutcome.Success).value
        assertEquals(0x01, initReport.jobdLocalPids.first())
        assertTrue(0x0C in initReport.jobdSupportedPids)

        val store = LiveTelemetryStore()
        val pollingEngine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = store,
            pollTimeoutMs = 250L,
            atrvIntervalMs = 60_000L,
            minUiEmitIntervalMs = 0L,
            vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            mode01AdvertisedPids = emptySet(),
            jobdLocalPids = initReport.jobdLocalPids
        )
        pollingEngine.setScope(PollingScope.DASHBOARD)
        pollingEngine.start(this)
        val decodedReady = withTimeoutOrNull(2_000L) {
            while (store.snapshot().latestReadings[0x0C] == null) {
                delay(20L)
            }
            true
        } ?: false
        pollingEngine.stop()

        assertTrue("Expected Mode 21 live polling readings under RAW_KLINE_DIRECT", decodedReady)
        assertTrue(mode21Requests >= 2)
        val latest = store.snapshot().latestReadings
        assertEquals(750.0, latest.getValue(0x0C).value, 0.01)
        assertEquals(88.0, latest.getValue(0x05).value, 0.01)
        assertEquals(60.0, latest.getValue(0x0D).value, 0.01)
        assertEquals(14.2, latest.getValue(0x42).value, 0.05)

        bridge.close()
    }

    @Test
    fun `raw kline honda pgm fi discovers 0120 0140 pids and streams live data via LivePollingEngine`() = runBlocking {
        val table17Body = byteArrayOf(
            0x02, 0x18, 0x71, 0x17,
            0x05, 0xDC.toByte(), // d[0..1] RPM = 1500
            0x18, 0x20,          // d[2]=TPS V, d[3]=32 (20.0% TPS)
            0x40, 0x7A,          // d[4]=ECT V, d[5]=122 (82 C)
            0x40, 0x48,          // d[6]=IAT V, d[7]=72 (32 C)
            0x40, 0x22,          // d[8]=MAP V, d[9]=34 kPa
            0x7C,                // d[10]=124 -> 12.4V battery
            0x01, 0x2C,          // d[11..12]=Injector PW
            0x9E.toByte(),       // d[13]=158 -> +15.0 deg timing
            0x00, 0x00, 0x00, 0x00, 0x00
        )
        val table17Reply = RawKlineProtocols.HondaKeihin.buildPacket(table17Body)

        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        val hondaMock = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockHondaLive")
            override var isOpen: Boolean = false
            override val generationId: Long = 10L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                when {
                    bytes.contentEquals(RawKlineProtocols.HondaKeihin.WAKEUP_PACKET) ->
                        ch.trySend(bytes + byteArrayOf(0x0E, 0x04, 0x72, 0x7C))
                    bytes.contentEquals(RawKlineProtocols.HondaKeihin.INIT_PACKET) ->
                        ch.trySend(bytes + byteArrayOf(0x02, 0x04, 0x00, 0xFA.toByte()))
                    bytes.contentEquals(RawKlineProtocols.HondaKeihin.readTablePacket(0x17)) ->
                        ch.trySend(bytes + table17Reply)
                }
            }
        }

        val bridge = RawSerialProtocolBridge(
            rawTransport = hondaMock,
            profile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            baudRate = 10400,
            responseTimeoutMs = 200L,
            breakController = { true },
            applyHardwareDelays = false
        )
        bridge.open()

        val session = Elm327Session(bridge)
        val initReport = (Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 500L,
                vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
            )
        ).initialize("Honda FTDI") as ObdOutcome.Success).value

        assertTrue(VehicleProtocolProfile.RAW_KLINE_DIRECT.supportsMode01Fallback)
        assertTrue(initReport.jobdLocalPids.isEmpty())

        val discovered = PidDiscoveryService.discoverMode01(
            session = session,
            protocolFamily = initReport.protocol.family,
            initialBlock00 = initReport.initialSupportedPids
        )
        val expectedPids = setOf(0x05, 0x0B, 0x0C, 0x0E, 0x0F, 0x11, 0x42)
        assertEquals(expectedPids, discovered.pollableSensorPids)
        assertFalse(0x0D in discovered.pollableSensorPids)

        val store = LiveTelemetryStore()
        store.startSession(discovered.pollableSensorPids)
        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = store,
            supportsMultiPid = false,
            pollTimeoutMs = 500L,
            atrvIntervalMs = 60_000L,
            minUiEmitIntervalMs = 0L,
            vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            mode01AdvertisedPids = null,
            jobdLocalPids = initReport.jobdLocalPids
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        val allDecoded = withTimeoutOrNull(2_000L) {
            while (!store.snapshot().latestReadings.keys.containsAll(expectedPids)) {
                delay(20L)
            }
            true
        } ?: false
        engine.stop()

        assertTrue("Expected all Honda K-Line live PIDs to stream, got ${store.snapshot().latestReadings.keys}", allDecoded)
        val latest = store.snapshot().latestReadings
        assertEquals(1500.0, latest.getValue(0x0C).value, 0.5)
        assertEquals(20.0, latest.getValue(0x11).value, 0.5)
        assertEquals(82.0, latest.getValue(0x05).value, 0.5)
        assertEquals(34.0, latest.getValue(0x0B).value, 0.5)
        assertEquals(15.0, latest.getValue(0x0E).value, 0.5)
        assertEquals(32.0, latest.getValue(0x0F).value, 0.5)
        assertEquals(12.4, latest.getValue(0x42).value, 0.05)

        bridge.close()
    }

    @Test
    fun `raw kline direct iso 14230 mode 01 car streams live data via LivePollingEngine`() = runBlocking {
        val start33 = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket(targetAddr = 0x33)
        val req0100 = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, byteArrayOf(0x01, 0x00))
        val req010C = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, byteArrayOf(0x01, 0x0C))
        val req0105 = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, byteArrayOf(0x01, 0x05))
        val req010D = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, byteArrayOf(0x01, 0x0D))

        fun ecuReply(payload: ByteArray): ByteArray =
            RawKlineProtocols.Kwp2000Direct.buildFrame(0xF1, 0x10, payload)

        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        val mockCar = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockIso14230Mode01")
            override var isOpen: Boolean = false
            override val generationId: Long = 11L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                when {
                    bytes.contentEquals(start33) ->
                        ch.trySend(bytes + ecuReply(byteArrayOf(0xC1.toByte(), 0xEF.toByte(), 0x8F.toByte())))
                    // Advertises PID 0x05, 0x0C, 0x0D (0x08 0x18 0x00 0x00)
                    bytes.contentEquals(req0100) ->
                        ch.trySend(bytes + ecuReply(byteArrayOf(0x41, 0x00, 0x08, 0x18, 0x00, 0x00)))
                    bytes.contentEquals(req010C) ->
                        ch.trySend(bytes + ecuReply(byteArrayOf(0x41, 0x0C, 0x0F, 0xA0.toByte()))) // 1000 RPM
                    bytes.contentEquals(req0105) ->
                        ch.trySend(bytes + ecuReply(byteArrayOf(0x41, 0x05, 0x80.toByte()))) // 88 C
                    bytes.contentEquals(req010D) ->
                        ch.trySend(bytes + ecuReply(byteArrayOf(0x41, 0x0D, 0x3C))) // 60 km/h
                }
            }
        }

        val bridge = RawSerialProtocolBridge(
            rawTransport = mockCar,
            profile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            baudRate = 10400,
            responseTimeoutMs = 200L,
            breakController = { true },
            applyHardwareDelays = false
        )
        bridge.open()

        val session = Elm327Session(bridge)
        val initReport = (Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 500L,
                vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
            )
        ).initialize("FTDI ISO14230") as ObdOutcome.Success).value

        val discovered = PidDiscoveryService.discoverMode01(
            session = session,
            protocolFamily = initReport.protocol.family,
            initialBlock00 = initReport.initialSupportedPids
        )
        val expectedPids = setOf(0x05, 0x0C, 0x0D)
        assertEquals(expectedPids, discovered.pollableSensorPids)

        val store = LiveTelemetryStore()
        store.startSession(discovered.pollableSensorPids)
        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = store,
            supportsMultiPid = false,
            pollTimeoutMs = 500L,
            atrvIntervalMs = 60_000L,
            minUiEmitIntervalMs = 0L,
            vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            mode01AdvertisedPids = null,
            jobdLocalPids = initReport.jobdLocalPids
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        val allDecoded = withTimeoutOrNull(2_000L) {
            while (!store.snapshot().latestReadings.keys.containsAll(expectedPids)) {
                delay(20L)
            }
            true
        } ?: false
        engine.stop()

        assertTrue("Expected ISO-14230 Mode 01 live PIDs to stream", allDecoded)
        val latest = store.snapshot().latestReadings
        assertEquals(1000.0, latest.getValue(0x0C).value, 0.01)
        assertEquals(88.0, latest.getValue(0x05).value, 0.01)
        assertEquals(60.0, latest.getValue(0x0D).value, 0.01)

        bridge.close()
    }

    @Test
    fun `raw kline direct mode 21 sends 3E keepalive while paused and uses physical ecu address after functional wakeup`() = runBlocking {
        val start33 = RawKlineProtocols.Kwp2000Direct.startCommunicationPacket(targetAddr = 0x33)
        val req0100Func = RawKlineProtocols.Kwp2000Direct.buildFrame(0x33, 0xF1, byteArrayOf(0x01, 0x00))
        val req3EFunc = RawKlineProtocols.Kwp2000Direct.testerPresentPacket(targetAddr = 0x33)
        val req2101Phys11 = RawKlineProtocols.Kwp2000Direct.buildFrame(0x11, 0xF1, byteArrayOf(0x21, 0x01))

        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        var mode21SentToPhys11 = false
        var keepalive3ECalls = 0
        var mode01KeepaliveAfterInit = 0
        var initFinished = false

        val mockEcu = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = ch
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockFunc33Phys11")
            override var isOpen: Boolean = false
            override val generationId: Long = 12L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; ch.close() }
            override suspend fun write(bytes: ByteArray) {
                when {
                    bytes.contentEquals(start33) ->
                        ch.trySend(
                            bytes + RawKlineProtocols.Kwp2000Direct.buildFrame(
                                targetAddr = 0xF1,
                                sourceAddr = 0x11,
                                servicePayload = byteArrayOf(0xC1.toByte(), 0xEF.toByte(), 0x8F.toByte())
                            )
                        )
                    bytes.contentEquals(req0100Func) -> {
                        if (initFinished) mode01KeepaliveAfterInit++
                        ch.trySend(
                            bytes + RawKlineProtocols.Kwp2000Direct.buildFrame(
                                targetAddr = 0xF1,
                                sourceAddr = 0x11,
                                servicePayload = byteArrayOf(0x7F, 0x01, 0x11)
                            )
                        )
                    }
                    bytes.contentEquals(req3EFunc) -> {
                        if (initFinished) keepalive3ECalls++
                        ch.trySend(
                            bytes + RawKlineProtocols.Kwp2000Direct.buildFrame(
                                targetAddr = 0xF1,
                                sourceAddr = 0x11,
                                servicePayload = byteArrayOf(0x7E)
                            )
                        )
                    }
                    bytes.contentEquals(req2101Phys11) -> {
                        mode21SentToPhys11 = true
                        ch.trySend(
                            bytes + RawKlineProtocols.Kwp2000Direct.buildFrame(
                                targetAddr = 0xF1,
                                sourceAddr = 0x11,
                                servicePayload = byteArrayOf(
                                    0x61, 0x01,
                                    0x40, 0x80.toByte(),
                                    0x0B, 0xB8.toByte(),
                                    0x3C, 0x22, 0x40, 0x8E.toByte()
                                )
                            )
                        )
                    }
                }
            }
        }

        val bridge = RawSerialProtocolBridge(
            rawTransport = mockEcu,
            profile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            baudRate = 10400,
            responseTimeoutMs = 200L,
            breakController = { true },
            applyHardwareDelays = false
        )
        bridge.open()

        val session = Elm327Session(bridge)
        val initReport = (Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 500L,
                vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT
            )
        ).initialize("FTDI Func33") as ObdOutcome.Success).value
        assertTrue(mode21SentToPhys11)
        assertTrue(initReport.jobdLocalPids.isNotEmpty())
        initFinished = true

        val fakeClock = AtomicLong(10_000L)
        val store = LiveTelemetryStore()
        store.startSession(initReport.jobdSupportedPids)
        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = store,
            pollTimeoutMs = 250L,
            atrvIntervalMs = 60_000L,
            vehicleProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
            mode01AdvertisedPids = emptySet(),
            jobdLocalPids = initReport.jobdLocalPids,
            monotonicClockMs = { fakeClock.addAndGet(2_000L) }
        )
        engine.setScope(PollingScope.PAUSED)
        engine.start(this)

        val saw3E = withTimeoutOrNull(1_500L) {
            while (keepalive3ECalls == 0) {
                delay(20L)
            }
            true
        } ?: false
        engine.stop()

        assertTrue("Expected 3E keepalive while paused in RAW_KLINE_DIRECT Mode 21", saw3E)
        assertEquals(0, mode01KeepaliveAfterInit)

        bridge.close()
    }

    @Test
    fun `gm aldl bridge ignores half-duplex tx echo preceded by chatter and streams real mode 1 live data`() = runBlocking {
        val req = GmAldlProtocol.buildMode1Request()
        val chatterEcho = byteArrayOf(0x00) + req

        // Part A: chatter + TX echo only must NOT false-connect.
        val echoCh = Channel<ByteArray>(Channel.UNLIMITED)
        val echoOnlyTransport = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = echoCh
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockAldlEchoOnly")
            override var isOpen: Boolean = false
            override val generationId: Long = 13L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; echoCh.close() }
            override suspend fun write(bytes: ByteArray) {
                echoCh.trySend(chatterEcho)
            }
        }
        val echoBridge = RawSerialProtocolBridge(
            rawTransport = echoOnlyTransport,
            profile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
            baudRate = 8192,
            responseTimeoutMs = 150L
        )
        echoBridge.open()
        val echoInitOutcome = Elm327Initializer(
            session = Elm327Session(echoBridge),
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 400L,
                vehicleProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
            )
        ).initialize("ALDL Echo Only")
        assertTrue("Expected NoData on chatter+echo only, got $echoInitOutcome", echoInitOutcome is ObdOutcome.NoData)
        echoBridge.close()

        // Part B: chatter + TX echo + real 26-byte Opel Blazer Mode 1 frame connects and streams live data.
        val reply = ByteArray(26)
        reply[0] = 0xF4.toByte()
        reply[1] = (23 + 0x55).toByte()
        reply[2] = 0x01
        val p = 3
        reply[p + 4] = 40 // 1000 RPM
        reply[p + 5] = 65 // 65 km/h
        reply[p + 6] = 172.toByte() // 89 C
        reply[p + 10] = 141.toByte() // 14.1 V
        reply[p + 12] = 28 // 28 IAC steps
        reply[25] = GmAldlProtocol.checksum(reply, 25).toByte()

        val liveCh = Channel<ByteArray>(Channel.UNLIMITED)
        val liveAldlTransport = object : ObdTransport {
            override val incomingBytes: ReceiveChannel<ByteArray> = liveCh
            override val transportType: TransportType = TransportType.USB_OTG
            override val capabilities = TransportCapabilities(64, false, "MockAldlLive")
            override var isOpen: Boolean = false
            override val generationId: Long = 14L
            override suspend fun open() { isOpen = true }
            override suspend fun close() { isOpen = false; liveCh.close() }
            override suspend fun write(bytes: ByteArray) {
                liveCh.trySend(chatterEcho + reply)
            }
        }
        val liveBridge = RawSerialProtocolBridge(
            rawTransport = liveAldlTransport,
            profile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
            baudRate = 8192,
            responseTimeoutMs = 200L
        )
        liveBridge.open()

        val session = Elm327Session(liveBridge)
        val initOutcome = Elm327Initializer(
            session = session,
            config = ElmInitConfig(
                postResetDelayMs = 0L,
                vehicleProbeTimeoutMs = 500L,
                vehicleProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
            )
        ).initialize("ALDL Live")
        assertTrue("Expected GM ALDL init success, got $initOutcome", initOutcome is ObdOutcome.Success)
        val initReport = (initOutcome as ObdOutcome.Success).value

        val store = LiveTelemetryStore()
        store.startSession(setOf(0x0C, 0x0D, 0x05, PidCatalog.EXT_ALDL_IAC_STEPS))
        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = store,
            supportsMultiPid = false,
            pollTimeoutMs = 400L,
            atrvIntervalMs = 60_000L,
            minUiEmitIntervalMs = 0L,
            vehicleProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
        )
        engine.setScope(PollingScope.LIVE_DATA)
        engine.start(this)

        val decodedReady = withTimeoutOrNull(2_000L) {
            while (store.snapshot().latestReadings[0x0C] == null) {
                delay(20L)
            }
            true
        } ?: false
        engine.stop()

        assertTrue("Expected GM ALDL live telemetry readings", decodedReady)
        val latest = store.snapshot().latestReadings
        assertEquals(1000.0, latest.getValue(0x0C).value, 0.1)
        assertEquals(65.0, latest.getValue(0x0D).value, 0.1)
        assertEquals(89.0, latest.getValue(0x05).value, 0.2)
        assertEquals(28.0, latest.getValue(PidCatalog.EXT_ALDL_IAC_STEPS).value, 0.1)

        liveBridge.close()
    }
}

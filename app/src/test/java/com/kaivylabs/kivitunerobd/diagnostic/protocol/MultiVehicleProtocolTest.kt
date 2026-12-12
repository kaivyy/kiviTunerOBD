package com.kaivylabs.kivitunerobd.diagnostic.protocol

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.usb.RawSerialProtocolBridge
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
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
}

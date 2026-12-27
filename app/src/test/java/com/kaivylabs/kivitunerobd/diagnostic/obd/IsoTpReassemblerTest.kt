package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcDecoder
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.VehicleInfoDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IsoTpReassemblerTest {

    @Test
    fun reassembles_interleaved_dual_ecu_11bit_can_frames_without_crosstalk() {
        val lines = listOf(
            "7E8 10 17 49 0A 01 45 43 4D",
            "7E9 10 17 49 0A 01 54 43 4D",
            "7E8 21 2D 45 6E 67 69 6E 65",
            "7E9 21 2D 54 72 61 6E 73 6D",
            "7E8 22 43 6F 6E 74 72 6F 6C",
            "7E9 22 69 73 73 69 6F 6E 20",
            "7E8 23 20 20 20 00 00 00 00",
            "7E9 23 43 74 72 6C 00 00 00"
        )
        val messages = IsoTpReassembler.parseAndReassemble(lines, ProtocolFamily.CAN_11BIT)
        assertEquals(2, messages.size)
        assertEquals("7E8", messages[0].ecuAddress)
        assertEquals(23, messages[0].payload.size)
        assertFalse(messages[0].sequenceError)
        assertEquals("7E9", messages[1].ecuAddress)
        assertEquals(23, messages[1].payload.size)
        assertFalse(messages[1].sequenceError)
    }

    @Test
    fun reassembles_29bit_can_legacy_headerless_and_bare_formats() {
        val can29 = IsoTpReassembler.parseAndReassemble(
            listOf("18 DA F1 10 04 43 01 04 56"),
            ProtocolFamily.CAN_29BIT
        )
        assertEquals(1, can29.size)
        assertEquals(WireFraming.ISO_TP_CAN29, can29[0].framing)
        assertEquals("18DAF110", can29[0].ecuAddress)
        assertEquals(4, can29[0].payload.size)

        // Legacy ISO 9141: 48 6B 10 | 41 0C 0B B8 | checksum (0x48+0x6B+0x10+0x41+0x0C+0x0B+0xB8 = 0x1D3 -> D3)
        val legacy = IsoTpReassembler.parseAndReassemble(
            listOf("48 6B 10 41 0C 0B B8 D3"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, legacy.size)
        assertEquals(WireFraming.LEGACY_HEADER, legacy[0].framing)
        assertEquals("10", legacy[0].ecuAddress)
        assertEquals(4, legacy[0].payload.size)

        // Headerless numbered CAN with compact spacing
        val headerless = IsoTpReassembler.parseAndReassemble(
            listOf("014", "0:4902014A5444", "1:4B4E3344553541", "2:30313233343536"),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, headerless.size)
        assertEquals(WireFraming.HEADERLESS_MULTIFRAME, headerless[0].framing)
        assertEquals(20, headerless[0].payload.size)
    }

    @Test
    fun detects_consecutive_frame_sequence_mismatch_and_handles_over_15_frames() {
        // Build 115-byte payload -> FF (6 bytes) + 16 CFs (109 bytes -> wraps sequence 1..F, 0)
        val totalLen = 115
        val ffLenHi = 0x10 or (totalLen ushr 8)
        val ffLenLo = totalLen and 0xFF
        val validLines = mutableListOf(
            "7E8 ${ffLenHi.hex2()} ${ffLenLo.hex2()} 49 04 01 41 42 43"
        )
        var seq = 1
        var remaining = totalLen - 6
        while (remaining > 0) {
            val pci = 0x20 or (seq and 0x0F)
            val data = (0 until 7).joinToString(" ") { "41" }
            validLines += "7E8 ${pci.hex2()} $data"
            seq = (seq + 1) and 0x0F
            remaining -= 7
        }

        val ok = IsoTpReassembler.parseAndReassemble(validLines, ProtocolFamily.CAN_11BIT)
        assertEquals(1, ok.size)
        assertEquals(totalLen, ok[0].payload.size)
        assertFalse(ok[0].sequenceError)

        // Drop frame 22 to force sequence mismatch
        val dropped = validLines.toMutableList().apply { removeAt(2) }
        val mismatched = IsoTpReassembler.parseAndReassemble(dropped, ProtocolFamily.CAN_11BIT)
        assertEquals(1, mismatched.size)
        assertTrue(mismatched[0].sequenceError)
    }

    @Test
    fun negative_response_only_matches_service_header_never_sensor_payload_byte_7f() {
        // Normal Mode 01 STFT reading with value byte 0x7F must NOT trigger NRC!
        val normalSensor = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 04 41 06 7F 00"),
            ProtocolFamily.CAN_11BIT
        )
        assertNull(IsoTpReassembler.extractNegativeResponse(normalSensor, requestedService = 0x01))

        val nrc = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 03 7F 04 22"),
            ProtocolFamily.CAN_11BIT
        )
        val extracted = IsoTpReassembler.extractNegativeResponse(nrc, requestedService = 0x04)
        assertNotNull(extracted)
        assertEquals("7E8", extracted?.ecuAddress)
        assertEquals(0x22, extracted?.nrc)
    }

    @Test
    fun seeded_truncation_and_garbage_fuzz_never_throws() {
        var seed = 0x123456789ABCDEF0L
        fun nextRand(): Int {
            seed = seed xor (seed ushr 12)
            seed = seed xor (seed shl 25)
            seed = seed xor (seed ushr 27)
            return ((seed * 0x2545F4914F6CDD1DL) ushr 32).toInt()
        }

        val samples = listOf(
            "7E8 10 14 49 02 01 4A 54 44",
            "7E8 21 4B 4E 33 44 55 35 41",
            "18 DA F1 10 04 43 01 04 56",
            "7E8 ZZ <DATA ERROR",
            "0:490201",
            "BUFFER FULL",
            "48 6B 10 43 01 33 00 00"
        )

        repeat(2000) {
            val picked = samples[Math.floorMod(nextRand(), samples.size)]
            val cut = Math.floorMod(nextRand(), picked.length + 1)
            val mutated = picked.substring(0, cut)
            val parsed = IsoTpReassembler.parseAndReassemble(listOf(mutated), ProtocolFamily.UNKNOWN)
            assertTrue(parsed.size <= 1)
        }
    }

    @Test
    fun supports_one_indexed_headerless_can_and_kwp_high_bit_headers_and_nrc78_priority() {
        val oneIndexed = IsoTpReassembler.parseAndReassemble(
            listOf("014", "1:49020130313233", "2:343536373839", "3:41424344454647"),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, oneIndexed.size)
        assertEquals(WireFraming.HEADERLESS_MULTIFRAME, oneIndexed[0].framing)
        assertFalse(oneIndexed[0].sequenceError)
        assertEquals(20, oneIndexed[0].payload.size)
        assertEquals("DEFAULT" to "0123456789ABCDEFG", VehicleInfoDecoder.decodeVin(oneIndexed))

        val kwpStandard = IsoTpReassembler.parseAndReassemble(
            listOf("86F1104100BE3EB8118D"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, kwpStandard.size)
        assertEquals(WireFraming.LEGACY_HEADER, kwpStandard[0].framing)
        assertEquals("10", kwpStandard[0].ecuAddress)
        assertEquals(6, kwpStandard[0].payload.size)
        assertEquals(0x41, kwpStandard[0].payload[0].toInt() and 0xFF)
        assertEquals(0x00, kwpStandard[0].payload[1].toInt() and 0xFF)

        val isoHighBit = IsoTpReassembler.parseAndReassemble(
            listOf("79F1104100BE3EB81180"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, isoHighBit.size)
        assertEquals(WireFraming.LEGACY_HEADER, isoHighBit[0].framing)
        assertEquals("10", isoHighBit[0].ecuAddress)
        assertEquals(6, isoHighBit[0].payload.size)
        assertEquals(0x41, isoHighBit[0].payload[0].toInt() and 0xFF)
        assertEquals(0x00, isoHighBit[0].payload[1].toInt() and 0xFF)

        val nrcMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 03 7F 01 78", "7E9 03 7F 01 12"),
            ProtocolFamily.CAN_11BIT
        )
        val prioritizedNrc = IsoTpReassembler.extractNegativeResponse(nrcMsgs, requestedService = 0x01)
        assertEquals(0x12, prioritizedNrc?.nrc)

        val pendingOnlyNrc = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 03 7F 01 78"),
            ProtocolFamily.CAN_11BIT
        ).let { IsoTpReassembler.extractNegativeResponse(it, requestedService = 0x01) }
        assertTrue(pendingOnlyNrc is ObdOutcome.NegativeResponse)
        assertEquals(0x78, pendingOnlyNrc?.nrc)
    }

    @Test
    fun parses_kwp_four_byte_length_header_j1850_crc8_and_non_18da_can29_headers() {
        // KWP2000 4-byte header: 80 F1 10 [len=06] [41 00 BE 3E B8 11] [cs=8D]
        val kwp4Byte = IsoTpReassembler.parseAndReassemble(
            listOf("80 F1 10 06 41 00 BE 3E B8 11 8D"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, kwp4Byte.size)
        assertEquals(WireFraming.LEGACY_HEADER, kwp4Byte[0].framing)
        assertEquals("10", kwp4Byte[0].ecuAddress)
        assertEquals(6, kwp4Byte[0].payload.size)
        assertEquals(0x41, kwp4Byte[0].payload[0].toInt() and 0xFF)
        assertEquals(0x00, kwp4Byte[0].payload[1].toInt() and 0xFF)

        // J1850 CRC-8 calculation (poly 0x1D, init 0xFF, xorout 0xFF)
        fun j1850Crc8(bytes: List<Int>): Int {
            var crc = 0xFF
            for (b in bytes) {
                crc = crc xor (b and 0xFF)
                repeat(8) {
                    crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x1D) and 0xFF else (crc shl 1) and 0xFF
                }
            }
            return crc xor 0xFF
        }

        val pwmBody = listOf(0x41, 0x6B, 0x10, 0x41, 0x0C, 0x0B, 0xB8)
        val pwmFrame = (pwmBody + j1850Crc8(pwmBody)).joinToString(" ") { it.hex2() }
        val pwmParsed = IsoTpReassembler.parseAndReassemble(listOf(pwmFrame), ProtocolFamily.LEGACY)
        assertEquals(1, pwmParsed.size)
        assertEquals(WireFraming.LEGACY_HEADER, pwmParsed[0].framing)
        assertEquals("10", pwmParsed[0].ecuAddress)
        assertEquals(4, pwmParsed[0].payload.size)

        val vpwBody = listOf(0x48, 0x6B, 0x10, 0x41, 0x0D, 0x32)
        val vpwFrame = (vpwBody + j1850Crc8(vpwBody)).joinToString(" ") { it.hex2() }
        val vpwParsed = IsoTpReassembler.parseAndReassemble(listOf(vpwFrame), ProtocolFamily.LEGACY)
        assertEquals(1, vpwParsed.size)
        assertEquals(WireFraming.LEGACY_HEADER, vpwParsed[0].framing)
        assertEquals(3, vpwParsed[0].payload.size)

        // Broadened 29-bit CAN spaced 4-byte headers (18 DB / J1939 non-18DA)
        val can29Alt = IsoTpReassembler.parseAndReassemble(
            listOf("18 DB 33 F1 04 41 0C 0B B8"),
            ProtocolFamily.CAN_29BIT
        )
        assertEquals(1, can29Alt.size)
        assertEquals(WireFraming.ISO_TP_CAN29, can29Alt[0].framing)
        assertEquals("18DB33F1", can29Alt[0].ecuAddress)
        assertEquals(4, can29Alt[0].payload.size)
    }

    @Test
    fun parses_kwp2000_no_address_headers_alt_tester_and_clone_omitted_checksum() {
        fun withChecksum(bytes: List<Int>): String =
            (bytes + (bytes.sum() and 0xFF)).joinToString(" ") { it.hex2() }

        // 1-byte no-address KWP2000 header: 06 | 41 00 BE 3E B8 11 | checksum
        val kwp1Byte = IsoTpReassembler.parseAndReassemble(
            listOf(withChecksum(listOf(0x06, 0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, kwp1Byte.size)
        assertEquals(WireFraming.LEGACY_HEADER, kwp1Byte[0].framing)
        assertEquals("KWP", kwp1Byte[0].ecuAddress)
        assertEquals(6, kwp1Byte[0].payload.size)
        assertEquals(0x41, kwp1Byte[0].payload[0].toInt() and 0xFF)
        assertEquals(0x00, kwp1Byte[0].payload[1].toInt() and 0xFF)

        // 2-byte no-address KWP2000 header: 00 06 | 41 00 BE 3E B8 11 | checksum
        val kwp2Byte = IsoTpReassembler.parseAndReassemble(
            listOf(withChecksum(listOf(0x00, 0x06, 0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, kwp2Byte.size)
        assertEquals(WireFraming.LEGACY_HEADER, kwp2Byte[0].framing)
        assertEquals("KWP", kwp2Byte[0].ecuAddress)
        assertEquals(6, kwp2Byte[0].payload.size)
        assertEquals(0x41, kwp2Byte[0].payload[0].toInt() and 0xFF)

        // Clone-omitted checksum on 3-byte KWP2000 header: 86 F1 12 | 41 00 BE 3E B8 11
        val clone3Byte = IsoTpReassembler.parseAndReassemble(
            listOf("86 F1 12 41 00 BE 3E B8 11"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, clone3Byte.size)
        assertEquals(WireFraming.LEGACY_HEADER, clone3Byte[0].framing)
        assertEquals("12", clone3Byte[0].ecuAddress)
        assertEquals(6, clone3Byte[0].payload.size)
        assertEquals(0x41, clone3Byte[0].payload[0].toInt() and 0xFF)

        // Clone-omitted checksum on 4-byte KWP2000 header: 80 F1 11 06 | 41 00 BE 3E B8 11
        val clone4Byte = IsoTpReassembler.parseAndReassemble(
            listOf("80 F1 11 06 41 00 BE 3E B8 11"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, clone4Byte.size)
        assertEquals(WireFraming.LEGACY_HEADER, clone4Byte[0].framing)
        assertEquals("11", clone4Byte[0].ecuAddress)
        assertEquals(6, clone4Byte[0].payload.size)
        assertEquals(0x41, clone4Byte[0].payload[0].toInt() and 0xFF)

        // Alternate tester address F0 with checksum: 86 F0 12 | 41 00 BE 3E B8 11 | checksum
        val altTester = IsoTpReassembler.parseAndReassemble(
            listOf(withChecksum(listOf(0x86, 0xF0, 0x12, 0x41, 0x00, 0xBE, 0x3E, 0xB8, 0x11))),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, altTester.size)
        assertEquals(WireFraming.LEGACY_HEADER, altTester[0].framing)
        assertEquals("12", altTester[0].ecuAddress)
        assertEquals(6, altTester[0].payload.size)
    }

    @Test
    fun parses_spaceless_11bit_can_on_unknown_protocol_and_pci_stripped_clone_frames() {
        val spaceless = IsoTpReassembler.parseAndReassemble(
            listOf("7E80443010113"),
            ProtocolFamily.UNKNOWN
        )
        assertEquals(1, spaceless.size)
        assertEquals(WireFraming.ISO_TP_CAN11, spaceless[0].framing)
        assertEquals("7E8", spaceless[0].ecuAddress)
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(spaceless, DtcStatus.STORED, ProtocolFamily.UNKNOWN, 1L).map { it.code }
        )

        val pciStripped = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 43 01 01 13"),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, pciStripped.size)
        assertEquals(WireFraming.ISO_TP_CAN11, pciStripped[0].framing)
        assertEquals("7E8", pciStripped[0].ecuAddress)
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(pciStripped, DtcStatus.STORED, ProtocolFamily.CAN_11BIT, 1L).map { it.code }
        )
    }

    @Test
    fun parses_lengthless_kwp_80_header_1byte_no_address_and_checksumless_iso9141_while_rejecting_corrupted_11byte_frame() {
        fun withChecksum(bytes: List<Int>): String =
            (bytes + (bytes.sum() and 0xFF)).joinToString(" ") { it.hex2() }

        // ISO 14230-2 length-less 3-byte 0x80 header (KB1 bit 0 = 1): 80 F1 10 | 43 01 13 00 00 00 00 | CS
        val lengthlessKwp = IsoTpReassembler.parseAndReassemble(
            listOf(withChecksum(listOf(0x80, 0xF1, 0x10, 0x43, 0x01, 0x13, 0x00, 0x00, 0x00, 0x00))),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, lengthlessKwp.size)
        assertEquals(WireFraming.LEGACY_HEADER, lengthlessKwp[0].framing)
        assertEquals("10", lengthlessKwp[0].ecuAddress)
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(lengthlessKwp, DtcStatus.STORED, ProtocolFamily.LEGACY, 1L).map { it.code }
        )

        // 1-byte no-address KWP2000 empty Mode 13 reply: 01 53 54
        val oneByteNoAddr = IsoTpReassembler.parseAndReassemble(
            listOf("01 53 54"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, oneByteNoAddr.size)
        assertEquals(WireFraming.LEGACY_HEADER, oneByteNoAddr[0].framing)
        assertEquals(listOf(0x53), oneByteNoAddr[0].payload.map { it.toInt() and 0xFF })

        // Clone ELM327 omitting trailing checksum on ISO 9141-2 Mode 03 reply (10 bytes total)
        val checksumlessIso = IsoTpReassembler.parseAndReassemble(
            listOf("48 6B 10 43 01 13 00 00 00 00"),
            ProtocolFamily.LEGACY
        )
        assertEquals(1, checksumlessIso.size)
        assertEquals(WireFraming.LEGACY_HEADER, checksumlessIso[0].framing)
        assertEquals("10", checksumlessIso[0].ecuAddress)
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(checksumlessIso, DtcStatus.STORED, ProtocolFamily.LEGACY, 1L).map { it.code }
        )

        // Corrupted 11-byte ISO 9141-2 frame with wrong trailing checksum must NOT parse as LEGACY_HEADER
        val corrupted11Byte = IsoTpReassembler.parseAndReassemble(
            listOf("48 6B 10 43 01 13 00 00 00 00 FF"),
            ProtocolFamily.LEGACY
        )
        assertEquals(WireFraming.BARE, corrupted11Byte.single().framing)
        assertEquals(0x48, corrupted11Byte.single().payload[0].toInt() and 0xFF)
    }

    @Test
    fun parses_zero_padded_can11_and_headed_colon_indexed_multiframe_responses() {
        val padded = IsoTpReassembler.parseCompleteMessages(
            listOf("07E8 04 41 0C 0B B8"),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, padded.size)
        assertEquals(WireFraming.ISO_TP_CAN11, padded[0].framing)
        assertEquals("7E8", padded[0].ecuAddress)
        assertEquals(750.0, PidCatalog.decodeMode01(0x0C, padded, 1L).single().value, 0.01)

        val headedWithLen = IsoTpReassembler.parseCompleteMessages(
            listOf(
                "7E8 008",
                "7E8 0: 41 0C 0B B8 0D 50",
                "7E8 1: 05 80 AA AA AA AA"
            ),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, headedWithLen.size)
        assertEquals(WireFraming.ISO_TP_CAN11, headedWithLen[0].framing)
        assertEquals("7E8", headedWithLen[0].ecuAddress)
        assertEquals(8, headedWithLen[0].payload.size)
        val decodedLen = PidCatalog.decodeMultiPidMode01(listOf(0x0C, 0x0D, 0x05), headedWithLen, 1L)
        assertEquals(750.0, decodedLen.first { it.pid == 0x0C }.value, 0.01)
        assertEquals(80.0, decodedLen.first { it.pid == 0x0D }.value, 0.01)
        assertEquals(88.0, decodedLen.first { it.pid == 0x05 }.value, 0.01)

        val paddedNoLen = IsoTpReassembler.parseCompleteMessages(
            listOf(
                "07E8 0:410C0BB80D50",
                "07E8 1:0580"
            ),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals(1, paddedNoLen.size)
        assertEquals("7E8", paddedNoLen[0].ecuAddress)
        val decodedNoLen = PidCatalog.decodeMultiPidMode01(listOf(0x0C, 0x0D, 0x05), paddedNoLen, 1L)
        assertEquals(750.0, decodedNoLen.first { it.pid == 0x0C }.value, 0.01)
        assertEquals(80.0, decodedNoLen.first { it.pid == 0x0D }.value, 0.01)
        assertEquals(88.0, decodedNoLen.first { it.pid == 0x05 }.value, 0.01)
    }

    private fun Int.hex2(): String = (this and 0xFF).toString(16).uppercase().padStart(2, '0')
}

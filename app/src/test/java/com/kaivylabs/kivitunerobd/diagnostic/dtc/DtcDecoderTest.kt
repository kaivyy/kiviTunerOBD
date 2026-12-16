package com.kaivylabs.kivitunerobd.diagnostic.dtc

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import com.kaivylabs.kivitunerobd.diagnostic.obd.WireFraming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcDecoderTest {

    @Test
    fun exhaustive_all_65536_two_byte_pairs_match_sae_j2012_spec() {
        val systems = charArrayOf('P', 'C', 'B', 'U')
        for (hi in 0..255) {
            for (lo in 0..255) {
                val decoded = DtcDecoder.decodeTwoByteDtc(hi, lo)
                if (hi == 0 && lo == 0) {
                    assertNull(decoded)
                } else {
                    val expected = buildString {
                        append(systems[(hi ushr 6) and 0x03])
                        append(((hi ushr 4) and 0x03).toString())
                        append((hi and 0x0F).toString(16).uppercase())
                        append(((lo ushr 4) and 0x0F).toString(16).uppercase())
                        append((lo and 0x0F).toString(16).uppercase())
                    }
                    assertEquals(expected, decoded)
                }
            }
        }
    }

    @Test
    fun can_nodi_byte_decodes_p0456_not_p0104_and_preserves_multi_ecu_provenance() {
        val canMessages = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 04 43 01 04 56",
                "7E9 04 43 01 07 30"
            ),
            ProtocolFamily.CAN_11BIT
        )
        val records = DtcDecoder.decodeModeResponse(
            messages = canMessages,
            status = DtcStatus.STORED,
            protocolFamily = ProtocolFamily.CAN_11BIT,
            timestampMs = 1000L
        )
        assertEquals(2, records.size)
        assertEquals("P0456", records[0].code)
        assertEquals("7E8", records[0].ecuAddress)
        assertTrue(records[0].isGeneric)
        assertEquals("P0730", records[1].code)
        assertEquals("7E9", records[1].ecuAddress)
    }

    @Test
    fun legacy_countless_and_bare_nodi_heuristic_both_decode_correctly() {
        // Legacy ISO 9141: 48 6B 10 43 01 33 00 00 00 00 + checksum (48+6B+10+43+01+33 = 13A -> 3A)
        val legacyMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("48 6B 10 43 01 33 00 00 00 00 3A"),
            ProtocolFamily.LEGACY
        )
        val legacyCodes = DtcDecoder.decodeModeResponse(
            legacyMsgs, DtcStatus.STORED, ProtocolFamily.LEGACY, 500L
        )
        assertEquals(listOf("P0133"), legacyCodes.map { it.code })

        // Bare CAN with NODI count byte
        val bareCan = IsoTpReassembler.parseAndReassemble(
            listOf("43 01 04 20"),
            ProtocolFamily.UNKNOWN
        )
        val bareCanCodes = DtcDecoder.decodeModeResponse(
            bareCan, DtcStatus.STORED, ProtocolFamily.UNKNOWN, 500L
        )
        assertEquals(listOf("P0420"), bareCanCodes.map { it.code })

        // Bare Legacy without NODI count byte (even count of payload bytes after 43)
        val bareLegacy = IsoTpReassembler.parseAndReassemble(
            listOf("43 01 33 00 00 00 00"),
            ProtocolFamily.UNKNOWN
        )
        val bareLegacyCodes = DtcDecoder.decodeModeResponse(
            bareLegacy, DtcStatus.STORED, ProtocolFamily.UNKNOWN, 500L
        )
        assertEquals(listOf("P0133"), bareLegacyCodes.map { it.code })
    }

    @Test
    fun dtc_catalog_classifies_generic_vs_manufacturer_and_cylinders() {
        assertTrue(DtcCatalog.isGenericCode("P0300"))
        assertFalse(DtcCatalog.isGenericCode("P1456"))
        assertEquals("Cylinder 4 Misfire Detected", DtcCatalog.describe("P0304"))
        assertEquals("Powertrain Manufacturer-Specific", DtcCatalog.classifySubsystem("P1456"))
    }

    @Test
    fun bare_multi_frame_dtc_with_total_count_byte_decodes_all_codes_cleanly() {
        val messages = IsoTpReassembler.parseAndReassemble(
            listOf("430301230456", "4307890000"),
            ProtocolFamily.UNKNOWN
        )
        val decoded = DtcDecoder.decodeModeResponse(
            messages = messages,
            status = DtcStatus.STORED,
            protocolFamily = ProtocolFamily.UNKNOWN,
            timestampMs = 900L
        )
        assertEquals(listOf("P0123", "P0456", "P0789"), decoded.map { it.code })
    }

    @Test
    fun can_nodi_count_ignores_aa_or_55_filler_padding_and_expanded_catalog_describes_codes() {
        val paddedDtcMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 06 43 01 04 56 AA AA"),
            ProtocolFamily.CAN_11BIT
        )
        val decoded = DtcDecoder.decodeModeResponse(
            messages = paddedDtcMsgs,
            status = DtcStatus.STORED,
            protocolFamily = ProtocolFamily.CAN_11BIT,
            timestampMs = 1000L
        )
        assertEquals(listOf("P0456"), decoded.map { it.code })

        val zeroWithPadding = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 06 43 00 AA AA 55 55"),
            ProtocolFamily.CAN_11BIT
        )
        val emptyDecoded = DtcDecoder.decodeModeResponse(
            messages = zeroWithPadding,
            status = DtcStatus.STORED,
            protocolFamily = ProtocolFamily.CAN_11BIT,
            timestampMs = 1000L
        )
        assertTrue(emptyDecoded.isEmpty())

        assertTrue(DtcCatalog.describe("P0351")?.contains("Ignition Coil A") == true)
        assertTrue(DtcCatalog.describe("P0204")?.contains("Cylinder 4 Injector") == true)
        assertTrue(DtcCatalog.describe("C0035") != null)
        assertTrue(DtcCatalog.describe("B0001") != null)
        assertTrue(DtcCatalog.describe("U0100") != null)
    }

    @Test
    fun legacy_kwp2000_count_prefixed_modes_03_07_and_countless_can_decode_cleanly() {
        fun kwpHex(vararg bytes: Int): String {
            val cs = bytes.sum() and 0xFF
            return (bytes.toList() + cs).joinToString(" ") { "%02X".format(it and 0xFF) }
        }

        val kwpZero = IsoTpReassembler.parseAndReassemble(
            listOf(kwpHex(0x82, 0xF1, 0x10, 0x43, 0x00)),
            ProtocolFamily.LEGACY
        )
        assertTrue(DtcDecoder.hasCompleteCodeList(kwpZero.single(), ProtocolFamily.LEGACY))
        assertTrue(DtcDecoder.decodeModeResponse(kwpZero, DtcStatus.STORED, ProtocolFamily.LEGACY, 1L).isEmpty())

        val kwpOneStored = IsoTpReassembler.parseAndReassemble(
            listOf(kwpHex(0x84, 0xF1, 0x10, 0x43, 0x01, 0x01, 0x13)),
            ProtocolFamily.LEGACY
        )
        assertTrue(DtcDecoder.hasCompleteCodeList(kwpOneStored.single(), ProtocolFamily.LEGACY))
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(kwpOneStored, DtcStatus.STORED, ProtocolFamily.LEGACY, 1L).map { it.code }
        )

        val kwpOnePending = IsoTpReassembler.parseAndReassemble(
            listOf(kwpHex(0x84, 0xF1, 0x10, 0x47, 0x01, 0x01, 0x13)),
            ProtocolFamily.LEGACY
        )
        assertTrue(DtcDecoder.hasCompleteCodeList(kwpOnePending.single(), ProtocolFamily.LEGACY))
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(kwpOnePending, DtcStatus.PENDING, ProtocolFamily.LEGACY, 1L).map { it.code }
        )

        val kwpTwoStored = IsoTpReassembler.parseAndReassemble(
            listOf(kwpHex(0x86, 0xF1, 0x10, 0x43, 0x02, 0x01, 0x13, 0x01, 0x02)),
            ProtocolFamily.LEGACY
        )
        assertTrue(DtcDecoder.hasCompleteCodeList(kwpTwoStored.single(), ProtocolFamily.LEGACY))
        assertEquals(
            listOf("P0113", "P0102"),
            DtcDecoder.decodeModeResponse(kwpTwoStored, DtcStatus.STORED, ProtocolFamily.LEGACY, 1L).map { it.code }
        )

        // Non-standard CAN frame without NODI count byte (`7E8 03 43 01 13`)
        val countlessCan = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 03 43 01 13"),
            ProtocolFamily.CAN_11BIT
        )
        assertTrue(DtcDecoder.hasCompleteCodeList(countlessCan.single(), ProtocolFamily.CAN_11BIT))
        assertEquals(
            listOf("P0113"),
            DtcDecoder.decodeModeResponse(countlessCan, DtcStatus.STORED, ProtocolFamily.CAN_11BIT, 1L).map { it.code }
        )

        // Truncated CAN payload claiming 3 codes when only 2 fit must still fail completeness check.
        val truncatedCan = EcuMessage(
            ecuAddress = "7E8",
            payload = byteArrayOf(0x43, 0x03, 0x01, 0x23, 0x04, 0x56),
            framing = WireFraming.ISO_TP_CAN11
        )
        assertFalse(DtcDecoder.hasCompleteCodeList(truncatedCan, ProtocolFamily.CAN_11BIT))

        // Multi-line bare clone responses form a complete group together.
        val bareMulti = IsoTpReassembler.parseAndReassemble(
            listOf("430301230456", "4307890000"),
            ProtocolFamily.UNKNOWN
        )
        assertTrue(DtcDecoder.hasCompleteBareGroup(bareMulti, 0x43, ProtocolFamily.UNKNOWN))
    }
}

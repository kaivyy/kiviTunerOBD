package com.kaivylabs.kivitunerobd.diagnostic.dtc

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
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
}

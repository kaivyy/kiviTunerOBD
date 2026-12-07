package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameDecoder
import com.kaivylabs.kivitunerobd.diagnostic.vehicle_info.VehicleInfoDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreezeFrameAndVehicleInfoTest {

    @Test
    fun freeze_frame_decodes_trigger_dtc_and_parameter_with_frame_echo_byte() {
        val dtcMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 05 42 02 00 03 00"),
            ProtocolFamily.CAN_11BIT
        )
        val trigger = FreezeFrameDecoder.decodeTriggerDtc(dtcMsgs, expectedFrame = 0)
        assertEquals("7E8" to "P0300", trigger)

        // Mode 02 echoes 42 0C 00 before RPM bytes 1A F8 -> 6904 / 4 = 1726.0 RPM
        val rpmMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 05 42 0C 00 1A F8"),
            ProtocolFamily.CAN_11BIT
        )
        val readings = FreezeFrameDecoder.decodePid(0x0C, expectedFrame = 0, rpmMsgs, timestampMs = 1L)
        assertEquals(1, readings.size)
        assertEquals(1726.0, readings[0].value, 0.001)
    }

    @Test
    fun mode05_and_mode06_decode_signed_and_unsigned_limits() {
        val mode05Msgs = IsoTpReassembler.parseAndReassemble(
            // 48+6B+10+45+01+01+5A+32+82 = 0x218 -> checksum 18
            listOf("48 6B 10 45 01 01 5A 32 82 18"),
            ProtocolFamily.LEGACY
        )
        val o2 = Mode05Decoder.decode(mode05Msgs)
        assertEquals(1, o2.size)
        assertEquals(0.45, o2[0].value, 0.001)
        assertEquals(true, o2[0].passed)

        // Mode 06: 46 | MID=21 TID=01 UAS=0B (mV->V*0.001) val=0x0C80 (3.200V) min=0x09C4 (2.500V) max=0x1194 (4.500V)
        val mode06Pass = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 10 0B 46 21 01 0B 0C 80", "7E8 21 09 C4 11 94 AA AA AA"),
            ProtocolFamily.CAN_11BIT
        )
        val passTests = Mode06Decoder.decode(mode06Pass)
        assertEquals(1, passTests.size)
        assertTrue(passTests[0].passed)
        assertEquals(3.2, passTests[0].value, 0.001)

        // Signed UAS 0x81 (counts): val=-5 (0xFFFB), min=0 (0x0000), max=10 (0x000A) -> FAIL
        val mode06Fail = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 10 0B 46 A1 02 81 FF FB", "7E8 21 00 00 00 0A AA AA AA"),
            ProtocolFamily.CAN_11BIT
        )
        val failTests = Mode06Decoder.decode(mode06Fail)
        assertEquals(1, failTests.size)
        assertFalse(failTests[0].passed)
        assertEquals(-5.0, failTests[0].value, 0.001)
    }

    @Test
    fun mode09_decodes_vin_calid_cvn_and_ecu_name() {
        val vinMsgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 10 14 49 02 01 4A 54 44",
                "7E8 21 4B 4E 33 44 55 35 41",
                "7E8 22 30 31 32 33 34 35 36"
            ),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals("7E8" to "JTDKN3DU5A0123456", VehicleInfoDecoder.decodeVin(vinMsgs))

        val cvnMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 07 49 06 01 A1 B2 C3 D4"),
            ProtocolFamily.CAN_11BIT
        )
        val cvns = VehicleInfoDecoder.decodeCvns(cvnMsgs)
        assertEquals(1, cvns.size)
        assertEquals(listOf("A1B2C3D4"), cvns[0].values)

        val calMsgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 10 13 49 04 01 38 39 36",
                "7E8 21 36 33 30 56 31 32 30",
                "7E8 22 30 30 30 30 30 30 AA"
            ),
            ProtocolFamily.CAN_11BIT
        )
        val cals = VehicleInfoDecoder.decodeCalibrationIds(calMsgs)
        assertNotNull(cals.firstOrNull())
        assertEquals(listOf("896630V120000000"), cals[0].values)

        // Legacy ISO 9141 5-frame Mode 0902 (out-of-order frames sorted by frameIndex 01..05)
        fun legacyWithSum(hexBody: String): String {
            val sum = hexBody.split(' ').sumOf { it.toInt(16) } and 0xFF
            return "$hexBody ${sum.toString(16).uppercase().padStart(2, '0')}"
        }
        val legacyVinMsgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                legacyWithSum("48 6B 10 49 02 03 33 44 55 35"),
                legacyWithSum("48 6B 10 49 02 01 00 00 00 4A"),
                legacyWithSum("48 6B 10 49 02 05 33 34 35 36"),
                legacyWithSum("48 6B 10 49 02 02 54 44 4B 4E"),
                legacyWithSum("48 6B 10 49 02 04 41 30 31 32")
            ),
            ProtocolFamily.LEGACY
        )
        assertEquals("10" to "JTDKN3DU5A0123456", VehicleInfoDecoder.decodeVin(legacyVinMsgs))
    }

    @Test
    fun mode06_corrected_uas_mids_legacy_and_mode09_ipt_standards_decode_cleanly() {
        // UAS 0x1E (lambda), 0x1F (A/F), 0x22 (Hz), 0x2F (%), MID 0xB0 (PM Filter Bank 1)
        val canMode06Msgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 10 13 46 B0 01 1F 01 00",
                "7E8 21 00 80 02 00 B0 02 1E",
                "7E8 22 13 88 00 00 27 10 AA"
            ),
            ProtocolFamily.CAN_11BIT
        )
        val canTests = Mode06Decoder.decode(canMode06Msgs)
        assertEquals(2, canTests.size)
        assertEquals("PM Filter Monitor Bank 1", canTests[0].midName)
        assertEquals("Rich to lean sensor threshold voltage", canTests[0].tidName)
        assertEquals("A/F", canTests[0].unit)
        assertEquals(12.8, canTests[0].value, 0.01)
        assertEquals("lambda", canTests[1].unit)

        // Legacy 6-byte non-CAN Mode 06: 46 | TID=02 CID=85 (max limit comp 5) val=0x0064 (100) max=0x00C8 (200) -> PASS
        val legacyMode06Msgs = IsoTpReassembler.parseAndReassemble(
            listOf("46 02 85 00 64 00 C8"),
            ProtocolFamily.LEGACY
        )
        val legacyTests = Mode06Decoder.decodeLegacy(legacyMode06Msgs)
        assertEquals(1, legacyTests.size)
        assertTrue(legacyTests[0].passed)
        assertEquals(100.0, legacyTests[0].value, 0.001)

        // VIN with trailing padding ASCII characters after valid 17-char VIN
        val paddedVinMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("49 02 01 31 4D 38 47 44 4D 39 41 58 4B 50 30 34 32 37 38 38 58 58"),
            ProtocolFamily.CAN_11BIT
        )
        assertEquals("DEFAULT" to "1M8GDM9AXKP042788", VehicleInfoDecoder.decodeVin(paddedVinMsgs))

        // Mode 011C (OBD Standard) & 0151 (Fuel Type)
        val stdMsgs = IsoTpReassembler.parseAndReassemble(listOf("7E8 03 41 1C 06"), ProtocolFamily.CAN_11BIT)
        assertEquals("EOBD (Europe)", VehicleInfoDecoder.decodeObdStandard(stdMsgs))
        val fuelMsgs = IsoTpReassembler.parseAndReassemble(listOf("7E8 03 41 51 04"), ProtocolFamily.CAN_11BIT)
        assertEquals("Diesel", VehicleInfoDecoder.decodeFuelType(fuelMsgs))

        // Mode 0908 Spark IPT counters
        val iptMsgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 10 0B 49 08 01 00 20 00 40", "7E8 21 00 10 00 18 AA AA AA"),
            ProtocolFamily.CAN_11BIT
        )
        val ipt = VehicleInfoDecoder.decodeInUsePerformanceTracking(iptMsgs, infoType = 0x08)
        assertEquals(4, ipt.size)
        assertEquals("OBDCOND" to 32, ipt[0].label to ipt[0].count)
        assertEquals("IGNCNTR" to 64, ipt[1].label to ipt[1].count)
        assertEquals("CATCOMP1" to 16, ipt[2].label to ipt[2].count)
        assertEquals("CATCOND1" to 24, ipt[3].label to ipt[3].count)
    }
}

package com.kaivylabs.kivitunerobd.diagnostic.readiness

import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessDecoderTest {

    @Test
    fun spark_ignition_0101_decodes_mil_dtc_count_continuous_and_non_continuous_bits() {
        // A=0x82 (MIL ON, 2 DTCs)
        // B=0x27 (Spark bit3=0; Misfire/Fuel/Comp supported=0b111; Fuel incomplete bit5=1 -> Ready, Incomplete, Ready)
        // C=0x65 (Catalyst[0], Evap[2], O2[5], O2Htr[6] supported)
        // D=0x20 (O2[5] incomplete; others ready)
        val msgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 06 41 01 82 27 65 20"),
            ProtocolFamily.CAN_11BIT
        )
        val report = ReadinessDecoder.decode(msgs, expectedPid = 0x01)
        assertNotNull(report)
        report!!
        assertTrue(report.milOn)
        assertEquals(2, report.confirmedDtcCount)
        assertEquals(IgnitionType.SPARK, report.ignitionType)
        assertFalse(report.isThisDriveCycle)

        val byName = report.monitors.associateBy { it.name }
        assertEquals(MonitorState.READY, byName["Misfire"]?.state)
        assertEquals(MonitorState.INCOMPLETE, byName["Fuel System"]?.state)
        assertEquals(MonitorState.READY, byName["Comprehensive Component"]?.state)
        assertEquals(MonitorState.READY, byName["Catalyst"]?.state)
        assertEquals(MonitorState.UNSUPPORTED, byName["Heated Catalyst"]?.state)
        assertEquals(MonitorState.READY, byName["Evaporative System"]?.state)
        assertEquals(MonitorState.INCOMPLETE, byName["Oxygen Sensor"]?.state)
        assertEquals(MonitorState.READY, byName["Oxygen Sensor Heater"]?.state)
        assertEquals(5, report.readyCount)
        assertEquals(7, report.totalSupportedCount)
    }

    @Test
    fun compression_ignition_diesel_bit3_switches_monitor_names_without_crashing() {
        // A=0x00, B=0x0F (Diesel bit3=1, all 3 continuous ready), C=0xEB (NMHC, NOx, Boost, EGS, PM, EGR), D=0x40 (PM incomplete)
        val msgs = IsoTpReassembler.parseAndReassemble(
            listOf("7E8 06 41 41 00 0F EB 40"),
            ProtocolFamily.CAN_11BIT
        )
        val report = ReadinessDecoder.decode(msgs, expectedPid = 0x41)
        assertNotNull(report)
        report!!
        assertEquals(IgnitionType.COMPRESSION, report.ignitionType)
        assertTrue(report.isThisDriveCycle)
        val byName = report.monitors.associateBy { it.name }
        assertEquals(MonitorState.READY, byName["NMHC Catalyst"]?.state)
        assertEquals(MonitorState.READY, byName["Boost Pressure"]?.state)
        assertEquals(MonitorState.INCOMPLETE, byName["PM Filter Monitor"]?.state)
    }
}

package com.kaivylabs.kivitunerobd.diagnostic.pid

import com.kaivylabs.kivitunerobd.core.model.AirFuelUnit
import com.kaivylabs.kivitunerobd.core.model.PressureUnit
import com.kaivylabs.kivitunerobd.core.model.SpeedUnit
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.obd.IsoTpReassembler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PidCatalogTest {

    @Test
    fun core_mode01_pids_decode_with_exact_sae_j1979_formulas() {
        assertEquals(750.0, decodeSingle(0x0C, "7E8 04 41 0C 0B B8"), 0.001)
        assertEquals(80.0, decodeSingle(0x0D, "7E8 03 41 0D 50"), 0.001)
        assertEquals(88.0, decodeSingle(0x05, "7E8 03 41 05 80"), 0.001)
        assertEquals(34.0, decodeSingle(0x0F, "7E8 03 41 0F 4A"), 0.001)
        assertEquals(32.0, decodeSingle(0x0B, "7E8 03 41 0B 20"), 0.001)
        assertEquals(2.8, decodeSingle(0x10, "7E8 04 41 10 01 18"), 0.001)
        assertEquals(10.980, decodeSingle(0x11, "7E8 03 41 11 1C"), 0.01)
        assertEquals(-2.34375, decodeSingle(0x06, "7E8 03 41 06 7D"), 0.001)
        assertEquals(3.125, decodeSingle(0x07, "7E8 03 41 07 84"), 0.001)
        assertEquals(50.196, decodeSingle(0x04, "7E8 03 41 04 80"), 0.01)
        assertEquals(14.2, decodeSingle(0x42, "7E8 04 41 42 37 78"), 0.001)
    }

    @Test
    fun previously_buggy_reference_pids_decode_accurately() {
        // 0132 EVAP vapor pressure must be signed 16-bit / 4.0 (-16 / 4 = -4.0 Pa)
        assertEquals(-4.0, decodeSingle(0x32, "7E8 04 41 32 FF F0"), 0.001)
        // 014D / 014E are minutes, not hours
        assertEquals(125.0, decodeSingle(0x4D, "7E8 04 41 4D 00 7D"), 0.001)
        // 0150 max MAF is A * 10 g/s
        assertEquals(2000.0, decodeSingle(0x50, "7E8 06 41 50 C8 00 00 00"), 0.001)
        // 0161 & 018E torque are A - 125
        assertEquals(25.0, decodeSingle(0x61, "7E8 03 41 61 96"), 0.001)
        assertEquals(-10.0, decodeSingle(0x8E, "7E8 03 41 8E 73"), 0.001)
        // 01A6 32-bit odometer / 10
        assertEquals(100000.0, decodeSingle(0xA6, "7E8 06 41 A6 00 0F 42 40"), 0.001)
    }

    @Test
    fun multi_pid_can_response_and_unit_converter_work_accurately() {
        // 8-byte multi-PID payload requires ISO-TP First Frame + Consecutive Frame
        val msgs = IsoTpReassembler.parseAndReassemble(
            listOf(
                "7E8 10 08 41 0C 0B B8 0D 50",
                "7E8 21 05 80 AA AA AA AA AA"
            ),
            ProtocolFamily.CAN_11BIT
        )
        val readings = PidCatalog.decodeMultiPidMode01(listOf(0x0C, 0x0D, 0x05), msgs, timestampMs = 42L)
        assertEquals(3, readings.size)
        assertEquals(750.0, readings[0].value, 0.001)
        assertEquals(80.0, readings[1].value, 0.001)
        assertEquals(88.0, readings[2].value, 0.001)

        val imperial = UnitPreferences(
            speed = SpeedUnit.MPH,
            temperature = TemperatureUnit.FAHRENHEIT,
            pressure = PressureUnit.PSI
        )
        val (mph, mphUnit) = UnitConverter.convert(100.0, UnitKind.SPEED_KMH, imperial)
        assertEquals(62.137, mph, 0.01)
        assertEquals("mph", mphUnit)

        val (degF, fUnit) = UnitConverter.convert(100.0, UnitKind.TEMP_C, imperial)
        assertEquals(212.0, degF, 0.001)
        assertEquals("°F", fUnit)

        val (psi, psiUnit) = UnitConverter.convert(100.0, UnitKind.PRESSURE_KPA, imperial)
        assertEquals(14.504, psi, 0.01)
        assertEquals("psi", psiUnit)
    }

    @Test
    fun short_or_mismatched_pid_payload_returns_empty_safely() {
        val msgs = IsoTpReassembler.parseAndReassemble(listOf("7E8 02 41 0C"), ProtocolFamily.CAN_11BIT)
        assertTrue(PidCatalog.decodeMode01(0x0C, msgs, 0L).isEmpty())
    }

    @Test
    fun expanded_mode01_wideband_evap_hybrid_and_injection_pids_decode_accurately() {
        // 0124 Wideband O2 Sensor 1 Lambda: 80 00 80 00 -> 1.000 lambda
        assertEquals(1.0, decodeSingle(0x24, "7E8 06 41 24 80 00 80 00"), 0.001)
        // 0134 Wideband O2 Sensor 1 Current: 80 00 80 80 -> 0.50 mA
        assertEquals(0.5, decodeSingle(0x34, "7E8 06 41 34 80 00 80 80"), 0.001)
        // 014C Commanded TAC: FF -> 100.0%
        assertEquals(100.0, decodeSingle(0x4C, "7E8 03 41 4C FF"), 0.01)
        // 0153 Absolute EVAP pressure: 01 90 -> 400 / 200 = 2.0 kPa
        assertEquals(2.0, decodeSingle(0x53, "7E8 04 41 53 01 90"), 0.001)
        // 0154 Signed EVAP pressure: FF F6 -> -10.0 Pa
        assertEquals(-10.0, decodeSingle(0x54, "7E8 04 41 54 FF F6"), 0.001)
        // 0159 Fuel Rail Absolute Pressure: 01 F4 -> 5000.0 kPa
        assertEquals(5000.0, decodeSingle(0x59, "7E8 04 41 59 01 F4"), 0.001)
        // 015B Hybrid Battery Remaining Life: CC -> 80.0%
        assertEquals(80.0, decodeSingle(0x5B, "7E8 03 41 5B CC"), 0.5)
        // 015D Fuel Injection Timing: 69 00 -> 0.0 deg
        assertEquals(0.0, decodeSingle(0x5D, "7E8 04 41 5D 69 00"), 0.01)

        // Default AFR unit converts equivalence ratio lambda (1.0 -> 14.7 AFR, 0.85 -> 12.495 AFR)
        val (afrVal, afrUnit) = UnitConverter.convert(1.0, UnitKind.LAMBDA, UnitPreferences())
        assertEquals(14.7, afrVal, 0.001)
        assertEquals("AFR", afrUnit)

        val (lambdaVal, lambdaUnit) = UnitConverter.convert(
            0.85,
            UnitKind.LAMBDA,
            UnitPreferences(airFuel = AirFuelUnit.LAMBDA)
        )
        assertEquals(0.85, lambdaVal, 0.001)
        assertEquals("lambda", lambdaUnit)
    }

    private fun decodeSingle(pid: Int, rawLine: String): Double {
        val msgs = IsoTpReassembler.parseAndReassemble(listOf(rawLine), ProtocolFamily.CAN_11BIT)
        val readings = PidCatalog.decodeMode01(pid, msgs, timestampMs = 100L)
        assertEquals(1, readings.size)
        return readings[0].value
    }
}

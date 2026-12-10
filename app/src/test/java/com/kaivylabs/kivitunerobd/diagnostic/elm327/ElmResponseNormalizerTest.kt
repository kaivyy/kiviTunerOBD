package com.kaivylabs.kivitunerobd.diagnostic.elm327

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElmResponseNormalizerTest {

    @Test
    fun strips_echo_searching_bus_init_ok_and_plus_banners() {
        val raw = "0100\r+CONNECTING<<AA:BB:CC\rSEARCHING...\rBUS INIT: ...OK\r7E8 06 41 00 BE 3E B8 13\r\r>"
        val lines = ElmResponseNormalizer.normalizeLines(raw, sentCommand = "0100")
        assertEquals(listOf("7E8 06 41 00 BE 3E B8 13"), lines)
        assertTrue(ElmResponseNormalizer.hasVehicleHexData(lines))
    }

    @Test
    fun classifies_bus_init_error_unable_to_connect_and_no_data() {
        val noData = ElmResponseNormalizer.classifyAdapterError(listOf("NO DATA"), "NO DATA\r>")
        assertTrue(noData is ObdOutcome.NoData)

        val truncatedClone = ElmResponseNormalizer.classifyAdapterError(listOf("NABLETO CONNECT"), "NABLETO CONNECT")
        assertTrue(truncatedClone is ObdOutcome.VehicleUnreachable)

        val busInitErr = ElmResponseNormalizer.classifyAdapterError(listOf("BUS INIT: ...ERROR"), "BUS INIT: ...ERROR")
        assertTrue(busInitErr is ObdOutcome.AdapterError)
    }

    @Test
    fun parses_atrv_voltage_and_rejects_text_noise() {
        assertEquals(14.2, ElmResponseNormalizer.parseVoltage("ATRV\r14.2V\r>") ?: -1.0, 0.001)
        assertEquals(8.4, ElmResponseNormalizer.parseVoltage("8.4 v\r>") ?: -1.0, 0.001)
        assertNull(ElmResponseNormalizer.parseVoltage("?\r>"))
        assertFalse(ElmResponseNormalizer.hasVehicleHexData(listOf("SEARCHING...", "NO DATA")))
    }

    @Test
    fun atdpn_strips_auto_prefix_and_maps_protocols() {
        assertEquals(ObdProtocol.ISO_15765_4_CAN_11BIT_500K, ObdProtocol.fromAtdpn("A6"))
        assertEquals(ObdProtocol.ISO_15765_4_CAN_29BIT_500K, ObdProtocol.fromAtdpn("7"))
        assertEquals(ObdProtocol.SAE_J1939_CAN, ObdProtocol.fromAtdpn("AA"))
        assertEquals(ObdProtocol.SAE_J1939_CAN, ObdProtocol.fromAtdpn("A"))
        assertEquals(ObdProtocol.ISO_14230_4_KWP_FAST, ObdProtocol.fromAtdpn("A5"))
        assertEquals(ObdProtocol.AUTO, ObdProtocol.fromAtdpn("?"))
        assertEquals(ObdProtocol.AUTO, ObdProtocol.fromAtdpn("AUTO"))
        assertEquals(ObdProtocol.AUTO, ObdProtocol.fromAtdpn("AUTO, ISO 14230-4 (KWP FAST)"))
    }

    @Test
    fun mixed_multi_ecu_no_data_preserves_valid_hex_while_fatal_errors_still_fail() {
        val mixedLines = listOf("7E8 04 41 0C 0B B8", "NO DATA")
        assertNull(ElmResponseNormalizer.classifyAdapterError(mixedLines, mixedLines.joinToString("\r")))

        assertTrue(ElmResponseNormalizer.hasVehicleHexData(listOf("4100BE3EA817AA")))
        assertTrue(ElmResponseNormalizer.hasVehicleHexData(listOf("1:49020130313233")))

        val fatalLines = listOf("7E8 04 41 0C 0B B8", "<DATA ERROR")
        val fatalErr = ElmResponseNormalizer.classifyAdapterError(fatalLines, fatalLines.joinToString("\r"))
        assertTrue(fatalErr is ObdOutcome.AdapterError)
    }
}

package com.kaivylabs.kivitunerobd.transport

import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportSettingsTest {

    @Test
    fun `usb otg settings round-trip preserves mode raw profile and baud`() {
        val cases = listOf(
            UsbOtgSettings(
                rawMode = false,
                rawProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
                preferredBaud = null
            ),
            UsbOtgSettings(
                rawMode = false,
                rawProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
                preferredBaud = 38400
            ),
            UsbOtgSettings(
                rawMode = true,
                rawProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
                preferredBaud = 8192
            ),
            UsbOtgSettings(
                rawMode = true,
                rawProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
                preferredBaud = 10400
            ),
            UsbOtgSettings(
                rawMode = true,
                rawProfile = VehicleProtocolProfile.RAW_KLINE_DIRECT,
                preferredBaud = 9600
            )
        )

        cases.forEach { original ->
            val encoded = original.encode()
            val decoded = UsbOtgSettings.decode(encoded)
            assertEquals("Round-trip mismatch for $encoded", original, decoded)
        }
    }

    @Test
    fun `usb otg settings decode handles null malformed and out-of-range inputs`() {
        val defaultElm = UsbOtgSettings.decode(null, VehicleProtocolProfile.OBD2_AUTO)
        assertFalse(defaultElm.rawMode)
        assertNull(defaultElm.preferredBaud)

        val defaultAldl = UsbOtgSettings.decode("", VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER)
        assertTrue(defaultAldl.rawMode)
        assertEquals(VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER, defaultAldl.rawProfile)
        assertEquals(8192, defaultAldl.preferredBaud)

        val malformed = UsbOtgSettings.decode("bad_flag|UNKNOWN|99999999", VehicleProtocolProfile.OBD2_AUTO)
        assertEquals(defaultElm, malformed)

        val invalidBaud = UsbOtgSettings.decode("0|OBD2_AUTO|99999999", VehicleProtocolProfile.OBD2_AUTO)
        assertFalse(invalidBaud.rawMode)
        assertEquals(VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER, invalidBaud.rawProfile)
        assertNull(invalidBaud.preferredBaud)
    }

    @Test
    fun `usb otg settings sync preserves elm baud while switching raw profiles cleanly`() {
        val elmWith38400 = UsbOtgSettings(
            rawMode = false,
            rawProfile = VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
            preferredBaud = 38400
        )

        val afterJobd = elmWith38400.syncedWithProfile(VehicleProtocolProfile.JOBD_TOYOTA_DAIHATSU_KLINE)
        assertEquals(elmWith38400, afterJobd)

        val afterAldl = afterJobd.syncedWithProfile(VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER)
        assertTrue(afterAldl.rawMode)
        assertEquals(VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER, afterAldl.rawProfile)
        assertEquals(8192, afterAldl.preferredBaud)

        val afterKline = afterAldl.syncedWithProfile(VehicleProtocolProfile.RAW_KLINE_DIRECT)
        assertTrue(afterKline.rawMode)
        assertEquals(VehicleProtocolProfile.RAW_KLINE_DIRECT, afterKline.rawProfile)
        assertEquals(10400, afterKline.preferredBaud)

        val backToElm = afterKline.syncedWithProfile(VehicleProtocolProfile.OBD2_AUTO)
        assertFalse(backToElm.rawMode)
        assertNull(backToElm.preferredBaud)
    }

    @Test
    fun `wifi endpoint settings round-trip fallback and profile sync behave deterministically`() {
        val customWifi = WifiEndpointSettings(
            useDoipMode = false,
            host = "192.168.4.1",
            port = "35001",
            ecuLogicalHex = "1000"
        )
        assertEquals(customWifi, WifiEndpointSettings.decode(customWifi.encode()))

        val customDoip = WifiEndpointSettings(
            useDoipMode = true,
            host = "10.0.0.25",
            port = "13400",
            ecuLogicalHex = "17A0"
        )
        assertEquals(customDoip, WifiEndpointSettings.decode(customDoip.encode()))

        val fallback = WifiEndpointSettings.decode("broken", VehicleProtocolProfile.DOIP_ETHERNET_UDS)
        assertTrue(fallback.useDoipMode)
        assertEquals(WifiEndpointSettings.DEFAULT_HOST, fallback.host)
        assertEquals(WifiEndpointSettings.DEFAULT_DOIP_PORT, fallback.port)

        val blankFields = WifiEndpointSettings.decode("0| | |", VehicleProtocolProfile.OBD2_AUTO)
        assertEquals(WifiEndpointSettings.DEFAULT_HOST, blankFields.host)
        assertEquals(WifiEndpointSettings.DEFAULT_ELM_PORT, blankFields.port)
        assertEquals(WifiEndpointSettings.DEFAULT_ECU_HEX, blankFields.ecuLogicalHex)

        val switchedToDoip = customWifi.syncedWithProfile(VehicleProtocolProfile.DOIP_ETHERNET_UDS)
        assertTrue(switchedToDoip.useDoipMode)
        assertEquals(WifiEndpointSettings.DEFAULT_DOIP_PORT, switchedToDoip.port)
        assertEquals("192.168.4.1", switchedToDoip.host)

        val switchedToElm = switchedToDoip.syncedWithProfile(VehicleProtocolProfile.OBD2_AUTO)
        assertFalse(switchedToElm.useDoipMode)
        assertEquals(WifiEndpointSettings.DEFAULT_ELM_PORT, switchedToElm.port)
    }
}

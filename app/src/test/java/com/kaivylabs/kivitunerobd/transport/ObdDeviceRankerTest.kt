package com.kaivylabs.kivitunerobd.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdDeviceRankerTest {

    @Test
    fun detects_obd_names_and_ranks_likely_paired_and_strongest_rssi_first() {
        assertTrue(ObdDeviceRanker.isLikelyObdName("Veepeak OBDCheck BLE"))
        assertTrue(ObdDeviceRanker.isLikelyObdName("OBDLink MX+"))
        assertFalse(ObdDeviceRanker.isLikelyObdName("Living Room Speaker"))

        val devices = listOf(
            AdapterDevice("1", "Headphones", "00:00:00:00:00:01", TransportType.BLE, rssi = -40, isPaired = true, isLikelyObd = false),
            AdapterDevice("2", "Vgate iCar Pro", "00:00:00:00:00:02", TransportType.BLE, rssi = -75, isPaired = false, isLikelyObd = true),
            AdapterDevice("3", "OBDII Adapter", "00:00:00:00:00:03", TransportType.BLUETOOTH_CLASSIC, rssi = -60, isPaired = true, isLikelyObd = true),
            AdapterDevice("4", "Veepeak BLE+", "00:00:00:00:00:04", TransportType.BLE, rssi = -55, isPaired = false, isLikelyObd = true)
        )

        val ranked = ObdDeviceRanker.rank(devices)
        assertEquals(listOf("3", "4", "2", "1"), ranked.map { it.id })
    }
}

package com.kaivylabs.kivitunerobd.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleGattProfileTest {

    @Test
    fun selects_nordic_and_telit_with_correct_rx_tx_polarities() {
        val nordic = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
                    characteristics = listOf(
                        DiscoveredGattChar("6e400002-b5a3-f393-e0a9-e50e24dcca9e", canNotify = false, canIndicate = false, canWrite = true, canWriteNoResponse = true),
                        DiscoveredGattChar("6e400003-b5a3-f393-e0a9-e50e24dcca9e", canNotify = true, canIndicate = false, canWrite = false, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNotNull(nordic)
        assertEquals("6e400003-b5a3-f393-e0a9-e50e24dcca9e", nordic!!.notifyUuid)
        assertEquals("6e400002-b5a3-f393-e0a9-e50e24dcca9e", nordic.writeUuid)

        val telit = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "0000fefb-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("00000001-0000-1000-8000-008025000000", canNotify = false, canIndicate = false, canWrite = false, canWriteNoResponse = true),
                        DiscoveredGattChar("00000002-0000-1000-8000-008025000000", canNotify = true, canIndicate = false, canWrite = false, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNotNull(telit)
        assertEquals("00000002-0000-1000-8000-008025000000", telit!!.notifyUuid)
        assertEquals("00000001-0000-1000-8000-008025000000", telit.writeUuid)
        assertTrue(telit.preferWriteNoResponse)
    }

    @Test
    fun selects_veepeak_hm10_vgate_issc_microchip_and_ignores_standard_services_in_fallback() {
        val standardOnly = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "00001801-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("00002a05-0000-1000-8000-00805f9b34fb", canNotify = false, canIndicate = true, canWrite = true, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNull(standardOnly)

        val customVendor = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "00001800-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("00002a00-0000-1000-8000-00805f9b34fb", canNotify = true, canIndicate = false, canWrite = true, canWriteNoResponse = false)
                    )
                ),
                DiscoveredGattService(
                    uuid = "0000ffe5-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("0000ffe9-0000-1000-8000-00805f9b34fb", canNotify = false, canIndicate = true, canWrite = true, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNotNull(customVendor)
        assertEquals("0000ffe5-0000-1000-8000-00805f9b34fb", customVendor!!.serviceUuid)
        assertTrue(customVendor.useIndication)
        assertFalse(customVendor.preferWriteNoResponse)
    }

    @Test
    fun chunks_payloads_into_20_byte_segments() {
        val payload = ByteArray(45) { it.toByte() }
        val chunks = BleGattProfile.chunkPayload(payload, maxChunkSize = 20)
        assertEquals(3, chunks.size)
        assertEquals(20, chunks[0].size)
        assertEquals(20, chunks[1].size)
        assertEquals(5, chunks[2].size)
    }

    @Test
    fun matches_split_ffe0_and_ff00_elm327_profiles() {
        val ff00 = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "0000ff00-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("0000ff01-0000-1000-8000-00805f9b34fb", canNotify = true, canIndicate = false, canWrite = false, canWriteNoResponse = false),
                        DiscoveredGattChar("0000ff02-0000-1000-8000-00805f9b34fb", canNotify = false, canIndicate = false, canWrite = true, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNotNull(ff00)
        assertEquals("Generic FF00", ff00!!.profileName)

        val splitFfe0 = BleGattProfile.selectBestEndpoints(
            listOf(
                DiscoveredGattService(
                    uuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
                    characteristics = listOf(
                        DiscoveredGattChar("0000ffe1-0000-1000-8000-00805f9b34fb", canNotify = true, canIndicate = false, canWrite = false, canWriteNoResponse = false),
                        DiscoveredGattChar("0000ffe2-0000-1000-8000-00805f9b34fb", canNotify = false, canIndicate = false, canWrite = true, canWriteNoResponse = false)
                    )
                )
            )
        )
        assertNotNull(splitFfe0)
        assertEquals("HM-10 Dual Char FFE0", splitFfe0!!.profileName)
        assertEquals("0000ffe2-0000-1000-8000-00805f9b34fb", splitFfe0.writeUuid)
    }
}

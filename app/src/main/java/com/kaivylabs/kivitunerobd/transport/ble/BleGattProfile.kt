package com.kaivylabs.kivitunerobd.transport.ble

data class GattProfileSpec(
    val name: String,
    val serviceUuid: String,
    val notifyUuid: String,
    val writeUuid: String
)

data class DiscoveredGattChar(
    val uuid: String,
    val canNotify: Boolean,
    val canIndicate: Boolean,
    val canWrite: Boolean,
    val canWriteNoResponse: Boolean
)

data class DiscoveredGattService(
    val uuid: String,
    val characteristics: List<DiscoveredGattChar>
)

data class SelectedGattEndpoints(
    val profileName: String,
    val serviceUuid: String,
    val notifyUuid: String,
    val writeUuid: String,
    val useIndication: Boolean,
    val preferWriteNoResponse: Boolean
)

/**
 * Pure-Kotlin BLE GATT profile matcher and 20-byte write chunker for ELM327 BLE adapters.
 * Supports Veepeak, HM-10/CC254x, Vgate iCar Pro, ISSC/OBDLink MX+, Nordic UART, Microchip IS187x,
 * Telit TIO, plus non-standard UART fallback.
 */
object BleGattProfile {

    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    private val excludedStandardServices = setOf(
        "00001800-0000-1000-8000-00805f9b34fb", // Generic Access
        "00001801-0000-1000-8000-00805f9b34fb", // Generic Attribute
        "0000180a-0000-1000-8000-00805f9b34fb", // Device Information
        "0000180f-0000-1000-8000-00805f9b34fb"  // Battery Service
    )

    val knownProfiles: List<GattProfileSpec> = listOf(
        GattProfileSpec(
            name = "Veepeak / Generic FFF0",
            serviceUuid = "0000fff0-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000fff1-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000fff2-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "Generic FFF0 Alt",
            serviceUuid = "0000fff0-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000fff4-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000fff2-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "HM-10 / CC254x FFE0",
            serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000ffe1-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "HM-10 Dual Char FFE0",
            serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000ffe2-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "Generic FFE5",
            serviceUuid = "0000ffe5-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000ffe9-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000ffe9-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "Generic FF00",
            serviceUuid = "0000ff00-0000-1000-8000-00805f9b34fb",
            notifyUuid = "0000ff01-0000-1000-8000-00805f9b34fb",
            writeUuid = "0000ff02-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "Vgate iCar Pro / VLink 18F0",
            serviceUuid = "000018f0-0000-1000-8000-00805f9b34fb",
            notifyUuid = "00002af0-0000-1000-8000-00805f9b34fb",
            writeUuid = "00002af1-0000-1000-8000-00805f9b34fb"
        ),
        GattProfileSpec(
            name = "ISSC / OBDLink MX+ Transparent UART",
            serviceUuid = "e7810a71-73ae-499d-8c15-faa9aef0c3f2",
            notifyUuid = "bef8d6c9-9c21-4c9e-b632-bd58c1009f9f",
            writeUuid = "bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"
        ),
        GattProfileSpec(
            name = "Nordic UART (NUS)",
            serviceUuid = "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
            notifyUuid = "6e400003-b5a3-f393-e0a9-e50e24dcca9e",
            writeUuid = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
        ),
        GattProfileSpec(
            name = "Microchip IS187x Transparent UART",
            serviceUuid = "49535343-fe7d-4ae5-8fa9-9fafd205e455",
            notifyUuid = "49535343-1e4d-4bd9-ba61-23c647249616",
            writeUuid = "49535343-8841-43f4-a8d4-ecbe34729bb3"
        ),
        GattProfileSpec(
            name = "Telit TIO",
            serviceUuid = "0000fefb-0000-1000-8000-00805f9b34fb",
            notifyUuid = "00000002-0000-1000-8000-008025000000",
            writeUuid = "00000001-0000-1000-8000-008025000000"
        )
    )

    val knownServiceUuids: Set<String> = knownProfiles.map { it.serviceUuid }.toSet()

    fun isKnownServiceUuid(uuid: String): Boolean =
        uuid.lowercase() in knownServiceUuids

    fun selectBestEndpoints(services: List<DiscoveredGattService>): SelectedGattEndpoints? {
        for (profile in knownProfiles) {
            val svc = services.firstOrNull { it.uuid.equals(profile.serviceUuid, ignoreCase = true) }
                ?: continue
            val notifyChar = svc.characteristics.firstOrNull {
                it.uuid.equals(profile.notifyUuid, ignoreCase = true) && (it.canNotify || it.canIndicate)
            }
            val writeChar = svc.characteristics.firstOrNull {
                it.uuid.equals(profile.writeUuid, ignoreCase = true) && (it.canWrite || it.canWriteNoResponse)
            }
            if (notifyChar != null && writeChar != null) {
                return SelectedGattEndpoints(
                    profileName = profile.name,
                    serviceUuid = svc.uuid,
                    notifyUuid = notifyChar.uuid,
                    writeUuid = writeChar.uuid,
                    useIndication = !notifyChar.canNotify && notifyChar.canIndicate,
                    preferWriteNoResponse = writeChar.canWriteNoResponse && !writeChar.canWrite
                )
            }
        }

        // Generic fallback for unlisted vendor UART services
        for (svc in services) {
            if (svc.uuid.lowercase() in excludedStandardServices) continue
            val notifyChar = svc.characteristics.firstOrNull { it.canNotify || it.canIndicate } ?: continue
            val writeChar = svc.characteristics.firstOrNull { it.canWrite || it.canWriteNoResponse } ?: continue
            return SelectedGattEndpoints(
                profileName = "Generic BLE UART (${svc.uuid.take(8)})",
                serviceUuid = svc.uuid,
                notifyUuid = notifyChar.uuid,
                writeUuid = writeChar.uuid,
                useIndication = !notifyChar.canNotify && notifyChar.canIndicate,
                preferWriteNoResponse = writeChar.canWriteNoResponse && !writeChar.canWrite
            )
        }
        return null
    }

    fun chunkPayload(payload: ByteArray, maxChunkSize: Int = 20): List<ByteArray> {
        if (payload.isEmpty()) return emptyList()
        val limit = maxChunkSize.coerceAtLeast(1)
        val chunks = ArrayList<ByteArray>((payload.size + limit - 1) / limit)
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + limit, payload.size)
            chunks += payload.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }
}

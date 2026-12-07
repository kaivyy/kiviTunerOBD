package com.kaivylabs.kivitunerobd.transport

import kotlinx.coroutines.channels.ReceiveChannel

enum class TransportType {
    BLUETOOTH_CLASSIC,
    BLE,
    USB_OTG,
    USB_RAW_SERIAL,
    WIFI_TCP,
    DOIP_ETHERNET,
    SIMULATOR
}

data class TransportCapabilities(
    val maxWriteBytes: Int,
    val supportsMultiPidRequests: Boolean,
    val displayName: String
)

/** Byte-stream contract separating physical adapter transports from ELM327 protocol logic. */
interface ObdTransport {
    val transportType: TransportType
    val capabilities: TransportCapabilities
    val incomingBytes: ReceiveChannel<ByteArray>
    val isOpen: Boolean
    val generationId: Long

    suspend fun open()
    suspend fun write(bytes: ByteArray)
    suspend fun close()
}

class TransportClosedException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

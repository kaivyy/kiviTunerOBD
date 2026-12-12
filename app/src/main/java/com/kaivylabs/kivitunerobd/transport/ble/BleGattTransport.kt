package com.kaivylabs.kivitunerobd.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothPermissions
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android BLE GATT transport supporting multi-profile ELM327 dongles, GATT 133 connect retries,
 * CCCD 0x2902 subscription confirmation, 20-byte write chunking, and write-ack serialization.
 */
class BleGattTransport(
    private val context: Context,
    private val deviceAddress: String,
    deviceName: String,
    private val connectTimeoutMs: Long = 15_000L,
    private val writeTimeoutMs: Long = 3_000L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(capacity = 128)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.BLE
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 20,
        supportsMultiPidRequests = true,
        displayName = "BLE ($deviceName)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val writeMutex = Mutex()
    private val lifecycleLock = Any()
    private var started = false
    private var closed = false
    private var currentLink: GattLink? = null

    // All fields other than the deferred signals are accessed under lifecycleLock.
    private class GattLink {
        val ready = CompletableDeferred<Unit>()
        var gatt: BluetoothGatt? = null
        var notifyCharacteristic: BluetoothGattCharacteristic? = null
        var writeCharacteristic: BluetoothGattCharacteristic? = null
        var selectedEndpoints: SelectedGattEndpoints? = null
        var effectiveChunkSize = 20
        var writeAck: CompletableDeferred<Int>? = null
        var failure: Exception? = null
    }

    @SuppressLint("MissingPermission")
    override suspend fun open() {
        if (!BluetoothPermissions.hasConnectPermission(context)) {
            throw SecurityException("BLUETOOTH_CONNECT permission is required.")
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: throw IOException("Bluetooth adapter is unavailable.")
        if (!adapter.isEnabled) {
            throw IOException("Bluetooth is disabled.")
        }
        val device = adapter.getRemoteDevice(deviceAddress)

        synchronized(lifecycleLock) {
            if (started || closed) throw TransportClosedException("BLE GATT transport cannot be reopened.")
            started = true
        }
        try {
            var lastError: Exception? = null
            for (attempt in 1..2) {
                val link = GattLink()
                synchronized(lifecycleLock) {
                    if (closed) throw TransportClosedException("BLE GATT transport is closed.")
                    currentLink = link
                }
                try {
                    connectSingleAttempt(device, link)
                    delay(250L)
                    synchronized(lifecycleLock) {
                        if (closed) throw TransportClosedException("BLE GATT transport is closed.")
                        link.failure?.let { throw it }
                        isOpen = true
                    }
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                } finally {
                    if (!isOpen) discardAttempt(link)
                }
                if (attempt < 2) delay(600L)
            }
            throw IOException("Failed to establish BLE GATT link to $deviceAddress", lastError)
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectSingleAttempt(
        device: BluetoothDevice,
        link: GattLink
    ) {
        val ready = link.ready
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failLink(link, TransportClosedException("BLE GATT disconnected (status=$status)"))
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    synchronized(lifecycleLock) {
                        if (currentLink !== link || link.failure != null) return
                        if (!g.discoverServices()) {
                            ready.completeExceptionally(IOException("BLE service discovery could not start."))
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    failLink(link, TransportClosedException("BLE device disconnected."))
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    ready.completeExceptionally(IOException("Service discovery failed status=$status"))
                    return
                }
                val discovered = g.services.orEmpty().map { svc ->
                    DiscoveredGattService(
                        uuid = svc.uuid.toString(),
                        characteristics = svc.characteristics.orEmpty().map { ch ->
                            val props = ch.properties
                            DiscoveredGattChar(
                                uuid = ch.uuid.toString(),
                                canNotify = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0,
                                canIndicate = (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0,
                                canWrite = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0,
                                canWriteNoResponse = (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                            )
                        }
                    )
                }
                val endpoints = BleGattProfile.selectBestEndpoints(discovered)
                if (endpoints == null) {
                    ready.completeExceptionally(IOException("No compatible ELM327 BLE UART service found."))
                    return
                }

                val svc = g.getService(UUID.fromString(endpoints.serviceUuid))
                val rxChar = svc?.getCharacteristic(UUID.fromString(endpoints.notifyUuid))
                val txChar = svc?.getCharacteristic(UUID.fromString(endpoints.writeUuid))
                if (rxChar == null || txChar == null) {
                    ready.completeExceptionally(IOException("Selected GATT characteristics could not be resolved."))
                    return
                }

                synchronized(lifecycleLock) {
                    if (currentLink !== link || link.failure != null || ready.isCompleted) return
                    link.selectedEndpoints = endpoints
                    link.notifyCharacteristic = rxChar
                    link.writeCharacteristic = txChar

                    if (!g.setCharacteristicNotification(rxChar, true)) {
                        ready.completeExceptionally(IOException("Failed to enable BLE notifications."))
                        return
                    }
                    val cccd = rxChar.getDescriptor(UUID.fromString(BleGattProfile.CCCD_UUID))
                    if (cccd == null) {
                        runCatching { g.requestMtu(247) }
                        ready.complete(Unit)
                        return
                    }
                    val enableVal = if (endpoints.useIndication) {
                        BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    } else {
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    }
                    if (!writeCccdDescriptor(g, cccd, enableVal)) {
                        ready.completeExceptionally(IOException("Failed to initiate CCCD notification write."))
                    }
                }
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                synchronized(lifecycleLock) {
                    if (currentLink !== link || link.failure != null || ready.isCompleted ||
                        descriptor.characteristic !== link.notifyCharacteristic ||
                        !descriptor.uuid.toString().equals(BleGattProfile.CCCD_UUID, ignoreCase = true)
                    ) return
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        runCatching { g.requestMtu(247) }
                        ready.complete(Unit)
                    } else {
                        ready.completeExceptionally(IOException("CCCD write failed status=$status"))
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                synchronized(lifecycleLock) {
                    if (currentLink === link && link.failure == null && status == BluetoothGatt.GATT_SUCCESS && mtu > 23) {
                        link.effectiveChunkSize = (mtu - 3).coerceIn(20, 244)
                    }
                }
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                synchronized(lifecycleLock) {
                    if (currentLink === link && characteristic === link.writeCharacteristic) {
                        link.writeAck?.complete(status)
                    }
                }
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                receiveNotification(link, characteristic, value)
            }

            @Suppress("DEPRECATION")
            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    receiveNotification(link, characteristic, characteristic.value ?: return)
                }
            }
        }

        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Unable to open BLE GATT.")
        val attached = synchronized(lifecycleLock) {
            if (currentLink !== link || closed) false else {
                link.gatt = gatt
                true
            }
        }
        if (!attached) {
            disconnectGatt(gatt)
            throw TransportClosedException("BLE GATT transport was closed while opening.")
        }
        withTimeoutOrNull(connectTimeoutMs) { ready.await() }
            ?: throw IOException("BLE GATT setup timed out after ${connectTimeoutMs}ms.")
    }

    @SuppressLint("MissingPermission")
    override suspend fun write(bytes: ByteArray) {
        writeMutex.withLock {
            val link: GattLink
            val activeGatt: BluetoothGatt
            val txChar: BluetoothGattCharacteristic
            val writeType: Int
            val chunkSize: Int
            synchronized(lifecycleLock) {
                link = currentLink?.takeIf { isOpen }
                    ?: throw TransportClosedException("BLE GATT transport is closed.")
                activeGatt = checkNotNull(link.gatt)
                txChar = checkNotNull(link.writeCharacteristic)
                writeType = if (checkNotNull(link.selectedEndpoints).preferWriteNoResponse) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
                chunkSize = link.effectiveChunkSize
            }
            val chunks = BleGattProfile.chunkPayload(bytes, maxChunkSize = chunkSize)
            for (chunk in chunks) {
                var written = false
                for (busyRetry in 1..5) {
                    val ack = CompletableDeferred<Int>()
                    val status = try {
                        val started = synchronized(lifecycleLock) {
                            if (currentLink !== link || !isOpen) {
                                throw TransportClosedException("BLE GATT transport closed during write.")
                            }
                            link.writeAck = ack
                            initiateCharacteristicWrite(activeGatt, txChar, chunk, writeType)
                        }
                        if (!started) {
                            null
                        } else if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                            // Some Android BLE stacks skip onCharacteristicWrite callbacks for WNR packets.
                            withTimeoutOrNull(120L) { ack.await() } ?: BluetoothGatt.GATT_SUCCESS
                        } else {
                            withTimeoutOrNull(writeTimeoutMs) { ack.await() } ?: run {
                                val error = TransportClosedException("BLE characteristic write timed out after ${writeTimeoutMs}ms.")
                                failLink(link, error)
                                throw error
                            }
                        }
                    } finally {
                        synchronized(lifecycleLock) {
                            if (link.writeAck === ack) link.writeAck = null
                        }
                    }
                    if (status != null) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            throw IOException("BLE characteristic write failed status=$status")
                        }
                        written = true
                        break
                    }
                    delay(20L * busyRetry)
                }
                if (!written) {
                    throw IOException("BLE adapter rejected characteristic write after retries.")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun close() {
        val activeGatt = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            isOpen = false
            val link = currentLink
            currentLink = null
            val error = TransportClosedException("BLE GATT transport is closed.")
            link?.ready?.completeExceptionally(error)
            link?.writeAck?.completeExceptionally(error)
            link?.gatt
        }
        _incomingBytes.close()
        disconnectGatt(activeGatt)
    }

    private fun receiveNotification(link: GattLink, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        val disconnected = synchronized(lifecycleLock) {
            if (!isOpen || currentLink !== link || characteristic !== link.notifyCharacteristic || value.isEmpty()) return
            // GATT callbacks cannot suspend. A lost UART chunk makes the current response unusable.
            if (_incomingBytes.trySend(value.copyOf()).isSuccess) return
            invalidateLink(link, TransportClosedException("BLE receive buffer is full."), discardBytes = true)
        }
        disconnectGatt(disconnected)
    }

    private fun failLink(link: GattLink, error: TransportClosedException) {
        val activeGatt = synchronized(lifecycleLock) {
            invalidateLink(link, error)
        }
        disconnectGatt(activeGatt)
    }

    /** Marks an attempt failed and releases its active GATT for closing by the caller. */
    private fun invalidateLink(link: GattLink, error: TransportClosedException, discardBytes: Boolean = false): BluetoothGatt? {
        if (currentLink !== link || link.failure != null) return null
        link.failure = error
        link.ready.completeExceptionally(error)
        link.writeAck?.completeExceptionally(error)
        if (!isOpen) return null
        closed = true
        isOpen = false
        currentLink = null
        if (discardBytes) {
            _incomingBytes.cancel(CancellationException(error.message, error))
        } else {
            _incomingBytes.close(error)
        }
        return link.gatt
    }

    private fun discardAttempt(link: GattLink) {
        val activeGatt = synchronized(lifecycleLock) {
            if (currentLink !== link) return
            currentLink = null
            link.ready.cancel()
            link.gatt
        }
        disconnectGatt(activeGatt)
    }

    @SuppressLint("MissingPermission")
    private fun disconnectGatt(gatt: BluetoothGatt?) {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeCccdDescriptor(
        g: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        g.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        descriptor.value = value
        g.writeDescriptor(descriptor)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun initiateCharacteristicWrite(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        chunk: ByteArray,
        writeType: Int
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        g.writeCharacteristic(characteristic, chunk, writeType) ==
            android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        characteristic.writeType = writeType
        characteristic.value = chunk
        g.writeCharacteristic(characteristic)
    }

    private companion object {
        val nextGeneration = AtomicLong(0L)
    }
}

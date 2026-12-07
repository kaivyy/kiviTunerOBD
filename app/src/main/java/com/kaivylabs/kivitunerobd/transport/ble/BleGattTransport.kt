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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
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

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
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
    private var gatt: BluetoothGatt? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var selectedEndpoints: SelectedGattEndpoints? = null

    @Volatile
    private var effectiveChunkSize: Int = 20

    @Volatile
    private var connectReadyDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var descriptorWriteDeferred: CompletableDeferred<Int>? = null

    @Volatile
    private var characteristicWriteDeferred: CompletableDeferred<Int>? = null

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

        var lastError: Throwable? = null
        for (attempt in 1..2) {
            val ready = CompletableDeferred<Unit>()
            connectReadyDeferred = ready
            val activeGatt = connectSingleAttempt(device, ready)
            if (activeGatt != null) {
                gatt = activeGatt
                isOpen = true
                return
            }
            lastError = IOException("BLE GATT connection attempt $attempt failed")
            if (attempt < 2) {
                delay(600L)
            }
        }
        throw IOException("Failed to establish BLE GATT link to $deviceAddress", lastError)
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectSingleAttempt(
        device: BluetoothDevice,
        ready: CompletableDeferred<Unit>
    ): BluetoothGatt? {
        var attemptGatt: BluetoothGatt? = null
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    val err = IOException("GATT connection error status=$status")
                    if (!ready.isCompleted) ready.completeExceptionally(err)
                    descriptorWriteDeferred?.completeExceptionally(err)
                    characteristicWriteDeferred?.completeExceptionally(err)
                    if (isOpen) {
                        isOpen = false
                        _incomingBytes.close(TransportClosedException("BLE GATT disconnected (status=$status)", err))
                    }
                    runCatching { g.close() }
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val err = TransportClosedException("BLE device disconnected")
                    if (!ready.isCompleted) ready.completeExceptionally(err)
                    descriptorWriteDeferred?.completeExceptionally(err)
                    characteristicWriteDeferred?.completeExceptionally(err)
                    if (isOpen) {
                        isOpen = false
                        _incomingBytes.close(err)
                    }
                    runCatching { g.close() }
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

                selectedEndpoints = endpoints
                notifyCharacteristic = rxChar
                writeCharacteristic = txChar

                g.setCharacteristicNotification(rxChar, true)
                val cccd = rxChar.getDescriptor(UUID.fromString(BleGattProfile.CCCD_UUID))
                if (cccd == null) {
                    runCatching { g.requestMtu(247) }
                    ready.complete(Unit)
                    return
                }
                val cccdDeferred = CompletableDeferred<Int>()
                descriptorWriteDeferred = cccdDeferred
                val enableVal = if (endpoints.useIndication) {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                }
                val started = writeCccdDescriptor(g, cccd, enableVal)
                if (!started) {
                    ready.completeExceptionally(IOException("Failed to initiate CCCD notification write."))
                }
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                descriptorWriteDeferred?.complete(status)
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    runCatching { g.requestMtu(247) }
                    ready.complete(Unit)
                } else {
                    ready.completeExceptionally(IOException("CCCD write failed status=$status"))
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && mtu > 23) {
                    effectiveChunkSize = (mtu - 3).coerceIn(20, 244)
                }
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                characteristicWriteDeferred?.complete(status)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                if (value.isNotEmpty()) {
                    _incomingBytes.trySend(value.copyOf())
                }
            }

            @Suppress("DEPRECATION")
            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    val data = characteristic.value ?: return
                    if (data.isNotEmpty()) {
                        _incomingBytes.trySend(data.copyOf())
                    }
                }
            }
        }

        return try {
            attemptGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (attemptGatt == null) return null
            withTimeout(connectTimeoutMs) {
                ready.await()
            }
            attemptGatt
        } catch (e: TimeoutCancellationException) {
            runCatching {
                attemptGatt?.disconnect()
                attemptGatt?.close()
            }
            null
        } catch (e: CancellationException) {
            runCatching {
                attemptGatt?.disconnect()
                attemptGatt?.close()
            }
            throw e
        } catch (_: Throwable) {
            runCatching {
                attemptGatt?.disconnect()
                attemptGatt?.close()
            }
            null
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun write(bytes: ByteArray) {
        val activeGatt = gatt
        val txChar = writeCharacteristic
        val endpoints = selectedEndpoints
        if (!isOpen || activeGatt == null || txChar == null || endpoints == null) {
            throw TransportClosedException("BLE GATT transport is closed.")
        }

        val writeType = if (endpoints.preferWriteNoResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        val chunks = BleGattProfile.chunkPayload(bytes, maxChunkSize = effectiveChunkSize)
        writeMutex.withLock {
            for (chunk in chunks) {
                var written = false
                for (busyRetry in 1..5) {
                    val ack = CompletableDeferred<Int>()
                    characteristicWriteDeferred = ack
                    val status = try {
                        if (!initiateCharacteristicWrite(activeGatt, txChar, chunk, writeType)) {
                            null
                        } else if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                            // Some Android BLE stacks skip onCharacteristicWrite callbacks for WNR packets.
                            withTimeoutOrNull(120L) { ack.await() } ?: BluetoothGatt.GATT_SUCCESS
                        } else {
                            withTimeoutOrNull(writeTimeoutMs) { ack.await() }
                                ?: throw IOException("BLE characteristic write timed out after ${writeTimeoutMs}ms")
                        }
                    } finally {
                        if (characteristicWriteDeferred === ack) {
                            characteristicWriteDeferred = null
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
        isOpen = false
        effectiveChunkSize = 20
        val active = gatt
        gatt = null
        notifyCharacteristic = null
        writeCharacteristic = null
        selectedEndpoints = null
        connectReadyDeferred?.cancel()
        descriptorWriteDeferred?.cancel()
        characteristicWriteDeferred?.cancel()
        runCatching {
            active?.disconnect()
            active?.close()
        }
        _incomingBytes.close()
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

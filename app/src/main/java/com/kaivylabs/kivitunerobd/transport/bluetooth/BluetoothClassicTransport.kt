package com.kaivylabs.kivitunerobd.transport.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Bluetooth Classic SPP (RFCOMM) transport.
 * Uses 3-stage connection fallback (secure SDP -> insecure SDP -> reflection channel 1)
 * and forcibly closes sockets on timeout because Android's blocking read/connect ignore interrupts.
 */
class BluetoothClassicTransport(
    private val context: Context,
    private val deviceAddress: String,
    deviceName: String,
    private val connectTimeoutMs: Long = 8_000L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.BLUETOOTH_CLASSIC
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 256,
        supportsMultiPidRequests = true,
        displayName = "Bluetooth Classic ($deviceName)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: BluetoothSocket? = null
    private var readerJob: Job? = null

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

        if (BluetoothPermissions.hasScanPermissions(context) && adapter.isDiscovering) {
            runCatching { adapter.cancelDiscovery() }
        }

        val connectedSocket = withContext(Dispatchers.IO) {
            val factories = mutableListOf<() -> BluetoothSocket>(
                { device.createRfcommSocketToServiceRecord(SPP_UUID) },
                { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) }
            )
            for (channel in listOf(1, 3, 5, 7, 10)) {
                factories += {
                    @Suppress("DiscouragedPrivateApi")
                    val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    method.invoke(device, channel) as BluetoothSocket
                }
            }

            var lastError: Throwable? = null
            var established: BluetoothSocket? = null
            for (factory in factories) {
                var candidate: BluetoothSocket? = null
                var timedOut = false
                var watchdog: Job? = null
                try {
                    candidate = factory()
                    val socketToWatch = candidate
                    watchdog = ioScope.launch {
                        delay(connectTimeoutMs)
                        timedOut = true
                        runCatching { socketToWatch.close() }
                    }
                    candidate.connect()
                    watchdog.cancel()
                    established = candidate
                    break
                } catch (e: CancellationException) {
                    watchdog?.cancel()
                    runCatching { candidate?.close() }
                    throw e
                } catch (t: Throwable) {
                    watchdog?.cancel()
                    runCatching { candidate?.close() }
                    lastError = if (timedOut) {
                        IOException("RFCOMM connect timed out after ${connectTimeoutMs}ms", t)
                    } else {
                        t
                    }
                }
            }
            established ?: throw IOException(
                "Unable to connect Bluetooth Classic SPP to $deviceAddress: ${lastError?.message}",
                lastError
            )
        }

        delay(200L)
        socket = connectedSocket
        isOpen = true
        startReader(connectedSocket)
    }

    private fun startReader(activeSocket: BluetoothSocket) {
        readerJob = ioScope.launch {
            val buffer = ByteArray(1024)
            try {
                val input = activeSocket.inputStream
                while (isOpen) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead < 0) {
                        break
                    }
                    if (bytesRead > 0) {
                        _incomingBytes.trySend(buffer.copyOf(bytesRead))
                    }
                }
            } catch (e: IOException) {
                if (isOpen) {
                    _incomingBytes.close(TransportClosedException("Bluetooth Classic stream closed", e))
                }
            } finally {
                close()
            }
        }
    }

    override suspend fun write(bytes: ByteArray) {
        val activeSocket = socket
        if (!isOpen || activeSocket == null) {
            throw TransportClosedException("Bluetooth Classic transport is closed.")
        }
        withContext(Dispatchers.IO) {
            try {
                activeSocket.outputStream.write(bytes)
                activeSocket.outputStream.flush()
            } catch (e: IOException) {
                close()
                throw TransportClosedException("Bluetooth Classic write failed: ${e.message}", e)
            }
        }
    }

    override suspend fun close() {
        val wasOpen = isOpen
        isOpen = false
        val active = socket
        socket = null
        runCatching { active?.close() }
        readerJob?.cancel()
        readerJob = null
        if (wasOpen) {
            _incomingBytes.close()
        } else {
            _incomingBytes.close()
        }
        ioScope.cancel()
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val nextGeneration = AtomicLong(0L)
    }
}

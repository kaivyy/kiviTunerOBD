package com.kaivylabs.kivitunerobd.transport.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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

    private val _incomingBytes = Channel<ByteArray>(capacity = 32)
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
    private val lifecycleLock = Any()
    private var started = false
    private var closed = false
    @Volatile
    private var socket: BluetoothSocket? = null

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

        synchronized(lifecycleLock) {
            if (started || closed) throw TransportClosedException("Bluetooth Classic transport cannot be reopened.")
            started = true
        }
        try {
            val connectedSocket = connectSocket(device)
            // Give clone ELM327 UART buffers time to settle before sending ATZ.
            delay(450L)
            synchronized(lifecycleLock) {
                if (closed || socket !== connectedSocket || !connectedSocket.isConnected) {
                    throw TransportClosedException("Bluetooth Classic disconnected before initialization.")
                }
                isOpen = true
                startReader(connectedSocket)
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectSocket(device: BluetoothDevice): BluetoothSocket =
        withContext(Dispatchers.IO) {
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
                currentCoroutineContext().ensureActive()
                synchronized(lifecycleLock) {
                    if (closed) throw TransportClosedException("Bluetooth Classic transport is closed.")
                }
                val timedOut = AtomicBoolean(false)
                var watchdog: Job? = null
                try {
                    candidate = factory()
                    synchronized(lifecycleLock) {
                        if (closed) throw TransportClosedException("Bluetooth Classic transport is closed.")
                        socket = candidate
                    }
                    val socketToWatch = candidate
                    watchdog = ioScope.launch {
                        delay(connectTimeoutMs)
                        timedOut.set(true)
                        runCatching { socketToWatch.close() }
                    }
                    candidate.connect()
                    if (timedOut.get()) throw IOException("RFCOMM connect timed out after ${connectTimeoutMs}ms")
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
                    synchronized(lifecycleLock) {
                        if (socket === candidate) socket = null
                    }
                    lastError = if (timedOut.get()) {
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

    private fun startReader(activeSocket: BluetoothSocket) {
        ioScope.launch {
            val buffer = ByteArray(1024)
            try {
                val input = activeSocket.inputStream
                while (isOpen) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead < 0) {
                        break
                    }
                    if (bytesRead > 0) {
                        _incomingBytes.send(buffer.copyOf(bytesRead))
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
        val active = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            isOpen = false
            socket.also { socket = null }
        }
        runCatching { active?.close() }
        _incomingBytes.close()
        ioScope.cancel()
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val nextGeneration = AtomicLong(0L)
    }
}

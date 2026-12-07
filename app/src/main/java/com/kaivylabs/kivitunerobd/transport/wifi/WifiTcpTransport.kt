package com.kaivylabs.kivitunerobd.transport.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Wi-Fi ELM327 TCP transport (typically `192.168.0.10:35000`).
 * Binds sockets explicitly to the active Android `TRANSPORT_WIFI` [Network] when available so
 * Android does not route local no-internet OBD access points over cellular data.
 */
class WifiTcpTransport(
    private val context: Context?,
    private val host: String,
    private val port: Int,
    private val bindToWifiNetwork: Boolean = true,
    private val connectTimeoutMs: Long = 5_000L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.WIFI_TCP
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 512,
        supportsMultiPidRequests = true,
        displayName = "Wi-Fi TCP ($host:$port)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val writeMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: Socket? = null
    private var readerJob: Job? = null

    override suspend fun open() {
        val endpoint = WifiEndpointValidator.validate(host, port.toString()).getOrElse { err ->
            throw IllegalArgumentException(err.message ?: "Invalid Wi-Fi TCP endpoint.", err)
        }
        val (validHost, validPort) = endpoint

        val connectedSocket = withContext(Dispatchers.IO) {
            val sock = createSocketOnWifiIfAvailable()
            var timedOut = false
            val watchdog = ioScope.launch {
                delay(connectTimeoutMs)
                timedOut = true
                runCatching { sock.close() }
            }
            try {
                sock.tcpNoDelay = true
                sock.keepAlive = true
                sock.connect(InetSocketAddress(validHost, validPort), connectTimeoutMs.toInt())
                sock
            } catch (e: CancellationException) {
                runCatching { sock.close() }
                throw e
            } catch (t: Throwable) {
                runCatching { sock.close() }
                if (timedOut) {
                    throw IOException("Timed out connecting to Wi-Fi adapter at $validHost:$validPort", t)
                }
                throw IOException("Failed to connect to $validHost:$validPort: ${t.message}", t)
            } finally {
                watchdog.cancel()
            }
        }

        socket = connectedSocket
        isOpen = true
        startReaderLoop(connectedSocket)
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isOpen) throw TransportClosedException("Wi-Fi TCP transport is closed.")
        val activeSocket = socket ?: throw TransportClosedException("TCP socket is null.")

        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val out = activeSocket.getOutputStream()
                    out.write(bytes)
                    out.flush()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    isOpen = false
                    throw TransportClosedException("Wi-Fi TCP write failed: ${e.message}", e)
                }
            }
        }
    }

    override suspend fun close() {
        isOpen = false
        readerJob?.cancel()
        readerJob = null
        ioScope.cancel()
        runCatching { socket?.close() }
        socket = null
        _incomingBytes.close()
    }

    private fun createSocketOnWifiIfAvailable(): Socket {
        if (bindToWifiNetwork && context != null) {
            val wifiNet = findActiveWifiNetwork(context)
            if (wifiNet != null) {
                return wifiNet.socketFactory.createSocket()
            }
        }
        return Socket()
    }

    private fun startReaderLoop(activeSocket: Socket) {
        readerJob = ioScope.launch {
            val buffer = ByteArray(1024)
            try {
                val input = activeSocket.getInputStream()
                while (isActive && isOpen) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        _incomingBytes.trySend(buffer.copyOf(read))
                    }
                }
            } catch (_: IOException) {
                // Socket closed cleanly or dropped by adapter.
            } finally {
                isOpen = false
                _incomingBytes.close()
            }
        }
    }

    internal companion object {
        val nextGeneration = AtomicLong(0L)

        fun findActiveWifiNetwork(context: Context): Network? {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks
            for (net in networks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                // Note: purposely omit NET_CAPABILITY_INTERNET so no-internet OBD APs still match.
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return net
                }
            }
            return null
        }
    }
}

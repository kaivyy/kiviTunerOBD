package com.kaivylabs.kivitunerobd.transport.doip

import android.content.Context
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipFrame
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipVehicleAnnouncement
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.wifi.WifiEndpointValidator
import com.kaivylabs.kivitunerobd.transport.wifi.WifiTcpTransport
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * ISO 13400-2 DoIP (Diagnostics over Internet Protocol) TCP/UDP transport bridging UDS hex commands
 * to Ethernet / Vehicle Wi-Fi gateways on port 13400.
 */
class DoipTcpTransport(
    private val context: Context?,
    private val host: String,
    private val port: Int = DoipProtocol.DEFAULT_PORT,
    private val testerAddress: Int = 0x0E80,
    private val initialEcuAddress: Int = 0,
    private val bindToWifiNetwork: Boolean = true,
    private val connectTimeoutMs: Long = 5_000L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(capacity = 8)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.DOIP_ETHERNET
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 4096,
        supportsMultiPidRequests = false,
        displayName = "DoIP ($host:$port)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    @Volatile
    var negotiatedEcuAddress: Int = initialEcuAddress
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val writeMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()
    private var started = false
    private var closed = false
    private val cmdBuffer = StringBuilder()
    private var pendingRequest: ByteArray? = null
    @Volatile
    private var socket: Socket? = null

    override suspend fun open() {
        require(testerAddress in 1..0xFFFF) { "Invalid DoIP tester logical address." }
        require(initialEcuAddress in 0..0xFFFF && initialEcuAddress != testerAddress) {
            "Invalid DoIP ECU logical address."
        }
        val (validHost, validPort) = WifiEndpointValidator.validate(host, port.toString()).getOrElse { err ->
            throw IllegalArgumentException(err.message ?: "Invalid DoIP endpoint.", err)
        }
        synchronized(lifecycleLock) {
            if (started || closed) throw TransportClosedException("DoIP transport cannot be reopened.")
            started = true
        }
        try {
            val activeSocket = connectSocket(validHost, validPort)
            synchronized(lifecycleLock) {
                if (closed || activeSocket.isClosed) throw TransportClosedException("DoIP socket closed during activation.")
                isOpen = true
                startReaderLoop(activeSocket)
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private suspend fun connectSocket(validHost: String, validPort: Int): Socket =
        withContext(Dispatchers.IO) {
            val sock = createSocket()
            val watchdog = ioScope.launch {
                delay(connectTimeoutMs)
                runCatching { sock.close() }
            }
            try {
                synchronized(lifecycleLock) {
                    if (closed) throw TransportClosedException("DoIP transport is closed.")
                    socket = sock
                }
                sock.tcpNoDelay = true
                sock.soTimeout = connectTimeoutMs.toInt()
                sock.connect(InetSocketAddress(validHost, validPort), connectTimeoutMs.toInt())

                val out = sock.getOutputStream()
                val input = sock.getInputStream()
                out.write(DoipProtocol.buildRoutingActivationRequest(testerAddress))
                out.flush()

                val activationFrame = readSingleDoipFrameBlocking(input)
                    ?: throw IOException("No DoIP Routing Activation reply from $validHost:$validPort")
                val parsed = DoipProtocol.parseRoutingActivationResponse(activationFrame, testerAddress)
                if (parsed == null || !parsed.first || parsed.second == 0 || parsed.second == testerAddress) {
                    throw IOException("DoIP Routing Activation rejected by $validHost:$validPort")
                }
                if (initialEcuAddress == 0) {
                    negotiatedEcuAddress = parsed.second
                }
                sock.soTimeout = 0
                sock
            } catch (e: CancellationException) {
                runCatching { sock.close() }
                throw e
            } catch (t: Throwable) {
                runCatching { sock.close() }
                throw IOException("DoIP connect failed ($validHost:$validPort): ${t.message}", t)
            } finally {
                watchdog.cancel()
            }
        }

    override suspend fun write(bytes: ByteArray) = writeMutex.withLock {
        if (!isOpen) throw TransportClosedException("DoIP transport is closed.")
        for (b in bytes) {
            val ch = (b.toInt() and 0xFF).toChar()
            if (ch == '\r') {
                val cmd = cmdBuffer.toString().trim()
                cmdBuffer.clear()
                handleCommand(cmd)
            } else if (ch != '\n') {
                if (cmdBuffer.length >= capabilities.maxWriteBytes) {
                    close()
                    throw TransportClosedException("DoIP command exceeds the adapter buffer limit.")
                }
                cmdBuffer.append(ch)
            }
        }
    }

    override suspend fun close() {
        val activeSocket = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            isOpen = false
            socket.also { socket = null }
        }
        runCatching { activeSocket?.close() }
        _incomingBytes.close()
        ioScope.cancel()
    }

    private suspend fun handleCommand(rawCmd: String) {
        if (pendingRequest != null) {
            // A DoIP diagnostic packet has no request ID. Invalidate a timed-out request by closing
            // its connection so a later reply cannot be assigned to a new request.
            close()
            throw TransportClosedException("Previous DoIP request did not complete. Reconnect to continue.")
        }
        if (rawCmd.isEmpty()) {
            emitAscii("STOPPED\r>")
            return
        }
        val upper = rawCmd.uppercase().replace(" ", "")
        if (upper.startsWith("AT")) {
            val reply = when {
                upper == "ATZ" || upper == "ATWS" -> "kiviTunerOBD DoIP Bridge"
                upper == "ATI" -> "DOIP-ISO13400-2"
                upper == "AT@1" -> "DoIP TCP/IP Gateway (${host}:${port})"
                upper == "ATRV" -> "--"
                upper == "ATDPN" -> "6"
                upper == "ATDP" -> "DoIP ISO 13400-2 (${host}:${port})"
                upper == "ATQQ" -> "?"
                else -> "OK"
            }
            emitAscii("$reply\r>")
            return
        }
        val clean = upper
        if (clean.length < 2 || clean.length % 2 != 0 || !clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            emitAscii("?\r>")
            return
        }
        val udsBytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        val packet = DoipProtocol.buildDiagnosticMessage(
            sourceAddress = testerAddress,
            targetAddress = negotiatedEcuAddress,
            udsPayload = udsBytes
        )
        val activeSocket = socket ?: throw TransportClosedException("DoIP socket is closed.")
        pendingRequest = udsBytes
        try {
            withContext(Dispatchers.IO) {
                val out = activeSocket.getOutputStream()
                out.write(packet)
                out.flush()
            }
        } catch (e: CancellationException) {
            close()
            throw e
        } catch (e: IOException) {
            close()
            throw TransportClosedException("DoIP TCP write failed: ${e.message}", e)
        }
    }

    private fun startReaderLoop(activeSocket: Socket) {
        ioScope.launch {
            var streamError: TransportClosedException? = null
            try {
                val input = activeSocket.getInputStream()
                while (isActive && isOpen) {
                    val frame = readSingleDoipFrameBlocking(input) ?: break
                    when (frame.payloadType) {
                        DoipProtocol.TYPE_ALIVE_CHECK_REQ -> {
                            writeMutex.withLock {
                                val out = activeSocket.getOutputStream()
                                out.write(DoipProtocol.buildAliveCheckResponse(testerAddress))
                                out.flush()
                            }
                        }
                        DoipProtocol.TYPE_DIAG_MESSAGE -> {
                            val diag = DoipProtocol.parseDiagnosticMessage(frame) ?: continue
                            if (diag.sourceAddress != negotiatedEcuAddress || diag.targetAddress != testerAddress) continue
                            writeMutex.withLock {
                                val request = pendingRequest ?: return@withLock
                                if (!matchesDiagnosticResponse(request, diag.udsBytes)) return@withLock
                                if (diag.udsBytes.size >= 3 && byteValue(diag.udsBytes[0]) == 0x7F &&
                                    byteValue(diag.udsBytes[2]) == 0x78
                                ) return@withLock
                                val response = if (diag.udsBytes.size > MAX_BRIDGED_PAYLOAD_BYTES) {
                                    "BUFFER FULL: DoIP diagnostic response exceeds the session limit."
                                } else {
                                    formatDiagnosticPayload(diag.sourceAddress, diag.udsBytes)
                                }
                                emitAscii("$response\r>")
                                pendingRequest = null
                            }
                        }
                        DoipProtocol.TYPE_DIAG_MESSAGE_NEG_ACK -> {
                            writeMutex.withLock {
                                val request = pendingRequest ?: return@withLock
                                val payload = frame.payload
                                if (payload.size < 5) return@withLock
                                val source = (byteValue(payload[0]) shl 8) or byteValue(payload[1])
                                val target = (byteValue(payload[2]) shl 8) or byteValue(payload[3])
                                if (source != negotiatedEcuAddress || target != testerAddress) return@withLock
                                val echoedSize = payload.size - 5
                                if (echoedSize > request.size || (0 until echoedSize).any { payload[5 + it] != request[it] }) {
                                    return@withLock
                                }
                                emitAscii("DATA ERROR: DoIP diagnostic request rejected (${hex2(byteValue(payload[4]))}).\r>")
                                pendingRequest = null
                            }
                        }
                        // Positive Ack (0x8002) precedes actual 0x8001 payload; keep waiting for data.
                    }
                }
            } catch (e: IOException) {
                streamError = TransportClosedException("DoIP TCP read failed: ${e.message}", e)
            } finally {
                isOpen = false
                _incomingBytes.close(streamError)
                runCatching { activeSocket.close() }
            }
        }
    }

    private fun createSocket(): Socket {
        if (bindToWifiNetwork && context != null) {
            WifiTcpTransport.findActiveWifiNetwork(context)?.let { net ->
                return net.socketFactory.createSocket()
            }
        }
        return Socket()
    }

    private suspend fun emitAscii(text: String) {
        if (isOpen) {
            _incomingBytes.send(text.toByteArray(Charsets.US_ASCII))
        }
    }

    companion object {
        private val nextGeneration = AtomicLong(0L)
        // Compact hex doubles the payload size. Leave room for the address, separator, and prompt
        // within Elm327Session's 65,536-byte response budget.
        private const val MAX_BRIDGED_PAYLOAD_BYTES = 32_760

        internal fun readSingleDoipFrameBlocking(input: java.io.InputStream): DoipFrame? {
            val header = ByteArray(DoipProtocol.HEADER_SIZE)
            if (!readFully(input, header, DoipProtocol.HEADER_SIZE)) return null
            val len = ((header[4].toLong() and 0xFFL) shl 24) or
                ((header[5].toLong() and 0xFFL) shl 16) or
                ((header[6].toLong() and 0xFFL) shl 8) or
                (header[7].toLong() and 0xFFL)
            if (len > 65_536) throw IOException("DoIP frame exceeds the 65,536-byte receive limit.")
            val total = ByteArray(DoipProtocol.HEADER_SIZE + len.toInt())
            System.arraycopy(header, 0, total, 0, DoipProtocol.HEADER_SIZE)
            if (len > 0 && !readFully(input, total, len.toInt(), DoipProtocol.HEADER_SIZE)) {
                throw IOException("DoIP connection closed before the frame completed.")
            }
            return DoipProtocol.parseSingleFrame(total) ?: throw IOException("Invalid DoIP header.")
        }

        private fun readFully(
            input: java.io.InputStream,
            dest: ByteArray,
            count: Int,
            offsetStart: Int = 0
        ): Boolean {
            var readTotal = 0
            while (readTotal < count) {
                val n = input.read(dest, offsetStart + readTotal, count - readTotal)
                if (n <= 0) return false
                readTotal += n
            }
            return true
        }

        private fun formatDiagnosticPayload(sourceAddress: Int, payload: ByteArray): String =
            buildString(12 + payload.size * 2) {
                append("DOIP ")
                append(hex2(sourceAddress ushr 8))
                append(hex2(sourceAddress))
                append(' ')
                for (byte in payload) append(hex2(byteValue(byte)))
            }

        private fun matchesDiagnosticResponse(request: ByteArray, response: ByteArray): Boolean {
            val service = byteValue(request[0])
            val replyService = byteValue(response[0])
            if (replyService == 0x7F) return response.size >= 3 && byteValue(response[1]) == service
            if (replyService != ((service + 0x40) and 0xFF)) return false
            val echoedBytes = when (service) {
                0x22 -> 2
                0x01, 0x02, 0x09, 0x10, 0x19, 0x21, 0x3E -> 1
                else -> 0
            }
            return request.size > echoedBytes && response.size > echoedBytes &&
                (1..echoedBytes).all { response[it] == request[it] }
        }

        private fun byteValue(byte: Byte): Int = byte.toInt() and 0xFF

        suspend fun discoverVehiclesUdp(timeoutMs: Long = 1_500L): List<DoipVehicleAnnouncement> =
            withContext(Dispatchers.IO) {
                val found = mutableListOf<DoipVehicleAnnouncement>()
                runCatching {
                    DatagramSocket().use { sock ->
                        sock.broadcast = true
                        sock.soTimeout = 300
                        val reqBytes = DoipProtocol.buildVehicleIdentRequest()
                        sock.send(
                            DatagramPacket(
                                reqBytes,
                                reqBytes.size,
                                InetAddress.getByName("255.255.255.255"),
                                DoipProtocol.DEFAULT_PORT
                            )
                        )
                        val deadline = System.nanoTime() / 1_000_000L + timeoutMs
                        val buf = ByteArray(256)
                        val pkt = DatagramPacket(buf, buf.size)
                        while (isActive && System.nanoTime() / 1_000_000L < deadline && found.size < 64) {
                            pkt.length = buf.size
                            try {
                                sock.receive(pkt)
                            } catch (_: SocketTimeoutException) {
                                continue
                            }
                            val frame = DoipProtocol.parseSingleFrame(pkt.data.copyOf(pkt.length)) ?: continue
                            val parsed = DoipProtocol.parseVehicleIdentResponse(
                                frame = frame,
                                hostAddress = pkt.address?.hostAddress.orEmpty()
                            ) ?: continue
                            if (found.none { it.hostAddress == parsed.hostAddress && it.logicalAddress == parsed.logicalAddress }) {
                                found += parsed
                            }
                        }
                    }
                }
                found
            }

        private fun hex2(v: Int): String = (v and 0xFF).toString(16).uppercase().padStart(2, '0')
    }
}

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
 * ISO 13400-2 DoIP (Diagnostics over Internet Protocol) TCP/UDP transport bridging UDS hex commands
 * to Ethernet / Vehicle Wi-Fi gateways on port 13400.
 */
class DoipTcpTransport(
    private val context: Context?,
    private val host: String,
    private val port: Int = DoipProtocol.DEFAULT_PORT,
    private val testerAddress: Int = 0x0E80,
    private val initialEcuAddress: Int = 0x1000,
    private val bindToWifiNetwork: Boolean = true,
    private val connectTimeoutMs: Long = 5_000L
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(Channel.UNLIMITED)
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
    private val cmdBuffer = StringBuilder()
    private var socket: Socket? = null
    private var readerJob: Job? = null

    override suspend fun open() {
        val (validHost, validPort) = WifiEndpointValidator.validate(host, port.toString()).getOrElse { err ->
            throw IllegalArgumentException(err.message ?: "Invalid DoIP endpoint.", err)
        }
        val activeSocket = withContext(Dispatchers.IO) {
            val sock = createSocket()
            val watchdog = ioScope.launch {
                delay(connectTimeoutMs)
                runCatching { sock.close() }
            }
            try {
                sock.tcpNoDelay = true
                sock.soTimeout = connectTimeoutMs.toInt()
                sock.connect(InetSocketAddress(validHost, validPort), connectTimeoutMs.toInt())

                val out = sock.getOutputStream()
                val input = sock.getInputStream()
                out.write(DoipProtocol.buildRoutingActivationRequest(testerAddress))
                out.flush()

                val activationFrame = readSingleDoipFrameBlocking(input)
                    ?: throw IOException("No DoIP Routing Activation reply from $validHost:$validPort")
                val parsed = DoipProtocol.parseRoutingActivationResponse(activationFrame)
                if (parsed == null || !parsed.first) {
                    throw IOException("DoIP Routing Activation rejected by $validHost:$validPort")
                }
                if (initialEcuAddress <= 0 || initialEcuAddress == 0x1000) {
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
        socket = activeSocket
        isOpen = true
        startReaderLoop(activeSocket)
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isOpen) throw TransportClosedException("DoIP transport is closed.")
        for (b in bytes) {
            val ch = (b.toInt() and 0xFF).toChar()
            if (ch == '\r') {
                val cmd = cmdBuffer.toString().trim()
                cmdBuffer.clear()
                handleCommand(cmd)
            } else if (ch != '\n') {
                cmdBuffer.append(ch)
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

    private suspend fun handleCommand(rawCmd: String) {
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
        if (udsBytes.isEmpty()) {
            emitAscii("?\r>")
            return
        }
        val packet = DoipProtocol.buildDiagnosticMessage(
            sourceAddress = testerAddress,
            targetAddress = negotiatedEcuAddress,
            udsPayload = udsBytes
        )
        val activeSocket = socket ?: throw TransportClosedException("DoIP socket is closed.")
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val out = activeSocket.getOutputStream()
                    out.write(packet)
                    out.flush()
                } catch (e: IOException) {
                    isOpen = false
                    throw TransportClosedException("DoIP TCP write failed: ${e.message}", e)
                }
            }
        }
    }

    private fun startReaderLoop(activeSocket: Socket) {
        readerJob = ioScope.launch {
            try {
                val input = activeSocket.getInputStream()
                while (isActive && isOpen) {
                    val frame = readSingleDoipFrameBlocking(input) ?: break
                    when (frame.payloadType) {
                        DoipProtocol.TYPE_ALIVE_CHECK_REQ -> {
                            runCatching {
                                writeMutex.withLock {
                                    withContext(Dispatchers.IO) {
                                        val out = activeSocket.getOutputStream()
                                        out.write(DoipProtocol.buildAliveCheckResponse(testerAddress))
                                        out.flush()
                                    }
                                }
                            }
                        }
                        DoipProtocol.TYPE_DIAG_MESSAGE -> {
                            val diag = DoipProtocol.parseDiagnosticMessage(frame) ?: continue
                            val isPendingNrc = diag.udsBytes.size >= 3 &&
                                (diag.udsBytes[0].toInt() and 0xFF) == 0x7F &&
                                (diag.udsBytes[2].toInt() and 0xFF) == 0x78
                            if (isPendingNrc) continue
                            emitAscii(formatUdsAsCan11IsoTp("7E8", diag.udsBytes) + "\r>")
                        }
                        DoipProtocol.TYPE_DIAG_MESSAGE_NEG_ACK -> {
                            emitAscii("NO DATA\r>")
                        }
                        // Positive Ack (0x8002) precedes actual 0x8001 payload; keep waiting for data.
                    }
                }
            } catch (_: IOException) {
                // Socket disconnected cleanly or closed.
            } finally {
                isOpen = false
                _incomingBytes.close()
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

    private fun emitAscii(text: String) {
        if (isOpen) {
            _incomingBytes.trySend(text.toByteArray(Charsets.US_ASCII))
        }
    }

    companion object {
        private val nextGeneration = AtomicLong(0L)

        internal fun readSingleDoipFrameBlocking(input: java.io.InputStream): DoipFrame? {
            val header = ByteArray(DoipProtocol.HEADER_SIZE)
            if (!readFully(input, header, DoipProtocol.HEADER_SIZE)) return null
            val len = ((header[4].toLong() and 0xFFL) shl 24) or
                ((header[5].toLong() and 0xFFL) shl 16) or
                ((header[6].toLong() and 0xFFL) shl 8) or
                (header[7].toLong() and 0xFFL)
            if (len < 0 || len > 65_536) return null
            val total = ByteArray(DoipProtocol.HEADER_SIZE + len.toInt())
            System.arraycopy(header, 0, total, 0, DoipProtocol.HEADER_SIZE)
            if (len > 0 && !readFully(input, total, len.toInt(), DoipProtocol.HEADER_SIZE)) return null
            return DoipProtocol.parseSingleFrame(total)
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

        internal fun formatUdsAsCan11IsoTp(ecu: String, payload: ByteArray): String {
            if (payload.size <= 7) {
                val lenHex = hex2(payload.size)
                val body = payload.joinToString(" ") { hex2(it.toInt()) }
                return "$ecu $lenHex $body"
            }
            val lines = mutableListOf<String>()
            val ffHi = 0x10 or ((payload.size ushr 8) and 0x0F)
            val ffLo = payload.size and 0xFF
            lines += "$ecu ${hex2(ffHi)} ${hex2(ffLo)} " +
                payload.copyOfRange(0, 6).joinToString(" ") { hex2(it.toInt()) }
            var offset = 6
            var seq = 1
            while (offset < payload.size) {
                val end = minOf(offset + 7, payload.size)
                val slice = payload.copyOfRange(offset, end).map { it.toInt() and 0xFF }.toMutableList()
                while (slice.size < 7) slice += 0xAA
                lines += "$ecu ${hex2(0x20 or (seq and 0x0F))} " + slice.joinToString(" ") { hex2(it) }
                offset = end
                seq = (seq + 1) and 0x0F
            }
            return lines.joinToString("\n")
        }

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
                        val deadline = System.currentTimeMillis() + timeoutMs
                        val buf = ByteArray(256)
                        while (System.currentTimeMillis() < deadline) {
                            val pkt = DatagramPacket(buf, buf.size)
                            val received = runCatching {
                                sock.receive(pkt)
                                true
                            }.getOrDefault(false)
                            if (!received) continue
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

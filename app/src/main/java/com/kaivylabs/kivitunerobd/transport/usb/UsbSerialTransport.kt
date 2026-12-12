package com.kaivylabs.kivitunerobd.transport.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportCapabilities
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import com.kaivylabs.kivitunerobd.transport.TransportType
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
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
 * Native Android USB Host serial transport supporting FTDI, CP210x, CH34x, PL2303, and CDC-ACM.
 * Performs chip UART control setup, ATI auto-baud probing, FTDI status byte stripping, and detach watching.
 */
class UsbSerialTransport(
    private val context: Context,
    private val deviceId: Int,
    private val deviceName: String,
    private val chipFamily: UsbChipFamily,
    private val preferredBaud: Int? = null,
    private val skipAtiAutoBaud: Boolean = false
) : ObdTransport {

    private val _incomingBytes = Channel<ByteArray>(capacity = 32)
    override val incomingBytes: ReceiveChannel<ByteArray> = _incomingBytes
    override val transportType: TransportType = TransportType.USB_OTG
    override val capabilities: TransportCapabilities = TransportCapabilities(
        maxWriteBytes = 64,
        supportsMultiPidRequests = true,
        displayName = "USB OTG ($deviceName)"
    )

    @Volatile
    override var isOpen: Boolean = false
        private set

    override val generationId: Long = nextGeneration.incrementAndGet()

    private val writeMutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var connection: UsbDeviceConnection? = null
    private var claimedInterfaces: List<UsbInterface> = emptyList()
    private var readEndpoint: UsbEndpoint? = null
    private var writeEndpoint: UsbEndpoint? = null
    private var activeDevice: UsbDevice? = null
    private var readerJob: Job? = null
    private var detachReceiver: BroadcastReceiver? = null

    override suspend fun open() {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: throw IOException("Android USB host service is unavailable.")
        val device = manager.deviceList.values.firstOrNull { it.deviceId == deviceId }
            ?: throw IOException("USB adapter '$deviceName' is not connected.")

        if (!manager.hasPermission(device)) {
            val granted = UsbOtgScanner(context).requestPermission(device.deviceId)
            if (!granted) {
                throw SecurityException("USB permission denied for $deviceName.")
            }
        }

        withContext(Dispatchers.IO) {
            val conn = manager.openDevice(device)
                ?: throw IOException("Unable to open USB device '$deviceName'.")

            val endpoints = locateAndClaimEndpoints(conn, device)
            if (endpoints == null) {
                conn.close()
                throw IOException("No serial bulk IN/OUT endpoints found on '$deviceName'.")
            }

            connection = conn
            activeDevice = device
            claimedInterfaces = endpoints.claimedInterfaces
            readEndpoint = endpoints.readEndpoint
            writeEndpoint = endpoints.writeEndpoint

            initializeChipControl(conn, chipFamily)
            val resolvedBaud = if (skipAtiAutoBaud) {
                val targetBaud = preferredBaud ?: 8192
                configureBaudRate(conn, chipFamily, targetBaud)
                targetBaud
            } else {
                UsbAutoBaudProber.probeBaud(
                    preferredBaud = preferredBaud,
                    configureBaud = { baud -> configureBaudRate(conn, chipFamily, baud) },
                    exchangeAti = { probeAtiOnce(conn, endpoints.readEndpoint, endpoints.writeEndpoint) }
                ) ?: run {
                    val fallbackBaud = 38_400
                    configureBaudRate(conn, chipFamily, fallbackBaud)
                    fallbackBaud
                }
            }
            if (resolvedBaud <= 0) {
                throw IOException("Invalid USB baud rate selected.")
            }

            isOpen = true
            registerDetachWatcher(device)
            startReaderLoop(conn, endpoints.readEndpoint)
        }
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isOpen) throw TransportClosedException("USB transport is closed.")
        val conn = connection ?: throw TransportClosedException("USB connection unavailable.")
        val outEp = writeEndpoint ?: throw TransportClosedException("USB OUT endpoint unavailable.")

        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val step = outEp.maxPacketSize.coerceAtLeast(16)
                var offset = 0
                while (offset < bytes.size) {
                    if (!isOpen) throw TransportClosedException("USB transport closed during write.")
                    val chunkSize = minOf(step, bytes.size - offset)
                    val chunk = bytes.copyOfRange(offset, offset + chunkSize)
                    val written = conn.bulkTransfer(outEp, chunk, chunk.size, WRITE_TIMEOUT_MS)
                    if (written <= 0) {
                        throw IOException("USB bulk write failed (status=$written).")
                    }
                    offset += written
                }
            }
        }
    }

    suspend fun configureBaud(baudRate: Int) {
        val conn = connection ?: throw TransportClosedException("USB connection unavailable.")
        withContext(Dispatchers.IO) {
            if (!configureBaudRate(conn, chipFamily, baudRate)) {
                throw IOException("USB adapter rejected the requested baud rate.")
            }
        }
    }

    /** Controls UART TX break line for 25ms KWP2000 Fast-Init or 5-baud K-Line wakeups. */
    suspend fun setBreak(enabled: Boolean): Boolean {
        val conn = connection ?: return false
        return withContext(Dispatchers.IO) {
            when (chipFamily) {
                UsbChipFamily.FTDI -> {
                    val value = if (enabled) 0x4008 else 0x0008
                    conn.controlTransfer(REQ_OUT_VENDOR, 0x04, value, 0, null, 0, CTRL_TIMEOUT_MS)
                }
                UsbChipFamily.CP210X -> {
                    conn.controlTransfer(REQ_OUT_VENDOR_IFC, 0x05, if (enabled) 1 else 0, 0, null, 0, CTRL_TIMEOUT_MS)
                }
                UsbChipFamily.CDC_ACM, UsbChipFamily.PL2303 -> {
                    conn.controlTransfer(REQ_OUT_CLASS_IFC, 0x23, if (enabled) 0xFFFF else 0x0000, 0, null, 0, CTRL_TIMEOUT_MS)
                }
                UsbChipFamily.CH34X -> setNativeCh34xBreak(conn, enabled)
            } >= 0
        }
    }

    private var ch34xBreakRegisters: Int? = null

    private fun setNativeCh34xBreak(conn: UsbDeviceConnection, enabled: Boolean): Int {
        val device = activeDevice ?: return -1
        if (device.vendorId != 0x1A86 || device.productId !in setOf(0x5523, 0x7522, 0x7523)) return -1

        // Probe for hardware break support as in the Linux ch341 driver. Some variants stall this request.
        val registers = if (enabled) {
            val bytes = ByteArray(2)
            val length = conn.controlTransfer(0xC0, 0x95, CH34X_BREAK_REGISTERS, 0, bytes, bytes.size, CTRL_TIMEOUT_MS)
            if (length != bytes.size) return -1
            (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        } else {
            ch34xBreakRegisters ?: return -1
        }
        val value = UsbSerialChip.ch34xBreakRegisterValue(registers, enabled)
        var result = -1
        try {
            result = conn.controlTransfer(REQ_OUT_VENDOR, 0x9A, CH34X_BREAK_REGISTERS, value, null, 0, CTRL_TIMEOUT_MS)
            if (result >= 0) ch34xBreakRegisters = registers.takeIf { enabled }
            return result
        } finally {
            if (enabled && result < 0) {
                // The adapter may have applied the write before the transfer failed.
                val restore = UsbSerialChip.ch34xBreakRegisterValue(registers, enabled = false)
                runCatching {
                    conn.controlTransfer(REQ_OUT_VENDOR, 0x9A, CH34X_BREAK_REGISTERS, restore, null, 0, CTRL_TIMEOUT_MS)
                }
            }
        }
    }

    override suspend fun close() {
        isOpen = false
        unregisterDetachWatcher()
        readerJob?.cancel()
        readerJob = null
        ioScope.cancel()

        val conn = connection
        val claimed = claimedInterfaces
        connection = null
        claimedInterfaces = emptyList()
        readEndpoint = null
        writeEndpoint = null
        activeDevice = null
        ch34xBreakRegisters = null

        if (conn != null) {
            for (intf in claimed) {
                runCatching { conn.releaseInterface(intf) }
            }
            runCatching { conn.close() }
        }
        _incomingBytes.close()
    }

    private fun startReaderLoop(conn: UsbDeviceConnection, inEp: UsbEndpoint) {
        val pktSize = inEp.maxPacketSize.coerceAtLeast(64)
        val buffer = ByteArray(pktSize * 4)
        readerJob = ioScope.launch {
            try {
                while (isActive && isOpen) {
                    val read = conn.bulkTransfer(inEp, buffer, buffer.size, READ_TIMEOUT_MS)
                    if (read > 0) {
                        val payload = if (chipFamily == UsbChipFamily.FTDI) {
                            UsbSerialChip.stripFtdiModemStatus(buffer, read, pktSize)
                        } else {
                            buffer.copyOf(read)
                        }
                        if (payload.isNotEmpty()) {
                            _incomingBytes.send(payload)
                        }
                    } else if (read < 0) {
                        // Timed out waiting for incoming bulk packet; loop unless disconnected.
                        delay(4L)
                    }
                }
            } finally {
                isOpen = false
                _incomingBytes.close()
            }
        }
    }

    private suspend fun probeAtiOnce(
        conn: UsbDeviceConnection,
        inEp: UsbEndpoint,
        outEp: UsbEndpoint
    ): ByteArray {
        val pktSize = inEp.maxPacketSize.coerceAtLeast(64)
        val drainBuf = ByteArray(pktSize)
        repeat(3) {
            val drained = conn.bulkTransfer(inEp, drainBuf, drainBuf.size, 30)
            if (drained <= 0) return@repeat
        }

        val cmd = "ATI\r".toByteArray(Charsets.US_ASCII)
        val sent = conn.bulkTransfer(outEp, cmd, cmd.size, 250)
        if (sent <= 0) return ByteArray(0)

        val deadline = System.currentTimeMillis() + 350L
        val collected = ArrayList<Byte>(64)
        val readBuf = ByteArray(pktSize)
        while (System.currentTimeMillis() < deadline) {
            val count = conn.bulkTransfer(inEp, readBuf, readBuf.size, 60)
            if (count > 0) {
                val payload = if (chipFamily == UsbChipFamily.FTDI) {
                    UsbSerialChip.stripFtdiModemStatus(readBuf, count, pktSize)
                } else {
                    readBuf.copyOf(count)
                }
                for (b in payload) collected += b
                if (payload.any { it == '>'.code.toByte() }) {
                    break
                }
            } else {
                delay(15L)
            }
        }
        return collected.toByteArray()
    }

    private fun registerDetachWatcher(target: UsbDevice) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                val detached = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (detached?.deviceId == target.deviceId) {
                    ioScope.launch { close() }
                }
            }
        }
        detachReceiver = receiver
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun unregisterDetachWatcher() {
        val receiver = detachReceiver ?: return
        detachReceiver = null
        runCatching { context.unregisterReceiver(receiver) }
    }

    private data class EndpointSelection(
        val claimedInterfaces: List<UsbInterface>,
        val readEndpoint: UsbEndpoint,
        val writeEndpoint: UsbEndpoint
    )

    private fun locateAndClaimEndpoints(
        conn: UsbDeviceConnection,
        device: UsbDevice
    ): EndpointSelection? {
        val claimed = mutableListOf<UsbInterface>()
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            var foundIn: UsbEndpoint? = null
            var foundOut: UsbEndpoint? = null
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN && foundIn == null) foundIn = ep
                    if (ep.direction == UsbConstants.USB_DIR_OUT && foundOut == null) foundOut = ep
                }
            }
            if (conn.claimInterface(intf, true)) {
                claimed += intf
            }
            if (foundIn != null && foundOut != null && inEp == null && outEp == null) {
                inEp = foundIn
                outEp = foundOut
            }
        }

        // Handle composite CDC-ACM (COMM on interface 0, DATA bulk pair on interface 1).
        if (inEp == null || outEp == null) {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                for (e in 0 until intf.endpointCount) {
                    val ep = intf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN && inEp == null) inEp = ep
                        if (ep.direction == UsbConstants.USB_DIR_OUT && outEp == null) outEp = ep
                    }
                }
            }
        }

        val resolvedIn = inEp
        val resolvedOut = outEp
        return if (resolvedIn != null && resolvedOut != null) {
            EndpointSelection(claimed, resolvedIn, resolvedOut)
        } else {
            claimed.forEach { runCatching { conn.releaseInterface(it) } }
            null
        }
    }

    private fun initializeChipControl(conn: UsbDeviceConnection, family: UsbChipFamily) {
        when (family) {
            UsbChipFamily.FTDI -> {
                // Reset SIO, purge RX/TX, set 8N1, assert DTR + RTS.
                conn.controlTransfer(REQ_OUT_VENDOR, 0x00, 0x0000, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x00, 0x0001, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x00, 0x0002, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x04, 0x0008, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x01, 0x0303, 0, null, 0, CTRL_TIMEOUT_MS)
                // Lower FTDI latency timer from default 16ms to 2ms for crisp K-Line turnaround.
                conn.controlTransfer(REQ_OUT_VENDOR, 0x09, 0x0002, 0, null, 0, CTRL_TIMEOUT_MS)
            }
            UsbChipFamily.CP210X -> {
                // Enable UART (IFC_ENABLE = 1), 8N1, DTR + RTS.
                conn.controlTransfer(REQ_OUT_VENDOR_IFC, 0x00, 0x0001, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR_IFC, 0x03, 0x0800, 0, null, 0, CTRL_TIMEOUT_MS)
                conn.controlTransfer(REQ_OUT_VENDOR_IFC, 0x07, 0x0303, 0, null, 0, CTRL_TIMEOUT_MS)
            }
            UsbChipFamily.CH34X -> {
                conn.controlTransfer(REQ_OUT_VENDOR, 0xA1, 0x0000, 0, null, 0, CTRL_TIMEOUT_MS)
                // Assert DTR/RTS (active-low bits in CH34x).
                conn.controlTransfer(REQ_OUT_VENDOR, 0xA4, 0xFF9F, 0, null, 0, CTRL_TIMEOUT_MS)
            }
            UsbChipFamily.PL2303 -> {
                conn.controlTransfer(REQ_OUT_CLASS_IFC, 0x22, 0x0003, 0, null, 0, CTRL_TIMEOUT_MS)
            }
            UsbChipFamily.CDC_ACM -> {
                // Assert DTR + RTS (SET_CONTROL_LINE_STATE = 0x22, bits 0|1).
                conn.controlTransfer(REQ_OUT_CLASS_IFC, 0x22, 0x0003, 0, null, 0, CTRL_TIMEOUT_MS)
            }
        }
    }

    private fun configureBaudRate(conn: UsbDeviceConnection, family: UsbChipFamily, baudRate: Int): Boolean =
        when (family) {
            UsbChipFamily.FTDI -> {
                val (valReg, idxReg) = UsbSerialChip.ftdiBaudDivisor(baudRate)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x03, valReg, idxReg, null, 0, CTRL_TIMEOUT_MS) >= 0
            }
            UsbChipFamily.CP210X -> {
                val baudBytes = byteArrayOf(
                    (baudRate and 0xFF).toByte(),
                    ((baudRate ushr 8) and 0xFF).toByte(),
                    ((baudRate ushr 16) and 0xFF).toByte(),
                    ((baudRate ushr 24) and 0xFF).toByte()
                )
                conn.controlTransfer(REQ_OUT_VENDOR_IFC, 0x1E, 0, 0, baudBytes, baudBytes.size, CTRL_TIMEOUT_MS) == baudBytes.size
            }
            UsbChipFamily.CH34X -> {
                val (reg1312, reg0f2c) = UsbSerialChip.ch34xBaudDivisor(baudRate)
                conn.controlTransfer(REQ_OUT_VENDOR, 0x9A, 0x1312, reg1312, null, 0, CTRL_TIMEOUT_MS) >= 0 &&
                    conn.controlTransfer(REQ_OUT_VENDOR, 0x9A, 0x0F2C, reg0f2c, null, 0, CTRL_TIMEOUT_MS) >= 0
            }
            UsbChipFamily.PL2303, UsbChipFamily.CDC_ACM -> {
                val lineCoding = UsbSerialChip.cdcLineCodingBytes(baudRate)
                conn.controlTransfer(REQ_OUT_CLASS_IFC, 0x20, 0, 0, lineCoding, lineCoding.size, CTRL_TIMEOUT_MS) == lineCoding.size
            }
        }

    private companion object {
        val nextGeneration = AtomicLong(0L)
        const val REQ_OUT_CLASS_IFC = 0x21
        const val REQ_OUT_VENDOR = 0x40
        const val CH34X_BREAK_REGISTERS = 0x1805
        const val REQ_OUT_VENDOR_IFC = 0x41
        const val CTRL_TIMEOUT_MS = 1_000
        const val READ_TIMEOUT_MS = 100
        const val WRITE_TIMEOUT_MS = 1_500
    }
}

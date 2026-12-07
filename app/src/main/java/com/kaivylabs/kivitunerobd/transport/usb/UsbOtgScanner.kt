package com.kaivylabs.kivitunerobd.transport.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class UsbSerialDeviceInfo(
    val deviceId: Int,
    val deviceName: String,
    val displayName: String,
    val vendorId: Int,
    val productId: Int,
    val chipFamily: UsbChipFamily,
    val hasPermission: Boolean
) {
    val vidPidLabel: String
        get() = String.format(Locale.US, "%04X:%04X", vendorId, productId)
}

/** Discovers attached Android USB OTG serial OBD adapters and requests host permission safely. */
class UsbOtgScanner(private val context: Context) {

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    fun scanDevices(): List<UsbSerialDeviceInfo> {
        val manager = usbManager ?: return emptyList()
        return manager.deviceList.values.mapNotNull { device ->
            val family = resolveFamily(device) ?: return@mapNotNull null
            val friendlyName = device.productName?.trim()?.takeIf { it.isNotEmpty() }
                ?: "${family.displayName} OBD Adapter"
            UsbSerialDeviceInfo(
                deviceId = device.deviceId,
                deviceName = device.deviceName,
                displayName = friendlyName,
                vendorId = device.vendorId,
                productId = device.productId,
                chipFamily = family,
                hasPermission = manager.hasPermission(device)
            )
        }.sortedBy { it.displayName }
    }

    suspend fun requestPermission(deviceId: Int, timeoutMs: Long = 20_000L): Boolean {
        val manager = usbManager ?: return false
        val device = manager.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return false
        if (manager.hasPermission(device)) return true

        val deferred = CompletableDeferred<Boolean>()
        val action = "${context.packageName}.USB_PERMISSION.$deviceId"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != action) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) ||
                    manager.hasPermission(device)
                deferred.complete(granted)
            }
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val permissionIntent = Intent(action).apply {
            setPackage(context.packageName)
        }
        val pendingIntent = PendingIntent.getBroadcast(context, deviceId, permissionIntent, flags)

        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(action),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        return try {
            manager.requestPermission(device, pendingIntent)
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: manager.hasPermission(device)
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    companion object {
        fun resolveFamily(device: UsbDevice): UsbChipFamily? {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                UsbSerialChip.match(device.vendorId, device.productId, intf.interfaceClass)?.let {
                    return it
                }
                if (hasBulkPair(intf)) {
                    UsbSerialChip.match(device.vendorId, device.productId, UsbSerialChip.USB_CLASS_COMM)?.let {
                        return it
                    }
                }
            }
            return UsbSerialChip.match(device.vendorId, device.productId)
        }

        private fun hasBulkPair(intf: android.hardware.usb.UsbInterface): Boolean {
            var hasIn = false
            var hasOut = false
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true
                    if (ep.direction == UsbConstants.USB_DIR_OUT) hasOut = true
                }
            }
            return hasIn && hasOut
        }
    }
}

package com.kaivylabs.kivitunerobd.transport.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.kaivylabs.kivitunerobd.core.result.AppResult
import com.kaivylabs.kivitunerobd.transport.AdapterDevice
import com.kaivylabs.kivitunerobd.transport.ObdDeviceRanker
import com.kaivylabs.kivitunerobd.transport.TransportType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/** Queries paired Bluetooth Classic devices and runs bounded nearby discovery. */
object BluetoothClassicScanner {

    @SuppressLint("MissingPermission")
    fun getPairedDevices(context: Context): AppResult<List<AdapterDevice>> {
        if (!BluetoothPermissions.hasConnectPermission(context)) {
            return AppResult.Failure("Bluetooth connect permission is required to list paired adapters.")
        }
        val adapter = bluetoothAdapter(context)
            ?: return AppResult.Failure("Bluetooth is not available on this device.")
        if (!adapter.isEnabled) {
            return AppResult.Failure("Bluetooth is turned off.")
        }

        val devices = adapter.bondedDevices
            .orEmpty()
            .filter { device ->
                device.type != BluetoothDevice.DEVICE_TYPE_LE
            }
            .map { device ->
                val name = device.name?.takeIf { it.isNotBlank() } ?: device.address
                AdapterDevice(
                    id = device.address,
                    name = name,
                    address = device.address,
                    transportType = TransportType.BLUETOOTH_CLASSIC,
                    isPaired = true,
                    isLikelyObd = ObdDeviceRanker.isLikelyObdName(name)
                )
            }
        return AppResult.Success(ObdDeviceRanker.rank(devices))
    }

    @SuppressLint("MissingPermission")
    fun discoverDevices(
        context: Context,
        durationMs: Long = 12_000L
    ): Flow<List<AdapterDevice>> = callbackFlow {
        if (!BluetoothPermissions.hasScanPermissions(context) ||
            !BluetoothPermissions.hasConnectPermission(context)
        ) {
            close(SecurityException("Bluetooth scan permission is missing."))
            return@callbackFlow
        }
        val adapter = bluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            close(IllegalStateException("Bluetooth adapter is unavailable or disabled."))
            return@callbackFlow
        }
        if (!BluetoothPermissions.isLocationEnabledIfRequired(context)) {
            close(IllegalStateException("Location services must be enabled on Android 11 and below for discovery."))
            return@callbackFlow
        }

        val discovered = linkedMapOf<String, AdapterDevice>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = parcelableDevice(intent) ?: return
                        if (device.type == BluetoothDevice.DEVICE_TYPE_LE) return
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                            .takeIf { it != Short.MIN_VALUE }
                            ?.toInt()
                        val name = device.name?.takeIf { it.isNotBlank() } ?: device.address
                        val entry = AdapterDevice(
                            id = device.address,
                            name = name,
                            address = device.address,
                            transportType = TransportType.BLUETOOTH_CLASSIC,
                            rssi = rssi,
                            isPaired = device.bondState == BluetoothDevice.BOND_BONDED,
                            isLikelyObd = ObdDeviceRanker.isLikelyObdName(name)
                        )
                        discovered[device.address] = entry
                        trySend(ObdDeviceRanker.rank(discovered.values.toList()))
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        close()
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (adapter.isDiscovering) {
            adapter.cancelDiscovery()
        }
        adapter.startDiscovery()

        val timeoutJob = launch {
            delay(durationMs)
            close()
        }

        awaitClose {
            timeoutJob.cancel()
            runCatching {
                if (BluetoothPermissions.hasScanPermissions(context) && adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
            }
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private fun bluetoothAdapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @Suppress("DEPRECATION")
    private fun parcelableDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
}

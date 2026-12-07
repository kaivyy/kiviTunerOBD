package com.kaivylabs.kivitunerobd.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.kaivylabs.kivitunerobd.transport.AdapterDevice
import com.kaivylabs.kivitunerobd.transport.ObdDeviceRanker
import com.kaivylabs.kivitunerobd.transport.TransportType
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothPermissions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/**
 * Unfiltered BLE scanner for ELM327 GATT adapters.
 * Many dongles omit UART service UUIDs from advertising packets, so scanning unfiltered
 * and ranking by name + advertised UUID ensures all adapters remain discoverable.
 */
object BleScanner {

    @SuppressLint("MissingPermission")
    fun scanDevices(
        context: Context,
        durationMs: Long = 12_000L
    ): Flow<List<AdapterDevice>> = callbackFlow {
        if (!BluetoothPermissions.hasScanPermissions(context)) {
            close(SecurityException("BLE scan permission is required."))
            return@callbackFlow
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            close(IllegalStateException("Bluetooth LE scanner is unavailable or disabled."))
            return@callbackFlow
        }
        if (!BluetoothPermissions.isLocationEnabledIfRequired(context)) {
            close(IllegalStateException("Location services must be enabled on Android 11 and below for BLE scan."))
            return@callbackFlow
        }

        val discovered = linkedMapOf<String, AdapterDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                recordResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::recordResult)
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("BLE scan failed with code $errorCode"))
            }

            private fun recordResult(result: ScanResult) {
                val device = result.device ?: return
                val advName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                val btName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                val displayName = advName ?: btName ?: device.address
                val hasKnownService = result.scanRecord?.serviceUuids.orEmpty()
                    .any { BleGattProfile.isKnownServiceUuid(it.uuid.toString()) }
                val likelyObd = hasKnownService || ObdDeviceRanker.isLikelyObdName(displayName)

                discovered[device.address] = AdapterDevice(
                    id = device.address,
                    name = displayName,
                    address = device.address,
                    transportType = TransportType.BLE,
                    rssi = result.rssi,
                    isPaired = false,
                    isLikelyObd = likelyObd
                )
                trySend(ObdDeviceRanker.rank(discovered.values.toList()))
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, callback)

        val timeoutJob = launch {
            delay(durationMs)
            close()
        }

        awaitClose {
            timeoutJob.cancel()
            runCatching {
                if (BluetoothPermissions.hasScanPermissions(context)) {
                    scanner.stopScan(callback)
                }
            }
        }
    }
}

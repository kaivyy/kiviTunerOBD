package com.kaivylabs.kivitunerobd.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.result.AppResult
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedBadgeLabel
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.transport.AdapterDevice
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.ble.BleScanner
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothClassicScanner
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothPermissions
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun BluetoothClassicScreen(
    connectionCoordinator: ConnectionCoordinator,
    onConnect: (ConnectionTarget) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val connectionState by connectionCoordinator.connectionState.collectAsStateWithLifecycle()

    var hasConnectPerm by remember { mutableStateOf(BluetoothPermissions.hasConnectPermission(context)) }
    var hasScanPerm by remember { mutableStateOf(BluetoothPermissions.hasScanPermissions(context)) }
    var pairedDevices by remember { mutableStateOf<List<AdapterDevice>>(emptyList()) }
    var nearbyDevices by remember { mutableStateOf<List<AdapterDevice>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun refreshPaired() {
        when (val res = BluetoothClassicScanner.getPairedDevices(context)) {
            is AppResult.Success -> {
                pairedDevices = res.value
                statusMessage = if (res.value.isEmpty()) {
                    localizedText(
                        language,
                        "No paired Classic Bluetooth adapters found.",
                        "Tidak ditemukan adaptor Bluetooth Classic yang terpasang."
                    )
                } else {
                    null
                }
            }
            is AppResult.Failure -> {
                pairedDevices = emptyList()
                statusMessage = res.message
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasConnectPerm = BluetoothPermissions.hasConnectPermission(context)
        hasScanPerm = BluetoothPermissions.hasScanPermissions(context)
        if (hasConnectPerm) {
            refreshPaired()
        }
    }

    LaunchedEffect(hasConnectPerm) {
        if (hasConnectPerm) refreshPaired()
    }

    DisposableEffect(Unit) {
        onDispose { scanJob?.cancel() }
    }

    KiviSubpageScaffold(
        title = "Bluetooth Classic",
        subtitle = "Status: ${connectionState.localizedBadgeLabel(language)}",
        onBack = onBack,
        modifier = modifier
    ) {
        if (!hasConnectPerm || !hasScanPerm) {
            val missing = BluetoothPermissions.requiredScanPermissions()
            Text(
                text = kiviText(
                    "Grant Bluetooth permissions to list paired ELM327 SPP dongles or scan nearby devices.",
                    "Berikan izin Bluetooth untuk melihat dongle ELM327 SPP yang terpasang atau memindai sekitar."
                ),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
            KiviPrimaryButton(
                text = kiviText("Grant Permission", "Berikan Izin"),
                onClick = { permLauncher.launch(missing.toTypedArray()) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KiviSecondaryButton(
                    text = kiviText("Refresh Paired", "Muat Ulang"),
                    onClick = { refreshPaired() },
                    modifier = Modifier.weight(1f)
                )
                KiviPrimaryButton(
                    text = if (isScanning) kiviText("Stop Scan", "Hentikan") else kiviText("Scan Nearby", "Pindai Sekitar"),
                    onClick = {
                        if (isScanning) {
                            scanJob?.cancel()
                            isScanning = false
                        } else {
                            nearbyDevices = emptyList()
                            statusMessage = null
                            isScanning = true
                            scanJob = scope.launch {
                                BluetoothClassicScanner.discoverDevices(context)
                                    .catch { err ->
                                        statusMessage = err.message ?: localizedText(
                                            language,
                                            "Classic discovery failed.",
                                            "Pencarian Bluetooth Classic gagal."
                                        )
                                        isScanning = false
                                    }
                                    .collect { list -> nearbyDevices = list }
                                isScanning = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        statusMessage?.let { msg ->
            Text(msg, style = KiviTypography.caption, color = colors.warning)
        }

        if (pairedDevices.isNotEmpty()) {
            Text(
                kiviText("Paired Devices", "Perangkat Terpasang"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            pairedDevices.forEach { device ->
                DevicePickerRow(device = device) {
                    scanJob?.cancel()
                    isScanning = false
                    onConnect(ConnectionTarget.BluetoothClassic(device.name, device.address))
                }
            }
        }

        if (nearbyDevices.isNotEmpty()) {
            Text(
                kiviText("Discovered Nearby", "Ditemukan di Sekitar"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            nearbyDevices.forEach { device ->
                DevicePickerRow(device = device) {
                    scanJob?.cancel()
                    isScanning = false
                    onConnect(ConnectionTarget.BluetoothClassic(device.name, device.address))
                }
            }
        }
    }
}

@Composable
fun BleAdapterScreen(
    connectionCoordinator: ConnectionCoordinator,
    onConnect: (ConnectionTarget) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val connectionState by connectionCoordinator.connectionState.collectAsStateWithLifecycle()

    var hasScanPerm by remember { mutableStateOf(BluetoothPermissions.hasScanPermissions(context)) }
    var devices by remember { mutableStateOf<List<AdapterDevice>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun startBleScan() {
        scanJob?.cancel()
        devices = emptyList()
        statusMessage = null
        isScanning = true
        scanJob = scope.launch {
            BleScanner.scanDevices(context)
                .catch { err ->
                    statusMessage = err.message ?: localizedText(
                        language,
                        "BLE scan failed.",
                        "Pemindaian BLE gagal."
                    )
                    isScanning = false
                }
                .collect { list -> devices = list }
            isScanning = false
            if (devices.isEmpty() && statusMessage == null) {
                statusMessage = localizedText(
                    language,
                    "No BLE adapters found. Ensure ignition and adapter power are on.",
                    "Adaptor BLE tidak ditemukan. Pastikan kunci kontak ON dan adaptor menyala."
                )
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasScanPerm = BluetoothPermissions.hasScanPermissions(context)
        if (hasScanPerm) {
            startBleScan()
        }
    }

    LaunchedEffect(hasScanPerm) {
        if (hasScanPerm) startBleScan()
    }

    DisposableEffect(Unit) {
        onDispose { scanJob?.cancel() }
    }

    val likelyObd = devices.filter { it.isLikelyObd }
    val otherDevices = devices.filterNot { it.isLikelyObd }

    KiviSubpageScaffold(
        title = kiviText("BLE Adapters", "Adaptor BLE"),
        subtitle = "Status: ${connectionState.localizedBadgeLabel(language)}",
        onBack = onBack,
        modifier = modifier
    ) {
        if (!hasScanPerm) {
            Text(
                text = kiviText(
                    "Grant Bluetooth scan permissions to discover BLE ELM327 adapters (FFF0, FFE0, 18F0, ISSC, Nordic).",
                    "Berikan izin pemindaian Bluetooth untuk mendeteksi adaptor BLE ELM327 (FFF0, FFE0, 18F0, ISSC, Nordic)."
                ),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
            KiviPrimaryButton(
                text = kiviText("Grant BLE Permission", "Berikan Izin BLE"),
                onClick = { permLauncher.launch(BluetoothPermissions.requiredScanPermissions().toTypedArray()) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            KiviPrimaryButton(
                text = if (isScanning) kiviText("Stop Scan", "Hentikan") else kiviText("Rescan BLE", "Pindai Ulang BLE"),
                onClick = {
                    if (isScanning) {
                        scanJob?.cancel()
                        isScanning = false
                    } else {
                        startBleScan()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (isScanning) {
            Text(
                kiviText("Scanning nearby BLE devices...", "Memindai perangkat BLE terdekat..."),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }

        statusMessage?.let { msg ->
            Text(msg, style = KiviTypography.caption, color = colors.warning)
        }

        if (likelyObd.isNotEmpty()) {
            Text(
                kiviText("OBD-II Adapters", "Adaptor OBD-II"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            likelyObd.forEach { device ->
                DevicePickerRow(device = device) {
                    scanJob?.cancel()
                    isScanning = false
                    onConnect(ConnectionTarget.Ble(device.name, device.address))
                }
            }
        }

        if (otherDevices.isNotEmpty()) {
            Text(
                kiviText("Other Bluetooth Devices", "Perangkat Bluetooth Lainnya"),
                style = KiviTypography.cardTitle,
                color = colors.textSecondary
            )
            otherDevices.forEach { device ->
                DevicePickerRow(device = device) {
                    scanJob?.cancel()
                    isScanning = false
                    onConnect(ConnectionTarget.Ble(device.name, device.address))
                }
            }
        }
    }
}

@Composable
fun ConnectionDiagnosticsScreen(
    connectionCoordinator: ConnectionCoordinator,
    onConnect: (ConnectionTarget) -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val state by connectionCoordinator.connectionState.collectAsStateWithLifecycle()
    val initReport by connectionCoordinator.initReport.collectAsStateWithLifecycle()
    val capReport by connectionCoordinator.capabilityReport.collectAsStateWithLifecycle()
    val traces by connectionCoordinator.commandTraces.collectAsStateWithLifecycle()
    val isSimulated by connectionCoordinator.isSimulatedSession.collectAsStateWithLifecycle()
    var capabilityStatus by remember { mutableStateOf<String?>(null) }

    KiviSubpageScaffold(
        title = kiviText("Connection Diagnostics", "Diagnostik Koneksi"),
        subtitle = "Status: ${state.localizedBadgeLabel(language)}" + if (isSimulated) {
            localizedText(language, " (SIMULATED)", " (SIMULASI)")
        } else {
            ""
        },
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = kiviText(
                    "What is Connection Diagnostics for?",
                    "Untuk apa Diagnostik Koneksi?"
                ),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "1. Adapter Check (when connected): inspects ELM327 firmware, OBD Pin-16 voltage, active ECU protocol, clone ATQQ behavior, and AT command latency.\n2. Protocol Simulator (offline test): runs virtual vehicle bus profiles below so you can test gauges, DTCs, and logs without a car.",
                    "1. Cek Adaptor (saat terhubung): membaca firmware ELM327, tegangan aki Pin-16, protokol ECU aktif, deteksi kloningan ATQQ, dan jejak latensi perintah AT.\n2. Simulator Protokol (uji offline): menjalankan profil bus mobil virtual di bawah agar semua menu dapat dicoba tanpa kendaraan."
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }

        if (state is ConnectionState.Error) {
            Text(
                text = (state as ConnectionState.Error).message,
                style = KiviTypography.caption,
                color = colors.danger
            )
        }

        initReport?.let { report ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = kiviText("Adapter & Vehicle Bus Report", "Laporan Adaptor & Bus Kendaraan"),
                    style = KiviTypography.cardTitle,
                    color = colors.textPrimary
                )
                Text("Firmware: ${report.firmwareId ?: "--"}", style = KiviTypography.caption, color = colors.textPrimary)
                Text(
                    kiviText(
                        "Description: ${report.deviceDescription ?: "--"}",
                        "Deskripsi: ${report.deviceDescription ?: "--"}"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                Text(
                    kiviText(
                        "OBD Pin-16 Voltage: ${report.batteryVoltage?.let { "${it}V" } ?: "--"}",
                        "Tegangan Pin-16 OBD: ${report.batteryVoltage?.let { "${it}V" } ?: "--"}"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                Text(
                    kiviText(
                        "Protocol: ${report.protocolDescription ?: report.protocol.displayName}",
                        "Protokol: ${report.protocolDescription ?: report.protocol.displayName}"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                Text(
                    kiviText(
                        "ECUs Detected: ${report.respondingEcus.joinToString(", ").ifEmpty { "--" }}",
                        "ECU Terdeteksi: ${report.respondingEcus.joinToString(", ").ifEmpty { "--" }}"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                report.voltageWarning?.let { warn ->
                    Text(warn, style = KiviTypography.caption, color = colors.warning)
                }
            }
        }

        if (state != ConnectionState.Disconnected || state.isSessionActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state != ConnectionState.Disconnected) {
                    KiviDangerButton(
                        text = kiviText("Disconnect", "Putuskan"),
                        onClick = onDisconnect,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (state.isSessionActive) {
                    KiviPrimaryButton(
                        text = kiviText("Verify Adapter", "Uji Adaptor"),
                        onClick = {
                            scope.launch {
                                capabilityStatus = localizedText(
                                    language,
                                    "Probing AT commands...",
                                    "Memeriksa dukungan perintah AT..."
                                )
                                connectionCoordinator.runCapabilityCheck()
                                capabilityStatus = null
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (state.isSessionActive) {
                Text(
                    text = kiviText(
                        "Verify Adapter probes ELM327 AT support and tests invalid ATQQ handling to detect fake-OK clone chips.",
                        "Uji Adaptor memeriksa dukungan perintah AT ELM327 dan menguji ATQQ tidak valid untuk mendeteksi chip kloningan fake-OK."
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
        }

        capabilityStatus?.let {
            Text(it, style = KiviTypography.caption, color = colors.textSecondary)
        }

        capReport?.let { cap ->
            Text(
                text = if (cap.flagsFakeOkClone) {
                    kiviText(
                        "Clone check: Warning, adapter responded OK to invalid ATQQ command.",
                        "Cek kloningan: Peringatan, adaptor menjawab OK pada perintah ATQQ yang tidak valid."
                    )
                } else {
                    kiviText(
                        "Clone check: Passed ATQQ validation (${cap.supportedCommands.size} AT commands supported).",
                        "Cek kloningan: Lulus validasi ATQQ (${cap.supportedCommands.size} perintah AT didukung)."
                    )
                },
                style = KiviTypography.caption,
                color = if (cap.flagsFakeOkClone) colors.warning else colors.success
            )
        }

        if (traces.isNotEmpty()) {
            Text(
                kiviText("Recent Command Trace", "Jejak Perintah Terakhir"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "Shows the latest AT/OBD command status and round-trip latency (ms) to diagnose timeouts or bus drops.",
                    "Menampilkan status perintah AT/OBD terakhir beserta waktu respons (ms) untuk melacak timeout atau gangguan koneksi."
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                traces.takeLast(8).forEach { tr ->
                    Text(
                        text = "${tr.command} -> ${if (tr.succeeded) "OK" else "FAIL"} (${tr.durationMs}ms)",
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = kiviText("Protocol Simulator (Test Only)", "Simulator Protokol (Khusus Uji)"),
            style = KiviTypography.cardTitle,
            color = colors.warning
        )
        Text(
            text = kiviText(
                "Tap any profile below to test gauges, trouble codes, and recording offline without connecting a physical vehicle.",
                "Pilih salah satu profil di bawah untuk menguji gauge, kode DTC, dan rekaman secara offline tanpa perlu menghubungkan mobil fisik."
            ),
            style = KiviTypography.caption,
            color = colors.textSecondary
        )
        val simProfiles = listOf(
            SimulatorProfileSpec(
                profile = SimulatorProfile.CAN11_DUAL_ECU,
                title = kiviText("Live Drive Cycle (CAN 11-bit)", "Simulasi Berkendara (CAN 11-bit)"),
                description = kiviText(
                    "Recommended demo mode. Dynamic RPM/speed/MAP/MAF/fuel trims across 2 ECUs plus Mode 01-0A data.",
                    "Mode demo utama. Mensimulasikan RPM/kecepatan/MAP/MAF/BBM dinamis di 2 ECU lengkap dengan diagnostik Mode 01-0A."
                )
            ),
            SimulatorProfileSpec(
                profile = SimulatorProfile.CAN29_SINGLE_ECU,
                title = "CAN 29-bit (18DAF110)",
                description = kiviText(
                    "Tests extended 29-bit CAN headers (used by many Honda and European vehicles) and single-ECU ISO-TP.",
                    "Menguji header CAN 29-bit (banyak dipakai mobil Honda/Eropa modern) dan framing ISO-TP 1 ECU."
                )
            ),
            SimulatorProfileSpec(
                profile = SimulatorProfile.LEGACY_ISO9141,
                title = "Legacy ISO 9141-2",
                description = kiviText(
                    "Tests older pre-2008 K-Line protocol timing, Mode 05 O2 sensor tests, and single-PID polling.",
                    "Menguji protokol K-Line mobil lama (pra-2008), uji sensor O2 Mode 05, dan pembacaan PID tunggal."
                )
            ),
            SimulatorProfileSpec(
                profile = SimulatorProfile.LOW_VOLTAGE_PIN16,
                title = kiviText("Low Pin-16 Voltage (<9V Failure)", "Tegangan Pin-16 Rendah (<9V Gagal)"),
                description = kiviText(
                    "Tests low car-battery protection (<9.0V warning) when reading OBD Pin-16 voltage during initialization.",
                    "Menguji peringatan tegangan aki drop (<9.0V) pada Pin-16 port OBD saat inisialisasi koneksi."
                )
            ),
            SimulatorProfileSpec(
                profile = SimulatorProfile.CLONE_FAKE_OK,
                title = kiviText("Fake-OK Clone Behavior", "Perilaku Kloningan Fake-OK"),
                description = kiviText(
                    "Simulates cheap ELM327 v2.1 clones that reply OK to unsupported commands; Verify Adapter flags this.",
                    "Mensimulasikan adaptor ELM327 v2.1 kloningan yang menjawab OK palsu; tombol Uji Adaptor akan mendeteksinya."
                )
            )
        )
        simProfiles.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 60.dp)
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .clickable(role = Role.Button) {
                        onConnect(
                            ConnectionTarget.Simulator(
                                profile = item.profile,
                                dynamicTelemetry = item.profile == SimulatorProfile.CAN11_DUAL_ECU
                            )
                        )
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = item.title,
                        style = KiviTypography.body,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.description,
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
                Text(
                    text = kiviText("Run", "Jalankan"),
                    style = KiviTypography.cardTitle,
                    color = colors.accentHighlight,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun ProtocolPickerScreen(
    selectedCode: Char,
    onSelect: (ObdProtocol) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    KiviSubpageScaffold(
        title = kiviText("OBD-II Protocol", "Protokol OBD-II"),
        subtitle = kiviText("Preferred ELM327 ATSPx protocol", "Protokol bawaan ELM327 ATSPx"),
        onBack = onBack,
        modifier = modifier
    ) {
        ObdProtocol.entries.forEach { proto ->
            val active = proto.code == selectedCode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clip(KiviShapes.Small)
                    .background(if (active) colors.activeCapsule else colors.surface)
                    .border(
                        width = 1.dp,
                        color = if (active) colors.accent else colors.border,
                        shape = KiviShapes.Small
                    )
                    .clickable(role = Role.RadioButton) {
                        onSelect(proto)
                        onBack()
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${proto.code}: ${proto.displayName}",
                    style = KiviTypography.body,
                    color = if (active) colors.navActiveText else colors.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (active) {
                    Text(
                        text = kiviText("Active", "Aktif"),
                        style = KiviTypography.caption,
                        color = colors.accentHighlight,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private data class SimulatorProfileSpec(
    val profile: SimulatorProfile,
    val title: String,
    val description: String
)

@Composable
private fun DevicePickerRow(
    device: AdapterDevice,
    onClick: () -> Unit
) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clip(KiviShapes.Small)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Small)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.name,
                style = KiviTypography.cardTitle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = device.address,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        device.rssi?.let { rssi ->
            Text(
                text = "$rssi dBm",
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

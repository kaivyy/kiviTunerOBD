package com.kaivylabs.kivitunerobd.features.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kaivylabs.kivitunerobd.BuildConfig
import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import com.kaivylabs.kivitunerobd.core.model.AirFuelUnit
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.DistanceUnit
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.PressureUnit
import com.kaivylabs.kivitunerobd.core.model.SpeedUnit
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UserPreferences
import com.kaivylabs.kivitunerobd.data.preferences.UserPreferencesStore
import com.kaivylabs.kivitunerobd.data.storage.StorageStats
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.components.stableNavigationBarsPadding
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedBadgeLabel
import com.kaivylabs.kivitunerobd.design.i18n.localizedName
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.navigation.AppRoutes
import com.kaivylabs.kivitunerobd.transport.UsbOtgSettings
import com.kaivylabs.kivitunerobd.transport.WifiEndpointSettings
import com.kaivylabs.kivitunerobd.updater.ApkInstallLauncher
import com.kaivylabs.kivitunerobd.updater.AppUpdateUiState
import com.kaivylabs.kivitunerobd.updater.UpdatePhase
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    connectionState: ConnectionState,
    userPreferences: UserPreferences,
    preferencesStore: UserPreferencesStore,
    storageStats: StorageStats,
    appLanguage: AppLanguage,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    customProfileCount: Int = 0,
    usbOtgSettings: UsbOtgSettings = UsbOtgSettings.defaultForProfile(activeProfile),
    wifiEndpointSettings: WifiEndpointSettings = WifiEndpointSettings.defaultForProfile(activeProfile),
    updateState: AppUpdateUiState = AppUpdateUiState(),
    onSelectLanguage: (AppLanguage) -> Unit,
    onOpenSubroute: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val scope = rememberCoroutineScope()
    val preferredProtocol = remember(userPreferences.preferredProtocolCode) {
        ObdProtocol.fromAtdpn(userPreferences.preferredProtocolCode.toString())
    }
    val batchStateLabel = if (userPreferences.multiPidBatchingEnabled) {
        kiviText("On", "Aktif")
    } else {
        kiviText("Off", "Mati")
    }
    val usbSubtitle = remember(usbOtgSettings) {
        val modeLabel = if (usbOtgSettings.rawMode) {
            if (usbOtgSettings.rawProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) {
                "Raw FTDI (K-Line)"
            } else {
                "Raw FTDI (ALDL)"
            }
        } else {
            "ELM327 USB"
        }
        val baudLabel = usbOtgSettings.preferredBaud?.let { "$it bps" } ?: "Auto-baud"
        "$modeLabel | $baudLabel"
    }
    val wifiSubtitle = remember(wifiEndpointSettings) {
        val modeLabel = if (wifiEndpointSettings.useDoipMode) "DoIP Ethernet" else "ELM327 Wi-Fi"
        val hostLabel = wifiEndpointSettings.host.ifBlank { WifiEndpointSettings.DEFAULT_HOST }
        val portLabel = wifiEndpointSettings.port.ifBlank {
            if (wifiEndpointSettings.useDoipMode) {
                WifiEndpointSettings.DEFAULT_DOIP_PORT
            } else {
                WifiEndpointSettings.DEFAULT_ELM_PORT
            }
        }
        "$modeLabel | $hostLabel:$portLabel"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SettingsSectionCard(title = kiviText("Guide", "Panduan")) {
            SettingsRowItem(
                icon = KiviIcons.BookOpen,
                title = kiviText("How to Use", "Panduan Penggunaan"),
                subtitle = kiviText(
                    "Illustrated step-by-step OBD-II setup and tips",
                    "Panduan visual lengkap pemasangan, koneksi, dan penggunaan"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_HOW_TO_USE) }
            )
        }

        SettingsSectionCard(title = kiviText("Connections", "Koneksi")) {
            SettingsRowItem(
                icon = KiviIcons.Bluetooth,
                title = kiviText("Bluetooth Classic Adapter", "Adaptor Bluetooth Classic"),
                subtitle = kiviText(
                    "Connect to paired or nearby SPP RFCOMM ELM327 adapters",
                    "Hubungkan ke adaptor ELM327 SPP RFCOMM terpasang atau terdekat"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_BLUETOOTH) }
            )
            SettingsRowItem(
                icon = KiviIcons.Bluetooth,
                title = kiviText("BLE Adapter", "Adaptor BLE"),
                subtitle = kiviText(
                    "Scan and connect FFF0, FFE0, 18F0, ISSC, or Nordic BLE adapters",
                    "Pindai dan sambungkan adaptor BLE FFF0, FFE0, 18F0, ISSC, atau Nordic"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_BLE) }
            )
            SettingsRowItem(
                icon = KiviIcons.Usb,
                title = "USB OTG & Direct Cable",
                subtitle = usbSubtitle,
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_USB) }
            )
            SettingsRowItem(
                icon = KiviIcons.Wifi,
                title = kiviText("Wi-Fi & DoIP Adapter", "Adaptor Wi-Fi & DoIP"),
                subtitle = wifiSubtitle,
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_WIFI) }
            )
            SettingsRowItem(
                icon = KiviIcons.Settings,
                title = kiviText("Vehicle & Protocol Profile", "Profil Kendaraan & Protokol"),
                subtitle = buildString {
                    append(activeProfile.localizedTitle(appLanguage))
                    if (customProfileCount > 0) {
                        append(" | $customProfileCount ")
                        append(localizedText(appLanguage, "custom", "kustom"))
                    }
                },
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_PROTOCOL) }
            )
            SettingsRowItem(
                icon = KiviIcons.Activity,
                title = kiviText("Connection Diagnostics", "Diagnostik Koneksi"),
                subtitle = kiviText(
                    "Status: ${connectionState.localizedBadgeLabel(appLanguage)} | Simulator & adapter check",
                    "Status: ${connectionState.localizedBadgeLabel(appLanguage)} | Cek adaptor & simulator"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_DIAGNOSTICS) }
            )
            SettingsRowItem(
                icon = KiviIcons.Gauge,
                title = kiviText("Live Polling Rate", "Kecepatan Polling Live"),
                subtitle = kiviText(
                    "${userPreferences.pollingRate.localizedName(appLanguage)} | Multi-PID $batchStateLabel",
                    "${userPreferences.pollingRate.localizedName(appLanguage)} | Multi-PID $batchStateLabel"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_POLLING) }
            )
        }

        SettingsSectionCard(title = kiviText("Language", "Bahasa")) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = KiviIcons.Globe,
                    contentDescription = null,
                    tint = colors.accentHighlight,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = kiviText(
                        "Saved permanently in local database across restarts",
                        "Disimpan permanen di database lokal walau aplikasi ditutup"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppLanguage.entries.forEach { lang ->
                    val isSelected = lang == appLanguage
                    SettingsOptionPill(
                        label = lang.nativeName,
                        selected = isSelected,
                        indicatorColor = if (isSelected) colors.accentHighlight else colors.controlBorder,
                        selectedBorderColor = colors.accent,
                        onClick = { onSelectLanguage(lang) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        SettingsSectionCard(title = kiviText("Appearance", "Tampilan")) {
            Text(
                text = kiviText(
                    "Dark graphite instrument theme with customizable accent",
                    "Tema instrumen dark graphite dengan pilihan warna aksen"
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentPreset.entries.chunked(3).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = preset == userPreferences.accentPreset
                            SettingsOptionPill(
                                label = preset.localizedName(appLanguage),
                                selected = isSelected,
                                indicatorColor = Color(preset.accentHex),
                                selectedBorderColor = Color(preset.accentHex),
                                onClick = { scope.launch { preferencesStore.setAccentPreset(preset) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(3 - rowPresets.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        SettingsSectionCard(title = kiviText("Units", "Satuan Ukuran")) {
            UnitToggleRow(
                label = kiviText("Speed", "Kecepatan"),
                options = SpeedUnit.entries.map { it to it.label },
                selected = userPreferences.units.speed,
                onSelect = { unit -> scope.launch { preferencesStore.setSpeedUnit(unit) } }
            )
            UnitToggleRow(
                label = kiviText("Temperature", "Suhu"),
                options = TemperatureUnit.entries.map { it to it.label },
                selected = userPreferences.units.temperature,
                onSelect = { unit -> scope.launch { preferencesStore.setTemperatureUnit(unit) } }
            )
            UnitToggleRow(
                label = kiviText("Pressure", "Tekanan"),
                options = PressureUnit.entries.map { it to it.label },
                selected = userPreferences.units.pressure,
                onSelect = { unit -> scope.launch { preferencesStore.setPressureUnit(unit) } }
            )
            UnitToggleRow(
                label = kiviText("Distance", "Jarak"),
                options = DistanceUnit.entries.map { it to it.label },
                selected = userPreferences.units.distance,
                onSelect = { unit -> scope.launch { preferencesStore.setDistanceUnit(unit) } }
            )
            UnitToggleRow(
                label = kiviText("Air / Fuel", "Udara / BBM"),
                options = AirFuelUnit.entries.map { it to it.label },
                selected = userPreferences.units.airFuel,
                onSelect = { unit -> scope.launch { preferencesStore.setAirFuelUnit(unit) } }
            )
        }

        SettingsSectionCard(title = "Data") {
            val dbSizeKb = String.format(Locale.US, "%.1f KB", storageStats.databaseSizeBytes / 1024.0)
            SettingsRowItem(
                icon = KiviIcons.FileText,
                title = kiviText("Storage, Anti-Bloat & CSV", "Penyimpanan, Anti-Bloat & CSV"),
                subtitle = kiviText(
                    "$dbSizeKb | ${storageStats.sessionCount} sessions | ${storageStats.sampleCount} samples",
                    "$dbSizeKb | ${storageStats.sessionCount} sesi | ${storageStats.sampleCount} sampel"
                ),
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_STORAGE) }
            )
        }

        SettingsSectionCard(title = kiviText("Application", "Aplikasi")) {
            val updateSubtitle = when (val phase = updateState.phase) {
                UpdatePhase.Checking -> kiviText("Checking GitHub Releases...", "Memeriksa rilis GitHub...")
                is UpdatePhase.Downloading -> {
                    val pct = if (phase.totalBytes > 0L) {
                        ((phase.bytesRead * 100L) / phase.totalBytes).coerceIn(0L, 100L)
                    } else {
                        0L
                    }
                    kiviText("Downloading ${phase.release.tagName} ($pct%)", "Mengunduh ${phase.release.tagName} ($pct%)")
                }
                is UpdatePhase.Verifying -> kiviText("Verifying SHA-256...", "Memverifikasi SHA-256...")
                is UpdatePhase.ReadyToInstall -> kiviText(
                    "Ready to install: ${phase.release.tagName}",
                    "Siap dipasang: ${phase.release.tagName}"
                )
                is UpdatePhase.UpdateAvailable -> kiviText(
                    "Update available: ${phase.release.tagName}",
                    "Versi baru tersedia: ${phase.release.tagName}"
                )
                is UpdatePhase.UpToDate -> kiviText(
                    "Up to date (v${BuildConfig.VERSION_NAME})",
                    "Versi terbaru (v${BuildConfig.VERSION_NAME})"
                )
                is UpdatePhase.Error -> phase.release?.let {
                    kiviText("Retry update: ${it.tagName}", "Coba lagi: ${it.tagName}")
                } ?: kiviText("Update check failed", "Gagal memeriksa pembaruan")
                else -> {
                    val autoLabel = if (updateState.settings.autoCheckEnabled) {
                        kiviText("Auto ON", "Otomatis AKTIF")
                    } else {
                        kiviText("Auto OFF", "Otomatis MATI")
                    }
                    "v${BuildConfig.VERSION_NAME} | $autoLabel"
                }
            }
            SettingsRowItem(
                icon = KiviIcons.Download,
                title = kiviText("App Updates", "Pembaruan Aplikasi"),
                subtitle = updateSubtitle,
                showBadge = updateState.hasPendingBanner,
                onClick = { onOpenSubroute(AppRoutes.SETTINGS_UPDATE) }
            )
            SettingsRowItem(
                icon = KiviIcons.ListChecks,
                title = kiviText("Permissions", "Izin Aplikasi"),
                subtitle = kiviText(
                    "Inspect Bluetooth, Location, Network, and Install permissions",
                    "Periksa izin Bluetooth, Lokasi, Jaringan, dan Pasang Aplikasi"
                ),
                onClick = { onOpenSubroute(AppRoutes.settingsInfo("permissions")) }
            )
            SettingsRowItem(
                icon = KiviIcons.FileText,
                title = kiviText("Open Source Licenses", "Lisensi Open Source"),
                subtitle = kiviText(
                    "View third-party dependencies and notices",
                    "Lihat daftar pustaka pihak ketiga"
                ),
                onClick = { onOpenSubroute(AppRoutes.settingsInfo("licenses")) }
            )
            SettingsRowItem(
                icon = KiviIcons.AlertCircle,
                title = kiviText("About kiviTunerOBD", "Tentang kiviTunerOBD"),
                subtitle = kiviText(
                    "Version ${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})",
                    "Versi ${BuildConfig.VERSION_NAME} (Kode ${BuildConfig.VERSION_CODE})"
                ),
                onClick = { onOpenSubroute(AppRoutes.settingsInfo("about")) }
            )
        }

        Spacer(
            modifier = Modifier
                .stableNavigationBarsPadding()
                .height(92.dp)
        )
    }
}

@Composable
fun LivePollingSettingsScreen(
    selectedPreset: PollingRatePreset,
    multiPidEnabled: Boolean,
    onSelectPreset: (PollingRatePreset) -> Unit,
    onToggleMultiPid: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    KiviSubpageScaffold(
        title = kiviText("Live Polling Settings", "Pengaturan Polling Live"),
        subtitle = kiviText(
            "Adjust OBD-II refresh cadence, CAN batching, and single-ECU timer tuning",
            "Atur kecepatan baca OBD-II, grup CAN, dan penalaan timer ECU tunggal"
        ),
        onBack = onBack,
        modifier = modifier
    ) {
        PollingRatePreset.entries.forEach { preset ->
            val active = preset == selectedPreset
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .clip(KiviShapes.Small)
                    .background(if (active) colors.activeCapsule else colors.surface)
                    .border(1.dp, if (active) colors.accent else colors.border, KiviShapes.Small)
                    .clickable(role = Role.RadioButton) { onSelectPreset(preset) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.localizedName(language),
                        style = KiviTypography.cardTitle,
                        color = if (active) colors.navActiveText else colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = kiviText(
                            "Delay ${preset.cycleDelayMs}ms | Batch up to ${preset.maxBatchSize} PIDs",
                            "Jeda ${preset.cycleDelayMs}ms | Maks ${preset.maxBatchSize} PID per grup"
                        ),
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, if (multiPidEnabled) colors.accent else colors.border, KiviShapes.Small)
                .clickable(role = Role.Switch) { onToggleMultiPid(!multiPidEnabled) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = kiviText("CAN Multi-PID Batching", "Pengelompokan Multi-PID CAN"),
                    style = KiviTypography.cardTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = kiviText(
                        "Optional faster CAN polling; off by default for compatibility (auto-fallback if ECU rejects)",
                        "Opsional untuk polling CAN lebih cepat; mati secara default agar kompatibel di semua mobil/adaptor (otomatis terpisah jika ditolak)"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
            Text(
                text = if (multiPidEnabled) kiviText("ON", "AKTIF") else kiviText("OFF", "MATI"),
                style = KiviTypography.cardTitle,
                color = if (multiPidEnabled) colors.success else colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = kiviText(
                    "Adaptive Timing & K-Line Stability",
                    "Penalaan Cepat & Stabilitas K-Line"
                ),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "Single-ECU sessions automatically trim adapter ATST idle wait after the first valid reply (restoring standard timing on misses) while K-Line protocols retain 3.5s poll headroom.",
                    "Saat hanya 1 ECU aktif, jeda tunggu ATST adaptor otomatis dipercepat setelah respons valid pertama (kembali ke standar jika miss) sementara protokol K-Line memakai batas tunggu 3,5 detik agar stabil."
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
fun SettingsInfoScreen(
    section: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val grantedLabel = kiviText("Granted", "Diizinkan")
    val notGrantedLabel = kiviText("Not granted", "Belum diizinkan")

    val (title, body) = when (section) {
        "permissions" -> {
            val entries = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add("BLUETOOTH_SCAN" to Manifest.permission.BLUETOOTH_SCAN)
                    add("BLUETOOTH_CONNECT" to Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    add("ACCESS_FINE_LOCATION" to Manifest.permission.ACCESS_FINE_LOCATION)
                }
                add("ACCESS_WIFI_STATE" to Manifest.permission.ACCESS_WIFI_STATE)
            }.joinToString("\n") { (name, perm) ->
                val granted = ContextCompat.checkSelfPermission(context, perm) ==
                    PackageManager.PERMISSION_GRANTED
                "$name: ${if (granted) grantedLabel else notGrantedLabel}"
            } + "\nREQUEST_INSTALL_PACKAGES: ${if (ApkInstallLauncher.canRequestPackageInstalls(context)) grantedLabel else notGrantedLabel}"
            kiviText("Android Permissions", "Izin Android") to kiviText(
                "Permissions are requested only when scanning or connecting an adapter:\n\n$entries",
                "Izin hanya diminta saat memindai atau menyambungkan adaptor:\n\n$entries"
            )
        }

        "licenses" -> kiviText("Open Source Licenses", "Lisensi Open Source") to kiviText(
            "kiviTunerOBD uses:\n- AndroidX Core, Activity, Lifecycle, Navigation (Apache-2.0)\n- Jetpack Compose UI, Foundation, Material 3 (Apache-2.0)\n- Jetpack DataStore Preferences (Apache-2.0)\n- Kotlin & Kotlinx Coroutines (Apache-2.0)\n- JUnit 4 (Eclipse Public License 1.0, test only)",
            "kiviTunerOBD menggunakan:\n- AndroidX Core, Activity, Lifecycle, Navigation (Apache-2.0)\n- Jetpack Compose UI, Foundation, Material 3 (Apache-2.0)\n- Jetpack DataStore Preferences (Apache-2.0)\n- Kotlin & Kotlinx Coroutines (Apache-2.0)\n- JUnit 4 (Eclipse Public License 1.0, khusus pengujian)"
        )

        else -> kiviText("About kiviTunerOBD", "Tentang kiviTunerOBD") to kiviText(
            "kiviTunerOBD ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nApplication ID: ${BuildConfig.APPLICATION_ID}\n\nIndependent offline-first generic OBD-II diagnostic and live monitoring application for ELM327-compatible adapters.",
            "kiviTunerOBD ${BuildConfig.VERSION_NAME} (Kode ${BuildConfig.VERSION_CODE})\nID Aplikasi: ${BuildConfig.APPLICATION_ID}\n\nAplikasi diagnostik OBD-II dan pemantauan telemetri langsung berbasis offline untuk adaptor yang kompatibel dengan ELM327."
        )
    }

    KiviSubpageScaffold(
        title = title,
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(16.dp)
        ) {
            Text(text = body, style = KiviTypography.body, color = colors.textPrimary)
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = KiviTypography.sectionTitle,
            color = colors.textPrimary
        )
        content()
    }
}

@Composable
private fun SettingsRowItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    showBadge: Boolean = false,
    onClick: () -> Unit
) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(KiviShapes.Small)
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.border, KiviShapes.Small)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accentHighlight,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = KiviTypography.cardTitle,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showBadge) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.accentHighlight)
            )
        }
        Icon(
            imageVector = KiviIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SettingsOptionPill(
    label: String,
    selected: Boolean,
    indicatorColor: Color,
    selectedBorderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(if (selected) colors.activeCapsule else colors.surfaceSecondary)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) selectedBorderColor else colors.border,
                shape = CircleShape
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(indicatorColor)
        )
        Text(
            text = label,
            style = KiviTypography.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected) colors.navActiveText else colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun <T> UnitToggleRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = KiviTypography.body,
            color = colors.textPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (value, text) ->
                val active = value == selected
                Box(
                    modifier = Modifier
                        .width(66.dp)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                        .border(
                            width = 1.dp,
                            color = if (active) colors.accent else colors.border,
                            shape = CircleShape
                        )
                        .clickable(role = Role.RadioButton) { onSelect(value) }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = text,
                        style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = if (active) colors.navActiveText else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

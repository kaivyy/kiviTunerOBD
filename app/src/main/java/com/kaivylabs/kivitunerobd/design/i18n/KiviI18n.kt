package com.kaivylabs.kivitunerobd.design.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.navigation.AppDestination

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.ENGLISH }

fun localizedText(language: AppLanguage, en: String, id: String): String =
    if (language == AppLanguage.INDONESIAN) id else en

@Composable
@ReadOnlyComposable
fun kiviText(en: String, id: String): String = localizedText(LocalAppLanguage.current, en, id)

fun AppDestination.localizedLabel(language: AppLanguage): String = when (this) {
    AppDestination.DIAGNOSTICS -> localizedText(language, "Diagnostics", "Diagnostik")
    AppDestination.LIVE_DATA -> "Live Data"
    AppDestination.DASHBOARD -> "Dashboard"
    AppDestination.VEHICLE -> localizedText(language, "Vehicle", "Kendaraan")
    AppDestination.SETTINGS -> localizedText(language, "Settings", "Pengaturan")
}

fun ConnectionState.localizedBadgeLabel(language: AppLanguage): String = when (this) {
    ConnectionState.Disconnected -> localizedText(language, "Disconnected", "Terputus")
    is ConnectionState.Connecting -> localizedText(language, "Connecting", "Menghubungkan")
    is ConnectionState.AdapterConnected -> localizedText(language, "Adapter", "Adaptor")
    is ConnectionState.AdapterInitialized -> localizedText(language, "Initialized", "Siap")
    is ConnectionState.VehicleBusDetected -> localizedText(language, "Bus Ready", "Bus Siap")
    is ConnectionState.SessionReady -> localizedText(language, "Connected", "Terhubung")
    is ConnectionState.Error -> localizedText(language, "Error", "Gagal")
}

fun PollingRatePreset.localizedName(language: AppLanguage): String = when (this) {
    PollingRatePreset.ECONOMY -> localizedText(language, "Battery Saver", "Hemat Baterai")
    PollingRatePreset.BALANCED -> localizedText(language, "Balanced", "Seimbang")
    PollingRatePreset.PERFORMANCE -> localizedText(language, "High Frequency", "Frekuensi Tinggi")
}

fun DataRetentionPolicy.localizedName(language: AppLanguage): String = when (this) {
    DataRetentionPolicy.UNLIMITED -> localizedText(language, "Unlimited", "Tanpa Batas")
    DataRetentionPolicy.DAYS_30 -> localizedText(language, "Keep 30 days", "Simpan 30 hari")
    DataRetentionPolicy.DAYS_90 -> localizedText(language, "Keep 90 days", "Simpan 90 hari")
    DataRetentionPolicy.MAX_50_SESSIONS ->
        localizedText(language, "Keep latest 50 sessions", "Simpan 50 sesi terakhir")
}

fun AccentPreset.localizedName(language: AppLanguage): String = when (this) {
    AccentPreset.PURPLE -> localizedText(language, "Purple", "Ungu")
    AccentPreset.BLUE -> localizedText(language, "Blue", "Biru")
    AccentPreset.CYAN -> localizedText(language, "Cyan", "Sian")
    AccentPreset.GREEN -> localizedText(language, "Green", "Hijau")
    AccentPreset.RED -> localizedText(language, "Red", "Merah")
    AccentPreset.MONOCHROME -> localizedText(language, "Monochrome", "Monokrom")
}

fun PidCategory.localizedName(language: AppLanguage): String = when (this) {
    PidCategory.ENGINE -> localizedText(language, "Engine", "Mesin")
    PidCategory.TEMPERATURE -> localizedText(language, "Temperature", "Suhu")
    PidCategory.AIR_FUEL -> localizedText(language, "Air/Fuel", "Udara/BBM")
    PidCategory.ELECTRICAL -> localizedText(language, "Electrical", "Listrik")
    PidCategory.EMISSIONS -> localizedText(language, "Emissions", "Emisi")
    PidCategory.COUNTERS -> localizedText(language, "Counters", "Penghitung")
    PidCategory.EV_BATTERY -> localizedText(language, "EV / Battery", "EV / Baterai")
    PidCategory.OEM_ENHANCED -> localizedText(language, "OEM / Extended", "OEM / Lanjutan")
}

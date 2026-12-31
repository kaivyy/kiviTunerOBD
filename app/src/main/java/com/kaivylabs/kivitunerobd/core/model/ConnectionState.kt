package com.kaivylabs.kivitunerobd.core.model

import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy

/** Explicit connection lifecycle states distinguishing adapter link from vehicle ECU readiness. */
sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val transportLabel: String) : ConnectionState
    data class AdapterConnected(val adapterName: String) : ConnectionState
    data class AdapterInitialized(val adapterName: String, val firmware: String?) : ConnectionState
    data class VehicleBusDetected(val protocolName: String) : ConnectionState
    data class SessionReady(val protocolName: String, val ecuCount: Int) : ConnectionState
    data class Error(val message: String) : ConnectionState

    val shortBadgeLabel: String
        get() = when (this) {
            Disconnected -> "Disconnected"
            is Connecting -> "Connecting"
            is AdapterConnected -> "Adapter"
            is AdapterInitialized -> "Initialized"
            is VehicleBusDetected -> "Bus Ready"
            is SessionReady -> "Connected"
            is Error -> "Error"
        }

    val isSessionActive: Boolean
        get() = this is SessionReady || this is VehicleBusDetected
}

enum class AccentPreset(
    val displayName: String,
    val accentHex: Long,
    val highlightHex: Long,
    val activeCapsuleHex: Long
) {
    PURPLE("Purple", 0xFF9560F5, 0xFFB088FA, 0xFF27203E),
    BLUE("Blue", 0xFF3B82F6, 0xFF60A5FA, 0xFF1A253E),
    CYAN("Cyan", 0xFF06B6D4, 0xFF22D3EE, 0xFF132C39),
    GREEN("Green", 0xFF22C55E, 0xFF4ADE80, 0xFF172E29),
    RED("Red", 0xFFEF4444, 0xFFF87171, 0xFF341C25),
    MONOCHROME("Monochrome", 0xFFE5E7EB, 0xFFF5F5F7, 0xFF32333C)
}

enum class SpeedUnit(val label: String) {
    KMH("km/h"),
    MPH("mph")
}

enum class TemperatureUnit(val label: String) {
    CELSIUS("°C"),
    FAHRENHEIT("°F")
}

enum class PressureUnit(val label: String) {
    KPA("kPa"),
    PSI("psi")
}

enum class DistanceUnit(val label: String) {
    KM("km"),
    MILES("mi")
}

enum class AirFuelUnit(val label: String) {
    AFR("AFR"),
    LAMBDA("lambda")
}

data class UnitPreferences(
    val speed: SpeedUnit = SpeedUnit.KMH,
    val temperature: TemperatureUnit = TemperatureUnit.CELSIUS,
    val pressure: PressureUnit = PressureUnit.KPA,
    val distance: DistanceUnit = DistanceUnit.KM,
    val airFuel: AirFuelUnit = AirFuelUnit.AFR
)

enum class AppLanguage(val code: String, val nativeName: String) {
    ENGLISH("en", "English"),
    INDONESIAN("id", "Bahasa Indonesia");

    companion object {
        fun fromCode(raw: String?): AppLanguage = when (raw?.trim()?.lowercase()) {
            "id", "in", "indonesian" -> INDONESIAN
            else -> ENGLISH
        }
    }
}

enum class PollingRatePreset(
    val displayName: String,
    val cycleDelayMs: Long,
    val atrvIntervalMs: Long,
    val maxBatchSize: Int
) {
    ECONOMY("Battery Saver", cycleDelayMs = 160L, atrvIntervalMs = 10_000L, maxBatchSize = 2),
    BALANCED("Balanced", cycleDelayMs = 20L, atrvIntervalMs = 5_000L, maxBatchSize = 4),
    PERFORMANCE("High Frequency", cycleDelayMs = 5L, atrvIntervalMs = 5_000L, maxBatchSize = 6);

    companion object {
        fun fromKey(raw: String?): PollingRatePreset {
            if (raw.isNullOrBlank()) return BALANCED
            return entries.firstOrNull { it.name == raw } ?: BALANCED
        }
    }
}

data class UserPreferences(
    val accentPreset: AccentPreset = AccentPreset.PURPLE,
    val units: UnitPreferences = UnitPreferences(),
    val preferredProtocolCode: Char = '0',
    val protocolProfileId: String = "OBD2_AUTO",
    val customInitCommands: String = "",
    val activeCustomProfileId: String? = null,
    val retentionPolicy: DataRetentionPolicy = DataRetentionPolicy.MAX_50_SESSIONS,
    val pollingRate: PollingRatePreset = PollingRatePreset.BALANCED,
    val multiPidBatchingEnabled: Boolean = false,
    val pinnedLivePids: Set<Int> = emptySet(),
    val language: AppLanguage = AppLanguage.ENGLISH
)

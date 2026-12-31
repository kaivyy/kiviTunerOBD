package com.kaivylabs.kivitunerobd.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import com.kaivylabs.kivitunerobd.core.model.AirFuelUnit
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.DistanceUnit
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.PressureUnit
import com.kaivylabs.kivitunerobd.core.model.SpeedUnit
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.UserPreferences
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.kiviPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kivitunerobd_preferences"
)

/** Persists appearance and measurement unit choices locally using Jetpack DataStore. */
class UserPreferencesStore(private val context: Context) {

    private object Keys {
        val ACCENT = stringPreferencesKey("accent_preset")
        val SPEED_UNIT = stringPreferencesKey("unit_speed")
        val TEMP_UNIT = stringPreferencesKey("unit_temperature")
        val PRESSURE_UNIT = stringPreferencesKey("unit_pressure")
        val DISTANCE_UNIT = stringPreferencesKey("unit_distance")
        val AIR_FUEL_UNIT = stringPreferencesKey("unit_air_fuel")
        val PREFERRED_PROTOCOL = stringPreferencesKey("preferred_protocol")
        val PROTOCOL_PROFILE_ID = stringPreferencesKey("protocol_profile_id")
        val CUSTOM_INIT_COMMANDS = stringPreferencesKey("custom_init_commands")
        val ACTIVE_CUSTOM_PROFILE_ID = stringPreferencesKey("active_custom_profile_id")
        val RETENTION_POLICY = stringPreferencesKey("retention_policy")
        val POLLING_RATE = stringPreferencesKey("polling_rate")
        val MULTI_PID_BATCHING = booleanPreferencesKey("multi_pid_batching")
        val PINNED_LIVE_PIDS = stringPreferencesKey("pinned_live_pids")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
    }

    val preferences: Flow<UserPreferences> = context.kiviPreferencesDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserPreferences(
                accentPreset = parseEnum(prefs[Keys.ACCENT], AccentPreset.PURPLE),
                units = UnitPreferences(
                    speed = parseEnum(prefs[Keys.SPEED_UNIT], SpeedUnit.KMH),
                    temperature = parseEnum(prefs[Keys.TEMP_UNIT], TemperatureUnit.CELSIUS),
                    pressure = parseEnum(prefs[Keys.PRESSURE_UNIT], PressureUnit.KPA),
                    distance = parseEnum(prefs[Keys.DISTANCE_UNIT], DistanceUnit.KM),
                    airFuel = parseEnum(prefs[Keys.AIR_FUEL_UNIT], AirFuelUnit.AFR)
                ),
                preferredProtocolCode = prefs[Keys.PREFERRED_PROTOCOL]?.firstOrNull() ?: '0',
                protocolProfileId = prefs[Keys.PROTOCOL_PROFILE_ID]?.takeIf { it.isNotBlank() } ?: "OBD2_AUTO",
                customInitCommands = prefs[Keys.CUSTOM_INIT_COMMANDS].orEmpty(),
                activeCustomProfileId = prefs[Keys.ACTIVE_CUSTOM_PROFILE_ID]?.takeIf { it.isNotBlank() },
                retentionPolicy = prefs[Keys.RETENTION_POLICY]?.let { DataRetentionPolicy.fromKey(it) }
                    ?: DataRetentionPolicy.MAX_50_SESSIONS,
                pollingRate = PollingRatePreset.fromKey(prefs[Keys.POLLING_RATE]),
                multiPidBatchingEnabled = prefs[Keys.MULTI_PID_BATCHING] ?: false,
                pinnedLivePids = decodePidSet(prefs[Keys.PINNED_LIVE_PIDS]),
                language = AppLanguage.fromCode(prefs[Keys.APP_LANGUAGE])
            )
        }

    suspend fun setAccentPreset(preset: AccentPreset) {
        context.kiviPreferencesDataStore.edit { it[Keys.ACCENT] = preset.name }
    }

    suspend fun setSpeedUnit(unit: SpeedUnit) {
        context.kiviPreferencesDataStore.edit { it[Keys.SPEED_UNIT] = unit.name }
    }

    suspend fun setTemperatureUnit(unit: TemperatureUnit) {
        context.kiviPreferencesDataStore.edit { it[Keys.TEMP_UNIT] = unit.name }
    }

    suspend fun setPressureUnit(unit: PressureUnit) {
        context.kiviPreferencesDataStore.edit { it[Keys.PRESSURE_UNIT] = unit.name }
    }

    suspend fun setDistanceUnit(unit: DistanceUnit) {
        context.kiviPreferencesDataStore.edit { it[Keys.DISTANCE_UNIT] = unit.name }
    }

    suspend fun setAirFuelUnit(unit: AirFuelUnit) {
        context.kiviPreferencesDataStore.edit { it[Keys.AIR_FUEL_UNIT] = unit.name }
    }

    suspend fun setPreferredProtocolCode(code: Char) {
        context.kiviPreferencesDataStore.edit { it[Keys.PREFERRED_PROTOCOL] = code.toString() }
    }

    suspend fun setProtocolProfileId(profileId: String) {
        context.kiviPreferencesDataStore.edit { it[Keys.PROTOCOL_PROFILE_ID] = profileId }
    }

    suspend fun setCustomInitCommands(commands: String) {
        context.kiviPreferencesDataStore.edit { it[Keys.CUSTOM_INIT_COMMANDS] = commands }
    }

    suspend fun setActiveCustomProfileId(profileId: String?) {
        context.kiviPreferencesDataStore.edit {
            if (profileId.isNullOrBlank()) {
                it.remove(Keys.ACTIVE_CUSTOM_PROFILE_ID)
            } else {
                it[Keys.ACTIVE_CUSTOM_PROFILE_ID] = profileId
            }
        }
    }

    suspend fun setRetentionPolicy(policy: DataRetentionPolicy) {
        context.kiviPreferencesDataStore.edit { it[Keys.RETENTION_POLICY] = policy.name }
    }

    suspend fun setPollingRate(preset: PollingRatePreset) {
        context.kiviPreferencesDataStore.edit { it[Keys.POLLING_RATE] = preset.name }
    }

    suspend fun setMultiPidBatchingEnabled(enabled: Boolean) {
        context.kiviPreferencesDataStore.edit { it[Keys.MULTI_PID_BATCHING] = enabled }
    }

    suspend fun setPinnedLivePids(pids: Set<Int>) {
        val encoded = pids.sorted().joinToString(",") { it.toString(16).uppercase().padStart(2, '0') }
        context.kiviPreferencesDataStore.edit { it[Keys.PINNED_LIVE_PIDS] = encoded }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.kiviPreferencesDataStore.edit { it[Keys.APP_LANGUAGE] = language.code }
    }

    private fun decodePidSet(raw: String?): Set<Int> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',')
            .mapNotNull { token -> token.trim().toIntOrNull(16) }
            .toSet()
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }
}

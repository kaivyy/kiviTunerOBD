package com.kaivylabs.kivitunerobd.data.storage

import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus

enum class DataRetentionPolicy(
    val displayName: String,
    val maxAgeMs: Long?,
    val maxSessions: Int?
) {
    UNLIMITED("Unlimited", null, null),
    DAYS_30("Keep 30 days", 30L * 24L * 60L * 60L * 1000L, null),
    DAYS_90("Keep 90 days", 90L * 24L * 60L * 60L * 1000L, null),
    MAX_50_SESSIONS("Keep latest 50 sessions", null, 50);

    companion object {
        fun fromKey(raw: String?): DataRetentionPolicy {
            if (raw.isNullOrBlank()) return UNLIMITED
            return entries.firstOrNull { it.name == raw } ?: UNLIMITED
        }
    }
}

data class AdapterHistoryRecord(
    val id: String,
    val transportType: String,
    val name: String,
    val address: String,
    val firmware: String?,
    val isFakeOkClone: Boolean,
    val lastProtocol: String?,
    val lastConnectedMs: Long
)

data class DiagnosticSessionSummary(
    val id: String,
    val vehicleId: String?,
    val adapterName: String,
    val protocolName: String?,
    val isSimulated: Boolean,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val milOn: Boolean?,
    val dtcSummary: String?,
    val readinessSummary: String?,
    val reportText: String?,
    val sampleCount: Int
)

data class RecordedDtcEntry(
    val code: String,
    val status: DtcStatus,
    val ecuAddress: String,
    val subsystem: String,
    val description: String?,
    val recordedAtMs: Long
)

data class LiveDataSampleRow(
    val timestampMs: Long,
    val pid: Int,
    val ecuAddress: String,
    val rawValue: Double
)

data class LiveDataSignal(val pid: Int, val ecuAddress: String)

data class StorageStats(
    val vehicleCount: Int = 0,
    val sessionCount: Int = 0,
    val dtcCount: Int = 0,
    val sampleCount: Int = 0,
    val databaseSizeBytes: Long = 0L,
    val walSizeBytes: Long = 0L,
    val customProfileCount: Int = 0
)

data class CustomDefinitionRecord(
    val id: String,
    val name: String,
    val kind: String,
    val payload: String,
    val byteSize: Int,
    val updatedAtMs: Long
)

data class DatabaseMaintenanceResult(
    val beforeBytes: Long,
    val afterBytes: Long,
    val reclaimedBytes: Long,
    val prunedSamples: Int = 0
)

/**
 * Pure-Kotlin storage boundary backed by SQLite in production and in-memory fakes in JVM tests.
 */
interface KiviStorageRepository {
    suspend fun loadVehicles(): List<VehicleProfile>
    suspend fun loadActiveVehicleId(): String?
    suspend fun upsertVehicle(profile: VehicleProfile)
    suspend fun setActiveVehicle(vehicleId: String?)
    suspend fun deleteVehicle(vehicleId: String)

    suspend fun recordAdapterConnection(record: AdapterHistoryRecord)
    suspend fun listRecentAdapters(limit: Int = 10): List<AdapterHistoryRecord>

    suspend fun createSession(session: DiagnosticSessionSummary)
    suspend fun updateSessionDiagnosticSummary(
        sessionId: String,
        vehicleId: String?,
        milOn: Boolean?,
        dtcSummary: String?,
        readinessSummary: String?,
        reportText: String?
    )
    suspend fun finishSession(sessionId: String, endedAtMs: Long)
    suspend fun listSessions(limit: Int = 100): List<DiagnosticSessionSummary>
    suspend fun getSession(sessionId: String): DiagnosticSessionSummary?
    suspend fun deleteSession(sessionId: String)
    suspend fun pruneByPolicy(policy: DataRetentionPolicy, nowMs: Long): Int
    suspend fun clearAllHistory()

    suspend fun replaceSessionDtcs(sessionId: String, dtcs: List<DtcRecord>)
    suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry>

    suspend fun insertLiveSamplesBatch(sessionId: String, samples: List<LiveDataSampleRow>)
    suspend fun listSessionSignals(sessionId: String): List<LiveDataSignal>
    suspend fun streamSessionSamples(
        sessionId: String,
        chunkSize: Int = 500,
        onChunk: suspend (List<LiveDataSampleRow>) -> Unit
    )
    suspend fun loadSessionSamples(sessionId: String, limit: Int = 12_000): List<LiveDataSampleRow>

    suspend fun storageStats(): StorageStats
    suspend fun compactAndOptimize(): DatabaseMaintenanceResult = DatabaseMaintenanceResult(0L, 0L, 0L, 0)

    suspend fun listCustomProfiles(): List<CustomDefinitionRecord> = emptyList()
    suspend fun upsertCustomProfile(record: CustomDefinitionRecord) {}
    suspend fun deleteCustomProfile(id: String) {}

    fun loadAppSettingSync(key: String): String? = null
    suspend fun loadAppSetting(key: String): String? = loadAppSettingSync(key)
    suspend fun saveAppSetting(key: String, value: String) {}
}

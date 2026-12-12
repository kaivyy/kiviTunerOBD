package com.kaivylabs.kivitunerobd.data.storage

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Thread-safe native SQLite implementation of [KiviStorageRepository].
 * Uses WAL, parameterized queries, and compiled statements inside transactions for high-rate batch inserts.
 */
class SqliteStorageRepository(
    private val helper: KiviDatabaseHelper
) : KiviStorageRepository {

    override suspend fun loadVehicles(): List<VehicleProfile> = withContext(Dispatchers.IO) {
        val db = helper.readableDatabase
        val out = mutableListOf<VehicleProfile>()
        db.rawQuery(
            """
            SELECT id, manufacturer, model, model_year, engine_info, vin, protocol,
                   calibration_id, cvn, supported_pid_count, protocol_profile, custom_profile_id
            FROM vehicles
            ORDER BY updated_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += VehicleProfile(
                    id = c.getString(0),
                    manufacturer = c.getString(1),
                    model = c.getString(2),
                    modelYear = c.getIntOrNull(3),
                    engineInfo = c.getString(4),
                    vin = c.getStringOrNull(5),
                    protocol = c.getStringOrNull(6),
                    calibrationId = c.getStringOrNull(7),
                    cvn = c.getStringOrNull(8),
                    supportedPidCount = c.getIntOrNull(9),
                    protocolProfileId = c.getStringOrNull(10),
                    customProfileId = c.getStringOrNull(11)
                )
            }
        }
        out
    }

    override suspend fun loadActiveVehicleId(): String? = withContext(Dispatchers.IO) {
        val db = helper.readableDatabase
        db.rawQuery(
            "SELECT id FROM vehicles WHERE is_active = 1 LIMIT 1",
            null
        ).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    override suspend fun upsertVehicle(profile: VehicleProfile): Unit = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("manufacturer", profile.manufacturer)
            put("model", profile.model)
            if (profile.modelYear != null) put("model_year", profile.modelYear) else putNull("model_year")
            put("engine_info", profile.engineInfo)
            if (profile.vin != null) put("vin", profile.vin) else putNull("vin")
            if (profile.protocol != null) put("protocol", profile.protocol) else putNull("protocol")
            if (profile.calibrationId != null) put("calibration_id", profile.calibrationId) else putNull("calibration_id")
            if (profile.cvn != null) put("cvn", profile.cvn) else putNull("cvn")
            if (profile.supportedPidCount != null) {
                put("supported_pid_count", profile.supportedPidCount)
            } else {
                putNull("supported_pid_count")
            }
            if (profile.protocolProfileId != null) {
                put("protocol_profile", profile.protocolProfileId)
            } else {
                putNull("protocol_profile")
            }
            if (profile.customProfileId != null) {
                put("custom_profile_id", profile.customProfileId)
            } else {
                putNull("custom_profile_id")
            }
            put("updated_at", System.currentTimeMillis())
        }
        db.transaction(exclusive = false) {
            // Update in place to keep the active flag and existing session foreign keys.
            if (update("vehicles", values, "id = ?", arrayOf(profile.id)) == 0) {
                values.put("id", profile.id)
                insertOrThrow("vehicles", null, values)
            }
        }
    }

    override suspend fun setActiveVehicle(vehicleId: String?): Unit = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.transaction(exclusive = false) {
            execSQL("UPDATE vehicles SET is_active = 0 WHERE is_active = 1")
            if (vehicleId != null) {
                execSQL("UPDATE vehicles SET is_active = 1 WHERE id = ?", arrayOf(vehicleId))
            }
        }
    }

    override suspend fun deleteVehicle(vehicleId: String): Unit = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("vehicles", "id = ?", arrayOf(vehicleId))
    }

    override suspend fun recordAdapterConnection(record: AdapterHistoryRecord): Unit =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put("id", record.id)
                put("transport_type", record.transportType)
                put("name", record.name)
                put("address", record.address)
                if (record.firmware != null) put("firmware", record.firmware) else putNull("firmware")
                put("is_fake_ok_clone", if (record.isFakeOkClone) 1 else 0)
                if (record.lastProtocol != null) put("last_protocol", record.lastProtocol) else putNull("last_protocol")
                put("last_connected_ms", record.lastConnectedMs)
            }
            val db = helper.writableDatabase
            db.insertWithOnConflict(
                "adapter_profiles",
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
            // Keep adapter history compact (latest 25 entries).
            db.delete(
                "adapter_profiles",
                "id NOT IN (SELECT id FROM adapter_profiles ORDER BY last_connected_ms DESC LIMIT ?)",
                arrayOf(MAX_ADAPTER_HISTORY.toString())
            )
        }

    override suspend fun listRecentAdapters(limit: Int): List<AdapterHistoryRecord> =
        withContext(Dispatchers.IO) {
            val out = mutableListOf<AdapterHistoryRecord>()
            helper.readableDatabase.rawQuery(
                """
                SELECT id, transport_type, name, address, firmware, is_fake_ok_clone,
                       last_protocol, last_connected_ms
                FROM adapter_profiles
                ORDER BY last_connected_ms DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 100).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out += AdapterHistoryRecord(
                        id = c.getString(0),
                        transportType = c.getString(1),
                        name = c.getString(2),
                        address = c.getString(3),
                        firmware = c.getStringOrNull(4),
                        isFakeOkClone = c.getInt(5) != 0,
                        lastProtocol = c.getStringOrNull(6),
                        lastConnectedMs = c.getLong(7)
                    )
                }
            }
            out
        }

    override suspend fun createSession(session: DiagnosticSessionSummary): Unit =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put("id", session.id)
                if (session.vehicleId != null) put("vehicle_id", session.vehicleId) else putNull("vehicle_id")
                put("adapter_name", session.adapterName)
                if (session.protocolName != null) put("protocol_name", session.protocolName) else putNull("protocol_name")
                put("is_simulated", if (session.isSimulated) 1 else 0)
                put("started_at", session.startedAtMs)
                if (session.endedAtMs != null) put("ended_at", session.endedAtMs) else putNull("ended_at")
                when (session.milOn) {
                    true -> put("mil_on", 1)
                    false -> put("mil_on", 0)
                    null -> putNull("mil_on")
                }
                if (session.dtcSummary != null) put("dtc_summary", session.dtcSummary) else putNull("dtc_summary")
                if (session.readinessSummary != null) put("readiness_summary", session.readinessSummary) else putNull("readiness_summary")
                if (session.reportText != null) put("report_text", session.reportText) else putNull("report_text")
            }
            try {
                helper.writableDatabase.insertWithOnConflict(
                    "diagnostic_sessions",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            } catch (_: SQLiteConstraintException) {
                // Retry without vehicle FK if vehicle was concurrently removed.
                values.putNull("vehicle_id")
                helper.writableDatabase.insertWithOnConflict(
                    "diagnostic_sessions",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
        }

    override suspend fun updateSessionDiagnosticSummary(
        sessionId: String,
        vehicleId: String?,
        milOn: Boolean?,
        dtcSummary: String?,
        readinessSummary: String?,
        reportText: String?
    ): Unit = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            if (vehicleId != null) put("vehicle_id", vehicleId)
            when (milOn) {
                true -> put("mil_on", 1)
                false -> put("mil_on", 0)
                null -> Unit
            }
            if (dtcSummary != null) put("dtc_summary", dtcSummary)
            if (readinessSummary != null) put("readiness_summary", readinessSummary)
            if (reportText != null) put("report_text", reportText)
        }
        if (values.size() > 0) {
            try {
                helper.writableDatabase.update(
                    "diagnostic_sessions",
                    values,
                    "id = ?",
                    arrayOf(sessionId)
                )
            } catch (_: SQLiteConstraintException) {
                values.remove("vehicle_id")
                if (values.size() > 0) {
                    helper.writableDatabase.update(
                        "diagnostic_sessions",
                        values,
                        "id = ?",
                        arrayOf(sessionId)
                    )
                }
            }
        }
    }

    override suspend fun finishSession(sessionId: String, endedAtMs: Long): Unit =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            val values = ContentValues().apply {
                put("ended_at", endedAtMs)
            }
            db.update("diagnostic_sessions", values, "id = ?", arrayOf(sessionId))
            helper.reclaimSpace(db, fullVacuum = false)
        }

    override suspend fun listSessions(limit: Int): List<DiagnosticSessionSummary> =
        withContext(Dispatchers.IO) {
            val out = mutableListOf<DiagnosticSessionSummary>()
            helper.readableDatabase.rawQuery(
                """
                SELECT s.id, s.vehicle_id, s.adapter_name, s.protocol_name, s.is_simulated,
                       s.started_at, s.ended_at, s.mil_on, s.dtc_summary, s.readiness_summary,
                       s.report_text,
                       (SELECT COUNT(*) FROM live_data_logs l WHERE l.session_id = s.id) AS sample_count
                FROM diagnostic_sessions s
                ORDER BY s.started_at DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.coerceIn(1, 500).toString())
            ).use { c ->
                while (c.moveToNext()) {
                    out += readSessionRow(c)
                }
            }
            out
        }

    override suspend fun getSession(sessionId: String): DiagnosticSessionSummary? =
        withContext(Dispatchers.IO) {
            helper.readableDatabase.rawQuery(
                """
                SELECT s.id, s.vehicle_id, s.adapter_name, s.protocol_name, s.is_simulated,
                       s.started_at, s.ended_at, s.mil_on, s.dtc_summary, s.readiness_summary,
                       s.report_text,
                       (SELECT COUNT(*) FROM live_data_logs l WHERE l.session_id = s.id) AS sample_count
                FROM diagnostic_sessions s
                WHERE s.id = ?
                LIMIT 1
                """.trimIndent(),
                arrayOf(sessionId)
            ).use { c ->
                if (c.moveToFirst()) readSessionRow(c) else null
            }
        }

    override suspend fun deleteSession(sessionId: String): Unit = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.delete("diagnostic_sessions", "id = ?", arrayOf(sessionId))
        helper.reclaimSpace(db, fullVacuum = false)
    }

    override suspend fun pruneByPolicy(policy: DataRetentionPolicy, nowMs: Long): Int =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            val maxAge = policy.maxAgeMs
            val maxCount = policy.maxSessions
            val deleted = when {
                maxAge != null -> {
                    val cutoff = nowMs - maxAge
                    db.delete("diagnostic_sessions", "started_at < ?", arrayOf(cutoff.toString()))
                }
                maxCount != null -> {
                    db.delete(
                        "diagnostic_sessions",
                        "id NOT IN (SELECT id FROM diagnostic_sessions ORDER BY started_at DESC LIMIT ?)",
                        arrayOf(maxCount.toString())
                    )
                }
                else -> 0
            }
            if (deleted > 0) {
                helper.reclaimSpace(db, fullVacuum = false)
            }
            deleted
        }

    override suspend fun clearAllHistory(): Unit = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.delete("diagnostic_sessions", null, null)
        helper.reclaimSpace(db, fullVacuum = true)
    }

    override suspend fun replaceSessionDtcs(sessionId: String, dtcs: List<DtcRecord>): Unit =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            try {
                db.transaction(exclusive = false) {
                    delete("dtc_history", "session_id = ?", arrayOf(sessionId))
                    if (dtcs.isNotEmpty()) {
                        val stmt = compileStatement(
                            """
                            INSERT INTO dtc_history
                            (session_id, code, status, ecu_address, subsystem, description, recorded_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?)
                            """.trimIndent()
                        )
                        stmt.use { s ->
                            for (dtc in dtcs) {
                                s.clearBindings()
                                s.bindString(1, sessionId)
                                s.bindString(2, dtc.code)
                                s.bindString(3, dtc.status.name)
                                s.bindString(4, dtc.ecuAddress)
                                s.bindString(5, dtc.subsystem)
                                val desc = dtc.description
                                if (desc != null) s.bindString(6, desc) else s.bindNull(6)
                                s.bindLong(7, dtc.timestampMs)
                                s.executeInsert()
                            }
                        }
                    }
                }
            } catch (_: SQLiteConstraintException) {
                // Session was deleted/pruned concurrently.
            }
        }

    override suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry> =
        withContext(Dispatchers.IO) {
            val out = mutableListOf<RecordedDtcEntry>()
            helper.readableDatabase.rawQuery(
                """
                SELECT code, status, ecu_address, subsystem, description, recorded_at
                FROM dtc_history
                WHERE session_id = ?
                ORDER BY id ASC
                """.trimIndent(),
                arrayOf(sessionId)
            ).use { c ->
                while (c.moveToNext()) {
                    val status = runCatching { DtcStatus.valueOf(c.getString(1)) }
                        .getOrDefault(DtcStatus.STORED)
                    out += RecordedDtcEntry(
                        code = c.getString(0),
                        status = status,
                        ecuAddress = c.getString(2),
                        subsystem = c.getString(3),
                        description = c.getStringOrNull(4),
                        recordedAtMs = c.getLong(5)
                    )
                }
            }
            out
        }

    override suspend fun insertLiveSamplesBatch(
        sessionId: String,
        samples: List<LiveDataSampleRow>
    ): Unit = withContext(Dispatchers.IO) {
        if (samples.isEmpty()) return@withContext
        val db = helper.writableDatabase
        try {
            db.transaction(exclusive = false) {
                val stmt = compileStatement(
                    """
                    INSERT INTO live_data_logs
                    (session_id, timestamp_ms, pid, ecu_address, raw_value)
                    VALUES (?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                stmt.use { s ->
                    for (sample in samples) {
                        s.clearBindings()
                        s.bindString(1, sessionId)
                        s.bindLong(2, sample.timestampMs)
                        s.bindLong(3, sample.pid.toLong())
                        s.bindString(4, sample.ecuAddress)
                        s.bindDouble(5, sample.rawValue)
                        s.executeInsert()
                    }
                }
                val sessionTotal = rawQuery(
                    "SELECT COUNT(*) FROM live_data_logs WHERE session_id = ?",
                    arrayOf(sessionId)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (sessionTotal > MAX_SAMPLES_PER_SESSION) {
                    val excess = sessionTotal - MAX_SAMPLES_PER_SESSION
                    execSQL(
                        """
                        DELETE FROM live_data_logs WHERE id IN (
                            SELECT id FROM live_data_logs WHERE session_id = ? ORDER BY id ASC LIMIT ?
                        )
                        """.trimIndent(),
                        arrayOf<Any>(sessionId, excess)
                    )
                }
            }
        } catch (_: SQLiteConstraintException) {
            // Session was removed before pending flush ran.
        }
    }

    override suspend fun listSessionSignals(sessionId: String): List<LiveDataSignal> = withContext(Dispatchers.IO) {
        val out = mutableListOf<LiveDataSignal>()
        helper.readableDatabase.rawQuery(
            "SELECT DISTINCT pid, ecu_address FROM live_data_logs WHERE session_id = ? ORDER BY pid, ecu_address",
            arrayOf(sessionId)
        ).use { c ->
            while (c.moveToNext()) {
                out += LiveDataSignal(c.getInt(0), c.getString(1))
            }
        }
        out
    }

    override suspend fun streamSessionSamples(
        sessionId: String,
        chunkSize: Int,
        onChunk: suspend (List<LiveDataSampleRow>) -> Unit
    ) {
        val pageSize = chunkSize.coerceIn(50, 2_000)
        var lastId = 0L
        while (true) {
            var nextLastId = lastId
            val chunk = withContext(Dispatchers.IO) {
                val list = ArrayList<LiveDataSampleRow>(pageSize)
                helper.readableDatabase.rawQuery(
                    """
                    SELECT id, timestamp_ms, pid, ecu_address, raw_value
                    FROM live_data_logs
                    WHERE session_id = ? AND id > ?
                    ORDER BY id ASC
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf(sessionId, lastId.toString(), pageSize.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        nextLastId = c.getLong(0)
                        list += LiveDataSampleRow(
                            timestampMs = c.getLong(1),
                            pid = c.getInt(2),
                            ecuAddress = c.getString(3),
                            rawValue = c.getDouble(4)
                        )
                    }
                }
                list
            }
            if (chunk.isEmpty()) break
            lastId = nextLastId
            onChunk(chunk)
            if (chunk.size < pageSize) break
        }
    }

    override suspend fun loadSessionSamples(
        sessionId: String,
        limit: Int
    ): List<LiveDataSampleRow> = withContext(Dispatchers.IO) {
        val out = mutableListOf<LiveDataSampleRow>()
        helper.readableDatabase.rawQuery(
            """
            SELECT timestamp_ms, pid, ecu_address, raw_value
            FROM live_data_logs
            WHERE session_id = ?
            ORDER BY timestamp_ms ASC, id ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(sessionId, limit.coerceIn(1, 50_000).toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += LiveDataSampleRow(
                    timestampMs = c.getLong(0),
                    pid = c.getInt(1),
                    ecuAddress = c.getString(2),
                    rawValue = c.getDouble(3)
                )
            }
        }
        out
    }

    override suspend fun storageStats(): StorageStats = withContext(Dispatchers.IO) {
        val db = helper.readableDatabase
        val vehicles = countTable(db, "vehicles")
        val sessions = countTable(db, "diagnostic_sessions")
        val dtcs = countTable(db, "dtc_history")
        val samples = countTable(db, "live_data_logs")
        val customProfiles = countTable(db, "custom_profiles")
        val breakdown = helper.databaseBreakdownBytes()
        StorageStats(
            vehicleCount = vehicles,
            sessionCount = sessions,
            dtcCount = dtcs,
            sampleCount = samples,
            databaseSizeBytes = breakdown.totalBytes,
            walSizeBytes = breakdown.walBytes,
            customProfileCount = customProfiles
        )
    }

    override suspend fun compactAndOptimize(): DatabaseMaintenanceResult = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val before = helper.databaseBreakdownBytes().totalBytes
        helper.reclaimSpace(db, fullVacuum = true)
        val after = helper.databaseBreakdownBytes().totalBytes
        DatabaseMaintenanceResult(
            beforeBytes = before,
            afterBytes = after,
            reclaimedBytes = (before - after).coerceAtLeast(0L),
            prunedSamples = 0
        )
    }

    override suspend fun listCustomProfiles(): List<CustomDefinitionRecord> = withContext(Dispatchers.IO) {
        val out = mutableListOf<CustomDefinitionRecord>()
        helper.readableDatabase.rawQuery(
            """
            SELECT id, name, kind, payload, byte_size, updated_at
            FROM custom_profiles
            ORDER BY updated_at DESC
            LIMIT 32
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += CustomDefinitionRecord(
                    id = c.getString(0),
                    name = c.getString(1),
                    kind = c.getString(2),
                    payload = c.getString(3),
                    byteSize = c.getInt(4),
                    updatedAtMs = c.getLong(5)
                )
            }
        }
        out
    }

    override suspend fun upsertCustomProfile(record: CustomDefinitionRecord): Unit = withContext(Dispatchers.IO) {
        require(record.payload.toByteArray(Charsets.UTF_8).size <= MAX_CUSTOM_PROFILE_BYTES) {
            "Profile exceeds 512 KB storage cap."
        }
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("id", record.id)
            put("name", record.name.take(80))
            put("kind", record.kind)
            put("payload", record.payload)
            put("byte_size", record.byteSize)
            put("updated_at", record.updatedAtMs)
        }
        db.insertWithOnConflict("custom_profiles", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete(
            "custom_profiles",
            "id NOT IN (SELECT id FROM custom_profiles ORDER BY updated_at DESC LIMIT ?)",
            arrayOf(MAX_CUSTOM_PROFILES.toString())
        )
    }

    override suspend fun deleteCustomProfile(id: String): Unit = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.delete("custom_profiles", "id = ?", arrayOf(id))
        helper.reclaimSpace(db, fullVacuum = false)
    }

    override fun loadAppSettingSync(key: String): String? {
        val db = helper.readableDatabase
        return db.rawQuery(
            "SELECT setting_value FROM app_settings WHERE setting_key = ? LIMIT 1",
            arrayOf(key)
        ).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    override suspend fun loadAppSetting(key: String): String? = withContext(Dispatchers.IO) {
        loadAppSettingSync(key)
    }

    override suspend fun saveAppSetting(key: String, value: String): Unit = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("setting_key", key)
            put("setting_value", value)
            put("updated_at", System.currentTimeMillis())
        }
        helper.writableDatabase.insertWithOnConflict(
            "app_settings",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun readSessionRow(c: Cursor): DiagnosticSessionSummary = DiagnosticSessionSummary(
        id = c.getString(0),
        vehicleId = c.getStringOrNull(1),
        adapterName = c.getString(2),
        protocolName = c.getStringOrNull(3),
        isSimulated = c.getInt(4) != 0,
        startedAtMs = c.getLong(5),
        endedAtMs = c.getLongOrNull(6),
        milOn = c.getBooleanOrNull(7),
        dtcSummary = c.getStringOrNull(8),
        readinessSummary = c.getStringOrNull(9),
        reportText = c.getStringOrNull(10),
        sampleCount = c.getInt(11)
    )

    private fun countTable(db: SQLiteDatabase, table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    private fun Cursor.getStringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)

    private fun Cursor.getIntOrNull(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private fun Cursor.getLongOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)

    private fun Cursor.getBooleanOrNull(index: Int): Boolean? =
        if (isNull(index)) null else getInt(index) != 0

    private companion object {
        const val MAX_ADAPTER_HISTORY = 25
        const val MAX_SAMPLES_PER_SESSION = 25_000
        const val MAX_CUSTOM_PROFILES = 32
        const val MAX_CUSTOM_PROFILE_BYTES = 512 * 1024
    }
}

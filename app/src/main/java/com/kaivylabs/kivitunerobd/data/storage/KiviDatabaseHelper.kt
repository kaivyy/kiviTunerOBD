package com.kaivylabs.kivitunerobd.data.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class DatabaseFileSizes(
    val mainBytes: Long,
    val walBytes: Long,
    val shmBytes: Long
) {
    val totalBytes: Long get() = mainBytes + walBytes + shmBytes
}

/**
 * Native Android SQLite schema and WAL anti-bloat manager for offline vehicles, adapter profiles,
 * diagnostic sessions, DTC history, batched telemetry logs, and imported `.adx` / `OBDb` profiles.
 */
class KiviDatabaseHelper(
    private val appContext: Context
) : SQLiteOpenHelper(appContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
        execPragma(db, "PRAGMA auto_vacuum = INCREMENTAL")
        execPragma(db, "PRAGMA journal_size_limit = $WAL_SIZE_LIMIT_BYTES")
        execPragma(db, "PRAGMA wal_autocheckpoint = 400")
        execPragma(db, "PRAGMA cache_size = -2000")
        execPragma(db, "PRAGMA temp_store = MEMORY")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vehicles (
                id TEXT PRIMARY KEY,
                manufacturer TEXT NOT NULL,
                model TEXT NOT NULL,
                model_year INTEGER,
                engine_info TEXT NOT NULL,
                vin TEXT,
                protocol TEXT,
                calibration_id TEXT,
                cvn TEXT,
                supported_pid_count INTEGER,
                protocol_profile TEXT,
                custom_profile_id TEXT,
                is_active INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS adapter_profiles (
                id TEXT PRIMARY KEY,
                transport_type TEXT NOT NULL,
                name TEXT NOT NULL,
                address TEXT NOT NULL,
                firmware TEXT,
                is_fake_ok_clone INTEGER NOT NULL DEFAULT 0,
                last_protocol TEXT,
                last_connected_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS diagnostic_sessions (
                id TEXT PRIMARY KEY,
                vehicle_id TEXT REFERENCES vehicles(id) ON DELETE SET NULL,
                adapter_name TEXT NOT NULL,
                protocol_name TEXT,
                is_simulated INTEGER NOT NULL DEFAULT 0,
                started_at INTEGER NOT NULL,
                ended_at INTEGER,
                mil_on INTEGER,
                dtc_summary TEXT,
                readiness_summary TEXT,
                report_text TEXT
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dtc_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL REFERENCES diagnostic_sessions(id) ON DELETE CASCADE,
                code TEXT NOT NULL,
                status TEXT NOT NULL,
                ecu_address TEXT NOT NULL,
                subsystem TEXT NOT NULL,
                description TEXT,
                recorded_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS live_data_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL REFERENCES diagnostic_sessions(id) ON DELETE CASCADE,
                timestamp_ms INTEGER NOT NULL,
                pid INTEGER NOT NULL,
                ecu_address TEXT NOT NULL,
                raw_value REAL NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_sessions_started ON diagnostic_sessions(started_at DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_dtc_session ON dtc_history(session_id, recorded_at DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_live_session_ts ON live_data_logs(session_id, timestamp_ms ASC, id ASC)"
        )

        createAppSettingsTable(db)
        createCustomProfilesTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createAppSettingsTable(db)
        }
        if (oldVersion < 3) {
            addColumnIfMissing(db, "vehicles", "protocol_profile", "TEXT")
            addColumnIfMissing(db, "vehicles", "custom_profile_id", "TEXT")
            createCustomProfilesTable(db)
        }
    }

    private fun createAppSettingsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_settings (
                setting_key TEXT PRIMARY KEY,
                setting_value TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createCustomProfilesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS custom_profiles (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                payload TEXT NOT NULL,
                byte_size INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, typeSql: String) {
        var exists = false
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1).equals(column, ignoreCase = true)) {
                    exists = true
                    break
                }
            }
        }
        if (!exists) {
            db.execSQL("ALTER TABLE $table ADD COLUMN $column $typeSql")
        }
    }

    /**
     * Reclaims freed B-tree pages and truncates the WAL journal without blocking active sessions.
     */
    fun reclaimSpace(db: SQLiteDatabase, fullVacuum: Boolean = false) {
        runCatching {
            val autoVacuumMode = queryPragmaInt(db, "PRAGMA auto_vacuum")
            if (fullVacuum && autoVacuumMode == 0 && !db.inTransaction()) {
                execPragma(db, "PRAGMA auto_vacuum = INCREMENTAL")
                db.execSQL("VACUUM")
            } else {
                val pages = if (fullVacuum) 1024 else 128
                execPragma(db, "PRAGMA incremental_vacuum($pages)")
            }
            execPragma(db, "PRAGMA wal_checkpoint(TRUNCATE)")
            execPragma(db, "PRAGMA optimize")
        }
    }

    fun databaseBreakdownBytes(): DatabaseFileSizes {
        val base = appContext.getDatabasePath(DATABASE_NAME)
        val wal = appContext.getDatabasePath("$DATABASE_NAME-wal")
        val shm = appContext.getDatabasePath("$DATABASE_NAME-shm")
        return DatabaseFileSizes(
            mainBytes = if (base.exists()) base.length() else 0L,
            walBytes = if (wal.exists()) wal.length() else 0L,
            shmBytes = if (shm.exists()) shm.length() else 0L
        )
    }

    fun databaseSizeBytes(): Long = databaseBreakdownBytes().totalBytes

    private fun execPragma(db: SQLiteDatabase, sql: String) {
        runCatching {
            db.rawQuery(sql, null).use { it.moveToFirst() }
        }
    }

    private fun queryPragmaInt(db: SQLiteDatabase, sql: String): Int {
        return runCatching {
            db.rawQuery(sql, null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrDefault(0)
    }

    companion object {
        const val DATABASE_NAME = "kivituner_obd.db"
        const val DATABASE_VERSION = 3
        const val WAL_SIZE_LIMIT_BYTES = 4 * 1024 * 1024
    }
}

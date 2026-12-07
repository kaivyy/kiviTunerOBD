package com.kaivylabs.kivitunerobd.data.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Native Android SQLite schema and WAL manager for offline vehicles, adapter profiles,
 * diagnostic sessions, DTC history, and batched live telemetry logs.
 */
class KiviDatabaseHelper(
    private val appContext: Context
) : SQLiteOpenHelper(appContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createAppSettingsTable(db)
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

    fun databaseSizeBytes(): Long {
        val base = appContext.getDatabasePath(DATABASE_NAME)
        val wal = appContext.getDatabasePath("$DATABASE_NAME-wal")
        val shm = appContext.getDatabasePath("$DATABASE_NAME-shm")
        return listOf(base, wal, shm).sumOf { if (it.exists()) it.length() else 0L }
    }

    companion object {
        const val DATABASE_NAME = "kivituner_obd.db"
        const val DATABASE_VERSION = 2
    }
}

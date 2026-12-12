package com.kaivylabs.kivitunerobd.data.storage

import com.kaivylabs.kivitunerobd.core.model.SpeedUnit
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidDefinition
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvSessionExporterTest {

    private class InMemoryCsvRepo(
        private val samples: List<LiveDataSampleRow>
    ) : KiviStorageRepository {
        override suspend fun loadVehicles(): List<VehicleProfile> = emptyList()
        override suspend fun loadActiveVehicleId(): String? = null
        override suspend fun upsertVehicle(profile: VehicleProfile) = Unit
        override suspend fun setActiveVehicle(vehicleId: String?) = Unit
        override suspend fun deleteVehicle(vehicleId: String) = Unit
        override suspend fun recordAdapterConnection(record: AdapterHistoryRecord) = Unit
        override suspend fun listRecentAdapters(limit: Int): List<AdapterHistoryRecord> = emptyList()
        override suspend fun createSession(session: DiagnosticSessionSummary) = Unit
        override suspend fun updateSessionDiagnosticSummary(
            sessionId: String,
            vehicleId: String?,
            milOn: Boolean?,
            dtcSummary: String?,
            readinessSummary: String?,
            reportText: String?
        ) = Unit
        override suspend fun finishSession(sessionId: String, endedAtMs: Long) = Unit
        override suspend fun listSessions(limit: Int): List<DiagnosticSessionSummary> = emptyList()
        override suspend fun getSession(sessionId: String): DiagnosticSessionSummary? = null
        override suspend fun deleteSession(sessionId: String) = Unit
        override suspend fun pruneByPolicy(policy: DataRetentionPolicy, nowMs: Long): Int = 0
        override suspend fun clearAllHistory() = Unit
        override suspend fun replaceSessionDtcs(sessionId: String, dtcs: List<DtcRecord>) = Unit
        override suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry> = emptyList()
        override suspend fun insertLiveSamplesBatch(sessionId: String, samples: List<LiveDataSampleRow>) = Unit
        override suspend fun listSessionSignals(sessionId: String): List<LiveDataSignal> =
            samples.map { LiveDataSignal(it.pid, it.ecuAddress) }.distinct()
        override suspend fun streamSessionSamples(
            sessionId: String,
            chunkSize: Int,
            onChunk: suspend (List<LiveDataSampleRow>) -> Unit
        ) {
            for (chunk in samples.chunked(chunkSize)) {
                onChunk(chunk)
            }
        }
        override suspend fun loadSessionSamples(sessionId: String, limit: Int): List<LiveDataSampleRow> = samples
        override suspend fun storageStats(): StorageStats = StorageStats()
    }

    @Test
    fun `exporter aligns sparse PIDs with empty placeholders and converts units`() = runBlocking {
        val baseTs = 1_700_000_000_000L
        val samples = listOf(
            // Bucket 0 (t=0): only ECT (0x05) and RPM (0x0C)
            LiveDataSampleRow(baseTs, 0x0C, "7E8", 1500.0),
            LiveDataSampleRow(baseTs + 50L, 0x05, "7E8", 100.0),
            // Bucket 1 (t=300ms): only Speed (0x0D = 100 km/h)
            LiveDataSampleRow(baseTs + 300L, 0x0D, "7E8", 100.0)
        )
        val session = DiagnosticSessionSummary(
            id = "s1",
            vehicleId = null,
            adapterName = "Sim",
            protocolName = "CAN",
            isSimulated = true,
            startedAtMs = baseTs,
            endedAtMs = baseTs + 500L,
            milOn = false,
            dtcSummary = null,
            readinessSummary = null,
            reportText = null,
            sampleCount = 3
        )
        val prefs = UnitPreferences(
            speed = SpeedUnit.MPH,
            temperature = TemperatureUnit.FAHRENHEIT
        )
        val sb = StringBuilder()
        val rows = CsvSessionExporter.export(
            session = session,
            repository = InMemoryCsvRepo(samples),
            unitPreferences = prefs,
            out = sb,
            bucketWindowMs = 250L
        )

        assertEquals(2, rows)
        val lines = sb.toString().trim().lines()
        assertEquals(3, lines.size)

        val headerCols = lines[0].split(',')
        assertEquals(
            listOf("timestamp_iso", "elapsed_s", "simulated", "0105_ECT (°F)", "010C_RPM (RPM)", "010D_VSS (mph)"),
            headerCols
        )

        val row1 = lines[1].split(',')
        assertEquals(6, row1.size)
        assertEquals("0.000", row1[1])
        assertEquals("true", row1[2])
        assertEquals("212", row1[3]) // 100 C == 212 F
        assertEquals("1500", row1[4])
        assertEquals("", row1[5]) // Missing speed preserves column width

        val row2 = lines[2].split(',')
        assertEquals(6, row2.size)
        assertEquals("0.300", row2[1])
        assertEquals("", row2[3])
        assertEquals("", row2[4])
        assertTrue(row2[5].startsWith("62.137"))
    }

    @Test
    fun `exporter keeps readings from separate ECUs in separate columns`() = runBlocking {
        val timestamp = 1_700_000_000_000L
        val samples = listOf(
            LiveDataSampleRow(timestamp, 0x0C, "7E9", 900.0),
            LiveDataSampleRow(timestamp + 50, 0x0C, "7E8", 800.0),
            LiveDataSampleRow(timestamp + 300, 0x0C, "7E9", 1000.0)
        )
        val session = DiagnosticSessionSummary(
            "multi-ecu", null, "ELM", "CAN", false, timestamp,
            timestamp + 500, null, null, null, null, samples.size
        )
        val output = StringBuilder()
        CsvSessionExporter.export(session, InMemoryCsvRepo(samples), UnitPreferences(), output)
        val lines = output.toString().lineSequence().take(3).map { it.split(',').drop(3) }.toList()
        assertEquals(
            listOf(
                listOf("010C_RPM [7E8] (RPM)", "010C_RPM [7E9] (RPM)"),
                listOf("800", "900"),
                listOf("", "1000")
            ),
            lines
        )
    }

    @Test
    fun `exporter streams more than 650 buckets without truncation`() = runBlocking {
        val baseTs = 1_700_000_000_000L
        val samples = (0 until 720).map { i ->
            LiveDataSampleRow(baseTs + i * 300L, 0x0C, "7E8", 800.0 + i)
        }
        val session = DiagnosticSessionSummary(
            id = "s-long",
            vehicleId = null,
            adapterName = "ELM",
            protocolName = "CAN",
            isSimulated = false,
            startedAtMs = baseTs,
            endedAtMs = baseTs + 720 * 300L,
            milOn = false,
            dtcSummary = null,
            readinessSummary = null,
            reportText = null,
            sampleCount = 720
        )
        val sb = StringBuilder()
        val rows = CsvSessionExporter.export(
            session = session,
            repository = InMemoryCsvRepo(samples),
            unitPreferences = UnitPreferences(),
            out = sb,
            bucketWindowMs = 250L
        )

        assertEquals(720, rows)
        val lines = sb.toString().trim().lines()
        assertEquals(721, lines.size)
    }

    @Test
    fun `rfc4180 helper quotes commas quotes and newlines`() {
        assertEquals("plain", CsvSessionExporter.escapeCsv("plain"))
        assertEquals("\"a,b\"", CsvSessionExporter.escapeCsv("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvSessionExporter.escapeCsv("say \"hi\""))
    }

    @Test
    fun `exporter uses EXT header and customUnitLabel for extended and custom pids`() = runBlocking {
        val customPid = 0x5010
        PidCatalog.registerDynamicDefinitions(
            listOf(
                PidDefinition(
                    pid = customPid,
                    name = "Injector Duty",
                    shortName = "INJDUTY",
                    category = PidCategory.OEM_ENHANCED,
                    unitKind = UnitKind.NONE,
                    expectedDataBytes = 1,
                    customUnitLabel = "degCW",
                    decode = { 0.0 }
                )
            )
        )
        try {
            val baseTs = 1_700_000_000_000L
            val samples = listOf(
                LiveDataSampleRow(baseTs, PidCatalog.EXT_EV_SOC, "7E8", 82.5),
                LiveDataSampleRow(baseTs + 20L, customPid, "GM-ALDL-F4", 12.0)
            )
            val session = DiagnosticSessionSummary(
                id = "s-ext",
                vehicleId = null,
                adapterName = "Sim",
                protocolName = "UDS",
                isSimulated = true,
                startedAtMs = baseTs,
                endedAtMs = baseTs + 100L,
                milOn = false,
                dtcSummary = null,
                readinessSummary = null,
                reportText = null,
                sampleCount = 2
            )
            val sb = StringBuilder()
            CsvSessionExporter.export(
                session = session,
                repository = InMemoryCsvRepo(samples),
                unitPreferences = UnitPreferences(),
                out = sb
            )
            val header = sb.toString().lines().first()
            assertTrue(header.contains("EXT-1001_HV SOC (%)"))
            assertTrue(header.contains("EXT-5010_INJDUTY (degCW)"))
        } finally {
            PidCatalog.clearDynamicDefinitions()
        }
    }
}

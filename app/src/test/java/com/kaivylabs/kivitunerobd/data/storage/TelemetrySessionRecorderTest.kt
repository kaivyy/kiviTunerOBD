package com.kaivylabs.kivitunerobd.data.storage

import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetrySessionRecorderTest {

    private class BatchTestRepo : KiviStorageRepository {
        val inserted = Collections.synchronizedList(mutableListOf<Pair<String, List<LiveDataSampleRow>>>())
        var finishedSessionId: String? = null
        var finishedAt: Long? = null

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
        override suspend fun finishSession(sessionId: String, endedAtMs: Long) {
            finishedSessionId = sessionId
            finishedAt = endedAtMs
        }
        override suspend fun listSessions(limit: Int): List<DiagnosticSessionSummary> = emptyList()
        override suspend fun getSession(sessionId: String): DiagnosticSessionSummary? = null
        override suspend fun deleteSession(sessionId: String) = Unit
        override suspend fun pruneByPolicy(policy: DataRetentionPolicy, nowMs: Long): Int = 0
        override suspend fun clearAllHistory() = Unit
        override suspend fun replaceSessionDtcs(sessionId: String, dtcs: List<DtcRecord>) = Unit
        override suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry> = emptyList()
        override suspend fun insertLiveSamplesBatch(sessionId: String, samples: List<LiveDataSampleRow>) {
            inserted += sessionId to samples.toList()
        }
        override suspend fun listSessionSignals(sessionId: String): List<LiveDataSignal> = emptyList()
        override suspend fun streamSessionSamples(
            sessionId: String,
            chunkSize: Int,
            onChunk: suspend (List<LiveDataSampleRow>) -> Unit
        ) = Unit
        override suspend fun loadSessionSamples(sessionId: String, limit: Int): List<LiveDataSampleRow> = emptyList()
        override suspend fun storageStats(): StorageStats = StorageStats()
    }

    @Test
    fun `recorder batches readings flushes on stop and ignores readings when idle`() = runBlocking {
        val repo = BatchTestRepo()
        val recorder = TelemetrySessionRecorder(
            repository = repo,
            flushIntervalMs = 5_000L,
            flushBatchSize = 50,
            clockMs = { 42_000L }
        )

        recorder.enqueue(listOf(DecodedPidReading(0x0C, "7E8", 900.0, UnitKind.RPM, 100L)))
        assertFalse(recorder.recordingState.value.isRecording)
        assertTrue(repo.inserted.isEmpty())

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        recorder.startRecording("sess-1", scope)
        assertTrue(recorder.recordingState.value.isRecording)

        val readings = (0 until 15).map { idx ->
            DecodedPidReading(0x0C, "7E8", 750.0 + idx * 10, UnitKind.RPM, 1_000L + idx * 100L)
        }
        recorder.enqueue(readings)
        assertEquals(15, recorder.recordingState.value.samplesRecorded)

        recorder.stopRecording()
        scope.cancel()

        assertFalse(recorder.recordingState.value.isRecording)
        assertEquals("sess-1", repo.finishedSessionId)
        assertEquals(42_000L, repo.finishedAt)
        val totalPersisted = repo.inserted.filter { it.first == "sess-1" }.sumOf { it.second.size }
        assertEquals(15, totalPersisted)
    }

    @Test
    fun `recorder deduplicates unchanged steady samples within 500ms and bounds pending queue`() = runBlocking {
        val repo = BatchTestRepo()
        val recorder = TelemetrySessionRecorder(
            repository = repo,
            flushIntervalMs = 60_000L,
            flushBatchSize = 5_000,
            clockMs = { 10_000L }
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        recorder.startRecording("sess-dedup", scope)

        // Identical quantized values within 500ms should deduplicate down to 1 sample, then allow >500ms later.
        recorder.enqueue(
            listOf(
                DecodedPidReading(0x0C, "7E8", 800.001, UnitKind.RPM, 1_000L),
                DecodedPidReading(0x0C, "7E8", 800.004, UnitKind.RPM, 1_200L),
                DecodedPidReading(0x0C, "7E8", 800.002, UnitKind.RPM, 1_550L)
            )
        )
        assertEquals(2, recorder.recordingState.value.samplesRecorded)

        // Bursting past MAX_PENDING_SAMPLES caps memory cleanly.
        val flood = (0 until 2_300).map { i ->
            DecodedPidReading(0x0D, "7E8", i.toDouble(), UnitKind.SPEED_KMH, 2_000L + i * 10L)
        }
        recorder.enqueue(flood)
        recorder.stopRecording()
        scope.cancel()

        val persisted = repo.inserted.filter { it.first == "sess-dedup" }.sumOf { it.second.size }
        assertTrue(persisted <= TelemetrySessionRecorder.MAX_PENDING_SAMPLES)
    }

    @Test
    fun `recorder skips non-finite values and tracks deduplication per ecu`() = runBlocking {
        val repo = BatchTestRepo()
        val recorder = TelemetrySessionRecorder(repository = repo, flushIntervalMs = 60_000L, flushBatchSize = 100)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        recorder.startRecording("sess-ecu", scope)

        recorder.enqueue(
            listOf(
                DecodedPidReading(0x0C, "7E8", Double.NaN, UnitKind.RPM, 100L),
                DecodedPidReading(0x0C, "7E8", Double.POSITIVE_INFINITY, UnitKind.RPM, 120L),
                DecodedPidReading(0x0C, "7E8", 850.0, UnitKind.RPM, 200L),
                DecodedPidReading(0x0C, "7E9", 850.0, UnitKind.RPM, 250L)
            )
        )
        assertEquals(2, recorder.recordingState.value.samplesRecorded)
        recorder.stopRecording()
        scope.cancel()
        val rows = repo.inserted.filter { it.first == "sess-ecu" }.flatMap { it.second }
        assertEquals(listOf("7E8", "7E9"), rows.map { it.ecuAddress })
    }
}

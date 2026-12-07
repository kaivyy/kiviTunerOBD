package com.kaivylabs.kivitunerobd.data.storage

import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class RecordingState(
    val isRecording: Boolean = false,
    val sessionId: String? = null,
    val startedAtMs: Long? = null,
    val samplesRecorded: Int = 0
)

/**
 * Pure-Kotlin asynchronous batched live-data recorder.
 * Never performs synchronous database blocking on polling loops; batches samples cleanly.
 */
class TelemetrySessionRecorder(
    private val repository: KiviStorageRepository,
    private val flushIntervalMs: Long = 750L,
    private val flushBatchSize: Int = 40,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onFlushCompleted: (() -> Unit)? = null
) {
    private val bufferLock = Any()
    private val pendingSamples = ArrayDeque<LiveDataSampleRow>(256)
    private val lastEnqueuedByPid = mutableMapOf<Pair<Int, String>, Pair<Long, Long>>()
    private val flushMutex = Mutex()
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    private val _recordingState = MutableStateFlow(RecordingState())
    val recordingState: StateFlow<RecordingState> = _recordingState.asStateFlow()

    @Volatile
    private var activeSessionId: String? = null
    private var flushJob: Job? = null

    fun startRecording(sessionId: String, scope: CoroutineScope) {
        synchronized(bufferLock) {
            pendingSamples.clear()
            lastEnqueuedByPid.clear()
        }
        flushJob?.cancel()
        activeSessionId = sessionId
        _recordingState.value = RecordingState(
            isRecording = true,
            sessionId = sessionId,
            startedAtMs = clockMs(),
            samplesRecorded = 0
        )

        flushJob = scope.launch(Dispatchers.IO) {
            while (isActive && activeSessionId == sessionId) {
                withTimeoutOrNull(flushIntervalMs) {
                    wakeChannel.receive()
                }
                flushPendingFor(sessionId)
            }
        }
    }

    fun enqueue(readings: List<DecodedPidReading>) {
        val targetSessionId = activeSessionId ?: return
        if (readings.isEmpty()) return

        val shouldFlushNow = synchronized(bufferLock) {
            if (activeSessionId != targetSessionId) return@synchronized false
            var insertedCount = 0
            for (reading in readings) {
                if (!reading.value.isFinite()) continue
                val quantized = Math.round(reading.value * 100.0)
                val key = reading.pid to reading.ecuAddress
                val prev = lastEnqueuedByPid[key]
                if (prev != null && prev.first == quantized &&
                    (reading.timestampMs - prev.second) in 0L until DEDUP_WINDOW_MS
                ) {
                    continue
                }
                lastEnqueuedByPid[key] = quantized to reading.timestampMs
                if (pendingSamples.size >= MAX_PENDING_SAMPLES) {
                    pendingSamples.removeFirst()
                }
                pendingSamples.addLast(
                    LiveDataSampleRow(
                        timestampMs = reading.timestampMs,
                        pid = reading.pid,
                        ecuAddress = reading.ecuAddress,
                        rawValue = reading.value
                    )
                )
                insertedCount++
            }
            if (insertedCount > 0) {
                val currentCount = _recordingState.value.samplesRecorded + insertedCount
                _recordingState.value = _recordingState.value.copy(samplesRecorded = currentCount)
            }
            pendingSamples.size >= flushBatchSize
        }

        if (shouldFlushNow) {
            wakeChannel.trySend(Unit)
        }
    }

    suspend fun flushNow() {
        val targetId = activeSessionId ?: return
        flushPendingFor(targetId)
    }

    suspend fun stopRecording() {
        val targetId = activeSessionId ?: return
        activeSessionId = null
        val job = flushJob
        flushJob = null
        job?.cancel()
        runCatching { job?.join() }

        withContext(NonCancellable) {
            flushPendingFor(targetId)
            repository.finishSession(targetId, clockMs())
            _recordingState.value = RecordingState()
            onFlushCompleted?.invoke()
        }
    }

    private suspend fun flushPendingFor(sessionId: String) {
        flushMutex.withLock {
            while (true) {
                val batch = synchronized(bufferLock) {
                    if (pendingSamples.isEmpty()) {
                        emptyList()
                    } else {
                        val out = ArrayList<LiveDataSampleRow>(minOf(pendingSamples.size, 250))
                        while (pendingSamples.isNotEmpty() && out.size < 250) {
                            out += pendingSamples.removeFirst()
                        }
                        out
                    }
                }
                if (batch.isEmpty()) break
                repository.insertLiveSamplesBatch(sessionId, batch)
                onFlushCompleted?.invoke()
            }
        }
    }

    companion object {
        const val MAX_PENDING_SAMPLES = 2_000
        const val DEDUP_WINDOW_MS = 500L
    }
}

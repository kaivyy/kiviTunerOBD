package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind

data class PidSessionStats(
    val min: Double,
    val max: Double,
    val average: Double,
    val sampleCount: Int
)

data class ConvertedPidStats(
    val min: Double,
    val max: Double,
    val average: Double,
    val sampleCount: Int,
    val unit: String
)

data class TimedSample(
    val timestampMs: Long,
    val value: Float
)

data class LiveTelemetrySnapshot(
    val isConnected: Boolean = false,
    val supportedPids: Set<Int> = emptySet(),
    val droppedUnsupportedPids: Set<Int> = emptySet(),
    val latestReadings: Map<Int, DecodedPidReading> = emptyMap(),
    val histories: Map<Int, List<Double>> = emptyMap(),
    val historyTimestamps: Map<Int, List<Long>> = emptyMap(),
    val statsByPid: Map<Int, PidSessionStats> = emptyMap(),
    val samplesPerSecond: Double = 0.0,
    val adapterVoltage: TelemetryValue = TelemetryValue.Unavailable("Not connected"),
    val lastSweepTimestampMs: Long = 0L
) {
    val activeSupportedPids: Set<Int>
        get() = supportedPids - droppedUnsupportedPids

    val totalSamplesBuffered: Int
        get() = histories.values.sumOf { it.size }

    fun telemetryValueFor(
        pid: Int,
        nowMs: Long,
        unitPreferences: UnitPreferences
    ): TelemetryValue {
        if (!isConnected) {
            return TelemetryValue.Unavailable("Not connected")
        }
        val def = PidCatalog.find(pid) ?: return TelemetryValue.Unsupported
        if (pid !in supportedPids || pid in droppedUnsupportedPids) {
            return TelemetryValue.Unsupported
        }
        val reading = latestReadings[pid]
            ?: return TelemetryValue.Unavailable("Awaiting sample")
        val (converted, rawUnitLabel) = UnitConverter.convert(reading.value, def.unitKind, unitPreferences)
        val unitLabel = def.customUnitLabel ?: rawUnitLabel
        val ageMs = (nowMs - reading.timestampMs).coerceAtLeast(0L)
        val maxAge = PriorityPollScheduler.tierFor(pid).maxAgeMs
        return if (ageMs > maxAge) {
            TelemetryValue.Stale(lastNumeric = converted, unit = unitLabel, ageMs = ageMs)
        } else {
            TelemetryValue.Available(
                numeric = converted,
                unit = unitLabel,
                timestampMs = reading.timestampMs,
                ecuSource = reading.ecuAddress
            )
        }
    }

    fun historyFor(pid: Int, unitPreferences: UnitPreferences): List<Float> {
        val def = PidCatalog.find(pid) ?: return emptyList()
        val raw = histories[pid].orEmpty()
        if (raw.isEmpty()) return emptyList()
        return raw.map { metricVal ->
            UnitConverter.convert(metricVal, def.unitKind, unitPreferences).first.toFloat()
        }
    }

    fun timedHistoryFor(pid: Int, unitPreferences: UnitPreferences): List<TimedSample> {
        val def = PidCatalog.find(pid) ?: return emptyList()
        val raw = histories[pid].orEmpty()
        if (raw.isEmpty()) return emptyList()
        val rawTs = historyTimestamps[pid].orEmpty()
        val hasAlignedTs = rawTs.size == raw.size
        return List(raw.size) { idx ->
            val converted = UnitConverter.convert(raw[idx], def.unitKind, unitPreferences).first.toFloat()
            val ts = if (hasAlignedTs) rawTs[idx] else idx.toLong()
            TimedSample(timestampMs = ts, value = converted)
        }
    }

    fun statsFor(pid: Int, unitPreferences: UnitPreferences): ConvertedPidStats? {
        val raw = statsByPid[pid] ?: return null
        val def = PidCatalog.find(pid) ?: return null
        val (minC, rawUnit) = UnitConverter.convert(raw.min, def.unitKind, unitPreferences)
        val unit = def.customUnitLabel ?: rawUnit
        val (maxC, _) = UnitConverter.convert(raw.max, def.unitKind, unitPreferences)
        val (avgC, _) = UnitConverter.convert(raw.average, def.unitKind, unitPreferences)
        return ConvertedPidStats(
            min = minOf(minC, maxC),
            max = maxOf(minC, maxC),
            average = avgC,
            sampleCount = raw.sampleCount,
            unit = unit
        )
    }

    /** Prefers ECU PID 0142 when supported, falling back to adapter ATRV pin-16 voltage. */
    fun bestVoltage(nowMs: Long, unitPreferences: UnitPreferences): Pair<TelemetryValue, String> {
        val ecuVolt = telemetryValueFor(0x42, nowMs, unitPreferences)
        if (ecuVolt is TelemetryValue.Available || ecuVolt is TelemetryValue.Stale) {
            return ecuVolt to "Control Module Voltage"
        }
        return if (adapterVoltage is TelemetryValue.Available || adapterVoltage is TelemetryValue.Stale) {
            adapterVoltage to "OBD Pin-16 Voltage (ATRV)"
        } else {
            TelemetryValue.Unavailable("Not connected") to "Control Module Voltage"
        }
    }
}

/**
 * Thread-safe bounded ring-buffer store keeping raw metric readings and 3-strike drop state.
 */
class LiveTelemetryStore(
    private val maxSamplesPerPid: Int = 1_200,
    private val maxRetentionMs: Long = 70_000L
) {
    private data class RawSample(
        val timestampMs: Long,
        val value: Double
    )

    private class RunningAccumulator(
        var min: Double,
        var max: Double,
        var sum: Double,
        var count: Int
    ) {
        fun record(value: Double) {
            if (value < min) min = value
            if (value > max) max = value
            sum += value
            count += 1
        }

        fun toStats(): PidSessionStats = PidSessionStats(
            min = min,
            max = max,
            average = sum / count.coerceAtLeast(1),
            sampleCount = count
        )
    }

    private val lock = Any()
    private var isConnected = false
    private val supported = linkedSetOf<Int>()
    private val dropped = linkedSetOf<Int>()
    private val consecutiveMisses = mutableMapOf<Int, Int>()
    private val readings = mutableMapOf<Int, DecodedPidReading>()
    private val ringBuffers = mutableMapOf<Int, ArrayDeque<RawSample>>()
    private val historyValues = mutableMapOf<Int, List<Double>>()
    private val historyTimes = mutableMapOf<Int, List<Long>>()
    private val accumulators = mutableMapOf<Int, RunningAccumulator>()
    private val recentSampleTimestamps = ArrayDeque<Long>()
    private var adapterVoltage: TelemetryValue = TelemetryValue.Unavailable("Not connected")
    private var lastSweepMs = 0L

    fun startSession(supportedSensorPids: Set<Int>) = synchronized(lock) {
        isConnected = true
        supported.clear()
        supported.addAll(supportedSensorPids)
        dropped.clear()
        consecutiveMisses.clear()
        readings.clear()
        ringBuffers.clear()
        historyValues.clear()
        historyTimes.clear()
        accumulators.clear()
        recentSampleTimestamps.clear()
        adapterVoltage = TelemetryValue.Unavailable("Awaiting ATRV")
        lastSweepMs = 0L
    }

    fun resetDisconnected() = synchronized(lock) {
        isConnected = false
        supported.clear()
        dropped.clear()
        consecutiveMisses.clear()
        readings.clear()
        ringBuffers.clear()
        historyValues.clear()
        historyTimes.clear()
        accumulators.clear()
        recentSampleTimestamps.clear()
        adapterVoltage = TelemetryValue.Unavailable("Not connected")
        lastSweepMs = 0L
    }

    fun resetSessionStats() = synchronized(lock) {
        accumulators.clear()
        recentSampleTimestamps.clear()
    }

    fun recordReadings(newReadings: List<DecodedPidReading>, sweepTimestampMs: Long) = synchronized(lock) {
        // Keep primary ECU reading when multiple ECUs respond to the same PID.
        val firstPerPid = linkedMapOf<Int, DecodedPidReading>()
        for (r in newReadings) {
            if (!r.value.isFinite()) continue
            firstPerPid.putIfAbsent(r.pid, r)
        }
        if (firstPerPid.isEmpty()) return@synchronized
        for ((pid, reading) in firstPerPid) {
            if (PidCatalog.find(pid) != null) {
                supported += pid
                dropped -= pid
            }
            consecutiveMisses[pid] = 0
            readings[pid] = reading
            val buffer = ringBuffers.getOrPut(pid) { ArrayDeque(maxSamplesPerPid.coerceAtLeast(1).coerceAtMost(1_200)) }
            val rawTs = if (reading.timestampMs > 0L) reading.timestampMs else sweepTimestampMs
            val lastTs = buffer.lastOrNull()?.timestampMs
            val ts = if (lastTs != null && rawTs < lastTs) lastTs else rawTs
            buffer.addLast(RawSample(timestampMs = ts, value = reading.value))
            historyValues.remove(pid)
            historyTimes.remove(pid)
            val cap = maxSamplesPerPid.coerceAtLeast(1)
            while (buffer.size > cap) {
                buffer.removeFirst()
            }
            if (maxRetentionMs > 0L) {
                val cutoff = ts - maxRetentionMs
                while (buffer.size > 2 && buffer.first().timestampMs < cutoff) {
                    buffer.removeFirst()
                }
            }

            val acc = accumulators[pid]
            if (acc == null) {
                accumulators[pid] = RunningAccumulator(
                    min = reading.value,
                    max = reading.value,
                    sum = reading.value,
                    count = 1
                )
            } else {
                acc.record(reading.value)
            }
            recentSampleTimestamps.addLast(sweepTimestampMs)
        }
        val windowCutoff = sweepTimestampMs - RATE_WINDOW_MS
        while (recentSampleTimestamps.isNotEmpty() && recentSampleTimestamps.first() < windowCutoff) {
            recentSampleTimestamps.removeFirst()
        }
        lastSweepMs = sweepTimestampMs
    }

    fun recordAdapterVoltage(volts: Double, timestampMs: Long) = synchronized(lock) {
        adapterVoltage = TelemetryValue.Available(
            numeric = volts,
            unit = UnitConverter.convert(volts, UnitKind.VOLTAGE, com.kaivylabs.kivitunerobd.core.model.UnitPreferences()).second,
            timestampMs = timestampMs,
            ecuSource = "ELM327"
        )
    }

    /** Returns true if the PID reached the 3-strike threshold and was dropped. */
    fun recordMiss(pid: Int, maxStrikes: Int = 3): Boolean = synchronized(lock) {
        val next = (consecutiveMisses[pid] ?: 0) + 1
        consecutiveMisses[pid] = next
        if (next >= maxStrikes) {
            dropped += pid
            true
        } else {
            false
        }
    }

    fun registerSupportedPids(pids: Collection<Int>) = synchronized(lock) {
        if (pids.isEmpty()) return@synchronized
        supported.addAll(pids)
        dropped.removeAll(pids.toSet())
    }

    /**
     * Replaces all dynamically registered custom PIDs (e.g. from .adx / OBDb imports)
     * while preserving built-in ECU PIDs and historical telemetry for standard channels.
     */
    fun replaceDynamicSupportedPids(
        newDynamicPids: Collection<Int>,
        isBuiltIn: (Int) -> Boolean
    ) = synchronized(lock) {
        supported.removeAll { !isBuiltIn(it) }
        dropped.removeAll { !isBuiltIn(it) }
        consecutiveMisses.keys.removeAll { !isBuiltIn(it) }
        readings.keys.removeAll { !isBuiltIn(it) }
        ringBuffers.keys.removeAll { !isBuiltIn(it) }
        historyValues.keys.removeAll { !isBuiltIn(it) }
        historyTimes.keys.removeAll { !isBuiltIn(it) }
        accumulators.keys.removeAll { !isBuiltIn(it) }
        if (newDynamicPids.isNotEmpty()) {
            supported.addAll(newDynamicPids)
            dropped.removeAll(newDynamicPids.toSet())
        }
    }

    fun hasReading(pid: Int): Boolean = synchronized(lock) {
        pid in readings
    }

    fun activeCandidates(): Set<Int> = synchronized(lock) {
        (supported - dropped).toSet()
    }

    fun snapshot(): LiveTelemetrySnapshot = synchronized(lock) {
        val sampleCount = recentSampleTimestamps.size
        val rateHz = if (sampleCount == 0) {
            0.0
        } else {
            val spanMs = (recentSampleTimestamps.last() - recentSampleTimestamps.first())
                .coerceAtLeast(1_000L)
            sampleCount * 1000.0 / spanMs
        }
        for ((pid, buffer) in ringBuffers) {
            historyValues.getOrPut(pid) { buffer.map { it.value } }
            historyTimes.getOrPut(pid) { buffer.map { it.timestampMs } }
        }
        LiveTelemetrySnapshot(
            isConnected = isConnected,
            supportedPids = supported.toSet(),
            droppedUnsupportedPids = dropped.toSet(),
            latestReadings = readings.toMap(),
            histories = historyValues.toMap(),
            historyTimestamps = historyTimes.toMap(),
            statsByPid = accumulators.mapValues { (_, acc) -> acc.toStats() },
            samplesPerSecond = rateHz,
            adapterVoltage = adapterVoltage,
            lastSweepTimestampMs = lastSweepMs
        )
    }

    companion object {
        private const val RATE_WINDOW_MS = 10_000L
    }
}

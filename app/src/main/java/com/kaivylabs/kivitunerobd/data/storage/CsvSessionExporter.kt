package com.kaivylabs.kivitunerobd.data.storage

import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Streams SQLite telemetry samples into RFC-4180 timestamp-aligned CSV rows.
 * Aligns sparse sensors to a stable column layout so columns never shift when PIDs report asynchronously.
 */
object CsvSessionExporter {

    suspend fun export(
        session: DiagnosticSessionSummary,
        repository: KiviStorageRepository,
        unitPreferences: UnitPreferences,
        out: Appendable,
        bucketWindowMs: Long = 250L
    ): Int {
        val signals = repository.listSessionSignals(session.id)
            .sortedWith(compareBy(LiveDataSignal::pid, LiveDataSignal::ecuAddress))
        val signalCounts = signals.groupingBy(LiveDataSignal::pid).eachCount()
        val definitions = signals.associate { it.pid to PidCatalog.find(it.pid) }
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val headerColumns = buildList {
            add("timestamp_iso")
            add("elapsed_s")
            add("simulated")
            for ((pid, ecuAddress) in signals) {
                val def = definitions[pid]
                val unit = def?.let {
                    it.customUnitLabel ?: UnitConverter.convert(0.0, it.unitKind, unitPreferences).second
                } ?: ""
                val hex = pid.toString(16).uppercase().padStart(2, '0')
                val label = def?.let { "${it.hexCode}_${it.shortName}" } ?: "PID_0x$hex"
                val uniqueLabel = if ((signalCounts[pid] ?: 0) > 1) "$label [$ecuAddress]" else label
                add(if (unit.isNotBlank()) "$uniqueLabel ($unit)" else uniqueLabel)
            }
        }
        out.append(headerColumns.joinToString(",") { escapeCsv(it) })
        out.append('\n')

        if (signals.isEmpty()) return 0

        var firstTimestampMs: Long? = null
        var bucketStartMs: Long? = null
        val bucketValues = hashMapOf<LiveDataSignal, Double>()
        var exportedRows = 0

        fun flushBucket() {
            val bStart = bucketStartMs ?: return
            val origin = firstTimestampMs ?: bStart
            val elapsedSec = (bStart - origin).coerceAtLeast(0L) / 1000.0

            out.append(escapeCsv(isoFormatter.format(Date(bStart))))
            out.append(',')
            out.append(String.format(Locale.US, "%.3f", elapsedSec))
            out.append(',')
            out.append(if (session.isSimulated) "true" else "false")

            for (signal in signals) {
                out.append(',')
                val raw = bucketValues[signal]
                if (raw != null) {
                    val def = definitions[signal.pid]
                    val converted = if (def != null) {
                        UnitConverter.convert(raw, def.unitKind, unitPreferences).first
                    } else {
                        raw
                    }
                    out.append(formatNumber(converted))
                }
            }
            out.append('\n')
            bucketValues.clear()
            exportedRows++
        }

        repository.streamSessionSamples(session.id, chunkSize = 500) { chunk ->
            for (sample in chunk) {
                if (firstTimestampMs == null) {
                    firstTimestampMs = sample.timestampMs
                }
                val currentStart = bucketStartMs
                if (currentStart == null) {
                    bucketStartMs = sample.timestampMs
                } else if (sample.timestampMs - currentStart >= bucketWindowMs) {
                    flushBucket()
                    bucketStartMs = sample.timestampMs
                }
                bucketValues[LiveDataSignal(sample.pid, sample.ecuAddress)] = sample.rawValue
            }
        }

        if (bucketValues.isNotEmpty()) {
            flushBucket()
        }
        return exportedRows
    }

    internal fun escapeCsv(value: String): String {
        val needsQuotes = value.indexOfAny(charArrayOf(',', '"', '\n', '\r')) >= 0
        if (!needsQuotes) return value
        return "\"${value.replace("\"", "\"\"")}\""
    }

    private fun formatNumber(value: Double): String {
        if (!value.isFinite()) return ""
        val formatted = String.format(Locale.US, "%.4f", value)
        return if (formatted.contains('.')) {
            formatted.trimEnd('0').trimEnd('.')
        } else {
            formatted
        }
    }
}

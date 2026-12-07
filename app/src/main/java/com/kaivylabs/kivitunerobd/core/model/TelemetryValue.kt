package com.kaivylabs.kivitunerobd.core.model

import java.util.Locale

/**
 * Preserves provenance and validity for every sensor reading so missing or unsupported
 * values are never displayed as zero.
 */
sealed interface TelemetryValue {
    data class Available(
        val numeric: Double,
        val unit: String,
        val timestampMs: Long,
        val ecuSource: String? = null
    ) : TelemetryValue

    data class Stale(
        val lastNumeric: Double,
        val unit: String,
        val ageMs: Long
    ) : TelemetryValue

    data object Unsupported : TelemetryValue

    data class Unavailable(val reason: String) : TelemetryValue

    fun displayNumber(decimals: Int = 0): String {
        val raw = when (this) {
            is Available -> numeric
            is Stale -> lastNumeric
            Unsupported, is Unavailable -> return "--"
        }
        return if (decimals <= 0) {
            Math.round(raw).toString()
        } else {
            String.format(Locale.US, "%.${decimals}f", raw)
        }
    }

    fun displayUnit(fallbackUnit: String): String = when (this) {
        is Available -> unit
        is Stale -> unit
        Unsupported -> "N/S"
        is Unavailable -> fallbackUnit
    }
}

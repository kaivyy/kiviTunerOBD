package com.kaivylabs.kivitunerobd.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TelemetryValueTest {
    @Test
    fun unavailable_and_unsupported_render_placeholder_never_zero() {
        assertEquals("--", TelemetryValue.Unavailable("Disconnected").displayNumber())
        assertEquals("--", TelemetryValue.Unsupported.displayNumber(decimals = 1))
        assertEquals("N/S", TelemetryValue.Unsupported.displayUnit("kPa"))
        assertEquals("kPa", TelemetryValue.Unavailable("Disconnected").displayUnit("kPa"))
    }

    @Test
    fun zero_reading_is_preserved_distinctly_when_available() {
        val speedZero = TelemetryValue.Available(
            numeric = 0.0,
            unit = "km/h",
            timestampMs = 1000L,
            ecuSource = "7E8"
        )
        assertEquals("0", speedZero.displayNumber(decimals = 0))
        assertEquals("km/h", speedZero.displayUnit("mph"))
    }

    @Test
    fun negative_fuel_trim_formats_with_decimal_precision() {
        val trim = TelemetryValue.Available(
            numeric = -2.34,
            unit = "%",
            timestampMs = 1000L
        )
        assertEquals("-2.3", trim.displayNumber(decimals = 1))
    }
}

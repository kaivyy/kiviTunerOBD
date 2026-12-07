package com.kaivylabs.kivitunerobd.design.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryChartMathTest {

    @Test
    fun `computeAxisScale handles empty flat normal and non finite inputs`() {
        val empty = TelemetryChartMath.computeAxisScale(emptyList())
        assertTrue(empty.isFlat)
        assertEquals(0f, empty.min, 0.001f)
        assertEquals(1f, empty.max, 0.001f)

        val flat = TelemetryChartMath.computeAxisScale(listOf(90f, 90f, Float.NaN, 90f))
        assertTrue(flat.isFlat)
        assertEquals(90f, flat.mid, 0.001f)
        assertTrue(flat.max > 90f && flat.min < 90f)

        val varied = TelemetryChartMath.computeAxisScale(listOf(800f, 1200f, 1800f, Float.POSITIVE_INFINITY))
        assertFalse(varied.isFlat)
        assertEquals(720f, varied.min, 0.01f)
        assertEquals(1880f, varied.max, 0.01f)
    }

    @Test
    fun `monotone cubic spline never overshoots sample bounds across step square and spike waves`() {
        val waveforms = listOf(
            floatArrayOf(0f, 0f, 100f, 100f),
            floatArrayOf(0f, 100f, 100f, 0f),
            floatArrayOf(14.2f, 14.2f, 14.8f, 13.6f, 14.2f, 14.2f),
            floatArrayOf(0f, 1f, 10f, 11f, 50f, 52f),
            floatArrayOf(0.1f, 0.85f, 0.12f, 0.88f, 0.10f)
        )

        for (ys in waveforms) {
            val xs = FloatArray(ys.size) { it * 12f }
            val segments = TelemetryChartMath.computeMonotoneCubicSegments(xs, ys)
            assertEquals(ys.size - 1, segments.size)

            for ((idx, seg) in segments.withIndex()) {
                val segLow = minOf(ys[idx], ys[idx + 1]) - 1e-4f
                val segHigh = maxOf(ys[idx], ys[idx + 1]) + 1e-4f
                for (step in 0..20) {
                    val t = step / 20f
                    val u = 1f - t
                    val y = u * u * u * seg.y0 +
                        3f * u * u * t * seg.cy1 +
                        3f * u * t * t * seg.cy2 +
                        t * t * t * seg.y1
                    assertTrue(
                        "Segment $idx overshoot: y=$y outside [$segLow, $segHigh]",
                        y in segLow..segHigh
                    )
                }
            }
        }
    }

    @Test
    fun `inspectSampleIndex and formatAxisValue stay bounded and tabular`() {
        assertEquals(-1, TelemetryChartMath.inspectSampleIndex(0.5f, 0))
        assertEquals(0, TelemetryChartMath.inspectSampleIndex(-0.4f, 10))
        assertEquals(9, TelemetryChartMath.inspectSampleIndex(1.6f, 10))
        assertEquals(4, TelemetryChartMath.inspectSampleIndex(0.45f, 10))

        assertEquals("0", TelemetryChartMath.formatAxisValue(-0.00001f, 0))
        assertEquals("14.2", TelemetryChartMath.formatAxisValue(14.24f, 1))
        assertEquals("2450", TelemetryChartMath.formatAxisValue(2450.3f, 0))
    }

    @Test
    fun `computeAxisScale respects minSpan and floorMin for quantized sensors`() {
        val oneDegreeStep = TelemetryChartMath.computeAxisScale(
            values = listOf(88f, 88f, 88f, 89f, 89f),
            minSpan = 12f,
            floorMin = null
        )
        assertFalse(oneDegreeStep.isFlat)
        assertTrue("Expected span >= 12, got ${oneDegreeStep.span}", oneDegreeStep.span >= 12f - 1e-3f)

        val lowSpeed = TelemetryChartMath.computeAxisScale(
            values = floatArrayOf(0f, 2f, 3f),
            minSpan = 20f,
            floorMin = 0f
        )
        assertEquals(0f, lowSpeed.min, 0.001f)
        assertTrue(lowSpeed.max >= 20f - 1e-3f)

        val flatCentered = TelemetryChartMath.computeAxisScale(
            values = listOf(90f, 90f, 90f),
            minSpan = 12f,
            floorMin = null
        )
        assertTrue(flatCentered.isFlat)
        assertEquals(90f, flatCentered.mid, 0.001f)
        assertEquals(12f, flatCentered.span, 0.001f)
    }

    @Test
    fun `prepareTrace slices time windows and maps xFractions accurately`() {
        val values = List(61) { it * 10f }
        val timestamps = List(61) { it * 1_000L } // 0s..60s

        val trace15 = TelemetryChartMath.prepareTrace(
            values = values,
            timestampsMs = timestamps,
            window = ChartTimeWindow.SEC_15,
            globalEndMs = 60_000L,
            globalStartMs = 0L
        )
        assertTrue(trace15.hasTimeAxis)
        assertEquals(16, trace15.rawValues.size)
        assertEquals(450f, trace15.rawValues.first(), 0.001f)
        assertEquals(600f, trace15.rawValues.last(), 0.001f)
        assertEquals(0f, trace15.xFractions.first(), 0.001f)
        assertEquals(1f, trace15.xFractions.last(), 0.001f)

        val traceAll = TelemetryChartMath.prepareTrace(
            values = values,
            timestampsMs = timestamps,
            window = ChartTimeWindow.ALL,
            globalEndMs = 60_000L,
            globalStartMs = 0L
        )
        assertEquals(61, traceAll.rawValues.size)
        assertEquals(0f, traceAll.xFractions.first(), 0.001f)
        assertEquals(0.5f, traceAll.xFractions[30], 0.001f)
        assertEquals(1f, traceAll.xFractions.last(), 0.001f)

        // Fallback without timestamps obeys fallbackMaxSamples
        val untimed = TelemetryChartMath.prepareTrace(
            values = List(200) { it.toFloat() },
            timestampsMs = emptyList(),
            window = ChartTimeWindow.SEC_15,
            globalEndMs = null,
            globalStartMs = null
        )
        assertFalse(untimed.hasTimeAxis)
        assertEquals(90, untimed.rawValues.size)
        assertEquals(110f, untimed.rawValues.first(), 0.001f)
        assertEquals(199f, untimed.rawValues.last(), 0.001f)
    }

    @Test
    fun `smoothVisualValues reduces staircase steps without exceeding bounds`() {
        val staircase = floatArrayOf(88f, 88f, 88f, 88f, 88f, 89f, 89f, 89f, 89f, 89f)
        val timestamps = LongArray(staircase.size) { it * 250L }

        val timedSmooth = TelemetryChartMath.smoothVisualValues(
            values = staircase,
            timestampsMs = timestamps,
            sigmaMs = 400f
        )
        val untimedSmooth = TelemetryChartMath.smoothVisualValues(staircase)

        for (arr in listOf(timedSmooth, untimedSmooth)) {
            assertEquals(staircase.size, arr.size)
            var maxStepDelta = 0f
            for (i in arr.indices) {
                assertTrue(arr[i].isFinite())
                assertTrue("Smoothed value ${arr[i]} outside [88, 89]", arr[i] in 88f..89f)
                if (i > 0) {
                    val delta = kotlin.math.abs(arr[i] - arr[i - 1])
                    if (delta > maxStepDelta) maxStepDelta = delta
                }
            }
            assertTrue("Expected max step < 0.7f, got $maxStepDelta", maxStepDelta < 0.7f)
        }
    }

    @Test
    fun `inspectNearestPointIndex finds nearest irregular point`() {
        val xs = floatArrayOf(0.1f, 0.25f, 0.8f, 1.0f)
        assertEquals(-1, TelemetryChartMath.inspectNearestPointIndex(0.5f, FloatArray(0)))
        assertEquals(0, TelemetryChartMath.inspectNearestPointIndex(0.0f, xs))
        assertEquals(1, TelemetryChartMath.inspectNearestPointIndex(0.4f, xs))
        assertEquals(2, TelemetryChartMath.inspectNearestPointIndex(0.7f, xs))
        assertEquals(3, TelemetryChartMath.inspectNearestPointIndex(1.0f, xs))
    }

    @Test
    fun `prepareTrace fills full width when available span is shorter than target window`() {
        val values = List(19) { it * 100f }
        val timestamps = List(19) { it * 1_000L } // 18s span total

        val trace60 = TelemetryChartMath.prepareTrace(
            values = values,
            timestampsMs = timestamps,
            window = ChartTimeWindow.SEC_60,
            globalEndMs = 18_000L,
            globalStartMs = 0L
        )
        assertTrue(trace60.hasTimeAxis)
        assertEquals(18_000L, trace60.windowSpanMs)
        assertEquals(19, trace60.rawValues.size)
        assertEquals(0f, trace60.xFractions.first(), 0.001f)
        assertEquals(1f, trace60.xFractions.last(), 0.001f)
    }

    @Test
    fun `prepareTrace inserts interpolated left edge anchor when samples straddle startMs`() {
        val values = listOf(10f, 20f, 40f, 50f)
        val timestamps = listOf(10_000L, 14_500L, 15_500L, 30_000L)

        val trace15 = TelemetryChartMath.prepareTrace(
            values = values,
            timestampsMs = timestamps,
            window = ChartTimeWindow.SEC_15,
            globalEndMs = 30_000L,
            globalStartMs = 10_000L
        )
        assertTrue(trace15.hasTimeAxis)
        assertEquals(15_000L, trace15.windowSpanMs)
        assertEquals(3, trace15.rawValues.size)
        assertEquals(15_000L, trace15.timestampsMs.first())
        assertEquals(0f, trace15.xFractions.first(), 0.001f)
        assertEquals(30f, trace15.rawValues.first(), 0.001f)
        assertEquals(40f, trace15.rawValues[1], 0.001f)
        assertEquals(50f, trace15.rawValues[2], 0.001f)
    }

    @Test
    fun `downsampleForDisplay caps density preserves spikes and avoids overshoot`() {
        val n = 600
        val xs = FloatArray(n) { it / (n - 1).toFloat() }
        val ys = FloatArray(n) { i ->
            when (i) {
                250 -> 5000f
                251 -> 400f
                else -> 1000f + (i % 7) * 20f
            }
        }

        val smoothCurve = TelemetryChartMath.downsampleForDisplay(
            xFractions = xs,
            values = ys,
            interpMode = ChartInterpolationMode.SMOOTH,
            maxPoints = 110
        )
        assertTrue(smoothCurve.values.size <= 110)
        assertEquals(0f, smoothCurve.xFractions.first(), 0.001f)
        assertEquals(1f, smoothCurve.xFractions.last(), 0.001f)
        for (i in 1 until smoothCurve.xFractions.size) {
            assertTrue(smoothCurve.xFractions[i] >= smoothCurve.xFractions[i - 1])
            assertTrue(smoothCurve.values[i] in 400f..5000f)
        }

        val sharpCurve = TelemetryChartMath.downsampleForDisplay(
            xFractions = xs,
            values = ys,
            interpMode = ChartInterpolationMode.SHARP,
            maxPoints = 110
        )
        assertTrue(sharpCurve.values.size <= 110)
        assertTrue("Expected SHARP max peak 5000 preserved", sharpCurve.values.any { it >= 4999f })
        assertTrue("Expected SHARP min valley 400 preserved", sharpCurve.values.any { it <= 401f })
        for (i in 1 until sharpCurve.xFractions.size) {
            assertTrue(sharpCurve.xFractions[i] >= sharpCurve.xFractions[i - 1])
        }
    }

    @Test
    fun `computeMonotoneCubicSegments stays finite when consecutive x values match`() {
        val xs = floatArrayOf(0f, 10f, 10f, 25f, 40f)
        val ys = floatArrayOf(100f, 120f, 200f, 150f, 180f)
        val segments = TelemetryChartMath.computeMonotoneCubicSegments(xs, ys)
        assertEquals(xs.size - 1, segments.size)
        for (seg in segments) {
            assertTrue(seg.cx1.isFinite() && seg.cy1.isFinite())
            assertTrue(seg.cx2.isFinite() && seg.cy2.isFinite())
        }
    }
}

package com.kaivylabs.kivitunerobd.design.components

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ChartLayoutMode {
    SPLIT,
    OVERLAY
}

enum class ChartInterpolationMode {
    SHARP,
    SMOOTH
}

enum class ChartTimeWindow(
    val durationMs: Long?,
    val fallbackMaxSamples: Int,
    val labelEn: String,
    val labelId: String
) {
    SEC_15(15_000L, 90, "15s", "15d"),
    SEC_30(30_000L, 180, "30s", "30d"),
    SEC_60(60_000L, 360, "60s", "60d"),
    ALL(null, Int.MAX_VALUE, "All", "Semua")
}

data class PreparedTrace(
    val rawValues: FloatArray,
    val timestampsMs: LongArray,
    val xFractions: FloatArray,
    val hasTimeAxis: Boolean,
    val windowSpanMs: Long
)

data class DisplayCurve(
    val xFractions: FloatArray,
    val values: FloatArray
)

data class ChartAxisScale(
    val min: Float,
    val max: Float,
    val isFlat: Boolean
) {
    val mid: Float
        get() = (min + max) / 2f

    val span: Float
        get() = (max - min).coerceAtLeast(1e-5f)
}

data class CubicSegment(
    val x0: Float,
    val y0: Float,
    val cx1: Float,
    val cy1: Float,
    val cx2: Float,
    val cy2: Float,
    val x1: Float,
    val y1: Float
)

/**
 * Pure-Kotlin oscilloscope scale, time-window projection, zero-phase smoothing,
 * Fritsch-Carlson monotone cubic spline, and crosshair helpers.
 * Overshoot-free by construction so rendered telemetry never exceeds real ECU bounds.
 */
object TelemetryChartMath {

    fun computeAxisScale(
        values: List<Float>,
        minSpan: Float = 0f,
        floorMin: Float? = null
    ): ChartAxisScale {
        var rawMin = Float.POSITIVE_INFINITY
        var rawMax = Float.NEGATIVE_INFINITY
        var count = 0
        for (v in values) {
            if (!v.isFinite()) continue
            if (v < rawMin) rawMin = v
            if (v > rawMax) rawMax = v
            count++
        }
        return finalizeAxisScale(rawMin, rawMax, count, minSpan, floorMin)
    }

    fun computeAxisScale(
        values: FloatArray,
        minSpan: Float = 0f,
        floorMin: Float? = null
    ): ChartAxisScale {
        var rawMin = Float.POSITIVE_INFINITY
        var rawMax = Float.NEGATIVE_INFINITY
        var count = 0
        for (v in values) {
            if (!v.isFinite()) continue
            if (v < rawMin) rawMin = v
            if (v > rawMax) rawMax = v
            count++
        }
        return finalizeAxisScale(rawMin, rawMax, count, minSpan, floorMin)
    }

    private fun finalizeAxisScale(
        rawMin: Float,
        rawMax: Float,
        count: Int,
        minSpan: Float,
        floorMin: Float?
    ): ChartAxisScale {
        if (count == 0) {
            val base = floorMin ?: 0f
            val span = if (minSpan > 0f) maxOf(1f, minSpan) else 1f
            return ChartAxisScale(min = base, max = base + span, isFlat = true)
        }
        val rawSpan = rawMax - rawMin
        if (rawSpan <= 1e-4f) {
            if (minSpan > 0f) {
                val half = minSpan * 0.5f
                var lo = rawMin - half
                var hi = rawMax + half
                if (floorMin != null && rawMin >= floorMin && lo < floorMin) {
                    lo = floorMin
                    hi = maxOf(rawMax + minSpan * 0.5f, lo + minSpan)
                }
                return ChartAxisScale(min = lo, max = hi, isFlat = true)
            }
            val pad = maxOf(abs(rawMin) * 0.05f, 1f)
            return ChartAxisScale(min = rawMin - pad, max = rawMax + pad, isFlat = true)
        }
        val pad = rawSpan * 0.08f
        val paddedSpan = rawSpan + pad * 2f
        if (minSpan > 0f && paddedSpan < minSpan) {
            val center = (rawMin + rawMax) * 0.5f
            var lo = center - minSpan * 0.5f
            var hi = center + minSpan * 0.5f
            if (floorMin != null && rawMin >= floorMin && lo < floorMin) {
                lo = floorMin
                hi = maxOf(rawMax + pad, lo + minSpan)
            }
            return ChartAxisScale(min = lo, max = hi, isFlat = false)
        }
        val lo = if (floorMin != null && rawMin >= floorMin) {
            maxOf(floorMin, rawMin - pad)
        } else {
            rawMin - pad
        }
        val hi = rawMax + pad
        return ChartAxisScale(min = lo, max = hi, isFlat = false)
    }

    fun prepareTrace(
        values: List<Float>,
        timestampsMs: List<Long>,
        window: ChartTimeWindow,
        globalEndMs: Long?,
        globalStartMs: Long?
    ): PreparedTrace {
        val hasAlignedInputTs = timestampsMs.size == values.size && timestampsMs.isNotEmpty()
        val cleanVals = ArrayList<Float>(values.size)
        val cleanTs = ArrayList<Long>(if (hasAlignedInputTs) values.size else 0)
        for (i in values.indices) {
            val v = values[i]
            if (!v.isFinite()) continue
            cleanVals.add(v)
            if (hasAlignedInputTs) {
                cleanTs.add(timestampsMs[i])
            }
        }
        if (cleanVals.isEmpty()) {
            return PreparedTrace(
                rawValues = FloatArray(0),
                timestampsMs = LongArray(0),
                xFractions = FloatArray(0),
                hasTimeAxis = false,
                windowSpanMs = 0L
            )
        }

        val minSeriesTs = if (hasAlignedInputTs) cleanTs.minOrNull() ?: 0L else 0L
        val maxSeriesTs = if (hasAlignedInputTs) cleanTs.maxOrNull() ?: 0L else 0L
        val hasGlobalSpan = globalEndMs != null && globalStartMs != null && globalEndMs > globalStartMs
        val useTimeAxis = hasAlignedInputTs && (maxSeriesTs > minSeriesTs || hasGlobalSpan)

        if (!useTimeAxis) {
            val takeCount = if (window.fallbackMaxSamples == Int.MAX_VALUE) {
                cleanVals.size
            } else {
                minOf(cleanVals.size, window.fallbackMaxSamples)
            }
            val startIdx = cleanVals.size - takeCount
            val rawArr = FloatArray(takeCount) { cleanVals[startIdx + it] }
            val tsArr = if (hasAlignedInputTs) {
                LongArray(takeCount) { cleanTs[startIdx + it] }
            } else {
                LongArray(0)
            }
            val xArr = FloatArray(takeCount) { i ->
                if (takeCount <= 1) 1f else i / (takeCount - 1).toFloat()
            }
            return PreparedTrace(
                rawValues = rawArr,
                timestampsMs = tsArr,
                xFractions = xArr,
                hasTimeAxis = false,
                windowSpanMs = 0L
            )
        }

        val durationMs = window.durationMs
        val endMs = globalEndMs ?: maxSeriesTs
        val availableStartMs = globalStartMs ?: minSeriesTs
        val availableSpanMs = (endMs - availableStartMs).coerceAtLeast(1L)
        val startMs: Long
        val spanMs: Long
        val rawArr: FloatArray
        val tsArr: LongArray

        if (durationMs != null) {
            spanMs = minOf(durationMs, availableSpanMs).coerceAtLeast(1L)
            startMs = endMs - spanMs
            val firstKeptIdx = cleanTs.indexOfFirst { it >= startMs }
            if (firstKeptIdx >= 0) {
                val hasLeftAnchor = firstKeptIdx > 0 &&
                    cleanTs[firstKeptIdx] > startMs &&
                    cleanTs[firstKeptIdx] > cleanTs[firstKeptIdx - 1]
                val keptCount = cleanVals.size - firstKeptIdx
                val outSize = keptCount + (if (hasLeftAnchor) 1 else 0)
                if (outSize >= 2 || cleanVals.size < 2) {
                    rawArr = FloatArray(outSize)
                    tsArr = LongArray(outSize)
                    var outIdx = 0
                    if (hasLeftAnchor) {
                        val tPrev = cleanTs[firstKeptIdx - 1]
                        val tCurr = cleanTs[firstKeptIdx]
                        val frac = ((startMs - tPrev).toFloat() / (tCurr - tPrev).toFloat()).coerceIn(0f, 1f)
                        val vPrev = cleanVals[firstKeptIdx - 1]
                        val vCurr = cleanVals[firstKeptIdx]
                        rawArr[outIdx] = vPrev + (vCurr - vPrev) * frac
                        tsArr[outIdx] = startMs
                        outIdx++
                    }
                    for (i in firstKeptIdx until cleanVals.size) {
                        rawArr[outIdx] = cleanVals[i]
                        tsArr[outIdx] = cleanTs[i]
                        outIdx++
                    }
                } else {
                    rawArr = floatArrayOf(cleanVals[cleanVals.size - 2], cleanVals[cleanVals.size - 1])
                    tsArr = longArrayOf(cleanTs[cleanTs.size - 2], cleanTs[cleanTs.size - 1])
                }
            } else if (cleanVals.size >= 2) {
                rawArr = floatArrayOf(cleanVals[cleanVals.size - 2], cleanVals[cleanVals.size - 1])
                tsArr = longArrayOf(cleanTs[cleanTs.size - 2], cleanTs[cleanTs.size - 1])
            } else {
                rawArr = FloatArray(cleanVals.size) { cleanVals[it] }
                tsArr = LongArray(cleanTs.size) { cleanTs[it] }
            }
        } else {
            startMs = availableStartMs
            spanMs = availableSpanMs
            rawArr = FloatArray(cleanVals.size) { cleanVals[it] }
            tsArr = LongArray(cleanTs.size) { cleanTs[it] }
        }

        val xArr = FloatArray(rawArr.size) { i ->
            ((tsArr[i] - startMs).toFloat() / spanMs.toFloat()).coerceIn(0f, 1f)
        }

        if (xArr.size >= 2 && abs(xArr.last() - xArr.first()) < 1e-4f) {
            for (i in xArr.indices) {
                xArr[i] = i / (xArr.size - 1).toFloat()
            }
        }

        return PreparedTrace(
            rawValues = rawArr,
            timestampsMs = tsArr,
            xFractions = xArr,
            hasTimeAxis = true,
            windowSpanMs = spanMs
        )
    }

    /**
     * Downsamples dense telemetry curves to screen resolution for visual rendering only,
     * preserving true spikes in SHARP mode and convex-averaging interior buckets in SMOOTH mode.
     */
    fun downsampleForDisplay(
        xFractions: FloatArray,
        values: FloatArray,
        interpMode: ChartInterpolationMode,
        maxPoints: Int = 110
    ): DisplayCurve {
        val n = values.size
        if (xFractions.size != n || n <= maxPoints || maxPoints < 4) {
            return DisplayCurve(xFractions = xFractions, values = values)
        }
        val outX = ArrayList<Float>(maxPoints)
        val outY = ArrayList<Float>(maxPoints)
        outX.add(xFractions[0])
        outY.add(values[0])

        if (interpMode == ChartInterpolationMode.SMOOTH) {
            val bucketCount = (maxPoints - 2).coerceAtLeast(2)
            val sumX = FloatArray(bucketCount)
            val sumY = FloatArray(bucketCount)
            val counts = IntArray(bucketCount)
            for (i in 1 until n - 1) {
                val b = (xFractions[i].coerceIn(0f, 1f) * bucketCount).toInt().coerceIn(0, bucketCount - 1)
                sumX[b] += xFractions[i]
                sumY[b] += values[i]
                counts[b]++
            }
            for (b in 0 until bucketCount) {
                val cnt = counts[b]
                if (cnt > 0) {
                    outX.add(sumX[b] / cnt)
                    outY.add(sumY[b] / cnt)
                }
            }
        } else {
            val bucketCount = ((maxPoints - 2) / 2).coerceAtLeast(2)
            val minIdx = IntArray(bucketCount) { -1 }
            val maxIdx = IntArray(bucketCount) { -1 }
            for (i in 1 until n - 1) {
                val b = (xFractions[i].coerceIn(0f, 1f) * bucketCount).toInt().coerceIn(0, bucketCount - 1)
                val v = values[i]
                if (minIdx[b] < 0 || v < values[minIdx[b]]) minIdx[b] = i
                if (maxIdx[b] < 0 || v > values[maxIdx[b]]) maxIdx[b] = i
            }
            for (b in 0 until bucketCount) {
                val iMin = minIdx[b]
                val iMax = maxIdx[b]
                if (iMin < 0 || iMax < 0) continue
                if (iMin == iMax) {
                    outX.add(xFractions[iMin])
                    outY.add(values[iMin])
                } else {
                    val first = minOf(iMin, iMax)
                    val second = maxOf(iMin, iMax)
                    outX.add(xFractions[first])
                    outY.add(values[first])
                    outX.add(xFractions[second])
                    outY.add(values[second])
                }
            }
        }

        outX.add(xFractions[n - 1])
        outY.add(values[n - 1])
        return DisplayCurve(xFractions = outX.toFloatArray(), values = outY.toFloatArray())
    }

    /**
     * Zero-phase, strictly convex visual filter for oscilloscope Smooth mode and sparklines.
     * Guaranteed to produce no phase lag and remain strictly within `[min(values), max(values)]`.
     */
    fun smoothVisualValues(
        values: FloatArray,
        timestampsMs: LongArray = LongArray(0),
        sigmaMs: Float = 450f
    ): FloatArray {
        if (values.size < 3) return values.copyOf()
        val n = values.size
        val hasUsableTs = timestampsMs.size == n && timestampsMs.last() > timestampsMs.first() && sigmaMs > 0f

        if (hasUsableTs) {
            val cutoffMs = (sigmaMs * 2.8f).toLong()
            val invTwoSigmaSq = 1.0 / (2.0 * sigmaMs.toDouble() * sigmaMs.toDouble())
            val out = FloatArray(n)
            for (i in 0 until n) {
                val tCenter = timestampsMs[i]
                var weightedSum = 0.0
                var weightTotal = 0.0

                var j = i
                while (j >= 0 && (tCenter - timestampsMs[j]) <= cutoffMs) {
                    val v = values[j]
                    if (v.isFinite()) {
                        val dt = (tCenter - timestampsMs[j]).toDouble()
                        val w = exp(-(dt * dt) * invTwoSigmaSq)
                        weightedSum += w * v
                        weightTotal += w
                    }
                    j--
                }

                j = i + 1
                while (j < n && (timestampsMs[j] - tCenter) <= cutoffMs) {
                    val v = values[j]
                    if (v.isFinite()) {
                        val dt = (timestampsMs[j] - tCenter).toDouble()
                        val w = exp(-(dt * dt) * invTwoSigmaSq)
                        weightedSum += w * v
                        weightTotal += w
                    }
                    j++
                }

                out[i] = if (weightTotal > 0.0) (weightedSum / weightTotal).toFloat() else values[i]
            }
            return out
        }

        // Zero-phase forward-backward EMA fallback for untimed sparkline buffers.
        val alpha = 0.32f
        val oneMinusAlpha = 1f - alpha
        val fwd = FloatArray(n)
        fwd[0] = values[0]
        for (i in 1 until n) {
            val cur = if (values[i].isFinite()) values[i] else fwd[i - 1]
            fwd[i] = alpha * cur + oneMinusAlpha * fwd[i - 1]
        }
        val bwd = FloatArray(n)
        bwd[n - 1] = fwd[n - 1]
        for (i in n - 2 downTo 0) {
            bwd[i] = alpha * fwd[i] + oneMinusAlpha * bwd[i + 1]
        }
        return bwd
    }

    /**
     * Fritsch-Carlson monotone piecewise cubic Hermite interpolation.
     * Guarantees each cubic segment remains strictly bounded by `[min(y_k, y_{k+1}), max(y_k, y_{k+1})]`.
     */
    fun computeMonotoneCubicSegments(xs: FloatArray, ys: FloatArray): List<CubicSegment> {
        if (xs.size != ys.size || xs.size < 2) return emptyList()
        val n = xs.size
        val d = FloatArray(n - 1)
        for (k in 0 until n - 1) {
            val rawDx = xs[k + 1] - xs[k]
            d[k] = if (rawDx < 1e-4f) 0f else (ys[k + 1] - ys[k]) / rawDx
        }

        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (k in 1 until n - 1) {
            m[k] = if (d[k - 1] * d[k] <= 0f) 0f else (d[k - 1] + d[k]) * 0.5f
        }

        for (k in 0 until n - 1) {
            val slope = d[k]
            if (abs(slope) < 1e-6f) {
                m[k] = 0f
                m[k + 1] = 0f
            } else {
                val alpha = m[k] / slope
                val beta = m[k + 1] / slope
                val sq = alpha * alpha + beta * beta
                if (sq > 9f) {
                    val tau = 3f / sqrt(sq)
                    m[k] = tau * alpha * slope
                    m[k + 1] = tau * beta * slope
                }
            }
        }

        val segments = ArrayList<CubicSegment>(n - 1)
        for (k in 0 until n - 1) {
            val x0 = xs[k]
            val y0 = ys[k]
            val x1 = xs[k + 1]
            val y1 = ys[k + 1]
            val thirdDx = (x1 - x0).coerceAtLeast(0f) / 3f
            segments += CubicSegment(
                x0 = x0,
                y0 = y0,
                cx1 = x0 + thirdDx,
                cy1 = y0 + m[k] * thirdDx,
                cx2 = x1 - thirdDx,
                cy2 = y1 - m[k + 1] * thirdDx,
                x1 = x1,
                y1 = y1
            )
        }
        return segments
    }

    fun inspectSampleIndex(fraction: Float, sampleCount: Int): Int {
        if (sampleCount <= 0) return -1
        if (sampleCount == 1) return 0
        return (fraction.coerceIn(0f, 1f) * (sampleCount - 1))
            .roundToInt()
            .coerceIn(0, sampleCount - 1)
    }

    fun inspectNearestPointIndex(fraction: Float, xFractions: FloatArray): Int {
        if (xFractions.isEmpty()) return -1
        if (xFractions.size == 1) return 0
        val target = fraction.coerceIn(0f, 1f)
        var bestIdx = 0
        var bestDist = abs(xFractions[0] - target)
        for (i in 1 until xFractions.size) {
            val dist = abs(xFractions[i] - target)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun formatAxisValue(value: Float, decimals: Int): String {
        if (!value.isFinite()) return "0"
        val clean = if (abs(value) < 1e-4f) 0f else value
        val safeDecimals = if (abs(clean) >= 1000f && decimals <= 0) 0 else decimals.coerceIn(0, 2)
        val formatted = String.format(Locale.US, "%.${safeDecimals}f", clean)
        return if (formatted == "-0" || formatted == "-0.0" || formatted == "-0.00") {
            formatted.removePrefix("-")
        } else {
            formatted
        }
    }
}

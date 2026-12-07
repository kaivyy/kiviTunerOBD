package com.kaivylabs.kivitunerobd.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import java.util.Locale
import kotlin.math.roundToInt

data class ChartSeries(
    val label: String,
    val unit: String,
    val currentText: String,
    val values: List<Float>,
    val color: Color,
    val rangeText: String? = null,
    val decimals: Int = 1,
    val timestampsMs: List<Long> = emptyList(),
    val minSpan: Float = 0f,
    val floorMin: Float? = null
)

@Composable
fun CompactArcGauge(
    title: String,
    shortName: String,
    valueText: String,
    unit: String,
    fraction: Float,
    isAvailable: Boolean,
    modifier: Modifier = Modifier,
    minMaxText: String? = null
) {
    val colors = KiviTheme.colors
    Column(
        modifier = modifier
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = shortName,
            style = KiviTypography.caption,
            color = colors.textSecondary,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.15f)
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 9.dp.toPx()
                val diameter = size.minDimension - stroke
                val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                val arcSize = Size(diameter, diameter)
                drawArc(
                    color = colors.trackInactive,
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (isAvailable && fraction > 0f) {
                    drawArc(
                        color = colors.accent,
                        startAngle = 150f,
                        sweepAngle = 240f * fraction.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val arcFontSize = when {
                    valueText.length >= 5 -> 17.sp
                    valueText.length == 4 -> 19.sp
                    else -> 22.sp
                }
                Text(
                    text = valueText,
                    style = KiviTypography.telemetryValue.copy(fontSize = arcFontSize),
                    color = if (isAvailable) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = unit,
                    style = KiviTypography.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Text(
            text = title,
            style = KiviTypography.caption,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!minMaxText.isNullOrBlank()) {
            Text(
                text = minMaxText,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CompactBarGauge(
    title: String,
    shortName: String,
    valueText: String,
    unit: String,
    fraction: Float,
    isAvailable: Boolean,
    modifier: Modifier = Modifier,
    minMaxText: String? = null
) {
    val colors = KiviTheme.colors
    Column(
        modifier = modifier
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = shortName,
                style = KiviTypography.caption,
                color = colors.accentHighlight,
                maxLines = 1
            )
            Text(
                text = "$valueText $unit".trimEnd(),
                style = KiviTypography.cardTitle,
                color = if (isAvailable) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(KiviShapes.Pill)
                .background(colors.trackInactive)
        ) {
            if (isAvailable && fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(KiviShapes.Pill)
                        .background(colors.accent)
                )
            }
        }
        Text(
            text = title,
            style = KiviTypography.caption,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!minMaxText.isNullOrBlank()) {
            Text(
                text = minMaxText,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun InlineSparkline(
    samples: List<Float>,
    modifier: Modifier = Modifier,
    minSpan: Float = 0f,
    floorMin: Float? = null
) {
    val colors = KiviTheme.colors
    val clean = remember(samples) { samples.filter { it.isFinite() } }
    Canvas(
        modifier = modifier
            .height(24.dp)
            .clip(KiviShapes.Small)
    ) {
        if (clean.size < 2) {
            val y = size.height / 2f
            drawLine(
                color = colors.trackInactive,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        } else {
            val scale = TelemetryChartMath.computeAxisScale(
                values = clean,
                minSpan = minSpan,
                floorMin = floorMin
            )
            val smoothed = TelemetryChartMath.smoothVisualValues(clean.toFloatArray())
            val padX = 2.dp.toPx()
            val padY = 2.5.dp.toPx()
            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
            val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
            val xs = FloatArray(smoothed.size)
            val ys = FloatArray(smoothed.size)
            val stepX = usableW / (smoothed.size - 1).toFloat()

            smoothed.forEachIndexed { idx, value ->
                xs[idx] = padX + idx * stepX
                ys[idx] = (padY + usableH - ((value - scale.min) / scale.span) * usableH)
                    .coerceIn(padY, size.height - padY)
            }

            val tracePath = if (smoothed.size >= 3) {
                buildMonotoneSmoothPath(xs, ys)
            } else {
                buildLinearPath(xs, ys)
            }
            val fillPath = buildUnderFillPath(xs, ys, tracePath, size.height)
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        colors.accentHighlight.copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = size.height
                )
            )
            drawPath(
                path = tracePath,
                color = colors.accentHighlight,
                style = Stroke(
                    width = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
            drawCircle(
                color = colors.accentHighlight,
                radius = 2.2.dp.toPx(),
                center = Offset(xs.last(), ys.last())
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiParameterLineChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    var layoutMode by rememberSaveable { mutableStateOf(ChartLayoutMode.SPLIT) }
    var interpMode by rememberSaveable { mutableStateOf(ChartInterpolationMode.SMOOTH) }
    var timeWindow by rememberSaveable { mutableStateOf(ChartTimeWindow.SEC_30) }
    var scrubFraction by remember { mutableStateOf<Float?>(null) }

    val (globalStartMs, globalEndMs) = remember(series) {
        var maxTs = Long.MIN_VALUE
        val seriesFirsts = ArrayList<Long>(series.size)
        for (item in series) {
            if (item.timestampsMs.size != item.values.size || item.timestampsMs.isEmpty()) continue
            var firstFiniteTs: Long? = null
            var finiteCount = 0
            for (i in item.values.indices) {
                if (!item.values[i].isFinite()) continue
                val ts = item.timestampsMs[i]
                if (firstFiniteTs == null || ts < firstFiniteTs) firstFiniteTs = ts
                if (ts > maxTs) maxTs = ts
                finiteCount++
            }
            if (firstFiniteTs != null && finiteCount >= 2) {
                seriesFirsts.add(firstFiniteTs)
            }
        }
        if (seriesFirsts.isNotEmpty() && maxTs != Long.MIN_VALUE) {
            val minFirst = seriesFirsts.min()
            val maxFirst = seriesFirsts.max()
            val sharedStart = if ((maxTs - maxFirst) >= 3_000L) maxFirst else minFirst
            sharedStart to maxTs
        } else {
            null to null
        }
    }

    val preparedBySeries = remember(series, timeWindow, globalStartMs, globalEndMs) {
        series.map { item ->
            TelemetryChartMath.prepareTrace(
                values = item.values,
                timestampsMs = item.timestampsMs,
                window = timeWindow,
                globalEndMs = globalEndMs,
                globalStartMs = globalStartMs
            )
        }
    }

    val hasAnyTimeAxis = remember(preparedBySeries) {
        preparedBySeries.any { it.hasTimeAxis && it.windowSpanMs > 0L }
    }
    val maxSamples = remember(preparedBySeries) {
        preparedBySeries.maxOfOrNull { it.rawValues.size } ?: 0
    }
    val hasEnoughPoints = remember(preparedBySeries) {
        preparedBySeries.any { it.rawValues.size >= 2 }
    }

    LaunchedEffect(hasEnoughPoints) {
        if (!hasEnoughPoints) {
            scrubFraction = null
        }
    }

    val gridDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val crosshairDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f) }

    val effectiveLayout = if (series.size <= 1) ChartLayoutMode.OVERLAY else layoutMode
    val windowLabel = if (language == AppLanguage.INDONESIAN) timeWindow.labelId else timeWindow.labelEn
    val unitSecSuffix = if (language == AppLanguage.INDONESIAN) "d" else "s"
    val primaryTrace = remember(preparedBySeries) {
        preparedBySeries.maxByOrNull { it.rawValues.size }
    }
    val actualSec = remember(primaryTrace, hasAnyTimeAxis) {
        if (hasAnyTimeAxis && primaryTrace != null && primaryTrace.windowSpanMs > 0L) {
            (primaryTrace.windowSpanMs / 1000.0).roundToInt().coerceAtLeast(1)
        } else {
            null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = kiviText("Telemetry Oscilloscope", "Grafik Telemetri"),
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val activeSampleIdx = scrubFraction?.let { frac ->
                    primaryTrace?.let { TelemetryChartMath.inspectNearestPointIndex(frac, it.xFractions) }
                }
                val metaText = if (activeSampleIdx != null && activeSampleIdx >= 0 && primaryTrace != null) {
                    val relTimeSuffix = if (primaryTrace.hasTimeAxis && globalEndMs != null && activeSampleIdx in primaryTrace.timestampsMs.indices) {
                        val deltaSec = ((globalEndMs - primaryTrace.timestampsMs[activeSampleIdx]).coerceAtLeast(0L)) / 1000.0
                        String.format(Locale.US, " (-%.1f%s)", deltaSec, unitSecSuffix)
                    } else {
                        ""
                    }
                    kiviText(
                        "Inspecting #${activeSampleIdx + 1} / ${primaryTrace.rawValues.size}$relTimeSuffix",
                        "Inspeksi #${activeSampleIdx + 1} / ${primaryTrace.rawValues.size}$relTimeSuffix"
                    )
                } else if (maxSamples >= 2) {
                    val targetSec = timeWindow.durationMs?.let { (it / 1000L).toInt() }
                    if (actualSec != null && targetSec != null) {
                        if (actualSec < targetSec - 1) {
                            kiviText(
                                "$windowLabel (${actualSec}s live) | $maxSamples samples",
                                "$windowLabel (${actualSec}d aktif) | $maxSamples sampel"
                            )
                        } else {
                            kiviText(
                                "$windowLabel window | $maxSamples samples",
                                "Jendela $windowLabel | $maxSamples sampel"
                            )
                        }
                    } else if (actualSec != null) {
                        kiviText(
                            "$windowLabel (${actualSec}s) | $maxSamples samples",
                            "$windowLabel (${actualSec}d) | $maxSamples sampel"
                        )
                    } else {
                        kiviText(
                            "$windowLabel | $maxSamples samples window",
                            "$windowLabel | Jendela $maxSamples sampel"
                        )
                    }
                } else {
                    kiviText("Waiting for stream...", "Menunggu aliran data...")
                }
                Text(
                    text = metaText,
                    style = KiviTypography.caption.copy(fontFeatureSettings = "tnum"),
                    color = if (activeSampleIdx != null && activeSampleIdx >= 0) colors.accentHighlight else colors.textSecondary
                )
            }

            if (scrubFraction != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.activeCapsule)
                        .border(1.dp, colors.accentHighlight.copy(alpha = 0.6f), CircleShape)
                        .clickable(role = Role.Button) { scrubFraction = null }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = kiviText("Reset Live", "Kembali Live"),
                        style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.navActiveText,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (series.size >= 2) {
                ChartToggleGroup(
                    options = listOf(
                        ChartLayoutMode.SPLIT to kiviText("Split Lanes", "Pisah Lajur"),
                        ChartLayoutMode.OVERLAY to kiviText("Overlay", "Gabung")
                    ),
                    selected = layoutMode,
                    onSelect = { layoutMode = it }
                )
            }
            ChartToggleGroup(
                options = listOf(
                    ChartInterpolationMode.SHARP to kiviText("Sharp", "Lancip"),
                    ChartInterpolationMode.SMOOTH to kiviText("Smooth", "Halus")
                ),
                selected = interpMode,
                onSelect = { interpMode = it }
            )
            ChartToggleGroup(
                options = ChartTimeWindow.entries.map { win ->
                    win to if (language == AppLanguage.INDONESIAN) win.labelId else win.labelEn
                },
                selected = timeWindow,
                onSelect = {
                    if (timeWindow != it) {
                        timeWindow = it
                        scrubFraction = null
                    }
                }
            )
        }

        if (!hasEnoughPoints) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(KiviShapes.Small)
                    .background(colors.background)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = kiviText(
                        "Collecting samples from ECU... Oscilloscope trace renders automatically once 2+ samples arrive.",
                        "Mengumpulkan sampel dari ECU... Grafik osiloskop tampil otomatis setelah 2+ sampel diterima."
                    ),
                    style = KiviTypography.body,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center
                )
            }
        } else if (effectiveLayout == ChartLayoutMode.SPLIT) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                series.forEachIndexed { idx, item ->
                    val trace = preparedBySeries[idx]
                    SplitChannelLane(
                        seriesItem = item,
                        trace = trace,
                        timeWindow = timeWindow,
                        interpMode = interpMode,
                        scrubFraction = scrubFraction,
                        onScrubFraction = { scrubFraction = it },
                        onToggleClear = { f -> scrubFraction = if (scrubFraction != null) null else f },
                        gridDashEffect = gridDashEffect,
                        crosshairDashEffect = crosshairDashEffect
                    )
                }
            }
        } else {
            OverlayOscilloscopePlot(
                series = series,
                traces = preparedBySeries,
                timeWindow = timeWindow,
                interpMode = interpMode,
                scrubFraction = scrubFraction,
                onScrubFraction = { scrubFraction = it },
                onToggleClear = { f -> scrubFraction = if (scrubFraction != null) null else f },
                gridDashEffect = gridDashEffect,
                crosshairDashEffect = crosshairDashEffect
            )
        }

        if (hasEnoughPoints) {
            val leftAxisLabel = if (actualSec != null) {
                "-${actualSec}$unitSecSuffix"
            } else {
                kiviText("Oldest", "Awal")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = leftAxisLabel,
                    style = KiviTypography.caption.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = colors.textSecondary
                )
                Text(
                    text = if (scrubFraction != null) {
                        kiviText("Tap plot to clear cursor", "Ketuk grafik untuk reset kursor")
                    } else {
                        kiviText("Drag plot to inspect", "Geser grafik untuk inspeksi")
                    },
                    style = KiviTypography.caption.copy(fontSize = 10.sp),
                    color = colors.textSecondary
                )
                Text(
                    text = kiviText("Live", "Terbaru"),
                    style = KiviTypography.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.accentHighlight
                )
            }
        }
    }
}

private fun smoothingSigmaForWindow(window: ChartTimeWindow, spanMs: Long): Float = when (window) {
    ChartTimeWindow.SEC_15 -> 320f
    ChartTimeWindow.SEC_30 -> 500f
    ChartTimeWindow.SEC_60 -> 800f
    ChartTimeWindow.ALL -> (spanMs * 0.016f).coerceIn(250f, 1200f)
}

@Composable
private fun SplitChannelLane(
    seriesItem: ChartSeries,
    trace: PreparedTrace,
    timeWindow: ChartTimeWindow,
    interpMode: ChartInterpolationMode,
    scrubFraction: Float?,
    onScrubFraction: (Float) -> Unit,
    onToggleClear: (Float) -> Unit,
    gridDashEffect: PathEffect,
    crosshairDashEffect: PathEffect
) {
    val colors = KiviTheme.colors
    val scale = remember(trace, seriesItem.minSpan, seriesItem.floorMin) {
        TelemetryChartMath.computeAxisScale(
            values = trace.rawValues,
            minSpan = seriesItem.minSpan,
            floorMin = seriesItem.floorMin
        )
    }
    val plotValues = remember(trace, interpMode, timeWindow) {
        if (interpMode == ChartInterpolationMode.SMOOTH && trace.rawValues.size >= 3) {
            TelemetryChartMath.smoothVisualValues(
                values = trace.rawValues,
                timestampsMs = trace.timestampsMs,
                sigmaMs = smoothingSigmaForWindow(timeWindow, trace.windowSpanMs)
            )
        } else {
            trace.rawValues
        }
    }
    val displayCurve = remember(trace, plotValues, interpMode) {
        TelemetryChartMath.downsampleForDisplay(
            xFractions = trace.xFractions,
            values = plotValues,
            interpMode = interpMode,
            maxPoints = 110
        )
    }
    val inspectedIdx = scrubFraction?.let {
        TelemetryChartMath.inspectNearestPointIndex(it, trace.xFractions)
    }
    val displayNumber = if (inspectedIdx != null && inspectedIdx in trace.rawValues.indices) {
        TelemetryChartMath.formatAxisValue(trace.rawValues[inspectedIdx], seriesItem.decimals)
    } else {
        seriesItem.currentText
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Small)
            .background(colors.surfaceSecondary.copy(alpha = 0.55f))
            .border(1.dp, colors.border, KiviShapes.Small)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(seriesItem.color)
                )
                Text(
                    text = seriesItem.label,
                    style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = buildString {
                    append(displayNumber)
                    if (seriesItem.unit.isNotBlank()) {
                        append(' ').append(seriesItem.unit)
                    }
                    if (seriesItem.rangeText != null) {
                        append(" (").append(seriesItem.rangeText).append(')')
                    }
                },
                style = KiviTypography.caption.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = if (inspectedIdx != null) seriesItem.color else colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            YAxisLabelsColumn(
                topLabel = TelemetryChartMath.formatAxisValue(scale.max, seriesItem.decimals),
                midLabel = TelemetryChartMath.formatAxisValue(scale.mid, seriesItem.decimals),
                bottomLabel = TelemetryChartMath.formatAxisValue(scale.min, seriesItem.decimals)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(KiviShapes.Small)
                    .background(colors.background)
                    .border(1.dp, colors.border, KiviShapes.Small)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .scrubbablePlot(
                            enabled = trace.rawValues.size >= 2,
                            onScrubFraction = onScrubFraction,
                            onToggleClear = onToggleClear
                        )
                ) {
                    drawOscilloscopeGrid(
                        gridColor = colors.border.copy(alpha = 0.65f),
                        dashEffect = gridDashEffect
                    )
                    if (displayCurve.values.size >= 2) {
                        drawSingleSeriesTrace(
                            plotValues = displayCurve.values,
                            xFractions = displayCurve.xFractions,
                            scale = scale,
                            traceColor = seriesItem.color,
                            drawUnderFill = true,
                            interpMode = interpMode,
                            strokeWidthPx = 1.75.dp.toPx(),
                            scrubFraction = scrubFraction,
                            crosshairColor = colors.textPrimary,
                            crosshairDash = crosshairDashEffect
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverlayOscilloscopePlot(
    series: List<ChartSeries>,
    traces: List<PreparedTrace>,
    timeWindow: ChartTimeWindow,
    interpMode: ChartInterpolationMode,
    scrubFraction: Float?,
    onScrubFraction: (Float) -> Unit,
    onToggleClear: (Float) -> Unit,
    gridDashEffect: PathEffect,
    crosshairDashEffect: PathEffect
) {
    val colors = KiviTheme.colors
    val scales = remember(series, traces) {
        series.indices.map { idx ->
            val item = series[idx]
            TelemetryChartMath.computeAxisScale(
                values = traces[idx].rawValues,
                minSpan = item.minSpan,
                floorMin = item.floorMin
            )
        }
    }
    val plottedBySeries = remember(traces, interpMode, timeWindow) {
        traces.map { trace ->
            if (interpMode == ChartInterpolationMode.SMOOTH && trace.rawValues.size >= 3) {
                TelemetryChartMath.smoothVisualValues(
                    values = trace.rawValues,
                    timestampsMs = trace.timestampsMs,
                    sigmaMs = smoothingSigmaForWindow(timeWindow, trace.windowSpanMs)
                )
            } else {
                trace.rawValues
            }
        }
    }
    val displayCurves = remember(traces, plottedBySeries, interpMode) {
        traces.indices.map { idx ->
            TelemetryChartMath.downsampleForDisplay(
                xFractions = traces[idx].xFractions,
                values = plottedBySeries[idx],
                interpMode = interpMode,
                maxPoints = 110
            )
        }
    }
    val singleSeriesScale = scales.singleOrNull()

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        series.forEachIndexed { idx, item ->
            val trace = traces[idx]
            val inspectedIdx = scrubFraction?.let {
                TelemetryChartMath.inspectNearestPointIndex(it, trace.xFractions)
            }
            val valText = if (inspectedIdx != null && inspectedIdx in trace.rawValues.indices) {
                TelemetryChartMath.formatAxisValue(trace.rawValues[inspectedIdx], item.decimals)
            } else {
                item.currentText
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(item.color)
                )
                val summary = if (item.rangeText != null) {
                    "${item.label}: $valText ${item.unit} (${item.rangeText})".trim()
                } else {
                    "${item.label}: $valText ${item.unit}".trim()
                }
                Text(
                    text = summary,
                    style = KiviTypography.caption.copy(fontFeatureSettings = "tnum"),
                    color = if (inspectedIdx != null && inspectedIdx >= 0) item.color else colors.textPrimary
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(216.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val decimals = series.firstOrNull()?.decimals ?: 1
        YAxisLabelsColumn(
            topLabel = singleSeriesScale?.let { TelemetryChartMath.formatAxisValue(it.max, decimals) } ?: "100%",
            midLabel = singleSeriesScale?.let { TelemetryChartMath.formatAxisValue(it.mid, decimals) } ?: "50%",
            bottomLabel = singleSeriesScale?.let { TelemetryChartMath.formatAxisValue(it.min, decimals) } ?: "0%"
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(KiviShapes.Small)
                .background(colors.background)
                .border(1.dp, colors.border, KiviShapes.Small)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .scrubbablePlot(
                        enabled = true,
                        onScrubFraction = onScrubFraction,
                        onToggleClear = onToggleClear
                    )
            ) {
                drawOscilloscopeGrid(
                    gridColor = colors.border.copy(alpha = 0.65f),
                    dashEffect = gridDashEffect
                )
                val drawAreaFill = series.size <= 2
                series.indices.forEach { idx ->
                    val curve = displayCurves[idx]
                    if (curve.values.size < 2) return@forEach
                    drawSingleSeriesTrace(
                        plotValues = curve.values,
                        xFractions = curve.xFractions,
                        scale = scales[idx],
                        traceColor = series[idx].color,
                        drawUnderFill = drawAreaFill,
                        interpMode = interpMode,
                        strokeWidthPx = 1.85.dp.toPx(),
                        scrubFraction = null,
                        crosshairColor = colors.textPrimary,
                        crosshairDash = crosshairDashEffect
                    )
                }

                if (scrubFraction != null) {
                    val padX = 5.dp.toPx()
                    val padY = 6.dp.toPx()
                    val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                    val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                    val cursorX = padX + scrubFraction.coerceIn(0f, 1f) * usableW
                    drawLine(
                        color = colors.textPrimary.copy(alpha = 0.65f),
                        start = Offset(cursorX, 0f),
                        end = Offset(cursorX, size.height),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = crosshairDashEffect
                    )
                    series.indices.forEach { sIdx ->
                        val curve = displayCurves[sIdx]
                        if (curve.values.size < 2) return@forEach
                        val ptIdx = TelemetryChartMath.inspectNearestPointIndex(scrubFraction, curve.xFractions)
                        if (ptIdx in curve.values.indices) {
                            val scale = scales[sIdx]
                            val dotX = padX + curve.xFractions[ptIdx] * usableW
                            val dotY = (padY + usableH - ((curve.values[ptIdx] - scale.min) / scale.span) * usableH)
                                .coerceIn(padY, size.height - padY)
                            drawCircle(
                                color = colors.background,
                                radius = 4.2.dp.toPx(),
                                center = Offset(dotX, dotY)
                            )
                            drawCircle(
                                color = series[sIdx].color,
                                radius = 2.8.dp.toPx(),
                                center = Offset(dotX, dotY)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YAxisLabelsColumn(
    topLabel: String,
    midLabel: String,
    bottomLabel: String
) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .width(44.dp)
            .fillMaxHeight()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End
    ) {
        AxisTickLabel(text = topLabel, color = colors.textSecondary)
        AxisTickLabel(text = midLabel, color = colors.textSecondary)
        AxisTickLabel(text = bottomLabel, color = colors.textSecondary)
    }
}

@Composable
private fun AxisTickLabel(
    text: String,
    color: Color
) {
    Text(
        text = text,
        style = KiviTypography.caption.copy(
            fontSize = 9.5.sp,
            lineHeight = 11.sp,
            fontFeatureSettings = "tnum"
        ),
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        textAlign = TextAlign.End
    )
}

@Composable
private fun <T> ChartToggleGroup(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.border, CircleShape)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                modifier = Modifier
                    .height(26.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.activeCapsule else Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) colors.accentHighlight.copy(alpha = 0.5f) else Color.Transparent,
                        shape = CircleShape
                    )
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = KiviTypography.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = if (active) colors.navActiveText else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun Modifier.scrubbablePlot(
    enabled: Boolean,
    onScrubFraction: (Float) -> Unit,
    onToggleClear: (Float) -> Unit
): Modifier {
    if (!enabled) return this
    val currentOnScrub by rememberUpdatedState(onScrubFraction)
    val currentOnToggle by rememberUpdatedState(onToggleClear)
    return this
        .pointerInput(enabled) {
            detectTapGestures { offset ->
                val padX = 5.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val fraction = ((offset.x - padX) / usableW).coerceIn(0f, 1f)
                currentOnToggle(fraction)
            }
        }
        .pointerInput(enabled) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                val padX = 5.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val fraction = ((change.position.x - padX) / usableW).coerceIn(0f, 1f)
                currentOnScrub(fraction)
            }
        }
}

private fun DrawScope.drawOscilloscopeGrid(
    gridColor: Color,
    dashEffect: PathEffect
) {
    val rows = 4
    for (i in 1 until rows) {
        val y = size.height * (i / rows.toFloat())
        drawLine(
            color = gridColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 0.75.dp.toPx(),
            pathEffect = dashEffect
        )
    }
    val cols = 4
    for (i in 1 until cols) {
        val x = size.width * (i / cols.toFloat())
        drawLine(
            color = gridColor,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = 0.75.dp.toPx(),
            pathEffect = dashEffect
        )
    }
}

private fun DrawScope.drawSingleSeriesTrace(
    plotValues: FloatArray,
    xFractions: FloatArray,
    scale: ChartAxisScale,
    traceColor: Color,
    drawUnderFill: Boolean,
    interpMode: ChartInterpolationMode,
    strokeWidthPx: Float,
    scrubFraction: Float?,
    crosshairColor: Color,
    crosshairDash: PathEffect
) {
    if (plotValues.size < 2 || xFractions.size != plotValues.size) return
    val padX = 5.dp.toPx()
    val padY = 6.dp.toPx()
    val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
    val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
    val xs = FloatArray(plotValues.size)
    val ys = FloatArray(plotValues.size)

    for (idx in plotValues.indices) {
        xs[idx] = padX + xFractions[idx].coerceIn(0f, 1f) * usableW
        ys[idx] = (padY + usableH - ((plotValues[idx] - scale.min) / scale.span) * usableH)
            .coerceIn(padY, size.height - padY)
    }

    val tracePath = if (interpMode == ChartInterpolationMode.SMOOTH && plotValues.size >= 3) {
        buildMonotoneSmoothPath(xs, ys)
    } else {
        buildLinearPath(xs, ys)
    }

    if (drawUnderFill) {
        val fillPath = buildUnderFillPath(xs, ys, tracePath, size.height)
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    traceColor.copy(alpha = 0.18f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = size.height
            )
        )
    }

    drawPath(
        path = tracePath,
        color = traceColor,
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )

    drawCircle(
        color = traceColor,
        radius = 2.6.dp.toPx(),
        center = Offset(xs.last(), ys.last())
    )

    if (scrubFraction != null) {
        val idx = TelemetryChartMath.inspectNearestPointIndex(scrubFraction, xFractions)
        if (idx in plotValues.indices) {
            val dotX = xs[idx]
            val dotY = ys[idx]
            drawLine(
                color = crosshairColor.copy(alpha = 0.6f),
                start = Offset(dotX, 0f),
                end = Offset(dotX, size.height),
                strokeWidth = 1.dp.toPx(),
                pathEffect = crosshairDash
            )
            drawCircle(
                color = crosshairColor,
                radius = 4.2.dp.toPx(),
                center = Offset(dotX, dotY)
            )
            drawCircle(
                color = traceColor,
                radius = 2.7.dp.toPx(),
                center = Offset(dotX, dotY)
            )
        }
    }
}

internal fun buildLinearPath(xs: FloatArray, ys: FloatArray): Path = Path().apply {
    moveTo(xs[0], ys[0])
    for (i in 1 until xs.size) {
        lineTo(xs[i], ys[i])
    }
}

internal fun buildMonotoneSmoothPath(xs: FloatArray, ys: FloatArray): Path = Path().apply {
    moveTo(xs[0], ys[0])
    val segments = TelemetryChartMath.computeMonotoneCubicSegments(xs, ys)
    for (seg in segments) {
        cubicTo(seg.cx1, seg.cy1, seg.cx2, seg.cy2, seg.x1, seg.y1)
    }
}

private fun buildUnderFillPath(
    xs: FloatArray,
    ys: FloatArray,
    tracePath: Path,
    bottomY: Float
): Path = Path().apply {
    addPath(tracePath)
    lineTo(xs.last(), bottomY)
    lineTo(xs.first(), bottomY)
    lineTo(xs.first(), ys.first())
    close()
}

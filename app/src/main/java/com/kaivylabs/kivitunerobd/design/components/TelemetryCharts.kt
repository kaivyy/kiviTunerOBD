package com.kaivylabs.kivitunerobd.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography

data class ChartSeries(
    val label: String,
    val unit: String,
    val currentText: String,
    val values: List<Float>,
    val color: Color,
    val rangeText: String? = null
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
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    Canvas(modifier = modifier.height(22.dp)) {
        if (samples.size < 2) {
            val y = size.height / 2f
            drawLine(
                color = colors.trackInactive,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
        } else {
            val min = samples.min()
            val max = samples.max()
            val span = max - min
            val stepX = size.width / (samples.size - 1).toFloat()
            val path = Path()
            samples.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = if (span <= 0.0001f) {
                    size.height / 2f
                } else {
                    size.height - ((v - min) / span) * size.height
                }
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = colors.accentHighlight,
                style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round)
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = kiviText("Normalized Multi-Parameter Trend", "Grafik Tren Multi-Parameter"),
            style = KiviTypography.sectionTitle,
            color = colors.textPrimary
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            series.forEach { item ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(item.color)
                    )
                    val summary = if (item.rangeText != null) {
                        "${item.label}: ${item.currentText} ${item.unit} (${item.rangeText})"
                    } else {
                        "${item.label}: ${item.currentText} ${item.unit}"
                    }
                    Text(
                        text = summary,
                        style = KiviTypography.caption,
                        color = colors.textPrimary
                    )
                }
            }
        }

        val hasEnoughPoints = series.any { it.values.size >= 2 }
        if (!hasEnoughPoints) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = kiviText(
                    "Collecting samples from ECU... Graph renders automatically once 2 or more samples arrive.",
                    "Mengumpulkan sampel dari ECU... Grafik tampil otomatis setelah 2 sampel atau lebih diterima."
                ),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .padding(vertical = 4.dp)
            ) {
                val gridLines = 4
                for (i in 0..gridLines) {
                    val y = size.height * (i / gridLines.toFloat())
                    drawLine(
                        color = colors.border,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                series.forEach { item ->
                    val pts = item.values
                    if (pts.size < 2) return@forEach
                    val min = pts.min()
                    val max = pts.max()
                    val span = max - min
                    val stepX = size.width / (pts.size - 1).toFloat()
                    val path = Path()
                    pts.forEachIndexed { idx, value ->
                        val x = idx * stepX
                        val y = if (span <= 0.0001f) {
                            size.height / 2f
                        } else {
                            size.height - ((value - min) / span) * (size.height - 8.dp.toPx()) - 4.dp.toPx()
                        }
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = item.color,
                        style = Stroke(width = 2.25.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }
    }
}

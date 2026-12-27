package com.kaivylabs.kivitunerobd.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography

@Composable
fun SensorMetricCard(
    label: String,
    abbreviation: String,
    value: TelemetryValue,
    fallbackUnit: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    decimals: Int = 0,
    minRange: Double = 0.0,
    maxRange: Double = 100.0,
    centered: Boolean = false
) {
    val colors = KiviTheme.colors
    val numeric = when (value) {
        is TelemetryValue.Available -> value.numeric
        is TelemetryValue.Stale -> value.lastNumeric
        TelemetryValue.Unsupported, is TelemetryValue.Unavailable -> null
    }
    val progress = if (numeric != null && maxRange > minRange) {
        ((numeric - minRange) / (maxRange - minRange)).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val iconSize = if (centered) 19.dp else 16.dp
    val headerLabel: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = colors.accentHighlight,
                    modifier = Modifier.size(iconSize)
                )
            }
            Text(
                text = abbreviation,
                style = KiviTypography.cardTitle.copy(fontSize = 13.sp),
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    Column(
        modifier = modifier
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: ${value.displayNumber(decimals)} ${value.displayUnit(fallbackUnit)}"
            }
            .padding(14.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        if (centered) {
            Box(modifier = Modifier.fillMaxWidth()) {
                headerLabel(Modifier.align(Alignment.Center))
                if (value is TelemetryValue.Stale) {
                    Text(
                        text = "STALE",
                        style = KiviTypography.caption,
                        color = colors.warning,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                headerLabel(Modifier.weight(1f))
                if (value is TelemetryValue.Stale) {
                    Text(
                        text = "STALE",
                        style = KiviTypography.caption,
                        color = colors.warning
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = if (centered) {
                Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(4.dp)
            }
        ) {
            Text(
                text = value.displayNumber(decimals),
                style = KiviTypography.telemetryValue,
                color = if (numeric != null) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value.displayUnit(fallbackUnit),
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(KiviShapes.Pill)
                .background(colors.trackInactive)
        ) {
            if (progress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(4.dp)
                        .clip(KiviShapes.Pill)
                        .background(colors.accent)
                )
            }
        }
    }
}

@Composable
fun CompactBottomMetricCard(
    abbreviation: String,
    value: TelemetryValue,
    fallbackUnit: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    decimals: Int = 0,
    samples: List<Float> = emptyList(),
    minSpan: Float = 0f,
    floorMin: Float? = null,
    centered: Boolean = false
) {
    val colors = KiviTheme.colors
    val iconSize = if (centered) 16.dp else 14.dp
    Column(
        modifier = modifier
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (centered) {
                Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(5.dp)
            }
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = colors.accentHighlight,
                    modifier = Modifier.size(iconSize)
                )
            }
            Text(
                text = abbreviation,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = if (centered) {
                Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(3.dp)
            }
        ) {
            Text(
                text = value.displayNumber(decimals),
                style = KiviTypography.telemetryCompact,
                color = if (value is TelemetryValue.Available) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value.displayUnit(fallbackUnit),
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
        ) {
            val clean = samples.filter { it.isFinite() }
            if (clean.size < 2) {
                val y = size.height / 2f
                drawLine(
                    color = colors.trackInactive,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            } else {
                val scale = TelemetryChartMath.computeAxisScale(
                    values = clean,
                    minSpan = minSpan,
                    floorMin = floorMin
                )
                val smoothed = TelemetryChartMath.smoothVisualValues(clean.toFloatArray())
                val padY = 1.5.dp.toPx()
                val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                val xs = FloatArray(smoothed.size)
                val ys = FloatArray(smoothed.size)
                val stepX = size.width / (smoothed.size - 1).toFloat()
                smoothed.forEachIndexed { index, sample ->
                    xs[index] = index * stepX
                    ys[index] = (padY + usableH - ((sample - scale.min) / scale.span) * usableH)
                        .coerceIn(padY, size.height - padY)
                }
                val path = if (smoothed.size >= 3) {
                    buildMonotoneSmoothPath(xs, ys)
                } else {
                    buildLinearPath(xs, ys)
                }
                drawPath(
                    path = path,
                    color = colors.accentHighlight,
                    style = Stroke(
                        width = 1.65.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
fun ActionSummaryCard(
    title: String,
    primaryValue: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusColor: androidx.compose.ui.graphics.Color? = null
) {
    val colors = KiviTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(KiviShapes.Small)
                .background(colors.surfaceSecondary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = statusColor ?: colors.accentHighlight,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = primaryValue,
                style = KiviTypography.cardTitle,
                color = statusColor ?: colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = description,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = KiviIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun HonestStatusBanner(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false
) {
    val colors = KiviTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, if (isError) colors.danger.copy(alpha = 0.55f) else colors.border, KiviShapes.Medium)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = KiviIcons.AlertCircle,
                contentDescription = null,
                tint = if (isError) colors.danger else colors.warning,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary
            )
        }
        Text(
            text = message,
            style = KiviTypography.body,
            color = colors.textSecondary
        )
        KiviPrimaryButton(
            text = actionLabel,
            onClick = onAction
        )
    }
}

@Composable
fun ConnectionStatusBanner(
    connectionState: ConnectionState,
    disconnectedTitle: String,
    disconnectedMessage: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    activeProfileLabel: String? = null
) {
    val isError = connectionState is ConnectionState.Error
    val title = when (connectionState) {
        is ConnectionState.Error -> kiviText("Adapter connection lost", "Koneksi adaptor terputus")
        is ConnectionState.Connecting -> kiviText("Connecting to adapter...", "Menghubungkan ke adaptor...")
        is ConnectionState.AdapterConnected -> kiviText("Initializing adapter...", "Menginisialisasi adaptor...")
        is ConnectionState.AdapterInitialized -> kiviText("Probing vehicle ECU...", "Mendeteksi ECU kendaraan...")
        else -> disconnectedTitle
    }
    val message = when (connectionState) {
        is ConnectionState.Error -> {
            val profileSuffix = activeProfileLabel?.let { label ->
                kiviText("\nActive profile: $label", "\nProfil aktif: $label")
            }.orEmpty()
            "${connectionState.message}$profileSuffix"
        }
        is ConnectionState.Connecting -> kiviText(
            "Establishing link to ${connectionState.transportLabel}. Sensor readings will resume automatically.",
            "Menyambungkan ulang ke ${connectionState.transportLabel}. Pembacaan sensor akan dilanjutkan otomatis."
        )
        is ConnectionState.AdapterConnected -> kiviText(
            "Configuring ${connectionState.adapterName} for OBD communication.",
            "Mengonfigurasi ${connectionState.adapterName} untuk komunikasi OBD."
        )
        is ConnectionState.AdapterInitialized -> kiviText(
            "Adapter is ready. Detecting vehicle protocol and supported sensors.",
            "Adaptor siap. Mendeteksi protokol kendaraan dan sensor yang didukung."
        )
        else -> disconnectedMessage
    }
    val resolvedActionLabel = when (connectionState) {
        is ConnectionState.Connecting,
        is ConnectionState.AdapterConnected,
        is ConnectionState.AdapterInitialized -> kiviText("View Connection", "Lihat Koneksi")
        else -> actionLabel
    }
    HonestStatusBanner(
        title = title,
        message = message,
        actionLabel = resolvedActionLabel,
        onAction = onAction,
        modifier = modifier,
        isError = isError
    )
}

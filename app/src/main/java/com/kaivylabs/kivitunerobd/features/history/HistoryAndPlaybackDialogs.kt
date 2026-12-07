package com.kaivylabs.kivitunerobd.features.history

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
import com.kaivylabs.kivitunerobd.data.storage.DatabaseMaintenanceResult
import com.kaivylabs.kivitunerobd.data.storage.DiagnosticSessionSummary
import com.kaivylabs.kivitunerobd.data.storage.PlaybackFrame
import com.kaivylabs.kivitunerobd.data.storage.RecordedDtcEntry
import com.kaivylabs.kivitunerobd.data.storage.StorageStats
import com.kaivylabs.kivitunerobd.design.components.ChartSeries
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.components.MultiParameterLineChart
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedName
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanHistoryScreen(
    savedSessions: List<DiagnosticSessionSummary>,
    unitPreferences: UnitPreferences,
    onLoadSessionDtcs: suspend (String) -> List<RecordedDtcEntry>,
    onExportSessionCsv: suspend (String, UnitPreferences, OutputStream) -> Int,
    onOpenPlayback: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current

    var expandedSessionId by remember { mutableStateOf<String?>(null) }
    var dtcsBySessionId by remember { mutableStateOf<Map<String, List<RecordedDtcEntry>>>(emptyMap()) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var lastStatusNotice by remember { mutableStateOf("") }
    statusNotice?.let { lastStatusNotice = it }
    var pendingCsvSessionId by remember { mutableStateOf<String?>(null) }

    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val sessionId = pendingCsvSessionId
        pendingCsvSessionId = null
        if (uri != null && sessionId != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            onExportSessionCsv(sessionId, unitPreferences, stream)
                        } ?: error("Unable to open destination file.")
                    }
                }.onSuccess { rows ->
                    statusNotice = localizedText(
                        language,
                        "Exported $rows aligned CSV rows.",
                        "Berhasil mengekspor $rows baris CSV."
                    )
                }.onFailure { err ->
                    statusNotice = localizedText(
                        language,
                        "CSV export failed: ${err.message}",
                        "Ekspor CSV gagal: ${err.message}"
                    )
                }
            }
        }
    }

    LaunchedEffect(savedSessions) {
        val validIds = savedSessions.map { it.id }.toSet()
        dtcsBySessionId = dtcsBySessionId.filterKeys { it in validIds }
    }

    LaunchedEffect(expandedSessionId) {
        val targetId = expandedSessionId ?: return@LaunchedEffect
        if (targetId !in dtcsBySessionId) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { onLoadSessionDtcs(targetId) }.getOrDefault(emptyList())
            }
            dtcsBySessionId = dtcsBySessionId + (targetId to loaded)
        }
    }

    KiviSubpageScaffold(
        title = kiviText("Scan History", "Riwayat Scan"),
        subtitle = kiviText(
            "${savedSessions.size} saved SQLite session(s)",
            "${savedSessions.size} sesi SQLite tersimpan"
        ),
        onBack = onBack,
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            AnimatedVisibility(
                visible = statusNotice != null,
                enter = expandVertically(
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Top
                ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                exit = shrinkVertically(
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top
                ) + fadeOut(animationSpec = tween(durationMillis = 120))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(KiviShapes.Small)
                        .background(colors.surface)
                        .border(1.dp, colors.accent, KiviShapes.Small)
                        .padding(12.dp)
                ) {
                    Text(lastStatusNotice, style = KiviTypography.caption, color = colors.textPrimary)
                }
            }

            if (savedSessions.isEmpty()) {
                Text(
                    text = kiviText(
                        "No diagnostic scans or live telemetry sessions have been recorded yet.",
                        "Belum ada scan diagnostik atau sesi rekaman telemetri."
                    ),
                    style = KiviTypography.body,
                    color = colors.textSecondary
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    savedSessions.forEach { session ->
                        key(session.id) {
                            val isExpanded = expandedSessionId == session.id
                            val sessionDtcs = dtcsBySessionId[session.id].orEmpty()
                            val borderColor by animateColorAsState(
                                targetValue = if (isExpanded) colors.accent else colors.border,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                label = "historyCardBorder"
                            )
                            val chevronRotation by animateFloatAsState(
                                targetValue = if (isExpanded) 90f else 0f,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                label = "historyCardChevron"
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(KiviShapes.Small)
                                    .background(colors.surface)
                                    .border(
                                        width = 1.dp,
                                        color = borderColor,
                                        shape = KiviShapes.Small
                                    )
                                    .clickable(role = Role.Button) {
                                        expandedSessionId = if (isExpanded) null else session.id
                                    }
                                    .padding(14.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = formatSessionTime(session.startedAtMs),
                                            style = KiviTypography.cardTitle,
                                            color = colors.textPrimary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (session.isSimulated) {
                                                Text(
                                                    text = kiviText("SIMULATED", "SIMULASI"),
                                                    style = KiviTypography.caption,
                                                    color = colors.warning
                                                )
                                            }
                                            Icon(
                                                imageVector = KiviIcons.ChevronRight,
                                                contentDescription = if (isExpanded) {
                                                    kiviText("Collapse session details", "Tutup detail sesi")
                                                } else {
                                                    kiviText("Expand session details", "Buka detail sesi")
                                                },
                                                tint = if (isExpanded) colors.accentHighlight else colors.textSecondary,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .graphicsLayer { rotationZ = chevronRotation }
                                            )
                                        }
                                    }
                                    Text(
                                        text = listOfNotNull(
                                            session.adapterName,
                                            session.protocolName
                                        ).joinToString(" | "),
                                        style = KiviTypography.caption,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        session.dtcSummary?.let {
                                            HistoryChip(
                                                text = it,
                                                color = if (session.milOn == true) colors.danger else colors.textPrimary
                                            )
                                        }
                                        session.readinessSummary?.let {
                                            HistoryChip(
                                                text = kiviText("Readiness $it", "Kesiapan $it"),
                                                color = colors.success
                                            )
                                        }
                                        if (session.sampleCount > 0) {
                                            HistoryChip(
                                                text = kiviText(
                                                    "${session.sampleCount} samples",
                                                    "${session.sampleCount} sampel"
                                                ),
                                                color = colors.accentHighlight
                                            )
                                        }
                                    }
                                }

                                AnimatedVisibility(
                                    visible = isExpanded,
                                    enter = expandVertically(
                                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                                        expandFrom = Alignment.Top
                                    ) + fadeIn(animationSpec = tween(durationMillis = 180, delayMillis = 40)),
                                    exit = shrinkVertically(
                                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                        shrinkTowards = Alignment.Top
                                    ) + fadeOut(animationSpec = tween(durationMillis = 120))
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(colors.border.copy(alpha = 0.7f))
                                        )

                                        if (sessionDtcs.isNotEmpty()) {
                                            Text(
                                                text = kiviText("Recorded DTCs:", "DTC Tercatat:"),
                                                style = KiviTypography.caption,
                                                color = colors.textSecondary
                                            )
                                            sessionDtcs.take(8).forEach { dtc ->
                                                Text(
                                                    text = "- ${dtc.code} (${dtc.status.name}, ECU ${dtc.ecuAddress}): ${dtc.description ?: dtc.subsystem}",
                                                    style = KiviTypography.caption,
                                                    color = colors.textPrimary
                                                )
                                            }
                                        }

                                        if (session.sampleCount > 0) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                KiviPrimaryButton(
                                                    text = kiviText("Playback", "Putar Ulang"),
                                                    onClick = { onOpenPlayback(session.id) },
                                                    modifier = Modifier.weight(1f)
                                                )
                                                KiviSecondaryButton(
                                                    text = kiviText("Export CSV", "Ekspor CSV"),
                                                    onClick = {
                                                        pendingCsvSessionId = session.id
                                                        csvLauncher.launch("kiviTunerOBD_${fileTimestamp(session.startedAtMs)}.csv")
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }

                                        if (!session.reportText.isNullOrBlank()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                KiviSecondaryButton(
                                                    text = kiviText("Share Report", "Bagikan Laporan"),
                                                    onClick = {
                                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "text/plain"
                                                            putExtra(
                                                                Intent.EXTRA_SUBJECT,
                                                                localizedText(
                                                                    language,
                                                                    "kiviTunerOBD Session Report",
                                                                    "Laporan Sesi kiviTunerOBD"
                                                                )
                                                            )
                                                            putExtra(Intent.EXTRA_TEXT, session.reportText)
                                                        }
                                                        runCatching {
                                                            context.startActivity(
                                                                Intent.createChooser(
                                                                    intent,
                                                                    localizedText(
                                                                        language,
                                                                        "Share Report",
                                                                        "Bagikan Laporan"
                                                                    )
                                                                )
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                                KiviDangerButton(
                                                    text = kiviText("Delete", "Hapus"),
                                                    onClick = {
                                                        expandedSessionId = null
                                                        onDeleteSession(session.id)
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        } else {
                                            KiviDangerButton(
                                                text = kiviText("Delete Session", "Hapus Sesi"),
                                                onClick = {
                                                    expandedSessionId = null
                                                    onDeleteSession(session.id)
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SessionPlaybackScreen(
    sessionId: String,
    session: DiagnosticSessionSummary?,
    unitPreferences: UnitPreferences,
    onLoadPlaybackFrames: suspend (String) -> List<PlaybackFrame>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    var frames by remember(sessionId) { mutableStateOf<List<PlaybackFrame>>(emptyList()) }
    var isLoading by remember(sessionId) { mutableStateOf(true) }
    var frameIndex by remember(sessionId) { mutableIntStateOf(0) }
    var isPlaying by remember(sessionId) { mutableStateOf(false) }
    var speedMultiplier by remember { mutableIntStateOf(1) }

    LaunchedEffect(sessionId) {
        isLoading = true
        frames = runCatching { onLoadPlaybackFrames(sessionId) }.getOrDefault(emptyList())
        frameIndex = 0
        isPlaying = false
        isLoading = false
    }

    val availablePids = remember(frames) {
        val set = linkedSetOf<Int>()
        frames.forEach { f -> set += f.valuesByPid.keys }
        set.sorted()
    }
    val chartPids = remember(availablePids) {
        val preferred = listOf(0x0C, 0x0D, 0x05, 0x0B).filter { it in availablePids }
        (preferred + availablePids.filterNot { it in preferred }).take(4)
    }

    LaunchedEffect(isPlaying, speedMultiplier, frames) {
        while (isPlaying && frames.isNotEmpty() && frameIndex < frames.lastIndex) {
            val deltaMs = (frames[frameIndex + 1].elapsedMs - frames[frameIndex].elapsedMs)
                .coerceIn(50L, 1_500L)
            delay((deltaMs / speedMultiplier.coerceAtLeast(1)).coerceAtLeast(25L))
            if (frameIndex < frames.lastIndex) {
                frameIndex += 1
            }
        }
        if (frames.isEmpty() || frameIndex >= frames.lastIndex) {
            isPlaying = false
        }
    }

    val currentFrame = frames.getOrNull(frameIndex)
    val chartColors = listOf(
        colors.accentHighlight,
        colors.success,
        Color(0xFF38BDF8),
        colors.warning
    )

    val registryRevision = PidCatalog.registryRevision()
    val series = remember(frameIndex, frames, chartPids, unitPreferences, registryRevision) {
        val windowStart = (frameIndex - 1_199).coerceAtLeast(0)
        val slice = if (frames.isEmpty()) emptyList() else frames.subList(windowStart, frameIndex + 1)
        chartPids.mapIndexed { idx, pid ->
            val def = PidCatalog.find(pid)
            val fallbackUnit = def?.let {
                it.customUnitLabel ?: UnitConverter.convert(0.0, it.unitKind, unitPreferences).second
            } ?: ""
            val seriesValues = ArrayList<Float>(slice.size)
            val seriesTimestamps = ArrayList<Long>(slice.size)
            for (frame in slice) {
                val raw = frame.valuesByPid[pid] ?: continue
                val converted = if (def != null) UnitConverter.convert(raw, def.unitKind, unitPreferences).first else raw
                seriesValues.add(converted.toFloat())
                seriesTimestamps.add(frame.elapsedMs)
            }
            val (minSpan, floorMin) = def?.let {
                UnitConverter.chartScaleHints(it.unitKind, unitPreferences, it.minValue)
            } ?: (0f to null)
            val latestRaw = currentFrame?.valuesByPid?.get(pid)
            val currentText = if (latestRaw != null) {
                if (def != null) {
                    val conv = UnitConverter.convert(latestRaw, def.unitKind, unitPreferences).first
                    String.format(Locale.US, "%.${def.decimals}f", conv)
                } else {
                    String.format(Locale.US, "%.1f", latestRaw)
                }
            } else {
                "--"
            }
            ChartSeries(
                label = def?.shortName ?: pid.toString(16),
                unit = fallbackUnit,
                currentText = currentText,
                values = seriesValues,
                color = chartColors[idx % chartColors.size],
                decimals = def?.decimals ?: 1,
                timestampsMs = seriesTimestamps,
                minSpan = minSpan,
                floorMin = floorMin
            )
        }
    }

    KiviSubpageScaffold(
        title = kiviText("Session Playback", "Pemutaran Sesi"),
        subtitle = session?.let { formatSessionTime(it.startedAtMs) } ?: kiviText("Recorded Drive", "Rekaman Perjalanan"),
        onBack = onBack,
        modifier = modifier
    ) {
        if (isLoading) {
            Text(
                kiviText("Loading recorded frames...", "Memuat frame rekaman..."),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
        } else if (frames.isEmpty()) {
            Text(
                kiviText("No playback samples were saved for this session.", "Tidak ada sampel rekaman pada sesi ini."),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (currentFrame != null) {
                        String.format(
                            Locale.US,
                            kiviText("Elapsed: %.1fs", "Durasi: %.1f dtk"),
                            currentFrame.elapsedMs / 1000.0
                        )
                    } else {
                        kiviText("No frames", "Tidak ada frame")
                    },
                    style = KiviTypography.cardTitle,
                    color = colors.accentHighlight
                )
                if (session?.isSimulated == true) {
                    Text(kiviText("SIMULATED", "SIMULASI"), style = KiviTypography.caption, color = colors.warning)
                }
            }

            MultiParameterLineChart(series = series)

            if (frames.size > 1) {
                Slider(
                    value = frameIndex.toFloat(),
                    onValueChange = { next ->
                        isPlaying = false
                        frameIndex = next.toInt().coerceIn(0, frames.lastIndex)
                    },
                    valueRange = 0f..frames.lastIndex.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.border
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KiviPrimaryButton(
                    text = if (isPlaying) kiviText("Pause", "Jeda") else kiviText("Play", "Putar"),
                    onClick = {
                        if (frameIndex >= frames.lastIndex) {
                            frameIndex = 0
                        }
                        isPlaying = !isPlaying
                    },
                    enabled = frames.size > 1,
                    modifier = Modifier.weight(1.4f)
                )
                listOf(1, 2, 4).forEach { speed ->
                    if (speedMultiplier == speed) {
                        KiviPrimaryButton(
                            text = "${speed}x",
                            onClick = { speedMultiplier = speed },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        KiviSecondaryButton(
                            text = "${speed}x",
                            onClick = { speedMultiplier = speed },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            currentFrame?.valuesByPid?.entries?.forEach { (pid, raw) ->
                val def = PidCatalog.find(pid)
                val (conv, rawUnit) = if (def != null) {
                    UnitConverter.convert(raw, def.unitKind, unitPreferences)
                } else {
                    raw to ""
                }
                val unit = def?.customUnitLabel ?: rawUnit
                val formatted = String.format(Locale.US, "%.${def?.decimals ?: 1}f", conv)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Small)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Small)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = def?.name ?: "PID 0x${pid.toString(16).uppercase()}",
                        style = KiviTypography.body,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$formatted $unit".trimEnd(),
                        style = KiviTypography.cardTitle,
                        color = colors.accentHighlight,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
fun StorageManagementScreen(
    stats: StorageStats,
    retentionPolicy: DataRetentionPolicy,
    latestSampledSession: DiagnosticSessionSummary?,
    unitPreferences: UnitPreferences,
    onSelectRetentionPolicy: suspend (DataRetentionPolicy) -> Int,
    onPruneNow: suspend (DataRetentionPolicy) -> Int,
    onCompactDatabase: suspend () -> DatabaseMaintenanceResult = { DatabaseMaintenanceResult(0L, 0L, 0L, 0) },
    onExportSessionCsv: suspend (String, UnitPreferences, OutputStream) -> Int,
    onClearAllHistory: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    var confirmClear by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var pendingCsvSessionId by remember { mutableStateOf<String?>(null) }

    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val sessionId = pendingCsvSessionId
        pendingCsvSessionId = null
        if (uri != null && sessionId != null) {
            scope.launch {
                isBusy = true
                try {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.use { stream ->
                                onExportSessionCsv(sessionId, unitPreferences, stream)
                            } ?: error("Unable to open destination file.")
                        }
                    }.onSuccess { rows ->
                        statusText = localizedText(
                            language,
                            "Exported $rows aligned CSV rows.",
                            "Berhasil mengekspor $rows baris CSV."
                        )
                    }.onFailure { err ->
                        statusText = localizedText(
                            language,
                            "CSV export failed: ${err.message}",
                            "Ekspor CSV gagal: ${err.message}"
                        )
                    }
                } finally {
                    isBusy = false
                }
            }
        }
    }

    KiviSubpageScaffold(
        title = kiviText("Storage & CSV Export", "Penyimpanan & Ekspor CSV"),
        subtitle = kiviText("Local SQLite WAL storage and data retention", "Penyimpanan SQLite WAL lokal dan retensi data"),
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                kiviText(
                    "SQLite Footprint: ${formatBytes(stats.databaseSizeBytes)} (WAL: ${formatBytes(stats.walSizeBytes)})",
                    "Ukuran SQLite: ${formatBytes(stats.databaseSizeBytes)} (WAL: ${formatBytes(stats.walSizeBytes)})"
                ),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                kiviText(
                    "Anti-Bloat Active: Incremental Vacuum + 4 MB WAL Cap + 500ms Sample Dedup",
                    "Anti-Bloat Aktif: Incremental Vacuum + Batas WAL 4 MB + Dedup Sampel 500ms"
                ),
                style = KiviTypography.caption,
                color = colors.success
            )
            Text(
                kiviText("Saved Vehicles: ${stats.vehicleCount} | Custom Profiles: ${stats.customProfileCount}", "Kendaraan Tersimpan: ${stats.vehicleCount} | Profil Kustom: ${stats.customProfileCount}"),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            Text(
                kiviText("Diagnostic Sessions: ${stats.sessionCount}", "Sesi Diagnostik: ${stats.sessionCount}"),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            Text(
                kiviText("DTC History Rows: ${stats.dtcCount}", "Baris Riwayat DTC: ${stats.dtcCount}"),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            Text(
                kiviText("Telemetry Samples: ${stats.sampleCount}", "Sampel Telemetri: ${stats.sampleCount}"),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }

        KiviPrimaryButton(
            text = kiviText("Compact & Optimize SQLite Now", "Padatkan & Optimalkan SQLite"),
            onClick = {
                scope.launch {
                    isBusy = true
                    try {
                        val res = onCompactDatabase()
                        statusText = localizedText(
                            language,
                            "Optimized SQLite: ${formatBytes(res.beforeBytes)} -> ${formatBytes(res.afterBytes)} (Reclaimed ${formatBytes(res.reclaimedBytes)}).",
                            "SQLite dioptimalkan: ${formatBytes(res.beforeBytes)} -> ${formatBytes(res.afterBytes)} (Dihemat ${formatBytes(res.reclaimedBytes)})."
                        )
                    } finally {
                        isBusy = false
                    }
                }
            },
            enabled = !isBusy,
            loading = isBusy,
            modifier = Modifier.fillMaxWidth()
        )

        statusText?.let { msg ->
            Text(msg, style = KiviTypography.caption, color = colors.accentHighlight)
        }

        Text(
            kiviText("Retention Policy", "Kebijakan Retensi Data"),
            style = KiviTypography.cardTitle,
            color = colors.textPrimary
        )
        DataRetentionPolicy.entries.forEach { policy ->
            val active = policy == retentionPolicy
            val policyLabel = policy.localizedName(language)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(KiviShapes.Small)
                    .background(if (active) colors.activeCapsule else colors.surface)
                    .border(1.dp, if (active) colors.accent else colors.border, KiviShapes.Small)
                    .clickable(enabled = !isBusy, role = Role.RadioButton) {
                        scope.launch {
                            isBusy = true
                            try {
                                val removed = onSelectRetentionPolicy(policy)
                                statusText = if (removed > 0) {
                                    localizedText(
                                        language,
                                        "Retention set to $policyLabel; pruned $removed older session(s).",
                                        "Retensi diatur ke $policyLabel; membersihkan $removed sesi lama."
                                    )
                                } else {
                                    localizedText(
                                        language,
                                        "Retention set to $policyLabel.",
                                        "Retensi diatur ke $policyLabel."
                                    )
                                }
                            } finally {
                                isBusy = false
                            }
                        }
                    }
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = policyLabel,
                    style = KiviTypography.body,
                    color = if (active) colors.navActiveText else colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (active) {
                    Text(
                        kiviText("Active", "Aktif"),
                        style = KiviTypography.caption,
                        color = colors.accentHighlight
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (latestSampledSession != null) {
                KiviPrimaryButton(
                    text = kiviText("Export CSV", "Ekspor CSV"),
                    onClick = {
                        pendingCsvSessionId = latestSampledSession.id
                        csvLauncher.launch("kiviTunerOBD_${fileTimestamp(latestSampledSession.startedAtMs)}.csv")
                    },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
            }
            KiviSecondaryButton(
                text = kiviText("Prune Now", "Bersihkan Sekarang"),
                onClick = {
                    scope.launch {
                        isBusy = true
                        try {
                            val removed = onPruneNow(retentionPolicy)
                            val policyLabel = retentionPolicy.localizedName(language)
                            statusText = localizedText(
                                language,
                                "Removed $removed session(s) under $policyLabel.",
                                "Menghapus $removed sesi berdasarkan kebijakan $policyLabel."
                            )
                        } finally {
                            isBusy = false
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            )
        }

        if (!confirmClear) {
            KiviSecondaryButton(
                text = kiviText("Clear History", "Hapus Semua Riwayat"),
                onClick = { confirmClear = true },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KiviSecondaryButton(
                    text = kiviText("Cancel", "Batal"),
                    onClick = { confirmClear = false },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
                KiviDangerButton(
                    text = kiviText("Confirm Clear", "Konfirmasi Hapus"),
                    onClick = {
                        confirmClear = false
                        onClearAllHistory()
                        statusText = localizedText(
                            language,
                            "Diagnostic and telemetry history cleared.",
                            "Seluruh riwayat diagnostik dan telemetri telah dihapus."
                        )
                    },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun HistoryChip(
    text: String,
    color: Color
) {
    val colors = KiviTheme.colors
    Box(
        modifier = Modifier
            .clip(KiviShapes.Pill)
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.border, KiviShapes.Pill)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = KiviTypography.caption,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatSessionTime(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMs))

private fun fileTimestamp(epochMs: Long): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(epochMs))

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.2f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes B"
}

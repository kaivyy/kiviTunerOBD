package com.kaivylabs.kivitunerobd.features.live_data

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.data.storage.DiagnosticSessionSummary
import com.kaivylabs.kivitunerobd.data.storage.RecordingState
import com.kaivylabs.kivitunerobd.design.components.ChartSeries
import com.kaivylabs.kivitunerobd.design.components.CompactArcGauge
import com.kaivylabs.kivitunerobd.design.components.CompactBarGauge
import com.kaivylabs.kivitunerobd.design.components.ConnectionStatusBanner
import com.kaivylabs.kivitunerobd.design.components.HonestStatusBanner
import com.kaivylabs.kivitunerobd.design.components.InlineSparkline
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.MultiParameterLineChart
import com.kaivylabs.kivitunerobd.design.components.stableNavigationBarsPadding
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedName
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.obd.ConvertedPidStats
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetrySnapshot
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidDefinition
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.navigation.WindowWidthTier
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LiveDataViewMode(val label: String) {
    LIST("List"),
    GRAPH("Graph"),
    GAUGE("Gauge"),
    RECORD("Record")
}

private enum class GaugeVisualStyle(val label: String) {
    ARC("Arc"),
    BAR("Bar")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveDataScreen(
    connectionState: ConnectionState,
    liveSnapshot: LiveTelemetrySnapshot,
    selectedLivePids: Set<Int>,
    recordingState: RecordingState,
    savedSessions: List<DiagnosticSessionSummary>,
    isSimulated: Boolean,
    unitPreferences: UnitPreferences,
    widthTier: WindowWidthTier,
    onTogglePidSelection: (Int) -> Unit,
    onClearPidSelections: () -> Unit,
    onResetSessionStats: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onOpenPlayback: (String) -> Unit,
    onExportSessionCsv: suspend (String, UnitPreferences, OutputStream) -> Int,
    onOpenAdapterSettings: () -> Unit,
    modifier: Modifier = Modifier,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    selectedView: LiveDataViewMode = LiveDataViewMode.LIST,
    onSelectView: (LiveDataViewMode) -> Unit = {},
    useBarGauge: Boolean = false,
    onSelectGaugeStyle: (Boolean) -> Unit = {}
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current

    val gaugeStyle = if (useBarGauge) GaugeVisualStyle.BAR else GaugeVisualStyle.ARC
    var searchQuery by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<PidCategory?>(null) }
    var showCategoryFilters by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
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
                    exportNotice = localizedText(
                        language,
                        "Exported $rows aligned CSV rows.",
                        "Berhasil mengekspor $rows baris CSV."
                    )
                }.onFailure { err ->
                    exportNotice = localizedText(
                        language,
                        "CSV export failed: ${err.message}",
                        "Ekspor CSV gagal: ${err.message}"
                    )
                }
            }
        }
    }

    val supportedDefs = remember(liveSnapshot.activeSupportedPids, PidCatalog.registryRevision()) {
        liveSnapshot.activeSupportedPids
            .sorted()
            .mapNotNull { PidCatalog.find(it) }
    }

    val filteredDefs = remember(supportedDefs, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase()
        supportedDefs.filter { def ->
            val categoryMatch = selectedCategory == null || def.category == selectedCategory
            val queryMatch = q.isEmpty() ||
                def.name.lowercase().contains(q) ||
                def.shortName.lowercase().contains(q) ||
                def.hexCode.lowercase().contains(q)
            categoryMatch && queryMatch
        }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connectionState.isSessionActive, recordingState.isRecording) {
        nowMs = System.currentTimeMillis()
        while (connectionState.isSessionActive || recordingState.isRecording) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (widthTier == WindowWidthTier.EXPANDED) 24.dp else 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (connectionState.isSessionActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val hzText = String.format(Locale.US, "%.1f Hz", liveSnapshot.samplesPerSecond)
                Text(
                    text = if (isSimulated) {
                        kiviText(
                            "$hzText | ${supportedDefs.size} PIDs (SIMULATED)",
                            "$hzText | ${supportedDefs.size} PID (SIMULASI)"
                        )
                    } else {
                        kiviText(
                            "$hzText | ${supportedDefs.size} PIDs",
                            "$hzText | ${supportedDefs.size} PID"
                        )
                    },
                    style = KiviTypography.caption,
                    color = if (isSimulated) colors.warning else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Four-mode view selector (sliding full-rounded pill, slimmer than bottom navbar)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.border, CircleShape)
                .padding(3.dp)
        ) {
            val modes = LiveDataViewMode.entries
            val selectedIndex = modes.indexOf(selectedView).coerceAtLeast(0)
            val gap = 2.dp
            val totalGap = gap * (modes.size - 1)
            val tabWidth = ((maxWidth - totalGap) / modes.size).coerceAtLeast(0.dp)
            val targetOffsetX = (tabWidth + gap) * selectedIndex
            val animatedOffsetX by animateDpAsState(
                targetValue = targetOffsetX,
                animationSpec = spring<Dp>(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "liveModeCapsuleOffset"
            )

            Box(
                modifier = Modifier
                    .offset { IntOffset(animatedOffsetX.roundToPx(), 0) }
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colors.activeCapsule)
                    .border(1.dp, colors.accentHighlight.copy(alpha = 0.45f), CircleShape)
            )

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                modes.forEach { mode ->
                    val isSelected = mode == selectedView
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) colors.navActiveText else colors.textSecondary,
                        animationSpec = tween(durationMillis = 160),
                        label = "liveModeLabelTint"
                    )
                    val modeLabel = when (mode) {
                        LiveDataViewMode.LIST -> kiviText("List", "Daftar")
                        LiveDataViewMode.GRAPH -> kiviText("Graph", "Grafik")
                        LiveDataViewMode.GAUGE -> kiviText("Gauge", "Dial")
                        LiveDataViewMode.RECORD -> kiviText("Record", "Rekam")
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Tab) { onSelectView(mode) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = modeLabel,
                            style = KiviTypography.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = textColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (selectedView != LiveDataViewMode.RECORD) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(
                                width = 1.dp,
                                color = if (searchFocused) colors.accent else colors.controlBorder,
                                shape = CircleShape
                            )
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = KiviIcons.Search,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = kiviText(
                                        "Search PID (RPM, MAP, 010C)",
                                        "Cari PID (RPM, MAP, 010C)"
                                    ),
                                    style = KiviTypography.body.copy(fontSize = 13.sp),
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = KiviTypography.body.copy(
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.accentHighlight),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { searchFocused = it.isFocused }
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = KiviIcons.Close,
                                    contentDescription = "Clear search query",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }

                    val filterActive = showCategoryFilters || selectedCategory != null
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (filterActive) colors.activeCapsule else colors.surface)
                            .border(
                                width = 1.dp,
                                color = if (filterActive) colors.accent else colors.controlBorder,
                                shape = CircleShape
                            )
                            .clickable(role = Role.Button) { showCategoryFilters = !showCategoryFilters }
                    ) {
                        Icon(
                            imageVector = KiviIcons.Filter,
                            contentDescription = "Toggle category filters",
                            tint = if (filterActive) colors.accentHighlight else colors.textSecondary,
                            modifier = Modifier
                                .size(16.dp)
                                .align(Alignment.Center)
                        )
                        if (selectedCategory != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentHighlight)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showCategoryFilters,
                    enter = expandVertically(
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Top
                    ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                    exit = shrinkVertically(
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        shrinkTowards = Alignment.Top
                    ) + fadeOut(animationSpec = tween(durationMillis = 120))
                ) {
                    Box(modifier = Modifier.padding(top = 10.dp)) {
                        CategoryFilterStrip(
                            selected = selectedCategory,
                            onSelect = { selectedCategory = it }
                        )
                    }
                }
            }

            if (connectionState.isSessionActive && supportedDefs.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(1.dp, colors.border, CircleShape)
                            .clickable(role = Role.Button, onClick = onResetSessionStats)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = kiviText("Reset Min/Max", "Reset Min/Maks"),
                            style = KiviTypography.caption,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (selectedLivePids.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(1.dp, colors.accent.copy(alpha = 0.5f), CircleShape)
                                .clickable(role = Role.Button, onClick = onClearPidSelections)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = kiviText(
                                    "Clear Pins (${selectedLivePids.size})",
                                    "Hapus Pin (${selectedLivePids.size})"
                                ),
                                style = KiviTypography.caption,
                                color = colors.accentHighlight,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        if (!connectionState.isSessionActive && selectedView != LiveDataViewMode.RECORD) {
            val profileTitle = activeProfile.localizedTitle(language)
            ConnectionStatusBanner(
                connectionState = connectionState,
                disconnectedTitle = kiviText("No live ECU stream", "Belum ada aliran data ECU"),
                disconnectedMessage = kiviText(
                    "No sensor values are shown while disconnected because kiviTunerOBD never fabricates telemetry and displays only PIDs supported by your ECU.",
                    "Nilai sensor tidak ditampilkan saat terputus karena kiviTunerOBD hanya membaca data asli dari PID yang didukung ECU Anda."
                ),
                actionLabel = kiviText("Open Adapter Settings", "Buka Pengaturan Adaptor"),
                onAction = onOpenAdapterSettings,
                activeProfileLabel = profileTitle
            )
        } else if (connectionState.isSessionActive && supportedDefs.isEmpty() && selectedView != LiveDataViewMode.RECORD) {
            val profileTitle = activeProfile.localizedTitle(language)
            val discoveryMessage = if (activeProfile.supportsMode01Fallback) {
                kiviText(
                    "Querying $profileTitle supported PIDs and initialization...",
                    "Memeriksa daftar dukungan PID & inisialisasi $profileTitle..."
                )
            } else {
                kiviText(
                    "Initializing $profileTitle telemetry channels...",
                    "Menginisialisasi kanal telemetri $profileTitle..."
                )
            }
            HonestStatusBanner(
                title = kiviText("Discovering supported PIDs", "Mendeteksi PID yang didukung"),
                message = discoveryMessage,
                actionLabel = kiviText("Adapter Diagnostics", "Diagnostik Adaptor"),
                onAction = onOpenAdapterSettings
            )
        } else {
            when (selectedView) {
                LiveDataViewMode.LIST -> {
                    if (filteredDefs.isEmpty()) {
                        Text(
                            text = kiviText(
                                "No supported PIDs match \"$searchQuery\".",
                                "Tidak ada PID cocok dengan \"$searchQuery\"."
                            ),
                            style = KiviTypography.body,
                            color = colors.textSecondary
                        )
                    } else {
                        filteredDefs.forEach { def ->
                            val value = liveSnapshot.telemetryValueFor(def.pid, nowMs, unitPreferences)
                            val fallbackUnit = def.customUnitLabel
                                ?: UnitConverter.convert(0.0, def.unitKind, unitPreferences).second
                            val spark = liveSnapshot.historyFor(def.pid, unitPreferences)
                            val (sparkMinSpan, sparkFloorMin) = UnitConverter.chartScaleHints(
                                kind = def.unitKind,
                                prefs = unitPreferences,
                                minValue = def.minValue
                            )
                            val statsText = formatStatsLine(
                                stats = liveSnapshot.statsFor(def.pid, unitPreferences),
                                decimals = def.decimals
                            )
                            val isFocused = def.pid in selectedLivePids
                            LivePidRow(
                                def = def,
                                value = value,
                                fallbackUnit = fallbackUnit,
                                statsSummary = statsText,
                                sparkline = spark,
                                sparkMinSpan = sparkMinSpan,
                                sparkFloorMin = sparkFloorMin,
                                selectedForFocus = isFocused,
                                onToggleSelect = { onTogglePidSelection(def.pid) }
                            )
                        }
                    }
                }

                LiveDataViewMode.GAUGE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = kiviText("Gauge Style", "Gaya Dial"),
                            style = KiviTypography.caption,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        GaugeVisualStyle.entries.forEach { style ->
                            val active = gaugeStyle == style
                            val styleLabel = if (style == GaugeVisualStyle.ARC) {
                                kiviText("Arc", "Busur")
                            } else {
                                kiviText("Bar", "Batang")
                            }
                            Box(
                                modifier = Modifier
                                    .height(32.dp)
                                    .clip(CircleShape)
                                    .background(if (active) colors.activeCapsule else colors.surface)
                                    .border(
                                        width = 1.dp,
                                        color = if (active) colors.accent else colors.border,
                                        shape = CircleShape
                                    )
                                    .clickable(role = Role.Tab) {
                                        onSelectGaugeStyle(style == GaugeVisualStyle.BAR)
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = styleLabel,
                                    style = KiviTypography.caption,
                                    color = if (active) colors.navActiveText else colors.textSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                    val gaugeDefs = (filteredDefs.filter { it.pid in selectedLivePids }
                        .ifEmpty { filteredDefs.take(6) })
                    val cols = if (widthTier == WindowWidthTier.COMPACT) 2 else 3
                    gaugeDefs.chunked(cols).forEach { rowItems ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { def ->
                                val valState = liveSnapshot.telemetryValueFor(def.pid, nowMs, unitPreferences)
                                val fallbackUnit = def.customUnitLabel
                                    ?: UnitConverter.convert(0.0, def.unitKind, unitPreferences).second
                                val minConverted = UnitConverter.convert(def.minValue, def.unitKind, unitPreferences).first
                                val maxConverted = UnitConverter.convert(def.maxValue, def.unitKind, unitPreferences).first
                                val numeric = when (valState) {
                                    is TelemetryValue.Available -> valState.numeric
                                    is TelemetryValue.Stale -> valState.lastNumeric
                                    else -> null
                                }
                                val fraction = if (numeric != null && maxConverted > minConverted) {
                                    ((numeric - minConverted) / (maxConverted - minConverted)).toFloat()
                                } else {
                                    0f
                                }
                                val stats = liveSnapshot.statsFor(def.pid, unitPreferences)
                                val minMaxText = formatCompactRange(stats, def.decimals)
                                if (gaugeStyle == GaugeVisualStyle.ARC) {
                                    CompactArcGauge(
                                        title = def.name,
                                        shortName = def.shortName,
                                        valueText = valState.displayNumber(def.decimals),
                                        unit = valState.displayUnit(fallbackUnit),
                                        fraction = fraction,
                                        isAvailable = numeric != null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                        minMaxText = minMaxText
                                    )
                                } else {
                                    CompactBarGauge(
                                        title = def.name,
                                        shortName = def.shortName,
                                        valueText = valState.displayNumber(def.decimals),
                                        unit = valState.displayUnit(fallbackUnit),
                                        fraction = fraction,
                                        isAvailable = numeric != null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                        minMaxText = minMaxText
                                    )
                                }
                            }
                            repeat(cols - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                LiveDataViewMode.GRAPH -> {
                    val preferredDefaultGraphPids = listOf(0x0C, 0x0D, 0x11, 0x04, 0x0B, 0x05)
                    val graphDefs = filteredDefs.filter { it.pid in selectedLivePids }
                        .ifEmpty {
                            val byPid = filteredDefs.associateBy { it.pid }
                            val preferred = preferredDefaultGraphPids.mapNotNull { byPid[it] }
                            val rest = filteredDefs.filterNot { it.pid in preferredDefaultGraphPids }
                            (preferred + rest).take(4)
                        }
                        .take(6)
                    val seriesColors = listOf(
                        colors.accentHighlight,
                        colors.success,
                        Color(0xFF38BDF8),
                        colors.warning,
                        Color(0xFFF472B6),
                        Color(0xFFA3E635)
                    )
                    val series = graphDefs.mapIndexed { idx, def ->
                        val valState = liveSnapshot.telemetryValueFor(def.pid, nowMs, unitPreferences)
                        val fallbackUnit = def.customUnitLabel
                            ?: UnitConverter.convert(0.0, def.unitKind, unitPreferences).second
                        val stats = liveSnapshot.statsFor(def.pid, unitPreferences)
                        val timed = liveSnapshot.timedHistoryFor(def.pid, unitPreferences)
                        val (minSpan, floorMin) = UnitConverter.chartScaleHints(
                            kind = def.unitKind,
                            prefs = unitPreferences,
                            minValue = def.minValue
                        )
                        ChartSeries(
                            label = def.shortName,
                            unit = valState.displayUnit(fallbackUnit),
                            currentText = valState.displayNumber(def.decimals),
                            values = timed.map { it.value },
                            color = seriesColors[idx % seriesColors.size],
                            rangeText = formatCompactRange(stats, def.decimals),
                            decimals = def.decimals,
                            timestampsMs = timed.map { it.timestampMs },
                            minSpan = minSpan,
                            floorMin = floorMin
                        )
                    }
                    MultiParameterLineChart(series = series)
                }

                LiveDataViewMode.RECORD -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(KiviShapes.Medium)
                            .background(colors.surface)
                            .border(1.dp, colors.border, KiviShapes.Medium)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = kiviText("SQLite Telemetry Recorder", "Perekam Telemetri SQLite"),
                            style = KiviTypography.sectionTitle,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (connectionState.isSessionActive) {
                                kiviText(
                                    "Supported PIDs: ${supportedDefs.size} | In-memory buffer: ${liveSnapshot.totalSamplesBuffered} samples",
                                    "PID didukung: ${supportedDefs.size} | Buffer memori: ${liveSnapshot.totalSamplesBuffered} sampel"
                                )
                            } else {
                                kiviText(
                                    "Connect an adapter to start recording new live telemetry streams to SQLite.",
                                    "Hubungkan adaptor untuk mulai merekam data sensor langsung ke SQLite."
                                )
                            },
                            style = KiviTypography.caption,
                            color = colors.textSecondary
                        )

                        if (recordingState.isRecording) {
                            val elapsedSec = recordingState.startedAtMs?.let {
                                ((nowMs - it).coerceAtLeast(0L)) / 1000L
                            } ?: 0L
                            Text(
                                text = kiviText(
                                    "Recording active: ${recordingState.samplesRecorded} sample(s) captured (${elapsedSec}s elapsed)",
                                    "Rekaman aktif: ${recordingState.samplesRecorded} sampel terekam (${elapsedSec} dtk)"
                                ),
                                style = KiviTypography.body,
                                color = colors.success
                            )
                            KiviDangerButton(
                                text = kiviText("Stop & Save", "Hentikan & Simpan"),
                                onClick = onStopRecording,
                                compact = true,
                                pill = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            KiviPrimaryButton(
                                text = if (connectionState.isSessionActive) {
                                    kiviText("Start Recording", "Mulai Merekam")
                                } else {
                                    kiviText("Connect to Record", "Hubungkan untuk Merekam")
                                },
                                onClick = onStartRecording,
                                enabled = connectionState.isSessionActive,
                                compact = true,
                                pill = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        exportNotice?.let { notice ->
                            Text(notice, style = KiviTypography.caption, color = colors.accentHighlight)
                        }
                    }

                    val recordedSessions = savedSessions.filter { it.sampleCount > 0 }.take(6)
                    if (recordedSessions.isNotEmpty()) {
                        Text(
                            text = kiviText("Recent Recorded Sessions", "Sesi Rekaman Terbaru"),
                            style = KiviTypography.sectionTitle,
                            color = colors.textPrimary
                        )
                        recordedSessions.forEach { session ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(KiviShapes.Medium)
                                    .background(colors.surface)
                                    .border(1.dp, colors.border, KiviShapes.Medium)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                                            .format(Date(session.startedAtMs)),
                                        style = KiviTypography.cardTitle,
                                        color = colors.textPrimary
                                    )
                                    if (session.isSimulated) {
                                        Text(
                                            kiviText("SIMULATED", "SIMULASI"),
                                            style = KiviTypography.caption,
                                            color = colors.warning
                                        )
                                    }
                                }
                                Text(
                                    text = kiviText(
                                        "${session.sampleCount} samples | ${session.adapterName}",
                                        "${session.sampleCount} sampel | ${session.adapterName}"
                                    ),
                                    style = KiviTypography.caption,
                                    color = colors.textSecondary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    KiviPrimaryButton(
                                        text = kiviText("Playback", "Putar Ulang"),
                                        onClick = { onOpenPlayback(session.id) },
                                        compact = true,
                                        pill = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    KiviSecondaryButton(
                                        text = kiviText("Export CSV", "Ekspor CSV"),
                                        onClick = {
                                            pendingCsvSessionId = session.id
                                            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                                                .format(Date(session.startedAtMs))
                                            csvLauncher.launch("kiviTunerOBD_$ts.csv")
                                        },
                                        compact = true,
                                        pill = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(
            modifier = Modifier
                .stableNavigationBarsPadding()
                .height(92.dp)
        )
    }
}

@Composable
private fun CategoryFilterStrip(
    selected: PidCategory?,
    onSelect: (PidCategory?) -> Unit
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val allActive = selected == null
        Box(
            modifier = Modifier
                .height(32.dp)
                .clip(CircleShape)
                .background(if (allActive) colors.activeCapsule else colors.surface)
                .border(1.dp, if (allActive) colors.accent else colors.border, CircleShape)
                .clickable(role = Role.Tab) { onSelect(null) }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = kiviText("All", "Semua"),
                style = KiviTypography.caption,
                color = if (allActive) colors.navActiveText else colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
        PidCategory.entries.forEach { cat ->
            val active = selected == cat
            val label = cat.localizedName(language)
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.activeCapsule else colors.surface)
                    .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                    .clickable(role = Role.Tab) { onSelect(cat) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = KiviTypography.caption,
                    color = if (active) colors.navActiveText else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun LivePidRow(
    def: PidDefinition,
    value: TelemetryValue,
    fallbackUnit: String,
    statsSummary: String?,
    sparkline: List<Float>,
    sparkMinSpan: Float,
    sparkFloorMin: Float?,
    selectedForFocus: Boolean,
    onToggleSelect: () -> Unit
) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(
                width = if (selectedForFocus) 1.5.dp else 1.dp,
                color = if (selectedForFocus) colors.accent else colors.border,
                shape = KiviShapes.Medium
            )
            .clickable(role = Role.Checkbox, onClick = onToggleSelect)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = def.hexCode,
                    style = KiviTypography.caption,
                    color = colors.accentHighlight
                )
                Text(
                    text = def.shortName,
                    style = KiviTypography.cardTitle,
                    color = colors.textPrimary
                )
            }
            Text(
                text = def.name,
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            if (statsSummary != null) {
                Text(
                    text = statsSummary,
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
        }

        InlineSparkline(
            samples = sparkline,
            minSpan = sparkMinSpan,
            floorMin = sparkFloorMin,
            modifier = Modifier.width(64.dp)
        )

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = value.displayNumber(def.decimals),
                style = KiviTypography.telemetryCompact,
                color = if (value is TelemetryValue.Available) colors.textPrimary else colors.textSecondary
            )
            Text(
                text = value.displayUnit(fallbackUnit),
                style = KiviTypography.caption,
                color = if (value is TelemetryValue.Stale) colors.warning else colors.textSecondary
            )
        }
    }
}

private fun formatStatsLine(stats: ConvertedPidStats?, decimals: Int): String? {
    if (stats == null || stats.sampleCount == 0) return null
    val d = decimals.coerceIn(0, 2)
    return String.format(
        Locale.US,
        "Min %.${d}f | Avg %.${d}f | Max %.${d}f",
        stats.min,
        stats.average,
        stats.max
    )
}

private fun formatCompactRange(stats: ConvertedPidStats?, decimals: Int): String? {
    if (stats == null || stats.sampleCount == 0) return null
    val d = decimals.coerceIn(0, 1)
    return String.format(Locale.US, "%.${d}f..%.${d}f", stats.min, stats.max)
}

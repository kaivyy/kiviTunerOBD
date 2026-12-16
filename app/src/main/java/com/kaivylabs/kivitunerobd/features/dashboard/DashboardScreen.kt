package com.kaivylabs.kivitunerobd.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kaivylabs.kivitunerobd.app.DiagnosticSnapshot
import com.kaivylabs.kivitunerobd.core.model.AirFuelUnit
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.design.components.ActionSummaryCard
import com.kaivylabs.kivitunerobd.design.components.CompactBottomMetricCard
import com.kaivylabs.kivitunerobd.design.components.ConnectionStatusBanner
import com.kaivylabs.kivitunerobd.design.components.SensorMetricCard
import com.kaivylabs.kivitunerobd.design.components.TachometerGauge
import com.kaivylabs.kivitunerobd.design.components.stableNavigationBarsPadding
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetrySnapshot
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.navigation.WindowWidthTier
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    connectionState: ConnectionState,
    liveSnapshot: LiveTelemetrySnapshot,
    diagnosticSnapshot: DiagnosticSnapshot,
    isSimulated: Boolean,
    activeVehicle: VehicleProfile?,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    unitPreferences: UnitPreferences,
    widthTier: WindowWidthTier,
    onOpenVehicle: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    val scrollState = rememberScrollState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connectionState.isSessionActive) {
        nowMs = System.currentTimeMillis()
        while (connectionState.isSessionActive) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val rpm = liveSnapshot.telemetryValueFor(0x0C, nowMs, unitPreferences)
    val speed = liveSnapshot.telemetryValueFor(0x0D, nowMs, unitPreferences)
    val ect = liveSnapshot.telemetryValueFor(0x05, nowMs, unitPreferences)
    val iat = liveSnapshot.telemetryValueFor(0x0F, nowMs, unitPreferences)
    val (voltageValue, voltageLabel) = liveSnapshot.bestVoltage(nowMs, unitPreferences)
    val stft = liveSnapshot.telemetryValueFor(0x06, nowMs, unitPreferences)
    val map = liveSnapshot.telemetryValueFor(0x0B, nowMs, unitPreferences)
    val maf = liveSnapshot.telemetryValueFor(0x10, nowMs, unitPreferences)
    val tps = liveSnapshot.telemetryValueFor(0x11, nowMs, unitPreferences)
    val ltft = liveSnapshot.telemetryValueFor(0x07, nowMs, unitPreferences)

    val tempMin = UnitConverter.convert(-40.0, UnitKind.TEMP_C, unitPreferences).first
    val tempMax = UnitConverter.convert(130.0, UnitKind.TEMP_C, unitPreferences).first
    val iatMax = UnitConverter.convert(80.0, UnitKind.TEMP_C, unitPreferences).first

    val mapHistory = liveSnapshot.historyFor(0x0B, unitPreferences)
    val mafHistory = liveSnapshot.historyFor(0x10, unitPreferences)
    val tpsHistory = liveSnapshot.historyFor(0x11, unitPreferences)
    val ltftHistory = liveSnapshot.historyFor(0x07, unitPreferences)
    val vssHistory = liveSnapshot.historyFor(0x0D, unitPreferences)

    val dtcScan = diagnosticSnapshot.dtcScan
    val diagPrimary = when {
        dtcScan != null -> when {
            dtcScan.totalCount > 0 -> "${dtcScan.totalCount} DTCs"
            dtcScan.milOn == true || (dtcScan.ecuReportedDtcCount ?: 0) > 0 ->
                kiviText("MIL ON", "MIL NYALA")
            else -> kiviText("No DTCs", "Tidak ada DTC")
        }
        connectionState.isSessionActive -> kiviText("Scan ready", "Siap pindai")
        else -> kiviText("Awaiting scan", "Menunggu scan")
    }
    val diagDescription = when {
        dtcScan != null -> kiviText(
            "Stored ${dtcScan.stored.size} | Pending ${dtcScan.pending.size} | Perm ${dtcScan.permanent.size}",
            "Tersimpan ${dtcScan.stored.size} | Tertunda ${dtcScan.pending.size} | Permanen ${dtcScan.permanent.size}"
        )
        else -> kiviText(
            "Open Diagnostics to read stored, pending, and permanent DTCs",
            "Buka Diagnostik untuk membaca kode error DTC dari ECU"
        )
    }
    val diagStatusColor = when {
        dtcScan != null && (dtcScan.stored.isNotEmpty() || dtcScan.milOn == true) -> colors.danger
        dtcScan != null && (dtcScan.pending.isNotEmpty() || dtcScan.permanent.isNotEmpty()) -> colors.warning
        dtcScan != null -> colors.success
        connectionState.isSessionActive -> colors.success
        else -> colors.textSecondary
    }

    val readiness = diagnosticSnapshot.readiness
    val readinessPrimary = readiness?.let { "${it.readyCount} / ${it.totalSupportedCount}" } ?: "-- / --"
    val readinessDescription = readiness?.let {
        val cycle = if (it.isThisDriveCycle) {
            kiviText("This cycle", "Siklus ini")
        } else {
            kiviText("Since clear", "Sejak reset")
        }
        "$cycle | MIL ${if (it.milOn) "ON" else "OFF"}"
    } ?: kiviText("Open Diagnostics for emission readiness", "Buka Diagnostik untuk cek kesiapan emisi")

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(scrollState)
            .padding(horizontal = if (widthTier == WindowWidthTier.EXPANDED) 24.dp else 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!connectionState.isSessionActive) {
            val profileTitle = activeProfile.localizedTitle(language)
            ConnectionStatusBanner(
                connectionState = connectionState,
                disconnectedTitle = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                disconnectedMessage = kiviText(
                    "Active profile: $profileTitle. Connect an adapter in Settings or test offline in Connection Diagnostics -> Simulator.",
                    "Profil aktif: $profileTitle. Hubungkan adaptor di Pengaturan atau uji offline lewat Diagnostik Koneksi -> Simulator."
                ),
                actionLabel = kiviText("Open Adapter Settings", "Buka Pengaturan Adaptor"),
                onAction = onOpenAdapterSettings,
                activeProfileLabel = profileTitle
            )
        } else if (isSimulated) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surfaceSecondary)
                    .border(1.dp, colors.warning, KiviShapes.Small)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = kiviText(
                        "Protocol Simulator active (test data, not a physical vehicle)",
                        "Simulator Protokol aktif (data uji, bukan kendaraan asli)"
                    ),
                    style = KiviTypography.caption,
                    color = colors.warning
                )
            }
        }

        when (widthTier) {
            WindowWidthTier.COMPACT -> CompactPhoneDashboard(
                activeVehicle = activeVehicle,
                activeProfile = activeProfile,
                connectionState = connectionState,
                unitPreferences = unitPreferences,
                rpm = rpm,
                speed = speed,
                ect = ect,
                iat = iat,
                voltage = voltageValue,
                voltageLabel = voltageLabel,
                stft = stft,
                map = map,
                maf = maf,
                tps = tps,
                ltft = ltft,
                tempMin = tempMin,
                tempMax = tempMax,
                iatMax = iatMax,
                mapHistory = mapHistory,
                mafHistory = mafHistory,
                tpsHistory = tpsHistory,
                ltftHistory = ltftHistory,
                diagPrimary = diagPrimary,
                diagDescription = diagDescription,
                diagStatusColor = diagStatusColor,
                onOpenVehicle = onOpenVehicle,
                onOpenDiagnostics = onOpenDiagnostics
            )

            WindowWidthTier.MEDIUM -> MediumTabletDashboard(
                activeVehicle = activeVehicle,
                activeProfile = activeProfile,
                connectionState = connectionState,
                unitPreferences = unitPreferences,
                rpm = rpm,
                speed = speed,
                ect = ect,
                iat = iat,
                voltage = voltageValue,
                voltageLabel = voltageLabel,
                stft = stft,
                map = map,
                maf = maf,
                tps = tps,
                ltft = ltft,
                tempMin = tempMin,
                tempMax = tempMax,
                iatMax = iatMax,
                mapHistory = mapHistory,
                mafHistory = mafHistory,
                tpsHistory = tpsHistory,
                ltftHistory = ltftHistory,
                diagPrimary = diagPrimary,
                diagDescription = diagDescription,
                diagStatusColor = diagStatusColor,
                onOpenVehicle = onOpenVehicle,
                onOpenDiagnostics = onOpenDiagnostics
            )

            WindowWidthTier.EXPANDED -> ExpandedCockpitDashboard(
                connectionState = connectionState,
                unitPreferences = unitPreferences,
                rpm = rpm,
                speed = speed,
                ect = ect,
                iat = iat,
                voltage = voltageValue,
                voltageLabel = voltageLabel,
                stft = stft,
                map = map,
                maf = maf,
                tps = tps,
                ltft = ltft,
                tempMin = tempMin,
                tempMax = tempMax,
                iatMax = iatMax,
                mapHistory = mapHistory,
                mafHistory = mafHistory,
                tpsHistory = tpsHistory,
                ltftHistory = ltftHistory,
                vssHistory = vssHistory,
                diagPrimary = diagPrimary,
                diagDescription = diagDescription,
                diagStatusColor = diagStatusColor,
                readinessPrimary = readinessPrimary,
                readinessDescription = readinessDescription,
                onOpenDiagnostics = onOpenDiagnostics
            )
        }

        ExtendedProtocolDashboardRow(
            liveSnapshot = liveSnapshot,
            nowMs = nowMs,
            unitPreferences = unitPreferences,
            isCompact = widthTier == WindowWidthTier.COMPACT
        )

        Spacer(
            modifier = Modifier
                .stableNavigationBarsPadding()
                .height(92.dp)
        )
    }
}

@Composable
private fun ExtendedProtocolDashboardRow(
    liveSnapshot: LiveTelemetrySnapshot,
    nowMs: Long,
    unitPreferences: UnitPreferences,
    isCompact: Boolean
) {
    val pressureLabel = unitPreferences.pressure.label
    val airFuelUnit = unitPreferences.airFuel
    val extendedPids = remember(pressureLabel, airFuelUnit) {
        listOf(
            Triple(
                PidCatalog.EXT_COMPUTED_AFR,
                if (airFuelUnit == AirFuelUnit.AFR) "AFR" else "LAMBDA",
                airFuelUnit.label
            ),
            Triple(PidCatalog.EXT_EV_SOC, "HV SOC", "%"),
            Triple(PidCatalog.EXT_EV_PACK_VOLTAGE, "HV VOLT", "V"),
            Triple(PidCatalog.EXT_EV_PACK_CURRENT, "HV AMP", "A"),
            Triple(PidCatalog.EXT_EV_PACK_POWER, "HV KW", "kW"),
            Triple(PidCatalog.EXT_ALDL_IAC_STEPS, "IAC", "steps"),
            Triple(PidCatalog.EXT_ALDL_INJ_PW_MS, "INJ PW", "ms"),
            Triple(PidCatalog.EXT_J1939_OIL_PRESSURE, "OIL P", pressureLabel),
            Triple(PidCatalog.EXT_J1939_BOOST_PRESSURE, "BOOST", pressureLabel)
        )
    }
    val activeCards = extendedPids.mapNotNull { (pid, shortLabel, fallbackUnit) ->
        if (pid !in liveSnapshot.supportedPids && pid !in liveSnapshot.latestReadings) return@mapNotNull null
        val tv = liveSnapshot.telemetryValueFor(pid, nowMs, unitPreferences)
        if (tv is TelemetryValue.Unsupported) return@mapNotNull null
        Triple(pid, shortLabel to fallbackUnit, tv)
    }
    if (activeCards.isEmpty()) return

    val colors = KiviTheme.colors
    Text(
        text = kiviText("Extended Protocol Channels", "Kanal Protokol Lanjutan"),
        style = KiviTypography.caption,
        color = colors.accentHighlight
    )
    activeCards.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            pair.forEach { (pid, labels, value) ->
                val hint = PidCatalog.find(pid)?.let {
                    UnitConverter.chartScaleHints(it.unitKind, unitPreferences, it.minValue)
                }
                CompactBottomMetricCard(
                    abbreviation = labels.first,
                    value = value,
                    fallbackUnit = labels.second,
                    decimals = when (pid) {
                        PidCatalog.EXT_COMPUTED_AFR -> 2
                        PidCatalog.EXT_EV_SOC,
                        PidCatalog.EXT_EV_PACK_VOLTAGE,
                        PidCatalog.EXT_EV_PACK_CURRENT,
                        PidCatalog.EXT_EV_PACK_POWER -> 1
                        else -> 0
                    },
                    samples = liveSnapshot.historyFor(pid, unitPreferences),
                    minSpan = hint?.first ?: 0f,
                    floorMin = hint?.second,
                    icon = KiviIcons.Activity,
                    centered = isCompact,
                    modifier = Modifier.weight(1f)
                )
            }
            if (pair.size == 1) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CompactPhoneDashboard(
    activeVehicle: VehicleProfile?,
    activeProfile: VehicleProtocolProfile,
    connectionState: ConnectionState,
    unitPreferences: UnitPreferences,
    rpm: TelemetryValue,
    speed: TelemetryValue,
    ect: TelemetryValue,
    iat: TelemetryValue,
    voltage: TelemetryValue,
    voltageLabel: String,
    stft: TelemetryValue,
    map: TelemetryValue,
    maf: TelemetryValue,
    tps: TelemetryValue,
    ltft: TelemetryValue,
    tempMin: Double,
    tempMax: Double,
    iatMax: Double,
    mapHistory: List<Float>,
    mafHistory: List<Float>,
    tpsHistory: List<Float>,
    ltftHistory: List<Float>,
    diagPrimary: String,
    diagDescription: String,
    diagStatusColor: Color,
    onOpenVehicle: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current

    ActionSummaryCard(
        title = kiviText("Active Vehicle", "Kendaraan Aktif"),
        primaryValue = activeVehicle?.displayName ?: kiviText("No vehicle profile", "Belum ada profil kendaraan"),
        description = activeVehicle?.let {
            val protoLabel = it.protocol
                ?: it.protocolProfileId?.let { id -> VehicleProtocolProfile.fromId(id).localizedTitle(language) }
                ?: activeProfile.localizedTitle(language)
            listOfNotNull(
                it.engineInfo.takeIf { e -> e.isNotBlank() },
                protoLabel
            ).joinToString(" | ")
        } ?: kiviText("Tap to add or select a vehicle in Garage", "Ketuk untuk memilih atau menambah kendaraan"),
        icon = KiviIcons.CarFront,
        onClick = onOpenVehicle
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        TachometerGauge(
            rpm = rpm,
            speed = speed,
            speedUnitLabel = unitPreferences.speed.label,
            maxDiameter = 296.dp,
            modifier = Modifier.fillMaxWidth(0.84f)
        )
    }

    TwoColumnMetricRow(
        left = {
            SensorMetricCard(
                label = "Engine Coolant",
                abbreviation = "ECT",
                value = ect,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = tempMax,
                icon = KiviIcons.Thermometer,
                centered = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        },
        right = {
            SensorMetricCard(
                label = "Intake Air",
                abbreviation = "IAT",
                value = iat,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = iatMax,
                icon = KiviIcons.Wind,
                centered = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    )

    TwoColumnMetricRow(
        left = {
            SensorMetricCard(
                label = voltageLabel,
                abbreviation = "VOLTAGE",
                value = voltage,
                fallbackUnit = "V",
                decimals = 1,
                minRange = 10.0,
                maxRange = 16.0,
                icon = KiviIcons.Zap,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        },
        right = {
            SensorMetricCard(
                label = "Short Term Fuel Trim",
                abbreviation = "STFT",
                value = stft,
                fallbackUnit = "%",
                decimals = 1,
                minRange = -25.0,
                maxRange = 25.0,
                icon = KiviIcons.Droplet,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        }
    )

    ActionSummaryCard(
        title = kiviText("Diagnostic Status", "Status Diagnostik"),
        primaryValue = diagPrimary,
        description = diagDescription,
        icon = KiviIcons.Stethoscope,
        statusColor = diagStatusColor,
        onClick = onOpenDiagnostics
    )

    val (mapMinSpan, mapFloor) = UnitConverter.chartScaleHints(UnitKind.PRESSURE_KPA, unitPreferences)
    val (mafMinSpan, mafFloor) = UnitConverter.chartScaleHints(UnitKind.MAF_GS, unitPreferences)
    val (tpsMinSpan, tpsFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = 0.0)
    val (ltftMinSpan, ltftFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = -100.0)

    TwoColumnMetricRow(
        left = {
            CompactBottomMetricCard(
                abbreviation = "MAP",
                value = map,
                fallbackUnit = unitPreferences.pressure.label,
                samples = mapHistory,
                minSpan = mapMinSpan,
                floorMin = mapFloor,
                icon = KiviIcons.Gauge,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        },
        right = {
            CompactBottomMetricCard(
                abbreviation = "MAF",
                value = maf,
                fallbackUnit = "g/s",
                decimals = 1,
                samples = mafHistory,
                minSpan = mafMinSpan,
                floorMin = mafFloor,
                icon = KiviIcons.Wind,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        }
    )

    TwoColumnMetricRow(
        left = {
            CompactBottomMetricCard(
                abbreviation = "TPS",
                value = tps,
                fallbackUnit = "%",
                samples = tpsHistory,
                minSpan = tpsMinSpan,
                floorMin = tpsFloor,
                icon = KiviIcons.Sliders,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        },
        right = {
            CompactBottomMetricCard(
                abbreviation = "LTFT",
                value = ltft,
                fallbackUnit = "%",
                decimals = 1,
                samples = ltftHistory,
                minSpan = ltftMinSpan,
                floorMin = ltftFloor,
                icon = KiviIcons.Droplet,
                centered = true,
                modifier = Modifier.weight(1f)
            )
        }
    )
}

@Composable
private fun MediumTabletDashboard(
    activeVehicle: VehicleProfile?,
    activeProfile: VehicleProtocolProfile,
    connectionState: ConnectionState,
    unitPreferences: UnitPreferences,
    rpm: TelemetryValue,
    speed: TelemetryValue,
    ect: TelemetryValue,
    iat: TelemetryValue,
    voltage: TelemetryValue,
    voltageLabel: String,
    stft: TelemetryValue,
    map: TelemetryValue,
    maf: TelemetryValue,
    tps: TelemetryValue,
    ltft: TelemetryValue,
    tempMin: Double,
    tempMax: Double,
    iatMax: Double,
    mapHistory: List<Float>,
    mafHistory: List<Float>,
    tpsHistory: List<Float>,
    ltftHistory: List<Float>,
    diagPrimary: String,
    diagDescription: String,
    diagStatusColor: Color,
    onOpenVehicle: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val language = LocalAppLanguage.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TachometerGauge(
                rpm = rpm,
                speed = speed,
                speedUnitLabel = unitPreferences.speed.label,
                maxDiameter = 304.dp
            )
            ActionSummaryCard(
                title = kiviText("Active Vehicle", "Kendaraan Aktif"),
                primaryValue = activeVehicle?.displayName ?: kiviText("No vehicle profile", "Belum ada profil kendaraan"),
                description = activeVehicle?.let {
                    val protoLabel = it.protocol
                        ?: it.protocolProfileId?.let { id -> VehicleProtocolProfile.fromId(id).localizedTitle(language) }
                        ?: activeProfile.localizedTitle(language)
                    it.engineInfo.ifBlank { protoLabel }
                } ?: kiviText("Tap to manage Garage", "Ketuk untuk kelola kendaraan"),
                icon = KiviIcons.CarFront,
                onClick = onOpenVehicle
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SensorMetricCard(
                label = "Engine Coolant",
                abbreviation = "ECT",
                value = ect,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = tempMax,
                icon = KiviIcons.Thermometer,
                modifier = Modifier.fillMaxWidth()
            )
            SensorMetricCard(
                label = "Intake Air",
                abbreviation = "IAT",
                value = iat,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = iatMax,
                icon = KiviIcons.Wind,
                modifier = Modifier.fillMaxWidth()
            )
            SensorMetricCard(
                label = voltageLabel,
                abbreviation = "VOLTAGE",
                value = voltage,
                fallbackUnit = "V",
                decimals = 1,
                minRange = 10.0,
                maxRange = 16.0,
                icon = KiviIcons.Zap,
                modifier = Modifier.fillMaxWidth()
            )
            ActionSummaryCard(
                title = kiviText("Diagnostic Status", "Status Diagnostik"),
                primaryValue = diagPrimary,
                description = diagDescription,
                icon = KiviIcons.Stethoscope,
                statusColor = diagStatusColor,
                onClick = onOpenDiagnostics
            )
        }
    }

    val (mapMinSpan, mapFloor) = UnitConverter.chartScaleHints(UnitKind.PRESSURE_KPA, unitPreferences)
    val (mafMinSpan, mafFloor) = UnitConverter.chartScaleHints(UnitKind.MAF_GS, unitPreferences)
    val (tpsMinSpan, tpsFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = 0.0)
    val (ltftMinSpan, ltftFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = -100.0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CompactBottomMetricCard("MAP", map, unitPreferences.pressure.label, icon = KiviIcons.Gauge, samples = mapHistory, minSpan = mapMinSpan, floorMin = mapFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("MAF", maf, "g/s", icon = KiviIcons.Wind, decimals = 1, samples = mafHistory, minSpan = mafMinSpan, floorMin = mafFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("TPS", tps, "%", icon = KiviIcons.Sliders, samples = tpsHistory, minSpan = tpsMinSpan, floorMin = tpsFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("STFT", stft, "%", icon = KiviIcons.Droplet, decimals = 1, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("LTFT", ltft, "%", icon = KiviIcons.Droplet, decimals = 1, samples = ltftHistory, minSpan = ltftMinSpan, floorMin = ltftFloor, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ExpandedCockpitDashboard(
    connectionState: ConnectionState,
    unitPreferences: UnitPreferences,
    rpm: TelemetryValue,
    speed: TelemetryValue,
    ect: TelemetryValue,
    iat: TelemetryValue,
    voltage: TelemetryValue,
    voltageLabel: String,
    stft: TelemetryValue,
    map: TelemetryValue,
    maf: TelemetryValue,
    tps: TelemetryValue,
    ltft: TelemetryValue,
    tempMin: Double,
    tempMax: Double,
    iatMax: Double,
    mapHistory: List<Float>,
    mafHistory: List<Float>,
    tpsHistory: List<Float>,
    ltftHistory: List<Float>,
    vssHistory: List<Float>,
    diagPrimary: String,
    diagDescription: String,
    diagStatusColor: Color,
    readinessPrimary: String,
    readinessDescription: String,
    onOpenDiagnostics: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(0.27f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SensorMetricCard(
                label = "Engine Coolant Temperature",
                abbreviation = "ECT",
                value = ect,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = tempMax,
                icon = KiviIcons.Thermometer,
                modifier = Modifier.fillMaxWidth()
            )
            SensorMetricCard(
                label = "Intake Air Temperature",
                abbreviation = "IAT",
                value = iat,
                fallbackUnit = unitPreferences.temperature.label,
                minRange = tempMin,
                maxRange = iatMax,
                icon = KiviIcons.Wind,
                modifier = Modifier.fillMaxWidth()
            )
            SensorMetricCard(
                label = voltageLabel,
                abbreviation = "VOLTAGE",
                value = voltage,
                fallbackUnit = "V",
                decimals = 1,
                minRange = 10.0,
                maxRange = 16.0,
                icon = KiviIcons.Zap,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Box(
            modifier = Modifier.weight(0.46f),
            contentAlignment = Alignment.Center
        ) {
            TachometerGauge(
                rpm = rpm,
                speed = speed,
                speedUnitLabel = unitPreferences.speed.label,
                maxDiameter = 348.dp
            )
        }

        Column(
            modifier = Modifier.weight(0.27f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ActionSummaryCard(
                title = kiviText("Diagnostic Status", "Status Diagnostik"),
                primaryValue = diagPrimary,
                description = diagDescription,
                icon = KiviIcons.Stethoscope,
                statusColor = diagStatusColor,
                onClick = onOpenDiagnostics
            )
            SensorMetricCard(
                label = "Short Term Fuel Trim",
                abbreviation = "STFT",
                value = stft,
                fallbackUnit = "%",
                decimals = 1,
                minRange = -25.0,
                maxRange = 25.0,
                icon = KiviIcons.Droplet,
                modifier = Modifier.fillMaxWidth()
            )
            ActionSummaryCard(
                title = kiviText("Readiness Monitor", "Monitor Kesiapan"),
                primaryValue = readinessPrimary,
                description = readinessDescription,
                icon = KiviIcons.ListChecks,
                onClick = onOpenDiagnostics
            )
        }
    }

    val (mapMinSpan, mapFloor) = UnitConverter.chartScaleHints(UnitKind.PRESSURE_KPA, unitPreferences)
    val (mafMinSpan, mafFloor) = UnitConverter.chartScaleHints(UnitKind.MAF_GS, unitPreferences)
    val (tpsMinSpan, tpsFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = 0.0)
    val (ltftMinSpan, ltftFloor) = UnitConverter.chartScaleHints(UnitKind.PERCENT, unitPreferences, minValue = -100.0)
    val (vssMinSpan, vssFloor) = UnitConverter.chartScaleHints(UnitKind.SPEED_KMH, unitPreferences)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CompactBottomMetricCard("MAP", map, unitPreferences.pressure.label, icon = KiviIcons.Gauge, samples = mapHistory, minSpan = mapMinSpan, floorMin = mapFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("MAF", maf, "g/s", icon = KiviIcons.Wind, decimals = 1, samples = mafHistory, minSpan = mafMinSpan, floorMin = mafFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("TPS", tps, "%", icon = KiviIcons.Sliders, samples = tpsHistory, minSpan = tpsMinSpan, floorMin = tpsFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("LTFT", ltft, "%", icon = KiviIcons.Droplet, decimals = 1, samples = ltftHistory, minSpan = ltftMinSpan, floorMin = ltftFloor, modifier = Modifier.weight(1f))
        CompactBottomMetricCard("VSS", speed, unitPreferences.speed.label, icon = KiviIcons.Activity, samples = vssHistory, minSpan = vssMinSpan, floorMin = vssFloor, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TwoColumnMetricRow(
    left: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    right: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        left()
        right()
    }
}

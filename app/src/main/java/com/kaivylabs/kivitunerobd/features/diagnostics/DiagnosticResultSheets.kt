package com.kaivylabs.kivitunerobd.features.diagnostics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaivylabs.kivitunerobd.app.DiagnosticOperation
import com.kaivylabs.kivitunerobd.app.DiagnosticSnapshot
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.design.components.HonestStatusBanner
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameSnapshot
import com.kaivylabs.kivitunerobd.diagnostic.obd.DtcScanResult
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode05Result
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode06Result
import com.kaivylabs.kivitunerobd.diagnostic.obd.TcmScanResult
import com.kaivylabs.kivitunerobd.diagnostic.obd.TcmScanStatus
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitConverter
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.diagnostic.readiness.IgnitionType
import com.kaivylabs.kivitunerobd.diagnostic.readiness.MonitorState
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessReport
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DtcScanScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    onRescan: () -> Unit,
    onRequestClear: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
) {
    val colors = KiviTheme.colors
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.SCAN_DTCS ||
        diagnosticSnapshot.busyOperation == DiagnosticOperation.CLEAR_DTCS
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val result = diagnosticSnapshot.dtcScan
    val hasData = result != null
    val dtcModeLabel = activeProfile.dtcModeLabel()
    val clearModeLabel = activeProfile.clearDtcModeLabel()
    val isStandardObdOrJobd = activeProfile.transportMode == ProtocolTransportMode.ELM327 &&
        activeProfile != VehicleProtocolProfile.UDS_EV_ZEVON_UDS &&
        activeProfile != VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY

    KiviSubpageScaffold(
        title = kiviText("Trouble Codes", "Kode Kerusakan"),
        subtitle = kiviText("$dtcModeLabel across responding ECUs", "$dtcModeLabel di semua ECU yang merespons"),
        onBack = onBack,
        modifier = modifier
    ) {
        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            noticeTitle = kiviText("Diagnostic Notice", "Pemberitahuan Diagnostik"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an adapter to scan fault codes for the active vehicle protocol.",
                        "Hubungkan adaptor untuk memindai kode kerusakan pada protokol kendaraan aktif."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KiviSecondaryButton(
                        text = kiviText("Clear ($clearModeLabel)", "Hapus ($clearModeLabel)"),
                        onClick = onRequestClear,
                        enabled = !anyBusy,
                        modifier = Modifier.weight(1f)
                    )
                    KiviPrimaryButton(
                        text = when {
                            diagnosticSnapshot.busyOperation == DiagnosticOperation.CLEAR_DTCS ->
                                kiviText("Clearing...", "Menghapus...")
                            isBusy -> kiviText("Scanning...", "Memindai...")
                            result == null -> kiviText("Scan DTCs", "Pindai DTC")
                            else -> kiviText("Rescan", "Pindai Ulang")
                        },
                        onClick = onRescan,
                        enabled = !anyBusy,
                        loading = isBusy,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = if (diagnosticSnapshot.busyOperation == DiagnosticOperation.CLEAR_DTCS) {
                kiviText(
                    "Clearing DTCs ($clearModeLabel) and re-scanning...",
                    "Menghapus DTC ($clearModeLabel) dan memindai ulang..."
                )
            } else {
                kiviText(
                    "Querying $dtcModeLabel across vehicle ECUs...",
                    "Mengambil $dtcModeLabel dari semua ECU kendaraan..."
                )
            },
            label = "dtcContent"
        ) {
            result?.let { scanResult ->
                DtcResultBody(
                    result = scanResult,
                    isStandardObdOrJobd = isStandardObdOrJobd,
                    badgeDanger = colors.danger,
                    badgeWarn = colors.warning
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DtcResultBody(
    result: DtcScanResult,
    isStandardObdOrJobd: Boolean,
    badgeDanger: Color,
    badgeWarn: Color
) {
    val colors = KiviTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val milColor = when (result.milOn) {
            true -> badgeDanger
            false -> colors.success
            null -> colors.textSecondary
        }
        val milText = when (result.milOn) {
            true -> "MIL ON"
            false -> "MIL OFF"
            null -> "MIL ?"
        }
        StatusBadge(text = milText, accentColor = milColor)
        StatusBadge(
            text = kiviText("Stored ${result.stored.size}", "Tersimpan ${result.stored.size}"),
            accentColor = colors.textSecondary
        )
        StatusBadge(
            text = kiviText("Pending ${result.pending.size}", "Tertunda ${result.pending.size}"),
            accentColor = colors.textSecondary
        )
        StatusBadge(
            text = kiviText("Perm ${result.permanent.size}", "Permanen ${result.permanent.size}"),
            accentColor = colors.textSecondary
        )
    }

    if (result.totalCount == 0) {
        val milOrCountActive = result.milOn == true || (result.ecuReportedDtcCount ?: 0) > 0
        if (milOrCountActive) {
            val reportedCount = result.ecuReportedDtcCount ?: 0
            InfoBox(
                text = kiviText(
                    "Check Engine (MIL) is ON (PID 0101 reports $reportedCount fault(s)), but Mode 03/07/0A and fallback scans returned 0 codes. Try the matching JOBD/UDS profile, check Transmission (TCM), or verify the adapter supports multi-frame replies.",
                    "Lampu Check Engine (MIL) menyala (PID 0101 melaporkan $reportedCount gangguan), tetapi Mode 03/07/0A dan fallback tetap terbaca 0 kode. Coba pilih profil JOBD/UDS yang sesuai, cek Transmisi (TCM), atau pastikan adaptor mendukung respons multi-frame."
                ),
                accentColor = badgeDanger
            )
        } else {
            InfoBox(
                text = kiviText(
                    "No stored, pending, or permanent trouble codes reported by responding ECUs.",
                    "Tidak ada kode kerusakan tersimpan, tertunda, maupun permanen yang dilaporkan ECU."
                ),
                accentColor = colors.success
            )
        }
    } else {
        val storedHeading = if (isStandardObdOrJobd) {
            kiviText("Stored (Mode 03)", "Tersimpan (Mode 03)")
        } else {
            kiviText("Stored DTCs", "DTC Tersimpan")
        }
        val pendingHeading = if (isStandardObdOrJobd) {
            kiviText("Pending (Mode 07)", "Tertunda (Mode 07)")
        } else {
            kiviText("Pending DTCs", "DTC Tertunda")
        }
        val permHeading = if (isStandardObdOrJobd) {
            kiviText("Permanent (Mode 0A)", "Permanen (Mode 0A)")
        } else {
            kiviText("Permanent DTCs", "DTC Permanen")
        }
        DtcSection(storedHeading, result.stored, badgeDanger)
        DtcSection(pendingHeading, result.pending, badgeWarn)
        DtcSection(permHeading, result.permanent, colors.accentHighlight)
    }

    if (result.modeNotes.isNotEmpty()) {
        InfoBox(
            text = result.modeNotes.joinToString("\n"),
            accentColor = colors.textSecondary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TcmScanScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    onScanTcm: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.SCAN_TCM
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val result = diagnosticSnapshot.tcmScan
    val hasData = result != null

    KiviSubpageScaffold(
        title = kiviText("Transmission (TCM)", "Transmisi (TCM)"),
        subtitle = kiviText(
            "Read-only physical CAN scan (7E1 / 18DA18F1)",
            "Pemindaian fisik CAN baca-saja (7E1 / 18DA18F1)"
        ),
        onBack = onBack,
        modifier = modifier
    ) {
        InfoBox(
            text = kiviText(
                "Park vehicle safely (KOEO) before scanning. Strictly read-only (Mode 03/07/0A + Default-Session UDS 19 02). Never sends calibration, routine, or clutch/CVT adaptation resets.",
                "Pastikan kendaraan berhenti/Parkir (KOEO) sebelum memindai. Murni baca-saja (Mode 03/07/0A + UDS 19 02 Default Session), tidak pernah mengirim reset adaptasi CVT/kopling atau perintah tulis."
            ),
            accentColor = colors.textSecondary
        )

        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            noticeTitle = kiviText("TCM Scan Notice", "Pemberitahuan Scan TCM"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an ELM327 CAN adapter to a powered vehicle before scanning TCM.",
                        "Hubungkan adaptor ELM327 CAN ke kendaraan yang aktif sebelum memindai TCM."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                KiviPrimaryButton(
                    text = when {
                        isBusy -> kiviText("Scanning TCM...", "Memindai TCM...")
                        result == null -> kiviText("Scan TCM (Read-Only)", "Pindai TCM (Baca Saja)")
                        else -> kiviText("Rescan TCM", "Pindai Ulang TCM")
                    },
                    onClick = onScanTcm,
                    enabled = !anyBusy,
                    loading = isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = kiviText(
                "Probing physical CAN TCM module and restoring ECM header...",
                "Menghubungi modul TCM fisik CAN dan memulihkan header ECM..."
            ),
            label = "tcmContent"
        ) {
            result?.let { tcm ->
                TcmResultBody(result = tcm)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TcmResultBody(result: TcmScanResult) {
    val colors = KiviTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val statusLabel = when (result.status) {
            TcmScanStatus.RESPONDED -> kiviText("TCM Responded", "TCM Merespons")
            TcmScanStatus.NO_RESPONSE -> kiviText("No TCM Response", "TCM Tidak Merespons")
            TcmScanStatus.UNSUPPORTED_BUS -> kiviText("CAN Required", "Khusus Bus CAN")
        }
        val statusColor = when (result.status) {
            TcmScanStatus.RESPONDED -> if (result.totalCount > 0) colors.danger else colors.success
            TcmScanStatus.NO_RESPONSE -> colors.warning
            TcmScanStatus.UNSUPPORTED_BUS -> colors.textSecondary
        }
        StatusBadge(text = statusLabel, accentColor = statusColor)
        if (result.targetRequestHeader != null && result.expectedResponseHeader != null) {
            StatusBadge(
                text = "${result.targetRequestHeader} -> ${result.expectedResponseHeader}",
                accentColor = colors.accentHighlight
            )
        }
        if (result.status == TcmScanStatus.RESPONDED) {
            StatusBadge(
                text = kiviText("Stored ${result.stored.size}", "Tersimpan ${result.stored.size}"),
                accentColor = colors.textSecondary
            )
            StatusBadge(
                text = kiviText("Pending ${result.pending.size}", "Tertunda ${result.pending.size}"),
                accentColor = colors.textSecondary
            )
            StatusBadge(
                text = kiviText("Perm ${result.permanent.size}", "Permanen ${result.permanent.size}"),
                accentColor = colors.textSecondary
            )
        }
    }

    when (result.status) {
        TcmScanStatus.RESPONDED -> {
            if (result.totalCount == 0) {
                InfoBox(
                    text = kiviText(
                        "Separate TCM (${result.respondingEcus.joinToString(", ")}) responded and reported zero transmission trouble codes.",
                        "Modul TCM terpisah (${result.respondingEcus.joinToString(", ")}) merespons dan melaporkan nol kode kerusakan transmisi."
                    ),
                    accentColor = colors.success
                )
            } else {
                DtcSection(
                    kiviText("TCM Stored DTCs", "DTC TCM Tersimpan"),
                    result.stored,
                    colors.danger
                )
                DtcSection(
                    kiviText("TCM Pending DTCs", "DTC TCM Tertunda"),
                    result.pending,
                    colors.warning
                )
                DtcSection(
                    kiviText("TCM Permanent DTCs", "DTC TCM Permanen"),
                    result.permanent,
                    colors.accentHighlight
                )
            }
        }
        TcmScanStatus.NO_RESPONSE -> {
            InfoBox(
                text = kiviText(
                    "No separate TCM answered on ${result.expectedResponseHeader ?: "CAN"}. On many vehicles TCM data lives inside ECM (7E8), or the vehicle has a manual gearbox, non-standard OEM header, MS-CAN bus, or Security Gateway (SGW).",
                    "TCM terpisah tidak merespons di ${result.expectedResponseHeader ?: "CAN"}. Pada banyak mobil data transmisi menyatu di ECM (7E8), bertransmisi manual, memakai alamat pabrikan non-standar, bus MS-CAN, atau terhalang Security Gateway (SGW)."
                ),
                accentColor = colors.warning
            )
        }
        TcmScanStatus.UNSUPPORTED_BUS -> {
            InfoBox(
                text = kiviText(
                    "Physical TCM scan targets ISO 15765-4 CAN (11-bit 7E1 or 29-bit 18DA18F1). Active bus is non-CAN, so no CAN header probes were sent.",
                    "Scan TCM fisik khusus bus CAN ISO 15765-4 (11-bit 7E1 atau 29-bit 18DA18F1). Bus aktif bukan CAN sehingga probing header tidak dikirim."
                ),
                accentColor = colors.textSecondary
            )
        }
    }

    if (result.modeNotes.isNotEmpty()) {
        InfoBox(
            text = result.modeNotes.joinToString("\n"),
            accentColor = colors.textSecondary
        )
    }
}

@Composable
private fun DtcSection(
    title: String,
    items: List<DtcRecord>,
    badgeColor: Color
) {
    if (items.isEmpty()) return
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = KiviTypography.cardTitle,
            color = colors.textSecondary
        )
        items.forEach { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.code,
                        style = KiviTypography.sectionTitle,
                        color = badgeColor,
                        fontWeight = FontWeight.SemiBold
                    )
                    StatusBadge(
                        text = "ECU ${item.ecuAddress}",
                        accentColor = colors.textSecondary
                    )
                }
                val fallbackScope = if (item.isGeneric) {
                    localizedText(language, "Generic", "Generik")
                } else {
                    localizedText(language, "Manufacturer-specific", "Khusus pabrikan")
                }
                val fallbackDesc = localizedText(
                    language,
                    "${item.subsystem} ($fallbackScope; offline definition unavailable)",
                    "${item.subsystem} ($fallbackScope; definisi offline tidak tersedia)"
                )
                Text(
                    text = item.description ?: fallbackDesc,
                    style = KiviTypography.body,
                    color = colors.textPrimary
                )
                if (item.status == DtcStatus.PERMANENT) {
                    Text(
                        text = kiviText(
                            "Permanent DTCs clear automatically after verified drive cycles, not via Mode 04.",
                            "DTC Permanen hilang otomatis setelah siklus berkendara normal, bukan lewat Mode 04."
                        ),
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun FreezeFrameScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    unitPreferences: UnitPreferences,
    onRefresh: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.FREEZE_FRAME
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val snapshot = diagnosticSnapshot.freezeFrame
    val hasData = snapshot != null

    KiviSubpageScaffold(
        title = "Freeze Frame",
        subtitle = kiviText("Mode 02 captured fault snapshot", "Cuplikan data gangguan Mode 02"),
        onBack = onBack,
        modifier = modifier
    ) {
        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            showProgressSlot = connectionState.isSessionActive,
            noticeTitle = kiviText("Freeze Frame Notice", "Pemberitahuan Freeze Frame"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an ELM327 adapter to read Mode 02 freeze-frame data.",
                        "Hubungkan adaptor ELM327 untuk membaca data freeze-frame Mode 02."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                KiviPrimaryButton(
                    text = if (isBusy) kiviText("Reading...", "Membaca...") else kiviText("Read Freeze Frame", "Baca Freeze Frame"),
                    onClick = onRefresh,
                    enabled = !anyBusy,
                    loading = isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = kiviText(
                "Querying ECU Mode 02 supported PIDs and frame data...",
                "Memeriksa PID Mode 02 dan data cuplikan ECU..."
            ),
            label = "freezeFrameContent"
        ) {
            snapshot?.let { data ->
                FreezeFrameBody(snapshot = data, unitPreferences = unitPreferences, warnColor = colors.warning)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FreezeFrameBody(
    snapshot: FreezeFrameSnapshot,
    unitPreferences: UnitPreferences,
    warnColor: Color
) {
    val colors = KiviTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StatusBadge(
            text = "DTC: ${snapshot.triggerDtc ?: kiviText("None", "Tidak ada")}",
            accentColor = if (snapshot.triggerDtc != null) warnColor else colors.textSecondary
        )
        StatusBadge(
            text = "Frame #${snapshot.frameIndex}",
            accentColor = colors.textSecondary
        )
        StatusBadge(
            text = "ECU ${snapshot.ecuAddress}",
            accentColor = colors.textSecondary
        )
    }

    if (snapshot.readings.isEmpty()) {
        InfoBox(
            text = kiviText(
                "Trigger DTC was recorded, but no additional freeze-frame sensor PIDs were returned.",
                "Kode pemicu tercatat, tetapi ECU tidak mengembalikan PID sensor tambahan."
            ),
            accentColor = colors.textSecondary
        )
    } else {
        snapshot.readings.forEach { reading ->
            val def = PidCatalog.find(reading.pid)
            val (converted, unit) = UnitConverter.convert(
                reading.value,
                reading.unitKind,
                unitPreferences
            )
            val decimals = def?.decimals ?: 1
            val valueText = String.format(Locale.US, "%.${decimals}f", converted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = def?.name ?: "PID 0x${reading.pid.toString(16).uppercase()}",
                        style = KiviTypography.body,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = def?.shortName ?: "PID",
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
                Text(
                    text = "$valueText $unit".trimEnd(),
                    style = KiviTypography.cardTitle,
                    color = colors.accentHighlight,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadinessScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    onSelectCycle: (thisDriveCycle: Boolean) -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.READINESS
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val report = diagnosticSnapshot.readiness
    val hasData = report != null
    var requestedThisCycle by remember(report?.isThisDriveCycle) {
        mutableStateOf(report?.isThisDriveCycle == true)
    }

    KiviSubpageScaffold(
        title = kiviText("Readiness Monitor", "Monitor Kesiapan"),
        subtitle = kiviText("Mode 01 emission monitor completeness", "Kelengkapan monitor emisi Mode 01"),
        onBack = onBack,
        modifier = modifier
    ) {
        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            showProgressSlot = connectionState.isSessionActive,
            noticeTitle = kiviText("Readiness Notice", "Pemberitahuan Kesiapan"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an ELM327 adapter to inspect continuous and non-continuous monitors.",
                        "Hubungkan adaptor ELM327 untuk memeriksa monitor emisi kontinu dan non-kontinu."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (requestedThisCycle) {
                        KiviSecondaryButton(
                            text = kiviText("Since Clear", "Sejak Reset"),
                            onClick = {
                                requestedThisCycle = false
                                onSelectCycle(false)
                            },
                            enabled = !anyBusy,
                            modifier = Modifier.weight(1f)
                        )
                        KiviPrimaryButton(
                            text = kiviText("Drive Cycle", "Siklus Ini"),
                            onClick = {
                                requestedThisCycle = true
                                onSelectCycle(true)
                            },
                            enabled = !anyBusy,
                            loading = isBusy,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        KiviPrimaryButton(
                            text = kiviText("Since Clear", "Sejak Reset"),
                            onClick = {
                                requestedThisCycle = false
                                onSelectCycle(false)
                            },
                            enabled = !anyBusy,
                            loading = isBusy,
                            modifier = Modifier.weight(1f)
                        )
                        KiviSecondaryButton(
                            text = kiviText("Drive Cycle", "Siklus Ini"),
                            onClick = {
                                requestedThisCycle = true
                                onSelectCycle(true)
                            },
                            enabled = !anyBusy,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = kiviText(
                "Reading Mode 01 emission readiness bitmap...",
                "Membaca bitmap kesiapan emisi Mode 01..."
            ),
            label = "readinessContent"
        ) {
            report?.let { ReadinessBody(report = it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadinessBody(
    report: ReadinessReport
) {
    val colors = KiviTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StatusBadge(
            text = kiviText(
                "${report.readyCount}/${report.totalSupportedCount} Ready",
                "${report.readyCount}/${report.totalSupportedCount} Siap"
            ),
            accentColor = colors.accentHighlight
        )
        StatusBadge(
            text = if (report.ignitionType == IgnitionType.COMPRESSION) {
                kiviText("Diesel (Compression)", "Diesel (Kompresi)")
            } else {
                kiviText("Gasoline (Spark)", "Bensin (Busi)")
            },
            accentColor = colors.textSecondary
        )
        StatusBadge(
            text = if (report.milOn) "MIL ON" else "MIL OFF",
            accentColor = if (report.milOn) colors.danger else colors.success
        )
    }

    report.monitors.forEach { monitor ->
        val (label, badgeColor) = when (monitor.state) {
            MonitorState.READY -> kiviText("READY", "SIAP") to colors.success
            MonitorState.INCOMPLETE -> kiviText("INCOMPLETE", "BELUM SELESAI") to colors.warning
            MonitorState.UNSUPPORTED -> "N/A" to colors.textSecondary
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = monitor.name,
                    style = KiviTypography.body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (monitor.isContinuous) {
                        kiviText("Continuous", "Kontinu")
                    } else {
                        kiviText("Non-continuous", "Non-kontinu")
                    },
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
            StatusBadge(text = label, accentColor = badgeColor)
        }
    }
}

@Composable
fun Mode06Screen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    onRefresh: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.MODE06
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val result = diagnosticSnapshot.mode06
    val hasData = result != null

    KiviSubpageScaffold(
        title = kiviText("On-Board Monitors", "Monitor On-Board"),
        subtitle = kiviText("Mode 06 test results & limits", "Hasil & batas uji Mode 06"),
        onBack = onBack,
        modifier = modifier
    ) {
        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            showProgressSlot = connectionState.isSessionActive,
            noticeTitle = kiviText("Mode 06 Notice", "Pemberitahuan Mode 06"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an ELM327 adapter to query CAN Mode 06 monitor limits.",
                        "Hubungkan adaptor ELM327 untuk memeriksa batas uji monitor CAN Mode 06."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                KiviPrimaryButton(
                    text = if (isBusy) kiviText("Querying...", "Memeriksa...") else kiviText("Refresh Mode 06", "Muat Ulang Mode 06"),
                    onClick = onRefresh,
                    enabled = !anyBusy,
                    loading = isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = kiviText(
                "Querying supported Mode 06 MIDs and limits...",
                "Memeriksa daftar MID dan batas Mode 06..."
            ),
            label = "mode06Content"
        ) {
            result?.let { Mode06Body(result = it) }
        }
    }
}

@Composable
private fun Mode06Body(
    result: Mode06Result
) {
    val colors = KiviTheme.colors
    val failCount = result.tests.count { !it.passed }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusBadge(
            text = kiviText("${result.tests.size - failCount} Passed", "${result.tests.size - failCount} Lulus"),
            accentColor = colors.success
        )
        StatusBadge(
            text = kiviText("$failCount Failed", "$failCount Gagal"),
            accentColor = if (failCount > 0) colors.danger else colors.textSecondary
        )
    }

    if (result.tests.isEmpty()) {
        InfoBox(
            text = kiviText(
                "No Mode 06 test records were returned for this vehicle session.",
                "Tidak ada data uji Mode 06 yang dikembalikan oleh kendaraan."
            ),
            accentColor = colors.textSecondary
        )
    } else {
        result.tests.forEach { test ->
            val statusColor = if (test.passed) colors.success else colors.danger
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Small)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Small)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val tidLabel = test.tidName.ifBlank { "TID 0x${test.tid.toString(16).uppercase()}" }
                    Text(
                        text = "${test.midName} ($tidLabel)",
                        style = KiviTypography.body,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    StatusBadge(
                        text = if (test.passed) kiviText("PASS", "LULUS") else kiviText("FAIL", "GAGAL"),
                        accentColor = statusColor
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "${kiviText("Value", "Nilai")}: %.3f %s (Min %.3f | ${kiviText("Max", "Maks")} %.3f)",
                        test.value,
                        test.unit,
                        test.minLimit,
                        test.maxLimit
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
fun Mode05Screen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    onRefresh: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val isBusy = diagnosticSnapshot.busyOperation == DiagnosticOperation.MODE05
    val anyBusy = diagnosticSnapshot.busyOperation != null
    val result = diagnosticSnapshot.mode05
    val hasData = result != null

    KiviSubpageScaffold(
        title = kiviText("O2 Sensor Tests", "Uji Sensor O2"),
        subtitle = kiviText("Mode 05 (non-CAN legacy protocols)", "Mode 05 (protokol lama non-CAN)"),
        onBack = onBack,
        modifier = modifier
    ) {
        DiagnosticActionHeader(
            isBusy = isBusy,
            hasData = hasData,
            showProgressSlot = connectionState.isSessionActive,
            noticeTitle = kiviText("Mode 05 Notice", "Pemberitahuan Mode 05"),
            errorMessage = diagnosticSnapshot.errorMessage,
            onDismissError = onDismissError
        ) {
            if (!connectionState.isSessionActive) {
                HonestStatusBanner(
                    title = kiviText("Adapter not connected", "Adaptor belum terhubung"),
                    message = kiviText(
                        "Connect an ELM327 adapter on ISO 9141 / KWP2000 to inspect Mode 05.",
                        "Hubungkan adaptor ELM327 pada ISO 9141 / KWP2000 untuk memeriksa Mode 05."
                    ),
                    actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onAction = onOpenAdapterSettings
                )
            } else {
                KiviPrimaryButton(
                    text = if (isBusy) kiviText("Checking...", "Memeriksa...") else kiviText("Refresh Mode 05", "Muat Ulang Mode 05"),
                    onClick = onRefresh,
                    enabled = !anyBusy,
                    loading = isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        DiagnosticContentContainer(
            hasData = hasData,
            isBusy = isBusy,
            busyText = kiviText(
                "Querying legacy O2 sensor monitoring tests...",
                "Memeriksa hasil pemantauan sensor O2..."
            ),
            label = "mode05Content"
        ) {
            result?.let { mode05 ->
                mode05.note?.let { note ->
                    InfoBox(text = note, accentColor = colors.warning)
                }
                mode05.tests.forEach { test ->
                    val statusText = when (test.passed) {
                        true -> kiviText("PASS", "LULUS")
                        false -> kiviText("FAIL", "GAGAL")
                        null -> "INFO"
                    }
                    val statusColor = when (test.passed) {
                        true -> colors.success
                        false -> colors.danger
                        null -> colors.textSecondary
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(KiviShapes.Small)
                            .background(colors.surface)
                            .border(1.dp, colors.border, KiviShapes.Small)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Sensor ${test.sensorId}: ${test.label}",
                                style = KiviTypography.body,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            StatusBadge(text = statusText, accentColor = statusColor)
                        }
                        Text(
                            text = String.format(Locale.US, "%.3f %s", test.value, test.unit),
                            style = KiviTypography.cardTitle,
                            color = colors.accentHighlight
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticActionHeader(
    isBusy: Boolean,
    hasData: Boolean,
    noticeTitle: String,
    errorMessage: String?,
    onDismissError: () -> Unit,
    showProgressSlot: Boolean = true,
    actions: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        actions()
        if (showProgressSlot) {
            Spacer(modifier = Modifier.height(6.dp))
            DiagnosticRefreshIndicator(visible = isBusy && hasData)
        }
        DiagnosticNoticeBanner(
            title = noticeTitle,
            errorMessage = errorMessage,
            onDismiss = onDismissError
        )
    }
}

@Composable
private fun DiagnosticRefreshIndicator(visible: Boolean) {
    val colors = KiviTheme.colors
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "diagRefreshAlpha"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(KiviShapes.Pill)
    ) {
        if (alpha > 0.01f) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha },
                color = colors.accentHighlight,
                trackColor = colors.trackInactive
            )
        }
    }
}

@Composable
private fun DiagnosticNoticeBanner(
    title: String,
    errorMessage: String?,
    onDismiss: () -> Unit
) {
    var lastMessage by remember { mutableStateOf(errorMessage.orEmpty()) }
    if (errorMessage != null) {
        lastMessage = errorMessage
    }
    AnimatedVisibility(
        visible = errorMessage != null,
        enter = expandVertically(
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top
        ) + fadeIn(animationSpec = tween(durationMillis = 180)),
        exit = shrinkVertically(
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top
        ) + fadeOut(animationSpec = tween(durationMillis = 120))
    ) {
        HonestStatusBanner(
            title = title,
            message = lastMessage,
            actionLabel = kiviText("Dismiss", "Tutup"),
            onAction = onDismiss,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun DiagnosticContentContainer(
    hasData: Boolean,
    isBusy: Boolean,
    busyText: String,
    label: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val contentAlpha by animateFloatAsState(
        targetValue = if (hasData && isBusy) 0.58f else 1f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "${label}Alpha"
    )
    Crossfade(
        targetState = hasData,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = label
    ) { loaded ->
        if (!loaded) {
            AnimatedVisibility(
                visible = isBusy,
                enter = fadeIn(animationSpec = tween(durationMillis = 180)),
                exit = fadeOut(animationSpec = tween(durationMillis = 120))
            ) {
                BusyStatusRow(text = busyText)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = contentAlpha },
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
private fun BusyStatusRow(text: String) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Small)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Small)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            color = colors.accent,
            strokeWidth = 2.5.dp
        )
        Text(
            text = text,
            style = KiviTypography.body,
            color = colors.textPrimary
        )
    }
}

@Composable
private fun StatusBadge(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    Box(
        modifier = modifier
            .clip(KiviShapes.Small)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Small)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = KiviTypography.caption,
            color = accentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InfoBox(
    text: String,
    accentColor: Color
) {
    val colors = KiviTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Small)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Small)
            .padding(12.dp)
    ) {
        Text(
            text = text,
            style = KiviTypography.body,
            color = accentColor
        )
    }
}

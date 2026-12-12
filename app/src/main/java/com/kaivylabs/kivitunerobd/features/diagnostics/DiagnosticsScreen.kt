package com.kaivylabs.kivitunerobd.features.diagnostics

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaivylabs.kivitunerobd.app.DiagnosticOperation as EngineOperation
import com.kaivylabs.kivitunerobd.app.DiagnosticSnapshot
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.design.components.ConnectionStatusBanner
import com.kaivylabs.kivitunerobd.design.components.HonestStatusBanner
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.stableNavigationBarsPadding
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticReportFormatter
import com.kaivylabs.kivitunerobd.diagnostic.obd.TcmScanStatus
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.navigation.WindowWidthTier

private data class DiagnosticCardSpec(
    val id: String,
    val title: String,
    val description: String,
    val modeLabel: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false
)

@Composable
fun DiagnosticsScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    savedSessionCount: Int,
    isSimulated: Boolean,
    activeVehicle: VehicleProfile?,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    unitPreferences: UnitPreferences,
    widthTier: WindowWidthTier,
    onOpenDtcScan: () -> Unit,
    onClearDtcsAndOpen: () -> Unit,
    onOpenTcmScan: () -> Unit,
    onOpenFreezeFrame: () -> Unit,
    onOpenReadiness: () -> Unit,
    onOpenMode06: () -> Unit,
    onOpenMode05: () -> Unit,
    onOpenHistory: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val language = LocalAppLanguage.current

    var showClearConfirmation by remember { mutableStateOf(false) }

    val dtcModeBadge = activeProfile.dtcModeLabel()
    val clearModeLabel = activeProfile.clearDtcModeLabel()

    val cards = remember(language, activeProfile) {
        listOf(
            DiagnosticCardSpec(
                id = "read_dtc",
                title = localizedText(language, "Read DTCs", "Baca Kode DTC"),
                description = localizedText(
                    language,
                    "Read stored, pending, and permanent trouble codes across responding ECUs",
                    "Baca kode kerusakan tersimpan, tertunda, dan permanen di semua ECU"
                ),
                modeLabel = dtcModeBadge,
                icon = KiviIcons.Search
            ),
            DiagnosticCardSpec(
                id = "clear_dtc",
                title = localizedText(language, "Clear DTCs", "Hapus Kode DTC"),
                description = localizedText(
                    language,
                    "Erase stored and pending trouble codes and reset the MIL",
                    "Hapus kode kerusakan tersimpan dan tertunda serta matikan lampu MIL"
                ),
                modeLabel = clearModeLabel,
                icon = KiviIcons.Trash,
                isDestructive = true
            ),
            DiagnosticCardSpec(
                id = "tcm_scan",
                title = localizedText(language, "Transmission (TCM)", "Transmisi (TCM)"),
                description = localizedText(
                    language,
                    "Read-only physical scan on CAN TCM (7E1/7E9 or 18DA18F1) for transmission faults",
                    "Pemindaian baca-saja modul transmisi CAN TCM (7E1/7E9 atau 18DA18F1)"
                ),
                modeLabel = "CAN 7E1 / UDS Read-Only",
                icon = KiviIcons.Sliders
            ),
            DiagnosticCardSpec(
                id = "freeze_frame",
                title = "Freeze Frame",
                description = localizedText(
                    language,
                    "View sensor snapshot captured when a fault code was stored",
                    "Lihat cuplikan data sensor saat kode kerusakan tercatat"
                ),
                modeLabel = "Mode 02",
                icon = KiviIcons.Snowflake
            ),
            DiagnosticCardSpec(
                id = "readiness",
                title = localizedText(language, "Readiness Monitor", "Monitor Kesiapan"),
                description = localizedText(
                    language,
                    "Check continuous and non-continuous emission monitor readiness",
                    "Periksa kesiapan monitor emisi kontinu dan non-kontinu"
                ),
                modeLabel = "Mode 01 (PID 0101)",
                icon = KiviIcons.ListChecks
            ),
            DiagnosticCardSpec(
                id = "on_board_monitor",
                title = localizedText(language, "On-Board Monitor", "Monitor On-Board"),
                description = localizedText(
                    language,
                    "Inspect CAN on-board monitor test limits and results",
                    "Periksa hasil uji batas monitor on-board CAN"
                ),
                modeLabel = "Mode 06",
                icon = KiviIcons.Activity
            ),
            DiagnosticCardSpec(
                id = "o2_test",
                title = localizedText(language, "O2 Sensor Test", "Uji Sensor O2"),
                description = localizedText(
                    language,
                    "Oxygen sensor monitoring test results (non-CAN legacy protocols)",
                    "Hasil pemantauan sensor oksigen (protokol lama non-CAN)"
                ),
                modeLabel = "Mode 05",
                icon = KiviIcons.Gauge
            ),
            DiagnosticCardSpec(
                id = "scan_history",
                title = localizedText(language, "Scan History", "Riwayat Scan"),
                description = localizedText(
                    language,
                    "Browse saved diagnostic session reports, DTC history, and CSV logs",
                    "Jelajahi laporan diagnostik tersimpan, riwayat DTC, dan log CSV"
                ),
                modeLabel = localizedText(language, "Local SQLite", "SQLite Lokal"),
                icon = KiviIcons.FileText
            )
        )
    }

    val hasReportData = diagnosticSnapshot.dtcScan != null ||
        diagnosticSnapshot.tcmScan != null ||
        diagnosticSnapshot.readiness != null ||
        diagnosticSnapshot.freezeFrame != null ||
        diagnosticSnapshot.mode06 != null ||
        diagnosticSnapshot.mode05 != null ||
        diagnosticSnapshot.vehicleInfo != null

    fun summaryFor(id: String): String? = when (id) {
        "read_dtc" -> diagnosticSnapshot.dtcScan?.let {
            localizedText(
                language,
                "${it.stored.size} stored | ${it.pending.size} pending | ${it.permanent.size} permanent",
                "${it.stored.size} tersimpan | ${it.pending.size} tertunda | ${it.permanent.size} permanen"
            )
        }
        "clear_dtc" -> diagnosticSnapshot.lastClear?.let {
            localizedText(
                language,
                "$clearModeLabel verified on ${it.respondingEcus.size} ECU(s)",
                "$clearModeLabel diverifikasi pada ${it.respondingEcus.size} ECU"
            )
        }
        "tcm_scan" -> diagnosticSnapshot.tcmScan?.let { tcm ->
            when (tcm.status) {
                TcmScanStatus.RESPONDED -> localizedText(
                    language,
                    "TCM: ${tcm.stored.size} stored | ${tcm.pending.size} pending | ${tcm.permanent.size} permanent",
                    "TCM: ${tcm.stored.size} tersimpan | ${tcm.pending.size} tertunda | ${tcm.permanent.size} permanen"
                )
                TcmScanStatus.NO_RESPONSE -> localizedText(
                    language,
                    "No separate TCM response (${tcm.expectedResponseHeader ?: "7E9"})",
                    "Tidak ada respons TCM terpisah (${tcm.expectedResponseHeader ?: "7E9"})"
                )
                TcmScanStatus.UNSUPPORTED_BUS -> localizedText(
                    language,
                    "Requires CAN bus (11-bit / 29-bit)",
                    "Memerlukan bus CAN (11-bit / 29-bit)"
                )
            }
        }
        "freeze_frame" -> diagnosticSnapshot.freezeFrame?.let {
            localizedText(
                language,
                "Trigger ${it.triggerDtc ?: "None"} | ${it.readings.size} reading(s)",
                "Pemicu ${it.triggerDtc ?: "Tidak ada"} | ${it.readings.size} pembacaan"
            )
        }
        "readiness" -> diagnosticSnapshot.readiness?.let {
            localizedText(
                language,
                "${it.readyCount}/${it.totalSupportedCount} ready (${if (it.isThisDriveCycle) "0141" else "0101"})",
                "${it.readyCount}/${it.totalSupportedCount} siap (${if (it.isThisDriveCycle) "0141" else "0101"})"
            )
        }
        "on_board_monitor" -> diagnosticSnapshot.mode06?.let {
            val failed = it.tests.count { t -> !t.passed }
            localizedText(
                language,
                "${it.tests.size} test(s) ($failed failed)",
                "${it.tests.size} uji ($failed gagal)"
            )
        }
        "o2_test" -> diagnosticSnapshot.mode05?.let {
            if (it.tests.isEmpty()) {
                localizedText(language, "Checked (non-CAN legacy only)", "Diperiksa (khusus non-CAN lama)")
            } else {
                localizedText(language, "${it.tests.size} result(s)", "${it.tests.size} hasil")
            }
        }
        "scan_history" -> localizedText(
            language,
            "$savedSessionCount saved session(s)",
            "$savedSessionCount sesi tersimpan"
        )
        else -> null
    }

    fun handleCardClick(card: DiagnosticCardSpec) {
        when (card.id) {
            "read_dtc" -> onOpenDtcScan()
            "clear_dtc" -> showClearConfirmation = true
            "tcm_scan" -> onOpenTcmScan()
            "freeze_frame" -> onOpenFreezeFrame()
            "readiness" -> onOpenReadiness()
            "on_board_monitor" -> onOpenMode06()
            "o2_test" -> onOpenMode05()
            "scan_history" -> onOpenHistory()
        }
    }

    fun shareCurrentReport() {
        val protocolLabel = (connectionState as? ConnectionState.SessionReady)?.protocolName
            ?: activeVehicle?.protocol
        val reportText = DiagnosticReportFormatter.format(
            vehicle = activeVehicle,
            protocolName = protocolLabel,
            isSimulated = isSimulated,
            dtcResult = diagnosticSnapshot.dtcScan,
            readiness = diagnosticSnapshot.readiness,
            freezeFrame = diagnosticSnapshot.freezeFrame,
            vehicleInfo = diagnosticSnapshot.vehicleInfo,
            mode06 = diagnosticSnapshot.mode06,
            mode05 = diagnosticSnapshot.mode05,
            unitPreferences = unitPreferences,
            generatedAtMs = System.currentTimeMillis(),
            vehicleProfile = activeProfile,
            tcmResult = diagnosticSnapshot.tcmScan
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, localizedText(language, "kiviTunerOBD Diagnostic Report", "Laporan Diagnostik kiviTunerOBD"))
            putExtra(Intent.EXTRA_TEXT, reportText)
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(
                    shareIntent,
                    localizedText(language, "Share Diagnostic Report", "Bagikan Laporan Diagnostik")
                )
            )
        }
    }

    val useTwoColumns = widthTier != WindowWidthTier.COMPACT

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (widthTier == WindowWidthTier.EXPANDED) 24.dp else 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (hasReportData) {
            KiviSecondaryButton(
                text = kiviText("Share Report", "Bagikan Laporan"),
                onClick = ::shareCurrentReport,
                compact = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!connectionState.isSessionActive) {
            ConnectionStatusBanner(
                connectionState = connectionState,
                disconnectedTitle = kiviText("ECU session not active", "Sesi ECU belum aktif"),
                disconnectedMessage = kiviText(
                    "Connect an adapter and verify vehicle bus communication before running Mode 01 to 0A operations.",
                    "Hubungkan adaptor dan pastikan komunikasi bus kendaraan aktif sebelum menjalankan diagnostik Mode 01 hingga 0A."
                ),
                actionLabel = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                onAction = onOpenAdapterSettings
            )
        }

        diagnosticSnapshot.errorMessage?.let { err ->
            HonestStatusBanner(
                title = kiviText("Diagnostic request notice", "Pemberitahuan Diagnostik"),
                message = err,
                actionLabel = kiviText("Dismiss", "Tutup"),
                onAction = onDismissError
            )
        }

        if (useTwoColumns) {
            cards.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { card ->
                        DiagnosticActionCard(
                            card = card,
                            statusSummary = summaryFor(card.id),
                            isRunning = isCardBusy(card.id, diagnosticSnapshot.busyOperation),
                            sessionActive = connectionState.isSessionActive,
                            onClick = { handleCardClick(card) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        } else {
            cards.forEach { card ->
                DiagnosticActionCard(
                    card = card,
                    statusSummary = summaryFor(card.id),
                    isRunning = isCardBusy(card.id, diagnosticSnapshot.busyOperation),
                    sessionActive = connectionState.isSessionActive,
                    onClick = { handleCardClick(card) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(
            modifier = Modifier
                .stableNavigationBarsPadding()
                .height(92.dp)
        )
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(kiviText("Clear Trouble Codes?", "Hapus Kode Kerusakan?"), style = KiviTypography.sectionTitle)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        kiviText(
                            "Sending $clearModeLabel (${activeProfile.localizedTitle(language)}) erases stored and pending DTCs and clears fault memory.",
                            "Mengirim $clearModeLabel (${activeProfile.localizedTitle(language)}) akan menghapus DTC tersimpan dan tertunda pada memori ECU."
                        ),
                        style = KiviTypography.body
                    )
                    Text(
                        kiviText(
                            "Permanent DTCs (Mode 0A) cannot be erased by scan tools; the ECU clears them after verified repairs.",
                            "DTC Permanen (Mode 0A) tidak dapat dihapus paksa oleh alat scan; ECU akan menghapusnya otomatis setelah perbaikan terverifikasi."
                        ),
                        style = KiviTypography.caption
                    )
                    if (!connectionState.isSessionActive) {
                        Text(
                            kiviText(
                                "Current status: Disconnected. Connect to the vehicle ECU before clearing codes.",
                                "Status saat ini: Terputus. Hubungkan ke ECU kendaraan sebelum menghapus kode."
                            ),
                            style = KiviTypography.body,
                            color = colors.warning
                        )
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KiviSecondaryButton(
                        text = kiviText("Cancel", "Batal"),
                        onClick = { showClearConfirmation = false },
                        modifier = Modifier.weight(1f)
                    )
                    if (connectionState.isSessionActive) {
                        KiviDangerButton(
                            text = kiviText("Confirm Clear", "Konfirmasi Hapus"),
                            onClick = {
                                showClearConfirmation = false
                                onClearDtcsAndOpen()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        KiviPrimaryButton(
                            text = kiviText("Open Settings", "Buka Pengaturan"),
                            onClick = {
                                showClearConfirmation = false
                                onOpenAdapterSettings()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        )
    }
}

private fun isCardBusy(cardId: String, busy: EngineOperation?): Boolean = when (cardId) {
    "read_dtc" -> busy == EngineOperation.SCAN_DTCS
    "clear_dtc" -> busy == EngineOperation.CLEAR_DTCS
    "freeze_frame" -> busy == EngineOperation.FREEZE_FRAME
    "readiness" -> busy == EngineOperation.READINESS
    "on_board_monitor" -> busy == EngineOperation.MODE06
    "o2_test" -> busy == EngineOperation.MODE05
    else -> false
}

@Composable
private fun DiagnosticActionCard(
    card: DiagnosticCardSpec,
    statusSummary: String?,
    isRunning: Boolean,
    sessionActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 68.dp)
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(KiviShapes.Small)
                .background(colors.surfaceSecondary),
            contentAlignment = Alignment.Center
        ) {
            if (isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = colors.accentHighlight,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    imageVector = card.icon,
                    contentDescription = null,
                    tint = if (card.isDestructive) colors.danger else colors.accentHighlight,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = card.title,
                    style = KiviTypography.cardTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = card.modeLabel,
                    style = KiviTypography.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = card.description,
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (statusSummary != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusSummary,
                    style = KiviTypography.caption,
                    color = colors.accentHighlight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (!sessionActive && card.id != "scan_history") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = kiviText("Unavailable while disconnected", "Tidak tersedia saat terputus"),
                    style = KiviTypography.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Icon(
            imageVector = KiviIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp)
        )
    }
}

package com.kaivylabs.kivitunerobd.features.vehicle

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.app.DiagnosticOperation
import com.kaivylabs.kivitunerobd.app.DiagnosticSnapshot
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.core.model.VinValidator
import com.kaivylabs.kivitunerobd.design.components.HonestStatusBanner
import com.kaivylabs.kivitunerobd.design.components.KiviDangerOutlineButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.components.KiviTextField
import com.kaivylabs.kivitunerobd.design.components.stableNavigationBarsPadding
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile

@Composable
fun VehicleScreen(
    connectionState: ConnectionState,
    diagnosticSnapshot: DiagnosticSnapshot,
    vehicles: List<VehicleProfile>,
    activeVehicleId: String?,
    onOpenAddVehicle: () -> Unit,
    onOpenEditVehicle: (String) -> Unit,
    onSelectVehicle: (String) -> Unit,
    onDeleteVehicle: (String) -> Unit,
    onReadVehicleInfo: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAdapterSettings: () -> Unit,
    modifier: Modifier = Modifier,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    val activeVehicle = vehicles.firstOrNull { it.id == activeVehicleId }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (vehicles.isEmpty()) {
            HonestStatusBanner(
                title = kiviText("No vehicles saved", "Belum ada kendaraan tersimpan"),
                message = kiviText(
                    "Add a vehicle profile manually or connect to an ECU to read VIN (Mode 0902), Calibration ID, CVN, and supported PIDs.",
                    "Tambahkan profil kendaraan secara manual atau hubungkan ke ECU untuk membaca VIN (Mode 0902), Calibration ID, CVN, dan PID didukung."
                ),
                actionLabel = kiviText("Add Vehicle", "Tambah Kendaraan"),
                onAction = onOpenAddVehicle
            )
        } else {
            KiviPrimaryButton(
                text = kiviText("Add Vehicle", "Tambah Kendaraan"),
                onClick = onOpenAddVehicle,
                compact = true,
                modifier = Modifier.fillMaxWidth()
            )
            vehicles.forEach { profile ->
                val isSelected = profile.id == activeVehicleId
                VehicleProfileCard(
                    profile = profile,
                    isSelected = isSelected,
                    onSelect = { onSelectVehicle(profile.id) },
                    onEdit = { onOpenEditVehicle(profile.id) },
                    onDelete = { onDeleteVehicle(profile.id) }
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Medium)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Medium)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val info = diagnosticSnapshot.vehicleInfo
            val sessionProtocol = (connectionState as? ConnectionState.SessionReady)?.protocolName
            val vinText = info?.vin ?: activeVehicle?.vin ?: "--"
            val protocolText = activeVehicle?.protocol
                ?: sessionProtocol
                ?: activeVehicle?.protocolProfileId?.let { VehicleProtocolProfile.fromId(it).localizedTitle(language) }
                ?: activeProfile.localizedTitle(language)
            val calIdText = info?.summaryCalibrationId ?: activeVehicle?.calibrationId ?: "--"
            val cvnText = info?.summaryCvn ?: activeVehicle?.cvn ?: "--"
            val ecuNameText = info?.ecuNames?.firstOrNull()?.values?.firstOrNull() ?: "--"
            val decodedVin = vinText.takeIf { it != "--" }?.let { VinValidator.decode(it) }
            val vinMetaText = decodedVin?.let { meta ->
                listOfNotNull(
                    meta.manufacturer ?: meta.region,
                    meta.modelYear?.toString()
                ).joinToString(" | ")
            }
            val obdStandardText = info?.obdStandard ?: "--"
            val fuelTypeText = info?.fuelType ?: "--"
            val iptText = info?.iptCounters?.takeIf { it.isNotEmpty() }
                ?.take(6)
                ?.joinToString(" | ") { "${it.label} ${it.count}" }

            val vinFieldLabel = if (
                activeProfile == VehicleProtocolProfile.UDS_EV_ZEVON_UDS ||
                activeProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
            ) {
                "VIN (UDS 22F190)"
            } else {
                "VIN (Mode 0902)"
            }
            Text(
                text = kiviText("ECU Identity & Protocol", "Identitas ECU & Protokol"),
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary
            )
            IdentityRow(vinFieldLabel, vinText)
            if (!vinMetaText.isNullOrBlank()) {
                IdentityRow(kiviText("Decoded VIN Identity", "Identitas VIN"), vinMetaText)
            }
            IdentityRow(kiviText("OBD Protocol", "Protokol OBD"), protocolText)
            IdentityRow(kiviText("OBD Standard (011C)", "Standar OBD (011C)"), obdStandardText)
            IdentityRow(kiviText("Fuel Type (0151)", "Bahan Bakar (0151)"), fuelTypeText)
            IdentityRow("Calibration ID (0904)", calIdText)
            IdentityRow("CVN (0906)", cvnText)
            IdentityRow(kiviText("ECU Name (090A)", "Nama ECU (090A)"), ecuNameText)
            if (!iptText.isNullOrBlank()) {
                IdentityRow(kiviText("In-Use Tracking (IPT)", "Pelacakan Penggunaan (IPT)"), iptText)
            }
            IdentityRow(
                kiviText("Supported PIDs", "PID Didukung"),
                activeVehicle?.supportedPidCount?.toString() ?: "--"
            )

            diagnosticSnapshot.errorMessage?.let { err ->
                HonestStatusBanner(
                    title = kiviText("ECU read notice", "Pemberitahuan Baca ECU"),
                    message = err,
                    actionLabel = kiviText("Dismiss", "Tutup"),
                    onAction = onDismissError
                )
            }

            if (connectionState.isSessionActive) {
                val isUdsProfile = activeProfile == VehicleProtocolProfile.UDS_EV_ZEVON_UDS ||
                    activeProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
                val isReading = diagnosticSnapshot.busyOperation == DiagnosticOperation.VEHICLE_INFO
                Spacer(modifier = Modifier.height(4.dp))
                KiviPrimaryButton(
                    text = if (isReading) {
                        kiviText("Reading ECU Info...", "Membaca Info ECU...")
                    } else if (isUdsProfile) {
                        kiviText("Read ECU Info (UDS / 09)", "Baca Info ECU (UDS / 09)")
                    } else {
                        kiviText("Read ECU Info (09)", "Baca Info ECU (09)")
                    },
                    onClick = onReadVehicleInfo,
                    enabled = diagnosticSnapshot.busyOperation == null,
                    loading = isReading,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                KiviSecondaryButton(
                    text = kiviText("Adapter Settings", "Pengaturan Adaptor"),
                    onClick = onOpenAdapterSettings,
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
}

@Composable
private fun VehicleProfileCard(
    profile: VehicleProfile,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) colors.accent else colors.border,
                shape = KiviShapes.Medium
            )
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = profile.displayName,
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(KiviShapes.Pill)
                    .background(if (isSelected) colors.activeCapsule else colors.surfaceSecondary)
                    .border(
                        width = 1.dp,
                        color = if (isSelected) colors.accent else colors.border,
                        shape = KiviShapes.Pill
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = if (isSelected) kiviText("Active", "Aktif") else kiviText("Select", "Pilih"),
                    style = KiviTypography.caption,
                    color = if (isSelected) colors.accentHighlight else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if (profile.engineInfo.isNotBlank()) {
            Text(
                text = kiviText("Engine: ${profile.engineInfo}", "Mesin: ${profile.engineInfo}"),
                style = KiviTypography.body,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!profile.vin.isNullOrBlank()) {
            Text(
                text = "VIN: ${profile.vin}",
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!profile.protocolProfileId.isNullOrBlank()) {
            val lang = LocalAppLanguage.current
            Text(
                text = kiviText(
                    "Protocol: ${VehicleProtocolProfile.fromId(profile.protocolProfileId).localizedTitle(lang)}",
                    "Protokol: ${VehicleProtocolProfile.fromId(profile.protocolProfileId).localizedTitle(lang)}"
                ),
                style = KiviTypography.caption,
                color = colors.accentHighlight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
        ) {
            KiviSecondaryButton(
                text = kiviText("Edit", "Ubah"),
                onClick = onEdit,
                modifier = Modifier.weight(1f)
            )
            KiviDangerOutlineButton(
                text = kiviText("Remove", "Hapus"),
                onClick = onDelete,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun IdentityRow(label: String, value: String) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = KiviTypography.caption,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = KiviTypography.telemetryCompact,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun VehicleEditorScreen(
    initial: VehicleProfile?,
    onBack: () -> Unit,
    onSave: (String, String, Int?, String, String?, String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    var manufacturer by remember(initial?.id) { mutableStateOf(initial?.manufacturer.orEmpty()) }
    var model by remember(initial?.id) { mutableStateOf(initial?.model.orEmpty()) }
    var yearText by remember(initial?.id) { mutableStateOf(initial?.modelYear?.toString().orEmpty()) }
    var engineInfo by remember(initial?.id) { mutableStateOf(initial?.engineInfo.orEmpty()) }
    var vinText by remember(initial?.id) { mutableStateOf(initial?.vin.orEmpty()) }
    var selectedProfileId by remember(initial?.id) {
        mutableStateOf(initial?.protocolProfileId ?: VehicleProtocolProfile.OBD2_AUTO.id)
    }
    var validationError by remember(initial?.id) { mutableStateOf<String?>(null) }
    var isSaved by remember(initial?.id) { mutableStateOf(false) }

    KiviSubpageScaffold(
        title = if (initial == null) kiviText("Add Vehicle", "Tambah Kendaraan") else kiviText("Edit Vehicle", "Ubah Kendaraan"),
        subtitle = kiviText("Save local vehicle profile and VIN identity", "Simpan profil kendaraan lokal & identitas VIN"),
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Medium)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = kiviText("Vehicle Identity", "Identitas Kendaraan"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            KiviTextField(
                value = manufacturer,
                onValueChange = { manufacturer = it; validationError = null },
                label = kiviText("Manufacturer", "Merek / Pabrikan"),
                placeholder = kiviText("e.g. Toyota, Opel, Honda, Hyundai", "mis. Toyota, Opel, Daihatsu, Wuling"),
                singleLine = true
            )
            KiviTextField(
                value = model,
                onValueChange = { model = it; validationError = null },
                label = "Model",
                placeholder = kiviText("e.g. Avanza, Blazer, Civic, Ioniq 5", "mis. Avanza, Blazer, Brio, Ioniq 5"),
                singleLine = true
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KiviTextField(
                    value = yearText,
                    onValueChange = { yearText = it.filter(Char::isDigit).take(4); validationError = null },
                    label = kiviText("Year (optional)", "Tahun (opsional)"),
                    placeholder = "2008",
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.44f)
                )
                KiviTextField(
                    value = engineInfo,
                    onValueChange = { engineInfo = it },
                    label = kiviText("Engine (optional)", "Mesin (opsional)"),
                    placeholder = kiviText("e.g. K3-VE / 2.2L", "mis. K3-VE / 2.2 SOHC"),
                    singleLine = true,
                    modifier = Modifier.weight(0.56f)
                )
            }
            KiviTextField(
                value = vinText,
                onValueChange = { vinText = it.uppercase().take(17); validationError = null },
                label = kiviText("17-Character VIN (optional)", "Nomor Rangka / VIN 17 Karakter (opsional)"),
                placeholder = "MHF...",
                singleLine = true
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Medium)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = kiviText("Default Diagnostic Protocol", "Protokol Diagnostik Bawaan"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            ProtocolGroup.entries.forEach { group ->
                Text(
                    text = group.localizedLabel(language),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                VehicleProtocolProfile.entries.filter { it.group == group }.forEach { prof ->
                    val active = selectedProfileId == prof.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 46.dp)
                            .clip(KiviShapes.Small)
                            .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                            .border(1.dp, if (active) colors.accent else colors.border, KiviShapes.Small)
                            .clickable(role = Role.RadioButton) { selectedProfileId = prof.id }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = prof.localizedTitle(language),
                            style = KiviTypography.body.copy(fontSize = 13.sp),
                            color = if (active) colors.navActiveText else colors.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (active) kiviText("Active", "Aktif") else prof.requiredAdapterBadge(language),
                                style = KiviTypography.caption.copy(
                                    fontSize = 10.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (active) colors.accentHighlight else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
        validationError?.let { err ->
            Text(err, style = KiviTypography.caption, color = colors.danger)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            KiviSecondaryButton(
                text = kiviText("Cancel", "Batal"),
                onClick = onBack,
                modifier = Modifier.weight(1f)
            )
            KiviPrimaryButton(
                text = kiviText("Save Vehicle", "Simpan Kendaraan"),
                onClick = {
                    val trimmedMfr = manufacturer.trim()
                    val trimmedModel = model.trim()
                    val parsedYear = yearText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                    val normalizedVin = VinValidator.normalize(vinText)
                    when {
                        trimmedMfr.isEmpty() || trimmedModel.isEmpty() -> {
                            validationError = localizedText(
                                language,
                                "Manufacturer and model are required.",
                                "Merek dan model wajib diisi."
                            )
                        }
                        yearText.isNotBlank() && (parsedYear == null || parsedYear !in 1980..2035) -> {
                            validationError = localizedText(
                                language,
                                "Enter a valid model year between 1980 and 2035.",
                                "Masukkan tahun yang valid antara 1980 hingga 2035."
                            )
                        }
                        normalizedVin.isNotEmpty() && !VinValidator.isValid(normalizedVin) -> {
                            validationError = localizedText(
                                language,
                                "VIN must be 17 characters (A-Z, 0-9, excluding I, O, Q).",
                                "VIN harus 17 karakter (A-Z, 0-9, tanpa huruf I, O, Q)."
                            )
                        }
                        else -> {
                            isSaved = true
                            onSave(
                                trimmedMfr,
                                trimmedModel,
                                parsedYear,
                                engineInfo.trim(),
                                normalizedVin.ifEmpty { null },
                                selectedProfileId
                            )
                        }
                    }
                },
                enabled = !isSaved,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

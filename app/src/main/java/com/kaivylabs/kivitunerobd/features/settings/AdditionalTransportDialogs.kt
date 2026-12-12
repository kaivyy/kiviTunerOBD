package com.kaivylabs.kivitunerobd.features.settings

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviDangerOutlineButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.components.KiviTextField
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedBadgeLabel
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterInitReport
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipVehicleAnnouncement
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.UsbOtgSettings
import com.kaivylabs.kivitunerobd.transport.WifiEndpointSettings
import com.kaivylabs.kivitunerobd.transport.usb.UsbOtgScanner
import com.kaivylabs.kivitunerobd.transport.usb.UsbSerialDeviceInfo
import com.kaivylabs.kivitunerobd.transport.wifi.WifiEndpointValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun UsbOtgScreen(
    connectionCoordinator: ConnectionCoordinator,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    usbSettings: UsbOtgSettings = UsbOtgSettings.defaultForProfile(activeProfile),
    onUpdateUsbSettings: (UsbOtgSettings) -> Unit = {},
    onConnect: (ConnectionTarget, VehicleProtocolProfile) -> Deferred<ObdOutcome<AdapterInitReport>>,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val scanner = remember(context) { UsbOtgScanner(context) }

    val connectionState by connectionCoordinator.connectionState.collectAsStateWithLifecycle()
    var devices by remember { mutableStateOf(scanner.scanDevices()) }
    val rawMode = usbSettings.rawMode
    val rawProfileChoice = usbSettings.rawProfile
    val selectedBaud = usbSettings.preferredBaud
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val baudChoices: List<Pair<String, Int?>> = remember {
        listOf(
            "Auto" to null,
            "8192" to 8192,
            "10400" to 10400,
            "9600" to 9600,
            "38400" to 38400,
            "115200" to 115200,
            "500000" to 500000
        )
    }

    fun connectUsbDevice(info: UsbSerialDeviceInfo) {
        scope.launch {
            isBusy = true
            try {
                statusMessage = if (info.hasPermission) {
                    localizedText(language, "Opening ${info.displayName}...", "Membuka ${info.displayName}...")
                } else {
                    localizedText(language, "Requesting USB permission...", "Meminta izin USB...")
                }
                val granted = if (info.hasPermission) true else scanner.requestPermission(info.deviceId)
                devices = scanner.scanDevices()
                if (!granted) {
                    statusMessage = localizedText(
                        language,
                        "USB permission was not granted.",
                        "Izin USB tidak diberikan."
                    )
                    return@launch
                }
                val chosenProfile = when {
                    rawMode -> rawProfileChoice
                    activeProfile.transportMode == ProtocolTransportMode.ELM327 -> activeProfile
                    else -> VehicleProtocolProfile.OBD2_AUTO
                }
                val effectiveBaud = selectedBaud ?: if (rawMode) chosenProfile.defaultBaud else null
                statusMessage = localizedText(
                    language,
                    "Connecting (${effectiveBaud?.toString() ?: "Auto-baud ATI"})...",
                    "Menghubungkan (${effectiveBaud?.toString() ?: "Auto-baud ATI"})..."
                )
                val outcome = try {
                    onConnect(
                        ConnectionTarget.UsbSerial(
                            name = info.displayName,
                            deviceId = info.deviceId,
                            vendorId = info.vendorId,
                            productId = info.productId,
                            chipFamily = info.chipFamily,
                            preferredBaud = effectiveBaud,
                            rawMode = rawMode,
                            rawProtocol = if (rawMode) rawProfileChoice else null
                        ),
                        chosenProfile
                    ).await()
                } catch (e: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                    statusMessage = localizedText(language, "Connection cancelled.", "Koneksi dibatalkan.")
                    return@launch
                }
                statusMessage = when (outcome) {
                    is ObdOutcome.Success -> localizedText(
                        language,
                        "Connected (${outcome.value.protocolDescription ?: outcome.value.protocol.displayName})",
                        "Terhubung (${outcome.value.protocolDescription ?: outcome.value.protocol.displayName})"
                    )
                    is ObdOutcome.TransportFailure -> localizedText(
                        language,
                        "USB failed: ${outcome.reason}",
                        "USB gagal: ${outcome.reason}"
                    )
                    else -> localizedText(
                        language,
                        "Adapter connected; check Connection Diagnostics for bus details.",
                        "Adaptor terhubung; periksa Diagnostik Koneksi untuk detail bus."
                    )
                }
            } finally {
                isBusy = false
            }
        }
    }

    KiviSubpageScaffold(
        title = "USB OTG Serial",
        subtitle = "Status: ${connectionState.localizedBadgeLabel(language)}",
        onBack = onBack,
        modifier = modifier
    ) {
        Text(
            text = kiviText(
                "Supports FTDI, CP210x, CH340/CH341, PL2303, and CDC-ACM USB cables via Android USB Host.",
                "Mendukung kabel USB FTDI, CP210x, CH340/CH341, PL2303, dan CDC-ACM lewat Android USB Host."
            ),
            style = KiviTypography.body,
            color = colors.textSecondary
        )

        TransportErrorNotice(connectionState)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KiviSecondaryButton(
                text = kiviText("Refresh Devices (${devices.size})", "Muat Ulang (${devices.size})"),
                onClick = { devices = scanner.scanDevices() },
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            )
            if (connectionState != ConnectionState.Disconnected) {
                KiviDangerOutlineButton(
                    text = if (connectionState is ConnectionState.Error) {
                        kiviText("Clear Error Status", "Reset Status Gagal")
                    } else {
                        kiviText("Disconnect", "Putuskan")
                    },
                    onClick = onDisconnect,
                    modifier = Modifier.weight(1f)
                )
            }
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
                text = kiviText("USB Protocol Mode", "Mode Protokol USB"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSecondary)
                    .border(1.dp, colors.border, CircleShape)
                    .padding(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        false to "ELM327 USB",
                        true to "Raw FTDI"
                    ).forEach { (isRaw, title) ->
                        val active = rawMode == isRaw
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                                .border(
                                    width = if (active) 1.dp else 0.dp,
                                    color = if (active) colors.accent else colors.surfaceSecondary,
                                    shape = CircleShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    if (rawMode != isRaw) {
                                        onUpdateUsbSettings(
                                            usbSettings.copy(
                                                rawMode = isRaw,
                                                preferredBaud = if (isRaw) rawProfileChoice.defaultBaud else null
                                            )
                                        )
                                    }
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = title,
                                style = KiviTypography.caption.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (active) colors.navActiveText else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (rawMode) {
                listOf(
                    Triple(
                        VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER,
                        kiviText("Opel Blazer / GM ALDL", "Opel Blazer / GM ALDL"),
                        "8192 baud | Delco OBD-I / .adx"
                    ),
                    Triple(
                        VehicleProtocolProfile.RAW_KLINE_DIRECT,
                        kiviText("Direct USB K-Line", "USB K-Line Langsung"),
                        "10400 baud | ISO-14230 & Honda PGM-FI"
                    )
                ).forEach { (prof, title, subtitle) ->
                    val active = rawProfileChoice == prof
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clip(KiviShapes.Small)
                            .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                            .border(1.dp, if (active) colors.accent else colors.border, KiviShapes.Small)
                            .clickable(role = Role.RadioButton) {
                                if (rawProfileChoice != prof || !rawMode) {
                                    onUpdateUsbSettings(
                                        usbSettings.copy(
                                            rawMode = true,
                                            rawProfile = prof,
                                            preferredBaud = prof.defaultBaud
                                        )
                                    )
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = title,
                                style = KiviTypography.cardTitle.copy(fontSize = 13.5.sp),
                                color = if (active) colors.navActiveText else colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                style = KiviTypography.caption,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (active) {
                            Text(
                                text = kiviText("Active", "Aktif"),
                                style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentHighlight,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Medium)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = kiviText("Baud Rate", "Laju Baud"),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            baudChoices.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { (label, baud) ->
                        val active = selectedBaud == baud
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(CircleShape)
                                .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                                .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                                .clickable(role = Role.RadioButton) {
                                    onUpdateUsbSettings(usbSettings.copy(preferredBaud = baud))
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = KiviTypography.caption.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (active) colors.navActiveText else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            val baudHint = when {
                selectedBaud == null && rawMode -> {
                    val autoBaud = rawProfileChoice.defaultBaud ?: 10400
                    kiviText(
                        "Active: Auto ($autoBaud bps for ${rawProfileChoice.localizedTitle(language)})",
                        "Aktif: Otomatis ($autoBaud bps untuk ${rawProfileChoice.localizedTitle(language)})"
                    )
                }
                selectedBaud == null -> kiviText("Active: Auto-baud ATI scan", "Aktif: Auto-baud ATI otomatis")
                selectedBaud == 8192 -> kiviText("Active: 8192 bps (GM ALDL OBD-I)", "Aktif: 8192 bps (GM ALDL OBD-I)")
                selectedBaud == 10400 -> kiviText("Active: 10400 bps (ISO 9141 / KWP2000)", "Aktif: 10400 bps (ISO 9141 / KWP2000)")
                else -> kiviText("Active: $selectedBaud bps", "Aktif: $selectedBaud bps")
            }
            Text(
                text = baudHint,
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }

        if (devices.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(KiviShapes.Medium)
                    .background(colors.surface)
                    .border(1.dp, colors.border, KiviShapes.Medium)
                    .padding(14.dp)
            ) {
                Text(
                    text = kiviText(
                        "No supported USB serial adapters detected. Attach a USB-to-OBD adapter with an OTG cable and tap Refresh Devices.",
                        "Adaptor serial USB tidak terdeteksi. Pasang kabel USB-OBD dengan adaptor OTG lalu ketuk Muat Ulang."
                    ),
                    style = KiviTypography.body,
                    color = colors.textSecondary
                )
            }
        } else {
            devices.forEach { info ->
                val permText = if (info.hasPermission) {
                    kiviText("Permitted", "Diizinkan")
                } else {
                    kiviText("Permission needed", "Perlu izin")
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Medium)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(info.displayName, style = KiviTypography.cardTitle, color = colors.textPrimary)
                    Text(
                        text = "${info.chipFamily.displayName} | ${info.vidPidLabel} | $permText",
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                    KiviPrimaryButton(
                        text = if (info.hasPermission) kiviText("Connect USB", "Hubungkan USB") else kiviText("Grant & Connect", "Izinkan & Hubungkan"),
                        onClick = { connectUsbDevice(info) },
                        enabled = !isBusy,
                        loading = isBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        statusMessage?.let { msg ->
            Text(msg, style = KiviTypography.caption, color = colors.accentHighlight)
        }
    }
}

@Composable
fun WifiTcpScreen(
    connectionCoordinator: ConnectionCoordinator,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
    wifiSettings: WifiEndpointSettings = WifiEndpointSettings.defaultForProfile(activeProfile),
    onUpdateWifiSettings: (WifiEndpointSettings) -> Unit = {},
    onConnect: (ConnectionTarget, VehicleProtocolProfile) -> Deferred<ObdOutcome<AdapterInitReport>>,
    onDiscoverDoip: suspend () -> List<DoipVehicleAnnouncement> = { emptyList() },
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val connectionState by connectionCoordinator.connectionState.collectAsStateWithLifecycle()

    val useDoipMode = wifiSettings.useDoipMode
    val hostInput = wifiSettings.host
    val portInput = wifiSettings.port
    val ecuLogicalHex = wifiSettings.ecuLogicalHex
    var doipTargets by remember { mutableStateOf<List<DoipVehicleAnnouncement>>(emptyList()) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun connectWifi() {
        val validated = WifiEndpointValidator.validate(hostInput, portInput)
        if (validated.isFailure) {
            statusMessage = validated.exceptionOrNull()?.message
                ?: localizedText(language, "Invalid endpoint.", "Alamat tidak valid.")
            return
        }
        val (host, port) = validated.getOrThrow()
        val parsedEcuAddr = ecuLogicalHex.trim().toIntOrNull(16) ?: 0
        scope.launch {
            isBusy = true
            try {
                statusMessage = localizedText(
                    language,
                    if (useDoipMode) "Activating DoIP on $host:$port..." else "Connecting to $host:$port (binding to Wi-Fi network)...",
                    if (useDoipMode) "Mengaktifkan DoIP di $host:$port..." else "Menghubungkan ke $host:$port (mengikat jaringan Wi-Fi)..."
                )
                val target = if (useDoipMode) {
                    ConnectionTarget.DoipEthernet(host = host, port = port, ecuAddress = parsedEcuAddr)
                } else {
                    ConnectionTarget.WifiTcp(host = host, port = port)
                }
                val targetProf = when {
                    useDoipMode -> VehicleProtocolProfile.DOIP_ETHERNET_UDS
                    activeProfile.transportMode == ProtocolTransportMode.ELM327 -> activeProfile
                    else -> VehicleProtocolProfile.OBD2_AUTO
                }
                val outcome = try {
                    onConnect(target, targetProf).await()
                } catch (e: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                    statusMessage = localizedText(language, "Connection cancelled.", "Koneksi dibatalkan.")
                    return@launch
                }
                statusMessage = when (outcome) {
                    is ObdOutcome.Success -> localizedText(
                        language,
                        "Connected (${outcome.value.protocolDescription ?: outcome.value.protocol.displayName})",
                        "Terhubung (${outcome.value.protocolDescription ?: outcome.value.protocol.displayName})"
                    )
                    is ObdOutcome.TransportFailure -> localizedText(
                        language,
                        "TCP failed: ${outcome.reason}",
                        "TCP gagal: ${outcome.reason}"
                    )
                    else -> localizedText(
                        language,
                        "Adapter connected; check Connection Diagnostics for bus details.",
                        "Adaptor terhubung; periksa Diagnostik Koneksi untuk detail bus."
                    )
                }
            } finally {
                isBusy = false
            }
        }
    }

    KiviSubpageScaffold(
        title = kiviText("Wi-Fi & DoIP Adapter", "Adaptor Wi-Fi & DoIP"),
        subtitle = "Status: ${connectionState.localizedBadgeLabel(language)}",
        onBack = onBack,
        modifier = modifier
    ) {
        Text(
            text = kiviText(
                "Join the adapter Wi-Fi AP or vehicle ENET LAN first. Sockets bind directly to active Wi-Fi even with cellular data on.",
                "Hubungkan HP ke Wi-Fi adaptor atau LAN ENET mobil dahulu. Soket langsung terikat ke Wi-Fi aktif."
            ),
            style = KiviTypography.body,
            color = colors.textSecondary
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(CircleShape)
                .background(colors.surfaceSecondary)
                .border(1.dp, colors.border, CircleShape)
                .padding(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    false to "ELM327 Wi-Fi (35000)",
                    true to "DoIP Ethernet (13400)"
                ).forEach { (isDoip, label) ->
                    val active = useDoipMode == isDoip
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                            .border(
                                width = if (active) 1.dp else 0.dp,
                                color = if (active) colors.accent else colors.surfaceSecondary,
                                shape = CircleShape
                            )
                            .clickable(role = Role.RadioButton) {
                                if (useDoipMode != isDoip) {
                                    onUpdateWifiSettings(
                                        wifiSettings.copy(
                                            useDoipMode = isDoip,
                                            port = if (isDoip) {
                                                WifiEndpointSettings.DEFAULT_DOIP_PORT
                                            } else {
                                                WifiEndpointSettings.DEFAULT_ELM_PORT
                                            }
                                        )
                                    )
                                }
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = KiviTypography.caption.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (active) colors.navActiveText else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (useDoipMode) {
            KiviSecondaryButton(
                text = kiviText("Discover DoIP Vehicles (UDP 13400)", "Pindai Kendaraan DoIP (UDP 13400)"),
                onClick = {
                    scope.launch {
                        isBusy = true
                        try {
                            statusMessage = localizedText(language, "Broadcasting DoIP UDP 13400...", "Memindai broadcast DoIP UDP 13400...")
                            doipTargets = onDiscoverDoip()
                            statusMessage = if (doipTargets.isEmpty()) {
                                localizedText(language, "No DoIP gateways responded on LAN.", "Tidak ada gateway DoIP merespons di jaringan.")
                            } else {
                                localizedText(language, "Found ${doipTargets.size} DoIP vehicle(s).", "Ditemukan ${doipTargets.size} kendaraan DoIP.")
                            }
                        } finally {
                            isBusy = false
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )
            doipTargets.forEach { ann ->
                KiviSecondaryButton(
                    text = "${ann.hostAddress}: LA 0x${ann.logicalAddress.toString(16).uppercase()} (${ann.vin ?: ann.eidHex})",
                    onClick = {
                        onUpdateWifiSettings(
                            wifiSettings.copy(
                                host = ann.hostAddress,
                                port = WifiEndpointSettings.DEFAULT_DOIP_PORT,
                                ecuLogicalHex = ann.logicalAddress.toString(16).uppercase().padStart(4, '0')
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            KiviTextField(
                value = ecuLogicalHex,
                onValueChange = {
                    onUpdateWifiSettings(
                        wifiSettings.copy(ecuLogicalHex = WifiEndpointSettings.sanitizeEcuHex(it))
                    )
                },
                label = kiviText("ECU Address (Hex, 0000 = Auto)", "Alamat ECU (Hex, 0000 = Otomatis)"),
                placeholder = "0000",
                singleLine = true
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WifiEndpointValidator.presets.forEach { preset ->
                    KiviSecondaryButton(
                        text = "${preset.host}:${preset.port}",
                        onClick = {
                            onUpdateWifiSettings(
                                wifiSettings.copy(
                                    host = preset.host,
                                    port = preset.port.toString()
                                )
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        KiviTextField(
            value = hostInput,
            onValueChange = { onUpdateWifiSettings(wifiSettings.copy(host = it)) },
            label = kiviText("Adapter IP / Host", "IP / Host Adaptor"),
            placeholder = "192.168.0.10",
            singleLine = true
        )

        KiviTextField(
            value = portInput,
            onValueChange = {
                onUpdateWifiSettings(
                    wifiSettings.copy(port = it.filter { ch -> ch.isDigit() })
                )
            },
            label = kiviText("TCP Port", "Port TCP"),
            placeholder = if (useDoipMode) "13400" else "35000",
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )

        TransportErrorNotice(connectionState)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (connectionState != ConnectionState.Disconnected) {
                KiviDangerButton(
                    text = if (connectionState is ConnectionState.Error) {
                        kiviText("Clear Error", "Reset Gagal")
                    } else {
                        kiviText("Disconnect", "Putuskan")
                    },
                    onClick = onDisconnect,
                    modifier = Modifier.weight(1f)
                )
            }
            KiviPrimaryButton(
                text = if (isBusy) kiviText("Connecting...", "Menghubungkan...") else kiviText("Connect Wi-Fi", "Hubungkan Wi-Fi"),
                onClick = ::connectWifi,
                enabled = !isBusy,
                loading = isBusy,
                modifier = Modifier.weight(1f)
            )
        }

        statusMessage?.let { msg ->
            Text(msg, style = KiviTypography.caption, color = colors.accentHighlight)
        }
    }
}

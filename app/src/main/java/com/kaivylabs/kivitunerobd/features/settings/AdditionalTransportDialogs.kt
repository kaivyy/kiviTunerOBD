package com.kaivylabs.kivitunerobd.features.settings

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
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
import com.kaivylabs.kivitunerobd.transport.usb.UsbOtgScanner
import com.kaivylabs.kivitunerobd.transport.usb.UsbSerialDeviceInfo
import com.kaivylabs.kivitunerobd.transport.wifi.WifiEndpointValidator
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbOtgScreen(
    connectionCoordinator: ConnectionCoordinator,
    activeProfile: VehicleProtocolProfile = VehicleProtocolProfile.OBD2_AUTO,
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
    val initialRawMode = activeProfile.transportMode == ProtocolTransportMode.RAW_USB_ALDL ||
        activeProfile.transportMode == ProtocolTransportMode.RAW_USB_KLINE
    var rawMode by remember(activeProfile) { mutableStateOf(initialRawMode) }
    var rawProfileChoice by remember(activeProfile) {
        mutableStateOf(
            if (activeProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT) VehicleProtocolProfile.RAW_KLINE_DIRECT
            else VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER
        )
    }
    var selectedBaud by remember(activeProfile) {
        mutableStateOf(if (initialRawMode) activeProfile.defaultBaud else null)
    }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val baudChoices: List<Pair<String, Int?>> = remember {
        listOf(
            "Auto" to null,
            "8192 (ALDL)" to 8192,
            "10400 (K-Line)" to 10400,
            "38400" to 38400,
            "115200" to 115200,
            "500000" to 500000,
            "9600" to 9600
        )
    }

    fun connectUsbDevice(info: UsbSerialDeviceInfo) {
        scope.launch {
            isBusy = true
            statusMessage = if (info.hasPermission) {
                localizedText(language, "Opening ${info.displayName}...", "Membuka ${info.displayName}...")
            } else {
                localizedText(language, "Requesting USB permission...", "Meminta izin USB...")
            }
            val granted = if (info.hasPermission) true else scanner.requestPermission(info.deviceId)
            devices = scanner.scanDevices()
            if (!granted) {
                isBusy = false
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
            val outcome = onConnect(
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
            isBusy = false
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
            if (connectionState.isSessionActive) {
                KiviDangerButton(
                    text = kiviText("Disconnect", "Putuskan"),
                    onClick = onDisconnect,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text(kiviText("USB Protocol Mode", "Mode Protokol USB"), style = KiviTypography.cardTitle, color = colors.textPrimary)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                false to kiviText("ELM327 USB", "ELM327 USB"),
                true to kiviText("Raw FTDI (ALDL / KKL)", "Raw FTDI (ALDL / KKL)")
            ).forEach { (isRaw, title) ->
                val active = rawMode == isRaw
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(if (active) colors.activeCapsule else colors.surface)
                        .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                        .clickable(role = Role.RadioButton) {
                            rawMode = isRaw
                            selectedBaud = if (isRaw) rawProfileChoice.defaultBaud else null
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        style = KiviTypography.caption,
                        color = if (active) colors.navActiveText else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (rawMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER to "Opel Blazer ALDL (8192)",
                    VehicleProtocolProfile.RAW_KLINE_DIRECT to "Direct K-Line (10400)"
                ).forEach { (prof, title) ->
                    val active = rawProfileChoice == prof
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.activeCapsule else colors.surfaceSecondary)
                            .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                            .clickable(role = Role.RadioButton) {
                                rawProfileChoice = prof
                                selectedBaud = prof.defaultBaud
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            style = KiviTypography.caption,
                            color = if (active) colors.accentHighlight else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Text(kiviText("Baud Rate", "Laju Baud"), style = KiviTypography.cardTitle, color = colors.textPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            baudChoices.forEach { (label, baud) ->
                val active = selectedBaud == baud
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(if (active) colors.activeCapsule else colors.surface)
                        .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                        .clickable(role = Role.RadioButton) { selectedBaud = baud }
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

        if (devices.isEmpty()) {
            Text(
                text = kiviText(
                    "No supported USB serial adapters detected. Attach a USB-to-OBD adapter with an OTG cable and tap Refresh Devices.",
                    "Adaptor serial USB tidak terdeteksi. Pasang kabel USB-OBD dengan adaptor OTG lalu ketuk Muat Ulang."
                ),
                style = KiviTypography.body,
                color = colors.textSecondary
            )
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
                        .clip(KiviShapes.Small)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Small)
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

    val startDoip = activeProfile == VehicleProtocolProfile.DOIP_ETHERNET_UDS
    var useDoipMode by remember(activeProfile) { mutableStateOf(startDoip) }
    var hostInput by remember(startDoip) { mutableStateOf(if (startDoip) "192.168.0.10" else "192.168.0.10") }
    var portInput by remember(startDoip) { mutableStateOf(if (startDoip) "13400" else "35000") }
    var ecuLogicalHex by remember { mutableStateOf("1000") }
    var doipTargets by remember { mutableStateOf<List<DoipVehicleAnnouncement>>(emptyList()) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.controlBorder,
        focusedLabelColor = colors.accentHighlight,
        unfocusedLabelColor = colors.textSecondary,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        cursorColor = colors.accentHighlight
    )

    fun connectWifi() {
        val validated = WifiEndpointValidator.validate(hostInput, portInput)
        if (validated.isFailure) {
            statusMessage = validated.exceptionOrNull()?.message
                ?: localizedText(language, "Invalid endpoint.", "Alamat tidak valid.")
            return
        }
        val (host, port) = validated.getOrThrow()
        val parsedEcuAddr = ecuLogicalHex.trim().toIntOrNull(16) ?: 0x1000
        scope.launch {
            isBusy = true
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
            val outcome = onConnect(target, targetProf).await()
            isBusy = false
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                false to "ELM327 Wi-Fi (35000)",
                true to "DoIP Ethernet (13400)"
            ).forEach { (isDoip, label) ->
                val active = useDoipMode == isDoip
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(if (active) colors.activeCapsule else colors.surface)
                        .border(1.dp, if (active) colors.accent else colors.border, CircleShape)
                        .clickable(role = Role.RadioButton) {
                            useDoipMode = isDoip
                            portInput = if (isDoip) "13400" else "35000"
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = KiviTypography.caption,
                        color = if (active) colors.navActiveText else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (useDoipMode) {
            KiviSecondaryButton(
                text = kiviText("Discover DoIP Vehicles (UDP 13400)", "Pindai Kendaraan DoIP (UDP 13400)"),
                onClick = {
                    scope.launch {
                        isBusy = true
                        statusMessage = localizedText(language, "Broadcasting DoIP UDP 13400...", "Memindai broadcast DoIP UDP 13400...")
                        doipTargets = onDiscoverDoip()
                        isBusy = false
                        statusMessage = if (doipTargets.isEmpty()) {
                            localizedText(language, "No DoIP gateways responded on LAN.", "Tidak ada gateway DoIP merespons di jaringan.")
                        } else {
                            localizedText(language, "Found ${doipTargets.size} DoIP vehicle(s).", "Ditemukan ${doipTargets.size} kendaraan DoIP.")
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
                        hostInput = ann.hostAddress
                        portInput = "13400"
                        ecuLogicalHex = ann.logicalAddress.toString(16).uppercase().padStart(4, '0')
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = ecuLogicalHex,
                onValueChange = { ecuLogicalHex = it.filter { ch -> ch.isDigit() || ch.uppercaseChar() in 'A'..'F' }.take(4) },
                label = { Text(kiviText("ECU Logical Address (Hex)", "Alamat Logis ECU (Hex)"), maxLines = 1) },
                singleLine = true,
                colors = fieldColors,
                shape = KiviShapes.Small,
                modifier = Modifier.fillMaxWidth()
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
                            hostInput = preset.host
                            portInput = preset.port.toString()
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        OutlinedTextField(
            value = hostInput,
            onValueChange = { hostInput = it },
            label = { Text(kiviText("Adapter IP / Host", "IP / Host Adaptor"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            colors = fieldColors,
            shape = KiviShapes.Small,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = portInput,
            onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
            label = { Text(kiviText("TCP Port", "Port TCP"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            colors = fieldColors,
            shape = KiviShapes.Small,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (connectionState.isSessionActive) {
                KiviDangerButton(
                    text = kiviText("Disconnect", "Putuskan"),
                    onClick = onDisconnect,
                    enabled = !isBusy,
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

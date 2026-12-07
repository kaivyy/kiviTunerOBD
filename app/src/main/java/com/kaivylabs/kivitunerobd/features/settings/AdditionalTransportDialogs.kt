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
    onConnect: (ConnectionTarget) -> Deferred<ObdOutcome<AdapterInitReport>>,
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
    var selectedBaud by remember { mutableStateOf<Int?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val baudChoices: List<Pair<String, Int?>> = remember {
        listOf(
            "Auto" to null,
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
            statusMessage = localizedText(
                language,
                "Connecting (${selectedBaud?.toString() ?: "Auto-baud ATI"})...",
                "Menghubungkan (${selectedBaud?.toString() ?: "Auto-baud ATI"})..."
            )
            val outcome = onConnect(
                ConnectionTarget.UsbSerial(
                    name = info.displayName,
                    deviceId = info.deviceId,
                    vendorId = info.vendorId,
                    productId = info.productId,
                    chipFamily = info.chipFamily,
                    preferredBaud = selectedBaud
                )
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
    onConnect: (ConnectionTarget) -> Deferred<ObdOutcome<AdapterInitReport>>,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val scope = rememberCoroutineScope()
    val language = LocalAppLanguage.current
    val connectionState by connectionCoordinator.connectionState.collectAsStateWithLifecycle()

    var hostInput by remember { mutableStateOf("192.168.0.10") }
    var portInput by remember { mutableStateOf("35000") }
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
        scope.launch {
            isBusy = true
            statusMessage = localizedText(
                language,
                "Connecting to $host:$port (binding to Wi-Fi network)...",
                "Menghubungkan ke $host:$port (mengikat jaringan Wi-Fi)..."
            )
            val outcome = onConnect(
                ConnectionTarget.WifiTcp(host = host, port = port)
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
        title = kiviText("Wi-Fi TCP Adapter", "Adaptor Wi-Fi TCP"),
        subtitle = "Status: ${connectionState.localizedBadgeLabel(language)}",
        onBack = onBack,
        modifier = modifier
    ) {
        Text(
            text = kiviText(
                "Join the adapter's Wi-Fi AP in Android settings first. Sockets bind directly to Android's active Wi-Fi interface even when cellular mobile data is enabled.",
                "Hubungkan ponsel ke Wi-Fi adaptor di pengaturan Android dahulu. Soket langsung terikat ke Wi-Fi aktif meski data seluler menyala."
            ),
            style = KiviTypography.body,
            color = colors.textSecondary
        )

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

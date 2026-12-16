package com.kaivylabs.kivitunerobd.app

import android.os.Build
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.UserPreferences
import com.kaivylabs.kivitunerobd.design.components.KiviBottomNavigation
import com.kaivylabs.kivitunerobd.design.components.KiviDangerButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviTopHeader
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.obd.PollingScope
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.features.dashboard.DashboardScreen
import com.kaivylabs.kivitunerobd.features.diagnostics.DiagnosticsScreen
import com.kaivylabs.kivitunerobd.features.diagnostics.DtcScanScreen
import com.kaivylabs.kivitunerobd.features.diagnostics.FreezeFrameScreen
import com.kaivylabs.kivitunerobd.features.diagnostics.Mode05Screen
import com.kaivylabs.kivitunerobd.features.diagnostics.Mode06Screen
import com.kaivylabs.kivitunerobd.features.diagnostics.ReadinessScreen
import com.kaivylabs.kivitunerobd.features.diagnostics.TcmScanScreen
import com.kaivylabs.kivitunerobd.features.history.ScanHistoryScreen
import com.kaivylabs.kivitunerobd.features.history.SessionPlaybackScreen
import com.kaivylabs.kivitunerobd.features.history.StorageManagementScreen
import com.kaivylabs.kivitunerobd.features.live_data.LiveDataScreen
import com.kaivylabs.kivitunerobd.features.live_data.LiveDataViewMode
import com.kaivylabs.kivitunerobd.features.settings.AppUpdateScreen
import com.kaivylabs.kivitunerobd.features.settings.BleAdapterScreen
import com.kaivylabs.kivitunerobd.features.settings.BluetoothClassicScreen
import com.kaivylabs.kivitunerobd.features.settings.ConnectionDiagnosticsScreen
import com.kaivylabs.kivitunerobd.features.settings.HowToUseScreen
import com.kaivylabs.kivitunerobd.features.settings.LivePollingSettingsScreen
import com.kaivylabs.kivitunerobd.features.settings.ProtocolPickerScreen
import com.kaivylabs.kivitunerobd.features.settings.SettingsInfoScreen
import com.kaivylabs.kivitunerobd.features.settings.SettingsScreen
import com.kaivylabs.kivitunerobd.features.settings.UsbOtgScreen
import com.kaivylabs.kivitunerobd.features.settings.WifiTcpScreen
import com.kaivylabs.kivitunerobd.features.vehicle.VehicleEditorScreen
import com.kaivylabs.kivitunerobd.features.vehicle.VehicleScreen
import com.kaivylabs.kivitunerobd.navigation.AppDestination
import com.kaivylabs.kivitunerobd.navigation.AppRoutes
import com.kaivylabs.kivitunerobd.navigation.WindowWidthTier
import com.kaivylabs.kivitunerobd.navigation.windowWidthTierFor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun KiviTunerObdRoot(
    container: AppContainer,
    userPreferences: UserPreferences
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentDestination = AppDestination.fromRoute(currentRoute)

    val connectionState by container.connectionState.collectAsStateWithLifecycle()
    val isSimulated by container.connectionCoordinator.isSimulatedSession.collectAsStateWithLifecycle()
    val liveSnapshot by container.liveSnapshot.collectAsStateWithLifecycle()
    val diagnosticSnapshot by container.diagnosticSnapshot.collectAsStateWithLifecycle()
    val recordingState by container.recordingState.collectAsStateWithLifecycle()
    val savedSessions by container.savedSessions.collectAsStateWithLifecycle()
    val storageStats by container.storageStats.collectAsStateWithLifecycle()
    val selectedLivePids by container.selectedLivePids.collectAsStateWithLifecycle()
    val vehicles by container.vehicles.collectAsStateWithLifecycle()
    val activeVehicleId by container.activeVehicleId.collectAsStateWithLifecycle()
    val activeVehicle = vehicles.firstOrNull { it.id == activeVehicleId }
    val appLanguage by container.appLanguage.collectAsStateWithLifecycle()
    val activeProfile by container.activeProfile.collectAsStateWithLifecycle()
    val initReport by container.connectionCoordinator.initReport.collectAsStateWithLifecycle()
    val diagnosticProfile = initReport?.vehicleProfile ?: activeProfile
    val customInitString by container.customInitString.collectAsStateWithLifecycle()
    val customProfiles by container.customProfiles.collectAsStateWithLifecycle()
    val activeCustomProfileId by container.activeCustomProfileId.collectAsStateWithLifecycle()
    val activeCustomProfile = customProfiles.firstOrNull { it.id == activeCustomProfileId }
    val usbOtgSettings by container.usbOtgSettings.collectAsStateWithLifecycle()
    val wifiEndpointSettings by container.wifiEndpointSettings.collectAsStateWithLifecycle()
    val updateState by container.updateState.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    val preferredProtocol = remember(userPreferences.preferredProtocolCode) {
        ObdProtocol.fromAtdpn(userPreferences.preferredProtocolCode.toString())
    }
    var showDtcClearDialogFromSubpage by remember { mutableStateOf(false) }
    var liveViewMode by remember { mutableStateOf(LiveDataViewMode.LIST) }
    var liveUseBarGauge by remember { mutableStateOf(false) }

    LaunchedEffect(initReport) { showDtcClearDialogFromSubpage = false }

    LaunchedEffect(currentRoute) {
        val pollingScope = when (currentRoute) {
            null, AppDestination.DASHBOARD.route -> PollingScope.DASHBOARD
            AppDestination.LIVE_DATA.route -> PollingScope.LIVE_DATA
            else -> PollingScope.PAUSED
        }
        container.setPollingScope(pollingScope)
    }

    fun navigateToTab(destination: AppDestination) {
        if (currentRoute == destination.route) return
        if (AppDestination.fromRoute(currentRoute) == destination && !AppRoutes.isTopLevelRoute(currentRoute)) {
            if (navController.popBackStack(destination.route, inclusive = false)) return
        }
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                inclusive = false
                saveState = false
            }
            launchSingleTop = true
            restoreState = false
        }
    }

    fun openSubroute(route: String) {
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    fun popSubroute(expectedRoute: String) {
        if (navController.currentBackStackEntry?.destination?.route == expectedRoute) {
            navController.popBackStack()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(KiviTheme.colors.background)
    ) {
        val widthTier = windowWidthTierFor(maxWidth.value.toInt())

        Box(modifier = Modifier.fillMaxSize()) {
            val lifecycleOwner = LocalLifecycleOwner.current
            var isResumed by remember(lifecycleOwner) {
                mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            }
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, _ ->
                    isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }
            val isWindowFocused = LocalWindowInfo.current.isWindowFocused

            val bottomBackdropLayer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                rememberGraphicsLayer()
            } else {
                null
            }
            val useHardwareBackdrop = bottomBackdropLayer != null && isResumed && isWindowFocused
            val contentModifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .drawWithContent {
                    val layer = bottomBackdropLayer
                    if (layer != null && isResumed && isWindowFocused && size.width > 0f && size.height > 0f) {
                        layer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(layer)
                    } else {
                        drawContent()
                    }
                }

            Box(modifier = contentModifier) {
                NavHost(
                navController = navController,
                startDestination = AppDestination.DASHBOARD.route,
                enterTransition = {
                    if (AppRoutes.isTopLevelRoute(targetState.destination.route)) {
                        EnterTransition.None
                    } else {
                        slideInHorizontally(
                            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                        ) { it } + fadeIn(animationSpec = tween(durationMillis = 180))
                    }
                },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = {
                    if (AppRoutes.isTopLevelRoute(initialState.destination.route)) {
                        ExitTransition.None
                    } else {
                        slideOutHorizontally(
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                        ) { it } + fadeOut(animationSpec = tween(durationMillis = 180))
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                composable(AppDestination.DIAGNOSTICS.route) {
                    TopLevelTabHost(
                        connectionState = connectionState,
                        activeVehicleLabel = activeVehicle?.displayName,
                        widthTier = widthTier,
                        isSimulated = isSimulated,
                        onOpenSettings = { navigateToTab(AppDestination.SETTINGS) }
                    ) {
                        DiagnosticsScreen(
                            connectionState = connectionState,
                            diagnosticSnapshot = diagnosticSnapshot,
                            savedSessionCount = savedSessions.size,
                            isSimulated = isSimulated,
                            activeVehicle = activeVehicle,
                            activeProfile = diagnosticProfile,
                            unitPreferences = userPreferences.units,
                            widthTier = widthTier,
                            onOpenDtcScan = { openSubroute(AppRoutes.DIAGNOSTICS_DTC) },
                            onClearDtcsAndOpen = {
                                container.runClearDtcs()
                                openSubroute(AppRoutes.DIAGNOSTICS_DTC)
                            },
                            onOpenTcmScan = { openSubroute(AppRoutes.DIAGNOSTICS_TCM) },
                            onOpenFreezeFrame = { openSubroute(AppRoutes.DIAGNOSTICS_FREEZE_FRAME) },
                            onOpenReadiness = { openSubroute(AppRoutes.DIAGNOSTICS_READINESS) },
                            onOpenMode06 = { openSubroute(AppRoutes.DIAGNOSTICS_MODE06) },
                            onOpenMode05 = { openSubroute(AppRoutes.DIAGNOSTICS_MODE05) },
                            onOpenHistory = { openSubroute(AppRoutes.DIAGNOSTICS_HISTORY) },
                            onDismissError = { container.clearDiagnosticError() },
                            onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) }
                        )
                    }
                }

                composable(AppDestination.LIVE_DATA.route) {
                    TopLevelTabHost(
                        connectionState = connectionState,
                        activeVehicleLabel = activeVehicle?.displayName,
                        widthTier = widthTier,
                        isSimulated = isSimulated,
                        onOpenSettings = { navigateToTab(AppDestination.SETTINGS) }
                    ) {
                        LiveDataScreen(
                            connectionState = connectionState,
                            liveSnapshot = liveSnapshot,
                            selectedLivePids = selectedLivePids,
                            recordingState = recordingState,
                            savedSessions = savedSessions,
                            isSimulated = isSimulated,
                            unitPreferences = userPreferences.units,
                            widthTier = widthTier,
                            onTogglePidSelection = { container.toggleLivePidSelection(it) },
                            onClearPidSelections = { container.clearLivePidSelections() },
                            onResetSessionStats = { container.resetLiveSessionStats() },
                            onStartRecording = { container.startTelemetryRecording() },
                            onStopRecording = { container.stopTelemetryRecording() },
                            onOpenPlayback = { sessionId ->
                                openSubroute(AppRoutes.historyPlayback(sessionId))
                            },
                            onExportSessionCsv = { id, units, stream ->
                                container.exportSessionCsv(id, units, stream)
                            },
                            onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                            activeProfile = activeProfile,
                            selectedView = liveViewMode,
                            onSelectView = { liveViewMode = it },
                            useBarGauge = liveUseBarGauge,
                            onSelectGaugeStyle = { liveUseBarGauge = it }
                        )
                    }
                }

                composable(AppDestination.DASHBOARD.route) {
                    TopLevelTabHost(
                        connectionState = connectionState,
                        activeVehicleLabel = activeVehicle?.displayName,
                        widthTier = widthTier,
                        isSimulated = isSimulated,
                        onOpenSettings = { navigateToTab(AppDestination.SETTINGS) }
                    ) {
                        DashboardScreen(
                            connectionState = connectionState,
                            liveSnapshot = liveSnapshot,
                            diagnosticSnapshot = diagnosticSnapshot,
                            isSimulated = isSimulated,
                            activeVehicle = activeVehicle,
                            activeProfile = activeProfile,
                            unitPreferences = userPreferences.units,
                            widthTier = widthTier,
                            onOpenVehicle = { navigateToTab(AppDestination.VEHICLE) },
                            onOpenDiagnostics = { navigateToTab(AppDestination.DIAGNOSTICS) },
                            onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) }
                        )
                    }
                }

                composable(AppDestination.VEHICLE.route) {
                    TopLevelTabHost(
                        connectionState = connectionState,
                        activeVehicleLabel = activeVehicle?.displayName,
                        widthTier = widthTier,
                        isSimulated = isSimulated,
                        onOpenSettings = { navigateToTab(AppDestination.SETTINGS) }
                    ) {
                        VehicleScreen(
                            connectionState = connectionState,
                            diagnosticSnapshot = diagnosticSnapshot,
                            vehicles = vehicles,
                            activeVehicleId = activeVehicleId,
                            activeProfile = activeProfile,
                            onOpenAddVehicle = { openSubroute(AppRoutes.vehicleEditor(null)) },
                            onOpenEditVehicle = { id -> openSubroute(AppRoutes.vehicleEditor(id)) },
                            onSelectVehicle = { container.selectVehicle(it) },
                            onDeleteVehicle = { container.deleteVehicle(it) },
                            onReadVehicleInfo = { container.runVehicleInfoRead() },
                            onDismissError = { container.clearDiagnosticError() },
                            onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) }
                        )
                    }
                }

                composable(AppDestination.SETTINGS.route) {
                    TopLevelTabHost(
                        connectionState = connectionState,
                        activeVehicleLabel = activeVehicle?.displayName,
                        widthTier = widthTier,
                        isSimulated = isSimulated,
                        onOpenSettings = { navigateToTab(AppDestination.SETTINGS) }
                    ) {
                        SettingsScreen(
                            connectionState = connectionState,
                            userPreferences = userPreferences,
                            preferencesStore = container.userPreferencesStore,
                            storageStats = storageStats,
                            appLanguage = appLanguage,
                            activeProfile = activeProfile,
                            customProfileCount = customProfiles.size,
                            usbOtgSettings = usbOtgSettings,
                            wifiEndpointSettings = wifiEndpointSettings,
                            updateState = updateState,
                            onSelectLanguage = { container.setAppLanguage(it) },
                            onOpenSubroute = ::openSubroute
                        )
                    }
                }

                // Diagnostics full-page detail screens
                composable(AppRoutes.DIAGNOSTICS_DTC) {
                    LaunchedEffect(Unit) {
                        val existing = container.diagnosticSnapshot.value.dtcScan
                        val freshEnough = existing != null &&
                            (System.currentTimeMillis() - existing.scannedAtMs) < 2_500L
                        if (container.connectionState.value.isSessionActive && !freshEnough) {
                            delay(240L)
                            val latest = container.diagnosticSnapshot.value.dtcScan
                            val stillStale = latest == null ||
                                (System.currentTimeMillis() - latest.scannedAtMs) >= 2_500L
                            if (container.connectionState.value.isSessionActive &&
                                stillStale &&
                                container.diagnosticSnapshot.value.busyOperation == null
                            ) {
                                container.runDtcScan()
                            }
                        }
                    }
                    DtcScanScreen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        onRescan = { container.runDtcScan() },
                        onRequestClear = { showDtcClearDialogFromSubpage = true },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_DTC) },
                        activeProfile = diagnosticProfile
                    )
                }
                composable(AppRoutes.DIAGNOSTICS_TCM) {
                    TcmScanScreen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        onScanTcm = { container.runTcmScan() },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_TCM) }
                    )
                }
                composable(AppRoutes.DIAGNOSTICS_FREEZE_FRAME) {
                    LaunchedEffect(Unit) {
                        if (container.connectionState.value.isSessionActive &&
                            container.diagnosticSnapshot.value.freezeFrame == null
                        ) {
                            delay(240L)
                            if (container.connectionState.value.isSessionActive &&
                                container.diagnosticSnapshot.value.freezeFrame == null &&
                                container.diagnosticSnapshot.value.busyOperation == null
                            ) {
                                container.runFreezeFrameRead()
                            }
                        }
                    }
                    FreezeFrameScreen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        unitPreferences = userPreferences.units,
                        onRefresh = { container.runFreezeFrameRead() },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_FREEZE_FRAME) }
                    )
                }
                composable(AppRoutes.DIAGNOSTICS_READINESS) {
                    LaunchedEffect(Unit) {
                        if (container.connectionState.value.isSessionActive &&
                            container.diagnosticSnapshot.value.readiness == null
                        ) {
                            delay(240L)
                            if (container.connectionState.value.isSessionActive &&
                                container.diagnosticSnapshot.value.readiness == null &&
                                container.diagnosticSnapshot.value.busyOperation == null
                            ) {
                                container.runReadinessRead(false)
                            }
                        }
                    }
                    ReadinessScreen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        onSelectCycle = { thisCycle -> container.runReadinessRead(thisCycle) },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_READINESS) }
                    )
                }
                composable(AppRoutes.DIAGNOSTICS_MODE06) {
                    LaunchedEffect(Unit) {
                        if (container.connectionState.value.isSessionActive &&
                            container.diagnosticSnapshot.value.mode06 == null
                        ) {
                            delay(240L)
                            if (container.connectionState.value.isSessionActive &&
                                container.diagnosticSnapshot.value.mode06 == null &&
                                container.diagnosticSnapshot.value.busyOperation == null
                            ) {
                                container.runMode06Read()
                            }
                        }
                    }
                    Mode06Screen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        onRefresh = { container.runMode06Read() },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_MODE06) }
                    )
                }
                composable(AppRoutes.DIAGNOSTICS_MODE05) {
                    LaunchedEffect(Unit) {
                        if (container.connectionState.value.isSessionActive &&
                            container.diagnosticSnapshot.value.mode05 == null
                        ) {
                            delay(240L)
                            if (container.connectionState.value.isSessionActive &&
                                container.diagnosticSnapshot.value.mode05 == null &&
                                container.diagnosticSnapshot.value.busyOperation == null
                            ) {
                                container.runMode05Read()
                            }
                        }
                    }
                    Mode05Screen(
                        connectionState = connectionState,
                        diagnosticSnapshot = diagnosticSnapshot,
                        onRefresh = { container.runMode05Read() },
                        onDismissError = { container.clearDiagnosticError() },
                        onOpenAdapterSettings = { navigateToTab(AppDestination.SETTINGS) },
                        onBack = { popSubroute(AppRoutes.DIAGNOSTICS_MODE05) }
                    )
                }
                    composable(AppRoutes.DIAGNOSTICS_HISTORY) {
                        ScanHistoryScreen(
                            savedSessions = savedSessions,
                            unitPreferences = userPreferences.units,
                            onLoadSessionDtcs = { id -> container.loadSessionDtcs(id) },
                            onExportSessionCsv = { id, units, stream ->
                                container.exportSessionCsv(id, units, stream)
                            },
                            onOpenPlayback = { sessionId ->
                                openSubroute(AppRoutes.historyPlayback(sessionId))
                            },
                            onDeleteSession = { id -> container.deleteSavedSession(id) },
                            onBack = { popSubroute(AppRoutes.DIAGNOSTICS_HISTORY) }
                        )
                    }
                    composable(
                        route = AppRoutes.HISTORY_PLAYBACK_PATTERN,
                        arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
                    ) { entry ->
                        val sessionId = entry.arguments?.getString("sessionId").orEmpty()
                        val session = savedSessions.firstOrNull { it.id == sessionId }
                        SessionPlaybackScreen(
                            sessionId = sessionId,
                            session = session,
                            unitPreferences = userPreferences.units,
                            onLoadPlaybackFrames = { id -> container.loadSessionPlaybackFrames(id) },
                            onBack = { popSubroute(AppRoutes.HISTORY_PLAYBACK_PATTERN) }
                        )
                    }

                    // Vehicle full-page editor screens
                    composable(AppRoutes.VEHICLE_EDITOR_NEW) {
                        VehicleEditorScreen(
                            initial = null,
                            onBack = { popSubroute(AppRoutes.VEHICLE_EDITOR_NEW) },
                            onSave = { mfr, model, year, engine, vin, profId ->
                                container.addOrUpdateVehicle(null, mfr, model, year, engine, vin, profId)
                                popSubroute(AppRoutes.VEHICLE_EDITOR_NEW)
                            }
                        )
                    }
                    composable(
                        route = AppRoutes.VEHICLE_EDITOR_PATTERN,
                        arguments = listOf(navArgument("vehicleId") { type = NavType.StringType })
                    ) { entry ->
                        val vehicleId = entry.arguments?.getString("vehicleId")
                        val existing = vehicles.firstOrNull { it.id == vehicleId }
                        VehicleEditorScreen(
                            initial = existing,
                            onBack = { popSubroute(AppRoutes.VEHICLE_EDITOR_PATTERN) },
                            onSave = { mfr, model, year, engine, vin, profId ->
                                container.addOrUpdateVehicle(existing?.id, mfr, model, year, engine, vin, profId)
                                popSubroute(AppRoutes.VEHICLE_EDITOR_PATTERN)
                            }
                        )
                    }

                    // Settings full-page screens
                    composable(AppRoutes.SETTINGS_BLUETOOTH) {
                        BluetoothClassicScreen(
                            connectionCoordinator = container.connectionCoordinator,
                            onConnect = { target ->
                                val effectiveProfile = if (activeProfile.transportMode == ProtocolTransportMode.ELM327) {
                                    activeProfile
                                } else {
                                    container.setVehicleProtocolProfile(VehicleProtocolProfile.OBD2_AUTO)
                                    VehicleProtocolProfile.OBD2_AUTO
                                }
                                container.connectAdapterAsync(target, preferredProtocol, effectiveProfile)
                            },
                            onBack = { popSubroute(AppRoutes.SETTINGS_BLUETOOTH) },
                            onDisconnect = { container.disconnectAdapter() }
                        )
                    }
                    composable(AppRoutes.SETTINGS_BLE) {
                        BleAdapterScreen(
                            connectionCoordinator = container.connectionCoordinator,
                            onConnect = { target ->
                                val effectiveProfile = if (activeProfile.transportMode == ProtocolTransportMode.ELM327) {
                                    activeProfile
                                } else {
                                    container.setVehicleProtocolProfile(VehicleProtocolProfile.OBD2_AUTO)
                                    VehicleProtocolProfile.OBD2_AUTO
                                }
                                container.connectAdapterAsync(target, preferredProtocol, effectiveProfile)
                            },
                            onBack = { popSubroute(AppRoutes.SETTINGS_BLE) },
                            onDisconnect = { container.disconnectAdapter() }
                        )
                    }
                    composable(AppRoutes.SETTINGS_USB) {
                        UsbOtgScreen(
                            connectionCoordinator = container.connectionCoordinator,
                            activeProfile = activeProfile,
                            usbSettings = usbOtgSettings,
                            onUpdateUsbSettings = { container.setUsbOtgSettings(it) },
                            onConnect = { target, profile ->
                                container.setVehicleProtocolProfile(profile, syncTransportDefaults = false)
                                container.connectAdapterAsync(target, preferredProtocol, profile)
                            },
                            onDisconnect = { container.disconnectAdapter() },
                            onBack = { popSubroute(AppRoutes.SETTINGS_USB) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_WIFI) {
                        WifiTcpScreen(
                            connectionCoordinator = container.connectionCoordinator,
                            activeProfile = activeProfile,
                            wifiSettings = wifiEndpointSettings,
                            onUpdateWifiSettings = { container.setWifiEndpointSettings(it) },
                            onConnect = { target, profile ->
                                container.setVehicleProtocolProfile(profile, syncTransportDefaults = false)
                                container.connectAdapterAsync(target, preferredProtocol, profile)
                            },
                            onDiscoverDoip = { container.discoverDoipVehicles() },
                            onDisconnect = { container.disconnectAdapter() },
                            onBack = { popSubroute(AppRoutes.SETTINGS_WIFI) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_PROTOCOL) {
                        ProtocolPickerScreen(
                            selectedCode = preferredProtocol.code,
                            activeProfile = activeProfile,
                            customInitString = customInitString,
                            customProfiles = customProfiles,
                            activeCustomProfileId = activeCustomProfileId,
                            onSelect = { proto ->
                                scope.launch {
                                    container.userPreferencesStore.setPreferredProtocolCode(proto.code)
                                }
                            },
                            onSelectVehicleProfile = { profile ->
                                container.setVehicleProtocolProfile(profile)
                            },
                            onSaveCustomInitString = { raw ->
                                container.setCustomInitString(raw)
                            },
                            onImportCustomFile = { fileName, rawText ->
                                container.importCustomDefinition(fileName, rawText)
                            },
                            onSelectCustomProfile = { id ->
                                container.selectCustomProfile(id)
                            },
                            onDeleteCustomProfile = { id ->
                                container.deleteCustomProfile(id)
                            },
                            onBack = { popSubroute(AppRoutes.SETTINGS_PROTOCOL) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_DIAGNOSTICS) {
                        ConnectionDiagnosticsScreen(
                            connectionCoordinator = container.connectionCoordinator,
                            activeProfile = activeProfile,
                            activeCustomProfileName = activeCustomProfile?.name,
                            onConnect = { target, profile ->
                                container.setVehicleProtocolProfile(profile)
                                container.connectAdapterAsync(target, preferredProtocol, profile)
                            },
                            onDisconnect = { container.disconnectAdapter() },
                            onBack = { popSubroute(AppRoutes.SETTINGS_DIAGNOSTICS) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_POLLING) {
                        LivePollingSettingsScreen(
                            selectedPreset = userPreferences.pollingRate,
                            multiPidEnabled = userPreferences.multiPidBatchingEnabled,
                            onSelectPreset = { preset ->
                                scope.launch { container.userPreferencesStore.setPollingRate(preset) }
                            },
                            onToggleMultiPid = { enabled ->
                                scope.launch { container.userPreferencesStore.setMultiPidBatchingEnabled(enabled) }
                            },
                            onBack = { popSubroute(AppRoutes.SETTINGS_POLLING) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_STORAGE) {
                        StorageManagementScreen(
                            stats = storageStats,
                            retentionPolicy = userPreferences.retentionPolicy,
                            latestSampledSession = savedSessions.firstOrNull { it.sampleCount > 0 },
                            unitPreferences = userPreferences.units,
                            onSelectRetentionPolicy = { policy -> container.applyRetentionPolicy(policy) },
                            onPruneNow = { policy -> container.pruneHistoryNow(policy) },
                            onCompactDatabase = { container.compactDatabase() },
                            onExportSessionCsv = { id, units, stream ->
                                container.exportSessionCsv(id, units, stream)
                            },
                            onClearAllHistory = { container.clearAllSavedHistory() },
                            onBack = { popSubroute(AppRoutes.SETTINGS_STORAGE) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_HOW_TO_USE) {
                        HowToUseScreen(
                            onOpenConnectionDiagnostics = { openSubroute(AppRoutes.SETTINGS_DIAGNOSTICS) },
                            onBack = { popSubroute(AppRoutes.SETTINGS_HOW_TO_USE) }
                        )
                    }
                    composable(AppRoutes.SETTINGS_UPDATE) {
                        AppUpdateScreen(
                            updateState = updateState,
                            onCheckNow = { container.checkForUpdates(manual = true) },
                            onToggleAutoCheck = { container.setAutoUpdateCheckEnabled(it) },
                            onDownloadUpdate = { container.downloadAvailableUpdate() },
                            onCancelDownload = { container.cancelUpdateDownload() },
                            onSkipRelease = { container.skipAvailableUpdate() },
                            onRefreshInstallPermission = { container.refreshUpdateInstallPermission() },
                            onReportInstallLaunchFailure = { container.reportUpdateInstallLaunchFailure(it) },
                            onClearCache = { container.clearCachedUpdate() },
                            onBack = { popSubroute(AppRoutes.SETTINGS_UPDATE) }
                        )
                    }
                    composable(
                        route = AppRoutes.SETTINGS_INFO_PATTERN,
                        arguments = listOf(navArgument("section") { type = NavType.StringType })
                    ) { entry ->
                        val section = entry.arguments?.getString("section") ?: "about"
                        SettingsInfoScreen(
                            section = section,
                            onBack = { popSubroute(AppRoutes.SETTINGS_INFO_PATTERN) }
                        )
                    }
                }
            }

            KiviBottomNavigation(
                currentDestination = currentDestination,
                widthTier = widthTier,
                onSelect = ::navigateToTab,
                backdropLayer = if (useHardwareBackdrop) bottomBackdropLayer else null,
                hasSettingsBadge = updateState.hasPendingBanner,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    if (showDtcClearDialogFromSubpage) {
        val colors = KiviTheme.colors
        AlertDialog(
            onDismissRequest = { showDtcClearDialogFromSubpage = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(kiviText("Clear Trouble Codes?", "Hapus Kode Kerusakan?"), style = KiviTypography.sectionTitle) },
            text = {
                val clearLabel = diagnosticProfile.clearDtcModeLabel()
                Text(
                    kiviText(
                        "Sending $clearLabel erases stored and pending trouble codes, clears Freeze Frame data, and resets emission readiness monitors. Permanent DTCs (Mode 0A) remain until drive cycles complete.",
                        "Mengirim $clearLabel akan menghapus DTC tersimpan dan tertunda, membersihkan data Freeze Frame, serta mereset monitor kesiapan emisi. DTC Permanen (Mode 0A) hanya hilang setelah siklus berkendara normal."
                    ),
                    style = KiviTypography.body
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KiviSecondaryButton(
                        text = kiviText("Cancel", "Batal"),
                        onClick = { showDtcClearDialogFromSubpage = false },
                        modifier = Modifier.weight(1f)
                    )
                    if (connectionState.isSessionActive) {
                        KiviDangerButton(
                            text = kiviText("Confirm Clear", "Konfirmasi Hapus"),
                            onClick = {
                                showDtcClearDialogFromSubpage = false
                                container.runClearDtcs()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        KiviPrimaryButton(
                            text = kiviText("Settings", "Pengaturan"),
                            onClick = {
                                showDtcClearDialogFromSubpage = false
                                navigateToTab(AppDestination.SETTINGS)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        )
    }
}

@Composable
private fun TopLevelTabHost(
    connectionState: ConnectionState,
    activeVehicleLabel: String?,
    widthTier: WindowWidthTier,
    isSimulated: Boolean,
    onOpenSettings: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KiviTheme.colors.background)
    ) {
        KiviTopHeader(
            connectionState = connectionState,
            activeVehicleLabel = activeVehicleLabel,
            widthTier = widthTier,
            onOpenSettings = onOpenSettings,
            isSimulated = isSimulated
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            content()
        }
    }
}

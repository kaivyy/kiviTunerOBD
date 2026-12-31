package com.kaivylabs.kivitunerobd.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.kaivylabs.kivitunerobd.BuildConfig
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.data.preferences.UserPreferencesStore
import com.kaivylabs.kivitunerobd.data.storage.AdapterHistoryRecord
import com.kaivylabs.kivitunerobd.data.storage.CsvSessionExporter
import com.kaivylabs.kivitunerobd.data.storage.CustomDefinitionRecord
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
import com.kaivylabs.kivitunerobd.data.storage.DatabaseMaintenanceResult
import com.kaivylabs.kivitunerobd.data.storage.DiagnosticSessionSummary
import com.kaivylabs.kivitunerobd.data.storage.KiviDatabaseHelper
import com.kaivylabs.kivitunerobd.data.storage.KiviStorageRepository
import com.kaivylabs.kivitunerobd.data.storage.PlaybackFrame
import com.kaivylabs.kivitunerobd.data.storage.RecordedDtcEntry
import com.kaivylabs.kivitunerobd.data.storage.RecordingState
import com.kaivylabs.kivitunerobd.data.storage.SessionPlaybackBuilder
import com.kaivylabs.kivitunerobd.data.storage.SqliteStorageRepository
import com.kaivylabs.kivitunerobd.data.storage.StorageStats
import com.kaivylabs.kivitunerobd.data.storage.TelemetrySessionRecorder
import com.kaivylabs.kivitunerobd.diagnostic.elm327.AdapterInitReport
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdOutcome
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ObdProtocol
import com.kaivylabs.kivitunerobd.diagnostic.elm327.ProtocolFamily
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameSnapshot
import com.kaivylabs.kivitunerobd.diagnostic.obd.ClearDtcResult
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticReportFormatter
import com.kaivylabs.kivitunerobd.diagnostic.obd.DiagnosticService
import com.kaivylabs.kivitunerobd.diagnostic.obd.DtcScanResult
import com.kaivylabs.kivitunerobd.diagnostic.obd.LivePollingEngine
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetrySnapshot
import com.kaivylabs.kivitunerobd.diagnostic.obd.LiveTelemetryStore
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode05Result
import com.kaivylabs.kivitunerobd.diagnostic.obd.Mode06Result
import com.kaivylabs.kivitunerobd.diagnostic.obd.PidDiscoveryService
import com.kaivylabs.kivitunerobd.diagnostic.obd.PollingScope
import com.kaivylabs.kivitunerobd.diagnostic.obd.TcmScanResult
import com.kaivylabs.kivitunerobd.diagnostic.obd.TcmScanStatus
import com.kaivylabs.kivitunerobd.diagnostic.obd.VehicleInfoResult
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCatalog
import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxDefinitionParser
import com.kaivylabs.kivitunerobd.diagnostic.protocol.AdxProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.DoipVehicleAnnouncement
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ObdbProfile
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ObdbSignalSetParser
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolGroup
import com.kaivylabs.kivitunerobd.diagnostic.protocol.ProtocolTransportMode
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessReport
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.UsbOtgSettings
import com.kaivylabs.kivitunerobd.transport.WifiEndpointSettings
import com.kaivylabs.kivitunerobd.transport.ble.BleGattTransport
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothClassicTransport
import com.kaivylabs.kivitunerobd.transport.doip.DoipTcpTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.usb.RawSerialProtocolBridge
import com.kaivylabs.kivitunerobd.transport.usb.UsbSerialTransport
import com.kaivylabs.kivitunerobd.transport.wifi.WifiTcpTransport
import com.kaivylabs.kivitunerobd.updater.ApkInstallLauncher
import com.kaivylabs.kivitunerobd.updater.AppUpdateManager
import com.kaivylabs.kivitunerobd.updater.AppUpdateSettings
import com.kaivylabs.kivitunerobd.updater.AppUpdateUiState
import com.kaivylabs.kivitunerobd.updater.GitHubUpdateHttpClient
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class DiagnosticOperation {
    SCAN_DTCS,
    CLEAR_DTCS,
    SCAN_TCM,
    FREEZE_FRAME,
    READINESS,
    MODE06,
    MODE05,
    VEHICLE_INFO
}

data class DiagnosticSnapshot(
    val busyOperation: DiagnosticOperation? = null,
    val dtcScan: DtcScanResult? = null,
    val tcmScan: TcmScanResult? = null,
    val lastClear: ClearDtcResult? = null,
    val freezeFrame: FreezeFrameSnapshot? = null,
    val readiness: ReadinessReport? = null,
    val mode06: Mode06Result? = null,
    val mode05: Mode05Result? = null,
    val vehicleInfo: VehicleInfoResult? = null,
    val errorMessage: String? = null
)

/**
 * Lightweight application dependency container.
 * Coordinates preferences, SQLite persistence, connection lifecycle, polling, recording, and diagnostics.
 */
class AppContainer(appContext: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val userPreferencesStore = UserPreferencesStore(appContext)
    private val databaseHelper = KiviDatabaseHelper(appContext)
    val storageRepository: KiviStorageRepository = SqliteStorageRepository(databaseHelper)

    val connectionCoordinator = ConnectionCoordinator(
        transportFactory = { target ->
            when (target) {
                is ConnectionTarget.BluetoothClassic -> BluetoothClassicTransport(
                    context = appContext,
                    deviceAddress = target.address,
                    deviceName = target.name
                )
                is ConnectionTarget.Ble -> BleGattTransport(
                    context = appContext,
                    deviceAddress = target.address,
                    deviceName = target.name
                )
                is ConnectionTarget.UsbSerial -> {
                    val activeRawFallback = _activeProfile.value.takeIf {
                        it.transportMode == ProtocolTransportMode.RAW_USB_ALDL ||
                            it.transportMode == ProtocolTransportMode.RAW_USB_KLINE
                    } ?: _usbOtgSettings.value.rawProfile
                    val requestedRawProf = target.rawProtocol
                        ?: activeRawFallback.takeIf { target.rawMode }
                    if (target.rawMode && requestedRawProf != null) {
                        val adx = activeCustomAdx.takeIf { requestedRawProf == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER }
                        val baud = target.preferredBaud ?: adx?.baudRate ?: requestedRawProf.defaultBaud ?: 8192
                        val usbRaw = UsbSerialTransport(
                            context = appContext,
                            deviceId = target.deviceId,
                            deviceName = target.name,
                            chipFamily = target.chipFamily,
                            preferredBaud = baud,
                            skipAtiAutoBaud = true
                        )
                        RawSerialProtocolBridge(
                            rawTransport = usbRaw,
                            profile = requestedRawProf,
                            customAdx = adx,
                            baudRate = baud
                        )
                    } else {
                        UsbSerialTransport(
                            context = appContext,
                            deviceId = target.deviceId,
                            deviceName = target.name,
                            chipFamily = target.chipFamily,
                            preferredBaud = target.preferredBaud
                        )
                    }
                }
                is ConnectionTarget.WifiTcp -> WifiTcpTransport(
                    context = appContext,
                    host = target.host,
                    port = target.port,
                    bindToWifiNetwork = true
                )
                is ConnectionTarget.DoipEthernet -> DoipTcpTransport(
                    context = appContext,
                    host = target.host,
                    port = target.port,
                    testerAddress = target.testerAddress,
                    initialEcuAddress = target.ecuAddress,
                    bindToWifiNetwork = true
                )
                is ConnectionTarget.Simulator -> SimulatedElmTransport(
                    profile = target.profile,
                    dynamicTelemetry = target.dynamicTelemetry
                )
            }
        }
    )

    val connectionState: StateFlow<ConnectionState> = connectionCoordinator.connectionState

    private val telemetryStore = LiveTelemetryStore()
    private val _liveSnapshot = MutableStateFlow(telemetryStore.snapshot())
    val liveSnapshot: StateFlow<LiveTelemetrySnapshot> = _liveSnapshot.asStateFlow()

    private val _selectedLivePids = MutableStateFlow<Set<Int>>(emptySet())
    val selectedLivePids: StateFlow<Set<Int>> = _selectedLivePids.asStateFlow()

    private val _appLanguage = MutableStateFlow(
        AppLanguage.fromCode(
            runCatching { storageRepository.loadAppSettingSync(SETTING_APP_LANGUAGE) }.getOrNull()
        )
    )
    val appLanguage: StateFlow<AppLanguage> = _appLanguage.asStateFlow()

    private val _activeProfile = MutableStateFlow(
        VehicleProtocolProfile.fromId(
            runCatching { storageRepository.loadAppSettingSync(SETTING_PROTOCOL_PROFILE) }.getOrNull()
        )
    )
    val activeProfile: StateFlow<VehicleProtocolProfile> = _activeProfile.asStateFlow()

    private val _usbOtgSettings = MutableStateFlow(
        UsbOtgSettings.decode(
            raw = runCatching { storageRepository.loadAppSettingSync(SETTING_USB_OTG_CONFIG) }.getOrNull(),
            fallbackProfile = _activeProfile.value
        )
    )
    val usbOtgSettings: StateFlow<UsbOtgSettings> = _usbOtgSettings.asStateFlow()

    private val _wifiEndpointSettings = MutableStateFlow(
        WifiEndpointSettings.decode(
            raw = runCatching { storageRepository.loadAppSettingSync(SETTING_WIFI_ENDPOINT_CONFIG) }.getOrNull(),
            fallbackProfile = _activeProfile.value
        )
    )
    val wifiEndpointSettings: StateFlow<WifiEndpointSettings> = _wifiEndpointSettings.asStateFlow()

    private val _customInitString = MutableStateFlow(
        runCatching { storageRepository.loadAppSettingSync(SETTING_CUSTOM_INIT) }.getOrNull().orEmpty()
    )
    val customInitString: StateFlow<String> = _customInitString.asStateFlow()

    private val _customProfiles = MutableStateFlow<List<CustomDefinitionRecord>>(emptyList())
    val customProfiles: StateFlow<List<CustomDefinitionRecord>> = _customProfiles.asStateFlow()

    private val _activeCustomProfileId = MutableStateFlow<String?>(null)
    val activeCustomProfileId: StateFlow<String?> = _activeCustomProfileId.asStateFlow()

    @Volatile
    private var userChangedLanguage: Boolean = false

    @Volatile
    private var userChangedProfile: Boolean = false

    @Volatile
    private var userChangedCustomInit: Boolean = false

    @Volatile
    private var userChangedUsbSettings: Boolean = false

    @Volatile
    private var userChangedWifiSettings: Boolean = false

    @Volatile
    private var userChangedCustomProfile: Boolean = false

    @Volatile
    private var activeCustomAdx: AdxProfile? = null

    @Volatile
    private var activeCustomObdb: ObdbProfile? = null

    private var activePollingEngine: LivePollingEngine? = null
    private var snapshotForwardJob: Job? = null
    private var discoveryJob: Job? = null
    private var connectJob: Deferred<ObdOutcome<AdapterInitReport>>? = null
    private var currentPollingScope: PollingScope = PollingScope.DASHBOARD
    private var currentPollingRate: PollingRatePreset = PollingRatePreset.BALANCED
    private var currentMultiPidEnabled: Boolean = false
    @Volatile
    private var multiPidRejectedTarget: ConnectionTarget? = null
    private var livePinsHydrated: Boolean = false

    private val _vehicles = MutableStateFlow<List<VehicleProfile>>(emptyList())
    val vehicles: StateFlow<List<VehicleProfile>> = _vehicles.asStateFlow()

    private val _activeVehicleId = MutableStateFlow<String?>(null)
    val activeVehicleId: StateFlow<String?> = _activeVehicleId.asStateFlow()

    private val _diagnosticSnapshot = MutableStateFlow(DiagnosticSnapshot())
    val diagnosticSnapshot: StateFlow<DiagnosticSnapshot> = _diagnosticSnapshot.asStateFlow()

    private val _savedSessions = MutableStateFlow<List<DiagnosticSessionSummary>>(emptyList())
    val savedSessions: StateFlow<List<DiagnosticSessionSummary>> = _savedSessions.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val telemetryRecorder = TelemetrySessionRecorder(
        repository = storageRepository,
        onFlushCompleted = { refreshHistoryAndStatsAsync() }
    )
    val recordingState: StateFlow<RecordingState> = telemetryRecorder.recordingState

    private val sessionPersistenceMutex = Mutex()
    private val recordingTransitionMutex = Mutex()
    private var activeSessionRecordId: String? = null
    private var diagnosticJob: Job? = null

    val appUpdateManager = AppUpdateManager(
        scope = appScope,
        updatesCacheDir = File(appContext.cacheDir, "updates"),
        currentVersionName = BuildConfig.VERSION_NAME,
        currentVersionCode = BuildConfig.VERSION_CODE,
        isDebugBuild = BuildConfig.DEBUG,
        initialSettings = AppUpdateSettings.decode(
            runCatching { storageRepository.loadAppSettingSync(SETTING_APP_UPDATE_CONFIG) }.getOrNull()
        ),
        persistSettings = { updated ->
            storageRepository.saveAppSetting(SETTING_APP_UPDATE_CONFIG, updated.encode())
        },
        networkClient = GitHubUpdateHttpClient(),
        hasNetwork = { requireValidated ->
            hasNetworkConnection(appContext, requireValidated)
        },
        isObdSessionActive = {
            val current = connectionState.value
            current !is ConnectionState.Disconnected && current !is ConnectionState.Error
        },
        canRequestPackageInstalls = { ApkInstallLauncher.canRequestPackageInstalls(appContext) },
        verifyApk = { file, version -> ApkInstallLauncher.verifyUpdateApk(appContext, file, version) }
    )
    val updateState: StateFlow<AppUpdateUiState> = appUpdateManager.state

    init {
        loadInitialPersistedState()
        observePreferencesForLivePolling()
        observeConnectionForPolling()
        appUpdateManager.initializeAndMaybeAutoCheck()
    }

    private fun isMultiPidPermittedForActiveTarget(): Boolean =
        currentMultiPidEnabled &&
            (multiPidRejectedTarget == null || multiPidRejectedTarget != connectionCoordinator.activeTarget.value)

    private fun observePreferencesForLivePolling() {
        appScope.launch {
            userPreferencesStore.preferences.collect { prefs ->
                val prevMultiPid = currentMultiPidEnabled
                currentPollingRate = prefs.pollingRate
                currentMultiPidEnabled = prefs.multiPidBatchingEnabled
                if (!prevMultiPid && prefs.multiPidBatchingEnabled) {
                    multiPidRejectedTarget = null
                }
                activePollingEngine?.updatePollingConfig(
                    preset = prefs.pollingRate,
                    enableMultiPid = isMultiPidPermittedForActiveTarget()
                )
                if (!livePinsHydrated) {
                    livePinsHydrated = true
                    if (_selectedLivePids.value.isEmpty() && prefs.pinnedLivePids.isNotEmpty()) {
                        _selectedLivePids.value = prefs.pinnedLivePids
                        activePollingEngine?.setSelectedLivePids(prefs.pinnedLivePids)
                    }
                }
            }
        }
    }

    private fun loadInitialPersistedState() {
        appScope.launch {
            val prefs = runCatching { userPreferencesStore.preferences.first() }.getOrNull()
            val storedLanguage = runCatching { storageRepository.loadAppSetting(SETTING_APP_LANGUAGE) }.getOrNull()
            if (storedLanguage == null && !userChangedLanguage && prefs != null && prefs.language != AppLanguage.ENGLISH) {
                storageRepository.saveAppSetting(SETTING_APP_LANGUAGE, prefs.language.code)
                _appLanguage.value = prefs.language
            }
            val storedProfileSetting = runCatching { storageRepository.loadAppSetting(SETTING_PROTOCOL_PROFILE) }.getOrNull()
            val storedUsbSetting = runCatching { storageRepository.loadAppSetting(SETTING_USB_OTG_CONFIG) }.getOrNull()
            val storedWifiSetting = runCatching { storageRepository.loadAppSetting(SETTING_WIFI_ENDPOINT_CONFIG) }.getOrNull()
            if (prefs != null) {
                val prof = VehicleProtocolProfile.fromId(prefs.protocolProfileId)
                if (!userChangedProfile && storedProfileSetting == null) {
                    _activeProfile.value = prof
                }
                if (!userChangedCustomInit &&
                    storageRepository.loadAppSetting(SETTING_CUSTOM_INIT) == null &&
                    prefs.customInitCommands.isNotBlank()
                ) {
                    _customInitString.value = prefs.customInitCommands
                }
            }
            val loadedCustom = storageRepository.listCustomProfiles()
            _customProfiles.value = loadedCustom
            if (!userChangedCustomProfile) {
                val activeCustomId = prefs?.activeCustomProfileId?.takeIf { id -> loadedCustom.any { it.id == id } }
                _activeCustomProfileId.value = activeCustomId
                applyLoadedCustomProfile(loadedCustom.firstOrNull { it.id == activeCustomId })
            }

            if (prefs != null && prefs.retentionPolicy != DataRetentionPolicy.UNLIMITED) {
                storageRepository.pruneByPolicy(prefs.retentionPolicy, System.currentTimeMillis())
            }
            val loadedVehicles = storageRepository.loadVehicles()
            val loadedActiveId = storageRepository.loadActiveVehicleId()
                ?: loadedVehicles.firstOrNull()?.id

            if (_vehicles.value.isEmpty() && loadedVehicles.isNotEmpty()) {
                _vehicles.value = loadedVehicles
                _activeVehicleId.value = loadedActiveId
                if (!userChangedProfile && storedProfileSetting == null) {
                    loadedVehicles.firstOrNull { it.id == loadedActiveId }?.protocolProfileId?.let { vpId ->
                        _activeProfile.value = VehicleProtocolProfile.fromId(vpId)
                    }
                }
            }
            if (!userChangedProfile && storedProfileSetting == null) {
                if (!userChangedUsbSettings && storedUsbSetting == null) {
                    _usbOtgSettings.value = UsbOtgSettings.defaultForProfile(_activeProfile.value)
                }
                if (!userChangedWifiSettings && storedWifiSetting == null) {
                    _wifiEndpointSettings.value = WifiEndpointSettings.defaultForProfile(_activeProfile.value)
                }
            }
            refreshHistoryAndStatsLocked()
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        userChangedLanguage = true
        _appLanguage.value = language
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_APP_LANGUAGE, language.code)
            userPreferencesStore.setLanguage(language)
        }
    }

    fun setVehicleProtocolProfile(
        profile: VehicleProtocolProfile,
        syncTransportDefaults: Boolean = true
    ) {
        userChangedProfile = true
        _activeProfile.value = profile
        val syncedUsb = if (syncTransportDefaults) {
            _usbOtgSettings.value.syncedWithProfile(profile)
                .takeIf { it != _usbOtgSettings.value }
                ?.also {
                    userChangedUsbSettings = true
                    _usbOtgSettings.value = it
                }
        } else {
            null
        }
        val syncedWifi = if (syncTransportDefaults) {
            _wifiEndpointSettings.value.syncedWithProfile(profile)
                .takeIf { it != _wifiEndpointSettings.value }
                ?.also {
                    userChangedWifiSettings = true
                    _wifiEndpointSettings.value = it
                }
        } else {
            null
        }
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_PROTOCOL_PROFILE, profile.id)
            userPreferencesStore.setProtocolProfileId(profile.id)
            syncedUsb?.let { storageRepository.saveAppSetting(SETTING_USB_OTG_CONFIG, it.encode()) }
            syncedWifi?.let { storageRepository.saveAppSetting(SETTING_WIFI_ENDPOINT_CONFIG, it.encode()) }
        }
    }

    fun setUsbOtgSettings(settings: UsbOtgSettings) {
        userChangedUsbSettings = true
        if (_usbOtgSettings.value == settings) return
        _usbOtgSettings.value = settings
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_USB_OTG_CONFIG, settings.encode())
        }
    }

    fun setWifiEndpointSettings(settings: WifiEndpointSettings) {
        userChangedWifiSettings = true
        if (_wifiEndpointSettings.value == settings) return
        _wifiEndpointSettings.value = settings
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_WIFI_ENDPOINT_CONFIG, settings.encode())
        }
    }

    fun setCustomInitString(raw: String) {
        userChangedCustomInit = true
        _customInitString.value = raw
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_CUSTOM_INIT, raw)
            userPreferencesStore.setCustomInitCommands(raw)
        }
    }

    suspend fun importCustomDefinition(fileName: String, rawContent: String): Result<CustomDefinitionRecord> {
        val trimmed = rawContent.trim()
        val isAdx = fileName.endsWith(".adx", ignoreCase = true) || trimmed.startsWith("<")
        return if (isAdx) {
            AdxDefinitionParser.parse(trimmed, fallbackName = fileName.removeSuffix(".adx")).map { parsed ->
                val rec = CustomDefinitionRecord(
                    id = UUID.randomUUID().toString(),
                    name = parsed.title,
                    kind = "ADX",
                    payload = trimmed,
                    byteSize = trimmed.toByteArray(Charsets.UTF_8).size,
                    updatedAtMs = System.currentTimeMillis()
                )
                storageRepository.upsertCustomProfile(rec)
                _customProfiles.value = storageRepository.listCustomProfiles()
                refreshHistoryAndStatsLocked()
                rec
            }
        } else {
            ObdbSignalSetParser.parse(trimmed, fallbackName = fileName.removeSuffix(".json")).map { parsed ->
                val rec = CustomDefinitionRecord(
                    id = UUID.randomUUID().toString(),
                    name = parsed.name,
                    kind = "OBDB",
                    payload = trimmed,
                    byteSize = trimmed.toByteArray(Charsets.UTF_8).size,
                    updatedAtMs = System.currentTimeMillis()
                )
                storageRepository.upsertCustomProfile(rec)
                _customProfiles.value = storageRepository.listCustomProfiles()
                refreshHistoryAndStatsLocked()
                rec
            }
        }
    }

    fun selectCustomProfile(id: String?) {
        userChangedCustomProfile = true
        val rec = _customProfiles.value.firstOrNull { it.id == id }
        _activeCustomProfileId.value = rec?.id
        applyLoadedCustomProfile(rec)
        appScope.launch {
            userPreferencesStore.setActiveCustomProfileId(rec?.id)
        }
    }

    fun deleteCustomProfile(id: String) {
        userChangedCustomProfile = true
        val deletingActive = _activeCustomProfileId.value == id
        if (deletingActive) {
            _activeCustomProfileId.value = null
            applyLoadedCustomProfile(null)
        }
        appScope.launch {
            storageRepository.deleteCustomProfile(id)
            val remaining = storageRepository.listCustomProfiles()
            _customProfiles.value = remaining
            if (deletingActive || userPreferencesStore.preferences.first().activeCustomProfileId == id) {
                userPreferencesStore.setActiveCustomProfileId(null)
                if (!deletingActive) {
                    _activeCustomProfileId.value = null
                    applyLoadedCustomProfile(null)
                }
            }
            refreshHistoryAndStatsLocked()
        }
    }

    suspend fun compactDatabase(): DatabaseMaintenanceResult {
        val res = storageRepository.compactAndOptimize()
        refreshHistoryAndStatsLocked()
        return res
    }

    suspend fun discoverDoipVehicles(): List<DoipVehicleAnnouncement> =
        DoipTcpTransport.discoverVehiclesUdp()

    private fun applyLoadedCustomProfile(rec: CustomDefinitionRecord?) {
        if (rec == null) {
            activeCustomAdx = null
            activeCustomObdb = null
            PidCatalog.clearDynamicDefinitions()
            if (connectionState.value.isSessionActive) {
                telemetryStore.replaceDynamicSupportedPids(emptyList(), PidCatalog::isBuiltIn)
            }
            _liveSnapshot.value = telemetryStore.snapshot()
            return
        }
        val registeredDefs = if (rec.kind == "ADX") {
            val parsed = AdxDefinitionParser.parse(rec.payload, rec.name).getOrNull()
            activeCustomAdx = parsed
            activeCustomObdb = null
            parsed?.pidDefinitions.orEmpty()
        } else {
            val parsed = ObdbSignalSetParser.parse(rec.payload, rec.name).getOrNull()
            activeCustomObdb = parsed
            activeCustomAdx = null
            parsed?.pidDefinitions.orEmpty()
        }
        PidCatalog.registerDynamicDefinitions(registeredDefs)
        if (connectionState.value.isSessionActive) {
            telemetryStore.replaceDynamicSupportedPids(
                newDynamicPids = registeredDefs.map { it.pid },
                isBuiltIn = PidCatalog::isBuiltIn
            )
            _liveSnapshot.value = telemetryStore.snapshot()
        }
    }

    fun setPollingScope(scope: PollingScope) {
        currentPollingScope = scope
        activePollingEngine?.setScope(scope)
    }

    fun toggleLivePidSelection(pid: Int) {
        var nextPins: Set<Int> = emptySet()
        _selectedLivePids.update { current ->
            nextPins = if (pid in current) current - pid else current + pid
            activePollingEngine?.setSelectedLivePids(nextPins)
            nextPins
        }
        appScope.launch {
            userPreferencesStore.setPinnedLivePids(nextPins)
        }
    }

    fun clearLivePidSelections() {
        _selectedLivePids.value = emptySet()
        activePollingEngine?.setSelectedLivePids(emptySet())
        appScope.launch {
            userPreferencesStore.setPinnedLivePids(emptySet())
        }
    }

    fun resetLiveSessionStats() {
        telemetryStore.resetSessionStats()
        _liveSnapshot.value = telemetryStore.snapshot()
    }

    fun connectAdapterAsync(
        target: ConnectionTarget,
        preferredProtocol: ObdProtocol,
        vehicleProfile: VehicleProtocolProfile = _activeProfile.value
    ): Deferred<ObdOutcome<AdapterInitReport>> {
        connectJob?.cancel()
        multiPidRejectedTarget = null
        val sanitizedCustom = VehicleProtocolProfile.parseAndSanitizeCustomAtCommands(_customInitString.value)
        val deferred = appScope.async(Dispatchers.IO) {
            connectionCoordinator.connect(
                target = target,
                preferredProtocol = preferredProtocol,
                vehicleProfile = vehicleProfile,
                customInitCommands = sanitizedCustom
            )
        }
        connectJob = deferred
        return deferred
    }

    fun disconnectAdapter() {
        connectJob?.cancel()
        connectJob = null
        multiPidRejectedTarget = null
        appScope.launch(Dispatchers.IO) {
            connectionCoordinator.disconnect()
        }
    }

    private fun observeConnectionForPolling() {
        appScope.launch {
            connectionCoordinator.connectionState.collect { state ->
                when (state) {
                    is ConnectionState.SessionReady -> {
                        discoveryJob?.cancel()
                        discoveryJob = appScope.launch {
                            startDiscoveryAndPolling()
                        }
                    }
                    ConnectionState.Disconnected,
                    is ConnectionState.Error,
                    is ConnectionState.Connecting -> {
                        discoveryJob?.cancel()
                        discoveryJob = null
                        stopPollingAndReset()
                    }
                    is ConnectionState.AdapterConnected,
                    is ConnectionState.AdapterInitialized,
                    is ConnectionState.VehicleBusDetected -> Unit
                }
            }
        }
    }

    private suspend fun startDiscoveryAndPolling() {
        stopPollingOnly()
        telemetryRecorder.stopRecording()
        finalizeActiveSessionRecord()
        diagnosticJob?.cancel()
        diagnosticJob = null
        _diagnosticSnapshot.value = DiagnosticSnapshot()

        val session = connectionCoordinator.activeSession.value ?: return
        val initReport = connectionCoordinator.initReport.value ?: return

        recordConnectedAdapter(initReport.firmwareId, initReport.protocolDescription ?: initReport.protocol.displayName)

        val activeProf = initReport.vehicleProfile
        val discovered = withContext(Dispatchers.IO) {
            if (activeProf.supportsMode01Fallback && initReport.jobdLocalPids.isEmpty()) {
                PidDiscoveryService.discoverMode01(
                    session = session,
                    protocolFamily = initReport.protocol.family,
                    initialBlock00 = initReport.initialSupportedPids
                )
            } else {
                com.kaivylabs.kivitunerobd.diagnostic.obd.DiscoveredPidSet(emptySet(), emptyMap())
            }
        }
        if (discovered.linkLostReason != null) {
            appScope.launch {
                connectionCoordinator.refreshCommandTraces()
                connectionCoordinator.reconnectIfAllowed(expectedSession = session)
            }
            return
        }
        if (connectionCoordinator.activeSession.value !== session) return
        val pollablePids = linkedSetOf<Int>().apply {
            addAll(discovered.pollableSensorPids)
            addAll(initReport.jobdSupportedPids)
            when (activeProf) {
                VehicleProtocolProfile.UDS_EV_ZEVON_UDS,
                VehicleProtocolProfile.DOIP_ETHERNET_UDS -> {
                    addAll(
                        listOf(
                            0x0D, 0x42,
                            PidCatalog.EXT_EV_SOC, PidCatalog.EXT_EV_SOH,
                            PidCatalog.EXT_EV_PACK_VOLTAGE, PidCatalog.EXT_EV_PACK_CURRENT,
                            PidCatalog.EXT_EV_PACK_POWER, PidCatalog.EXT_EV_PACK_TEMP,
                            PidCatalog.EXT_EV_CELL_MAX, PidCatalog.EXT_EV_CELL_MIN
                        )
                    )
                    if (activeProf == VehicleProtocolProfile.DOIP_ETHERNET_UDS) {
                        addAll(listOf(0x0C, 0x05))
                    }
                }
                VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY -> {
                    addAll(
                        listOf(
                            0x0C, 0x0D, 0x05, 0x0F, 0x42, 0x5C, 0x62,
                            PidCatalog.EXT_J1939_OIL_PRESSURE,
                            PidCatalog.EXT_J1939_BOOST_PRESSURE,
                            PidCatalog.EXT_J1939_FUEL_PRESSURE
                        )
                    )
                }
                VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER -> {
                    addAll(
                        listOf(
                            0x0C, 0x0D, 0x05, 0x0F, 0x11, 0x0B, 0x42, 0x0E,
                            PidCatalog.EXT_ALDL_IAC_STEPS,
                            PidCatalog.EXT_ALDL_O2_VOLTAGE,
                            PidCatalog.EXT_ALDL_INJ_PW_MS,
                            PidCatalog.EXT_ALDL_KNOCK_RETARD
                        )
                    )
                    activeCustomAdx?.pidDefinitions?.forEach { add(it.pid) }
                }
                VehicleProtocolProfile.RAW_KLINE_DIRECT -> {
                    if (discovered.pollableSensorPids.isEmpty() && initReport.jobdSupportedPids.isEmpty()) {
                        addAll(listOf(0x0C, 0x0D, 0x05, 0x0F, 0x11))
                    }
                }
                else -> Unit
            }
            activeCustomObdb?.pidDefinitions?.forEach { add(it.pid) }
        }
        if (activeProf.supportsMode01Fallback && initReport.jobdLocalPids.isEmpty() && pollablePids.isEmpty()) {
            val core = withContext(Dispatchers.IO) {
                PidDiscoveryService.probeCorePids(
                    session = session,
                    protocolFamily = initReport.protocol.family
                )
            }
            if (core.linkLostReason != null) {
                appScope.launch {
                    connectionCoordinator.refreshCommandTraces()
                    connectionCoordinator.reconnectIfAllowed(expectedSession = session)
                }
                return
            }
            pollablePids.addAll(core.pollableSensorPids)
        }
        if (connectionCoordinator.activeSession.value !== session) return
        telemetryStore.startSession(pollablePids)
        initReport.batteryVoltage?.let { volts ->
            telemetryStore.recordAdapterVoltage(volts, System.currentTimeMillis())
        }
        _liveSnapshot.value = telemetryStore.snapshot()

        // Update active vehicle metadata and persist to SQLite.
        val currentVehicleId = _activeVehicleId.value
        if (currentVehicleId != null && !connectionCoordinator.isSimulatedSession.value) {
            var updatedVehicle: VehicleProfile? = null
            _vehicles.update { list ->
                list.map { v ->
                    if (v.id == currentVehicleId) {
                        v.copy(
                            protocol = initReport.protocolDescription ?: initReport.protocol.displayName,
                            supportedPidCount = pollablePids.size
                        ).also { updatedVehicle = it }
                    } else {
                        v
                    }
                }
            }
            updatedVehicle?.let { v ->
                appScope.launch {
                    storageRepository.upsertVehicle(v)
                    refreshHistoryAndStatsLocked()
                }
            }
        }

        val isSlowLegacyProtocol = initReport.protocol.family == ProtocolFamily.LEGACY ||
            initReport.protocol.family == ProtocolFamily.UNKNOWN ||
            activeProf == VehicleProtocolProfile.GM_ALDL_OPEL_BLAZER ||
            activeProf == VehicleProtocolProfile.RAW_KLINE_DIRECT
        val enginePollTimeoutMs = if (isSlowLegacyProtocol) 3_500L else 2_500L
        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = telemetryStore,
            supportsMultiPid = activeProf.transportMode == ProtocolTransportMode.ELM327,
            pollTimeoutMs = enginePollTimeoutMs,
            onReadingsDecoded = { readings ->
                telemetryRecorder.enqueue(readings)
            },
            onLinkLost = {
                appScope.launch {
                    connectionCoordinator.refreshCommandTraces()
                    connectionCoordinator.reconnectIfAllowed(expectedSession = session)
                }
            },
            vehicleProfile = activeProf,
            customAdx = activeCustomAdx,
            customObdb = activeCustomObdb,
            customAdxProvider = { activeCustomAdx },
            customObdbProvider = { activeCustomObdb },
            customInitCommands = VehicleProtocolProfile.parseAndSanitizeCustomAtCommands(_customInitString.value),
            mode01AdvertisedPids = if (activeProf.group == ProtocolGroup.JOBD_JAPAN ||
                (activeProf == VehicleProtocolProfile.RAW_KLINE_DIRECT && initReport.jobdLocalPids.isNotEmpty())
            ) {
                discovered.pollableSensorPids
            } else {
                null
            },
            negotiatedInitCommands = initReport.negotiatedInitCommands,
            jobdLocalPids = initReport.jobdLocalPids,
            optimizeSingleEcuResponseTimer = initReport.respondingEcus.size <= 1,
            onMultiPidRejected = {
                multiPidRejectedTarget = connectionCoordinator.activeTarget.value
            }
        ).apply {
            updatePollingConfig(currentPollingRate, isMultiPidPermittedForActiveTarget())
            setScope(currentPollingScope)
            setSelectedLivePids(_selectedLivePids.value)
        }
        activePollingEngine = engine

        snapshotForwardJob = appScope.launch {
            engine.snapshot.collect { snap ->
                _liveSnapshot.value = snap
            }
        }
        engine.start(appScope)
    }

    private suspend fun stopPollingOnly() {
        snapshotForwardJob?.cancel()
        snapshotForwardJob = null
        activePollingEngine?.stop()
        activePollingEngine = null
    }

    private suspend fun stopPollingAndReset() {
        stopPollingOnly()
        recordingTransitionMutex.withLock {
            telemetryRecorder.stopRecording()
        }
        finalizeActiveSessionRecord()
        diagnosticJob?.cancel()
        diagnosticJob = null
        _diagnosticSnapshot.value = DiagnosticSnapshot()
        telemetryStore.resetDisconnected()
        _liveSnapshot.value = telemetryStore.snapshot()
        refreshHistoryAndStatsLocked()
    }

    fun startTelemetryRecording() {
        if (!connectionState.value.isSessionActive || recordingState.value.isRecording) return
        appScope.launch {
            recordingTransitionMutex.withLock {
                if (!connectionState.value.isSessionActive || recordingState.value.isRecording) return@withLock
                val sessionId = ensureActiveSessionRecordId()
                telemetryRecorder.startRecording(sessionId, appScope)
                refreshHistoryAndStatsLocked()
            }
        }
    }

    fun stopTelemetryRecording() {
        if (!recordingState.value.isRecording) return
        appScope.launch {
            recordingTransitionMutex.withLock {
                if (!recordingState.value.isRecording) return@withLock
                telemetryRecorder.stopRecording()
                refreshHistoryAndStatsLocked()
            }
        }
    }

    fun clearDiagnosticError() {
        _diagnosticSnapshot.update { it.copy(errorMessage = null) }
    }

    fun runDtcScan() {
        launchDiagnostic(DiagnosticOperation.SCAN_DTCS) { service ->
            when (val res = service.scanDtcs()) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(dtcScan = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runClearDtcs() {
        launchDiagnostic(DiagnosticOperation.CLEAR_DTCS) { service ->
            when (val res = service.clearDtcs()) {
                is ObdOutcome.Success -> {
                    val refreshedScan = (service.scanDtcs() as? ObdOutcome.Success)?.value
                    val refreshedReadiness = (service.readReadiness(thisDriveCycle = false) as? ObdOutcome.Success)?.value
                    _diagnosticSnapshot.update { current ->
                        current.copy(
                            lastClear = res.value,
                            dtcScan = refreshedScan ?: current.dtcScan,
                            tcmScan = null,
                            readiness = refreshedReadiness ?: current.readiness,
                            freezeFrame = null,
                            errorMessage = null
                        )
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runTcmScan() {
        launchDiagnostic(DiagnosticOperation.SCAN_TCM) { service ->
            when (val res = service.scanTcmReadOnly()) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(tcmScan = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runFreezeFrameRead(frameIndex: Int = 0) {
        launchDiagnostic(DiagnosticOperation.FREEZE_FRAME) { service ->
            when (val res = service.readFreezeFrame(frameIndex)) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(freezeFrame = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runReadinessRead(thisDriveCycle: Boolean = false) {
        launchDiagnostic(DiagnosticOperation.READINESS) { service ->
            when (val res = service.readReadiness(thisDriveCycle = thisDriveCycle)) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(readiness = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runMode06Read() {
        launchDiagnostic(DiagnosticOperation.MODE06) { service ->
            when (val res = service.readOnBoardMonitors()) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(mode06 = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runMode05Read() {
        launchDiagnostic(DiagnosticOperation.MODE05) { service ->
            when (val res = service.readO2MonitorTests()) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(mode05 = res.value, errorMessage = null)
                    }
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    fun runVehicleInfoRead() {
        launchDiagnostic(DiagnosticOperation.VEHICLE_INFO) { service ->
            when (val res = service.readVehicleInfo()) {
                is ObdOutcome.Success -> {
                    _diagnosticSnapshot.update {
                        it.copy(vehicleInfo = res.value, errorMessage = null)
                    }
                    syncVehicleIdentity(res.value)
                    persistCurrentDiagnosticSession()
                }
                else -> _diagnosticSnapshot.update {
                    it.copy(errorMessage = DiagnosticService.describeOutcomeFailure(res))
                }
            }
        }
    }

    suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry> =
        storageRepository.loadSessionDtcs(sessionId)

    suspend fun loadSessionPlaybackFrames(sessionId: String): List<PlaybackFrame> {
        val samples = storageRepository.loadSessionSamples(sessionId)
        return withContext(Dispatchers.Default) {
            SessionPlaybackBuilder.buildFrames(samples)
        }
    }

    suspend fun exportSessionCsv(
        sessionId: String,
        unitPreferences: UnitPreferences,
        outputStream: OutputStream
    ): Int = withContext(Dispatchers.IO) {
        val session = storageRepository.getSession(sessionId)
            ?: throw IllegalStateException("Saved session no longer exists.")
        OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
            val rows = CsvSessionExporter.export(
                session = session,
                repository = storageRepository,
                unitPreferences = unitPreferences,
                out = writer
            )
            writer.flush()
            rows
        }
    }

    fun deleteSavedSession(sessionId: String) {
        appScope.launch {
            recordingTransitionMutex.withLock {
                if (recordingState.value.sessionId == sessionId) {
                    telemetryRecorder.stopRecording()
                }
                sessionPersistenceMutex.withLock {
                    if (activeSessionRecordId == sessionId) {
                        activeSessionRecordId = null
                    }
                }
                storageRepository.deleteSession(sessionId)
                refreshHistoryAndStatsLocked()
            }
        }
    }

    suspend fun applyRetentionPolicy(policy: DataRetentionPolicy): Int {
        userPreferencesStore.setRetentionPolicy(policy)
        val deleted = storageRepository.pruneByPolicy(policy, System.currentTimeMillis())
        refreshHistoryAndStatsLocked()
        return deleted
    }

    suspend fun pruneHistoryNow(policy: DataRetentionPolicy): Int {
        val deleted = storageRepository.pruneByPolicy(policy, System.currentTimeMillis())
        refreshHistoryAndStatsLocked()
        return deleted
    }

    fun clearAllSavedHistory() {
        appScope.launch {
            recordingTransitionMutex.withLock {
                telemetryRecorder.stopRecording()
                sessionPersistenceMutex.withLock {
                    activeSessionRecordId = null
                }
                storageRepository.clearAllHistory()
                refreshHistoryAndStatsLocked()
            }
        }
    }

    private fun launchDiagnostic(
        operation: DiagnosticOperation,
        action: suspend (DiagnosticService) -> Unit
    ) {
        val session = connectionCoordinator.activeSession.value
        val initReport = connectionCoordinator.initReport.value
        if (session == null || initReport == null || !connectionState.value.isSessionActive) {
            _diagnosticSnapshot.update {
                if (it.busyOperation != null) it
                else it.copy(errorMessage = "Connect an adapter to a powered vehicle before running diagnostics.")
            }
            return
        }
        var claimed = false
        _diagnosticSnapshot.update { current ->
            if (current.busyOperation != null) {
                current
            } else {
                claimed = true
                current.copy(busyOperation = operation, errorMessage = null)
            }
        }
        if (!claimed) return

        val supportsKwp = initReport.protocol.isKwp ||
            initReport.protocol.family == ProtocolFamily.LEGACY ||
            initReport.protocol.family == ProtocolFamily.UNKNOWN ||
            initReport.vehicleProfile.group == ProtocolGroup.JOBD_JAPAN ||
            initReport.vehicleProfile == VehicleProtocolProfile.RAW_KLINE_DIRECT
        val service = DiagnosticService(
            session = session,
            protocolFamily = initReport.protocol.family,
            vehicleProfile = initReport.vehicleProfile,
            customInitCommands = VehicleProtocolProfile.parseAndSanitizeCustomAtCommands(_customInitString.value),
            negotiatedInitCommands = initReport.negotiatedInitCommands,
            supportsKwpServices = supportsKwp,
            protocol = initReport.protocol,
            respondingEcus = initReport.respondingEcus
        )
        val job = appScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                withContext(Dispatchers.IO) {
                    action(service)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _diagnosticSnapshot.update {
                    it.copy(errorMessage = e.message ?: "Diagnostic request failed.")
                }
            } finally {
                _diagnosticSnapshot.update { current ->
                    if (diagnosticJob === currentJob && current.busyOperation == operation) {
                        current.copy(busyOperation = null)
                    } else {
                        current
                    }
                }
            }
        }
        diagnosticJob = job
        job.start()
    }

    private fun syncVehicleIdentity(info: VehicleInfoResult) {
        if (connectionCoordinator.isSimulatedSession.value) return
        val currentId = _activeVehicleId.value ?: return
        val initProtocol = connectionCoordinator.initReport.value?.let {
            it.protocolDescription ?: it.protocol.displayName
        }
        var persisted: VehicleProfile? = null
        _vehicles.update { list ->
            list.map { v ->
                if (v.id == currentId) {
                    v.copy(
                        vin = info.vin ?: v.vin,
                        protocol = initProtocol ?: v.protocol,
                        calibrationId = info.summaryCalibrationId ?: v.calibrationId,
                        cvn = info.summaryCvn ?: v.cvn
                    ).also { persisted = it }
                } else {
                    v
                }
            }
        }
        persisted?.let { v ->
            appScope.launch {
                storageRepository.upsertVehicle(v)
                refreshHistoryAndStatsLocked()
            }
        }
    }

    private suspend fun ensureActiveSessionRecordId(): String = sessionPersistenceMutex.withLock {
        activeSessionRecordId?.let { return@withLock it }
        val newId = UUID.randomUUID().toString()
        val target = connectionCoordinator.activeTarget.value
        val initReport = connectionCoordinator.initReport.value
        val protocolLabel = initReport?.let { it.protocolDescription ?: it.protocol.displayName }
            ?: (connectionState.value as? ConnectionState.SessionReady)?.protocolName

        val summary = DiagnosticSessionSummary(
            id = newId,
            vehicleId = _activeVehicleId.value,
            adapterName = target?.label ?: "ELM327 Adapter",
            protocolName = protocolLabel,
            isSimulated = connectionCoordinator.isSimulatedSession.value,
            startedAtMs = System.currentTimeMillis(),
            endedAtMs = null,
            milOn = _diagnosticSnapshot.value.dtcScan?.milOn ?: _diagnosticSnapshot.value.readiness?.milOn,
            dtcSummary = null,
            readinessSummary = null,
            reportText = null,
            sampleCount = 0
        )
        storageRepository.createSession(summary)
        activeSessionRecordId = newId
        newId
    }

    private suspend fun finalizeActiveSessionRecord() {
        val sessionId = sessionPersistenceMutex.withLock {
            val id = activeSessionRecordId
            activeSessionRecordId = null
            id
        } ?: return
        storageRepository.finishSession(sessionId, System.currentTimeMillis())
    }

    private suspend fun persistCurrentDiagnosticSession() {
        val sessionId = ensureActiveSessionRecordId()
        val snapshot = _diagnosticSnapshot.value
        val activeVehicle = _vehicles.value.firstOrNull { it.id == _activeVehicleId.value }
        val initProtocol = connectionCoordinator.initReport.value?.let {
            it.protocolDescription ?: it.protocol.displayName
        } ?: activeVehicle?.protocol
        val units = runCatching { userPreferencesStore.preferences.first().units }
            .getOrDefault(UnitPreferences())

        val dtcSummary = snapshot.dtcScan?.let {
            "${it.stored.size} stored | ${it.pending.size} pending | ${it.permanent.size} perm"
        } ?: snapshot.tcmScan?.takeIf { it.status == TcmScanStatus.RESPONDED }?.let {
            "TCM ${it.stored.size} stored | ${it.pending.size} pending"
        }
        val readinessSummary = snapshot.readiness?.let {
            "${it.readyCount}/${it.totalSupportedCount} ready"
        }
        val milOn = snapshot.dtcScan?.milOn ?: snapshot.readiness?.milOn
        val reportText = DiagnosticReportFormatter.format(
            vehicle = activeVehicle,
            protocolName = initProtocol,
            isSimulated = connectionCoordinator.isSimulatedSession.value,
            dtcResult = snapshot.dtcScan,
            readiness = snapshot.readiness,
            freezeFrame = snapshot.freezeFrame,
            vehicleInfo = snapshot.vehicleInfo,
            mode06 = snapshot.mode06,
            mode05 = snapshot.mode05,
            unitPreferences = units,
            generatedAtMs = System.currentTimeMillis(),
            vehicleProfile = connectionCoordinator.activeProfile.value,
            tcmResult = snapshot.tcmScan
        )

        storageRepository.updateSessionDiagnosticSummary(
            sessionId = sessionId,
            vehicleId = activeVehicle?.id,
            milOn = milOn,
            dtcSummary = dtcSummary,
            readinessSummary = readinessSummary,
            reportText = reportText
        )
        val combinedDtcs = buildList {
            val seen = hashSetOf<Triple<String, String, com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus>>()
            snapshot.dtcScan?.allCodes.orEmpty().forEach { rec ->
                val key = Triple(rec.ecuAddress.uppercase(), rec.code.substringBefore('-').uppercase(), rec.status)
                if (seen.add(key)) add(rec)
            }
            snapshot.tcmScan?.allCodes.orEmpty().forEach { rec ->
                val key = Triple(rec.ecuAddress.uppercase(), rec.code.substringBefore('-').uppercase(), rec.status)
                if (seen.add(key)) add(rec)
            }
        }
        if (combinedDtcs.isNotEmpty() || snapshot.dtcScan != null) {
            storageRepository.replaceSessionDtcs(sessionId, combinedDtcs)
        }
        refreshHistoryAndStatsLocked()
    }

    private fun recordConnectedAdapter(firmware: String?, protocolLabel: String?) {
        val target = connectionCoordinator.activeTarget.value ?: return
        val (type, name, address) = when (target) {
            is ConnectionTarget.BluetoothClassic -> Triple("BLUETOOTH_CLASSIC", target.name, target.address)
            is ConnectionTarget.Ble -> Triple("BLE", target.name, target.address)
            is ConnectionTarget.UsbSerial -> Triple("USB_OTG", target.name, "${target.vendorId}:${target.productId}")
            is ConnectionTarget.WifiTcp -> Triple("WIFI_TCP", target.name, "${target.host}:${target.port}")
            is ConnectionTarget.DoipEthernet -> Triple("DOIP_ETHERNET", target.name, "${target.host}:${target.port}")
            is ConnectionTarget.Simulator -> Triple("SIMULATOR", target.label, target.profile.name)
        }
        val isClone = connectionCoordinator.capabilityReport.value?.flagsFakeOkClone == true
        appScope.launch {
            storageRepository.recordAdapterConnection(
                AdapterHistoryRecord(
                    id = "$type:$address",
                    transportType = type,
                    name = name,
                    address = address,
                    firmware = firmware,
                    isFakeOkClone = isClone,
                    lastProtocol = protocolLabel,
                    lastConnectedMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun refreshHistoryAndStatsAsync() {
        appScope.launch {
            refreshHistoryAndStatsLocked()
        }
    }

    private suspend fun refreshHistoryAndStatsLocked() {
        _savedSessions.value = storageRepository.listSessions(limit = 100)
        _storageStats.value = storageRepository.storageStats()
    }

    fun addOrUpdateVehicle(
        id: String? = null,
        manufacturer: String,
        model: String,
        modelYear: Int?,
        engineInfo: String,
        vin: String?,
        protocolProfileId: String? = null
    ): VehicleProfile {
        val resolvedId = id ?: UUID.randomUUID().toString()
        val existing = _vehicles.value.firstOrNull { it.id == resolvedId }
        val resolvedProfileId = protocolProfileId ?: existing?.protocolProfileId
        val profile = VehicleProfile(
            id = resolvedId,
            manufacturer = manufacturer.trim(),
            model = model.trim(),
            modelYear = modelYear,
            engineInfo = engineInfo.trim(),
            vin = vin?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            protocol = existing?.protocol,
            calibrationId = existing?.calibrationId,
            cvn = existing?.cvn,
            supportedPidCount = existing?.supportedPidCount,
            protocolProfileId = resolvedProfileId,
            customProfileId = existing?.customProfileId
        )
        _vehicles.update { current ->
            val index = current.indexOfFirst { it.id == resolvedId }
            if (index >= 0) {
                current.toMutableList().apply { set(index, profile) }
            } else {
                current + profile
            }
        }
        val selectedId = if (_activeVehicleId.value == null || id == null) {
            _activeVehicleId.value = resolvedId
            resolvedId
        } else {
            _activeVehicleId.value
        }
        if (selectedId == resolvedId && resolvedProfileId != null) {
            setVehicleProtocolProfile(VehicleProtocolProfile.fromId(resolvedProfileId))
        }
        appScope.launch {
            storageRepository.upsertVehicle(profile)
            storageRepository.setActiveVehicle(selectedId)
            refreshHistoryAndStatsLocked()
        }
        return profile
    }

    fun selectVehicle(id: String) {
        val selected = _vehicles.value.firstOrNull { it.id == id } ?: return
        _activeVehicleId.value = id
        selected.protocolProfileId?.let { vpId ->
            setVehicleProtocolProfile(VehicleProtocolProfile.fromId(vpId))
        }
        appScope.launch {
            storageRepository.setActiveVehicle(id)
        }
    }

    fun deleteVehicle(id: String) {
        _vehicles.update { list -> list.filterNot { it.id == id } }
        if (_activeVehicleId.value == id) {
            _activeVehicleId.value = _vehicles.value.firstOrNull()?.id
        }
        val nextActive = _activeVehicleId.value
        appScope.launch {
            storageRepository.deleteVehicle(id)
            storageRepository.setActiveVehicle(nextActive)
            refreshHistoryAndStatsLocked()
        }
    }

    fun checkForUpdates(manual: Boolean = true) {
        appUpdateManager.checkForUpdates(manual = manual)
    }

    fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        appUpdateManager.setAutoCheckEnabled(enabled)
    }

    fun downloadAvailableUpdate() {
        appUpdateManager.downloadAvailableUpdate()
    }

    fun cancelUpdateDownload() {
        appUpdateManager.cancelDownload()
    }

    fun skipAvailableUpdate() {
        appUpdateManager.skipCurrentRelease()
    }

    fun refreshUpdateInstallPermission() {
        appUpdateManager.refreshInstallPermission()
    }

    fun reportUpdateInstallLaunchFailure(detail: String?) {
        appUpdateManager.reportInstallLaunchFailure(detail)
    }

    fun clearCachedUpdate() {
        appUpdateManager.clearCachedUpdate()
    }

    private fun hasNetworkConnection(context: Context, requireValidated: Boolean): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        if (requireValidated && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return false
        }
        return true
    }

    companion object {
        private const val SETTING_APP_LANGUAGE = "app_language"
        private const val SETTING_PROTOCOL_PROFILE = "protocol_profile_id"
        private const val SETTING_CUSTOM_INIT = "custom_init_commands"
        private const val SETTING_USB_OTG_CONFIG = "usb_otg_config"
        private const val SETTING_WIFI_ENDPOINT_CONFIG = "wifi_endpoint_config"
        private const val SETTING_APP_UPDATE_CONFIG = "app_update_settings"
    }
}

package com.kaivylabs.kivitunerobd.app

import android.content.Context
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.data.preferences.UserPreferencesStore
import com.kaivylabs.kivitunerobd.data.storage.AdapterHistoryRecord
import com.kaivylabs.kivitunerobd.data.storage.CsvSessionExporter
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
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
import com.kaivylabs.kivitunerobd.diagnostic.obd.VehicleInfoResult
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessReport
import com.kaivylabs.kivitunerobd.transport.ConnectionCoordinator
import com.kaivylabs.kivitunerobd.transport.ConnectionTarget
import com.kaivylabs.kivitunerobd.transport.ble.BleGattTransport
import com.kaivylabs.kivitunerobd.transport.bluetooth.BluetoothClassicTransport
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatedElmTransport
import com.kaivylabs.kivitunerobd.transport.usb.UsbSerialTransport
import com.kaivylabs.kivitunerobd.transport.wifi.WifiTcpTransport
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    FREEZE_FRAME,
    READINESS,
    MODE06,
    MODE05,
    VEHICLE_INFO
}

data class DiagnosticSnapshot(
    val busyOperation: DiagnosticOperation? = null,
    val dtcScan: DtcScanResult? = null,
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
                is ConnectionTarget.UsbSerial -> UsbSerialTransport(
                    context = appContext,
                    deviceId = target.deviceId,
                    deviceName = target.name,
                    chipFamily = target.chipFamily,
                    preferredBaud = target.preferredBaud
                )
                is ConnectionTarget.WifiTcp -> WifiTcpTransport(
                    context = appContext,
                    host = target.host,
                    port = target.port,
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

    private var activePollingEngine: LivePollingEngine? = null
    private var snapshotForwardJob: Job? = null
    private var connectJob: Deferred<ObdOutcome<AdapterInitReport>>? = null
    private var currentPollingScope: PollingScope = PollingScope.DASHBOARD
    private var currentPollingRate: PollingRatePreset = PollingRatePreset.BALANCED
    private var currentMultiPidEnabled: Boolean = true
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
    private var activeSessionRecordId: String? = null
    private var diagnosticJob: Job? = null

    init {
        loadInitialPersistedState()
        observePreferencesForLivePolling()
        observeConnectionForPolling()
    }

    private fun observePreferencesForLivePolling() {
        appScope.launch {
            userPreferencesStore.preferences.collect { prefs ->
                currentPollingRate = prefs.pollingRate
                currentMultiPidEnabled = prefs.multiPidBatchingEnabled
                activePollingEngine?.updatePollingConfig(
                    preset = prefs.pollingRate,
                    enableMultiPid = prefs.multiPidBatchingEnabled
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
            if (storedLanguage == null && prefs != null && prefs.language != AppLanguage.ENGLISH) {
                storageRepository.saveAppSetting(SETTING_APP_LANGUAGE, prefs.language.code)
                _appLanguage.value = prefs.language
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
            }
            refreshHistoryAndStatsLocked()
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        _appLanguage.value = language
        appScope.launch {
            storageRepository.saveAppSetting(SETTING_APP_LANGUAGE, language.code)
            userPreferencesStore.setLanguage(language)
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
        preferredProtocol: ObdProtocol
    ): Deferred<ObdOutcome<AdapterInitReport>> {
        connectJob?.cancel()
        val deferred = appScope.async(Dispatchers.IO) {
            connectionCoordinator.connect(target, preferredProtocol)
        }
        connectJob = deferred
        return deferred
    }

    fun disconnectAdapter() {
        connectJob?.cancel()
        connectJob = null
        appScope.launch(Dispatchers.IO) {
            connectionCoordinator.disconnect()
        }
    }

    private fun observeConnectionForPolling() {
        appScope.launch {
            connectionCoordinator.connectionState.collectLatest { state ->
                when (state) {
                    is ConnectionState.SessionReady -> startDiscoveryAndPolling()
                    ConnectionState.Disconnected, is ConnectionState.Error -> stopPollingAndReset()
                    else -> Unit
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

        val discovered = withContext(Dispatchers.IO) {
            PidDiscoveryService.discoverMode01(
                session = session,
                protocolFamily = initReport.protocol.family,
                initialBlock00 = initReport.initialSupportedPids
            )
        }
        val pollablePids = discovered.pollableSensorPids
        telemetryStore.startSession(pollablePids)
        initReport.batteryVoltage?.let { volts ->
            telemetryStore.recordAdapterVoltage(volts, System.currentTimeMillis())
        }
        _liveSnapshot.value = telemetryStore.snapshot()

        // Update active vehicle metadata and persist to SQLite.
        val currentVehicleId = _activeVehicleId.value
        if (currentVehicleId != null) {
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

        val engine = LivePollingEngine(
            session = session,
            protocol = initReport.protocol,
            store = telemetryStore,
            supportsMultiPid = true,
            onReadingsDecoded = { readings ->
                telemetryRecorder.enqueue(readings)
            },
            onLinkLost = {
                appScope.launch {
                    connectionCoordinator.reconnectIfAllowed()
                }
            }
        ).apply {
            updatePollingConfig(currentPollingRate, currentMultiPidEnabled)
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
        telemetryRecorder.stopRecording()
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
            val sessionId = ensureActiveSessionRecordId()
            telemetryRecorder.startRecording(sessionId, appScope)
            refreshHistoryAndStatsLocked()
        }
    }

    fun stopTelemetryRecording() {
        if (!recordingState.value.isRecording) return
        appScope.launch {
            telemetryRecorder.stopRecording()
            refreshHistoryAndStatsLocked()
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
            if (recordingState.value.sessionId == sessionId) {
                telemetryRecorder.stopRecording()
            }
            if (activeSessionRecordId == sessionId) {
                activeSessionRecordId = null
            }
            storageRepository.deleteSession(sessionId)
            refreshHistoryAndStatsLocked()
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
            telemetryRecorder.stopRecording()
            activeSessionRecordId = null
            storageRepository.clearAllHistory()
            refreshHistoryAndStatsLocked()
        }
    }

    private fun launchDiagnostic(
        operation: DiagnosticOperation,
        action: suspend (DiagnosticService) -> Unit
    ) {
        if (_diagnosticSnapshot.value.busyOperation != null) return
        val session = connectionCoordinator.activeSession.value
        val initReport = connectionCoordinator.initReport.value
        if (session == null || initReport == null || !connectionState.value.isSessionActive) {
            _diagnosticSnapshot.update {
                it.copy(errorMessage = "Connect an adapter to a powered vehicle before running diagnostics.")
            }
            return
        }
        val service = DiagnosticService(session = session, protocolFamily = initReport.protocol.family)
        diagnosticJob = appScope.launch {
            _diagnosticSnapshot.update { it.copy(busyOperation = operation, errorMessage = null) }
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
                _diagnosticSnapshot.update { it.copy(busyOperation = null) }
            }
        }
    }

    private fun syncVehicleIdentity(info: VehicleInfoResult) {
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
            generatedAtMs = System.currentTimeMillis()
        )

        storageRepository.updateSessionDiagnosticSummary(
            sessionId = sessionId,
            vehicleId = activeVehicle?.id,
            milOn = milOn,
            dtcSummary = dtcSummary,
            readinessSummary = readinessSummary,
            reportText = reportText
        )
        snapshot.dtcScan?.let { scan ->
            storageRepository.replaceSessionDtcs(sessionId, scan.allCodes)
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
        vin: String?
    ): VehicleProfile {
        val resolvedId = id ?: UUID.randomUUID().toString()
        val existing = _vehicles.value.firstOrNull { it.id == resolvedId }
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
            supportedPidCount = existing?.supportedPidCount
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
        appScope.launch {
            storageRepository.upsertVehicle(profile)
            storageRepository.setActiveVehicle(selectedId)
            refreshHistoryAndStatsLocked()
        }
        return profile
    }

    fun selectVehicle(id: String) {
        if (_vehicles.value.any { it.id == id }) {
            _activeVehicleId.value = id
            appScope.launch {
                storageRepository.setActiveVehicle(id)
            }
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

    companion object {
        private const val SETTING_APP_LANGUAGE = "app_language"
    }
}

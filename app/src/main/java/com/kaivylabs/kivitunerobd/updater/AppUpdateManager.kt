package com.kaivylabs.kivitunerobd.updater

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates automatic & manual GitHub Releases update checks, SHA-256 verification, and cache hygiene.
 * Preserves verified APK downloads in `updatesCacheDir` across Android 11 permission-grant process restarts
 * and automatically cleans them once the installed app catches up or after 7 days.
 */
class AppUpdateManager(
    private val scope: CoroutineScope,
    private val updatesCacheDir: File,
    private val currentVersionName: String,
    private val currentVersionCode: Int,
    private val isDebugBuild: Boolean,
    initialSettings: AppUpdateSettings,
    private val persistSettings: suspend (AppUpdateSettings) -> Unit,
    private val networkClient: UpdateNetworkClient,
    private val hasNetwork: (requireValidated: Boolean) -> Boolean,
    private val isObdSessionActive: () -> Boolean,
    private val canRequestPackageInstalls: () -> Boolean,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _state = MutableStateFlow(
        AppUpdateUiState(
            settings = initialSettings,
            phase = UpdatePhase.Idle,
            currentVersionName = currentVersionName,
            currentVersionCode = currentVersionCode,
            isDebugBuild = isDebugBuild
        )
    )
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private val settingsMutex = Mutex()
    private val operationLock = Any()
    private var activeJob: Job? = null

    private val userAgent: String =
        "kiviTunerOBD/$currentVersionName (Android)"

    fun initializeAndMaybeAutoCheck(): Job = scope.launch {
        val restored = withContext(ioDispatcher) {
            restoreVerifiedCacheOrCleanLocked()
        }
        if (restored != null) {
            if (_state.value.phase is UpdatePhase.Idle) {
                _state.update { current ->
                    current.copy(
                        phase = UpdatePhase.ReadyToInstall(
                            release = restored.first,
                            downloaded = restored.second,
                            needsInstallPermission = !canRequestPackageInstalls()
                        )
                    )
                }
            }
            return@launch
        }

        val current = _state.value
        val now = clockMs()
        val due = current.settings.lastCheckedAtMs == 0L ||
            now - current.settings.lastCheckedAtMs >= UpdateConstants.AUTO_CHECK_INTERVAL_MS
        if (current.settings.autoCheckEnabled &&
            !isObdSessionActive() &&
            due &&
            hasNetwork(true)
        ) {
            checkForUpdates(manual = false)?.join()
        }
    }

    fun checkForUpdates(manual: Boolean): Job? {
        val currentSnapshot = _state.value
        if (currentSnapshot.phase is UpdatePhase.Downloading ||
            currentSnapshot.phase is UpdatePhase.Verifying
        ) {
            return null
        }

        if (!manual) {
            if (!currentSnapshot.settings.autoCheckEnabled || isObdSessionActive()) {
                return null
            }
            val due = currentSnapshot.settings.lastCheckedAtMs == 0L ||
                clockMs() - currentSnapshot.settings.lastCheckedAtMs >= UpdateConstants.AUTO_CHECK_INTERVAL_MS
            if (!due) {
                return null
            }
            if (!hasNetwork(true)) {
                return null
            }
        } else if (!hasNetwork(false)) {
            _state.update {
                it.copy(phase = UpdatePhase.Error(UpdateErrorReason.OFFLINE, release = it.activeRelease))
            }
            return null
        }

        synchronized(operationLock) {
            val currentPhase = _state.value.phase
            if (currentPhase is UpdatePhase.Checking ||
                currentPhase is UpdatePhase.Downloading ||
                currentPhase is UpdatePhase.Verifying
            ) {
                return activeJob
            }
            val previousRelease = _state.value.activeRelease
            if (manual) {
                _state.update { it.copy(phase = UpdatePhase.Checking) }
            }
            val job = scope.launch {
                try {
                    performCheck(manual = manual, previousRelease = previousRelease)
                } finally {
                    clearJobIfCurrent(coroutineContext[Job])
                }
            }
            activeJob = job
            return job
        }
    }

    private suspend fun performCheck(
        manual: Boolean,
        previousRelease: UpdateReleaseInfo?
    ) {
        if (!manual && (!_state.value.settings.autoCheckEnabled || isObdSessionActive())) {
            return
        }

        when (val response = networkClient.fetchLatestReleaseJson(userAgent)) {
            FetchJsonResult.RateLimited -> {
                if (manual) {
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.Error(
                                reason = UpdateErrorReason.RATE_LIMITED,
                                release = previousRelease
                            )
                        )
                    }
                }
            }
            FetchJsonResult.NotFound -> {
                val now = clockMs()
                updateAndPersistSettings { it.copy(lastCheckedAtMs = now) }
                if (manual) {
                    _state.update { it.copy(phase = UpdatePhase.UpToDate(now)) }
                }
            }
            is FetchJsonResult.NetworkError -> {
                if (manual) {
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.Error(
                                reason = UpdateErrorReason.NETWORK_ERROR,
                                detail = response.message,
                                release = previousRelease
                            )
                        )
                    }
                }
            }
            is FetchJsonResult.Success -> {
                val parsed = GitHubReleaseParser.parseLatestRelease(response.body)
                val release = parsed.getOrElse { error ->
                    if (manual) {
                        val reason = if (error is GitHubReleaseParser.MissingSignedApkException) {
                            UpdateErrorReason.NO_SIGNED_APK
                        } else {
                            UpdateErrorReason.NETWORK_ERROR
                        }
                        _state.update {
                            it.copy(
                                phase = UpdatePhase.Error(
                                    reason = reason,
                                    detail = error.message,
                                    release = previousRelease
                                )
                            )
                        }
                    }
                    return
                }

                val now = clockMs()
                val isNewer = SemanticVersion.isNewerThan(currentVersionName, release.versionName)
                updateAndPersistSettings { current ->
                    current.copy(
                        lastCheckedAtMs = now,
                        skippedTag = if (manual && isNewer) null else current.skippedTag
                    )
                }

                if (!isNewer) {
                    withContext(ioDispatcher) { cleanEntireCacheLocked() }
                    if (manual) {
                        _state.update { it.copy(phase = UpdatePhase.UpToDate(now)) }
                    } else {
                        _state.update { it.copy(phase = UpdatePhase.Idle) }
                    }
                    return
                }

                val restored = withContext(ioDispatcher) { restoreVerifiedCacheOrCleanLocked() }
                if (restored != null && restored.first.tagName == release.tagName) {
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.ReadyToInstall(
                                release = release,
                                downloaded = restored.second,
                                needsInstallPermission = !canRequestPackageInstalls()
                            )
                        )
                    }
                } else {
                    _state.update { it.copy(phase = UpdatePhase.UpdateAvailable(release)) }
                }
            }
        }
    }

    fun downloadAvailableUpdate(): Job? {
        val release = _state.value.activeRelease ?: return null
        if (!hasNetwork(false)) {
            _state.update {
                it.copy(phase = UpdatePhase.Error(UpdateErrorReason.OFFLINE, release = release))
            }
            return null
        }

        synchronized(operationLock) {
            val currentPhase = _state.value.phase
            if (currentPhase is UpdatePhase.Checking ||
                currentPhase is UpdatePhase.Downloading ||
                currentPhase is UpdatePhase.Verifying
            ) {
                return activeJob
            }
            _state.update {
                it.copy(
                    phase = UpdatePhase.Downloading(
                        release = release,
                        bytesRead = 0L,
                        totalBytes = release.apkSizeBytes
                    )
                )
            }
            val job = scope.launch {
                try {
                    performDownloadAndVerify(release)
                } finally {
                    clearJobIfCurrent(coroutineContext[Job])
                }
            }
            activeJob = job
            return job
        }
    }

    private suspend fun performDownloadAndVerify(release: UpdateReleaseInfo) {
        val checksumsUrl = release.checksumsUrl
        if (checksumsUrl == null) {
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        reason = UpdateErrorReason.CHECKSUM_MISMATCH,
                        detail = "SHA256SUMS.txt missing from release assets",
                        release = release
                    )
                )
            }
            return
        }

        val checksumText = networkClient.fetchText(
            url = checksumsUrl,
            maxBytes = UpdateConstants.MAX_CHECKSUM_BYTES,
            userAgent = userAgent
        ).getOrElse { error ->
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        reason = UpdateErrorReason.NETWORK_ERROR,
                        detail = error.message,
                        release = release
                    )
                )
            }
            return
        }

        val expectedSha256 = Sha256ChecksumsParser.findExpectedSha256(
            checksumsText = checksumText,
            targetFileName = release.apkAssetName
        )
        if (expectedSha256 == null) {
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        reason = UpdateErrorReason.CHECKSUM_MISMATCH,
                        detail = "Missing checksum entry for ${release.apkAssetName}",
                        release = release
                    )
                )
            }
            return
        }

        val safeFileName = release.apkAssetName
        val partFile = withContext(ioDispatcher) {
            updatesCacheDir.mkdirs()
            cleanPartFilesLocked()
            File(updatesCacheDir, "$safeFileName.part")
        }

        val downloadResult = networkClient.downloadToFile(
            url = release.apkDownloadUrl,
            destination = partFile,
            maxBytes = UpdateConstants.MAX_APK_BYTES,
            userAgent = userAgent,
            onProgress = { bytesRead, totalBytes ->
                val effectiveTotal = if (totalBytes > 0L) totalBytes else release.apkSizeBytes
                _state.update { current ->
                    if (current.phase is UpdatePhase.Downloading) {
                        current.copy(
                            phase = UpdatePhase.Downloading(
                                release = release,
                                bytesRead = bytesRead,
                                totalBytes = effectiveTotal
                            )
                        )
                    } else {
                        current
                    }
                }
            }
        )

        val streamResult = downloadResult.getOrElse { error ->
            withContext(ioDispatcher) { runCatching { partFile.delete() } }
            if (error is CancellationException) throw error
            _state.update {
                it.copy(
                    phase = UpdatePhase.Error(
                        reason = UpdateErrorReason.NETWORK_ERROR,
                        detail = error.message,
                        release = release
                    )
                )
            }
            return
        }

        _state.update { it.copy(phase = UpdatePhase.Verifying(release)) }

        val finalizeResult = withContext(ioDispatcher) {
            if (!streamResult.sha256Hex.equals(expectedSha256, ignoreCase = true)) {
                runCatching { partFile.delete() }
                return@withContext Result.failure<DownloadedUpdate>(
                    ChecksumMismatchException("Expected $expectedSha256, got ${streamResult.sha256Hex}")
                )
            }
            val actualOnDiskSha = Sha256ChecksumsParser.computeFileSha256(partFile)
            if (!actualOnDiskSha.equals(expectedSha256, ignoreCase = true)) {
                runCatching { partFile.delete() }
                return@withContext Result.failure<DownloadedUpdate>(
                    ChecksumMismatchException("Disk verification mismatch")
                )
            }

            cleanEntireCacheExceptLocked(keepFileName = partFile.name)
            val finalFile = File(updatesCacheDir, safeFileName)
            if (finalFile.exists()) {
                runCatching { finalFile.delete() }
            }
            val renamed = partFile.renameTo(finalFile)
            if (!renamed || !finalFile.isFile) {
                runCatching { partFile.delete() }
                return@withContext Result.failure<DownloadedUpdate>(
                    IllegalStateException("Failed to finalize APK file in cache")
                )
            }

            val downloadedAt = clockMs()
            val downloaded = DownloadedUpdate(
                tagName = release.tagName,
                apkFilePath = finalFile.absolutePath,
                apkFileName = safeFileName,
                sha256 = expectedSha256,
                sizeBytes = finalFile.length(),
                downloadedAtMs = downloadedAt
            )
            writeCachedMetadataLocked(release, downloaded)
            Result.success(downloaded)
        }

        finalizeResult.fold(
            onSuccess = { downloaded ->
                _state.update {
                    it.copy(
                        phase = UpdatePhase.ReadyToInstall(
                            release = release,
                            downloaded = downloaded,
                            needsInstallPermission = !canRequestPackageInstalls()
                        )
                    )
                }
            },
            onFailure = { error ->
                val reason = if (error is ChecksumMismatchException) {
                    UpdateErrorReason.CHECKSUM_MISMATCH
                } else {
                    UpdateErrorReason.STORAGE_ERROR
                }
                _state.update {
                    it.copy(
                        phase = UpdatePhase.Error(
                            reason = reason,
                            detail = error.message,
                            release = release
                        )
                    )
                }
            }
        )
    }

    fun cancelDownload() {
        val release = _state.value.activeRelease
        synchronized(operationLock) {
            activeJob?.cancel()
            activeJob = null
        }
        scope.launch(ioDispatcher) {
            cleanPartFilesLocked()
        }
        _state.update { current ->
            if (release != null) {
                current.copy(phase = UpdatePhase.UpdateAvailable(release))
            } else {
                current.copy(phase = UpdatePhase.Idle)
            }
        }
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        updateAndPersistSettingsAsync { it.copy(autoCheckEnabled = enabled) }
    }

    fun skipCurrentRelease() {
        val tag = _state.value.activeRelease?.tagName ?: return
        updateAndPersistSettingsAsync { it.copy(skippedTag = tag) }
    }

    fun refreshInstallPermission() {
        val currentPhase = _state.value.phase
        if (currentPhase is UpdatePhase.ReadyToInstall) {
            val needsPerm = !canRequestPackageInstalls()
            if (currentPhase.needsInstallPermission != needsPerm) {
                _state.update {
                    it.copy(phase = currentPhase.copy(needsInstallPermission = needsPerm))
                }
            }
        }
    }

    fun reportInstallLaunchFailure(detail: String?) {
        val currentPhase = _state.value.phase
        val release = (currentPhase as? UpdatePhase.ReadyToInstall)?.release ?: _state.value.activeRelease
        _state.update {
            it.copy(
                phase = UpdatePhase.Error(
                    reason = UpdateErrorReason.INSTALL_LAUNCH_FAILED,
                    detail = detail,
                    release = release
                )
            )
        }
    }

    fun clearCachedUpdate() {
        val release = _state.value.activeRelease
        scope.launch(ioDispatcher) {
            cleanEntireCacheLocked()
        }
        _state.update { current ->
            if (current.phase is UpdatePhase.ReadyToInstall && release != null) {
                current.copy(phase = UpdatePhase.UpdateAvailable(release))
            } else {
                current
            }
        }
    }

    private fun updateAndPersistSettingsAsync(transform: (AppUpdateSettings) -> AppUpdateSettings) {
        var snapshot = _state.value.settings
        _state.update { current ->
            snapshot = transform(current.settings)
            current.copy(settings = snapshot)
        }
        scope.launch {
            settingsMutex.withLock {
                persistSettings(_state.value.settings)
            }
        }
    }

    private suspend fun updateAndPersistSettings(transform: (AppUpdateSettings) -> AppUpdateSettings) {
        _state.update { current ->
            current.copy(settings = transform(current.settings))
        }
        settingsMutex.withLock {
            persistSettings(_state.value.settings)
        }
    }

    private fun clearJobIfCurrent(job: Job?) {
        if (job == null) return
        synchronized(operationLock) {
            if (activeJob === job) {
                activeJob = null
            }
        }
    }

    private fun restoreVerifiedCacheOrCleanLocked(): Pair<UpdateReleaseInfo, DownloadedUpdate>? {
        if (!updatesCacheDir.exists()) return null
        cleanPartFilesLocked()

        val metaFile = File(updatesCacheDir, META_FILE_NAME)
        val notesFile = File(updatesCacheDir, NOTES_FILE_NAME)
        if (!metaFile.isFile) {
            cleanEntireCacheLocked()
            return null
        }

        val props = runCatching { metaFile.readLines(Charsets.UTF_8) }.getOrNull() ?: run {
            cleanEntireCacheLocked()
            return null
        }
        val map = linkedMapOf<String, String>()
        props.forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }

        val tagName = map["tagName"]?.takeIf { SemanticVersion.parseOrNull(it) != null } ?: run {
            cleanEntireCacheLocked()
            return null
        }
        val versionName = map["versionName"]?.takeIf { SemanticVersion.parseOrNull(it) != null } ?: run {
            cleanEntireCacheLocked()
            return null
        }
        if (!SemanticVersion.isNewerThan(currentVersionName, versionName)) {
            // App was already updated to this version (or newer); reclaim cache immediately.
            cleanEntireCacheLocked()
            return null
        }

        val downloadedAtMs = map["downloadedAtMs"]?.toLongOrNull() ?: 0L
        if (downloadedAtMs <= 0L || clockMs() - downloadedAtMs > UpdateConstants.CACHED_APK_MAX_AGE_MS) {
            cleanEntireCacheLocked()
            return null
        }

        val apkAssetName = map["apkAssetName"]?.takeIf { UpdateUrlValidator.isSafeAssetFileName(it) } ?: run {
            cleanEntireCacheLocked()
            return null
        }
        val apkDownloadUrl = map["apkDownloadUrl"]?.takeIf { UpdateUrlValidator.isAllowedReleaseAssetUrl(it) } ?: run {
            cleanEntireCacheLocked()
            return null
        }
        val htmlUrl = map["htmlUrl"]?.takeIf { UpdateUrlValidator.isAllowedReleaseAssetUrl(it) }
            ?: "${UpdateConstants.RELEASES_PAGE_URL}/tag/$tagName"
        val checksumsUrl = map["checksumsUrl"]?.takeIf {
            it.isEmpty() || UpdateUrlValidator.isAllowedReleaseAssetUrl(it)
        }?.takeIf { it.isNotEmpty() }
        val expectedSha = map["sha256"]?.takeIf { it.length == 64 } ?: run {
            cleanEntireCacheLocked()
            return null
        }

        val apkFile = File(updatesCacheDir, apkAssetName)
        if (!apkFile.isFile || apkFile.length() < UpdateConstants.MIN_APK_BYTES) {
            cleanEntireCacheLocked()
            return null
        }

        val actualSha = runCatching { Sha256ChecksumsParser.computeFileSha256(apkFile) }.getOrNull()
        if (actualSha == null || !actualSha.equals(expectedSha, ignoreCase = true)) {
            cleanEntireCacheLocked()
            return null
        }

        val notes = runCatching {
            if (notesFile.isFile) notesFile.readText(Charsets.UTF_8).take(3_500) else ""
        }.getOrDefault("")

        val release = UpdateReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            title = map["title"]?.takeIf { it.isNotBlank() } ?: tagName,
            releaseNotes = notes,
            htmlUrl = htmlUrl,
            publishedAt = map["publishedAt"].orEmpty(),
            apkAssetName = apkAssetName,
            apkDownloadUrl = apkDownloadUrl,
            apkSizeBytes = map["apkSizeBytes"]?.toLongOrNull() ?: apkFile.length(),
            checksumsUrl = checksumsUrl
        )
        val downloaded = DownloadedUpdate(
            tagName = tagName,
            apkFilePath = apkFile.absolutePath,
            apkFileName = apkAssetName,
            sha256 = expectedSha.lowercase(),
            sizeBytes = apkFile.length(),
            downloadedAtMs = downloadedAtMs
        )
        return release to downloaded
    }

    private fun writeCachedMetadataLocked(
        release: UpdateReleaseInfo,
        downloaded: DownloadedUpdate
    ) {
        val metaFile = File(updatesCacheDir, META_FILE_NAME)
        val notesFile = File(updatesCacheDir, NOTES_FILE_NAME)
        val metaContent = buildString {
            append("tagName=").append(release.tagName.sanitizeSingleLine()).append('\n')
            append("versionName=").append(release.versionName.sanitizeSingleLine()).append('\n')
            append("title=").append(release.title.sanitizeSingleLine()).append('\n')
            append("htmlUrl=").append(release.htmlUrl.sanitizeSingleLine()).append('\n')
            append("publishedAt=").append(release.publishedAt.sanitizeSingleLine()).append('\n')
            append("apkAssetName=").append(release.apkAssetName.sanitizeSingleLine()).append('\n')
            append("apkDownloadUrl=").append(release.apkDownloadUrl.sanitizeSingleLine()).append('\n')
            append("apkSizeBytes=").append(release.apkSizeBytes).append('\n')
            append("checksumsUrl=").append(release.checksumsUrl.orEmpty().sanitizeSingleLine()).append('\n')
            append("sha256=").append(downloaded.sha256.sanitizeSingleLine()).append('\n')
            append("downloadedAtMs=").append(downloaded.downloadedAtMs).append('\n')
        }
        metaFile.writeText(metaContent, Charsets.UTF_8)
        notesFile.writeText(release.releaseNotes, Charsets.UTF_8)
    }

    private fun cleanPartFilesLocked() {
        val files = updatesCacheDir.listFiles() ?: return
        files.filter { it.isFile && it.name.endsWith(".part") }.forEach { runCatching { it.delete() } }
    }

    private fun cleanEntireCacheLocked() {
        val files = updatesCacheDir.listFiles() ?: return
        files.forEach { file -> runCatching { file.deleteRecursively() } }
    }

    private fun cleanEntireCacheExceptLocked(keepFileName: String) {
        val files = updatesCacheDir.listFiles() ?: return
        files.filter { it.name != keepFileName }.forEach { file ->
            runCatching { file.deleteRecursively() }
        }
    }

    private fun String.sanitizeSingleLine(): String =
        replace('\r', ' ').replace('\n', ' ').trim()

    private class ChecksumMismatchException(message: String) : IllegalStateException(message)

    private companion object {
        const val META_FILE_NAME = "cached_update.meta"
        const val NOTES_FILE_NAME = "cached_notes.txt"
    }
}

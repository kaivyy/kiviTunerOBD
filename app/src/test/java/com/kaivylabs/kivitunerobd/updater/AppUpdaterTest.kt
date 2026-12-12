package com.kaivylabs.kivitunerobd.updater

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `semantic version comparison handles debug builds minor bumps and prereleases`() {
        assertFalse(SemanticVersion.isNewerThan("0.2.0", "v0.2.0"))
        assertFalse(SemanticVersion.isNewerThan("0.2.0-debug", "v0.2.0"))
        assertTrue(SemanticVersion.isNewerThan("0.2.0-debug", "v0.2.1"))
        assertTrue(SemanticVersion.isNewerThan("0.2.0", "v0.10.0"))
        assertTrue(SemanticVersion.isNewerThan("0.2.0", "v1.0.0"))
        assertFalse(SemanticVersion.isNewerThan("0.3.0", "v0.3.0-rc1"))
        assertTrue(SemanticVersion.isNewerThan("0.3.0-rc1", "v0.3.0"))

        assertNull(SemanticVersion.parseOrNull(""))
        assertNull(SemanticVersion.parseOrNull("abc"))
        assertNull(SemanticVersion.parseOrNull("1.2.3.4"))
        assertNull(SemanticVersion.parseOrNull("v1.0.0-bad/tag"))
    }

    @Test
    fun `app update settings encode decode round trip resists corruption`() {
        val original = AppUpdateSettings(
            autoCheckEnabled = false,
            lastCheckedAtMs = 1_765_000_000_000L,
            skippedTag = "v0.3.0"
        )
        val decoded = AppUpdateSettings.decode(original.encode())
        assertEquals(original, decoded)

        val fallback = AppUpdateSettings.decode("corrupt_line\nautoCheck=maybe\nlastChecked=-5")
        assertTrue(fallback.autoCheckEnabled)
        assertEquals(0L, fallback.lastCheckedAtMs)
        assertNull(fallback.skippedTag)
    }

    @Test
    fun `url validator enforces strict https github allowlist`() {
        assertTrue(UpdateUrlValidator.isAllowedApiUrl(UpdateConstants.LATEST_RELEASE_API_URL))
        assertFalse(UpdateUrlValidator.isAllowedApiUrl("http://api.github.com/repos/kaivyy/kiviTunerOBD/releases/latest"))
        assertFalse(UpdateUrlValidator.isAllowedApiUrl("https://evil.example/repos/kaivyy/kiviTunerOBD/releases/latest"))

        val validApk = "https://github.com/kaivyy/kiviTunerOBD/releases/download/v0.3.0/kiviTunerOBD-v0.3.0-signed.apk"
        assertTrue(UpdateUrlValidator.isAllowedReleaseAssetUrl(validApk))
        assertFalse(UpdateUrlValidator.isAllowedReleaseAssetUrl("https://github.com/other/repo/releases/download/v0.3.0/app.apk"))
        assertFalse(UpdateUrlValidator.isAllowedReleaseAssetUrl("https://github.com/kaivyy/kiviTunerOBD/releases/../evil.apk"))

        assertTrue(
            UpdateUrlValidator.isAllowedRedirectUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/1234/app.apk"
            )
        )
        assertFalse(UpdateUrlValidator.isAllowedRedirectUrl("https://attacker.com/app.apk"))
        assertFalse(UpdateUrlValidator.isAllowedRedirectUrl("https://github.com:8443/kaivyy/kiviTunerOBD/releases"))

        assertTrue(UpdateUrlValidator.isSafeAssetFileName("kiviTunerOBD-v0.3.0-signed.apk"))
        assertFalse(UpdateUrlValidator.isSafeAssetFileName("../escape.apk"))
        assertFalse(UpdateUrlValidator.isSafeAssetFileName("dir/app.apk"))
    }

    @Test
    fun `github release parser selects signed apk and checksums while ignoring unsigned apk`() {
        val json = """
            {
              "tag_name": "v0.3.0",
              "name": "kiviTunerOBD v0.3.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-08T10:00:00Z",
              "html_url": "https://github.com/kaivyy/kiviTunerOBD/releases/tag/v0.3.0",
              "body": "### What's New\n- Added updater",
              "assets": [
                {
                  "name": "kiviTunerOBD-v0.3.0-unsigned.apk",
                  "size": 1800000,
                  "browser_download_url": "https://github.com/kaivyy/kiviTunerOBD/releases/download/v0.3.0/kiviTunerOBD-v0.3.0-unsigned.apk"
                },
                {
                  "name": "kiviTunerOBD-v0.3.0-signed.apk",
                  "size": 1820000,
                  "browser_download_url": "https://github.com/kaivyy/kiviTunerOBD/releases/download/v0.3.0/kiviTunerOBD-v0.3.0-signed.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 180,
                  "browser_download_url": "https://github.com/kaivyy/kiviTunerOBD/releases/download/v0.3.0/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseParser.parseLatestRelease(json).getOrThrow()
        assertEquals("v0.3.0", parsed.tagName)
        assertEquals("0.3.0", parsed.versionName)
        assertEquals("kiviTunerOBD-v0.3.0-signed.apk", parsed.apkAssetName)
        assertEquals(1_820_000L, parsed.apkSizeBytes)
        assertNotNull(parsed.checksumsUrl)

        val draftJson = json.replace("\"draft\": false", "\"draft\": true")
        assertTrue(GitHubReleaseParser.parseLatestRelease(draftJson).isFailure)

        val unsignedOnlyJson = json.replace("kiviTunerOBD-v0.3.0-signed.apk", "kiviTunerOBD-v0.3.0.aab")
        val noSigned = GitHubReleaseParser.parseLatestRelease(unsignedOnlyJson)
        assertTrue(noSigned.isFailure)
        assertTrue(noSigned.exceptionOrNull() is GitHubReleaseParser.MissingSignedApkException)
    }

    @Test
    fun `sha256 checksums parser matches gnu sha256sum output`() {
        val text = """
            2d46eacad6f81056be61c3fd251c5dade37e13356bdbbf2b72f47c34041b0bd1  kiviTunerOBD-v0.3.0-signed.apk
            f5e62b9232df8f4a0666c2e60370ba0e8d607bf0b21680b44bf64b74553462a5 *./kiviTunerOBD-v0.3.0.aab
        """.trimIndent()

        assertEquals(
            "2d46eacad6f81056be61c3fd251c5dade37e13356bdbbf2b72f47c34041b0bd1",
            Sha256ChecksumsParser.findExpectedSha256(text, "kiviTunerOBD-v0.3.0-signed.apk")
        )
        assertEquals(
            "f5e62b9232df8f4a0666c2e60370ba0e8d607bf0b21680b44bf64b74553462a5",
            Sha256ChecksumsParser.findExpectedSha256(text, "kiviTunerOBD-v0.3.0.aab")
        )
        assertNull(Sha256ChecksumsParser.findExpectedSha256(text, "missing.apk"))
    }

    @Test
    fun `auto check respects cooldown, active obd session, and validated network`() = runBlocking {
        val tempDir = Files.createTempDirectory("updater-auto-test").toFile()
        try {
            val fakeClient = FakeUpdateNetworkClient(releaseJson = sampleReleaseJson("v0.3.0", 200_000L))
            var persistedCount = 0

            val obdActiveManager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = AppUpdateSettings(autoCheckEnabled = true, lastCheckedAtMs = 0L),
                persistSettings = { persistedCount++ },
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { true },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                clockMs = { 10_000L },
                ioDispatcher = Dispatchers.Unconfined
            )
            obdActiveManager.initializeAndMaybeAutoCheck().join()
            assertEquals(0, fakeClient.jsonCalls)

            val cooldownManager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = AppUpdateSettings(autoCheckEnabled = true, lastCheckedAtMs = 5_000_000L),
                persistSettings = { persistedCount++ },
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                clockMs = { 5_000_000L + 60_000L },
                ioDispatcher = Dispatchers.Unconfined
            )
            cooldownManager.initializeAndMaybeAutoCheck().join()
            assertEquals(0, fakeClient.jsonCalls)

            val offlineSilentManager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = AppUpdateSettings(autoCheckEnabled = true, lastCheckedAtMs = 0L),
                persistSettings = { persistedCount++ },
                networkClient = fakeClient,
                hasNetwork = { reqValidated -> !reqValidated },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                clockMs = { 1_000_000L },
                ioDispatcher = Dispatchers.Unconfined
            )
            offlineSilentManager.initializeAndMaybeAutoCheck().join()
            assertEquals(0, fakeClient.jsonCalls)
            assertEquals(UpdatePhase.Idle, offlineSilentManager.state.value.phase)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `debug builds show available release without downloading an in app update`() = runBlocking {
        val tempDir = Files.createTempDirectory("updater-debug-test").toFile()
        try {
            val manager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0-debug",
                currentVersionCode = 2,
                isDebugBuild = true,
                initialSettings = AppUpdateSettings(autoCheckEnabled = false),
                persistSettings = {},
                networkClient = FakeUpdateNetworkClient(sampleReleaseJson("v0.3.0", 200_000L)),
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                ioDispatcher = Dispatchers.Unconfined
            )
            manager.checkForUpdates(manual = true)?.join()
            assertTrue(manager.state.value.phase is UpdatePhase.UpdateAvailable)
            assertNull(manager.downloadAvailableUpdate())
            assertTrue(manager.state.value.phase is UpdatePhase.UpdateAvailable)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `manual check downloads verifies sha256 restores across restart and cleans once upgraded`() = runBlocking {
        val tempDir = Files.createTempDirectory("updater-flow-test").toFile()
        try {
            val payload = ByteArray(120 * 1024) { idx -> (idx and 0x7F).toByte() }
            val payloadSha = sha256Hex(payload)
            val assetName = "kiviTunerOBD-v0.3.0-signed.apk"
            val fakeClient = FakeUpdateNetworkClient(
                releaseJson = sampleReleaseJson("v0.3.0", payload.size.toLong()),
                checksumText = "$payloadSha  $assetName\n",
                apkPayload = payload
            )
            var canInstall = false
            var savedSettings = AppUpdateSettings(autoCheckEnabled = false)

            val manager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = savedSettings,
                persistSettings = { savedSettings = it },
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { canInstall },
                verifyApk = { _, _ -> },
                clockMs = { 2_000_000L },
                ioDispatcher = Dispatchers.Unconfined
            )

            manager.checkForUpdates(manual = true)?.join()
            val available = manager.state.value.phase as UpdatePhase.UpdateAvailable
            assertEquals("v0.3.0", available.release.tagName)
            assertTrue(manager.state.value.hasPendingBanner)

            manager.downloadAvailableUpdate()?.join()
            val readyNeedsPerm = manager.state.value.phase as UpdatePhase.ReadyToInstall
            assertEquals(payloadSha, readyNeedsPerm.downloaded.sha256)
            assertTrue(readyNeedsPerm.needsInstallPermission)
            assertTrue(File(readyNeedsPerm.downloaded.apkFilePath).isFile)

            // Simulate Android 11 process restart right after granting unknown-app permission.
            canInstall = true
            val restartedSameVersion = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = savedSettings,
                persistSettings = { savedSettings = it },
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { canInstall },
                verifyApk = { _, _ -> },
                clockMs = { 2_010_000L },
                ioDispatcher = Dispatchers.Unconfined
            )
            val jsonCallsBeforeRestart = fakeClient.jsonCalls
            restartedSameVersion.initializeAndMaybeAutoCheck().join()
            val restoredReady = restartedSameVersion.state.value.phase as UpdatePhase.ReadyToInstall
            assertFalse(restoredReady.needsInstallPermission)
            assertEquals(jsonCallsBeforeRestart, fakeClient.jsonCalls)

            // After app is upgraded to v0.3.0, startup auto-cleans the cached APK.
            val upgradedManager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.3.0",
                currentVersionCode = 3,
                isDebugBuild = false,
                initialSettings = savedSettings,
                persistSettings = { savedSettings = it },
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                clockMs = { 2_020_000L },
                ioDispatcher = Dispatchers.Unconfined
            )
            upgradedManager.initializeAndMaybeAutoCheck().join()
            assertEquals(UpdatePhase.Idle, upgradedManager.state.value.phase)
            assertTrue(tempDir.listFiles().isNullOrEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `tampered apk fails sha256 verification and cleans partial files`() = runBlocking {
        val tempDir = Files.createTempDirectory("updater-tamper-test").toFile()
        try {
            val payload = ByteArray(110 * 1024) { 0x2A }
            val wrongSha = "0".repeat(64)
            val assetName = "kiviTunerOBD-v0.3.0-signed.apk"
            val fakeClient = FakeUpdateNetworkClient(
                releaseJson = sampleReleaseJson("v0.3.0", payload.size.toLong()),
                checksumText = "$wrongSha  $assetName\n",
                apkPayload = payload
            )

            val manager = AppUpdateManager(
                scope = this,
                updatesCacheDir = tempDir,
                currentVersionName = "0.2.0",
                currentVersionCode = 2,
                isDebugBuild = false,
                initialSettings = AppUpdateSettings(autoCheckEnabled = false),
                persistSettings = {},
                networkClient = fakeClient,
                hasNetwork = { true },
                isObdSessionActive = { false },
                canRequestPackageInstalls = { true },
                verifyApk = { _, _ -> },
                clockMs = { 3_000_000L },
                ioDispatcher = Dispatchers.Unconfined
            )

            manager.checkForUpdates(manual = true)?.join()
            manager.downloadAvailableUpdate()?.join()
            val error = manager.state.value.phase as UpdatePhase.Error
            assertEquals(UpdateErrorReason.CHECKSUM_MISMATCH, error.reason)
            assertTrue(tempDir.listFiles().isNullOrEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun sampleReleaseJson(tag: String, sizeBytes: Long): String = """
        {
          "tag_name": "$tag",
          "name": "kiviTunerOBD $tag",
          "draft": false,
          "prerelease": false,
          "published_at": "2026-12-08T10:00:00Z",
          "html_url": "https://github.com/kaivyy/kiviTunerOBD/releases/tag/$tag",
          "body": "Multi-line\nrelease notes",
          "assets": [
            {
              "name": "kiviTunerOBD-$tag-signed.apk",
              "size": $sizeBytes,
              "browser_download_url": "https://github.com/kaivyy/kiviTunerOBD/releases/download/$tag/kiviTunerOBD-$tag-signed.apk"
            },
            {
              "name": "SHA256SUMS.txt",
              "size": 180,
              "browser_download_url": "https://github.com/kaivyy/kiviTunerOBD/releases/download/$tag/SHA256SUMS.txt"
            }
          ]
        }
    """.trimIndent()

    private fun sha256Hex(bytes: ByteArray): String =
        Sha256ChecksumsParser.toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private class FakeUpdateNetworkClient(
        private val releaseJson: String,
        private val checksumText: String = "",
        private val apkPayload: ByteArray = ByteArray(0)
    ) : UpdateNetworkClient {
        var jsonCalls = 0

        override suspend fun fetchLatestReleaseJson(userAgent: String): FetchJsonResult {
            jsonCalls++
            return FetchJsonResult.Success(releaseJson)
        }

        override suspend fun fetchText(url: String, maxBytes: Int, userAgent: String): Result<String> =
            Result.success(checksumText)

        override suspend fun downloadToFile(
            url: String,
            destination: File,
            maxBytes: Long,
            userAgent: String,
            onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
        ): Result<DownloadStreamResult> {
            destination.parentFile?.mkdirs()
            destination.writeBytes(apkPayload)
            onProgress(apkPayload.size.toLong(), apkPayload.size.toLong())
            val digest = Sha256ChecksumsParser.toHex(
                MessageDigest.getInstance("SHA-256").digest(apkPayload)
            )
            return Result.success(DownloadStreamResult(apkPayload.size.toLong(), digest))
        }
    }
}

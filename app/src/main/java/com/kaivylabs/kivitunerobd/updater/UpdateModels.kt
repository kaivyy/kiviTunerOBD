package com.kaivylabs.kivitunerobd.updater

import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

object UpdateConstants {
    const val GITHUB_REPO_OWNER = "kaivyy"
    const val GITHUB_REPO_NAME = "kiviTunerOBD"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases/latest"
    const val RELEASES_PAGE_URL =
        "https://github.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases"
    const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    const val MAX_APK_BYTES = 50L * 1024L * 1024L
    const val MIN_APK_BYTES = 100L * 1024L
    const val MAX_JSON_BYTES = 256 * 1024
    const val MAX_CHECKSUM_BYTES = 16 * 1024
    const val CACHED_APK_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
}

data class AppUpdateSettings(
    val autoCheckEnabled: Boolean = true,
    val lastCheckedAtMs: Long = 0L,
    val skippedTag: String? = null
) {
    fun encode(): String = buildString {
        append("autoCheck=").append(autoCheckEnabled).append('\n')
        append("lastChecked=").append(lastCheckedAtMs.coerceAtLeast(0L)).append('\n')
        append("skippedTag=").append(sanitizeTag(skippedTag).orEmpty())
    }

    companion object {
        fun decode(raw: String?): AppUpdateSettings {
            if (raw.isNullOrBlank()) return AppUpdateSettings()
            var autoCheck = true
            var lastChecked = 0L
            var skippedTag: String? = null
            raw.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) return@forEach
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                when (key) {
                    "autoCheck" -> autoCheck = value.toBooleanStrictOrNull() ?: true
                    "lastChecked" -> lastChecked = value.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    "skippedTag" -> skippedTag = sanitizeTag(value)
                }
            }
            return AppUpdateSettings(
                autoCheckEnabled = autoCheck,
                lastCheckedAtMs = lastChecked,
                skippedTag = skippedTag
            )
        }

        private fun sanitizeTag(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim()
                .filter { ch -> ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '-' || ch == '_' }
                .take(48)
            return cleaned.takeIf { it.isNotEmpty() }
        }
    }
}

data class UpdateReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val checksumsUrl: String?
)

data class DownloadedUpdate(
    val tagName: String,
    val apkFilePath: String,
    val apkFileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val downloadedAtMs: Long
)

enum class UpdateErrorReason {
    OFFLINE,
    RATE_LIMITED,
    NO_SIGNED_APK,
    CHECKSUM_MISMATCH,
    INVALID_APK,
    NETWORK_ERROR,
    STORAGE_ERROR,
    INSTALL_LAUNCH_FAILED
}

internal class InvalidUpdateApkException(message: String) : IllegalStateException(message)

internal data class UpdateSigningIdentity(
    val current: Set<String>,
    val history: Set<String> = emptySet()
) {
    fun acceptsUpdateFrom(installed: UpdateSigningIdentity): Boolean {
        if (current.isEmpty() || installed.current.isEmpty()) return false
        if (current == installed.current) return true
        // Accept a forward rotation only when the archive proves its lineage to the installed signer.
        return current.size == 1 && installed.current.size == 1 && installed.current.single() in history
    }
}

sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data class UpToDate(val checkedAtMs: Long) : UpdatePhase
    data class UpdateAvailable(val release: UpdateReleaseInfo) : UpdatePhase
    data class Downloading(
        val release: UpdateReleaseInfo,
        val bytesRead: Long,
        val totalBytes: Long
    ) : UpdatePhase
    data class Verifying(val release: UpdateReleaseInfo) : UpdatePhase
    data class ReadyToInstall(
        val release: UpdateReleaseInfo,
        val downloaded: DownloadedUpdate,
        val needsInstallPermission: Boolean
    ) : UpdatePhase
    data class Error(
        val reason: UpdateErrorReason,
        val detail: String? = null,
        val release: UpdateReleaseInfo? = null
    ) : UpdatePhase
}

data class AppUpdateUiState(
    val settings: AppUpdateSettings = AppUpdateSettings(),
    val phase: UpdatePhase = UpdatePhase.Idle,
    val currentVersionName: String = "",
    val currentVersionCode: Int = 0,
    val isDebugBuild: Boolean = false
) {
    val activeRelease: UpdateReleaseInfo?
        get() = when (val current = phase) {
            is UpdatePhase.UpdateAvailable -> current.release
            is UpdatePhase.Downloading -> current.release
            is UpdatePhase.Verifying -> current.release
            is UpdatePhase.ReadyToInstall -> current.release
            is UpdatePhase.Error -> current.release
            else -> null
        }

    val hasPendingBanner: Boolean
        get() = when (val current = phase) {
            is UpdatePhase.UpdateAvailable -> current.release.tagName != settings.skippedTag
            is UpdatePhase.ReadyToInstall -> current.release.tagName != settings.skippedTag
            else -> false
        }
}

object UpdateUrlValidator {
    private val SAFE_FILENAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val ALLOWED_REDIRECT_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )
    private const val RELEASE_PATH_PREFIX =
        "/${UpdateConstants.GITHUB_REPO_OWNER}/${UpdateConstants.GITHUB_REPO_NAME}/releases"

    fun isAllowedApiUrl(url: String): Boolean {
        val uri = parseStrictHttpsUri(url) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        val path = uri.rawPath ?: return false
        return host == "api.github.com" &&
            path == "/repos/${UpdateConstants.GITHUB_REPO_OWNER}/${UpdateConstants.GITHUB_REPO_NAME}/releases/latest" &&
            uri.rawQuery == null
    }

    fun isAllowedReleaseAssetUrl(url: String): Boolean {
        val uri = parseStrictHttpsUri(url) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        val path = uri.rawPath ?: return false
        return host == "github.com" &&
            (path == RELEASE_PATH_PREFIX || path.startsWith("$RELEASE_PATH_PREFIX/"))
    }

    fun isAllowedRedirectUrl(url: String): Boolean {
        val uri = parseStrictHttpsUri(url) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (host !in ALLOWED_REDIRECT_HOSTS) return false
        if (host == "github.com") {
            val path = uri.rawPath ?: return false
            return path == RELEASE_PATH_PREFIX || path.startsWith("$RELEASE_PATH_PREFIX/")
        }
        return true
    }

    fun isSafeAssetFileName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.isNotEmpty() &&
            trimmed.length <= 128 &&
            !trimmed.contains("..") &&
            SAFE_FILENAME_REGEX.matches(trimmed)
    }

    private fun parseStrictHttpsUri(url: String): URI? {
        if (url.isBlank() || url.length > 4096) return null
        if (url.any { it.isWhitespace() || it.code < 0x20 || it == '\\' }) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        val rawPath = uri.rawPath.orEmpty()
        if (rawPath.contains("..") || rawPath.contains("%2e%2e", ignoreCase = true)) return null
        return uri
    }
}

object Sha256ChecksumsParser {
    private val CHECKSUM_LINE_REGEX = Regex("^\\s*([0-9a-fA-F]{64})\\s+\\*?(.+?)\\s*$")

    fun findExpectedSha256(checksumsText: String, targetFileName: String): String? {
        if (checksumsText.isBlank() || targetFileName.isBlank()) return null
        for (line in checksumsText.lineSequence()) {
            val match = CHECKSUM_LINE_REGEX.matchEntire(line) ?: continue
            val hash = match.groupValues[1].lowercase(Locale.US)
            val rawName = match.groupValues[2].trim().removePrefix("./")
            val normalizedName = rawName.substringAfterLast('/')
            if (normalizedName == targetFileName) {
                return hash
            }
        }
        return null
    }

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val value = b.toInt() and 0xFF
            append(HEX_DIGITS[value ushr 4])
            append(HEX_DIGITS[value and 0x0F])
        }
    }

    private val HEX_DIGITS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
    )
}

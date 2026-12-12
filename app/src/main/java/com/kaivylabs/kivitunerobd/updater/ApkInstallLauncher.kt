package com.kaivylabs.kivitunerobd.updater

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.kaivylabs.kivitunerobd.BuildConfig
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Launches Android unknown-app-sources settings, FileProvider APK installs, and GitHub release URLs.
 * Designed without PackageManager.resolveActivity pre-checks so Android 11+ package visibility works reliably.
 */
object ApkInstallLauncher {
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openUnknownAppSourcesSettings(context: Context): Result<Unit> = runCatching {
        val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri()
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(primary)
        } catch (_: ActivityNotFoundException) {
            context.startActivity(
                Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    @Suppress("DEPRECATION")
    internal fun verifyUpdateApk(context: Context, apkFile: File, expectedVersion: String) {
        if (BuildConfig.DEBUG) throw InvalidUpdateApkException("Debug builds cannot install updates.")
        val packageManager = context.packageManager
        // Some platform versions only verify archive signatures when GET_SIGNATURES is also set.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive = packageManager.getPackageArchiveInfo(apkFile.path, flags)
            ?: throw InvalidUpdateApkException("Unable to verify the APK archive.")
        val installed = packageManager.getPackageInfo(context.packageName, flags)
        if (archive.packageName != installed.packageName) {
            throw InvalidUpdateApkException("APK package name does not match the installed app.")
        }
        val releaseVersion = SemanticVersion.parseOrNull(expectedVersion)
        if (releaseVersion == null ||
            archive.versionName?.let(SemanticVersion::parseOrNull) != releaseVersion ||
            archive.updateVersionCode() <= installed.updateVersionCode()
        ) {
            throw InvalidUpdateApkException("APK version does not match a newer release.")
        }
        if (!archive.signingIdentity().acceptsUpdateFrom(installed.signingIdentity())) {
            throw InvalidUpdateApkException("APK signer does not match the installed app.")
        }
    }

    suspend fun launchApkInstall(
        context: Context,
        downloaded: DownloadedUpdate,
        expectedVersion: String
    ): Result<Unit> = try {
        val uri = withContext(Dispatchers.IO) {
            val updatesRoot = File(context.cacheDir, "updates").canonicalFile
            val canonicalApk = File(downloaded.apkFilePath).canonicalFile
            require(canonicalApk.parentFile == updatesRoot && canonicalApk.isFile) {
                "Update APK is missing from the app cache."
            }
            require(Sha256ChecksumsParser.computeFileSha256(canonicalApk).equals(downloaded.sha256, ignoreCase = true)) {
                "The cached APK checksum has changed."
            }
            verifyUpdateApk(context, canonicalApk, expectedVersion)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", canonicalApk)
        }
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        withContext(Dispatchers.Main.immediate) { context.startActivity(installIntent) }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun openReleasePageInBrowser(context: Context, url: String): Result<Unit> = runCatching {
        require(
            UpdateUrlValidator.isAllowedReleaseAssetUrl(url) || url == UpdateConstants.RELEASES_PAGE_URL
        ) {
            "Disallowed release URL."
        }
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.updateVersionCode(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun PackageInfo.signingIdentity(): UpdateSigningIdentity {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = signingInfo ?: return UpdateSigningIdentity(emptySet())
            return UpdateSigningIdentity(
                current = info.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet(),
                history = if (info.hasMultipleSigners()) emptySet()
                    else info.signingCertificateHistory.orEmpty().map { it.toCharsString() }.toSet()
            )
        }
        return UpdateSigningIdentity(signatures.orEmpty().map { it.toCharsString() }.toSet())
    }
}

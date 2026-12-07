package com.kaivylabs.kivitunerobd.updater

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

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

    fun launchApkInstall(context: Context, apkFile: File): Result<Unit> = runCatching {
        val updatesRoot = File(context.cacheDir, "updates").canonicalFile
        val canonicalApk = apkFile.canonicalFile
        require(canonicalApk.isFile && canonicalApk.length() > 0L) {
            "Update APK file is missing or empty."
        }
        val expectedPrefix = updatesRoot.path + File.separator
        require(canonicalApk.path.startsWith(expectedPrefix)) {
            "Refusing to install APK outside updates cache."
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            canonicalApk
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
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
}

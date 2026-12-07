package com.kaivylabs.kivitunerobd.features.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.design.components.KiviDangerOutlineButton
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.updater.ApkInstallLauncher
import com.kaivylabs.kivitunerobd.updater.AppUpdateUiState
import com.kaivylabs.kivitunerobd.updater.DownloadedUpdate
import com.kaivylabs.kivitunerobd.updater.UpdateConstants
import com.kaivylabs.kivitunerobd.updater.UpdateErrorReason
import com.kaivylabs.kivitunerobd.updater.UpdatePhase
import com.kaivylabs.kivitunerobd.updater.UpdateReleaseInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppUpdateScreen(
    updateState: AppUpdateUiState,
    onCheckNow: () -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onSkipRelease: () -> Unit,
    onRefreshInstallPermission: () -> Unit,
    onReportInstallLaunchFailure: (String?) -> Unit,
    onClearCache: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshInstallPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val phase = updateState.phase
    val isBusy = phase is UpdatePhase.Checking ||
        phase is UpdatePhase.Downloading ||
        phase is UpdatePhase.Verifying

    KiviSubpageScaffold(
        title = kiviText("App Updates", "Pembaruan Aplikasi"),
        subtitle = kiviText(
            "Signed GitHub Releases with SHA-256 verification",
            "Rilis GitHub tertanda dengan verifikasi SHA-256"
        ),
        onBack = onBack,
        modifier = modifier
    ) {
        InstalledVersionCard(
            updateState = updateState,
            isBusy = isBusy,
            onToggleAutoCheck = onToggleAutoCheck,
            onCheckNow = onCheckNow
        )

        UpdateStatusCard(
            context = context,
            updateState = updateState,
            onCheckNow = onCheckNow,
            onDownloadUpdate = onDownloadUpdate,
            onCancelDownload = onCancelDownload,
            onSkipRelease = onSkipRelease,
            onReportInstallLaunchFailure = onReportInstallLaunchFailure,
            onClearCache = onClearCache
        )
    }
}

@Composable
private fun InstalledVersionCard(
    updateState: AppUpdateUiState,
    isBusy: Boolean,
    onToggleAutoCheck: (Boolean) -> Unit,
    onCheckNow: () -> Unit
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    val autoEnabled = updateState.settings.autoCheckEnabled
    val lastCheckedLabel = if (updateState.settings.lastCheckedAtMs > 0L) {
        formatCheckedTimestamp(updateState.settings.lastCheckedAtMs, language)
    } else {
        kiviText("Never", "Belum pernah")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = kiviText("Installed Version", "Versi Terpasang"),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                Text(
                    text = "v${updateState.currentVersionName} (${updateState.currentVersionCode})",
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                label = if (updateState.isDebugBuild) "Debug" else "Release",
                accent = if (updateState.isDebugBuild) colors.warning else colors.accentHighlight
            )
        }

        Text(
            text = kiviText("Last checked: $lastCheckedLabel", "Terakhir diperiksa: $lastCheckedLabel"),
            style = KiviTypography.caption,
            color = colors.textSecondary
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 54.dp)
                .clip(KiviShapes.Small)
                .background(colors.surfaceSecondary)
                .border(1.dp, if (autoEnabled) colors.accent else colors.border, KiviShapes.Small)
                .clickable(role = Role.Switch) { onToggleAutoCheck(!autoEnabled) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Text(
                    text = kiviText("Automatic Checks", "Cek Pembaruan Otomatis"),
                    style = KiviTypography.cardTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = kiviText(
                        "Quietly check GitHub every 6 hours while idle & online (never interrupts ECU sessions)",
                        "Cek ringan ke GitHub tiap 6 jam saat idle & online (tidak mengganggu koneksi ECU)"
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
            }
            Text(
                text = if (autoEnabled) kiviText("ON", "AKTIF") else kiviText("OFF", "MATI"),
                style = KiviTypography.cardTitle,
                color = if (autoEnabled) colors.success else colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }

        KiviPrimaryButton(
            text = if (updateState.phase is UpdatePhase.Checking) {
                kiviText("Checking GitHub...", "Memeriksa GitHub...")
            } else {
                kiviText("Check for Updates", "Cek Pembaruan")
            },
            onClick = onCheckNow,
            enabled = !isBusy,
            loading = updateState.phase is UpdatePhase.Checking,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun UpdateStatusCard(
    context: Context,
    updateState: AppUpdateUiState,
    onCheckNow: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onSkipRelease: () -> Unit,
    onReportInstallLaunchFailure: (String?) -> Unit,
    onClearCache: () -> Unit
) {
    when (val phase = updateState.phase) {
        UpdatePhase.Idle -> {
            SimpleStatusBox(
                title = kiviText("GitHub Releases Channel", "Saluran GitHub Releases"),
                body = kiviText(
                    "Tap Check for Updates anytime to fetch the latest signed APK and SHA-256 checksum from kaivyy/kiviTunerOBD.",
                    "Ketuk Cek Pembaruan kapan saja untuk memeriksa APK rilis tertanda dan checksum SHA-256 terbaru dari kaivyy/kiviTunerOBD."
                ),
                borderColor = KiviTheme.colors.border
            )
        }

        UpdatePhase.Checking -> {
            SimpleStatusBox(
                title = kiviText("Checking for Updates...", "Memeriksa Pembaruan..."),
                body = kiviText(
                    "Querying GitHub Releases metadata over HTTPS.",
                    "Mengambil metadata rilis terbaru dari GitHub melalui HTTPS."
                ),
                borderColor = KiviTheme.colors.accentHighlight
            )
        }

        is UpdatePhase.UpToDate -> {
            SimpleStatusBox(
                title = kiviText("You Are Up to Date", "Aplikasi Sudah Versi Terbaru"),
                body = kiviText(
                    "Version ${updateState.currentVersionName} matches or exceeds the latest public GitHub release.",
                    "Versi ${updateState.currentVersionName} sudah sama atau lebih baru dari rilis publik terbaru di GitHub."
                ),
                borderColor = KiviTheme.colors.success,
                secondaryActionLabel = kiviText("Open GitHub Releases", "Buka GitHub Releases"),
                onSecondaryAction = {
                    ApkInstallLauncher.openReleasePageInBrowser(context, UpdateConstants.RELEASES_PAGE_URL)
                }
            )
        }

        is UpdatePhase.UpdateAvailable -> {
            ReleaseAvailableCard(
                context = context,
                release = phase.release,
                isDebugBuild = updateState.isDebugBuild,
                isSkipped = phase.release.tagName == updateState.settings.skippedTag,
                onDownload = onDownloadUpdate,
                onSkipRelease = onSkipRelease
            )
        }

        is UpdatePhase.Downloading -> {
            DownloadProgressCard(
                release = phase.release,
                bytesRead = phase.bytesRead,
                totalBytes = phase.totalBytes,
                onCancel = onCancelDownload
            )
        }

        is UpdatePhase.Verifying -> {
            VerifyingCard(release = phase.release)
        }

        is UpdatePhase.ReadyToInstall -> {
            ReadyToInstallCard(
                context = context,
                release = phase.release,
                downloaded = phase.downloaded,
                needsInstallPermission = phase.needsInstallPermission,
                isDebugBuild = updateState.isDebugBuild,
                onReportInstallLaunchFailure = onReportInstallLaunchFailure,
                onClearCache = onClearCache
            )
        }

        is UpdatePhase.Error -> {
            UpdateErrorCard(
                context = context,
                error = phase,
                onRetryCheck = onCheckNow,
                onRetryDownload = onDownloadUpdate
            )
        }
    }
}

@Composable
private fun ReleaseAvailableCard(
    context: Context,
    release: UpdateReleaseInfo,
    isDebugBuild: Boolean,
    isSkipped: Boolean,
    onDownload: () -> Unit,
    onSkipRelease: () -> Unit
) {
    val colors = KiviTheme.colors
    val sizeMb = String.format(Locale.US, "%.2f MB", release.apkSizeBytes / (1024.0 * 1024.0))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.accentHighlight, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = kiviText("Update Available", "Pembaruan Tersedia"),
                    style = KiviTypography.caption,
                    color = colors.accentHighlight
                )
                Text(
                    text = release.title,
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(label = release.tagName, accent = colors.accentHighlight)
        }

        Text(
            text = "${release.apkAssetName} | $sizeMb",
            style = KiviTypography.caption,
            color = colors.textSecondary
        )

        if (isDebugBuild) {
            Text(
                text = kiviText(
                    "Note: Debug builds (.debug) use a separate app ID. Installing this signed release APK installs the release build separately without erasing debug data.",
                    "Catatan: Versi debug (.debug) memakai ID aplikasi terpisah. Memasang APK rilis ini akan menginstal versi release secara terpisah tanpa menimpa data debug."
                ),
                style = KiviTypography.caption,
                color = colors.warning
            )
        }

        if (release.releaseNotes.isNotBlank()) {
            ReleaseNotesBox(notes = release.releaseNotes)
        }

        KiviPrimaryButton(
            text = kiviText("Download & Verify APK", "Unduh & Verifikasi APK"),
            onClick = onDownload,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KiviSecondaryButton(
                text = kiviText("Open GitHub", "Buka GitHub"),
                onClick = { ApkInstallLauncher.openReleasePageInBrowser(context, release.htmlUrl) },
                modifier = Modifier.weight(1f)
            )
            if (!isSkipped) {
                KiviSecondaryButton(
                    text = kiviText("Remind Later", "Lewati Badge"),
                    onClick = onSkipRelease,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun DownloadProgressCard(
    release: UpdateReleaseInfo,
    bytesRead: Long,
    totalBytes: Long,
    onCancel: () -> Unit
) {
    val colors = KiviTheme.colors
    val readMb = String.format(Locale.US, "%.2f", bytesRead / (1024.0 * 1024.0))
    val totalMb = if (totalBytes > 0L) {
        String.format(Locale.US, "%.2f MB", totalBytes / (1024.0 * 1024.0))
    } else {
        "..."
    }
    val fraction = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    val percent = fraction?.let { "${(it * 100f).toInt()}%" } ?: "..."

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.accentHighlight, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = kiviText("Downloading ${release.tagName}", "Mengunduh ${release.tagName}"),
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = percent,
                style = KiviTypography.cardTitle.copy(fontFeatureSettings = "tnum"),
                color = colors.accentHighlight,
                maxLines = 1,
                softWrap = false
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(colors.trackInactive)
        ) {
            if (fraction != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(colors.accentHighlight)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxSize(),
                    color = colors.accentHighlight,
                    trackColor = colors.trackInactive
                )
            }
        }

        Text(
            text = "$readMb / $totalMb",
            style = KiviTypography.caption.copy(fontFeatureSettings = "tnum"),
            color = colors.textSecondary
        )

        KiviDangerOutlineButton(
            text = kiviText("Cancel Download", "Batalkan Unduhan"),
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun VerifyingCard(release: UpdateReleaseInfo) {
    val colors = KiviTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.accentHighlight, KiviShapes.Medium)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = colors.accentHighlight,
            strokeWidth = 2.5.dp
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = kiviText("Verifying SHA-256 Checksum...", "Memverifikasi Checksum SHA-256..."),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "Checking ${release.apkAssetName} against SHA256SUMS.txt",
                    "Mencocokkan ${release.apkAssetName} dengan SHA256SUMS.txt"
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
private fun ReadyToInstallCard(
    context: Context,
    release: UpdateReleaseInfo,
    downloaded: DownloadedUpdate,
    needsInstallPermission: Boolean,
    isDebugBuild: Boolean,
    onReportInstallLaunchFailure: (String?) -> Unit,
    onClearCache: () -> Unit
) {
    val colors = KiviTheme.colors
    val sizeMb = String.format(Locale.US, "%.2f MB", downloaded.sizeBytes / (1024.0 * 1024.0))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.success, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = KiviIcons.CheckCircle,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = kiviText("Verified & Ready to Install", "Terverifikasi & Siap Dipasang"),
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(label = downloaded.tagName, accent = colors.success)
        }

        Text(
            text = "${downloaded.apkFileName} ($sizeMb)\nSHA-256: ${downloaded.sha256.take(16)}...${downloaded.sha256.takeLast(12)}",
            style = KiviTypography.caption.copy(fontFeatureSettings = "tnum"),
            color = colors.textSecondary
        )

        if (isDebugBuild) {
            Text(
                text = kiviText(
                    "Note: Installing this signed APK installs the release package alongside this debug build.",
                    "Catatan: Memasang APK ini akan menginstal versi release berdampingan dengan versi debug."
                ),
                style = KiviTypography.caption,
                color = colors.warning
            )
        }

        if (release.releaseNotes.isNotBlank()) {
            ReleaseNotesBox(notes = release.releaseNotes)
        }

        if (needsInstallPermission) {
            Text(
                text = kiviText(
                    "Android requires enabling \"Allow from this source\" once for kiviTunerOBD. Your verified APK stays saved if Android restarts the app on Android 11.",
                    "Android meminta izin \"Izinkan dari sumber ini\" satu kali untuk kiviTunerOBD. File APK terverifikasi tetap tersimpan aman jika Android 11 me-restart aplikasi."
                ),
                style = KiviTypography.caption,
                color = colors.warning
            )
            KiviPrimaryButton(
                text = kiviText("Allow App Installs", "Izinkan Pasang Aplikasi"),
                onClick = {
                    ApkInstallLauncher.openUnknownAppSourcesSettings(context).onFailure { err ->
                        onReportInstallLaunchFailure(err.message)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            KiviPrimaryButton(
                text = kiviText("Install Update", "Pasang Pembaruan"),
                onClick = {
                    ApkInstallLauncher.launchApkInstall(context, File(downloaded.apkFilePath))
                        .onFailure { err ->
                            onReportInstallLaunchFailure(err.message)
                        }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KiviSecondaryButton(
                text = kiviText("Open GitHub", "Buka GitHub"),
                onClick = { ApkInstallLauncher.openReleasePageInBrowser(context, release.htmlUrl) },
                modifier = Modifier.weight(1f)
            )
            KiviDangerOutlineButton(
                text = kiviText("Delete Cached APK", "Hapus Cache APK"),
                onClick = onClearCache,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun UpdateErrorCard(
    context: Context,
    error: UpdatePhase.Error,
    onRetryCheck: () -> Unit,
    onRetryDownload: () -> Unit
) {
    val colors = KiviTheme.colors
    val headline = when (error.reason) {
        UpdateErrorReason.OFFLINE -> kiviText("No Internet Connection", "Tidak Ada Koneksi Internet")
        UpdateErrorReason.RATE_LIMITED -> kiviText("GitHub Rate Limit Reached", "Batas API GitHub Tercapai")
        UpdateErrorReason.NO_SIGNED_APK -> kiviText("Signed APK Not Published Yet", "APK Signed Belum Tersedia")
        UpdateErrorReason.CHECKSUM_MISMATCH -> kiviText("Checksum Verification Failed", "Verifikasi SHA-256 Gagal")
        UpdateErrorReason.NETWORK_ERROR -> kiviText("Network Request Failed", "Gagal Menghubungi GitHub")
        UpdateErrorReason.STORAGE_ERROR -> kiviText("Cache Storage Error", "Gagal Menyimpan File Cache")
        UpdateErrorReason.INSTALL_LAUNCH_FAILED -> kiviText("Cannot Open Installer", "Gagal Membuka Pemasang Android")
    }
    val guidance = when (error.reason) {
        UpdateErrorReason.OFFLINE -> kiviText(
            "Connect to Wi-Fi or mobile data with internet access, then try again.",
            "Hubungkan ke Wi-Fi atau data seluler yang memiliki internet, lalu coba lagi."
        )
        UpdateErrorReason.RATE_LIMITED -> kiviText(
            "Too many unauthenticated GitHub API requests. Wait a bit or open the release page directly.",
            "Permintaan GitHub API sementara dibatasi. Tunggu sebentar atau buka halaman rilis langsung."
        )
        UpdateErrorReason.NO_SIGNED_APK -> kiviText(
            "The latest tag exists on GitHub, but a signed APK + SHA256SUMS.txt asset is missing.",
            "Tag terbaru sudah ada di GitHub, namun aset APK signed atau SHA256SUMS.txt belum lengkap."
        )
        UpdateErrorReason.CHECKSUM_MISMATCH -> kiviText(
            "Downloaded file did not match SHA256SUMS.txt and was deleted automatically for safety.",
            "File unduhan tidak cocok dengan SHA256SUMS.txt dan otomatis dihapus demi keamanan."
        )
        UpdateErrorReason.NETWORK_ERROR -> kiviText(
            "Could not complete HTTPS download (${error.detail ?: "connection error"}).",
            "Unduhan HTTPS tidak dapat diselesaikan (${error.detail ?: "gangguan jaringan"})."
        )
        UpdateErrorReason.STORAGE_ERROR -> kiviText(
            "Check free device storage space before downloading again.",
            "Periksa sisa ruang penyimpanan perangkat sebelum mengunduh ulang."
        )
        UpdateErrorReason.INSTALL_LAUNCH_FAILED -> kiviText(
            "Android could not launch the package installer (${error.detail ?: "system restriction"}).",
            "Android tidak dapat membuka pemasang paket (${error.detail ?: "pembatasan sistem"})."
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.danger, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = headline,
            style = KiviTypography.sectionTitle,
            color = colors.danger
        )
        Text(
            text = guidance,
            style = KiviTypography.body,
            color = colors.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (error.release != null) {
                KiviPrimaryButton(
                    text = kiviText("Retry Download", "Unduh Ulang"),
                    onClick = onRetryDownload,
                    modifier = Modifier.weight(1f)
                )
            } else {
                KiviPrimaryButton(
                    text = kiviText("Try Again", "Coba Lagi"),
                    onClick = onRetryCheck,
                    modifier = Modifier.weight(1f)
                )
            }
            KiviSecondaryButton(
                text = kiviText("Open GitHub", "Buka GitHub"),
                onClick = {
                    val target = error.release?.htmlUrl ?: UpdateConstants.RELEASES_PAGE_URL
                    ApkInstallLauncher.openReleasePageInBrowser(context, target)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SimpleStatusBox(
    title: String,
    body: String,
    borderColor: Color,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, borderColor, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = KiviTypography.sectionTitle,
            color = colors.textPrimary
        )
        Text(
            text = body,
            style = KiviTypography.body,
            color = colors.textSecondary
        )
        if (secondaryActionLabel != null && onSecondaryAction != null) {
            Spacer(modifier = Modifier.height(2.dp))
            KiviSecondaryButton(
                text = secondaryActionLabel,
                onClick = onSecondaryAction,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ReleaseNotesBox(notes: String) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Small)
            .background(colors.surfaceSecondary)
            .border(1.dp, colors.border, KiviShapes.Small)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = kiviText("Release Notes", "Catatan Rilis"),
            style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary
        )
        Text(
            text = notes,
            style = KiviTypography.caption,
            color = colors.textSecondary
        )
    }
}

@Composable
private fun StatusPill(
    label: String,
    accent: Color
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = KiviTypography.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun formatCheckedTimestamp(timestampMs: Long, language: AppLanguage): String {
    val locale = if (language == AppLanguage.INDONESIAN) {
        Locale.forLanguageTag("id-ID")
    } else {
        Locale.US
    }
    return SimpleDateFormat("dd MMM yyyy, HH:mm", locale).format(Date(timestampMs))
}

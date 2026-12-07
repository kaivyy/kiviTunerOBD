package com.kaivylabs.kivitunerobd.updater

import com.kaivylabs.kivitunerobd.diagnostic.protocol.MinimalJsonReader

/**
 * Clean-room parser for GitHub Releases API JSON using MinimalJsonReader (zero third-party JSON deps).
 */
object GitHubReleaseParser {
    private const val MAX_NOTES_CHARS = 3_500

    class MissingSignedApkException(message: String) : IllegalStateException(message)

    @Suppress("UNCHECKED_CAST")
    fun parseLatestRelease(rawJson: String): Result<UpdateReleaseInfo> {
        if (rawJson.length > UpdateConstants.MAX_JSON_BYTES) {
            return Result.failure(IllegalArgumentException("Release response exceeds 256 KB limit."))
        }
        return runCatching {
            val root = MinimalJsonReader(rawJson).parseRoot() as? Map<String, Any?>
                ?: error("GitHub release root must be a JSON object.")

            if ((root["draft"] as? Boolean) == true) {
                error("Latest release is marked as draft.")
            }
            if ((root["prerelease"] as? Boolean) == true) {
                error("Latest release is a prerelease.")
            }

            val tagName = (root["tag_name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: error("Release missing tag_name.")
            val semver = SemanticVersion.parseOrNull(tagName)
                ?: error("Invalid semantic tag_name: $tagName")
            val normalizedVersion = "${semver.major}.${semver.minor}.${semver.patch}" +
                (semver.preRelease?.let { "-$it" } ?: "")

            val rawTitle = (root["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: tagName
            val rawNotes = (root["body"] as? String).orEmpty()
            val sanitizedNotes = sanitizeNotes(rawNotes)

            val rawHtmlUrl = (root["html_url"] as? String)?.trim().orEmpty()
            val htmlUrl = if (UpdateUrlValidator.isAllowedReleaseAssetUrl(rawHtmlUrl)) {
                rawHtmlUrl
            } else {
                "${UpdateConstants.RELEASES_PAGE_URL}/tag/$tagName"
            }

            val publishedAt = (root["published_at"] as? String)?.trim().orEmpty()
            val assets = root["assets"] as? List<*> ?: emptyList<Any?>()

            var chosenApkName: String? = null
            var chosenApkUrl: String? = null
            var chosenApkSize = 0L
            var checksumsUrl: String? = null

            for (entry in assets) {
                val asset = entry as? Map<String, Any?> ?: continue
                val assetName = (asset["name"] as? String)?.trim() ?: continue
                if (!UpdateUrlValidator.isSafeAssetFileName(assetName)) continue

                val downloadUrl = (asset["browser_download_url"] as? String)?.trim() ?: continue
                if (!UpdateUrlValidator.isAllowedReleaseAssetUrl(downloadUrl)) continue

                val assetSize = (asset["size"] as? Number)?.toLong() ?: 0L

                if (assetName.equals("SHA256SUMS.txt", ignoreCase = true) &&
                    assetSize in 1L..UpdateConstants.MAX_CHECKSUM_BYTES.toLong()
                ) {
                    if (checksumsUrl == null) {
                        checksumsUrl = downloadUrl
                    }
                    continue
                }

                val isSignedApk = assetName.endsWith("-signed.apk", ignoreCase = true)
                if (isSignedApk && assetSize in UpdateConstants.MIN_APK_BYTES..UpdateConstants.MAX_APK_BYTES) {
                    if (chosenApkUrl == null) {
                        chosenApkName = assetName
                        chosenApkUrl = downloadUrl
                        chosenApkSize = assetSize
                    }
                }
            }

            if (chosenApkName == null || chosenApkUrl == null) {
                throw MissingSignedApkException(
                    "Release $tagName does not contain a valid signed APK asset."
                )
            }

            UpdateReleaseInfo(
                tagName = tagName,
                versionName = normalizedVersion,
                title = sanitizeSingleLine(rawTitle, 120),
                releaseNotes = sanitizedNotes,
                htmlUrl = htmlUrl,
                publishedAt = publishedAt.take(32),
                apkAssetName = chosenApkName,
                apkDownloadUrl = chosenApkUrl,
                apkSizeBytes = chosenApkSize,
                checksumsUrl = checksumsUrl
            )
        }
    }

    private fun sanitizeSingleLine(raw: String, maxChars: Int): String =
        raw.replace('\r', ' ')
            .replace('\n', ' ')
            .filter { ch -> ch >= ' ' }
            .trim()
            .take(maxChars)

    private fun sanitizeNotes(raw: String): String {
        val normalized = raw.replace("\r\n", "\n")
            .replace('\r', '\n')
            .filter { ch -> ch == '\n' || ch == '\t' || ch >= ' ' }
            .trim()
        return if (normalized.length <= MAX_NOTES_CHARS) {
            normalized
        } else {
            normalized.take(MAX_NOTES_CHARS).trimEnd() + "\n..."
        }
    }
}

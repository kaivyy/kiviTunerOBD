package com.kaivylabs.kivitunerobd.updater

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface FetchJsonResult {
    data class Success(val body: String) : FetchJsonResult
    data object RateLimited : FetchJsonResult
    data object NotFound : FetchJsonResult
    data class NetworkError(val message: String) : FetchJsonResult
}

data class DownloadStreamResult(
    val bytesWritten: Long,
    val sha256Hex: String
)

interface UpdateNetworkClient {
    suspend fun fetchLatestReleaseJson(userAgent: String): FetchJsonResult

    suspend fun fetchText(
        url: String,
        maxBytes: Int,
        userAgent: String
    ): Result<String>

    suspend fun downloadToFile(
        url: String,
        destination: File,
        maxBytes: Long,
        userAgent: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<DownloadStreamResult>
}

class GitHubUpdateHttpClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : UpdateNetworkClient {

    override suspend fun fetchLatestReleaseJson(userAgent: String): FetchJsonResult =
        withContext(ioDispatcher) {
            var conn: HttpsURLConnection? = null
            try {
                conn = openValidatedConnection(
                    initialUrl = UpdateConstants.LATEST_RELEASE_API_URL,
                    isApiRequest = true,
                    readTimeoutMs = API_READ_TIMEOUT_MS,
                    userAgent = userAgent
                )
                val code = conn.responseCode
                when {
                    code in 200..299 -> {
                        val body = readBoundedUtf8(conn.inputStream, UpdateConstants.MAX_JSON_BYTES)
                        FetchJsonResult.Success(body)
                    }
                    code == 429 || (code == 403 && conn.getHeaderField("X-RateLimit-Remaining") == "0") -> {
                        FetchJsonResult.RateLimited
                    }
                    code == 404 -> FetchJsonResult.NotFound
                    else -> FetchJsonResult.NetworkError("HTTP $code")
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                FetchJsonResult.NetworkError(e.message ?: e::class.java.simpleName)
            } finally {
                conn?.disconnect()
            }
        }

    override suspend fun fetchText(
        url: String,
        maxBytes: Int,
        userAgent: String
    ): Result<String> = withContext(ioDispatcher) {
        if (!UpdateUrlValidator.isAllowedReleaseAssetUrl(url)) {
            return@withContext Result.failure(SecurityException("Disallowed text asset URL"))
        }
        var conn: HttpsURLConnection? = null
        try {
            conn = openValidatedConnection(
                initialUrl = url,
                isApiRequest = false,
                readTimeoutMs = API_READ_TIMEOUT_MS,
                userAgent = userAgent
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("HTTP $code"))
            }
            Result.success(readBoundedUtf8(conn.inputStream, maxBytes))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    override suspend fun downloadToFile(
        url: String,
        destination: File,
        maxBytes: Long,
        userAgent: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<DownloadStreamResult> = withContext(ioDispatcher) {
        if (!UpdateUrlValidator.isAllowedReleaseAssetUrl(url)) {
            return@withContext Result.failure(SecurityException("Disallowed APK download URL"))
        }
        destination.parentFile?.mkdirs()
        if (destination.exists()) {
            runCatching { destination.delete() }
        }

        var conn: HttpsURLConnection? = null
        try {
            conn = openValidatedConnection(
                initialUrl = url,
                isApiRequest = false,
                readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS,
                userAgent = userAgent
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("HTTP $code"))
            }
            val declaredLength = conn.contentLengthLong
            if (declaredLength > maxBytes) {
                return@withContext Result.failure(IllegalStateException("APK exceeds maximum size limit"))
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            var bytesWritten = 0L
            var lastProgressAtMs = 0L
            var lastProgressBytes = 0L

            conn.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        bytesWritten += read
                        if (bytesWritten > maxBytes) {
                            throw IllegalStateException("Downloaded APK exceeds 50 MB limit")
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)

                        val now = System.currentTimeMillis()
                        if (now - lastProgressAtMs >= PROGRESS_THROTTLE_MS ||
                            bytesWritten - lastProgressBytes >= PROGRESS_BYTE_STEP
                        ) {
                            lastProgressAtMs = now
                            lastProgressBytes = bytesWritten
                            onProgress(bytesWritten, declaredLength)
                        }
                    }
                    output.flush()
                }
            }

            if (bytesWritten <= 0L) {
                runCatching { destination.delete() }
                return@withContext Result.failure(IllegalStateException("Downloaded APK is empty"))
            }

            onProgress(bytesWritten, declaredLength.takeIf { it > 0L } ?: bytesWritten)
            Result.success(
                DownloadStreamResult(
                    bytesWritten = bytesWritten,
                    sha256Hex = Sha256ChecksumsParser.toHex(digest.digest())
                )
            )
        } catch (cancel: CancellationException) {
            runCatching { destination.delete() }
            throw cancel
        } catch (e: Exception) {
            runCatching { destination.delete() }
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun openValidatedConnection(
        initialUrl: String,
        isApiRequest: Boolean,
        readTimeoutMs: Int,
        userAgent: String
    ): HttpsURLConnection {
        val initialAllowed = if (isApiRequest) {
            UpdateUrlValidator.isAllowedApiUrl(initialUrl)
        } else {
            UpdateUrlValidator.isAllowedReleaseAssetUrl(initialUrl)
        }
        if (!initialAllowed) {
            throw SecurityException("Disallowed initial URL: $initialUrl")
        }

        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            currentCoroutineContext().ensureActive()
            val conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                ?: throw SecurityException("Non-HTTPS connection rejected")
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", userAgent)
            if (isApiRequest && hop == 0) {
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }

            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }

            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect response missing Location header")
                }
                val resolved = URI(currentUrl).resolve(location).toString()
                if (!UpdateUrlValidator.isAllowedRedirectUrl(resolved)) {
                    throw SecurityException("Redirect target rejected by host allowlist")
                }
                currentUrl = resolved
                continue
            }
            return conn
        }
        throw IllegalStateException("Exceeded maximum redirect hops ($MAX_REDIRECT_HOPS)")
    }

    private suspend fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("Response exceeds $maxBytes byte limit")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val API_READ_TIMEOUT_MS = 12_000
        const val DOWNLOAD_READ_TIMEOUT_MS = 20_000
        const val MAX_REDIRECT_HOPS = 5
        const val PROGRESS_THROTTLE_MS = 80L
        const val PROGRESS_BYTE_STEP = 64L * 1024L
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

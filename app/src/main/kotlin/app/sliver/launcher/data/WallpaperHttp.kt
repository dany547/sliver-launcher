package app.sliver.launcher.data

import app.sliver.core.wallpaper.WallpaperHosts
import app.sliver.core.wallpaper.WallpaperLimits
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** The single network seam; tests replace it so no test touches the real network. */
interface WallpaperTransport {
    suspend fun api(url: String): WallpaperResponse<String>

    suspend fun image(url: String): WallpaperResponse<ByteArray>
}

sealed interface WallpaperResponse<out T> {
    data class Ok<T>(val value: T) : WallpaperResponse<T>
    data class RateLimited(val retryAfterMs: Long) : WallpaperResponse<Nothing>
    data object Failure : WallpaperResponse<Nothing>
}

/**
 * HTTPS-only client with a host allowlist, vetted redirects, timeouts and a hard byte cap.
 * Sends only the User-Agent; no identifiers, cookies or referrer.
 */
open class HttpWallpaperTransport(
    private val clock: () -> Long = System::currentTimeMillis,
) : WallpaperTransport {
    protected open fun openConnection(url: URL): HttpURLConnection? =
        url.openConnection() as? HttpURLConnection

    override suspend fun api(url: String): WallpaperResponse<String> =
        when (val response = fetch(url, WallpaperHosts.API, MAX_API_BYTES, "application/json")) {
            is WallpaperResponse.Ok -> WallpaperResponse.Ok(response.value.toString(Charsets.UTF_8))
            is WallpaperResponse.RateLimited -> response
            WallpaperResponse.Failure -> WallpaperResponse.Failure
        }

    override suspend fun image(url: String): WallpaperResponse<ByteArray> =
        fetch(url, WallpaperHosts.DOWNLOAD, WallpaperLimits.MAX_IMAGE_BYTES.toInt(), "image/*")

    private suspend fun fetch(
        start: String,
        hosts: Set<String>,
        maxBytes: Int,
        accept: String,
    ): WallpaperResponse<ByteArray> {
        var current = parseAllowed(start, hosts) ?: return WallpaperResponse.Failure
        return withContext(Dispatchers.IO) {
            var redirects = 0
            while (redirects <= MAX_REDIRECTS) {
                currentCoroutineContext().ensureActive()
                val connection = try {
                    openConnection(current)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: return@withContext WallpaperResponse.Failure
                val outcome = try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.useCaches = false
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("User-Agent", USER_AGENT)
                    connection.setRequestProperty("Accept", accept)
                    read(connection, current, hosts, maxBytes)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    return@withContext WallpaperResponse.Failure
                } finally {
                    try {
                        connection.disconnect()
                    } catch (_: Exception) {
                    }
                }
                when (outcome) {
                    is Outcome.Response -> return@withContext outcome.result
                    is Outcome.Redirect -> {
                        redirects++
                        if (redirects > MAX_REDIRECTS) return@withContext WallpaperResponse.Failure
                        current = outcome.url
                    }
                }
            }
            WallpaperResponse.Failure
        }
    }

    private suspend fun read(
        connection: HttpURLConnection,
        current: URL,
        hosts: Set<String>,
        maxBytes: Int,
    ): Outcome = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            try {
                connection.disconnect()
            } catch (_: Exception) {
            }
        }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        val result = try {
            execute(connection, current, hosts, maxBytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FAILURE
        }
        if (continuation.isActive) continuation.resume(result)
    }

    private fun execute(
        connection: HttpURLConnection,
        current: URL,
        hosts: Set<String>,
        maxBytes: Int,
    ): Outcome {
        val code = connection.responseCode
        if (code == 429) {
            return Outcome.Response(WallpaperResponse.RateLimited(retryAfterMs(connection.getHeaderField("Retry-After"))))
        }
        if (code in REDIRECT_CODES) {
            val location = connection.getHeaderField("Location") ?: return FAILURE
            val resolved = try {
                URL(current, location)
            } catch (_: Exception) {
                return FAILURE
            }
            val allowed = parseAllowed(resolved.toString(), hosts) ?: return FAILURE
            return Outcome.Redirect(allowed)
        }
        if (code != HttpURLConnection.HTTP_OK) return FAILURE
        if (connection.contentLengthLong > maxBytes) return FAILURE
        val input = connection.inputStream ?: return FAILURE
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        input.use { stream ->
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) return FAILURE
                out.write(buffer, 0, count)
            }
        }
        return Outcome.Response(WallpaperResponse.Ok(out.toByteArray()))
    }

    private fun retryAfterMs(header: String?): Long {
        val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return DEFAULT_RETRY_MS
        if (value.all { it in '0'..'9' }) {
            val seconds = value.trimStart('0').ifEmpty { "0" }.toLongOrNull() ?: Long.MAX_VALUE
            return seconds.coerceIn(1, WallpaperLimits.MAX_RETRY_AFTER_MS / 1000) * 1000
        }
        return try {
            val deadline = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            Math.subtractExact(deadline, clock()).coerceIn(1000, WallpaperLimits.MAX_RETRY_AFTER_MS)
        } catch (_: DateTimeParseException) {
            DEFAULT_RETRY_MS
        } catch (_: ArithmeticException) {
            DEFAULT_RETRY_MS
        }
    }

    private fun parseAllowed(value: String, hosts: Set<String>): URL? {
        val url = try {
            URL(value)
        } catch (_: Exception) {
            return null
        }
        if (!url.protocol.equals("https", ignoreCase = true)) return null
        if (url.userInfo != null) return null
        if (url.host?.lowercase() !in hosts) return null
        return url
    }

    private sealed interface Outcome {
        data class Response(val result: WallpaperResponse<ByteArray>) : Outcome
        data class Redirect(val url: URL) : Outcome
    }

    protected companion object {
        private val FAILURE = Outcome.Response(WallpaperResponse.Failure)
        private const val DEFAULT_RETRY_MS = 5 * 60 * 1000L
        const val TIMEOUT_MS = 10_000
        const val MAX_REDIRECTS = 5
        const val MAX_API_BYTES = 512 * 1024
        const val USER_AGENT = "Sliver/0.3 (Android launcher)"
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

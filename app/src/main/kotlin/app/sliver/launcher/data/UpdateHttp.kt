package app.sliver.launcher.data

import android.net.Network
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class UpdateFailure(val error: UpdateError) : Exception()

internal interface UpdateTransport {
    suspend fun latest(): String?
    suspend fun download(url: String, network: Network?, read: suspend (InputStream) -> Unit)
}

internal class UpdateHttp(
    private val open: (URL, Network?) -> HttpURLConnection = { url, network ->
        (if (network == null) url.openConnection() else network.openConnection(url)) as HttpURLConnection
    },
) : UpdateTransport {
    override suspend fun latest(): String? {
        val json = ByteArrayOutputStream()
        val found = fetch(API, setOf("api.github.com"), "application/vnd.github+json", null, api = true) { input ->
            val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (json.size() + count > 512 * 1024) throw UpdateFailure(UpdateError.BAD_RELEASE)
                json.write(buffer, 0, count)
            }
        }
        return if (found) json.toString(Charsets.UTF_8.name()) else null
    }

    override suspend fun download(url: String, network: Network?, read: suspend (InputStream) -> Unit) {
        fetch(url, setOf("github.com", "release-assets.githubusercontent.com"), "application/octet-stream",
            network, api = false, read = read)
    }

    private suspend fun fetch(
        start: String,
        hosts: Set<String>,
        accept: String,
        network: Network?,
        api: Boolean,
        read: suspend (InputStream) -> Unit,
    ): Boolean {
        val invalid = if (api) UpdateError.BAD_RELEASE else UpdateError.VERIFY_FAILED
        try {
            var url = URL(start)
            repeat(6) { hop ->
                currentCoroutineContext().ensureActive()
                if (url.protocol != "https" || url.host.lowercase() !in hosts || url.userInfo != null ||
                    url.port !in setOf(-1, 443)
                ) throw UpdateFailure(invalid)
                val connection = open(url, network)
                try {
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 10_000
                    connection.setRequestProperty("User-Agent", "Sliver (Android launcher)")
                    connection.setRequestProperty("Accept", accept)
                    val status = connection.responseCode
                    when {
                        status == 200 -> {
                            connection.inputStream.use { read(it) }
                            return true
                        }
                        status == 404 && api -> return false
                        status == 429 || (status == 403 &&
                            (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                                connection.getHeaderField("Retry-After") != null)) ->
                            throw UpdateFailure(UpdateError.LIMIT_REACHED)
                        status in setOf(301, 302, 303, 307, 308) && hop < 5 -> {
                            val location = connection.getHeaderField("Location") ?: throw UpdateFailure(invalid)
                            url = URL(url, location)
                        }
                        status >= 500 -> throw UpdateFailure(UpdateError.NO_NETWORK)
                        else -> throw UpdateFailure(invalid)
                    }
                } finally {
                    connection.disconnect()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: java.net.MalformedURLException) {
            throw UpdateFailure(invalid)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            throw UpdateFailure(UpdateError.NO_NETWORK)
        }
        throw UpdateFailure(invalid)
    }

    private companion object {
        const val API = "https://api.github.com/repos/dany547/sliver-launcher/releases/latest"
    }
}

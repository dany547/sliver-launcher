package app.sliver.launcher.data

import app.sliver.core.wallpaper.WallpaperLimits
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperHttpTest {
    private class FakeConnection(
        url: URL,
        var code: Int = 200,
        var body: ByteArray? = "ok".toByteArray(),
        var location: String? = null,
        var contentLength: Long = -1L,
        var stream: InputStream? = null,
    ) : HttpURLConnection(url) {
        val headers = mutableMapOf<String, String>()
        var disconnected = false
        val release = CountDownLatch(1)

        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
            release.countDown()
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = code
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Location", ignoreCase = true)) location else headers[name]
        override fun getContentLengthLong(): Long = contentLength
        override fun setRequestProperty(key: String?, value: String?) {
            if (key != null && value != null) headers[key] = value
        }
        override fun getRequestProperty(key: String?): String? = headers[key]
        override fun getRequestProperties(): MutableMap<String, MutableList<String>> = mutableMapOf()
        override fun getInputStream(): InputStream {
            if (code != 200) throw IOException("no body")
            return stream ?: ByteArrayInputStream(body ?: ByteArray(0))
        }
    }

    private class RecordingTransport(
        private val connections: Map<String, FakeConnection>,
        clock: () -> Long = System::currentTimeMillis,
    ) : HttpWallpaperTransport(clock) {
        val opened = mutableListOf<URL>()
        override fun openConnection(url: URL): HttpURLConnection? {
            opened += url
            return connections[url.toString()]
        }
    }

    @Test fun rejectsNonHttpsUnknownHostsAndCredentials() = runBlocking {
        val transport = RecordingTransport(emptyMap())
        assertEquals(WallpaperResponse.Failure, transport.image("http://upload.wikimedia.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.image("https://example.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.image("https://upload.wikimedia.org.evil.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.image("https://user:pass@upload.wikimedia.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.image("not a url"))
        assertEquals(WallpaperResponse.Failure, transport.image("https://api.openverse.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.api("https://upload.wikimedia.org/a.jpg"))
        assertEquals(WallpaperResponse.Failure, transport.api("http://api.openverse.org/v1/images/"))
        assertTrue(transport.opened.isEmpty())
    }

    @Test fun allDownloadHostsAreAllowedWithTheRequiredHeadersAndTimeouts() = runBlocking {
        val hosts = listOf(
            "upload.wikimedia.org", "thumb.wikimedia.org", "cdn.stocksnap.io", "images.rawpixel.com",
            "live.staticflickr.com", "images.metmuseum.org",
        )
        for (host in hosts) {
            val url = "https://$host/photo.jpg"
            val connection = FakeConnection(URL(url), body = byteArrayOf(1, 2, 3))
            val transport = RecordingTransport(mapOf(url to connection))
            assertEquals(listOf<Byte>(1, 2, 3), (transport.image(url) as WallpaperResponse.Ok).value.toList())
            assertEquals("Sliver/0.3 (Android launcher)", connection.headers["User-Agent"])
            assertEquals("image/*", connection.headers["Accept"])
            assertEquals(10_000, connection.connectTimeout)
            assertEquals(10_000, connection.readTimeout)
            assertFalse(connection.instanceFollowRedirects)
            assertFalse(connection.useCaches)
            assertEquals("GET", connection.requestMethod)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun apiOnlyAllowsTheThreeApiHosts() = runBlocking {
        val url = "https://api.openverse.org/v1/images/?q=forest"
        val connection = FakeConnection(URL(url), body = """{"results":[]}""".toByteArray())
        val transport = RecordingTransport(mapOf(url to connection))
        assertEquals(WallpaperResponse.Ok("""{"results":[]}"""), transport.api(url))
        assertEquals("application/json", connection.headers["Accept"])
        assertEquals("Sliver/0.3 (Android launcher)", connection.headers["User-Agent"])
        val met = "https://collectionapi.metmuseum.org/public/collection/v1.1/search?q=art"
        val metConnection = FakeConnection(URL(met), body = byteArrayOf())
        val metTransport = RecordingTransport(mapOf(met to metConnection))
        assertEquals(WallpaperResponse.Ok(""), metTransport.api(met))
        val commons = "https://commons.wikimedia.org/w/api.php?action=query"
        val commonsConnection = FakeConnection(URL(commons), body = "{}".toByteArray())
        val commonsTransport = RecordingTransport(mapOf(commons to commonsConnection))
        assertEquals(WallpaperResponse.Ok("{}"), commonsTransport.api(commons))
    }

    @Test fun redirectsAreFollowedOnlyWithinAllowedHostsAndHttps() = runBlocking {
        val start = "https://upload.wikimedia.org/a.jpg"
        val next = "https://cdn.stocksnap.io/b.jpg"
        val c1 = FakeConnection(URL(start), code = 302, location = next)
        val c2 = FakeConnection(URL(next), body = byteArrayOf(7))
        val ok = RecordingTransport(mapOf(start to c1, next to c2))
        assertEquals(listOf<Byte>(7), (ok.image(start) as WallpaperResponse.Ok).value.toList())
        assertEquals(listOf(URL(start), URL(next)), ok.opened)

        val relative = FakeConnection(URL(start), code = 301, location = "/b.jpg")
        val resolved = URL("https://upload.wikimedia.org/b.jpg")
        val c3 = FakeConnection(resolved, body = byteArrayOf(8))
        val rel = RecordingTransport(mapOf(start to relative, resolved.toString() to c3))
        assertEquals(listOf<Byte>(8), (rel.image(start) as WallpaperResponse.Ok).value.toList())

        val evil = FakeConnection(URL(start), code = 302, location = "https://evil.example/x.jpg")
        val rejected = RecordingTransport(mapOf(start to evil))
        assertEquals(WallpaperResponse.Failure, rejected.image(start))
        assertEquals(1, rejected.opened.size)

        val downgrade = FakeConnection(URL(start), code = 302, location = "http://upload.wikimedia.org/a.jpg")
        val insecure = RecordingTransport(mapOf(start to downgrade))
        assertEquals(WallpaperResponse.Failure, insecure.image(start))
        assertEquals(1, insecure.opened.size)

        val missing = FakeConnection(URL(start), code = 302, location = null)
        assertEquals(WallpaperResponse.Failure, RecordingTransport(mapOf(start to missing)).image(start))
    }

    @Test fun redirectLoopsStopAfterFiveHops() = runBlocking {
        val urls = (0..6).map { "https://upload.wikimedia.org/$it.jpg" }
        val connections = urls.mapIndexed { index, url ->
            url to FakeConnection(URL(url), code = 302, location = urls.getOrNull(index + 1))
        }.toMap()
        val transport = RecordingTransport(connections)
        assertEquals(WallpaperResponse.Failure, transport.image(urls.first()))
        assertEquals(6, transport.opened.size)
    }

    @Test fun rejectsErrorStatusAndOversizedResponses() = runBlocking {
        val url = "https://upload.wikimedia.org/a.jpg"
        val notFound = FakeConnection(URL(url), code = 404)
        assertEquals(WallpaperResponse.Failure, RecordingTransport(mapOf(url to notFound)).image(url))

        val declaredBig = FakeConnection(URL(url), contentLength = WallpaperLimits.MAX_IMAGE_BYTES + 1)
        assertEquals(WallpaperResponse.Failure, RecordingTransport(mapOf(url to declaredBig)).image(url))

        class EndlessStream(private val total: Long) : InputStream() {
            private var sent = 0L
            override fun read(): Int = if (sent++ < total) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent >= total) return -1
                val count = minOf(len.toLong(), total - sent).toInt()
                sent += count
                return count
            }
        }
        val streamedBig = FakeConnection(
            URL(url),
            contentLength = -1L,
            stream = EndlessStream(WallpaperLimits.MAX_IMAGE_BYTES + 1),
        )
        assertEquals(WallpaperResponse.Failure, RecordingTransport(mapOf(url to streamedBig)).image(url))

        val atCap = FakeConnection(
            URL(url),
            contentLength = WallpaperLimits.MAX_IMAGE_BYTES,
            body = byteArrayOf(1, 2),
        )
        val response = RecordingTransport(mapOf(url to atCap)).image(url) as WallpaperResponse.Ok
        assertEquals(listOf<Byte>(1, 2), response.value.toList())
    }

    @Test fun rateLimitsParseSecondsOnApiAndDatesOnImageRequests() = runBlocking {
        val api = "https://api.openverse.org/v1/images/"
        val image = "https://upload.wikimedia.org/photo.jpg"
        val apiConnection = FakeConnection(URL(api), code = 429).apply { headers["Retry-After"] = "72181" }
        val imageConnection = FakeConnection(URL(image), code = 429).apply {
            headers["Retry-After"] = "Wed, 21 Oct 2015 07:28:00 GMT"
        }
        val transport = RecordingTransport(mapOf(api to apiConnection, image to imageConnection)) {
            Instant.parse("2015-10-21T07:27:40Z").toEpochMilli()
        }
        assertEquals(WallpaperResponse.RateLimited(72_181_000), transport.api(api))
        assertEquals(WallpaperResponse.RateLimited(20_000), transport.image(image))
        assertTrue(apiConnection.disconnected && imageConnection.disconnected)
    }

    @Test fun missingInvalidAndExtremeRetryAfterValuesHaveSaneBounds() = runBlocking {
        val url = "https://upload.wikimedia.org/photo.jpg"
        val connection = FakeConnection(URL(url), code = 429)
        val transport = RecordingTransport(mapOf(url to connection)) { 0L }
        val cases = listOf(null to 300_000L, "bad" to 300_000L, "-2" to 300_000L,
            "0" to 1000L, "999999999999999999999999999" to TimeUnit.DAYS.toMillis(7))
        for ((header, expected) in cases) {
            if (header != null) connection.headers["Retry-After"] = header
            assertEquals(WallpaperResponse.RateLimited(expected), transport.image(url))
        }
    }

    @Test fun cancellationDisconnectsTheConnection() = runBlocking {
        val url = "https://upload.wikimedia.org/slow.jpg"
        val readStarted = CountDownLatch(1)
        lateinit var connection: FakeConnection
        val blocking = object : InputStream() {
            override fun read(): Int {
                readStarted.countDown()
                connection.release.await(5, TimeUnit.SECONDS)
                if (connection.disconnected) throw IOException("disconnected")
                return -1
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int = read()
        }
        connection = FakeConnection(URL(url), stream = blocking)
        val transport = object : HttpWallpaperTransport() {
            override fun openConnection(url: URL): HttpURLConnection = connection
        }
        val job = launch(Dispatchers.IO) { transport.image(url) }
        assertTrue(readStarted.await(5, TimeUnit.SECONDS))
        withTimeout(5000) { job.cancelAndJoin() }
        assertTrue(connection.disconnected)
    }
}

package app.sliver.launcher.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateHttpTest {
    private class Connection(url: URL, private val status: Int, private val headers: Map<String, String>,
        private val body: ByteArray) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String) = headers[name]
        override fun getInputStream() = body.inputStream()
    }

    private class Fake {
        val opened = mutableListOf<Connection>()
        val urls = mutableListOf<String>()
        var body = byteArrayOf()
        var responder: (URL) -> Pair<Int, Map<String, String>> = { 200 to emptyMap() }
        val http = UpdateHttp { url, _ ->
            urls += url.toString()
            val (status, headers) = responder(url)
            Connection(url, status, headers, body).also { opened += it }
        }
    }

    @Test fun followsOnlyAllowedHttpsRedirectsWithGenericHeaders() = runBlocking {
        val fake = Fake()
        val apk = "https://github.com/download"
        val target = "https://release-assets.githubusercontent.com/apk"
        fake.body = "apk".toByteArray()
        fake.responder = { if (it.host == "github.com") 302 to mapOf("Location" to target) else 200 to emptyMap() }
        fake.http.download(apk, null) { assertEquals('a'.code, it.read()) }
        assertEquals(listOf(apk, target), fake.urls)
        for (request in fake.opened) {
            assertFalse(request.instanceFollowRedirects)
            assertEquals("Sliver (Android launcher)", request.getRequestProperty("User-Agent"))
            for (name in listOf("Cookie", "Referer", "Authorization")) assertNull(request.getRequestProperty(name))
            assertTrue(request.disconnected)
        }
    }

    @Test fun rejectsForeignHostsHttpCredentialsAndNonHttpsPortsBeforeConnecting() = runBlocking {
        for (target in listOf("https://example.com/apk", "http://github.com/apk", "https://user@github.com/apk",
            "https://github.com:1234/apk", "https://api.github.com/apk")) {
            val fake = Fake()
            fake.responder = { 302 to mapOf("Location" to target) }
            expect(UpdateError.VERIFY_FAILED) { fake.http.download("https://github.com/apk", null) { error("not allowed") } }
            assertEquals(1, fake.opened.size)
        }
        val fake = Fake()
        fake.responder = { 302 to mapOf("Location" to "https://github.com/apk") }
        expect(UpdateError.BAD_RELEASE) { fake.http.latest() }
        assertEquals(1, fake.opened.size)
    }

    @Test fun rateLimitNoReleaseNetworkFailureAndOversizedMetadata() = runBlocking {
        val fake = Fake()
        fake.responder = { 403 to mapOf("X-RateLimit-Remaining" to "0") }
        expect(UpdateError.LIMIT_REACHED) { fake.http.latest() }
        fake.responder = { 429 to emptyMap() }
        expect(UpdateError.LIMIT_REACHED) { fake.http.latest() }
        fake.responder = { 404 to emptyMap() }
        assertNull(fake.http.latest())
        fake.responder = { throw IOException() }
        expect(UpdateError.NO_NETWORK) { fake.http.latest() }
        fake.responder = { 200 to emptyMap() }
        fake.body = ByteArray(512 * 1024 + 1)
        expect(UpdateError.BAD_RELEASE) { fake.http.latest() }
    }

    private suspend fun expect(error: UpdateError, block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull() as? UpdateFailure
        assertEquals(error, failure?.error)
    }
}

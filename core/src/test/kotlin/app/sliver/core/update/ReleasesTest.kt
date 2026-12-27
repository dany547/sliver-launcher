package app.sliver.core.update

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val html = "https://github.com/dany547/sliver-launcher/releases/tag/v0.3.6"
    private val apkUrl = "https://github.com/dany547/sliver-launcher/releases/download/v0.3.6/sliver-0.3.6.apk"
    private val sha = "ab".repeat(32)

    private fun str(value: String) = JsonPrimitive(value).toString()

    private fun asset(
        name: String = "sliver-0.3.6.apk",
        size: String = "12345",
        digest: String = str("sha256:${sha.uppercase()}"),
        url: String = str(apkUrl),
    ) = """{"name":${str(name)},"size":$size,"digest":$digest,"browser_download_url":$url}"""

    private fun release(
        tag: String = str("v0.3.6"),
        draft: String = "false",
        prerelease: String = "false",
        body: String = str("Notes"),
        htmlUrl: String = str(html),
        assets: String = "[${asset()}]",
    ) = """{"tag_name":$tag,"draft":$draft,"prerelease":$prerelease,"body":$body,"html_url":$htmlUrl,"assets":$assets}"""

    @Test fun parsesAValidReleaseAndLowercasesTheDigest() {
        assertEquals(
            Release(
                versionName = "0.3.6",
                notes = "Notes",
                pageUrl = html,
                apkUrl = apkUrl,
                sizeBytes = 12345,
                sha256 = sha,
            ),
            parseRelease(release()),
        )
        val tag = "v12.34.567"
        val version = "12.34.567"
        val url = "https://github.com/dany547/sliver-launcher/releases/download/$tag/sliver-$version.apk"
        val parsed = parseRelease(
            release(tag = str(tag), assets = "[${asset(name = "sliver-$version.apk", url = str(url))}]"),
        )
        assertNotNull(parsed)
        assertEquals(version, parsed!!.versionName)
        assertEquals(url, parsed.apkUrl)
    }

    @Test fun acceptsSizeBoundsAndPrefixOnlyPageUrl() {
        assertNotNull(parseRelease(release(assets = "[${asset(size = "1")}]")))
        assertNotNull(parseRelease(release(assets = "[${asset(size = (64L * 1024 * 1024).toString())}]")))
        assertNotNull(parseRelease(release(htmlUrl = str("https://github.com/dany547/sliver-launcher/releases/"))))
    }

    @Test fun notesAreNullSafeTrimmedCleanedAndCapped() {
        assertEquals("", parseRelease(release(body = "null"))!!.notes)
        assertEquals(
            "hi\n there",
            parseRelease(release(body = str("  hi\u0000\t\r\n there  ")))!!.notes,
        )
        val long = parseRelease(release(body = str("x".repeat(5000))))!!.notes
        assertEquals(4000, long.length)
        assertEquals("x".repeat(4000), long)
    }

    @Test fun rejectsDraftPrereleaseAndMalformedJson() {
        assertNull(parseRelease(release(draft = "true")))
        assertNull(parseRelease(release(prerelease = "true")))
        assertNull(parseRelease(release(draft = str("false"))))
        assertNull(parseRelease(release(prerelease = "1")))
        for (invalid in listOf("", "{", "[]", "null", "123", "\"ok\"")) {
            assertNull("expected null for $invalid", parseRelease(invalid))
        }
    }

    @Test fun rejectsTagsThatAreNotStrictVVersion() {
        val badTags = listOf(
            "0.3.6", "v0.3", "v0.3.6.1", "vv0.3.6", "v1.2.x", "v1.2.-3",
            "v1.2.3-beta", "v1234567890.1.2", "v1.1234567890.2", "v1.2.1234567890",
            "v 1.2.3", "v1..2", "v1.2.3 ", "v1.2.3\n", "v\u0661.2.3",
        )
        for (tag in badTags) assertNull("expected null for $tag", parseRelease(release(tag = str(tag))))
        assertNull(parseRelease(release(tag = "123")))
    }

    @Test fun rejectsAnythingButExactlyOneMatchingAsset() {
        val other = asset(name = "other.apk", url = str("https://example.com/other.apk"))
        val emptyAssets = release(assets = "[]")
        val twoAssets = release(assets = "[${asset()},$other]")
        val wrongName = release(assets = "[${asset(name = "sliver-0.3.5.apk")}]")
        val wrongShape = release(assets = "{}")
        val nonObject = release(assets = "[7]")
        val notArray = release(assets = "null")
        for (json in listOf(emptyAssets, twoAssets, wrongName, wrongShape, nonObject, notArray)) {
            assertNull(json, parseRelease(json))
        }
    }

    @Test fun rejectsSizeOutsideTheAllowedRange() {
        for (size in listOf("0", "-1", (64L * 1024 * 1024 + 1).toString(), "\"12345\"", "1.5", "null")) {
            assertNull("expected null for size $size", parseRelease(release(assets = "[${asset(size = size)}]")))
        }
    }

    @Test fun rejectsDigestsThatAreNotSha256Hex() {
        for (digest in listOf(
            "null",
            str(sha),
            str("SHA256:$sha"),
            str("sha256:"),
            str("sha256:" + "a".repeat(63)),
            str("sha256:" + "a".repeat(65)),
            str("sha256:" + "g".repeat(64)),
        )) {
            assertNull("expected null for digest $digest", parseRelease(release(assets = "[${asset(digest = digest)}]")))
        }
    }

    @Test fun rejectsApkUrlsThatDoNotMatchTheReleaseAssetExactly() {
        val badUrls = listOf(
            "http://github.com/dany547/sliver-launcher/releases/download/v0.3.6/sliver-0.3.6.apk",
            "https://github.com/other/sliver-launcher/releases/download/v0.3.6/sliver-0.3.6.apk",
            "https://github.com/dany547/sliver-launcher/releases/download/v0.3.5/sliver-0.3.6.apk",
            "https://github.com/dany547/sliver-launcher/releases/download/v0.3.6/sliver-0.3.5.apk",
            "$apkUrl?raw=1",
            "$apkUrl/",
            "https://example.com/sliver-0.3.6.apk",
        )
        for (url in badUrls) {
            assertNull("expected null for $url", parseRelease(release(assets = "[${asset(url = str(url))}]")))
        }
        assertNull(parseRelease(release(assets = "[${asset(url = "null")}]")))
    }

    @Test fun rejectsPageUrlsOutsideTheRepositoryReleases() {
        val badPages = listOf(
            "https://github.com/dany547/sliver-launcher/releases",
            "https://github.com/dany547/sliver-launcher/releases-other/tag/v0.3.6",
            "http://github.com/dany547/sliver-launcher/releases/tag/v0.3.6",
            "https://github.com/other/sliver-launcher/releases/tag/v0.3.6",
            "https://example.com/releases/tag/v0.3.6",
        )
        for (url in badPages) {
            assertNull("expected null for $url", parseRelease(release(htmlUrl = str(url))))
        }
        assertNull(parseRelease(release(htmlUrl = "null")))
        assertNull(parseRelease(release(htmlUrl = "7")))
    }

    @Test fun comparesVersionsNumerically() {
        assertTrue(compareVersions("1.9.0", "1.10.0")!! < 0)
        assertTrue(compareVersions("2.0.0", "1.99.99")!! > 0)
        assertTrue(compareVersions("0.3.6", "0.3.6") == 0)
        assertTrue(compareVersions("1.0.0", "1.0.1")!! < 0)
        for (bad in listOf("", "v1.2.3", "1.2", "1.2.3.4", "1.a.3", "1234567890.1.2", " 1.2.3", "1.2.3 ")) {
            assertNull("expected null for $bad", compareVersions(bad, "1.2.3"))
            assertNull("expected null for $bad", compareVersions("1.2.3", bad))
        }
    }
}

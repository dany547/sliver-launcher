package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperParsingTest {
    private val openverseBody = """
        {
          "result_count": 1327,
          "page_count": 67,
          "page_size": 20,
          "results": [
            {
              "id": "0f6a4c2e-1111-4c2e-9a1f-000000000001",
              "title": "Mountain lake at dawn",
              "creator": "Jane Doe",
              "url": "https://upload.wikimedia.org/wikipedia/commons/thumb/1/1a/Lake.jpg/1280px-Lake.jpg",
              "width": 2400,
              "height": 3600,
              "filesize": 2411724,
              "license": "by",
              "license_version": "4.0",
              "license_url": "https://creativecommons.org/licenses/by/4.0/",
              "foreign_landing_url": "https://commons.wikimedia.org/wiki/File:Lake.jpg",
              "source": "wikimedia",
              "mature": false
            },
            {
              "id": "rawpixel-2",
              "title": "  ",
              "creator": "",
              "url": "https://images.rawpixel.com/image_800/czNmcy1.jpg",
              "width": 1600,
              "height": 2400,
              "filesize": 900000,
              "license": "cc0",
              "license_url": "https://creativecommons.org/publicdomain/zero/1.0/",
              "foreign_landing_url": "https://www.rawpixel.com/image/1",
              "source": "rawpixel"
            },
            {
              "id": "stocksnap-3",
              "title": "Coast",
              "creator": "StockSnap",
              "url": "https://cdn.stocksnap.io/img-thumbs/960w/coast.jpg",
              "license": "cc0",
              "license_url": null,
              "foreign_landing_url": "https://stocksnap.io/photo/coast",
              "source": "stocksnap"
            },
            {
              "id": "too-big",
              "title": "Huge scan",
              "creator": "Someone",
              "url": "https://live.staticflickr.com/1/2_huge.jpg",
              "filesize": 15728641,
              "license": "by-sa",
              "source": "flickr"
            },
            {
              "id": "insecure",
              "title": "Old link",
              "url": "http://upload.wikimedia.org/x.jpg",
              "license": "by"
            },
            {
              "id": "not-allowed",
              "title": "Elsewhere",
              "url": "https://example.org/photo.jpg",
              "license": "by"
            },
            {
              "id": "missing-url",
              "title": "No image",
              "url": "   "
            },
            "not an object"
          ]
        }
    """.trimIndent()

    @Test fun parsesRealisticOpenverseResponseAndDropsUnusableEntries() {
        val results = WallpaperParsing.openverse(openverseBody)
        assertEquals(3, results.size)
        val first = results[0]
        assertEquals("0f6a4c2e-1111-4c2e-9a1f-000000000001", first.key)
        assertEquals("Mountain lake at dawn", first.title)
        assertEquals("Jane Doe", first.creator)
        assertEquals(WallpaperSource.OPENVERSE, first.source)
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/thumb/1/1a/Lake.jpg/1280px-Lake.jpg", first.imageUrl)
        assertEquals("CC BY 4.0", first.license)
        assertEquals("https://creativecommons.org/licenses/by/4.0/", first.licenseUrl)
        assertEquals("https://commons.wikimedia.org/wiki/File:Lake.jpg", first.pageUrl)
        assertEquals(2400, first.width)
        assertEquals(3600, first.height)
        assertEquals(2411724L, first.filesize)

        val second = results[1]
        assertEquals("Untitled", second.title)
        assertNull(second.creator)
        assertEquals("CC0 1.0", second.license)
        assertNull(results[2].licenseUrl)
        assertEquals("https://cdn.stocksnap.io/img-thumbs/960w/coast.jpg", results[2].imageUrl)
        assertTrue(results.none { it.title == "Huge scan" || it.title == "Old link" || it.title == "Elsewhere" })
        assertFalse(results.any { it.imageUrl.contains("15728641") })
    }

    @Test fun openverseNamesPublicDomainAndVersionedAttributionLicences() {
        fun license(code: String, version: String) = WallpaperParsing.openverse(
            """{"results":[{"url":"https://upload.wikimedia.org/p.jpg","license":"$code","license_version":"$version"}]}""",
        ).single().license
        assertEquals("Public Domain Mark 1.0", license("pdm", "1.0"))
        assertEquals("CC BY-SA 3.0", license("by-sa", "3.0"))
        assertEquals("CC BY 2.0", license("by", "2.0"))
    }

    @Test fun openverseRejectsMalformedOrEmptyBodies() {
        assertEquals(emptyList<WallpaperCandidate>(), WallpaperParsing.openverse(""))
        assertEquals(emptyList<WallpaperCandidate>(), WallpaperParsing.openverse("not json"))
        assertEquals(emptyList<WallpaperCandidate>(), WallpaperParsing.openverse("{}"))
        assertEquals(emptyList<WallpaperCandidate>(), WallpaperParsing.openverse("""{"results":"none"}"""))
        assertEquals(emptyList<WallpaperCandidate>(), WallpaperParsing.openverse("""{"results":[]}"""))
    }

    @Test fun metSearchParsesIdsAndNeverReturnsMoreThanTheLimit() {
        val body = """{"total":9,"objectIDs":[436535,437980,null,"12",3,4,5,6,7,8,436535]}"""
        assertEquals(listOf(436535L, 437980L, 3L, 4L, 5L, 6L, 7L, 8L), WallpaperParsing.metSearch(body))
        val page = (1..80).joinToString(",", "{\"objectIDs\":[", "]}")
        assertEquals((1L..64L).toList(), WallpaperParsing.metSearch(page))
        assertEquals(listOf(436535L, 437980L), WallpaperParsing.metSearch(body, limit = 2))
        assertEquals(emptyList<Long>(), WallpaperParsing.metSearch(body, limit = 0))
        assertEquals(emptyList<Long>(), WallpaperParsing.metSearch("{}"))
        assertEquals(emptyList<Long>(), WallpaperParsing.metSearch("broken"))
        assertEquals(emptyList<Long>(), WallpaperParsing.metSearch("""{"objectIDs":"436535"}"""))
    }

    @Test fun metObjectKeepsOnlyPublicDomainImages() {
        val body = """
            {
              "objectID": 436535,
              "isPublicDomain": true,
              "primaryImage": "https://images.metmuseum.org/CRDImages/ep/original/DT1567.jpg",
              "primaryImageSmall": "https://images.metmuseum.org/CRDImages/ep/web-large/DT1567.jpg",
              "title": "Wheat Field with Cypresses",
              "artistDisplayName": "Vincent van Gogh",
              "objectURL": "https://www.metmuseum.org/art/collection/search/436535",
              "accessionNumber": "1993.132"
            }
        """.trimIndent()
        val candidate = WallpaperParsing.metObject(body)
        assertNotNull(candidate)
        candidate!!
        assertEquals("436535", candidate.key)
        assertEquals("Wheat Field with Cypresses", candidate.title)
        assertEquals("Vincent van Gogh", candidate.creator)
        assertEquals(WallpaperSource.MET, candidate.source)
        assertEquals("https://images.metmuseum.org/CRDImages/ep/original/DT1567.jpg", candidate.imageUrl)
        assertEquals("Public Domain", candidate.license)
        assertEquals("https://www.metmuseum.org/art/collection/search/436535", candidate.pageUrl)
        assertNull(candidate.filesize)
    }

    @Test fun metObjectRejectsNonPublicDomainMissingOrForeignImages() {
        assertNull(WallpaperParsing.metObject("""{"objectID":1,"isPublicDomain":false,"primaryImage":"https://images.metmuseum.org/a.jpg","title":"x"}"""))
        assertNull(WallpaperParsing.metObject("""{"objectID":1,"isPublicDomain":"true","primaryImage":"https://images.metmuseum.org/a.jpg"}"""))
        assertNull(WallpaperParsing.metObject("""{"objectID":1,"isPublicDomain":true,"primaryImage":""}"""))
        assertNull(WallpaperParsing.metObject("""{"objectID":1,"isPublicDomain":true,"primaryImage":"http://images.metmuseum.org/a.jpg"}"""))
        assertNull(WallpaperParsing.metObject("""{"objectID":1,"isPublicDomain":true,"primaryImage":"https://example.org/a.jpg"}"""))
        assertNull(WallpaperParsing.metObject("not json"))
        val minimal = WallpaperParsing.metObject("""{"isPublicDomain":true,"primaryImage":"https://images.metmuseum.org/a.jpg"}""")!!
        assertEquals("Untitled", minimal.title)
        assertNull(minimal.creator)
        assertNull(minimal.pageUrl)
        assertEquals("https://images.metmuseum.org/a.jpg", minimal.key)
    }

    private fun commonsPageJson(
        title: String,
        thumbWidth: Int,
        thumbHeight: Int,
        mime: String = "image/jpeg",
        license: String = "CC BY 4.0",
        artist: String = "Ana Pop",
        thumb: String = "https://thumb.wikimedia.org/wikipedia/commons/thumb/x.jpg/3840px-x.jpg",
    ): String = """
        {
          "title": "$title",
          "imageinfo": [{
            "thumburl": "$thumb",
            "thumbwidth": $thumbWidth,
            "thumbheight": $thumbHeight,
            "width": 6000,
            "height": 4000,
            "size": 9000000,
            "mime": "$mime",
            "descriptionurl": "https://commons.wikimedia.org/wiki/$title",
            "extmetadata": {
              "Artist": {"value": "$artist"},
              "LicenseShortName": {"value": "$license"},
              "LicenseUrl": {"value": "https://creativecommons.org/licenses/by/4.0/"}
            }
          }]
        }
    """.trimIndent()

    @Test fun commonsParsesThumbnailSizeOrdersPortraitFirstAndStripsTitleAndHtmlAuthor() {
        val pages = listOf(
            commonsPageJson(
                "File:Alpine_lake.jpg", 3840, 2400,
                license = "CC BY-SA 4.0",
                artist = "<a href='https://example.org/jane'>Jane Doe</a> &amp; Co",
                thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/Alpine_lake.jpg/3840px-Alpine_lake.jpg",
            ),
            commonsPageJson(
                "File:Misty_forest.jpeg", 1600, 2400,
                thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/m/Misty_forest.jpeg/1600px-Misty_forest.jpeg",
            ),
            commonsPageJson(
                "File:Wide_panorama.jpg", 3840, 2100,
                thumb = "https://upload.wikimedia.org/wikipedia/commons/thumb/w/Wide_panorama.jpg/3840px-Wide_panorama.jpg",
            ),
            commonsPageJson("File:Small_portrait.jpg", 900, 1500),
            commonsPageJson(
                "File:Nonfree_photo.jpg", 1600, 2400, license = "CC BY-NC 4.0",
                thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/n/Nonfree_photo.jpg/1600px-Nonfree_photo.jpg",
            ),
            commonsPageJson("File:Gfdl_photo.jpg", 1600, 2400, license = "GFDL"),
            commonsPageJson(
                "File:Scan.png", 1600, 2400, mime = "image/png", license = "CC0",
                thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/s/Scan.png/1600px-Scan.png",
            ),
            commonsPageJson(
                "File:Nearly_wide.jpg", 3560, 2000, license = "Public domain",
                thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/n/Nearly_wide.jpg/3560px-Nearly_wide.jpg",
            ),
        )
        val body = """{"continue":{"gsroffset":50},"query":{"pages":[${pages.joinToString(",")}]}}"""
        val page = WallpaperParsing.commons(body)!!
        assertEquals(50, page.nextOffset)
        // Portrait (Misty forest) first, then landscape in API order; wide, low, non-free and PNG dropped.
        assertEquals(listOf("Misty forest", "Alpine lake", "Nearly wide"), page.candidates.map { it.title })
        val portrait = page.candidates[0]
        assertEquals(WallpaperSource.COMMONS, portrait.source)
        assertEquals(1600, portrait.width)
        assertEquals(2400, portrait.height)
        assertEquals("File:Misty_forest.jpeg", portrait.key)
        assertEquals("Ana Pop", portrait.creator)
        assertNull(portrait.filesize)
        val landscape = page.candidates[1]
        assertEquals(3840, landscape.width)
        assertEquals(2400, landscape.height)
        assertEquals("Jane Doe & Co", landscape.creator)
        assertEquals("CC BY-SA 4.0", landscape.license)
        assertEquals("https://creativecommons.org/licenses/by/4.0/", landscape.licenseUrl)
        assertEquals("https://commons.wikimedia.org/wiki/File:Alpine_lake.jpg", landscape.pageUrl)
        assertTrue(landscape.imageUrl.startsWith("https://thumb.wikimedia.org/"))
        assertEquals("Public domain", page.candidates[2].license)
        // A lower target height admits the 1500px-tall portrait.
        val relaxed = WallpaperParsing.commons(body, targetHeight = 1000)!!
        assertTrue(relaxed.candidates.any { it.title == "Small portrait" })
        assertTrue(relaxed.candidates.none { it.title == "Wide panorama" })
    }

    @Test fun commonsReturnsNullForErrorOrInvalidBodiesAndEmptyPageForGenuineZeroHits() {
        assertNull(WallpaperParsing.commons("""{"error":{"code":"cirrussearch-too-busy-error","info":"Search is currently too busy."}}"""))
        assertNull(WallpaperParsing.commons("""{"error":{"code":"bad","info":"x"},"query":{"pages":[]}}"""))
        assertNull(WallpaperParsing.commons(""))
        assertNull(WallpaperParsing.commons("not json"))
        assertNull(WallpaperParsing.commons("{}"))
        val empty = WallpaperParsing.commons("""{"batchcomplete":true}""")!!
        assertEquals(emptyList<WallpaperCandidate>(), empty.candidates)
        assertNull(empty.nextOffset)
        assertNull(empty.nextCategoryToken)
        assertNull(WallpaperParsing.commons("""{"batchcomplete":false}"""))
        assertNull(WallpaperParsing.commons("""{"batchcomplete":true,"error":{"code":"busy"}}"""))
        val emptyPaged = WallpaperParsing.commons("""{"continue":{"gsroffset":50},"query":{}}""")!!
        assertEquals(emptyList<WallpaperCandidate>(), emptyPaged.candidates)
        assertEquals(50, emptyPaged.nextOffset)
    }

    @Test fun commonsParsesOpaqueContinuationAndRejectsAnInvalidPagesShape() {
        val body = """{"continue":{"gcmcontinue":"file|A+B &ä ","continue":"-||"},"query":{"pages":[]}}"""
        assertEquals("file|A+B &ä ", WallpaperParsing.commons(body)?.nextCategoryToken)
        assertNull(WallpaperParsing.commons(body)?.nextOffset)
        assertNull(WallpaperParsing.commons("""{"query":{"pages":{}}}"""))
    }

    @Test fun commonsRenditionUsesTheSmallestBucketThatCoversTheCrop() {
        val image = WallpaperParsing.commons("""{"query":{"pages":[${commonsPageJson("File:Landscape.jpg", 3840, 2400)}]}}""")!!
            .candidates.single()
        val smaller = CommonsSizing.smallestRendition(image, 600, 1100)
        assertEquals(1920, smaller.width)
        assertEquals(1200, smaller.height)
        assertTrue(smaller.imageUrl.endsWith("/1920px-x.jpg"))
        assertEquals(image, CommonsSizing.smallestRendition(image, 1080, 2200))
        val bucketed = image.copy(width = 3600, height = 2250, imageUrl = image.imageUrl + "?utm_source=commons.wikimedia.org")
        assertTrue(CommonsSizing.smallestRendition(bucketed, 600, 1100).imageUrl.endsWith("/1920px-x.jpg?utm_source=commons.wikimedia.org"))
        assertNull(WallpaperParsing.commons("""{"errors":[{"code":"busy"}],"query":{"pages":[]}}"""))
    }

    @Test fun commonsAllowsBoundedUpscalingOnTallScreensAndLargerPortraitBuckets() {
        assertTrue(CommonsSizing.isUsableThumbnail(3840, 2160, 2424, 1080))
        assertTrue(CommonsSizing.isUsableThumbnail(3840, 2560, 3120, 1440))
        assertFalse(CommonsSizing.isUsableThumbnail(3840, 2160, 3120, 1440))
        assertTrue(CommonsSizing.isUsableThumbnail(2800, 4200, 2424, 1080))
        assertFalse(CommonsSizing.isUsableThumbnail(2800, 5000, 2424, 1080))
    }

    @Test fun commonsRandomOrderPrefersPortraitButMixesLandscapeAndIsReproducible() {
        val candidates = (0..5).map { index ->
            WallpaperCandidate("$index", "https://thumb.wikimedia.org/$index.jpg", "$index", source = WallpaperSource.COMMONS,
                width = if (index < 3) 1200 else 2400, height = 1800)
        }
        val orders = (0..99).map { CommonsSizing.pickOrder(candidates, kotlin.random.Random(it)) }
        assertEquals(orders[0], CommonsSizing.pickOrder(candidates, kotlin.random.Random(0)))
        assertTrue(orders.all { it.toSet() == candidates.toSet() })
        val portraits = orders.count { it.first().key.toInt() < 3 }
        assertTrue("portrait-first draws: $portraits", portraits in 60..90)
    }

    @Test fun poolCodecRoundTripsCandidatesAndRejectsBadJson() {
        val candidates = WallpaperParsing.openverse(openverseBody)
        val pool = WallpaperPool(WallpaperStyle.NATURE, "", candidates)
        val decoded = WallpaperPoolCodec.decode(WallpaperPoolCodec.encode(pool))
        assertEquals(pool, decoded)
        assertNull(WallpaperPoolCodec.decode("not json"))
        assertNull(WallpaperPoolCodec.decode("{}"))
        val unknown = WallpaperPoolCodec.decode(
            """{"style":"CUSTOM","query":"fog","candidates":[],"future":true}""",
        )!!
        assertEquals(WallpaperStyle.CUSTOM, unknown.style)
        assertEquals("fog", unknown.query)
    }

    @Test fun hostRulesRequireHttpsAndKnownHosts() {
        for (host in listOf(
            "upload.wikimedia.org", "thumb.wikimedia.org", "cdn.stocksnap.io", "images.rawpixel.com",
            "live.staticflickr.com", "images.metmuseum.org",
        )) {
            assertTrue(host, WallpaperHosts.isAllowedDownload("https://$host/path/image.jpg?x=1"))
            assertFalse(host, WallpaperHosts.isAllowedDownload("http://$host/path/image.jpg"))
            assertFalse(host, WallpaperHosts.isAllowedDownload("https://user:pass@$host/path.jpg"))
        }
        assertFalse(WallpaperHosts.isAllowedDownload("https://example.org/image.jpg"))
        assertFalse(WallpaperHosts.isAllowedDownload("https://upload.wikimedia.org.evil.org/x.jpg"))
        assertFalse(WallpaperHosts.isAllowedDownload("not a url"))
        assertTrue(WallpaperHosts.isAllowedApi("https://api.openverse.org/v1/images/"))
        assertTrue(WallpaperHosts.isAllowedApi("https://collectionapi.metmuseum.org/public/collection/v1/objects/1"))
        assertTrue(WallpaperHosts.isAllowedApi("https://commons.wikimedia.org/w/api.php?action=query"))
        assertFalse(WallpaperHosts.isAllowedApi("https://thumb.wikimedia.org/x.jpg"))
        assertFalse(WallpaperHosts.isAllowedDownload("https://commons.wikimedia.org/wiki/File:X.jpg"))
        assertFalse(WallpaperHosts.isAllowedApi("https://upload.wikimedia.org/x.jpg"))
    }
}

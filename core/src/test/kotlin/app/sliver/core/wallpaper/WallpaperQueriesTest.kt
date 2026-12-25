package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperQueriesTest {
    @Test fun everyStyleHasAFewDistinctPhrasesAndCustomUsesTheQuery() {
        for (style in WallpaperStyle.entries) {
            val queries = WallpaperQueries.forStyle(style, "  misty pines  ")
            if (style == WallpaperStyle.CUSTOM) {
                assertEquals(listOf("misty pines"), queries)
            } else {
                assertTrue("$style", queries.size >= 2)
                assertEquals("$style", queries.size, queries.distinct().size)
                assertTrue("$style", queries.all { it.isNotBlank() })
            }
        }
        assertEquals(emptyList<String>(), WallpaperQueries.forStyle(WallpaperStyle.CUSTOM, "   "))
    }

    @Test fun openverseUrlMatchesThePagedSearchContract() {
        val url = WallpaperQueries.openverseUrl("misty pine forest")
        assertTrue(url.startsWith("https://api.openverse.org/v1/images/?"))
        assertTrue(url.contains("q=misty%20pine%20forest"))
        assertTrue(url.contains("aspect_ratio=tall"))
        assertTrue(url.contains("size=large"))
        assertTrue(url.contains("license=cc0,pdm,by,by-sa"))
        assertTrue(url.contains("mature=false"))
        assertTrue(url.contains("page_size=20"))
        assertTrue(url.endsWith("&page=1"))
        assertTrue(WallpaperQueries.openverseUrl("x", page = 2).endsWith("&page=2"))
        assertTrue(WallpaperHosts.isAllowedApi(WallpaperQueries.openverseUrl("x")))
    }

    @Test fun metUrlsUseTheV11SearchAndObjectPaths() {
        val search = WallpaperQueries.metSearchUrl("classic painting")
        assertTrue(search.startsWith("https://collectionapi.metmuseum.org/public/collection/v1.1/search?"))
        assertTrue(search.contains("hasImages=true"))
        assertTrue(search.contains("isPublicDomain=true"))
        assertTrue(search.contains("q=classic%20painting"))
        assertTrue(WallpaperHosts.isAllowedApi(search))
        assertFalse(search.contains("departmentId"))
        val next = WallpaperQueries.metSearchUrl("painting", offset = 9984, classicArt = true)
        assertTrue(next.contains("departmentId=11"))
        assertTrue(next.endsWith("&offset=9984&limit=16"))
        assertEquals(
            "https://collectionapi.metmuseum.org/public/collection/v1/objects/436535",
            WallpaperQueries.metObjectUrl(436535),
        )
        assertTrue(WallpaperHosts.isAllowedApi(WallpaperQueries.metObjectUrl(1)))
    }

    @Test fun commonsCategoriesAreDistinctAndOnlyFixedStylesHaveThem() {
        val counts = listOf(4, 4, 2, 4, 3, 3, 3, 3, 3, 2, 0)
        for ((style, count) in WallpaperStyle.entries.zip(counts)) {
            val categories = WallpaperQueries.commonsCategories(style)
            assertEquals(style.toString(), count, categories.size)
            assertEquals(style.toString(), count, categories.distinct().size)
            assertTrue(style.toString(), categories.all { it.isNotBlank() && !it.startsWith("Category:") })
        }
        assertEquals(listOf("Quality images of fog", "Featured pictures of fog", "Quality images of dunes", "Minimalist photography"),
            WallpaperQueries.commonsCategories(WallpaperStyle.MINIMAL))
    }

    @Test fun commonsCustomSearchRetainsSearchEndpointAndOffset() {
        val url = WallpaperQueries.commonsSearchUrl("  forest incategory:Quality_images filemime:jpeg  ", 0, 2400)
        assertTrue(url.startsWith("https://commons.wikimedia.org/w/api.php?"))
        assertTrue(url.contains("action=query"))
        assertTrue(url.contains("format=json"))
        assertTrue(url.contains("formatversion=2"))
        assertTrue(url.contains("generator=search"))
        assertTrue(url.contains("gsrnamespace=6"))
        assertTrue(url.contains("gsrlimit=50"))
        assertTrue(url.contains("gsrsearch=forest%20incategory%3AQuality_images%20filemime%3Ajpeg"))
        assertTrue(url.contains("prop=imageinfo"))
        assertTrue(url.contains("iiprop=url|size|mime|extmetadata"))
        assertTrue(url.contains("iiextmetadatafilter=Artist|LicenseShortName|LicenseUrl"))
        assertTrue(url.contains("iiurlheight=2400"))
        assertTrue(url.contains("iiurlwidth=3840"))
        assertFalse(url.contains("gsroffset"))
        assertTrue(WallpaperHosts.isAllowedApi(url))
        val paged = WallpaperQueries.commonsSearchUrl("misty pines", 50, 2000)
        assertTrue(paged.contains("gsrsearch=misty%20pines"))
        assertTrue(paged.contains("&gsroffset=50"))
        assertTrue(paged.contains("iiurlheight=2000"))
    }

    @Test fun commonsCategoryUrlUsesFileListingsAndEncodesOpaqueContinuation() {
        val url = WallpaperQueries.commonsCategoryUrl("Quality images of fog", "file|A+B &ä", 1200)
        assertTrue(WallpaperHosts.isAllowedApi(url))
        assertTrue(url.contains("formatversion=2&generator=categorymembers"))
        assertTrue(url.contains("gcmtitle=Category%3AQuality%20images%20of%20fog"))
        assertTrue(url.contains("&gcmtype=file&gcmlimit=50&gcmcontinue=file%7CA%2BB%20%26%C3%A4"))
        assertTrue(url.contains("prop=imageinfo&iiprop=url|size|mime|extmetadata"))
        assertTrue(url.contains("iiurlheight=1200&iiurlwidth=2160"))
        assertFalse(url.contains("gsrsearch"))
        assertFalse(WallpaperQueries.commonsCategoryUrl("Quality images of fog", null, 1200).contains("gcmcontinue"))
    }

    @Test fun sourcesRotateByDayAndNetworkNeedIsComputedFromSources() {
        val sources = setOf(WallpaperSource.GENERATED, WallpaperSource.OPENVERSE, WallpaperSource.FOLDER)
        assertEquals(
            listOf(WallpaperSource.OPENVERSE, WallpaperSource.FOLDER, WallpaperSource.GENERATED),
            WallpaperRotation.order(sources, 0),
        )
        assertEquals(
            listOf(WallpaperSource.FOLDER, WallpaperSource.GENERATED, WallpaperSource.OPENVERSE),
            WallpaperRotation.order(sources, 1),
        )
        assertEquals(
            listOf(WallpaperSource.GENERATED, WallpaperSource.OPENVERSE, WallpaperSource.FOLDER),
            WallpaperRotation.order(sources, 2),
        )
        assertEquals(WallpaperRotation.order(sources, 0), WallpaperRotation.order(sources, 3))
        assertEquals(listOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), WallpaperRotation.order(emptySet(), 0))
        assertEquals(listOf(WallpaperSource.OPENVERSE, WallpaperSource.COMMONS), WallpaperRotation.order(emptySet(), 5))
        assertTrue(WallpaperRotation.requiresNetwork(WallpaperConfig(sources = setOf(WallpaperSource.COMMONS))))
        assertTrue(WallpaperRotation.requiresNetwork(WallpaperConfig(sources = setOf(WallpaperSource.MET))))
        assertTrue(WallpaperRotation.requiresNetwork(WallpaperConfig(sources = setOf(WallpaperSource.GENERATED, WallpaperSource.OPENVERSE))))
        assertFalse(WallpaperRotation.requiresNetwork(WallpaperConfig(sources = setOf(WallpaperSource.GENERATED, WallpaperSource.FOLDER))))
        assertTrue(WallpaperRotation.requiresNetwork(WallpaperConfig(sources = emptySet())))
    }
}

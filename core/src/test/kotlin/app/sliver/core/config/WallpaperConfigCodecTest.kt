package app.sliver.core.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperConfigCodecTest {
    @Test fun defaultsEncodeAndDecode() {
        val defaults = LauncherConfig().wallpaper
        assertEquals(
            WallpaperConfig(
                enabled = false,
                sources = setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
                style = WallpaperStyle.MINIMAL,
                query = "",
                tone = WallpaperTone.AUTO,
                target = WallpaperTarget.HOME,
                wifiOnly = true,
                folder = null,
            ),
            defaults,
        )
        assertEquals(defaults, ConfigCodec.decode(ConfigCodec.encode(LauncherConfig()))!!.wallpaper)
        assertEquals(defaults, ConfigCodec.decode("{}")!!.wallpaper)
        assertEquals(100, ConfigLimits.WALLPAPER_QUERY_MAX_LENGTH)
    }

    @Test fun roundTripPreservesEveryWallpaperField() {
        val wallpaper = WallpaperConfig(
            enabled = true,
            sources = setOf(WallpaperSource.MET, WallpaperSource.GENERATED, WallpaperSource.FOLDER),
            style = WallpaperStyle.CUSTOM,
            query = "  misty pine forest  ",
            tone = WallpaperTone.COOL,
            target = WallpaperTarget.BOTH,
            wifiOnly = false,
            folder = "content://com.android.externalstorage.documents/tree/primary%3APictures",
        )
        val config = LauncherConfig(wallpaper = wallpaper)
        val decoded = ConfigCodec.decode(ConfigCodec.encode(config))!!
        assertEquals(wallpaper.copy(query = "misty pine forest"), decoded.wallpaper)
        assertEquals(setOf(WallpaperSource.MET, WallpaperSource.GENERATED, WallpaperSource.FOLDER), decoded.wallpaper.sources)
    }

    @Test fun badValuesFallBackToDefaultsWithoutLosingTheRest() {
        val json = """
            {
              "wallpaper": {
                "enabled": "yes",
                "sources": ["NOPE", 7, "MET", "MET", "OPENVERSE"],
                "style": "NEON",
                "query": 42,
                "tone": "PINK",
                "target": "MOON",
                "wifiOnly": null,
                "folder": 9
              },
              "style": {"dynamicColor": true}
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        assertTrue(config.style.dynamicColor)
        val defaults = WallpaperConfig()
        assertFalse(config.wallpaper.enabled)
        assertEquals(setOf(WallpaperSource.MET, WallpaperSource.OPENVERSE), config.wallpaper.sources)
        assertEquals(defaults.style, config.wallpaper.style)
        assertEquals("", config.wallpaper.query)
        assertEquals(defaults.tone, config.wallpaper.tone)
        assertEquals(defaults.target, config.wallpaper.target)
        assertEquals(defaults.wifiOnly, config.wallpaper.wifiOnly)
        assertNull(config.wallpaper.folder)
    }

    @Test fun wrongShapesUseDefaults() {
        for (shape in listOf("[]", "\"text\"", "5", "true", "null")) {
            val config = ConfigCodec.decode("""{"style":{"dynamicColor":true},"wallpaper":$shape}""")!!
            assertTrue(shape, config.style.dynamicColor)
            assertEquals(shape, WallpaperConfig(), config.wallpaper)
        }
        val config = ConfigCodec.decode("""{"wallpaper":{"sources":"OPENVERSE"}}""")!!
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), config.wallpaper.sources)
        val emptySources = ConfigCodec.decode("""{"wallpaper":{"sources":[]}}""")!!
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), emptySources.wallpaper.sources)
        val allBad = ConfigCodec.decode("""{"wallpaper":{"sources":["X","Y"]}}""")!!
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), allBad.wallpaper.sources)
    }

    @Test fun queryIsTrimmedAndCappedAtOneHundredCharacters() {
        val long = "  " + "a".repeat(150) + "  "
        val trimmed = ConfigCodec.decode("""{"wallpaper":{"query":"  sea breeze  "}}""")!!
        assertEquals("sea breeze", trimmed.wallpaper.query)
        val capped = ConfigCodec.decode("""{"wallpaper":{"query":"$long"}}""")!!
        assertEquals(100, capped.wallpaper.query.length)
        assertEquals("a".repeat(100), capped.wallpaper.query)
        assertEquals("b".repeat(100), LauncherConfig(wallpaper = WallpaperConfig(query = "  ${"b".repeat(140)}  ")).normalized().wallpaper.query)
    }

    @Test fun normalizationFixesEmptySourcesBlankFolderAndLongQuery() {
        val config = LauncherConfig(
            wallpaper = WallpaperConfig(
                sources = emptySet(),
                query = "  ${"x".repeat(120)} ",
                folder = "   ",
            ),
        ).normalized()
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), config.wallpaper.sources)
        assertEquals("x".repeat(100), config.wallpaper.query)
        assertNull(config.wallpaper.folder)
    }

    @Test fun nullAndWrongTypesUseDefaults() {
        val config = ConfigCodec.decode(
            """{"wallpaper":{"enabled":null,"sources":null,"style":null,"query":null,"tone":7,"target":null,"wifiOnly":"no","folder":false}}""",
        )!!
        assertEquals(WallpaperConfig(), config.wallpaper)
        val numberEnum = ConfigCodec.decode("""{"wallpaper":{"style":5,"tone":true,"target":[]}}""")!!
        assertEquals(WallpaperConfig(), numberEnum.wallpaper)
    }

    @Test fun migrationV1ToV2OnlyRewritesExactOpenverseOnlySelection() {
        val migrated = ConfigCodec.decode("""{"schemaVersion":1,"wallpaper":{"sources":["OPENVERSE"]}}""")!!
        assertEquals(2, migrated.schemaVersion)
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), migrated.wallpaper.sources)
        val implicitV1 = ConfigCodec.decode("""{"wallpaper":{"sources":["OPENVERSE"]}}""")!!
        assertEquals(2, implicitV1.schemaVersion)
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), implicitV1.wallpaper.sources)
        // Every other explicit selection is unchanged.
        val others = listOf(
            "MET" to setOf(WallpaperSource.MET),
            "OPENVERSE,MET" to setOf(WallpaperSource.OPENVERSE, WallpaperSource.MET),
            "GENERATED,FOLDER" to setOf(WallpaperSource.GENERATED, WallpaperSource.FOLDER),
        )
        for ((saved, expected) in others) {
            val json = saved.split(',').joinToString(",") { "\"$it\"" }
            val decoded = ConfigCodec.decode("""{"schemaVersion":1,"wallpaper":{"sources":[$json]}}""")!!
            assertEquals(saved, 2, decoded.schemaVersion)
            assertEquals(saved, expected, decoded.wallpaper.sources)
        }
        // Missing sources (or wallpaper) in v1 takes the new default; empty also normalizes to it.
        assertEquals(
            setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
            ConfigCodec.decode("""{"schemaVersion":1,"wallpaper":{"enabled":true}}""")!!.wallpaper.sources,
        )
        assertEquals(
            setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
            ConfigCodec.decode("""{"schemaVersion":1}""")!!.wallpaper.sources,
        )
        assertEquals(
            setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
            ConfigCodec.decode("""{"schemaVersion":1,"wallpaper":{"sources":[]}}""")!!.wallpaper.sources,
        )
        // Already v2: an explicit [OPENVERSE] selection stays as the user chose it.
        val v2 = ConfigCodec.decode("""{"schemaVersion":2,"wallpaper":{"sources":["OPENVERSE"]}}""")!!
        assertEquals(setOf(WallpaperSource.OPENVERSE), v2.wallpaper.sources)
    }

    @Test fun nullFolderStaysNull() {
        val config = ConfigCodec.decode("""{"wallpaper":{"folder":null}}""")!!
        assertNull(config.wallpaper.folder)
        val folder = ConfigCodec.decode("""{"wallpaper":{"folder":"content://tree/1"}}""")!!
        assertEquals("content://tree/1", folder.wallpaper.folder)
    }
}

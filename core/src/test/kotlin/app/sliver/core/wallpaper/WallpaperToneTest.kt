package app.sliver.core.wallpaper

import app.sliver.core.config.ThemeMode
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperToneTest {
    private fun pixels(vararg colors: Int): IntArray = colors.copyOf()

    @Test fun sampleMeasuresLuminanceSaturationAndWarmth() {
        val black = ToneSample.fromPixels(pixels(0xFF000000.toInt()))!!
        assertEquals(0f, black.luminance, 0.001f)
        assertEquals(0f, black.saturation, 0.01f)

        val white = ToneSample.fromPixels(pixels(0xFFFFFFFF.toInt(), 0xFFF0F0F0.toInt()))!!
        assertTrue(white.luminance > 0.9f)
        assertEquals(0f, white.saturation, 0.01f)

        val red = ToneSample.fromPixels(pixels(0xFFFF0000.toInt()))!!
        assertEquals(0.2126f, red.luminance, 0.01f)
        assertEquals(1f, red.saturation, 0.01f)
        assertTrue(red.warmth > 0.9f)

        val blue = ToneSample.fromPixels(pixels(0xFF0000FF.toInt()))!!
        assertEquals(1f, blue.saturation, 0.01f)
        assertTrue(blue.warmth < -0.9f)

        val gray = ToneSample.fromPixels(pixels(0xFF808080.toInt()))!!
        assertEquals(0f, gray.saturation, 0.01f)

        assertNull(ToneSample.fromPixels(intArrayOf()))
        assertNull(ToneSample.fromPixels(pixels(0x00000000)))
        val mixed = ToneSample.fromPixels(pixels(0xFF000000.toInt(), 0xFFFFFFFF.toInt()))!!
        assertEquals(0.5f, mixed.luminance, 0.02f)
    }

    @Test fun autoFollowsThemeAndSystem() {
        assertEquals(WallpaperTone.DARK, WallpaperToneJudge.resolve(WallpaperTone.AUTO, ThemeMode.DARK, false))
        assertEquals(WallpaperTone.LIGHT, WallpaperToneJudge.resolve(WallpaperTone.AUTO, ThemeMode.LIGHT, true))
        assertEquals(WallpaperTone.DARK, WallpaperToneJudge.resolve(WallpaperTone.AUTO, ThemeMode.SYSTEM, true))
        assertEquals(WallpaperTone.LIGHT, WallpaperToneJudge.resolve(WallpaperTone.AUTO, ThemeMode.SYSTEM, false))
        assertEquals(WallpaperTone.WARM, WallpaperToneJudge.resolve(WallpaperTone.WARM, ThemeMode.LIGHT, false))
    }

    @Test fun scoresRankClosestToneFirst() {
        val dark = ToneSample(0.15f, 0.4f, 0.1f)
        val light = ToneSample(0.85f, 0.2f, -0.1f)
        val warm = ToneSample(0.5f, 0.5f, 0.4f)
        val cool = ToneSample(0.5f, 0.5f, -0.4f)
        val mono = ToneSample(0.5f, 0.02f, 0.0f)
        val colorful = ToneSample(0.5f, 0.7f, 0.0f)

        assertTrue(WallpaperToneJudge.score(dark, WallpaperTone.DARK) < WallpaperToneJudge.score(light, WallpaperTone.DARK))
        assertTrue(WallpaperToneJudge.score(dark, WallpaperTone.DARK) < WallpaperToneJudge.score(dark, WallpaperTone.LIGHT))
        assertTrue(WallpaperToneJudge.score(light, WallpaperTone.LIGHT) < WallpaperToneJudge.score(dark, WallpaperTone.LIGHT))
        assertTrue(WallpaperToneJudge.score(warm, WallpaperTone.WARM) < WallpaperToneJudge.score(cool, WallpaperTone.WARM))
        assertTrue(WallpaperToneJudge.score(cool, WallpaperTone.COOL) < WallpaperToneJudge.score(warm, WallpaperTone.COOL))
        assertTrue(WallpaperToneJudge.score(mono, WallpaperTone.MONO) < WallpaperToneJudge.score(colorful, WallpaperTone.MONO))
        assertEquals(0f, WallpaperToneJudge.score(dark, WallpaperTone.ANY), 0f)
        assertTrue(WallpaperToneJudge.score(mono, WallpaperTone.ANY) == 0f)
    }

    @Test fun palettesMatchTheirTone() {
        fun sample(tone: WallpaperTone): ToneSample {
            val palette = WallpaperArt.palette(tone)
            return ToneSample.fromPixels(pixels(palette.top, palette.bottom, palette.accent, palette.ink))!!
        }
        assertTrue(sample(WallpaperTone.DARK).luminance < 0.35f)
        assertTrue(sample(WallpaperTone.LIGHT).luminance > 0.7f)
        assertTrue(sample(WallpaperTone.MONO).saturation < 0.02f)
        assertTrue(sample(WallpaperTone.WARM).warmth > 0.05f)
        assertTrue(sample(WallpaperTone.COOL).warmth < -0.05f)
        assertNotEquals(WallpaperArt.palette(WallpaperTone.DARK), WallpaperArt.palette(WallpaperTone.LIGHT))
        assertNotEquals(
            WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.DARK),
            WallpaperArt.seed(11, WallpaperStyle.MINIMAL, WallpaperTone.DARK),
        )
        assertNotEquals(
            WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.DARK),
            WallpaperArt.seed(10, WallpaperStyle.NATURE, WallpaperTone.DARK),
        )
        assertEquals(
            WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.DARK),
            WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.DARK),
        )
    }

    @Test fun generatedToneSeedDependsOnDayAndStyle() {
        val day = 20_000L
        assertTrue(WallpaperArt.seed(day, WallpaperStyle.OCEAN, WallpaperTone.COOL) != WallpaperArt.seed(day + 1, WallpaperStyle.OCEAN, WallpaperTone.COOL))
        assertTrue(WallpaperArt.seed(day, WallpaperStyle.OCEAN, WallpaperTone.COOL) != WallpaperArt.seed(day, WallpaperStyle.OCEAN, WallpaperTone.WARM))
    }
}

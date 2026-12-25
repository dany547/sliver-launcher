package app.sliver.core.wallpaper

import app.sliver.core.config.ThemeMode
import app.sliver.core.config.WallpaperTone
import kotlin.math.abs

/** Colour averages from a small pixel sample: luminance and saturation in 0..1, warmth in -1..1. */
data class ToneSample(val luminance: Float, val saturation: Float, val warmth: Float) {
    companion object {
        fun fromPixels(pixels: IntArray): ToneSample? {
            var count = 0
            var luminance = 0f
            var saturation = 0f
            var warmth = 0f
            for (pixel in pixels) {
                val alpha = pixel ushr 24 and 0xFF
                if (alpha == 0) continue
                val r = pixel shr 16 and 0xFF
                val g = pixel shr 8 and 0xFF
                val b = pixel and 0xFF
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                luminance += (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                saturation += (max - min).toFloat() / 255f
                warmth += (r - b).toFloat() / 255f
                count++
            }
            if (count == 0) return null
            return ToneSample(luminance / count, saturation / count, warmth / count)
        }
    }
}

object WallpaperToneJudge {
    fun resolve(tone: WallpaperTone, theme: ThemeMode, systemDark: Boolean): WallpaperTone =
        if (tone != WallpaperTone.AUTO) {
            tone
        } else {
            val dark = theme == ThemeMode.DARK || (theme == ThemeMode.SYSTEM && systemDark)
            if (dark) WallpaperTone.DARK else WallpaperTone.LIGHT
        }

    /** Lower is closer. [tone] must already be resolved (not AUTO). */
    fun score(sample: ToneSample, tone: WallpaperTone): Float = when (tone) {
        WallpaperTone.ANY, WallpaperTone.AUTO -> 0f
        WallpaperTone.DARK -> sample.luminance
        WallpaperTone.LIGHT -> 1f - sample.luminance
        WallpaperTone.MONO -> sample.saturation
        WallpaperTone.WARM -> abs(sample.warmth - WARM_TARGET) / (1f + WARM_TARGET)
        WallpaperTone.COOL -> abs(sample.warmth + COOL_TARGET) / (1f + COOL_TARGET)
    }

    private const val WARM_TARGET = 0.35f
    private const val COOL_TARGET = 0.35f
}

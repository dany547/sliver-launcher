package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTone

data class ArtPalette(val top: Int, val bottom: Int, val accent: Int, val ink: Int)

/** Local generator helpers: deterministic by day and tuned to the requested tone. */
object WallpaperArt {
    fun palette(tone: WallpaperTone): ArtPalette = when (tone) {
        WallpaperTone.DARK, WallpaperTone.AUTO -> ArtPalette(0xFF0D1117.toInt(), 0xFF1B2430.toInt(), 0xFF32465A.toInt(), 0xFF4A637A.toInt())
        WallpaperTone.LIGHT -> ArtPalette(0xFFF4EFE6.toInt(), 0xFFE4DCCF.toInt(), 0xFFCBBFAE.toInt(), 0xFFD8CFC1.toInt())
        WallpaperTone.MONO -> ArtPalette(0xFF1C1C1C.toInt(), 0xFF4A4A4A.toInt(), 0xFF7C7C7C.toInt(), 0xFFA8A8A8.toInt())
        WallpaperTone.WARM -> ArtPalette(0xFF33221B.toInt(), 0xFF5A3628.toInt(), 0xFF9A6443.toInt(), 0xFFC78B60.toInt())
        WallpaperTone.COOL -> ArtPalette(0xFF10212E.toInt(), 0xFF1E4258.toInt(), 0xFF41708D.toInt(), 0xFF71A0B8.toInt())
        WallpaperTone.ANY -> ArtPalette(0xFFE8EAE4.toInt(), 0xFFD2D8CE.toInt(), 0xFFAFB9AC.toInt(), 0xFF8C9A8A.toInt())
    }

    fun seed(day: Long, style: WallpaperStyle, tone: WallpaperTone): Long =
        day * 1_000_003L + style.ordinal * 97L + tone.ordinal.toLong()
}

package app.sliver.core.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperGeometryTest {
    @Test fun portraitNeedsTallEnoughDimensions() {
        assertTrue(WallpaperGeometry.isUsable(1000, 1000 + 1))
        assertTrue(WallpaperGeometry.isUsable(1080, 2400))
        assertFalse(WallpaperGeometry.isUsable(1000, 1000))
        assertFalse(WallpaperGeometry.isUsable(999, 1800))
        assertFalse(WallpaperGeometry.isUsable(2400, 1080))
        assertFalse(WallpaperGeometry.isUsable(0, 2000))
        assertFalse(WallpaperGeometry.isPortrait(1500, 1500))
    }

    @Test fun cropsWideImageCenteredToScreenRatio() {
        // 2000x3000 has ratio 0.667; screen 1000x2000 needs 0.5 -> keep height, crop width.
        val wide = WallpaperGeometry.cropRect(2000, 3000, 1000, 2000)
        assertEquals(CropRect(250, 0, 1500, 3000), wide)
    }

    @Test fun cropsTallImageCenteredToScreenRatio() {
        // 1000x3000 has ratio 0.333; screen 1000x2000 needs 0.5 -> keep width, crop height.
        val tall = WallpaperGeometry.cropRect(1000, 3000, 1000, 2000)
        assertEquals(CropRect(0, 500, 1000, 2000), tall)
    }

    @Test fun matchingRatioHasNoCropAndRoundingStaysCentered() {
        assertEquals(CropRect(0, 0, 1080, 2400), WallpaperGeometry.cropRect(1080, 2400, 1080, 2400))
        val odd = WallpaperGeometry.cropRect(1001, 2000, 1000, 2000)
        assertTrue(odd.left >= 0 && odd.left + odd.width <= 1001)
        assertTrue(kotlin.math.abs(odd.width.toDouble() / odd.height - 0.5) < 0.001)
        assertEquals(CropRect(0, 0, 0, 0), WallpaperGeometry.cropRect(0, 100, 100, 200))
    }

    @Test fun sampleSizeIsPowerOfTwoAndStillCoversTheScreenCrop() {
        assertEquals(2, WallpaperGeometry.sampleSize(4000, 6000, 1080, 2400))
        assertEquals(1, WallpaperGeometry.sampleSize(1080, 2400, 1080, 2400))
        assertEquals(4, WallpaperGeometry.sampleSize(8000, 12000, 1080, 2400))
        assertEquals(1, WallpaperGeometry.sampleSize(1000, 1500, 1080, 2400))
        for ((w, h) in listOf(1080 to 2400, 6000 to 8000, 12000 to 18000, 3000 to 4000)) {
            val sample = WallpaperGeometry.sampleSize(w, h, 1080, 2400)
            assertTrue(sample > 0 && sample and (sample - 1) == 0)
            val fullCrop = WallpaperGeometry.cropRect(w, h, 1080, 2400)
            assertTrue(fullCrop.width / sample >= 1080)
            assertTrue(fullCrop.height / sample >= 2400)
        }
    }
}

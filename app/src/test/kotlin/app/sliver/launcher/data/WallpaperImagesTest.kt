package app.sliver.launcher.data

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.Color
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTone
import app.sliver.core.wallpaper.ToneSample
import app.sliver.core.wallpaper.WallpaperArt
import app.sliver.core.wallpaper.WallpaperGeometry
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWallpaperManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperImagesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun bytes(
        width: Int,
        height: Int,
        color: Int = Color.rgb(30, 60, 90),
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val out = ByteArrayOutputStream()
        assertTrue(bitmap.compress(format, 95, out))
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test fun boundsZeroInBeforeSamplingAndRejectsNonPortraitOrSmallImages() {
        val portrait = bytes(1000, 1600)
        val bounds = WallpaperImages.bounds(portrait)
        assertEquals(ImageBounds(1000, 1600), bounds)
        val screen = WallpaperScreen(300, 600)
        val rendered = WallpaperImages.render(portrait, screen)
        assertNotNull(rendered)
        assertEquals(300, rendered!!.width)
        assertEquals(600, rendered.height)

        assertNull(WallpaperImages.render(bytes(1600, 1000), screen))
        assertNull(WallpaperImages.render(bytes(900, 1600), screen))
        assertNull(WallpaperImages.render(bytes(1200, 1200), screen))
        assertNull(WallpaperImages.bounds(byteArrayOf(1, 2, 3)))
        assertNull(WallpaperImages.render(byteArrayOf(1, 2, 3), screen))
    }

    @Test fun commonsSamplesTheCenterOfA3840PixelLandscape() {
        val source = Bitmap.createBitmap(3840, 2400, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        android.graphics.Canvas(source).drawRect(1300f, 0f, 2540f, 2400f, android.graphics.Paint().apply { color = Color.BLUE })
        val out = ByteArrayOutputStream()
        assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 95, out))
        source.recycle()
        val screen = WallpaperScreen(500, 1000)
        assertEquals(2, WallpaperGeometry.sampleSize(3840, 2400, screen.width, screen.height))
        val rendered = WallpaperImages.renderCommons(out.toByteArray(), screen)!!
        assertEquals(500, rendered.width)
        assertEquals(1000, rendered.height)
        for (x in listOf(0, 250, 499)) {
            assertTrue(Color.blue(rendered.getPixel(x, 500)) > 240)
        }
        val pixel10 = WallpaperImages.renderCommons(out.toByteArray(), WallpaperScreen(1080, 2424))!!
        assertEquals(1080, pixel10.width)
        assertEquals(2424, pixel10.height)
        assertTrue(Color.blue(pixel10.getPixel(540, 1212)) > 240)
        assertNull(WallpaperImages.renderCommons(out.toByteArray(), WallpaperScreen(1080, 3001)))
    }

    @Test fun toneSampleReadsTheDecodedImageColours() {
        val red = WallpaperImages.toneSample(bytes(1000, 1600, Color.rgb(230, 40, 30)), 1000, 1600)!!
        assertTrue(red.warmth > 0.5f)
        assertTrue(red.saturation > 0.5f)
        val gray = WallpaperImages.toneSample(bytes(1000, 1600, Color.rgb(120, 120, 120)), 1000, 1600)!!
        assertTrue(gray.saturation < 0.02f)
        assertTrue(gray.luminance in 0.4f..0.55f)
    }

    @Test fun generatedImagesAreToneAwareAndDifferByDay() {
        val screen = WallpaperScreen(180, 360)
        val dark = WallpaperImages.generated(screen, WallpaperTone.DARK, WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.DARK))
        val light = WallpaperImages.generated(screen, WallpaperTone.LIGHT, WallpaperArt.seed(10, WallpaperStyle.MINIMAL, WallpaperTone.LIGHT))
        val nextDay = WallpaperImages.generated(screen, WallpaperTone.DARK, WallpaperArt.seed(11, WallpaperStyle.MINIMAL, WallpaperTone.DARK))
        assertEquals(180, dark.width)
        assertEquals(360, dark.height)
        assertTrue(luminance(dark) < luminance(light) - 0.2f)
        assertFalse(samePixels(dark, nextDay))
    }

    private fun luminance(bitmap: Bitmap): Float {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val sample = ToneSample.fromPixels(pixels)!!
        return sample.luminance
    }

    private fun samePixels(a: Bitmap, b: Bitmap): Boolean {
        val pa = IntArray(a.width * a.height)
        val pb = IntArray(b.width * b.height)
        a.getPixels(pa, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(pb, 0, b.width, 0, 0, b.width, b.height)
        return pa.contentEquals(pb)
    }

    @Test fun applySetsTheRequestedWallpaperTargets() {
        val manager = WallpaperManager.getInstance(app)
        val shadow = Shadow.extract<ShadowWallpaperManager>(manager)
        val bitmap = Bitmap.createBitmap(10, 20, Bitmap.Config.ARGB_8888)

        WallpaperImages.apply(app, bitmap, WallpaperTarget.HOME)
        assertNotNull(shadow.getBitmap(WallpaperManager.FLAG_SYSTEM))
        assertNull(shadow.getBitmap(WallpaperManager.FLAG_LOCK))

        WallpaperImages.apply(app, bitmap, WallpaperTarget.LOCK)
        assertNotNull(shadow.getBitmap(WallpaperManager.FLAG_LOCK))

        WallpaperImages.apply(app, bitmap, WallpaperTarget.BOTH)
        assertNotNull(shadow.getBitmap(WallpaperManager.FLAG_SYSTEM))
        assertNotNull(shadow.getBitmap(WallpaperManager.FLAG_LOCK))
    }

    @Test fun documentFolderReaderRejectsBrokenTreeUris() {
        val reader = DocumentFolderReader(app.contentResolver)
        assertNull(reader.list("not a uri"))
        assertNull(reader.list("content://not.a.provider/nothing"))
    }
}

package app.sliver.launcher.data

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import app.sliver.core.wallpaper.CommonsSizing
import app.sliver.core.wallpaper.ToneSample
import app.sliver.core.wallpaper.WallpaperArt
import app.sliver.core.wallpaper.WallpaperGeometry
import java.io.IOException
import java.util.Random

data class ImageBounds(val width: Int, val height: Int)

object WallpaperImages {
    fun bounds(bytes: ByteArray): ImageBounds? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return ImageBounds(options.outWidth, options.outHeight)
    }

    /** Decodes only a small sample of the image and averages its colours. */
    fun toneSample(bytes: ByteArray, width: Int, height: Int): ToneSample? {
        val options = BitmapFactory.Options().apply {
            inSampleSize = toneSampleSize(width, height)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            ToneSample.fromPixels(pixels)
        } finally {
            bitmap.recycle()
        }
    }

    /** Decodes at a power-of-two sample that still covers the screen, then crops centred. */
    fun render(bytes: ByteArray, screen: WallpaperScreen): Bitmap? {
        if (screen.width <= 0 || screen.height <= 0) return null
        val bounds = bounds(bytes) ?: return null
        if (!WallpaperGeometry.isUsable(bounds.width, bounds.height)) return null
        val sample = WallpaperGeometry.sampleSize(bounds.width, bounds.height, screen.width, screen.height)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        if (decoded.width <= 0 || decoded.height <= 0) {
            decoded.recycle()
            return null
        }
        val crop = WallpaperGeometry.cropRect(decoded.width, decoded.height, screen.width, screen.height)
        if (crop.width <= 0 || crop.height <= 0) {
            decoded.recycle()
            return null
        }
        val cropped = if (crop.left == 0 && crop.top == 0 && crop.width == decoded.width && crop.height == decoded.height) {
            decoded
        } else {
            Bitmap.createBitmap(decoded, crop.left, crop.top, crop.width, crop.height)
        }
        val scaled = if (cropped.width == screen.width && cropped.height == screen.height) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, screen.width, screen.height, true)
        }
        if (scaled !== cropped) cropped.recycle()
        if (decoded !== cropped && decoded !== scaled) decoded.recycle()
        return scaled
    }

    /** Decode only the centered viewport of a Commons JPEG, not the full landscape bitmap. */
    @Suppress("DEPRECATION") // The overload without isShareable requires API 31.
    fun renderCommons(bytes: ByteArray, screen: WallpaperScreen): Bitmap? {
        if (screen.width <= 0 || screen.height <= 0) return null
        val decoder = try {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        } catch (_: IOException) {
            return null
        }
        try {
            val width = decoder.width
            val height = decoder.height
            if (!CommonsSizing.isUsableThumbnail(width, height, screen.height, screen.width)) return null
            val crop = WallpaperGeometry.cropRect(width, height, screen.width, screen.height)
            val region = Rect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height)
            val options = BitmapFactory.Options().apply {
                inSampleSize = WallpaperGeometry.sampleSize(width, height, screen.width, screen.height)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = decoder.decodeRegion(region, options) ?: return null
            try {
                if (decoded.width == screen.width && decoded.height == screen.height) return decoded
                return Bitmap.createScaledBitmap(decoded, screen.width, screen.height, true)
            } finally {
                if (decoded.width != screen.width || decoded.height != screen.height) decoded.recycle()
            }
        } finally {
            decoder.recycle()
        }
    }

    fun generated(screen: WallpaperScreen, tone: WallpaperTone, seed: Long): Bitmap {
        val width = screen.width.coerceAtLeast(1)
        val height = screen.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val palette = WallpaperArt.palette(tone)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width * 0.25f, height.toFloat(),
                palette.top, palette.bottom, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)

        val random = Random(seed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val shapes = 3 + random.nextInt(3)
        repeat(shapes) { index ->
            paint.color = when (index % 3) {
                0 -> palette.accent
                1 -> palette.ink
                else -> palette.top
            }
            paint.alpha = 24 + random.nextInt(44)
            paint.style = if (index % 2 == 0) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = width * (0.004f + random.nextFloat() * 0.006f)
            val cx = width * (0.15f + random.nextFloat() * 0.7f)
            val cy = height * (0.12f + random.nextFloat() * 0.76f)
            val radius = width * (0.18f + random.nextFloat() * 0.35f)
            canvas.drawCircle(cx, cy, radius, paint)
        }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.ink
            alpha = 55
            strokeWidth = maxOf(1f, width * 0.003f)
        }
        val horizon = height * (0.36f + random.nextFloat() * 0.28f)
        canvas.drawLine(width * 0.12f, horizon, width * 0.88f, horizon, line)
        return bitmap
    }

    fun apply(context: Context, bitmap: Bitmap, target: WallpaperTarget) {
        val manager = WallpaperManager.getInstance(context)
        val flag = when (target) {
            WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
            WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
            WallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        }
        if (manager.setBitmap(bitmap, null, true, flag) == 0) throw IOException("WallpaperManager could not set wallpaper")
    }

    private fun toneSampleSize(width: Int, height: Int): Int {
        val longest = maxOf(width, height)
        var sample = 1
        while (longest / sample > TONE_SAMPLE_MAX * 2) sample *= 2
        return sample
    }

    private const val TONE_SAMPLE_MAX = 64
}

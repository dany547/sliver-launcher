package app.sliver.core.wallpaper

import kotlin.math.roundToInt

data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int)

object WallpaperGeometry {
    fun isPortrait(width: Int, height: Int): Boolean = height > width

    fun isUsable(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && isPortrait(width, height) &&
            minOf(width, height) >= WallpaperLimits.MIN_SHORT_SIDE

    /** Centred rectangle of [width]x[height] that has the target aspect ratio. */
    fun cropRect(width: Int, height: Int, targetWidth: Int, targetHeight: Int): CropRect {
        if (width <= 0 || height <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return CropRect(0, 0, 0, 0)
        }
        val targetRatio = targetWidth.toDouble() / targetHeight.toDouble()
        val ratio = width.toDouble() / height.toDouble()
        return if (ratio > targetRatio) {
            val cropWidth = (height * targetRatio).roundToInt().coerceIn(1, width)
            CropRect((width - cropWidth) / 2, 0, cropWidth, height)
        } else {
            val cropHeight = (width / targetRatio).roundToInt().coerceIn(1, height)
            CropRect(0, (height - cropHeight) / 2, width, cropHeight)
        }
    }

    /**
     * Largest power of two that still leaves the centred crop covering the screen after decoding.
     * The source is never decoded at full resolution.
     */
    fun sampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        if (width <= 0 || height <= 0 || targetWidth <= 0 || targetHeight <= 0) return 1
        val crop = cropRect(width, height, targetWidth, targetHeight)
        val fit = minOf(
            crop.width.toDouble() / targetWidth.toDouble(),
            crop.height.toDouble() / targetHeight.toDouble(),
        )
        var sample = 1
        while (sample * 2 <= fit) sample *= 2
        return sample
    }
}

package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import java.net.URL
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object WallpaperLimits {
    const val MAX_IMAGE_BYTES = 15L * 1024 * 1024
    const val MAX_RETRY_AFTER_MS = 7 * 24 * 60 * 60 * 1000L
    const val OPENVERSE_PAGE_SIZE = 20
    const val COMMONS_PAGE_SIZE = 50
    const val COMMONS_THUMB_MAX_SIDE = 3840
    const val COMMONS_MIN_THUMB_HEIGHT = 2000
    const val MAX_OPENVERSE_PAGE = 20
    const val MAX_POOL_CANDIDATES = 120
    const val MIN_SHORT_SIDE = 1000
    const val MAX_RECENT = 40
    const val MAX_CANDIDATES_TRIED = 4
    const val MAX_MET_OBJECTS = 6
    const val MAX_MET_PAGE = 64
    const val MAX_MET_OFFSET = 10_000
    const val MAX_REJECTED = 120
    const val MAX_QUERY_LENGTH = 100
}

object WallpaperHosts {
    val DOWNLOAD = setOf(
        "upload.wikimedia.org",
        "thumb.wikimedia.org",
        "cdn.stocksnap.io",
        "images.rawpixel.com",
        "live.staticflickr.com",
        "images.metmuseum.org",
    )
    val API = setOf("api.openverse.org", "collectionapi.metmuseum.org", "commons.wikimedia.org")

    fun isAllowedDownload(url: String): Boolean = isAllowed(url, DOWNLOAD)

    fun isAllowedApi(url: String): Boolean = isAllowed(url, API)

    private fun isAllowed(url: String, hosts: Set<String>): Boolean {
        val parsed = try {
            URL(url)
        } catch (_: Exception) {
            return false
        }
        return parsed.protocol.equals("https", ignoreCase = true) &&
            parsed.userInfo == null &&
            parsed.host?.lowercase() in hosts
    }
}

@Serializable
data class WallpaperCandidate(
    val key: String,
    val imageUrl: String,
    val title: String,
    val creator: String? = null,
    val license: String? = null,
    val licenseUrl: String? = null,
    val pageUrl: String? = null,
    val source: WallpaperSource,
    val width: Int? = null,
    val height: Int? = null,
    val filesize: Long? = null,
)

@Serializable
data class WallpaperSearchCursor(
    val nextPhrase: Int = 0,
    val positions: Map<String, Int> = emptyMap(),
    val tokens: Map<String, String> = emptyMap(),
)

/** One Commons page; only one kind of continuation is present for a given generator. */
data class CommonsPage(
    val candidates: List<WallpaperCandidate>,
    val nextOffset: Int?,
    val nextCategoryToken: String? = null,
)

/**
 * Commons thumbnails may be landscape; the wallpaper crops them centrally to the portrait
 * screen. A thumbnail is usable when it is at least [targetHeight] px tall and no wider
 * than about 1.8:1, so the centred crop still has enough width. [WallpaperGeometry.isUsable]
 * is unchanged: it stays the portrait-only rule used for Openverse.
 */
object CommonsSizing {
    const val MAX_LANDSCAPE_ASPECT = 1.8

    // A standard CDN width bucket can make a portrait taller than the request's height cap.
    private const val MAX_DECODE_HEIGHT = WallpaperLimits.COMMONS_THUMB_MAX_SIDE * 5 / 4

    fun isUsableThumbnail(width: Int, height: Int, targetHeight: Int, targetWidth: Int = 1): Boolean =
        width in 1..WallpaperLimits.COMMONS_THUMB_MAX_SIDE && height in 1..MAX_DECODE_HEIGHT &&
            width * 5L >= targetWidth * 4L && height * 5L >= targetHeight * 4L &&
            width.toDouble() <= MAX_LANDSCAPE_ASPECT * height

    // These are supported sizes on the Wikimedia thumbnail CDN. Only resize its known URL form.
    private val cdnWidths = listOf(20, 40, 60, 120, 250, 330, 500, 960, 1280, 1920, 2560, 3840)
    private val thumbPath = Regex("""^(https://(?:upload|thumb)\.wikimedia\.org/wikipedia/commons/thumb/[^?#]+/)(\d+)px-([^/?#]+)(\?[^#]*)?$""")

    fun smallestRendition(candidate: WallpaperCandidate, targetWidth: Int, targetHeight: Int): WallpaperCandidate {
        val width = candidate.width ?: return candidate
        val height = candidate.height ?: return candidate
        val parts = thumbPath.matchEntire(candidate.imageUrl)?.groupValues ?: return candidate
        // imageinfo reports the requested dimensions, but its URL may already use a larger CDN bucket.
        val urlWidth = parts[2].toIntOrNull() ?: return candidate
        val needed = maxOf(targetWidth, ceil(targetHeight.toDouble() * width / height).toInt())
        val smallerWidth = cdnWidths.firstOrNull { it in needed until urlWidth } ?: return candidate
        return candidate.copy(
            imageUrl = "${parts[1]}${smallerWidth}px-${parts[3]}${parts[4]}",
            width = smallerWidth, height = (height.toLong() * smallerWidth / width).toInt(),
        )
    }

    /** Sample without replacement, preferring portrait while still giving landscapes a chance. */
    fun pickOrder(candidates: List<WallpaperCandidate>, random: Random): List<WallpaperCandidate> {
        val (portrait, landscape) = candidates.partition { (it.height ?: 0) > (it.width ?: 0) }
        val tall = portrait.shuffled(random).iterator()
        val wide = landscape.shuffled(random).iterator()
        return List(candidates.size) {
            if (tall.hasNext() && (!wide.hasNext() || random.nextInt(4) != 0)) tall.next() else wide.next()
        }
    }
}

@Serializable
data class WallpaperPool(
    val style: WallpaperStyle,
    val query: String = "",
    val candidates: List<WallpaperCandidate> = emptyList(),
    val cursor: WallpaperSearchCursor = WallpaperSearchCursor(),
)

object WallpaperPoolCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(pool: WallpaperPool): String =
        json.encodeToString(WallpaperPool.serializer(), pool)

    fun decode(text: String): WallpaperPool? = try {
        json.decodeFromString(WallpaperPool.serializer(), text)
    } catch (_: Exception) {
        null
    }
}

object WallpaperRotation {
    /** Enabled sources in enum order, rotated so that the first one depends on the day. */
    fun order(sources: Set<WallpaperSource>, day: Long): List<WallpaperSource> {
        val enabled = WallpaperSource.entries.filter { it in sources }
            .ifEmpty { listOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE) }
        val start = Math.floorMod(day, enabled.size.toLong()).toInt()
        return enabled.indices.map { enabled[(start + it) % enabled.size] }
    }

    fun requiresNetwork(config: WallpaperConfig): Boolean {
        val sources = config.sources.ifEmpty { setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE) }
        return WallpaperSource.COMMONS in sources || WallpaperSource.OPENVERSE in sources ||
            WallpaperSource.MET in sources
    }
}

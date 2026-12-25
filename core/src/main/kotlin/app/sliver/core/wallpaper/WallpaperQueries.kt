package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperStyle
import java.net.URLEncoder

object WallpaperQueries {
    private const val OPENVERSE_URL = "https://api.openverse.org/v1/images/"
    private const val MET_SEARCH_URL =
        "https://collectionapi.metmuseum.org/public/collection/v1.1/search?hasImages=true&isPublicDomain=true&q="
    private const val MET_OBJECT_URL =
        "https://collectionapi.metmuseum.org/public/collection/v1/objects/"
    private const val COMMONS_URL = "https://commons.wikimedia.org/w/api.php"

    fun forStyle(style: WallpaperStyle, query: String): List<String> = when (style) {
        WallpaperStyle.MINIMAL -> listOf("minimalist", "minimal abstract", "simple shapes")
        WallpaperStyle.NATURE -> listOf("forest", "nature leaves", "wildflower meadow")
        WallpaperStyle.MOUNTAINS -> listOf("mountains", "mountain landscape", "alpine peaks")
        WallpaperStyle.OCEAN -> listOf("ocean waves", "sea", "coastline")
        WallpaperStyle.CITY -> listOf("city skyline", "city street", "urban night")
        WallpaperStyle.ARCHITECTURE -> listOf("architecture", "modern building", "facade")
        WallpaperStyle.SPACE -> listOf("space", "galaxy", "nebula")
        WallpaperStyle.ABSTRACT -> listOf("abstract", "abstract painting", "geometric pattern")
        WallpaperStyle.TEXTURE -> listOf("texture", "concrete wall", "wood grain")
        WallpaperStyle.CLASSIC_ART -> listOf("painting", "landscape painting", "portrait painting")
        WallpaperStyle.CUSTOM -> query.trim().takeIf { it.isNotEmpty() }?.let(::listOf) ?: emptyList()
    }

    fun openverseUrl(query: String, page: Int = 1): String =
        OPENVERSE_URL +
            "?q=${encode(query)}" +
            "&aspect_ratio=tall" +
            "&size=large" +
            "&license=cc0,pdm,by,by-sa" +
            "&mature=false" +
            "&page_size=${WallpaperLimits.OPENVERSE_PAGE_SIZE}&page=$page"

    fun metSearchUrl(query: String, offset: Int = 0, classicArt: Boolean = false): String =
        MET_SEARCH_URL + encode(query) +
            (if (classicArt) "&departmentId=11" else "") +
            "&offset=$offset&limit=${minOf(WallpaperLimits.MAX_MET_PAGE, WallpaperLimits.MAX_MET_OFFSET - offset)}"

    fun metObjectUrl(id: Long): String = MET_OBJECT_URL + id

    fun commonsCategories(style: WallpaperStyle): List<String> = when (style) {
        WallpaperStyle.MINIMAL -> listOf("Quality images of fog", "Featured pictures of fog", "Quality images of dunes", "Minimalist photography")
        WallpaperStyle.NATURE -> listOf("Featured pictures of forests", "Featured pictures of trees", "Quality images of forests", "Featured pictures of flowers")
        WallpaperStyle.MOUNTAINS -> listOf("Featured pictures of mountains", "Quality images of mountains")
        WallpaperStyle.OCEAN -> listOf("Featured pictures of beaches", "Featured pictures of coasts", "Quality images of seas", "Quality images of coasts")
        WallpaperStyle.CITY -> listOf("Featured pictures of skylines", "Featured pictures of cityscapes", "Quality images of skyscrapers")
        WallpaperStyle.ARCHITECTURE -> listOf("Featured pictures of architecture", "Featured pictures of buildings", "Featured pictures of bridges")
        WallpaperStyle.SPACE -> listOf("Hubble images of nebulae", "Featured pictures of galaxies", "Quality images of nebulae")
        WallpaperStyle.ABSTRACT -> listOf("Abstract photography", "Abstract paintings", "Sand patterns")
        WallpaperStyle.TEXTURE -> listOf("Wood textures", "Rock textures", "Sand patterns")
        WallpaperStyle.CLASSIC_ART -> listOf("Google Art Project works by Caspar David Friedrich", "Quality images of paintings")
        WallpaperStyle.CUSTOM -> emptyList()
    }

    fun commonsCategoryUrl(category: String, token: String?, targetHeight: Int): String = commonsUrl(
        "categorymembers&gcmtitle=${encode("Category:$category")}&gcmtype=file&gcmlimit=${WallpaperLimits.COMMONS_PAGE_SIZE}" +
            (token?.let { "&gcmcontinue=${encode(it)}" } ?: ""),
        targetHeight,
    )

    fun commonsSearchUrl(query: String, offset: Int, targetHeight: Int): String = commonsUrl(
        "search&gsrnamespace=6&gsrlimit=${WallpaperLimits.COMMONS_PAGE_SIZE}&gsrsearch=${encode(query.trim())}" +
            (if (offset > 0) "&gsroffset=$offset" else ""),
        targetHeight,
    )

    private fun commonsUrl(generator: String, targetHeight: Int): String {
        val height = targetHeight.coerceIn(1, WallpaperLimits.COMMONS_THUMB_MAX_SIDE)
        val width = kotlin.math.ceil(height * CommonsSizing.MAX_LANDSCAPE_ASPECT).toInt()
            .coerceAtMost(WallpaperLimits.COMMONS_THUMB_MAX_SIDE)
        return COMMONS_URL + "?action=query&format=json&formatversion=2&generator=$generator" +
            "&prop=imageinfo&iiprop=url|size|mime|extmetadata" +
            "&iiextmetadatafilter=Artist|LicenseShortName|LicenseUrl" +
            "&iiurlheight=$height&iiurlwidth=$width"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

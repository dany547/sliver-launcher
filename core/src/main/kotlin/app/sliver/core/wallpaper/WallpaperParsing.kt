package app.sliver.core.wallpaper

import app.sliver.core.config.WallpaperSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

object WallpaperParsing {
    private val json = Json { ignoreUnknownKeys = true }

    fun openverse(body: String): List<WallpaperCandidate> {
        val root = parseObject(body) ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            openverseItem(item)
        }.distinctBy { it.imageUrl }
    }

    private fun openverseItem(item: JsonObject): WallpaperCandidate? {
        val imageUrl = item.nonBlank("url") ?: return null
        if (!WallpaperHosts.isAllowedDownload(imageUrl)) return null
        val filesize = item.long("filesize")
        if (filesize != null && filesize > WallpaperLimits.MAX_IMAGE_BYTES) return null
        val id = item.nonBlank("id") ?: imageUrl
        return WallpaperCandidate(
            key = id,
            imageUrl = imageUrl,
            title = item.nonBlank("title") ?: "Untitled",
            creator = item.nonBlank("creator"),
            license = openverseLicense(item.nonBlank("license"), item.nonBlank("license_version"), item.nonBlank("license_url")),
            licenseUrl = item.nonBlank("license_url"),
            pageUrl = item.nonBlank("foreign_landing_url"),
            source = WallpaperSource.OPENVERSE,
            width = item.positiveInt("width"),
            height = item.positiveInt("height"),
            filesize = filesize?.takeIf { it > 0 },
        )
    }

    /** Also accepts the raw licence code stored by older wallpaper pools and credits. */
    fun openverseLicense(code: String?, version: String? = null, url: String? = null): String? {
        val name = when (code) {
            "by" -> "CC BY"
            "by-sa" -> "CC BY-SA"
            "cc0" -> "CC0"
            "pdm" -> "Public Domain Mark"
            else -> return code
        }
        val number = version?.takeIf(VERSION::matches)
            ?: url?.split('/')?.firstOrNull(VERSION::matches)
            ?: if (code == "cc0" || code == "pdm") "1.0" else null
        return listOfNotNull(name, number).joinToString(" ")
    }

    /**
     * Parses one Commons API search page. Returns null for an invalid body or an API
     * error body (for example `cirrussearch-too-busy-error`, which Commons sends with
     * HTTP 200 when its search backend is overloaded); callers must treat null as
     * retryable, not as "no pictures exist". A completed batch can omit `query` when
     * there are no hits. Candidates keep the thumbnail size, portrait first.
     */
    fun commons(
        body: String,
        targetHeight: Int = WallpaperLimits.COMMONS_MIN_THUMB_HEIGHT,
        targetWidth: Int = 1,
    ): CommonsPage? {
        val root = parseObject(body) ?: return null
        if ("error" in root || "errors" in root) return null
        val query = root["query"]
        if (query == null && root.isTrue("batchcomplete")) return CommonsPage(emptyList(), null)
        if (query !is JsonObject) return null
        val pages = query["pages"]?.let { it as? JsonArray ?: return null }.orEmpty()
        val requiredHeight = targetHeight.coerceAtLeast(1)
        val candidates = pages.mapNotNull { element ->
            val page = element as? JsonObject ?: return@mapNotNull null
            commonsItem(page, requiredHeight, targetWidth.coerceAtLeast(1))
        }.distinctBy { it.imageUrl }
        val ordered = candidates.filter { (it.height ?: 0) > (it.width ?: 0) } +
            candidates.filter { (it.height ?: 0) <= (it.width ?: 0) }
        val continuation = root["continue"] as? JsonObject
        val categoryToken = (continuation?.get("gcmcontinue") as? JsonPrimitive)
            ?.takeIf { it.isString && it.content.isNotBlank() }?.content
        return CommonsPage(ordered, continuation?.positiveIntOrZero("gsroffset"), categoryToken)
    }

    private fun commonsItem(page: JsonObject, targetHeight: Int, targetWidth: Int): WallpaperCandidate? {
        val info = (page["imageinfo"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        if (info.nonBlank("mime") != "image/jpeg") return null
        val thumbUrl = info.nonBlank("thumburl") ?: return null
        if (!WallpaperHosts.isAllowedDownload(thumbUrl)) return null
        val width = info.positiveInt("thumbwidth") ?: return null
        val height = info.positiveInt("thumbheight") ?: return null
        if (!CommonsSizing.isUsableThumbnail(width, height, targetHeight, targetWidth)) return null
        val metadata = info["extmetadata"] as? JsonObject
        val license = metadata?.metaValue("LicenseShortName")?.trim()?.takeIf(::isFreeCommonsLicense)
            ?: return null
        return WallpaperCandidate(
            key = page.nonBlank("title") ?: thumbUrl,
            imageUrl = thumbUrl,
            title = commonsTitle(page.nonBlank("title")),
            creator = metadata.metaValue("Artist")?.htmlToText(),
            license = license,
            licenseUrl = metadata.metaValue("LicenseUrl")?.htmlToText(),
            pageUrl = info.nonBlank("descriptionurl"),
            source = WallpaperSource.COMMONS,
            width = width,
            height = height,
            filesize = null,
        )
    }

    private fun JsonObject.metaValue(key: String): String? =
        (this[key] as? JsonObject)?.nonBlank("value")

    private fun isFreeCommonsLicense(license: String): Boolean = when {
        license.startsWith("CC0", ignoreCase = true) -> true
        license.startsWith("Public domain", ignoreCase = true) -> true
        else -> FREE_CC_REGEX.containsMatchIn(license)
    }

    private fun commonsTitle(raw: String?): String {
        val cleaned = raw.orEmpty().trim()
            .removePrefix("File:")
            .trim()
            .replace('_', ' ')
            .replace(TITLE_EXTENSION, "")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() } ?: "Untitled"
    }

    private fun String.htmlToText(): String? {
        val text = WIKI_LINK.replace(this) { match ->
            val label = match.groupValues[2]
            (label.ifEmpty { match.groupValues[1] }).trim().removePrefix("User:").removePrefix("File:")
        }
        val stripped = TAG.replace(text, " ")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&amp;", "&")
        return WHITESPACE.replace(stripped, " ").trim().takeIf { it.isNotEmpty() }
    }

    fun metSearch(body: String, limit: Int = WallpaperLimits.MAX_MET_PAGE): List<Long> {
        if (limit <= 0) return emptyList()
        val root = parseObject(body) ?: return emptyList()
        val ids = root["objectIDs"] as? JsonArray ?: return emptyList()
        return ids.mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (primitive.isString) return@mapNotNull null
            primitive.longOrNull?.takeIf { it > 0L }
        }.distinct().take(limit)
    }

    fun metObject(body: String): WallpaperCandidate? {
        val root = parseObject(body) ?: return null
        if (!root.isTrue("isPublicDomain")) return null
        val imageUrl = root.nonBlank("primaryImage") ?: return null
        if (!WallpaperHosts.isAllowedDownload(imageUrl)) return null
        val id = root.long("objectID")?.takeIf { it > 0L }
        return WallpaperCandidate(
            key = id?.toString() ?: imageUrl,
            imageUrl = imageUrl,
            title = root.nonBlank("title") ?: "Untitled",
            creator = root.nonBlank("artistDisplayName"),
            license = PUBLIC_DOMAIN,
            licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
            pageUrl = root.nonBlank("objectURL"),
            source = WallpaperSource.MET,
        )
    }

    private fun parseObject(body: String): JsonObject? = try {
        json.parseToJsonElement(body) as? JsonObject
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.nonBlank(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.long(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.longOrNull
    }

    private fun JsonObject.positiveInt(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.intOrNull?.takeIf { it > 0 }
    }

    private fun JsonObject.isTrue(key: String): Boolean {
        val primitive = this[key] as? JsonPrimitive ?: return false
        if (primitive.isString) return false
        return primitive.booleanOrNull == true
    }

    private fun JsonObject.positiveIntOrZero(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.intOrNull?.takeIf { it >= 0 }
    }

    private val VERSION = Regex("[0-9]+\\.[0-9]+")
    private val FREE_CC_REGEX = Regex("^CC BY(-SA)?(\\s|$)")
    private val TITLE_EXTENSION = Regex("\\.[A-Za-z0-9]{2,5}$")
    private val WIKI_LINK = Regex("\\[\\[([^]|]+)(?:\\|([^]]*))?\\]\\]")
    private val TAG = Regex("<[^>]*>")
    private val WHITESPACE = Regex("\\s+")
    private const val PUBLIC_DOMAIN = "Public Domain"
}

package app.sliver.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

data class Release(
    val versionName: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
)

private const val MAX_APK_BYTES = 64L * 1024 * 1024
private const val REPOSITORY = "https://github.com/dany547/sliver-launcher"
private const val RELEASES_URL = "$REPOSITORY/releases/"
private val VERSION = Regex("""^[0-9]{1,9}\.[0-9]{1,9}\.[0-9]{1,9}$""")
private val SHA256_HEX = Regex("""^[0-9a-fA-F]{64}$""")

fun parseRelease(json: String): Release? {
    return try {
        val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
        val tag = root.string("tag_name") ?: return null
        if (!tag.startsWith("v")) return null
        val version = tag.substring(1)
        if (!VERSION.matches(version)) return null
        if (root.boolean("draft") != false || root.boolean("prerelease") != false) return null
        val pageUrl = root.string("html_url") ?: return null
        if (!pageUrl.startsWith(RELEASES_URL)) return null
        val assets = root["assets"] as? JsonArray ?: return null
        val asset = assets.singleOrNull() as? JsonObject ?: return null
        val assetName = "sliver-$version.apk"
        if (asset.string("name") != assetName) return null
        val size = asset.long("size") ?: return null
        if (size !in 1..MAX_APK_BYTES) return null
        val digest = asset.string("digest") ?: return null
        if (!digest.startsWith("sha256:")) return null
        val hex = digest.removePrefix("sha256:")
        if (!SHA256_HEX.matches(hex)) return null
        val apkUrl = "${RELEASES_URL}download/$tag/$assetName"
        if (asset.string("browser_download_url") != apkUrl) return null
        val notes = root.string("body").orEmpty()
            .filter { it == '\n' || !it.isISOControl() }
            .trim()
            .take(4000)
        Release(version, notes, pageUrl, apkUrl, size, hex.lowercase())
    } catch (_: Exception) {
        null
    }
}

fun compareVersions(a: String, b: String): Int? {
    val left = parseVersion(a) ?: return null
    val right = parseVersion(b) ?: return null
    for (index in 0..2) {
        val order = left[index].compareTo(right[index])
        if (order != 0) return order
    }
    return 0
}

private fun parseVersion(value: String): List<Int>? {
    if (!VERSION.matches(value)) return null
    return value.split('.').map { it.toInt() }
}

private fun JsonObject.string(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    return if (value.isString) value.content else null
}

private fun JsonObject.boolean(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value.isString) return null
    return when (value.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun JsonObject.long(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    return if (value.isString) null else value.longOrNull
}

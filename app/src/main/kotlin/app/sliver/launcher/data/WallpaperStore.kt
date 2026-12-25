package app.sliver.launcher.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.wallpaper.WallpaperPool
import app.sliver.core.wallpaper.WallpaperPoolCodec
import app.sliver.core.wallpaper.WallpaperLimits
import app.sliver.core.wallpaper.WallpaperParsing
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/** Persists rotation state, source cooldowns and each source/style's search pool. */
internal class WallpaperStore(private val dir: File?) {
    data class Snapshot(
        val credit: WallpaperCredit? = null,
        val changedAt: Long? = null,
        val error: WallpaperError? = null,
        val blocks: Map<WallpaperSource, SourceBlock> = emptyMap(),
        val recent: List<String> = emptyList(),
        val rejected: List<String> = emptyList(),
        val configKey: String? = null,
        val pending: Boolean = false,
        val targetPending: Boolean = false,
        val wifiOnly: Boolean? = null,
        val appliedTarget: WallpaperTarget? = null,
        val imageCached: Boolean = false,
        val wallpaperIdentity: String? = null,
    ) {
        val hasPending get() = pending || targetPending
    }

    data class SourceBlock(val until: Long, val startedAt: Long? = null) {
        fun activeUntil(now: Long): Long? {
            // A backwards wall-clock jump must not extend a known cooldown.
            if (until <= now || until <= 0L || until - WallpaperLimits.MAX_RETRY_AFTER_MS > now) return null
            if (startedAt != null && (startedAt > now || startedAt >= until ||
                    startedAt < until - WallpaperLimits.MAX_RETRY_AFTER_MS)) return null
            return until
        }
    }

    data class MetPage(val query: String, val ids: List<Long> = emptyList(), val nextOffset: Int = 0)

    private val metPages = mutableMapOf<WallpaperStyle, MetPage>()
    private val pools = mutableMapOf<Pair<WallpaperSource, WallpaperStyle>, WallpaperPool>()

    private val stateFile get() = dir?.let { File(it, "state.json") }
    private val currentImage get() = dir?.let { File(it, "current.jpg") }

    fun loadCurrentImage(): Bitmap? = try {
        currentImage?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    fun saveCurrentImage(bitmap: Bitmap): Boolean {
        val file = currentImage ?: return false
        val parent = file.absoluteFile.parentFile ?: return false
        fun save(): Boolean {
            if (!parent.isDirectory && !parent.mkdirs()) return false
            val temp = File.createTempFile("current", ".tmp", parent)
            try {
                FileOutputStream(temp).use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) return false
                    out.fd.sync()
                }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                return true
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
        val saved = try {
            save()
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        }
        if (!saved) {
            // The snapshot also marks the cache invalid if the old file cannot be removed.
            try { file.delete() } catch (_: SecurityException) { }
        }
        return saved
    }

    fun load(): Snapshot {
        val file = stateFile?.takeIf { it.isFile } ?: return Snapshot()
        return try {
            val root = JSONObject(file.readText())
            Snapshot(
                credit = root.optJSONObject("credit")?.let(::parseCredit),
                changedAt = if (root.has("changedAt") && !root.isNull("changedAt")) root.optLong("changedAt") else null,
                error = root.optString("error").takeIf { it.isNotEmpty() }
                    ?.let { name -> WallpaperError.entries.firstOrNull { it.name == name } },
                blocks = root.optJSONObject("blockedUntil")?.let { blocks ->
                    WallpaperSource.entries.mapNotNull { source ->
                        val block = blocks.optJSONObject(source.name)
                        val until = block?.optLong("until") ?: blocks.optLong(source.name)
                        val startedAt = block?.optLong("startedAt", Long.MAX_VALUE)
                        until.takeIf { it > 0L }?.let { source to SourceBlock(it, startedAt) }
                    }.toMap()
                }.orEmpty(),
                recent = parseStrings(root.optJSONArray("recent")),
                rejected = parseStrings(root.optJSONArray("rejected")),
                configKey = root.nullableString("configKey"),
                pending = root.optBoolean("pending"),
                targetPending = root.optBoolean("targetPending"),
                wifiOnly = root.optBoolean("wifiOnly").takeIf { root.has("wifiOnly") },
                appliedTarget = WallpaperTarget.entries.firstOrNull { it.name == root.optString("appliedTarget") },
                imageCached = root.optBoolean("imageCached"),
                wallpaperIdentity = root.nullableString("wallpaperIdentity"),
            )
        } catch (_: Exception) {
            Snapshot()
        }
    }

    fun save(snapshot: Snapshot) {
        val file = stateFile ?: return
        try {
            val root = JSONObject()
            snapshot.credit?.let { credit ->
                root.put("credit", JSONObject().apply {
                    put("title", credit.title)
                    credit.creator?.let { put("creator", it) }
                    credit.license?.let { put("license", it) }
                    credit.licenseUrl?.let { put("licenseUrl", it) }
                    credit.pageUrl?.let { put("pageUrl", it) }
                    put("source", credit.source.name)
                })
            }
            snapshot.changedAt?.let { root.put("changedAt", it) }
            snapshot.error?.let { root.put("error", it.name) }
            root.put("blockedUntil", JSONObject().apply {
                snapshot.blocks.forEach { (source, block) ->
                    val start = block.startedAt
                    put(source.name, if (start == null) block.until else JSONObject().put("until", block.until).put("startedAt", start))
                }
            })
            root.put("recent", JSONArray(snapshot.recent))
            root.put("rejected", JSONArray(snapshot.rejected))
            snapshot.configKey?.let { root.put("configKey", it) }
            root.put("pending", snapshot.pending)
            root.put("targetPending", snapshot.targetPending)
            snapshot.wifiOnly?.let { root.put("wifiOnly", it) }
            snapshot.appliedTarget?.let { root.put("appliedTarget", it.name) }
            root.put("imageCached", snapshot.imageCached)
            snapshot.wallpaperIdentity?.let { root.put("wallpaperIdentity", it) }
            writeFileAtomically(file, root.toString().toByteArray())
        } catch (_: Exception) {
            // A full or read-only disk keeps the in-memory state.
        }
    }

    fun loadPool(source: WallpaperSource, style: WallpaperStyle): WallpaperPool? {
        val key = source to style
        pools[key]?.let { return it }
        val file = poolFile(source, style)?.takeIf { it.isFile } ?: return null
        return try {
            WallpaperPoolCodec.decode(file.readText())?.also { pools[key] = it }
        } catch (_: Exception) {
            null
        }
    }

    fun savePool(source: WallpaperSource, pool: WallpaperPool) {
        pools[source to pool.style] = pool
        val file = poolFile(source, pool.style) ?: return
        try {
            writeFileAtomically(file, WallpaperPoolCodec.encode(pool).toByteArray())
        } catch (_: Exception) {
            // The pool stays in memory for this run.
        }
    }

    fun loadMetPage(style: WallpaperStyle, query: String): MetPage {
        metPages[style]?.takeIf { it.query == query }?.let { return it }
        val page = try {
            val file = dir?.let { File(it, "met_${style.name.lowercase()}.json") }
            val root = file?.takeIf { it.isFile }?.readText()?.let(::JSONObject)
            if (root == null || root.optString("query") != query) null else {
                val ids = root.optJSONArray("ids") ?: JSONArray()
                MetPage(query, List(minOf(ids.length(), WallpaperLimits.MAX_MET_PAGE)) { ids.optLong(it) }
                    .filter { it > 0L }, root.optInt("nextOffset").coerceIn(0, WallpaperLimits.MAX_MET_OFFSET - 1))
            }
        } catch (_: Exception) {
            null
        }
        return (page ?: MetPage(query)).also { metPages[style] = it }
    }

    fun saveMetPage(style: WallpaperStyle, page: MetPage) {
        metPages[style] = page
        val file = dir?.let { File(it, "met_${style.name.lowercase()}.json") } ?: return
        try {
            val root = JSONObject().put("query", page.query).put("ids", JSONArray(page.ids))
                .put("nextOffset", page.nextOffset)
            writeFileAtomically(file, root.toString().toByteArray())
        } catch (_: Exception) {
            // Keep the cursor in memory if the disk is unavailable.
        }
    }

    private fun poolFile(source: WallpaperSource, style: WallpaperStyle): File? {
        val root = dir ?: return null
        val prefix = if (source == WallpaperSource.OPENVERSE) "pool" else "pool_${source.name.lowercase()}"
        return File(root, "${prefix}_${style.name.lowercase()}.json")
    }

    private fun parseCredit(obj: JSONObject): WallpaperCredit? {
        val source = obj.optString("source").takeIf { it.isNotEmpty() }
            ?.let { name -> WallpaperSource.entries.firstOrNull { it.name == name } }
            ?: return null
        val title = obj.optString("title", "")
        return WallpaperCredit(
            title = title,
            creator = obj.nullableString("creator"),
            license = obj.nullableString("license").let {
                if (source == WallpaperSource.OPENVERSE) WallpaperParsing.openverseLicense(it, url = obj.nullableString("licenseUrl")) else it
            },
            licenseUrl = obj.nullableString("licenseUrl"),
            pageUrl = obj.nullableString("pageUrl"),
            source = source,
        )
    }

    private fun JSONObject.nullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key) else null

    private fun parseStrings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val result = mutableListOf<String>()
        for (index in 0 until array.length()) {
            val value = array.optString(index, "")
            if (value.isNotEmpty()) result += value
        }
        return result
    }
}

package app.sliver.launcher.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import app.sliver.core.wallpaper.WallpaperLimits
import java.io.ByteArrayOutputStream

data class FolderItem(val key: String, val name: String, val open: () -> ByteArray?)

/** Reads the images in a persisted document tree URI. */
fun interface WallpaperFolder {
    /** Returns null when the tree is missing or not accessible. */
    fun list(treeUri: String): List<FolderItem>?
}

class DocumentFolderReader(
    private val resolver: ContentResolver,
    private val maxBytes: Int = WallpaperLimits.MAX_IMAGE_BYTES.toInt(),
) : WallpaperFolder {
    override fun list(treeUri: String): List<FolderItem>? {
        val tree = try {
            Uri.parse(treeUri)
        } catch (_: Exception) {
            return null
        }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(tree)
        } catch (_: Exception) {
            return null
        } ?: return null
        val children = try {
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        } catch (_: Exception) {
            return null
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val items = mutableListOf<FolderItem>()
        try {
            val cursor = resolver.query(children, projection, null, null, null) ?: return null
            cursor.use {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    val name = it.getString(1) ?: id
                    val mime = it.getString(2) ?: continue
                    if (!mime.startsWith("image/")) continue
                    val document = try {
                        DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    } catch (_: Exception) {
                        continue
                    }
                    items += FolderItem(document.toString(), name) { read(document) }
                }
            }
        } catch (_: Exception) {
            return null
        }
        return items
    }

    private fun read(uri: Uri): ByteArray? {
        return try {
            val input = resolver.openInputStream(uri) ?: return null
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) return null
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }
}

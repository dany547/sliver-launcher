package app.sliver.launcher.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Writes bytes through a unique temp sibling and an atomic rename, keeping the old file on failure. */
internal fun writeFileAtomically(target: File, bytes: ByteArray) {
    try {
        val dir = target.absoluteFile.parentFile ?: return
        if (!dir.exists() && !dir.mkdirs()) return
        val temp = File.createTempFile(target.name, ".tmp", dir)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    } catch (_: Exception) {
        // A full or read-only disk keeps the in-memory state.
    }
}

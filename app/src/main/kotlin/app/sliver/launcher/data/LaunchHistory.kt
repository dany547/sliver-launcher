package app.sliver.launcher.data

import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppKey
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

open class LaunchHistory(
    private val file: File? = null,
    scope: CoroutineScope? = null,
    hidden: StateFlow<LauncherConfig?>? = null,
) {
    companion object {
        const val MAX = 20
        const val FILE_NAME = "launch_history.dat"
        private const val MAX_FILE_BYTES = 64L * 1024L
    }

    private val state = MutableStateFlow<List<AppKey>>(emptyList())
    private val stateLock = Any()
    private val writeLock = Any()
    private val pending = ArrayList<AppKey>()
    private var loaded = false

    @Volatile
    private var hiddenKeys: Set<AppKey> = emptySet()

    private val worker: CoroutineScope? =
        scope ?: if (file != null || hidden != null) CoroutineScope(SupervisorJob() + Dispatchers.IO) else null

    open val recent: StateFlow<List<AppKey>> = state.asStateFlow()

    init {
        hiddenKeys = hidden?.value?.hidden?.apps.orEmpty()
        if (file == null) {
            loaded = true
        } else if (worker != null) {
            worker.launch(Dispatchers.IO) {
                val raw = readFile()
                val shouldWrite: Boolean
                synchronized(stateLock) {
                    loaded = true
                    val filtered = raw.filterNot { it in hiddenKeys }
                    val merged = (pending + filtered).distinct().take(MAX)
                    pending.clear()
                    state.value = merged
                    shouldWrite = merged != raw
                }
                if (shouldWrite) persist()
            }
        }
        if (hidden != null && worker != null) {
            worker.launch(Dispatchers.IO) {
                hidden.map { it?.hidden?.apps.orEmpty() }.distinctUntilChanged().collect { keys ->
                    val changed = synchronized(stateLock) {
                        hiddenKeys = keys
                        pending.removeAll { it in keys }
                        val filtered = state.value.filterNot { it in keys }
                        if (filtered != state.value) {
                            state.value = filtered
                            true
                        } else false
                    }
                    if (changed) persist()
                }
            }
        }
    }

    open fun record(key: AppKey) {
        synchronized(stateLock) {
            if (key in hiddenKeys) return
            if (!loaded) {
                pending.remove(key)
                pending.add(0, key)
                if (pending.size > MAX) pending.removeAt(pending.lastIndex)
            }
            state.value = (listOf(key) + state.value.filterNot { it == key }).take(MAX)
        }
        persist()
    }

    private fun persist() {
        val target = file ?: return
        val worker = worker ?: return
        worker.launch(Dispatchers.IO) {
            synchronized(writeLock) {
                val snapshot = synchronized(stateLock) { if (loaded) state.value else null }
                    ?: return@launch
                val text = snapshot.joinToString("\n") { encode(it) }
                writeFileAtomically(target, text.toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun readFile(): List<AppKey> {
        val source = file ?: return emptyList()
        if (!source.isFile || source.length() > MAX_FILE_BYTES) return emptyList()
        return try {
            val keys = ArrayList<AppKey>()
            for (line in source.readText(Charsets.UTF_8).lineSequence()) {
                if (line.isBlank()) continue
                val key = decode(line) ?: return emptyList()
                if (key !in keys) keys.add(key)
                if (keys.size == MAX) break
            }
            keys
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encode(key: AppKey): String {
        val encoder = Base64.getEncoder()
        val pkg = encoder.encodeToString(key.packageName.toByteArray(Charsets.UTF_8))
        val cls = encoder.encodeToString(key.className.toByteArray(Charsets.UTF_8))
        return "$pkg\t$cls\t${key.userSerial}"
    }

    private fun decode(line: String): AppKey? {
        val parts = line.split('\t')
        if (parts.size != 3) return null
        val decoder = Base64.getDecoder()
        val pkg = String(decoder.decode(parts[0]), Charsets.UTF_8)
        val cls = String(decoder.decode(parts[1]), Charsets.UTF_8)
        val serial = parts[2].toLongOrNull() ?: return null
        if (pkg.isEmpty() || cls.isEmpty()) return null
        return AppKey(pkg, cls, serial)
    }
}

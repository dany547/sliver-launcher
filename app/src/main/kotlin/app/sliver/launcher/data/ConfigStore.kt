package app.sliver.launcher.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import app.sliver.core.config.ConfigCodec
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.normalized
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private object ConfigSerializer : Serializer<LauncherConfig> {
    override val defaultValue = LauncherConfig()

    override suspend fun readFrom(input: InputStream): LauncherConfig =
        ConfigCodec.decode(input.readBytes().decodeToString())
            ?: throw CorruptionException("The configuration file is not readable.")

    override suspend fun writeTo(t: LauncherConfig, output: OutputStream) {
        output.write(ConfigCodec.encode(t).encodeToByteArray())
    }
}

class ConfigStore(file: File, private val scope: CoroutineScope) {
    private val store = DataStoreFactory.create(
        serializer = ConfigSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { LauncherConfig() },
        scope = scope,
        produceFile = { file },
    )

    /** Null until the file has been read, so nothing is drawn with the wrong style. */
    val config: StateFlow<LauncherConfig?> = store.data
        .catch { error -> if (error is IOException) emit(LauncherConfig()) else throw error }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Atomic read-modify-write. */
    suspend fun update(transform: (LauncherConfig) -> LauncherConfig) {
        try {
            store.updateData { transform(it).normalized() }
        } catch (_: IOException) {
            // A full or read-only disk keeps the previous configuration.
        }
    }

    fun edit(transform: (LauncherConfig) -> LauncherConfig) {
        scope.launch { update(transform) }
    }
}

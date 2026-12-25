package app.sliver.launcher.data

import android.content.Context
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.WallpaperSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class WallpaperCredit(
    val title: String,
    val creator: String?,
    val license: String?,
    val licenseUrl: String?,
    val pageUrl: String?,
    val source: WallpaperSource,
)

enum class WallpaperError { NO_NETWORK, WAITING_FOR_WIFI, NOTHING_FOUND, NO_FOLDER, LIMIT_REACHED, FAILED }

/** [changedAt] is the wall-clock time of the last successful change; [error] is about the last attempt. */
data class WallpaperState(
    val working: Boolean = false,
    val credit: WallpaperCredit? = null,
    val changedAt: Long? = null,
    val error: WallpaperError? = null,
)

open class WallpaperChanger(
    context: Context? = null,
    deps: WallpaperDeps? = null,
    configSupplier: (() -> LauncherConfig?)? = null,
) {
    private val engine = context?.let {
        WallpaperEngine(it.applicationContext, deps ?: WallpaperDeps.system(it), configSupplier)
    }
    private val fallback = MutableStateFlow(WallpaperState())

    open val state: StateFlow<WallpaperState> = engine?.state ?: fallback

    /** Changes the wallpaper now, at the user's request. Returns at once; progress is in [state]. */
    open fun next() {
        engine?.next()
    }

    /** Called when the stored config changes; schedules the daily job and starts a debounced change. */
    open fun onConfigChanged(config: LauncherConfig) {
        engine?.onConfigChanged(config)
    }

    /** Runs the daily change when due, including a settings change still pending today. */
    open fun runScheduled(onFinished: () -> Unit) {
        if (startScheduled(false) { onFinished() } == null) onFinished()
    }

    internal fun startScheduled(pendingOnly: Boolean, onFinished: (retry: Boolean) -> Unit): Job? =
        engine?.runScheduled(pendingOnly, onFinished)
}

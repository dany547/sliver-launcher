package app.sliver.launcher.data

import android.content.Intent
import app.sliver.core.config.LauncherConfig
import kotlinx.coroutines.flow.StateFlow

data class UpdateInfo(val versionName: String, val notes: String, val sizeBytes: Long, val pageUrl: String)

enum class UpdatePhase { IDLE, CHECKING, DOWNLOADING, INSTALLING }
enum class UpdateError { NO_NETWORK, LIMIT_REACHED, BAD_RELEASE, VERIFY_FAILED, NOT_ALLOWED, INSTALL_FAILED, FAILED }

/** available is null when up to date or never checked; checkedAt is the last successful check; progress is 0..1 while downloading. */
data class UpdateState(val phase: UpdatePhase = UpdatePhase.IDLE, val available: UpdateInfo? = null,
    val progress: Float? = null, val checkedAt: Long? = null, val error: UpdateError? = null,
    /** Android's own confirmation, to be started by the visible activity, then confirmationShown(). */
    val confirmation: Intent? = null)

interface Updater {
    val state: StateFlow<UpdateState>
    fun check()                       // user asked; works in every mode; returns at once
    fun install()                     // user asked; downloads, verifies, installs state.available; returns at once
    fun canInstall(): Boolean         // PackageManager.canRequestPackageInstalls()
    fun confirmationShown()           // clears state.confirmation
    fun onConfigChanged(config: LauncherConfig)
}


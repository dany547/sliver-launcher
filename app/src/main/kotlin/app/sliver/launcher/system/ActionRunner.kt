package app.sliver.launcher.system

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.annotation.MainThread
import app.sliver.core.gesture.Action
import app.sliver.core.model.AppKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@MainThread
class ActionRunner(context: Context) : AutoCloseable {
    sealed interface Result {
        data object Done : Result
        data class Navigate(val action: Action) : Result
        data object NeedsLockService : Result
        data object Failed : Result
    }

    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val torchState = MutableStateFlow<Boolean?>(null)
    private var torch: TorchObservation? = null
    private var closed = false

    /** Null until Android reports a torch, or while it is unavailable. */
    val torchEnabled = torchState.asStateFlow()

    fun start(observeTorch: Boolean) {
        if (observeTorch) ensureTorchObservation() else stop()
    }

    fun stop() {
        val current = torch ?: return
        torch = null
        current.lookup?.cancel()
        if (current.registered) attempt { current.camera.unregisterTorchCallback(current) }
        torchState.value = null
    }

    private fun ensureTorchObservation(): TorchObservation? {
        if (closed) return null
        torch?.let { return it }
        val camera = attempt { context.getSystemService(CameraManager::class.java) } ?: return null
        val current = TorchObservation(camera)
        torch = current
        current.lookup = scope.launch {
            current.id = withContext(Dispatchers.IO) { attempt { camera.flashCameraId() } }
            if (torch !== current) return@launch
            current.registered = current.id != null && attempt {
                camera.registerTorchCallback(current, Handler(Looper.getMainLooper()))
                true
            } == true
            if (!current.registered) current.update(null)
        }
        return current
    }

    private inner class TorchObservation(val camera: CameraManager) : CameraManager.TorchCallback() {
        var lookup: Job? = null
        var id: String? = null
        var registered = false
        var waitingForState = true
        var togglePending = false

        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torch === this && cameraId == id) update(enabled)
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (torch === this && cameraId == id) update(null)
        }

        fun update(enabled: Boolean?) {
            waitingForState = false
            torchState.value = enabled
            val shouldToggle = togglePending
            togglePending = false
            if (shouldToggle && enabled != null) attempt { toggle(enabled) }
        }

        fun toggle(enabled: Boolean) = camera.setTorchMode(checkNotNull(id), !enabled)
    }

    private fun toggleFlashlight(): Result {
        val current = ensureTorchObservation() ?: return Result.Failed
        val enabled = torchEnabled.value
        if (enabled != null) {
            current.toggle(enabled)
        } else if (current.waitingForState) {
            // `run` is synchronous; accept the toggle and apply it once we know the state.
            current.togglePending = !current.togglePending
        } else {
            return Result.Failed
        }
        return Result.Done
    }

    fun run(action: Action): Result = attempt {
        when (action) {
            Action.None -> Result.Done
            Action.OpenDrawer, Action.OpenSearch, Action.OpenHiddenDrawer, Action.OpenSettings -> Result.Navigate(action)
            Action.LockScreen -> when (LockService.lockScreen()) {
                null -> Result.NeedsLockService
                true -> Result.Done
                false -> Result.Failed
            }
            Action.OpenNotifications -> {
                if (attempt { LockService.openNotifications() } == true || attempt { expandStatusBar() } == true) Result.Done
                else if (LockService.isConnected) Result.Failed else Result.NeedsLockService
            }
            Action.OpenClockApp -> {
                context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Result.Done
            }
            Action.OpenCalendar -> openCalendar()
            Action.ToggleFlashlight -> toggleFlashlight()
            is Action.LaunchApp -> launchApp(action.key)
        }
    } ?: Result.Failed

    private fun openCalendar(): Result {
        val data = CalendarContract.CONTENT_URI.buildUpon()
            .appendPath("time")
            .appendPath(System.currentTimeMillis().toString())
            .build()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            startCalendarFallback()
        } catch (_: SecurityException) {
            startCalendarFallback()
        }
        return Result.Done
    }

    private fun startCalendarFallback() {
        val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun launchApp(key: AppKey): Result {
        val user = context.getSystemService(UserManager::class.java)?.getUserForSerialNumber(key.userSerial)
            ?: return Result.Failed
        val launcher = context.getSystemService(LauncherApps::class.java) ?: return Result.Failed
        launcher.startMainActivity(ComponentName(key.packageName, key.className), user, null, null)
        return Result.Done
    }

    private fun expandStatusBar(): Boolean {
        val statusBar = context.getSystemService("statusbar") ?: return false
        // The EXPAND_STATUS_BAR API is non-SDK and can be unavailable on some devices.
        statusBar.javaClass.getMethod("expandNotificationsPanel").invoke(statusBar)
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
        scope.cancel()
    }
}

private fun CameraManager.flashCameraId(): String? {
    var fallback: String? = null
    for (id in cameraIdList) {
        val info = attempt { getCameraCharacteristics(id) } ?: continue
        if (info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) continue
        if (info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) return id
        if (fallback == null) fallback = id
    }
    return fallback
}

private inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (_: Exception) {
    null
}

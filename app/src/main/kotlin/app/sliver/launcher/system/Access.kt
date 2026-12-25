package app.sliver.launcher.system

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

fun isDefaultHome(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 29) {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) return roles.isRoleHeld(RoleManager.ROLE_HOME)
    }
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName == context.packageName
}

fun isLockServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    val service = ComponentName(context, LockService::class.java)
    return enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == service }
}

fun isNotificationAccessEnabled(context: Context): Boolean =
    context.getSystemService(NotificationManager::class.java)
        ?.isNotificationListenerAccessGranted(ComponentName(context, NotificationDots::class.java)) == true

internal fun Context.launchNotificationAccessSettings() {
    if (Build.VERSION.SDK_INT >= 30) {
        val component = ComponentName(this, NotificationDots::class.java).flattenToString()
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        try {
            startActivity(detail)
            return
        } catch (_: ActivityNotFoundException) {
            // Some devices provide only the list.
        } catch (_: SecurityException) {
            // The detail activity may not be launchable by this app.
        }
    }
    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

/** Re-read every time the screen resumes, because the value is changed in system settings. */
@Composable
fun rememberOnResume(read: (Context) -> Boolean): Boolean {
    val context = LocalContext.current
    var value by remember { mutableStateOf(read(context)) }
    LifecycleResumeEffect(context) {
        value = read(context)
        onPauseOrDispose {}
    }
    return value
}

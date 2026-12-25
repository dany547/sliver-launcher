package app.sliver.launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.ContextCompat
import app.sliver.core.model.AppCategory
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

interface AppSource {
    val apps: Flow<List<AppEntry>>
}

class AppRepository(context: Context) : AppSource {
    private val context = context.applicationContext
    private val launcher = this.context.getSystemService(LauncherApps::class.java)
    private val users = this.context.getSystemService(UserManager::class.java)

    override val apps = callbackFlow {
        fun refresh() { trySend(Unit) }
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(packageName: String, user: UserHandle) = refresh()
            override fun onPackageRemoved(packageName: String, user: UserHandle) = refresh()
            override fun onPackageChanged(packageName: String, user: UserHandle) = refresh()
            override fun onPackagesAvailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
            override fun onPackagesUnavailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val profiles = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
            // App labels follow the system language.
            addAction(Intent.ACTION_LOCALE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, profiles, ContextCompat.RECEIVER_NOT_EXPORTED)
        launcher?.registerCallback(callback, Handler(Looper.getMainLooper()))
        refresh()
        awaitClose {
            launcher?.unregisterCallback(callback)
            context.unregisterReceiver(receiver)
        }
    }.conflate().map { withContext(Dispatchers.IO) { snapshot() } }

    private fun snapshot(): List<AppEntry> {
        val launcher = launcher ?: return emptyList()
        val users = users ?: return emptyList()
        return launcher.profiles.flatMap { user ->
            val serial = users.getSerialNumberForUser(user)
            if (serial < 0 || users.isQuietModeEnabled(user)) return@flatMap emptyList()
            val activities = try {
                launcher.getActivityList(null, user)
            } catch (_: SecurityException) {
                // The profile can be removed between enumeration and lookup.
                emptyList()
            }
            activities.mapNotNull { activity ->
                val name = activity.componentName
                if (name.packageName == context.packageName) null else AppEntry(
                    AppKey(name.packageName, name.className, serial),
                    activity.label.toString(),
                    activity.firstInstallTime,
                    categoryOf(activity.applicationInfo.category),
                )
            }
        }
    }

    private fun categoryOf(category: Int): AppCategory = when (category) {
        ApplicationInfo.CATEGORY_GAME -> AppCategory.GAMES
        ApplicationInfo.CATEGORY_AUDIO -> AppCategory.AUDIO
        ApplicationInfo.CATEGORY_VIDEO -> AppCategory.VIDEO
        ApplicationInfo.CATEGORY_IMAGE -> AppCategory.IMAGES
        ApplicationInfo.CATEGORY_SOCIAL -> AppCategory.SOCIAL
        ApplicationInfo.CATEGORY_NEWS -> AppCategory.NEWS
        ApplicationInfo.CATEGORY_MAPS -> AppCategory.MAPS
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> AppCategory.PRODUCTIVITY
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> AppCategory.ACCESSIBILITY
        else -> AppCategory.OTHER
    }
}

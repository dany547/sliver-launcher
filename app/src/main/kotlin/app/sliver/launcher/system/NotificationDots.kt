package app.sliver.launcher.system

import android.app.Notification
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class NotificationDots : NotificationListenerService() {
    companion object {
        private val lock = Any()
        private var activeInstance: NotificationDots? = null
        private val state = MutableStateFlow<Set<Pair<String, Long>>>(emptySet())
        val apps: StateFlow<Set<Pair<String, Long>>> = state.asStateFlow()
    }

    private val active = mutableMapOf<Pair<String, Long>, MutableSet<String>>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        val current = try {
            activeNotifications
        } catch (_: Exception) {
            null
        }
        synchronized(lock) {
            active.clear()
            current?.forEach { sbn -> track(sbn) }
            activeInstance = this
            publish()
        }
    }

    override fun onListenerDisconnected() {
        disconnect()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() = synchronized(lock) {
        active.clear()
        if (activeInstance === this) {
            activeInstance = null
            state.value = emptySet()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) synchronized(lock) {
            if (activeInstance !== this) return
            applyPosted(sbn)
            publish()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) synchronized(lock) {
            if (activeInstance !== this) return
            remove(sbn)
            publish()
        }
    }

    private fun track(sbn: StatusBarNotification) {
        val app = appOf(sbn) ?: return
        if (ignored(sbn)) return
        active.getOrPut(app) { mutableSetOf() }.add(notificationKey(sbn))
    }

    private fun applyPosted(sbn: StatusBarNotification) {
        val app = appOf(sbn) ?: return
        val key = notificationKey(sbn)
        if (ignored(sbn)) {
            active[app]?.remove(key)
            if (active[app]?.isEmpty() == true) active.remove(app)
            return
        }
        active.getOrPut(app) { mutableSetOf() }.add(key)
    }

    private fun remove(sbn: StatusBarNotification) {
        val app = appOf(sbn) ?: return
        val key = notificationKey(sbn)
        val keys = active[app] ?: return
        keys.remove(key)
        if (keys.isEmpty()) active.remove(app)
    }

    private fun ignored(sbn: StatusBarNotification): Boolean {
        val flags = sbn.notification?.flags ?: 0
        return flags and Notification.FLAG_ONGOING_EVENT != 0 ||
            flags and Notification.FLAG_GROUP_SUMMARY != 0
    }

    private fun appOf(sbn: StatusBarNotification): Pair<String, Long>? {
        val pkg = sbn.packageName ?: return null
        val user = sbn.user ?: return null
        val serial = try {
            getSystemService(UserManager::class.java)?.getSerialNumberForUser(user)?.takeIf { it >= 0L }
        } catch (_: Exception) {
            null
        } ?: return null
        return pkg to serial
    }

    private fun notificationKey(sbn: StatusBarNotification): String =
        sbn.key ?: "${sbn.id}:${sbn.postTime}"

    private fun publish() {
        state.value = active.keys.toSet()
    }
}

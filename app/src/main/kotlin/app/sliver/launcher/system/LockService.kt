package app.sliver.launcher.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

class LockService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (connected === this) connected = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        private var connected: LockService? = null
        internal val isConnected: Boolean get() = connected != null

        /** Null means the service is not connected; false means Android rejected the action. */
        fun lockScreen(): Boolean? = connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

        fun openNotifications(): Boolean = connected?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true
    }
}

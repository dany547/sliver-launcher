package app.sliver.launcher

import android.app.Activity
import android.app.Instrumentation
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.service.notification.StatusBarNotification
import app.sliver.launcher.system.NotificationDots
import app.sliver.launcher.system.isNotificationAccessEnabled
import app.sliver.launcher.system.launchNotificationAccessSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInstrumentation
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SystemFixesTest {
    private fun notification(pkg: String): StatusBarNotification =
        StatusBarNotification(pkg, pkg, 1, null, 0, 0, 0, Notification(), Process.myUserHandle(), 0L)

    @Test fun obsoleteListenerCannotPublishOrClearTheCurrentListenersDots() {
        val first = Robolectric.buildService(NotificationDots::class.java).create()
        val second = Robolectric.buildService(NotificationDots::class.java).create()
        val old = first.get()
        val current = second.get()
        try {
            old.onListenerConnected()
            old.onNotificationPosted(notification("old"))
            current.onListenerConnected()
            current.onNotificationPosted(notification("current"), null)
            val expected = setOf("current" to 0L)
            assertEquals(expected, NotificationDots.apps.value)

            old.onNotificationPosted(notification("obsolete"))
            old.onListenerDisconnected()
            first.destroy()
            assertEquals(expected, NotificationDots.apps.value)

            current.onNotificationRemoved(notification("current"), null, 0)
            assertEquals(emptySet<Pair<String, Long>>(), NotificationDots.apps.value)
            current.onNotificationPosted(notification("current"))
            current.onListenerDisconnected()
            assertEquals(emptySet<Pair<String, Long>>(), NotificationDots.apps.value)
        } finally {
            second.destroy()
        }
    }

    @Test fun notificationsWithUnknownUserSerialAreIgnored() {
        val users = sliver().getSystemService(UserManager::class.java)!!
        val controller = Robolectric.buildService(NotificationDots::class.java).create()
        try {
            val listener = controller.get()
            listener.onListenerConnected()
            shadowOf(users).setSerialNumberForUser(Process.myUserHandle(), -1L)
            listener.onNotificationPosted(notification("removed.profile"))
            assertEquals(emptySet<Pair<String, Long>>(), NotificationDots.apps.value)
        } finally {
            controller.destroy()
        }
    }

    @Test fun notificationAccessRequiresTheExactListenerGrant() {
        val context = sliver()
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java)!!)
        val dots = ComponentName(context, NotificationDots::class.java)
        manager.setNotificationListenerAccessGranted(ComponentName(context.packageName, "OtherListener"), true)
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", dots.flattenToString())
        assertFalse(isNotificationAccessEnabled(context))
        manager.setNotificationListenerAccessGranted(dots, true)
        assertTrue(isNotificationAccessEnabled(context))
        manager.setNotificationListenerAccessGranted(dots, false)
        assertFalse(isNotificationAccessEnabled(context))
    }

    @Test fun notificationAccessOpensOurListenerDetail() {
        startHome().use { controller ->
            val activity = controller.get()
            activity.openNotificationAccess()
            val intent = shadowOf(activity).nextStartedActivity
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, intent?.action)
            assertEquals(ComponentName(activity, NotificationDots::class.java).flattenToString(),
                intent?.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME))
        }
    }

    @Test
    @Config(sdk = [29])
    fun olderAndroidOpensTheNotificationAccessList() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.launchNotificationAccessSettings()
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        }
    }

    @Test
    @Config(shadows = [DeniedNotificationDetail::class])
    fun deniedNotificationDetailFallsBackToTheList() = assertNotificationAccessList()

    private fun assertNotificationAccessList() {
        startHome().use { controller ->
            val activity = controller.get()
            val before = ShadowToast.shownToastCount()
            activity.openNotificationAccess()
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
            assertEquals(before, ShadowToast.shownToastCount())
        }
    }

    @Test
    @Config(shadows = [DeniedSettingsLaunch::class])
    fun deniedSystemSettingsAndHomeChooserShowAnErrorInsteadOfCrashing() {
        startHome().use { controller ->
            val activity = controller.get()
            val expected = activity.getString(R.string.settings_unavailable)
            val before = ShadowToast.shownToastCount()
            activity.openAccessibilitySettings()
            assertEquals(before + 1, ShadowToast.shownToastCount())
            assertEquals(expected, ShadowToast.getTextOfLatestToast())
            activity.chooseHomeApp()
            assertEquals(before + 2, ShadowToast.shownToastCount())
            assertEquals(expected, ShadowToast.getTextOfLatestToast())
            activity.openNotificationAccess()
            assertEquals(before + 3, ShadowToast.shownToastCount())
            assertEquals(expected, ShadowToast.getTextOfLatestToast())
        }
    }

    @Implements(Instrumentation::class)
    class DeniedNotificationDetail : ShadowInstrumentation() {
        @Implementation
        override fun execStartActivity(
            who: Context, contextThread: IBinder?, token: IBinder?, target: Activity?,
            intent: Intent, requestCode: Int, options: Bundle?,
        ): Instrumentation.ActivityResult? {
            if (intent.action == Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS) {
                throw SecurityException("Notification detail launch denied")
            }
            return super.execStartActivity(who, contextThread, token, target, intent, requestCode, options)
        }
    }

    @Implements(Instrumentation::class)
    class DeniedSettingsLaunch : ShadowInstrumentation() {
        @Implementation
        override fun execStartActivity(
            who: Context, contextThread: IBinder?, token: IBinder?, target: Activity?,
            intent: Intent, requestCode: Int, options: Bundle?,
        ): Instrumentation.ActivityResult? = throw SecurityException("Settings launch denied")
    }
}

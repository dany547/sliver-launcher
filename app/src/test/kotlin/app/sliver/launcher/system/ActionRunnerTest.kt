package app.sliver.launcher.system

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import android.provider.AlarmClock
import app.sliver.core.gesture.Action
import app.sliver.core.model.AppKey
import app.sliver.launcher.system.ActionRunner.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ActionRunnerTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun navigationActionsAreReturnedToTheUiAndNoneIsANoop() {
        ActionRunner(app).use { runner ->
            for (action in listOf(Action.OpenDrawer, Action.OpenSearch, Action.OpenHiddenDrawer, Action.OpenSettings)) {
                assertEquals(Result.Navigate(action), runner.run(action))
            }
            assertEquals(Result.Done, runner.run(Action.None))
            assertEquals(Result.NeedsLockService, runner.run(Action.LockScreen))
        }
    }

    @Test fun opensClockAndDoesNotCrashWithoutAClockApp() {
        val context = TestContext(app)
        ActionRunner(context).use { runner ->
            assertEquals(Result.Done, runner.run(Action.OpenClockApp))
            assertEquals(AlarmClock.ACTION_SHOW_ALARMS, context.started?.action)
            context.rejectActivities = true
            assertEquals(Result.Failed, runner.run(Action.OpenClockApp))
        }
    }

    @Test fun opensCalendarAtTheCurrentTime() {
        val context = TestContext(app)
        ActionRunner(context).use { runner ->
            assertEquals(Result.Done, runner.run(Action.OpenCalendar))
            val intent = context.started!!
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertTrue(intent.data.toString().startsWith("content://com.android.calendar/time/"))
            assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        }
    }

    @Test fun fallsBackToTheCalendarAppWhenOpeningTheEventFails() {
        for (security in listOf(false, true)) {
            val context = TestContext(app).apply {
                rejectPrimary = true
                rejectPrimarySecurity = security
            }
            ActionRunner(context).use { runner ->
                assertEquals(Result.Done, runner.run(Action.OpenCalendar))
                assertEquals(2, context.intents.size)
                assertEquals(Intent.ACTION_VIEW, context.intents[0].action)
                val fallback = context.started!!
                assertEquals(Intent.ACTION_MAIN, fallback.action)
                assertEquals(Intent.ACTION_MAIN, fallback.selector?.action)
                assertTrue(fallback.selector?.categories?.contains(Intent.CATEGORY_APP_CALENDAR) == true)
                assertTrue(fallback.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
            }
        }
    }

    @Test fun notificationsTryTheStatusBarAndHandleUnavailableOrDeniedFallback() {
        val context = TestContext(app)
        ActionRunner(context).use { runner ->
            assertEquals(Result.NeedsLockService, runner.run(Action.OpenNotifications))
            val statusBar = FakeStatusBar()
            context.statusBar = statusBar
            assertEquals(Result.Done, runner.run(Action.OpenNotifications))
            assertTrue(statusBar.expanded)
            statusBar.denied = true
            assertEquals(Result.NeedsLockService, runner.run(Action.OpenNotifications))
        }
    }

    @Test fun noTorchAndMissingUserAreFailures() {
        ActionRunner(TestContext(app)).use { runner ->
            assertNull(runner.torchEnabled.value)
            assertEquals(Result.Failed, runner.run(Action.ToggleFlashlight))
            assertEquals(Result.Failed, runner.run(Action.LaunchApp(AppKey("missing.app", "missing.app.Main", -123))))
        }
    }

    @Test fun torchObservationIsLazyRestartableAndTogglesOnDemand() {
        val camera = app.getSystemService(CameraManager::class.java)!!
        val cameraShadow = Shadow.extract<ShadowCameraManager>(camera)
        val info = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(info).set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        cameraShadow.addCamera("0", info)
        val context = TestContext(app).apply { this.camera = camera }

        ActionRunner(context).use { runner ->
            runner.start(false)
            assertEquals(0, context.cameraLookups)
            runner.start(true)
            runner.start(true)
            assertEquals(1, context.cameraLookups)
            awaitTorchSignal { camera.setTorchMode("0", false); runner.torchEnabled.value == false }
            assertEquals(Result.Done, runner.run(Action.ToggleFlashlight))
            assertTrue(cameraShadow.getTorchMode("0"))

            runner.stop()
            runner.stop()
            camera.setTorchMode("0", false)
            assertNull(runner.torchEnabled.value)

            assertEquals(Result.Done, runner.run(Action.ToggleFlashlight))
            awaitTorchSignal { camera.setTorchMode("0", false); cameraShadow.getTorchMode("0") }
            assertEquals(2, context.cameraLookups)
            runner.close()
            runner.start(true)
            camera.setTorchMode("0", false)
            assertEquals(Result.Failed, runner.run(Action.ToggleFlashlight))
            assertNull(runner.torchEnabled.value)
            assertEquals(2, context.cameraLookups)
        }
    }

    private fun awaitTorchSignal(received: () -> Boolean) {
        // Robolectric's CameraManager shadow sends callbacks only on a mode change.
        val end = System.nanoTime() + 5_000_000_000L
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (received()) return
            Thread.sleep(5)
        } while (System.nanoTime() < end)
        error("No torch callback after camera lookup")
    }

    @Test fun mergedManifestHasNoProhibitedPermissions() {
        @Suppress("DEPRECATION")
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
        assertTrue(Manifest.permission.EXPAND_STATUS_BAR in permissions)
        assertTrue(Manifest.permission.INTERNET in permissions)
        assertTrue(Manifest.permission.SET_WALLPAPER in permissions)
        assertTrue(Manifest.permission.ACCESS_NETWORK_STATE in permissions)
        assertEquals(setOf(Manifest.permission.REQUEST_INSTALL_PACKAGES,
            Manifest.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION),
            permissions.filter { "INSTALL" in it || it.startsWith("android.permission.UPDATE_PACKAGES") }.toSet())
        assertFalse(Manifest.permission.RECEIVE_BOOT_COMPLETED in permissions)
        assertFalse(Manifest.permission.CAMERA in permissions)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in permissions)
        assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in permissions)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in permissions)
        assertFalse(Manifest.permission.QUERY_ALL_PACKAGES in permissions)
    }

    class FakeStatusBar {
        var expanded = false
        var denied = false
        fun expandNotificationsPanel() {
            if (denied) throw SecurityException()
            expanded = true
        }
    }

    private class TestContext(base: Context) : ContextWrapper(base) {
        var started: Intent? = null
        val intents = mutableListOf<Intent>()
        var rejectActivities = false
        var rejectPrimary = false
        var rejectPrimarySecurity = false
        var statusBar: FakeStatusBar? = null
        var camera: CameraManager? = null
        var cameraLookups = 0

        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = when (name) {
            "statusbar" -> statusBar
            Context.CAMERA_SERVICE -> {
                cameraLookups++
                camera
            }
            else -> super.getSystemService(name)
        }

        override fun startActivity(intent: Intent) {
            if (rejectActivities) throw ActivityNotFoundException()
            if (rejectPrimary && intents.isEmpty()) {
                intents += intent
                if (rejectPrimarySecurity) throw SecurityException() else throw ActivityNotFoundException()
            }
            intents += intent
            started = intent
        }
    }
}

package app.sliver.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.launcher.system.ActionRunner
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Notice
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.Screen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class AuthReviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val protected = LauncherConfig(hidden = HiddenConfig(requireAuth = true))
    private val homeIntent get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private val MainActivity.model get() = ViewModelProvider(this)[LauncherModel::class.java]
    private val MainActivity.secure get() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Before fun grantReceiverPermissionOnOlderSdk() {
        if (Build.VERSION.SDK_INT < 33) {
            // Robolectric doesn't grant the merged manifest's signature permission.
            shadowOf(sliver()).grantPermissions("${sliver().packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        }
    }

    @Test
    @Config(sdk = [29])
    fun homeCancelsCredentialRequestAndASecondRequestCanSucceed() {
        startHome(protected).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.secureKeyguard()
            activity.fire(Action.OpenHiddenDrawer)
            val cancelled = activity.credentialRequestCode()
            controller.pause().stop()
            controller.newIntent(homeIntent).restart().start().resume().visible()
            assertNull(activity.model.pending)

            activity.fire(Action.OpenHiddenDrawer)
            val retry = activity.credentialRequestCode()
            assertNotEquals(cancelled, retry)
            activity.acceptCredential(cancelled)
            assertEquals(Screen.HOME, activity.model.screen)
            assertFalse(activity.model.unlocked)
            assertNotNull(activity.model.pending)
            activity.acceptCredential(retry)
            assertEquals(Screen.HIDDEN, activity.model.screen)
            assertTrue(activity.secure)
        }
    }

    @Test
    @Config(sdk = [29])
    fun recentsReturnCanReplaceAnOrphanedCredentialRequest() {
        startHome(protected).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.secureKeyguard()
            activity.fire(Action.OpenSettings)
            activity.open(Route(Page.HIDDEN))
            val orphaned = activity.credentialRequestCode()

            controller.windowFocusChanged(false).pause().stop()
            controller.restart().start().resume().visible().windowFocusChanged(false)
            activity.open(Route(Page.HIDDEN))
            assertNull(shadowOf(activity).nextStartedActivityForResult)
            assertNotNull(activity.model.pending)

            controller.windowFocusChanged(true)
            activity.open(Route(Page.HIDDEN))
            val retry = activity.credentialRequestCode()
            assertNotEquals(orphaned, retry)
            activity.open(Route(Page.HIDDEN))
            assertNull(shadowOf(activity).nextStartedActivityForResult)

            activity.acceptCredential(orphaned)
            assertEquals(Page.MAIN, activity.model.routes.last().page)
            assertFalse(activity.model.unlocked)
            assertNotNull(activity.model.pending)
            activity.acceptCredential(retry)
            assertEquals(Page.HIDDEN, activity.model.routes.last().page)
            assertTrue(activity.model.unlocked)
            assertTrue(activity.secure)
        }
    }

    @Test
    @Config(sdk = [29])
    fun enablingAuthenticationRestoresHiddenSettingsAfterStop() {
        startHome().use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.secureKeyguard()
            activity.fire(Action.OpenSettings)
            activity.open(Route(Page.HIDDEN))
            activity.setRequireAuth(true)
            val credential = activity.credentialRequestCode()

            controller.pause().stop()
            assertEquals(Page.MAIN, activity.model.routes.last().page)
            assertFalse(activity.model.unlocked)
            activity.acceptCredential(credential)
            controller.restart().start().resume().visible()

            assertEquals(Screen.SETTINGS, activity.model.screen)
            assertEquals(listOf(Route(Page.MAIN), Route(Page.HIDDEN)), activity.model.routes)
            assertTrue(activity.model.unlocked)
            assertTrue(activity.secure)
            runBlocking {
                withTimeout(5_000) { sliver().configStore.config.first { it?.hidden?.requireAuth == true } }
            }
            activity.back()
            assertEquals(Page.MAIN, activity.model.routes.last().page)
            assertFalse(activity.model.unlocked)
        }
    }

    @Test
    @Config(sdk = [29])
    fun recreationKeepsPendingCredentialAndLandsOnHiddenSettings() {
        startHome(protected).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.secureKeyguard()
            activity.fire(Action.OpenSettings)
            activity.open(Route(Page.HIDDEN))
            val credential = activity.credentialRequestCode()

            controller.recreate()
            val recreated = controller.get()
            recreated.acceptCredential(credential)
            assertEquals(Screen.SETTINGS, recreated.model.screen)
            assertEquals(listOf(Route(Page.MAIN), Route(Page.HIDDEN)), recreated.model.routes)
            assertTrue(recreated.model.unlocked)
            assertTrue(recreated.secure)

            recreated.fire(Action.OpenSettings)
            assertEquals(listOf(Route(Page.MAIN)), recreated.model.routes)
            assertFalse(recreated.model.unlocked)
        }
    }

    @Test
    @Config(sdk = [29])
    fun processDeathDoesNotRestorePendingOrAcceptOldCredential() {
        val first = startHome(protected)
        val original = first.get()
        compose.awaitTag("home")
        original.secureKeyguard()
        original.fire(Action.OpenSettings)
        original.open(Route(Page.HIDDEN))
        val credential = original.credentialRequestCode()
        val saved = Bundle()
        first.pause().stop().saveInstanceState(saved).destroy()
        assertFalse(saved.containsKey("pending"))
        // Also ignore state left behind by a previous version of the launcher.
        saved.putString("pending", "SETTINGS_HIDDEN")

        Robolectric.buildActivity(MainActivity::class.java, homeIntent).setup(saved).use { controller ->
            val restored = controller.get()
            assertNull(restored.model.pending)
            restored.acceptCredential(credential)
            assertEquals(Screen.HOME, restored.model.screen)
            assertFalse(restored.model.unlocked)
            restored.secureKeyguard()
            restored.fire(Action.OpenSettings)
            restored.open(Route(Page.HIDDEN))
            val retry = restored.credentialRequestCode()
            restored.acceptCredential(retry)
            assertEquals(Page.HIDDEN, restored.model.routes.last().page)
        }
    }

    @Test
    @Config(sdk = [29])
    fun anUnlockResultCannotUnlockHome() {
        startHome(protected).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.secureKeyguard()
            activity.fire(Action.OpenSettings)
            activity.open(Route(Page.ZONE, Zone.CLOCK))
            val credential = activity.credentialRequestCode()
            // Exercise the completion guard even if the caller changed screens without cancelling.
            activity.model.home()
            activity.acceptCredential(credential)
            assertEquals(Screen.HOME, activity.model.screen)
            assertFalse(activity.model.unlocked)
            assertFalse(activity.secure)
        }
    }

    @Test
    @Config(sdk = [29])
    fun allGestureRoutesGateDirectEntryAndAreSecureAfterAuthentication() {
        startHome(protected).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            for (page in listOf(Page.GESTURES, Page.ZONE, Page.ZONE_ADVANCED)) {
                controller.newIntent(homeIntent)
                activity.fire(Action.OpenSettings)
                activity.secureKeyguard(false)
                val route = Route(page, Zone.CLOCK)
                activity.open(route)
                assertEquals(Page.MAIN, activity.model.routes.last().page)
                assertEquals(Notice.NO_SCREEN_LOCK, activity.model.notice)

                activity.model.notice = null
                activity.secureKeyguard()
                activity.open(route)
                activity.acceptCredential(activity.credentialRequestCode())
                assertEquals(route, activity.model.routes.last())
                assertTrue(activity.model.unlocked)
                assertTrue(activity.secure)
            }
        }
    }

    @Test fun gestureSettingsAreUngatedAndNotSensitiveWithoutAuth() {
        startHome().use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            activity.fire(Action.OpenSettings)
            for (page in listOf(Page.GESTURES, Page.ZONE, Page.ZONE_ADVANCED)) {
                activity.open(Route(page))
                assertEquals(page, activity.model.routes.last().page)
                assertFalse(activity.secure)
                assertFalse(activity.watchesScreenOff())
            }
        }
    }

    @Test fun screenOffReceiverIsScopedAndSecureSurvivesUntilNextStart() {
        startHome().use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            assertFalse(activity.watchesScreenOff())
            activity.fire(Action.OpenSettings)
            activity.model.unlocked = true
            compose.waitForIdle()
            assertTrue(activity.watchesScreenOff())
            assertFalse(activity.secure)

            activity.fire(Action.OpenHiddenDrawer)
            // This must hold before allowing Compose to commit or draw the new content.
            assertTrue(activity.secure)
            assertTrue(activity.watchesScreenOff())
            compose.awaitTag("hiddenDrawer")
            sliver().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            compose.awaitTag("home")
            assertFalse(activity.model.unlocked)
            assertFalse(activity.watchesScreenOff())
            assertTrue(activity.secure)

            controller.pause().stop()
            assertTrue(activity.secure)
            controller.restart().start().resume().visible()
            compose.waitUntil(5_000) { !activity.secure }
            assertFalse(activity.watchesScreenOff())
        }
    }

    @Test
    @Config(shadows = [RecordingLauncherApps::class])
    fun staleGestureCannotLaunchHiddenAppButItsHiddenDrawerTapCan() {
        val app = key("Atlas")
        val config = LauncherConfig(hidden = HiddenConfig(apps = setOf(app)))
        startHome(config).use { controller ->
            val activity = controller.get()
            val launcher = activity.getSystemService(LauncherApps::class.java)!!
            val recorded = Shadow.extract<RecordingLauncherApps>(launcher)
            compose.awaitTag("home")
            // Call the shared gesture/TalkBack dispatcher directly so UI binding filtering
            // cannot mask a missing check at the activity boundary.
            activity.fire(Action.LaunchApp(app))
            activity.fire(Action.OpenDrawer)
            activity.fire(Action.LaunchApp(app))
            activity.fire(Action.OpenHiddenDrawer)
            activity.fire(Action.LaunchApp(app))
            assertTrue(recorded.launches.isEmpty())
            activity.launch(app)
            assertEquals(listOf(ComponentName(app.packageName, app.className)), recorded.launches)
        }
    }

    @Test fun torchFollowsConfigWhileStartedAndStopsInBackground() {
        val camera = sliver().getSystemService(CameraManager::class.java)!!
        val info = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(info).set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        Shadow.extract<ShadowCameraManager>(camera).addCamera("0", info)
        val torch = Binding(Trigger(Zone.HOME, Gesture.TRIPLE_TAP), Action.ToggleFlashlight)
        startHome().use { controller ->
            val runner = ReflectionHelpers.getField<ActionRunner>(controller.get(), "runner")
            compose.awaitTag("home")
            camera.setTorchMode("0", true)
            assertNull(runner.torchEnabled.value)
            runBlocking { sliver().configStore.update { it.copy(bindings = it.bindings + torch) } }
            fun awaitTorch() = compose.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                camera.setTorchMode("0", true)
                runner.torchEnabled.value == true
            }
            awaitTorch()
            runBlocking { sliver().configStore.update { it.copy(bindings = it.bindings - torch) } }
            compose.waitUntil(5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                runner.torchEnabled.value == null
            }
            camera.setTorchMode("0", true)
            assertNull(runner.torchEnabled.value)

            controller.pause().stop()
            runBlocking {
                val store = sliver().configStore
                store.update { it.copy(bindings = it.bindings + torch) }
                withTimeout(5_000) { store.config.first { it?.bindings?.contains(torch) == true } }
            }
            shadowOf(Looper.getMainLooper()).idle()
            camera.setTorchMode("0", true)
            assertNull(runner.torchEnabled.value)
            controller.restart().start().resume().visible()
            awaitTorch()
            controller.pause().stop()
            assertNull(runner.torchEnabled.value)
        }
    }

    @Test
    @Config(shadows = [RecordingWallpaper::class])
    fun wallpaperListenerIsRemovedOnStopAndAddedOnRestart() {
        startHome().use { controller ->
            val activity = controller.get()
            val wallpaper = Shadow.extract<RecordingWallpaper>(WallpaperManager.getInstance(activity))
            compose.awaitTag("home")
            assertEquals(1, wallpaper.listeners.size)
            controller.pause().stop()
            assertTrue(wallpaper.listeners.isEmpty())
            controller.restart().start().resume().visible()
            compose.waitForIdle()
            assertEquals(1, wallpaper.listeners.size)
        }
    }

    private fun MainActivity.fire(action: Action) {
        ReflectionHelpers.callInstanceMethod<Unit>(this, "perform", ReflectionHelpers.ClassParameter.from(Action::class.java, action))
    }

    private fun MainActivity.secureKeyguard(secure: Boolean = true) {
        shadowOf(getSystemService(KeyguardManager::class.java)!!).setIsDeviceSecure(secure)
    }

    private fun MainActivity.credentialRequestCode(): Int = shadowOf(this).nextStartedActivityForResult.requestCode

    private fun MainActivity.acceptCredential(requestCode: Int) {
        activityResultRegistry.dispatchResult(requestCode, Activity.RESULT_OK, null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun MainActivity.watchesScreenOff(): Boolean {
        val receiver = ReflectionHelpers.getField<BroadcastReceiver>(this, "screenOff")
        return shadowOf(sliver()).getReceiversForIntent(Intent(Intent.ACTION_SCREEN_OFF)).any { it === receiver }
    }

    @Implements(LauncherApps::class)
    class RecordingLauncherApps : ShadowLauncherApps() {
        val launches = mutableListOf<ComponentName>()
        var rejectLaunches = false

        @Implementation
        fun startMainActivity(component: ComponentName, user: UserHandle, bounds: Rect?, options: Bundle?) {
            launches.add(component)
            if (rejectLaunches) throw android.content.ActivityNotFoundException()
        }
    }

    @Implements(WallpaperManager::class)
    class RecordingWallpaper {
        val listeners = mutableSetOf<WallpaperManager.OnColorsChangedListener>()

        @Implementation
        fun addOnColorsChangedListener(listener: WallpaperManager.OnColorsChangedListener, handler: Handler?) {
            listeners.add(listener)
        }

        @Implementation
        fun removeOnColorsChangedListener(listener: WallpaperManager.OnColorsChangedListener) {
            listeners.remove(listener)
        }

        @Implementation
        fun getWallpaperColors(which: Int): WallpaperColors? = null
    }
}

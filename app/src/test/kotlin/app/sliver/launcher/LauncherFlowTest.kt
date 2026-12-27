package app.sliver.launcher

import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import app.sliver.core.config.ClockConfig
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.core.model.AppEntry
import app.sliver.launcher.data.ConfigStore
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.Screen
import app.sliver.launcher.ui.common.takeLetters
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class LauncherFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val hidden = LauncherConfig(
        favorites = listOf(key("Cedar"), key("Atlas")),
        hidden = HiddenConfig(apps = setOf(key("Cedar")), secretWord = "moss"),
    )

    private fun node(text: String): SemanticsNodeInteraction = compose.onNodeWithText(text)
    private fun absent(text: String) = node(text).assertDoesNotExist()

    private fun openDrawer() {
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
    }

    private fun search(text: String) = compose.onNodeWithTag("search").performTextInput(text)

    private fun MainActivity.launchRecorder() =
        Shadow.extract<AuthReviewTest.RecordingLauncherApps>(getSystemService(LauncherApps::class.java)!!)

    private fun MainActivity.recordedLaunches() = launchRecorder().launches

    private val atlasMatches = TestApps + AppEntry(key("Atlas Maps"), "Atlas Maps", 100L) +
        AppEntry(key("Pocket Atlas"), "Pocket Atlas", 101L)

    private fun bestMatchConfig(secretWord: String = "") = LauncherConfig(
        drawer = DrawerConfig(autoLaunchBest = true),
        hidden = HiddenConfig(secretWord = secretWord),
    )

    // ActivityController.setup() resumes the activity but does not deliver window focus.
    private fun startFocusedHome(config: LauncherConfig, apps: List<AppEntry> = TestApps) =
        startHome(config, apps).windowFocusChanged(true).also { assertTrue(it.get().hasWindowFocus()) }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Test fun hiddenAppsAreAbsentFromHomeDrawerAndSearch() {
        startHome(hidden).use {
            compose.awaitText("Atlas")
            absent("Cedar")
            openDrawer()
            node("Atlas").assertIsDisplayed()
            absent("Cedar")
            search("ceda")
            compose.awaitText("Nothing matches.")
            absent("Cedar")
        }
    }

    @Test fun secretWordOpensHiddenDrawerWhichClosesOnStop() {
        startHome(hidden).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            search("MOSS")
            compose.awaitTag("hiddenDrawer")
            node("Cedar").assertIsDisplayed()
            absent("Atlas")
            val flags = controller.get().window.attributes.flags
            assertTrue(flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

            controller.pause().stop()
            controller.restart().start().resume().visible()
            compose.awaitTag("home")
            compose.onNodeWithTag("hiddenDrawer").assertDoesNotExist()
            compose.waitForIdle()
            assertEquals(0, controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    @Test fun authenticationWithoutScreenLockNeverOpensHiddenDrawer() {
        startHome(hidden.copy(hidden = hidden.hidden.copy(requireAuth = true))).use {
            compose.awaitTag("home")
            openDrawer()
            search("moss")
            compose.awaitText("Open security settings")
            compose.onNodeWithTag("hiddenDrawer").assertDoesNotExist()
        }
    }

    @Test fun secretWordPrefixDoesNotAutoLaunch() {
        val config = hidden.copy(
            drawer = DrawerConfig(autoLaunchSingle = true),
            hidden = hidden.hidden.copy(secretWord = "Atlas9"),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            // "Atlas" is one result but also the start of the secret word, so the drawer stays.
            search("atlas")
            compose.waitForIdle()
            compose.onNodeWithTag("drawer").assertIsDisplayed()
            search("9")
            compose.awaitTag("hiddenDrawer")
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchLaunchesTheClearWinnerAmongSeveralMatchesAfterThePause() {
        val apps = TestApps + AppEntry(key("Pocket Atlas"), "Pocket Atlas", 101L)
        startFocusedHome(bestMatchConfig(), apps).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atl")
                advance(199)
                node("Atlas").assertExists()
                node("Pocket Atlas").assertExists()
                assertTrue("launched before the 200 ms pause", launches.isEmpty())
                advance(2)
                val atlas = key("Atlas")
                assertEquals(listOf(ComponentName(atlas.packageName, atlas.className)), launches)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchLaunchesALoneResultAtOnce() {
        startFocusedHome(bestMatchConfig()).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atl")
                compose.waitForIdle()
                val atlas = key("Atlas")
                assertEquals(listOf(ComponentName(atlas.packageName, atlas.className)), launches)
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertEquals(1, launches.size)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchRespectsConfiguredMinimumCharacters() {
        val config = LauncherConfig(
            drawer = DrawerConfig(autoLaunchBest = true, autoLaunchBestChars = 4),
        )
        startFocusedHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atl")
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertTrue("launched below the configured minimum", launches.isEmpty())
                compose.onNodeWithTag("search").performTextInput("a")
                compose.waitForIdle()
                val atlas = key("Atlas")
                assertEquals(listOf(ComponentName(atlas.packageName, atlas.className)), launches)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchTimerRestartsOnTyping() {
        val apps = TestApps + AppEntry(key("Pocket Atlas"), "Pocket Atlas", 101L)
        startFocusedHome(bestMatchConfig(), apps).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("at")
                compose.mainClock.advanceTimeByFrame()
                advance(400)
                assertTrue(launches.isEmpty())
                compose.onNodeWithTag("search").performTextInput("l")
                compose.mainClock.advanceTimeByFrame()
                advance(150)
                assertTrue("the 200 ms pause started early", launches.isEmpty())
                compose.onNodeWithTag("search").performTextInput("a")
                compose.mainClock.advanceTimeByFrame()
                advance(150)
                assertTrue("the 200 ms pause was not restarted", launches.isEmpty())
                advance(60)
                val atlas = key("Atlas")
                assertEquals(listOf(ComponentName(atlas.packageName, atlas.className)), launches)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchDoesNotLaunchAfterDeletingCharacters() {
        val apps = TestApps + AppEntry(key("Pocket Atlas"), "Pocket Atlas", 101L)
        startFocusedHome(bestMatchConfig(), apps).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atla")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                compose.onNodeWithTag("search").performTextReplacement("atl")
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertTrue("deletion launched an app", launches.isEmpty())
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchDoesNothingWithSwitchOff() {
        startFocusedHome(LauncherConfig(drawer = DrawerConfig(autoLaunchBest = false))).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atlas")
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertTrue(launches.isEmpty())
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchNeverLaunchesWhileQueryIsASecretWordPrefix() {
        startFocusedHome(bestMatchConfig(secretWord = "Atlas9")).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atlas")
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertTrue("secret prefix launched an app", launches.isEmpty())
                compose.onNodeWithTag("drawer").assertIsDisplayed()
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchUsesTheHiddenDrawersOwnSwitch() {
        val cedar = key("Cedar")
        val config = LauncherConfig(
            drawer = DrawerConfig(autoLaunchBest = false),
            hidden = HiddenConfig(
                apps = setOf(cedar),
                secretWord = "moss",
                drawer = DrawerConfig(autoLaunchBest = true),
            ),
        )
        startFocusedHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            search("moss")
            compose.awaitTag("hiddenDrawer")
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("ced")
                compose.waitForIdle()
                assertEquals(listOf(ComponentName(cedar.packageName, cedar.className)), launches)
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertEquals(1, launches.size)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchIsCancelledByAFailedTapAndSameTextDoesNotRearmIt() {
        startFocusedHome(bestMatchConfig(), atlasMatches).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val recorder = controller.get().launchRecorder().apply { rejectLaunches = true }
            compose.mainClock.autoAdvance = false
            try {
                search("atlas")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                compose.onNodeWithText("Atlas Maps").performClick()
                compose.onNodeWithTag("drawer").assertExists()
                advance(1_000)
                val tapped = key("Atlas Maps")
                assertEquals(listOf(ComponentName(tapped.packageName, tapped.className)), recorder.launches)
                compose.onNodeWithTag("search").performTextReplacement("atlas")
                advance(1_000)
                assertEquals(1, recorder.launches.size)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchIsDiscardedOnStopEvenWhenTheDrawerStaysOpen() {
        startFocusedHome(bestMatchConfig(), atlasMatches).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                search("atlas")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                controller.pause().stop()
                advance(1_000)
                assertTrue("launched while stopped", launches.isEmpty())
                controller.restart().start().resume().visible().windowFocusChanged(true)
                advance(1_000)
                compose.onNodeWithTag("drawer").assertExists()
                node("Atlas Maps").assertExists()
                assertTrue("the old pause resumed", launches.isEmpty())
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun bestMatchIsCancelledByScrollingOrLeavingTheDrawerDuringThePause() {
        val apps = atlasMatches + (1..30).map { AppEntry(key("Atlas $it"), "Atlas $it", 200L + it) }
        startFocusedHome(bestMatchConfig(), apps).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                search("atlas")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                compose.onNodeWithTag("drawer").performTouchInput { swipeUp() }
                advance(1_000)
                assertTrue("launched after a scroll", launches.isEmpty())
                compose.onNodeWithTag("search").performTextReplacement("atl")
                search("as")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                compose.runOnIdle { controller.newIntent(Intent(Intent.ACTION_MAIN)) }
                advance(1_000)
                assertTrue("launched after leaving the drawer", launches.isEmpty())
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.awaitTag("home")
        }
    }

    @Test
    @Config(shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun hiddenBestMatchIsDiscardedOnFocusLossEvenWithoutStopping() {
        val cedarNotes = AppEntry(key("Cedar Notes"), "Cedar Notes", 102L)
        val config = hidden.copy(
            hidden = hidden.hidden.copy(
                apps = setOf(key("Cedar"), cedarNotes.key),
                drawer = DrawerConfig(autoLaunchBest = true),
            ),
        )
        startFocusedHome(config, TestApps + cedarNotes).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            search("moss")
            compose.awaitTag("hiddenDrawer")
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                search("cedar")
                compose.mainClock.advanceTimeByFrame()
                advance(100)
                controller.windowFocusChanged(false)
                advance(1_000)
                controller.windowFocusChanged(true)
                advance(1_000)
                compose.onNodeWithTag("hiddenDrawer").assertExists()
                assertTrue(launches.isEmpty())
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun hiddenBestMatchUsesItsOwnCharacterThreshold() {
        val cedar = key("Cedar")
        val config = LauncherConfig(
            drawer = DrawerConfig(autoLaunchBest = false),
            hidden = HiddenConfig(
                apps = setOf(cedar),
                secretWord = "moss",
                drawer = DrawerConfig(autoLaunchBest = true, autoLaunchBestChars = 4),
            ),
        )
        startFocusedHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            search("moss")
            compose.awaitTag("hiddenDrawer")
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("ced")
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertTrue("launched below the hidden drawer minimum", launches.isEmpty())
                compose.onNodeWithTag("search").performTextInput("a")
                compose.waitForIdle()
                assertEquals(
                    listOf(ComponentName(cedar.packageName, cedar.className)),
                    launches,
                )
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun autoLaunchSingleStillWinsImmediatelyWithBestMatchOn() {
        val config = LauncherConfig(
            drawer = DrawerConfig(autoLaunchSingle = true, autoLaunchBest = true),
        )
        startHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val launches = controller.get().recordedLaunches()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("search").performTextInput("atlas")
                compose.waitForIdle()
                val atlas = key("Atlas")
                assertEquals(listOf(ComponentName(atlas.packageName, atlas.className)), launches)
                compose.mainClock.advanceTimeByFrame()
                advance(2_000)
                assertEquals(1, launches.size)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test fun homePressClosesOverlays() {
        startHome().use { controller ->
            compose.awaitTag("home")
            openDrawer()
            node("Settings").performClick()
            compose.awaitText("Style")
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            compose.awaitTag("home")
            absent("Style")
            openDrawer()
            controller.newIntent(Intent(Intent.ACTION_MAIN))
            compose.awaitTag("home")
            compose.onNodeWithTag("drawer").assertDoesNotExist()
        }
    }

    @Test fun restartingTheGuideDoesNotUndoSetupAndHomeExitsIt() {
        startHome().use { controller ->
            compose.awaitTag("home")
            compose.runOnIdle { controller.get().startOnboarding() }
            compose.awaitTag("onboardingProgress")
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            compose.awaitTag("home")
            compose.onNodeWithTag("onboardingProgress").assertDoesNotExist()
            assertTrue(sliver().configStore.config.value!!.onboarded)
        }
    }

    @Test fun anUnavailableNotificationPanelShowsNotificationHelp() {
        shadowOf(sliver()).setSystemService("statusbar", Any())
        startHome().use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput { swipeDown() }
            compose.awaitText(sliver().getString(R.string.notification_panel_unavailable))
            absent(sliver().getString(R.string.lock_service_off))
        }
    }

    @Test fun backReturnsHomeAndNeverFinishes() {
        startHome().use { controller ->
            compose.awaitTag("home")
            openDrawer()
            val activity = controller.get()
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.awaitTag("home")
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            assertFalse(activity.isFinishing)
        }
    }

    @Test fun configAndScreenSurviveRecreation() {
        startHome().use { controller ->
            compose.awaitTag("home")
            runBlocking { sliver().configStore.update { it.copy(favorites = listOf(key("Kite"))) } }
            compose.awaitText("Kite")
            controller.recreate()
            compose.awaitText("Kite")
            assertEquals(listOf(key("Kite")), sliver().configStore.config.value?.favorites)
        }
    }

    @Test fun settingsAreReachableFromTheDrawer() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            node("Settings").performClick()
            compose.awaitText("Gestures")
            node("Hidden apps").assertIsDisplayed()
        }
    }

    @Test fun settingsStayReachableWithEveryGestureUnbound() {
        startHome(LauncherConfig(bindings = emptyList())).use {
            compose.awaitTag("home")
            node("Apps").performClick()
            compose.awaitTag("drawer")
            node("Settings").performClick()
            compose.awaitText("Style")
        }
    }

    @Test fun aClockOnlyBindingDoesNotCountWhenTheClockIsHidden() {
        val config = LauncherConfig(
            clock = ClockConfig(visible = false),
            bindings = listOf(Binding(Trigger(Zone.CLOCK, Gesture.TAP), Action.OpenDrawer)),
        )
        startHome(config).use {
            compose.awaitTag("home")
            node("Apps").assertIsDisplayed()
        }
    }

    @Test fun swipeThatStartsOnAFavouriteStillOpensTheDrawer() {
        startHome(LauncherConfig(favorites = listOf(key("Atlas")))).use {
            compose.awaitText("Atlas")
            node("Atlas").performTouchInput { swipeUp(startY = centerY, endY = centerY - 600f) }
            compose.awaitTag("drawer")
        }
    }

    @Test fun longPressOnAFavouriteShowsItsMenuInsteadOfSettings() {
        startHome(LauncherConfig(favorites = listOf(key("Atlas")))).use {
            compose.awaitText("Atlas")
            node("Atlas").performTouchInput { longClick() }
            compose.awaitText("Remove from home")
            absent("Style")
            node("Remove from home").performClick()
            compose.waitUntil(10_000) { sliver().configStore.config.value?.favorites?.isEmpty() == true }
        }
    }

    @Test fun horizontalSwipeOnADrawerRowReachesTheDrawerGestures() {
        val config = LauncherConfig(
            bindings = DefaultBindings + Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.OpenSettings),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            node("Atlas").performTouchInput { swipeLeft(startX = right - 10f, endX = right - 500f) }
            compose.awaitText("Style")
        }
    }

    private fun horizontalSwipeHomeConfig() = LauncherConfig(
        favorites = listOf(key("Drift Notes")),
        bindings = listOf(
            Binding(Trigger(Zone.HOME, Gesture.SWIPE_LEFT), Action.OpenSettings),
            Binding(Trigger(Zone.HOME, Gesture.SWIPE_RIGHT), Action.OpenDrawer),
        ),
    )

    @Test fun homeZonePageShowsHorizontalSwipesWithoutOpeningAdvanced() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            node("Settings").performClick()
            compose.awaitText("Gestures")
            node("Gestures").performClick()
            compose.awaitText("App list")
            node("Home screen").performClick()
            compose.awaitText("Swipe left")
            node("Swipe left").assertIsDisplayed()
            node("Swipe right").assertIsDisplayed()
            node("Advanced").assertIsDisplayed()
            node("Swipe left").performClick()
            compose.awaitText("Flashlight")
            node("Flashlight").performClick()
            compose.waitUntil(10_000) {
                actionFor(
                    sliver().configStore.config.value!!.bindings,
                    Trigger(Zone.HOME, Gesture.SWIPE_LEFT),
                ) == Action.ToggleFlashlight
            }
        }
    }

    @Test fun swipeLeftOnEmptyHomeSpaceOpensSettings() {
        startHome(horizontalSwipeHomeConfig()).use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput {
                swipeLeft(startX = right - 10f, endX = right - 500f)
            }
            compose.awaitText("Style")
        }
    }

    @Test fun swipeRightOnEmptyHomeSpaceOpensTheDrawer() {
        startHome(horizontalSwipeHomeConfig()).use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput {
                swipeRight(startX = left + 10f, endX = left + 500f)
            }
            compose.awaitTag("drawer")
        }
    }

    @Test fun swipeLeftStartingOnAFavouriteOpensSettings() {
        startHome(horizontalSwipeHomeConfig()).use {
            compose.awaitText("Drift Notes")
            node("Drift Notes").performTouchInput {
                swipeLeft(startX = right - 10f, endX = right - 500f)
            }
            compose.awaitText("Style")
        }
    }

    @Test fun swipeRightStartingOnAFavouriteOpensTheDrawer() {
        startHome(horizontalSwipeHomeConfig()).use {
            compose.awaitText("Drift Notes")
            node("Drift Notes").performTouchInput {
                swipeRight(startX = left + 10f, endX = left + 500f)
            }
            compose.awaitTag("drawer")
        }
    }

    @Test fun swipeLeftStartingOnTheClockUsesTheHomeBinding() {
        val config = horizontalSwipeHomeConfig().copy(clock = ClockConfig(use24h = true))
        startHome(config).use {
            compose.awaitTag("home")
            val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "Hm")
            val clockText = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
            compose.onNodeWithText(clockText, useUnmergedTree = true).performTouchInput {
                swipeLeft(startX = right - 2f, endX = right - 500f)
            }
            compose.awaitText("Style")
        }
    }

    private fun drawerSearchGesture(gesture: Gesture, touch: TouchInjectionScope.() -> Unit) {
        val config = LauncherConfig(
            drawer = DrawerConfig(autoKeyboard = false),
            bindings = DefaultBindings + Binding(Trigger(Zone.DRAWER_SEARCH, gesture), Action.OpenSettings),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput(touch)
            compose.awaitText("Style")
        }
    }

    @Test fun swipeOnTheSearchFieldReachesItsBinding() =
        drawerSearchGesture(Gesture.SWIPE_LEFT) { swipeLeft(startX = right - 5f, endX = left + 5f) }

    @Test fun longPressOnTheSearchFieldReachesItsBinding() =
        drawerSearchGesture(Gesture.LONG_PRESS) { longClick() }

    @Test fun doubleTapOnTheSearchFieldReachesItsBinding() =
        drawerSearchGesture(Gesture.DOUBLE_TAP) { doubleClick() }

    @Test fun openingTheDrawerFocusesTheSearchFieldByDefault() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
        }
    }

    @Test fun aTapOnTheSearchFieldFocusesIt() {
        startHome(LauncherConfig(drawer = DrawerConfig(autoKeyboard = false))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
        }
    }

    @Test fun aCustomLetterIsNeverCutInsideAnEmoji() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals("abc$family", "abc${family}d".takeLetters(4))
        assertEquals("ab", "ab".takeLetters(4))
    }

    @Test fun homeAccessibilityActionsFollowTheBindings() {
        val config = LauncherConfig(bindings = listOf(Binding(Trigger(Zone.HOME, Gesture.SWIPE_UP), Action.OpenSettings)))
        startHome(config).use {
            compose.awaitTag("home")
            val labels = compose.onNodeWithTag("home").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].map { it.label }
            assertEquals(listOf("Sliver settings"), labels)
        }
    }

    @Test fun tappingTheHomeDateOpensTheCalendar() {
        val config = LauncherConfig(
            onboarded = true,
            bindings = listOf(Binding(Trigger(Zone.DATE, Gesture.TAP), Action.OpenCalendar)),
        )
        startHome(config).use {
            compose.awaitTag("home")
            val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
            val date = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
                .replaceFirstChar { it.titlecase(Locale.getDefault()) }
            compose.onNodeWithText(date, useUnmergedTree = true).performTouchInput { click() }
            compose.waitForIdle()
            val started = shadowOf(sliver()).nextStartedActivity
            assertNotNull("calendar intent not started", started)
            assertEquals(Intent.ACTION_VIEW, started!!.action)
            assertTrue(started.data.toString().startsWith("content://com.android.calendar/time/"))
            assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        }
    }

    @Test fun everySettingsPageOpens() {
        startHome(hidden.copy(hidden = hidden.hidden.copy(drawer = DrawerConfig()))).use { controller ->
            compose.awaitTag("home")
            val activity = controller.get()
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            Page.entries.forEach { page ->
                activity.runOnUiThread {
                    model.routes = listOf(Route(page))
                    model.screen = Screen.SETTINGS
                }
                compose.waitForIdle()
                compose.onNodeWithContentDescription("Back").assertIsDisplayed()
            }
        }
    }

    @Test fun rebindingAUsedGestureAsksBeforeReplacing() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            node("Settings").performClick()
            compose.awaitText("Gestures")
            node("Gestures").performClick()
            compose.awaitText("App list")
            node("Home screen").performClick()
            compose.awaitText("Swipe up")
            node("Swipe up").performClick()
            compose.awaitText("Flashlight")
            node("Flashlight").performClick()
            compose.awaitText("Replace gesture?")
            val swipeUp = Trigger(Zone.HOME, Gesture.SWIPE_UP)
            assertEquals(Action.OpenDrawer, actionFor(sliver().configStore.config.value!!.bindings, swipeUp))
            node("Replace").performClick()
            compose.waitUntil(10_000) {
                actionFor(sliver().configStore.config.value!!.bindings, swipeUp) == Action.ToggleFlashlight
            }
        }
    }

    @Test fun hiddenSettingsAndTriggerNeedAuthentication() {
        startHome(hidden.copy(hidden = hidden.hidden.copy(requireAuth = true))).use {
            compose.awaitTag("home")
            openDrawer()
            node("Settings").performClick()
            compose.awaitText("Hidden apps")
            node("Hidden apps").performClick()
            compose.awaitText("Open security settings")
            absent("Secret word")
            node("Cancel").performClick()
            node("Gestures").performClick()
            compose.awaitText("Open security settings")
            absent("Clock")
            absent("Open hidden apps")
            absent("Protected")
        }
    }

    @Test fun corruptConfigurationFallsBackToDefaults() {
        val file = File(RuntimeEnvironment.getApplication().filesDir, "corrupt.json").apply { writeText("{ not json") }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = ConfigStore(file, scope)
            assertEquals(LauncherConfig(), runBlocking { store.config.filterNotNull().first() })
            runBlocking { store.update { it.copy(favorites = listOf(key("Atlas"))) } }
            assertTrue(file.readText().contains("test.atlas"))
        } finally {
            scope.cancel()
        }
    }
}

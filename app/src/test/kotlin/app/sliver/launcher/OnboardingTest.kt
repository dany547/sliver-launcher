package app.sliver.launcher

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.Preset
import app.sliver.core.config.WeatherConfig
import app.sliver.core.config.applyPreset
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.rebind
import app.sliver.launcher.data.AppSource
import androidx.lifecycle.ViewModelProvider
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.system.LockService
import app.sliver.launcher.system.NotificationDots
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Notice
import app.sliver.launcher.ui.Screen
import app.sliver.launcher.ui.onboarding.OnboardingScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class OnboardingTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before fun makeHomeRoleAvailable() {
        shadowOf(sliver().getSystemService(RoleManager::class.java)!!).addAvailableRole(RoleManager.ROLE_HOME)
    }

    private fun startGuide(config: LauncherConfig = LauncherConfig()): ActivityController<MainActivity> {
        sliver().appSource = object : AppSource {
            override val apps = MutableStateFlow(TestApps)
        }
        runBlocking { sliver().configStore.update { config.copy(onboarded = false) } }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return Robolectric.buildActivity(MainActivity::class.java, intent).setup()
    }

    private fun skip() {
        compose.onNodeWithText("Skip").performClick()
        compose.waitForIdle()
    }

    private fun advance() {
        val label = if (compose.onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty()) {
            "Continue"
        } else {
            "Skip"
        }
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun advanceTo(title: String, steps: Int) {
        repeat(steps) { advance() }
        compose.awaitText(title)
    }

    private fun ActivityController<MainActivity>.leaveAndReturn() {
        pause().stop()
        restart().start().resume().visible()
        compose.waitForIdle()
    }

    private fun grantAccessibility() {
        val component = ComponentName(sliver(), LockService::class.java).flattenToString()
        Settings.Secure.putString(
            sliver().contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            component,
        )
    }

    private fun grantNotificationAccess() {
        val manager = sliver().getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationListenerAccessGranted(ComponentName(sliver(), NotificationDots::class.java), true)
    }

    private fun grantDefaultLauncher() {
        val roles = shadowOf(sliver().getSystemService(RoleManager::class.java)!!)
        roles.addAvailableRole(RoleManager.ROLE_HOME)
        roles.addHeldRole(RoleManager.ROLE_HOME)
    }

    private fun clickAction(label: String): () -> Unit {
        val click = compose.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        return { click() }
    }

    @Test fun repeatedSkipFromOldStepCannotSkipTheNextStep() {
        startGuide().use {
            compose.awaitText("Default launcher")
            val skip = clickAction("Skip")
            compose.runOnIdle { skip(); skip() }
            compose.awaitText("Pick a style")
            assertFalse(sliver().configStore.config.value!!.onboarded)
        }
    }

    @Test fun repeatedContinueFromOldStepCannotSkipTheNextStep() {
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Pick a style", 1)
            val continueAction = clickAction("Continue")
            compose.runOnIdle { continueAction(); continueAction() }
            compose.awaitText("Weather city")
        }
    }

    @Test fun outgoingStylePreviewStopsObservingClockDuringTheFade() {
        fun clockReceivers() = shadowOf(sliver()).getReceiversForIntent(Intent(Intent.ACTION_TIME_TICK)).size
        startGuide().use {
            compose.awaitText("Default launcher")
            val withoutPreview = clockReceivers()
            advanceTo("Pick a style", 1)
            assertEquals(withoutPreview + 1, clockReceivers())
            val continueAction = clickAction("Continue")
            compose.mainClock.autoAdvance = false
            try {
                compose.runOnIdle { continueAction() }
                repeat(6) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
                assertEquals(withoutPreview, clockReceivers())
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.awaitText("Weather city")
        }
    }

    @Test fun startCallsOnDoneOnlyOnceEvenBeforeTheHostRemovesTheGuide() {
        var completions = 0
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                OnboardingScreen(LauncherConfig(), TestApps, MainActivity()) { completions++ }
            }
            compose.awaitText("Default launcher")
            advanceTo("Gestures", 5)
            val start = clickAction("Start")
            compose.runOnIdle {
                start()
                start()
                assertEquals(1, completions)
            }
        }
    }

    @Test fun stepsAppearInOrderAndStartFinishes() {
        startGuide().use {
            compose.awaitText("Default launcher")
            compose.onNodeWithText("Choose Home app").assertIsDisplayed()
            skip()

            compose.awaitText("Pick a style")
            compose.onNodeWithText("Text").assertIsDisplayed()
            compose.onNodeWithText("Continue").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()
            compose.onNodeWithText("Continue").performClick()
            compose.waitForIdle()

            compose.awaitText("Weather city")
            skip()

            compose.awaitText("Double tap to lock")
            compose.onNodeWithText("Open Accessibility").assertIsDisplayed()
            skip()

            compose.awaitText("Notification dots")
            compose.onNodeWithText("Turn on").assertIsDisplayed()
            skip()

            compose.awaitText("Gestures")
            compose.onNodeWithText("Swipe up").assertIsDisplayed()
            compose.onNodeWithText("Open apps").assertIsDisplayed()
            compose.onNodeWithText("Swipe down").assertIsDisplayed()
            compose.onNodeWithText("Open notifications").assertIsDisplayed()
            compose.onNodeWithText("Hold").assertIsDisplayed()
            compose.onNodeWithText("Sliver settings").assertIsDisplayed()
            compose.onNodeWithText("Hold the clock").assertIsDisplayed()
            compose.onNodeWithText("Open hidden apps").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()
            compose.onNodeWithText("Start").performClick()

            compose.awaitTag("home")
            compose.waitUntil(10_000) { sliver().configStore.config.value?.onboarded == true }
            val saved = sliver().configStore.config.value!!
            assertEquals(LauncherConfig().style, saved.style)
            assertEquals(null, saved.weather.place)
            assertEquals(false, saved.notificationDots)
        }
    }

    @Test fun skipAllStepsFinishesWithNothingChosen() {
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Gestures", 5)
            compose.onNodeWithText("Skip").assertDoesNotExist()
            compose.onNodeWithText("Start").performClick()
            compose.awaitTag("home")
            compose.waitUntil(10_000) { sliver().configStore.config.value?.onboarded == true }
            val saved = sliver().configStore.config.value!!
            assertEquals(null, saved.weather.place)
            assertEquals(false, saved.notificationDots)
        }
    }

    @Test fun launcherAccessIsReadAgainOnResume() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            compose.onNodeWithText("Done").assertDoesNotExist()
            grantDefaultLauncher()
            controller.leaveAndReturn()
            compose.awaitText("Done")
            compose.onNodeWithText("Continue").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()
        }
    }

    @Test fun homeRoleDialogCanReturnWithoutStoppingTheActivity() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            compose.onNodeWithText("Choose Home app").performClick()
            assertNotNull(shadowOf(controller.get()).nextStartedActivityForResult)
            controller.leaveAndReturn()
            compose.onNodeWithText("Default launcher").assertIsDisplayed()
            compose.onNodeWithText("Android blocks it?").assertDoesNotExist()
            controller.pause()
            grantDefaultLauncher()
            controller.resume()
            compose.awaitText("Done")
        }
    }

    @Test fun deniedAccessDoesNotRepeatRestrictedHelpAfterAppInfo() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Double tap to lock", 3)
            compose.onNodeWithText("Open Accessibility").performClick()
            controller.leaveAndReturn()
            compose.onNodeWithText("Double tap to lock").assertIsDisplayed()
            compose.onNodeWithText("Allow restricted settings").assertDoesNotExist()
            compose.onNodeWithText("Android blocks it?").performClick()
            compose.awaitText("Allow restricted settings")
            compose.onNodeWithText("Open App info").performClick()
            controller.leaveAndReturn()
            compose.awaitText("Double tap to lock")
            compose.onNodeWithText("Open Accessibility").performClick()
            controller.leaveAndReturn()
            compose.onNodeWithText("Double tap to lock").assertIsDisplayed()
            compose.onNodeWithText("Done").assertDoesNotExist()
        }
    }

    @Test fun missingSettingsDoesNotOfferRestrictedHelpOnAnUnrelatedResume() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Double tap to lock", 3)
            shadowOf(sliver()).checkActivities(true)
            compose.onNodeWithText("Open Accessibility").performClick()
            assertNull(shadowOf(controller.get()).nextStartedActivity)
            controller.leaveAndReturn()
            compose.onNodeWithText("Double tap to lock").assertIsDisplayed()
            compose.onNodeWithText("Done").assertDoesNotExist()
        }
    }

    @Test fun returningFromSettingsAfterProcessRecreationUsesRealAccess() {
        val first = startGuide()
        compose.awaitText("Default launcher")
        advanceTo("Double tap to lock", 3)
        compose.onNodeWithText("Open Accessibility").performClick()
        val saved = Bundle()
        first.pause().stop().saveInstanceState(saved).destroy()
        grantAccessibility()
        Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            .setup(saved).use {
                compose.awaitText("Double tap to lock")
                compose.onNodeWithText("Done").assertIsDisplayed()
                assertFalse(sliver().configStore.config.value!!.onboarded)
            }
    }

    @Test fun accessibilityAccessIsReadAgainOnResume() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Double tap to lock", 3)
            compose.onNodeWithText("Open Accessibility").performClick()
            val started = shadowOf(controller.get()).nextStartedActivity
            assertNotNull(started)
            assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, started.action)
            compose.onNodeWithText("Done").assertDoesNotExist()
            grantAccessibility()
            controller.leaveAndReturn()
            compose.awaitText("Done")
            compose.onNodeWithText("Skip").assertDoesNotExist()
            compose.onNodeWithText("Continue").performClick()
            compose.awaitText("Notification dots")
        }
    }

    @Test fun notificationAccessIsReadAgainOnResume() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Notification dots", 4)
            compose.onNodeWithText("Done").assertDoesNotExist()
            compose.onNodeWithText("Turn on").performClick()
            val started = shadowOf(controller.get()).nextStartedActivity
            assertNotNull(started)
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, started.action)
            assertEquals(ComponentName(sliver(), NotificationDots::class.java).flattenToString(),
                started.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME))
            compose.waitUntil(10_000) { sliver().configStore.config.value?.notificationDots == true }
            controller.leaveAndReturn()
            compose.onNodeWithText("Open Notification access").assertIsDisplayed()
            compose.onNodeWithText("Done").assertDoesNotExist()
            compose.onNodeWithText("Continue").assertDoesNotExist()
            grantNotificationAccess()
            controller.leaveAndReturn()
            compose.awaitText("Done")
            compose.onNodeWithText("Continue").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()
        }
    }

    @Test fun dotsStepNeedsBothAccessAndConfigEnabled() {
        grantNotificationAccess()
        startGuide(LauncherConfig(notificationDots = false)).use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Notification dots", 4)
            compose.onNodeWithText("Done").assertDoesNotExist()
            compose.onNodeWithText("Turn on").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertIsDisplayed()

            compose.onNodeWithText("Turn on").performClick()
            compose.waitUntil(10_000) { sliver().configStore.config.value?.notificationDots == true }
            assertNull(shadowOf(controller.get()).nextStartedActivity)
            compose.awaitText("Done")
            compose.onNodeWithText("Continue").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()
        }
    }

    private fun assertRestrictedFallback(
        title: String,
        skips: Int,
        action: String,
        settingsAction: String,
        retryAction: String = action,
    ) {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo(title, skips)
            compose.onNodeWithText(action).performClick()
            assertEquals(settingsAction, shadowOf(controller.get()).nextStartedActivity?.action)
            if (title == "Notification dots") {
                compose.waitUntil(10_000) { sliver().configStore.config.value?.notificationDots == true }
            }

            controller.leaveAndReturn()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText("Allow restricted settings").assertDoesNotExist()
            compose.onNodeWithText("Android blocks it?").performClick()
            compose.awaitText("Allow restricted settings")
            compose.onNodeWithText(title).assertDoesNotExist()
            compose.onNodeWithText("1. Tap the blocked switch. Close the warning.\n" +
                "2. In Sliver’s App info: corner menu → Allow restricted settings.\n" +
                "3. Go back and turn on the switch.").assertIsDisplayed()
            compose.onNodeWithText("Menu item missing? Do step 1 first.").assertIsDisplayed()
            compose.onNodeWithText("Open App info").performClick()
            val appInfo = shadowOf(controller.get()).nextStartedActivity
            assertNotNull(appInfo)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appInfo.action)
            assertEquals(sliver().packageName, appInfo.data?.schemeSpecificPart)

            controller.leaveAndReturn()
            compose.awaitText(title)
            compose.onNodeWithText(retryAction).assertIsDisplayed()
        }
    }

    @Test fun lockStepShowsRestrictedSettingsFallback() =
        assertRestrictedFallback("Double tap to lock", 3, "Open Accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS)

    @Test fun dotsStepShowsTheSameRestrictedSettingsFallback() =
        assertRestrictedFallback(
            "Notification dots", 4, "Turn on", Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS,
            retryAction = "Open Notification access",
        )

    @Test fun restrictedHelpCanGoBackOrSkipWithoutGrantingAccess() {
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Double tap to lock", 3)
            compose.onNodeWithText("Android blocks it?").performClick()
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("Double tap to lock").assertIsDisplayed()
            compose.onNodeWithText("Android blocks it?").performClick()
            skip()
            compose.awaitText("Notification dots")
            compose.onNodeWithText("Android blocks it?").performClick()
            skip()
            compose.awaitText("Gestures")
            assertFalse(sliver().configStore.config.value!!.notificationDots)
        }
    }

    @Test fun lockNoticeOffersTheSameHelpWithoutAssumingARestriction() {
        startHome().use { controller ->
            compose.awaitTag("home")
            val activity = controller.get()
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            compose.runOnIdle { model.notice = Notice.LOCK_SERVICE }
            compose.onNodeWithText("Allow restricted settings").assertDoesNotExist()
            compose.onNodeWithText("Android blocks it?").performClick()
            compose.onNodeWithText("Allow restricted settings").assertIsDisplayed()
            compose.onNodeWithText("Menu item missing? Do step 1 first.", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Open App info").performClick()
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
            compose.onNodeWithText("Open Accessibility settings").assertIsDisplayed()
        }
    }

    @Test fun pickingACityUsesTheRepositoryEnablesWeatherAndAdvances() {
        val city = Place("Cluj-Napoca", 46.77, 23.6)
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? =
                if (name == "Cluj") listOf(city) else emptyList()
        }
        startGuide(LauncherConfig(weather = WeatherConfig(visible = false))).use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText(city.name)
            compose.onNodeWithText(city.name).performClick()
            compose.awaitText("Double tap to lock")
            compose.waitUntil(10_000) {
                val weather = sliver().configStore.config.value?.weather
                weather?.place == city && weather.visible
            }
        }
    }

    @Test fun weatherResultsSurviveRotationWithoutAnotherRequest() {
        val city = Place("Cluj-Napoca", 46.77, 23.6)
        var calls = 0
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place> {
                calls++
                return listOf(city)
            }
        }
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText(city.name)
            controller.recreate()
            compose.awaitText("Weather city")
            compose.onNodeWithText(city.name).assertIsDisplayed()
            assertEquals(1, calls)
        }
    }

    @Test fun twoCityClicksOnlySaveTheFirstChoiceAndAdvanceOnce() {
        val first = Place("Cluj-Napoca", 46.77, 23.6)
        val second = Place("Cluj County", 46.8, 23.7)
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String) = listOf(first, second)
        }
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText(second.name)
            val chooseFirst = clickAction(first.name)
            val chooseSecond = clickAction(second.name)
            compose.runOnIdle { chooseFirst(); chooseSecond() }
            compose.awaitText("Double tap to lock")
            compose.waitUntil(10_000) { sliver().configStore.config.value?.weather?.place != null }
            assertEquals(first, sliver().configStore.config.value?.weather?.place)
        }
    }

    @Test fun failedWeatherSearchSaysItDidNotWork() {
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? = null
        }
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText("Search did not work. Check your connection and try again.")
        }
    }

    @Test fun editingWeatherQueryCancelsRunningSearch() {
        val gate = CompletableDeferred<List<Place>?>()
        var cancelled = false
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? {
                return try {
                    gate.await()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
        }
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText("Searching…")

            compose.onNodeWithTag("onboardingCity").performTextInput("a")
            compose.waitForIdle()
            assertTrue(cancelled)
            gate.complete(listOf(Place("Cluj-Napoca", 46.77, 23.6)))
            compose.waitForIdle()
            compose.onNodeWithText("Cluj-Napoca").assertDoesNotExist()
            compose.onNodeWithText("Search did not work. Check your connection and try again.").assertDoesNotExist()
            compose.onNodeWithText("Search").assertIsDisplayed()
        }
    }

    @Test fun lateResultFromACancelledSearchCannotReplaceTheNewResult() {
        val pending = CompletableDeferred<List<Place>?>()
        val stale = Place("Cluj-Napoca", 46.77, 23.6)
        val current = Place("Cluj Arena", 46.77, 23.57)
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? = if (name == "Cluj") {
                try {
                    pending.await()
                } catch (_: CancellationException) {
                    // A repository can still return a response while unwinding cancellation.
                    listOf(stale)
                }
            } else listOf(current)
        }
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText("Searching…")
            compose.onNodeWithTag("onboardingCity").performTextInput(" Arena")
            compose.onNodeWithText(stale.name).assertDoesNotExist()
            compose.onNodeWithText("Search").performClick()
            compose.awaitText(current.name)
            compose.onNodeWithText(stale.name).assertDoesNotExist()
        }
    }

    @Test fun leavingWeatherStepCancelsRunningSearch() {
        val gate = CompletableDeferred<List<Place>?>()
        var cancelled = false
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? {
                return try {
                    gate.await()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
        }
        startGuide().use {
            compose.awaitText("Default launcher")
            advanceTo("Weather city", 2)
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            compose.onNodeWithText("Search").performClick()
            compose.awaitText("Searching…")

            skip()
            compose.awaitText("Double tap to lock")
            assertTrue(cancelled)
        }
    }

    @Test fun gesturesStepShowsActualBindingsAndLeavesOutUnbound() {
        val custom = DefaultBindings
            .let { rebind(it, Trigger(Zone.HOME, Gesture.SWIPE_UP), Action.ToggleFlashlight) }
            .let { rebind(it, Trigger(Zone.HOME, Gesture.SWIPE_DOWN), Action.None) }
            .let { rebind(it, Trigger(Zone.HOME, Gesture.LONG_PRESS), Action.LaunchApp(key("Atlas"))) }
            .filterNot { it.trigger == Trigger(Zone.CLOCK, Gesture.LONG_PRESS) }
        startGuide(LauncherConfig(bindings = custom)).use {
            compose.awaitText("Default launcher")
            advanceTo("Gestures", 5)
            compose.onNodeWithText("Swipe up").assertIsDisplayed()
            compose.onNodeWithText("Flashlight").assertIsDisplayed()
            compose.onNodeWithText("Hold").assertIsDisplayed()
            compose.onNodeWithText("Open Atlas").assertIsDisplayed()
            compose.onNodeWithText("Swipe down").assertDoesNotExist()
            compose.onNodeWithText("Open notifications").assertDoesNotExist()
            compose.onNodeWithText("Hold the clock").assertDoesNotExist()
            compose.onNodeWithText("Open hidden apps").assertDoesNotExist()
        }
    }

    @Test fun hiddenAppsGestureIsLeftOutWhenAuthenticationIsRequired() {
        val config = LauncherConfig(hidden = HiddenConfig(requireAuth = true))
        startGuide(config).use {
            compose.awaitText("Default launcher")
            advanceTo("Gestures", 5)
            compose.onNodeWithText("Swipe up").assertIsDisplayed()
            compose.onNodeWithText("Open apps").assertIsDisplayed()
            compose.onNodeWithText("Hold the clock").assertDoesNotExist()
            compose.onNodeWithText("Open hidden apps").assertDoesNotExist()
        }
    }

    @Test fun backMovesOneStepBackAndNeverLeavesTheGuide() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            val activity = controller.get()
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Default launcher").assertIsDisplayed()
            compose.onNodeWithTag("home").assertDoesNotExist()
            assertFalse(activity.isFinishing)

            skip()
            compose.awaitText("Pick a style")
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Default launcher").assertIsDisplayed()
        }
    }

    @Test fun backOnTheFirstRestartedStepReachesTheActivityAndLaterStepsGoBackOneStep() {
        startHome(LauncherConfig()).use { controller ->
            val activity = controller.get()
            compose.awaitTag("home")
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            activity.runOnUiThread { activity.startOnboarding() }
            compose.awaitText("Default launcher")
            assertEquals(Screen.ONBOARDING, model.screen)

            // Step 0: the guide's handler is disabled, so the activity handles Back (leaving the guide).
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            assertEquals(Screen.HOME, model.screen)

            // A later step: the guide consumes Back and returns to the previous step.
            activity.runOnUiThread { activity.startOnboarding() }
            compose.awaitText("Default launcher")
            skip()
            compose.awaitText("Pick a style")
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Default launcher").assertIsDisplayed()
            assertEquals(Screen.ONBOARDING, model.screen)
        }
    }

    @Test fun theStepSurvivesRotation() {
        startGuide().use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Pick a style", 1)
            compose.onNodeWithText("Circles").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.let { applyPreset(it, Preset.CIRCLES) == it } == true
            }
            controller.recreate()
            compose.awaitText("Pick a style")
            compose.onNodeWithText("Circles").assertIsSelected()
        }
    }

    @Test fun restartedGuideShowsCurrentChoicesAndChangesNothing() {
        val city = Place("Cluj-Napoca", 46.77, 23.6)
        val initial = applyPreset(LauncherConfig(), Preset.TERMINAL).copy(
            weather = WeatherConfig(place = city),
            notificationDots = true,
        )
        grantDefaultLauncher()
        grantNotificationAccess()
        startHome(initial).use { controller ->
            compose.awaitTag("home")
            controller.get().runOnUiThread { controller.get().startOnboarding() }
            compose.awaitText("Default launcher")
            compose.awaitText("Done")
            compose.onNodeWithText("Skip").assertDoesNotExist()

            advanceTo("Pick a style", 1)
            compose.onNodeWithText("Terminal").assertIsSelected()
            compose.onNodeWithText("Skip").assertDoesNotExist()

            advanceTo("Weather city", 1)
            compose.awaitText("Current city: ${city.name}")
            compose.onNodeWithText("Continue").assertIsDisplayed()
            compose.onNodeWithText("Skip").assertDoesNotExist()

            advanceTo("Double tap to lock", 1)
            advanceTo("Notification dots", 1)
            compose.awaitText("Done")
            compose.onNodeWithText("Skip").assertDoesNotExist()

            val saved = sliver().configStore.config.value!!
            assertEquals(initial.style, saved.style)
            assertEquals(city, saved.weather.place)
            assertEquals(true, saved.notificationDots)
        }
    }

    @Test fun homeAndScreenOffCannotCompleteTheGuideOrChangeHiddenConfig() {
        val hidden = HiddenConfig(requireAuth = true, secretWord = "private", apps = setOf(key("Atlas")))
        startGuide(LauncherConfig(hidden = hidden)).use { controller ->
            compose.awaitText("Default launcher")
            advanceTo("Gestures", 5)
            assertFalse(sliver().configStore.config.value!!.onboarded)
            sliver().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            controller.leaveAndReturn()
            compose.onNodeWithText("Gestures").assertIsDisplayed()
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            compose.awaitText("Default launcher")
            compose.onNodeWithTag("home").assertDoesNotExist()
            assertFalse(sliver().configStore.config.value!!.onboarded)
            assertEquals(hidden, sliver().configStore.config.value!!.hidden)
        }
    }

    @Test fun guideStepsWorkWithSystemAnimationsTurnedOff() {
        Settings.Global.putFloat(sliver().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        startGuide().use {
            compose.awaitText("Default launcher")
            skip()
            compose.awaitText("Pick a style")
            compose.onNodeWithText("Continue").performClick()
            compose.awaitText("Weather city")
        }
    }
}

package app.sliver.launcher

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.sliver.core.config.FontChoice
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.GestureEvent
import app.sliver.core.gesture.GesturePoint
import app.sliver.core.gesture.GestureRecognizer
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.launcher.data.ConfigStore
import app.sliver.launcher.ui.home.effectiveBindings
import app.sliver.launcher.ui.home.homeActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsReviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun twoConcurrentConfigStoreEditsBothSurvive() {
        val file = File(RuntimeEnvironment.getApplication().filesDir, "concurrent-config.json").apply { delete() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = ConfigStore(file, scope)
            runBlocking { store.config.filterNotNull().first() }
            // Two edits racing on the real store: each transform applies to the latest
            // config (DataStore's atomic update), so neither field is lost.
            runBlocking {
                withTimeout(10_000) {
                    val edits = listOf(
                        launch { store.update { it.copy(clock = it.clock.copy(text = it.clock.text.copy(sizeSp = 80f))) } },
                        launch {
                            store.update {
                                it.copy(clock = it.clock.copy(text = it.clock.text.copy(font = FontChoice.SERIF)))
                            }
                        },
                    )
                    edits.forEach { it.join() }
                    val saved = store.config.filterNotNull().first {
                        it.clock.text.sizeSp == 80f && it.clock.text.font == FontChoice.SERIF
                    }
                    assertEquals(80f, saved.clock.text.sizeSp)
                    assertEquals(FontChoice.SERIF, saved.clock.text.font)
                }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun aGestureBoundToAHiddenAppDoesNothingOnHome() {
        val hiddenKey = key("Cedar")
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(hiddenKey)),
            bindings = listOf(Binding(Trigger(Zone.HOME, Gesture.TAP), Action.LaunchApp(hiddenKey))),
        )
        val effective = effectiveBindings(config)
        assertEquals(Action.None, actionFor(effective, Trigger(Zone.HOME, Gesture.TAP)))

        val point = GesturePoint(100f, 100f)
        val recognizer = GestureRecognizer(effective)
        val fired = recognizer.onEvent(GestureEvent.Down(0, 1, point, Zone.HOME)) +
            recognizer.onEvent(GestureEvent.Up(20, 1, point)) +
            recognizer.onEvent(GestureEvent.Tick(1_000))
        assertTrue("hidden app gesture fired: $fired", fired.isEmpty())
        assertFalse(homeActions(config).contains(Action.LaunchApp(hiddenKey)))
    }

    @Test fun explicitNoneStillStopsTheClockFallbackToHome() {
        val hiddenKey = key("Cedar")
        val hiddenOnClock = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(hiddenKey)),
            bindings = listOf(
                Binding(Trigger(Zone.HOME, Gesture.TAP), Action.OpenDrawer),
                Binding(Trigger(Zone.CLOCK, Gesture.TAP), Action.LaunchApp(hiddenKey)),
            ),
        )
        assertEquals(Action.None, actionFor(effectiveBindings(hiddenOnClock), Trigger(Zone.CLOCK, Gesture.TAP)))
        assertEquals(Action.OpenDrawer, actionFor(effectiveBindings(hiddenOnClock), Trigger(Zone.DATE, Gesture.TAP)))

        val explicitNone = hiddenOnClock.copy(
            bindings = listOf(
                Binding(Trigger(Zone.HOME, Gesture.TAP), Action.OpenDrawer),
                Binding(Trigger(Zone.CLOCK, Gesture.TAP), Action.None),
            ),
        )
        assertEquals(Action.None, actionFor(effectiveBindings(explicitNone), Trigger(Zone.CLOCK, Gesture.TAP)))
    }

    private fun homeTalkBackLabels(config: LauncherConfig): List<String> {
        var labels: List<String> = emptyList()
        startHome(config).use {
            compose.awaitTag("home")
            labels = compose.onNodeWithTag("home").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].map { it.label }
        }
        return labels
    }

    @Test fun talkBackOmitsTheHiddenDrawerWhenAuthenticationIsRequired() {
        val hiddenKey = key("Cedar")
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(hiddenKey), requireAuth = true),
            bindings = listOf(
                Binding(Trigger(Zone.HOME, Gesture.SWIPE_UP), Action.OpenHiddenDrawer),
                Binding(Trigger(Zone.HOME, Gesture.SWIPE_DOWN), Action.OpenSettings),
                Binding(Trigger(Zone.HOME, Gesture.SWIPE_LEFT), Action.LaunchApp(hiddenKey)),
            ),
        )
        val labels = homeTalkBackLabels(config)
        assertEquals(listOf("Sliver settings"), labels)
        assertFalse(labels.contains("Open hidden apps"))
        assertFalse(homeActions(config).contains(Action.OpenHiddenDrawer))
    }

    @Test fun talkBackOffersTheHiddenDrawerWithoutAuthentication() {
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(key("Cedar")), requireAuth = false),
            bindings = listOf(Binding(Trigger(Zone.HOME, Gesture.SWIPE_UP), Action.OpenHiddenDrawer)),
        )
        val labels = homeTalkBackLabels(config)
        assertEquals(listOf("Open hidden apps"), labels)
    }

    @Test fun homeClockPageShowsALivePreview() {
        startHome().use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput { swipeUp() }
            compose.awaitTag("drawer")
            compose.onNodeWithText("Settings").performClick()
            compose.awaitText("Style")
            compose.onNodeWithText("Style").performClick()
            compose.onNodeWithTag("preview").assertIsDisplayed()
        }
    }
}

/** Screenshots of the home/clock preview at several dims, plus the icons page, for a readability check. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsPreviewScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun capture(activity: MainActivity, name: String) {
        val colors = intArrayOf(0xFFEAF2FA.toInt(), 0xFFFFF1DC.toInt(), 0xFFC9D9C4.toInt())
        compose.capture(activity, "build/screenshots/$name.png", colors)
    }

    private fun previewConfig(theme: ThemeMode, dim: Float) = LauncherConfig(
        style = StyleSpec(theme = theme, wallpaperDim = dim),
        favorites = listOf(key("Atlas"), key("Harbor"), key("Lumen"), key("Quill")),
    )

    private fun shoot(name: String, config: LauncherConfig, settingsRow: String) {
        startHome(config).use { controller ->
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput { swipeUp() }
            compose.awaitTag("drawer")
            compose.onNodeWithText("Settings").performClick()
            compose.awaitText("Style")
            compose.onNodeWithText(settingsRow).performClick()
            compose.awaitTag("preview")
            capture(controller.get(), name)
        }
    }

    @Test fun homeClockLightDim0() =
        shoot("settings_homeclock_light_dim0", previewConfig(ThemeMode.LIGHT, 0f), "Home")

    @Test fun homeClockLightDim03() =
        shoot("settings_homeclock_light_dim03", previewConfig(ThemeMode.LIGHT, 0.3f), "Home")

    @Test fun homeClockLightDim1() =
        shoot("settings_homeclock_light_dim1", previewConfig(ThemeMode.LIGHT, 1f), "Home")

    @Test fun homeClockDarkDim0() =
        shoot("settings_homeclock_dark_dim0", previewConfig(ThemeMode.DARK, 0f), "Home")

    @Test fun homeClockDarkDim03() =
        shoot("settings_homeclock_dark_dim03", previewConfig(ThemeMode.DARK, 0.3f), "Home")

    @Test fun homeClockDarkDim1() =
        shoot("settings_homeclock_dark_dim1", previewConfig(ThemeMode.DARK, 1f), "Home")

    @Test fun iconsLightDim1() =
        shoot("settings_icons_light_dim1", previewConfig(ThemeMode.LIGHT, 1f), "Style")
}

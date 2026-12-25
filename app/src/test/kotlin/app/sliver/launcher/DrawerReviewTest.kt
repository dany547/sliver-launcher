package app.sliver.launcher

import android.view.View
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppKey
import app.sliver.launcher.ui.common.noLearnInterceptor
import java.lang.reflect.Method
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class DrawerReviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun openDrawer() {
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
    }

    private fun tapSearch(times: Int = 1) {
        compose.onNodeWithTag("search").performTouchInput {
            repeat(times) { index ->
                if (index > 0) advanceEventTime(50)
                click()
            }
        }
    }

    private fun searchConfig(gesture: Gesture) = LauncherConfig(
        drawer = DrawerConfig(autoKeyboard = false),
        bindings = DefaultBindings + Binding(
            Trigger(Zone.DRAWER_SEARCH, gesture),
            Action.LaunchApp(AppKey("missing.app", "missing.app.Main", -123)),
        ),
    )

    @Test fun searchTapBindingDoesNotFocusTheField() {
        val config = LauncherConfig(
            drawer = DrawerConfig(autoKeyboard = false),
            bindings = DefaultBindings + Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.TAP), Action.ToggleFlashlight),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsNotFocused()
        }
    }

    @Test fun singleTapWithOnlyDoubleBoundFocusesTheField() {
        startHome(searchConfig(Gesture.DOUBLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch()
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
            compose.onNodeWithTag("searchCover").assertDoesNotExist()
            assertNull(ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun singleTapWithOnlyTripleBoundFocusesTheField() {
        startHome(searchConfig(Gesture.TRIPLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch()
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
            compose.onNodeWithTag("searchCover").assertDoesNotExist()
            assertNull(ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun doubleTapFiresItsActionWithoutFocus() {
        startHome(searchConfig(Gesture.DOUBLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch(2)
            compose.waitForIdle()
            assertEquals("This app is not available.", ShadowToast.getTextOfLatestToast())
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsNotFocused()
        }
    }

    @Test fun twoTapsWithOnlyTripleBoundDoNothing() {
        startHome(searchConfig(Gesture.TRIPLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch(2)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsNotFocused()
            assertNull(ShadowToast.getTextOfLatestToast())
        }
    }

    @Test fun tripleTapFiresItsActionWithoutFocus() {
        startHome(searchConfig(Gesture.TRIPLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch(3)
            compose.waitForIdle()
            assertEquals("This app is not available.", ShadowToast.getTextOfLatestToast())
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsNotFocused()
        }
    }

    @Test fun singleTapAfterDoubleTapFocusesAgain() {
        startHome(searchConfig(Gesture.DOUBLE_TAP)).use {
            compose.awaitTag("home")
            openDrawer()
            tapSearch(2)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsNotFocused()
            tapSearch()
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
        }
    }

    @Test fun secretInputForbidsSuggestionsAndPersonalDictionary() {
        val view = View(RuntimeEnvironment.getApplication())
        var info: EditorInfo? = null
        val request = object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                // Compose assigns these inside createInputConnection, after the wrapper starts.
                outAttributes.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                outAttributes.imeOptions = EditorInfo.IME_ACTION_GO
                return BaseInputConnection(view, false)
            }
        }
        val session = object : PlatformTextInputSession {
            override val view: View = view
            override suspend fun startInputMethod(request: PlatformTextInputMethodRequest): Nothing {
                val editor = EditorInfo().apply {
                    inputType = android.text.InputType.TYPE_CLASS_TEXT
                    imeOptions = 0
                }
                info = editor
                request.createInputConnection(editor)
                throw StopInput
            }
        }
        try {
            runBlocking { noLearnInterceptor().interceptStartInputMethod(request, session) }
            throw AssertionError("input session started without creating a connection")
        } catch (_: StopInput) {
        }
        val editor = requireNotNull(info)
        assertTrue(editor.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertTrue(editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    }

    @Test fun drawerSearchFieldForbidsSuggestionsWhenSecretWordIsSet() {
        val config = LauncherConfig(hidden = HiddenConfig(secretWord = "moss"))
        startHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            val view = findComposeView(controller.get().window.decorView)
            val info = EditorInfo()
            val connection = view.onCreateInputConnection(info)
            assertTrue(connection != null)
            assertTrue(info.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
            assertTrue(info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        }
    }

    @Test fun scrollingTheDrawerClearsSearchFocusAndRestoresGestures() {
        val config = LauncherConfig(
            bindings = DefaultBindings + Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.LONG_PRESS), Action.OpenSettings),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
            compose.onNodeWithTag("searchCover").assertDoesNotExist()
            compose.onNodeWithTag("drawer").performTouchInput { swipeUp(startY = bottom - 150f, endY = top + 150f) }
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onNodeWithText("Atlas").assertDoesNotExist()
            compose.onNodeWithTag("searchCover").assertExists()
            compose.onNodeWithTag("search").performTouchInput { longClick() }
            compose.awaitText("Style")
        }
    }

    @Test fun typingInTheListKeepsSearchFocus() = typingKeepsSearchFocus(DrawerLayout.LIST)

    @Test fun typingInTheGridKeepsSearchFocus() = typingKeepsSearchFocus(DrawerLayout.GRID)

    private fun typingKeepsSearchFocus(layout: DrawerLayout) {
        startHome(LauncherConfig(drawer = DrawerConfig(layout = layout))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
            for (letter in "atla") {
                compose.onNodeWithTag("search").performTextInput(letter.toString())
                compose.waitForIdle()
                compose.onNodeWithTag("search").assertIsFocused()
            }
        }
    }

    @Test fun dismissingTheKeyboardClearsSearchFocus() {
        startHome().use { controller ->
            compose.awaitTag("home")
            openDrawer()
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
            val view = findComposeView(controller.get().window.decorView)
            dispatchIme(view, true)
            compose.waitForIdle()
            dispatchIme(view, false)
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onNodeWithTag("searchCover").assertExists()
        }
    }

    private fun findComposeView(view: View): View {
        if (view.javaClass.name.contains("AndroidComposeView")) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                runCatching { findComposeView(view.getChildAt(i)) }.getOrNull()?.let { return it }
            }
        }
        error("no Compose view in ${view.javaClass.name}")
    }

    private fun dispatchIme(view: View, visible: Boolean) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), if (visible) Insets.of(0, 0, 0, 500) else Insets.NONE)
            .setVisible(WindowInsetsCompat.Type.ime(), visible)
            .build()
        val holderClass = Class.forName("androidx.compose.foundation.layout.WindowInsetsHolder")
        val mapField = holderClass.getDeclaredField("viewMap").apply { isAccessible = true }
        val update: Method = holderClass.getMethod("update", WindowInsetsCompat::class.java, Int::class.javaPrimitiveType)
        @Suppress("UNCHECKED_CAST")
        val holders = mapField.get(null) as Map<View, Any>
        if (holders.isEmpty()) {
            val companion = holderClass.getField("Companion").get(null)
            val holder = companion.javaClass.getMethod("getOrCreateFor", View::class.java).invoke(companion, view)
            update.invoke(holder, insets, 0)
        } else {
            holders.values.forEach { update.invoke(it, insets, 0) }
        }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
    }

    @Test fun manifestResizesForTheKeyboard() {
        startHome().use { controller ->
            val activity = controller.get()
            val info = activity.packageManager.getActivityInfo(activity.componentName, 0)
            assertEquals(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
            )
        }
    }

    @Test fun drawerAccessibilityActionsReuseGestureLabels() {
        val bindings = DefaultBindings + listOf(
            Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.OpenSettings),
            Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.LONG_PRESS), Action.ToggleFlashlight),
            Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.TAP), Action.OpenHiddenDrawer),
        )
        startHome(LauncherConfig(bindings = bindings)).use {
            compose.awaitTag("home")
            openDrawer()
            val labels = compose.onNodeWithTag("drawer").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].map(CustomAccessibilityAction::label)
            assertTrue("Sliver settings" in labels)
            assertTrue("Flashlight" in labels)
            assertTrue("Open hidden apps" in labels)
        }
    }

    @Test fun drawerAccessibilityActionsOmitHiddenWhenAuthIsOn() {
        val bindings = DefaultBindings + listOf(
            Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.TAP), Action.OpenHiddenDrawer),
            Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.OpenSettings),
        )
        val config = LauncherConfig(
            bindings = bindings,
            hidden = HiddenConfig(requireAuth = true),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            val labels = compose.onNodeWithTag("drawer").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].map(CustomAccessibilityAction::label)
            assertEquals(listOf("Sliver settings"), labels)
        }
    }

    @Test fun drawerIgnoresBindingsToHiddenApps() {
        val hiddenKey = key("Cedar")
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(hiddenKey)),
            bindings = DefaultBindings + listOf(
                Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.LaunchApp(hiddenKey)),
                Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.TAP), Action.LaunchApp(hiddenKey)),
            ),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            val labels = compose.onNodeWithTag("drawer").fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].map(CustomAccessibilityAction::label)
            assertFalse("Open an app" in labels)
            assertFalse(labels.any { it.contains("Cedar") })
            compose.onNodeWithTag("drawer").performTouchInput { swipeLeft() }
            compose.waitForIdle()
            compose.onNodeWithTag("drawer").assertExists()
            assertNull(ShadowToast.getTextOfLatestToast())
            compose.onNodeWithTag("search").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("search").assertIsFocused()
        }
    }

    @Test fun settingsEntryUsesLightWeight() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Settings").fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            assertEquals(FontWeight.Light, results.single().layoutInput.style.fontWeight)
        }
    }

    private object StopInput : RuntimeException()
}

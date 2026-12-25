package app.sliver.launcher

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import app.sliver.launcher.data.WallpaperChanger
import app.sliver.launcher.data.WallpaperCredit
import app.sliver.launcher.data.WallpaperError
import app.sliver.launcher.data.WallpaperState
import app.sliver.launcher.ui.settings.httpsUrlOrNull
import app.sliver.launcher.ui.settings.wallpaperFolderName
import app.sliver.launcher.ui.settings.wallpaperSourceToggle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A network-free changer whose state and calls a test controls. */
class FakeWallpaperChanger(initial: WallpaperState = WallpaperState()) : WallpaperChanger() {
    private val flow = MutableStateFlow(initial)
    override val state: StateFlow<WallpaperState> = flow
    var nextCalls = 0
        private set

    override fun next() {
        nextCalls++
    }

    fun emit(state: WallpaperState) {
        flow.value = state
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class WallpaperSettingsTransformTest {

    @Test fun lastSourceCannotBeTurnedOffOthersCan() {
        val only = LauncherConfig(wallpaper = WallpaperConfig(sources = setOf(WallpaperSource.OPENVERSE)))
        assertEquals(
            setOf(WallpaperSource.OPENVERSE),
            wallpaperSourceToggle(only, WallpaperSource.OPENVERSE, false).wallpaper.sources,
        )
        val two = wallpaperSourceToggle(only, WallpaperSource.MET, true)
        assertEquals(setOf(WallpaperSource.OPENVERSE, WallpaperSource.MET), two.wallpaper.sources)
        assertEquals(
            setOf(WallpaperSource.MET),
            wallpaperSourceToggle(two, WallpaperSource.OPENVERSE, false).wallpaper.sources,
        )
        val withCommons = wallpaperSourceToggle(only, WallpaperSource.COMMONS, true)
        assertEquals(setOf(WallpaperSource.OPENVERSE, WallpaperSource.COMMONS), withCommons.wallpaper.sources)
        assertEquals(
            setOf(WallpaperSource.OPENVERSE),
            wallpaperSourceToggle(withCommons, WallpaperSource.COMMONS, false).wallpaper.sources,
        )
    }

    @Test fun folderNameComesFromTheTreeUri() {
        assertEquals(
            "Download",
            wallpaperFolderName("content://com.android.externalstorage.documents/tree/primary%3ADownload"),
        )
        assertEquals(
            "Pictures",
            wallpaperFolderName("content://com.android.externalstorage.documents/tree/primary%3ADownload%2FPictures"),
        )
        assertNull(wallpaperFolderName(null))
        assertNull(wallpaperFolderName(" "))
    }

    @Test fun onlyHttpsLinksPass() {
        assertEquals("https://example.org/a", httpsUrlOrNull("https://example.org/a"))
        assertNull(httpsUrlOrNull("http://example.org/a"))
        assertNull(httpsUrlOrNull("https://"))
        assertNull(httpsUrlOrNull(""))
        assertNull(httpsUrlOrNull(null))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class WallpaperSettingsUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun openSettings() {
        compose.awaitTag("home")
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
        compose.onNodeWithText("Settings").performClick()
        compose.awaitText("Style")
    }

    private fun openWallpaper() {
        compose.onNodeWithText("Wallpaper").performClick()
        compose.awaitText("Daily wallpaper")
    }

    private fun openSources() {
        compose.onNodeWithText("Sources").performClick()
        compose.waitForIdle()
    }

    private fun openAdvanced() {
        compose.onNodeWithText("Advanced").performClick()
        compose.waitForIdle()
    }

    private fun stored(): LauncherConfig? = sliver().configStore.config.value

    @Test fun mainRowSubtitleIsOffUnlessDailyWithTheStyle() {
        startHome(
            LauncherConfig(
                wallpaper = WallpaperConfig(enabled = true, style = WallpaperStyle.MOUNTAINS),
            ),
        ).use {
            openSettings()
            compose.onNodeWithText("Daily · Mountains").assertExists()
        }
    }

    @Test fun mainRowSubtitleHasNoDailyStyleWhenOff() {
        startHome(
            LauncherConfig(
                wallpaper = WallpaperConfig(enabled = false, style = WallpaperStyle.MOUNTAINS),
            ),
        ).use {
            openSettings()
            compose.onNodeWithText("Wallpaper").assertExists()
            compose.onNodeWithText("Daily · Mountains").assertDoesNotExist()
        }
    }

    @Test fun warningShowsWhileOffAndDisappearsOnceOn() {
        startHome().use {
            openSettings()
            openWallpaper()
            compose
                .onNodeWithText("Replaces your current wallpaper. Sliver cannot restore the old one.")
                .assertExists()
            compose.onNodeWithText("Daily wallpaper").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.enabled == true }
            compose
                .onNodeWithText("Replaces your current wallpaper. Sliver cannot restore the old one.")
                .assertDoesNotExist()
        }
    }

    @Test fun warningIsAbsentWhenDailyStartsOn() {
        startHome(LauncherConfig(wallpaper = WallpaperConfig(enabled = true))).use {
            openSettings()
            openWallpaper()
            compose
                .onNodeWithText("Replaces your current wallpaper. Sliver cannot restore the old one.")
                .assertDoesNotExist()
        }
    }

    @Test fun folderSwitchIsLabelledForTalkBackAndItsTextAreaIsAtLeast48dp() {
        startHome().use {
            openSettings()
            openWallpaper()
            openSources()
            val switch = compose.onNodeWithContentDescription("My folder").fetchSemanticsNode()
            assertEquals(Role.Switch, switch.config[SemanticsProperties.Role])
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val textArea = compose.onNode(hasText("My folder") and hasClickAction()).fetchSemanticsNode()
            assertTrue(
                "folder text area is ${textArea.boundsInRoot.height / density}dp < 48dp",
                textArea.boundsInRoot.height >= 48f * density,
            )
        }
    }

    @Test fun dimmingLivesOnTheWallpaperPageNotOnStyle() {
        startHome().use {
            openSettings()
            compose.onNodeWithText("Style").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Wallpaper dimming").assertDoesNotExist()
        }
    }

    @Test fun styleToneAndDimmingStoreTheirChoices() {
        val config = LauncherConfig(
            style = app.sliver.core.config.StyleSpec(wallpaperDim = 0.3f),
            wallpaper = WallpaperConfig(style = WallpaperStyle.MINIMAL, tone = WallpaperTone.AUTO),
        )
        startHome(config).use {
            openSettings()
            openWallpaper()
            compose.onNodeWithText("Wallpaper dimming").assertExists()
            compose.onNodeWithText("Style").performClick()
            compose.onNodeWithText("Mountains").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.style == WallpaperStyle.MOUNTAINS }
            compose.onNodeWithText("Tone").performClick()
            compose.onNodeWithText("Dark").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.tone == WallpaperTone.DARK }
            val slider = compose.onNodeWithContentDescription("Wallpaper dimming").fetchSemanticsNode()
            slider.config[SemanticsActions.SetProgress].action?.invoke(0.6f)
            compose.waitUntil(10_000) { (stored()?.style?.wallpaperDim ?: 0.3f) > 0.5f }
        }
    }

    @Test fun customSearchFieldOnlyForCustomStyleAndSavesOnlyOnDemand() {
        startHome(LauncherConfig(wallpaper = WallpaperConfig(style = WallpaperStyle.MINIMAL))).use {
            openSettings()
            openWallpaper()
            compose.onNodeWithTag("wallpaperQuery").assertDoesNotExist()
            compose.onNodeWithText("Style").performClick()
            compose.onNodeWithText("Custom").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.style == WallpaperStyle.CUSTOM }
            compose.onNodeWithTag("wallpaperQuery").assertExists()
            compose.onNodeWithTag("wallpaperQuery").performTextInput("mountain lake")
            compose.waitForIdle()
            assertEquals("", stored()?.wallpaper?.query)
            compose.onNodeWithText("Search").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.query == "mountain lake" }
            compose.onNodeWithTag("wallpaperQuery").performTextClearance()
            compose.onNodeWithTag("wallpaperQuery").performTextInput("forest")
            compose.waitForIdle()
            assertEquals("mountain lake", stored()?.wallpaper?.query)
            compose.onNodeWithTag("wallpaperQuery").performImeAction()
            compose.waitUntil(10_000) { stored()?.wallpaper?.query == "forest" }
        }
    }

    @Test fun nextImageWorksWhileOffAndShowsProgressAndError() {
        val fake = FakeWallpaperChanger()
        sliver().wallpaperChanger = fake
        try {
            startHome(LauncherConfig(wallpaper = WallpaperConfig(enabled = false))).use {
                openSettings()
                openWallpaper()
                compose.onNodeWithText("Next image").performClick()
                compose.waitUntil(10_000) { fake.nextCalls == 1 }
                fake.emit(WallpaperState(working = true))
                compose.awaitText("Working…")
                fake.emit(WallpaperState(error = WallpaperError.NO_NETWORK))
                compose.awaitText("No connection. Your wallpaper is unchanged.")
            }
        } finally {
            sliver().wallpaperChanger = WallpaperChanger()
        }
    }

    @Test fun sourcesToggleAndTheLastOneStaysOn() {
        val config = LauncherConfig(wallpaper = WallpaperConfig(sources = setOf(WallpaperSource.OPENVERSE)))
        startHome(config).use {
            openSettings()
            openWallpaper()
            openSources()
            compose.onNodeWithText("Wikimedia Commons").assertExists()
            compose.onNodeWithText("Free photos from Wikimedia Commons").assertExists()
            compose.onNodeWithText("Free photos from Wikimedia, StockSnap and others").assertExists()
            compose.onNodeWithText("Classic art").assertExists()
            compose.onNodeWithText("Minimal images, works offline").assertExists()
            compose.onNodeWithText("Metropolitan Museum").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.sources?.contains(WallpaperSource.MET) == true }
            compose.onNodeWithText("Openverse").performClick()
            compose.waitUntil(10_000) {
                stored()?.wallpaper?.sources == setOf(WallpaperSource.MET)
            }
            // Turning the last source off must not stick; a later edit proves it was processed.
            compose.onNodeWithText("Metropolitan Museum").performClick()
            compose.onNodeWithText("Generated").performClick()
            compose.waitUntil(10_000) { stored()?.wallpaper?.sources?.contains(WallpaperSource.GENERATED) == true }
            assertTrue(WallpaperSource.MET in (stored()?.wallpaper?.sources ?: emptySet()))
        }
    }

    @Test fun folderWordsOpenThePickerAndTheChoiceIsStoredByName() {
        val uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload")
        startHome().use { controller ->
            val activity = controller.get()
            openSettings()
            openWallpaper()
            openSources()
            compose.onNodeWithText("No folder chosen").assertExists()
            compose.onNodeWithText("My folder").performClick()
            compose.waitForIdle()
            assertEquals(
                Intent.ACTION_OPEN_DOCUMENT_TREE,
                shadowOf(activity).peekNextStartedActivityForResult()?.intent?.action,
            )
            activity.onWallpaperFolderPicked(uri)
            compose.waitUntil(10_000) {
                stored()?.wallpaper?.folder == uri.toString() &&
                    WallpaperSource.FOLDER in (stored()?.wallpaper?.sources ?: emptySet())
            }
            compose.awaitText("Download")
        }
    }

    private fun credit(pageUrl: String?) = WallpaperCredit(
        title = "Alpine Lake",
        creator = "Ana Pop",
        license = "CC BY 4.0",
        licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
        pageUrl = pageUrl,
        source = WallpaperSource.OPENVERSE,
    )

    @Test fun mainPageStoresTargetAndAdvancedShowsCreditAndOpensHttpsPage() {
        val fake = FakeWallpaperChanger(WallpaperState(credit = credit("https://example.org/alpine-lake")))
        sliver().wallpaperChanger = fake
        try {
            val config = LauncherConfig(
                wallpaper = WallpaperConfig(enabled = true, target = WallpaperTarget.HOME, wifiOnly = true),
            )
            startHome(config).use { controller ->
                val activity = controller.get()
                openSettings()
                openWallpaper()
                compose.onNodeWithText("Alpine Lake · Ana Pop · CC BY 4.0").assertExists()
                compose.onNodeWithText("Show image on").performClick()
                compose.onNodeWithText("Both, same image").performClick()
                compose.waitUntil(10_000) { stored()?.wallpaper?.target == WallpaperTarget.BOTH }
                openAdvanced()
                compose.onNodeWithText("Show image on").assertDoesNotExist()
                compose.onNodeWithText("Ana Pop").assertExists()
                compose.onNodeWithText("CC BY 4.0").assertExists()
                compose.onNodeWithText("Wi-Fi only").performClick()
                compose.waitUntil(10_000) { stored()?.wallpaper?.wifiOnly == false }
                compose.onNodeWithText("Open image page").performClick()
                compose.waitForIdle()
                val started = shadowOf(activity).nextStartedActivity
                assertEquals(Intent.ACTION_VIEW, started?.action)
                assertEquals("https://example.org/alpine-lake", started?.dataString)
                // A non-HTTPS address never reaches an intent; the HTTPS one queues next.
                activity.openLink("http://example.org/nope")
                activity.openLink("https://example.org/missing-browser")
                compose.waitForIdle()
                assertEquals("https://example.org/missing-browser", shadowOf(activity).nextStartedActivity?.dataString)
            }
        } finally {
            sliver().wallpaperChanger = WallpaperChanger()
        }
    }

    @Test fun advancedHidesANonHttpsImagePage() {
        val fake = FakeWallpaperChanger(WallpaperState(credit = credit("http://example.org/alpine-lake")))
        sliver().wallpaperChanger = fake
        try {
            startHome(LauncherConfig(wallpaper = WallpaperConfig(enabled = true))).use {
                openSettings()
                openWallpaper()
                openAdvanced()
                compose.onNodeWithText("Ana Pop").assertExists()
                compose.onNodeWithText("Open image page").assertDoesNotExist()
            }
        } finally {
            sliver().wallpaperChanger = WallpaperChanger()
        }
    }

    @Test fun advancedSaysNoImageYetWithoutACredit() {
        val fake = FakeWallpaperChanger()
        sliver().wallpaperChanger = fake
        try {
            startHome(LauncherConfig(wallpaper = WallpaperConfig(enabled = true))).use {
                openSettings()
                openWallpaper()
                openAdvanced()
                compose.onNodeWithText("No image yet").assertExists()
                compose.onNodeWithText("Open image page").assertDoesNotExist()
            }
        } finally {
            sliver().wallpaperChanger = WallpaperChanger()
        }
    }
}

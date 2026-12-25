package app.sliver.launcher

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import app.sliver.core.config.AppOverride
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.IconSpec
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.Preset
import app.sliver.core.config.SortMode
import app.sliver.core.config.StatKind
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.TopRowConfig
import app.sliver.core.config.TopRowMode
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WeatherConfig
import app.sliver.core.config.applyPreset
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.rebind
import app.sliver.launcher.data.WallpaperChanger
import app.sliver.launcher.data.WallpaperCredit
import app.sliver.launcher.data.WallpaperState
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.system.LockService
import app.sliver.launcher.system.NotificationDots
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.Screen
import app.sliver.launcher.ui.settings.letterRailApplicable
import app.sliver.launcher.ui.settings.moveStatTransform
import app.sliver.launcher.ui.settings.statsToggleTransform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The stats transforms keep real list logic; the one-line field edits are inlined at their call sites. */
class SettingsV2TransformTest {

    @Test fun statsToggleAppendsAndMoveReorders() {
        var config = LauncherConfig(stats = listOf(StatKind.BATTERY))
        config = statsToggleTransform(StatKind.UPTIME)(config)
        config = statsToggleTransform(StatKind.MEMORY)(config)
        assertEquals(listOf(StatKind.BATTERY, StatKind.UPTIME, StatKind.MEMORY), config.stats)
        config = moveStatTransform(StatKind.MEMORY, -1)(config)
        assertEquals(listOf(StatKind.BATTERY, StatKind.MEMORY, StatKind.UPTIME), config.stats)
        config = statsToggleTransform(StatKind.BATTERY)(config)
        assertEquals(listOf(StatKind.MEMORY, StatKind.UPTIME), config.stats)
        // Moving the first stat up or an unchosen stat changes nothing.
        assertEquals(config, moveStatTransform(StatKind.MEMORY, -1)(config))
        assertEquals(config, moveStatTransform(StatKind.BATTERY, 1)(config))
    }

    @Test fun letterRailOnlyAppliesToAlphabeticalFlatLists() {
        assertTrue(letterRailApplicable(LauncherConfig()))
        assertFalse(letterRailApplicable(LauncherConfig(folders = true)))
        assertFalse(letterRailApplicable(LauncherConfig(drawer = DrawerConfig(sort = SortMode.RECENTLY_INSTALLED))))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsV2UiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun openSettings() {
        compose.awaitTag("home")
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
        compose.onNodeWithText("Settings").performClick()
        compose.awaitText("Style")
    }

    private fun openPage(row: String) {
        compose.onNodeWithText(row).performClick()
        compose.waitForIdle()
    }

    @Test fun mainShowsTheEightRowsWithValues() {
        startHome().use {
            openSettings()
            listOf("Style", "Wallpaper", "Home", "App list", "Gestures", "Hidden apps", "Access", "About and licences")
                .forEach { row ->
                    compose.onNodeWithText(row).assertExists()
                }
            compose.onNodeWithText("Presets").assertDoesNotExist()
            compose.onNodeWithText("Home and clock").assertDoesNotExist()
            compose.onNodeWithText("Icons and fonts").assertDoesNotExist()
            compose.onNodeWithText("Off: lock, notifications").assertExists()
        }
    }

    @Test fun mainPageOmitsTheWeatherCityWhenWeatherIsOff() {
        val config = LauncherConfig(
            weather = WeatherConfig(visible = false, place = Place("Cluj-Napoca", 46.77, 23.59)),
        )
        startHome(config).use {
            openSettings()
            compose.onNodeWithText("Clock on").assertExists()
            compose.onNodeWithText("Clock on · Cluj-Napoca").assertDoesNotExist()
        }
    }

    @Test fun hiddenAppsToggleStoresTheChoiceAndKeepsTheRow() {
        startHome().use {
            openSettings()
            openPage("Hidden apps")
            openPage("Hidden list")
            compose.onNodeWithText("Cedar").assertIsDisplayed()
            compose.onNodeWithText("Cedar").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.hidden?.apps?.contains(key("Cedar")) == true
            }
            compose.onNodeWithText("Cedar").assertIsDisplayed()
        }
    }

    private fun openHomeZone() {
        openSettings()
        openPage("Gestures")
        compose.onNodeWithText("Home screen").performClick()
        compose.waitForIdle()
    }

    @Test fun gestureSummaryUsesTheOverrideLabelForALaunchAppBinding() {
        val atlas = key("Atlas")
        val config = LauncherConfig(
            bindings = rebind(DefaultBindings, Trigger(Zone.HOME, Gesture.TAP), Action.LaunchApp(atlas)),
            overrides = listOf(AppOverride(atlas, label = "Renamed Atlas")),
        )
        startHome(config).use {
            openHomeZone()
            compose.onNodeWithText("Open Renamed Atlas").assertExists()
            compose.onNodeWithText("Open Atlas").assertDoesNotExist()
        }
    }

    @Test fun gestureSummaryDoesNotNameAHiddenLaunchApp() {
        val atlas = key("Atlas")
        val config = LauncherConfig(
            bindings = rebind(DefaultBindings, Trigger(Zone.HOME, Gesture.TAP), Action.LaunchApp(atlas)),
            hidden = HiddenConfig(apps = setOf(atlas)),
        )
        startHome(config).use {
            openHomeZone()
            compose.onNodeWithText("Open an app").assertExists()
            compose.onNodeWithText("Open Atlas").assertDoesNotExist()
        }
    }

    @Test fun stylePresetsAreOneLineAndApply() {
        startHome().use {
            openSettings()
            openPage("Style")
            compose.onNodeWithTag("preview").assertExists()
            compose.onNodeWithText("Circles").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.drawer?.layout?.name == "GRID"
            }
        }
    }

    @Test fun iconShapeShowsPercentForOtherValuesAndOffersRounded() {
        val config = LauncherConfig(style = StyleSpec(icon = IconSpec(cornerPercent = 33)))
        startHome(config).use {
            openSettings()
            openPage("Style")
            compose.onNodeWithText("33%").assertExists()
            compose.onNodeWithText("Icon shape").performClick()
            compose.onNodeWithText("Rounded").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.style?.icon?.cornerPercent == 25
            }
        }
    }

    @Test fun appListHidesColumnsForListAndShowsThemForGrid() {
        startHome().use {
            openSettings()
            openPage("App list")
            compose.onNodeWithText("Grid columns").assertDoesNotExist()
            compose.onNodeWithText("Layout").performClick()
            compose.onNodeWithText("Grid").performClick()
            compose.awaitText("Grid columns")
        }
    }

    @Test fun appListHidesLetterIndexWhenFoldersAreOn() {
        startHome(LauncherConfig(folders = true)).use {
            openSettings()
            openPage("App list")
            compose.onNodeWithText("Letter index").assertDoesNotExist()
            compose.onNodeWithText("Automatic folders").assertExists()
        }
    }

    @Test fun bestMatchCharactersRowShowsOnlyWhenEnabledAndSavesFive() {
        startHome().use {
            openSettings()
            openPage("App list")
            openPage("Advanced")
            compose.onNodeWithText("Characters before opening").assertDoesNotExist()
            compose.onNodeWithText("Open the best match").performClick()
            compose.awaitText("Characters before opening")
            compose.onNodeWithText("Characters before opening").performClick()
            compose.onNodeWithText("5").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.drawer?.autoLaunchBestChars == 5
            }
        }
    }

    @Test fun hiddenListLookSetsBestMatchCharactersOnItsOwnDrawerConfig() {
        startHome().use {
            openSettings()
            openPage("Hidden apps")
            compose.onNodeWithText("Own look").performClick()
            compose.awaitText("Hidden list look")
            openPage("Hidden list look")
            compose.onNodeWithText("Characters before opening").assertDoesNotExist()
            compose.onNodeWithText("Open the best match").performClick()
            compose.awaitText("Characters before opening")
            compose.onNodeWithText("Characters before opening").performClick()
            compose.onNodeWithText("5").performClick()
            compose.waitUntil(10_000) {
                val config = sliver().configStore.config.value
                config?.hidden?.drawer?.autoLaunchBestChars == 5 && config.drawer.autoLaunchBestChars == 3
            }
        }
    }

    @Test fun topRowCountOnlyShowsWhenTheRowIsOn() {
        startHome().use {
            openSettings()
            openPage("App list")
            openPage("Top row")
            compose.onNodeWithText("Count").assertDoesNotExist()
            compose.onNode(hasText("Top row") and hasClickAction()).performClick()
            compose.onNodeWithText("Recent").performClick()
            compose.awaitText("Count")
        }
    }

    @Test fun dotsWithoutNotificationAccessSavesTheWishAndOpensTheSystemScreen() {
        startHome().use { controller ->
            openSettings()
            openPage("Home")
            compose.onNodeWithText("Notification access needed").assertExists()
            compose.onNodeWithText("Notification dots").performClick()
            compose.waitUntil(10_000) { sliver().configStore.config.value?.notificationDots == true }
            val shadow = shadowOf(controller.get())
            val component = ComponentName(sliver(), NotificationDots::class.java).flattenToString()
            var intent = shadow.nextStartedActivity
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, intent?.action)
            assertEquals(
                component,
                intent?.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME),
            )
            // Still missing access: the row says so and tapping opens the system screen again.
            compose.onNodeWithText("Notification access needed").assertExists()
            compose.onNodeWithText("Notification dots").performClick()
            intent = shadow.nextStartedActivity
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, intent?.action)
            assertEquals(
                component,
                intent?.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME),
            )
        }
    }

    @Test fun restrictedSettingsRowShowsWhileNotificationAccessIsOff() {
        val context = RuntimeEnvironment.getApplication()
        val lockService = ComponentName(context, LockService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, lockService,
        )
        try {
            startHome().use {
                openSettings()
                openPage("Access")
                compose.onNodeWithText("Allow restricted settings").assertExists()
                compose.onNodeWithText("If Android blocks access").assertExists()
            }
        } finally {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null)
        }
    }

    private class FakeWeather(val result: List<Place>?) : WeatherRepository() {
        val queries = mutableListOf<String>()
        override suspend fun search(name: String): List<Place>? = result.also { queries.add(name) }
    }

    private fun openWeatherSearch() {
        openSettings()
        openPage("Home")
        openPage("Weather")
    }

    @Test fun weatherTypingAloneDoesNotSearchTheImeActionDoes() {
        val fake = FakeWeather(emptyList())
        sliver().weatherRepository = fake
        try {
            startHome().use {
                openWeatherSearch()
                compose.onNodeWithTag("weatherCity").performTextInput("Nowhere")
                compose.waitForIdle()
                assertTrue("typing alone searched: ${fake.queries}", fake.queries.isEmpty())
                compose.onNodeWithText("No city found").assertDoesNotExist()
                compose.onNodeWithTag("weatherCity").performImeAction()
                compose.awaitText("No city found")
                assertEquals(listOf("Nowhere"), fake.queries)
                compose.onNodeWithText("Search failed. Check the connection and try again.")
                    .assertDoesNotExist()
                compose.onNodeWithText("Weather data by Open-Meteo.com").assertExists()
            }
        } finally {
            sliver().weatherRepository = WeatherRepository()
        }
    }

    @Test fun weatherSearchButtonShowsTheFailureMessage() {
        val fake = FakeWeather(null)
        sliver().weatherRepository = fake
        try {
            startHome().use {
                openWeatherSearch()
                compose.onNodeWithTag("weatherCity").performTextInput("Offline")
                compose.onNodeWithText("Search").performClick()
                compose.awaitText("Search failed. Check the connection and try again.")
                assertEquals(listOf("Offline"), fake.queries)
                compose.onNodeWithText("No city found").assertDoesNotExist()
            }
        } finally {
            sliver().weatherRepository = WeatherRepository()
        }
    }

    @Test fun weatherEditingCancelsRunningSearchAndSearchStaysDisabledWhileRunning() {
        val gate = CompletableDeferred<List<Place>?>()
        var cancelled = false
        val paris = Place("Paris, France", 48.85, 2.35)
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place>? = if (name == "London") {
                try {
                    gate.await()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            } else listOf(paris)
        }
        try {
            startHome().use {
                openWeatherSearch()
                compose.onNodeWithTag("weatherCity").performTextInput("London")
                compose.onNodeWithText("Search").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("Search").assertIsNotEnabled()
                compose.onNodeWithTag("weatherCity").performTextClearance()
                compose.onNodeWithTag("weatherCity").performTextInput("Paris")
                compose.waitUntil(10_000) { cancelled }
                gate.complete(listOf(Place("London, UK", 51.5, -0.12)))
                compose.waitForIdle()
                compose.onNodeWithText("London, UK").assertDoesNotExist()
                compose.onNodeWithText("Search failed. Check the connection and try again.").assertDoesNotExist()
                compose.onNodeWithText("Search").assertIsEnabled().performClick()
                compose.awaitText(paris.name)
                compose.onNodeWithText("London, UK").assertDoesNotExist()
            }
        } finally {
            sliver().weatherRepository = WeatherRepository()
        }
    }

    @Test fun pickingASearchResultStoresThePlace() {
        val place = Place("Cluj-Napoca, Cluj County, Romania", 46.77, 23.59)
        val fake = FakeWeather(listOf(place))
        sliver().weatherRepository = fake
        try {
            startHome().use {
                openWeatherSearch()
                compose.onNodeWithTag("weatherCity").performTextInput("Cluj")
                compose.onNodeWithText("Search").performClick()
                compose.awaitText(place.name)
                compose.onNodeWithText("46.77, 23.59").assertDoesNotExist()
                compose.onNodeWithText(place.name).performClick()
                compose.waitUntil(10_000) {
                    sliver().configStore.config.value?.weather?.place == place
                }
                compose.awaitText("Remove city")
            }
        } finally {
            sliver().weatherRepository = WeatherRepository()
        }
    }
}

/** Every settings page in light, dark, Romanian and at font scale 2.0. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsV2ScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun bitmapOf(activity: MainActivity): Bitmap =
        compose.captureBitmap(activity, intArrayOf(Color.WHITE, Color.WHITE))

    private fun capture(activity: MainActivity, name: String) {
        compose.capture(activity, "build/screenshots/v2/$name.png", intArrayOf(Color.WHITE, Color.WHITE))
    }

    @Test fun wallpaperNeverShowsBetweenSettingsPages() {
        startHome(LauncherConfig(style = StyleSpec(theme = ThemeMode.DARK))).use { controller ->
            val activity = controller.get()
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            compose.awaitTag("home")
            activity.runOnUiThread { model.screen = Screen.SETTINGS }
            compose.awaitText("Style")
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            for (route in listOf(Route(Page.ACCESS), null)) {
                activity.runOnUiThread { if (route != null) model.push(route) else model.back(false) }
                repeat(12) { frame ->
                    compose.mainClock.advanceTimeByFrame()
                    val shot = compose.captureBitmap(activity, intArrayOf(Color.RED, Color.RED))
                    val pixel = shot.getPixel(shot.width / 2, shot.height * 9 / 10)
                    assertTrue("wallpaper visible in frame $frame of $route", Color.red(pixel) < 60)
                }
            }
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun stylePreviewFollowsTheRealLayoutWhenThePresetChanges() {
        val config = applyPreset(LauncherConfig(style = StyleSpec(theme = ThemeMode.LIGHT)), Preset.CIRCLES)
        startHome(config).use { controller ->
            val activity = controller.get()
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            compose.awaitTag("home")
            activity.runOnUiThread {
                model.routes = listOf(Route(Page.MAIN), Route(Page.STYLE))
                model.screen = Screen.SETTINGS
            }
            compose.onNodeWithTag("preview").assertExists()
            val before = bitmapOf(activity)
            compose.onNodeWithText("Text").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.drawer?.layout == DrawerLayout.LIST
            }
            val after = bitmapOf(activity)
            var differing = 0
            for (y in (before.height * 0.1).toInt() until (before.height * 0.38).toInt()) {
                for (x in 0 until before.width) {
                    if (before.getPixel(x, y) != after.getPixel(x, y)) differing++
                }
            }
            assertTrue("preview band did not change with the Text preset: $differing", differing > 2000)
        }
    }

    private fun shootAll(prefix: String, theme: ThemeMode) {
        val config = LauncherConfig(
            style = StyleSpec(theme = theme),
            weather = WeatherConfig(place = Place("Cluj-Napoca", 46.77, 23.59)),
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 5),
            stats = listOf(StatKind.BATTERY, StatKind.MEMORY),
            hidden = HiddenConfig(drawer = DrawerConfig()),
            wallpaper = WallpaperConfig(
                enabled = true, style = WallpaperStyle.MOUNTAINS,
                sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.MET),
                target = WallpaperTarget.BOTH,
            ),
        )
        sliver().wallpaperChanger = FakeWallpaperChanger(
            WallpaperState(
                credit = WallpaperCredit(
                    title = "Alpine Lake", creator = "Ana Pop", license = "CC BY 4.0",
                    licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
                    pageUrl = "https://example.org/alpine-lake", source = WallpaperSource.OPENVERSE,
                ),
            ),
        )
        try {
        startHome(config).use { controller ->
            val activity = controller.get()
            val model = ViewModelProvider(activity)[LauncherModel::class.java]
            compose.awaitTag("home")
            Page.entries.forEach { page ->
                activity.runOnUiThread {
                    model.routes = listOf(Route(Page.MAIN), Route(page))
                    model.screen = Screen.SETTINGS
                }
                compose.waitForIdle()
                capture(activity, "${prefix}_${page.name.lowercase()}")
            }
        }
        } finally {
            sliver().wallpaperChanger = WallpaperChanger()
        }
    }

    @Test fun light() = shootAll("v2_light", ThemeMode.LIGHT)

    @Test fun dark() = shootAll("v2_dark", ThemeMode.DARK)

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun romanian() = shootAll("v2_ro_light", ThemeMode.LIGHT)

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun largeFont() = shootAll("v2_dark_font200", ThemeMode.DARK)
}

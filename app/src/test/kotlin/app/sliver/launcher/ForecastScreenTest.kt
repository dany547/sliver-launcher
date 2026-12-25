package app.sliver.launcher

import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.up
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.StatKind
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.TemperatureUnit
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.WeatherConfig
import app.sliver.core.weather.ForecastDay
import app.sliver.core.weather.Weather
import app.sliver.launcher.data.DeviceStats
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.data.WeatherState
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Screen
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class ForecastScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val place = Place("Cluj-Napoca, Cluj, Romania", 46.76667, 23.6)
    private val now: Long = Instant.parse("2026-01-05T10:00:00Z").toEpochMilli()
    private val sentence = "7 degrees, Cloudy, high 9 degrees, low 2 degrees."

    private class FakeRepository(
        override val state: MutableStateFlow<WeatherState>,
        private val nowValue: Long,
        private val refreshAction: suspend (Place, Boolean) -> Unit = { _, _ -> },
    ) : WeatherRepository() {
        val forcedRefreshes = AtomicInteger()
        override fun now(): Long = nowValue
        override suspend fun refresh(place: Place, force: Boolean) {
            if (force) forcedRefreshes.incrementAndGet()
            refreshAction(place, force)
        }
        override fun nextRefreshDelay(place: Place): Long = 60_000L
    }

    private fun days(): List<ForecastDay> = listOf(
        ForecastDay("2026-01-04", 61, 99.0, 88.0),
        ForecastDay("2026-01-05", 3, 9.0, 2.0),
        ForecastDay("2026-01-06", 61, 11.0, 4.0),
        ForecastDay("2026-01-07", 1, 10.0, 3.0),
        ForecastDay("2026-01-08", 0, 12.0, 5.0),
        ForecastDay("2026-01-09", 95, 13.0, 6.0),
    )

    private fun weather(
        fetchedAt: Long = now - 60_000L,
        dayList: List<ForecastDay> = days(),
        offset: Int = 7_200,
    ) = Weather(7.0, 3, 9.0, 2.0, fetchedAt, dayList, offset)

    private fun config(
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
        place: Place = this.place,
        style: StyleSpec = StyleSpec(),
    ) = LauncherConfig(
        style = style,
        weather = WeatherConfig(visible = true, place = place, unit = unit),
    )

    private fun freshRepository(): FakeRepository =
        FakeRepository(MutableStateFlow(WeatherState(place, weather())), now).also {
            sliver().weatherRepository = it
        }

    private fun openForecastDirectly(activity: MainActivity) {
        val model = ViewModelProvider(activity)[LauncherModel::class.java]
        activity.runOnUiThread { model.screen = Screen.FORECAST }
    }

    private fun tapWeatherLine() {
        compose.awaitText("7° Cloudy  9° / 2°")
        compose.onNodeWithContentDescription(sentence).performClick()
        compose.awaitTag("forecast")
    }

    @Test
    fun tappingTheWeatherLineOpensTheForecast() {
        freshRepository()
        startHome(config()).use {
            compose.awaitTag("home")
            tapWeatherLine()
            compose.onNodeWithText("Cluj-Napoca, Cluj, Romania").assertIsDisplayed()
            compose.onNodeWithText("7°").assertIsDisplayed()
            compose.onAllNodesWithText("Cloudy").assertCountEquals(2)
            compose.onNodeWithText("Today").assertIsDisplayed()
            compose.onNodeWithText("Tue").assertIsDisplayed()
            compose.onNodeWithText("9° / 2°").assertIsDisplayed()
            compose.onNodeWithText("13° / 6°").assertExists()
            compose.onNodeWithText("99° / 88°").assertDoesNotExist()
            compose.onNodeWithText("Weather data by Open-Meteo.com").assertExists()
            compose.onNodeWithContentDescription("Today, Cloudy, high 9 degrees, low 2 degrees.")
                .assertIsDisplayed()
            compose.onNodeWithContentDescription("Tue, Light rain, high 11 degrees, low 4 degrees.")
                .assertExists()
        }
    }

    @Test
    fun weatherLineIsAButtonWithA48dpTargetAndClickLabel() {
        freshRepository()
        startHome(config()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            val node = compose.onNodeWithContentDescription(sentence).fetchSemanticsNode()
            assertEquals(Role.Button, node.config[SemanticsProperties.Role])
            assertEquals("Open 5-day forecast", node.config[SemanticsActions.OnClick].label)
            val density = sliver().resources.displayMetrics.density
            assertTrue(node.boundsInRoot.height >= 48f * density - 1f)
        }
    }

    @Test
    fun swipeFromTheWeatherLineStillOpensTheAppList() {
        freshRepository()
        startHome(config()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            compose.onNodeWithContentDescription(sentence).performTouchInput {
                swipeUp(startY = centerY, endY = centerY - 600f)
            }
            compose.awaitTag("drawer")
        }
    }

    @Test
    fun longPressFromTheWeatherLineStillReachesItsBinding() {
        freshRepository()
        startHome(config()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            compose.onNodeWithContentDescription(sentence).performTouchInput { longClick() }
            compose.awaitText("Style")
        }
    }

    @Test
    fun doubleTapOnTheWeatherLineOpensTheForecastLikeAFavouriteLaunches() {
        freshRepository()
        startHome(config()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            compose.onNodeWithContentDescription(sentence).performTouchInput { doubleClick() }
            compose.awaitTag("forecast")
        }
    }

    @Test
    fun backAndHomeButtonReturnToHome() {
        freshRepository()
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            tapWeatherLine()
            val activity = controller.get()
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.awaitTag("home")
            tapWeatherLine()
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            controller.newIntent(intent)
            compose.awaitTag("home")
        }
    }

    @Test
    fun swipeDownAtTheTopReturnsHome() {
        freshRepository()
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitTag("forecast")
            compose.onNodeWithTag("forecast").performTouchInput { swipeDown() }
            compose.awaitTag("home")
        }
    }

    @Test
    fun emptyStateShowsOneSentenceAndRetryRefreshes() {
        val state = MutableStateFlow(WeatherState(place, null))
        val repository = FakeRepository(state, now) { requested, force ->
            if (force) state.value = WeatherState(requested, weather())
        }
        sliver().weatherRepository = repository
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitTag("forecast")
            compose.onNodeWithText("Weather is not available right now.").assertIsDisplayed()
            compose.onNodeWithText("Retry").performClick()
            compose.awaitText("9° / 2°")
            assertEquals(1, repository.forcedRefreshes.get())
        }
    }

    @Test
    fun staleDataIsNotShownAsCurrent() {
        val stale = weather(fetchedAt = now - 7 * 60 * 60 * 1000L)
        sliver().weatherRepository = FakeRepository(MutableStateFlow(WeatherState(place, stale)), now)
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitTag("forecast")
            compose.onNodeWithText("Weather is not available right now.").assertIsDisplayed()
            compose.onNodeWithText("7°").assertDoesNotExist()
        }
    }

    @Test
    fun openingWithAnOldCacheTriggersOneForcedRefresh() {
        val state = MutableStateFlow(WeatherState(place, weather(dayList = emptyList())))
        val repository = FakeRepository(state, now) { requested, force ->
            if (force) state.value = WeatherState(requested, weather())
        }
        sliver().weatherRepository = repository
        startHome(config()).use {
            compose.awaitTag("home")
            tapWeatherLine()
            compose.awaitText("9° / 2°")
            compose.waitForIdle()
            assertEquals(1, repository.forcedRefreshes.get())
        }
    }

    @Test
    fun fahrenheitFlowsToTheCurrentTemperatureAndRows() {
        freshRepository()
        startHome(config(TemperatureUnit.FAHRENHEIT)).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitText("45°")
            compose.onNodeWithText("48° / 36°").assertExists()
        }
    }

    @Test
    fun todayUsesTheDateAtThePlaceAfterMidnight() {
        val lateNow = Instant.parse("2026-01-05T22:30:00Z").toEpochMilli()
        val lateWeather = Weather(7.0, 3, 9.0, 2.0, lateNow - 60_000L, days(), 7_200)
        sliver().weatherRepository =
            FakeRepository(MutableStateFlow(WeatherState(place, lateWeather)), lateNow)
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitText("Today")
            compose.onNodeWithText("11° / 4°").assertExists()
            compose.onNodeWithText("99° / 88°").assertDoesNotExist()
            compose.onNodeWithContentDescription("Today, Light rain, high 11 degrees, low 4 degrees.")
                .assertExists()
        }
    }

    @Test
    fun longPlaceNameDoesNotPushOutTheTemperatures() {
        val longPlace = Place(
            "A Very Long Place Name That Keeps Going, Somewhere Far Away, Romania", 1.0, 2.0,
        )
        sliver().weatherRepository =
            FakeRepository(MutableStateFlow(WeatherState(longPlace, weather())), now)
        startHome(config(place = longPlace)).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitText("9° / 2°")
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun romanianForecastUsesAziAndTheRomanianLabels() {
        freshRepository()
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitText("Azi")
            compose.onAllNodesWithText("Actualizat la ", substring = true).assertCountEquals(1)
            compose.onNodeWithText("Date meteo de la Open-Meteo.com").assertExists()
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun forecastScrollsAtFontScaleTwo() {
        freshRepository()
        startHome(config()).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitTag("forecast")
            compose.onNodeWithTag("forecast").performTouchInput {
                swipeUp(startY = centerY, endY = centerY - 500f)
            }
            compose.onNodeWithText("Weather data by Open-Meteo.com").assertExists()
            compose.onAllNodesWithText("9° / 2°").assertCountEquals(1)
        }
    }

    private fun assertTextNotTruncated(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        node.assertExists()
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]?.action?.invoke(results)
        assertTrue("truncated: $text", !results.single().didOverflowWidth)
    }

    private fun extremeTemps(unit: TemperatureUnit, highC: Double, lowC: Double, expected: String) {
        val day = ForecastDay("2026-01-05", 61, highC, lowC)
        val extreme = Weather(-5.0, 61, highC, lowC, now - 60_000L, listOf(day), 7_200)
        sliver().weatherRepository =
            FakeRepository(MutableStateFlow(WeatherState(place, extreme)), now)
        startHome(config(unit)).use { controller ->
            compose.awaitTag("home")
            openForecastDirectly(controller.get())
            compose.awaitTag("forecast")
            compose.onNodeWithTag("forecast").performTouchInput {
                swipeUp(startY = centerY, endY = centerY - 300f)
            }
            assertTextNotTruncated(expected)
            compose.onNodeWithText(expected, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w360dp-h640dp-xhdpi")
    fun coldTempsFitAtFontScale1() = extremeTemps(TemperatureUnit.CELSIUS, -12.0, -20.0, "-12° / -20°")

    @Test
    @Config(sdk = [37], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun coldTempsFitAtFontScale2() = extremeTemps(TemperatureUnit.CELSIUS, -12.0, -20.0, "-12° / -20°")

    @Test
    @Config(sdk = [37], qualifiers = "w360dp-h640dp-xhdpi")
    fun hotTempsFitAtFontScale1() =
        extremeTemps(TemperatureUnit.FAHRENHEIT, 40.0, 37.2, "104° / 99°")

    @Test
    @Config(sdk = [37], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun hotTempsFitAtFontScale2() =
        extremeTemps(TemperatureUnit.FAHRENHEIT, 40.0, 37.2, "104° / 99°")

    @Test
    fun weatherTargetKeepsWeatherStatsAndDateInPlace() {
        freshRepository()
        sliver().deviceStats = object : DeviceStats() {
            override fun read(kind: StatKind): String? =
                if (kind == StatKind.BATTERY) "Battery 50%" else null
        }
        startHome(config().copy(stats = listOf(StatKind.BATTERY))).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            compose.awaitText("Battery 50%")
            val density = sliver().resources.displayMetrics.density
            val button = compose.onNodeWithContentDescription(sentence).fetchSemanticsNode().boundsInRoot
            val text = compose.onNodeWithText("7° Cloudy  9° / 2°", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val stats = compose.onNodeWithText("Battery 50%", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val locale = sliver().resources.configuration.locales[0]
            val expectedDate = SimpleDateFormat(
                DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale,
            ).format(Date()).replaceFirstChar { it.titlecase(locale) }
            val date = compose.onNodeWithText(expectedDate, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            // The 48dp target starts at the weather text and does not reach the date above it.
            assertTrue(button.height >= 48f * density - 1f)
            assertTrue(button.top >= date.bottom - 1f)
            assertEquals(text.top - 2f * density, button.top, density)
            // The stats line sits right below the weather text, not below the 48dp box.
            val gapDp = (stats.top - text.bottom) / density
            assertEquals(4f, gapDp, 1.5f)
            // The lower part of the target, over where the stats line is drawn, still taps through.
            compose.onNodeWithContentDescription(sentence).performTouchInput {
                down(Offset(centerX, height - 4f))
                up()
            }
            compose.awaitTag("forecast")
        }
    }

    @Test
    fun forecastDarkScreenshot() = forecastScreenshot("forecast_dark", ThemeMode.DARK)

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
    fun forecastLightScreenshot() = forecastScreenshot("forecast_light", ThemeMode.LIGHT)

    private fun forecastScreenshot(name: String, theme: ThemeMode) {
        freshRepository()
        startHome(config(style = StyleSpec(theme = theme))).use { controller ->
            compose.awaitTag("home")
            tapWeatherLine()
            compose.onNodeWithText("Today").assertIsDisplayed()
            val colors = intArrayOf(0xFF2B3A55.toInt(), 0xFF7A5C61.toInt(), 0xFF1E2A26.toInt())
            compose.capture(controller.get(), "../../shots/$name.png", colors)
        }
    }
}

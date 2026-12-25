package app.sliver.launcher

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.Place
import app.sliver.core.config.WeatherConfig
import app.sliver.core.model.AppEntry
import app.sliver.core.weather.Weather
import app.sliver.launcher.data.AppSource
import app.sliver.launcher.data.LaunchHistory
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.data.WeatherState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class HomeFixesTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val place = Place("Cluj-Napoca, Cluj, Romania", 46.76667, 23.6)

    private class FakeRepository(
        override val state: MutableStateFlow<WeatherState>,
        private val refreshAction: suspend (Place) -> Unit = {},
    ) : WeatherRepository() {
        override suspend fun refresh(place: Place, force: Boolean) = refreshAction(place)
        override fun nextRefreshDelay(place: Place): Long = 60_000L
    }

    private fun weatherConfig() = LauncherConfig(weather = WeatherConfig(visible = true, place = place))

    private fun testApp(name: String) = AppEntry(key(name), name, 0L)

    @Test fun rimeFogWeatherCodeShowsRimeFog() {
        val state = MutableStateFlow(
            WeatherState(place, Weather(7.0, 48, 9.0, 2.0, System.currentTimeMillis())),
        )
        sliver().weatherRepository = FakeRepository(state)
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Rime fog  9° / 2°")
        }
    }

    @Test fun freshWeatherShowsWithPostRefreshClockRead() {
        val weather = MutableStateFlow(WeatherState())
        var refreshReturned = false
        var readsAfterRefresh = 0
        val repository = object : WeatherRepository() {
            override val state: MutableStateFlow<WeatherState> = weather
            override fun now(): Long {
                if (!refreshReturned) return 2_000L
                readsAfterRefresh += 1
                return if (readsAfterRefresh == 1) 2_500L else 3_500L
            }
            override suspend fun refresh(place: Place, force: Boolean) {
                state.value = WeatherState(place, Weather(7.0, 3, 9.0, 2.0, fetchedAt = 3_000L))
                refreshReturned = true
            }
            override fun nextRefreshDelay(place: Place): Long = 60_000L
        }
        sliver().weatherRepository = repository
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.waitUntil(2_000) {
                compose.onAllNodesWithText("7° Cloudy  9° / 2°").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test fun singularDegreesUseOneDegreeWording() {
        val state = MutableStateFlow(
            WeatherState(place, Weather(1.0, 3, 1.0, 0.0, System.currentTimeMillis())),
        )
        sliver().weatherRepository = FakeRepository(state)
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.awaitText("1° Cloudy  1° / 0°")
            compose.onNodeWithContentDescription("1 degree, Cloudy, high 1 degree, low 0 degrees.")
                .assertIsDisplayed()
        }
    }

    @Test fun hidingAnAppWhileTheDrawerIsOpenRemovesIt() {
        val atlas = testApp("Atlas")
        val cedar = testApp("Cedar")
        startHome(apps = listOf(atlas, cedar)).use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput { swipeUp() }
            compose.awaitTag("drawer")
            compose.awaitText("Cedar")
            runBlocking {
                sliver().configStore.update { it.copy(hidden = HiddenConfig(apps = setOf(cedar.key))) }
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Cedar").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test fun letterRailBubbleClearsWhenLettersChangeMidDrag() {
        val apps = MutableStateFlow(listOf(testApp("Atlas"), testApp("Beacon")))
        sliver().appSource = object : AppSource {
            override val apps = apps
        }
        sliver().launchHistory = LaunchHistory()
        runBlocking { sliver().configStore.update { it.copy(onboarded = true) } }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        Robolectric.buildActivity(MainActivity::class.java, intent).setup().use {
            compose.awaitTag("home")
            compose.onNodeWithTag("home").performTouchInput { swipeUp() }
            compose.awaitTag("drawer")
            compose.awaitTag("letterRail")
            compose.onNodeWithTag("letterRail").performTouchInput {
                down(Offset(centerX, centerY))
            }
            compose.waitForIdle()
            compose.onNodeWithTag("letterBubble", useUnmergedTree = true).assertExists()
            apps.value = listOf(testApp("Atlas"), testApp("Beacon"), testApp("Cedar"))
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Cedar").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("letterBubble", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
        }
    }
}

package app.sliver.launcher

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.launcher.data.AppSource
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.system.NotificationDots
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class OnboardingScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val dark = LauncherConfig(style = StyleSpec(theme = ThemeMode.DARK))
    private val light = LauncherConfig(style = StyleSpec(theme = ThemeMode.LIGHT))
    private val cities = listOf(
        Place("Cluj-Napoca, Romania", 46.77, 23.6),
        Place("Bucharest, Romania", 44.43, 26.1),
        Place("Sibiu, Romania", 45.8, 24.15),
    )

    @Before fun prepareEnvironment() {
        shadowOf(sliver().getSystemService(RoleManager::class.java)!!).addAvailableRole(RoleManager.ROLE_HOME)
        sliver().weatherRepository = object : WeatherRepository() {
            override suspend fun search(name: String): List<Place> = cities
        }
    }

    private fun startGuide(config: LauncherConfig): ActivityController<MainActivity> {
        sliver().appSource = object : AppSource {
            override val apps = MutableStateFlow(TestApps)
        }
        runBlocking { sliver().configStore.update { config.copy(onboarded = false) } }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return Robolectric.buildActivity(MainActivity::class.java, intent).setup()
    }

    private fun capture(activity: MainActivity, name: String) {
        compose.capture(activity, "build/screenshots/onboarding/$name.png")
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun captureAllSteps(
        prefix: String,
        config: LauncherConfig,
        skipLabel: String = "Skip",
        continueLabel: String = "Continue",
        searchLabel: String = "Search",
        circlesLabel: String = "Circles",
        squaresLabel: String? = null,
        terminalLabel: String? = null,
        helpAction: String = "Android blocks it?",
        backLabel: String = "Back",
        restrictedTitle: String = "Allow restricted settings",
        captureRestricted: Boolean = false,
        captureDoneDots: Boolean = false,
    ) {
        startGuide(config).use { controller ->
            val activity = controller.get()
            compose.awaitTag("onboardingProgress")
            capture(activity, "${prefix}_01_launcher")

            tap(skipLabel)
            capture(activity, "${prefix}_02_style_text")
            tap(circlesLabel)
            capture(activity, "${prefix}_02_style_circles")
            if (squaresLabel != null) {
                tap(squaresLabel)
                capture(activity, "${prefix}_02_style_squares")
            }
            if (terminalLabel != null) {
                tap(terminalLabel)
                capture(activity, "${prefix}_02_style_terminal")
            }

            tap(continueLabel)
            capture(activity, "${prefix}_03_weather")
            compose.onNodeWithTag("onboardingCity").performTextInput("Cluj")
            tap(searchLabel)
            compose.awaitText(cities.first().name)
            capture(activity, "${prefix}_03_weather_results")

            tap(skipLabel)
            capture(activity, "${prefix}_04_lock")
            if (captureRestricted) {
                tap(helpAction)
                compose.awaitText(restrictedTitle)
                capture(activity, "${prefix}_04_restricted")
            }

            tap(skipLabel)
            capture(activity, "${prefix}_05_dots")
            if (captureRestricted) {
                tap(helpAction)
                compose.awaitText(restrictedTitle)
                capture(activity, "${prefix}_05_restricted")
                tap(backLabel)
            }
            if (captureDoneDots) {
                val manager = sliver().getSystemService(NotificationManager::class.java)!!
                shadowOf(manager).setNotificationListenerAccessGranted(ComponentName(sliver(), NotificationDots::class.java), true)
                controller.pause().stop()
                controller.restart().start().resume().visible()
                compose.waitForIdle()
                tap("Turn on")
                compose.awaitText("Done")
                capture(activity, "${prefix}_05_dots_done")
                tap(continueLabel)
            } else {
                tap(skipLabel)
            }

            capture(activity, "${prefix}_06_gestures")
        }
    }

    @Test fun allStepsDark() = captureAllSteps(
        prefix = "dark",
        config = dark,
        squaresLabel = "Squares",
        terminalLabel = "Terminal",
        captureRestricted = true,
        captureDoneDots = true,
    )

    @Test fun allStepsLight() = captureAllSteps(
        prefix = "light",
        config = light,
    )

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun allStepsRomanian() = captureAllSteps(
        prefix = "ro",
        config = dark,
        skipLabel = "Sari peste",
        continueLabel = "Continuă",
        searchLabel = "Caută",
        circlesLabel = "Cercuri",
        helpAction = "Android îl blochează?",
        backLabel = "Înapoi",
        restrictedTitle = "Permite setările restricționate",
        captureRestricted = true,
    )

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2f)
    fun allStepsFontScale200() = captureAllSteps(
        prefix = "font200",
        config = dark,
        captureRestricted = true,
    )

    @Test
    @Config(sdk = [37], qualifiers = "w891dp-h411dp-land-xhdpi")
    fun allStepsLandscape() = captureAllSteps(
        prefix = "land",
        config = dark,
        captureRestricted = true,
    )

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi", fontScale = 2f)
    fun romanianFontScale200() = captureAllSteps(
        prefix = "ro_font200",
        config = dark,
        skipLabel = "Sari peste",
        continueLabel = "Continuă",
        searchLabel = "Caută",
        circlesLabel = "Cercuri",
        helpAction = "Android îl blochează?",
        backLabel = "Înapoi",
        restrictedTitle = "Permite setările restricționate",
        captureRestricted = true,
    )
}

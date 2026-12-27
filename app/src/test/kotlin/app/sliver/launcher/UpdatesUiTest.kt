package app.sliver.launcher

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.UpdateConfig
import app.sliver.core.config.UpdateMode
import app.sliver.launcher.data.UpdateError
import app.sliver.launcher.data.UpdateInfo
import app.sliver.launcher.data.UpdatePhase
import app.sliver.launcher.data.UpdateState
import app.sliver.launcher.data.Updater
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.Screen
import java.text.DateFormat as JavaDateFormat
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class FakeUpdater(
    initial: UpdateState = UpdateState(),
    var canInstallValue: Boolean = true,
) : Updater {
    val flow = MutableStateFlow(initial)
    override val state: StateFlow<UpdateState> = flow
    var checkCalls = 0
    var installCalls = 0
    var confirmationShownCalls = 0

    override fun check() {
        checkCalls++
    }

    override fun install() {
        installCalls++
    }

    override fun canInstall(): Boolean = canInstallValue

    override fun confirmationShown() {
        confirmationShownCalls++
        flow.value = flow.value.copy(confirmation = null)
    }

    override fun onConfigChanged(config: LauncherConfig) = Unit

    fun set(state: UpdateState) {
        flow.value = state
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class UpdatesUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before fun grantReceiverPermissionOnOlderSdk() {
        if (Build.VERSION.SDK_INT < 33) {
            shadowOf(sliver()).grantPermissions("${sliver().packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        }
    }

    private val info = UpdateInfo(
        "0.3.7",
        "Faster search.\n- Fewer bugs.",
        12_345_678L,
        "https://github.com/example/sliver/releases/tag/v0.3.7",
    )

    private fun installFake(state: UpdateState = UpdateState(), canInstall: Boolean = true): FakeUpdater =
        FakeUpdater(state, canInstall).also { sliver().updater = it }

    private fun config(mode: UpdateMode, theme: ThemeMode = ThemeMode.SYSTEM) = LauncherConfig(
        style = StyleSpec(theme = theme),
        updates = UpdateConfig(mode),
    )

    private fun openUpdatesDirectly(activity: MainActivity) {
        val model = ViewModelProvider(activity)[LauncherModel::class.java]
        activity.runOnUiThread {
            model.routes = listOf(Route(Page.MAIN), Route(Page.UPDATES))
            model.screen = Screen.SETTINGS
        }
    }

    private fun openSettingsMain() {
        compose.awaitTag("home")
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
        compose.onNodeWithText("Settings").performClick()
        compose.awaitText("Style")
    }

    @Test
    fun mainRowShowsAvailableVersionAboveAbout() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use {
            openSettingsMain()
            compose.onNodeWithText("Updates").assertExists()
            compose.onNodeWithText("0.3.7 available").assertExists()
            compose.onNodeWithText("Updates").performClick()
            compose.awaitText("Check now")
        }
    }

    @Test
    fun mainRowShowsModeWhenNothingIsAvailable() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.OFF)).use {
            openSettingsMain()
            // Wallpaper is also off, so "Off" appears twice; the Updates row is one of them.
            compose.onAllNodesWithText("Off").assertCountEquals(2)
        }
    }

    @Test
    fun mainRowShowsAutomaticWhenUpToDate() {
        installFake()
        startHome(config(UpdateMode.AUTO)).use {
            openSettingsMain()
            compose.onNodeWithText("Automatic").assertExists()
        }
    }

    @Test
    fun pageShowsEveryState() {
        val fake = installFake()
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Check now")
            compose.onNodeWithText("Installed version").assertIsDisplayed()
            val installed = sliver().packageManager.getPackageInfo(sliver().packageName, 0).versionName.orEmpty()
            compose.onNodeWithText(installed).assertIsDisplayed()
            compose.onNodeWithText("Not checked yet").assertIsDisplayed()
            compose.onNodeWithText("Sliver checks once a day and tells you when a new version is available.")
                .assertIsDisplayed()
            compose.onNodeWithText("Install 0.3.7").assertDoesNotExist()

            fake.set(UpdateState(phase = UpdatePhase.CHECKING))
            compose.awaitText("Checking…")

            val today = System.currentTimeMillis()
            fake.set(UpdateState(checkedAt = today))
            val time = DateFormat.getTimeFormat(sliver()).format(Date(today))
            compose.awaitText("Up to date · last checked $time")

            val checkedAt = 1_700_000_000_000L
            fake.set(UpdateState(checkedAt = checkedAt))
            val dateTime = JavaDateFormat.getDateTimeInstance(
                JavaDateFormat.MEDIUM, JavaDateFormat.SHORT, sliver().resources.configuration.locales[0],
            ).format(Date(checkedAt))
            compose.awaitText("Up to date · last checked $dateTime")

            val errors = mapOf(
                UpdateError.NO_NETWORK to "No connection. Try again.",
                UpdateError.LIMIT_REACHED to "GitHub limit reached. Try again later.",
                UpdateError.BAD_RELEASE to "The latest release is not usable.",
                UpdateError.FAILED to "Something went wrong.",
            )
            errors.forEach { (error, text) ->
                fake.set(UpdateState(error = error))
                compose.awaitText(text)
            }

            fake.set(UpdateState(available = info))
            compose.awaitText("Install 0.3.7")
            val size = Formatter.formatShortFileSize(sliver(), info.sizeBytes)
            compose.onNodeWithText(size).assertIsDisplayed()
            compose.onNodeWithText("Faster search.", substring = true).assertIsDisplayed()
            compose.onNodeWithText("- Fewer bugs.", substring = true).assertIsDisplayed()
            compose.onNodeWithText("View on GitHub").assertIsDisplayed()

            val installErrors = mapOf(
                UpdateError.NOT_ALLOWED to "Installing updates is not allowed.",
                UpdateError.VERIFY_FAILED to "The download did not pass verification.",
                UpdateError.INSTALL_FAILED to "Installation failed.",
            )
            installErrors.forEach { (error, text) ->
                fake.set(UpdateState(available = info, error = error))
                compose.awaitText(text)
                // The error is on the Install row below, not on Check now.
                compose.onNodeWithText("0.3.7 available").assertIsDisplayed()
                val checkRow = compose.onNodeWithText("0.3.7 available").fetchSemanticsNode().boundsInRoot
                val installRow = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
                assertTrue(installRow.top >= checkRow.bottom - 1f)
            }
            fake.set(UpdateState(available = info))

            fake.set(UpdateState(available = info, phase = UpdatePhase.DOWNLOADING, progress = 0.42f))
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("42%", substring = true).fetchSemanticsNodes().isNotEmpty()
            }

            fake.set(UpdateState(available = info, phase = UpdatePhase.INSTALLING))
            compose.awaitText("Installing…")
        }
    }

    @Test
    fun modeIsSavedAndCheckNowCallsTheUpdater() {
        val fake = installFake()
        startHome(config(UpdateMode.OFF)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Check now")
            compose.onNodeWithText("Notify").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.updates?.mode == UpdateMode.NOTIFY
            }
            compose.onNodeWithText(
                "Sliver checks once a day and tells you when a new version is available.",
            ).assertIsDisplayed()
            compose.onNodeWithText("Check now").performClick()
            compose.waitUntil(10_000) { fake.checkCalls == 1 }
        }
    }

    @Test
    fun pickingAutomaticWithoutPermissionOpensUnknownSourcesAndShowsTheRow() {
        installFake(canInstall = false)
        startHome(config(UpdateMode.OFF)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Check now")
            compose.onNodeWithText("Allow Sliver to install updates").assertDoesNotExist()
            compose.onNodeWithText("Automatic").performClick()
            compose.waitUntil(10_000) {
                sliver().configStore.config.value?.updates?.mode == UpdateMode.AUTO
            }
            compose.onNodeWithText("Allow Sliver to install updates").assertIsDisplayed()
            val started = shadowOf(controller.get()).nextStartedActivity
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, started?.action)
            assertEquals("package:${sliver().packageName}", started?.dataString)
        }
    }

    @Test
    fun installTapWithoutPermissionOpensSettingsAndNothingInstallsUntilRetried() {
        val fake = installFake(UpdateState(available = info), canInstall = false)
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Install 0.3.7")
            compose.onNodeWithText("Allow Sliver to install updates").assertIsDisplayed()
            compose.onNodeWithText("Install 0.3.7").performClick()
            compose.waitForIdle()
            assertEquals(0, fake.installCalls)
            val started = shadowOf(controller.get()).nextStartedActivity
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, started?.action)

            fake.canInstallValue = true
            controller.pause()
            controller.resume()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Allow Sliver to install updates")
                    .fetchSemanticsNodes().isEmpty()
            }
            assertEquals(0, fake.installCalls)
            compose.onNodeWithText("Install 0.3.7").performClick()
            compose.waitUntil(10_000) { fake.installCalls == 1 }
            assertNull(shadowOf(controller.get()).nextStartedActivity)
        }
    }

    @Test
    fun installTapWithPermissionInstallsWithoutOpeningSettings() {
        val fake = installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Install 0.3.7")
            compose.onNodeWithText("Allow Sliver to install updates").assertDoesNotExist()
            compose.onNodeWithText("Install 0.3.7").performClick()
            compose.waitUntil(10_000) { fake.installCalls == 1 }
        }
    }

    @Test
    fun viewOnGitHubOpensTheReleasePage() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("View on GitHub")
            compose.onNodeWithText("View on GitHub").performClick()
            compose.waitForIdle()
            val started = shadowOf(controller.get()).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started?.action)
            assertEquals(info.pageUrl, started?.dataString)
        }
    }

    @Test
    fun homeLineIsShownWithA48dpButtonAndOpensUpdates() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use {
            compose.awaitTag("home")
            compose.awaitText("Update 0.3.7")
            val node = compose.onNodeWithContentDescription("Update 0.3.7").fetchSemanticsNode()
            assertEquals(Role.Button, node.config[SemanticsProperties.Role])
            assertEquals("Open Updates", node.config[SemanticsActions.OnClick].label)
            val density = sliver().resources.displayMetrics.density
            assertTrue(node.boundsInRoot.height >= 48f * density - 1f)
            compose.onNodeWithContentDescription("Update 0.3.7").performClick()
            compose.awaitText("Check now")
            compose.onNodeWithText("Updates").assertIsDisplayed()
        }
    }

    @Test
    fun homeLineIsHiddenWhenUpdatesAreOff() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.OFF)).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            compose.onNodeWithText("Update 0.3.7").assertDoesNotExist()
        }
    }

    @Test
    fun homeLineIsHiddenWhenUpToDate() {
        installFake()
        startHome(config(UpdateMode.NOTIFY)).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            compose.onNodeWithText("Update 0.3.7").assertDoesNotExist()
        }
    }

    @Test
    fun installRowStaysTappableWhileIdleAfterConfirmation() {
        val fake = installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Install 0.3.7")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/confirm"))
            fake.set(UpdateState(available = info, phase = UpdatePhase.IDLE, confirmation = intent))
            compose.waitUntil(10_000) { fake.confirmationShownCalls == 1 }
            compose.waitForIdle()
            // Back in IDLE the row shows the size again and a tap calls install() to restart it.
            val size = Formatter.formatShortFileSize(sliver(), info.sizeBytes)
            compose.onNodeWithText(size).assertIsDisplayed()
            assertEquals(0, fake.installCalls)
            compose.onNodeWithText("Install 0.3.7").performClick()
            compose.waitUntil(10_000) { fake.installCalls == 1 }
        }
    }

    @Test
    fun confirmationIsStartedOnceAndCleared() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/confirm"))
        val fake = installFake(UpdateState(available = info, confirmation = intent))
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            compose.waitUntil(10_000) { fake.confirmationShownCalls >= 1 }
            compose.waitForIdle()
            val started = shadowOf(controller.get()).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started?.action)
            assertEquals("https://example.org/confirm", started?.dataString)
            assertEquals(1, fake.confirmationShownCalls)
            assertNull(shadowOf(controller.get()).nextStartedActivity)
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun romanianHomeLineAndPage() {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY)).use { controller ->
            compose.awaitTag("home")
            compose.awaitText("Actualizare 0.3.7")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Verifică acum")
            compose.onNodeWithText("Anunță-mă").assertIsDisplayed()
            compose.onNodeWithText("Automat").assertIsDisplayed()
            compose.onNodeWithText("Actualizări").assertIsDisplayed()
            compose.onNodeWithText("Instalează 0.3.7").assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [30], qualifiers = "w411dp-h891dp-xhdpi")
    fun automaticOnOldAndroidBehavesLikeNotify() {
        installFake()
        startHome(config(UpdateMode.AUTO)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.onNodeWithText("behaves like Notify", substring = true).assertIsDisplayed()
            compose.onNodeWithText("confirm each install", substring = true).assertIsDisplayed()
        }
    }

    private val shotsDir = "build/screenshots"

    @Test
    fun updatesDarkScreenshot() = updatesScreenshot("updates_dark", ThemeMode.DARK)

    @Test
    fun updatesLightScreenshot() = updatesScreenshot("updates_light", ThemeMode.LIGHT)

    private fun updatesScreenshot(name: String, theme: ThemeMode) {
        installFake(UpdateState(available = info, checkedAt = 1_700_000_000_000L))
        startHome(config(UpdateMode.NOTIFY, theme)).use { controller ->
            compose.awaitTag("home")
            openUpdatesDirectly(controller.get())
            compose.awaitText("Install 0.3.7")
            compose.capture(controller.get(), "$shotsDir/$name.png")
        }
    }

    @Test
    fun homeDarkScreenshot() = homeScreenshot("home_dark", ThemeMode.DARK, bright = false)

    @Test
    @Config(sdk = [37], shadows = [BrightWallpaper::class], qualifiers = "w411dp-h891dp-xhdpi")
    fun homeLightScreenshot() = homeScreenshot("home_light", ThemeMode.LIGHT, bright = true)

    private fun homeScreenshot(name: String, theme: ThemeMode, bright: Boolean) {
        installFake(UpdateState(available = info))
        startHome(config(UpdateMode.NOTIFY, theme)).use { controller ->
            compose.awaitTag("home")
            compose.awaitText("Update 0.3.7")
            val colors = if (bright) {
                intArrayOf(0xFFEAF2FA.toInt(), 0xFFFFF1DC.toInt(), 0xFFC9D9C4.toInt())
            } else {
                intArrayOf(0xFF2B3A55.toInt(), 0xFF7A5C61.toInt(), 0xFF1E2A26.toInt())
            }
            compose.capture(controller.get(), "$shotsDir/$name.png", colors)
        }
    }
}

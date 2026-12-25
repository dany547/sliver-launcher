package app.sliver.launcher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Preset
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.applyPreset
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** A wallpaper that Android reports as bright enough for dark text. */
@Implements(WallpaperManager::class)
class BrightWallpaper {
    @Implementation
    fun getWallpaperColors(which: Int): WallpaperColors {
        val white = Color.valueOf(Color.WHITE)
        return WallpaperColors(white, white, white, WallpaperColors.HINT_SUPPORTS_DARK_TEXT)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val dark = LauncherConfig(
        style = StyleSpec(theme = ThemeMode.DARK),
        favorites = listOf(key("Atlas"), key("Harbor"), key("Lumen"), key("Quill")),
    )
    private val light = dark.copy(style = dark.style.copy(theme = ThemeMode.LIGHT))
    private fun grid(preset: Preset) = applyPreset(dark, preset)

    /** Home is transparent, so it is drawn over a synthetic wallpaper. */
    private fun capture(activity: MainActivity, name: String, bright: Boolean = false) {
        val colors = if (bright) intArrayOf(0xFFEAF2FA.toInt(), 0xFFFFF1DC.toInt(), 0xFFC9D9C4.toInt())
        else intArrayOf(0xFF2B3A55.toInt(), 0xFF7A5C61.toInt(), 0xFF1E2A26.toInt())
        compose.capture(activity, "build/screenshots/$name.png", colors)
    }

    private fun shoot(name: String, config: LauncherConfig, bright: Boolean = false, steps: () -> Unit = {}) {
        startHome(config).use { controller ->
            compose.awaitTag("home")
            compose.awaitText("Atlas")
            steps()
            capture(controller.get(), name, bright)
        }
    }

    private fun drawer() {
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
    }

    private fun settings(page: String? = null) {
        drawer()
        compose.onNodeWithText("Settings").performClick()
        compose.awaitText("Style")
        if (page != null) {
            compose.onNodeWithText(page).performClick()
            compose.awaitTag("preview")
        }
    }

    @Test fun launcherIcon() {
        val icon = RuntimeEnvironment.getApplication().getDrawable(R.mipmap.ic_launcher)!!
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        val file = File("build/screenshots/launcher_icon.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun homeDark() = shoot("home_dark", dark)
    @Test
    @Config(sdk = [37], shadows = [BrightWallpaper::class])
    fun homeLight() = shoot("home_light", light, bright = true)
    @Test fun homeDarkBrightWallpaper() = shoot("home_dark_bright_wallpaper", dark, bright = true)
    @Test fun drawerListDark() = shoot("drawer_list_dark", dark) { drawer() }
    @Test fun drawerListLight() = shoot("drawer_list_light", light) { drawer() }
    @Test fun drawerGridCircles() = shoot("drawer_grid_circles_dark", grid(Preset.CIRCLES)) { drawer() }
    @Test fun drawerGridSquares() = shoot("drawer_grid_squares_dark", grid(Preset.SQUARES)) { drawer() }
    @Test fun terminalHome() = shoot("terminal_home_dark", grid(Preset.TERMINAL))
    @Test fun terminalDrawer() = shoot("terminal_drawer_dark", grid(Preset.TERMINAL)) { drawer() }
    @Test fun settingsMain() = shoot("settings_main_dark", dark) { settings() }
    @Test fun settingsIcons() = shoot("settings_icons_dark", grid(Preset.CIRCLES)) { settings("Style") }

    private val wallpaperDark = dark.copy(
        wallpaper = WallpaperConfig(
            enabled = true, style = WallpaperStyle.MOUNTAINS,
            sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.MET),
            target = WallpaperTarget.BOTH,
        ),
    )

    private fun wallpaperPage() {
        drawer()
        compose.onNodeWithText("Settings").performClick()
        compose.awaitText("Style")
        compose.onNodeWithText("Wallpaper").performClick()
        compose.awaitText("Daily wallpaper")
    }

    @Test fun wallpaperPageDark() = shoot("wallpaper_dark", wallpaperDark) { wallpaperPage() }

    @Test fun wallpaperSourcesDark() = shoot("wallpaper_sources_dark", wallpaperDark) {
        wallpaperPage()
        compose.onNodeWithText("Sources").performClick()
        compose.awaitText("Openverse")
    }

    @Test fun wallpaperAdvancedDark() = shoot("wallpaper_advanced_dark", wallpaperDark) {
        wallpaperPage()
        compose.onNodeWithText("Advanced").performClick()
        compose.waitForIdle()
    }

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun wallpaperPageRomanian() = shoot("wallpaper_ro", wallpaperDark) {
        drawer()
        compose.onNodeWithText("Setări").performClick()
        compose.awaitText("Gesturi")
        compose.onNodeWithText("Imagine de fundal").performClick()
        compose.awaitText("Imagine de fundal zilnică")
    }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun wallpaperPageNarrowLargeFont() = shoot("wallpaper_320dp_font200", wallpaperDark) { wallpaperPage() }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun drawerGridNarrowLargeFont() = shoot("drawer_grid_320dp_font200", grid(Preset.CIRCLES)) { drawer() }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun drawerSixColumnsNarrowLargeFont() = shoot(
        "drawer_grid6_320dp_font200",
        grid(Preset.SQUARES).copy(drawer = DrawerConfig(layout = DrawerLayout.GRID, columns = 6)),
    ) { drawer() }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi")
    fun drawerSixColumnsNarrow() = shoot(
        "drawer_grid6_320dp",
        grid(Preset.SQUARES).copy(drawer = DrawerConfig(layout = DrawerLayout.GRID, columns = 6)),
    ) { drawer() }

    @Test
    @Config(sdk = [37], qualifiers = "ro-w411dp-h891dp-xhdpi")
    fun settingsMainRomanian() = shoot("settings_main_ro", dark) {
        drawer()
        compose.onNodeWithText("Setări").performClick()
        compose.awaitText("Gesturi")
    }

    @Test
    @Config(sdk = [37], qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun homeNarrowLargeFont() = shoot("home_320dp_font200", dark)
}

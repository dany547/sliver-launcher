package app.sliver.core.config

import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppKey
import org.junit.Assert.assertEquals
import org.junit.Test

class PresetsTest {
    private val fav = AppKey("fav", "Fav", 0)
    private val other = AppKey("other", "Other", 10)

    private fun sourceConfig() = LauncherConfig(
        style = StyleSpec(
            theme = ThemeMode.DARK,
            dynamicColor = true,
            wallpaperDim = 0.8f,
            icon = IconSpec(
                sizeDp = 40f,
                cornerPercent = 25,
                borderDp = 3f,
                borderAlpha = 0.8f,
                fill = IconFill.TINTED,
                letterCount = 2,
                letter = TextSpec(FontChoice.SERIF, 26f, 500, 0.2f),
            ),
            label = TextSpec(FontChoice.SYSTEM, 16f, 500, 0.1f),
            list = TextSpec(FontChoice.SERIF, 30f, 600, -0.05f),
        ),
        clock = ClockConfig(
            visible = false,
            showDate = false,
            use24h = true,
            align = HorizontalAlign.END,
            text = TextSpec(FontChoice.SERIF, 88f, 400, 0.3f),
        ),
        drawer = DrawerConfig(
            layout = DrawerLayout.LIST,
            columns = 5,
            showLabels = false,
            sort = SortMode.RECENTLY_INSTALLED,
            searchVisible = false,
            autoKeyboard = true,
            autoLaunchSingle = true,
            autoLaunchBest = true,
            autoLaunchBestChars = 4,
        ),
        hidden = HiddenConfig(
            apps = setOf(fav),
            requireAuth = true,
            secretWord = "open",
            drawer = DrawerConfig(
                layout = DrawerLayout.GRID,
                columns = 5,
                showLabels = false,
                sort = SortMode.RECENTLY_INSTALLED,
                searchVisible = false,
                autoKeyboard = true,
                autoLaunchSingle = true,
                autoLaunchBest = true,
                autoLaunchBestChars = 5,
            ),
        ),
        favorites = listOf(fav, other),
        overrides = listOf(AppOverride(fav, label = "Custom", glyph = "C")),
        bindings = listOf(
            Binding(Trigger(Zone.HOME, Gesture.TRIPLE_TAP), Action.OpenSearch),
            Binding(Trigger(Zone.DRAWER, Gesture.LONG_PRESS), Action.LaunchApp(fav)),
        ),
    )

    @Test fun everyPresetPreservesNonPresetFields() {
        val original = sourceConfig()
        for (preset in Preset.entries) {
            val result = applyPreset(original, preset)
            assertEquals("theme for $preset", original.style.theme, result.style.theme)
            assertEquals("dynamicColor for $preset", original.style.dynamicColor, result.style.dynamicColor)
            assertEquals("wallpaperDim for $preset", original.style.wallpaperDim, result.style.wallpaperDim)
            assertEquals("icon.fill for $preset", original.style.icon.fill, result.style.icon.fill)
            assertEquals("icon.borderAlpha for $preset", original.style.icon.borderAlpha, result.style.icon.borderAlpha)
            assertEquals("icon.letterCount for $preset", original.style.icon.letterCount, result.style.icon.letterCount)
            assertEquals("clock.visible for $preset", original.clock.visible, result.clock.visible)
            assertEquals("clock.showDate for $preset", original.clock.showDate, result.clock.showDate)
            assertEquals("clock.use24h for $preset", original.clock.use24h, result.clock.use24h)
            assertEquals("clock.align for $preset", original.clock.align, result.clock.align)
            assertEquals("hidden for $preset", original.hidden, result.hidden)
            assertEquals("favorites for $preset", original.favorites, result.favorites)
            assertEquals("overrides for $preset", original.overrides, result.overrides)
            assertEquals("bindings for $preset", original.bindings, result.bindings)
            assertEquals("drawer.sort for $preset", original.drawer.sort, result.drawer.sort)
            assertEquals("drawer.columns for $preset", original.drawer.columns, result.drawer.columns)
            assertEquals("drawer.showLabels for $preset", original.drawer.showLabels, result.drawer.showLabels)
            assertEquals("drawer.searchVisible for $preset", original.drawer.searchVisible, result.drawer.searchVisible)
            assertEquals("drawer.autoKeyboard for $preset", original.drawer.autoKeyboard, result.drawer.autoKeyboard)
            assertEquals("drawer.autoLaunchSingle for $preset", original.drawer.autoLaunchSingle, result.drawer.autoLaunchSingle)
            assertEquals("drawer.autoLaunchBest for $preset", original.drawer.autoLaunchBest, result.drawer.autoLaunchBest)
            assertEquals(
                "drawer.autoLaunchBestChars for $preset",
                original.drawer.autoLaunchBestChars,
                result.drawer.autoLaunchBestChars,
            )
        }
    }

    @Test fun textPresetUsesInterAndList() {
        val result = applyPreset(sourceConfig(), Preset.TEXT)
        assertEquals(DrawerLayout.LIST, result.drawer.layout)
        assertFonts(result, FontChoice.INTER)
        assertEquals(StyleSpec().icon.sizeDp, result.style.icon.sizeDp)
        assertEquals(StyleSpec().icon.cornerPercent, result.style.icon.cornerPercent)
        assertEquals(StyleSpec().icon.borderDp, result.style.icon.borderDp)
        assertDefaultSizes(result)
    }

    @Test fun circlesPresetUsesGridAndRoundIcons() {
        val result = applyPreset(sourceConfig(), Preset.CIRCLES)
        assertEquals(DrawerLayout.GRID, result.drawer.layout)
        assertEquals(50, result.style.icon.cornerPercent)
        assertEquals(1f, result.style.icon.borderDp)
        assertFonts(result, FontChoice.INTER)
        assertDefaultSizes(result)
    }

    @Test fun squaresPresetUsesGridAndSquareIcons() {
        val result = applyPreset(sourceConfig(), Preset.SQUARES)
        assertEquals(DrawerLayout.GRID, result.drawer.layout)
        assertEquals(0, result.style.icon.cornerPercent)
        assertEquals(1f, result.style.icon.borderDp)
        assertFonts(result, FontChoice.INTER)
        assertDefaultSizes(result)
    }

    @Test fun terminalPresetUsesMonospaceEverywhereAndList() {
        val result = applyPreset(sourceConfig(), Preset.TERMINAL)
        assertEquals(DrawerLayout.LIST, result.drawer.layout)
        assertFonts(result, FontChoice.MONOSPACE)
        assertEquals(50, result.style.icon.cornerPercent)
        assertEquals(1f, result.style.icon.borderDp)
        assertDefaultSizes(result)
    }

    private fun assertFonts(config: LauncherConfig, font: FontChoice) {
        assertEquals(font, config.clock.text.font)
        assertEquals(font, config.style.label.font)
        assertEquals(font, config.style.list.font)
        assertEquals(font, config.style.icon.letter.font)
    }

    private fun assertDefaultSizes(config: LauncherConfig) {
        val defaults = LauncherConfig()
        assertEquals(defaults.clock.text.sizeSp, config.clock.text.sizeSp)
        assertEquals(defaults.clock.text.weight, config.clock.text.weight)
        assertEquals(defaults.style.label.sizeSp, config.style.label.sizeSp)
        assertEquals(defaults.style.label.weight, config.style.label.weight)
        assertEquals(defaults.style.list.sizeSp, config.style.list.sizeSp)
        assertEquals(defaults.style.list.weight, config.style.list.weight)
        assertEquals(defaults.style.icon.sizeDp, config.style.icon.sizeDp)
        assertEquals(defaults.style.icon.letter.sizeSp, config.style.icon.letter.sizeSp)
        assertEquals(defaults.style.icon.letter.weight, config.style.icon.letter.weight)
    }
}

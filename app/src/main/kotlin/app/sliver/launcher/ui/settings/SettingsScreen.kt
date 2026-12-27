package app.sliver.launcher.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.UpdateMode
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.applyPreset
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.system.isDefaultHome
import app.sliver.launcher.system.isLockServiceEnabled
import app.sliver.launcher.system.isNotificationAccessEnabled
import app.sliver.launcher.system.rememberOnResume
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.common.presetNames

interface SettingsHost {
    fun edit(transform: (LauncherConfig) -> LauncherConfig)
    fun open(route: Route)
    fun back()
    fun requestUnlock()
    fun setRequireAuth(required: Boolean)
    fun setAutoLocation(enabled: Boolean)
    fun chooseHomeApp()
    fun openAccessibilitySettings()
    fun openOwnAppInfo()
    fun openNotificationAccess()
    fun startOnboarding()
    fun pickWallpaperFolder()
    fun openLink(url: String)
    fun openUnknownAppSources() {}
}

@Composable
fun SettingsScreen(route: Route, config: LauncherConfig, apps: List<AppEntry>?, unlocked: Boolean, host: SettingsHost) {
    val locked = config.hidden.requireAuth && !unlocked
    // A gated page is never drawn without authentication, however it was reached.
    if (route.page.gated && locked) return
    when (route.page) {
        Page.MAIN -> MainPage(config, host)
        Page.STYLE -> StylePage(config, apps, host)
        Page.STYLE_ADVANCED -> StyleAdvancedPage(config, apps, host)
        Page.WALLPAPER -> WallpaperPage(config, host)
        Page.WALLPAPER_SOURCES -> WallpaperSourcesPage(config, host)
        Page.WALLPAPER_ADVANCED -> WallpaperAdvancedPage(config, host)
        Page.FONTS -> FontsPage(config, apps, host)
        Page.CLOCK_TEXT -> TextSpecPage(
            stringResource(R.string.zone_clock), config, apps, host, config.clock.text,
            ConfigLimits.CLOCK_TEXT_SIZE_MIN_SP..ConfigLimits.CLOCK_TEXT_SIZE_MAX_SP,
            previewConfig = { it }, showClock = true,
            set = { c, t -> c.copy(clock = c.clock.copy(text = t(c.clock.text))) },
        )
        Page.LETTER_TEXT -> TextSpecPage(
            stringResource(R.string.letter_text), config, apps, host, config.style.icon.letter,
            ConfigLimits.ICON_LETTER_SIZE_MIN_SP..ConfigLimits.ICON_LETTER_SIZE_MAX_SP,
            previewConfig = { it.gridPreview() }, showClock = false,
            set = { c, t -> c.copy(style = c.style.copy(icon = c.style.icon.copy(letter = t(c.style.icon.letter)))) },
        )
        Page.LABEL_TEXT -> TextSpecPage(
            stringResource(R.string.label_text), config, apps, host, config.style.label,
            ConfigLimits.LABEL_TEXT_SIZE_MIN_SP..ConfigLimits.LABEL_TEXT_SIZE_MAX_SP,
            previewConfig = { it.gridPreview() }, showClock = false,
            set = { c, t -> c.copy(style = c.style.copy(label = t(c.style.label))) },
        )
        Page.LIST_TEXT -> TextSpecPage(
            stringResource(R.string.list_text), config, apps, host, config.style.list,
            ConfigLimits.LIST_TEXT_SIZE_MIN_SP..ConfigLimits.LIST_TEXT_SIZE_MAX_SP,
            previewConfig = { it.copy(drawer = it.drawer.copy(layout = DrawerLayout.LIST)) }, showClock = false,
            set = { c, t -> c.copy(style = c.style.copy(list = t(c.style.list))) },
        )
        Page.HOME -> HomePage(config, apps, host)
        Page.WEATHER -> WeatherPage(config, host)
        Page.STATS -> StatsPage(config, host)
        Page.DRAWER -> DrawerPage(config, host)
        Page.DRAWER_ADVANCED -> DrawerAdvancedPage(config, host)
        Page.TOP_ROW -> TopRowPage(config, host)
        Page.GESTURES -> GesturesPage(host)
        Page.ZONE, Page.ZONE_ADVANCED -> ZonePage(route, config, apps, locked, host)
        Page.HIDDEN -> HiddenPage(config, host)
        Page.HIDDEN_APPS -> HiddenAppsPage(config, apps, host)
        Page.HIDDEN_LOOK -> HiddenLookPage(config, host)
        Page.ACCESS -> AccessPage(host)
        Page.UPDATES -> UpdatesPage(config, host)
        Page.ABOUT -> AboutPage(host)
    }
}

@Composable
private fun MainPage(config: LauncherConfig, host: SettingsHost) {
    val version = rememberAppVersion()
    val home = rememberOnResume(::isDefaultHome)
    val lock = rememberOnResume(::isLockServiceEnabled)
    val alerts = rememberOnResume(::isNotificationAccessEnabled)
    val styleValue = presetNames().firstOrNull { applyPreset(config, it.first) == config }?.second
        ?: stringResource(R.string.set_custom)
    val homeValue = stringResource(if (config.clock.visible) R.string.set_clock_on else R.string.set_clock_off) +
        (config.weather.place?.takeIf { config.weather.visible }?.let { " · ${it.name}" } ?: "")
    val listValue = stringResource(
        if (config.drawer.layout == DrawerLayout.GRID) R.string.layout_grid else R.string.layout_list,
    ) + if (config.drawer.layout == DrawerLayout.GRID) " · ${config.drawer.columns}" else ""
    val missing = listOf(
        if (!home) stringResource(R.string.set_missing_home) else null,
        if (!lock) stringResource(R.string.set_missing_lock) else null,
        if (!alerts) stringResource(R.string.set_missing_notifications) else null,
    ).filterNotNull()
    val accessValue = if (missing.isEmpty()) stringResource(R.string.set_access_all_on)
    else stringResource(R.string.set_access_missing, missing.joinToString(", "))
    SettingsPage(stringResource(R.string.settings), host::back) {
        NavRow(stringResource(R.string.set_style), styleValue) { host.open(Route(Page.STYLE)) }
        val wallpaperValue = if (!config.wallpaper.enabled) stringResource(R.string.set_off)
        else stringResource(
            R.string.wp_daily,
            if (config.wallpaper.style == WallpaperStyle.CUSTOM &&
                config.wallpaper.query.isNotBlank()
            ) config.wallpaper.query else wallpaperStyleLabel(config.wallpaper.style),
        )
        NavRow(stringResource(R.string.wp_wallpaper), wallpaperValue) { host.open(Route(Page.WALLPAPER)) }
        NavRow(stringResource(R.string.set_home), homeValue) { host.open(Route(Page.HOME)) }
        NavRow(stringResource(R.string.set_app_list), listValue) { host.open(Route(Page.DRAWER)) }
        NavRow(
            stringResource(R.string.gestures),
            stringResource(R.string.set_zones, Zone.entries.size),
        ) { host.open(Route(Page.GESTURES)) }
        NavRow(
            stringResource(R.string.hidden_apps),
            pluralStringResource(R.plurals.hidden_count, config.hidden.apps.size, config.hidden.apps.size),
        ) { host.open(Route(Page.HIDDEN)) }
        NavRow(stringResource(R.string.set_access), accessValue) { host.open(Route(Page.ACCESS)) }
        val updater = (LocalContext.current.applicationContext as SliverApp).updater
        val updateState by updater.state.collectAsStateWithLifecycle()
        val updatesValue = updateState.available?.takeIf { config.updates.mode != UpdateMode.OFF }
            ?.let { stringResource(R.string.upd_available, it.versionName) }
            ?: stringResource(
                when (config.updates.mode) {
                    UpdateMode.OFF -> R.string.upd_mode_off
                    UpdateMode.NOTIFY -> R.string.upd_mode_notify
                    UpdateMode.AUTO -> R.string.upd_mode_auto
                },
            )
        NavRow(stringResource(R.string.upd_title), updatesValue) { host.open(Route(Page.UPDATES)) }
        NavRow(stringResource(R.string.about), stringResource(R.string.about_version, version)) {
            host.open(Route(Page.ABOUT))
        }
    }
}

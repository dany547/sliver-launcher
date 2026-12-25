package app.sliver.launcher.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.SortMode
import app.sliver.core.config.TopRowMode
import app.sliver.launcher.R
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import kotlin.math.roundToInt

/** The letter index exists only for an alphabetical flat list. */
fun letterRailApplicable(config: LauncherConfig): Boolean =
    config.drawer.sort == SortMode.ALPHABETICAL && !config.folders

@Composable
internal fun LayoutColumnsRows(drawer: DrawerConfig, onChange: ((DrawerConfig) -> DrawerConfig) -> Unit) {
    ChoiceRow(
        stringResource(R.string.layout),
        listOf(
            DrawerLayout.LIST to stringResource(R.string.layout_list),
            DrawerLayout.GRID to stringResource(R.string.layout_grid),
        ),
        drawer.layout,
    ) { layout -> onChange { it.copy(layout = layout) } }
    if (drawer.layout == DrawerLayout.GRID) {
        ChoiceRow(
            stringResource(R.string.columns),
            (ConfigLimits.DRAWER_COLUMNS_MIN..ConfigLimits.DRAWER_COLUMNS_MAX).map { it to "$it" },
            drawer.columns,
        ) { columns -> onChange { it.copy(columns = columns) } }
    }
}

@Composable
fun DrawerLayoutControls(drawer: DrawerConfig, onChange: ((DrawerConfig) -> DrawerConfig) -> Unit) {
    LayoutColumnsRows(drawer, onChange)
    if (drawer.layout == DrawerLayout.GRID) {
        SwitchRow(stringResource(R.string.show_labels), drawer.showLabels) { v -> onChange { it.copy(showLabels = v) } }
    }
    ChoiceRow(
        stringResource(R.string.sort),
        listOf(
            SortMode.ALPHABETICAL to stringResource(R.string.sort_alphabetical),
            SortMode.RECENTLY_INSTALLED to stringResource(R.string.sort_recent),
        ),
        drawer.sort,
    ) { sort -> onChange { it.copy(sort = sort) } }
    if (drawer.searchVisible) {
        AutoLaunchBestRows(drawer, onChange)
    }
}

@Composable
private fun AutoLaunchBestRows(drawer: DrawerConfig, onChange: ((DrawerConfig) -> DrawerConfig) -> Unit) {
    SwitchRow(
        stringResource(R.string.auto_launch_best),
        drawer.autoLaunchBest,
        stringResource(R.string.auto_launch_best_summary),
    ) { v ->
        onChange { it.copy(autoLaunchBest = v) }
    }
    if (drawer.autoLaunchBest) {
        ChoiceRow(
            stringResource(R.string.auto_launch_best_chars),
            (ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MIN..ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MAX)
                .map { it to "$it" },
            drawer.autoLaunchBestChars,
        ) { chars ->
            onChange { it.copy(autoLaunchBestChars = chars) }
        }
    }
}

@Composable
private fun topRowValue(config: LauncherConfig): String {
    val mode = stringResource(
        when (config.topRow.mode) {
            TopRowMode.OFF -> R.string.set_off
            TopRowMode.RECENT -> R.string.set_top_recent
            TopRowMode.NEW -> R.string.set_top_new
        },
    )
    return if (config.topRow.mode == TopRowMode.OFF) mode else "$mode · ${config.topRow.count}"
}

@Composable
internal fun DrawerPage(config: LauncherConfig, host: SettingsHost) {
    val drawer = config.drawer
    val set: ((DrawerConfig) -> DrawerConfig) -> Unit = { transform ->
        host.edit { it.copy(drawer = transform(it.drawer)) }
    }
    SettingsPage(stringResource(R.string.set_app_list), host::back) {
        LayoutColumnsRows(drawer, set)
        if (drawer.searchVisible) {
            SwitchRow(stringResource(R.string.auto_keyboard), drawer.autoKeyboard) { v ->
                set { it.copy(autoKeyboard = v) }
            }
        }
        if (letterRailApplicable(config)) {
            SwitchRow(stringResource(R.string.set_letter_index), drawer.letterRail) { v ->
                set { it.copy(letterRail = v) }
            }
        }
        NavRow(stringResource(R.string.set_top_row), topRowValue(config)) { host.open(Route(Page.TOP_ROW)) }
        SwitchRow(stringResource(R.string.set_folders), config.folders) { v ->
            host.edit { it.copy(folders = v) }
        }
        NavRow(stringResource(R.string.advanced)) { host.open(Route(Page.DRAWER_ADVANCED)) }
    }
}

@Composable
internal fun TopRowPage(config: LauncherConfig, host: SettingsHost) {
    SettingsPage(stringResource(R.string.set_top_row), host::back) {
        ChoiceRow(
            stringResource(R.string.set_top_row),
            listOf(
                TopRowMode.OFF to stringResource(R.string.set_off),
                TopRowMode.RECENT to stringResource(R.string.set_top_recent),
                TopRowMode.NEW to stringResource(R.string.set_top_new),
            ),
            config.topRow.mode,
        ) { v -> host.edit { it.copy(topRow = it.topRow.copy(mode = v)) } }
        if (config.topRow.mode != TopRowMode.OFF) {
            SliderRow(
                stringResource(R.string.set_count), config.topRow.count.toFloat(),
                ConfigLimits.TOP_ROW_COUNT_MIN.toFloat()..ConfigLimits.TOP_ROW_COUNT_MAX.toFloat(), 1f,
                { "${it.roundToInt()}" },
            ) { v -> host.edit { it.copy(topRow = it.topRow.copy(count = v.roundToInt())) } }
        }
    }
}

@Composable
internal fun DrawerAdvancedPage(config: LauncherConfig, host: SettingsHost) {
    val drawer = config.drawer
    val set: ((DrawerConfig) -> DrawerConfig) -> Unit = { transform ->
        host.edit { it.copy(drawer = transform(it.drawer)) }
    }
    SettingsPage(stringResource(R.string.advanced), host::back) {
        if (drawer.layout == DrawerLayout.GRID) {
            SwitchRow(stringResource(R.string.show_labels), drawer.showLabels) { v ->
                set { it.copy(showLabels = v) }
            }
        }
        ChoiceRow(
            stringResource(R.string.sort),
            listOf(
                SortMode.ALPHABETICAL to stringResource(R.string.sort_alphabetical),
                SortMode.RECENTLY_INSTALLED to stringResource(R.string.sort_recent),
            ),
            drawer.sort,
        ) { sort -> set { it.copy(sort = sort) } }
        SwitchRow(stringResource(R.string.search_field), drawer.searchVisible) { v ->
            set { it.copy(searchVisible = v) }
        }
        if (drawer.searchVisible) {
            SwitchRow(stringResource(R.string.auto_launch), drawer.autoLaunchSingle) { v ->
                set { it.copy(autoLaunchSingle = v) }
            }
            AutoLaunchBestRows(drawer, set)
        }
    }
}

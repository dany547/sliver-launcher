package app.sliver.launcher.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.sliver.core.config.HorizontalAlign
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StatKind
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.system.isNotificationAccessEnabled
import app.sliver.launcher.system.rememberOnResume
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route

@Composable
internal fun statLabel(kind: StatKind): String = stringResource(
    when (kind) {
        StatKind.BATTERY -> R.string.set_stat_battery
        StatKind.MEMORY -> R.string.set_stat_memory
        StatKind.STORAGE -> R.string.set_stat_storage
        StatKind.UPTIME -> R.string.set_stat_uptime
    },
)

@Composable
internal fun HomePage(config: LauncherConfig, apps: List<AppEntry>?, host: SettingsHost) {
    val clock = config.clock
    val notificationAccess = rememberOnResume(::isNotificationAccessEnabled)
    val statLabels = mutableListOf<String>()
    for (kind in config.stats) statLabels.add(statLabel(kind))
    val statsValue = if (statLabels.isEmpty()) stringResource(R.string.set_off)
    else statLabels.joinToString(" · ")
    val dotsShown = config.notificationDots && notificationAccess
    SettingsPage(
        stringResource(R.string.set_home), host::back,
        preview = { StylePreview(apps, config) },
    ) {
        SwitchRow(stringResource(R.string.show_clock), clock.visible) { v ->
            host.edit { it.copy(clock = it.clock.copy(visible = v)) }
        }
        if (clock.visible) {
            SwitchRow(stringResource(R.string.show_date), clock.showDate) { v ->
                host.edit { it.copy(clock = it.clock.copy(showDate = v)) }
            }
            ChoiceRow(
                stringResource(R.string.time_format),
                listOf<Pair<Boolean?, String>>(
                    null to stringResource(R.string.follow_system),
                    false to stringResource(R.string.hours_12),
                    true to stringResource(R.string.hours_24),
                ),
                clock.use24h,
            ) { v -> host.edit { it.copy(clock = it.clock.copy(use24h = v)) } }
        }
        ChoiceRow(
            stringResource(R.string.alignment),
            listOf(
                HorizontalAlign.START to stringResource(R.string.align_start),
                HorizontalAlign.CENTER to stringResource(R.string.align_center),
                HorizontalAlign.END to stringResource(R.string.align_end),
            ),
            clock.align,
        ) { v -> host.edit { it.copy(clock = it.clock.copy(align = v)) } }
        NavRow(
            stringResource(R.string.set_weather),
            if (!config.weather.visible) stringResource(R.string.set_off)
            else config.weather.place?.name ?: stringResource(R.string.set_no_city),
        ) { host.open(Route(Page.WEATHER)) }
        NavRow(stringResource(R.string.set_device_stats), statsValue) { host.open(Route(Page.STATS)) }
        SwitchRow(
            stringResource(R.string.set_notification_dots), dotsShown,
            summary = if (notificationAccess) null else stringResource(R.string.set_dots_needed),
        ) { v ->
            // Save the wish first, then ask for the access that makes it work.
            if (!notificationAccess) {
                host.edit { it.copy(notificationDots = true) }
                host.openNotificationAccess()
            } else {
                host.edit { it.copy(notificationDots = v) }
            }
        }
    }
}

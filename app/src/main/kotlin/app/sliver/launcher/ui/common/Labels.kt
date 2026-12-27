package app.sliver.launcher.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Preset
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R

/** A hidden or removed app is never named. */
@Composable
fun actionLabel(action: Action, apps: List<AppEntry>?, config: LauncherConfig): String = when (action) {
    Action.None -> stringResource(R.string.action_none)
    Action.OpenDrawer -> stringResource(R.string.open_drawer)
    Action.OpenSearch -> stringResource(R.string.action_search)
    Action.OpenHiddenDrawer -> stringResource(R.string.action_hidden)
    Action.OpenNotifications -> stringResource(R.string.action_notifications)
    Action.LockScreen -> stringResource(R.string.lock_action)
    Action.OpenSettings -> stringResource(R.string.action_settings)
    Action.OpenClockApp -> stringResource(R.string.open_clock)
    Action.OpenCalendar -> stringResource(R.string.open_calendar)
    Action.ToggleFlashlight -> stringResource(R.string.action_flashlight)
    is Action.LaunchApp -> {
        // Same result as scanning visibleApps(DRAWER) without sorting: hidden apps are never named,
        // a non-blank override wins (last one, as in visibleApps), otherwise the entry's own label.
        val entry = apps.orEmpty().firstOrNull { it.key == action.key }
        val name = if (entry == null || action.key in config.hidden.apps) null
        else config.overrides.lastOrNull { it.key == action.key }?.label?.takeIf { it.isNotBlank() } ?: entry.label
        if (name == null) stringResource(R.string.action_app_unknown) else stringResource(R.string.action_app, name)
    }
}

@Composable
fun presetNames(): List<Pair<Preset, String>> =
    Preset.entries.map { it to stringResource(presetLabel(it)) }

fun presetLabel(preset: Preset): Int = when (preset) {
    Preset.TEXT -> R.string.preset_text
    Preset.CIRCLES -> R.string.preset_circles
    Preset.SQUARES -> R.string.preset_squares
    Preset.TERMINAL -> R.string.preset_terminal
}

@Composable
fun zoneLabel(zone: Zone): String = stringResource(
    when (zone) {
        Zone.HOME -> R.string.zone_home
        Zone.CLOCK -> R.string.zone_clock
        Zone.DATE -> R.string.zone_date
        Zone.DRAWER -> R.string.zone_drawer
        Zone.DRAWER_SEARCH -> R.string.zone_search
    },
)

@Composable
fun gestureLabel(gesture: Gesture): String = stringResource(
    when (gesture) {
        Gesture.TAP -> R.string.gesture_tap
        Gesture.DOUBLE_TAP -> R.string.gesture_double_tap
        Gesture.TRIPLE_TAP -> R.string.gesture_triple_tap
        Gesture.LONG_PRESS -> R.string.gesture_long_press
        Gesture.SWIPE_UP -> R.string.gesture_swipe_up
        Gesture.SWIPE_DOWN -> R.string.gesture_swipe_down
        Gesture.SWIPE_LEFT -> R.string.gesture_swipe_left
        Gesture.SWIPE_RIGHT -> R.string.gesture_swipe_right
        Gesture.TWO_FINGER_UP -> R.string.gesture_two_up
        Gesture.TWO_FINGER_DOWN -> R.string.gesture_two_down
        Gesture.TWO_FINGER_LEFT -> R.string.gesture_two_left
        Gesture.TWO_FINGER_RIGHT -> R.string.gesture_two_right
    },
)

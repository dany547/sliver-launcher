package app.sliver.launcher.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.sliver.core.apps.Surface
import app.sliver.core.apps.visibleApps
import app.sliver.core.config.LauncherConfig
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.core.gesture.conflictFor
import app.sliver.core.gesture.rebind
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.common.MenuDialog
import app.sliver.launcher.ui.common.MenuRow
import app.sliver.launcher.ui.common.actionLabel
import app.sliver.launcher.ui.common.gestureLabel
import app.sliver.launcher.ui.common.zoneLabel

private val Main = listOf(
    Gesture.TAP, Gesture.DOUBLE_TAP, Gesture.LONG_PRESS,
    Gesture.SWIPE_UP, Gesture.SWIPE_DOWN, Gesture.SWIPE_LEFT, Gesture.SWIPE_RIGHT,
)
// Extra holds only triple-tap and the two-finger gestures; every one-finger swipe is in Main.
private val Extra = listOf(
    Gesture.TRIPLE_TAP,
    Gesture.TWO_FINGER_UP, Gesture.TWO_FINGER_DOWN, Gesture.TWO_FINGER_LEFT, Gesture.TWO_FINGER_RIGHT,
)
private val Vertical =
    setOf(Gesture.SWIPE_UP, Gesture.SWIPE_DOWN, Gesture.TWO_FINGER_UP, Gesture.TWO_FINGER_DOWN)

/** Drawer zones scroll vertically, so they offer no vertical swipes. */
private fun gesturesFor(zone: Zone, advanced: Boolean): List<Gesture> {
    val all = if (advanced) Extra else Main
    return if (zone == Zone.DRAWER || zone == Zone.DRAWER_SEARCH) all - Vertical else all
}

@Composable
fun GesturesPage(host: SettingsHost) {
    SettingsPage(stringResource(R.string.gestures), host::back) {
        Zone.entries.forEach { zone -> NavRow(zoneLabel(zone)) { host.open(Route(Page.ZONE, zone)) } }
    }
}

private sealed interface Step {
    data class Pick(val trigger: Trigger) : Step
    data class PickApp(val trigger: Trigger) : Step
    data class Confirm(val trigger: Trigger, val action: Action, val current: Action) : Step
}

private fun LauncherConfig.bind(trigger: Trigger, action: Action) = copy(bindings = rebind(bindings, trigger, action))

@Composable
fun ZonePage(route: Route, config: LauncherConfig, apps: List<AppEntry>?, locked: Boolean, host: SettingsHost) {
    if (locked) return
    val zone = route.zone
    val advanced = route.page == Page.ZONE_ADVANCED
    val inherits = zone == Zone.CLOCK || zone == Zone.DATE
    var step by remember { mutableStateOf<Step?>(null) }

    fun apply(trigger: Trigger, action: Action) {
        val current = conflictFor(config.bindings, trigger, action)
        if (current == null || current == Action.None) {
            host.edit { it.bind(trigger, action) }
            step = null
        } else {
            step = Step.Confirm(trigger, action, current)
        }
    }

    SettingsPage(if (advanced) stringResource(R.string.advanced) else zoneLabel(zone), host::back) {
        gesturesFor(zone, advanced).forEach { gesture ->
            val trigger = Trigger(zone, gesture)
            val action = actionFor(config.bindings, trigger)
            val inherited = inherits && config.bindings.none { it.trigger == trigger } && action != Action.None
            val summary = if (inherited) stringResource(R.string.same_as_home_value, actionLabel(action, apps, config))
            else actionLabel(action, apps, config)
            NavRow(gestureLabel(gesture), summary) { step = Step.Pick(trigger) }
        }
        if (!advanced) NavRow(stringResource(R.string.advanced)) { host.open(Route(Page.ZONE_ADVANCED, zone)) }
    }

    when (val current = step) {
        null -> Unit
        is Step.Pick -> MenuDialog(gestureLabel(current.trigger.gesture), { step = null }) {
            if (inherits) {
                MenuRow(stringResource(R.string.same_as_home)) {
                    host.edit { c -> c.copy(bindings = c.bindings.filterNot { it.trigger == current.trigger }) }
                    step = null
                }
            }
            listOf(
                Action.None, Action.OpenDrawer, Action.OpenSearch, Action.OpenHiddenDrawer,
                Action.OpenNotifications, Action.LockScreen, Action.OpenSettings, Action.OpenClockApp,
                Action.OpenCalendar, Action.ToggleFlashlight,
            ).forEach { action ->
                MenuRow(actionLabel(action, apps, config)) { apply(current.trigger, action) }
            }
            MenuRow(stringResource(R.string.action_choose_app)) { step = Step.PickApp(current.trigger) }
        }
        is Step.PickApp -> MenuDialog(stringResource(R.string.action_choose_app), { step = null }) {
            val choices = remember(apps, config) { visibleApps(apps.orEmpty(), config, Surface.DRAWER) }
            if (choices.isEmpty()) MenuRow(stringResource(R.string.no_apps)) { step = null }
            choices.forEach { app -> MenuRow(app.label) { apply(current.trigger, Action.LaunchApp(app.key)) } }
        }
        is Step.Confirm -> AlertDialog(
            onDismissRequest = { step = null },
            title = { Text(stringResource(R.string.replace_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.replace_message,
                        actionLabel(current.current, apps, config),
                        actionLabel(current.action, apps, config),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    host.edit { it.bind(current.trigger, current.action) }
                    step = null
                }) { Text(stringResource(R.string.replace)) }
            },
            dismissButton = {
                TextButton(onClick = { step = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

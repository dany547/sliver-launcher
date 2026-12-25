package app.sliver.launcher.ui.home

import app.sliver.core.config.LauncherConfig
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor

/**
 * Bindings as home may use them: launching a hidden app counts as [Action.None].
 * The binding stays in the list, so an explicit entry on CLOCK or DATE still stops
 * the fallback to HOME (including an explicit [Action.None]).
 */
fun effectiveBindings(config: LauncherConfig): List<Binding> = config.bindings.map { binding ->
    val action = binding.action
    if (action is Action.LaunchApp && action.key in config.hidden.apps) {
        binding.copy(action = Action.None)
    } else {
        binding
    }
}

/** What the current bindings can actually do on home: hidden clock or date zones do not count. */
fun homeActions(config: LauncherConfig): List<Action> {
    val zones = buildList {
        add(Zone.HOME)
        if (config.clock.visible) {
            add(Zone.CLOCK)
            if (config.clock.showDate) add(Zone.DATE)
        }
    }
    // TalkBack gets no hidden-drawer action while authentication is required.
    val effective = effectiveBindings(config)
    return zones.flatMap { zone -> Gesture.entries.map { actionFor(effective, Trigger(zone, it)) } }
        .filterNot { it == Action.None }
        .filterNot { it == Action.OpenHiddenDrawer && config.hidden.requireAuth }
        .distinct()
}

/** False when no gesture leads to the drawer or settings, so home must offer a way itself. */
fun settingsReachable(config: LauncherConfig): Boolean =
    homeActions(config).any { it == Action.OpenDrawer || it == Action.OpenSearch || it == Action.OpenSettings }

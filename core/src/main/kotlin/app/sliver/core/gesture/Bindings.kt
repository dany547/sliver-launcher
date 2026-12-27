package app.sliver.core.gesture

import app.sliver.core.model.AppKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable enum class Zone { HOME, CLOCK, DATE, DRAWER, DRAWER_SEARCH }
@Serializable enum class Gesture {
    TAP, DOUBLE_TAP, TRIPLE_TAP, LONG_PRESS,
    SWIPE_UP, SWIPE_DOWN, SWIPE_LEFT, SWIPE_RIGHT,
    TWO_FINGER_UP, TWO_FINGER_DOWN, TWO_FINGER_LEFT, TWO_FINGER_RIGHT
}
@Serializable data class Trigger(val zone: Zone, val gesture: Gesture)
@Serializable sealed interface Action {
    @Serializable @SerialName("none") data object None : Action
    @Serializable @SerialName("drawer") data object OpenDrawer : Action
    @Serializable @SerialName("search") data object OpenSearch : Action
    @Serializable @SerialName("hidden") data object OpenHiddenDrawer : Action
    @Serializable @SerialName("notifications") data object OpenNotifications : Action
    @Serializable @SerialName("lock") data object LockScreen : Action
    @Serializable @SerialName("settings") data object OpenSettings : Action
    @Serializable @SerialName("clock_app") data object OpenClockApp : Action
    @Serializable @SerialName("calendar_app") data object OpenCalendar : Action
    @Serializable @SerialName("flashlight") data object ToggleFlashlight : Action
    @Serializable @SerialName("app") data class LaunchApp(val key: AppKey) : Action
}
@Serializable data class Binding(val trigger: Trigger, val action: Action)

val DefaultBindings: List<Binding> = listOf(
    Binding(Trigger(Zone.HOME, Gesture.SWIPE_UP), Action.OpenDrawer),
    Binding(Trigger(Zone.HOME, Gesture.SWIPE_DOWN), Action.OpenNotifications),
    Binding(Trigger(Zone.HOME, Gesture.DOUBLE_TAP), Action.LockScreen),
    Binding(Trigger(Zone.HOME, Gesture.LONG_PRESS), Action.OpenSettings),
    Binding(Trigger(Zone.CLOCK, Gesture.TAP), Action.OpenClockApp),
    Binding(Trigger(Zone.DATE, Gesture.TAP), Action.OpenCalendar),
    Binding(Trigger(Zone.CLOCK, Gesture.LONG_PRESS), Action.OpenHiddenDrawer),
)

fun actionFor(bindings: List<Binding>, trigger: Trigger): Action =
    (bindings.lastOrNull { it.trigger == trigger }
        ?: if (trigger.zone == Zone.CLOCK || trigger.zone == Zone.DATE) {
            bindings.lastOrNull { it.trigger == trigger.copy(zone = Zone.HOME) }
        } else null)?.action ?: Action.None

fun conflictFor(bindings: List<Binding>, trigger: Trigger, action: Action): Action? =
    bindings.lastOrNull { it.trigger == trigger }?.action
        ?.takeUnless { it == action || it == Action.None }

fun rebind(bindings: List<Binding>, trigger: Trigger, action: Action): List<Binding> =
    (bindings + Binding(trigger, action)).reversed().distinctBy(Binding::trigger).reversed()

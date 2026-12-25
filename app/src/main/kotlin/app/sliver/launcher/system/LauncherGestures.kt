package app.sliver.launcher.system

import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.GestureEvent
import app.sliver.core.gesture.GesturePoint
import app.sliver.core.gesture.GestureRecognizer
import app.sliver.core.gesture.Zone

fun Modifier.launcherGestures(
    bindings: List<Binding>,
    enabled: Set<Gesture>,
    zoneAt: (Offset) -> Zone,
    onAction: (Action) -> Unit,
): Modifier = composed {
    val insets = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    val view = LocalView.current
    val resolveZone by rememberUpdatedState(zoneAt)
    val dispatch by rememberUpdatedState(onAction)
    var origin by remember { mutableStateOf(Offset.Zero) }
    Modifier.onGloballyPositioned { origin = it.positionInWindow() }
        .pointerInput(bindings, enabled, insets, direction, view) {
            val density = this
            val recognizer = GestureRecognizer(
                bindings, enabled,
                touchSlop = viewConfiguration.touchSlop,
                swipeDistance = maxOf(48.dp.toPx(), viewConfiguration.touchSlop),
                tapDistance = 40.dp.toPx(),
                multiTapMillis = viewConfiguration.doubleTapTimeoutMillis,
                longPressMillis = viewConfiguration.longPressTimeoutMillis,
            )
            fun inSystemInsets(local: Offset): Boolean {
                val point = local + origin
                val window = view.rootView
                return point.x < insets.getLeft(density, direction) ||
                    point.y < insets.getTop(density) ||
                    point.x >= window.width - insets.getRight(density, direction) ||
                    point.y >= window.height - insets.getBottom(density)
            }
            awaitPointerEventScope {
                var ignored = false
                var pressed = false
                while (true) {
                    // Children get first refusal in Main until we claim the drag. After
                    // that, intercept in Initial before their scroll detectors see it.
                    val pass = if (pressed && recognizer.ownsPointers) PointerEventPass.Initial else PointerEventPass.Main
                    val deadline = recognizer.deadline
                    val event = if (deadline == null) awaitPointerEvent(pass) else {
                        withTimeoutOrNull((deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L)) {
                            awaitPointerEvent(pass)
                        }
                    }
                    if (event == null) {
                        recognizer.onEvent(GestureEvent.Tick(SystemClock.uptimeMillis())).forEach(dispatch)
                        continue
                    }
                    val changes = event.changes.filter { it.pressed || it.previousPressed }
                    if (changes.isEmpty()) continue
                    val downs = changes.filter { it.pressed && !it.previousPressed }
                    val time = changes.maxOf { it.uptimeMillis }
                    if (changes.any { it.isConsumed } || downs.any { inSystemInsets(it.position) }) {
                        recognizer.onEvent(GestureEvent.Cancel(time))
                        ignored = true
                    }
                    if (!ignored) {
                        val actions = buildList {
                            downs.forEach { change ->
                                addAll(recognizer.onEvent(GestureEvent.Down(time, change.id.value,
                                    change.position.asGesturePoint(), resolveZone(change.position))))
                            }
                            changes.filter { it.previousPressed && it.position != it.previousPosition }.forEach { change ->
                                addAll(recognizer.onEvent(GestureEvent.Move(time, change.id.value, change.position.asGesturePoint())))
                            }
                            changes.filter { !it.pressed }.forEach { change ->
                                addAll(recognizer.onEvent(GestureEvent.Up(time, change.id.value, change.position.asGesturePoint())))
                            }
                        }
                        if (recognizer.ownsPointers) {
                            changes.filter { it.position != it.previousPosition || it.pressed != it.previousPressed }
                                .forEach { it.consume() }
                        }
                        actions.forEach(dispatch)
                    }
                    pressed = changes.any { it.pressed }
                    if (!pressed) ignored = false
                }
            }
        }
}

private fun Offset.asGesturePoint() = GesturePoint(x, y)

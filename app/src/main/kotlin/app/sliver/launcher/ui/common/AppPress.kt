package app.sliver.launcher.ui.common

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

/** True while a finger rests on an app, so the screen's own tap and long press stay quiet. */
class PressGuard {
    var held = false
}

/**
 * Tap and long press for an app entry. Unlike `clickable` it leaves the down and the moves
 * unconsumed, so `launcherGestures` on the screen still sees swipes that start on an app.
 */
fun Modifier.appPress(
    guard: PressGuard,
    longLabel: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
): Modifier = composed {
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    Modifier
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick { click(); true }
            val press = longClick
            if (press != null) {
                this.onLongClick(longLabel) { press(); true }
            }
        }
        .onKeyEvent {
            val confirm = it.key == Key.Enter || it.key == Key.DirectionCenter
            if (confirm && it.type == KeyEventType.KeyUp) click()
            confirm
        }
        .focusable()
        .pointerInput(guard) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture
                guard.held = true
                try {
                    // True: lifted in place. False: moved or taken over. Null: held long enough.
                    val tapped = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var result: Boolean? = null
                        while (result == null) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (change == null || change.isConsumed ||
                                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            ) {
                                result = false
                            } else if (!change.pressed) {
                                change.consume()
                                result = true
                            }
                        }
                        result
                    }
                    when (tapped) {
                        true -> click()
                        false -> Unit
                        null -> {
                            longClick?.invoke()
                            do {
                                val changes = awaitPointerEvent().changes
                                changes.forEach { it.consume() }
                            } while (changes.any { it.pressed })
                        }
                    }
                } finally {
                    guard.held = false
                }
            }
        }
}

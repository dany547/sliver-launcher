package app.sliver.core.gesture

import kotlin.math.abs

fun swipeGesture(dx: Float, dy: Float, threshold: Float): Gesture? = when {
    abs(dy) >= threshold && abs(dy) > 1.5f * abs(dx) -> if (dy < 0) Gesture.SWIPE_UP else Gesture.SWIPE_DOWN
    abs(dx) >= threshold && abs(dx) > 1.5f * abs(dy) -> if (dx < 0) Gesture.SWIPE_LEFT else Gesture.SWIPE_RIGHT
    else -> null
}

class HomeTaps internal constructor(private val actionAt: (Trigger) -> Action) {
    constructor(bindings: List<Binding>) : this({ actionFor(bindings, it) })
    private var zone = Zone.HOME
    private var count = 0
    private var pending: Action = Action.None
    val awaitingTap: Boolean get() = count != 0

    fun tap(at: Zone): List<Action> = buildList {
        if (at != zone) add(finish())
        zone = at
        val single = actionAt(Trigger(at, Gesture.TAP))
        val double = actionAt(Trigger(at, Gesture.DOUBLE_TAP))
        val triple = actionAt(Trigger(at, Gesture.TRIPLE_TAP))
        when (++count) {
            1 -> {
                pending = single
                if (double == Action.None && triple == Action.None) add(finish())
            }
            2 -> {
                pending = double
                if (triple == Action.None) add(finish())
            }
            else -> {
                add(triple)
                cancel()
            }
        }
    }.filterNot { it == Action.None }

    fun finish(): Action = pending.also { cancel() }

    fun cancel() {
        count = 0
        pending = Action.None
    }
}

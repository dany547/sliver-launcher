package app.sliver.core.gesture

import kotlin.math.hypot

data class GesturePoint(val x: Float, val y: Float) {
    internal fun distanceTo(other: GesturePoint): Float = hypot(x - other.x, y - other.y)
}

sealed interface GestureEvent {
    val time: Long

    data class Down(override val time: Long, val id: Long, val point: GesturePoint, val zone: Zone) : GestureEvent
    data class Move(override val time: Long, val id: Long, val point: GesturePoint) : GestureEvent
    data class Up(override val time: Long, val id: Long, val point: GesturePoint) : GestureEvent
    data class Cancel(override val time: Long) : GestureEvent
    data class Tick(override val time: Long) : GestureEvent
}

/** Feed events in monotonic millisecond order and tick at [deadline] even without pointer input. */
class GestureRecognizer(
    private val bindings: List<Binding>,
    private val enabled: Set<Gesture> = Gesture.entries.toSet(),
    private val touchSlop: Float = 8f,
    private val swipeDistance: Float = 48f,
    private val tapDistance: Float = 40f,
    private val multiTapMillis: Long = 300,
    private val longPressMillis: Long = 500,
) {
    private data class Finger(val start: GesturePoint, var point: GesturePoint, var held: Boolean = true)

    private val fingers = mutableMapOf<Long, Finger>()
    private val taps = HomeTaps(::actionAt)
    private var tapAnchor = GesturePoint(0f, 0f)
    private var tapZone = Zone.HOME
    private var tapDeadline = 0L
    private var zone = Zone.HOME
    private var started = 0L
    private var moved = false
    private var suppressed = false
    private var tooManyFingers = false

    var ownsPointers: Boolean = false
        private set

    val deadline: Long?
        get() = when {
            fingers.isEmpty() -> tapDeadline.takeIf { taps.awaitingTap }
            canLongPress() -> started + longPressMillis
            else -> null
        }

    fun onEvent(event: GestureEvent): List<Action> = buildList {
        fun emit(action: Action) { if (action != Action.None) add(action) }

        if (event is GestureEvent.Cancel) {
            fingers.clear()
            taps.cancel()
            ownsPointers = false
            return@buildList
        }
        if (fingers.isEmpty() && taps.awaitingTap && event.time >= tapDeadline) emit(taps.finish())
        if (canLongPress() && event.time >= started + longPressMillis) {
            taps.cancel()
            suppressed = true
            ownsPointers = true
            emit(action(Gesture.LONG_PRESS))
        }
        when (event) {
            is GestureEvent.Down -> {
                if (fingers.isEmpty()) {
                    if (taps.awaitingTap && (event.zone != tapZone || event.point.distanceTo(tapAnchor) > tapDistance)) {
                        emit(taps.finish())
                    }
                    if (!taps.awaitingTap) {
                        tapAnchor = event.point
                        tapZone = event.zone
                    }
                    zone = event.zone
                    started = event.time
                    moved = false
                    suppressed = false
                    tooManyFingers = false
                    ownsPointers = false
                }
                if (fingers.values.any { !it.held } || fingers.size >= 2) tooManyFingers = true
                fingers[event.id] = Finger(event.point, event.point)
                if (fingers.size > 1) taps.cancel()
            }
            is GestureEvent.Move -> update(event.id, event.point)
            is GestureEvent.Up -> {
                val finger = fingers[event.id] ?: return@buildList
                update(event.id, event.point)
                finger.held = false
                if (fingers.values.none { it.held }) {
                    if (!suppressed && !tooManyFingers) {
                        if (fingers.size == 1 && !moved && event.time - started < longPressMillis) {
                            addAll(taps.tap(zone))
                            tapDeadline = event.time + multiTapMillis
                            ownsPointers = taps.awaitingTap || isNotEmpty()
                        } else {
                            val swipe = swipe(swipeDistance)?.let(::action) ?: Action.None
                            if (swipe != Action.None) ownsPointers = true
                            emit(swipe)
                            taps.cancel()
                        }
                    }
                    fingers.clear()
                }
            }
            is GestureEvent.Tick, is GestureEvent.Cancel -> Unit
        }
    }

    private fun update(id: Long, point: GesturePoint) {
        val finger = fingers[id]?.takeIf { it.held } ?: return
        finger.point = point
        if (point.distanceTo(finger.start) > touchSlop) {
            moved = true
            taps.cancel()
        }
        if (!suppressed && !tooManyFingers && moved) {
            val swipe = swipe(touchSlop)?.let(::action) ?: Action.None
            if (swipe != Action.None) ownsPointers = true
        }
    }

    private fun canLongPress(): Boolean = fingers.size == 1 && !moved && !suppressed && action(Gesture.LONG_PRESS) != Action.None

    private fun actionAt(trigger: Trigger): Action =
        if (trigger.gesture in enabled) actionFor(bindings, trigger) else Action.None

    private fun action(gesture: Gesture): Action = actionAt(Trigger(zone, gesture))

    private fun swipe(threshold: Float): Gesture? {
        val directions = fingers.values.map { swipeGesture(it.point.x - it.start.x, it.point.y - it.start.y, threshold) }
        val direction = directions.firstOrNull() ?: return null
        if (directions.size == 1) return direction
        if (directions.any { it != direction }) return null
        return when (direction) {
            Gesture.SWIPE_UP -> Gesture.TWO_FINGER_UP
            Gesture.SWIPE_DOWN -> Gesture.TWO_FINGER_DOWN
            Gesture.SWIPE_LEFT -> Gesture.TWO_FINGER_LEFT
            Gesture.SWIPE_RIGHT -> Gesture.TWO_FINGER_RIGHT
            else -> null
        }
    }
}

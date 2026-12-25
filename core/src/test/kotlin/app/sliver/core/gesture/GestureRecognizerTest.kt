package app.sliver.core.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRecognizerTest {
    private val point = GesturePoint(100f, 100f)
    private val tap = Binding(Trigger(Zone.HOME, Gesture.TAP), Action.OpenClockApp)
    private val double = Binding(Trigger(Zone.HOME, Gesture.DOUBLE_TAP), Action.LockScreen)
    private val triple = Binding(Trigger(Zone.HOME, Gesture.TRIPLE_TAP), Action.OpenDrawer)

    @Test fun singleAndDoubleFireWithoutAnApplicableLongerBinding() {
        val singleOnly = GestureRecognizer(listOf(tap))
        assertEquals(listOf(tap.action), singleOnly.tap(0))
        assertNull(singleOnly.deadline)

        val withDouble = GestureRecognizer(listOf(tap, double))
        assertEquals(emptyList(), withDouble.tap(0))
        assertEquals(320L, withDouble.deadline)
        assertEquals(emptyList(), withDouble.tick(319))
        assertEquals(listOf(tap.action), withDouble.tick(320))
        assertEquals(emptyList(), withDouble.tap(400))
        assertEquals(listOf(double.action), withDouble.tap(600))
        assertNull(withDouble.deadline)
    }

    @Test fun doubleWaitsForApplicableTripleAndCanTimeOut() {
        val recognizer = GestureRecognizer(listOf(tap, double, triple))
        assertEquals(emptyList(), recognizer.tap(0))
        assertEquals(emptyList(), recognizer.tap(100))
        assertEquals(emptyList(), recognizer.tick(419))
        assertEquals(listOf(double.action), recognizer.tick(420))
        assertEquals(emptyList(), recognizer.tap(500))
        assertEquals(emptyList(), recognizer.tap(600))
        assertEquals(listOf(triple.action), recognizer.tap(700))
        assertNull(recognizer.deadline)
    }

    @Test fun tripleWithoutDoubleDelaysSingleAndTwoTapsFireNothing() {
        val recognizer = GestureRecognizer(listOf(tap, triple))
        assertEquals(emptyList(), recognizer.tap(0))
        assertEquals(emptyList(), recognizer.tick(319))
        assertEquals(listOf(tap.action), recognizer.tick(320))
        assertEquals(emptyList(), recognizer.tap(400))
        assertEquals(emptyList(), recognizer.tap(500))
        assertEquals(emptyList(), recognizer.tick(820))
        assertNull(recognizer.deadline)
        assertEquals(emptyList(), recognizer.tap(900))
        assertEquals(emptyList(), recognizer.tap(1000))
        assertEquals(listOf(triple.action), recognizer.tap(1100))
        assertNull(recognizer.deadline)
    }

    @Test fun disabledGesturesDoNotDelaySingle() {
        val disabled = GestureRecognizer(listOf(tap, double, triple), setOf(Gesture.TAP))
        assertEquals(listOf(tap.action), disabled.tap(0))
        assertNull(disabled.deadline)
        val empty = GestureRecognizer(emptyList())
        assertEquals(emptyList(), empty.tap(0))
        assertNull(empty.deadline)
    }

    @Test fun tapSequencesNeedTheSameZoneAndNearbyStarts() {
        val recognizer = GestureRecognizer(listOf(tap, double))
        assertEquals(emptyList(), recognizer.tap(0, Zone.HOME))
        assertEquals(listOf(tap.action), recognizer.tap(100, Zone.DATE))
        assertEquals(listOf(tap.action), recognizer.tap(200, Zone.DATE, GesturePoint(150f, 100f)))
        assertEquals(listOf(double.action), recognizer.tap(300, Zone.DATE, GesturePoint(152f, 100f)))
    }

    @Test fun aLongPressFiresWhileHeldAndSuppressesTapsAndMovement() {
        val recognizer = GestureRecognizer(DefaultBindings + tap)
        assertEquals(emptyList(), recognizer.tap(0))
        recognizer.onEvent(GestureEvent.Down(100, 1, point, Zone.HOME))
        assertEquals(600L, recognizer.deadline)
        assertEquals(emptyList(), recognizer.tick(599))
        assertEquals(listOf(Action.OpenSettings), recognizer.tick(600))
        assertTrue(recognizer.ownsPointers)
        assertEquals(emptyList(), recognizer.onEvent(GestureEvent.Move(610, 1, GesturePoint(100f, 20f))))
        assertEquals(emptyList(), recognizer.onEvent(GestureEvent.Up(620, 1, GesturePoint(100f, 20f))))
        assertEquals(emptyList(), recognizer.tick(1000))
    }

    @Test fun cancelAbandonsAHoldAndPendingTaps() {
        val recognizer = GestureRecognizer(DefaultBindings + tap)
        recognizer.tap(0)
        recognizer.onEvent(GestureEvent.Down(100, 1, point, Zone.HOME))
        assertEquals(emptyList(), recognizer.onEvent(GestureEvent.Cancel(150)))
        assertNull(recognizer.deadline)
        assertEquals(emptyList(), recognizer.tick(1000))
    }

    @Test fun swipesNeedAClearDirectionAndDisabledVerticalSwipesDoNotClaimTheDrag() {
        val diagonal = GestureRecognizer(DefaultBindings)
        diagonal.onEvent(GestureEvent.Down(0, 1, point, Zone.HOME))
        assertEquals(emptyList(), diagonal.onEvent(GestureEvent.Up(25, 1, GesturePoint(40f, 30f))))
        assertFalse(diagonal.ownsPointers)
        val horizontal = GestureRecognizer(DefaultBindings, setOf(Gesture.SWIPE_LEFT, Gesture.SWIPE_RIGHT))
        horizontal.onEvent(GestureEvent.Down(0, 1, point, Zone.HOME))
        horizontal.onEvent(GestureEvent.Move(25, 1, GesturePoint(100f, 70f)))
        assertFalse(horizontal.ownsPointers)
        assertEquals(emptyList(), horizontal.onEvent(GestureEvent.Up(50, 1, GesturePoint(100f, 20f))))
        assertFalse(horizontal.ownsPointers)
    }

    @Test fun allEightSwipesAreRecognizedOnlyWhenEveryFingerMovesFarEnoughInTheSameDirection() {
        val directions = listOf(
            Triple(GesturePoint(0f, -70f), Gesture.SWIPE_UP, Gesture.TWO_FINGER_UP),
            Triple(GesturePoint(0f, 70f), Gesture.SWIPE_DOWN, Gesture.TWO_FINGER_DOWN),
            Triple(GesturePoint(-70f, 0f), Gesture.SWIPE_LEFT, Gesture.TWO_FINGER_LEFT),
            Triple(GesturePoint(70f, 0f), Gesture.SWIPE_RIGHT, Gesture.TWO_FINGER_RIGHT),
        )
        for ((delta, single, two) in directions) {
            val bindings = listOf(Binding(Trigger(Zone.HOME, single), Action.OpenDrawer), Binding(Trigger(Zone.HOME, two), Action.OpenSearch))
            val end = GesturePoint(point.x + delta.x, point.y + delta.y)
            with(GestureRecognizer(bindings)) {
                onEvent(GestureEvent.Down(0, 1, point, Zone.HOME))
                assertEquals(listOf(Action.OpenDrawer), onEvent(GestureEvent.Up(100, 1, end)))
            }
            for ((other, expected) in listOf(
                end to listOf(Action.OpenSearch),
                point to emptyList(),
                GesturePoint(point.x - delta.x, point.y - delta.y) to emptyList(),
            )) {
                val recognizer = GestureRecognizer(bindings)
                recognizer.onEvent(GestureEvent.Down(0, 1, point, Zone.HOME))
                recognizer.onEvent(GestureEvent.Down(10, 2, point, Zone.HOME))
                assertEquals(emptyList(), recognizer.onEvent(GestureEvent.Up(90, 1, end)))
                assertEquals(expected, recognizer.onEvent(GestureEvent.Up(100, 2, other)))
            }
        }
    }

    @Test fun conflictIsExplicitAndEqualActionsAreNotConflicts() {
        val clock = Trigger(Zone.CLOCK, Gesture.DOUBLE_TAP)
        assertEquals(Action.LockScreen, actionFor(DefaultBindings, clock))
        assertNull(conflictFor(DefaultBindings, clock, Action.OpenDrawer))
        val explicit = rebind(DefaultBindings, clock, Action.OpenDrawer)
        assertEquals(Action.OpenDrawer, conflictFor(explicit, clock, Action.LockScreen))
        assertNull(conflictFor(explicit, clock, Action.OpenDrawer))
        val removed = rebind(explicit, clock, Action.None)
        assertEquals(Action.None, actionFor(removed, clock))
        assertNull(conflictFor(removed, clock, Action.OpenDrawer))
    }

    private fun assertEquals(expected: List<Action>, actual: List<Action>) =
        org.junit.Assert.assertEquals(expected, actual)

    private fun GestureRecognizer.tap(time: Long, zone: Zone = Zone.HOME, at: GesturePoint = point): List<Action> =
        onEvent(GestureEvent.Down(time, 1, at, zone)) + onEvent(GestureEvent.Up(time + 20, 1, at))

    private fun GestureRecognizer.tick(time: Long) = onEvent(GestureEvent.Tick(time))
}

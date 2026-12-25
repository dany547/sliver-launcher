package app.sliver.core.config

import app.sliver.core.apps.Surface
import app.sliver.core.apps.visibleApps
import app.sliver.core.gesture.*
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import org.junit.Assert.*
import org.junit.Test

class ContractsTest {
    private val personal = AppEntry(AppKey("app.example", "Main", 0), "Example", 1)
    private val work = personal.copy(key = personal.key.copy(userSerial = 10))

    @Test fun hiddenAppsExistOnlyOnHiddenSurface() {
        val config = LauncherConfig(hidden = HiddenConfig(apps = setOf(work.key)), favorites = listOf(work.key, personal.key))
        for (surface in listOf(Surface.HOME, Surface.DRAWER, Surface.SEARCH)) {
            assertEquals(listOf(personal), visibleApps(listOf(work, personal), config, surface))
        }
        assertEquals(listOf(work), visibleApps(listOf(work, personal), config, Surface.HIDDEN))
    }

    @Test fun configRoundTripAndDecodeBounds() {
        val config = LauncherConfig(hidden = HiddenConfig(apps = setOf(work.key)), overrides = listOf(AppOverride(personal.key, "New")))
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        assertNull(ConfigCodec.decode("{"))
        val bounded = ConfigCodec.decode("""{"drawer":{"columns":9},"hidden":{"drawer":{"columns":0}},"future":true}""")!!
        assertEquals(6, bounded.drawer.columns)
        assertEquals(3, bounded.hidden.drawer?.columns)
    }

    @Test fun rebindingReplacesConflictsAndExplicitNoneStopsFallback() {
        val trigger = Trigger(Zone.CLOCK, Gesture.DOUBLE_TAP)
        assertEquals(Action.LockScreen, actionFor(DefaultBindings, trigger))
        val bindings = rebind(rebind(DefaultBindings, trigger, Action.OpenDrawer), trigger, Action.None)
        assertEquals(1, bindings.count { it.trigger == trigger })
        assertEquals(Action.None, actionFor(bindings, trigger))
    }

    @Test fun doubleTapOnlyWaitsWhenTripleIsBound() {
        val plain = HomeTaps(DefaultBindings)
        assertTrue(plain.tap(Zone.HOME).isEmpty())
        assertEquals(listOf(Action.LockScreen), plain.tap(Zone.HOME))
        assertFalse(plain.awaitingTap)
        val triple = HomeTaps(rebind(DefaultBindings, Trigger(Zone.HOME, Gesture.TRIPLE_TAP), Action.OpenDrawer))
        assertTrue(triple.tap(Zone.CLOCK).isEmpty())
        assertTrue(triple.tap(Zone.CLOCK).isEmpty())
        assertEquals(Action.LockScreen, triple.finish())
        repeat(2) { assertTrue(triple.tap(Zone.CLOCK).isEmpty()) }
        assertEquals(listOf(Action.OpenDrawer), triple.tap(Zone.CLOCK))
    }
}

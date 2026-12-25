package app.sliver.launcher

import android.os.BatteryManager
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StatKind
import app.sliver.launcher.data.DeviceStats
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class StatsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun deviceStatsReadsEveryKind() {
        val app = RuntimeEnvironment.getApplication()
        val batteryManager = app.getSystemService(BatteryManager::class.java)!!
        shadowOf(batteryManager).setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 78)
        val stats = DeviceStats(app)

        val battery = stats.read(StatKind.BATTERY)
        assertNotNull(battery)
        assertEquals("Battery 78%", battery)

        val memory = stats.read(StatKind.MEMORY)
        assertNotNull(memory)
        assertTrue(memory!!.startsWith("RAM "))
        assertTrue(memory.endsWith(" free"))

        val storage = stats.read(StatKind.STORAGE)
        assertNotNull(storage)
        assertTrue(storage!!.startsWith("Storage "))
        assertTrue(storage.endsWith(" free"))

        val uptime = stats.read(StatKind.UPTIME)
        assertNotNull(uptime)
        assertTrue(uptime!!.startsWith("Up "))
    }

    private class FakeStats(private val values: Map<StatKind, String?>) : DeviceStats() {
        val kinds = CopyOnWriteArrayList<StatKind>()
        val onMain = AtomicBoolean(false)
        override fun read(kind: StatKind): String? {
            if (Looper.myLooper() == Looper.getMainLooper()) onMain.set(true)
            kinds += kind
            return values[kind]
        }
    }

    @Test
    fun statsLineShowsChosenOrderOffMainThread() {
        val fake = FakeStats(
            mapOf(
                StatKind.BATTERY to "Battery 78%",
                StatKind.MEMORY to "RAM 2.0 GB free",
                StatKind.STORAGE to "Storage 32 GB free",
                StatKind.UPTIME to "Up 2d 3h",
            ),
        )
        sliver().deviceStats = fake
        val order = listOf(StatKind.STORAGE, StatKind.BATTERY, StatKind.UPTIME, StatKind.MEMORY)
        startHome(LauncherConfig(stats = order)).use {
            compose.awaitTag("home")
            compose.awaitText("Storage 32 GB free  Battery 78%  Up 2d 3h  RAM 2.0 GB free")
            compose.onNodeWithContentDescription(
                "Device stats: Storage 32 GB free, Battery 78%, Up 2d 3h, RAM 2.0 GB free",
            ).assertIsDisplayed()
            assertFalse(fake.onMain.get())
            assertTrue(fake.kinds.containsAll(order))
        }
    }

    @Test
    fun statsLineSkipsUnavailableValuesButKeepsOrder() {
        val fake = FakeStats(mapOf(StatKind.BATTERY to "Battery 50%", StatKind.UPTIME to "Up 5m"))
        sliver().deviceStats = fake
        startHome(LauncherConfig(stats = listOf(StatKind.UPTIME, StatKind.MEMORY, StatKind.BATTERY))).use {
            compose.awaitTag("home")
            compose.awaitText("Up 5m  Battery 50%")
        }
    }

    @Test
    fun statsReadOnlyWhileHomeIsStarted() {
        val calls = AtomicInteger()
        sliver().deviceStats = object : DeviceStats() {
            override fun read(kind: StatKind): String {
                calls.incrementAndGet()
                return "Battery 50%"
            }
        }
        startHome(LauncherConfig(stats = listOf(StatKind.BATTERY))).use { controller ->
            compose.awaitTag("home")
            compose.awaitText("Battery 50%")
            compose.waitUntil(5_000) { calls.get() >= 1 }
            val first = calls.get()
            controller.pause().stop()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(120_000)
            compose.waitForIdle()
            assertEquals(first, calls.get())
            controller.restart().start().resume().visible()
            compose.waitUntil(5_000) { calls.get() > first }
            assertTrue(calls.get() > first)
        }
    }

    @Test
    fun emptyStatsListReadsNothing() {
        val calls = AtomicInteger()
        sliver().deviceStats = object : DeviceStats() {
            override fun read(kind: StatKind): String {
                calls.incrementAndGet()
                return "Battery 50%"
            }
        }
        startHome(LauncherConfig(stats = emptyList())).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            assertEquals(0, calls.get())
        }
    }
}

package app.sliver.launcher

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.StatusBarNotification
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.up
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import app.sliver.core.config.AppOverride
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Preset
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.applyPreset
import app.sliver.core.config.SortMode
import app.sliver.core.config.TopRowConfig
import app.sliver.core.config.TopRowMode
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppCategory
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.data.LaunchHistory
import app.sliver.launcher.system.NotificationDots
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow

private fun newDotsService(): NotificationDots =
    Robolectric.buildService(NotificationDots::class.java).create().get()

private fun resetDots() {
    newDotsService().onListenerDisconnected()
}

private fun defaultUser(): UserHandle = UserHandle.getUserHandleForUid(0)

private fun serialOf(user: UserHandle): Long {
    val manager = RuntimeEnvironment.getApplication().getSystemService(UserManager::class.java)!!
    return manager.getSerialNumberForUser(user)
}

private fun testNotification(
    pkg: String,
    id: Int,
    flags: Int = 0,
    tag: String = "tag-$id",
    user: UserHandle = defaultUser(),
): StatusBarNotification {
    val notification = Notification().apply { this.flags = flags }
    return StatusBarNotification(pkg, pkg, id, tag, 0, 0, 0, notification, user, 1000L + id)
}

private fun awaitCondition(timeoutMs: Long = 5_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (condition()) return
        Thread.sleep(20)
    }
    assertTrue("condition timed out", condition())
}

private fun appEntry(
    name: String,
    category: AppCategory = AppCategory.OTHER,
    installed: Long = 0L,
): AppEntry = AppEntry(AppKey("test.${name.lowercase().replace(' ', '_')}", "Main", 0), name, installed, category)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LaunchHistoryTest {
    private lateinit var scope: CoroutineScope
    private lateinit var dir: File

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dir = File(RuntimeEnvironment.getApplication().cacheDir, "history-${UUID.randomUUID()}")
        dir.mkdirs()
    }

    @After fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test fun keepsLastTwentyDistinctAppsMostRecentFirst() {
        val file = File(dir, "history.dat")
        val history = LaunchHistory(file, scope)
        val keys = (0 until 25).map { AppKey("pkg.$it", "Main", 0) }
        keys.forEach { history.record(it) }
        assertEquals(keys.takeLast(20).reversed(), history.recent.value)
        val existing = keys[10]
        history.record(existing)
        assertEquals(20, history.recent.value.size)
        assertEquals(existing, history.recent.value.first())
        assertEquals(20, history.recent.value.distinct().size)
        val expected = history.recent.value
        val existingEncoded = Base64.getEncoder().encodeToString(existing.packageName.toByteArray())
        awaitCondition {
            file.isFile && file.readText().lineSequence().let { lines ->
                val saved = lines.filter { it.isNotBlank() }.toList()
                saved.size == 20 && saved.first().substringBefore('\t') == existingEncoded
            }
        }
        awaitCondition { dir.listFiles()?.none { it.name.endsWith(".tmp") } == true }
        val reloaded = LaunchHistory(file, scope)
        awaitCondition { reloaded.recent.value == expected }
    }

    @Test fun recordsBeforeAsyncLoadAreMergedNewestFirst() {
        val file = File(dir, "merge.dat")
        val oldA = AppKey("pkg.old.a", "Main", 0)
        val oldB = AppKey("pkg.old.b", "Main", 0)
        // Both keys can appear in the first write; join the seed's remaining work too.
        runBlocking {
            val seed = LaunchHistory(file, this)
            seed.record(oldB)
            seed.record(oldA)
        }
        val oldAEncoded = Base64.getEncoder().encodeToString(oldA.packageName.toByteArray())
        val oldBEncoded = Base64.getEncoder().encodeToString(oldB.packageName.toByteArray())
        awaitCondition {
            file.isFile && file.readText().let { it.contains(oldAEncoded) && it.contains(oldBEncoded) }
        }

        val history = LaunchHistory(file, scope)
        val first = AppKey("pkg.new.1", "Main", 0)
        val second = AppKey("pkg.new.2", "Main", 0)
        history.record(first)
        history.record(second)
        val expected = listOf(second, first, oldA, oldB)
        awaitCondition { history.recent.value == expected }
        val secondEncoded = Base64.getEncoder().encodeToString(second.packageName.toByteArray())
        awaitCondition { file.readText().contains(secondEncoded) }
        val reloaded = LaunchHistory(file, scope)
        awaitCondition { reloaded.recent.value == expected }
    }

    @Test fun corruptFileIsSafeAndNextRecordRewritesIt() {
        val file = File(dir, "corrupt.dat")
        file.writeText("{ not a history file")
        val history = LaunchHistory(file, scope)
        assertEquals(emptyList<AppKey>(), history.recent.value)
        val key = AppKey("pkg.ok", "Main", 3)
        history.record(key)
        assertEquals(listOf(key), history.recent.value)
        val keyEncoded = Base64.getEncoder().encodeToString(key.packageName.toByteArray())
        awaitCondition { file.isFile && file.readText().contains(keyEncoded) }
        val reloaded = LaunchHistory(file, scope)
        awaitCondition { reloaded.recent.value == listOf(key) }

        file.writeBytes(byteArrayOf(0, -1, 2, 3, -4))
        val corruptReload = LaunchHistory(file, scope)
        Thread.sleep(100)
        assertEquals(emptyList<AppKey>(), corruptReload.recent.value)
    }

    @Test fun hiddenAppIsNeverRecordedAndIsPurgedFromFile() {
        val file = File(dir, "hidden.dat")
        val hiddenKey = AppKey("pkg.hidden", "Main", 0)
        val keptKey = AppKey("pkg.kept", "Main", 0)
        val seed = LaunchHistory(file, scope)
        seed.record(keptKey)
        seed.record(hiddenKey)
        val hiddenEncoded = Base64.getEncoder().encodeToString(hiddenKey.packageName.toByteArray())
        val keptEncoded = Base64.getEncoder().encodeToString(keptKey.packageName.toByteArray())
        awaitCondition {
            file.isFile && file.readText().let { it.contains(hiddenEncoded) && it.contains(keptEncoded) }
        }

        val hiddenFlow = MutableStateFlow<LauncherConfig?>(
            LauncherConfig(hidden = HiddenConfig(apps = setOf(hiddenKey))),
        )
        val history = LaunchHistory(file, scope, hiddenFlow)
        awaitCondition { history.recent.value == listOf(keptKey) }
        awaitCondition { !file.readText().contains(hiddenEncoded) }

        history.record(hiddenKey)
        assertEquals(listOf(keptKey), history.recent.value)

        hiddenFlow.value = LauncherConfig(hidden = HiddenConfig(apps = setOf(keptKey)))
        awaitCondition { history.recent.value.isEmpty() }
        awaitCondition { file.isFile && !file.readText().contains(keptEncoded) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class NotificationDotsTest {
    private lateinit var service: NotificationDots

    @Before fun setUp() {
        resetDots()
        service = newDotsService()
        service.onListenerConnected()
    }

    @After fun tearDown() {
        service.onListenerDisconnected()
    }

    private val pkg = "test.atlas"
    private val app get() = pkg to serialOf(defaultUser())

    @Test fun severalNotificationsKeepTheAppUntilTheLastIsRemoved() {
        val first = testNotification(pkg, 1)
        val second = testNotification(pkg, 2)
        service.onNotificationPosted(first)
        assertEquals(setOf(app), NotificationDots.apps.value)
        service.onNotificationPosted(second)
        assertEquals(setOf(app), NotificationDots.apps.value)
        service.onNotificationRemoved(first)
        assertEquals(setOf(app), NotificationDots.apps.value)
        service.onNotificationRemoved(second)
        assertTrue(NotificationDots.apps.value.isEmpty())
    }

    @Test fun repeatedPostOfSameNotificationDoesNotLeaveAStaleDot() {
        val note = testNotification(pkg, 1)
        service.onNotificationPosted(note)
        service.onNotificationPosted(note)
        service.onNotificationRemoved(note)
        assertTrue(NotificationDots.apps.value.isEmpty())
    }

    @Test fun ongoingAndGroupSummaryNotificationsAreIgnored() {
        val ongoing = testNotification(pkg, 1, flags = Notification.FLAG_ONGOING_EVENT)
        val summary = testNotification(pkg, 2, flags = Notification.FLAG_GROUP_SUMMARY)
        service.onNotificationPosted(ongoing)
        service.onNotificationPosted(summary)
        assertTrue(NotificationDots.apps.value.isEmpty())
        service.onNotificationPosted(testNotification(pkg, 3))
        assertEquals(setOf(app), NotificationDots.apps.value)
        service.onNotificationRemoved(testNotification(pkg, 3))
        assertTrue(NotificationDots.apps.value.isEmpty())
    }

    @Test fun connectRebuildsFromActiveNotificationsAndDisconnectClears() {
        val shadow = Shadow.extract<org.robolectric.shadows.ShadowNotificationListenerService>(service)
        shadow.addActiveNotification(testNotification(pkg, 1))
        shadow.addActiveNotification(testNotification(pkg, 2, flags = Notification.FLAG_ONGOING_EVENT))
        shadow.addActiveNotification(testNotification("test.beacon", 3))
        service.onListenerConnected()
        assertEquals(setOf(app, "test.beacon" to serialOf(defaultUser())), NotificationDots.apps.value)
        service.onListenerDisconnected()
        assertTrue(NotificationDots.apps.value.isEmpty())
    }

    @Test fun manifestDeclaresListenerWithBindPermission() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getServiceInfo(
            android.content.ComponentName(context, NotificationDots::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", info.permission)
        assertTrue(info.exported)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class ExtrasDrawerTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var dotsService: NotificationDots

    @Before fun setUp() {
        resetDots()
        sliver().launchHistory = LaunchHistory()
        dotsService = newDotsService()
        dotsService.onListenerConnected()
    }

    @After fun tearDown() {
        dotsService.onListenerDisconnected()
    }

    private fun openDrawer() {
        compose.onNodeWithTag("home").performTouchInput { swipeUp() }
        compose.awaitTag("drawer")
    }

    private fun search(text: String) {
        compose.onNodeWithTag("search").performTextInput(text)
        compose.waitForIdle()
    }

    private fun clearSearch() {
        compose.onNodeWithTag("search").performTextClearance()
        compose.waitForIdle()
    }

    private fun topRowApp(label: String) = compose.onNode(
        hasText(label) and hasAnyAncestor(hasTestTag("topRow")),
    )

    private fun topRowLabel(label: String) = compose.onNode(
        hasText(label) and hasTestTag("topRowLabel"),
        useUnmergedTree = true,
    )

    private fun assertNoTopRowApp(label: String) {
        compose.onAllNodes(hasText(label) and hasAnyAncestor(hasTestTag("topRow")))
            .assertCountEquals(0)
    }

    private fun assertTopRowOrder(vararg labels: String) {
        val bounds = labels.map { topRowApp(it).fetchSemanticsNode().boundsInRoot.left }
        assertEquals(bounds.sorted(), bounds)
    }

    private fun firstTopRowIconLeft(): Float {
        val row = compose.onNodeWithTag("topRow").fetchSemanticsNode().boundsInRoot
        return compose.onAllNodesWithTag("topRowIcon", useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }
            .filter { it.width > 0f && it.height > 0f && it.left >= row.left - 1f && it.left < row.right }
            .minOf { it.left }
    }

    private fun assertTopRowLabelUnderIcon(label: String) {
        val cell = topRowApp(label).fetchSemanticsNode().boundsInRoot
        val labelBounds = topRowLabel(label).fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag("topRow").fetchSemanticsNode().boundsInRoot
        val icons = compose.onAllNodesWithTag("topRowIcon", useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left >= row.left && it.right <= row.right }
        val icon = icons.minByOrNull { kotlin.math.abs(it.center.x - cell.center.x) }!!
        assertEquals(cell.center.x, labelBounds.center.x, 0.5f)
        assertEquals(icon.center.x, labelBounds.center.x, 0.5f)
        assertTrue(labelBounds.top >= icon.bottom)
        assertTrue(labelBounds.bottom <= row.bottom + 1f)
    }

    private fun postNotificationFor(app: AppEntry) {
        val pkg = app.key.packageName
        dotsService.onNotificationPosted(testNotification(pkg, 1))
    }

    @Test fun topRowRecentFollowsHistoryAndHidesWithSearch() {
        sliver().launchHistory = LaunchHistory().apply {
            record(key("Lumen"))
            record(key("Atlas"))
        }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 5))
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            topRowApp("Atlas").assertExists()
            topRowApp("Lumen").assertExists()
            assertTopRowOrder("Atlas", "Lumen")
            assertTopRowLabelUnderIcon("Atlas")
            search("at")
            compose.onNodeWithTag("topRow").assertDoesNotExist()
        }
    }

    @Test fun topRowOffShowsNothing() {
        sliver().launchHistory = LaunchHistory().apply { record(key("Atlas")) }
        startHome(LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.OFF))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("topRow").assertDoesNotExist()
        }
    }

    @Test fun topRowFirstItemAlignsWithListText() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        startHome(LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val row = compose.onNodeWithTag("topRow").fetchSemanticsNode().boundsInRoot
            val iconLeft = firstTopRowIconLeft()
            val listText = compose.onAllNodesWithText("Atlas", useUnmergedTree = true)
                .fetchSemanticsNodes().map { it.boundsInRoot }.single { it.top > row.bottom }
            assertEquals(28f * density, iconLeft, 0.5f)
            assertEquals(listText.left, iconLeft, 0.5f)
            assertTopRowLabelUnderIcon("Atlas")
        }
    }

    @Test fun topRowFirstItemAlignsInGrid() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        val config = LauncherConfig(
            drawer = DrawerConfig(layout = DrawerLayout.GRID),
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            assertEquals(28f * density, firstTopRowIconLeft(), 0.5f)
            assertTopRowLabelUnderIcon("Atlas")
        }
    }

    @Test fun folderRowsDoNotAnnounceALongPress() {
        val apps = listOf(
            appEntry("Atlas", AppCategory.GAMES),
            appEntry("Beacon", AppCategory.GAMES),
        )
        startHome(LauncherConfig(folders = true), apps = apps).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitText("Games")
            val node = compose.onNodeWithText("Games").fetchSemanticsNode()
            assertTrue(node.config.getOrNull(SemanticsActions.OnClick) != null)
            assertNull(node.config.getOrNull(SemanticsActions.OnLongClick))
        }
    }

    @Test fun topRowNewUsesLastFourteenDaysNewestFirstWithoutHiddenApps() {
        val now = System.currentTimeMillis()
        val fresh1 = appEntry("Fresh", installed = now - 1_000)
        val fresh2 = appEntry("Younger", installed = now - 2_000)
        val old = appEntry("Old", installed = now - 30L * 24 * 60 * 60 * 1000)
        val hidden = appEntry("Cedar", installed = now)
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.NEW, count = 3),
            hidden = HiddenConfig(apps = setOf(hidden.key)),
        )
        startHome(config, apps = listOf(old, fresh1, fresh2, hidden)).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            topRowApp("Fresh").assertExists()
            topRowApp("Younger").assertExists()
            assertTopRowOrder("Fresh", "Younger")
            assertNoTopRowApp("Old")
            assertNoTopRowApp("Cedar")
        }
    }

    @Test fun topRowShowsNotificationDotAndTalkBackLabel() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3),
            notificationDots = true,
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            postNotificationFor(atlas)
            compose.awaitTag("topRow")
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("has notifications").fetchSemanticsNodes().isNotEmpty()
            }
            val row = compose.onNodeWithTag("topRow").fetchSemanticsNode().boundsInRoot
            val node = topRowApp("Atlas").fetchSemanticsNode()
            assertEquals(listOf("Atlas"), node.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            assertTrue(node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().none { it == "Atlas" })
            val icon = compose.onAllNodesWithTag("topRowIcon", useUnmergedTree = true)
                .fetchSemanticsNodes().map { it.boundsInRoot }.single { it.left >= row.left && it.right <= row.right }
            val dot = compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().map { it.boundsInRoot }.single { it.top < row.bottom }
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            assertEquals(icon.right, dot.right, 0.5f)
            assertEquals(icon.top, dot.top, 0.5f)
            assertTrue(dot.left >= icon.left - 0.5f && dot.bottom <= icon.bottom + 0.5f)
            assertEquals(6f * density, dot.width, 0.5f)
        }
    }

    @Test fun topRowLabelIsAlwaysVisibleAndReadOnce() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        val config = LauncherConfig(
            drawer = DrawerConfig(layout = DrawerLayout.GRID, showLabels = false),
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            topRowLabel("Atlas").assertIsDisplayed()
            assertTopRowLabelUnderIcon("Atlas")
            compose.onAllNodes(hasText("Atlas") and hasAnyAncestor(hasTestTag("topRow")))
                .assertCountEquals(1)
            val node = topRowApp("Atlas").fetchSemanticsNode()
            assertEquals(
                listOf("Atlas"),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertTrue(
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().none { it == "Atlas" },
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun topRowLongNameEllipsizesOnOneLine() {
        val long = appEntry("Northwind Observatory", installed = System.currentTimeMillis())
        sliver().launchHistory = LaunchHistory().apply { record(long.key) }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 1))
        startHome(config, apps = listOf(long)).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val label = topRowLabel(long.label)
            label.assertIsDisplayed()
            val results = mutableListOf<TextLayoutResult>()
            label.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]?.action?.invoke(results)
            val layout = results.single()
            assertEquals(1, layout.lineCount)
            assertTrue(layout.isLineEllipsized(0))
            assertEquals(TextOverflow.Ellipsis, layout.layoutInput.overflow)
            val cell = topRowApp(long.label).fetchSemanticsNode().boundsInRoot
            val labelBounds = label.fetchSemanticsNode().boundsInRoot
            assertEquals(cell.center.x, labelBounds.center.x, 0.5f)
            assertTrue(labelBounds.left >= 0f)
            assertTrue(labelBounds.width <= cell.width + 0.5f)
        }
    }

    @Test fun topRowUsesCustomAppName() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 1),
            overrides = listOf(AppOverride(atlas.key, label = "Atlas Prime")),
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            topRowApp("Atlas Prime").assertExists()
            topRowLabel("Atlas Prime").assertIsDisplayed()
            assertNoTopRowApp("Atlas")
            assertTopRowLabelUnderIcon("Atlas Prime")
        }
    }

    @Test fun topRowFitsFiveAppsAndCellsAreWideEnough() {
        val names = listOf("Lumen", "Harbor", "Atlas", "Quill", "Beacon")
        sliver().launchHistory = LaunchHistory().apply { names.forEach { record(key(it)) } }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 5))
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val row = compose.onNodeWithTag("topRow").fetchSemanticsNode().boundsInRoot
            val cells = names.reversed().map { topRowApp(it).fetchSemanticsNode().boundsInRoot }
            assertEquals(28f * density, firstTopRowIconLeft(), 0.5f)
            assertTrue(cells.zipWithNext().all { (a, b) -> a.right <= b.left + 0.5f })
            assertTrue(cells.last().right <= row.right - 16f * density + 1f)
            cells.forEach {
                assertTrue(it.width >= 72f * density - 0.5f)
                assertTrue(it.height >= 48f * density)
            }
            assertTopRowLabelUnderIcon("Atlas")
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2f)
    fun topRowCellsGrowWithFontScale() {
        val atlas = TestApps.first { it.label == "Atlas" }
        sliver().launchHistory = LaunchHistory().apply { record(atlas.key) }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 1))
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val cell = topRowApp("Atlas").fetchSemanticsNode().boundsInRoot
            assertTrue(cell.width >= 140f * density)
            assertTrue(cell.height >= 48f * density)
            val label = topRowLabel("Atlas").fetchSemanticsNode().boundsInRoot
            assertEquals(cell.center.x, label.center.x, 0.5f)
            assertTrue(label.left >= 0f)
            assertTrue(label.right <= cell.right + 0.5f)
        }
    }

    @Test fun topRowScrollsSidewaysWhenAppsOverflow() {
        val names = AppNames.take(8)
        sliver().launchHistory = LaunchHistory().apply { names.forEach { record(key(it)) } }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 8))
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("topRow")
            val first = names.last()
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            assertEquals(28f * density, firstTopRowIconLeft(), 0.5f)
            val before = topRowApp(first).fetchSemanticsNode().boundsInRoot.left
            compose.onNodeWithTag("topRow").performTouchInput {
                swipeLeft(startX = right - 100f, endX = left + 100f)
            }
            compose.waitForIdle()
            val after = topRowApp(first).fetchSemanticsNode().boundsInRoot.left
            assertTrue("before=$before after=$after", after < before)
            topRowApp(names.first()).assertExists()
        }
    }

    @Test fun foldersReplaceTheFlatListOpenInPlaceAndBackReturns() {
        val apps = listOf(
            appEntry("Atlas", AppCategory.GAMES),
            appEntry("Beacon", AppCategory.GAMES),
            appEntry("Drift", AppCategory.VIDEO),
            appEntry("Ember", AppCategory.VIDEO),
            appEntry("Fathom", AppCategory.AUDIO),
        )
        startHome(LauncherConfig(folders = true), apps = apps).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            compose.awaitText("Games")
            compose.onNodeWithText("Video").assertExists()
            compose.onNodeWithText("Other").assertExists()
            compose.onNodeWithText("Audio").assertDoesNotExist()
            compose.onNodeWithText("Atlas").assertDoesNotExist()

            compose.onNodeWithText("Games").performClick()
            compose.awaitText("Atlas")
            compose.onNodeWithText("Beacon").assertExists()
            compose.onNodeWithText("Games").assertDoesNotExist()

            val activity = controller.get()
            activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
            compose.awaitText("Games")
            compose.onNodeWithText("Atlas").assertDoesNotExist()
            compose.onNodeWithTag("drawer").assertExists()
        }
    }

    @Test fun searchWithFoldersCoversEveryCategory() {
        val apps = listOf(
            appEntry("Atlas", AppCategory.GAMES),
            appEntry("Beacon", AppCategory.GAMES),
            appEntry("Drift", AppCategory.VIDEO),
            appEntry("Ember", AppCategory.VIDEO),
        )
        startHome(LauncherConfig(folders = true), apps = apps).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitText("Games")
            compose.onNodeWithText("Games").performClick()
            compose.awaitText("Atlas")
            search("emb")
            compose.awaitText("Ember")
            compose.onNodeWithText("Games").assertDoesNotExist()
            compose.onNodeWithText("Atlas").assertDoesNotExist()
            clearSearch()
            compose.awaitText("Games")
        }
    }

    @Test fun foldersAndHiddenAppsNeverMix() {
        val hidden = appEntry("Cedar", AppCategory.GAMES)
        val apps = listOf(
            appEntry("Atlas", AppCategory.GAMES),
            appEntry("Beacon", AppCategory.GAMES),
            hidden,
        )
        val config = LauncherConfig(
            folders = true,
            hidden = HiddenConfig(apps = setOf(hidden.key), secretWord = "moss"),
        )
        startHome(config, apps = apps).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitText("Games")
            compose.onNodeWithText("Games").performClick()
            compose.awaitText("Atlas")
            compose.onNodeWithText("Cedar").assertDoesNotExist()
            search("moss")
            compose.awaitTag("hiddenDrawer")
            compose.awaitText("Cedar")
            compose.onNodeWithText("Games").assertDoesNotExist()
        }
    }

    @Test fun dotsAppearOnFavoritesAndInTheListOnlyWhenEnabled() {
        val atlas = TestApps.first { it.label == "Atlas" }
        val harbor = TestApps.first { it.label == "Harbor" }
        val config = LauncherConfig(
            favorites = listOf(atlas.key, harbor.key),
            notificationDots = true,
        )
        startHome(config).use {
            compose.awaitTag("home")
            postNotificationFor(atlas)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val favorites = compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertEquals(1, favorites.size)
            val atlasNode = compose.onNodeWithText("Atlas").fetchSemanticsNode()
            assertTrue(
                atlasNode.config.getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty().any { it.contains("has notifications") },
            )
            compose.onNodeWithText("Harbor").assertExists()
            openDrawer()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                1,
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
        }
    }

    @Test fun dotsAreOffWhenTheSettingIsOff() {
        val atlas = TestApps.first { it.label == "Atlas" }
        val config = LauncherConfig(favorites = listOf(atlas.key), notificationDots = false)
        startHome(config).use {
            compose.awaitTag("home")
            postNotificationFor(atlas)
            compose.waitForIdle()
            assertTrue(
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
            openDrawer()
            compose.waitForIdle()
            assertTrue(
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test fun hiddenAppDotOnlyExistsInTheHiddenDrawer() {
        val cedar = TestApps.first { it.label == "Cedar" }
        val config = LauncherConfig(
            favorites = listOf(cedar.key),
            notificationDots = true,
            hidden = HiddenConfig(apps = setOf(cedar.key), secretWord = "moss"),
        )
        startHome(config).use {
            compose.awaitTag("home")
            postNotificationFor(cedar)
            compose.waitForIdle()
            compose.onNodeWithText("Cedar").assertDoesNotExist()
            openDrawer()
            compose.onNodeWithText("Cedar").assertDoesNotExist()
            assertTrue(
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
            search("moss")
            compose.awaitTag("hiddenDrawer")
            compose.awaitText("Cedar")
            assertTrue(
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )
        }
    }

    @Test fun gridDotsSitAtTheIconAndAnnounceThemselves() {
        val atlas = TestApps.first { it.label == "Atlas" }
        val config = LauncherConfig(
            drawer = DrawerConfig(layout = DrawerLayout.GRID),
            notificationDots = true,
        )
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            postNotificationFor(atlas)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                1,
                compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
        }
    }

    @Test fun letterRailFollowsVisibilityRules() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            search("at")
            compose.onNodeWithTag("letterRail").assertDoesNotExist()
            clearSearch()
            compose.awaitTag("letterRail")
        }
        startHome(LauncherConfig(drawer = DrawerConfig(sort = SortMode.RECENTLY_INSTALLED))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("letterRail").assertDoesNotExist()
        }
        startHome(LauncherConfig(folders = true)).use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("letterRail").assertDoesNotExist()
        }
        startHome(LauncherConfig(drawer = DrawerConfig(letterRail = false))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("letterRail").assertDoesNotExist()
        }
    }

    @Test fun letterRailIsHiddenWithOnlyOneLetter() {
        startHome(apps = listOf(appEntry("Atlas"), appEntry("Anchor"))).use {
            compose.awaitTag("home")
            openDrawer()
            compose.waitForIdle()
            compose.onNodeWithTag("letterRail").assertDoesNotExist()
        }
    }

    @Test fun letterRailExistsInTheHiddenDrawer() {
        val hiddenKeys = listOf(key("Cedar"), key("Harbor")).toSet()
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = hiddenKeys, secretWord = "moss"),
        )
        startHome(config, apps = TestApps).use {
            compose.awaitTag("home")
            openDrawer()
            search("moss")
            compose.awaitTag("hiddenDrawer")
            compose.awaitTag("letterRail")
        }
    }

    @Test fun letterRailTapAndScrubJumpWithoutLosingSidewaysDrift() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            assertTrue(compose.onAllNodesWithText("Yarrow").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("letterRail").performTouchInput {
                click(Offset(centerX, bottom - 2f))
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Yarrow").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("letterRail").performTouchInput {
                click(Offset(centerX, top + 2f))
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Atlas").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("letterRail").performTouchInput {
                down(Offset(centerX, top + 2f))
                moveTo(Offset(centerX - 120f, bottom - 2f), delayMillis = 200)
                up()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Yarrow").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("letterBubble").assertDoesNotExist()
        }
    }

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", shadows = [AuthReviewTest.RecordingLauncherApps::class])
    fun letterRailConsumesTouchesWithoutGesturesOrLaunches() {
        val config = LauncherConfig(
            bindings = DefaultBindings + listOf(
                Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.OpenSettings),
                Binding(Trigger(Zone.DRAWER, Gesture.LONG_PRESS), Action.OpenSettings),
            ),
        )
        startHome(config).use { controller ->
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            val launcher = controller.get().getSystemService(LauncherApps::class.java)!!
            val recorded = Shadow.extract<AuthReviewTest.RecordingLauncherApps>(launcher)
            compose.onNodeWithTag("letterRail").performTouchInput {
                swipeLeft(startX = right - 2f, endX = left + 2f)
            }
            compose.onNodeWithTag("letterRail").performTouchInput { longClick() }
            compose.onNodeWithTag("letterRail").performTouchInput { click() }
            compose.waitForIdle()
            compose.onNodeWithTag("drawer").assertExists()
            compose.onNodeWithText("Presets").assertDoesNotExist()
            assertTrue(recorded.launches.isEmpty())
        }
    }

    @Test
    fun letterRailShowsLargeCurrentLetterWhileTouching() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            compose.onNodeWithTag("letterRail").performTouchInput {
                down(Offset(centerX, bottom - 2f))
            }
            compose.waitForIdle()
            compose.onNodeWithTag("letterBubble", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("letterRail").performTouchInput { up() }
            compose.waitForIdle()
            compose.onNodeWithTag("letterBubble", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun autoKeyboardStillFocusesWithRailAndRailTouchClearsFocus() {
        val config = LauncherConfig(drawer = DrawerConfig(autoKeyboard = true))
        startHome(config).use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            compose.waitUntil(10_000) {
                runCatching { compose.onNodeWithTag("search").assertIsFocused() }.isSuccess
            }
            compose.onNodeWithTag("letterRail").performTouchInput { click() }
            compose.waitUntil(5_000) {
                runCatching { compose.onNodeWithTag("search").assertIsNotFocused() }.isSuccess
            }
            compose.onNodeWithTag("letterRail").assertExists()
        }
    }

    @Test
    fun letterRailIsOneAdjustableElementWithPaddedTouchStrip() {
        startHome().use {
            compose.awaitTag("home")
            openDrawer()
            compose.awaitTag("letterRail")
            val node = compose.onNodeWithTag("letterRail").fetchSemanticsNode()
            val drawerBounds = compose.onNodeWithTag("drawer").fetchSemanticsNode().boundsInRoot
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            assertTrue(node.boundsInRoot.width >= 32f * density)
            assertTrue(node.boundsInRoot.right <= drawerBounds.right - 8f * density)
            val rowNode = compose.onNodeWithText("Atlas").fetchSemanticsNode()
            assertTrue(rowNode.boundsInRoot.right <= node.boundsInRoot.left + 1f)
            val info = node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            assertTrue(info != null)
            assertEquals("Letter index, A", node.config.getOrNull(SemanticsProperties.ContentDescription)?.single())
            assertEquals("A", node.config.getOrNull(SemanticsProperties.StateDescription))
            val setProgress = node.config[SemanticsActions.SetProgress]
            setProgress.action?.invoke(23f)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Yarrow").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val after = compose.onNodeWithTag("letterRail").fetchSemanticsNode()
            assertEquals("Y", after.config.getOrNull(SemanticsProperties.StateDescription))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class DefaultLaunchHistoryWiringTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun sliverHistoryUsesAnAppPrivateFileAndPurgesNewlyHiddenApps() {
        val app = sliver()
        val hiddenKey = key("Atlas")
        app.launchHistory.record(hiddenKey)
        assertTrue(app.launchHistory.recent.value.contains(hiddenKey))
        val file = File(app.filesDir, LaunchHistory.FILE_NAME)
        val hiddenEncoded = Base64.getEncoder().encodeToString(hiddenKey.packageName.toByteArray())
        awaitCondition { file.isFile && file.readText().contains(hiddenEncoded) }
        startHome(LauncherConfig(hidden = HiddenConfig(apps = setOf(hiddenKey)))).use {
            compose.awaitTag("home")
            awaitCondition { app.launchHistory.recent.value.isEmpty() }
            awaitCondition { !file.readText().contains(hiddenEncoded) }
        }
    }
}

/** Drawer screenshots for the top row, folders, dots and letter rail. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class ExtrasDrawerScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var dotsService: NotificationDots

    private val dark = LauncherConfig(
        style = app.sliver.core.config.StyleSpec(theme = app.sliver.core.config.ThemeMode.DARK),
        favorites = listOf(key("Atlas"), key("Harbor"), key("Lumen"), key("Quill")),
    )

    @Before fun setUp() {
        resetDots()
        sliver().launchHistory = LaunchHistory()
        dotsService = newDotsService()
        dotsService.onListenerConnected()
    }

    @After fun tearDown() {
        dotsService.onListenerDisconnected()
    }

    private fun capture(activity: MainActivity, name: String) {
        compose.waitForIdle()
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val colors = intArrayOf(0xFF2B3A55.toInt(), 0xFF7A5C61.toInt(), 0xFF1E2A26.toInt())
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, view.width.toFloat(), view.height.toFloat(), colors, null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPaint(paint)
        view.draw(canvas)
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("screenshot not written: $file", file.length() > 0)
    }

    private fun shoot(
        name: String,
        config: LauncherConfig,
        apps: List<AppEntry> = TestApps,
        recent: List<String> = listOf("Lumen", "Harbor", "Atlas", "Quill", "Beacon"),
        notify: List<String> = listOf("Atlas", "Lumen"),
        steps: () -> Unit = {},
    ) {
        val history = LaunchHistory()
        recent.forEach { history.record(key(it)) }
        sliver().launchHistory = history
        startHome(config, apps = apps).use { controller ->
            compose.awaitTag("home")
            notify.forEach { label ->
                val pkg = apps.firstOrNull { it.label == label }?.key?.packageName ?: return@forEach
                dotsService.onNotificationPosted(testNotification(pkg, label.hashCode()))
            }
            compose.onNodeWithTag("home").performTouchInput { swipeUp() }
            compose.awaitTag("drawer")
            steps()
            capture(controller.get(), name)
        }
    }

    private fun categoryApps() = listOf(
        appEntry("Atlas", AppCategory.GAMES),
        appEntry("Beacon", AppCategory.GAMES),
        appEntry("Drift", AppCategory.VIDEO),
        appEntry("Ember", AppCategory.VIDEO),
        appEntry("Fathom", AppCategory.AUDIO),
        appEntry("Harbor", AppCategory.OTHER),
        appEntry("Lumen", AppCategory.PRODUCTIVITY),
        appEntry("Quill", AppCategory.PRODUCTIVITY),
    )

    private fun topDotsConfig() = dark.copy(
        topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 5),
        notificationDots = true,
    )

    @Test fun topRowDarkList() = shoot("toprow_dark_list", topDotsConfig()) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun topRowLightList() = shoot(
        "toprow_light_list",
        topDotsConfig().copy(style = dark.style.copy(theme = ThemeMode.LIGHT)),
    ) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun topRowGrid() = shoot(
        "toprow_grid",
        applyPreset(topDotsConfig(), app.sliver.core.config.Preset.CIRCLES),
    ) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun topRowOneApp() = shoot(
        "toprow_one_app",
        topDotsConfig(),
        recent = listOf("Atlas"),
        notify = listOf("Atlas"),
    ) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun topRowEightApps() = shoot(
        "toprow_eight_apps",
        topDotsConfig().copy(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 8)),
        recent = listOf("Lumen", "Harbor", "Atlas", "Quill", "Beacon", "Cedar", "Drift Notes", "Ember"),
        notify = emptyList(),
    )

    @Test
    @Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", fontScale = 2f)
    fun topRowFontScale2() = shoot(
        "toprow_font_scale_2",
        topDotsConfig(),
        notify = listOf("Atlas"),
    )

    @Test fun topRowDotsList() = shoot("extras_toprow_dots_list", topDotsConfig()) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun topRowDotsGrid() = shoot(
        "extras_toprow_dots_grid",
        applyPreset(topDotsConfig(), app.sliver.core.config.Preset.CIRCLES),
    ) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("has notifications", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun foldersList() = shoot(
        "extras_folders_list",
        topDotsConfig().copy(folders = true),
        apps = categoryApps(),
        recent = listOf("Atlas", "Drift", "Lumen", "Beacon"),
        notify = listOf("Atlas", "Lumen"),
    ) { compose.awaitText("Games") }

    @Test fun foldersGrid() = shoot(
        "extras_folders_grid",
        applyPreset(topDotsConfig().copy(folders = true), app.sliver.core.config.Preset.CIRCLES),
        apps = categoryApps(),
        recent = listOf("Atlas", "Drift", "Lumen", "Beacon"),
        notify = listOf("Atlas", "Lumen"),
    ) { compose.awaitText("Games") }

    @Test fun folderDetailGrid() = shoot(
        "extras_folder_detail_grid",
        applyPreset(topDotsConfig().copy(folders = true), app.sliver.core.config.Preset.CIRCLES),
        apps = categoryApps(),
        recent = listOf("Atlas", "Lumen"),
        notify = listOf("Atlas", "Lumen"),
    ) {
        compose.awaitText("Games")
        compose.onNodeWithText("Games").performClick()
        compose.awaitText("Atlas")
    }

    @Test fun railList() = shoot(
        "extras_rail_list",
        dark.copy(notificationDots = false),
        recent = emptyList(),
        notify = emptyList(),
    ) { compose.awaitTag("letterRail") }

    @Test fun railGrid() = shoot(
        "extras_rail_grid",
        applyPreset(dark, app.sliver.core.config.Preset.CIRCLES).copy(notificationDots = false),
        recent = emptyList(),
        notify = emptyList(),
    ) { compose.awaitTag("letterRail") }
}

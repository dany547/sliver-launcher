package app.sliver.launcher.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.app.job.JobScheduler
import app.sliver.core.config.ConfigCodec
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import app.sliver.launcher.system.WallpaperJob
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class WallpaperEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val dayMs = 24 * 60 * 60 * 1000L
    private val baseDay = 20_000L
    private val baseTime = baseDay * dayMs

    private class FakeTransport : WallpaperTransport {
        val apiCalls = CopyOnWriteArrayList<String>()
        val imageCalls = CopyOnWriteArrayList<String>()
        var apiHandler: suspend (String) -> String? = { null }
        var imageHandler: suspend (String) -> ByteArray? = { null }
        var apiLimit: WallpaperResponse.RateLimited? = null
        var apiLimitFor: (String) -> WallpaperResponse.RateLimited? = { null }
        var imageLimit: WallpaperResponse.RateLimited? = null

        override suspend fun api(url: String): WallpaperResponse<String> {
            apiCalls += url
            return apiLimitFor(url) ?: apiLimit ?: apiHandler(url)?.let { WallpaperResponse.Ok(it) } ?: WallpaperResponse.Failure
        }

        override suspend fun image(url: String): WallpaperResponse<ByteArray> {
            imageCalls += url
            return imageLimit ?: imageHandler(url)?.let { WallpaperResponse.Ok(it) } ?: WallpaperResponse.Failure
        }
    }

    private class Recorder {
        val calls = CopyOnWriteArrayList<Pair<Bitmap, WallpaperTarget>>()
        val threads = CopyOnWriteArrayList<Thread>()
        val pixels = CopyOnWriteArrayList<Int>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        @Volatile var fail = false
        @Volatile var delayMs = 0L
        @Volatile var beforeSet: (WallpaperTarget) -> Unit = {}

        fun set(bitmap: Bitmap, target: WallpaperTarget) {
            val now = active.incrementAndGet()
            maxActive.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            try {
                threads += Thread.currentThread()
                if (delayMs > 0) Thread.sleep(delayMs)
                beforeSet(target)
                if (fail) throw IOException("wallpaper manager failed")
                pixels += bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                calls += bitmap to target
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private class FakeFolder : WallpaperFolder {
        var items: List<FolderItem>? = emptyList()
        override fun list(treeUri: String): List<FolderItem>? = items
    }

    private class Harness(
        val config: LauncherConfig,
        val transport: FakeTransport,
        val recorder: Recorder,
        val folder: FakeFolder,
        val baseDir: File,
        val state: WallpaperChanger,
        var clock: Long,
        var connection: WallpaperConnection,
        var systemDark: Boolean = false,
        var screen: WallpaperScreen = WallpaperScreen(300, 600),
    ) {
    }

    private var clock = baseTime
    private var connection = WallpaperConnection.UNMETERED
    private var systemDark = false
    private var debounceMs = 0L
    private var screen = WallpaperScreen(300, 600)

    private fun create(
        config: LauncherConfig,
        transport: FakeTransport = FakeTransport(),
        recorder: Recorder = Recorder(),
        folder: FakeFolder = FakeFolder(),
        baseDir: File = File(temp.root, "wallpaper"),
        initialClock: Long = baseTime,
        connectionValue: WallpaperConnection = WallpaperConnection.UNMETERED,
        dark: Boolean = false,
        wallpaperIdentity: (() -> String?)? = null,
    ): Harness {
        clock = initialClock
        connection = connectionValue
        systemDark = dark
        val deps = WallpaperDeps(
            transport = transport,
            clock = { clock },
            zone = ZoneOffset.UTC,
            connectivity = { connection },
            screen = { screen },
            setWallpaper = recorder::set,
            folder = folder,
            baseDir = baseDir,
            debounceMs = debounceMs,
            systemDark = { systemDark },
            wallpaperIdentity = wallpaperIdentity,
        )
        val changer = WallpaperChanger(app, deps)
        changer.onConfigChanged(config)
        return Harness(config, transport, recorder, folder, baseDir, changer, initialClock, connectionValue, dark)
    }

    private fun config(
        sources: Set<WallpaperSource> = setOf(WallpaperSource.OPENVERSE),
        style: WallpaperStyle = WallpaperStyle.MINIMAL,
        tone: WallpaperTone = WallpaperTone.ANY,
        enabled: Boolean = true,
        target: WallpaperTarget = WallpaperTarget.HOME,
        wifiOnly: Boolean = true,
        query: String = "",
        folder: String? = null,
        theme: ThemeMode = ThemeMode.SYSTEM,
    ) = LauncherConfig(
        style = StyleSpec(theme = theme),
        wallpaper = WallpaperConfig(
            enabled = enabled,
            sources = sources,
            style = style,
            query = query,
            tone = tone,
            target = target,
            wifiOnly = wifiOnly,
            folder = folder,
        ),
    )

    private fun bytes(color: Int, width: Int = 1000, height: Int = 1600): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val out = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun openverse(ids: List<String>): String = """
        {"results":[
          ${ids.joinToString(",") { id ->
        """{"id":"$id","title":"Title $id","creator":"Creator $id","url":"https://upload.wikimedia.org/$id.jpg","license":"cc0","license_url":"https://creativecommons.org/publicdomain/zero/1.0/","foreign_landing_url":"https://example.org/$id","filesize":1000}"""
    }}
        ]}
    """.trimIndent()

    private fun awaitCalls(h: Harness, count: Int, timeoutMs: Long = 8000) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            if (h.recorder.calls.size >= count && !h.state.state.value.working) return
            Thread.sleep(5)
        }
        error("timed out waiting for $count calls, got ${h.recorder.calls.size}, state=${h.state.state.value}")
    }

    private fun awaitError(h: Harness, error: WallpaperError, timeoutMs: Long = 8000) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            val state = h.state.state.value
            if (!state.working && state.error == error) return
            Thread.sleep(5)
        }
        error("timed out waiting for $error, state=${h.state.state.value}")
    }

    private fun awaitCredit(h: Harness, timeoutMs: Long = 8000): WallpaperState {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            val state = h.state.state.value
            if (state.credit != null) return state
            Thread.sleep(5)
        }
        error("timed out waiting for credit, state=${h.state.state.value}")
    }

    @Test fun openverseFillsPoolReusesItAndKeepsCredit() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("a", "b")) }
        transport.imageHandler = { url -> if (url.endsWith("a.jpg")) bytes(Color.WHITE) else bytes(Color.BLACK) }
        val h = create(config(target = WallpaperTarget.LOCK), transport)

        h.state.next()
        awaitCalls(h, 1)
        val state = h.state.state.value
        assertEquals("Title a", state.credit?.title)
        assertEquals("Creator a", state.credit?.creator)
        assertEquals("CC0 1.0", state.credit?.license)
        assertEquals("https://creativecommons.org/publicdomain/zero/1.0/", state.credit?.licenseUrl)
        assertEquals("https://example.org/a", state.credit?.pageUrl)
        assertEquals(WallpaperSource.OPENVERSE, state.credit?.source)
        assertEquals(baseTime, state.changedAt)
        assertNull(state.error)
        assertEquals(WallpaperTarget.LOCK, h.recorder.calls.single().second)
        assertEquals(300, h.recorder.calls.single().first.width)
        assertEquals(600, h.recorder.calls.single().first.height)
        assertEquals(1, transport.apiCalls.size)
        val apiUrl = transport.apiCalls.single()
        assertTrue(apiUrl.startsWith("https://api.openverse.org/v1/images/?"))
        assertTrue(apiUrl.contains("aspect_ratio=tall"))
        assertTrue(apiUrl.contains("size=large"))
        assertTrue(apiUrl.contains("license=cc0,pdm,by,by-sa"))
        assertTrue(apiUrl.contains("mature=false"))
        assertTrue(apiUrl.contains("page_size=20"))
        assertTrue(File(h.baseDir, "pool_minimal.json").isFile)
        assertEquals(listOf("https://upload.wikimedia.org/a.jpg"), transport.imageCalls)

        h.state.next()
        awaitCalls(h, 2)
        assertEquals("Title b", h.state.state.value.credit?.title)
        assertEquals(1, transport.apiCalls.size)
        assertEquals(listOf("https://upload.wikimedia.org/a.jpg", "https://upload.wikimedia.org/b.jpg"), transport.imageCalls)

        h.state.next()
        awaitError(h, WallpaperError.NOTHING_FOUND)
        assertEquals(2, transport.apiCalls.size)
        assertEquals("Title b", h.state.state.value.credit?.title)
        assertEquals(baseTime, h.state.state.value.changedAt)
    }

    private fun scheduled(h: Harness, pendingOnly: Boolean = false): Boolean {
        val result = CopyOnWriteArrayList<Boolean>()
        val done = CountDownLatch(1)
        h.state.startScheduled(pendingOnly) { result += it; done.countDown() }
        assertTrue(done.await(8, TimeUnit.SECONDS))
        return result.single()
    }

    private fun awaitSnapshot(h: Harness, matches: (WallpaperStore.Snapshot) -> Boolean): WallpaperStore.Snapshot {
        val store = WallpaperStore(h.baseDir)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        do {
            val snapshot = store.load()
            if (matches(snapshot)) return snapshot
            Thread.sleep(5)
        } while (System.nanoTime() < deadline)
        error("timed out waiting for wallpaper snapshot: ${store.load()}")
    }

    private fun photoTransport() = FakeTransport().apply {
        apiHandler = { openverse(listOf("first", "second", "third")) }
        imageHandler = { url -> bytes(if (url.endsWith("first.jpg")) Color.WHITE else Color.BLACK) }
    }

    private fun LauncherConfig.target(target: WallpaperTarget) = copy(wallpaper = wallpaper.copy(target = target))

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun targetOnlyReusesTheRenderedImageOfflineWithoutChangingRotation() {
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        val previous = WallpaperStore(h.baseDir).load()
        assertTrue(previous.imageCached)
        connection = WallpaperConnection.OFFLINE
        clock += dayMs
        screen = WallpaperScreen(400, 800)

        h.state.onConfigChanged(h.config.target(WallpaperTarget.BOTH))
        awaitCalls(h, 2)
        assertEquals(listOf(WallpaperTarget.HOME, WallpaperTarget.BOTH), h.recorder.calls.map { it.second })
        assertEquals(listOf(Color.WHITE, Color.WHITE), h.recorder.pixels)
        assertTrue(h.recorder.threads.all { it != Looper.getMainLooper().thread })
        assertEquals(listOf("https://upload.wikimedia.org/first.jpg"), h.transport.imageCalls)
        assertEquals(1, h.transport.apiCalls.size)
        val updated = WallpaperStore(h.baseDir).load()
        assertFalse(updated.hasPending)
        assertEquals(previous.credit, updated.credit)
        assertEquals(previous.changedAt, updated.changedAt)
        assertEquals(previous.recent, updated.recent)
    }

    @Test fun narrowingEitherScreenDoesNotSetOrFetch() {
        for (target in listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)) {
            val h = create(config(target = WallpaperTarget.BOTH), photoTransport(), baseDir = temp.newFolder())
            h.state.next()
            awaitCalls(h, 1)
            h.state.onConfigChanged(h.config.target(target))
            val saved = awaitSnapshot(h) { it.configKey?.contains("\"${target.name}\"") == true }
            assertFalse(saved.hasPending)
            assertFalse(scheduled(h, pendingOnly = true))
            assertEquals(listOf(WallpaperTarget.BOTH), h.recorder.calls.map { it.second })
            assertEquals(1, h.transport.imageCalls.size)
        }
    }

    @Test fun otherRequestChangesWinWhetherSimultaneousOrAlreadyPending() {
        debounceMs = 300
        for (alreadyPending in listOf(false, true)) {
            val transport = photoTransport().apply {
                apiHandler = { url -> openverse(listOf(if (url.contains("q=forest")) "second" else "first")) }
            }
            val h = create(config(), transport, baseDir = temp.newFolder())
            h.state.next()
            awaitCalls(h, 1)
            val changed = config(style = WallpaperStyle.NATURE)
            if (alreadyPending) {
                h.state.onConfigChanged(changed)
                awaitSnapshot(h) { it.pending }
            }
            h.state.onConfigChanged(changed.target(WallpaperTarget.LOCK))
            awaitCalls(h, 2)
            assertEquals(listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK), h.recorder.calls.map { it.second })
            assertEquals("Title second", h.state.state.value.credit?.title)
            assertEquals(2, transport.imageCalls.size)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun legacyStateDoesNotTriggerAChangeButMissingAndUnreadableImagesFallBack() {
        for (legacy in listOf(true, false)) {
            val dir = temp.newFolder()
            val h = if (legacy) {
                WallpaperStore(dir).save(WallpaperStore.Snapshot(
                    changedAt = baseTime,
                    configKey = """[true,"OPENVERSE","MINIMAL",null,"ANY","HOME",null,null]""",
                ))
                create(config(), photoTransport(), baseDir = dir).also {
                    assertFalse(scheduled(it, pendingOnly = true))
                    assertFalse(scheduled(it))
                    assertTrue(it.transport.apiCalls.isEmpty())
                }
            } else {
                create(config(), photoTransport(), baseDir = dir).also {
                    it.state.next()
                    awaitCalls(it, 1)
                    assertTrue(WallpaperStore(dir).load().imageCached)
                    File(dir, "current.jpg").writeText("not a JPEG")
                }
            }
            h.state.onConfigChanged(h.config.target(WallpaperTarget.BOTH))
            awaitCalls(h, if (legacy) 1 else 2)
            assertEquals(WallpaperTarget.BOTH, h.recorder.calls.last().second)
            assertEquals(if (legacy) "Title first" else "Title second", h.state.state.value.credit?.title)
        }
    }

    @Test fun failedCacheWriteDoesNotFailTheSetOrAllowAnOlderImageAfterRestart() {
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        val cache = File(h.baseDir, "current.jpg")
        val old = File(h.baseDir, "old.jpg")
        assertTrue(cache.renameTo(old))
        assertTrue(cache.mkdir())
        File(cache, "obstruction").writeText("block atomic rename")

        h.state.next()
        awaitCalls(h, 2)
        assertEquals("Title second", h.state.state.value.credit?.title)
        assertNull(h.state.state.value.error)
        assertFalse(WallpaperStore(h.baseDir).load().imageCached)
        // Even if an older file occupies the cache path, the snapshot must reject it.
        assertTrue(cache.renameTo(File(h.baseDir, "obstruction")))
        assertTrue(old.renameTo(cache))
        val restarted = create(config(target = WallpaperTarget.BOTH), h.transport)
        awaitCalls(restarted, 1)
        assertEquals("Title third", restarted.state.state.value.credit?.title)
    }

    @Test fun staleImageAndSnapshotAreRejectedIfDiskCouldNotInvalidateEither() {
        val lockId = AtomicInteger(1)
        val identity = { "1:${lockId.get()}" }
        val h = create(config(), photoTransport(), wallpaperIdentity = identity)
        h.state.next()
        awaitCalls(h, 1)
        val saved = WallpaperStore(h.baseDir).load()
        assertEquals("1:1", saved.wallpaperIdentity)

        // The platform accepted a set, but a disk failure left both files unchanged.
        lockId.incrementAndGet()
        val restarted = create(config(target = WallpaperTarget.BOTH), h.transport, wallpaperIdentity = identity)
        awaitCalls(restarted, 1)
        assertEquals("Title second", restarted.state.state.value.credit?.title)
        assertEquals(WallpaperTarget.BOTH, restarted.recorder.calls.single().second)
    }

    @Test fun disabledDailyOnlySavesTheSettingAndNextUsesTheNewTarget() {
        val h = create(config(enabled = false), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        h.state.onConfigChanged(h.config.target(WallpaperTarget.LOCK))
        val saved = awaitSnapshot(h) { it.configKey?.contains("\"LOCK\"") == true }
        assertFalse(saved.hasPending)
        assertFalse(scheduled(h, pendingOnly = true))
        assertEquals(1, h.recorder.calls.size)
        h.state.next()
        awaitCalls(h, 2)
        assertEquals(WallpaperTarget.LOCK, h.recorder.calls.last().second)
        assertEquals("Title second", h.state.state.value.credit?.title)
    }

    @Test fun rapidTargetChangesUseTheReallyAppliedTarget() {
        debounceMs = 500
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        h.state.onConfigChanged(h.config.target(WallpaperTarget.BOTH))
        awaitSnapshot(h) { it.targetPending }
        h.state.onConfigChanged(h.config)
        awaitSnapshot(h) { !it.hasPending }
        assertFalse(scheduled(h, pendingOnly = true))
        assertEquals(1, h.recorder.calls.size)

        h.state.onConfigChanged(h.config.target(WallpaperTarget.LOCK))
        awaitSnapshot(h) { it.targetPending }
        h.state.onConfigChanged(h.config.target(WallpaperTarget.BOTH))
        awaitCalls(h, 2)
        assertEquals(listOf(WallpaperTarget.HOME, WallpaperTarget.BOTH), h.recorder.calls.map { it.second })
        assertEquals(1, h.transport.imageCalls.size)
    }

    @Test fun targetChangeDuringAPlatformSetUsesTheCompletedApply() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        h.recorder.beforeSet = { target ->
            if (target == WallpaperTarget.LOCK) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        h.state.onConfigChanged(h.config.target(WallpaperTarget.LOCK))
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            h.state.onConfigChanged(h.config)
        } finally {
            release.countDown()
        }
        awaitCalls(h, 3)
        assertEquals(listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK, WallpaperTarget.HOME),
            h.recorder.calls.map { it.second })
        assertEquals(1, h.recorder.maxActive.get())
        assertEquals(1, h.transport.imageCalls.size)
    }

    @Test fun targetIntentSurvivesRestartDuringDebounceAndDoesNotRequireWifi() {
        debounceMs = 120_000
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        val target = h.config.target(WallpaperTarget.BOTH)
        h.state.onConfigChanged(target)
        awaitSnapshot(h) { it.targetPending }
        val scheduler = app.getSystemService(JobScheduler::class.java)!!
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (scheduler.getPendingJob(WallpaperJob.PENDING_ID) == null && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(android.app.job.JobInfo.NETWORK_TYPE_NONE, scheduler.getPendingJob(WallpaperJob.PENDING_ID)?.networkType)
        assertEquals(1, h.recorder.calls.size)

        debounceMs = 0
        val restarted = create(target, connectionValue = WallpaperConnection.OFFLINE)
        awaitCalls(restarted, 1)
        assertEquals(WallpaperTarget.BOTH, restarted.recorder.calls.single().second)
        assertEquals("Title first", restarted.state.state.value.credit?.title)
        assertTrue(restarted.transport.apiCalls.isEmpty() && restarted.transport.imageCalls.isEmpty())
        assertFalse(WallpaperStore(h.baseDir).load().hasPending)
    }

    @Test fun failedTargetSetKeepsIntentWithoutRetryingInALoop() {
        val h = create(config(), photoTransport())
        h.state.next()
        awaitCalls(h, 1)
        h.recorder.fail = true
        val target = h.config.target(WallpaperTarget.LOCK)
        h.state.onConfigChanged(target)
        awaitError(h, WallpaperError.FAILED)
        assertTrue(WallpaperStore(h.baseDir).load().targetPending)
        assertEquals(2, h.recorder.threads.size)
        assertNull(app.getSystemService(JobScheduler::class.java)!!.getPendingJob(WallpaperJob.PENDING_ID))
        assertEquals("Title first", h.state.state.value.credit?.title)

        val restarted = create(target, connectionValue = WallpaperConnection.METERED)
        awaitCalls(restarted, 1)
        assertEquals(WallpaperTarget.LOCK, restarted.recorder.calls.single().second)
        assertNull(restarted.state.state.value.error)
        assertTrue(restarted.transport.apiCalls.isEmpty() && restarted.transport.imageCalls.isEmpty())
    }

    @Test fun oldDailyCapIsIgnoredAndFailedSearchesDoNotAdvanceTheCursorOrConsumeQuota() {
        val dir = temp.newFolder()
        File(dir, "state.json").writeText("""{"searchDay":$baseDay,"searchCount":4,"error":"LIMIT_REACHED"}""")
        val transport = FakeTransport()
        val h = create(config(), transport, baseDir = dir)
        repeat(5) {
            assertTrue(scheduled(h))
            assertEquals(WallpaperError.FAILED, h.state.state.value.error)
        }
        assertEquals(5, transport.apiCalls.size)
        assertEquals(1, transport.apiCalls.distinct().size)
        assertTrue(transport.apiCalls.first().endsWith("&page=1"))

        transport.apiHandler = { openverse(listOf("recovered")) }
        transport.imageHandler = { bytes(Color.BLUE) }
        assertFalse(scheduled(h))
        assertEquals(6, transport.apiCalls.size)
        assertEquals("Title recovered", h.state.state.value.credit?.title)
        assertNull(h.state.state.value.error)
    }

    @Test fun apiRateLimitFallsThroughAndManualTapStillTriesAnUnblockedSource() {
        val transport = FakeTransport().apply { apiLimit = WallpaperResponse.RateLimited(72_181_000) }
        val h = create(config(sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.GENERATED)), transport)
        h.state.next()
        awaitCalls(h, 1)
        assertEquals(WallpaperSource.GENERATED, h.state.state.value.credit?.source)
        assertNull(h.state.state.value.error)
        assertEquals(1, transport.apiCalls.size)

        h.state.next()
        awaitCalls(h, 2)
        assertEquals(WallpaperSource.GENERATED, h.state.state.value.credit?.source)
        assertNull(h.state.state.value.error)
        assertEquals(1, transport.apiCalls.size)
        assertTrue(transport.imageCalls.isEmpty())
    }

    @Test fun imageRateLimitPersistsAcrossRestartAndRetriesTheUnusedPoolAtExpiry() {
        val transport = FakeTransport().apply {
            apiHandler = { openverse(listOf("limited", "unused")) }
            imageLimit = WallpaperResponse.RateLimited(20_000)
        }
        val config = config()
        val first = create(config, transport)
        assertTrue(scheduled(first))
        assertEquals(WallpaperError.LIMIT_REACHED, first.state.state.value.error)
        assertEquals(1, transport.apiCalls.size)
        assertEquals(listOf("https://upload.wikimedia.org/limited.jpg"), transport.imageCalls)

        val resumed = FakeTransport().apply { imageHandler = { bytes(Color.BLUE) } }
        val restarted = create(config, resumed, initialClock = baseTime + 19_999)
        assertTrue(scheduled(restarted, pendingOnly = true))
        assertEquals(WallpaperError.LIMIT_REACHED, restarted.state.state.value.error)
        assertTrue(resumed.apiCalls.isEmpty() && resumed.imageCalls.isEmpty())

        clock = baseTime + 20_000
        assertFalse(scheduled(restarted))
        assertEquals("Title limited", restarted.state.state.value.credit?.title)
        assertNull(restarted.state.state.value.error)
        assertTrue(resumed.apiCalls.isEmpty())
        assertEquals(listOf("https://upload.wikimedia.org/limited.jpg"), resumed.imageCalls)
        restarted.state.next()
        awaitCalls(restarted, 2)
        assertEquals("Title unused", restarted.state.state.value.credit?.title)
        assertTrue(resumed.apiCalls.isEmpty())
    }

    @Test fun openverseRotatesPhrasesPagesAndWrapsAcrossRestart() {
        val transport = FakeTransport().apply { apiHandler = { """{"page_count":2,"results":[]}""" } }
        val config = config()
        val first = create(config, transport)
        repeat(4) { assertFalse(scheduled(first)) }
        val restarted = create(config, transport)
        repeat(3) { assertFalse(scheduled(restarted)) }
        assertEquals(
            listOf("minimalist" to 1, "minimal%20abstract" to 1, "simple%20shapes" to 1,
                "minimalist" to 2, "minimal%20abstract" to 2, "simple%20shapes" to 2, "minimalist" to 1),
            transport.apiCalls.map { it.substringAfter("q=").substringBefore('&') to it.substringAfter("&page=").toInt() },
        )
    }

    @Test fun changingCustomQueryDoesNotUseThePreviousPoolOrPage() {
        val transport = FakeTransport().apply {
            apiHandler = { url ->
                openverse(if (url.contains("q=first&")) listOf("first", "unused") else listOf("second"))
                    .replace("\"results\"", "\"page_count\":2,\"results\"")
            }
            imageHandler = { bytes(Color.BLUE) }
        }
        val first = create(config(style = WallpaperStyle.CUSTOM, query = "first"), transport)
        first.state.next()
        awaitCalls(first, 1)
        assertEquals("Title first", first.state.state.value.credit?.title)

        val second = create(config(style = WallpaperStyle.CUSTOM, query = "second"), transport)
        second.state.next()
        awaitCalls(second, 1)
        assertEquals("Title second", second.state.state.value.credit?.title)
        assertEquals(2, transport.apiCalls.size)
        assertTrue(transport.apiCalls.last().contains("q=second&"))
        assertTrue(transport.apiCalls.last().endsWith("&page=1"))
        assertFalse(transport.imageCalls.any { it.endsWith("unused.jpg") })
    }

    private fun commonsPhoto(id: String, continuation: String = ""): String = """
        { $continuation "query":{"pages":[{"title":"File:$id.jpg","imageinfo":[{
          "mime":"image/jpeg", "thumburl":"https://upload.wikimedia.org/$id.jpg",
          "thumbwidth":1500, "thumbheight":1000, "extmetadata":{"LicenseShortName":{"value":"CC BY 4.0"}}
        }]}]}}
    """.trimIndent()

    @Test fun migratedDefaultUsesCommonsEndToEndWhileOpenverseIsBlocked() {
        val config = ConfigCodec.decode("""{"schemaVersion":1,"wallpaper":{"enabled":true,"sources":["OPENVERSE"],"tone":"ANY"}}""")!!
        assertEquals(2, config.schemaVersion)
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), config.wallpaper.sources)
        val dir = temp.newFolder()
        val oddDay = baseTime + dayMs  // Openverse is first in rotation, but must be skipped.
        File(dir, "state.json").writeText("""{"blockedUntil":{"OPENVERSE":${oddDay + 72_181_000}}}""")
        val transport = FakeTransport().apply {
            apiHandler = { if (it.contains("gcmtitle=Category%3AQuality%20images%20of%20fog"))
                """{"batchcomplete":true}""" else commonsPhoto("Fog") }
            imageHandler = { bytes(Color.BLUE, 1500, 1000) }
        }
        val h = create(config, transport, baseDir = dir, initialClock = oddDay)
        assertFalse(scheduled(h))
        assertEquals("Fog", h.state.state.value.credit?.title)
        assertEquals(WallpaperSource.COMMONS, h.state.state.value.credit?.source)
        assertNull(h.state.state.value.error)
        assertEquals(300, h.recorder.calls.single().first.width)
        assertEquals(600, h.recorder.calls.single().first.height)
        assertEquals(2, transport.apiCalls.size)
        assertTrue(transport.apiCalls[0].contains("gcmtitle=Category%3AQuality%20images%20of%20fog"))
        assertTrue(transport.apiCalls[1].contains("gcmtitle=Category%3AFeatured%20pictures%20of%20fog"))
        assertEquals(listOf("https://upload.wikimedia.org/Fog.jpg"), transport.imageCalls)
    }

    @Test fun commonsRotatesCategoryTokensAcrossRestartAndWrapsExhaustedCategories() {
        val transport = FakeTransport().apply {
            apiHandler = { url ->
                if (url.contains("gcmtitle=Category%3AQuality%20images%20of%20mountains&") && !url.contains("gcmcontinue"))
                    """{"continue":{"gcmcontinue":"page|4+tree &fog"},"query":{"pages":[]}}"""
                else """{"batchcomplete":true}"""
            }
        }
        val config = config(sources = setOf(WallpaperSource.COMMONS), style = WallpaperStyle.MOUNTAINS)
        val first = create(config, transport)
        assertFalse(scheduled(first))
        val restored = create(config, transport)
        repeat(2) { assertFalse(scheduled(restored)) }
        assertEquals(listOf("Featured%20pictures%20of%20mountains", "Quality%20images%20of%20mountains",
            "Featured%20pictures%20of%20mountains", "Quality%20images%20of%20mountains",
            "Featured%20pictures%20of%20mountains", "Quality%20images%20of%20mountains"),
            transport.apiCalls.map { it.substringAfter("gcmtitle=Category%3A").substringBefore('&') })
        assertEquals(listOf(3), transport.apiCalls.indices.filter { transport.apiCalls[it].contains("gcmcontinue") })
        assertTrue(transport.apiCalls[3].contains("gcmcontinue=page%7C4%2Btree%20%26fog"))
    }

    @Test fun commonsApiErrorFallsThroughAndIsRetryableWithoutSavingOrAdvancing() {
        val transport = FakeTransport().apply {
            apiHandler = { """{"error":{"code":"cirrussearch-too-busy-error"}}""" }
        }
        val dir = temp.newFolder()
        val fallback = create(config(sources = setOf(WallpaperSource.COMMONS, WallpaperSource.GENERATED)), transport, baseDir = dir)
        assertFalse(scheduled(fallback))
        assertEquals(WallpaperSource.GENERATED, fallback.state.state.value.credit?.source)
        assertNull(fallback.state.state.value.error)
        assertFalse(File(dir, "pool_commons_minimal.json").exists())

        val onlyCommons = create(config(sources = setOf(WallpaperSource.COMMONS)), transport, baseDir = dir, initialClock = baseTime + dayMs)
        repeat(2) { assertTrue(scheduled(onlyCommons)) }
        assertEquals(WallpaperError.FAILED, onlyCommons.state.state.value.error)
        assertEquals(3, transport.apiCalls.size)
        assertEquals(1, transport.apiCalls.distinct().size)
        assertFalse(File(dir, "pool_commons_minimal.json").exists())
    }

    @Test fun commonsCustomUsesSearchOffsetsAndResumesSameOffsetAfterAnApiError() {
        val transport = FakeTransport().apply {
            apiHandler = { url ->
                if (!url.contains("gsroffset")) """{"continue":{"gsroffset":50},"query":{"pages":[]}}"""
                else if (apiCalls.size == 2) """{"error":{"code":"cirrussearch-too-busy-error"}}"""
                else commonsPhoto("Pines")
            }
            imageHandler = { bytes(Color.GREEN, 1500, 1000) }
        }
        val config = config(sources = setOf(WallpaperSource.COMMONS), style = WallpaperStyle.CUSTOM, query = "  misty pines  ")
        val first = create(config, transport)
        assertFalse(scheduled(first))
        assertTrue(scheduled(first))
        val resumed = create(config, transport)
        assertFalse(scheduled(resumed))
        assertEquals("Pines", resumed.state.state.value.credit?.title)
        assertTrue(transport.apiCalls.all { it.contains("generator=search") && it.contains("gsrsearch=misty%20pines") })
        assertFalse(transport.apiCalls.first().contains("gsroffset"))
        assertTrue(transport.apiCalls[1].contains("&gsroffset=50"))
        assertEquals(transport.apiCalls[1], transport.apiCalls[2])
    }

    @Test fun earliestEnabledCooldownDeterminesRetryAcrossSources() {
        val transport = FakeTransport().apply {
            apiLimitFor = { url -> WallpaperResponse.RateLimited(if (url.contains("commons.wikimedia.org")) 20_000L else 72_181_000L) }
        }
        val mixed = create(config(sources = setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE)), transport)
        assertTrue(scheduled(mixed))
        assertEquals(WallpaperError.LIMIT_REACHED, mixed.state.state.value.error)
        assertEquals(2, transport.apiCalls.size)
        assertTrue(scheduled(mixed, pendingOnly = true))
        assertEquals(2, transport.apiCalls.size)

        val manual = create(config(sources = setOf(WallpaperSource.COMMONS)), transport, baseDir = temp.newFolder())
        assertFalse(WallpaperStore(manual.baseDir).load().pending)
        manual.state.next()
        awaitError(manual, WallpaperError.LIMIT_REACHED)
        assertTrue(WallpaperStore(manual.baseDir).load().pending)
        assertEquals(3, transport.apiCalls.size)
    }

    @Test fun commonsSkipsAtMostThreeEmptyCategoriesThenResumesAtTheNextOne() {
        val transport = FakeTransport().apply {
            apiHandler = { url -> if (url.contains("Minimalist%20photography")) commonsPhoto("Minimal")
                else """{"batchcomplete":true}""" }
            imageHandler = { bytes(Color.BLUE, 1500, 1000) }
        }
        val h = create(config(sources = setOf(WallpaperSource.COMMONS)), transport)
        assertFalse(scheduled(h))
        assertEquals(3, transport.apiCalls.size)
        assertEquals(WallpaperError.NOTHING_FOUND, h.state.state.value.error)
        assertFalse(WallpaperStore(h.baseDir).load().pending)
        assertTrue(transport.imageCalls.isEmpty())
        assertFalse(scheduled(h))
        assertEquals(4, transport.apiCalls.size)
        assertEquals("Minimal", h.state.state.value.credit?.title)
    }

    @Test fun unblockedCommonsFailureWinsOverOpenverseCooldownAndDrivesPending() {
        val transport = FakeTransport().apply {
            apiLimitFor = { url -> if (url.contains("openverse.org")) WallpaperResponse.RateLimited(72_181_000)
                else if (apiCalls.size == 1) WallpaperResponse.RateLimited(20_000) else null }
            apiHandler = { """{"error":{"code":"cirrussearch-too-busy-error"}}""" }
        }
        val config = config(sources = setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
            style = WallpaperStyle.CUSTOM, query = "unmatched")
        val h = create(config, transport)
        assertTrue(scheduled(h))
        assertEquals(WallpaperError.LIMIT_REACHED, h.state.state.value.error)
        assertTrue(WallpaperStore(h.baseDir).load().pending)

        clock += 20_000
        assertTrue(scheduled(h, pendingOnly = true))
        assertEquals(WallpaperError.FAILED, h.state.state.value.error)
        assertTrue(WallpaperStore(h.baseDir).load().pending)

        transport.apiHandler = { """{"batchcomplete":true}""" }
        assertFalse(scheduled(h, pendingOnly = true))
        assertEquals(WallpaperError.NOTHING_FOUND, h.state.state.value.error)
        assertFalse(WallpaperStore(h.baseDir).load().pending)
        assertEquals(1, transport.apiCalls.count { it.contains("openverse.org") })
        assertEquals(3, transport.apiCalls.count { it.contains("commons.wikimedia.org") })
    }

    @Test fun clockRollbackAndCorruptDeadlinesCannotKeepCommonsBlocked() {
        val config = config(sources = setOf(WallpaperSource.COMMONS), style = WallpaperStyle.CUSTOM, query = "fog")
        val transport = FakeTransport().apply { apiLimit = WallpaperResponse.RateLimited(20_000) }
        val first = create(config, transport)
        assertTrue(scheduled(first))
        assertEquals(baseTime, WallpaperStore(first.baseDir).load().blocks[WallpaperSource.COMMONS]?.startedAt)

        transport.apiLimit = null
        transport.apiHandler = { """{"batchcomplete":true}""" }
        val rollback = create(config, transport, initialClock = baseTime - 1000)
        assertFalse(scheduled(rollback))
        assertEquals(WallpaperError.NOTHING_FOUND, rollback.state.state.value.error)
        assertEquals(2, transport.apiCalls.size)

        val corrupt = temp.newFolder()
        File(corrupt, "state.json").writeText("""{"blockedUntil":{"COMMONS":${Long.MAX_VALUE}}}""")
        val restarted = create(config, transport, baseDir = corrupt)
        assertFalse(scheduled(restarted))
        assertEquals(WallpaperError.NOTHING_FOUND, restarted.state.state.value.error)
        assertEquals(3, transport.apiCalls.size)
    }

    @Test fun toneTriesAFewCandidatesAndPicksTheClosest() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("light", "dark", "warm")) }
        transport.imageHandler = { url ->
            when {
                url.endsWith("light.jpg") -> bytes(Color.rgb(240, 240, 235))
                url.endsWith("dark.jpg") -> bytes(Color.rgb(12, 14, 20))
                else -> bytes(Color.rgb(200, 90, 40))
            }
        }
        val h = create(config(tone = WallpaperTone.AUTO, theme = ThemeMode.DARK), transport)
        h.state.next()
        awaitCalls(h, 1)
        assertEquals("Title dark", h.state.state.value.credit?.title)
        assertEquals(listOf("light.jpg", "dark.jpg"), transport.imageCalls.map { it.substringAfterLast('/') })
    }

    @Test fun metFetchesOnlyAFewPublicDomainObjects() {
        val transport = FakeTransport()
        transport.apiHandler = { url ->
            when {
                url.contains("/v1.1/search?") -> """{"total":9,"objectIDs":[1,2,3,4,5,6,7,8]}"""
                url.endsWith("/objects/1") -> """{"objectID":1,"isPublicDomain":false,"primaryImage":"https://images.metmuseum.org/1.jpg","title":"No"}"""
                url.endsWith("/objects/2") -> """{"objectID":2,"isPublicDomain":true,"primaryImage":"https://images.metmuseum.org/2.jpg","title":"Yes","artistDisplayName":"Painter","objectURL":"https://www.metmuseum.org/art/collection/search/2"}"""
                else -> null
            }
        }
        transport.imageHandler = { bytes(Color.rgb(30, 40, 60)) }
        val h = create(
            config(sources = setOf(WallpaperSource.MET), style = WallpaperStyle.CLASSIC_ART),
            transport,
        )
        h.state.next()
        awaitCalls(h, 1)
        assertEquals("Yes", h.state.state.value.credit?.title)
        assertEquals("Painter", h.state.state.value.credit?.creator)
        assertEquals("Public Domain", h.state.state.value.credit?.license)
        assertEquals(WallpaperSource.MET, h.state.state.value.credit?.source)
        val search = transport.apiCalls.first()
        assertTrue(search.startsWith("https://collectionapi.metmuseum.org/public/collection/v1.1/search?"))
        assertTrue(search.contains("hasImages=true"))
        assertTrue(search.contains("isPublicDomain=true"))
        assertTrue(search.contains("q=painting"))
        assertTrue(search.contains("departmentId=11"))
        assertTrue(transport.apiCalls.size <= 3)
        assertFalse(transport.apiCalls.any { it.endsWith("/objects/8") })
    }

    @Test fun metAdvancesPastTheFirstSixIdsAndReusesThePageAfterRestart() {
        val transport = FakeTransport().apply {
            apiHandler = { url ->
                if (url.contains("/search?")) """{"objectIDs":[1,2,3,4,5,6,7,8]}"""
                else {
                    val id = url.substringAfterLast('/').toInt()
                    """{"objectID":$id,"isPublicDomain":${id >= 7},"primaryImage":"https://images.metmuseum.org/$id.jpg","title":"$id"}"""
                }
            }
            imageHandler = { bytes(Color.WHITE) }
        }
        val config = config(sources = setOf(WallpaperSource.MET))
        val first = create(config, transport)
        first.state.next()
        awaitError(first, WallpaperError.NOTHING_FOUND)
        assertEquals(7, transport.apiCalls.size)
        val restarted = create(config, transport, initialClock = baseTime + dayMs)
        restarted.state.next()
        awaitCalls(restarted, 1)
        assertEquals("7", restarted.state.state.value.credit?.title)
        restarted.state.next()
        awaitCalls(restarted, 2)
        assertEquals("8", restarted.state.state.value.credit?.title)
        assertEquals(1, transport.apiCalls.count { it.contains("/search?") })
    }

    @Test fun folderPicksFromTheTreeAndReportsMissingFolder() {
        val folder = FakeFolder()
        folder.items = listOf(
            FolderItem("uri1", "One.jpg") { bytes(Color.WHITE) },
            FolderItem("uri2", "Two.jpg") { bytes(Color.BLACK) },
        )
        val transport = FakeTransport()
        val h = create(config(sources = setOf(WallpaperSource.FOLDER), folder = "content://tree/pictures"), transport, folder = folder)
        h.state.next()
        awaitCalls(h, 1)
        assertEquals("One.jpg", h.state.state.value.credit?.title)
        assertEquals(WallpaperSource.FOLDER, h.state.state.value.credit?.source)
        assertNull(h.state.state.value.credit?.creator)
        assertTrue(transport.apiCalls.isEmpty() && transport.imageCalls.isEmpty())

        h.state.next()
        awaitCalls(h, 2)
        assertEquals("Two.jpg", h.state.state.value.credit?.title)

        val missing = create(
            config(sources = setOf(WallpaperSource.FOLDER), folder = "content://tree/missing"),
            transport,
        )
        missing.folder.items = null
        missing.state.next()
        awaitError(missing, WallpaperError.NO_FOLDER)
        assertTrue(missing.recorder.calls.isEmpty())

        val noUri = create(config(sources = setOf(WallpaperSource.FOLDER), folder = null), transport)
        noUri.state.next()
        awaitError(noUri, WallpaperError.NO_FOLDER)
    }

    @Test fun generatedWorksOfflineEvenWhenDisabledAndIgnoresNetwork() {
        val transport = FakeTransport()
        val h = create(
            config(
                sources = setOf(WallpaperSource.GENERATED),
                tone = WallpaperTone.DARK,
                theme = ThemeMode.DARK,
                enabled = false,
            ),
            transport,
            connectionValue = WallpaperConnection.OFFLINE,
        )
        h.state.next()
        awaitCalls(h, 1)
        val state = h.state.state.value
        assertEquals(WallpaperSource.GENERATED, state.credit?.source)
        assertEquals(300, h.recorder.calls.single().first.width)
        assertEquals(600, h.recorder.calls.single().first.height)
        assertTrue(transport.apiCalls.isEmpty() && transport.imageCalls.isEmpty())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun consecutiveGeneratedRequestsDrawDifferentImagesOnTheSameDay() {
        val h = create(config(sources = setOf(WallpaperSource.GENERATED)))
        h.state.next()
        awaitCalls(h, 1)
        h.state.next()
        awaitCalls(h, 2)
        assertFalse(h.recorder.calls[0].first.sameAs(h.recorder.calls[1].first))
        assertEquals(baseTime, h.state.state.value.changedAt)
    }

    @Test fun missingFolderStaysVisibleWithASuccessfulFallbackOrNetworkError() {
        val h = create(config(sources = setOf(WallpaperSource.FOLDER, WallpaperSource.OPENVERSE, WallpaperSource.GENERATED)),
            connectionValue = WallpaperConnection.OFFLINE)
        h.state.next()
        awaitCalls(h, 1)
        assertEquals(WallpaperError.NO_FOLDER, h.state.state.value.error)
        assertEquals(WallpaperSource.GENERATED, h.state.state.value.credit?.source)

        val withoutFallback = create(config(sources = setOf(WallpaperSource.FOLDER, WallpaperSource.OPENVERSE)),
            baseDir = File(temp.root, "no-fallback"), connectionValue = WallpaperConnection.OFFLINE)
        withoutFallback.state.next()
        awaitError(withoutFallback, WallpaperError.NO_FOLDER)
        assertTrue(withoutFallback.recorder.calls.isEmpty())
    }

    @Test fun rotatatesSourcesByDayAndFallsBackToTheNextOne() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("a")) }
        transport.imageHandler = { bytes(Color.rgb(20, 30, 40)) }
        val h = create(
            config(sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.GENERATED)),
            transport,
        )
        h.state.next()
        awaitCalls(h, 1)
        assertEquals(WallpaperSource.OPENVERSE, h.state.state.value.credit?.source)
        assertEquals(1, transport.apiCalls.size)

        clock += dayMs
        h.state.next()
        awaitCalls(h, 2)
        assertEquals(WallpaperSource.GENERATED, h.state.state.value.credit?.source)
        assertEquals(1, transport.apiCalls.size)

        val fallbackTransport = FakeTransport()
        fallbackTransport.apiHandler = { """{"results":[]}""" }
        val fallback = create(
            config(sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.GENERATED)),
            fallbackTransport,
            baseDir = File(temp.root, "fallback"),
        )
        fallback.state.next()
        awaitCalls(fallback, 1)
        assertEquals(WallpaperSource.GENERATED, fallback.state.state.value.credit?.source)
        assertNull(fallback.state.state.value.error)
        assertEquals(1, fallbackTransport.apiCalls.size)
    }

    @Test fun failureKeepsTheOldImageAndCredit() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("a", "b")) }
        transport.imageHandler = { bytes(Color.rgb(20, 30, 40)) }
        val h = create(config(), transport)
        h.state.next()
        awaitCalls(h, 1)
        val oldCredit = h.state.state.value.credit
        val oldChangedAt = h.state.state.value.changedAt

        transport.imageHandler = { null }
        h.state.next()
        awaitError(h, WallpaperError.FAILED)
        assertEquals(1, h.recorder.calls.size)
        assertEquals(oldCredit, h.state.state.value.credit)
        assertEquals(oldChangedAt, h.state.state.value.changedAt)

        h.recorder.fail = true
        transport.imageHandler = { bytes(Color.rgb(80, 90, 100)) }
        transport.apiHandler = { openverse(listOf("c")) }
        h.state.next()
        awaitError(h, WallpaperError.FAILED)
        assertEquals(1, h.recorder.calls.size)
        assertEquals(oldCredit, h.state.state.value.credit)
        assertEquals(oldChangedAt, h.state.state.value.changedAt)
    }

    @Test fun offlineAndWifiOnlyRules() {
        val offlineTransport = FakeTransport()
        offlineTransport.apiHandler = { openverse(listOf("a")) }
        offlineTransport.imageHandler = { bytes(Color.WHITE) }
        val offline = create(config(wifiOnly = false), offlineTransport, connectionValue = WallpaperConnection.OFFLINE)
        offline.state.next()
        awaitError(offline, WallpaperError.NO_NETWORK)
        assertTrue(offlineTransport.apiCalls.isEmpty())
        assertNull(offline.state.state.value.credit)

        val meteredTransport = FakeTransport()
        meteredTransport.apiHandler = { openverse(listOf("a")) }
        meteredTransport.imageHandler = { bytes(Color.WHITE) }
        val metered = create(
            config(wifiOnly = true),
            meteredTransport,
            baseDir = File(temp.root, "metered"),
            connectionValue = WallpaperConnection.METERED,
        )
        metered.state.next()
        awaitCalls(metered, 1)
        assertEquals(1, meteredTransport.apiCalls.size)
    }

    @Test fun wifiOnlyRejectsConfigTriggeredChangeButNextIgnoresIt() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("a", "b")) }
        transport.imageHandler = { bytes(Color.WHITE) }
        debounceMs = 20
        val baseline = config(tone = WallpaperTone.ANY, wifiOnly = true)
        val h = create(baseline, transport, connectionValue = WallpaperConnection.METERED)
        h.state.next()
        awaitCalls(h, 1)
        val oldCredit = h.state.state.value.credit

        h.state.onConfigChanged(config(tone = WallpaperTone.LIGHT, wifiOnly = true))
        awaitError(h, WallpaperError.WAITING_FOR_WIFI)
        assertEquals(1, h.recorder.calls.size)
        assertEquals(oldCredit, h.state.state.value.credit)
        assertTrue(transport.apiCalls.size == 1)
        debounceMs = 0L
    }

    @Test fun waitingSettingsChangeRunsOnWifiEvenAfterRestartAndSuccessEarlierToday() {
        val scheduler = app.getSystemService(JobScheduler::class.java)!!
        val transport = FakeTransport().apply {
            apiHandler = { if (it.contains("q=forest")) openverse(listOf("new")) else openverse(listOf("old")) }
            imageHandler = { bytes(Color.WHITE) }
        }
        val original = config()
        val updated = config(style = WallpaperStyle.NATURE)
        val first = create(original, transport, connectionValue = WallpaperConnection.METERED)
        first.state.next()
        awaitCalls(first, 1)
        first.state.onConfigChanged(updated)
        awaitError(first, WallpaperError.WAITING_FOR_WIFI)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (scheduler.getPendingJob(WallpaperJob.PENDING_ID) == null && System.nanoTime() < deadline) Thread.sleep(5)
        val pending = scheduler.getPendingJob(WallpaperJob.PENDING_ID)!!
        assertFalse(pending.isPeriodic)
        assertEquals(android.app.job.JobInfo.NETWORK_TYPE_UNMETERED, pending.networkType)
        scheduler.cancel(WallpaperJob.PENDING_ID)

        val restarted = create(updated, transport, connectionValue = WallpaperConnection.METERED)
        awaitError(restarted, WallpaperError.WAITING_FOR_WIFI)
        val restoreDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (scheduler.getPendingJob(WallpaperJob.PENDING_ID) == null && System.nanoTime() < restoreDeadline) Thread.sleep(5)
        assertTrue(scheduler.getPendingJob(WallpaperJob.PENDING_ID) != null)
        connection = WallpaperConnection.UNMETERED
        val done = CountDownLatch(1)
        restarted.state.startScheduled(true) { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("Title new", restarted.state.state.value.credit?.title)
        assertEquals(1, restarted.recorder.calls.size)
        assertEquals(baseTime, restarted.state.state.value.changedAt)
    }

    @Test fun stateAndCreditSurviveARestartAndPoolIsReused() {
        val transport = FakeTransport()
        transport.apiHandler = { openverse(listOf("a", "b")) }
        transport.imageHandler = { bytes(Color.WHITE) }
        val dir = File(temp.root, "restart")
        val first = create(config(), transport, baseDir = dir)
        first.state.next()
        awaitCalls(first, 1)
        val state = first.state.state.value

        val secondTransport = FakeTransport()
        secondTransport.imageHandler = { bytes(Color.BLACK) }
        val second = create(config(), secondTransport, baseDir = dir)
        val loaded = awaitCredit(second)
        assertEquals(state.credit, loaded.credit)
        assertEquals(state.changedAt, loaded.changedAt)
        assertNull(loaded.error)

        second.state.next()
        awaitCalls(second, 1)
        assertEquals("Title b", second.state.state.value.credit?.title)
        assertTrue(secondTransport.apiCalls.isEmpty())
    }


    @Test fun openverseSkipsLandscapeSmallAndOversizedCandidates() {
        val transport = FakeTransport()
        transport.apiHandler = {
            """
            {"results":[
              {"id":"land","title":"Landscape","url":"https://upload.wikimedia.org/land.jpg","width":1600,"height":1000},
              {"id":"small","title":"Small","url":"https://upload.wikimedia.org/small.jpg","width":900,"height":1600},
              {"id":"actual-land","title":"Wrong metadata","url":"https://upload.wikimedia.org/actual-land.jpg"},
              {"id":"huge","title":"Huge","url":"https://upload.wikimedia.org/huge.jpg","filesize":15728641},
              {"id":"ok","title":"Portrait","url":"https://upload.wikimedia.org/ok.jpg"}
            ]}
            """.trimIndent()
        }
        transport.imageHandler = { url ->
            when {
                url.endsWith("actual-land.jpg") -> bytes(Color.WHITE, 1600, 1000)
                !url.endsWith("ok.jpg") -> error("metadata should prevent this download")
                else -> bytes(Color.BLUE, 1000, 1600)
            }
        }
        val h = create(config(), transport)
        h.state.next()
        awaitCalls(h, 1)
        assertEquals("Portrait", h.state.state.value.credit?.title)
        assertEquals(
            listOf(
                "https://upload.wikimedia.org/actual-land.jpg",
                "https://upload.wikimedia.org/ok.jpg",
            ),
            transport.imageCalls,
        )
    }

    @Test fun openverseDoesNotRedownloadRejectedImagesAfterRefillAndRestart() {
        val transport = FakeTransport().apply {
            apiHandler = { openverse(listOf("invalid", "light", "dark")) }
            imageHandler = { url -> when (url.substringAfterLast('/')) {
                "invalid.jpg" -> bytes(Color.WHITE, 1600, 1000)
                "light.jpg" -> bytes(Color.WHITE)
                else -> bytes(Color.BLACK)
            } }
        }
        val config = config(tone = WallpaperTone.DARK)
        val first = create(config, transport)
        first.state.next()
        awaitCalls(first, 1)
        assertEquals(3, transport.imageCalls.size)
        val second = create(config, transport, initialClock = baseTime + dayMs)
        second.state.next()
        awaitError(second, WallpaperError.NOTHING_FOUND)
        assertEquals(2, transport.apiCalls.size)
        assertEquals(3, transport.imageCalls.size)
    }

    @Test fun decodeMemoryFailureDoesNotReplaceWallpaperAndNextCanRecover() {
        val folder = FakeFolder().apply {
            items = listOf(FolderItem("1", "large.jpg") { throw OutOfMemoryError("decode") })
        }
        val h = create(config(sources = setOf(WallpaperSource.FOLDER), folder = "content://tree/pictures"), folder = folder)
        h.state.next()
        awaitError(h, WallpaperError.FAILED)
        assertTrue(h.recorder.calls.isEmpty())
        folder.items = listOf(FolderItem("2", "smaller.jpg") { bytes(Color.WHITE) })
        h.state.next()
        awaitCalls(h, 1)
        assertEquals("smaller.jpg", h.state.state.value.credit?.title)
    }

    @Test fun lastErrorSurvivesRestart() {
        val dir = File(temp.root, "restart-error")
        val transport = FakeTransport()
        transport.apiHandler = { """{"results":[]}""" }
        val first = create(config(), transport, baseDir = dir)
        first.state.next()
        awaitError(first, WallpaperError.NOTHING_FOUND)
        assertNull(first.state.state.value.credit)

        val second = create(config(), FakeTransport(), baseDir = dir)
        awaitError(second, WallpaperError.NOTHING_FOUND)
        assertNull(second.state.state.value.credit)
    }

    @Test fun changesRunOffTheMainThreadAndBusyNextTapsAreDropped() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val transport = FakeTransport().apply {
            apiHandler = { openverse(listOf("a", "b")) }
            imageHandler = {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                bytes(Color.WHITE)
            }
        }
        val h = create(config(), transport)
        h.state.next()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            repeat(8) { h.state.next() }
        } finally {
            release.countDown()
        }
        awaitCalls(h, 1)
        // A scheduled call queues behind any accepted work and serves as a drain barrier.
        val drained = CountDownLatch(1)
        h.state.runScheduled { drained.countDown() }
        assertTrue(drained.await(5, TimeUnit.SECONDS))
        assertEquals(1, h.recorder.maxActive.get())
        assertTrue(h.recorder.threads.all { it != Looper.getMainLooper().thread })
        assertEquals(1, h.recorder.calls.size)
        assertEquals(1, transport.imageCalls.size)
    }

    @Test fun changingSettingsCancelsInFlightWorkBeforeItCanApplyOldTarget() {
        val entered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val transport = FakeTransport().apply {
            apiHandler = { openverse(listOf("a")) }
            imageHandler = {
                try {
                    entered.countDown()
                    awaitCancellation()
                } finally {
                    cancelled.countDown()
                }
            }
        }
        val h = create(config(), transport)
        h.state.next()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), target = WallpaperTarget.LOCK))
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        awaitCalls(h, 1)
        assertEquals(WallpaperTarget.LOCK, h.recorder.calls.single().second)
        assertEquals(WallpaperSource.GENERATED, h.state.state.value.credit?.source)
    }

    @Test fun configChangeIsDebouncedAndUnrelatedChangesDoNotChangeTheImage() {
        debounceMs = 120L
        val transport = FakeTransport()
        val h = create(
            config(sources = setOf(WallpaperSource.GENERATED), enabled = false),
            transport,
        )
        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), enabled = true))
        awaitCalls(h, 1)
        assertEquals(1, h.recorder.calls.size)

        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), style = WallpaperStyle.NATURE))
        Thread.sleep(20)
        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), style = WallpaperStyle.OCEAN))
        Thread.sleep(20)
        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), style = WallpaperStyle.MOUNTAINS))
        Thread.sleep(350)
        assertEquals(2, h.recorder.calls.size)
        assertTrue(!h.state.state.value.working)

        val unrelated = config(sources = setOf(WallpaperSource.GENERATED), style = WallpaperStyle.MOUNTAINS)
            .copy(style = StyleSpec(wallpaperDim = 0.8f, theme = ThemeMode.DARK))
        h.state.onConfigChanged(unrelated)
        Thread.sleep(300)
        assertEquals(2, h.recorder.calls.size)

        h.state.onConfigChanged(config(sources = setOf(WallpaperSource.GENERATED), enabled = false))
        Thread.sleep(300)
        assertEquals(2, h.recorder.calls.size)
        debounceMs = 0L
    }
}

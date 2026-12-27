package app.sliver.launcher.system

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ComponentName
import android.graphics.Bitmap
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.WallpaperChanger
import app.sliver.launcher.data.WallpaperConnection
import app.sliver.launcher.data.WallpaperDeps
import app.sliver.launcher.data.WallpaperFolder
import app.sliver.launcher.data.WallpaperError
import app.sliver.launcher.data.WallpaperResponse
import app.sliver.launcher.data.UpdateState
import app.sliver.launcher.data.Updater
import app.sliver.launcher.data.WallpaperScreen
import java.io.ByteArrayOutputStream
import app.sliver.launcher.data.WallpaperTransport
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
// Scheduler unit tests own the scheduler; only integration tests start SliverApp's collector.
@Config(sdk = [37], application = Application::class)
class WallpaperJobTest {
    @get:Rule val temp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)!!

    private fun config(
        enabled: Boolean = true,
        sources: Set<WallpaperSource> = setOf(WallpaperSource.OPENVERSE),
        wifiOnly: Boolean = true,
        style: WallpaperStyle = WallpaperStyle.MINIMAL,
    ) = WallpaperConfig(
        enabled = enabled,
        sources = sources,
        style = style,
        tone = WallpaperTone.ANY,
        target = WallpaperTarget.HOME,
        wifiOnly = wifiOnly,
    )

    @Test fun enabledSchedulesOnePeriodicDailyJobAndDisabledCancelsIt() {
        WallpaperJob.schedule(app, config())
        val info = scheduler.getPendingJob(WallpaperJob.JOB_ID)
        assertNotNull(info)
        info!!
        assertEquals(ComponentName(app, WallpaperJob::class.java), info.service)
        assertTrue(info.isPeriodic)
        assertEquals(TimeUnit.DAYS.toMillis(1), info.intervalMillis)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, info.networkType)
        assertEquals(WallpaperJob.backoff, info.initialBackoffMillis)
        assertEquals(JobInfo.BACKOFF_POLICY_EXPONENTIAL, info.backoffPolicy)

        WallpaperJob.schedule(app, config(style = WallpaperStyle.NATURE))
        assertSame(info, scheduler.getPendingJob(WallpaperJob.JOB_ID))
        WallpaperJob.schedule(app, config(wifiOnly = false))
        assertEquals(JobInfo.NETWORK_TYPE_ANY, scheduler.getPendingJob(WallpaperJob.JOB_ID)!!.networkType)
        assertEquals(1, scheduler.allPendingJobs.size)

        WallpaperJob.schedule(app, config(enabled = false))
        assertNull(scheduler.getPendingJob(WallpaperJob.JOB_ID))
        assertEquals(0, scheduler.allPendingJobs.size)
    }

    @Test @Config(sdk = [28])
    fun api28SchedulesDailyAndPendingJobsForEveryWallpaperNetworkType() {
        val cases = listOf(
            config(sources = setOf(WallpaperSource.FOLDER)) to JobInfo.NETWORK_TYPE_NONE,
            config(sources = setOf(WallpaperSource.GENERATED)) to JobInfo.NETWORK_TYPE_NONE,
            config(wifiOnly = false) to JobInfo.NETWORK_TYPE_ANY,
            config(wifiOnly = true) to JobInfo.NETWORK_TYPE_UNMETERED,
        )
        cases.forEachIndexed { index, (config, expectedNetwork) ->
            WallpaperJob.schedule(app, config)
            WallpaperJob.schedulePending(app, config, "request-$index")
            assertEquals(2, scheduler.allPendingJobs.size)
            val daily = scheduler.getPendingJob(WallpaperJob.JOB_ID)!!
            val pending = scheduler.getPendingJob(WallpaperJob.PENDING_ID)!!
            assertTrue(daily.isPeriodic)
            assertFalse(pending.isPeriodic)
            assertEquals(expectedNetwork, daily.networkType)
            assertEquals(expectedNetwork, pending.networkType)
            assertEquals(0L, pending.minLatencyMillis)
            assertEquals(WallpaperJob.backoff, pending.initialBackoffMillis)
        }
    }

    @Test fun networkTypeFollowsSourcesAndWifiOnly() {
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.OPENVERSE), wifiOnly = true)))
        assertEquals(JobInfo.NETWORK_TYPE_ANY, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.OPENVERSE), wifiOnly = false)))
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.MET), wifiOnly = true)))
        assertEquals(JobInfo.NETWORK_TYPE_NONE, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.FOLDER))))
        assertEquals(JobInfo.NETWORK_TYPE_NONE, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.GENERATED))))
        assertEquals(JobInfo.NETWORK_TYPE_NONE, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.FOLDER, WallpaperSource.GENERATED))))
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.OPENVERSE, WallpaperSource.GENERATED), wifiOnly = true)))
        assertEquals(JobInfo.NETWORK_TYPE_ANY, WallpaperJob.networkType(config(sources = setOf(WallpaperSource.MET, WallpaperSource.FOLDER), wifiOnly = false)))
    }

    @Test fun jobServiceIsDeclaredWithBindJobServicePermission() {
        val service = app.packageManager.getServiceInfo(ComponentName(app, WallpaperJob::class.java), 0)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertFalse(service.exported)
        val built = Robolectric.buildService(WallpaperJob::class.java).create().get()
        assertTrue(built.onStopJob(null))
    }

    @Test @Config(application = SliverApp::class)
    fun stoppingTheServiceCancelsItsInFlightWallpaperWork() {
        val sliver = app as SliverApp
        val entered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val config = LauncherConfig(wallpaper = config())
        val deps = WallpaperDeps(
            transport = object : WallpaperTransport {
                override suspend fun api(url: String): WallpaperResponse<String> {
                    try {
                        entered.countDown()
                        awaitCancellation()
                    } finally {
                        cancelled.countDown()
                    }
                }
                override suspend fun image(url: String): WallpaperResponse<ByteArray> = error("no image expected")
            },
            clock = { 0L }, zone = ZoneOffset.UTC, connectivity = { WallpaperConnection.UNMETERED },
            screen = { WallpaperScreen(120, 240) }, setWallpaper = { _, _ -> error("must not apply") },
            folder = WallpaperFolder { emptyList() }, baseDir = File(temp.root, "service"),
            debounceMs = 0L, systemDark = { false },
        )
        sliver.wallpaperChanger = object : WallpaperChanger(app, deps, configSupplier = { config }) {
            // This test drives the service, not the process's background config collector.
            override fun onConfigChanged(config: LauncherConfig) = Unit
        }
        val service = Robolectric.buildService(WallpaperJob::class.java).create().get()
        val params = ReflectionHelpers.newInstance(JobParameters::class.java)
        ReflectionHelpers.setField(params, "jobId", WallpaperJob.JOB_ID)
        assertTrue(service.onStartJob(params))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertTrue(service.onStopJob(params))
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test fun transientScheduledFailureRequestsRetryButMissingFolderDoesNot() {
        fun run(config: LauncherConfig, expected: Boolean) {
            val deps = WallpaperDeps(
                transport = object : WallpaperTransport {
                    override suspend fun api(url: String): WallpaperResponse<String> = WallpaperResponse.Failure
                    override suspend fun image(url: String): WallpaperResponse<ByteArray> = error("no image expected")
                },
                clock = { 0L }, zone = ZoneOffset.UTC, connectivity = { WallpaperConnection.UNMETERED },
                screen = { WallpaperScreen(120, 240) }, setWallpaper = { _, _ -> error("must not apply") },
                folder = WallpaperFolder { emptyList() }, baseDir = temp.newFolder(),
                debounceMs = 0L, systemDark = { false },
            )
            val changer = WallpaperChanger(app, deps, configSupplier = { config })
            val result = CopyOnWriteArrayList<Boolean>()
            val done = CountDownLatch(1)
            changer.startScheduled(false) { result += it; done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(expected), result)
        }
        run(LauncherConfig(wallpaper = config()), expected = true)
        run(LauncherConfig(wallpaper = config(sources = setOf(WallpaperSource.FOLDER))), expected = false)
    }

    @Test fun blockedJobsDoNotBackOffAndTheNextPeriodAppliesPendingChange() {
        var now = 0L
        val apiCalls = CopyOnWriteArrayList<String>()
        val applied = CopyOnWriteArrayList<WallpaperTarget>()
        val current = LauncherConfig(wallpaper = config())
        val deps = WallpaperDeps(
            transport = object : WallpaperTransport {
                override suspend fun api(url: String): WallpaperResponse<String> {
                    apiCalls += url
                    return if (apiCalls.size == 1) WallpaperResponse.RateLimited(72_181_000)
                    else WallpaperResponse.Ok("""{"results":[{"id":"ok","url":"https://upload.wikimedia.org/ok.jpg"}]}""")
                }
                override suspend fun image(url: String): WallpaperResponse<ByteArray> {
                    val bitmap = Bitmap.createBitmap(1000, 1600, Bitmap.Config.ARGB_8888)
                    val out = ByteArrayOutputStream()
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                    bitmap.recycle()
                    return WallpaperResponse.Ok(out.toByteArray())
                }
            },
            clock = { now }, zone = ZoneOffset.UTC, connectivity = { WallpaperConnection.UNMETERED },
            screen = { WallpaperScreen(120, 240) }, setWallpaper = { _, target -> applied += target },
            folder = WallpaperFolder { emptyList() }, baseDir = temp.newFolder(),
            debounceMs = 0L, systemDark = { false },
        )
        val changer = WallpaperChanger(app, deps, configSupplier = { current })
        fun run(pendingOnly: Boolean) {
            val result = CopyOnWriteArrayList<Boolean>()
            val done = CountDownLatch(1)
            changer.startScheduled(pendingOnly) { result += it; done.countDown() }
            assertTrue(done.await(8, TimeUnit.SECONDS))
            assertEquals(listOf(false), result)
        }
        fun pending() = JSONObject(File(deps.baseDir, "state.json").readText()).getBoolean("pending")

        WallpaperJob.schedule(app, current.wallpaper)
        run(pendingOnly = false)
        assertEquals(WallpaperError.LIMIT_REACHED, changer.state.value.error)
        assertTrue(pending())
        assertNull(scheduler.getPendingJob(WallpaperJob.PENDING_ID))

        now += WallpaperJob.backoff
        run(pendingOnly = true)
        assertEquals(1, apiCalls.size)
        assertTrue(applied.isEmpty())
        assertTrue(scheduler.getPendingJob(WallpaperJob.JOB_ID)!!.isPeriodic)

        now = TimeUnit.DAYS.toMillis(1)
        run(pendingOnly = false)
        assertEquals(2, apiCalls.size)
        assertEquals(listOf(WallpaperTarget.HOME), applied)
        assertNull(changer.state.value.error)
        assertFalse(pending())
    }

    @Test fun packageVersionIs037() {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        assertEquals("0.3.7", info.versionName)
        assertEquals(13L, info.longVersionCode)
    }

    @Test fun scheduledRunChangesAtMostOncePerDayAndRespectsEnabled() {
        class FakeTransport : WallpaperTransport {
            override suspend fun api(url: String): WallpaperResponse<String> = error("no network in test")
            override suspend fun image(url: String): WallpaperResponse<ByteArray> = error("no network in test")
        }
        var clock = 20_000L * 86_400_000L
        val sets = CopyOnWriteArrayList<Pair<Bitmap, WallpaperTarget>>()
        val deps = WallpaperDeps(
            transport = FakeTransport(),
            clock = { clock },
            zone = ZoneOffset.UTC,
            connectivity = { WallpaperConnection.OFFLINE },
            screen = { WallpaperScreen(120, 240) },
            setWallpaper = { bitmap, target -> sets += bitmap to target },
            folder = WallpaperFolder { emptyList() },
            baseDir = File(temp.root, "wallpaper"),
            debounceMs = 0L,
            systemDark = { false },
        )
        val changer = WallpaperChanger(app, deps)
        val enabled = LauncherConfig(
            style = StyleSpec(),
            wallpaper = config(sources = setOf(WallpaperSource.GENERATED)),
        )
        changer.onConfigChanged(enabled)

        fun run() {
            val done = CountDownLatch(1)
            changer.runScheduled { done.countDown() }
            assertTrue(done.await(8, TimeUnit.SECONDS))
        }

        run()
        assertEquals(1, sets.size)
        run()
        assertEquals(1, sets.size)

        clock += 86_400_000L
        run()
        assertEquals(2, sets.size)

        val disabled = enabled.copy(wallpaper = enabled.wallpaper.copy(enabled = false))
        changer.onConfigChanged(disabled)
        clock += 86_400_000L
        run()
        assertEquals(2, sets.size)
    }

    @Test @Config(application = SliverApp::class)
    fun sliverAppNotifiesUpdaterAndIsolatesItsFailure() {
        val sliver = app as SliverApp
        val enabled = CountDownLatch(1)
        val updaterSeen = CountDownLatch(1)
        val afterFailure = CountDownLatch(1)
        sliver.wallpaperChanger = object : WallpaperChanger() {
            override fun onConfigChanged(config: LauncherConfig) {
                if (!config.folders) return
                if (config.notificationDots) afterFailure.countDown() else enabled.countDown()
            }
        }
        sliver.updater = object : Updater {
            override val state = MutableStateFlow(UpdateState())
            override fun check() = Unit
            override fun install() = Unit
            override fun canInstall(): Boolean = false
            override fun confirmationShown() = Unit
            override fun onConfigChanged(config: LauncherConfig) {
                if (config.folders) updaterSeen.countDown()
                throw IllegalStateException("updater failure")
            }
        }
        runBlocking { sliver.configStore.update { it.copy(folders = true) } }
        assertTrue(enabled.await(8, TimeUnit.SECONDS))
        assertTrue(updaterSeen.await(8, TimeUnit.SECONDS))
        runBlocking { sliver.configStore.update { it.copy(notificationDots = true) } }
        assertTrue(afterFailure.await(8, TimeUnit.SECONDS))
    }

    @Test @Config(application = SliverApp::class)
    fun sliverAppReschedulesWhenConfigLoadsAndChanges() {
        val sliver = app as SliverApp
        val scheduled = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val actual = sliver.wallpaperChanger
        sliver.wallpaperChanger = object : WallpaperChanger() {
            override fun onConfigChanged(config: LauncherConfig) {
                actual.onConfigChanged(config)
                if (config.wallpaper.enabled) scheduled.countDown()
                else if (scheduled.count == 0L) cancelled.countDown()
            }
        }
        runBlocking {
            sliver.configStore.update {
                it.copy(wallpaper = config(sources = setOf(WallpaperSource.FOLDER), enabled = true))
            }
        }
        assertTrue(scheduled.await(8, TimeUnit.SECONDS))
        val info = scheduler.getPendingJob(WallpaperJob.JOB_ID)
        assertNotNull(info)
        info!!
        assertEquals(JobInfo.NETWORK_TYPE_NONE, info.networkType)
        assertTrue(info.isPeriodic)

        runBlocking {
            sliver.configStore.update {
                it.copy(wallpaper = it.wallpaper.copy(enabled = false))
            }
        }
        assertTrue(cancelled.await(8, TimeUnit.SECONDS))
        assertNull(scheduler.getPendingJob(WallpaperJob.JOB_ID))
    }
}

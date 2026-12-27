package app.sliver.launcher.data

import android.app.Application
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.net.Network
import android.net.NetworkCapabilities
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.UpdateConfig
import app.sliver.core.config.UpdateMode
import app.sliver.launcher.system.AndroidUpdateInstaller
import app.sliver.launcher.system.UpdateInstallResult
import app.sliver.launcher.system.UpdateInstaller
import app.sliver.launcher.system.UpdateJob
import app.sliver.launcher.system.UpdatePackage
import app.sliver.launcher.system.UpdateSession
import app.sliver.launcher.system.UpdateSessionState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowSigningInfo
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class GitHubUpdaterTest {
    @get:Rule val temp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)!!
    private val apk get() = File(temp.root, "cached.apk")
    private val store get() = File(temp.root, "state.json")
    private val network get() = ReflectionHelpers.newInstance(Network::class.java)

    private val goodBytes = "fake apk contents".toByteArray()
    private val signer = Signature(byteArrayOf(1))
    private val installed = UpdatePackage("app.sliver.launcher", "1.0.0", 10, setOf(signer))
    private val newer = installed.copy(version = "1.0.1", code = 11)
    private var now = 100L

    private fun release(version: String = "1.0.1", size: Int = goodBytes.size): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(goodBytes).joinToString("") { "%02x".format(it) }
        val page = "https://github.com/dany547/sliver-launcher/releases"
        return """{"tag_name":"v$version","draft":false,"prerelease":false,"html_url":"$page/tag/v$version",
            "body":"Update notes","assets":[{"name":"sliver-$version.apk","size":$size,"digest":"sha256:$hash",
            "browser_download_url":"$page/download/v$version/sliver-$version.apk"}]}"""
    }

    private inner class Transport : UpdateTransport {
        var response: String? = release()
        var bytes = goodBytes
        var checks = 0
        var downloads = 0
        var networkUsed: Network? = null
        var onCheck: suspend () -> Unit = {}
        var onDownload: suspend () -> Unit = {}
        override suspend fun latest(): String? {
            checks++
            onCheck()
            return response
        }
        override suspend fun download(url: String, network: Network?, read: suspend (InputStream) -> Unit) {
            downloads++
            networkUsed = network
            onDownload()
            bytes.inputStream().use { read(it) }
        }
    }

    private inner class Installer : UpdateInstaller {
        var allowed = true
        var current = installed
        var candidate: UpdatePackage? = newer
        var opened = 0
        var commits = 0
        var abandoned = 0
        var recoveries = 0
        var recovering: UpdateSessionState? = null
        var automatic = false
        var staged = byteArrayOf()
        var beforeWrite: () -> Unit = {}
        override fun canInstall() = allowed
        override fun installed() = current
        override fun archive(file: File) = candidate
        override fun recoverSession(): UpdateSessionState? = recovering.also { recoveries++ }
        override fun abandon(id: Int) { abandoned++ }
        override fun open(size: Long, automatic: Boolean): UpdateSession {
            this.automatic = automatic
            val sessionId = ++opened
            assertEquals(goodBytes.size.toLong(), size)
            return object : UpdateSession {
                override val id = sessionId
                override suspend fun write(copy: suspend (OutputStream) -> Unit) {
                    beforeWrite()
                    val output = ByteArrayOutputStream()
                    copy(output)
                    staged = output.toByteArray()
                }
                override fun commit() { commits++ }
                override fun abandon() { abandoned++ }
                override fun close() = Unit
            }
        }
    }

    private inner class Fixture(parent: CoroutineScope) {
        val transport = Transport()
        val installer = Installer()
        val job = Job(parent.coroutineContext[Job])
        val updater = GitHubUpdater(app, transport, installer, { now }, CoroutineScope(parent.coroutineContext + job), store, apk)
        val state get() = updater.state.value
        fun mode(mode: UpdateMode) = updater.onConfigChanged(LauncherConfig(updates = UpdateConfig(mode)))
        suspend fun check() { updater.check(); drain() }
        suspend fun install() { updater.install(); drain() }
        suspend fun result(status: Int, id: Int = installer.opened, intent: Intent? = null) {
            updater.installResult(Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, id)
                .putExtra(PackageInstaller.EXTRA_STATUS, status).putExtra(Intent.EXTRA_INTENT, intent)).join()
        }
    }

    private fun test(block: suspend Fixture.() -> Unit) = runBlocking {
        val fixture = Fixture(this)
        try { withTimeout(5_000) { fixture.block() } } finally { fixture.job.cancelAndJoin() }
    }

    @Test fun offIsLocalManualChecksWorkAndRecentChecksPreventAnEnableCheck() = test {
        apk.writeBytes(goodBytes)
        mode(UpdateMode.OFF)
        drain()
        assertFalse(apk.exists())
        assertEquals(1, installer.recoveries)
        updater.runScheduled(false, null)
        assertEquals(0, transport.checks)
        assertTrue(scheduler.allPendingJobs.isEmpty())
        check()
        assertEquals(UpdateInfo("1.0.1", "Update notes", goodBytes.size.toLong(),
            "https://github.com/dany547/sliver-launcher/releases/tag/v1.0.1"), state.available)
        mode(UpdateMode.NOTIFY)
        drain()
        assertEquals(1, transport.checks)
        assertEquals(now, state.checkedAt)
        assertNotNull(scheduler.getPendingJob(UpdateJob.DAILY_ID))
        mode(UpdateMode.OFF)
        drain()
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }

    @Test fun enablesAnImmediateCheckAndAllowsPeriodicChecksAfterTwentyHours() = test {
        mode(UpdateMode.NOTIFY)
        drain()
        assertEquals(1, transport.checks)
        now += 20 * HOUR - 1
        updater.runScheduled(false, null)
        assertEquals(1, transport.checks)
        now += 3 * HOUR + 1
        updater.runScheduled(false, null)
        updater.runScheduled(false, null)
        assertEquals(2, transport.checks)
        assertEquals(0, transport.downloads)
    }

    @Test fun offlineStartupQueuesOneCheckThatRequiresNetworkAndWaitsAnHour() = test {
        transport.onCheck = { throw UpdateFailure(UpdateError.NO_NETWORK) }
        mode(UpdateMode.NOTIFY)
        drain()
        assertEquals(1, transport.checks)
        val retry = scheduler.getPendingJob(UpdateJob.RETRY_ID)!!
        assertFalse(retry.isPeriodic)
        assertFalse(retry.isPersisted)
        assertEquals(JobInfo.NETWORK_TYPE_ANY, retry.networkType)
        assertEquals(HOUR, retry.minLatencyMillis)
        mode(UpdateMode.NOTIFY)
        drain()
        assertSame(retry, scheduler.getPendingJob(retry.id))
        now += HOUR - 1
        updater.runScheduled(false, null, retry = true)
        assertEquals(1, transport.checks)
        now++
        transport.onCheck = {}
        updater.runScheduled(false, network, retry = true)
        drain()
        assertEquals(2, transport.checks)
        assertNotNull(state.available)
        assertNull(scheduler.getPendingJob(retry.id))
    }

    @Test fun unsuccessfulNetworkRetryDoesNotQueueAnotherOneShot() = test {
        transport.onCheck = { throw UpdateFailure(UpdateError.NO_NETWORK) }
        mode(UpdateMode.NOTIFY)
        drain()
        now += HOUR
        updater.runScheduled(false, network, retry = true)
        drain()
        assertEquals(2, transport.checks)
        assertNull(scheduler.getPendingJob(UpdateJob.RETRY_ID))
        now += HOUR
        updater.runScheduled(false, network, retry = true)
        assertEquals(2, transport.checks)
    }

    @Test fun retryDoesNotRescheduleInALoopWhileManualCheckIsBusy() = test {
        transport.onCheck = { throw UpdateFailure(UpdateError.NO_NETWORK) }
        mode(UpdateMode.NOTIFY)
        drain()
        now += HOUR
        val releaseCheck = CompletableDeferred<Unit>()
        transport.onCheck = { releaseCheck.await() }
        updater.check()
        drain()
        assertEquals(UpdatePhase.CHECKING, state.phase)
        updater.runScheduled(false, network, retry = true)
        scheduler.cancel(UpdateJob.RETRY_ID)
        updater.refreshJobs()
        drain()
        assertNull(scheduler.getPendingJob(UpdateJob.RETRY_ID))
        assertEquals(2, transport.checks)
        releaseCheck.complete(Unit)
        drain()
        assertNotNull(state.available)
        assertNull(scheduler.getPendingJob(UpdateJob.RETRY_ID))
    }

    @Test fun nonNetworkFailureDoesNotQueueARetryOrCheckAgainAfterAnHour() = test {
        transport.onCheck = { throw UpdateFailure(UpdateError.LIMIT_REACHED) }
        mode(UpdateMode.NOTIFY)
        drain()
        assertEquals(UpdateError.LIMIT_REACHED, state.error)
        assertTrue(scheduler.allPendingJobs.all { it.isPeriodic })
        now += HOUR
        updater.runScheduled(false, null)
        assertEquals(1, transport.checks)
        now += 19 * HOUR
        updater.runScheduled(false, null)
        assertEquals(2, transport.checks)
    }

    @Test fun switchingOffCancelsAutomaticWorkButManualStillWorks() = test {
        val entered = CompletableDeferred<Unit>()
        transport.onCheck = { entered.complete(Unit); awaitCancellation() }
        mode(UpdateMode.NOTIFY)
        entered.await()
        mode(UpdateMode.OFF)
        drain()
        assertEquals(UpdatePhase.IDLE, state.phase)
        assertNull(state.checkedAt)
        transport.onCheck = {}
        check()
        assertEquals(2, transport.checks)
        assertNotNull(state.available)
    }

    @Test fun successfulChecksPersistAndAStoredReleaseEqualToInstalledIsDropped() = runBlocking {
        val initial = Fixture(this)
        initial.check()
        initial.job.cancelAndJoin()
        val restart = Fixture(this)
        drain()
        assertEquals(initial.state, restart.state)
        assertEquals(0, restart.transport.checks)
        restart.job.cancelAndJoin()
        val updated = Fixture(this)
        updated.installer.current = newer
        drain()
        assertNull(updated.state.available)
        assertEquals(now, updated.state.checkedAt)
        assertFalse(store.readText().contains("sliver-1.0.1.apk"))
        updated.job.cancelAndJoin()
    }

    @Test fun checksDistinguishLimitBadReleaseNetworkAndNoRelease() = test {
        check()
        for (error in listOf(UpdateError.LIMIT_REACHED, UpdateError.NO_NETWORK)) {
            transport.onCheck = { throw UpdateFailure(error) }
            now++
            check()
            assertEquals(error, state.error)
            assertEquals(100L, state.checkedAt)
            assertNotNull(state.available)
        }
        transport.onCheck = {}
        transport.response = "{}"
        check()
        assertEquals(UpdateError.BAD_RELEASE, state.error)
        transport.response = null
        check()
        assertNull(state.error)
        assertNull(state.available)
        assertEquals(now, state.checkedAt)
        transport.response = release(version = "0.9.9")
        check()
        assertNull(state.available)
    }

    @Test fun rejectsBadHashAndBothShortAndOversizedApks() = test {
        check()
        for (bytes in listOf(ByteArray(goodBytes.size), goodBytes.dropLast(1).toByteArray(), goodBytes + 0.toByte())) {
            transport.bytes = bytes
            install()
            assertEquals(UpdateError.VERIFY_FAILED, state.error)
            assertFalse(apk.exists())
            assertNull(state.progress)
        }
        assertEquals(0, installer.opened)
    }

    @Test fun rejectsWrongPackageVersionCodeVersionNameAndSigner() = test {
        check()
        val badPackages = listOf(null, newer.copy(name = "other.app"), newer.copy(version = "1.1.0"),
            newer.copy(code = installed.code), newer.copy(code = installed.code - 1),
            newer.copy(signers = setOf(Signature(byteArrayOf(2)))))
        for (candidate in badPackages) {
            installer.candidate = candidate
            install()
            assertEquals(UpdateError.VERIFY_FAILED, state.error)
            assertFalse(apk.exists())
        }
        assertEquals(0, installer.opened)
    }

    @Test fun checksAgainWhileStagingAndAbandonsOnTampering() = test {
        check()
        installer.beforeWrite = { apk.writeBytes(ByteArray(goodBytes.size)) }
        install()
        assertEquals(1, installer.abandoned)
        assertEquals(0, installer.commits)
        assertEquals(UpdateError.VERIFY_FAILED, state.error)
        assertFalse(apk.exists())
    }

    @Test fun confirmationIsSessionScopedAbortKeepsAvailabilityAndRetryReusesVerifiedBytes() = test {
        check()
        install()
        assertEquals(UpdatePhase.INSTALLING, state.phase)
        assertEquals(1, installer.commits)
        assertArrayEquals(goodBytes, installer.staged)
        val confirmation = Intent("confirm")
        result(PackageInstaller.STATUS_PENDING_USER_ACTION, id = 999, intent = confirmation)
        assertNull(state.confirmation)
        result(PackageInstaller.STATUS_PENDING_USER_ACTION, intent = confirmation)
        assertEquals(UpdatePhase.IDLE, state.phase)
        assertSame(confirmation, state.confirmation)
        assertNotNull(state.available)
        assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
        updater.confirmationShown()
        assertNull(state.confirmation)
        check()
        assertEquals(2, transport.checks)
        val abandoned = installer.opened
        install()
        assertEquals(1, installer.abandoned)
        assertEquals(1, transport.downloads)
        assertEquals(2, installer.commits)
        result(PackageInstaller.STATUS_SUCCESS, id = abandoned)
        assertEquals(UpdatePhase.INSTALLING, state.phase)
        assertNotNull(state.available)
        result(PackageInstaller.STATUS_PENDING_USER_ACTION, intent = confirmation)
        result(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals(UpdatePhase.IDLE, state.phase)
        assertNull(state.error)
        assertNull(state.confirmation)
        assertNotNull(state.available)
        install()
        result(PackageInstaller.STATUS_FAILURE_INVALID)
        assertEquals(UpdateError.INSTALL_FAILED, state.error)
        install()
        result(PackageInstaller.STATUS_SUCCESS)
        assertNull(state.error)
        assertNull(state.available)
    }

    @Test fun blocksInstallWithoutPermissionBeforeAnyDownload() = test {
        check()
        installer.allowed = false
        install()
        assertFalse(updater.canInstall())
        assertEquals(UpdateError.NOT_ALLOWED, state.error)
        assertEquals(0, transport.downloads)
        assertEquals(0, installer.opened)
    }

    @Test fun repeatedTapsDoNotStartExtraOperationsAndJobCancellationReleasesTheSlot() = test {
        val started = CompletableDeferred<Unit>()
        transport.onCheck = { started.complete(Unit); awaitCancellation() }
        val request = job.children.toList()
        updater.check()
        started.await()
        updater.check()
        updater.install()
        assertEquals(1, transport.checks)
        assertEquals(UpdatePhase.CHECKING, state.phase)
        job.children.filterNot { it in request }.single().cancelAndJoin()
        assertEquals(UpdatePhase.IDLE, state.phase)
        transport.onCheck = {}
        check()
        assertEquals(2, transport.checks)
    }

    @Test fun automaticConfirmationIsAbandonedWithoutPublishingOrRetryingThatDay() = test {
        mode(UpdateMode.AUTO)
        drain()
        updater.runScheduled(true, network)
        val abandoned = installer.opened
        result(PackageInstaller.STATUS_PENDING_USER_ACTION, intent = Intent("must not show"))
        assertEquals(1, installer.abandoned)
        assertEquals(UpdatePhase.IDLE, state.phase)
        assertNull(state.confirmation)
        assertNull(state.error)
        assertNotNull(state.available)
        result(PackageInstaller.STATUS_FAILURE_INVALID, id = abandoned)
        assertNull(state.error)
        updater.runScheduled(true, network)
        assertEquals(1, installer.commits)
        now += UpdateJob.DAY
        updater.runScheduled(true, network)
        assertEquals(2, installer.commits)
    }

    @Test fun autoRequiresPermissionAndAnIdleUnmeteredJobThatAllowsVpn() = test {
        installer.allowed = false
        mode(UpdateMode.AUTO)
        drain()
        assertNotNull(state.available)
        assertNull(scheduler.getPendingJob(UpdateJob.INSTALL_ID))
        updater.runScheduled(true, network)
        assertEquals(0, transport.downloads)
        installer.allowed = true
        mode(UpdateMode.AUTO)
        drain()
        val daily = scheduler.getPendingJob(UpdateJob.DAILY_ID)!!
        assertTrue(daily.isPeriodic)
        assertEquals(UpdateJob.DAY, daily.intervalMillis)
        assertEquals(JobInfo.NETWORK_TYPE_ANY, daily.networkType)
        val pending = scheduler.getPendingJob(UpdateJob.INSTALL_ID)!!
        assertTrue(pending.isRequireDeviceIdle)
        assertFalse(pending.isPeriodic)
        assertFalse(daily.isPersisted)
        assertFalse(pending.isPersisted)
        assertFalse(pending.requiredNetwork!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        assertFalse(pending.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        assertTrue(pending.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        mode(UpdateMode.AUTO)
        drain()
        assertSame(daily, scheduler.getPendingJob(UpdateJob.DAILY_ID))
        assertSame(pending, scheduler.getPendingJob(UpdateJob.INSTALL_ID))
        updater.runScheduled(true, null)
        assertEquals(0, transport.downloads)
        val assigned = network
        updater.runScheduled(true, assigned)
        assertTrue(installer.automatic)
        assertSame(assigned, transport.networkUsed)
        result(PackageInstaller.STATUS_FAILURE)
        updater.runScheduled(true, network)
        assertEquals(1, transport.downloads)
        assertEquals(1, installer.commits)
        now += UpdateJob.DAY
        updater.runScheduled(true, network)
        assertEquals(2, installer.commits)
        mode(UpdateMode.OFF)
        drain()
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }

    @Test @Config(sdk = [30]) fun autoBelowApi31OnlyNotifies() = test {
        mode(UpdateMode.AUTO)
        drain()
        updater.runScheduled(true, network)
        assertNotNull(state.available)
        assertNull(scheduler.getPendingJob(UpdateJob.INSTALL_ID))
        assertEquals(0, transport.downloads)
        install()
        assertEquals(1, installer.commits)
        assertFalse(installer.automatic)
    }

    @Test fun jobStopCancelsAutomaticDownloadAndCooldownSurvivesProcessRestart() = runBlocking {
        val initial = Fixture(this)
        initial.mode(UpdateMode.AUTO)
        val downloading = CompletableDeferred<Unit>()
        initial.transport.onDownload = { downloading.complete(Unit); awaitCancellation() }
        drain()
        val run = launch { initial.updater.runScheduled(true, network) }
        withTimeout(5_000) { downloading.await() }
        assertEquals(0f, initial.state.progress)
        run.cancelAndJoin()
        drain()
        assertEquals(UpdatePhase.IDLE, initial.state.phase)
        assertFalse(apk.exists())
        initial.job.cancelAndJoin()
        val restart = Fixture(this)
        restart.mode(UpdateMode.AUTO)
        drain()
        assertNotNull(restart.state.available)
        assertNull(scheduler.getPendingJob(UpdateJob.INSTALL_ID))
        restart.updater.runScheduled(true, network)
        assertEquals(0, restart.transport.downloads)
        restart.job.cancelAndJoin()
    }

    @Test fun keepsTheApkAndHandlesResultsForRecoveredActiveSession() = test {
        installer.recovering = UpdateSessionState(42, automatic = false)
        apk.writeBytes(goodBytes)
        drain()
        assertTrue(apk.exists())
        assertEquals(UpdatePhase.INSTALLING, state.phase)
        check()
        assertEquals(0, transport.checks)
        result(PackageInstaller.STATUS_FAILURE_ABORTED, id = 42)
        assertEquals(UpdatePhase.IDLE, state.phase)
    }

    @Test fun platformInstallerCleansOnlySelfUpdateSessionsAndUsesAnExplicitMutableResult() = runBlocking {
        val platform = app.packageManager.packageInstaller
        val installer = AndroidUpdateInstaller(app)
        val stray = installer.open(goodBytes.size.toLong(), false).use { it.id }
        val other = platform.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName("other.app") })
        assertNull(installer.recoverSession())
        assertNull(platform.getSessionInfo(stray))
        assertNotNull(platform.getSessionInfo(other))

        val id = installer.open(goodBytes.size.toLong(), true).use { session ->
            session.write { it.write(goodBytes) }
            session.commit()
            session.id
        }
        val intent = Intent(app, UpdateInstallResult::class.java).setAction(UpdateInstallResult.ACTION)
        val pending = PendingIntent.getBroadcast(app, id, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_MUTABLE)
        assertNotNull(pending)
        assertFalse(pending!!.isImmutable)
        val saved = org.robolectric.Shadows.shadowOf(pending).savedIntent
        assertEquals(intent.component, saved.component)
        assertEquals(intent.action, saved.action)
    }

    @Test @Config(sdk = [28], shadows = [Api28ArchiveManager::class])
    fun archiveRequestsBothSigningFlagsOnApi28() {
        val archive = AndroidUpdateInstaller(app).archive(apk)
        assertEquals(setOf(signer), archive?.signers)
    }

    @Implements(className = "android.app.ApplicationPackageManager", minSdk = 28, maxSdk = 28)
    class Api28ArchiveManager : ShadowApplicationPackageManager() {
        @Implementation
        @Suppress("DEPRECATION")
        override fun getPackageArchiveInfo(archiveFilePath: String, flags: Int): PackageInfo = PackageInfo().apply {
            packageName = "app.sliver.launcher"
            versionName = "1.0.1"
            if (flags and PackageManager.GET_SIGNATURES != 0 && flags and PackageManager.GET_SIGNING_CERTIFICATES != 0) {
                signingInfo = SigningInfo().also {
                    Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature(byteArrayOf(1))))
                }
            }
        }
    }

    @Test fun jobAndResultReceiverAreNotExported() {
        val service = app.packageManager.getServiceInfo(ComponentName(app, UpdateJob::class.java), 0)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertFalse(service.exported)
        assertFalse(app.packageManager.getReceiverInfo(ComponentName(app, UpdateInstallResult::class.java), 0).exported)
    }

    private suspend fun drain() { repeat(12) { yield() } }

    private companion object {
        const val HOUR = 3_600_000L
    }
}

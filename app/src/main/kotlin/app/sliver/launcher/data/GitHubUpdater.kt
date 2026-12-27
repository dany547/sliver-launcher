package app.sliver.launcher.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Network
import android.os.Build
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.UpdateMode
import app.sliver.core.update.Release
import app.sliver.core.update.compareVersions
import app.sliver.core.update.parseRelease
import app.sliver.launcher.system.AndroidUpdateInstaller
import app.sliver.launcher.system.UpdateInstaller
import app.sliver.launcher.system.UpdateJob
import app.sliver.launcher.system.UpdateSessionState
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

internal class GitHubUpdater(
    private val context: Context,
    private val transport: UpdateTransport = UpdateHttp(),
    private val installer: UpdateInstaller = AndroidUpdateInstaller(context),
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val store: File? = null,
    private val cache: File? = null,
) : Updater {
    private enum class Work(val scheduled: Boolean, val install: Boolean) {
        CHECK(false, false), INSTALL(false, true), DAILY(true, false), RETRY(true, false), AUTO(true, true),
    }

    private data class CheckFailure(val at: Long, val offline: Boolean, val retry: Boolean)

    private val snapshot = MutableStateFlow(UpdateState())
    override val state = snapshot.asStateFlow()
    private val lock = Any()
    private var running: Pair<Work, Job>? = null
    private var activeSession: UpdateSessionState? = null
    @Volatile private var mode = UpdateMode.OFF
    private var checkSoon = false
    private val configured = CompletableDeferred<Unit>()
    private val schedule = Channel<Unit>(Channel.CONFLATED)

    private val stateFile by lazy { store ?: File(context.noBackupFilesDir, "updates.json") }
    private val apk by lazy { cache ?: File(context.cacheDir, "sliver-update.apk") }
    @Volatile private var release: Release? = null
    private var releaseJson: String? = null
    @Volatile private var autoCheck: CheckFailure? = null
    @Volatile private var autoInstallAt: Long? = null

    private val initialized = scope.async { restore() }

    init {
        scope.launch {
            initialized.await()
            configured.await()
            for (ignored in schedule) {
                try {
                    reconcileJobs()
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun canInstall(): Boolean = runCatching { installer.canInstall() }.getOrDefault(false)
    override fun check() { start(Work.CHECK) }
    override fun install() { start(Work.INSTALL) }
    override fun confirmationShown() { snapshot.update { it.copy(confirmation = null) } }

    override fun onConfigChanged(config: LauncherConfig) {
        val next = config.updates.mode
        synchronized(lock) {
            if (mode == UpdateMode.OFF && next != UpdateMode.OFF) checkSoon = true
            if (next == UpdateMode.OFF) checkSoon = false
            mode = next
            running?.let { (work, job) -> if (!allowed(work)) job.cancel() }
        }
        configured.complete(Unit)
        schedule.trySend(Unit)
    }

    fun refreshJobs() { schedule.trySend(Unit) }

    suspend fun runScheduled(install: Boolean, network: Network?, retry: Boolean = false) {
        configured.await()
        if (install && network == null) return
        val work = if (install) Work.AUTO else if (retry) Work.RETRY else Work.DAILY
        val job = start(work, network) ?: return
        try {
            job.join()
        } finally {
            job.cancel()
        }
    }

    private fun allowed(work: Work) = when (work) {
        Work.DAILY, Work.RETRY -> mode != UpdateMode.OFF
        Work.AUTO -> mode == UpdateMode.AUTO
        else -> true
    }

    private fun start(work: Work, network: Network? = null): Job? {
        val job = synchronized(lock) {
            if (running != null || !sessionAllows(work) || !allowed(work)) return null
            scope.launch(start = CoroutineStart.LAZY) { execute(work, network) }.also {
                running = work to it
                if (work == Work.DAILY) checkSoon = false
                it.invokeOnCompletion { _ ->
                    synchronized(lock) { running = null }
                    schedule.trySend(Unit)
                }
            }
        }
        job.start()
        return job
    }

    private fun sessionAllows(work: Work) = activeSession?.let { it.waiting && work != Work.AUTO } ?: true

    private suspend fun execute(work: Work, network: Network?) {
        try {
            initialized.await()
            if (!allowed(work) || synchronized(lock) { !sessionAllows(work) }) return
            if (!work.install && work.scheduled && (!checkDue() || work == Work.RETRY && autoCheck?.retry != true)) return
            if (work == Work.INSTALL) abandonWaitingSession()
            val candidate = release
            if (work.install && (candidate == null || work == Work.AUTO && !autoDue())) return
            snapshot.update {
                it.copy(phase = if (work.install) UpdatePhase.DOWNLOADING else UpdatePhase.CHECKING, error = null)
            }
            if (work.install) installRelease(checkNotNull(candidate), work.scheduled, network)
            else checkRelease()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateFailure) {
            recordFailure(work, e.error)
        } catch (_: Exception) {
            val error = if (snapshot.value.phase == UpdatePhase.INSTALLING) UpdateError.INSTALL_FAILED else UpdateError.FAILED
            recordFailure(work, error)
        } finally {
            synchronized(lock) {
                if (activeSession?.waiting != false) snapshot.update { it.copy(phase = UpdatePhase.IDLE, progress = null) }
            }
        }
    }

    private fun abandonWaitingSession() {
        val old = synchronized(lock) {
            val session = activeSession?.takeIf { it.waiting } ?: return
            activeSession = null
            snapshot.update { it.copy(confirmation = null) }
            session
        }
        installer.abandon(old.id)
    }

    private fun recordFailure(work: Work, error: UpdateError) {
        if (work.scheduled && !work.install) {
            val offline = error == UpdateError.NO_NETWORK
            // A failed one-shot consumes its retry; the next periodic check can arm a new one.
            autoCheck = CheckFailure(clock(), offline, offline && work == Work.DAILY && autoCheck?.retry != true)
            persist()
        }
        snapshot.update { it.copy(error = error) }
    }

    private suspend fun checkRelease() {
        val installed = installer.installed() ?: throw UpdateFailure(UpdateError.FAILED)
        currentCoroutineContext().ensureActive()
        val json = transport.latest()
        currentCoroutineContext().ensureActive()
        val latest = json?.let { parseRelease(it) ?: throw UpdateFailure(UpdateError.BAD_RELEASE) }
        release = latest?.takeIf {
            (compareVersions(it.versionName, installed.version) ?: throw UpdateFailure(UpdateError.BAD_RELEASE)) > 0
        }
        releaseJson = json.takeIf { release != null }
        autoCheck = null
        val checked = clock()
        persist(checked)
        snapshot.update { it.copy(checkedAt = checked, available = release?.info()) }
    }

    private suspend fun installRelease(candidate: Release, automatic: Boolean, network: Network?) {
        if (!canInstall()) {
            if (automatic) return
            throw UpdateFailure(UpdateError.NOT_ALLOWED)
        }
        if (automatic) {
            autoInstallAt = clock()
            persist()
        }
        currentCoroutineContext().ensureActive()
        var verified = false
        try {
            val cached = apk.isFile && runCatching {
                apk.inputStream().use { transfer(candidate, it) }
            }.onFailure { if (it is CancellationException) throw it }.isSuccess
            if (!cached) {
                snapshot.update { it.copy(progress = 0f) }
                transport.download(candidate.apkUrl, network) { input ->
                    apk.outputStream().use { output ->
                        transfer(candidate, input, output) { progress -> snapshot.update { it.copy(progress = progress) } }
                    }
                }
            }
            val installed = runCatching { installer.installed() }.getOrNull()
            val archive = runCatching { installer.archive(apk) }.getOrNull()
            if (installed == null || archive == null || archive.name != installed.name ||
                archive.version != candidate.versionName || archive.code <= installed.code ||
                installed.signers.isEmpty() || archive.signers != installed.signers
            ) throw UpdateFailure(UpdateError.VERIFY_FAILED)
            verified = true
            if (!canInstall()) throw UpdateFailure(UpdateError.NOT_ALLOWED)
            currentCoroutineContext().ensureActive()
            snapshot.update { it.copy(phase = UpdatePhase.INSTALLING, progress = null) }
            installer.open(candidate.sizeBytes, automatic).use { session ->
                var committed = false
                try {
                    session.write { output -> apk.inputStream().use { transfer(candidate, it, output) } }
                    currentCoroutineContext().ensureActive()
                    synchronized(lock) {
                        if (automatic && mode != UpdateMode.AUTO) throw CancellationException()
                        activeSession = UpdateSessionState(session.id, automatic)
                    }
                    session.commit()
                    committed = true
                } catch (e: UpdateFailure) {
                    if (e.error == UpdateError.VERIFY_FAILED) verified = false
                    throw e
                } finally {
                    if (!committed) {
                        synchronized(lock) { if (activeSession?.id == session.id) activeSession = null }
                        try {
                            session.abandon()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } finally {
            if (!verified) deleteApk()
        }
    }

    internal fun installResult(intent: Intent): Job = scope.launch {
        initialized.await()
        val id = runCatching { intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) }.getOrNull()
            ?: return@launch
        val status = runCatching { intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) }
            .getOrDefault(PackageInstaller.STATUS_FAILURE)
        val abandon = synchronized(lock) {
            val session = activeSession?.takeIf { it.id == id } ?: return@launch
            val pending = status == PackageInstaller.STATUS_PENDING_USER_ACTION
            val abandon = pending && session.automatic
            if (pending && !abandon) {
                if (session.waiting) return@launch
                val confirmation = runCatching { intent.confirmation() }.getOrNull()
                if (confirmation != null) {
                    activeSession = session.copy(waiting = true)
                    snapshot.update { it.copy(phase = UpdatePhase.IDLE, confirmation = confirmation) }
                    schedule.trySend(Unit)
                    return@launch
                }
            }
            activeSession = null
            if (status == PackageInstaller.STATUS_SUCCESS) release = null
            snapshot.update {
                it.copy(phase = if (it.phase == UpdatePhase.CHECKING) it.phase else UpdatePhase.IDLE,
                    progress = null, confirmation = null,
                    available = if (status == PackageInstaller.STATUS_SUCCESS) null else it.available,
                    error = if (abandon || status == PackageInstaller.STATUS_SUCCESS ||
                        status == PackageInstaller.STATUS_FAILURE_ABORTED) null else UpdateError.INSTALL_FAILED)
            }
            abandon
        }
        if (abandon) installer.abandon(id)
        schedule.trySend(Unit)
    }

    @Suppress("DEPRECATION")
    private fun Intent.confirmation(): Intent? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    } else getParcelableExtra(Intent.EXTRA_INTENT)

    private fun restore() {
        val active = runCatching { installer.recoverSession() }.getOrNull()
        if (active == null) deleteApk()
        val saved = runCatching { JSONObject(stateFile.readText()) }.getOrNull()
        val checked = saved?.time("checkedAt")
        autoCheck = saved?.time("autoCheckAt")?.let {
            CheckFailure(it, saved.optBoolean("checkOffline"), saved.optBoolean("checkRetry"))
        }
        autoInstallAt = saved?.time("autoInstallAt")
        val raw = saved?.optString("release").orEmpty().takeIf { it.isNotEmpty() }
        release = raw?.let(::parseRelease)?.takeIf { candidate ->
            val installed = runCatching { installer.installed() }.getOrNull()
            installed != null && (compareVersions(candidate.versionName, installed.version) ?: 0) > 0
        }
        releaseJson = raw.takeIf { release != null }
        if (raw != null && release == null) persist(checked)
        synchronized(lock) {
            activeSession = active
            snapshot.value = UpdateState(phase = if (active == null) UpdatePhase.IDLE else UpdatePhase.INSTALLING,
                available = release?.info(), checkedAt = checked)
        }
    }

    private fun deleteApk() {
        try {
            apk.delete()
        } catch (_: Exception) {
        }
    }

    private fun JSONObject.time(key: String) = optLong(key, -1).takeIf { it >= 0 }

    private fun persist(checked: Long? = snapshot.value.checkedAt) {
        val attempt = autoCheck
        val json = JSONObject().put("checkedAt", checked).put("release", releaseJson)
            .put("autoCheckAt", attempt?.at).put("checkOffline", attempt?.offline).put("checkRetry", attempt?.retry)
            .put("autoInstallAt", autoInstallAt)
        writeFileAtomically(stateFile, json.toString().toByteArray())
    }

    private fun recent(time: Long?, window: Long) = time != null && clock() - time in 0 until window
    private fun checkDue(): Boolean {
        val attempt = autoCheck
        return !recent(snapshot.value.checkedAt, CHECK_WINDOW) &&
            !recent(attempt?.at, if (attempt?.offline == true) RETRY_DELAY else CHECK_WINDOW)
    }
    private fun autoDue() = Build.VERSION.SDK_INT >= 31 && !recent(autoInstallAt, UpdateJob.DAY) && canInstall()

    private fun reconcileJobs() {
        val current = mode
        UpdateJob.setDaily(context, current != UpdateMode.OFF)
        val retryAt = autoCheck?.takeIf { it.retry && current != UpdateMode.OFF }?.let { it.at + RETRY_DELAY }
        if (retryAt == null || synchronized(lock) { running == null && sessionAllows(Work.RETRY) }) {
            UpdateJob.setRetry(context, retryAt, clock())
        }
        val wantCheck = synchronized(lock) {
            if (retryAt != null || !checkDue()) checkSoon = false
            checkSoon
        }
        if (wantCheck) start(Work.DAILY)
        val candidate = snapshot.value.available
        if (current == UpdateMode.AUTO && candidate != null && autoDue()) {
            if (synchronized(lock) { activeSession == null && running == null }) {
                UpdateJob.scheduleInstall(context, candidate.versionName)
            }
        } else if (current != UpdateMode.AUTO || synchronized(lock) { running?.first != Work.AUTO }) {
            UpdateJob.cancelInstall(context)
        }
    }

    private fun Release.info() = UpdateInfo(versionName, notes, sizeBytes, pageUrl)

    private companion object {
        const val RETRY_DELAY = 3_600_000L
        const val CHECK_WINDOW = 20 * RETRY_DELAY
    }
}

private suspend fun transfer(
    release: Release,
    input: InputStream,
    output: OutputStream? = null,
    progress: (Float) -> Unit = {},
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32 * 1024)
    var size = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        if (size > release.sizeBytes) throw UpdateFailure(UpdateError.VERIFY_FAILED)
        output?.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        progress(size.toFloat() / release.sizeBytes)
    }
    if (size != release.sizeBytes || digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
        throw UpdateFailure(UpdateError.VERIFY_FAILED)
    }
}

package app.sliver.launcher.system

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.GitHubUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class UpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val updater = (application as? SliverApp)?.updater as? GitHubUpdater ?: return false
        val id = params.jobId
        if (id != DAILY_ID && id != INSTALL_ID && id != RETRY_ID) return false
        running.remove(id)?.cancel()
        running[id] = scope.launch {
            val network = params.network
            updater.runScheduled(id == INSTALL_ID, network, retry = id == RETRY_ID)
            running.remove(id)
            jobFinished(params, false)
            if (id == RETRY_ID || id == INSTALL_ID && network != null) updater.refreshJobs()
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    internal companion object {
        const val DAILY_ID = 7320
        const val INSTALL_ID = 7321
        const val RETRY_ID = 7322
        const val DAY = 86_400_000L
        private const val VERSION = "version"
        private const val RETRY_AT = "retryAt"

        fun setDaily(context: Context, enabled: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val existing = scheduler.getPendingJob(DAILY_ID)
            if (enabled && existing == null) {
                scheduler.schedule(builder(context, DAILY_ID)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(DAY).build())
            } else if (!enabled && existing != null) scheduler.cancel(DAILY_ID)
        }

        fun scheduleInstall(context: Context, version: String) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(INSTALL_ID)?.extras?.getString(VERSION) == version) return
            scheduler.schedule(builder(context, INSTALL_ID).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresDeviceIdle(true).setExtras(PersistableBundle().apply { putString(VERSION, version) }).build())
        }

        fun setRetry(context: Context, dueAt: Long?, now: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val existing = scheduler.getPendingJob(RETRY_ID)
            if (dueAt == null) {
                if (existing != null) scheduler.cancel(RETRY_ID)
            } else if (existing?.extras?.getLong(RETRY_AT) != dueAt) {
                scheduler.schedule(builder(context, RETRY_ID).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency((dueAt - now).coerceAtLeast(0L))
                    .setExtras(PersistableBundle().apply { putLong(RETRY_AT, dueAt) }).build())
            }
        }

        fun cancelInstall(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(INSTALL_ID) != null) scheduler.cancel(INSTALL_ID)
        }

        private fun builder(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, UpdateJob::class.java))
    }
}

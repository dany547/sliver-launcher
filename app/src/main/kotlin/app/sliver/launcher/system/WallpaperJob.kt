package app.sliver.launcher.system

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.wallpaper.WallpaperRotation
import app.sliver.launcher.SliverApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job

/** Daily refresh plus a one-shot for a settings change waiting on network or retry. */
class WallpaperJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private class Run(val params: JobParameters, val work: Job)
    private val running = mutableMapOf<Int, Run>()

    override fun onStartJob(params: JobParameters?): Boolean {
        params ?: return false
        val app = application as? SliverApp ?: return false
        val id = params.jobId
        running.remove(id)?.work?.cancel()
        val work = app.wallpaperChanger.startScheduled(id == PENDING_ID) { retry ->
            // Android dispatches start/stop on main. Post even synchronous completions after start.
            main.post {
                if (running[id]?.params === params) {
                    running.remove(id)
                    jobFinished(params, retry)
                }
            }
        } ?: return false
        running[id] = Run(params, work)
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        params?.let { running.remove(it.jobId)?.work?.cancel() }
        return true
    }

    override fun onDestroy() {
        running.values.forEach { it.work.cancel() }
        running.clear()
        super.onDestroy()
    }

    companion object {
        const val JOB_ID = 7310
        internal const val PENDING_ID = 7311
        private const val REQUEST_KEY = "request"
        private val interval = TimeUnit.DAYS.toMillis(1)
        internal val backoff = TimeUnit.MINUTES.toMillis(5)

        fun networkType(config: WallpaperConfig): Int = when {
            !WallpaperRotation.requiresNetwork(config) -> JobInfo.NETWORK_TYPE_NONE
            config.wifiOnly -> JobInfo.NETWORK_TYPE_UNMETERED
            else -> JobInfo.NETWORK_TYPE_ANY
        }

        fun schedule(context: Context, config: WallpaperConfig) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!config.enabled) {
                if (scheduler.getPendingJob(JOB_ID) != null) scheduler.cancel(JOB_ID)
                cancelPending(context)
                return
            }
            val network = networkType(config)
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null && existing.isPeriodic && existing.intervalMillis == interval &&
                existing.networkType == network && existing.initialBackoffMillis == backoff
            ) return
            scheduler.schedule(builder(context, JOB_ID, network).setPeriodic(interval).build())
        }

        internal fun schedulePending(context: Context, config: WallpaperConfig, key: String) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val network = networkType(config)
            val existing = scheduler.getPendingJob(PENDING_ID)
            if (existing != null && existing.networkType == network && existing.extras.getString(REQUEST_KEY) == key) return
            val extras = PersistableBundle().apply { putString(REQUEST_KEY, key) }
            val job = builder(context, PENDING_ID, network).setExtras(extras)
            // API 28 requires a constraint; zero latency keeps local work eligible immediately.
            if (network == JobInfo.NETWORK_TYPE_NONE) job.setMinimumLatency(0)
            scheduler.schedule(job.build())
        }

        private fun builder(context: Context, id: Int, network: Int) =
            JobInfo.Builder(id, ComponentName(context, WallpaperJob::class.java))
                .setRequiredNetworkType(network)
                .setBackoffCriteria(backoff, JobInfo.BACKOFF_POLICY_EXPONENTIAL)

        internal fun cancelPending(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(PENDING_ID) != null) scheduler.cancel(PENDING_ID)
        }
    }
}

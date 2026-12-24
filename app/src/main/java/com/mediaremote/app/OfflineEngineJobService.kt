package com.mediaremote.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Deferred, network-constrained background reconciliation (~15+ min minimum
 * latency, persisted across reboots). Handles pending playback retry, local
 * server loopback detection, local media indexing/mapping refresh and metadata
 * synchronization without blocking immediate startup or realtime connectivity.
 */
class OfflineEngineJobService : JobService() {
    @Volatile
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as? EmbyLauncherApp
        if (app == null) {
            jobFinished(params, false)
            return false
        }
        worker = Thread {
            try {
                val result = app.container.offlineSyncEngine.runBackgroundSync()
                app.container.launcherRepository.setMeta("last_worker_run", System.currentTimeMillis().toString())
                app.container.launcherRepository.setMeta("last_worker_result", result.toString())
            } catch (e: Exception) {
                Log.w(TAG, "Background offline sync job failed: ${e.message.orEmpty()}")
            } finally {
                // Finish the executing job before rescheduling: getPendingJob()
                // still reports the active job until jobFinished() completes.
                jobFinished(params, false)
                schedule(this)
            }
        }.apply { name = "EmbyOfflineBackground"; start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        try { worker?.interrupt() } catch (_: Exception) { }
        return true
    }

    companion object {
        private const val TAG = "OfflineEngineJob"
        private const val JOB_ID = 4732
        private const val INTERVAL_MS = 15L * 60L * 1000L

        fun schedule(context: Context) {
            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val component = ComponentName(context.applicationContext, OfflineEngineJobService::class.java)
                if (scheduler.getPendingJob(JOB_ID) != null) return
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, component)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setMinimumLatency(INTERVAL_MS)
                        .setOverrideDeadline(INTERVAL_MS * 2)
                        .setPersisted(true)
                        .build()
                )
            } catch (_: Exception) { }
        }
    }
}

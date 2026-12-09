package com.fairshare.data.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.fairshare.FairShareApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Syncs about every 15 minutes while the app is closed, so the others' expenses arrive as notifications (when
 * they are turned on in Profil). Android decides the exact moment and may wait longer when the phone sleeps;
 * the job runs only with a network. A plain JobScheduler job: no extra library needed for that.
 */
class SyncJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as FairShareApplication
        scope.launch {
            try {
                app.sync.syncNow()
                // once a week, Sunday evening: the spending summary with a notification (docs/ai.md)
                try {
                    app.insights.runWeeklyIfDue()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            } finally {
                // periodic: the next run is planned anyway, no retry needed when offline
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // the service object may get the next run too: stop this sync, keep the scope
        scope.coroutineContext.cancelChildren()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4201

        /** Plans the job once; it stays planned after a restart of the phone. */
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, SyncJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }
    }
}

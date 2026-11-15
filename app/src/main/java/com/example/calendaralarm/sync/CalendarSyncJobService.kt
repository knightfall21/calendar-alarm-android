package com.example.calendaralarm.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract
import android.util.Log
import androidx.core.os.UserManagerCompat
import com.example.calendaralarm.alarm.AlarmScheduler

/**
 * Re-syncs the alarm in the background:
 *  - whenever the phone's calendar data changes (content-trigger job), and
 *  - every few hours as a safety net, which also rolls the look-ahead window forward.
 */
class CalendarSyncJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        // A content-trigger job fires only once. Register its twin under the other ID before
        // reading the calendar, so a change that lands mid-sync still triggers another run.
        when (params.jobId) {
            JOB_CHANGE_A -> scheduleChangeJob(this, JOB_CHANGE_B)
            JOB_CHANGE_B -> scheduleChangeJob(this, JOB_CHANGE_A)
        }
        val app = applicationContext
        Thread {
            try {
                AlarmScheduler.syncNow(app)
            } catch (e: Exception) {
                Log.w(TAG, "Background sync failed", e)
            } finally {
                jobFinished(params, false)
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val TAG = "CalendarSyncJob"

        private const val JOB_CHANGE_A = 1
        private const val JOB_CHANGE_B = 2
        private const val JOB_PERIODIC = 3

        private const val PERIOD_MS = 6L * 60 * 60 * 1000
        private const val CHANGE_SETTLE_MS = 1_000L
        private const val CHANGE_MAX_DELAY_MS = 5_000L

        /** Makes sure both background triggers are registered. Cheap; call it freely. */
        fun ensureScheduled(context: Context) {
            // These jobs watch and read the calendar, which is out of reach between a restart and
            // the first unlock. The boot-completed broadcast after that unlock registers them.
            if (!UserManagerCompat.isUserUnlocked(context)) return
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_CHANGE_A) == null &&
                scheduler.getPendingJob(JOB_CHANGE_B) == null
            ) {
                scheduleChangeJob(context, JOB_CHANGE_A)
            }
            if (scheduler.getPendingJob(JOB_PERIODIC) == null) {
                scheduler.schedule(
                    JobInfo.Builder(JOB_PERIODIC, component(context))
                        .setPeriodic(PERIOD_MS)
                        .setPersisted(true)
                        .build()
                )
            }
        }

        private fun scheduleChangeJob(context: Context, jobId: Int) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            scheduler.schedule(
                JobInfo.Builder(jobId, component(context))
                    .addTriggerContentUri(
                        JobInfo.TriggerContentUri(
                            CalendarContract.CONTENT_URI,
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                        )
                    )
                    .setTriggerContentUpdateDelay(CHANGE_SETTLE_MS)
                    .setTriggerContentMaxDelay(CHANGE_MAX_DELAY_MS)
                    .build()
            )
        }

        private fun component(context: Context) =
            ComponentName(context, CalendarSyncJobService::class.java)
    }
}

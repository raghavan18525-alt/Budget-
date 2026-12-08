package com.pocketbudget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Every 15 minutes (and after a restart) checks the inbox for bank messages that were not caught live. */
class ScanJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        Thread { try { SmsQueue.catchUp(applicationContext) } catch (e: Exception) { }; jobFinished(p, false) }.start()
        return true
    }

    override fun onStopJob(p: JobParameters?): Boolean = true

    companion object {
        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(JobScheduler::class.java) ?: return
                if (js.getPendingJob(77) != null) return
                js.schedule(
                    JobInfo.Builder(77, ComponentName(c, ScanJob::class.java))
                        .setPeriodic(15 * 60 * 1000L)
                        .setPersisted(true)
                        .build()
                )
            } catch (e: Exception) { }
        }
    }
}

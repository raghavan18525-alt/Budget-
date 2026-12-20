package com.pocketbudget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Saves the automatic .json backup every 12 hours, even if the app is not opened. */
class BackupJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        Thread { try { AutoBackup.run(applicationContext) } catch (e: Exception) { }; jobFinished(p, false) }.start()
        return true
    }

    override fun onStopJob(p: JobParameters?): Boolean = true

    companion object {
        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(JobScheduler::class.java) ?: return
                if (js.getPendingJob(79) != null) return
                js.schedule(
                    JobInfo.Builder(79, ComponentName(c, BackupJob::class.java))
                        .setPeriodic(AutoBackup.EVERY_MS)
                        .setPersisted(true)
                        .build()
                )
            } catch (e: Exception) { }
        }
    }
}

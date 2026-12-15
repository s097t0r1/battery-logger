package com.example.batterylogger.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.example.batterylogger.probe.Sampler
import com.example.batterylogger.session.Mechanism
import com.example.batterylogger.session.Session
import com.example.batterylogger.session.SessionStore

class TickJobService : JobService() {
    companion object {
        private const val JOB_ID = 1
        private const val SESSION_ID = "session_id"

        fun schedule(ctx: Context, s: Session): Boolean {
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, TickJobService::class.java))
                .setPeriodic(s.intervalMs)
                .setExtras(PersistableBundle().apply { putString(SESSION_ID, s.id) })
                .build()
            return ctx.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(ctx: Context) = ctx.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val s = SessionStore.load(this) ?: return false
        if (s.mechanism == Mechanism.JOB && s.id == params.extras.getString(SESSION_ID)) {
            Sampler.writeSample(this, s, -1, -1, "job")
        }
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}

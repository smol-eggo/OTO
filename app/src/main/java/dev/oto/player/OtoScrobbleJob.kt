package dev.oto.player

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One network-constrained job, no periodic wakeups. Persists scheduled work
 * across reboot. The worker itself serializes all sends with manual sync.
 */
class OtoScrobbleJob : JobService() {
    private var active: AtomicBoolean? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        if (!OtoLiveScrobbling.automaticEnabled(this)) return false
        val run = AtomicBoolean(true)
        active = run
        val app = applicationContext

        OtoScrobbleSync.automaticSync(app, { run.get() }) { retry ->
            handler.post {
                if (active !== run || !run.getAndSet(false)) return@post
                active = null
                jobFinished(params, retry)
                if (!retry && OtoLiveScrobbling.automaticEnabled(app)) {
                    // Catch additional entries queued while this job was running.
                    handler.postDelayed({ OtoScrobbleSync.kickIfPending(app) }, 1000L)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active?.set(false)
        active = null
        // An in-flight POST may still complete. The serial worker records its
        // outcome but cannot start another send after this stop.
        return OtoLiveScrobbling.automaticEnabled(this)
    }

    override fun onDestroy() {
        active?.set(false)
        active = null
        super.onDestroy()
    }

    companion object {
        const val JOB_ID = 46107

        fun schedule(context: Context) {
            if (!OtoLiveScrobbling.automaticEnabled(context)) return
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, OtoScrobbleJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                Log.w("OTO_SYNC", "JobScheduler rejected sync job")
                OtoLiveScrobbling.noteAutomaticStatus(context, "Schedule failed")
            }
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}

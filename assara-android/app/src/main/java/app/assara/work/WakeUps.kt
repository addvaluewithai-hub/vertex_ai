package app.assara.work

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.assara.app
import app.assara.data.Kind
import app.assara.media.MediaIndex

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WakeJob.schedule(context)
        SqueezeService.start(context)
    }
}

/**
 * Brings the service back when the phone's battery manager has killed it: the system itself runs
 * this when a photo or video is added, and once every few hours.
 */
class WakeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        SqueezeService.start(this)
        // Files on a freshly inserted card or restored from a backup do not always announce themselves.
        if (params.jobId == PERIODIC) app.engine.refresh()
        if (params.jobId == ON_MEDIA) watchMedia(this)
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ON_MEDIA = 1
        private const val PERIODIC = 2

        fun schedule(context: Context) {
            watchMedia(context)
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(PERIODIC) == null) {
                jobs.schedule(
                    JobInfo.Builder(PERIODIC, ComponentName(context, WakeJob::class.java))
                        .setPeriodic(3 * 60 * 60_000L)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        /** Jobs that wait for a content change run once, so each run sets up the next. */
        private fun watchMedia(context: Context) {
            val job = JobInfo.Builder(ON_MEDIA, ComponentName(context, WakeJob::class.java))
                .setTriggerContentUpdateDelay(1_000)
                .setTriggerContentMaxDelay(5_000)
            for (kind in Kind.entries) {
                job.addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        MediaIndex.uri(kind), JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                    ),
                )
            }
            context.getSystemService(JobScheduler::class.java).schedule(job.build())
        }
    }
}

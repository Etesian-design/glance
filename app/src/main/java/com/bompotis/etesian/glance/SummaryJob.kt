package com.bompotis.etesian.glance

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.news.Offline
import com.bompotis.etesian.glance.news.Summaries
import java.time.ZonedDateTime

/**
 * The summary of the news away from the screen ([Summaries]). [DAILY]: once a day at the hour picked, or as soon after it
 * as the phone is on Wi-Fi, from fresh news. [KEEP]: only keeps Glance running until the summary being made is there. The
 * jobs are all that keeps the phone awake.
 */
class SummaryJob : JobService() {
    companion object {
        private const val DAILY = 2
        private const val KEEP = 3

        private fun job(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, SummaryJob::class.java))

        /** The next daily one, as the settings are now ([again]: they changed, or one just ran). */
        fun schedule(ctx: Context, again: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            val hour = if (Prefs.summary(ctx)) Prefs.summaryHour(ctx) else -1
            if (hour < 0) { js.cancel(DAILY); return }
            if (!again && js.getPendingJob(DAILY) != null) return
            js.schedule(job(ctx, DAILY)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(untilNext(hour, ZonedDateTime.now()))
                .setPersisted(true)
                .build())
        }

        /** The time from [now] to the next [hour] o'clock, in ms. */
        fun untilNext(hour: Int, now: ZonedDateTime): Long {
            val today = now.toLocalDate().atTime(hour, 0).atZone(now.zone)
            val next = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(hour, 0).atZone(now.zone)
            return java.time.Duration.between(now, next).toMillis()
        }

        fun keepAlive(ctx: Context) {
            ctx.getSystemService(JobScheduler::class.java).schedule(job(ctx, KEEP).setExpedited(true).build())
        }
    }

    /** The daily one is under way: waiting for the news, then for the summary. */
    private var daily = false

    override fun onStartJob(params: JobParameters): Boolean = if (params.jobId == KEEP) keep(params) else daily(params)

    private fun keep(params: JobParameters): Boolean {
        if (!Summaries.busy) return false
        Summaries.listen(object : () -> Unit {
            override fun invoke() { if (!Summaries.busy) { Summaries.unlisten(this); jobFinished(params, false) } }
        })
        return true
    }

    private fun daily(params: JobParameters): Boolean {
        daily = true
        val fresh = object : () -> Unit {
            var made = false
            // heard from any thread
            override fun invoke() = mainExecutor.execute {
                if (!daily) NewsStore.unlisten(this)
                // the news first, and what is kept of it for reading offline
                else if (!made && !NewsStore.refreshing && !Offline.running) {
                    made = true; NewsStore.unlisten(this)
                    Summaries.make(this@SummaryJob) {
                        if (daily) { daily = false; jobFinished(params, false); schedule(this@SummaryJob, again = true) }
                    }
                }
            }
        }
        NewsStore.listen(fresh)
        NewsStore.refresh(this)
        fresh()
        return true
    }

    /** Out of time, or off Wi-Fi: the daily one stops here and is tried again. */
    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId == KEEP || !daily) return false
        daily = false
        Summaries.stop()
        return true
    }
}

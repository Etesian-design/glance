package com.bompotis.etesian.glance.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.SettingsActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Downloads a catalogue model ([LocalCatalogue]) when the user asks: a user-initiated job on Android 14 and later
 * (the system shows its progress and lets it run as long as it needs), a plain job before. "Wi-Fi only" is the job's
 * network: unmetered. Leaving the settings page does not stop it; Cancel does ([cancel]).
 */
class ModelJob : JobService() {
    /** Where each download is, for the settings page. */
    data class Status(val done: Long, val total: Long, val waiting: Boolean = false, val error: String? = null)

    companion object {
        private const val BASE_ID = 4100
        private const val CHANNEL = "models"
        private const val KEY = "model"
        private const val WIFI_ONLY = "models_wifi_only"

        val status = ConcurrentHashMap<String, Status>()
        private val listeners = CopyOnWriteArrayList<() -> Unit>()
        private val calls = ConcurrentHashMap<String, Call>()
        fun listen(l: () -> Unit) { listeners += l }
        fun unlisten(l: () -> Unit) { listeners -= l }
        private fun changed() = listeners.forEach { runCatching { it() } }

        private fun id(m: LocalCatalogue) = BASE_ID + LocalCatalogue.all.indexOf(m)
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("glance_ai_models", Context.MODE_PRIVATE)
        fun wifiOnly(ctx: Context) = prefs(ctx).getBoolean(WIFI_ONLY, true)
        fun setWifiOnly(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(WIFI_ONLY, on).apply()

        /** Starts downloading [m]; false when the system refused the job. */
        fun start(ctx: Context, m: LocalCatalogue): Boolean {
            val b = JobInfo.Builder(id(m), ComponentName(ctx, ModelJob::class.java))
                .setRequiredNetworkType(if (wifiOnly(ctx)) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply { putString(KEY, m.id) })
                .setEstimatedNetworkBytes(m.bytes, 0)
            if (Build.VERSION.SDK_INT >= 34) b.setUserInitiated(true)
            val ok = ctx.getSystemService(JobScheduler::class.java).schedule(b.build()) == JobScheduler.RESULT_SUCCESS
            if (ok) { status[m.id] = Status(0, m.bytes, waiting = true); changed() }
            return ok
        }

        fun cancel(ctx: Context, m: LocalCatalogue) {
            calls.remove(m.id)?.cancel()
            ctx.getSystemService(JobScheduler::class.java).cancel(id(m))
            status.remove(m.id); changed()
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val m = LocalCatalogue.all.firstOrNull { it.id == params.extras.getString(KEY) } ?: return false
        Local.init(this)
        val store = ModelStore(this)
        if (store.has(m.file)) { status.remove(m.id); changed(); return false }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.ai_models_channel), NotificationManager.IMPORTANCE_LOW))
        fun note(done: Long): Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_down)
            .setContentTitle(getString(R.string.ai_models_downloading, m.name))
            .setProgress(1000, if (m.bytes > 0) (done * 1000 / m.bytes).toInt() else 0, done == 0L)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (Build.VERSION.SDK_INT >= 34) setNotification(params, id(m), note(0), JOB_END_NOTIFICATION_POLICY_REMOVE)
        val call = Call(); calls[m.id] = call
        status[m.id] = Status(0, m.bytes); changed()
        Thread({
            var error: String? = null
            try {
                store.download(m, call, { p ->
                    status[m.id] = Status(p.done, p.total); changed()
                    if (Build.VERSION.SDK_INT >= 34) setNotification(params, id(m), note(p.done), JOB_END_NOTIFICATION_POLICY_REMOVE)
                })
            } catch (e: AiException) { error = e.message }
            calls.remove(m.id)
            if (error != null) status[m.id] = Status(0, m.bytes, error = error) else status.remove(m.id)
            changed()
            jobFinished(params, false)
        }, "glance-model-download").start()
        return true
    }

    /** The system stopped it (the network went, the user stopped it in the notification): nothing half is kept. */
    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.extras.getString(KEY) ?: return false
        calls.remove(id)?.cancel()
        status.remove(id); changed()
        return false
    }
}

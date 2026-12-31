package com.bompotis.etesian.glance.search

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import android.util.Log
import com.bompotis.etesian.glance.notifications.NotificationHistory

/**
 * Opens a search result, as Glance: starts an app shortcut (only a launcher or a holder of ACCESS_SHORTCUTS may),
 * fires a notification's own action while it is still showing, or starts an intent with Glance's read access
 * (files). Exported only to the launcher (Glance's signature permission), never to other apps.
 */
class Open : Activity() {

    companion object {
        private const val TAG = "GlanceOpen"
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_SHORTCUT = "shortcut"
        private const val EXTRA_PACKAGE = "pkg"
        private const val EXTRA_USER = "user"
        private const val EXTRA_NOTIFICATION = "notification"
        private const val EXTRA_ARTICLE = "article"
        private const val EXTRA_ASKS = "asks"
        private const val EXTRA_QUERY = "query"
        private const val EXTRA_ACT = "act"
        private const val EXTRA_ON = "on"
        private const val EXTRA_CHOOSE = "choose"
        /** In a target: the address of what it shares, as text (an intent written down keeps no address in its extras). */
        const val STREAM = "glance.stream"

        // What Glance does itself ([act]).
        const val DISMISS = "dismiss"
        const val FORGET = "forget"
        const val DELETE = "delete"
        const val FEWER = "fewer"

        /** One of the above, with what it is done to. */
        fun act(ctx: Context, what: String, vararg on: String): Intent =
            base(ctx).putExtra(EXTRA_ACT, what).also { i -> on.forEachIndexed { n, s -> i.putExtra(EXTRA_ON + n, s) } }
                .setData(android.net.Uri.parse("glance:act/$what/${on.contentHashCode()}"))

        /** As [intent], and the user picks the app. */
        fun chosen(ctx: Context, target: Intent): Intent = intent(ctx, target).putExtra(EXTRA_CHOOSE, true)

        private fun base(ctx: Context) = Intent().setComponent(ComponentName(ctx.packageName, Open::class.java.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        /** The story a news result opens (its link), else null. */
        fun articleOf(i: Intent): String? = i.getStringExtra(EXTRA_ARTICLE)

        /** Starts [target] (an app, a contact, a file...). */
        fun intent(ctx: Context, target: Intent): Intent =
            base(ctx).putExtra(EXTRA_TARGET, target.toUri(Intent.URI_INTENT_SCHEME))
                // Distinct data per target, so two results never share one PendingIntent or task record.
                .setData(android.net.Uri.parse("glance:open/${target.toUri(0).hashCode()}"))

        fun shortcut(ctx: Context, pkg: String, id: String, userSerial: Long): Intent =
            base(ctx).putExtra(EXTRA_SHORTCUT, id).putExtra(EXTRA_PACKAGE, pkg).putExtra(EXTRA_USER, userSerial)
                .setData(android.net.Uri.parse("glance:shortcut/$pkg/$id"))

        /** A news story: opened in the browser, and remembered (what the user reads ranks higher). */
        fun article(ctx: Context, link: String): Intent =
            base(ctx).putExtra(EXTRA_ARTICLE, link).setData(android.net.Uri.parse("glance:article/${link.hashCode()}"))

        /** Messaging's question to the user before it lets Glance search [query] in the section [kind] ([Permit]). */
        fun question(ctx: Context, kind: Kind, query: String): Intent =
            base(ctx).putExtra(EXTRA_ASKS, kind.name).putExtra(EXTRA_QUERY, query)
                .setData(android.net.Uri.parse("glance:question/${kind.name}/${query.hashCode()}"))

        /** A notification: its own action while it is showing, otherwise the app. */
        fun notification(ctx: Context, key: String, pkg: String): Intent =
            base(ctx).putExtra(EXTRA_NOTIFICATION, key).putExtra(EXTRA_PACKAGE, pkg)
                .setData(android.net.Uri.parse("glance:notification/${key.hashCode()}"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(EXTRA_ASKS)?.let { ask(it, intent.getStringExtra(EXTRA_QUERY).orEmpty()); return }
        if (intent.getStringExtra(EXTRA_ACT) == DELETE) { delete(); return }
        runCatching { open(intent) }.onFailure { Log.w(TAG, "open", it) }
        close()
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Fetches the question and starts it; allowed meanwhile, there is none, and whoever searched searches again. */
    private fun ask(kind: String, query: String) = kotlin.concurrent.thread {
        val question = Kind.entries.firstOrNull { it.name == kind }?.let { Permit.question(this, it, query) }
        runOnUiThread {
            if (!isFinishing && !isDestroyed) runCatching {
                question?.let { startIntentSender(it.intentSender, null, 0, 0, 0, ActivityOptions.makeBasic().apply {
                    if (android.os.Build.VERSION.SDK_INT >= 34)
                        setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }.toBundle()) }
            }.onFailure { Log.w(TAG, "question", it) }
            close()
        }
    }

    /** Deletes a file, after a yes. */
    private fun delete() {
        val file = android.net.Uri.parse(intent.getStringExtra(EXTRA_ON + 0).orEmpty())
        // only what search finds: the phone's own list of files
        if (file.authority != android.provider.MediaStore.AUTHORITY) { close(); return }
        val name = intent.getStringExtra(EXTRA_ON + 1).orEmpty()
        com.bompotis.etesian.glance.settings.Kit.Sheet.menu(this, getString(com.bompotis.etesian.glance.R.string.act_delete_q, name), listOf(
            com.bompotis.etesian.glance.settings.Kit.Sheet.Item(getString(com.bompotis.etesian.glance.R.string.act_delete)) {
                val gone = runCatching { contentResolver.delete(file, null, null) > 0 }.onFailure { Log.w(TAG, "delete", it) }.getOrDefault(false)
                if (!gone) android.widget.Toast.makeText(this, com.bompotis.etesian.glance.R.string.act_delete_failed, android.widget.Toast.LENGTH_SHORT).show()
            })).setOnDismissListener { close() }
    }

    private fun open(i: Intent) {
        fun on(n: Int) = i.getStringExtra(EXTRA_ON + n).orEmpty()
        when (i.getStringExtra(EXTRA_ACT)) {
            DISMISS -> { NotificationHistory.dismiss(on(0)); return }
            FORGET -> { NotificationHistory.forget(this, on(0), on(1), on(2)); return }
            FEWER -> { com.bompotis.etesian.glance.news.NewsStore.let { s -> s.find(this, on(0))?.let { s.fewerLike(this, it) } }; return }
        }
        val pkg = i.getStringExtra(EXTRA_PACKAGE)
        i.getStringExtra(EXTRA_SHORTCUT)?.let { id ->
            val user = getSystemService(UserManager::class.java)
                .getUserForSerialNumber(i.getLongExtra(EXTRA_USER, 0)) ?: Process.myUserHandle()
            getSystemService(LauncherApps::class.java).startShortcut(pkg!!, id, null, null, user)
            return
        }
        i.getStringExtra(EXTRA_NOTIFICATION)?.let { key ->
            if (NotificationHistory.fire(key)) return
            pkg?.let { packageManager.getLaunchIntentForPackage(it) }?.let { startActivity(it) }
            return
        }
        i.getStringExtra(EXTRA_ARTICLE)?.let { link ->
            com.bompotis.etesian.glance.news.NewsStore.find(this, link)?.let {
                com.bompotis.etesian.glance.news.NewsStore.opened(this, it)
            }
            val view = if (com.bompotis.etesian.glance.Prefs.reader(this))
                com.bompotis.etesian.glance.ReaderActivity.intent(this, link) else Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link))
            startActivity(view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        i.getStringExtra(EXTRA_TARGET)?.let { uri ->
            val target = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            target.getStringExtra(STREAM)?.let(android.net.Uri::parse)?.let {
                target.removeExtra(STREAM)
                target.putExtra(Intent.EXTRA_STREAM, it).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                target.clipData = android.content.ClipData.newRawUri(null, it)
            }
            val choose = target.action == Intent.ACTION_SEND || i.getBooleanExtra(EXTRA_CHOOSE, false)
            startActivity(if (choose) Intent.createChooser(target, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else target, ActivityOptions.makeBasic().toBundle())
        }
    }
}

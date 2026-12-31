package com.bompotis.etesian.glance.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.notifications.NotificationHistory

/**
 * One thing a hold on a result offers: words to [copy] (the one who shows the menu copies them), or something to
 * [open], through [Open] like the result itself. [changes]: the search finds something else afterwards.
 */
class Action(val title: String, val subtitle: String = "", val copy: String = "", val open: Intent? = null, val changes: Boolean = false) {
    fun toBundle() = Bundle().apply {
        putString("title", title); putString("subtitle", subtitle); putString("copy", copy)
        putString("open", open?.toUri(Intent.URI_INTENT_SCHEME).orEmpty()); putBoolean("changes", changes)
    }
}

/**
 * What can be done with a result, by what it is: Glance's own list and the launcher's both show it. Nothing here does
 * anything by itself: a call goes to the dialler, a message to the messaging app, and what can't be undone asks first.
 */
object Actions {
    /** The most numbers and addresses of a contact that get rows of their own. */
    private const val MAX_WAYS = 2

    /** A result as [Result.toBundle] gave it, back from the launcher. */
    fun of(ctx: Context, b: Bundle): List<Action> {
        val kind = Kind.entries.firstOrNull { it.name == b.getString("kind") } ?: return emptyList()
        val open = runCatching { Intent.parseUri(b.getString("open").orEmpty(), Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return emptyList()
        return of(ctx, Result(kind, b.getString("title").orEmpty(), b.getString("subtitle").orEmpty(), b.getString("pkg").orEmpty(),
            open = open, asks = b.getBoolean("asks"), about = b.getBundle("about")?.let { a -> a.keySet().associateWith { a.getString(it).orEmpty() } }.orEmpty()))
    }

    /** Off the main thread: a contact's numbers are read here. */
    fun of(ctx: Context, r: Result): List<Action> = if (r.asks) emptyList() else when (r.kind) {
        Kind.APP -> app(ctx, r.pkg, uninstall = true)
        Kind.SHORTCUT -> listOfNotNull(ctx.packageManager.getLaunchIntentForPackage(r.pkg)?.let { Action(ctx.getString(R.string.act_open_app, r.subtitle), open = Open.intent(ctx, it)) }) +
            app(ctx, r.pkg, uninstall = false)
        Kind.CONTACT -> contact(ctx, r)
        Kind.MESSAGE, Kind.NOTIFICATION -> if (r.about["notification"] != null) notification(ctx, r) else message(ctx, r)
        Kind.SETTING -> listOf(Action(ctx.getString(R.string.act_open), open = r.open),
            Action(ctx.getString(R.string.act_all_settings), open = Open.intent(ctx, Intent(Settings.ACTION_SETTINGS))))
        Kind.FILE -> file(ctx, r)
        Kind.NEWS, Kind.FEED -> news(ctx, r)
        Kind.CHAT -> listOf(Action(ctx.getString(R.string.act_open), open = r.open), copy(ctx, r.subtitle.ifEmpty { r.title }), share(ctx, r.subtitle.ifEmpty { r.title }))
        Kind.STORE -> store(ctx, r)
        Kind.ASK, Kind.WEB -> listOf(Action(ctx.getString(R.string.act_open), open = r.open), copy(ctx, r.about["query"] ?: r.title))
    }

    private fun copy(ctx: Context, text: String, title: Int = R.string.act_copy_text) = Action(ctx.getString(title), copy = text)
    private fun share(ctx: Context, text: String, title: Int = R.string.act_share_text) =
        Action(ctx.getString(title), open = Open.intent(ctx, sending("text/plain") { putExtra(Intent.EXTRA_TEXT, text) }))
    private fun sending(type: String, more: Intent.() -> Unit): Intent = Intent(Intent.ACTION_SEND).setType(type).apply(more)

    private fun app(ctx: Context, pkg: String, uninstall: Boolean): List<Action> {
        val info = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return emptyList()
        val uri = Uri.fromParts("package", pkg, null)
        return listOfNotNull(
            Action(ctx.getString(R.string.act_app_info), open = Open.intent(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))),
            Action(ctx.getString(R.string.act_app_notifications), open = Open.intent(ctx, notifications(pkg))),
            Action(ctx.getString(R.string.act_uninstall), open = Open.intent(ctx, Intent(Intent.ACTION_DELETE, uri)), changes = true)
                .takeIf { uninstall && info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 },
        )
    }
    private fun notifications(pkg: String) = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)

    // ---- people ----

    /** Whether an address can be called and written to as a phone number. */
    fun isNumber(s: String) = s.count { it.isDigit() } >= 3 && s.all { it.isDigit() || it in "+-(). /#*" }

    /** What to do with a number: [labelled] names it, for someone with several. */
    fun number(ctx: Context, n: String, labelled: Boolean = true, write: Boolean = true) = listOfNotNull(
        Action(ctx.getString(R.string.act_call), if (labelled) n else "", open = Open.intent(ctx, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null)))),
        Action(ctx.getString(R.string.act_write), if (labelled) n else "", open = Open.intent(ctx, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", n, null)))).takeIf { write })

    private fun contact(ctx: Context, r: Result): List<Action> {
        val lookup = r.about["contact"]?.let(Uri::parse) ?: return listOf(Action(ctx.getString(R.string.act_open), open = r.open))
        val id = lookup.lastPathSegment.orEmpty()
        val phones = ways(ctx, ContactsContract.CommonDataKinds.Phone.CONTENT_URI, ContactsContract.CommonDataKinds.Phone.NUMBER, id).distinctBy { it.filter(Char::isDigit) }
        val mails = ways(ctx, ContactsContract.CommonDataKinds.Email.CONTENT_URI, ContactsContract.CommonDataKinds.Email.ADDRESS, id).distinct()
        val card = lookup.pathSegments.getOrNull(2)?.let { Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, it) }
        return phones.take(MAX_WAYS).flatMap { number(ctx, it) } +
            mails.take(MAX_WAYS).map { Action(ctx.getString(R.string.act_mail), it, open = Open.intent(ctx, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", it, null)))) } +
            phones.take(1).map { Action(ctx.getString(R.string.act_copy_number), it, copy = it) } +
            mails.take(1).map { Action(ctx.getString(R.string.act_copy_mail), it, copy = it) } +
            listOfNotNull(
                card?.let { Action(ctx.getString(R.string.act_share_contact), open = Open.intent(ctx, sending(ContactsContract.Contacts.CONTENT_VCARD_TYPE) {
                    putExtra(Open.STREAM, it.toString()) })) },
                Action(ctx.getString(R.string.act_edit), open = Open.intent(ctx, Intent(Intent.ACTION_EDIT).setDataAndType(lookup, ContactsContract.Contacts.CONTENT_ITEM_TYPE)), changes = true))
    }

    /** A contact's numbers or mail addresses, the one marked as the main one first. */
    private fun ways(ctx: Context, uri: Uri, column: String, contact: String): List<String> = runCatching {
        ctx.contentResolver.query(uri, arrayOf(column), "${ContactsContract.Data.CONTACT_ID} = ?", arrayOf(contact),
            "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC")?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let(::add) } }
    }.getOrNull().orEmpty()

    // ---- messages and notifications ----

    /** A message Etesian Messaging found. What needs the whole message (copy, share, delete) Messaging does itself, where it can. */
    private fun message(ctx: Context, r: Result): List<Action> {
        val address = r.about["address"].orEmpty()
        val can = r.about["can"].orEmpty().split(',')
        val row = r.about["row"].orEmpty()
        fun own(what: String, title: Int, changes: Boolean = false) =
            Messaging.open(ctx, row, r.pkg, what)?.let { Action(ctx.getString(title), open = it, changes = changes) }
        // without Messaging's help only the words that show, and those only when they are the whole message
        val whole = r.subtitle.takeIf { it.isNotEmpty() && !it.startsWith("…") && !it.endsWith("…") }
        return listOfNotNull(
            Messaging.open(ctx, row, r.pkg, "")?.let { Action(ctx.getString(R.string.act_reply), open = it) },
            if ("copy" in can) own("copy", R.string.act_copy_text) else whole?.let { copy(ctx, it) },
            if ("share" in can) own("share", R.string.act_share_text) else whole?.let { share(ctx, it) }) +
            (if (isNumber(address)) number(ctx, address, labelled = false, write = false) + Action(ctx.getString(R.string.act_copy_number), address, copy = address) else emptyList()) +
            listOfNotNull(if ("delete" in can) own("delete", R.string.act_delete, changes = true) else null)
    }

    private fun notification(ctx: Context, r: Result): List<Action> {
        val key = r.about["notification"].orEmpty(); val text = r.about["text"].orEmpty()
        return listOfNotNull(
            Action(ctx.getString(R.string.act_open), open = r.open),
            copy(ctx, text).takeIf { text.isNotEmpty() },
            share(ctx, text).takeIf { text.isNotEmpty() },
            Action(ctx.getString(R.string.act_dismiss), ctx.getString(R.string.act_dismiss_sub), open = Open.act(ctx, Open.DISMISS, key)).takeIf { NotificationHistory.showing(key) },
            Action(ctx.getString(R.string.act_app_notifications), open = Open.intent(ctx, notifications(r.pkg))),
            Action(ctx.getString(R.string.act_forget), ctx.getString(R.string.act_forget_sub),
                open = Open.act(ctx, Open.FORGET, r.pkg, r.about["title"].orEmpty(), text), changes = true))
    }

    /** An app to install: installing it is the store's own button. Other stores may have it too. */
    private fun store(ctx: Context, r: Result): List<Action> {
        if (r.about["app"] == null) return listOf(Action(ctx.getString(R.string.act_open), open = r.open), copy(ctx, r.about["query"] ?: r.title),
            Action(ctx.getString(R.string.act_app_info), open = Open.intent(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", r.pkg, null)))))
        val site = r.about["website"].orEmpty()
        return listOfNotNull(Action(ctx.getString(R.string.act_see_store), open = r.open, changes = true),
            Action(ctx.getString(R.string.act_website), site, open = Open.intent(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(site)))).takeIf { site.startsWith("https://") || site.startsWith("http://") },
            copy(ctx, r.title, R.string.act_copy_name)) +
            StoresSource.installed(ctx).filter { !it.answers }.map { Action(ctx.getString(R.string.act_look_in, it.name), open = Open.intent(ctx, StoresSource.look(r.title, it.pkg))) }
    }

    // ---- files, news ----

    private fun file(ctx: Context, r: Result): List<Action> {
        val uri = r.about["file"]?.let(Uri::parse) ?: return listOf(Action(ctx.getString(R.string.act_open), open = r.open))
        val type = r.about["type"].orEmpty().ifEmpty { "*/*" }
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return listOfNotNull(
            Action(ctx.getString(R.string.act_open_with), open = Open.chosen(ctx, view)),
            Action(ctx.getString(R.string.act_share), open = Open.intent(ctx, sending(type) { putExtra(Open.STREAM, uri.toString()) })),
            Action(ctx.getString(R.string.act_copy_name), r.title, copy = r.title),
            Action(ctx.getString(R.string.act_copy_path), copy = "${r.subtitle}/${r.title}"),
            Action(ctx.getString(R.string.act_delete), open = Open.act(ctx, Open.DELETE, uri.toString(), r.title), changes = true)
                .takeIf { android.os.Environment.isExternalStorageManager() })
    }

    private fun news(ctx: Context, r: Result): List<Action> {
        val link = Open.articleOf(r.open) ?: return listOf(Action(ctx.getString(R.string.act_open), open = r.open))
        return listOfNotNull(
            Action(ctx.getString(R.string.act_browser), open = Open.intent(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(link)))),
            share(ctx, "${r.title}\n$link", R.string.act_share),
            copy(ctx, link, R.string.act_copy_link),
            Action(ctx.getString(R.string.act_fewer), open = Open.act(ctx, Open.FEWER, link), changes = true).takeIf { r.kind == Kind.NEWS })
    }
}

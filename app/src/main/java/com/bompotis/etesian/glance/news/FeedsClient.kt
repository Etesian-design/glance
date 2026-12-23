package com.bompotis.etesian.glance.news

import android.content.Context
import android.net.Uri

/**
 * The Etesian Feeds app's posts (its subscriptions), read through its provider like the launcher's Events view
 * does. Needs the Feeds read permission (signature: an Etesian-signed Glance); elsewhere this is just empty.
 *
 * With its write permission too, Feeds' list and Glance's web feeds are one ([Subscriptions.sync]); the contract is
 * docs/provider.md in the Feeds repository.
 */
object FeedsClient {
    const val PACKAGE = "com.bompotis.etesian.feeds"
    const val PERMISSION = "$PACKAGE.permission.READ"
    const val WRITE_PERMISSION = "$PACKAGE.permission.WRITE"
    private val PROVIDER: Uri = Uri.parse("content://$PACKAGE")
    private val ITEMS: Uri = Uri.parse("content://$PACKAGE/items")
    private val FEEDS: Uri = Uri.parse("content://$PACKAGE/feeds")

    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun available(ctx: Context) = granted(ctx, PERMISSION)

    /** Whether the web feeds are Feeds' own list: it is there, lets Glance change it, and is used as a source. */
    fun shares(ctx: Context) = available(ctx) && granted(ctx, WRITE_PERMISSION) && com.bompotis.etesian.glance.Prefs.feeds(ctx)

    /** Feeds' list as it is now, or null when Feeds did not answer. Not for the main thread, like the calls below. */
    fun list(ctx: Context): FeedsList? = runCatching<FeedsList?> {
        val state = ctx.contentResolver.call(PROVIDER, "state", null, null) ?: return null
        val feeds = ctx.contentResolver.query(FEEDS, null, null, null, null)?.use { c ->
            val url = c.getColumnIndexOrThrow("url"); val title = c.getColumnIndexOrThrow("title")
            buildList<Subscription> { while (c.moveToNext()) add(Subscription(c.getString(url), c.getString(title).orEmpty(), own = false)) }
        } ?: return null
        FeedsList(feeds, editable = state.getBoolean("editable"), account = state.containsKey("account"))
    }.getOrNull()

    /** Adds the feeds Feeds does not have, by their addresses and titles. */
    fun import(ctx: Context, subs: List<Subscription>): Boolean = runCatching {
        ctx.contentResolver.call(PROVIDER, "import", null, android.os.Bundle().apply {
            putStringArray("urls", subs.map { it.url }.toTypedArray())
            putStringArray("titles", subs.map { it.title.ifBlank { it.url } }.toTypedArray())
        }) != null
    }.getOrDefault(false)

    fun subscribe(ctx: Context, url: String): Boolean = change(ctx, "subscribe", url)
    fun unsubscribe(ctx: Context, url: String): Boolean = change(ctx, "unsubscribe", url)
    private fun change(ctx: Context, method: String, url: String) =
        runCatching { ctx.contentResolver.call(PROVIDER, method, url, null)?.getBoolean("ok") == true }.getOrDefault(false)

    fun items(ctx: Context, limit: Int = 300): List<Article> {
        if (!available(ctx)) return emptyList()
        return runCatching {
            ctx.contentResolver.query(ITEMS, null, null, null, null)?.use { c ->
                val feed = c.getColumnIndex("feedTitle"); val title = c.getColumnIndex("title")
                val summary = c.getColumnIndex("summary"); val link = c.getColumnIndex("link"); val time = c.getColumnIndex("time")
                val id = c.getColumnIndex("id"); val url = c.getColumnIndex("feedUrl")
                buildList {
                    while (c.moveToNext() && size < limit) {
                        val l = c.getString(link) ?: continue
                        add(Article(Rss.clean(c.getString(title).orEmpty()), c.getString(feed).orEmpty(), l, c.getLong(time),
                            "", Rss.clean(c.getString(summary).orEmpty()).take(300), "", Origin.FEEDS, ref = c.getString(id).orEmpty(),
                            feed = if (url < 0) "" else c.getString(url).orEmpty()))
                    }
                }
            }
        }.getOrNull().orEmpty()
    }

    /** Opened in Glance: marked read in Feeds too. */
    fun markRead(ctx: Context, a: Article) {
        if (!available(ctx) || a.ref.isEmpty()) return
        runCatching { ctx.contentResolver.call(PROVIDER, "setRead", a.ref, null) }
    }
}

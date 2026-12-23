package com.bompotis.etesian.glance.news

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.Reader
import java.net.URI

/**
 * A web feed: an RSS or Atom feed. [own]: added in Glance, which fetches it itself when Feeds does not; else it is
 * Feeds' alone and kept here only for [offline]. [shared]: an own feed that is in Feeds' list too.
 */
data class Subscription(val url: String, val title: String, val offline: Boolean = false,
                        val own: Boolean = true, val shared: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("title", title).put("offline", offline).put("own", own).put("shared", shared)

    companion object {
        fun fromJson(o: JSONObject) = Subscription(o.getString("url"), o.optString("title"), o.optBoolean("offline"),
            o.optBoolean("own", true), o.optBoolean("shared"))
    }
}

/**
 * The Etesian Feeds app's list. Not [editable]: a Cloud Companion share, which only its owner changes. [account]: the
 * list is a sync account's, and the phone's own feeds are put aside until it is signed out.
 */
class FeedsList(val feeds: List<Subscription>, val editable: Boolean, val account: Boolean) {
    val urls = feeds.map { it.url }.toSet()
}

/** How Glance's own feeds and Feeds' list are one list. Nothing here touches the phone. */
object SharedList {
    /** Own feeds to hand to Feeds: never to a sync account's server, which the user did not ask for. */
    fun toMove(mine: List<Subscription>, there: FeedsList): List<Subscription> =
        if (!there.editable || there.account) emptyList() else mine.filter { it.own && !it.shared && it.url !in there.urls }

    /**
     * What Glance keeps, given Feeds' list. One that was in it and no longer is was removed there, so it goes here too;
     * but under a sync account it was only put aside, and stays.
     */
    fun settle(mine: List<Subscription>, there: FeedsList): List<Subscription> = mine.mapNotNull {
        when {
            it.url in there.urls -> if (it.own) it.copy(shared = true) else it.takeIf { s -> s.offline }
            !it.own -> null
            it.shared && !there.account -> null
            else -> it
        }
    }

    /** Without Feeds, Glance's own feeds are its own again, and go back to a Feeds installed later. */
    fun apart(mine: List<Subscription>): List<Subscription> = mine.map { it.copy(shared = false) }

    /** The list as the user sees it: Feeds' feeds, then Glance's own that are not in Feeds. */
    fun shown(mine: List<Subscription>, there: FeedsList?): List<Subscription> {
        if (there == null) return mine.filter { it.own }
        val byUrl = mine.associateBy { it.url }
        return there.feeds.map { f -> byUrl[f.url]?.copy(title = f.title.ifBlank { byUrl.getValue(f.url).title }) ?: f } +
            mine.filter { it.own && it.url !in there.urls }
    }

    /** The own feeds Glance fetches itself: those Feeds has no posts of ([withPosts]: the feeds it has posts of). */
    fun toFetch(mine: List<Subscription>, there: FeedsList?, withPosts: Set<String>): List<Subscription> =
        mine.filter { it.own && (there == null || it.url !in there.urls || it.url !in withPosts) }
}

/**
 * The web feeds. Without the Etesian Feeds app they are Glance's own, kept in a file and fetched with the news. With
 * it there is one list for both apps, Feeds': Glance's own feeds move into it, a feed added or removed in either is so
 * in both, and Feeds fetches the posts. The file still has Glance's own feeds, for when Feeds is not there any more.
 */
object Subscriptions {
    /** Feeds' list as [sync] last saw it; null without one. */
    @Volatile private var there: FeedsList? = null

    /** The list as the user sees it. */
    fun all(ctx: Context): List<Subscription> = SharedList.shown(mine(ctx), there)

    /** Whether the list is Feeds' too. */
    val shared: Boolean get() = there != null

    /** Whether [s] can be removed from this phone (a feed of a Cloud Companion share is its owner's). */
    fun removable(s: Subscription) = there?.let { it.editable || s.url !in it.urls } ?: true

    fun toFetch(ctx: Context, withPosts: Set<String>): List<Subscription> = SharedList.toFetch(mine(ctx), there, withPosts)

    /** Brings Glance's feeds and Feeds' list together. True if the list changed. Asks Feeds: not for the main thread. */
    fun sync(ctx: Context): Boolean {
        val before = all(ctx)
        val had = shared
        if (!FeedsClient.shares(ctx)) {
            there = null
            update(ctx) { SharedList.apart(it) }
        } else {
            var list = FeedsClient.list(ctx) ?: return false // no answer: everything as it was
            val move = SharedList.toMove(mine(ctx), list)
            if (move.isNotEmpty() && FeedsClient.import(ctx, move)) list = FeedsClient.list(ctx) ?: return false
            update(ctx) { SharedList.settle(it, list) }
            there = list
        }
        return had != shared || before != all(ctx)
    }

    /** Follows a feed, in Feeds too when the list is shared. Not for the main thread. */
    fun add(ctx: Context, s: Subscription) {
        sync(ctx)
        val list = there
        var added = s
        if (list != null && list.editable && s.url !in list.urls && FeedsClient.subscribe(ctx, s.url)) {
            // Feeds, or its account's server, may keep it under another address (a redirect).
            val new = FeedsClient.list(ctx)?.feeds?.filter { it.url !in list.urls }.orEmpty()
            if (new.none { it.url == s.url }) new.singleOrNull()?.let { added = s.copy(url = it.url) }
        }
        put(ctx, added)
        sync(ctx)
    }

    /** Stops following a feed, in Feeds too when it is in its list. False if Feeds did not do it. Not for the main thread. */
    fun remove(ctx: Context, url: String): Boolean {
        sync(ctx)
        if (there?.urls?.contains(url) == true && !FeedsClient.unsubscribe(ctx, url)) return false
        update(ctx) { l -> l.filter { it.url != url } }
        sync(ctx)
        return true
    }

    private fun update(ctx: Context, change: (List<Subscription>) -> List<Subscription>) = synchronized(this) {
        val old = mine(ctx); val new = change(old)
        if (new != old) save(ctx, new)
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "subscriptions.json")

    /** What the file has: Glance's own feeds, and those of Feeds kept for offline reading. */
    private fun mine(ctx: Context): List<Subscription> = synchronized(this) {
        runCatching { fromJson(file(ctx).readText()) }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, subs: List<Subscription>) = synchronized(this) {
        file(ctx).writeText(toJson(subs))
    }

    /** Added, or replaced if the same feed is there already (same URL). */
    fun put(ctx: Context, s: Subscription) = update(ctx) { l ->
        if (l.any { it.url == s.url }) l.map { if (it.url == s.url) s else it } else l + s
    }

    fun toJson(subs: List<Subscription>): String = JSONArray(subs.map { it.toJson() }).toString()
    fun fromJson(s: String): List<Subscription> = JSONArray(s).let { a -> (0 until a.length()).map { Subscription.fromJson(a.getJSONObject(it)) } }

    /** The posts of a fetched subscription, as articles (source: the feed's name). */
    fun articles(sub: Subscription, feed: Rss.Feed): List<Article> = feed.items.map { i ->
        Article(i.title, sub.title.ifBlank { feed.title }.ifBlank { i.source }, i.link, i.time, "",
            Rss.clean(i.description).take(300), i.image, Origin.FEEDS, feed = sub.url)
    }
}

/** Finding the feed of a site: the page's <link rel="alternate" type="application/rss+xml"> (or Atom). */
object Discovery {
    private val linkTag = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String) =
        Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)
            ?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }

    /** Whether a response is a feed (else it is a page to look in). */
    fun isFeed(text: String): Boolean {
        val head = text.take(2000).trimStart().lowercase()
        return head.startsWith("<?xml") && ("<rss" in head || "<feed" in head || "<rdf" in head) ||
            head.startsWith("<rss") || head.startsWith("<feed")
    }

    /** The feeds a page names, as absolute URLs, in the page's order. */
    fun feeds(html: String, base: String): List<String> = linkTag.findAll(html).mapNotNull { m ->
        val tag = m.value
        val rel = attr(tag, "rel")?.lowercase().orEmpty()
        val type = attr(tag, "type")?.lowercase().orEmpty()
        val href = attr(tag, "href")?.replace("&amp;", "&") ?: return@mapNotNull null
        if ("alternate" !in rel.split(Regex("\\s+")) || (type != "application/rss+xml" && type != "application/atom+xml")) null
        else runCatching { URI(base).resolve(href.trim()).toString() }.getOrNull()
    }.distinct().toList()
}

/** OPML, how feed readers pass subscriptions between them. */
object Opml {
    fun write(subs: List<Subscription>): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n<head><title>Glance subscriptions</title></head>\n<body>\n")
            subs.forEach { append("<outline type=\"rss\" text=\"${esc(it.title)}\" title=\"${esc(it.title)}\" xmlUrl=\"${esc(it.url)}\"/>\n") }
            append("</body>\n</opml>\n")
        }
    }

    /** Every outline with a feed URL, folders flattened. */
    fun read(reader: Reader): List<Subscription> {
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(reader)
        val out = ArrayList<Subscription>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name.equals("outline", true)) {
                val url = (p.getAttributeValue(null, "xmlUrl") ?: p.getAttributeValue(null, "xmlurl")).orEmpty().trim()
                if (url.startsWith("http") && out.none { it.url == url })
                    out += Subscription(url, (p.getAttributeValue(null, "title") ?: p.getAttributeValue(null, "text")).orEmpty().trim())
            }
        }
        return out
    }
}

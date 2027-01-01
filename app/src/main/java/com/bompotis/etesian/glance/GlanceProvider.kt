package com.bompotis.etesian.glance

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.search.Searcher

/**
 * Glance for the Etesian launcher (its News screen and the search in its applications view), signature
 * permission only:
 * - `news`: the ranked stories (section, title, source, link, time, topic, summary, image, outlets, open);
 *   changes are announced on [NEWS].
 * - call `search` (arg: the query; extras "perSection"): "sections", each with "kind", "title" and "results"
 *   (Result.toBundle). Kinds CHAT (earlier chats with the assistant) and ASK (ask it), both through Etesian Messaging and only with it
 *   installed, come with WEB unless "ai" is true; SEARCH_IN (the query in other apps' own search) is meant as icons;
 *   unknown kinds are plain strings to a launcher, shown with Glance's icon; `actions` (extras: a result): what a hold
 *   on it offers; `refresh` (arg "force"); `fewer` (arg: a story's link); `state`.
 * A story's or result's "open" is an intent URI for Glance's [Open] activity, to start as is.
 */
class GlanceProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.bompotis.etesian.glance"
        const val PERMISSION = "com.bompotis.etesian.glance.permission.READ"
        val NEWS: Uri = Uri.parse("content://$AUTHORITY/news")
        val CARD_COLUMNS = arrayOf("key", "kind", "title", "value", "detail", "trend", "live", "image", "link", "ball", "flag", "left", "right")
        val COLUMNS = arrayOf("section", "title", "source", "link", "time", "topic", "summary", "image", "outlets", "open")
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                       sortOrder: String?): Cursor? {
        val ctx = context!!
        if (uri.lastPathSegment == "cards") return MatrixCursor(CARD_COLUMNS).apply {
            com.bompotis.etesian.glance.cards.CardsStore.cards(ctx).forEach { c ->
                addRow(arrayOf<Any>(c.key, c.kind.name, c.title, c.value, c.detail, c.trend, if (c.live) 1 else 0, c.image, c.link, c.ball, c.flag, c.left, c.right))
            }
            extras = Bundle().apply { putBoolean("carousel", Prefs.carousel(ctx)) }
            setNotificationUri(ctx.contentResolver, com.bompotis.etesian.glance.cards.CardsStore.URI)
        }
        if (uri.lastPathSegment != "news") return null
        return MatrixCursor(COLUMNS).apply {
            NewsStore.stories(ctx).forEach { s ->
                val a = s.lead
                addRow(arrayOf<Any>(s.section.name, a.title, a.source, a.link, a.time, a.topic, a.summary, s.image,
                    s.sources.size, Open.article(ctx, a.link).toUri(android.content.Intent.URI_INTENT_SCHEME)))
            }
            setNotificationUri(ctx.contentResolver, NEWS)
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context!!
        // The provider's readPermission doesn't cover call().
        ctx.enforceCallingOrSelfPermission(PERMISSION, "Glance")
        val out = Bundle()
        val caller = android.os.Binder.getCallingUid()
        val id = clearCallingIdentity()
        try {
            when (method) {
                "search" -> {
                    // "kinds": only those sources (Kind names), so a caller can ask each source on its own, all at once,
                    // and show each as it answers (the launcher does); the reply says which it searched.
                    val kinds = extras?.getStringArray("kinds")?.toSet()
                    // Launchers that ask kind by kind from a list of their own (every one before the AI kinds) never ask
                    // for CHAT or ASK: those come with WEB, so they show by the web search there too. A launcher that
                    // knows them says so ("ai": true) and asks for them itself.
                    val withWeb = kinds != null && "WEB" in kinds && extras?.getBoolean("ai") != true
                    val asked = if (withWeb) kinds!! + setOf(Kind.CHAT.name, Kind.ASK.name) else kinds
                    val sources = if (asked == null) Searcher.all else Searcher.all.filter { it.kind.name in asked }
                    if (kinds != null) out.putStringArray("kinds", kinds.toTypedArray())
                    val sections = Searcher.search(ctx, arg.orEmpty(), sources, perSection = extras?.getInt("perSection", Searcher.PER_SECTION)
                        ?: Searcher.PER_SECTION)
                    out.putParcelableArrayList("sections", ArrayList(sections.map { s ->
                        Bundle().apply {
                            putString("kind", s.kind.name)
                            putString("title", s.title)
                            putParcelableArrayList("results", ArrayList(s.results.map { it.toBundle() }))
                        }
                    }))
                }
                // What a hold on a result offers (extras: the result as "search" gave it); "actions", each Action.toBundle.
                "actions" -> out.putParcelableArrayList("actions",
                    ArrayList(com.bompotis.etesian.glance.search.Actions.of(ctx, extras ?: return null).map { it.toBundle() }))
                "refresh" -> { NewsStore.refresh(ctx, force = arg == "force"); com.bompotis.etesian.glance.cards.CardsStore.refresh(ctx, force = arg == "force") }
                "cards_refresh" -> com.bompotis.etesian.glance.cards.CardsStore.refresh(ctx, force = arg == "force")
                // Test cards, from the shell only (device tests never ask the live web).
                "cards_fixture" -> if (caller == 0 || caller == android.os.Process.SHELL_UID)
                    com.bompotis.etesian.glance.cards.CardsStore.fixture(ctx, arg ?: "[]") else return null
                "cards_detail_fixture" -> if (caller == 0 || caller == android.os.Process.SHELL_UID)
                    com.bompotis.etesian.glance.cards.CardsStore.detailFixture(arg ?: "{}") else return null
                "fewer" -> arg?.let { NewsStore.find(ctx, it) }?.let { NewsStore.fewerLike(ctx, it) }
                "state" -> {}
                else -> return null
            }
        } finally {
            restoreCallingIdentity(id)
        }
        out.putBoolean("refreshing", NewsStore.refreshing)
        out.putLong("lastRefresh", NewsStore.lastRefresh(ctx))
        return out
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}

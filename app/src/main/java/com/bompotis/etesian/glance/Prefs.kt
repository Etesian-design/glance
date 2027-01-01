package com.bompotis.etesian.glance

import android.content.Context
import android.content.SharedPreferences
import com.bompotis.etesian.glance.news.GoogleNews
import com.bompotis.etesian.glance.search.Kind

/** Glance's settings (Settings screen), read from anywhere. */
object Prefs {
    const val GOOGLE_NEWS = "google_news"
    const val FEEDS = "feeds"
    const val TOPICS = "topics"
    const val EDITION = "edition"
    const val WEB_SUGGESTIONS = "web_suggestions"
    const val SEARCH_ENGINE = "search_engine"
    const val READER = "reader"
    const val READER_SIZE = "reader_size"
    const val YAHOO = "yahoo"
    const val YAHOO_OFFLINE = "yahoo_offline"
    const val CAROUSEL = "cards_carousel"
    const val PRIORITIES = "source_priorities"
    const val KEYWORDS = "keywords"
    const val SUMMARY = "summary"
    const val SUMMARY_HOUR = "summary_hour"
    const val SUMMARY_AGENT = "summary_agent"
    const val PANES_BY_SOURCE = "panes_by_source"
    const val PANE_WIDTHS = "pane_widths"
    fun sourceKey(kind: Kind) = "source_${kind.name.lowercase()}"

    val DEFAULT_TOPICS = setOf("WORLD", "NATION", "BUSINESS", "TECHNOLOGY", "SCIENCE")
    const val DUCKDUCKGO = "https://duckduckgo.com/?q=%s"

    fun of(ctx: Context): SharedPreferences = ctx.getSharedPreferences("glance", Context.MODE_PRIVATE)

    fun source(ctx: Context, kind: Kind) = of(ctx).getBoolean(sourceKey(kind), true)
    fun setSource(ctx: Context, kind: Kind, on: Boolean) = of(ctx).edit().putBoolean(sourceKey(kind), on).apply()
    /** Whether search looks in this store for apps to install (search/Stores). */
    fun store(ctx: Context, pkg: String) = of(ctx).getBoolean("store_$pkg", true)
    fun setStore(ctx: Context, pkg: String, on: Boolean) = of(ctx).edit().putBoolean("store_$pkg", on).apply()
    /** Whether an app that can be searched is among Search in apps (search/InApps), and their order. */
    fun inApp(ctx: Context, pkg: String) = of(ctx).getBoolean("in_app_$pkg", true)
    fun setInApp(ctx: Context, pkg: String, on: Boolean) = of(ctx).edit().putBoolean("in_app_$pkg", on).apply()
    fun inAppsOrder(ctx: Context) = of(ctx).getString("in_apps_order", "")!!.split(',').filter { it.isNotEmpty() }
    fun setInAppsOrder(ctx: Context, pkgs: List<String>) = of(ctx).edit().putString("in_apps_order", pkgs.joinToString(",")).apply()
    /** The results' sections: the best matches first, or always in the user's own order (search/Order). */
    fun bestFirst(ctx: Context) = of(ctx).getBoolean("results_best_first", true)
    fun setBestFirst(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean("results_best_first", on).apply()
    fun resultsOrder(ctx: Context): List<Kind> = com.bompotis.etesian.glance.search.Order.parse(of(ctx).getString("results_order", "")!!)
    fun setResultsOrder(ctx: Context, order: List<String>) = of(ctx).edit().putString("results_order", order.joinToString(",")).putBoolean("results_best_first", false).apply()
    /** The results from the bottom of the screen up: the first one by the keyboard. */
    fun resultsUp(ctx: Context) = of(ctx).getBoolean("results_up", false)
    fun setResultsUp(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean("results_up", on).apply()
    /** Apps and shortcuts found as icons, several on a line, instead of a row each. */
    fun smallResults(ctx: Context) = of(ctx).getBoolean("results_small", false)
    fun setSmallResults(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean("results_small", on).apply()
    /** The size of the results' icons where they stand side by side, in dp ([Tiles]). */
    fun iconSize(ctx: Context) = of(ctx).getInt("results_icon", Tiles.DEFAULT).coerceIn(Tiles.MIN, Tiles.MAX)
    fun setIconSize(ctx: Context, dp: Int) = of(ctx).edit().putInt("results_icon", dp).apply()
    fun smallKinds(ctx: Context): Set<Kind> = if (smallResults(ctx)) setOf(Kind.APP, Kind.SHORTCUT) else emptySet()
    fun googleNews(ctx: Context) = of(ctx).getBoolean(GOOGLE_NEWS, true)
    fun feeds(ctx: Context) = of(ctx).getBoolean(FEEDS, true)
    fun topics(ctx: Context): Set<String> =
        of(ctx).getStringSet(TOPICS, DEFAULT_TOPICS)!!.filter { it in GoogleNews.TOPICS }.toSet()
    /** The Google News edition ("hl=en-GB&gl=GB&ceid=GB:en"): the phone's language and country unless picked. */
    fun edition(ctx: Context) = of(ctx).getString(EDITION, null)?.takeIf { it.isNotBlank() } ?: GoogleNews.edition()
    // The assistant's two switches that are Glance's own. They stay where Glance kept them while the assistant itself
    // was here (the file "glance_ai"), so what the user chose then still holds.
    private fun ai(ctx: Context): SharedPreferences = ctx.getSharedPreferences("glance_ai", Context.MODE_PRIVATE)
    /** A short answer shows in the Ask row while typing (off by default: it sends what is typed). */
    fun askAsYouType(ctx: Context) = ai(ctx).getBoolean("ask_as_you_type", false)
    fun setAskAsYouType(ctx: Context, on: Boolean) = ai(ctx).edit().putBoolean("ask_as_you_type", on).apply()
    /** Search looks through earlier chats with the assistant (Messaging keeps them; they stay on the phone). */
    fun chatsInSearch(ctx: Context) = ai(ctx).getBoolean("chats_in_search", true)
    fun setChatsInSearch(ctx: Context, on: Boolean) = ai(ctx).edit().putBoolean("chats_in_search", on).apply()

    fun webSuggestions(ctx: Context) = of(ctx).getBoolean(WEB_SUGGESTIONS, false)
    fun searchEngine(ctx: Context) = of(ctx).getString(SEARCH_ENGINE, DUCKDUCKGO)!!.takeIf { "%s" in it } ?: DUCKDUCKGO
    /** Stories open in Glance's reader (else straight in the browser). */
    fun reader(ctx: Context) = of(ctx).getBoolean(READER, true)
    /** The reader's text size, in CSS px. */
    fun readerSize(ctx: Context) = of(ctx).getInt(READER_SIZE, 19)
    /** Yahoo News mixed in: on by default where the phone is in English (its feed is US English only). */
    fun yahoo(ctx: Context) = of(ctx).getBoolean(YAHOO, java.util.Locale.getDefault().language == "en")
    fun setYahoo(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean(YAHOO, on).apply()
    /** The cards on the News screen move slowly by themselves. */
    fun carousel(ctx: Context) = of(ctx).getBoolean(CAROUSEL, false)
    /** Yahoo's stories kept for reading offline (Wi-Fi only); off unless asked. */
    fun yahooOffline(ctx: Context) = of(ctx).getBoolean(YAHOO_OFFLINE, false)
    fun setYahooOffline(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean(YAHOO_OFFLINE, on).apply()
    /** Each news source's priority ([Article.by]): +1 high, -1 low; not there: normal. */
    fun priorities(ctx: Context): Map<String, Int> = runCatching {
        org.json.JSONObject(of(ctx).getString(PRIORITIES, "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } }
    }.getOrDefault(emptyMap())
    fun setPriority(ctx: Context, by: String, p: Int) = of(ctx).edit()
        .putString(PRIORITIES, org.json.JSONObject(priorities(ctx).filterKeys { it != by } + (if (p == 0) emptyMap() else mapOf(by to p))).toString()).apply()
    /** The user's keywords: fetched as Google News searches, and their stories put first in For you. */
    fun keywords(ctx: Context): List<String> = runCatching {
        org.json.JSONArray(of(ctx).getString(KEYWORDS, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
    }.getOrDefault(emptyList())
    fun setKeywords(ctx: Context, k: List<String>) =
        of(ctx).edit().putString(KEYWORDS, org.json.JSONArray(k.map { it.trim() }.filter { it.isNotEmpty() }.distinct()).toString()).apply()
    /** An agent's summary at the top of the news; off unless switched on, as it sends the stories to the agent. */
    fun summary(ctx: Context) = of(ctx).getBoolean(SUMMARY, false)
    fun setSummary(ctx: Context, on: Boolean) = of(ctx).edit().putBoolean(SUMMARY, on).apply()
    /** The agent that writes it, by its id in Etesian Messaging; empty: the user's main one. */
    fun summaryAgent(ctx: Context) = of(ctx).getString(SUMMARY_AGENT, "").orEmpty()
    fun setSummaryAgent(ctx: Context, id: String) = of(ctx).edit().putString(SUMMARY_AGENT, id).apply()
    /** The hour a summary is made each day (0 to 23), or -1: only when asked. */
    fun summaryHour(ctx: Context) = of(ctx).getInt(SUMMARY_HOUR, -1).takeIf { it in 0..23 } ?: -1
    fun setSummaryHour(ctx: Context, hour: Int) = of(ctx).edit().putInt(SUMMARY_HOUR, hour).apply()
    /** On a desktop: a news pane per source (Google News, Yahoo News, Feeds) rather than per category. */
    fun panesBySource(ctx: Context) = of(ctx).getBoolean(PANES_BY_SOURCE, false)
    /** The widths (dp) the user dragged desktop panes to, by pane. */
    fun paneWidths(ctx: Context): Map<String, Int> = runCatching {
        org.json.JSONObject(of(ctx).getString(PANE_WIDTHS, "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } }
    }.getOrDefault(emptyMap())
    fun setPaneWidth(ctx: Context, pane: String, dp: Int) = of(ctx).edit()
        .putString(PANE_WIDTHS, org.json.JSONObject(paneWidths(ctx) + (pane to dp)).toString()).apply()
    fun setReaderSize(ctx: Context, px: Int) = of(ctx).edit().putInt(READER_SIZE, px.coerceIn(14, 30)).apply()
}

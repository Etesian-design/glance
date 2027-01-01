package com.bompotis.etesian.glance.search

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import com.bompotis.etesian.glance.Prefs

/**
 * The query searched for in another app's own search: an icon per app, as in Sesame. An app is offered when it says it
 * can be searched: by Android's search request (YouTube, Gmail, the calendar...), as a map, as a store, or by an address of
 * its own that opens its search ([LINKS]). Which ones show, and in what order, is the user's (Settings → Search in apps).
 */
object InAppsSource : Source {
    override val kind = Kind.SEARCH_IN

    class App(val pkg: String, val name: String, val look: (String) -> Intent)

    /** Apps that take no search request but open their search at an address; used only where the app itself takes the address. */
    internal val LINKS = mapOf(
        "com.spotify.music" to "spotify:search:%s",
        "com.reddit.frontpage" to "https://www.reddit.com/search/?q=%s",
        "com.twitter.android" to "twitter://search?query=%s",
        "com.netflix.mediaclient" to "https://www.netflix.com/search?q=%s",
    )

    private const val KEEP_MS = 20_000L
    @Volatile private var kept: Pair<Long, List<App>>? = null

    /** Every app here that can be searched, by name. Asked of Android at most every [KEEP_MS]: each letter typed needs it. */
    fun installed(ctx: Context, fresh: Boolean = false): List<App> {
        val now = SystemClock.elapsedRealtime()
        kept?.takeIf { !fresh && now - it.first < KEEP_MS }?.let { return it.second }
        return find(ctx).also { kept = now to it }
    }

    private fun find(ctx: Context): List<App> {
        val pm = ctx.packageManager
        fun takers(i: Intent, flags: Int = 0) = pm.queryIntentActivities(i, flags).map { it.activityInfo }.filter { it.exported && it.permission == null }
        val out = LinkedHashMap<String, (String) -> Intent>()
        fun address(template: String, pkg: String): (String) -> Intent =
            { q -> Intent(Intent.ACTION_VIEW, Uri.parse(template.replace("%s", Uri.encode(q)))).setPackage(pkg) }
        LINKS.forEach { (pkg, link) -> if (takers(address(link, pkg)("x")).isNotEmpty()) out[pkg] = address(link, pkg) }
        takers(StoresSource.look("x")).forEach { a -> out.getOrPut(a.packageName) { { q -> StoresSource.look(q, a.packageName) } } }
        takers(Intent(Intent.ACTION_VIEW, Uri.parse(MAP.replace("%s", "x")))).forEach { a -> out.getOrPut(a.packageName) { address(MAP, a.packageName) } }
        // meant for other apps to ask: open to any request of its kind, or set up as a search screen
        val search = Intent(Intent.ACTION_SEARCH)
        (takers(search, PackageManager.MATCH_DEFAULT_ONLY) + takers(search, PackageManager.GET_META_DATA).filter { it.metaData?.containsKey(SEARCHABLE) == true }).forEach { a ->
            out.getOrPut(a.packageName) {
                // the identifier: to Android two searches that differ only in the words are the same, and the app would come back with its last one
                { q -> Intent(Intent.ACTION_SEARCH).setComponent(ComponentName(a.packageName, a.name)).putExtra(SearchManager.QUERY, q).setIdentifier(q) }
            }
        }
        // the user's own apps only, not parts of Android; Etesian Store's apps are results already
        // a browser hands the words on as a web search, which has a section already (and Chrome asks who should do it)
        val browsers = takers(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL).map { it.packageName }
        return (out - browsers.toSet() - ctx.packageName - StoresSource.ETESIAN).mapNotNull { (pkg, look) ->
            // named as its icon among the apps is
            val icon = pm.getLaunchIntentForPackage(pkg)?.let { pm.resolveActivity(it, 0) } ?: return@mapNotNull null
            App(pkg, icon.loadLabel(pm).toString(), look)
        }
            .sortedBy { it.name.lowercase() }
    }

    private const val MAP = "geo:0,0?q=%s"
    private const val SEARCHABLE = "android.app.searchable"

    /** In the user's order; one they have not placed comes after those, by name. */
    fun <T> ordered(all: List<T>, stored: List<String>, pkg: (T) -> String): List<T> =
        all.sortedBy { stored.indexOf(pkg(it)).let { i -> if (i < 0) Int.MAX_VALUE else i } }

    fun ordered(ctx: Context, fresh: Boolean = false) = ordered(installed(ctx, fresh), Prefs.inAppsOrder(ctx)) { it.pkg }
    fun chosen(ctx: Context) = ordered(ctx).filter { Prefs.inApp(ctx, it.pkg) }

    override fun available(ctx: Context) = Prefs.source(ctx, kind)

    override fun search(ctx: Context, query: String, limit: Int): List<Result> {
        val q = query.trim()
        return chosen(ctx).map { a ->
            Result(Kind.SEARCH_IN, a.name, pkg = a.pkg, score = 1, open = Open.intent(ctx, a.look(q)), key = "in:${a.pkg}", about = mapOf("query" to q))
        }
    }
}

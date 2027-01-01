package com.bompotis.etesian.glance.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bompotis.etesian.glance.Prefs

/**
 * Apps to install (Settings → What search looks through). Etesian Store says what it has for a query, so its apps are
 * results; the others let no app search them, and are searched in their own screen ([InAppsSource]). Any store that takes
 * "market://search" is one: Play Store, F-Droid, Aurora...
 */
object StoresSource : Source {
    override val kind = Kind.STORE
    const val ETESIAN = "com.bompotis.etesian.store"
    private const val AUTHORITY = "$ETESIAN.search"
    /** One letter finds half a catalogue. */
    private const val MIN_LETTERS = 2

    /** A store on the phone. [answers]: it gives its results, not only a place to search. */
    data class Store(val pkg: String, val name: String, val answers: Boolean)

    fun installed(ctx: Context): List<Store> {
        val pm = ctx.packageManager
        fun name(p: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
        val own = pm.resolveContentProvider(AUTHORITY, 0)?.takeIf { it.packageName == ETESIAN && it.enabled }?.let { Store(ETESIAN, name(ETESIAN), true) }
        val others = pm.queryIntentActivities(look("x"), 0).map { it.activityInfo.packageName }.distinct().filter { it != ETESIAN && it != ctx.packageName }
        return listOfNotNull(own) + others.map { Store(it, name(it), false) }.sortedBy { it.name.lowercase() }
    }

    override fun available(ctx: Context) = installed(ctx).any { it.answers && Prefs.store(ctx, it.pkg) }

    /** A search in a store's own screen. */
    fun look(query: String, pkg: String? = null): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(query))).setPackage(pkg)

    override fun search(ctx: Context, query: String, limit: Int): List<Result> {
        val q = query.trim()
        return if (q.length < MIN_LETTERS) emptyList() else runCatching { ask(ctx, q, limit) }.getOrDefault(emptyList())
    }

    private fun ask(ctx: Context, q: String, limit: Int): List<Result> {
        val uri = Uri.Builder().scheme("content").authority(AUTHORITY).path("apps")
            .appendQueryParameter("q", q).appendQueryParameter("limit", "$limit").build()
        return ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            fun at(n: String) = c.getColumnIndex(n).let { if (it < 0) "" else c.getString(it).orEmpty() }
            buildList { while (c.moveToNext()) add(at("package").let { p -> result(q, p, at("name"), at("summary"), at("website"), Open.intent(ctx, page(p))) }) }
        }.orEmpty()
    }

    /** An app's page in the Store, with its Install button. */
    private fun page(app: String) = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$app")).setPackage(ETESIAN)

    /** One app of the Store's. By its name it scores as an installed one does; found by its description, below those. */
    fun result(q: String, pkg: String, name: String, summary: String, website: String, open: Intent) =
        Result(Kind.STORE, name, summary.trim().replace(Regex("\\s+"), " "), pkg = ETESIAN, score = maxOf(Match.score(q, name), 2),
            open = open, key = "store:$ETESIAN:$pkg", about = mapOf("app" to pkg, "website" to website))
}

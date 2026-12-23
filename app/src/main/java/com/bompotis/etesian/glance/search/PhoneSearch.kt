package com.bompotis.etesian.glance.search

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * Glance's search of the phone for the assistant in Etesian Messaging: its search_phone tool (Messaging's
 * docs/search-phone-contract.md). What is searched is what Glance's own search shows the user and no more: the same
 * sources ([Searcher]), each only while it is switched on in Settings and allowed. Left out: text messages and earlier
 * chats (Messaging has both itself, and searches them without Glance), and the web and Ask rows (not things found).
 * The parts here need no phone (tests use them); [PhoneSearchProvider] is the door.
 */
object PhoneSearch {
    const val AUTHORITY = "com.bompotis.etesian.glance.search.phone"
    /** Signature: apps signed as this Glance is. Glance declares it. */
    const val PERMISSION = "com.bompotis.etesian.glance.permission.SEARCH_PHONE"
    const val ACTION_OPEN = "com.bompotis.etesian.glance.OPEN_PHONE_RESULT"
    const val EXTRA_REF = "ref"
    val COLUMNS = arrayOf("ref", "kind", "title", "detail", "time")
    const val DEFAULT_LIMIT = 20
    const val MAX_LIMIT = 50

    /** The sections another app may ask for, by the contract's plain names. */
    val KINDS = linkedMapOf("apps" to Kind.APP, "shortcuts" to Kind.SHORTCUT, "contacts" to Kind.CONTACT,
        "notifications" to Kind.NOTIFICATION, "settings" to Kind.SETTING, "files" to Kind.FILE, "news" to Kind.NEWS)

    /**
     * The kinds to search for the `kinds` parameter: all of [KINDS] when it is empty; else those it names. Names
     * Glance does not offer here (`messages`, `chats`, anything unknown) are dropped, so asking only for those
     * searches nothing.
     */
    fun kinds(param: String?): Set<Kind> {
        val asked = param.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return if (asked.isEmpty()) KINDS.values.toSet() else asked.mapNotNull { KINDS[it] }.toSet()
    }

    fun limit(param: String?) = (param?.trim()?.toIntOrNull() ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)

    /** A result's kind by its plain name. */
    fun kindName(k: Kind) = KINDS.entries.firstOrNull { it.value == k }?.key ?: k.name.lowercase()

    /** Only what may leave: results of the offered kinds, whatever a source returned. */
    fun offered(results: List<Result>, kinds: Set<Kind>): List<Result> = results.filter { it.kind in kinds && it.kind in KINDS.values }

    /**
     * What each ref opens. A ref says nothing by itself (a random word and a number) and is promised until the next
     * search; the last [KEEP] are kept, so a chat can still open what it found a little earlier.
     */
    class Refs(private val word: () -> String = { java.util.UUID.randomUUID().toString().substring(0, 8) }) {
        private val kept = LinkedHashMap<String, Intent>()
        private var n = 0

        @Synchronized fun remember(r: Result): String {
            val ref = "${word()}-${++n}"
            kept[ref] = r.open
            while (kept.size > KEEP) kept.remove(kept.keys.first())
            return ref
        }

        @Synchronized fun get(ref: String?): Intent? = kept[ref]

        companion object { const val KEEP = 200 }
    }

    /** The rows for [results], best first, each remembered in [refs]. Nothing of a result leaves but these columns. */
    fun rows(results: List<Result>, refs: Refs, limit: Int): List<Array<Any?>> =
        results.take(limit).map { r -> arrayOf(refs.remember(r), kindName(r.kind), r.title, r.subtitle, r.time) }

    val refs = Refs()

    /** The intent of Glance's opener for [ref], as a URI: the asking app starts it (it is the one in front). */
    fun openUri(pkg: String, ref: String) = "intent:#Intent;action=$ACTION_OPEN;package=$pkg;S.$EXTRA_REF=$ref;end"
}

/**
 * The door to [PhoneSearch]: `available`, a search, and `open_result`. Only apps holding [PhoneSearch.PERMISSION]
 * (signature) get in; the manifest guards the provider, and a call is checked again here, as calls pass no read or
 * write check of their own.
 */
class PhoneSearchProvider : ContentProvider() {
    override fun onCreate() = true

    private fun enforce() { context!!.enforceCallingOrSelfPermission(PhoneSearch.PERMISSION, "Glance's search of the phone") }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        enforce()
        val ctx = context!!.applicationContext
        if (uri.pathSegments != listOf("search")) throw IllegalArgumentException("Unknown URI $uri")
        val out = MatrixCursor(PhoneSearch.COLUMNS)
        val q = uri.getQueryParameter("q")?.trim().orEmpty()
        val kinds = PhoneSearch.kinds(uri.getQueryParameter("kinds"))
        if (q.isEmpty() || kinds.isEmpty()) return out
        val limit = PhoneSearch.limit(uri.getQueryParameter("limit"))
        // as Glance itself: its own permissions and switches decide what is searched, not the asking app's
        val id = clearCallingIdentity()
        try {
            val sources = Searcher.all.filter { it.kind in kinds }
            val found = PhoneSearch.offered(Searcher.search(ctx, q, sources, perSection = 8).flatMap { it.results }, kinds)
            PhoneSearch.rows(found, PhoneSearch.refs, limit).forEach { out.addRow(it) }
        } finally { restoreCallingIdentity(id) }
        return out
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        enforce()
        val out = Bundle()
        when (method) {
            "available" -> out.putBoolean("available", true)
            // Android lets only the app in front start a screen: Glance names its opener, the asking app starts it
            "open_result" -> {
                val known = PhoneSearch.refs.get(arg) != null
                out.putBoolean("opened", known)
                if (known) out.putString("open", PhoneSearch.openUri(context!!.packageName, arg!!))
            }
            else -> return null
        }
        return out
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
}

/**
 * Opens a result the assistant found ([PhoneSearch.refs]), for the app that asked: it starts this with the ref (after
 * its user said yes), and Glance opens the result as its own search would ([Open]). Only holders of
 * [PhoneSearch.PERMISSION] may start it.
 */
class PhoneOpen : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { PhoneSearch.refs.get(intent.getStringExtra(PhoneSearch.EXTRA_REF))?.let { startActivity(it) } }
            .onFailure { Log.w("GlancePhoneOpen", "open", it) }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

package com.bompotis.etesian.glance.search

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * When the user has to allow it first. In Etesian Messaging the user decides what Glance may search and ask
 * (Messaging's docs/access.md). An answer says so in its extras: "access" is "ask", "access_text" the words for a row
 * and "access_question" Messaging's own question. Glance shows that row under what was found and starts the question
 * only when it is tapped; the search runs again when Glance is back in front ([com.bompotis.etesian.glance.MainActivity]).
 * A Messaging that knows none of this gives no such extras, and nothing changes.
 */
object Permit {
    private const val TAG = "GlancePermit"
    const val ACCESS = "access"
    const val TEXT = "access_text"
    const val QUESTION = "access_question"

    /** What came back for a query: its rows and what was said along with them. */
    class Answer(val rows: List<Map<String, Any?>>, val extras: Map<String, Any?> = emptyMap())

    /**
     * The row that asks, or null when nothing is to be asked. [open] makes what its tap does: the question itself can
     * not travel with a result (the launcher gets results as text) and holds only for a while, so the tap fetches it anew.
     */
    fun row(kind: Kind, pkg: String, extras: Map<String, Any?>, open: (Kind) -> Intent?): Result? {
        if (extras[ACCESS] != "ask" || extras[QUESTION] == null) return null
        val text = (extras[TEXT] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Result(kind, text, pkg = pkg, score = 1, open = open(kind) ?: return null, key = "access:${kind.name}", asks = true)
    }

    // ---- the real phone ----

    /** What a [Bundle] says about access; nothing when it cannot be read. */
    fun extras(b: Bundle?): Map<String, Any?> = runCatching {
        @Suppress("DEPRECATION")
        listOf(ACCESS, TEXT, QUESTION).mapNotNull { k -> b?.get(k)?.let { k to it } }.toMap()
    }.getOrElse { Log.d(TAG, "extras: $it"); emptyMap() }

    /**
     * Messaging's question about [query] in the section [kind], as it stands now; null when there is none any more (it
     * was allowed meanwhile). Asks Messaging, so off the main thread. Only a question that is Messaging's own.
     */
    fun question(ctx: Context, kind: Kind, query: String): PendingIntent? = runCatching {
        val (p, extras) = when (kind) {
            Kind.MESSAGE -> Messaging.phone(ctx).let { m ->
                val p = Messaging.pick(m.providers(), m.defaultSmsApp()) ?: return null
                p to m.search(p.authority, query, 1)?.extras
            }
            Kind.CHAT, Kind.ASK -> Assistant.phone(ctx).let { a ->
                val p = Assistant.provider(a) ?: return null
                p to if (kind == Kind.CHAT) a.chats(p.authority, query, 1)?.extras else a.call(p.authority, "enabled", null, emptyMap())
            }
            else -> return null
        }
        (extras?.takeIf { it[ACCESS] == "ask" }?.get(QUESTION) as? PendingIntent)?.takeIf { it.creatorPackage == p.pkg }
    }.onFailure { Log.d(TAG, "question: $it") }.getOrNull()
}

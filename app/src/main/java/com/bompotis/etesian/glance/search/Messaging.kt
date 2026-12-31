package com.bompotis.etesian.glance.search

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.util.Log

/**
 * Text messages (and the chats Messaging keeps) through Etesian Messaging's search API, so Glance needs no SMS
 * permission of its own. Messaging defines the signature permission [PERMISSION]: Glance holds it when both are signed
 * with one key (the Etesian app key, or the ROM's). Messaging's id is com.bompotis.etesian.messaging as its own app
 * and com.android.messaging in the ROM; its provider's authority is that id and ".search", so the provider is looked
 * for under both names ([AUTHORITIES]) and nothing else is ever asked. Without Messaging there are no message results.
 */
object Messaging {
    private const val TAG = "GlanceMessaging"
    const val PERMISSION = "com.bompotis.etesian.permission.SEARCH_MESSAGES"
    val AUTHORITIES = listOf("com.bompotis.etesian.messaging.search", "com.android.messaging.search")

    /** An installed Messaging that offers the API; [trusted]: signed as Glance is, or part of the system. */
    data class Provider(val authority: String, val pkg: String, val trusted: Boolean)

    /** One row of the API's /search, by column name. */
    class Hit(val name: String, val address: String, val snippet: String, val timestamp: Long, val open: String,
              /** What Messaging does with the message itself when asked ([open]'s `what`): "copy,share,delete", or nothing. */
              val can: String = "")

    /** The phone, as far as this needs it (tests give their own). */
    interface Phone {
        fun providers(): List<Provider>
        fun defaultSmsApp(): String?
        /** [authority]'s answer to /search, null when it gave none; SecurityException when Glance is not allowed. */
        fun search(authority: String, query: String, limit: Int): Permit.Answer?
    }

    /** The Messaging to ask: only a trusted one; the phone's SMS app when two are installed. */
    fun pick(providers: List<Provider>, defaultSmsApp: String?): Provider? {
        val trusted = providers.filter { it.trusted }
        return trusted.firstOrNull { it.pkg == defaultSmsApp } ?: trusted.firstOrNull()
    }

    /** A row as the API documents it; one without a way to open it is left out. */
    fun hit(row: Map<String, Any?>): Hit? {
        val open = row["open"] as? String ?: return null
        if (open.isBlank()) return null
        return Hit((row["name"] as? String).orEmpty(), (row["address"] as? String).orEmpty(),
            (row["snippet"] as? String).orEmpty(), (row["timestamp"] as? Number)?.toLong() ?: 0L, open, (row["can"] as? String).orEmpty())
    }

    /**
     * The messages for [query], newest first as Messaging gives them. Nothing when there is no Messaging, when it does
     * not let Glance in (another key signed it), or when it fails. [open] makes what a tap does from a row's "open".
     * When the user has to allow some of it first (encrypted chats), the row that asks comes last ([Permit], [ask]).
     */
    fun results(phone: Phone, query: String, limit: Int, ask: (Kind) -> Intent? = { null },
                open: (uri: String, pkg: String) -> Intent?): List<Result> {
        if (query.trim().length < 2) return emptyList()
        val p = runCatching { pick(phone.providers(), phone.defaultSmsApp()) }.getOrNull() ?: return emptyList()
        val answer = try {
            phone.search(p.authority, query.trim(), limit)
        } catch (e: SecurityException) {
            Log.d(TAG, "not allowed to search ${p.pkg}")
            null
        } catch (e: RuntimeException) {
            Log.d(TAG, "search failed: $e")
            null
        } ?: return emptyList()
        return answer.rows.mapNotNull { row ->
            val h = hit(row) ?: return@mapNotNull null
            val who = h.name.ifBlank { h.address }
            Result(Kind.MESSAGE, who, h.snippet, pkg = p.pkg, time = h.timestamp, score = Match.CONTAINS,
                open = open(h.open, p.pkg) ?: return@mapNotNull null, key = "msg:$who:${h.snippet.take(60)}",
                about = mapOf("row" to h.open, "address" to h.address, "can" to h.can))
        }.take(limit) + listOfNotNull(Permit.row(Kind.MESSAGE, p.pkg, answer.extras, ask))
    }

    // ---- the real phone ----

    /** Whether messages can be searched: a trusted Messaging is installed and lets Glance in. */
    fun available(ctx: Context): Boolean =
        ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED &&
            runCatching { phone(ctx).let { pick(it.providers(), it.defaultSmsApp()) } }.getOrNull() != null

    fun phone(ctx: Context): Phone = object : Phone {
        override fun providers() = providers(ctx, AUTHORITIES)

        override fun defaultSmsApp(): String? = runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()

        override fun search(authority: String, query: String, limit: Int): Permit.Answer? {
            val uri = Uri.Builder().scheme("content").authority(authority).appendPath("search")
                .appendQueryParameter("q", query).appendQueryParameter("limit", limit.toString()).build()
            return ctx.contentResolver.query(uri, null, null, null, null)?.use { answer(it) }
        }
    }

    /** The Messaging apps that offer one of [authorities] (its search, its agents API), with whether each is trusted. */
    fun providers(ctx: Context, authorities: List<String>): List<Provider> = authorities.mapNotNull { authority ->
        val info = ctx.packageManager.resolveContentProvider(authority, 0) ?: return@mapNotNull null
        val system = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        Provider(authority, info.packageName, system ||
            ctx.packageManager.checkSignatures(ctx.packageName, info.packageName) == PackageManager.SIGNATURE_MATCH)
    }

    /** All a cursor gives. */
    fun answer(c: android.database.Cursor) = Permit.Answer(rows(c), Permit.extras(runCatching { c.extras }.getOrNull()))

    /** A cursor's rows by column name: whole numbers as Long, the rest as text. */
    fun rows(c: android.database.Cursor): List<Map<String, Any?>> = buildList {
        while (c.moveToNext()) add(HashMap<String, Any?>().apply {
            for (i in 0 until c.columnCount) put(c.getColumnName(i),
                if (c.getType(i) == android.database.Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i))
        })
    }

    /**
     * What a tap on a result does: the row's intent, kept to Messaging's own package whatever the row says, started
     * through [Open] (as Glance, which holds the permission; the launcher opens Glance's results that way too).
     */
    fun open(ctx: Context, uri: String, pkg: String, what: String? = null): Intent? = runCatching {
        val target = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        target.component = null
        target.selector = null
        // something to do with the message: Messaging does it, after its own question where that is needed; "": its conversation, to write in
        if (what != null) { if (what.isEmpty()) target.removeExtra("message_id") else target.putExtra("do", what) }
        Open.intent(ctx, target.setPackage(pkg))
    }.getOrNull()
}

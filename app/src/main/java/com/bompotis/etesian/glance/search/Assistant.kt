package com.bompotis.etesian.glance.search

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony
import android.util.Log
import java.io.IOException
import java.io.InputStream

/**
 * The AI assistant, which lives in Etesian Messaging: Glance keeps no backend, key or chat of its own and asks through
 * Messaging's agents API (Messaging's docs/agents-api.md). Messaging defines the signature permission [PERMISSION]:
 * Glance holds it when both are signed with one key (the Etesian app key, or the ROM's). Messaging is found as for
 * message search ([Messaging]): its provider's authority is its application id and ".agents", looked for under both
 * of its ids ([AUTHORITIES]), and only a trusted one is asked. Without Messaging there is no assistant: no Ask row,
 * no chats in search, nothing sent anywhere.
 */
object Assistant {
    private const val TAG = "GlanceAssistant"
    const val PERMISSION = "com.bompotis.etesian.permission.AGENTS"
    val AUTHORITIES = listOf("com.bompotis.etesian.messaging.agents", "com.android.messaging.agents")
    const val ACTION_CHAT = "com.bompotis.etesian.messaging.AI_CHAT"
    const val ACTION_SETTINGS = "com.bompotis.etesian.messaging.AI_SETTINGS"

    /** The assistant as set up in Messaging: its default backend, by name. [onPhone]: a model run on the phone itself. */
    data class Enabled(val pkg: String, val backend: String, val label: String, val model: String, val onPhone: Boolean)

    /** One answer being read: [cancel] stops it from any thread (Messaging drops its request to the model). */
    class Asking {
        @Volatile var cancelled = false
            private set
        @Volatile internal var stop: (() -> Unit)? = null
        fun cancel() { cancelled = true; stop?.let { s -> runCatching { s() } } }
    }

    /** The phone, as far as this needs it (tests give their own). Values cross as plain maps, by the API's names. */
    interface Phone {
        fun providers(): List<Messaging.Provider>
        fun defaultSmsApp(): String?
        /** A call of the API; null when Messaging gave nothing. SecurityException when Glance is not allowed. */
        fun call(authority: String, method: String, arg: String?, extras: Map<String, String>): Map<String, Any?>?
        /** The answer to /chats/search, null when it gave none. */
        fun chats(authority: String, query: String, limit: Int): Permit.Answer?
        /** An answer's stream, opened for reading. */
        fun stream(uri: String): InputStream
    }

    /** The Messaging to ask: only a trusted one; the phone's SMS app when two are installed. */
    fun provider(phone: Phone): Messaging.Provider? = runCatching { Messaging.pick(phone.providers(), phone.defaultSmsApp()) }.getOrNull()

    private fun call(phone: Phone, p: Messaging.Provider, method: String, arg: String? = null, extras: Map<String, String> = emptyMap()) = try {
        phone.call(p.authority, method, arg, extras)
    } catch (e: SecurityException) {
        Log.d(TAG, "not allowed to ask ${p.pkg}"); null
    } catch (e: RuntimeException) {
        Log.d(TAG, "$method failed: $e"); null
    }

    /** The assistant, when Messaging is there and a backend is set up in it; else null. */
    fun enabled(phone: Phone): Enabled? {
        val p = provider(phone) ?: return null
        return enabled(p, call(phone, p, "enabled") ?: return null)
    }

    private fun enabled(p: Messaging.Provider, r: Map<String, Any?>): Enabled? {
        if (r["enabled"] != true) return null
        val label = (r["backend_label"] as? String).orEmpty().ifBlank { "the assistant" }
        return Enabled(p.pkg, (r["backend"] as? String).orEmpty(), label, (r["model"] as? String).orEmpty(), r["on_phone"] == true)
    }

    /**
     * Whether the assistant can be asked now: [on] when it can; [permit], the row that asks, when the user has to allow it
     * first ([Permit]); [denied] when the user does not let Glance ask. None of them: no assistant is set up.
     */
    class Ready(val on: Enabled? = null, val permit: Result? = null, val denied: Boolean = false) {
        /** Something to offer the user. */
        val offered get() = on != null || permit != null
    }

    fun ready(phone: Phone, ask: (Kind) -> Intent?): Ready {
        val p = provider(phone) ?: return Ready()
        val r = call(phone, p, "enabled") ?: return Ready()
        return Ready(enabled(p, r), Permit.row(Kind.ASK, p.pkg, r, ask), r[Permit.ACCESS] == "denied")
    }

    /** The Ask row for [query]; or, when the user has to allow the assistant first, the row that asks ([Permit], [ask]). */
    fun askRow(phone: Phone, query: String, ask: (Kind) -> Intent?, open: (Enabled) -> Intent): Result? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val p = provider(phone) ?: return null
        val r = call(phone, p, "enabled") ?: return null
        val e = enabled(p, r) ?: return Permit.row(Kind.ASK, p.pkg, r, ask)
        return Result(Kind.ASK, "Ask ${e.label}", "“$q”", pkg = e.pkg, score = 1, open = open(e), key = "ask:$q")
    }

    /**
     * One answer to [question], streamed: [onText] gets each piece on this thread; returns the whole answer. The model
     * gets the one question, and Messaging keeps nothing. Throws an IOException whose message says why, in words for a
     * person. Stops quietly (returning what came) once [asking] is cancelled. [by]: this backend and model, else the
     * default at that moment.
     */
    fun answer(phone: Phone, question: String, asking: Asking = Asking(), by: Enabled? = null, onText: (String) -> Unit = {}): String {
        val p = provider(phone) ?: throw IOException("Etesian Messaging is not installed")
        val extras = mapOf("text" to question, "backend" to by?.backend.orEmpty(), "model" to by?.model.orEmpty()).filterValues { it.isNotEmpty() }
        val a = call(phone, p, "answer", extras = extras) ?: throw IOException("Etesian Messaging did not answer")
        (a["error"] as? String)?.let { throw IOException(it) }
        val request = a["request"] as? String
        val stream = (a["stream"] as? String)?.takeIf { it.startsWith("content://${p.authority}/") } ?: throw IOException("Etesian Messaging did not answer")
        asking.stop = { call(phone, p, "cancel", request) }
        if (asking.cancelled) { asking.stop?.invoke(); return "" }
        val out = StringBuilder()
        try {
            phone.stream(stream).reader(Charsets.UTF_8).use { r ->
                val buf = CharArray(1024)
                while (!asking.cancelled) {
                    val n = r.read(buf); if (n < 0) break
                    val piece = String(buf, 0, n); out.append(piece)
                    if (!asking.cancelled) onText(piece)
                }
            }
        } catch (e: IOException) {
            // the reason Messaging gave when it closed the pipe, without the words Android puts before it
            if (!asking.cancelled) throw IOException(e.message?.removePrefix("Remote error: ")?.takeIf { it.isNotBlank() } ?: "The answer stopped")
        } catch (e: RuntimeException) {
            if (!asking.cancelled) throw IOException("The answer could not be read")
        } finally { asking.stop = null }
        return out.toString()
    }

    /** Keeps a finished [question] and [answer] as a chat in Messaging; the intent URI that opens it, or null. */
    fun save(phone: Phone, question: String, answer: String, backend: String, model: String): Pair<String, String>? {
        val p = provider(phone) ?: return null
        val r = call(phone, p, "save", extras = mapOf("question" to question, "answer" to answer, "backend" to backend, "model" to model)) ?: return null
        val open = (r["open"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        return open to p.pkg
    }

    /**
     * Earlier chats that hold [query], as Messaging gives them (the chat changed last first). [open] makes what a tap
     * does from a row's "open": the chat, at the message that matched. When the user has to allow it first, the row that
     * asks ([Permit], [ask]).
     */
    fun chats(phone: Phone, query: String, limit: Int, ask: (Kind) -> Intent? = { null }, open: (uri: String, pkg: String) -> Intent?): List<Result> {
        val q = query.trim()
        if (q.length < 3) return emptyList()
        val p = provider(phone) ?: return emptyList()
        val answer = try { phone.chats(p.authority, q, limit) } catch (e: SecurityException) { null } catch (e: RuntimeException) { Log.d(TAG, "chats failed: $e"); null }
            ?: return emptyList()
        return answer.rows.mapNotNull { row ->
            val uri = (row["open"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = (row["title"] as? String).orEmpty()
            Result(Kind.CHAT, title, (row["snippet"] as? String).orEmpty().replace("**", ""), pkg = p.pkg,
                time = (row["updated"] as? Number)?.toLong() ?: 0L, score = maxOf(Match.score(q, title), Match.CONTAINS),
                open = open(uri, p.pkg) ?: return@mapNotNull null, key = "chat:${row["chat"]}")
        }.take(limit) + listOfNotNull(Permit.row(Kind.CHAT, p.pkg, answer.extras, ask))
    }

    /** Messaging's chat screen with [prompt] sent at once as a new chat (the Ask row tapped before any answer). */
    fun askIntent(pkg: String, prompt: String, backend: String): Intent =
        Intent(ACTION_CHAT).setPackage(pkg).putExtra("prompt", prompt).apply { if (backend.isNotEmpty()) putExtra("backend", backend) }

    /** Messaging's "AI assistants" settings: the backends, their keys, the models. */
    fun settingsIntent(pkg: String): Intent = Intent(ACTION_SETTINGS).setPackage(pkg)

    // ---- the real phone ----

    /** Whether there is an assistant to ask: a trusted Messaging with the agents API that lets Glance in. */
    fun available(ctx: Context): Boolean = pkg(ctx) != null

    /** That Messaging's package, or null. */
    fun pkg(ctx: Context): String? =
        if (ctx.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) null else provider(phone(ctx))?.pkg

    fun phone(ctx: Context): Phone = object : Phone {
        override fun providers() = Messaging.providers(ctx, AUTHORITIES)
        override fun defaultSmsApp(): String? = runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()

        override fun call(authority: String, method: String, arg: String?, extras: Map<String, String>): Map<String, Any?>? {
            val b = Bundle().apply { extras.forEach { (k, v) -> putString(k, v) } }
            val r = ctx.contentResolver.call(authority, method, arg, b) ?: return null
            @Suppress("DEPRECATION")
            return r.keySet().associateWith { r.get(it) }
        }

        override fun chats(authority: String, query: String, limit: Int): Permit.Answer? {
            val uri = Uri.Builder().scheme("content").authority(authority).appendPath("chats").appendPath("search")
                .appendQueryParameter("q", query).appendQueryParameter("limit", limit.toString()).build()
            return ctx.contentResolver.query(uri, null, null, null, null)?.use { Messaging.answer(it) }
        }

        override fun stream(uri: String): InputStream =
            ctx.contentResolver.openInputStream(Uri.parse(uri)) ?: throw IOException("The answer could not be read")
    }
}

/** Earlier chats with the assistant whose messages hold what is typed (Settings → Chats in search); from 3 letters. */
object ChatsSource : Source {
    override val kind = Kind.CHAT
    override fun available(ctx: Context) = com.bompotis.etesian.glance.Prefs.chatsInSearch(ctx) && Assistant.available(ctx)
    override fun search(ctx: Context, query: String, limit: Int): List<Result> =
        Assistant.chats(Assistant.phone(ctx), query, limit, { Open.question(ctx, it, query.trim()) }) { uri, pkg -> Messaging.open(ctx, uri, pkg) }
}

/** "Ask Claude": the query as a new chat with Messaging's default backend; only once one is set up there. */
object AskSource : Source {
    override val kind = Kind.ASK
    override fun available(ctx: Context) = Assistant.available(ctx)
    override fun search(ctx: Context, query: String, limit: Int): List<Result> =
        listOfNotNull(Assistant.askRow(Assistant.phone(ctx), query, { Open.question(ctx, it, query.trim()) }) { e ->
            Open.intent(ctx, Assistant.askIntent(e.pkg, query.trim(), e.backend))
        })

    /** Ask as you type waits for a question: at least [WORDS] words, or one ending in "?". */
    const val WORDS = 3
    fun worthAsking(q: String): Boolean {
        val t = q.trim()
        return t.endsWith("?") && t.length > 1 || t.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } } >= WORDS
    }
}

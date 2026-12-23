package com.bompotis.etesian.glance.ai

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle

/**
 * The chats for another screen: Messaging shows them beside the texts (docs/ai-chats-contract.md). Glance keeps
 * everything (backends, keys, tools, models, the chats themselves) and runs every turn ([ChatEngine]); the other app
 * reads chats and messages here, and sends, stops and answers Allow/Deny through [call]. Keys leave Glance only through
 * the export for Messaging ([ChatExport]). Only apps holding the AI_CHATS permission get in (signature|preinstalled: apps
 * signed as Glance is, and the ROM's own).
 */
class ChatsProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.bompotis.etesian.glance.ai.chats"
        const val PERMISSION = "com.bompotis.etesian.glance.permission.AI_CHATS"
        val CHATS: Uri = Uri.parse("content://$AUTHORITY/chats")
        val BACKENDS: Uri = Uri.parse("content://$AUTHORITY/backends")
        fun chat(id: Long): Uri = Uri.withAppendedPath(CHATS, id.toString())

        private const val M_CHATS = 1
        private const val M_CHAT = 2
        private const val M_MESSAGES = 3
        private const val M_STATE = 4
        private const val M_BACKENDS = 5

        val CHAT_COLUMNS = arrayOf("_id", "title", "backend", "backend_label", "provider", "provider_name", "model",
            "last_text", "last_role", "updated", "unread", "busy")
        val MESSAGE_COLUMNS = arrayOf("_id", "kind", "text", "detail", "error", "created", "html")
        val STATE_COLUMNS = arrayOf("busy", "status", "pending")
        val BACKEND_COLUMNS = arrayOf("_id", "label", "provider", "provider_name", "model", "is_default")
    }

    private val matcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(AUTHORITY, "chats", M_CHATS)
        addURI(AUTHORITY, "chats/#", M_CHAT)
        addURI(AUTHORITY, "chats/#/messages", M_MESSAGES)
        addURI(AUTHORITY, "chats/#/state", M_STATE)
        addURI(AUTHORITY, "backends", M_BACKENDS)
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        // every change of a chat reaches whoever watches the chats (notifyForDescendants on CHATS sees them all)
        ChatEngine.onChange { id -> ctx.contentResolver.notifyChange(if (id > 0) chat(id) else CHATS, null) }
        return true
    }

    private fun config() = Ai.config(context!!)
    private fun store() = ChatStore.of(context!!)

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val ctx = context ?: return null
        val c: MatrixCursor = when (matcher.match(uri)) {
            M_CHATS, M_CHAT -> {
                val one = if (matcher.match(uri) == M_CHAT) uri.lastPathSegment!!.toLong() else 0L
                val config = config()
                MatrixCursor(CHAT_COLUMNS).apply {
                    store().summaries().filter { one == 0L || it.chat.id == one }.forEach { s ->
                        val b = config.backend(s.chat.backend)
                        val p = Providers.of(b?.provider ?: "")
                        addRow(arrayOf<Any?>(s.chat.id, s.chat.title, s.chat.backend, b?.label ?: p.name, b?.provider ?: "", p.name,
                            s.chat.model.ifEmpty { b?.model.orEmpty() }, ChatEngine.live(lastAnswerId(s.chat.id)) ?: s.last, s.lastRole,
                            s.chat.updated, if (s.unread) 1 else 0, if (ChatEngine.busy(s.chat.id)) 1 else 0))
                    }
                }
            }
            M_MESSAGES -> {
                val chat = uri.pathSegments[1].toLong()
                MatrixCursor(MESSAGE_COLUMNS).apply {
                    store().messages(chat).forEach { st -> ChatRows.row(st, ChatEngine.live(st.id))?.let { addRow(it) } }
                }
            }
            M_STATE -> {
                val chat = uri.pathSegments[1].toLong()
                MatrixCursor(STATE_COLUMNS).apply { addRow(arrayOf<Any?>(if (ChatEngine.busy(chat)) 1 else 0, ChatEngine.status(chat), ChatEngine.pending(chat))) }
            }
            M_BACKENDS -> {
                val config = config()
                val def = config.default()?.id
                MatrixCursor(BACKEND_COLUMNS).apply {
                    config.backends().forEach { b ->
                        addRow(arrayOf<Any?>(b.id, b.label, b.provider, Providers.of(b.provider).name, b.model, if (b.id == def) 1 else 0))
                    }
                }
            }
            else -> return null
        }
        c.setNotificationUri(ctx.contentResolver, if (matcher.match(uri) == M_BACKENDS) BACKENDS else CHATS)
        return c
    }

    /** The newest answer of a chat, to give the list its words while they stream. */
    private fun lastAnswerId(chat: Long): Long =
        if (!ChatEngine.busy(chat)) 0L else store().messages(chat).lastOrNull { it.message.role == Message.ASSISTANT }?.id ?: 0L

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val chat = arg?.toLongOrNull() ?: 0L
        val out = Bundle()
        when (method) {
            "enabled" -> out.putBoolean("enabled", config().backends().isNotEmpty())
            "send" -> {
                val id = ChatEngine.send(ctx, chat, extras?.getString("text").orEmpty(), extras?.getString("backend"), extras?.getString("model"))
                out.putLong("chat", id ?: 0L)
            }
            "stop" -> ChatEngine.stop(chat)
            "answer" -> ChatEngine.answer(chat, extras?.getBoolean("yes") == true)
            "delete" -> ChatEngine.delete(ctx, chat)
            "seen" -> { store().markSeen(chat); ctx.contentResolver.notifyChange(CHATS, null) }
            "set_backend" -> {
                val b = config().backend(extras?.getString("backend")) ?: return out.apply { putString("error", "No such backend") }
                ChatEngine.setBackend(ctx, chat, b.id, extras?.getString("model")?.ifEmpty { null } ?: b.model)
            }
            // the backend's models, from its server: slow; never asked on a main thread
            "models" -> {
                val b = config().backend(arg)?.let { config().withKey(it) } ?: return out.apply { putString("error", "No such backend") }
                runCatching { Client.models(b) }
                    .onSuccess { ms -> out.putStringArray("ids", ms.map { it.id }.toTypedArray()); out.putStringArray("names", ms.map { it.name }.toTypedArray()) }
                    .onFailure { out.putString("error", it.message ?: "The models could not be listed") }
            }
            // Once, for Etesian Messaging when the assistant moves there (ChatExport): the settings with their keys (the
            // chats are read through openFile). Keys leave Glance only here, and only to a caller holding AI_CHATS
            // (checked again: a call passes no read or write check of its own). Nothing is changed or deleted.
            ChatExport.CONFIG -> {
                ctx.enforceCallingPermission(PERMISSION, "Glance's AI settings")
                out.putString("config", ChatExport.config(config()))
            }
            else -> return null
        }
        return out
    }

    /**
     * The chats for Etesian Messaging's one-time import (`content://<authority>/export_chats`, read-only): one chat a
     * line ([ChatExport.chat]), oldest first, through a pipe: chats can be larger than a binder call carries. A reliable
     * pipe: the reader learns at the end whether every chat was written.
     */
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor {
        val ctx = context ?: throw java.io.FileNotFoundException()
        ctx.enforceCallingPermission(PERMISSION, "Glance's AI chats")
        if (uri.pathSegments != listOf(ChatExport.CHATS) || mode != "r") throw java.io.FileNotFoundException("No such file: $uri ($mode)")
        val pipe = android.os.ParcelFileDescriptor.createReliablePipe()
        val store = store()
        Thread({
            val end = pipe[1]
            runCatching {
                android.os.ParcelFileDescriptor.AutoCloseOutputStream(end).bufferedWriter(Charsets.UTF_8).use { w ->
                    store.chats(Int.MAX_VALUE).sortedBy { it.id }.forEach { c -> w.write(ChatExport.chat(c, store.messages(c.id))); w.write("\n") }
                }
            }.onFailure { runCatching { end.closeWithError(it.message ?: "The chats could not be written") } }
        }, "glance-chat-export").start()
        return pipe[0]
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/** The rows of [ChatsProvider] that need no phone (tests use them). */
object ChatRows {
    /** A tool step's arguments and result, as Glance's own chat shows them when the step is opened. */
    fun detail(args: String, result: String): String = "Given\n" + pretty(args) + "\n\nGave back\n" + pretty(result).take(4000)

    /**
     * A message as Messaging shows it (an answer also as simple HTML: [Markdown.html]) ([ChatsProvider.MESSAGE_COLUMNS]): the user's and the model's words (the text still being
     * written when [live]), a tool step as its line with what it was given and gave back; an answer that only
     * called tools is left out (its steps follow it).
     */
    fun row(st: Stored, live: String?): Array<Any?>? {
        val m = st.message
        val tool = ToolJson.of(m)
        return when {
            tool != null -> arrayOf(st.id, "tool", ToolJson.line(m).ifEmpty { tool.first.name }, detail(tool.first.arguments, m.content),
                if (tool.second) 1 else 0, st.created, "")
            m.role == Message.USER -> arrayOf(st.id, "user", m.content, "", 0, st.created, "")
            m.role == Message.ASSISTANT -> {
                val text = live ?: m.content
                if (text.isEmpty() && ToolJson.calls(m).isNotEmpty()) null else arrayOf(st.id, "assistant", text, "", 0, st.created, Markdown.html(text))
            }
            else -> null
        }
    }

    private fun pretty(s: String): String = runCatching {
        val t = s.trim()
        when { t.startsWith("{") -> org.json.JSONObject(t).toString(2); t.startsWith("[") -> org.json.JSONArray(t).toString(2); else -> s }
    }.getOrDefault(s)
}

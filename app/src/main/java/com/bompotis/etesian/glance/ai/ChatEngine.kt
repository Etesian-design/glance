package com.bompotis.etesian.glance.ai

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.bompotis.etesian.glance.R
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * The chats' turns, for every screen that shows them: Glance's own [ChatActivity] and, through [ChatsProvider],
 * Messaging's. A turn runs here, not in a screen, so it carries on while the screen changes and every screen
 * watching the chat sees the same answer stream in, the same tool steps and the same Allow/Deny question.
 *
 * Everything a [Watcher] hears comes on the main thread; [ChatsProvider] also tells other apps through content URIs.
 */
object ChatEngine {

    /** What a screen showing chats is told. */
    interface Watcher {
        /** A message was saved (the user's, a new answer, a tool step). */
        fun added(st: Stored) {}
        /** A message's text (streaming) or its tool calls changed. */
        fun changed(chat: Long, id: Long, text: String, extra: String?) {}
        fun removed(chat: Long, id: Long) {}
        /** The chat's turn started or ended, its status line or its Allow/Deny question changed. */
        fun state(chat: Long) {}
    }

    private class Turn(val call: Call) {
        @Volatile var status = ""
        @Volatile var pending: Pair<String, CompletableFuture<Boolean>>? = null
        /** The answer being written: its message id and text so far (saved to the store only now and then). */
        @Volatile var replyId = 0L
        val answer = StringBuilder()
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private val turns = ConcurrentHashMap<Long, Turn>()
    /** What the last turn of a chat left to say (an error, Stopped, tools dropped), until the next one. */
    private val lastStatus = ConcurrentHashMap<Long, String>()
    private val watchers = CopyOnWriteArraySet<Watcher>()
    /** Told (any thread) when a chat changes, with the chat (0: the list itself, a chat added or deleted). */
    private val changes = CopyOnWriteArraySet<(Long) -> Unit>()

    fun watch(w: Watcher) { watchers += w }
    fun unwatch(w: Watcher) { watchers -= w }
    internal fun onChange(f: (Long) -> Unit) { changes += f }

    private fun tell(chat: Long, f: (Watcher) -> Unit) {
        changes.forEach { runCatching { it(chat) } }
        main.post { watchers.forEach(f) }
    }

    fun busy(chat: Long) = turns.containsKey(chat)
    fun status(chat: Long): String = turns[chat]?.status?.takeIf { it.isNotEmpty() } ?: lastStatus[chat].orEmpty()
    /** The tool waiting for the user's yes, in words; null when none waits. */
    fun pending(chat: Long): String? = turns[chat]?.pending?.takeIf { !it.second.isDone }?.first
    /** The text of an answer still being written (the store has it only every second or so). */
    fun live(id: Long): String? = turns.values.firstOrNull { it.replyId == id }?.let { t -> synchronized(t.answer) { t.answer.toString() } }

    fun answer(chat: Long, yes: Boolean) {
        val t = turns[chat] ?: return
        t.pending?.second?.complete(yes)
        t.pending = null
        tell(chat) { it.state(chat) }
    }

    fun stop(chat: Long) {
        val t = turns[chat] ?: return
        t.call.cancel()
        t.pending?.second?.complete(false)
    }

    /**
     * Sends [text] to [chat] (0: a new chat, made now) with [backendId] and [model] (null: the chat's, else the default).
     * The chat and the user's message are saved before this returns; the answer comes on a worker. Returns the chat,
     * or null when there is nothing to send, no backend, or the chat is still answering.
     */
    fun send(ctx: Context, chat: Long, text: String, backendId: String? = null, model: String? = null): Long? {
        val app = ctx.applicationContext
        Local.init(app)
        val prompt = text.trim()
        if (prompt.isEmpty() || (chat > 0 && busy(chat))) return null
        val config = Ai.config(app)
        val store = ChatStore.of(app)
        val existing = if (chat > 0) store.chat(chat) ?: return null else null
        val b = (config.backend(backendId ?: existing?.backend) ?: config.default())?.let { config.withKey(it) } ?: return null
        val m = (model ?: existing?.model?.takeIf { existing.backend == b.id })?.ifEmpty { null } ?: b.model
        val id = existing?.id ?: store.create(prompt, b.id, m)
        if (existing != null && (existing.backend != b.id || existing.model != m)) store.setBackend(id, b.id, m)
        val c = Call()
        val turn = Turn(c)
        if (turns.putIfAbsent(id, turn) != null) return null
        lastStatus.remove(id)
        val history = store.messages(id).map { it.message } + Message(Message.USER, prompt)
        val userId = store.add(id, Message(Message.USER, prompt))
        tell(id) { it.added(Stored(userId, id, Message(Message.USER, prompt), System.currentTimeMillis())); it.state(id) }
        io.execute { run(app, id, b, m, turn, history) }
        return id
    }

    private fun run(app: Context, chat: Long, b: Backend, m: String, turn: Turn, history: List<Message>) {
        val store = ChatStore.of(app)
        val c = turn.call
        val notes = CopyOnWriteArrayList<String>()
        var savedAt = 0L
        var toldAt = 0L
        fun newReply() {
            synchronized(turn.answer) { turn.answer.setLength(0) }
            val rid = store.add(chat, Message(Message.ASSISTANT, ""))
            turn.replyId = rid
            tell(chat) { it.added(Stored(rid, chat, Message(Message.ASSISTANT, ""), System.currentTimeMillis())) }
        }
        newReply()
        val mcp = McpToolbox(if (b.tools) Ai.config(app).mcpReady() else emptyList())
        c.alsoCancel += { mcp.cancel() }
        val phone = PhoneTools(app, start = { i ->
            main.post {
                runCatching { app.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Toast.makeText(app, app.getString(R.string.ai_tool_no_app), Toast.LENGTH_SHORT).show() }
            }
        }, currentChat = { chat })
        val toolbox = Toolboxes(listOf(phone, mcp))
        val agent = Agent(b, m, toolbox, c, object : Agent.Listener {
            override fun text(piece: String) {
                val now = synchronized(turn.answer) { turn.answer.append(piece); turn.answer.toString() }
                val rid = turn.replyId
                val t = System.currentTimeMillis()
                if (t - savedAt > 1000) { store.setContent(rid, now); savedAt = t }
                if (t - toldAt < 80) return
                toldAt = t
                tell(chat) { it.changed(chat, rid, now, null) }
            }
            override fun answered(text: String, calls: List<ToolCall>) {
                val rid = turn.replyId; val extra = ToolJson.calls(calls)
                if (text.isEmpty() && calls.isEmpty()) { store.deleteMessage(rid); tell(chat) { it.removed(chat, rid) }; return }
                store.setContent(rid, text); store.setExtra(rid, extra)
                tell(chat) { it.changed(chat, rid, text, extra) }
            }
            override fun allow(call: ToolCall, line: String): Boolean {
                val f = CompletableFuture<Boolean>()
                c.alsoCancel += { f.complete(false) }
                if (c.cancelled) return false
                turn.pending = line to f
                tell(chat) { it.state(chat) }
                val yes = runCatching { f.get() }.getOrDefault(false)
                if (turn.pending?.second === f) turn.pending = null
                tell(chat) { it.state(chat) }
                return yes
            }
            override fun running(call: ToolCall, line: String) { turn.status = "$line…"; tell(chat) { it.state(chat) } }
            override fun result(call: ToolCall, line: String, result: ToolResult) {
                val tm = ToolJson.result(call, result, line)
                val tid = store.add(chat, tm)
                turn.status = ""
                tell(chat) { it.added(Stored(tid, chat, tm, System.currentTimeMillis())); it.state(chat) }
            }
            override fun nextAnswer() = newReply()
            override fun toolsDropped() { notes += app.getString(R.string.ai_tools_dropped) }
        })
        val result = runCatching { agent.run(history) }
        runCatching { toolbox.close() }
        mcp.failures.forEach { notes += app.getString(R.string.ai_mcp_failed, it) }
        // what was streamed before a failure or Stop stays; an empty answer goes
        val left = synchronized(turn.answer) { turn.answer.toString() }
        val lastId = turn.replyId
        val keep = store.messages(chat).firstOrNull { it.id == lastId }
        var gone = false
        if (keep != null && left.isEmpty() && keep.message.extra.isEmpty() && keep.message.content.isEmpty()) { store.deleteMessage(lastId); gone = true }
        else if (keep != null && keep.message.content.isEmpty() && left.isNotEmpty()) store.setContent(lastId, left)
        val said = (listOfNotNull(result.exceptionOrNull()?.message ?: if (c.cancelled) app.getString(R.string.ai_stopped) else null) + notes)
            .joinToString("\n")
        if (said.isNotEmpty()) lastStatus[chat] = said
        turn.pending?.second?.complete(false)
        turns.remove(chat)
        tell(chat) {
            if (gone) it.removed(chat, lastId) else if (left.isNotEmpty()) it.changed(chat, lastId, left, null)
            it.state(chat)
        }
    }

    /** Deletes a chat (its turn stopped first). */
    fun delete(ctx: Context, chat: Long) {
        stop(chat)
        ChatStore.of(ctx.applicationContext).delete(chat)
        lastStatus.remove(chat)
        tell(chat) { it.state(chat) }
    }

    /** The chat goes on with another backend and model. */
    fun setBackend(ctx: Context, chat: Long, backend: String, model: String) {
        ChatStore.of(ctx.applicationContext).setBackend(chat, backend, model)
        tell(chat) { it.state(chat) }
    }
}

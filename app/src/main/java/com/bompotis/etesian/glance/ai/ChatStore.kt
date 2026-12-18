package com.bompotis.etesian.glance.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** A conversation: its title is its first prompt. [backend] and [model] are what it talks to. */
data class Chat(val id: Long, val title: String, val backend: String, val model: String, val created: Long, val updated: Long)

/** A message as kept: [Message] with where it is. */
data class Stored(val id: Long, val chat: Long, val message: Message, val created: Long)

/** A chat found by search: the matching message and a piece of its text around the words. */
data class Hit(val chat: Chat, val messageId: Long, val snippet: String)

/**
 * The chats with the models, on the phone only (SQLite, chats.db): chats, their messages (role, text, and JSON for
 * what is not text: tool calls and results), and a full-text index (FTS4) over the messages for search. Older phones'
 * SQLite without the unicode61 tokenizer fall back to the simple one; without FTS at all, LIKE.
 */
class ChatStore private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "chats.db", null, 2) {
    companion object {
        @Volatile private var one: ChatStore? = null
        fun of(ctx: Context): ChatStore = one ?: synchronized(this) { one ?: ChatStore(ctx.applicationContext).also { one = it } }

        private const val TITLE_MAX = 80

        /** A chat's title from its first prompt: one line, trimmed, cut at a word. */
        fun title(prompt: String): String {
            val t = prompt.trim().replace(Regex("\\s+"), " ")
            if (t.length <= TITLE_MAX) return t
            val cut = t.substring(0, TITLE_MAX).substringBeforeLast(' ').ifEmpty { t.substring(0, TITLE_MAX) }
            return "$cut…"
        }

        /** An FTS MATCH for what was typed: each word as a prefix ("mar ka" → `"mar"* "ka"*`); null when nothing is left. */
        fun ftsQuery(q: String): String? {
            val words = q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            return if (words.isEmpty()) null else words.joinToString(" ") { "\"$it\"*" }
        }

        /** A short piece of [text] around the first of [q]'s words, for when the index gives none (LIKE). */
        fun snippet(text: String, q: String, around: Int = 60): String {
            val flat = text.replace(Regex("\\s+"), " ").trim()
            val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val at = words.map { flat.lowercase().indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
            val from = (at - around / 2).coerceAtLeast(0).let { s -> if (s == 0) 0 else flat.indexOf(' ', s).let { if (it in s until at) it + 1 else s } }
            val to = (from + around * 2).coerceAtMost(flat.length)
            return (if (from > 0) "…" else "") + flat.substring(from, to).trim() + (if (to < flat.length) "…" else "")
        }
    }

    private var fts = true

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE chats (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, backend TEXT NOT NULL, " +
            "model TEXT NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL, seen INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, chat INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, " +
            "role TEXT NOT NULL, content TEXT NOT NULL, extra TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX messages_chat ON messages(chat, id)")
        createIndex(db)
    }

    private fun createIndex(db: SQLiteDatabase) {
        val made = listOf("tokenize=unicode61", "").any { tok ->
            runCatching { db.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(content${if (tok.isEmpty()) "" else ", $tok"})") }.isSuccess
        }
        if (!made) return
        db.execSQL("CREATE TRIGGER messages_ai AFTER INSERT ON messages BEGIN INSERT INTO messages_fts(docid, content) VALUES (new.id, new.content); END")
        db.execSQL("CREATE TRIGGER messages_au AFTER UPDATE OF content ON messages BEGIN UPDATE messages_fts SET content = new.content WHERE docid = new.id; END")
        db.execSQL("CREATE TRIGGER messages_ad AFTER DELETE ON messages BEGIN DELETE FROM messages_fts WHERE docid = old.id; END")
    }

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onOpen(db: SQLiteDatabase) {
        fts = db.rawQuery("SELECT 1 FROM sqlite_master WHERE name = 'messages_fts'", null).use { it.moveToFirst() }
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // 2: what was read (Messaging's unread chats): what is there now counts as read
        if (old < 2) {
            db.execSQL("ALTER TABLE chats ADD COLUMN seen INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE chats SET seen = IFNULL((SELECT MAX(id) FROM messages m WHERE m.chat = chats.id), 0)")
        }
    }

    /** A chat for a list: its newest words (an answer's or the user's; tool steps skipped) and whether an answer came unread. */
    data class Summary(val chat: Chat, val last: String, val lastRole: String, val unread: Boolean)

    fun summaries(limit: Int = 200): List<Summary> = readableDatabase.rawQuery(
        "SELECT $chatCols, " +
            "(SELECT m.content FROM messages m WHERE m.chat = c.id AND m.role IN ('user','assistant') AND m.content <> '' ORDER BY m.id DESC LIMIT 1), " +
            "(SELECT m.role FROM messages m WHERE m.chat = c.id AND m.role IN ('user','assistant') AND m.content <> '' ORDER BY m.id DESC LIMIT 1), " +
            "EXISTS (SELECT 1 FROM messages m WHERE m.chat = c.id AND m.role = 'assistant' AND m.content <> '' AND m.id > c.seen) " +
            "FROM chats c ORDER BY c.updated DESC LIMIT $limit", null).use { c ->
        buildList { while (c.moveToNext()) add(Summary(chat(c), c.getString(6).orEmpty(), c.getString(7).orEmpty(), c.getInt(8) != 0)) }
    }

    /** Everything in the chat so far is read. */
    fun markSeen(chat: Long) {
        writableDatabase.execSQL("UPDATE chats SET seen = IFNULL((SELECT MAX(id) FROM messages m WHERE m.chat = chats.id), 0) WHERE id = ?",
            arrayOf<Any>(chat))
    }

    private fun chat(c: android.database.Cursor, at: Int = 0) =
        Chat(c.getLong(at), c.getString(at + 1), c.getString(at + 2), c.getString(at + 3), c.getLong(at + 4), c.getLong(at + 5))

    private val chatCols = "c.id, c.title, c.backend, c.model, c.created, c.updated"

    fun chats(limit: Int = 200): List<Chat> = readableDatabase.rawQuery(
        "SELECT $chatCols FROM chats c ORDER BY c.updated DESC LIMIT $limit", null).use { c ->
        buildList { while (c.moveToNext()) add(chat(c)) }
    }

    fun chat(id: Long): Chat? = readableDatabase.rawQuery("SELECT $chatCols FROM chats c WHERE c.id = ?", arrayOf(id.toString()))
        .use { if (it.moveToFirst()) chat(it) else null }

    fun messages(chat: Long): List<Stored> = readableDatabase.rawQuery(
        "SELECT id, chat, role, content, extra, created FROM messages WHERE chat = ? ORDER BY id", arrayOf(chat.toString())).use { c ->
        buildList { while (c.moveToNext()) add(Stored(c.getLong(0), c.getLong(1), Message(c.getString(2), c.getString(3), c.getString(4)), c.getLong(5))) }
    }

    /** A new chat, titled by its first prompt. */
    fun create(firstPrompt: String, backend: String, model: String, now: Long = System.currentTimeMillis()): Long =
        writableDatabase.insertOrThrow("chats", null, ContentValues().apply {
            put("title", title(firstPrompt)); put("backend", backend); put("model", model); put("created", now); put("updated", now)
        })

    fun add(chat: Long, m: Message, now: Long = System.currentTimeMillis()): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = db.insertOrThrow("messages", null, ContentValues().apply {
                put("chat", chat); put("role", m.role); put("content", m.content); put("extra", m.extra); put("created", now)
            })
            db.update("chats", ContentValues().apply { put("updated", now) }, "id = ?", arrayOf(chat.toString()))
            db.setTransactionSuccessful()
            return id
        } finally { db.endTransaction() }
    }

    /** A streamed answer as it grows (kept even if the app goes away mid-answer). */
    fun setContent(message: Long, content: String) {
        writableDatabase.update("messages", ContentValues().apply { put("content", content) }, "id = ?", arrayOf(message.toString()))
    }

    /** An answer's tool calls ([ToolJson]), once it is complete. */
    fun setExtra(message: Long, extra: String) {
        writableDatabase.update("messages", ContentValues().apply { put("extra", extra) }, "id = ?", arrayOf(message.toString()))
    }

    fun deleteMessage(message: Long) { writableDatabase.delete("messages", "id = ?", arrayOf(message.toString())) }

    fun setBackend(chat: Long, backend: String, model: String) {
        writableDatabase.update("chats", ContentValues().apply { put("backend", backend); put("model", model) }, "id = ?", arrayOf(chat.toString()))
    }

    fun delete(chat: Long) { writableDatabase.delete("chats", "id = ?", arrayOf(chat.toString())) }

    /** Chats whose messages or title hold every word of [q] (as word starts), newest first, one hit per chat. */
    fun search(q: String, limit: Int = 8): List<Hit> {
        val match = ftsQuery(q) ?: return emptyList()
        val db = readableDatabase
        val hits = LinkedHashMap<Long, Hit>()
        if (fts) runCatching {
            db.rawQuery("SELECT $chatCols, m.id, snippet(messages_fts, '', '', '…', -1, 10) FROM messages_fts " +
                "JOIN messages m ON m.id = messages_fts.docid JOIN chats c ON c.id = m.chat " +
                "WHERE messages_fts MATCH ? ORDER BY c.updated DESC, m.id LIMIT ${limit * 6}", arrayOf(match)).use { c ->
                while (c.moveToNext() && hits.size < limit) {
                    val ch = chat(c)
                    if (ch.id !in hits) hits[ch.id] = Hit(ch, c.getLong(6), c.getString(7).replace(Regex("\\s+"), " ").trim())
                }
            }
        }.onFailure { fts = false }
        if (!fts) {
            val words = q.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val where = words.joinToString(" AND ") { "m.content LIKE ? ESCAPE '\\'" }
            val args = words.map { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }.toTypedArray()
            db.rawQuery("SELECT $chatCols, m.id, m.content FROM messages m JOIN chats c ON c.id = m.chat WHERE $where " +
                "ORDER BY c.updated DESC, m.id LIMIT ${limit * 6}", args).use { c ->
                while (c.moveToNext() && hits.size < limit) {
                    val ch = chat(c)
                    if (ch.id !in hits) hits[ch.id] = Hit(ch, c.getLong(6), snippet(c.getString(7), q))
                }
            }
        }
        return hits.values.toList()
    }
}

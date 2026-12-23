package com.bompotis.etesian.glance.ai

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * What is left of the assistant in Glance: it lives in Etesian Messaging now, and this hands over, once, what Glance
 * kept while it was here (docs/ai-chats-contract.md): the AI settings with their keys, and the chats. So a user who
 * updates Glance before Messaging brought them over loses nothing. Read straight from where Glance kept them (the
 * preferences "glance_ai", the database chats.db); nothing is changed or deleted, and nothing new is ever written.
 * Only [ChatsProvider] calls this, for a caller that holds the AI_CHATS permission.
 */
object ChatExport {
    const val CONFIG = "export_config"
    const val CHATS = "export_chats"
    const val VERSION = 1

    /**
     * The backends (each with its key), the default one, and the MCP servers (each with its token), from the JSON
     * Glance kept them as ([backends], [mcp]: arrays without secrets); [key] and [token] give a secret by id. The
     * default is the one chosen, else the first, as it was in Glance.
     */
    fun config(backends: String, default: String?, mcp: String, key: (String) -> String, token: (String) -> String): String {
        val bs = array(backends); val ms = array(mcp)
        val ids = bs.map { it.optString("id") }
        return JSONObject().put("version", VERSION).put("default", default?.takeIf { it in ids } ?: ids.firstOrNull().orEmpty())
            .put("backends", JSONArray().apply {
                bs.forEach { b ->
                    val id = b.optString("id"); if (id.isEmpty()) return@forEach
                    put(JSONObject().put("id", id).put("provider", b.optString("provider")).put("label", b.optString("label"))
                        .put("base_url", b.optString("base_url")).put("model", b.optString("model"))
                        .put("system_prompt", b.optString("system_prompt")).put("tools", b.optBoolean("tools", true)).put("key", key(id)))
                }
            })
            .put("mcp_servers", JSONArray().apply {
                ms.forEach { m ->
                    val id = m.optString("id"); if (id.isEmpty()) return@forEach
                    put(JSONObject().put("id", id).put("label", m.optString("label")).put("url", m.optString("url"))
                        .put("enabled", m.optBoolean("enabled", true)).put("token", token(id)))
                }
            }).toString()
    }

    private fun array(json: String): List<JSONObject> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }.getOrDefault(emptyList())

    /** A message as Glance kept it. */
    class Msg(val role: String, val content: String, val extra: String, val created: Long)

    /** One chat with its messages, as one line of JSON (a line break in a text is escaped by JSON itself). */
    fun chat(id: Long, title: String, backend: String, model: String, created: Long, updated: Long, messages: List<Msg>): String =
        JSONObject().put("id", id).put("title", title).put("backend", backend).put("model", model).put("created", created).put("updated", updated)
            .put("messages", JSONArray().apply {
                messages.forEach { m -> put(JSONObject().put("role", m.role).put("content", m.content).put("extra", m.extra).put("created", m.created)) }
            }).toString()

    // ---- what Glance kept, on the phone ----

    fun config(ctx: Context): String {
        val p = ctx.getSharedPreferences("glance_ai", Context.MODE_PRIVATE)
        fun secret(name: String) = p.getString(name, null)?.let { Secrets.decrypt(it) }.orEmpty()
        return config(p.getString("backends", "[]")!!, p.getString("default", null), p.getString("mcp_servers", "[]")!!,
            { secret("key_$it") }, { secret("mcp_token_$it") })
    }

    /** Every chat as a line to [each], oldest first. None when Glance never kept a chat. */
    fun chats(ctx: Context, each: (String) -> Unit) {
        if (!ctx.getDatabasePath(DB).isFile) return
        // opened as Glance's chat store opened it (same name and version), so nothing of it is made again or changed
        val helper = object : SQLiteOpenHelper(ctx.applicationContext, DB, null, 2) {
            override fun onCreate(db: SQLiteDatabase) {}
            override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}
        }
        helper.use {
            val db = it.readableDatabase
            db.rawQuery("SELECT id, title, backend, model, created, updated FROM chats ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val ms = ArrayList<Msg>()
                    db.rawQuery("SELECT role, content, extra, created FROM messages WHERE chat = ? ORDER BY id", arrayOf(id.toString())).use { m ->
                        while (m.moveToNext()) ms += Msg(m.getString(0), m.getString(1), m.getString(2).orEmpty(), m.getLong(3))
                    }
                    each(chat(id, c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5), ms))
                }
            }
        }
    }

    private const val DB = "chats.db"
}

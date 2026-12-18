package com.bompotis.etesian.glance.ai

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/**
 * Glance's AI settings, wherever they live: Glance's own (this app's Settings → AI) or Etesian Settings once it
 * offers them ([EtesianAiConfig]); [Ai.config] picks. Glance never keeps a copy of Etesian's.
 */
interface AiConfig {
    /** Managed elsewhere (Etesian Settings): Glance shows them and changes nothing. */
    val readOnly: Boolean
    /** Without keys: [key] gives one when a request needs it. */
    fun backends(): List<Backend>
    fun defaultId(): String?
    fun key(id: String): String
    /** A short answer shows in the Ask row while typing (off by default: it sends what is typed). */
    fun askAsYouType(): Boolean
    /** Search looks through earlier chats (they stay on the phone). */
    fun chatsInSearch(): Boolean
    /** The MCP servers whose tools the models may call; without tokens ([mcpToken] gives one). */
    fun mcpServers(): List<McpServer>
    fun mcpToken(id: String): String
    /** The MCP servers ready to connect: the enabled ones, with their tokens. */
    fun mcpReady(): List<McpServer> = mcpServers().filter { it.enabled }.map { it.copy(token = mcpToken(it.id)) }

    fun default(): Backend? = backends().let { l -> l.firstOrNull { it.id == defaultId() } ?: l.firstOrNull() }
    fun backend(id: String?): Backend? = backends().firstOrNull { it.id == id }
    /** The backend ready for a request: with its key. */
    fun withKey(b: Backend): Backend = b.copy(key = key(b.id))
}

/** Whether Etesian Settings offers the AI settings on this phone: the seam tests fake. */
fun interface EtesianLookup {
    fun present(): Boolean
}

object Ai {
    /** Picks the settings: Etesian's when it offers them, else Glance's own. */
    fun choose(lookup: EtesianLookup, etesian: () -> AiConfig, own: () -> AiConfig): AiConfig =
        if (runCatching { lookup.present() }.getOrDefault(false)) etesian() else own()

    fun config(ctx: Context): AiConfig {
        val app = ctx.applicationContext
        return choose({ EtesianAiConfig.present(app) }, { EtesianAiConfig(app) }, { GlanceAiConfig(app) })
    }

    /** At least one backend is set up: until then nothing is ever sent anywhere. */
    fun enabled(ctx: Context) = config(ctx).backends().isNotEmpty()

    /** A new backend's id: short, unique, never reused. */
    fun newId() = java.util.UUID.randomUUID().toString().substring(0, 8)
}

/**
 * Glance's own AI settings, in its private preferences: the backends as JSON (no keys), the keys apart, encrypted
 * with a key in the Android Keystore ([Secrets]).
 */
class GlanceAiConfig(private val ctx: Context) : AiConfig {
    companion object {
        private const val FILE = "glance_ai"
        private const val BACKENDS = "backends"
        private const val DEFAULT = "default"
        private const val ASK_AS_YOU_TYPE = "ask_as_you_type"
        private const val CHATS_IN_SEARCH = "chats_in_search"
        private const val MCP = "mcp_servers"
        private fun keyName(id: String) = "key_$id"
        private fun tokenName(id: String) = "mcp_token_$id"

        fun mcpToJson(l: List<McpServer>): String = JSONArray().apply {
            l.forEach { put(JSONObject().put("id", it.id).put("label", it.label).put("url", it.url).put("enabled", it.enabled)) }
        }.toString()

        fun mcpFromJson(s: String): List<McpServer> = runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                McpServer(o.getString("id"), o.optString("label"), o.optString("url"), o.optBoolean("enabled", true))
            }
        }.getOrDefault(emptyList())

        fun toJson(l: List<Backend>): String = JSONArray().apply {
            l.forEach { b ->
                put(JSONObject().put("id", b.id).put("provider", b.provider).put("label", b.label).put("base_url", b.baseUrl)
                    .put("model", b.model).put("system_prompt", b.systemPrompt).put("tools", b.tools))
            }
        }.toString()

        fun fromJson(s: String): List<Backend> = runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Backend(o.getString("id"), o.getString("provider"), o.optString("label"), o.optString("base_url"),
                    o.optString("model"), o.optString("system_prompt"), tools = o.optBoolean("tools", true))
            }
        }.getOrDefault(emptyList())
    }

    private val prefs get() = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    override val readOnly = false
    override fun backends() = fromJson(prefs.getString(BACKENDS, "[]")!!)
    override fun defaultId(): String? = prefs.getString(DEFAULT, null)
    override fun key(id: String): String = prefs.getString(keyName(id), null)?.let { Secrets.decrypt(it) }.orEmpty()
    override fun askAsYouType() = prefs.getBoolean(ASK_AS_YOU_TYPE, false)
    override fun chatsInSearch() = prefs.getBoolean(CHATS_IN_SEARCH, true)
    override fun mcpServers() = mcpFromJson(prefs.getString(MCP, "[]")!!)
    override fun mcpToken(id: String): String = prefs.getString(tokenName(id), null)?.let { Secrets.decrypt(it) }.orEmpty()
    fun mcpServer(id: String) = mcpServers().firstOrNull { it.id == id }

    /** Adds or replaces [m] (by id); its token only when [token] is given (empty removes it). */
    fun saveMcp(m: McpServer, token: String? = null) {
        val l = mcpServers().toMutableList()
        val i = l.indexOfFirst { it.id == m.id }
        if (i >= 0) l[i] = m.copy(token = "") else l += m.copy(token = "")
        prefs.edit().putString(MCP, mcpToJson(l)).apply {
            if (token != null) { if (token.isEmpty()) remove(tokenName(m.id)) else putString(tokenName(m.id), Secrets.encrypt(token)) }
        }.apply()
    }

    fun removeMcp(id: String) = prefs.edit().putString(MCP, mcpToJson(mcpServers().filter { it.id != id })).remove(tokenName(id)).apply()

    /** Adds or replaces [b] (by id); its key only when [key] is given (null keeps the stored one). */
    fun save(b: Backend, key: String? = null) {
        val l = backends().toMutableList()
        val i = l.indexOfFirst { it.id == b.id }
        if (i >= 0) l[i] = b.copy(key = "") else l += b.copy(key = "")
        prefs.edit().putString(BACKENDS, toJson(l)).apply {
            if (key != null) { if (key.isEmpty()) remove(keyName(b.id)) else putString(keyName(b.id), Secrets.encrypt(key)) }
        }.apply()
    }

    fun remove(id: String) {
        prefs.edit().putString(BACKENDS, toJson(backends().filter { it.id != id })).remove(keyName(id)).apply {
            if (defaultId() == id) remove(DEFAULT)
        }.apply()
    }

    fun setDefault(id: String) = prefs.edit().putString(DEFAULT, id).apply()
    fun setAskAsYouType(on: Boolean) = prefs.edit().putBoolean(ASK_AS_YOU_TYPE, on).apply()
    fun setChatsInSearch(on: Boolean) = prefs.edit().putBoolean(CHATS_IN_SEARCH, on).apply()
}

/**
 * The AI settings kept by Etesian Settings (docs/ai-settings-contract.md), read only. Etesian Settings offers them
 * through a ContentProvider:
 *
 * - authority [AUTHORITY], guarded by the signature permission [PERMISSION] (read);
 * - `content://com.bompotis.etesian.settings.ai/backends`: one row per backend, columns [COLUMNS]
 *   (`id`, `provider` a [Providers] id, `label`, `base_url`, `model`, `system_prompt`, `is_default` 0/1); no keys;
 * - `content://com.bompotis.etesian.settings.ai/flags`: one row, `ask_as_you_type` and `chats_in_search` (0/1);
 *   and optionally `use_tools` (0/1, 1 when missing);
 * - `content://com.bompotis.etesian.settings.ai/mcp`: one row per MCP server, columns [MCP_COLUMNS]
 *   (`id`, `label`, `url`, `enabled` 0/1); no tokens;
 * - call `api_key` (arg: a backend's id): a Bundle with the string `key`, never put in a cursor;
 * - call `mcp_token` (arg: an MCP server's id): a Bundle with the string `token`;
 * - changes announced with notifyChange on `content://com.bompotis.etesian.settings.ai`.
 */
class EtesianAiConfig(private val ctx: Context) : AiConfig {
    companion object {
        const val AUTHORITY = "com.bompotis.etesian.settings.ai"
        const val PERMISSION = "com.bompotis.etesian.settings.permission.AI"
        val ROOT: Uri = Uri.parse("content://$AUTHORITY")
        val BACKENDS: Uri = Uri.parse("content://$AUTHORITY/backends")
        val FLAGS: Uri = Uri.parse("content://$AUTHORITY/flags")
        val MCP: Uri = Uri.parse("content://$AUTHORITY/mcp")
        val COLUMNS = arrayOf("id", "provider", "label", "base_url", "model", "system_prompt", "is_default")
        val MCP_COLUMNS = arrayOf("id", "label", "url", "enabled")

        /** On an Etesian phone whose Settings offer the AI settings, and let Glance read them. */
        // The int overload: the flags class is API 33, Glance runs from 31.
        @Suppress("DEPRECATION")
        fun present(ctx: Context): Boolean =
            ctx.packageManager.resolveContentProvider(AUTHORITY, 0) != null &&
                ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    override val readOnly = true

    private class Snapshot(val backends: List<Backend>, val default: String?)
    private val snapshot by lazy {
        val rows = runCatching {
            ctx.contentResolver.query(BACKENDS, null, null, null, null)?.use { c ->
                fun s(n: String) = c.getColumnIndex(n).let { if (it < 0) "" else c.getString(it).orEmpty() }
                buildList {
                    while (c.moveToNext()) add(Backend(s("id"), s("provider"), s("label"), s("base_url"), s("model"), s("system_prompt"),
                        tools = s("use_tools") != "0") to (s("is_default") == "1"))
                }
            }
        }.getOrNull().orEmpty().filter { it.first.id.isNotEmpty() }
        Snapshot(rows.map { it.first }, rows.firstOrNull { it.second }?.first?.id)
    }
    private val flags: Map<String, Boolean> by lazy {
        runCatching {
            ctx.contentResolver.query(FLAGS, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) emptyMap() else (0 until c.columnCount).associate { c.getColumnName(it) to (c.getInt(it) != 0) }
            }
        }.getOrNull().orEmpty()
    }

    override fun backends() = snapshot.backends
    override fun defaultId() = snapshot.default
    override fun key(id: String): String = runCatching {
        ctx.contentResolver.call(ROOT, "api_key", id, Bundle())?.getString("key")
    }.getOrNull().orEmpty()
    override fun askAsYouType() = flags["ask_as_you_type"] ?: false
    override fun chatsInSearch() = flags["chats_in_search"] ?: true
    private val mcp: List<McpServer> by lazy {
        runCatching {
            ctx.contentResolver.query(MCP, MCP_COLUMNS, null, null, null)?.use { c ->
                fun s(n: String) = c.getColumnIndex(n).let { if (it < 0) "" else c.getString(it).orEmpty() }
                buildList { while (c.moveToNext()) add(McpServer(s("id"), s("label"), s("url"), s("enabled") != "0")) }
            }
        }.getOrNull().orEmpty().filter { it.id.isNotEmpty() }
    }
    override fun mcpServers() = mcp
    override fun mcpToken(id: String): String = runCatching {
        ctx.contentResolver.call(ROOT, "mcp_token", id, Bundle())?.getString("token")
    }.getOrNull().orEmpty()
}

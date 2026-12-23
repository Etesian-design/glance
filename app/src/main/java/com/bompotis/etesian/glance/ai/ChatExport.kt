package com.bompotis.etesian.glance.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * What Glance hands to Etesian Messaging once, when the assistant moves there (docs/ai-chats-contract.md, "Export"):
 * the AI settings with their keys, and the chats. Only [ChatsProvider] calls this, for a caller that holds the
 * AI_CHATS permission; nothing here is changed or deleted in Glance.
 */
object ChatExport {
    const val CONFIG = "export_config"
    const val CHATS = "export_chats"
    const val VERSION = 1

    /** The backends (each with its key, decrypted), the default one, and the MCP servers (each with its token). */
    fun config(c: AiConfig): String = JSONObject().put("version", VERSION).put("default", c.default()?.id ?: "")
        .put("backends", JSONArray().apply {
            c.backends().forEach { b ->
                put(JSONObject().put("id", b.id).put("provider", b.provider).put("label", b.label).put("base_url", b.baseUrl)
                    .put("model", b.model).put("system_prompt", b.systemPrompt).put("tools", b.tools).put("key", c.key(b.id)))
            }
        })
        .put("mcp_servers", JSONArray().apply {
            c.mcpServers().forEach { m ->
                put(JSONObject().put("id", m.id).put("label", m.label).put("url", m.url).put("enabled", m.enabled).put("token", c.mcpToken(m.id)))
            }
        }).toString()

    /** One chat with its messages, as one line of JSON (a line break in a text is escaped by JSON itself). */
    fun chat(chat: Chat, messages: List<Stored>): String = JSONObject().put("id", chat.id).put("title", chat.title)
        .put("backend", chat.backend).put("model", chat.model).put("created", chat.created).put("updated", chat.updated)
        .put("messages", JSONArray().apply {
            messages.forEach { st ->
                put(JSONObject().put("role", st.message.role).put("content", st.message.content).put("extra", st.message.extra).put("created", st.created))
            }
        }).toString()
}

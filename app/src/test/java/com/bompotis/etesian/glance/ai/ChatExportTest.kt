package com.bompotis.etesian.glance.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Messaging is handed once (docs/ai-chats-contract.md, "Export"): the settings with their keys, and the chats. */
class ChatExportTest {
    private val config = object : AiConfig {
        override val readOnly = false
        override fun backends() = listOf(
            Backend("b1", Providers.OPENAI, "OpenAI", "https://api.openai.com/v1", "gpt", "Be brief", tools = false),
            Backend("b2", Providers.OLLAMA, "Home", "http://192.168.1.10:11434", "qwen"))
        override fun defaultId() = "b2"
        override fun key(id: String) = if (id == "b1") "sk-one" else ""
        override fun askAsYouType() = true
        override fun chatsInSearch() = true
        override fun mcpServers() = listOf(McpServer("m1", "Notes", "https://n.example/mcp", enabled = false))
        override fun mcpToken(id: String) = "tok-$id"
    }

    @Test fun settingsComeWithTheirKeys() {
        val o = JSONObject(ChatExport.config(config))
        assertEquals(1, o.getInt("version")); assertEquals("b2", o.getString("default"))
        val b = o.getJSONArray("backends")
        assertEquals(2, b.length())
        val one = b.getJSONObject(0)
        assertEquals(listOf("b1", "openai", "OpenAI", "https://api.openai.com/v1", "gpt", "Be brief", "sk-one"),
            listOf("id", "provider", "label", "base_url", "model", "system_prompt", "key").map { one.getString(it) })
        assertFalse(one.getBoolean("tools"))
        assertEquals("", b.getJSONObject(1).getString("key")); assertTrue(b.getJSONObject(1).getBoolean("tools"))
        val m = o.getJSONArray("mcp_servers").getJSONObject(0)
        assertEquals("m1", m.getString("id")); assertEquals("https://n.example/mcp", m.getString("url"))
        assertFalse(m.getBoolean("enabled")); assertEquals("tok-m1", m.getString("token"))
    }

    @Test fun noBackendsIsAnEmptyExport() {
        val none = object : AiConfig {
            override val readOnly = false
            override fun backends() = emptyList<Backend>()
            override fun defaultId(): String? = null
            override fun key(id: String) = ""
            override fun askAsYouType() = false
            override fun chatsInSearch() = true
            override fun mcpServers() = emptyList<McpServer>()
            override fun mcpToken(id: String) = ""
        }
        val o = JSONObject(ChatExport.config(none))
        assertEquals("", o.getString("default")); assertEquals(0, o.getJSONArray("backends").length())
    }

    @Test fun aChatIsOneLineWithEveryMessage() {
        val call = ToolCall("c1", "get_datetime", "{}")
        val line = ChatExport.chat(Chat(7, "Two\nlines?", "b2", "qwen", 1000, 2000), listOf(
            Stored(1, 7, Message(Message.USER, "Two\nlines?"), 1001),
            Stored(2, 7, Message(Message.ASSISTANT, "", ToolJson.calls(listOf(call))), 1002),
            Stored(3, 7, ToolJson.result(call, ToolResult("now"), "Checked the date and time"), 1003),
            Stored(4, 7, Message(Message.ASSISTANT, "It is **now**."), 1004)))
        assertFalse(line.contains("\n"))
        val o = JSONObject(line)
        assertEquals(7L, o.getLong("id")); assertEquals("Two\nlines?", o.getString("title")); assertEquals("b2", o.getString("backend"))
        assertEquals("qwen", o.getString("model")); assertEquals(1000L, o.getLong("created")); assertEquals(2000L, o.getLong("updated"))
        val ms = o.getJSONArray("messages")
        assertEquals(4, ms.length())
        assertEquals(listOf("user", "assistant", "tool", "assistant"), (0 until 4).map { ms.getJSONObject(it).getString("role") })
        // tool calls and results go as they are kept, so the chat can be carried on elsewhere
        assertEquals(listOf(call), ToolJson.calls(Message(Message.ASSISTANT, "", ms.getJSONObject(1).getString("extra"))))
        assertEquals("now", ms.getJSONObject(2).getString("content")); assertEquals(1004L, ms.getJSONObject(3).getLong("created"))
    }
}

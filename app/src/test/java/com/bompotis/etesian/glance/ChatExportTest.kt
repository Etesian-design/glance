package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.ai.ChatExport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Glance kept of the assistant, as Etesian Messaging reads it once (ai/ChatExport.kt). */
class ChatExportTest {
    private val backends = """[{"id":"b1","provider":"openai","label":"GPT","base_url":"https://api.openai.com/v1","model":"gpt","system_prompt":"Be brief","tools":true},
        {"id":"b2","provider":"ollama","label":"Home","base_url":"http://10.0.0.2:11434","model":"qwen","system_prompt":"","tools":false}]"""
    private val mcp = """[{"id":"m1","label":"Notes","url":"https://example.org/mcp","enabled":false}]"""
    private val keys = mapOf("b1" to "sk-secret")

    private fun export(default: String? = "b2") = JSONObject(ChatExport.config(backends, default, mcp, { keys[it].orEmpty() }, { if (it == "m1") "tok" else "" }))

    @Test fun backendsComeWithTheirKeys() {
        val o = export()
        assertEquals(ChatExport.VERSION, o.getInt("version")); assertEquals("b2", o.getString("default"))
        val b = o.getJSONArray("backends")
        assertEquals(2, b.length())
        val first = b.getJSONObject(0)
        assertEquals("b1", first.getString("id")); assertEquals("openai", first.getString("provider")); assertEquals("GPT", first.getString("label"))
        assertEquals("https://api.openai.com/v1", first.getString("base_url")); assertEquals("gpt", first.getString("model"))
        assertEquals("Be brief", first.getString("system_prompt")); assertTrue(first.getBoolean("tools")); assertEquals("sk-secret", first.getString("key"))
        assertEquals("", b.getJSONObject(1).getString("key")); assertFalse(b.getJSONObject(1).getBoolean("tools"))
    }

    @Test fun mcpServersComeWithTheirTokens() {
        val m = export().getJSONArray("mcp_servers").getJSONObject(0)
        assertEquals("m1", m.getString("id")); assertEquals("Notes", m.getString("label")); assertEquals("https://example.org/mcp", m.getString("url"))
        assertFalse(m.getBoolean("enabled")); assertEquals("tok", m.getString("token"))
    }

    @Test fun theDefaultIsTheChosenOneElseTheFirst() {
        assertEquals("b1", export(default = null).getString("default"))
        assertEquals("b1", export(default = "gone").getString("default"))
        assertEquals("", JSONObject(ChatExport.config("[]", null, "[]", { "" }, { "" })).getString("default"))
    }

    @Test fun nothingKeptGivesAnEmptyExport() {
        val o = JSONObject(ChatExport.config("not json", null, "", { "x" }, { "x" }))
        assertEquals(0, o.getJSONArray("backends").length()); assertEquals(0, o.getJSONArray("mcp_servers").length())
    }

    @Test fun aChatIsOneLineWithItsMessagesAsKept() {
        val line = ChatExport.chat(7, "Two\nlines", "b1", "gpt", 100, 200, listOf(
            ChatExport.Msg("user", "first\nsecond", "", 110), ChatExport.Msg("assistant", "", """{"tool_calls":[{"id":"c1"}]}""", 120)))
        assertFalse('\n' in line)
        val o = JSONObject(line)
        assertEquals(7L, o.getLong("id")); assertEquals("Two\nlines", o.getString("title")); assertEquals("b1", o.getString("backend"))
        assertEquals("gpt", o.getString("model")); assertEquals(100L, o.getLong("created")); assertEquals(200L, o.getLong("updated"))
        val ms = o.getJSONArray("messages")
        assertEquals("first\nsecond", ms.getJSONObject(0).getString("content")); assertEquals("user", ms.getJSONObject(0).getString("role"))
        assertEquals("""{"tool_calls":[{"id":"c1"}]}""", ms.getJSONObject(1).getString("extra")); assertEquals(120L, ms.getJSONObject(1).getLong("created"))
    }
}

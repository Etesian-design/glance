package com.bompotis.etesian.glance.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tool calls on the wire: what each API streams, and how earlier calls go back. */
class ToolsTest {
    private fun chunks(style: ApiStyle, vararg events: Pair<String, String>) = events.flatMap { (e, d) -> Events.all(style, e, d) }

    @Test fun openAiToolCallDeltas() {
        val c = chunks(ApiStyle.OPENAI_CHAT,
            "" to """{"choices":[{"delta":{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"search_phone","arguments":""}}]}}]}""",
            "" to """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"query\":"}}]}}]}""",
            "" to """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"anna\"}"}}]}}]}""",
            "" to """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            "" to "[DONE]")
        assertEquals(listOf(Chunk.ToolStart(0, "call_1", "search_phone"), Chunk.ToolArgs(0, "{\"query\":"),
            Chunk.ToolArgs(0, "\"anna\"}"), Chunk.Stop("tool_calls"), Chunk.Done), c)
    }

    @Test fun anthropicToolUse() {
        val c = chunks(ApiStyle.ANTHROPIC_MESSAGES,
            "content_block_start" to """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            "content_block_delta" to """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Looking"}}""",
            "content_block_start" to """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"get_datetime","input":{}}}""",
            "content_block_delta" to """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{}"}}""",
            "message_delta" to """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            "message_stop" to """{"type":"message_stop"}""")
        assertEquals(listOf(Chunk.Text("Looking"), Chunk.ToolStart(1, "toolu_1", "get_datetime"), Chunk.ToolArgs(1, "{}"),
            Chunk.Stop("tool_use"), Chunk.Done), c)
    }

    private val call = ToolCall("c1", "search_phone", """{"query":"anna"}""")
    private val history = listOf(
        Message(Message.USER, "Find Anna"),
        Message(Message.ASSISTANT, "", ToolJson.calls(listOf(call))),
        ToolJson.result(call, ToolResult("""[{"ref":"r1","title":"Anna"}]"""), "Searched the phone for “anna”"),
        ToolJson.result(ToolCall("c2", "open_url", "{}"), ToolResult("The user did not allow this", true)),
    )
    private val tools = listOf(ToolSpec("search_phone", "Search", ToolSpec.schema(mapOf("query" to ("string" to "words")), listOf("query"))))

    @Test fun openAiSendsToolsAndReplaysCalls() {
        val b = Backend("b", Providers.OPENAI, "O", "", "gpt", key = "k")
        val body = JSONObject(Requests.chat(b, history, tools = tools).body!!)
        val t = body.getJSONArray("tools").getJSONObject(0)
        assertEquals("function", t.getString("type"))
        assertEquals("search_phone", t.getJSONObject("function").getString("name"))
        assertEquals(listOf("query"), t.getJSONObject("function").getJSONObject("parameters").getJSONArray("required").let { a -> (0 until a.length()).map { a.getString(it) } })
        val ms = body.getJSONArray("messages")
        val asked = ms.getJSONObject(1)
        assertTrue(asked.isNull("content"))
        val tc = asked.getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("c1", tc.getString("id"))
        assertEquals("""{"query":"anna"}""", tc.getJSONObject("function").getString("arguments"))
        assertEquals("tool", ms.getJSONObject(2).getString("role"))
        assertEquals("c1", ms.getJSONObject(2).getString("tool_call_id"))
        assertEquals(4, ms.length())
    }

    @Test fun noToolsNoToolsField() {
        val b = Backend("b", Providers.OPENAI, "O", "", "gpt", key = "k")
        assertFalse(JSONObject(Requests.chat(b, history.take(1)).body!!).has("tools"))
    }

    @Test fun anthropicToolUseAndOneResultTurn() {
        val b = Backend("b", Providers.ANTHROPIC, "C", "", "claude", key = "k")
        val body = JSONObject(Requests.chat(b, history + Message(Message.ASSISTANT, "Found her"), tools = tools).body!!)
        assertTrue(body.getJSONArray("tools").getJSONObject(0).has("input_schema"))
        val ms = body.getJSONArray("messages")
        assertEquals(4, ms.length())
        val use = ms.getJSONObject(1).getJSONArray("content").getJSONObject(0)
        assertEquals("tool_use", use.getString("type"))
        assertEquals("anna", use.getJSONObject("input").getString("query"))
        val results = ms.getJSONObject(2)
        assertEquals("user", results.getString("role"))
        val blocks = results.getJSONArray("content")
        assertEquals(2, blocks.length())
        assertEquals("c1", blocks.getJSONObject(0).getString("tool_use_id"))
        assertTrue(blocks.getJSONObject(1).getBoolean("is_error"))
        assertEquals("Found her", ms.getJSONObject(3).getString("content"))
    }

    @Test fun storedShapesRoundTrip() {
        assertEquals(listOf(call), ToolJson.calls(history[1]))
        val (c, error) = ToolJson.of(history[2])!!
        assertEquals(call, c); assertFalse(error)
        assertEquals("Searched the phone for “anna”", ToolJson.line(history[2]))
        assertTrue(ToolJson.calls(Message(Message.ASSISTANT, "plain")).isEmpty())
    }
}

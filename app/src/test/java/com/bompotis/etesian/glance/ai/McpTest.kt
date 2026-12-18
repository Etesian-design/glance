package com.bompotis.etesian.glance.ai

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/** The MCP client against a fake Streamable HTTP server: never a real one. */
class McpTest {
    private lateinit var server: HttpServer
    private val got = java.util.Collections.synchronizedList(ArrayList<Pair<JSONObject, Map<String, String?>>>())
    private var streamed = false
    private var deleted = false
    private val url get() = "http://127.0.0.1:${server.address.port}/mcp"

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { x -> try { handle(x) } finally { x.close() } }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun handle(x: HttpExchange) {
        if (x.requestMethod == "DELETE") { deleted = true; x.sendResponseHeaders(204, -1); return }
        val msg = JSONObject(x.requestBody.readBytes().toString(Charsets.UTF_8))
        got += msg to mapOf("auth" to x.requestHeaders.getFirst("Authorization"), "session" to x.requestHeaders.getFirst("Mcp-Session-Id"),
            "accept" to x.requestHeaders.getFirst("Accept"))
        if (!msg.has("id")) { x.sendResponseHeaders(202, -1); return }
        val id = msg.getInt("id")
        val result = when (msg.getString("method")) {
            "initialize" -> { x.responseHeaders.add("Mcp-Session-Id", "s-42"); JSONObject().put("protocolVersion", Mcp.PROTOCOL).put("capabilities", JSONObject()) }
            "tools/list" -> if (!msg.getJSONObject("params").has("cursor"))
                JSONObject().put("tools", JSONArray().put(JSONObject().put("name", "lights.on").put("description", "Lights on")
                    .put("inputSchema", JSONObject().put("type", "object")))).put("nextCursor", "p2")
            else JSONObject().put("tools", JSONArray().put(JSONObject().put("name", "status").put("description", "Status")
                    .put("annotations", JSONObject().put("readOnlyHint", true))))
            "tools/call" -> if (msg.getJSONObject("params").getString("name") == "status")
                JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "All fine")))
            else return error(x, id)
            else -> return error(x, id)
        }
        val answer = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString()
        if (msg.getString("method") == "tools/call") {
            // as a stream, after a notification of its own
            streamed = true
            x.responseHeaders.add("Content-Type", "text/event-stream")
            x.sendResponseHeaders(200, 0)
            x.responseBody.write("event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\nevent: message\ndata: $answer\n\n".toByteArray())
        } else {
            val bytes = answer.toByteArray()
            x.responseHeaders.add("Content-Type", "application/json")
            x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.write(bytes)
        }
    }

    private fun error(x: HttpExchange, id: Int) {
        val bytes = JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", -32602).put("message", "Unknown tool")).toString().toByteArray()
        x.responseHeaders.add("Content-Type", "application/json"); x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.write(bytes)
    }

    @Test fun handshakeListsPagesAndCalls() {
        val m = Mcp(McpServer("1", "Home Lab", url, token = "t0k"))
        m.initialize()
        val tools = m.tools()
        assertEquals(listOf("lights.on", "status"), tools.map { it.name })
        assertEquals(listOf(false, true), tools.map { it.readOnly })
        val r = m.call("status", JSONObject())
        assertEquals("All fine", r.content); assertFalse(r.isError); assertTrue(streamed)
        m.close(); assertTrue(deleted)
        assertEquals(listOf("initialize", "notifications/initialized", "tools/list", "tools/list", "tools/call"), got.map { it.first.getString("method") })
        assertTrue(got.all { it.second["auth"] == "Bearer t0k" })
        assertEquals(null, got[0].second["session"])
        assertTrue(got.drop(1).all { it.second["session"] == "s-42" })
        assertTrue(got[0].second["accept"]!!.contains("text/event-stream"))
    }

    @Test fun rpcErrorIsReadable() {
        val m = Mcp(McpServer("1", "Lab", url)); m.initialize()
        val e = runCatching { m.call("nope", JSONObject()) }.exceptionOrNull()
        assertTrue(e is AiException); assertEquals("Lab: Unknown tool", e!!.message)
    }

    @Test fun toolboxPrefixesAndAsksForWrites() {
        val box = McpToolbox(listOf(McpServer("1", "Home Lab", url), McpServer("2", "Off", url, enabled = false)))
        val specs = box.specs()
        assertEquals(listOf("home_lab__lights_on", "home_lab__status"), specs.map { it.name })
        assertEquals(listOf(true, false), specs.map { it.confirm })
        assertEquals(ToolResult("All fine"), box.run(ToolCall("x", "home_lab__status", "{}")))
        assertEquals("Called Home Lab · status", box.describe(ToolCall("x", "home_lab__status", "{}")))
        box.close()
    }

    @Test fun unreachableServerIsLeftOut() {
        val box = McpToolbox(listOf(McpServer("1", "Gone", "http://127.0.0.1:1/mcp")))
        assertTrue(box.specs().isEmpty())
        assertEquals(1, box.failures.size)
    }
}

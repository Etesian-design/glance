package com.bompotis.etesian.glance.ai

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The client against a local fake server: never a real service. */
class ClientTest {
    private lateinit var server: HttpServer
    private val seen = java.util.Collections.synchronizedList(ArrayList<Pair<String, HttpExchange>>())
    private val bodies = java.util.Collections.synchronizedList(ArrayList<String>())
    private val release = CountDownLatch(1)
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.start()
    }

    @After fun stop() { release.countDown(); server.stop(0) }

    private fun route(path: String, handle: (HttpExchange) -> Unit) = server.createContext(path) { x ->
        seen += x.requestURI.path to x
        bodies += x.requestBody.readBytes().toString(Charsets.UTF_8)
        try { handle(x) } finally { x.close() }
    }

    private fun reply(x: HttpExchange, code: Int, body: String, type: String = "application/json") {
        val b = body.toByteArray()
        x.responseHeaders.add("Content-Type", type)
        x.sendResponseHeaders(code, b.size.toLong())
        x.responseBody.write(b)
    }

    /** A stream in pieces, flushed one by one (the client must join them). */
    private fun stream(x: HttpExchange, vararg pieces: String) {
        x.responseHeaders.add("Content-Type", "text/event-stream")
        x.sendResponseHeaders(200, 0)
        pieces.forEach { x.responseBody.write(it.toByteArray()); x.responseBody.flush() }
    }

    @Test fun openAiStreams() {
        route("/v1/chat/completions") { x ->
            stream(x, "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n", "\ndata: {\"choices\":[{\"delta\":{\"con",
                "tent\":\"lo ☀\"}}]}\n\n", "data: [DONE]\n\n")
        }
        val pieces = ArrayList<String>()
        val b = Backend("x", Providers.CUSTOM, "Local", "$base/v1", "m", key = "k1")
        val all = Client.chat(b, listOf(Message(Message.USER, "Hi")), onText = { pieces += it })
        assertEquals("Hello ☀", all)
        assertEquals(listOf("Hel", "lo ☀"), pieces)
        val x = seen.single().second
        assertEquals("Bearer k1", x.requestHeaders.getFirst("Authorization"))
        assertEquals("Hi", JSONObject(bodies.single()).getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test fun anthropicStreams() {
        route("/v1/messages") { x ->
            stream(x, "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Yes\"}}\n\n",
                "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n")
        }
        val b = Backend("x", Providers.ANTHROPIC, "Claude", "$base/v1", "claude-x", key = "ak")
        assertEquals("Yes", Client.chat(b, listOf(Message(Message.USER, "Ok?"))))
        val x = seen.single().second
        assertEquals("ak", x.requestHeaders.getFirst("x-api-key"))
        assertEquals("2023-06-01", x.requestHeaders.getFirst("anthropic-version"))
    }

    @Test fun anthropicErrorMidStream() {
        route("/v1/messages") { x ->
            stream(x, "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}\n\n")
        }
        val b = Backend("x", Providers.ANTHROPIC, "Claude", "$base/v1", "claude-x", key = "ak")
        try { Client.chat(b, listOf(Message(Message.USER, "Ok?"))); fail() } catch (e: AiException) { assertEquals("Overloaded", e.message) }
    }

    @Test fun refusedKeyIsSaidSo() {
        route("/v1/chat/completions") { x -> reply(x, 401, """{"error":{"message":"Incorrect API key provided"}}""") }
        val b = Backend("x", Providers.CUSTOM, "L", "$base/v1", "m", key = "bad")
        try { Client.chat(b, listOf(Message(Message.USER, "Hi"))); fail() } catch (e: AiException) {
            assertTrue(e.message!!, e.message!!.startsWith("The API key was refused"))
            assertTrue(e.message!!, e.message!!.contains("Incorrect API key provided"))
        }
    }

    @Test fun missingModelOrPath() {
        route("/v1/chat/completions") { x -> reply(x, 404, """{"error":"model 'nope' not found"}""") }
        val b = Backend("x", Providers.CUSTOM, "L", "$base/v1", "nope")
        try { Client.chat(b, listOf(Message(Message.USER, "Hi"))); fail() } catch (e: AiException) {
            assertTrue(e.message!!, e.message!!.startsWith("Not found: check the model"))
        }
    }

    @Test fun serverNotRunning() {
        val port = ServerSocket(0).use { it.localPort }
        val b = Backend("x", Providers.OLLAMA, "Ollama", "http://127.0.0.1:$port", "llama")
        try { Client.chat(b, listOf(Message(Message.USER, "Hi"))); fail() } catch (e: AiException) {
            assertTrue(e.message!!, e.message!!.startsWith("The server is not reachable"))
        }
    }

    @Test fun noModelNoRequest() {
        val b = Backend("x", Providers.CUSTOM, "L", "$base/v1", "")
        try { Client.chat(b, listOf(Message(Message.USER, "Hi"))); fail() } catch (e: AiException) { assertEquals("Choose a model first", e.message) }
        assertTrue(seen.isEmpty())
    }

    @Test fun cancelStopsAtOnce() {
        val sent = CountDownLatch(1)
        route("/v1/chat/completions") { x ->
            stream(x, "data: {\"choices\":[{\"delta\":{\"content\":\"First\"}}]}\n\n")
            sent.countDown()
            // Never finishes on its own: only the cancel ends the client's read.
            release.await(30, TimeUnit.SECONDS)
        }
        val call = Call()
        val b = Backend("x", Providers.CUSTOM, "L", "$base/v1", "m")
        val got = Client.chat(b, listOf(Message(Message.USER, "Hi")), call = call) { call.cancel() }
        assertEquals("First", got)
        assertTrue(call.cancelled)
    }

    @Test fun ollamaModelsFromTagsElseOpenAiList() {
        route("/api/tags") { x -> reply(x, 200, """{"models":[{"name":"hermes3:8b","model":"hermes3:8b"}]}""") }
        val b = Backend("x", Providers.OLLAMA, "Ollama", base, "")
        assertEquals(listOf("hermes3:8b"), Client.models(b).map { it.id })

        server.removeContext("/api/tags")
        route("/api/tags") { x -> reply(x, 404, "404 page not found", "text/plain") }
        route("/v1/models") { x -> reply(x, 200, """{"data":[{"id":"qwen3"}]}""") }
        assertEquals(listOf("qwen3"), Client.models(b).map { it.id })
    }

    @Test fun openWebUiModelsWithKey() {
        route("/api/models") { x ->
            if (x.requestHeaders.getFirst("Authorization") != "Bearer owk") reply(x, 401, """{"detail":"Not authenticated"}""")
            else reply(x, 200, """{"data":[{"id":"helper","name":"Helper"}]}""")
        }
        val ok = Backend("x", Providers.OPEN_WEBUI, "Home", base, "", key = "owk")
        assertEquals(1, Client.test(ok))
        try { Client.test(ok.copy(key = "")); fail() } catch (e: AiException) { assertTrue(e.message!!.contains("Not authenticated")) }
    }

    @Test fun readableErrors() {
        assertEquals("Too many requests or no credit left: try again later", Client.httpError(429, null))
        assertTrue(Client.httpError(500, "boom").endsWith("boom"))
        assertTrue(Client.networkError(java.net.UnknownHostException("x")).startsWith("The server is not reachable"))
        assertTrue(Client.networkError(java.net.SocketTimeoutException()).contains("too long"))
    }

    @Test fun openAiToolCallsAssembled() {
        route("/v1/chat/completions") { x ->
            stream(x, "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"get_datetime\",\"arguments\":\"\"}}," +
                "{\"index\":1,\"id\":\"c2\",\"function\":{\"name\":\"search_phone\",\"arguments\":\"{\\\"query\"}}]}}]}\n\n",
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"function\":{\"arguments\":\"\\\":\\\"x\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n",
                "data: [DONE]\n\n")
        }
        val b = Backend("x", Providers.CUSTOM, "Local", "$base/v1", "m")
        val spec = ToolSpec("get_datetime", "now", ToolSpec.schema(emptyMap()))
        val r = Client.turn(b, listOf(Message(Message.USER, "Hi")), tools = listOf(spec))
        assertEquals(listOf(ToolCall("c1", "get_datetime", "{}"), ToolCall("c2", "search_phone", "{\"query\":\"x\"}")), r.calls)
        assertEquals("get_datetime", JSONObject(bodies.single()).getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"))
    }

    @Test fun errorsKeepTheirCode() {
        route("/v1/chat/completions") { x -> reply(x, 400, "{\"error\":{\"message\":\"model does not support tools\"}}") }
        val b = Backend("x", Providers.OLLAMA, "O", base, "m")
        val e = runCatching { Client.turn(b, listOf(Message(Message.USER, "Hi")), tools = listOf(ToolSpec("t", "", ToolSpec.schema(emptyMap())))) }.exceptionOrNull() as AiException
        assertEquals(400, e.code)
        assertTrue(Agent.refusesTools(e))
    }
}

package com.bompotis.etesian.glance.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Cloud Companion's gateway through the Companion app (a fake bridge): the same answers, tools and errors as over HTTP. */
class GatewayBridgeTest {
    private val sent = ArrayList<Triple<String, String, String?>>()
    private var status = 200
    private var answer: () -> InputStream = { ByteArrayInputStream(ByteArray(0)) }

    private val fake = object : CcBridge {
        override fun ai(ctx: android.content.Context, done: (CcAi?, String?) -> Unit) = done(null, "not here")
        override fun open(ctx: android.content.Context, method: String, path: String, body: String?, call: Call): CcResponse {
            sent += Triple(method, path, body)
            return CcResponse(status, answer())
        }
    }

    private val b = Backend("c1", Providers.CLOUD_COMPANION, "Cloud Companion", "companion:/phe/ai/v1", "nous/Hermes-4-70B")

    @Before fun setUp() {
        CloudCompanion.bridge = fake
        CloudCompanion.app = android.content.ContextWrapper(null)
    }

    @After fun tearDown() { CloudCompanion.bridge = null; CloudCompanion.app = null }

    private fun sse(vararg events: String) = { ByteArrayInputStream(events.joinToString("") { "data: $it\n\n" }.toByteArray()) }

    @Test fun anAnswerStreamsThroughTheCompanionApp() {
        answer = sse("""{"choices":[{"delta":{"content":"Hel"}}]}""", """{"choices":[{"delta":{"content":"lo"}}]}""", "[DONE]")
        val pieces = ArrayList<String>()
        val r = Client.turn(b, listOf(Message(Message.USER, "hi")), onText = { pieces += it })
        assertEquals("Hello", r.text); assertEquals(listOf("Hel", "lo"), pieces)
        val (method, path, body) = sent.single()
        assertEquals("POST", method); assertEquals("/phe/ai/v1/chat/completions", path)
        assertTrue(body!!.contains("\"model\":\"nous/Hermes-4-70B\""))
    }

    @Test fun toolCallsComeThroughTheGateway() {
        answer = sse(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"get_datetime","arguments":""}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]")
        val tool = ToolSpec("get_datetime", "The date and time", org.json.JSONObject("{\"type\":\"object\",\"properties\":{}}"))
        val r = Client.turn(b, listOf(Message(Message.USER, "what time is it")), tools = listOf(tool))
        assertEquals(listOf(ToolCall("call_1", "get_datetime", "{}")), r.calls)
        assertTrue(sent.single().third!!.contains("\"tools\""))
    }

    @Test fun modelsAreListedThroughTheCompanionApp() {
        answer = { ByteArrayInputStream("""{"object":"list","data":[{"id":"nous/Hermes-4-70B","owned_by":"nous"},{"id":"local/qwen3:1.7b","owned_by":"local"}]}""".toByteArray()) }
        val ms = Client.models(b)
        assertEquals(listOf("local/qwen3:1.7b", "nous/Hermes-4-70B"), ms.map { it.id })
        assertEquals(Triple("GET", "/phe/ai/v1/models", null), sent.single())
    }

    @Test fun theServersErrorsReadAsOverHttp() {
        status = 502
        answer = { ByteArrayInputStream("""{"error":{"message":"Nous Portal refused the key"}}""".toByteArray()) }
        try { Client.turn(b, listOf(Message(Message.USER, "hi"))); fail() } catch (e: AiException) {
            assertEquals(502, e.code); assertTrue(e.message!!, e.message!!.contains("Nous Portal refused the key"))
        }
    }

    @Test fun aBrokenStreamIsAReadableError() {
        answer = { object : InputStream() { override fun read(): Int = throw IOException("Cloud Companion stopped") } }
        try { Client.turn(b, listOf(Message(Message.USER, "hi"))); fail() } catch (e: AiException) {
            assertEquals("Cloud Companion stopped", e.message)
        }
    }

    @Test fun withoutTheCompanionAppItSaysWhatToDo() {
        CloudCompanion.bridge = null
        // bridge getter looks the ROM's class up by name: not in unit tests
        try { Client.turn(b, listOf(Message(Message.USER, "hi"))); fail() } catch (e: AiException) {
            assertTrue(e.message!!, e.message!!.contains("API key"))
        }
    }
}

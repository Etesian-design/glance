package com.bompotis.etesian.glance.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestsTest {
    private fun backend(provider: String, url: String = "", key: String = "sk-test", system: String = "") =
        Backend("b1", provider, "Mine", url, "m-1", system, key)
    private val chat = listOf(Message(Message.USER, "Hi"), Message(Message.ASSISTANT, "Hello"), Message(Message.USER, "Why?"))

    @Test fun openAi() {
        val r = Requests.chat(backend(Providers.OPENAI, system = "Be brief"), chat)
        assertEquals("POST", r.method)
        assertEquals("https://api.openai.com/v1/chat/completions", r.url)
        assertEquals("Bearer sk-test", r.headers["Authorization"])
        assertNull(r.headers["x-api-key"])
        val b = JSONObject(r.body!!)
        assertEquals("m-1", b.getString("model"))
        assertTrue(b.getBoolean("stream"))
        val ms = b.getJSONArray("messages")
        assertEquals(4, ms.length())
        assertEquals("system", ms.getJSONObject(0).getString("role"))
        assertEquals("Be brief", ms.getJSONObject(0).getString("content"))
        assertEquals("Why?", ms.getJSONObject(3).getString("content"))
        assertFalse(b.has("max_tokens"))
    }

    @Test fun anthropicSystemOnTopAndMaxTokens() {
        val r = Requests.chat(backend(Providers.ANTHROPIC, system = "Be brief"), listOf(Message(Message.SYSTEM, "Greek")) + chat)
        assertEquals("https://api.anthropic.com/v1/messages", r.url)
        assertEquals("sk-test", r.headers["x-api-key"])
        assertEquals("2023-06-01", r.headers["anthropic-version"])
        assertNull(r.headers["Authorization"])
        val b = JSONObject(r.body!!)
        assertEquals("Be brief\n\nGreek", b.getString("system"))
        assertEquals(Requests.MAX_TOKENS, b.getInt("max_tokens"))
        val ms = b.getJSONArray("messages")
        assertEquals(3, ms.length())
        assertEquals(listOf("user", "assistant", "user"), (0 until 3).map { ms.getJSONObject(it).getString("role") })
    }

    @Test fun nousAndOpenRouter() {
        val n = Requests.chat(backend(Providers.NOUS), chat)
        assertEquals("https://inference-api.nousresearch.com/v1/chat/completions", n.url)
        assertEquals("Bearer sk-test", n.headers["Authorization"])
        val o = Requests.chat(backend(Providers.OPENROUTER), chat)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", o.url)
        assertEquals("Etesian Glance", o.headers["X-Title"])
        assertEquals("https://openrouter.ai/api/v1/models", Requests.models(backend(Providers.OPENROUTER)).single().url)
    }

    @Test fun ollamaNoKeyItsOwnModelList() {
        val b = backend(Providers.OLLAMA, "192.168.1.5:11434/", key = "ignored")
        val r = Requests.chat(b, chat)
        assertEquals("http://192.168.1.5:11434/v1/chat/completions", r.url)
        assertNull(r.headers["Authorization"])
        assertEquals(listOf("http://192.168.1.5:11434/api/tags", "http://192.168.1.5:11434/v1/models"), Requests.models(b).map { it.url })
    }

    @Test fun openWebUiUsesItsOwnApi() {
        val b = backend(Providers.OPEN_WEBUI, "https://chat.home.lan")
        assertEquals("https://chat.home.lan/api/chat/completions", Requests.chat(b, chat).url)
        assertEquals("Bearer sk-test", Requests.chat(b, chat).headers["Authorization"])
        assertEquals("https://chat.home.lan/api/models", Requests.models(b).single().url)
    }

    @Test fun customKeyOptional() {
        val b = backend(Providers.CUSTOM, "http://10.0.0.2:8080/v1", key = "")
        assertEquals("http://10.0.0.2:8080/v1/chat/completions", Requests.chat(b, chat).url)
        assertNull(Requests.chat(b, chat).headers["Authorization"])
        assertEquals("http://10.0.0.2:8080/v1/models", Requests.models(b).single().url)
    }

    @Test fun emptyUrlTakesThePresets() {
        assertEquals("https://api.anthropic.com/v1/models", Requests.models(backend(Providers.ANTHROPIC)).single().url)
        assertEquals("2023-06-01", Requests.models(backend(Providers.ANTHROPIC)).single().headers["anthropic-version"])
    }

    @Test fun everyPresetIsComplete() {
        assertEquals(9, Providers.all.map { it.id }.toSet().size)
        // the HTTP ones; "On this phone" has no address
        Providers.all.filter { it.style != ApiStyle.ON_DEVICE }.forEach { p ->
            assertTrue(p.id, p.defaultUrl.startsWith("http"))
            assertTrue(p.id, p.chatPath.startsWith("/"))
        }
        assertEquals(Providers.CUSTOM, Providers.of("unknown").id)
    }

    @Test fun modelListsOfEveryShape() {
        // OpenAI, OpenRouter, Nous, llama.cpp.
        assertEquals(listOf("gpt-4o", "o3"), Requests.parseModels("""{"object":"list","data":[{"id":"o3","object":"model"},{"id":"gpt-4o"}]}""").map { it.id })
        // Anthropic: display names.
        val a = Requests.parseModels("""{"data":[{"type":"model","id":"claude-x-1","display_name":"Claude X"}],"has_more":false}""")
        assertEquals(Requests.Model("claude-x-1", "Claude X"), a.single())
        // Ollama's tags.
        assertEquals(listOf("hermes3:8b", "llama3.2:latest"),
            Requests.parseModels("""{"models":[{"name":"llama3.2:latest","model":"llama3.2:latest","size":1},{"name":"hermes3:8b","model":"hermes3:8b"}]}""").map { it.id })
        // Open WebUI: names of workspace models.
        val w = Requests.parseModels("""{"data":[{"id":"my-helper","name":"My helper","owned_by":"openai"},{"id":"my-helper","name":"dup"}]}""")
        assertEquals(listOf(Requests.Model("my-helper", "My helper")), w)
    }

    @Test fun errorMessages() {
        assertEquals("Invalid key", Requests.errorMessage("""{"error":{"message":"Invalid key","type":"auth"}}"""))
        assertEquals("model 'x' not found", Requests.errorMessage("""{"error":"model 'x' not found"}"""))
        assertEquals("Not authenticated", Requests.errorMessage("""{"detail":"Not authenticated"}"""))
        assertNull(Requests.errorMessage("<html>"))
    }

    @Test fun keyNeverInToString() {
        assertFalse(backend(Providers.OPENAI, key = "sk-secret").toString().contains("sk-secret"))
    }
}

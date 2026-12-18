package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** What Cloud Companion's GET /phe/ai says, and the backend it makes. */
class CloudCompanionTest {
    private val fresh = Backend("c1", Providers.CLOUD_COMPANION, "Cloud Companion", "", "")

    @Test fun notConfigured() {
        val ai = CloudCompanion.parse("""{"configured":false}""")
        assertFalse(ai.configured)
        assertEquals(fresh, CloudCompanion.apply(fresh, ai))
    }

    @Test fun anOlderServersOpenWebUiFillsTheAddressAndNeedsAKey() {
        val ai = CloudCompanion.parse("""{"configured":true,"kind":"open-webui","url":"http://192.168.1.248:3000/","reachable":true}""")
        assertTrue(ai.configured && ai.reachable); assertEquals(null, ai.gateway)
        val b = CloudCompanion.apply(fresh, ai)
        assertEquals(Providers.OPEN_WEBUI, b.provider); assertEquals("http://192.168.1.248:3000", b.baseUrl)
        assertTrue(b.preset.keyRequired)
        assertEquals("http://192.168.1.248:3000/api/chat/completions", Requests.chat(b.copy(model = "qwen3:1.7b"), listOf(Message(Message.USER, "hi"))).url)
        assertEquals("http://192.168.1.248:3000/api/models", Requests.models(b).single().url)
    }

    @Test fun ollamaBecomesTheOllamaPreset() {
        val b = CloudCompanion.apply(fresh.copy(label = "Home models"),
            CloudCompanion.parse("""{"configured":true,"kind":"ollama","url":"http://10.0.0.5:11434","reachable":false}"""))
        assertEquals(Providers.OLLAMA, b.provider); assertEquals("Home models", b.label)
        assertEquals("http://10.0.0.5:11434/v1/chat/completions", Requests.chat(b.copy(model = "m"), listOf(Message(Message.USER, "hi"))).url)
        assertEquals(Auth.NONE, b.preset.auth)
    }

    @Test fun answersThatMakeNoSense() {
        for (body in listOf("not json", """{"configured":true,"kind":"open-webui"}""")) {
            try { CloudCompanion.parse(body); fail(body) } catch (e: AiException) { assertTrue(e.message!!.isNotEmpty()) }
        }
        assertEquals("This phone is not signed in to Cloud Companion", CloudCompanion.httpError(403))
    }

    private val withGateway = """{"configured":true,
        "gateway":{"path":"/phe/ai/v1/","url":"https://cloud.example.org/phe/ai/v1",
                   "providers":[{"id":"local","kind":"ollama","name":"This server"},{"id":"nous","kind":"nous","name":"Nous Portal"}]},
        "kind":"open-webui","url":"http://192.168.1.20:3000","reachable":true}"""

    @Test fun theGatewayGoesThroughTheCompanionAppWithoutAKey() {
        val ai = CloudCompanion.parse(withGateway)
        assertEquals(CcGateway("/phe/ai/v1", "https://cloud.example.org/phe/ai/v1", mapOf("local" to "This server", "nous" to "Nous Portal")), ai.gateway)
        val b = CloudCompanion.apply(fresh, ai).copy(key = "left-over")
        assertEquals(Providers.CLOUD_COMPANION, b.provider); assertEquals("companion:/phe/ai/v1", b.baseUrl)
        assertTrue(CloudCompanion.viaBridge(b))
        val r = Requests.chat(b.copy(model = "nous/Hermes-4-70B"), listOf(Message(Message.USER, "hi")))
        assertEquals("companion:/phe/ai/v1/chat/completions", r.url)
        assertFalse("the phone's signature signs it in", "Authorization" in r.headers)
        assertEquals("companion:/phe/ai/v1/models", Requests.models(b).single().url)
    }

    @Test fun aTypedGatewayAddressUsesTheServersApiKey() {
        val b = fresh.copy(baseUrl = "https://cloud.example.org/phe/ai/v1", key = "phe_k1", model = "local/qwen3:1.7b")
        val r = Requests.chat(b, listOf(Message(Message.USER, "hi")))
        assertEquals("https://cloud.example.org/phe/ai/v1/chat/completions", r.url)
        assertEquals("Bearer phe_k1", r.headers["Authorization"])
        assertFalse(CloudCompanion.viaBridge(b))
    }

    @Test fun gatewayModelsShowTheirService() {
        CloudCompanion.parse(withGateway)
        assertEquals("Hermes-4-70B · Nous Portal", CloudCompanion.modelName(fresh, "nous/Hermes-4-70B"))
        assertEquals("qwen3:1.7b · This server", CloudCompanion.modelName(fresh, "local/qwen3:1.7b"))
        assertEquals("openai/gpt-5 · openrouter", CloudCompanion.modelName(fresh, "openrouter/openai/gpt-5"))
        assertEquals("plain", CloudCompanion.modelName(fresh, "plain"))
        val other = fresh.copy(provider = Providers.OPENROUTER)
        assertEquals("openai/gpt-5", CloudCompanion.modelName(other, "openai/gpt-5"))
    }

    @Test fun aBuildWithoutTheCompanionAppHasNoBridge() {
        // Gradle builds leave app/src/companion out: the preset then takes a typed address
        CloudCompanion.bridge = null
        assertEquals(null, CloudCompanion.bridge)
    }
}

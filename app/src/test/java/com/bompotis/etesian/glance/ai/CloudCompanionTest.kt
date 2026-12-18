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

    @Test fun openWebUiFillsTheAddressAndNeedsAKey() {
        val ai = CloudCompanion.parse("""{"configured":true,"kind":"open-webui","url":"http://192.168.1.248:3000/","reachable":true}""")
        assertTrue(ai.configured && ai.reachable)
        val b = CloudCompanion.apply(fresh, ai)
        assertEquals(Providers.CLOUD_COMPANION, b.provider); assertEquals("http://192.168.1.248:3000", b.baseUrl)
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

    @Test fun aBuildWithoutTheCompanionAppHasNoBridge() {
        // Gradle builds leave app/src/companion out: the preset then takes a typed address
        CloudCompanion.bridge = null
        assertEquals(null, CloudCompanion.bridge)
    }
}

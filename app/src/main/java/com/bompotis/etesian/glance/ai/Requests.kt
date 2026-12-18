package com.bompotis.etesian.glance.ai

import org.json.JSONArray
import org.json.JSONObject

/** An HTTP request, before it is sent: kept plain so tests can look at every part. */
data class Request(val method: String, val url: String, val headers: Map<String, String>, val body: String? = null)

/** What each preset's API wants: the URLs, the headers and the body, and what its answers look like. */
object Requests {
    /** Anthropic needs it; enough for a long answer on a phone. */
    const val MAX_TOKENS = 4096

    /** The base without a trailing slash; a bare host gets http:// (servers at home rarely have certificates). */
    fun base(b: Backend): String {
        val u = b.baseUrl.trim().ifEmpty { b.preset.defaultUrl }.trimEnd('/')
        if (u.startsWith(CloudCompanion.SCHEME)) return u
        return if (u.startsWith("http://") || u.startsWith("https://")) u else "http://$u"
    }

    fun headers(b: Backend): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("User-Agent", "EtesianGlance")
        val key = b.key.trim()
        // through the Companion app the phone's signature is the sign-in: no key
        if (!b.baseUrl.trim().startsWith(CloudCompanion.SCHEME)) when (b.preset.auth) {
            Auth.BEARER -> if (key.isNotEmpty()) put("Authorization", "Bearer $key")
            Auth.X_API_KEY -> if (key.isNotEmpty()) put("x-api-key", key)
            Auth.NONE -> {}
        }
        putAll(b.preset.headers)
    }

    /**
     * A streamed chat: [messages] as they are; the backend's system prompt first (Anthropic: its own field). [tools]
     * are offered when there are any; earlier tool calls and results ([ToolJson]) go back in each API's own shape.
     */
    fun chat(b: Backend, messages: List<Message>, model: String = b.model, tools: List<ToolSpec> = emptyList()): Request {
        val system = (listOf(b.systemPrompt) + messages.filter { it.role == Message.SYSTEM }.map { it.content })
            .map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val turns = messages.filter { it.role != Message.SYSTEM }
        val body = JSONObject().put("model", model).put("stream", true)
        when (b.preset.style) {
            ApiStyle.OPENAI_CHAT -> {
                body.put("messages", JSONArray().apply {
                    if (system.isNotEmpty()) put(JSONObject().put("role", "system").put("content", system))
                    turns.forEach { put(openAiMessage(it)) }
                })
                if (tools.isNotEmpty()) body.put("tools", JSONArray().apply {
                    tools.forEach { t ->
                        put(JSONObject().put("type", "function").put("function",
                            JSONObject().put("name", t.name).put("description", t.description).put("parameters", t.schema)))
                    }
                })
            }
            ApiStyle.ANTHROPIC_MESSAGES -> {
                body.put("max_tokens", MAX_TOKENS)
                if (system.isNotEmpty()) body.put("system", system)
                body.put("messages", anthropicMessages(turns))
                if (tools.isNotEmpty()) body.put("tools", JSONArray().apply {
                    tools.forEach { t -> put(JSONObject().put("name", t.name).put("description", t.description).put("input_schema", t.schema)) }
                })
            }
            ApiStyle.ON_DEVICE -> throw AiException("A model on the phone takes no HTTP request")
        }
        return Request("POST", base(b) + b.preset.chatPath, headers(b) + ("Accept" to "text/event-stream"), body.toString())
    }

    private fun openAiMessage(m: Message): JSONObject {
        ToolJson.of(m)?.let { (call, _) -> return JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", m.content) }
        val calls = if (m.role == Message.ASSISTANT) ToolJson.calls(m) else emptyList()
        val o = JSONObject().put("role", m.role)
        if (calls.isEmpty()) return o.put("content", m.content)
        o.put("content", if (m.content.isEmpty()) JSONObject.NULL else m.content)
        return o.put("tool_calls", JSONArray().apply {
            calls.forEach { put(JSONObject().put("id", it.id).put("type", "function")
                .put("function", JSONObject().put("name", it.name).put("arguments", it.arguments.ifBlank { "{}" }))) }
        })
    }

    /** Anthropic: tool calls are tool_use blocks of the answer; results are tool_result blocks of one user turn. */
    private fun anthropicMessages(turns: List<Message>): JSONArray {
        val out = JSONArray()
        var results: JSONArray? = null
        fun flush() { results?.let { out.put(JSONObject().put("role", "user").put("content", it)) }; results = null }
        for (m in turns) {
            val tool = ToolJson.of(m)
            if (tool != null) {
                val (call, error) = tool
                (results ?: JSONArray().also { results = it }).put(JSONObject().put("type", "tool_result")
                    .put("tool_use_id", call.id).put("content", m.content).apply { if (error) put("is_error", true) })
                continue
            }
            flush()
            val calls = if (m.role == Message.ASSISTANT) ToolJson.calls(m) else emptyList()
            if (calls.isEmpty()) { out.put(JSONObject().put("role", m.role).put("content", m.content)); continue }
            out.put(JSONObject().put("role", "assistant").put("content", JSONArray().apply {
                if (m.content.isNotEmpty()) put(JSONObject().put("type", "text").put("text", m.content))
                calls.forEach { put(JSONObject().put("type", "tool_use").put("id", it.id).put("name", it.name).put("input", it.args())) }
            }))
        }
        flush()
        return out
    }

    /** Where the models are listed; Ollama's second choice is its OpenAI-compatible list. */
    fun models(b: Backend): List<Request> {
        val h = headers(b) - "Content-Type"
        val base = base(b)
        return when (b.preset.models) {
            ModelListing.OPENAI_MODELS, ModelListing.ANTHROPIC_MODELS -> listOf(Request("GET", "$base/models", h))
            ModelListing.OLLAMA_TAGS -> listOf(Request("GET", "$base/api/tags", h), Request("GET", "$base/v1/models", h))
            ModelListing.OPEN_WEBUI_MODELS -> listOf(Request("GET", "$base/api/models", h))
            ModelListing.ON_DEVICE_FILES -> emptyList()
        }
    }

    /** A model: its id for requests, a name to show. */
    data class Model(val id: String, val name: String = id)

    /** The models in a list answer, in any of the shapes the presets give, sorted by name. */
    fun parseModels(body: String): List<Model> {
        val o = JSONObject(body)
        val out = ArrayList<Model>()
        o.optJSONArray("data")?.let { a ->
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                val id = m.optString("id")
                if (id.isEmpty()) continue
                out += Model(id, m.optString("display_name").ifEmpty { m.optString("name") }.ifEmpty { id })
            }
        }
        // Ollama's tags.
        o.optJSONArray("models")?.let { a ->
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                val id = m.optString("model").ifEmpty { m.optString("name") }
                if (id.isEmpty()) continue
                out += Model(id, m.optString("name").ifEmpty { id })
            }
        }
        return out.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    /** The message in an error answer: {"error": {"message"}} (OpenAI, Anthropic), {"error": "..."}, {"detail": "..."}. */
    fun errorMessage(body: String): String? = runCatching {
        val o = JSONObject(body)
        o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() }
            ?: o.optString("error").takeIf { it.isNotEmpty() && !it.startsWith("{") }
            ?: o.optString("detail").takeIf { it.isNotEmpty() }
            ?: o.optString("message").takeIf { it.isNotEmpty() }
    }.getOrNull()
}

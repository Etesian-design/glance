package com.bompotis.etesian.glance.ai

import org.json.JSONObject

/** What a streamed answer gives, piece by piece. */
sealed class Chunk {
    data class Text(val text: String) : Chunk()
    object Done : Chunk()
    data class Error(val message: String) : Chunk()
    /** A tool call begins (its [index] in the answer); OpenAI may send [id] and [name] with its first piece only. */
    data class ToolStart(val index: Int, val id: String, val name: String) : Chunk()
    /** A piece of a tool call's arguments (JSON text, in pieces). */
    data class ToolArgs(val index: Int, val json: String) : Chunk()
    /** Why the model stopped: "tool_calls" / "tool_use" when it waits for tool results. */
    data class Stop(val reason: String) : Chunk()
}

/**
 * Server-sent events, fed as the bytes come (any split, even inside a line or a character's lines): each complete
 * event goes to [onEvent] with its name ("" when it has none) and its data lines joined.
 */
class SseParser(private val onEvent: (event: String, data: String) -> Unit) {
    private val line = StringBuilder()
    private var event = ""
    private val data = StringBuilder()
    private var hasData = false
    private var lastCr = false

    fun feed(text: CharSequence) {
        for (ch in text) {
            if (lastCr) { lastCr = false; if (ch == '\n') continue }
            when (ch) {
                '\r' -> { lastCr = true; endLine() }
                '\n' -> endLine()
                else -> line.append(ch)
            }
        }
    }

    /** The stream ended: an event still open is dispatched. */
    fun finish() { if (line.isNotEmpty()) endLine(); dispatch() }

    private fun endLine() {
        val l = line.toString(); line.setLength(0)
        if (l.isEmpty()) { dispatch(); return }
        if (l.startsWith(":")) return
        val name = l.substringBefore(':')
        var value = if (':' in l) l.substringAfter(':') else ""
        if (value.startsWith(" ")) value = value.substring(1)
        when (name) {
            "event" -> event = value
            "data" -> { if (hasData) data.append('\n'); data.append(value); hasData = true }
        }
    }

    private fun dispatch() {
        if (hasData) onEvent(event, data.toString())
        event = ""; data.setLength(0); hasData = false
    }
}

/** Turns one API style's events into [Chunk]s. */
object Events {
    /** The first chunk of an event (tests of plain text). */
    fun read(style: ApiStyle, event: String, data: String): Chunk? = all(style, event, data).firstOrNull()

    fun all(style: ApiStyle, event: String, data: String): List<Chunk> = when (style) {
        ApiStyle.OPENAI_CHAT -> openAi(data)
        ApiStyle.ANTHROPIC_MESSAGES -> listOfNotNull(anthropic(event, data))
        ApiStyle.ON_DEVICE -> emptyList()
    }

    /**
     * `data: {"choices":[{"delta":{"content":"…", "tool_calls":[{"index","id","function":{"name","arguments"}}]},
     * "finish_reason"}]}` until `data: [DONE]`; errors as {"error": …}.
     */
    private fun openAi(data: String): List<Chunk> {
        val d = data.trim()
        if (d == "[DONE]") return listOf(Chunk.Done)
        val o = runCatching { JSONObject(d) }.getOrNull() ?: return emptyList()
        if (o.has("error")) return listOf(Chunk.Error(Requests.errorMessage(d) ?: "The server reported an error"))
        val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: return emptyList()
        val out = ArrayList<Chunk>()
        val delta = choice.optJSONObject("delta")
        delta?.let { if (it.isNull("content")) null else it.optString("content") }?.takeIf { it.isNotEmpty() }?.let { out += Chunk.Text(it) }
        delta?.optJSONArray("tool_calls")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                val index = t.optInt("index", i)
                val f = t.optJSONObject("function")
                val id = if (t.isNull("id")) "" else t.optString("id")
                val name = if (f == null || f.isNull("name")) "" else f.optString("name")
                if (id.isNotEmpty() || name.isNotEmpty()) out += Chunk.ToolStart(index, id, name)
                val args = if (f == null || f.isNull("arguments")) "" else f.optString("arguments")
                if (args.isNotEmpty()) out += Chunk.ToolArgs(index, args)
            }
        }
        if (!choice.isNull("finish_reason")) choice.optString("finish_reason").takeIf { it.isNotEmpty() }?.let { out += Chunk.Stop(it) }
        return out
    }

    /**
     * `content_block_delta` with a `text_delta` or `input_json_delta`, `content_block_start` of a `tool_use`,
     * `message_delta` with the stop reason, until `message_stop`; `error` events carry a message.
     */
    private fun anthropic(event: String, data: String): Chunk? {
        val o = runCatching { JSONObject(data) }.getOrNull() ?: return null
        return when (event.ifEmpty { o.optString("type") }) {
            "content_block_start" -> o.optJSONObject("content_block")?.takeIf { it.optString("type") == "tool_use" }
                ?.let { Chunk.ToolStart(o.optInt("index"), it.optString("id"), it.optString("name")) }
            "content_block_delta" -> o.optJSONObject("delta")?.let { d ->
                when (d.optString("type")) {
                    "text_delta" -> d.optString("text").takeIf { it.isNotEmpty() }?.let { Chunk.Text(it) }
                    "input_json_delta" -> d.optString("partial_json").takeIf { it.isNotEmpty() }?.let { Chunk.ToolArgs(o.optInt("index"), it) }
                    else -> null
                }
            }
            "message_delta" -> o.optJSONObject("delta")?.optString("stop_reason")?.takeIf { it.isNotEmpty() && it != "null" }?.let { Chunk.Stop(it) }
            "message_stop" -> Chunk.Done
            "error" -> Chunk.Error(o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() } ?: "The server reported an error")
            else -> null
        }
    }
}

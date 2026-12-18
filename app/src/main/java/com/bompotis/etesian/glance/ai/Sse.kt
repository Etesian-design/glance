package com.bompotis.etesian.glance.ai

import org.json.JSONObject

/** What a streamed answer gives, piece by piece. */
sealed class Chunk {
    data class Text(val text: String) : Chunk()
    object Done : Chunk()
    data class Error(val message: String) : Chunk()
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
    fun read(style: ApiStyle, event: String, data: String): Chunk? = when (style) {
        ApiStyle.OPENAI_CHAT -> openAi(data)
        ApiStyle.ANTHROPIC_MESSAGES -> anthropic(event, data)
    }

    /** `data: {"choices":[{"delta":{"content":"…"}}]}` until `data: [DONE]`; errors as {"error": …}. */
    private fun openAi(data: String): Chunk? {
        val d = data.trim()
        if (d == "[DONE]") return Chunk.Done
        val o = runCatching { JSONObject(d) }.getOrNull() ?: return null
        if (o.has("error")) return Chunk.Error(Requests.errorMessage(d) ?: "The server reported an error")
        val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: return null
        val text = choice.optJSONObject("delta")?.let { if (it.isNull("content")) null else it.optString("content") }
        return text?.takeIf { it.isNotEmpty() }?.let { Chunk.Text(it) }
    }

    /** `content_block_delta` with a `text_delta`, until `message_stop`; `error` events carry a message. */
    private fun anthropic(event: String, data: String): Chunk? {
        val o = runCatching { JSONObject(data) }.getOrNull() ?: return null
        return when (event.ifEmpty { o.optString("type") }) {
            "content_block_delta" -> o.optJSONObject("delta")?.takeIf { it.optString("type") == "text_delta" }
                ?.optString("text")?.takeIf { it.isNotEmpty() }?.let { Chunk.Text(it) }
            "message_stop" -> Chunk.Done
            "error" -> Chunk.Error(o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() } ?: "The server reported an error")
            else -> null
        }
    }
}

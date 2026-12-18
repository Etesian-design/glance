package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class SseTest {
    private fun events(vararg pieces: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val p = SseParser { e, d -> out += e to d }
        pieces.forEach { p.feed(it) }
        p.finish()
        return out
    }

    private fun chunks(style: ApiStyle, vararg pieces: String): List<Chunk> =
        // the text and the end; why it stopped is ToolsTest's
        events(*pieces).flatMap { (e, d) -> Events.all(style, e, d) }.filter { it !is Chunk.Stop }

    @Test fun eventsSplitAnywhere() {
        val whole = "event: a\ndata: {\"x\":1}\n\n: keep-alive\n\ndata: one\ndata: two\n\n"
        val expected = listOf("a" to "{\"x\":1}", "" to "one\ntwo")
        assertEquals(expected, events(whole))
        // Every split point, and one character at a time.
        for (i in whole.indices) assertEquals(expected, events(whole.substring(0, i), whole.substring(i)))
        assertEquals(expected, events(*whole.map { it.toString() }.toTypedArray()))
    }

    @Test fun crlfAndNoSpaceAfterColon() {
        assertEquals(listOf("" to "x"), events("data:x\r\n\r\n"))
        assertEquals(listOf("" to "x"), events("data: x\r", "\n\r", "\n"))
    }

    @Test fun lastEventWithoutBlankLineStillCounts() {
        assertEquals(listOf("" to "[DONE]"), events("data: [DONE]"))
    }

    @Test fun openAiDeltasUntilDone() {
        val stream = """
            data: {"id":"1","choices":[{"index":0,"delta":{"role":"assistant","content":""}}]}

            data: {"id":"1","choices":[{"index":0,"delta":{"content":"Hel"}}]}

            data: {"id":"1","choices":[{"index":0,"delta":{"content":"lo"}}]}

            data: {"id":"1","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

        """.trimIndent()
        val c = chunks(ApiStyle.OPENAI_CHAT, stream.substring(0, 77), stream.substring(77))
        assertEquals(listOf(Chunk.Text("Hel"), Chunk.Text("lo"), Chunk.Done), c)
    }

    @Test fun openAiNullContentAndErrors() {
        assertEquals(emptyList<Chunk>(), chunks(ApiStyle.OPENAI_CHAT, "data: {\"choices\":[{\"delta\":{\"content\":null}}]}\n\n"))
        assertEquals(listOf(Chunk.Error("Rate limited")),
            chunks(ApiStyle.OPENAI_CHAT, "data: {\"error\":{\"message\":\"Rate limited\",\"code\":429}}\n\n"))
    }

    @Test fun anthropicTextDeltasUntilStop() {
        val stream = """
            event: message_start
            data: {"type":"message_start","message":{"id":"m","role":"assistant","content":[]}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

            event: ping
            data: {"type": "ping"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":" there"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}

            event: message_stop
            data: {"type":"message_stop"}

        """.trimIndent()
        for (i in listOf(1, 150, 333, stream.length - 3))
            assertEquals(listOf(Chunk.Text("Hi"), Chunk.Text(" there"), Chunk.Done),
                chunks(ApiStyle.ANTHROPIC_MESSAGES, stream.substring(0, i), stream.substring(i)))
    }

    @Test fun anthropicErrorEvent() {
        assertEquals(listOf(Chunk.Error("Overloaded")), chunks(ApiStyle.ANTHROPIC_MESSAGES,
            "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}\n\n"))
    }

    @Test fun anthropicIgnoresUnknownDeltas() {
        assertEquals(emptyList<Chunk>(), chunks(ApiStyle.ANTHROPIC_MESSAGES,
            "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"hm\"}}\n\n"))
    }
}

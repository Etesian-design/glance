package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnsTest {
    private val u1 = Message(Message.USER, "hi")
    private val u2 = Message(Message.USER, "and then?")
    private val tools = emptyList<ToolSpec>()

    @Test fun carriesOnWhileTheChatOnlyGrows() {
        val t = Turns()
        assertFalse(t.carriesOn("sys", tools, listOf(u1)))
        t.answered("sys", tools, listOf(u1), Reply("Hello! "))
        assertTrue(t.carriesOn("sys", tools, listOf(u1, Message(Message.ASSISTANT, "Hello!"), u2)))
    }

    @Test fun startsOverOnAnythingElse() {
        val t = Turns()
        fun seen() = t.answered("sys", tools, listOf(u1), Reply("Hello!"))
        seen(); assertFalse(t.carriesOn("sys", tools, listOf(u1, Message(Message.ASSISTANT, "Edited"), u2)))
        seen(); assertFalse(t.carriesOn("other", tools, listOf(u1, Message(Message.ASSISTANT, "Hello!"), u2)))
        seen(); assertFalse(t.carriesOn("sys", tools, listOf(u2)))   // regenerated or another chat
        seen(); assertFalse(t.carriesOn("sys", tools, listOf(u1, Message(Message.ASSISTANT, "Hello!"), u2, u2)))
        // forgotten once it said no
        assertFalse(t.carriesOn("sys", tools, listOf(u1, Message(Message.ASSISTANT, "Hello!"), u2)))
    }

    @Test fun aToolsResultCarriesOn() {
        val t = Turns()
        val call = ToolCall("local-0-1", "search_phone", """{"q":"x"}""")
        t.answered("sys", tools, listOf(u1), Reply("", listOf(call)))
        val asked = Message(Message.ASSISTANT, "", ToolJson.calls(listOf(call.copy(id = "other-id"))))
        val result = ToolJson.result(call, ToolResult("found"))
        assertTrue(t.carriesOn("sys", tools, listOf(u1, asked, result)))
    }
}

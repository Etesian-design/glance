package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Messaging is given for each message (docs/ai-chats-contract.md). */
class ChatsProviderTest {
    private fun st(id: Long, m: Message) = Stored(id, 7, m, 1000L + id)

    @Test fun userAndAnswerAsTheyAre() {
        assertArrayEquals(arrayOf<Any?>(1L, "user", "hi", "", 0, 1001L, ""), ChatRows.row(st(1, Message(Message.USER, "hi")), null))
        assertArrayEquals(arrayOf<Any?>(2L, "assistant", "**hello**", "", 0, 1002L, "<p><b>hello</b></p>"),
            ChatRows.row(st(2, Message(Message.ASSISTANT, "**hello**")), null))
    }

    @Test fun anAnswerStillBeingWrittenShowsItsTextSoFar() {
        assertEquals("Paris is", ChatRows.row(st(3, Message(Message.ASSISTANT, "")), "Paris is")!![2])
        // an empty answer with nothing yet stays (the screen shows it as being written)
        assertEquals("", ChatRows.row(st(3, Message(Message.ASSISTANT, "")), null)!![2])
    }

    @Test fun anAnswerThatOnlyCalledToolsIsLeftOut() {
        val call = ToolCall("c1", "search_phone", """{"query":"anna"}""")
        assertNull(ChatRows.row(st(4, Message(Message.ASSISTANT, "", ToolJson.calls(listOf(call)))), null))
    }

    @Test fun aToolStepIsItsLineWithWhatItWasGivenAndGaveBack() {
        val call = ToolCall("c1", "search_phone", """{"query":"anna"}""")
        val r = ChatRows.row(st(5, ToolJson.result(call, ToolResult("""[{"title":"Anna"}]"""), "Searched the phone for “anna”")), null)!!
        assertEquals("tool", r[1]); assertEquals("Searched the phone for “anna”", r[2]); assertEquals(0, r[4])
        val detail = r[3] as String
        assertTrue(detail, detail.startsWith("Given\n{") && detail.contains("\"query\": \"anna\"") && detail.contains("Gave back\n[") && detail.contains("\"title\": \"Anna\""))
    }

    @Test fun aRefusedToolIsAnErrorNamedByItsTool() {
        val r = ChatRows.row(st(6, ToolJson.result(ToolCall("c2", "open_url", "{}"), ToolResult("The user did not allow this", true))), null)!!
        assertEquals("open_url", r[2]); assertEquals(1, r[4])
    }

    @Test fun answersAsSimpleHtmlForAnotherApp() {
        val h = Markdown.html("# Title\n\nSome *it* and `x<y`\n\n- one\n\n```\na  b\n```\n\n[site](https://e.org)")
        assertTrue(h, h.contains("<p><b>Title</b></p>") && h.contains("<i>it</i>") && h.contains("<tt>x&lt;y</tt>"))
        assertTrue(h, h.contains("• one") && h.contains("<tt>a&nbsp; b</tt>") && h.contains("<a href=\"https://e.org\">site</a>"))
    }

    @Test fun longResultsAreCut() {
        assertTrue(ChatRows.detail("{}", "x".repeat(10_000)).length < 4100)
    }
}

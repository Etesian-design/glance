package com.bompotis.etesian.glance.ai

import com.bompotis.etesian.glance.ai.Markdown.Block
import com.bompotis.etesian.glance.ai.Markdown.Run
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test fun blocks() {
        val b = Markdown.parse("# Title\n\nSome text\nmore\n\n- one\n- two\n  carried\n1. first\n> quoted\n---\n```kotlin\nval x = 1\n```")
        assertEquals(Block.Heading(1, listOf(Run("Title"))), b[0])
        assertEquals(Block.Paragraph(listOf(Run("Some text\nmore"))), b[1])
        assertEquals(Block.Item("•", 0, listOf(Run("one"))), b[2])
        assertEquals(Block.Item("•", 0, listOf(Run("two"), Run(" "), Run("carried"))), b[3])
        assertEquals(Block.Item("1.", 0, listOf(Run("first"))), b[4])
        assertEquals(Block.Quote(listOf(Run("quoted"))), b[5])
        assertEquals(Block.Rule, b[6])
        assertEquals(Block.Code("kotlin", "val x = 1"), b[7])
    }

    @Test fun inline() {
        assertEquals(listOf(Run("a "), Run("b", bold = true), Run(" "), Run("c", italic = true), Run(" "), Run("d", code = true), Run(" "), Run("e", strike = true)),
            Markdown.inline("a **b** *c* `d` ~~e~~"))
        assertEquals(listOf(Run("see "), Run("here", link = "https://x.org/a"), Run(".")), Markdown.inline("see [here](https://x.org/a)."))
        assertEquals(listOf(Run("go "), Run("https://x.org/b", link = "https://x.org/b"), Run(".")), Markdown.inline("go https://x.org/b."))
        // not markup
        assertEquals(listOf(Run("snake_case_name and 2 * 3")), Markdown.inline("snake_case_name and 2 * 3"))
        assertEquals(listOf(Run("[x](javascript:alert(1))")), Markdown.inline("[x](javascript:alert(1))"))
    }

    @Test fun halfWrittenWhileStreaming() {
        assertEquals(listOf(Block.Paragraph(listOf(Run("so **bo")))), Markdown.parse("so **bo"))
        assertEquals(listOf(Block.Paragraph(listOf(Run("code:"))), Block.Code("py", "print(1)")), Markdown.parse("code:\n```py\nprint(1)"))
    }
}

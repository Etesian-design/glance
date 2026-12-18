package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The store's own logic (SQLite itself needs a phone): titles, the FTS query, snippets; and when Ask as you type asks. */
class ChatStoreTest {
    @Test fun titleIsTheFirstPromptOnOneLine() {
        assertEquals("What is the capital of Greece?", ChatStore.title("  What is the\ncapital of   Greece?  "))
        val long = ChatStore.title("word ".repeat(40))
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 81)
        assertFalse(long.contains("wor…"))
    }

    @Test fun ftsQueryPrefixesEveryWordAndDropsSyntax() {
        assertEquals("\"mar\"* \"ka\"*", ChatStore.ftsQuery("Mar ka"))
        assertEquals("\"c\"* \"code\"* \"or\"*", ChatStore.ftsQuery("c++ \"code\" OR*"))
        assertEquals("\"αθήνα\"*", ChatStore.ftsQuery("Αθήνα"))
        assertNull(ChatStore.ftsQuery("  -* \" "))
    }

    @Test fun snippetAroundTheWords() {
        val text = "A ".repeat(100) + "the photosynthesis step happens in leaves " + "B ".repeat(100)
        val s = ChatStore.snippet(text, "photo")
        assertTrue(s, s.contains("photosynthesis"))
        assertTrue(s.startsWith("…") && s.endsWith("…"))
        assertEquals("short text", ChatStore.snippet("short\ntext", "nothing"))
    }

    @Test fun askAsYouTypeWaitsForAQuestion() {
        assertFalse(AskSource.worthAsking("weather"))
        assertFalse(AskSource.worthAsking("maria karra"))
        assertTrue(AskSource.worthAsking("how tall is"))
        assertTrue(AskSource.worthAsking("why?"))
        assertFalse(AskSource.worthAsking("?"))
        assertFalse(AskSource.worthAsking("a - b"))
    }
}

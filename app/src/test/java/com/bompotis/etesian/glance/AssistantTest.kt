package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.AskSource
import com.bompotis.etesian.glance.search.Assistant
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.Permit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The assistant is Etesian Messaging's: Glance asks through its agents API (search/Assistant.kt), here a fake one. */
class AssistantTest {
    private val standalone = Messaging.Provider("com.bompotis.etesian.messaging.agents", "com.bompotis.etesian.messaging", true)
    private val rom = Messaging.Provider("com.android.messaging.agents", "com.android.messaging", true)
    private val stranger = Messaging.Provider("com.bompotis.etesian.messaging.agents", "com.bompotis.etesian.messaging", false)

    private class Fake(val installed: List<Messaging.Provider>, val sms: String? = null,
                       val answers: (method: String, arg: String?, extras: Map<String, String>) -> Map<String, Any?>? = { _, _, _ -> null },
                       val rows: List<Map<String, Any?>>? = emptyList(), val extras: Map<String, Any?> = emptyMap(), val body: () -> InputStream = { ByteArrayInputStream(ByteArray(0)) }) : Assistant.Phone {
        val asked = ArrayList<String>()
        override fun providers() = installed
        override fun defaultSmsApp() = sms
        override fun call(authority: String, method: String, arg: String?, extras: Map<String, String>): Map<String, Any?>? {
            synchronized(asked) { asked += listOfNotNull(authority, method, arg, extras.toSortedMap().toString()).joinToString(" ") }
            return answers(method, arg, extras)
        }
        override fun chats(authority: String, query: String, limit: Int): Permit.Answer? {
            asked += "$authority chats?q=$query&limit=$limit"; return rows?.let { Permit.Answer(it, extras) }
        }
        override fun stream(uri: String): InputStream { asked += "open $uri"; return body() }
    }

    private val on = mapOf<String, Any?>("enabled" to true, "backend" to "b1", "backend_label" to "Claude", "model" to "m1")

    @Test fun noMessagingMeansNoAssistant() {
        val phone = Fake(emptyList())
        assertNull(Assistant.enabled(phone))
        assertTrue(Assistant.chats(phone, "dinner plans", 8) { _, _ -> Intent() }.isEmpty())
        assertNull(Assistant.save(phone, "q", "a", "", ""))
        assertEquals("Etesian Messaging is not installed", runCatching { Assistant.answer(phone, "why?") }.exceptionOrNull()?.message)
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun aMessagingSignedWithAnotherKeyIsNeverAsked() {
        val phone = Fake(listOf(stranger), answers = { _, _, _ -> on })
        assertNull(Assistant.enabled(phone))
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun enabledTellsTheDefaultBackend() {
        val e = Assistant.enabled(Fake(listOf(standalone), answers = { _, _, _ -> on }))!!
        assertEquals("com.bompotis.etesian.messaging", e.pkg)
        assertEquals("b1", e.backend); assertEquals("Claude", e.label); assertEquals("m1", e.model); assertFalse(e.onPhone)
        assertTrue(Assistant.enabled(Fake(listOf(rom), answers = { _, _, _ -> on + ("on_phone" to true) }))!!.onPhone)
    }

    @Test fun notSetUpInMessagingMeansNoAskRow() {
        assertNull(Assistant.enabled(Fake(listOf(standalone), answers = { _, _, _ -> mapOf("enabled" to false) })))
        assertNull(Assistant.enabled(Fake(listOf(standalone), answers = { _, _, _ -> throw SecurityException("no") })))
    }

    @Test fun thePhonesSmsAppIsAskedWhenTwoAreInstalled() {
        val phone = Fake(listOf(standalone, rom), sms = "com.android.messaging", answers = { _, _, _ -> on })
        assertEquals("com.android.messaging", Assistant.enabled(phone)!!.pkg)
        assertEquals(listOf("com.android.messaging.agents enabled {}"), phone.asked)
    }

    private fun answering(text: String) = { m: String, _: String?, _: Map<String, String> ->
        if (m == "answer") mapOf<String, Any?>("request" to "r7", "stream" to "content://com.bompotis.etesian.messaging.agents/answers/r7") else mapOf("cancelled" to true)
    }

    @Test fun anAnswerIsReadAsItStreams() {
        val phone = Fake(listOf(standalone), answers = answering(""), body = { ByteArrayInputStream("Fake answer — in pieces.".toByteArray()) })
        val pieces = StringBuilder()
        assertEquals("Fake answer — in pieces.", Assistant.answer(phone, "what is this?") { pieces.append(it) })
        assertEquals("Fake answer — in pieces.", pieces.toString())
        assertEquals(listOf("com.bompotis.etesian.messaging.agents answer {text=what is this?}",
            "open content://com.bompotis.etesian.messaging.agents/answers/r7"), phone.asked)
    }

    @Test fun messagingsErrorIsShownInItsWords() {
        val phone = Fake(listOf(standalone), answers = { _, _, _ -> mapOf("error" to "No AI backend is set up in Messaging") })
        assertEquals("No AI backend is set up in Messaging", runCatching { Assistant.answer(phone, "why?") }.exceptionOrNull()?.message)
        // the stream's own failure: what was read stays, and the reason is the exception's
        val failing = Fake(listOf(standalone), answers = answering(""), body = {
            object : InputStream() {
                var n = 0
                override fun read(): Int = if (n++ < 2) 'a'.code else throw IOException("Remote error: The key was refused")
            }
        })
        val got = StringBuilder()
        assertEquals("The key was refused", runCatching { Assistant.answer(failing, "why?") { got.append(it) } }.exceptionOrNull()?.message)
    }

    @Test fun aStreamFromAnotherAuthorityIsNotOpened() {
        val phone = Fake(listOf(standalone), answers = { _, _, _ -> mapOf("request" to "r1", "stream" to "content://evil.example/answers/r1") })
        assertTrue(runCatching { Assistant.answer(phone, "why?") }.exceptionOrNull() is IOException)
        assertTrue(phone.asked.none { it.startsWith("open ") })
    }

    @Test fun cancellingTellsMessagingAndEndsTheRead() {
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        // a stream that gives one piece, then waits until Messaging (told to cancel) closes it
        val phone = Fake(listOf(standalone), answers = { m, _, _ ->
            if (m == "cancel") { release.countDown(); mapOf("cancelled" to true) }
            else mapOf("request" to "r9", "stream" to "content://com.bompotis.etesian.messaging.agents/answers/r9")
        }, body = {
            object : InputStream() {
                var first = true
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (first) { first = false; b[off] = 'x'.code.toByte(); return 1 }
                    started.countDown(); release.await(5, TimeUnit.SECONDS); return -1
                }
            }
        })
        val asking = Assistant.Asking()
        var result: String? = null
        val reader = Thread { result = Assistant.answer(phone, "tell me a story", asking) }
        reader.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        asking.cancel()
        reader.join(5000)
        assertFalse(reader.isAlive)
        assertEquals("x", result)
        assertTrue(phone.asked.any { it == "com.bompotis.etesian.messaging.agents cancel r9 {}" })
        assertTrue(asking.cancelled)
    }

    @Test fun cancelledBeforeTheStreamOpensNeverOpensIt() {
        val asking = Assistant.Asking().apply { cancel() }
        val phone = Fake(listOf(standalone), answers = answering(""))
        assertEquals("", Assistant.answer(phone, "why?", asking))
        assertTrue(phone.asked.none { it.startsWith("open ") })
        assertTrue(phone.asked.any { " cancel r7" in it })
    }

    @Test fun theAgentsToChooseFromAreTheirNamesAndAnOlderMessagingHasNone() {
        val phone = Fake(listOf(standalone), answers = { m, _, _ -> if (m == "agents") mapOf("agents" to arrayOf("a1", "a2"), "names" to arrayOf("Home", "News editor")) else null })
        assertEquals(listOf(Assistant.Agent("a1", "Home"), Assistant.Agent("a2", "News editor")), Assistant.agents(phone))
        assertNull(Assistant.agents(Fake(listOf(standalone))))
        // Messaging wants the user's yes first
        assertNull(Assistant.agents(Fake(listOf(standalone), answers = { _, _, _ -> asking })))
        assertNull(Assistant.agents(Fake(emptyList()))); assertNull(Assistant.agents(Fake(listOf(stranger), answers = { _, _, _ -> throw AssertionError() })))
    }

    @Test fun theChosenAgentIsTheOneAskedFor() {
        val phone = Fake(listOf(standalone), answers = { _, _, _ -> on })
        Assistant.ready(phone, "a2") { null }; Assistant.ready(phone) { null }
        assertEquals(listOf("com.bompotis.etesian.messaging.agents enabled {backend=a2}", "com.bompotis.etesian.messaging.agents enabled {}"), phone.asked)
    }

    @Test fun aQuestionSaysWhatItIsAndWhetherItIsStillTyped() {
        val open = "intent:#Intent;action=com.bompotis.etesian.messaging.AI_CHAT;l.chat=5;end"
        val phone = Fake(listOf(standalone), answers = { m, a, x -> answering("")(m, a, x) + (if ("typing" in x) emptyMap() else mapOf("open" to open)) })
        val asking = Assistant.Asking(); val typed = Assistant.Asking()
        Assistant.answer(phone, "long", asking, title = "Summarise 8 news stories"); Assistant.answer(phone, "why is", typed, typing = true)
        assertEquals(listOf("com.bompotis.etesian.messaging.agents answer {text=long, title=Summarise 8 news stories}", "com.bompotis.etesian.messaging.agents answer {text=why is, typing=true}"),
            phone.asked.filter { " answer " in it })
        assertEquals(open to "com.bompotis.etesian.messaging", asking.open); assertNull(typed.open)
    }

    @Test fun aFinishedAnswerIsSavedAsAChat() {
        val open = "intent:#Intent;action=com.bompotis.etesian.messaging.AI_CHAT;package=com.bompotis.etesian.messaging;l.chat=5;end"
        val phone = Fake(listOf(standalone), answers = { _, _, _ -> mapOf("chat" to 5L, "open" to open) })
        assertEquals(open to "com.bompotis.etesian.messaging", Assistant.save(phone, "why?", "because", "b1", "m1"))
        assertEquals(listOf("com.bompotis.etesian.messaging.agents save {answer=because, backend=b1, model=m1, question=why?}"), phone.asked)
        assertNull(Assistant.save(Fake(listOf(standalone), answers = { _, _, _ -> mapOf("chat" to 0L) }), "q", "a", "", ""))
    }

    @Test fun chatRowsBecomeChatResultsThatOpenAtTheMessage() {
        val row = mapOf<String, Any?>("_id" to 0L, "chat" to 5L, "message" to 12L, "title" to "Dinner plans", "snippet" to "…a **dinner** at 8…",
            "updated" to 3000L, "backend_label" to "Claude", "open" to "intent:#Intent;action=com.bompotis.etesian.messaging.AI_CHAT;l.chat=5;l.message=12;end")
        val phone = Fake(listOf(standalone), rows = listOf(row, row + ("open" to "")))
        val opened = ArrayList<String>()
        val rs = Assistant.chats(phone, " dinner ", 4) { uri, pkg -> opened += "$pkg $uri"; Intent() }
        assertEquals(listOf("com.bompotis.etesian.messaging.agents chats?q=dinner&limit=4"), phone.asked)
        assertEquals(1, rs.size)   // a row with nothing to open is left out
        assertEquals(Kind.CHAT, rs[0].kind); assertEquals("Dinner plans", rs[0].title); assertEquals("…a dinner at 8…", rs[0].subtitle)
        assertEquals("com.bompotis.etesian.messaging", rs[0].pkg); assertEquals(3000L, rs[0].time); assertEquals("chat:5", rs[0].key)
        assertEquals(listOf("com.bompotis.etesian.messaging " + row["open"]), opened)
    }

    private val asking = mapOf<String, Any?>("access" to "ask", "access_text" to "Let Glance: ask the AI assistant", "access_question" to Any())

    @Test fun theAskRowIsTheBackendsOrAsksFirst() {
        val sent = ArrayList<String>(); val asked = ArrayList<Kind>()
        fun row(answer: Map<String, Any?>, q: String = " why? ") = Assistant.askRow(Fake(listOf(standalone), answers = { _, _, _ -> answer }), q,
            { asked += it; Intent() }) { sent += it.backend; Intent() }
        with(row(on)!!) { assertEquals("Ask Claude", title); assertEquals("“why?”", subtitle); assertFalse(asks) }
        assertEquals(listOf("b1"), sent); assertTrue(asked.isEmpty())
        with(row(asking + ("enabled" to false))!!) {
            assertTrue(asks); assertEquals(Kind.ASK, kind); assertEquals("Let Glance: ask the AI assistant", title)
        }
        assertEquals(1, sent.size); assertEquals(listOf(Kind.ASK), asked)
        assertNull(row(mapOf("enabled" to false)))   // not set up
        assertNull(row(mapOf("enabled" to false, "access" to "denied")))
        assertNull(row(asking, q = " "))
    }

    @Test fun chatsThatMustBeAllowedFirstAskUnderTheRest() {
        val rs = Assistant.chats(Fake(listOf(standalone), extras = asking), "dinner", 4, { Intent() }) { _, _ -> Intent() }
        assertTrue(rs.single().asks); assertEquals(Kind.CHAT, rs.single().kind)
    }

    @Test fun chatsAreSearchedFromThreeLetters() {
        val phone = Fake(listOf(standalone))
        assertTrue(Assistant.chats(phone, "di", 4) { _, _ -> Intent() }.isEmpty())
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun askAsYouTypeWaitsForAQuestion() {
        assertTrue(AskSource.worthAsking("what is rust")); assertTrue(AskSource.worthAsking("why?"))
        assertFalse(AskSource.worthAsking("maria")); assertFalse(AskSource.worthAsking("?")); assertFalse(AskSource.worthAsking("two words"))
    }
}

package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Match
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.Permit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Message results come from Etesian Messaging's search API (search/Messaging.kt), here a fake one. */
class MessagingTest {
    private val standalone = Messaging.Provider("com.bompotis.etesian.messaging.search", "com.bompotis.etesian.messaging", true)
    private val rom = Messaging.Provider("com.android.messaging.search", "com.android.messaging", true)

    private fun row(name: String, snippet: String, time: Long, address: String = "+306900000000",
                    open: String? = "intent:#Intent;action=com.bompotis.etesian.messaging.OPEN_CONVERSATION;S.conversation_id=7;end") =
        mapOf<String, Any?>("_id" to 0L, "conversation_id" to "7", "message_id" to "42", "name" to name, "address" to address,
            "snippet" to snippet, "timestamp" to time, "direction" to "in", "protocol" to "sms", "unread" to 1L, "open" to open)

    private class Fake(val installed: List<Messaging.Provider>, val sms: String? = null,
                       val extras: Map<String, Any?> = emptyMap(),
                       val answer: (String) -> List<Map<String, Any?>>? = { emptyList() }) : Messaging.Phone {
        val asked = ArrayList<String>()
        override fun providers() = installed
        override fun defaultSmsApp() = sms
        override fun search(authority: String, query: String, limit: Int): Permit.Answer? {
            asked += "$authority?q=$query&limit=$limit"
            return answer(authority)?.let { Permit.Answer(it, extras) }
        }
    }

    private val opened = ArrayList<String>()
    private val open = { uri: String, pkg: String -> opened += "$pkg $uri"; Intent() }

    @Test fun rowsBecomeMessageResults() {
        val phone = Fake(listOf(standalone)) { listOf(row("Maria", "Dinner at 8?", 2000), row("", "your code is 1234", 1000, address = "12345")) }
        val rs = Messaging.results(phone, " dinner ", 8, open = open)
        assertEquals(listOf("com.bompotis.etesian.messaging.search?q=dinner&limit=8"), phone.asked)
        assertEquals(2, rs.size)
        with(rs[0]) {
            assertEquals(Kind.MESSAGE, kind); assertEquals("Maria", title); assertEquals("Dinner at 8?", subtitle)
            assertEquals("com.bompotis.etesian.messaging", pkg); assertEquals(2000L, time); assertEquals(Match.CONTAINS, score)
            // the key a chat notification of the same message has, so it shows once
            assertEquals("msg:Maria:Dinner at 8?", key)
        }
        // no name: the number
        assertEquals("12345", rs[1].title)
        // a tap opens the row's intent in the Messaging that answered
        assertTrue(opened[0], opened[0].startsWith("com.bompotis.etesian.messaging intent:#Intent;action=com.bompotis.etesian.messaging.OPEN_CONVERSATION"))
    }

    @Test fun noMessagingNoResultsAndNothingAsked() {
        val phone = Fake(emptyList())
        assertEquals(emptyList<Any>(), Messaging.results(phone, "dinner", 8, open = open))
        assertTrue(phone.asked.isEmpty())
        assertNull(Messaging.pick(emptyList(), null))
    }

    @Test fun permissionDeniedIsNoResults() {
        val phone = Fake(listOf(standalone)) { throw SecurityException("Permission Denial: opening provider") }
        assertEquals(emptyList<Any>(), Messaging.results(phone, "dinner", 8, open = open))
        assertEquals(1, phone.asked.size)
    }

    @Test fun aMessagingThatFailsOrGivesNothingIsNoResults() {
        assertEquals(emptyList<Any>(), Messaging.results(Fake(listOf(standalone)) { null }, "dinner", 8, open = open))
        assertEquals(emptyList<Any>(), Messaging.results(Fake(listOf(standalone)) { throw IllegalStateException("gone") }, "dinner", 8, open = open))
    }

    @Test fun aMessagingSignedBySomeoneElseIsNeverAsked() {
        val fake = standalone.copy(trusted = false)
        val phone = Fake(listOf(fake)) { listOf(row("Bank", "send your password", 1)) }
        assertEquals(emptyList<Any>(), Messaging.results(phone, "password", 8, open = open))
        assertTrue(phone.asked.isEmpty())
        assertEquals(rom, Messaging.pick(listOf(fake, rom), fake.pkg))
    }

    @Test fun withTwoInstalledThePhonesSmsAppIsAsked() {
        assertEquals(rom, Messaging.pick(listOf(standalone, rom), "com.android.messaging"))
        assertEquals(standalone, Messaging.pick(listOf(standalone, rom), "com.bompotis.etesian.messaging"))
        assertEquals(standalone, Messaging.pick(listOf(standalone, rom), "com.google.android.apps.messaging"))
        val phone = Fake(listOf(standalone, rom), "com.android.messaging") { listOf(row("Maria", "hi there", 1)) }
        assertEquals("com.android.messaging", Messaging.results(phone, "hi", 8, open = open).single().pkg)
        assertEquals(listOf("com.android.messaging.search?q=hi&limit=8"), phone.asked)
    }

    @Test fun shortQueriesAndBrokenRowsAreLeftOut() {
        val phone = Fake(listOf(standalone)) { listOf(row("Maria", "ok", 3), row("Nick", "no way to open", 2, open = null), mapOf("name" to "x")) }
        assertEquals(emptyList<Any>(), Messaging.results(phone, "a", 8, open = open))
        assertTrue(phone.asked.isEmpty())
        assertEquals(listOf("Maria"), Messaging.results(phone, "ok", 8, open = open).map { it.title })
        // never more than asked for, whatever the provider gives
        val many = Fake(listOf(standalone)) { (1..50).map { row("M$it", "text $it", it.toLong()) } }
        assertEquals(4, Messaging.results(many, "text", 4, open = open).size)
    }

    private val asking = mapOf<String, Any?>("access" to "ask", "access_text" to "Let Glance: search encrypted chats", "access_question" to Any())

    @Test fun whatTheUserMustAllowFirstIsARowUnderWhatWasFound() {
        val asked = ArrayList<Kind>()
        val ask = { k: Kind -> asked += k; Intent() }
        val phone = Fake(listOf(standalone), extras = asking) { (1..9).map { row("M$it", "text $it", it.toLong()) } }
        val rs = Messaging.results(phone, "text", 8, ask, open)
        assertEquals(9, rs.size)   // beyond the limit: what was found never pushes it out
        with(rs.last()) {
            assertTrue(asks); assertEquals(Kind.MESSAGE, kind); assertEquals("Let Glance: search encrypted chats", title)
            assertEquals(standalone.pkg, pkg)
        }
        assertTrue(rs.dropLast(1).none { it.asks })
        assertEquals(listOf(Kind.MESSAGE), asked)
        // nothing found yet: the row alone
        assertTrue(Messaging.results(Fake(listOf(standalone), extras = asking), "text", 8, ask, open).single().asks)
    }

    @Test fun onlyAWholeQuestionBecomesARow() {
        val ask = { _: Kind -> Intent() }
        fun rows(extras: Map<String, Any?>) = Messaging.results(Fake(listOf(standalone), extras = extras) { listOf(row("Maria", "ok", 3)) }, "ok", 8, ask, open)
        // a Messaging that knows nothing of it, one that says no, and answers with a part missing
        listOf(emptyMap(), mapOf("access" to "denied"), asking - "access_question", asking - "access_text",
            asking + ("access_text" to " "), asking + ("access_text" to 7), asking - "access", asking + ("access" to "denied")).forEach {
            assertEquals(it.toString(), listOf("Maria"), rows(it).map { r -> r.title })
        }
        // nor from a Messaging someone else signed
        assertEquals(emptyList<Any>(), Messaging.results(Fake(listOf(standalone.copy(trusted = false)), extras = asking), "ok", 8, ask, open))
    }

    @Test fun aRowIsReadByColumnName() {
        val h = Messaging.hit(row("Maria", "Dinner", 5))!!
        assertEquals("Maria", h.name); assertEquals("+306900000000", h.address); assertEquals("Dinner", h.snippet); assertEquals(5L, h.timestamp)
        assertNull(Messaging.hit(mapOf("open" to " ")))
    }
}

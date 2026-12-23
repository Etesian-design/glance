package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.PhoneSearch
import com.bompotis.etesian.glance.search.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glance's search of the phone for the assistant in Etesian Messaging (search/PhoneSearch.kt), with made-up results. */
class PhoneSearchTest {
    private fun result(kind: Kind, title: String, sub: String = "", time: Long = 0, open: Intent = Intent()) =
        Result(kind, title, sub, pkg = "com.example", time = time, score = 5, open = open)

    @Test fun emptyKindsSearchEverythingGlanceOffers() {
        assertEquals(setOf(Kind.APP, Kind.SHORTCUT, Kind.CONTACT, Kind.NOTIFICATION, Kind.SETTING, Kind.FILE, Kind.NEWS), PhoneSearch.kinds(null))
        assertEquals(PhoneSearch.kinds(null), PhoneSearch.kinds(" "))
    }

    @Test fun messagesChatsAskAndWebAreNeverOffered() {
        val all = PhoneSearch.kinds("")
        assertFalse(Kind.MESSAGE in all); assertFalse(Kind.CHAT in all); assertFalse(Kind.ASK in all); assertFalse(Kind.WEB in all)
        // asked for by name: still not searched (Messaging has its messages and chats itself)
        assertTrue(PhoneSearch.kinds("messages").isEmpty())
        assertTrue(PhoneSearch.kinds("messages,chats,web,ask,nonsense").isEmpty())
        assertEquals(setOf(Kind.CONTACT), PhoneSearch.kinds("messages, Contacts"))
    }

    @Test fun namedKindsNarrowTheSearch() {
        assertEquals(setOf(Kind.APP, Kind.FILE), PhoneSearch.kinds("apps,files"))
    }

    @Test fun aResultOfAKindNotOfferedNeverLeaves() {
        val found = listOf(result(Kind.CONTACT, "Maria"), result(Kind.MESSAGE, "Maria", "Dinner at 8?"), result(Kind.CHAT, "Dinner"),
            result(Kind.WEB, "Search the web"), result(Kind.FILE, "menu.pdf"))
        assertEquals(listOf("Maria", "menu.pdf"), PhoneSearch.offered(found, PhoneSearch.kinds("")).map { it.title })
        assertEquals(listOf("Maria"), PhoneSearch.offered(found, PhoneSearch.kinds("contacts")).map { it.title })
        // even were a source asked by mistake
        assertTrue(PhoneSearch.offered(found, setOf(Kind.MESSAGE, Kind.CHAT)).isEmpty())
    }

    @Test fun rowsCarryOnlyTheContractsColumns() {
        val refs = PhoneSearch.Refs { "w" }
        val rows = PhoneSearch.rows(listOf(result(Kind.CONTACT, "Maria Karra", "+30 690 000 0000"), result(Kind.NOTIFICATION, "Signal", "See you", time = 1700L)), refs, 20)
        assertEquals(PhoneSearch.COLUMNS.size, rows[0].size)
        assertEquals(listOf<Any?>("w-1", "contacts", "Maria Karra", "+30 690 000 0000", 0L), rows[0].toList())
        assertEquals(listOf<Any?>("w-2", "notifications", "Signal", "See you", 1700L), rows[1].toList())
    }

    @Test fun theLimitHolds() {
        val many = (1..60).map { result(Kind.APP, "App $it") }
        assertEquals(20, PhoneSearch.rows(many, PhoneSearch.Refs(), PhoneSearch.limit(null)).size)
        assertEquals(3, PhoneSearch.rows(many, PhoneSearch.Refs(), PhoneSearch.limit("3")).size)
        assertEquals(50, PhoneSearch.limit("5000")); assertEquals(1, PhoneSearch.limit("0")); assertEquals(20, PhoneSearch.limit("x"))
    }

    @Test fun aRefOpensWhatItWasGivenFor() {
        val refs = PhoneSearch.Refs()
        val a = Intent(); val b = Intent()
        val rows = PhoneSearch.rows(listOf(result(Kind.APP, "Clock", open = a), result(Kind.APP, "Camera", open = b)), refs, 20)
        assertSame(a, refs.get(rows[0][0] as String)); assertSame(b, refs.get(rows[1][0] as String))
        assertNull(refs.get("nonsense")); assertNull(refs.get(null))
    }

    @Test fun aRefSaysNothingAndIsNotGuessedFromAnother() {
        val refs = PhoneSearch.Refs()
        val r1 = refs.remember(result(Kind.CONTACT, "Maria Karra", "+30 690 000 0000"))
        val r2 = refs.remember(result(Kind.CONTACT, "Maria Karra", "+30 690 000 0000"))
        assertFalse("Maria" in r1); assertFalse("690" in r1)
        assertNotEquals(r1.substringBefore('-'), r2.substringBefore('-'))
    }

    @Test fun oldRefsAreForgotten() {
        val refs = PhoneSearch.Refs()
        val first = refs.remember(result(Kind.APP, "First"))
        repeat(PhoneSearch.Refs.KEEP) { refs.remember(result(Kind.APP, "App $it")) }
        assertNull(refs.get(first))
    }

    @Test fun theOpenerIsNamedForTheAskingAppToStart() {
        assertEquals("intent:#Intent;action=com.bompotis.etesian.glance.OPEN_PHONE_RESULT;package=com.bompotis.etesian.glance;S.ref=ab12-3;end",
            PhoneSearch.openUri("com.bompotis.etesian.glance", "ab12-3"))
    }
}

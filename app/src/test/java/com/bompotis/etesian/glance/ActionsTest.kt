package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.Actions
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.Permit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a hold on a result offers: the parts that need no phone. */
class ActionsTest {
    @Test fun aNumberIsOneThatCanBeCalled() {
        for (n in listOf("+30 210 1234567", "112", "(210) 123-4567", "+306900000000")) assertTrue(n, Actions.isNumber(n))
        for (n in listOf("", "COSMOTE", "anna@example.org", "#room", "12", "Taxi 1234")) assertFalse(n, Actions.isNumber(n))
    }

    /** What Messaging offers to do itself comes along with the result; an older Messaging offers nothing. */
    @Test fun aMessageBringsWhatCanBeDoneWithIt() {
        fun found(can: String?) = Messaging.results(object : Messaging.Phone {
            override fun providers() = listOf(Messaging.Provider("a", "pkg", true))
            override fun defaultSmsApp(): String? = null
            override fun search(authority: String, query: String, limit: Int) = Permit.Answer(listOf(mapOf<String, Any?>("name" to "Maria",
                "address" to "+306900000000", "snippet" to "Dinner at 8?", "timestamp" to 1L, "open" to "intent:x") + (if (can == null) emptyMap() else mapOf("can" to can))), emptyMap())
        }, "dinner", 5) { _, _ -> Intent() }.single().about
        assertEquals(mapOf("row" to "intent:x", "address" to "+306900000000", "can" to "copy,share,delete"), found("copy,share,delete"))
        assertEquals("", found(null)["can"])
    }
}

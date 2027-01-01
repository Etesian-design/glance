package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.InAppsSource
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Order
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher
import com.bompotis.etesian.glance.settings.DragList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order of the results' sections, and the apps that are searched in. */
class ResultsOrderTest {
    private fun r(kind: Kind, title: String, score: Int = 1) = Result(kind, title, score = score, open = Intent())
    private val some = listOf(r(Kind.SEARCH_IN, "YouTube"), r(Kind.WEB, "Search the web"), r(Kind.APP, "Maps", 20), r(Kind.FEED, "Maps post", 45),
        r(Kind.CONTACT, "Maria", 90), r(Kind.NEWS, "Maps story", 45))

    @Test fun inTheUsersOrderHoweverWellTheyMatch() {
        val order = Order.parse("WEB,NEWS,CONTACT,APP")
        val got = Searcher.arrange(some, order = order).map { it.kind }
        assertEquals(listOf(Kind.WEB, Kind.SEARCH_IN, Kind.NEWS, Kind.FEED), got.filter { it !in setOf(Kind.CONTACT, Kind.APP) })
        assertTrue(got.indexOf(Kind.CONTACT) < got.indexOf(Kind.APP))
    }

    @Test fun withoutOneSearchInAppsIsLastSoEnterNeverOpensItInsteadOfTheWeb() =
        assertEquals(listOf(Kind.WEB, Kind.SEARCH_IN), Searcher.arrange(some).map { it.kind }.takeLast(2))

    @Test fun everySectionHasAPlace() {
        assertEquals(Order.ALL, Order.parse(""))
        assertEquals(Order.ALL.toSet(), Order.parse("WEB,GONE,WEB,APP").toSet())
        assertEquals(Order.ALL.size, Order.parse("WEB,GONE,WEB,APP").size)
        // a new one goes after the one it follows by default
        assertEquals(listOf("c", "a", "b"), Order.complete(listOf("c", "a"), listOf("a", "b", "c")))
        assertEquals(listOf("a", "c", "b"), Order.complete(listOf("c", "b"), listOf("a", "b", "c")))
    }

    @Test fun smallSectionsHoldMoreAndEveryAppToSearchInShows() {
        val many = (1..20).flatMap { listOf(r(Kind.SHORTCUT, "S$it"), r(Kind.SEARCH_IN, "A$it")) }
        assertEquals(listOf(4, 20), Searcher.arrange(many, 4).map { it.results.size })
        assertEquals(listOf(12, 20), Searcher.arrange(many, 4, small = setOf(Kind.SHORTCUT)).map { it.results.size })
    }

    @Test fun appsInTheUsersOrderAndNewOnesAfter() =
        assertEquals(listOf("c", "a", "b", "d"), InAppsSource.ordered(listOf("a", "b", "c", "d"), listOf("c", "gone", "a")) { it })

    @Test fun aRowIsPastAnotherOnceOverItsMiddle() {
        val rows = listOf(0 to 70, 70 to 70, 140 to 70)
        assertEquals(0, DragList.target(rows, 0, 30f)); assertEquals(1, DragList.target(rows, 0, 40f)); assertEquals(0, DragList.target(rows, 2, 30f))
    }

    @Test fun smallerIconsMeanMoreOnALine() {
        val n = listOf(Tiles.MIN, 32, Tiles.DEFAULT, Tiles.MAX).map { Tiles.columns(1080, 2.625f, it) }
        assertEquals(listOf(8, 7, 6, 4), n)
    }
}

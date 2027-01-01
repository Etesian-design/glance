package com.bompotis.etesian.glance

import android.content.Intent
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Match
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher
import com.bompotis.etesian.glance.search.StoresSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Apps to install among the search's results. */
class StoresTest {
    private fun app(name: String, summary: String = "") = StoresSource.result("maps", "org.$name", name, summary, "", Intent())

    @Test fun anAppByItsNameIsAboveOneByItsDescription() {
        assertEquals(Match.EXACT, app("Maps").score)
        assertTrue(app("Notes", "Maps of ideas").score in 1..Match.SUBSEQUENCE)
        assertEquals(StoresSource.ETESIAN, app("Maps").pkg)
    }

    /** However well it matches: what is on the phone is above what could be, and the web is last. */
    @Test fun theyAreUnderWhatThePhoneHasAndOverTheWeb() {
        val got = Searcher.arrange(listOf(Result(Kind.WEB, "Search the web", score = 1, open = Intent()), app("Maps"),
            Result(Kind.FILE, "old maps.pdf", score = Match.CONTAINS, open = Intent()), Result(Kind.APP, "Maps", score = 90, open = Intent())))
        assertEquals(listOf(Kind.APP, Kind.FILE, Kind.STORE, Kind.WEB), got.map { it.kind })
    }

    @Test fun aRowThatSearchesElsewhereIsAlwaysThere() {
        val play = Result(Kind.STORE, "Search Play Store for “maps”", score = 1, open = Intent(), key = "store:play", about = mapOf("query" to "maps"))
        val got = Searcher.arrange(listOf(play) + (1..6).map { app("Maps $it") }).single().results
        assertEquals(5, got.size)
        assertEquals(play, got.last())
    }

    /** Enter opens the top result: with nothing found that is the web, not another store's search. */
    @Test fun withNoAppFoundTheWebComesBeforeAStoresSearch() {
        val play = Result(Kind.STORE, "Search Play Store for “maps”", score = 1, open = Intent(), key = "store:play", about = mapOf("query" to "maps"))
        val web = Result(Kind.WEB, "Search the web", score = 1, open = Intent())
        assertEquals(listOf(Kind.WEB, Kind.STORE), Searcher.arrange(listOf(play, web)).map { it.kind })
        assertEquals(listOf(Kind.STORE, Kind.WEB), Searcher.arrange(listOf(play, web, app("Maps"))).map { it.kind })
    }
}

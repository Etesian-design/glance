package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.LiveScore
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Match
import com.bompotis.etesian.glance.cards.Nations
import com.bompotis.etesian.glance.cards.Sports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamsTest {
    private fun t(id: String, name: String, sport: String, league: String = "all") = Follow(CardKind.TEAM, id, name, sport, league)

    /** 2026-12-03: Greece's basketball side was hidden by its football namesake. */
    @Test fun footballDoesNotHideBasketball() {
        val l = Sports.merge(listOf(t("455", "Greece · Men's soccer team", "soccer"), t("1", "Greece U21 · Men's soccer team", "soccer")), Nations.basketball("greece"),
            listOf(t("ls:6507", "Greece · World Cup", "basketball", LiveScore.LEAGUE), t("ls:9", "Greece · Nations League", "soccer", LiveScore.LEAGUE)))
        assertEquals(listOf("soccer", "basketball", "basketball", "soccer"), l.map { it.sport })   // men, men, women; youth last
        assertEquals(2, l.count { it.sport == "soccer" })
        assertTrue(l.any { it.id == "ls:6507" })
    }

    @Test fun everyNationalBasketballSideIsThere() {
        for (n in listOf("Greece", "Spain", "Serbia", "Lithuania", "USA", "Turkey", "Germany", "Japan", "Australia", "Argentina", "Nigeria", "united states", "czechia"))
            assertTrue(n, Nations.basketball(n).isNotEmpty())
        assertTrue(Nations.basketball("a").isEmpty())
        assertTrue(Nations.basketball("greece").any { Nations.womens(it) })
    }

    @Test fun flagsAndBalls() {
        assertEquals("\uD83C\uDDEC\uD83C\uDDF7", Nations.flag("GR"))
        assertEquals("GR", Nations.of("Greece U21")); assertEquals("ES", Nations.of("Spain W")); assertEquals("gb-eng", Nations.of("England"))
        assertNull(Nations.of("Olympiacos")); assertNull(Nations.of("Spain FC"))
        assertEquals("GR", Nations.ofLeague("gre.1")); assertEquals("gb-eng", Nations.ofLeague("eng.1")); assertNull(Nations.ofLeague("uefa.nations"))
        assertEquals("\u26BD", Nations.ball("soccer")); assertTrue(Nations.ball("basketball") != Nations.ball("soccer"))
        for (f in Nations.basketball("an")) assertTrue(f.name, f.flag.isNotEmpty())
    }

    @Test fun postponedGamesAreLeftOut() {
        val b = """{"events":[{"date":"2026-12-10T17:45Z","competitions":[{"status":{"type":{"state":"post","name":"STATUS_POSTPONED"}},
            "competitors":[{"team":{"id":"435"}},{"team":{"id":"1","displayName":"X"}}]}]}]}"""
        assertTrue(Sports.parseMatches(t("435", "Olympiacos", "soccer"), b).isEmpty())
    }

    @Test fun liveBeatsNextBeatsOld() {
        val now = 1_800_000_000_000L; val h = 3_600_000L
        fun m(dt: Long, s: String) = Match(now + dt, s, true, "X", "1", "0")
        assertEquals("in", Match.shown(listOf(m(-h, "in"), m(-30 * h, "post"), m(9 * h, "pre")), now)!!.state)
        assertEquals("post", Match.shown(listOf(m(-30 * h, "post"), m(9 * h, "pre")), now)!!.state)
        assertEquals("pre", Match.shown(listOf(m(-90 * h, "post"), m(9 * h, "pre")), now)!!.state)
    }

    @Test fun histories() {
        val d = Markets.parseHistory("""{"chart":{"result":[{"meta":{"currency":"USD","regularMarketDayLow":1.5,"regularMarketDayHigh":2.5},
            "timestamp":[1,2,3],"indicators":{"quote":[{"close":[10.0,null,12.0]}]}}]}}""")
        assertEquals(listOf(1000L to 10.0, 3000L to 12.0), d.points)
        assertTrue(d.figures.any { it.first == "Today" })
        val r = Markets.parseRates(Follow(CardKind.FX, "EUR/USD", "x"), """{"rates":{"2026-12-02":{"USD":1.2},"2026-12-01":{"USD":1.1}}}""")
        assertEquals(listOf(1.1, 1.2), r.points.map { it.second })
    }
}

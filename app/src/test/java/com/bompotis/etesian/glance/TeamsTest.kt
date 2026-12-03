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

    /** Home first whoever is followed, short names, flags on their own sides. */
    @Test fun cardIsHomeThenAway() {
        val now = 1_800_000_000_000L
        val f = t("455", "Greece · Men's soccer team", "soccer")
        val c = Match.card(f, "Greece", "", listOf(Match(now - 7_200_000, "post", false, "Serbia", "1", "0", result = 1, ourCode = "GRE", theirCode = "SRB")), now)
        assertEquals("SRB - GRE", c.title); assertEquals("0 – 1", c.value); assertEquals("FT", c.detail); assertEquals(1, c.trend)
        assertEquals(Nations.flag("RS"), c.left); assertEquals(Nations.flag("GR"), c.right)
        val live = Match.card(f, "Greece", "", listOf(Match(now, "in", true, "Serbia", "0", "0", "63")), now)
        assertEquals("GRE - SER", live.title); assertEquals("63'", live.detail); assertTrue(live.live)
        assertEquals("LIV", Match.code("Liverpool")); assertEquals("PAOK", Match.code("PAOK"))
    }

    @Test fun tablesFromBothServices() {
        val e = Sports.parseTables("""{"children":[{"name":"2026-27 Greek Super League","standings":{"entries":[
          {"team":{"id":"435","displayName":"Olympiacos"},"stats":[{"name":"rank","displayValue":"2"},{"name":"gamesPlayed","displayValue":"12"},{"name":"points","displayValue":"30"},{"name":"wins","displayValue":"10"},{"name":"ties","displayValue":"0"},{"name":"losses","displayValue":"2"}]},
          {"team":{"id":"443","displayName":"Panathinaikos"},"note":{"color":"#B5E7CE","description":"Championship playoffs"},"stats":[{"name":"rank","displayValue":"1"},{"name":"points","displayValue":"33"}]}]}}]}""").single()
        assertEquals(listOf("443", "435"), e.rows.map { it.id }); assertEquals("30", e.rows[1].points)
        assertEquals(0xFFB5E7CE.toInt(), e.rows[0].color)
        val l = LiveScore.parseTables("""{"Stages":[{"Snm":"Basket League","LeagueTable":{"L":[{"Tables":[{"LTT":1,"team":[
          {"rnk":1,"Tid":"1965","Tnm":"PAOK","pld":8,"winn":"8","lstn":"0","drwn":"0","gd":86,"ptsn":"16"}]},{"LTT":2,"team":[]}]}]}}]}""").single()
        assertEquals("ls:1965", l.rows[0].id); assertEquals("+86", l.rows[0].diff); assertEquals("", l.rows[0].drawn)
    }

    @Test fun friendliesHaveNoTable() {
        val now = 1_800_000_000_000L
        fun m(dt: Long, l: String) = Match(now + dt * 86_400_000L, "pre", true, "X", "", "", league = l, competition = l)
        assertEquals(listOf("gre.1", "uefa.europa"), Sports.competitions(listOf(m(5, "uefa.europa"), m(2, "gre.1"), m(1, "club.friendly"), m(-3, "gre.1")), now).map { it.first })
    }
}

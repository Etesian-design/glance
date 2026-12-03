package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.LiveScore
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Sports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** The cards from saved answers of ESPN, LiveScore, Yahoo and the ECB (no live web). */
class CardsTest {
    private val team = Follow(CardKind.TEAM, "435", "Olympiacos", "soccer", "all")
    private fun ev(date: String, state: String, us: String, them: String, win: Boolean? = null, detail: String = "FT") = """
      {"date":"$date","competitions":[{"date":"$date","status":{"type":{"state":"$state","shortDetail":"$detail"}},
       "competitors":[{"homeAway":"home","winner":${win == true},"score":{"displayValue":"$us"},"team":{"id":"435","shortDisplayName":"Olympiacos"}},
                      {"homeAway":"away","winner":${win == false},"score":{"displayValue":"$them"},"team":{"id":"1","shortDisplayName":"PAOK"}}]}]}"""
    private fun sched(vararg e: String) = """{"team":{"shortDisplayName":"Olympiacos"},"events":[${e.joinToString(",")}]}"""
    private val now = 1_796_000_000_000L   // 2026-11-30 ~ 01:33 UTC

    @Test fun teamSearchKeepsTeamsWithTheirLeague() {
        val l = Sports.parseSearch("""{"results":[{"type":"team","contents":[
          {"displayName":"Olympiacos","uid":"s:600~t:435","sport":"soccer","defaultLeagueSlug":"gre.1","image":{"default":"https://x/435.png"}},
          {"displayName":"Olympiacos BC","uid":"s:40~t:99","sport":"basketball","defaultLeagueSlug":"euroleague","subtitle":"EuroLeague"}]},
          {"type":"article","contents":[{"displayName":"x"}]}]}""")
        assertEquals(2, l.size)
        assertEquals("all", l[0].league); assertEquals("https://x/435.png", l[0].image)
        assertEquals("euroleague", l[1].league); assertEquals("Olympiacos BC · EuroLeague", l[1].name)
    }

    @Test fun liveGameShowsTheScore() {
        val c = Sports.parseSchedule(team, sched(ev("2026-11-30T01:00Z", "in", "1", "0", detail = "33'")), now)
        assertEquals("1 – 0", c.value); assertTrue(c.live); assertEquals("33'", c.detail)
    }

    @Test fun recentResultThenNextGame() {
        val recent = Sports.parseSchedule(team, sched(ev("2026-11-29T18:00Z", "post", "2", "1", true), ev("2026-12-05T18:00Z", "pre", "", "")), now)
        assertEquals("2 – 1", recent.value); assertEquals(1, recent.trend); assertEquals("FT", recent.detail)
        val old = Sports.parseSchedule(team, sched(ev("2026-11-20T18:00Z", "post", "0", "3", false), ev("2026-12-05T18:00Z", "pre", "", "")), now)
        assertEquals("OLY - PAOK", old.title); assertTrue(old.value.isNotEmpty())
    }

    @Test fun gameDaysReadAsWords() {
        val utc = TimeZone.getTimeZone("UTC")
        assertTrue(Sports.when_(now + 3600_000L, now, utc).startsWith("Today"))
        assertTrue(Sports.when_(now + 86_400_000L, now, utc).startsWith("Tomorrow"))
    }

    @Test fun liveScoreFindsTheTeamsGame() {
        val day = """{"Stages":[{"Cnm":"Cyprus First Division","Events":[
          {"Esd":20261130180000,"Eps":"FT","Tr1":"3","Tr2":"1","T1":[{"ID":"77","Nm":"Aris Limassol","Img":"enet/1.png"}],"T2":[{"ID":"78","Nm":"Omonia"}]},
          {"Esd":20261202180000,"Eps":"NS","T1":[{"ID":"79","Nm":"AEL"}],"T2":[{"ID":"77","Nm":"Aris Limassol"}]}]}]}"""
        val games = LiveScore.parseDay(day)
        assertEquals(2, games.size)
        val f = Follow(CardKind.TEAM, "ls:77", "Aris Limassol · Cyprus First Division", "soccer", LiveScore.LEAGUE)
        val c = LiveScore.cardOf(f, games, 1_796_100_000_000L)   // 2026-12-01 05:20 UTC: yesterday's result
        assertEquals("3 – 1", c.value); assertEquals(1, c.trend); assertEquals("FT", c.detail)
        assertEquals("https://lsm-static-prod.livescore.com/medium/enet/1.png", c.image)
        val later = LiveScore.cardOf(f, games, 1_796_200_000_000L)   // over a day and a half on: the next game
        assertEquals("AEL - ARI", later.title)
    }

    @Test fun stockPriceAndChange() {
        val c = Markets.parseChart(Follow(CardKind.STOCK, "AAPL", "Apple"),
            """{"chart":{"result":[{"meta":{"regularMarketPrice":351.38,"chartPreviousClose":350.0,"regularMarketTime":1}}]}}""")
        assertEquals("351.38", c.value); assertEquals("+0.39%", c.detail); assertEquals(1, c.trend)
    }

    @Test fun exchangeRateAndItsChange() {
        val c = Markets.parseFx(Follow(CardKind.FX, "EUR/USD", "EUR → USD"),
            """{"rates":{"2026-12-01":{"USD":1.1},"2026-12-02":{"USD":1.0856}}}""")
        assertEquals("1.0856", c.value); assertEquals(-1, c.trend); assertEquals("EUR - USD", c.title)
        assertTrue(c.detail.startsWith("−1.31%"))
    }

    @Test fun stockSearchKeepsTradables() {
        val l = Markets.parseSearch("""{"quotes":[{"symbol":"TSLA","shortname":"Tesla, Inc.","quoteType":"EQUITY","exchDisp":"NASDAQ"},
            {"symbol":"x","quoteType":"OPTION"}]}""")
        assertEquals(1, l.size); assertEquals("Tesla, Inc. · NASDAQ", l[0].name)
    }

    @Test fun liveScoreCompetitionByItsOwnName() {
        val g = LiveScore.parseDay("""{"Stages":[{"Cnm":"Greece","Snm":"Basket League","Ccd":"greece","Scd":"basket-league","Events":[
          {"Eid":"1","Esd":20261205153000,"Eps":"NS","T1":[{"ID":"1","Nm":"Aris"}],"T2":[{"ID":"2","Nm":"Vikos"}]}]}]}""")
        assertEquals("Greece", g.single().competition)
        val m = LiveScore.matchesOf(Follow(CardKind.TEAM, "ls:1", "Aris", "basketball", LiveScore.LEAGUE), g).single()
        assertEquals("Basket League", m.competition); assertEquals("greece/basket-league", m.league)
    }
}

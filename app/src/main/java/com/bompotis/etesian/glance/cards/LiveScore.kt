package com.bompotis.etesian.glance.cards

import com.bompotis.etesian.glance.news.Net
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * LiveScore's public daily scoreboards (owner 2026-12-02: "in case ESPN does not cover" a football or basketball
 * team): every competition's games on a day, no key. It has no team search, so a team is found by name in the
 * games of the week around today; a followed one is [Follow.league] "livescore", its id "ls:<LiveScore team id>".
 */
object LiveScore {
    const val LEAGUE = "livescore"
    val SPORTS = listOf("soccer", "basketball")
    private const val BADGES = "https://lsm-static-prod.livescore.com/medium/"
    private val DAY = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    class Game(val time: Long, val state: String, val clock: String, val t1: Team, val t2: Team, val s1: String,
               val s2: String, val competition: String)
    class Team(val id: String, val name: String, val badge: String)

    private fun day(sport: String, t: Long) = parseDay(Net.text(
        "https://prod-public-api.livescore.com/v1/api/app/date/$sport/${DAY.format(t)}/0?MD=1").first)

    /** A day's games ("Esd" is UTC as yyyyMMddHHmmss; "Eps" NS before, FT/AET/AP after, else the clock). */
    fun parseDay(body: String): List<Game> {
        val out = ArrayList<Game>()
        val stages = JSONObject(body).optJSONArray("Stages") ?: return out
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        for (i in 0 until stages.length()) {
            val st = stages.getJSONObject(i)
            val comp = st.optString("Cnm").ifEmpty { st.optString("Snm") }
            val ev = st.optJSONArray("Events") ?: continue
            for (j in 0 until ev.length()) {
                val e = ev.getJSONObject(j)
                fun team(k: String) = e.optJSONArray(k)?.optJSONObject(0)?.let {
                    Team(it.optString("ID"), it.optString("Nm"), it.optString("Img").takeIf { s -> s.isNotEmpty() }?.let { s -> BADGES + s }.orEmpty())
                }
                val t1 = team("T1") ?: continue; val t2 = team("T2") ?: continue
                val time = runCatching { fmt.parse(e.optString("Esd"))!!.time }.getOrNull() ?: continue
                val eps = e.optString("Eps")
                val state = when {
                    eps == "NS" -> "pre"
                    eps in setOf("FT", "AET", "AP", "Pen.", "Ended") -> "post"
                    eps.startsWith("Canc") || eps.startsWith("Postp") || eps.startsWith("Aband") -> "off"
                    else -> "in"
                }
                out += Game(time, state, eps, t1, t2, e.optString("Tr1"), e.optString("Tr2"), comp)
            }
        }
        return out
    }

    /** Teams named like [q], from the games three days back to a week ahead. */
    fun search(q: String, now: Long = System.currentTimeMillis()): List<Follow> {
        val want = q.trim().lowercase(); if (want.length < 3) return emptyList()
        val seen = LinkedHashMap<String, Follow>()
        for (sport in SPORTS) for (d in -3..7) runCatching { day(sport, now + d * 86_400_000L) }.getOrDefault(emptyList()).forEach { g ->
            for (t in listOf(g.t1, g.t2)) if (want in t.name.lowercase() && t.id.isNotEmpty())
                seen.getOrPut("$sport:${t.id}") { Follow(CardKind.TEAM, "ls:${t.id}", "${t.name} · ${g.competition}", sport, LEAGUE, t.badge) }
        }
        return seen.values.toList()
    }

    /** The team's card: today, then yesterday, then the week ahead, as on ESPN. */
    fun card(f: Follow, now: Long = System.currentTimeMillis()): Card {
        val games = ArrayList<Game>()
        for (d in listOf(0, -1, 1, 2, 3, 4, 5, 6, 7)) {
            games += runCatching { day(f.sport, now + d * 86_400_000L) }.getOrDefault(emptyList()).filter { mine(f, it) }
            if (d >= 1 && games.any { it.state == "pre" }) break
        }
        return cardOf(f, games, now)
    }

    private fun mine(f: Follow, g: Game) = "ls:${g.t1.id}" == f.id || "ls:${g.t2.id}" == f.id

    fun cardOf(f: Follow, games: List<Game>, now: Long): Card {
        val name = f.name.substringBefore(" · ")
        val g = games.filter { it.state != "off" }.let { l ->
            l.firstOrNull { it.state == "in" } ?: l.filter { it.state == "post" }.maxByOrNull { it.time }?.takeIf { now - it.time < 36 * 3600_000L }
                ?: l.filter { it.state == "pre" }.minByOrNull { it.time } ?: l.maxByOrNull { it.time }
        } ?: return Card(f.key, CardKind.TEAM, name, "–", "No games", image = f.image)
        val home = "ls:${g.t1.id}" == f.id
        val them = if (home) g.t2.name else g.t1.name
        val us = if (home) g.s1 else g.s2; val other = if (home) g.s2 else g.s1
        val link = "https://www.livescore.com/en/search/?q=" + java.net.URLEncoder.encode(name, "UTF-8")
        val badge = (if (home) g.t1.badge else g.t2.badge).ifEmpty { f.image }
        return if (g.state == "pre") Card(f.key, CardKind.TEAM, name, Sports.when_(g.time, now), "vs $them", image = badge, link = link, time = g.time)
        else Card(f.key, CardKind.TEAM, name, "$us – $other", (if (g.state == "in") g.clock else "FT") + " · $them",
            trend = if (g.state == "post") (us.toIntOrNull() ?: 0).compareTo(other.toIntOrNull() ?: 0).coerceIn(-1, 1) else 0,
            live = g.state == "in", image = badge, link = link, time = g.time)
    }
}

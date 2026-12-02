package com.bompotis.etesian.glance.cards

import com.bompotis.etesian.glance.news.Net
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** A team's games from ESPN's public site API (no key): clubs and national sides in every sport it covers. */
object Sports {
    private const val SEARCH = "https://site.web.api.espn.com/apis/search/v2?limit=12&type=team&query="
    private fun schedule(f: Follow) = "https://site.api.espn.com/apis/site/v2/sports/${f.sport}/${f.league}/teams/${f.id}/schedule"
    private val SPORTS = mapOf("soccer" to "soccer", "basketball" to "basketball", "football" to "football",
        "baseball" to "baseball", "hockey" to "hockey", "rugby" to "rugby", "cricket" to "cricket")

    /** Teams for what the user typed. */
    fun search(q: String): List<Follow> = parseSearch(Net.text(SEARCH + URLEncoder.encode(q, "UTF-8")).first)

    fun parseSearch(body: String): List<Follow> {
        val out = ArrayList<Follow>()
        val results = JSONObject(body).optJSONArray("results") ?: return out
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i); if (r.optString("type") != "team") continue
            val c = r.optJSONArray("contents") ?: continue
            for (j in 0 until c.length()) {
                val t = c.getJSONObject(j)
                val id = Regex("t:(\\d+)").find(t.optString("uid"))?.groupValues?.get(1) ?: continue
                val sport = SPORTS[t.optString("sport")] ?: continue
                // soccer: every competition at once ("all"); the others need the team's league
                val league = if (sport == "soccer") "all" else t.optString("defaultLeagueSlug").ifEmpty { continue }
                val sub = t.optString("subtitle")
                out += Follow(CardKind.TEAM, id, t.optString("displayName") + if (sub.isNotEmpty() && sub != "null") " · $sub" else "",
                    sport, league, t.optJSONObject("image")?.optString("default").orEmpty())
            }
        }
        return out
    }

    fun card(f: Follow, now: Long = System.currentTimeMillis()): Card =
        if (f.league == LiveScore.LEAGUE) LiveScore.card(f, now) else parseSchedule(f, Net.text(schedule(f)).first, now)

    /** ESPN's teams, then LiveScore's football and basketball teams that ESPN doesn't have (by name). */
    fun searchAll(q: String): List<Follow> {
        val espn = runCatching { search(q) }.getOrDefault(emptyList())
        val names = espn.map { it.name.substringBefore(" · ").lowercase() }.toSet()
        return espn + runCatching { LiveScore.search(q) }.getOrDefault(emptyList()).filter { it.name.substringBefore(" · ").lowercase() !in names }
    }

    /**
     * The game to show: one being played; else the last one if it ended within a day and a half; else the next one;
     * else the last. "Olympiacos" over "2 – 1" over "FT · PAOK", or "Sat 19:30" over "vs PAOK · Super League".
     */
    fun parseSchedule(f: Follow, body: String, now: Long): Card {
        val o = JSONObject(body)
        val events = o.optJSONArray("events")
        val name = o.optJSONObject("team")?.optString("shortDisplayName")?.takeIf { it.isNotEmpty() } ?: f.name.substringBefore(" · ")
        val logo = o.optJSONObject("team")?.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.isNotEmpty() } ?: f.image
        data class G(val time: Long, val state: String, val us: String, val them: String, val ourScore: String,
                     val theirScore: String, val home: Boolean, val short: String, val league: String, val link: String, val result: Int)
        val games = ArrayList<G>()
        if (events != null) for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val time = iso(comp.optString("date").ifEmpty { e.optString("date") }) ?: continue
            val st = comp.optJSONObject("status")?.optJSONObject("type") ?: e.optJSONObject("status")?.optJSONObject("type")
            val teams = comp.optJSONArray("competitors") ?: continue
            var us: JSONObject? = null; var them: JSONObject? = null
            for (k in 0 until teams.length()) { val t = teams.getJSONObject(k)
                if (t.optJSONObject("team")?.optString("id") == f.id) us = t else them = t }
            if (us == null || them == null) continue
            fun score(t: JSONObject) = t.opt("score").let { s -> when (s) { is JSONObject -> s.optString("displayValue"); null -> ""; else -> s.toString() } }
            val res = when { us.optBoolean("winner") -> 1; them.optBoolean("winner") -> -1; else -> 0 }
            games += G(time, st?.optString("state").orEmpty(), name, them.optJSONObject("team")?.optString("shortDisplayName")
                ?: them.optJSONObject("team")?.optString("displayName").orEmpty(), score(us), score(them),
                us.optString("homeAway") == "home", st?.optString("shortDetail").orEmpty(),
                e.optJSONObject("league")?.optString("abbreviation") ?: e.optJSONObject("seasonType")?.optString("name").orEmpty(),
                e.optJSONArray("links")?.optJSONObject(0)?.optString("href").orEmpty(), res)
        }
        val key = f.key
        val live = games.firstOrNull { it.state == "in" }
        val last = games.filter { it.state == "post" }.maxByOrNull { it.time }
        val next = games.filter { it.state == "pre" && it.time > now - 3 * 3600_000L }.minByOrNull { it.time }
        val g = live ?: last?.takeIf { now - it.time < 36 * 3600_000L } ?: next ?: last
            ?: return Card(key, CardKind.TEAM, name, "–", "No games", image = logo)
        val link = g.link.ifEmpty { "https://www.espn.com/search/_/q/" + URLEncoder.encode(name, "UTF-8") }
        return if (g.state == "pre") Card(key, CardKind.TEAM, name, when_(g.time, now), "vs ${g.them}",
            image = logo, link = link, time = g.time)
        else Card(key, CardKind.TEAM, name, "${g.ourScore} – ${g.theirScore}",
            (if (g.state == "in") g.short else "FT") + " · ${g.them}", trend = if (g.state == "post") g.result else 0,
            live = g.state == "in", image = logo, link = link, time = g.time)
    }

    private fun iso(s: String): Long? = listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'").firstNotNullOfOrNull { p ->
        runCatching { SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time }.getOrNull()
    }

    /** "Today 19:30", "Tomorrow 21:00", "Sat 19:30", "12 Dec". */
    fun when_(t: Long, now: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val day = 86_400_000L
        fun dayOf(x: Long) = (x + tz.getOffset(x)) / day
        val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = tz }.format(t)
        return when (val d = dayOf(t) - dayOf(now)) {
            0L -> "Today $hm"; 1L -> "Tomorrow $hm"
            in 2..6 -> SimpleDateFormat("EEE", Locale.getDefault()).apply { timeZone = tz }.format(t) + " $hm"
            else -> SimpleDateFormat("d MMM", Locale.getDefault()).apply { timeZone = tz }.format(t)
        }
    }
}

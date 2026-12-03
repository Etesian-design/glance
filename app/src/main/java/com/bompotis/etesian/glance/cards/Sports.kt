package com.bompotis.etesian.glance.cards

import com.bompotis.etesian.glance.news.Net
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** A team's games from ESPN's public site API (no key): clubs and national sides in every sport it covers. */
object Sports {
    private const val SEARCH = "https://site.web.api.espn.com/apis/search/v2?limit=25&type=team&query="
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
                    sport, league, t.optJSONObject("image")?.optString("default").orEmpty(),
                    Nations.of(t.optString("displayName")) ?: (if (sport == "soccer") Nations.ofLeague(t.optString("defaultLeagueSlug")) else null).orEmpty())
            }
        }
        return out
    }

    fun card(f: Follow, now: Long = System.currentTimeMillis()): Card = Match.card(f, f.name.substringBefore(" · "), f.image, matches(f), now)

    private val WOMEN = Regex("\\bwomen|\\bW$", RegexOption.IGNORE_CASE)
    /** The same side from two services: the same sport, name and sex. A basketball side is not its football namesake (2026-12-03). */
    internal fun same(f: Follow) = f.sport + "|" + f.name.substringBefore(" · ").replace(Regex("\\s+(W|Women)$"), "").lowercase() + "|" +
        (WOMEN.containsMatchIn(f.name.substringBefore(" · ")) || WOMEN.containsMatchIn(f.name.substringAfter(" · ", "")))

    /** ESPN's teams, the national basketball sides, then LiveScore's football and basketball teams neither has. */
    fun searchAll(q: String): List<Follow> = merge(runCatching { search(q) }.getOrDefault(emptyList()), Nations.basketball(q),
        runCatching { LiveScore.search(q) }.getOrDefault(emptyList()))

    internal fun merge(espn: List<Follow>, sides: List<Follow>, live: List<Follow>): List<Follow> {
        val ids = sides.map { it.id }.toSet()
        val all = espn.filter { it.sport == "soccer" || it.sport == "basketball" } + sides + espn.filter { it.sport != "soccer" && it.sport != "basketball" } +
            live.filter { it.id !in ids }
        // senior sides before the youth ones, in the services' own order
        return all.distinctBy { if (it.league == LiveScore.LEAGUE) same(it) else it.key }.let { l ->
            val taken = l.filter { it.league != LiveScore.LEAGUE }.map { same(it) }.toSet()
            l.filter { it.league != LiveScore.LEAGUE || same(it) !in taken }
        }.sortedBy { Regex("\\bU-?\\d\\d\\b| B$").containsMatchIn(it.name.substringBefore(" · ")) }
    }

    /** Every game known: played, being played and (for football ESPN lists those apart) to come. */
    fun matches(f: Follow): List<Match> {
        if (f.league == LiveScore.LEAGUE) return LiveScore.matches(f)
        val played = parseMatches(f, Net.text(schedule(f)).first)
        val next = if (f.sport != "soccer") emptyList()
            else runCatching { parseMatches(f, Net.text(schedule(f) + "?fixture=true").first) }.getOrDefault(emptyList())
        return (played + next).distinctBy { it.time to it.them }.sortedBy { it.time }
    }

    /** "Olympiacos" over "2 – 1" over "FT · PAOK", or "Sat 19:30" over "vs PAOK". */
    fun parseSchedule(f: Follow, body: String, now: Long): Card = Match.card(f, f.name.substringBefore(" · "), f.image, parseMatches(f, body), now)

    fun parseMatches(f: Follow, body: String): List<Match> {
        val events = JSONObject(body).optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Match>()
        for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val time = iso(comp.optString("date").ifEmpty { e.optString("date") }) ?: continue
            val st = comp.optJSONObject("status")?.optJSONObject("type") ?: e.optJSONObject("status")?.optJSONObject("type")
            if (Regex("POSTPONED|CANCELED|ABANDONED").containsMatchIn(st?.optString("name").orEmpty())) continue
            val teams = comp.optJSONArray("competitors") ?: continue
            var us: JSONObject? = null; var them: JSONObject? = null
            for (k in 0 until teams.length()) { val t = teams.getJSONObject(k)
                if (t.optJSONObject("team")?.optString("id") == f.id) us = t else them = t }
            if (us == null || them == null) continue
            fun score(t: JSONObject) = t.opt("score").let { s -> when (s) { is JSONObject -> s.optString("displayValue"); null -> ""; else -> s.toString() } }
            val tt = them.optJSONObject("team")
            out += Match(time, st?.optString("state").orEmpty(), us.optString("homeAway") == "home",
                tt?.optString("shortDisplayName")?.ifEmpty { null } ?: tt?.optString("displayName").orEmpty(), score(us), score(them),
                st?.optString("shortDetail").orEmpty(),
                e.optJSONObject("league")?.let { it.optString("name").ifEmpty { it.optString("abbreviation") } } ?: e.optJSONObject("seasonType")?.optString("name").orEmpty(),
                tt?.optJSONArray("logos")?.optJSONObject(0)?.optString("href") ?: tt?.optString("logo").orEmpty(),
                when { us.optBoolean("winner") -> 1; them.optBoolean("winner") -> -1; else -> 0 },
                us.optJSONObject("team")?.optString("abbreviation").orEmpty(), tt?.optString("abbreviation").orEmpty(),
                e.optJSONObject("league")?.optString("slug")?.ifEmpty { null } ?: f.league.takeIf { it != "all" }.orEmpty())
        }
        return out
    }

    /** The competitions with a table the team plays in, the one it plays next (or last played) first: code to name. */
    fun competitions(l: List<Match>, now: Long): List<Pair<String, String>> = l.filter { it.league.isNotEmpty() && !Regex("friendly", RegexOption.IGNORE_CASE).containsMatchIn(it.league + it.competition) }
        .filter { kotlin.math.abs(it.time - now) < 120 * 86_400_000L }
        .sortedBy { if (it.time >= now) it.time - now else (now - it.time) * 2 }.distinctBy { it.league }.map { it.league to it.competition }

    /** A competition's tables; only the team's own group where it has several. */
    fun tables(f: Follow, league: String): List<Table> {
        val all = if (f.league == LiveScore.LEAGUE) LiveScore.tables(f.sport, league)
            else parseTables(Net.text("https://site.api.espn.com/apis/v2/sports/${f.sport}/$league/standings").first)
        return all.filter { t -> t.rows.any { it.id == f.id } }.ifEmpty { all }
    }

    fun parseTables(body: String): List<Table> {
        val out = ArrayList<Table>()
        fun walk(n: JSONObject) {
            val e = n.optJSONObject("standings")?.optJSONArray("entries")
            if (e != null && e.length() > 0) {
                val rows = (0 until e.length()).map { i ->
                    val o = e.getJSONObject(i); val t = o.getJSONObject("team"); val st = o.optJSONArray("stats")
                    val v = HashMap<String, String>()
                    if (st != null) for (k in 0 until st.length()) st.getJSONObject(k).let { v[it.optString("name")] = it.optString("displayValue") }
                    val soccer = "rank" in v
                    fun n(k: String) = v[k]?.toIntOrNull() ?: 0
                    Table.Row(n(if (soccer) "rank" else "playoffSeed"), t.optString("id"), t.optString("shortDisplayName").ifEmpty { t.optString("displayName") },
                        t.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty(),
                        v["gamesPlayed"] ?: "${n("wins") + n("losses") + n("ties")}", v["wins"].orEmpty(), if (soccer || "ties" in v) v["ties"].orEmpty() else "", v["losses"].orEmpty(),
                        v["pointDifferential"].orEmpty(), if (soccer) v["points"].orEmpty() else v["winPercent"].orEmpty(),
                        o.optJSONObject("note")?.optString("color")?.removePrefix("#")?.toLongOrNull(16)?.let { (it or 0xFF000000).toInt() } ?: 0,
                        o.optJSONObject("note")?.optString("description").orEmpty())
                }
                // without a rank of its own: by wins
                out += Table(n.optString("name"), if (rows.all { it.rank > 0 }) rows.sortedBy { it.rank } else rows.sortedByDescending { it.won.toIntOrNull() ?: 0 }
                    .mapIndexed { i, r -> Table.Row(i + 1, r.id, r.name, r.badge, r.played, r.won, r.drawn, r.lost, r.diff, r.points, r.color, r.note) })
            }
            n.optJSONArray("children")?.let { c -> for (i in 0 until c.length()) walk(c.getJSONObject(i)) }
        }
        walk(JSONObject(body)); return out
    }

    private fun iso(s: String): Long? = listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'").firstNotNullOfOrNull { p ->
        runCatching { SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time }.getOrNull()
    }

    /** For a card: "19:30" today, "Sat 19:30" within the week, "12 Dec". */
    fun brief(t: Long, now: Long, tz: TimeZone = TimeZone.getDefault()): String = when_(t, now, tz).removePrefix("Today ").let {
        if (it.startsWith("Tomorrow ")) SimpleDateFormat("EEE", Locale.getDefault()).apply { timeZone = tz }.format(t) + it.removePrefix("Tomorrow") else it }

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

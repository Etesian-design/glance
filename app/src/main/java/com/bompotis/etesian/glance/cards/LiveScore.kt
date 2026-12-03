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
    const val BADGES = "https://lsm-static-prod.livescore.com/medium/"
    private val DAY = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    class Game(val time: Long, val state: String, val clock: String, val t1: Team, val t2: Team, val s1: String,
               val s2: String, val competition: String, val league: String = "", val name: String = "")
    class Team(val id: String, val name: String, val badge: String, val code: String = "")

    // A day's games serve every team followed: kept for a minute around now, for half a day otherwise.
    private val days = object : LinkedHashMap<String, Pair<Long, List<Game>>>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Long, List<Game>>>) = size > 40
    }
    private fun day(sport: String, t: Long): List<Game> {
        val now = System.currentTimeMillis()
        val date = synchronized(DAY) { DAY.format(t) }
        val keep = if (kotlin.math.abs(t - now) < 36 * 3600_000L) 60_000L else 12 * 3600_000L
        synchronized(days) { days["$sport/$date"] }?.takeIf { now - it.first < keep }?.let { return it.second }
        return parseDay(Net.text("https://prod-public-api.livescore.com/v1/api/app/date/$sport/$date/0?MD=1").first)
            .also { g -> synchronized(days) { days["$sport/$date"] = now to g } }
    }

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
                    Team(it.optString("ID"), it.optString("Nm"), it.optString("Img").takeIf { s -> s.isNotEmpty() }?.let { s -> BADGES + s }.orEmpty(), it.optString("Abr"))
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
                out += Game(time, state, eps, t1, t2, e.optString("Tr1"), e.optString("Tr2"), comp, st.optString("Ccd") + "/" + st.optString("Scd"),
                    // the competition's own name; [competition] is its country
                    st.optString("Snm").ifEmpty { comp })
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
                Follow(CardKind.TEAM, "ls:${t.id}", "${t.name} · ${g.competition}", sport, LEAGUE, t.badge,
                    Nations.of(t.name) ?: Nations.of(g.competition).orEmpty()).let { f ->
                    // a club's country is its league's, whichever of its competitions came first
                    seen["$sport:${t.id}"] = seen["$sport:${t.id}"]?.let { if (it.country.isEmpty()) it.copy(country = f.country) else it } ?: f
                }
        }
        return seen.values.toList()
    }

    /** The team's games: a week back and two ahead; a national basketball side's also in the windows before and after now. */
    fun matches(f: Follow, now: Long = System.currentTimeMillis()): List<Match> {
        val d = 86_400_000L
        val times = ((if (Nations.isBasketball(f)) emptyList() else (-7..14).toList()) + listOf(-1, 0, 1)).map { now + it * d }.toMutableSet()
        if (Nations.isBasketball(f)) {
            fun at(s: String) = synchronized(DAY) { DAY.parse(s)!!.time }
            val w = Nations.WINDOWS.map { (a, b) -> at(a) to at(b) + d - 1 }
            (w.filter { it.second < now }.takeLast(2) + w.filter { it.second >= now }.take(2)).forEach { (a, b) -> var t = a; while (t <= b) { times += t + d / 2; t += d } }
        }
        val seen = HashSet<String>()
        return times.sorted().filter { seen.add(synchronized(DAY) { DAY.format(it) }) }
            .flatMap { runCatching { day(f.sport, it) }.getOrDefault(emptyList()) }.let { matchesOf(f, it) }
    }

    fun tables(sport: String, league: String) = parseTables(Net.text("https://prod-public-api.livescore.com/v1/api/app/stage/$sport/$league/0?MD=1").first)
    /** Each group's whole table (type 1; the others are home and away). */
    fun parseTables(body: String): List<Table> {
        val stages = JSONObject(body).optJSONArray("Stages") ?: return emptyList()
        return (0 until stages.length()).map { stages.getJSONObject(it) }.flatMap { st ->
            val l = st.optJSONObject("LeagueTable")?.optJSONArray("L") ?: return@flatMap emptyList()
            (0 until l.length()).mapNotNull { i -> l.getJSONObject(i).optJSONArray("Tables") }.mapNotNull { t ->
                (0 until t.length()).map { t.getJSONObject(it) }.let { a -> a.firstOrNull { it.optInt("LTT") == 1 } ?: a.firstOrNull() }
            }.map { t ->
                val a = t.getJSONArray("team")
                Table(t.optString("name").ifEmpty { st.optString("Snm") }, (0 until a.length()).map { a.getJSONObject(it) }.map { r ->
                    val gd = r.optInt("gd")
                    Table.Row(r.optInt("rnk"), "ls:" + r.optString("Tid"), r.optString("Tnm"), r.optString("Img").let { if (it.isEmpty()) "" else BADGES + it },
                        r.optString("pld"), r.optString("winn"), if (st.optInt("hasDraw", 0) == 1 || r.optInt("drw") > 0) r.optString("drwn") else "", r.optString("lstn"), if (gd > 0) "+$gd" else "$gd", r.optString("ptsn"))
                })
            }
        }
    }

    fun matchesOf(f: Follow, games: List<Game>): List<Match> = games.filter { it.state != "off" && ("ls:${it.t1.id}" == f.id || "ls:${it.t2.id}" == f.id) }.map { g ->
        val home = "ls:${g.t1.id}" == f.id
        val ours = if (home) g.s1 else g.s2; val theirs = if (home) g.s2 else g.s1
        Match(g.time, g.state, home, if (home) g.t2.name else g.t1.name, ours, theirs, g.clock, g.name.ifEmpty { g.competition }, if (home) g.t2.badge else g.t1.badge,
            if (g.state == "post") (ours.toIntOrNull() ?: 0).compareTo(theirs.toIntOrNull() ?: 0).coerceIn(-1, 1) else 0,
            if (home) g.t1.code else g.t2.code, if (home) g.t2.code else g.t1.code, g.league)
    }.distinctBy { it.time to it.them }.sortedBy { it.time }

    fun cardOf(f: Follow, games: List<Game>, now: Long): Card = Match.card(f, f.name.substringBefore(" · "),
        f.image.ifEmpty { games.flatMap { listOf(it.t1, it.t2) }.firstOrNull { "ls:${it.id}" == f.id }?.badge.orEmpty() }, matchesOf(f, games), now)
}

package com.bompotis.etesian.glance.cards

import org.json.JSONArray
import org.json.JSONObject

/**
 * Glance's cards (owner 2026-12-02): small live tiles under the News screen's search bar, as Google Discover has, for
 * what the user follows: a team's games and scores (clubs or national sides, any sport ESPN covers), a stock or index,
 * an exchange rate. [Follow] is what the user picked; [Card] is what is shown, made by [CardsStore] from the web.
 */
enum class CardKind { TEAM, STOCK, FX, WEATHER, SUN, MOON }

/** What the user follows. TEAM: [id] ESPN team id, [sport]/[league] its paths; STOCK: [id] the Yahoo symbol; FX: [id] "EUR/USD"; WEATHER and SUN: [id] "lat,lon", [sport] the place's time zone; MOON: "moon". */
data class Follow(val kind: CardKind, val id: String, val name: String, val sport: String = "", val league: String = "",
                  val image: String = "", val country: String = "") {
    /** The national flag ("" when the country is not known), and the sport's ball. */
    val flag get() = when {
        kind == CardKind.FX -> id.split("/").joinToString(" ") { Nations.flag(it.take(2)) }
        kind == CardKind.WEATHER || kind == CardKind.SUN -> Nations.flag(country)
        kind != CardKind.TEAM -> ""
        else -> (country.ifEmpty { Nations.of(name.substringBefore(" · ")).orEmpty() }).let { if (it.isEmpty()) "" else Nations.flag(it) }
    }
    val ball get() = if (kind == CardKind.TEAM) Nations.ball(sport) else ""
    val key get() = "${kind.name}:$id"
    fun toJson(): JSONObject = JSONObject().put("kind", kind.name).put("id", id).put("name", name).put("sport", sport)
        .put("league", league).put("image", image).put("country", country)
    companion object {
        fun fromJson(o: JSONObject) = Follow(CardKind.valueOf(o.getString("kind")), o.getString("id"), o.optString("name"),
            o.optString("sport"), o.optString("league"), o.optString("image"), o.optString("country"))
        fun list(s: String?): List<Follow> = runCatching {
            JSONArray(s ?: "[]").let { a -> (0 until a.length()).map { fromJson(a.getJSONObject(it)) } }
        }.getOrDefault(emptyList())
        fun json(l: List<Follow>) = JSONArray(l.map { it.toJson() }).toString()
    }
}

/**
 * One card, two short lines (owner 2026-12-03): [title] and [detail] on the first ("GRE - SRB" "FT", "S&P 500" "−0.04%"),
 * [value] on the second ("1 – 0") between [left] and [right] (a picture's URL or an emoji; home team left, away right).
 * [trend] +1 up or won / -1 down or lost / 0, [live] a game being played.
 */
data class Card(val key: String, val kind: CardKind, val title: String, val value: String, val detail: String,
                val trend: Int = 0, val live: Boolean = false, val image: String = "", val link: String = "",
                val time: Long = 0, val ball: String = "", val flag: String = "",
                val left: String = "", val right: String = "") {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("kind", kind.name).put("title", title).put("value", value)
        .put("detail", detail).put("trend", trend).put("live", live).put("image", image).put("link", link).put("time", time).put("ball", ball).put("flag", flag).put("left", left).put("right", right)
    companion object {
        fun fromJson(o: JSONObject) = Card(o.getString("key"), CardKind.valueOf(o.getString("kind")), o.optString("title"),
            o.optString("value"), o.optString("detail"), o.optInt("trend"), o.optBoolean("live"), o.optString("image"),
            o.optString("link"), o.optLong("time"), o.optString("ball"), o.optString("flag"),
            o.optString("left"), o.optString("right"))
    }
}

/** One game of a followed team, from its side. [state] pre, in or post; [clock] the minute while played; [result] +1 won, -1 lost. */
data class Match(val time: Long, val state: String, val home: Boolean, val them: String, val ours: String, val theirs: String,
                 val clock: String = "", val competition: String = "", val badge: String = "", val result: Int = 0,
                 val ourCode: String = "", val theirCode: String = "", val league: String = "") {
    /** As everywhere: the home side's first. */
    val score get() = if (home) "$ours – $theirs" else "$theirs – $ours"
    companion object {
        fun fromJson(o: JSONObject) = Match(o.optLong("time"), o.optString("state"), o.optBoolean("home"), o.optString("them"), o.optString("ours"),
            o.optString("theirs"), o.optString("clock"), o.optString("competition"), o.optString("badge"), o.optInt("result"),
            o.optString("ourCode"), o.optString("theirCode"), o.optString("league"))
        /** The game a card shows: one being played; else the last if it was within a day and a half; else the next; else the last. */
        fun shown(l: List<Match>, now: Long): Match? {
            val last = l.filter { it.state == "post" }.maxByOrNull { it.time }
            return l.firstOrNull { it.state == "in" } ?: last?.takeIf { now - it.time < 36 * 3600_000L }
                ?: l.filter { it.state == "pre" && it.time > now - 3 * 3600_000L }.minByOrNull { it.time } ?: last
        }
        fun card(f: Follow, name: String, badge: String, l: List<Match>, now: Long): Card {
            val g = shown(l, now) ?: return Card(f.key, CardKind.TEAM, name, "–", "No games", image = badge)
            fun sign(team: String, picture: String) = Nations.of(team)?.let { Nations.flag(it) } ?: picture.ifEmpty { f.ball }
            val us = g.ourCode.ifEmpty { code(name) } to sign(name, badge)
            val them = g.theirCode.ifEmpty { code(g.them) } to sign(g.them, g.badge)
            val (home, away) = if (g.home) us to them else them to us
            return Card(f.key, CardKind.TEAM, "${home.first} - ${away.first}", if (g.state == "pre") Sports.brief(g.time, now) else g.score,
                when (g.state) { "pre" -> ""; "in" -> minute(g.clock); else -> if (now - g.time < 36 * 3600_000L) "FT" else Sports.brief(g.time, now) }, trend = if (g.state == "post") g.result else 0,
                live = g.state == "in", image = badge, time = g.time, left = home.second, right = away.second)
        }
        /** Without the service's own short name: the first three letters ("Liverpool": LIV; PAOK stays). */
        fun code(name: String) = name.trim().let { if (it.length <= 4) it else it.filter { c -> c.isLetterOrDigit() }.take(3) }.uppercase()
        /** "63" reads as a minute; HT, Q3 and "63'" stay. */
        fun minute(clock: String) = if (clock.isNotEmpty() && clock.all { it.isDigit() || it == '+' }) "$clock'" else clock
    }
}

/** A competition's table, or one of its groups. [note]: what a place leads to ("Championship playoffs"), in [color]. */
class Table(val name: String, val rows: List<Row>) {
    class Row(val rank: Int, val id: String, val name: String, val badge: String, val played: String, val won: String, val drawn: String,
              val lost: String, val diff: String, val points: String, val color: Int = 0, val note: String = "")
    companion object {
        fun fromJson(a: JSONArray): List<Table> = (0 until a.length()).map { a.getJSONObject(it) }.map { t ->
            Table(t.optString("name"), t.getJSONArray("rows").let { r -> (0 until r.length()).map { r.getJSONArray(it) } }.map { r ->
                Row(r.getInt(0), r.getString(1), r.getString(2), "", r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7), r.getString(8)) })
        }
    }
}

/** A card's own page: a team's games, or a price's history and figures. */
class Detail(val matches: List<Match> = emptyList(), val points: List<Pair<Long, Double>> = emptyList(),
             val figures: List<Pair<String, String>> = emptyList()) {
    companion object {
        fun fromJson(o: JSONObject): Detail {
            fun a(k: String) = o.optJSONArray(k) ?: JSONArray()
            return Detail(a("matches").let { a -> (0 until a.length()).map { Match.fromJson(a.getJSONObject(it)) } },
                a("points").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getLong(0) to p.getDouble(1) } } },
                a("figures").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } })
        }
    }
}

package com.bompotis.etesian.glance.cards

import org.json.JSONArray
import org.json.JSONObject

/**
 * Glance's cards (owner 2026-12-02): small live tiles under the News screen's search bar, as Google Discover has, for
 * what the user follows: a team's games and scores (clubs or national sides, any sport ESPN covers), a stock or index,
 * an exchange rate. [Follow] is what the user picked; [Card] is what is shown, made by [CardsStore] from the web.
 */
enum class CardKind { TEAM, STOCK, FX }

/** What the user follows. TEAM: [id] ESPN team id, [sport]/[league] its paths; STOCK: [id] the Yahoo symbol; FX: [id] "EUR/USD". */
data class Follow(val kind: CardKind, val id: String, val name: String, val sport: String = "", val league: String = "",
                  val image: String = "", val country: String = "") {
    /** The national flag ("" when the country is not known), and the sport's ball. */
    val flag get() = when {
        kind == CardKind.FX -> id.split("/").joinToString(" ") { Nations.flag(it.take(2)) }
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
 * One card: [title] small on top ("Olympiacos", "AAPL", "EUR → USD"), [value] big ("2 – 1", "351.38", "1.0856"),
 * [detail] under it ("FT · vs PAOK", "+0.19 (0.05%)"), [trend] +1 up / -1 down / 0, [live] a game being played,
 * [image] a logo URL or "", [link] what a tap opens (a web page).
 */
data class Card(val key: String, val kind: CardKind, val title: String, val value: String, val detail: String,
                val trend: Int = 0, val live: Boolean = false, val image: String = "", val link: String = "",
                val time: Long = 0, val ball: String = "", val flag: String = "") {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("kind", kind.name).put("title", title).put("value", value)
        .put("detail", detail).put("trend", trend).put("live", live).put("image", image).put("link", link).put("time", time).put("ball", ball).put("flag", flag)
    companion object {
        fun fromJson(o: JSONObject) = Card(o.getString("key"), CardKind.valueOf(o.getString("kind")), o.optString("title"),
            o.optString("value"), o.optString("detail"), o.optInt("trend"), o.optBoolean("live"), o.optString("image"),
            o.optString("link"), o.optLong("time"), o.optString("ball"), o.optString("flag"))
    }
}

/** One game of a followed team, from its side. [state] pre, in or post; [clock] the minute while played; [result] +1 won, -1 lost. */
data class Match(val time: Long, val state: String, val home: Boolean, val them: String, val ours: String, val theirs: String,
                 val clock: String = "", val competition: String = "", val badge: String = "", val result: Int = 0) {
    companion object {
        fun fromJson(o: JSONObject) = Match(o.optLong("time"), o.optString("state"), o.optBoolean("home"), o.optString("them"), o.optString("ours"),
            o.optString("theirs"), o.optString("clock"), o.optString("competition"), o.optString("badge"), o.optInt("result"))
        /** The game a card shows: one being played; else the last if it was within a day and a half; else the next; else the last. */
        fun shown(l: List<Match>, now: Long): Match? {
            val last = l.filter { it.state == "post" }.maxByOrNull { it.time }
            return l.firstOrNull { it.state == "in" } ?: last?.takeIf { now - it.time < 36 * 3600_000L }
                ?: l.filter { it.state == "pre" && it.time > now - 3 * 3600_000L }.minByOrNull { it.time } ?: last
        }
        fun card(f: Follow, name: String, badge: String, l: List<Match>, now: Long): Card {
            val g = shown(l, now) ?: return Card(f.key, CardKind.TEAM, name, "–", "No games", image = badge)
            return if (g.state == "pre") Card(f.key, CardKind.TEAM, name, Sports.when_(g.time, now), "vs ${g.them}", image = badge, time = g.time)
            else Card(f.key, CardKind.TEAM, name, "${g.ours} – ${g.theirs}", (if (g.state == "in") g.clock else "FT") + " · ${g.them}",
                trend = if (g.state == "post") g.result else 0, live = g.state == "in", image = badge, time = g.time)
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

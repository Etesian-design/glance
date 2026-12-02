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
                  val image: String = "") {
    val key get() = "${kind.name}:$id"
    fun toJson(): JSONObject = JSONObject().put("kind", kind.name).put("id", id).put("name", name).put("sport", sport)
        .put("league", league).put("image", image)
    companion object {
        fun fromJson(o: JSONObject) = Follow(CardKind.valueOf(o.getString("kind")), o.getString("id"), o.optString("name"),
            o.optString("sport"), o.optString("league"), o.optString("image"))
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
                val time: Long = 0) {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("kind", kind.name).put("title", title).put("value", value)
        .put("detail", detail).put("trend", trend).put("live", live).put("image", image).put("link", link).put("time", time)
    companion object {
        fun fromJson(o: JSONObject) = Card(o.getString("key"), CardKind.valueOf(o.getString("kind")), o.optString("title"),
            o.optString("value"), o.optString("detail"), o.optInt("trend"), o.optBoolean("live"), o.optString("image"),
            o.optString("link"), o.optLong("time"))
    }
}

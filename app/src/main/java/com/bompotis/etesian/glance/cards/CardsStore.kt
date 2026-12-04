package com.bompotis.etesian.glance.cards

import android.content.Context
import android.net.Uri
import android.util.Log
import com.bompotis.etesian.glance.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * The cards' data: what the user follows (Glance's settings), and the last cards made from the web, kept in a file
 * so the News screen shows them at once, offline too. Fetched with the news and whenever the News screen comes up,
 * at most every 10 minutes, or every 2 while a followed game is being played or about to start.
 */
object CardsStore {
    private const val TAG = "GlanceCards"
    const val FOLLOWS = "cards"
    val URI: Uri = Uri.parse("content://com.bompotis.etesian.glance/cards")
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var cards: List<Card>? = null
    @Volatile private var fetched = 0L
    /** Set by a test (from the shell only): these cards are shown and the web is not asked until [fixtureUntil]. */
    @Volatile private var fixtureUntil = 0L

    fun follows(ctx: Context): List<Follow> = Follow.list(Prefs.of(ctx).getString(FOLLOWS, "[]"))
    fun setFollows(ctx: Context, l: List<Follow>) {
        Prefs.of(ctx).edit().putString(FOLLOWS, Follow.json(l.distinctBy { it.key })).apply()
        synchronized(this) { cards = cards(ctx).filter { c -> l.any { it.key == c.key } } }
        changed(ctx); refresh(ctx, force = true)
    }
    fun add(ctx: Context, f: Follow) = setFollows(ctx, follows(ctx) + f)
    fun remove(ctx: Context, key: String) = setFollows(ctx, follows(ctx).filter { it.key != key })

    private fun file(ctx: Context) = File(ctx.filesDir, "cards.json")

    /** The cards in the user's order. */
    fun cards(ctx: Context): List<Card> {
        cards?.let { return order(ctx, it) }
        val read = runCatching { JSONArray(file(ctx).readText()).let { a -> (0 until a.length()).map { Card.fromJson(a.getJSONObject(it)) } } }
            .getOrDefault(emptyList())
        synchronized(this) { if (cards == null) cards = read }
        return order(ctx, cards!!)
    }

    private fun order(ctx: Context, l: List<Card>): List<Card> {
        if (System.currentTimeMillis() < fixtureUntil) return l
        val f = follows(ctx).map { it.key }
        return l.filter { it.key in f }.sortedBy { f.indexOf(it.key) }
    }

    fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        if (now < fixtureUntil) return
        val busy = cards(app).any { it.live || (it.kind == CardKind.TEAM && it.time in now - 3 * 3600_000L..now + 15 * 60_000L) }
        if (!force && now - fetched < (if (busy) 2 else 10) * 60_000L) return
        fetched = now
        io.execute {
            if (follows(app).any { it.id == EtesianPlace.ID }) EtesianPlace.read(app)
            val old = cards(app).associateBy { it.key }
            val fresh = follows(app).mapNotNull { f ->
                runCatching { when (f.kind) { CardKind.TEAM -> Sports.card(f); CardKind.STOCK -> Markets.stock(f); CardKind.FX -> Markets.fx(f)
                    CardKind.WEATHER -> Sky.weather(f); CardKind.SUN -> Sky.sunCard(f, now); CardKind.MOON -> Sky.moonCard(f, now) } }
                    .onFailure { Log.w(TAG, "${f.key}: $it") }.getOrNull()?.copy(ball = f.ball, flag = f.flag) ?: old[f.key]   // offline: the last one stays
            }
            synchronized(this) { cards = fresh }
            runCatching { file(app).writeText(JSONArray(fresh.map { it.toJson() }).toString()) }
            changed(app)
        }
    }

    /** Test cards (JSON array of [Card]s) for 10 minutes, or none ("[]" ends it). */
    fun fixture(ctx: Context, json: String) {
        val l = JSONArray(json).let { a -> (0 until a.length()).map { Card.fromJson(a.getJSONObject(it)) } }
        if (l.isEmpty()) { fixtureUntil = 0; synchronized(this) { cards = null } }
        else { fixtureUntil = System.currentTimeMillis() + 10 * 60_000L; synchronized(this) { cards = l } }
        changed(ctx)
    }

    /** A test's page for a card (from the shell only): {"TEAM:1": {"matches": [...]}}, while the fixture lasts. */
    @Volatile private var details: JSONObject? = null
    fun detailFixture(json: String) { details = JSONObject(json) }

    fun follow(ctx: Context, key: String): Follow? = also { if (key.endsWith(":" + EtesianPlace.ID)) EtesianPlace.read(ctx) }.follows(ctx).firstOrNull { it.key == key } ?: cards(ctx).firstOrNull { it.key == key }
        ?.let { c -> Follow(c.kind, key.substringAfter(":"), c.title, image = c.image) }

    /** A team's table in one competition, from the web (off the main thread). */
    fun tables(f: Follow, league: String): List<Table> {
        if (System.currentTimeMillis() < fixtureUntil) return details?.optJSONObject(f.key)?.optJSONArray("tables")?.let { Table.fromJson(it) }.orEmpty()
        return Sports.tables(f, league)
    }

    /** A card's page, from the web (off the main thread). */
    fun detail(f: Follow, range: String): Detail {
        if (System.currentTimeMillis() < fixtureUntil) return details?.optJSONObject(f.key)?.let { Detail.fromJson(it) } ?: Detail()
        return when (f.kind) {
            CardKind.TEAM -> Detail(matches = Sports.matches(f))
            CardKind.STOCK -> Markets.history(f, range)
            CardKind.FX -> Markets.rates(f, range)
            CardKind.WEATHER -> Sky.weatherPage(f)
            CardKind.SUN -> Sky.sunPage(f, System.currentTimeMillis())
            CardKind.MOON -> Sky.moonPage(System.currentTimeMillis())
        }
    }

    private fun changed(ctx: Context) = ctx.contentResolver.notifyChange(URI, null)
}

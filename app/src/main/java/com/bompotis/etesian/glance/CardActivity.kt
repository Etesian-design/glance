package com.bompotis.etesian.glance

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.bompotis.etesian.glance.cards.Card
import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.CardsStore
import com.bompotis.etesian.glance.cards.Detail
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.LiveScore
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Match
import com.bompotis.etesian.glance.cards.Nations
import com.bompotis.etesian.glance.cards.Picks
import com.bompotis.etesian.glance.cards.Sports
import com.bompotis.etesian.glance.cards.Table
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.settings.Chart
import com.bompotis.etesian.glance.settings.Kit
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A card's own page (owner 2026-12-03: not a website). A team: the game now, next or last, the games to come and the
 * results; a stock: its price, a chart by range, its figures; a rate: a converter, a chart, its range; each with the
 * stories Glance has about it. What the card knows shows at once, the rest when the web answers.
 */
class CardActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var scroll: ScrollView
    private lateinit var follow: Follow
    private var detail: Detail? = null
    private var failed = false
    private var range = ""
    private var amount = "1"
    private var seq = 0
    private var tab = "games"
    private var league = ""
    private var allGroups = false
    private var tables: Map<String, List<Table>?> = emptyMap()   // by competition; null: could not be read
    private val loading = HashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val f = CardsStore.follow(this, intent.getStringExtra("key").orEmpty())
        if (f == null) { finish(); return }
        follow = f
        range = savedInstanceState?.getString("range") ?: if (f.kind == CardKind.STOCK) "1D" else "1M"
        tab = savedInstanceState?.getString("tab") ?: "games"
        allGroups = savedInstanceState?.getBoolean("allGroups") ?: false
        league = savedInstanceState?.getString("league").orEmpty()
        amount = savedInstanceState?.getString("amount") ?: "1"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c(Ui.BACKGROUND)) }
        scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
        }
        Ui.toolbar(this, root, back = true, actions = listOf(Ui.Action("settings", R.drawable.tb_settings, getString(R.string.cards)))) {
            startActivity(android.content.Intent(this, SettingsActivity::class.java).putExtra("page", "cards"))
        }
        draw()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("range", range); out.putString("tab", tab); out.putString("league", league); out.putBoolean("allGroups", allGroups); out.putString("amount", amount) }

    private val again = Runnable { fetch() }
    override fun onResume() { super.onResume(); if (::follow.isInitialized) fetch() }
    override fun onPause() { super.onPause(); main.removeCallbacks(again) }
    override fun onDestroy() { super.onDestroy(); main.removeCallbacksAndMessages(null); io.shutdown() }

    private fun fetch() {
        val mine = ++seq; val r = range
        main.removeCallbacks(again)
        if (io.isShutdown) return
        io.execute {
            val got = runCatching { CardsStore.detail(follow, r) }.onFailure { android.util.Log.w("GlanceCards", "page ${follow.key}: $it") }.getOrNull()
            main.post {
                if (mine != seq || isDestroyed) return@post
                failed = got == null; if (got != null) detail = got
                draw()
                // While a game is played the score stays fresh.
                if (got?.matches?.any { it.state == "in" } == true) main.postDelayed(again, 45_000)
            }
        }
    }

    private fun c(id: Int) = Ui.color(this, id)
    private fun px(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun text(t: String, size: Float, color: Int = c(Ui.PRIMARY), bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); typeface = if (bold) Kit.BOLD else Kit.PLAIN
    }
    private fun trend(t: Int) = when { t > 0 -> Chart.GREEN; t < 0 -> Chart.RED; else -> c(Ui.SECONDARY) }

    private fun draw() {
        val y = scroll.scrollY
        val card = CardsStore.cards(this).firstOrNull { it.key == follow.key }
        scroll.removeAllViews()
        scroll.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, px(24f))
            val name = follow.name.substringBefore(" · ")
            addView(Kit.title(this@CardActivity, if (follow.kind == CardKind.TEAM) (name + " " + follow.flag).trim() else name))
            when (follow.kind) { CardKind.TEAM -> team(this, card); CardKind.STOCK -> stock(this, card); CardKind.FX -> fx(this, card); else -> sky(this, card) }
            if (failed) addView(Kit.note(this@CardActivity, getString(R.string.card_failed)))
            else if (detail == null) addView(Kit.note(this@CardActivity, getString(R.string.finding)))
            if (follow.kind == CardKind.STOCK) stories(this, name)
        })
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ── A team ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun team(page: LinearLayout, card: Card?) {
        val now = System.currentTimeMillis()
        val sub = listOf(follow.ball + " " + Nations.sport(follow.sport), follow.name.substringAfter(" · ", "")).filter { it.isNotBlank() }.joinToString(" · ")
        page.addView(Kit.note(this, sub.trim()))
        val all = detail?.matches.orEmpty()
        val shown = Match.shown(all, now)
        if (shown != null) page.addView(hero(shown, now))
        else if (card != null) page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER; orientation = LinearLayout.VERTICAL; setPadding(px(16f), px(12f), px(16f), px(12f))
            addView(text(card.value, 34f, bold = true).apply { gravity = Gravity.CENTER }); addView(text(card.detail, 16f, c(Ui.SECONDARY)).apply { gravity = Gravity.CENTER })
        })
        if (detail != null && all.isEmpty() && !failed) page.addView(Kit.note(this, getString(R.string.no_games)))
        // Games, the table and the news, one at a time (owner 2026-12-03)
        val comps = Sports.competitions(all, now)
        val news = about(name())
        val tabs = listOfNotNull("games" to getString(R.string.tab_games), ("table" to getString(R.string.tab_table)).takeIf { comps.isNotEmpty() },
            ("news" to getString(R.string.news)).takeIf { news.isNotEmpty() })
        val on = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0)
        if (tabs.size > 1) page.addView(Kit.segmented(this, tabs.map { it.second }, on) { tab = tabs[it].first; draw() })
        when (tabs[on].first) {
            "table" -> table(page, comps)
            "news" -> news.forEach { page.addView(story(it)) }
            else -> {
                val next = all.filter { it.state == "pre" && it.time > now - 3 * 3600_000L && it !== shown }
                if (next.isNotEmpty()) { page.addView(Kit.header(this, getString(R.string.games_next))); next.take(8).forEach { page.addView(game(it)) } }
                val last = all.filter { it.state == "post" && it !== shown }.sortedByDescending { it.time }
                if (last.isNotEmpty()) { page.addView(Kit.header(this, getString(R.string.games_last))); last.take(12).forEach { page.addView(game(it)) } }
            }
        }
        if (tabs[on].first != "news") page.addView(Kit.note(this, getString(R.string.card_source, if (follow.league == LiveScore.LEAGUE) "LiveScore" else "ESPN")))
    }

    private fun name() = follow.name.substringBefore(" · ")

    /** The team's place in a competition; with several, a choice of which. The followed team stands out. */
    private fun table(page: LinearLayout, comps: List<Pair<String, String>>) {
        val at = comps.indexOfFirst { it.first == league }.coerceAtLeast(0)
        val code = comps[at].first
        if (comps.size > 1) page.addView(Kit.choice(this, getString(R.string.competition), comps.map { it.second.ifEmpty { it.first } }, at) { league = comps[it].first; draw() })
        if (code !in tables) {
            page.addView(Kit.note(this, getString(R.string.finding)))
            if (loading.add(code)) io.execute {
                val got = runCatching { CardsStore.tables(follow, code) }.onFailure { android.util.Log.w("GlanceCards", "table $code: $it") }.getOrNull()
                main.post { loading.remove(code); if (!isDestroyed) { tables = tables + (code to got); draw() } }
            }
            return
        }
        val l = tables[code]
        if (l == null) {
            page.addView(Kit.note(this, getString(R.string.card_failed)))
            page.addView(Kit.button(this, getString(R.string.try_again)) { tables = tables - code; draw() })
            return
        }
        if (l.isEmpty() || l.all { it.rows.isEmpty() }) { page.addView(Kit.note(this, getString(R.string.no_table))); return }
        // Several groups: the team's own, the others behind a button (owner 2026-12-03: "only showing part of the table")
        val own = l.filter { t -> t.rows.any { it.id == follow.id } }.ifEmpty { l }
        val some = own.size < l.size && !allGroups
        (if (some) own else l).forEach { t ->
            page.addView(Kit.header(this, t.name))
            val draws = t.rows.any { it.drawn.isNotEmpty() }
            fun line(rank: String, name: String, cells: List<String>, row: Table.Row?): View = LinearLayout(this).apply {
                val mine = row?.id == follow.id
                val ink = if (row == null) c(Ui.SECONDARY) else if (mine) c(Ui.ACCENT) else c(Ui.PRIMARY)
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(if (row == null) 30f else 44f); setPadding(px(10f), 0, px(16f), 0)
                if (row != null) contentDescription = (if (mine) "mine:" else "place:") + row.name
                addView(View(this@CardActivity).apply { if (row != null && row.color != 0) setBackgroundColor(row.color) }, LinearLayout.LayoutParams(px(3f), px(26f)))
                addView(text(rank, 15f, ink, mine).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(px(28f), -2))
                if (row != null) addView(Kit.badge(this@CardActivity, row.badge, Nations.of(row.name)?.let { Nations.flag(it) }.orEmpty(), "", 22f).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = px(8f) })
                addView(text(name, 16f, ink, mine || row != null).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                cells.forEachIndexed { i, v -> addView(text(v, if (row == null) 13f else 15f, ink, mine || i == cells.size - 1).apply { gravity = Gravity.CENTER; maxLines = 1 },
                    LinearLayout.LayoutParams(px(if (i >= cells.size - 2) 38f else 26f), -2)) }
            }
            fun cells(p: String, w: String, dr: String, lo: String, gd: String, pts: String) = listOfNotNull(p, w, dr.takeIf { draws }, lo, gd, pts)
            val share = t.rows.any { '.' in it.points }
            page.addView(line("", "", cells("P", "W", "D", "L", "+/−", if (share) "Win" else "Pts"), null))
            t.rows.forEach { page.addView(line("${it.rank}", it.name, cells(it.played, it.won, it.drawn, it.lost, it.diff, it.points), it)) }
            t.rows.filter { it.note.isNotEmpty() }.distinctBy { it.note }.forEach { n ->
                page.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(px(16f), px(6f), px(16f), 0)
                    addView(View(this@CardActivity).apply { setBackgroundColor(n.color) }, LinearLayout.LayoutParams(px(10f), px(10f)).apply { marginEnd = px(8f) })
                    addView(text(n.note, 14f, c(Ui.SECONDARY)))
                })
            }
        }
        if (own.size < l.size) page.addView(Kit.button(this, getString(if (some) R.string.groups_all else R.string.groups_own)) { allGroups = some; draw() })
    }

    /** The game that matters: both sides, home first, the score (or the time) between them. */
    private fun hero(m: Match, now: Long): View {
        val name = follow.name.substringBefore(" · ")
        fun side(n: String, badge: String, flag: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(Kit.badge(this@CardActivity, badge, flag, follow.ball, 60f).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 })
            addView(text(n, 16f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 2; setPadding(0, px(6f), 0, 0) })
        }
        val us = side(name, follow.image, follow.flag)
        val them = side(m.them, m.badge, Nations.of(m.them)?.let { Nations.flag(it) }.orEmpty())
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            val score = m.score
            addView(text(if (m.state == "pre") SimpleDateFormat("HH:mm", Locale.getDefault()).format(m.time) else score, 34f, bold = true).apply { gravity = Gravity.CENTER })
            addView(when (m.state) {
                "in" -> text("● " + Match.minute(m.clock), 15f, Chart.RED, bold = true)
                "pre" -> text(Sports.when_(m.time, now).substringBeforeLast(" " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(m.time)), 15f, c(Ui.SECONDARY))
                else -> text(getString(R.string.full_time), 15f, trend(m.result), bold = true)
            }.apply { gravity = Gravity.CENTER })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(px(12f), px(16f), px(12f), px(8f)); contentDescription = "game"
            addView(LinearLayout(this@CardActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(if (m.home) us else them, LinearLayout.LayoutParams(0, -2, 1f))
                addView(mid, LinearLayout.LayoutParams(0, -2, 1.2f))
                addView(if (m.home) them else us, LinearLayout.LayoutParams(0, -2, 1f))
            })
            if (m.competition.isNotEmpty()) addView(text(m.competition, 14f, c(Ui.SECONDARY)).apply { gravity = Gravity.CENTER; setPadding(0, px(12f), 0, 0) })
        }
    }

    private fun game(m: Match): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(px(16f), px(8f), px(16f), px(8f)); minimumHeight = px(58f); contentDescription = "match:${m.them}"
        addView(Kit.badge(this@CardActivity, m.badge, Nations.of(m.them)?.let { Nations.flag(it) }.orEmpty(), follow.ball, 30f))
        addView(LinearLayout(this@CardActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(text((follow.name.substringBefore(" · ").let { us -> if (m.home) "$us – ${m.them}" else "${m.them} – $us" }), 18f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(text(listOf(SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(m.time), m.competition).filter { it.isNotEmpty() }.joinToString(" · "), 14f, c(Ui.SECONDARY))
                .apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(if (m.state == "pre") text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(m.time), 18f, c(Ui.SECONDARY))
            else text(m.score, 18f, trend(m.result), bold = true))
    }

    // ── A stock or a rate ───────────────────────────────────────────────────────────────────────────────────────────

    private fun price(page: LinearLayout, card: Card?, places: Int?) {
        val big = text(card?.value.orEmpty(), 44f).apply { typeface = Kit.LIGHT; contentDescription = "price" }
        val small = text(card?.detail.orEmpty(), 17f, trend(card?.trend ?: 0), bold = true)
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(16f), px(8f), px(16f), px(8f)); addView(big); addView(small)
        })
        val pts = detail?.points.orEmpty()
        if (pts.size > 1) {
            page.addView(Chart(this, pts) { p ->
                if (p == null) { big.text = card?.value ?: Markets.num(pts.last().second, places); small.text = card?.detail.orEmpty(); small.setTextColor(trend(card?.trend ?: 0)) }
                else {
                    big.text = Markets.num(p.second, places)
                    small.text = SimpleDateFormat(if (range == "1D" || range == "5D") "EEE d MMM HH:mm" else "d MMM yyyy", Locale.getDefault()).format(p.first)
                    small.setTextColor(c(Ui.SECONDARY))
                }
            }, LinearLayout.LayoutParams(-1, px(190f)))
            val from = pts.first().second; val to = pts.last().second
            if (from != 0.0) page.addView(text(getString(R.string.range_change, range, String.format(Locale.getDefault(), "%+.2f%%", (to - from) / from * 100)), 15f, trend(to.compareTo(from)))
                .apply { setPadding(px(16f), px(6f), px(16f), 0) })
        } else page.addView(View(this), LinearLayout.LayoutParams(-1, px(190f)))
        val ranges = (if (follow.kind == CardKind.STOCK) Markets.STOCK_RANGES.keys else Markets.FX_RANGES.keys).toList()
        page.addView(Kit.segmented(this, ranges, ranges.indexOf(range)) { range = ranges[it]; detail = detail?.let { d -> Detail(figures = d.figures) }; draw(); fetch() })
    }

    private fun figures(page: LinearLayout) = detail?.figures.orEmpty().forEach { (k, v) ->
        // a name with nothing beside it heads the ones after it
        if (v.isEmpty()) page.addView(Kit.header(this, k)) else page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(44f); setPadding(px(16f), 0, px(16f), 0)
            addView(text(k, 17f, c(Ui.SECONDARY)), LinearLayout.LayoutParams(0, -2, 1f)); addView(text(v, 17f, bold = true))
        })
    }

    private fun stock(page: LinearLayout, card: Card?) {
        page.addView(Kit.note(this, listOf(follow.id, follow.name.substringAfter(" · ", "")).filter { it.isNotEmpty() }.joinToString(" · ")))
        price(page, card, null); figures(page)
        page.addView(Kit.note(this, getString(R.string.card_source, "Yahoo Finance")))
    }

    private fun fx(page: LinearLayout, card: Card?) {
        val (from, to) = follow.id.split("/")
        page.addView(Kit.note(this, "${follow.flag.replace(" ", " → ")}  ${Picks.currencyName(from)} → ${Picks.currencyName(to)}"))
        price(page, card, 4)
        val rate = detail?.points?.lastOrNull()?.second ?: card?.value?.toDoubleOrNull()
        page.addView(Kit.header(this, getString(R.string.convert)))
        val out = text("", 22f, bold = true).apply { setPadding(px(16f), px(4f), px(16f), px(8f)); contentDescription = "converted" }
        fun show() { val a = amount.replace(',', '.').toDoubleOrNull()
            out.text = if (a == null || rate == null) "" else "${Markets.num(a, 2)} $from = ${Markets.num(a * rate, 2)} $to\n${Markets.num(a, 2)} $to = ${Markets.num(a / rate, 2)} $from" }
        page.addView(Kit.boxed(this, Kit.field(this, getString(R.string.amount), amount) { amount = it; show() }.apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }))
        page.addView(out); show()
        if (detail?.figures?.isNotEmpty() == true) page.addView(Kit.header(this, getString(R.string.over_range, range)))
        figures(page)
        page.addView(Kit.note(this, getString(R.string.card_source, getString(R.string.ecb))))
    }

    // ── Weather, the sun, the moon ──────────────────────────────────────────────────────────────────────────────────

    private fun sky(page: LinearLayout, card: Card?) {
        val sub = follow.name.substringAfter(" · ", "")
        if (sub.isNotEmpty()) page.addView(Kit.note(this, (follow.flag + " " + sub).trim()))
        if (card != null) page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(px(16f), px(8f), px(16f), px(12f))
            addView(text(card.left, 46f)); addView(LinearLayout(this@CardActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(px(16f), 0, 0, 0)
                addView(text(card.value, 40f).apply { typeface = Kit.LIGHT; contentDescription = "price" })
                addView(text(if (follow.kind == CardKind.WEATHER) card.detail else card.title + (if (follow.kind == CardKind.MOON) " · ${card.detail}" else ""), 16f, c(Ui.SECONDARY)))
            })
        })
        figures(page)
        if (follow.kind == CardKind.WEATHER) page.addView(Kit.note(this, getString(R.string.card_source, "Open-Meteo")))
    }

    /** Stories Glance already has that name it, opened in Glance's reader. */
    private fun about(name: String): List<com.bompotis.etesian.glance.news.Article> {
        if (name.length < 4) return emptyList()
        val word = Regex("\\b" + Regex.escape(name) + "\\b", RegexOption.IGNORE_CASE)
        return NewsStore.cached(this).filter { it.time > System.currentTimeMillis() - 14 * 86_400_000L && word.containsMatchIn(it.title) }
            .sortedByDescending { it.time }.distinctBy { it.title }.take(8)
    }
    private fun story(a: com.bompotis.etesian.glance.news.Article) =
        Kit.row(this, a.title, listOf(a.source, Ui.ago(a.time)).filter { it.isNotEmpty() }.joinToString(" · "), chevron = false) { startActivity(Open.article(this, a.link)) }
    private fun stories(page: LinearLayout, name: String) {
        val l = about(name); if (l.isEmpty()) return
        page.addView(Kit.header(this, getString(R.string.in_the_news))); l.forEach { page.addView(story(it)) }
    }
}

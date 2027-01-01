package com.bompotis.etesian.glance

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.CardsStore
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Picks
import com.bompotis.etesian.glance.cards.Sports
import com.bompotis.etesian.glance.news.Digest
import com.bompotis.etesian.glance.news.FeedsClient
import com.bompotis.etesian.glance.news.GoogleNews
import com.bompotis.etesian.glance.news.Net
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.news.Offline
import com.bompotis.etesian.glance.news.OfflineStore
import com.bompotis.etesian.glance.news.Opml
import com.bompotis.etesian.glance.news.Subscription
import com.bompotis.etesian.glance.news.Subscriptions
import com.bompotis.etesian.glance.news.Summaries
import com.bompotis.etesian.glance.notifications.NotificationHistory
import com.bompotis.etesian.glance.search.Assistant
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.search.ShortcutsSource
import com.bompotis.etesian.glance.search.InAppsSource
import com.bompotis.etesian.glance.settings.DragList
import com.bompotis.etesian.glance.settings.ResultsPreview
import com.bompotis.etesian.glance.settings.Kit
import java.util.concurrent.Executors

/**
 * Glance's settings (audit and redesign, owner 2026-12-03): Etesian pages, not Android preference screens, grouped:
 *
 *  Glance ─ On the News screen: Cards › (Teams, Stocks and indices, Exchange rates), News sources ›, Reading ›
 *         ├ Search: What search looks through ›, Search engine, Web suggestions, Clear notification history
 *         └ AI: News summary › (with an agent set up), ask as you type, chats in search, Agents (opens Etesian Messaging's settings); one line without Messaging
 *
 * Every news source has the same place and the same kind of page (Google News, Yahoo News, Etesian Feeds, Web feeds),
 * none on the front page. Pages slide in from the right; Back on the bottom bar goes back a page. The launcher opens a
 * page directly with the "page" extra ("cards").
 */
class SettingsActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val stack = ArrayList<String>()
    private lateinit var frame: FrameLayout
    private var newsDirty = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.color(this@SettingsActivity, Ui.BACKGROUND)) }
        frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            Ui.fit(root, ins, android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime()); ins
        }
        // Back on the bottom bar, as everywhere in Etesian (no Up arrow on top).
        Ui.toolbar(this, root, back = true, actions = emptyList()) {}
        stack += savedInstanceState?.getStringArrayList("stack") ?: listOfNotNull("main", intent.getStringExtra("page"))
        show(animate = false)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (stack.size > 1) { stack.removeAt(stack.size - 1); show(forward = false) } else finish() }
        })
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putStringArrayList("stack", stack) }

    // As it is now: the user may come back from a system page (a permission), or from the Feeds app.
    override fun onResume() { super.onResume(); if (stack.last() in setOf("main", "search_in", "news", "feeds_app")) reload(); syncFeeds(); askAssistant() }

    /** The user's main agent in Etesian Messaging as it is now, or null while that is not known: the summary is offered only with one. */
    private var assistant: Assistant.Ready? = null
    /** The agents there are to choose from; null: Messaging does not say. */
    private var agents: List<Assistant.Agent>? = null

    private fun askAssistant() {
        val ctx = applicationContext
        io.execute {
            val now = Assistant.ready(Assistant.phone(ctx)) { Open.question(ctx, it, "") }
            val all = if (now.on == null) null else Assistant.agents(Assistant.phone(ctx))
            runOnUiThread {
                val before = assistant; assistant = now
                val changed = all != agents; agents = all
                if (!isDestroyed && stack.last() in setOf("main", "summary") && (changed || before?.offered != now.offered || before.on != now.on)) reload()
            }
        }
    }

    /** The web feeds as they are in Feeds now; the page is drawn again only if that changes it. */
    private fun syncFeeds() {
        val ctx = applicationContext
        io.execute { if (Subscriptions.sync(ctx)) runOnUiThread { if (!isDestroyed && stack.last() in setOf("main", "news", "web_feeds")) reload() } }
    }

    override fun onPause() {
        super.onPause()
        if (newsDirty) { newsDirty = false; NewsStore.settingsChanged(this) }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res); reload()
    }

    override fun onDestroy() { super.onDestroy(); main.removeCallbacksAndMessages(null); io.shutdown() }

    private fun open(page: String) { stack += page; show() }

    /** The slide is over: only the current page stays (a quick second tap or Back may have left others under it). */
    private fun settle(v: View) {
        if (shown !== v) return
        (0 until frame.childCount).map { frame.getChildAt(it) }.filter { it !== v }.forEach { frame.removeView(it) }
        v.translationX = 0f
    }
    private var shown: View? = null

    private fun show(animate: Boolean = true, forward: Boolean = true) {
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        val old = frame.getChildAt(frame.childCount - 1)
        val v = page(stack.last()); shown = v
        if (!animate || old == null) { frame.removeAllViews(); frame.addView(v); return }
        val w = frame.width.toFloat()
        if (forward) {
            frame.addView(v); v.translationX = w
            v.animate().translationX(0f).setDuration(220).withEndAction { settle(v) }.start()
        } else {
            frame.addView(v, 0)
            old.animate().translationX(w).setDuration(220).withEndAction { settle(v) }.start()
        }
    }

    /** The page again, as it is now, at the same scroll position. */
    private fun reload() {
        val y = (frame.getChildAt(frame.childCount - 1) as? ScrollView)?.scrollY ?: 0
        frame.removeAllViews()
        val v = page(stack.last()); shown = v; frame.addView(v)
        (v as? ScrollView)?.post { v.scrollTo(0, y) }
    }

    private fun s(id: Int, vararg a: Any): String = getString(id, *a)
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun scroll(title: String, fill: LinearLayout.() -> Unit): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        setBackgroundColor(Ui.color(this@SettingsActivity, Ui.BACKGROUND))
        addView(LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(Kit.title(this@SettingsActivity, title))
            fill()
            setPadding(0, 0, 0, (24 * resources.displayMetrics.density).toInt())
        })
    }

    private fun page(id: String): View = when (id) {
        "search_in" -> searchIn()
        "results" -> results()
        "in_apps" -> inApps()
        "cards" -> cards()
        "teams" -> teams()
        "stocks" -> stocks()
        "add" -> addCard()
        "fx" -> fx()
        "weather" -> places(R.string.weather, CardKind.WEATHER)
        "sun" -> places(R.string.sun, CardKind.SUN)
        "news" -> newsSources()
        "google" -> google()
        "yahoo" -> yahoo()
        "feeds_app" -> feedsApp()
        "web_feeds" -> webFeeds()
        "keywords" -> keywords()
        "reading" -> reading()
        "summary" -> summary()
        else -> mainPage()
    }

    // ── Glance ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun mainPage() = scroll(s(R.string.app_name)) {
        val c = this@SettingsActivity
        addView(Kit.header(c, s(R.string.on_news_screen)))
        val follows = CardsStore.follows(c)
        addView(Kit.row(c, s(R.string.cards), if (follows.isEmpty()) s(R.string.cards_none_short)
            else follows.joinToString(", ") { it.name.substringBefore(" · ") }) { open("cards") })
        addView(Kit.row(c, s(R.string.news_sources), sourcesOn().joinToString(", ").ifEmpty { s(R.string.none_on) }) { open("news") })
        addView(Kit.row(c, s(R.string.reading), s(if (Prefs.reader(c)) R.string.reading_in_glance else R.string.reading_in_browser)) { open("reading") })

        addView(Kit.header(c, s(R.string.search)))
        addView(Kit.row(c, s(R.string.search_covers), searchCovers()) { open("search_in") })
        addView(Kit.row(c, s(R.string.results_look), listOfNotNull(s(if (Prefs.resultsUp(c)) R.string.results_up else R.string.results_down),
            s(R.string.results_best_first).takeIf { Prefs.bestFirst(c) }, s(R.string.results_small).takeIf { Prefs.smallResults(c) })
            .joinToString(", ") { it }) { open("results") })
        val engines = listOf("DuckDuckGo", "Startpage", "Brave Search", "Google", "Bing")
        val urls = listOf(Prefs.DUCKDUCKGO, "https://www.startpage.com/do/search?q=%s", "https://search.brave.com/search?q=%s",
            "https://www.google.com/search?q=%s", "https://www.bing.com/search?q=%s")
        addView(Kit.choice(c, s(R.string.search_engine), engines, urls.indexOf(Prefs.searchEngine(c)).coerceAtLeast(0)) { i ->
            Prefs.of(c).edit().putString(Prefs.SEARCH_ENGINE, urls[i]).apply(); reload()
        })
        addView(Kit.switch(c, s(R.string.web_suggestions), s(R.string.web_suggestions_summary), Prefs.webSuggestions(c)) { on ->
            Prefs.of(c).edit().putBoolean(Prefs.WEB_SUGGESTIONS, on).apply()
        })
        addView(Kit.row(c, s(R.string.clear_notification_history),
            s(R.string.clear_notification_history_summary, NotificationHistory.KEEP_DAYS), chevron = false) {
            Kit.Sheet.menu(c, s(R.string.clear_notification_history_q), listOf(Kit.Sheet.Item(s(R.string.clear)) {
                NotificationHistory.clear(c); toast(s(R.string.cleared))
            }))
        })

        // The agents are Etesian Messaging's (search/Assistant): Glance keeps its own two switches, and points at
        // Messaging for the rest. Without Messaging, one line says so.
        addView(Kit.header(c, s(R.string.ai)))
        val messaging = Assistant.pkg(c)
        if (messaging == null) addView(Kit.note(c, s(R.string.ai_in_messaging)))
        else {
            // switched on, it can always be switched off again
            if (assistant?.offered == true || Prefs.summary(c)) addView(Kit.row(c, s(R.string.news_summary), when {
                !Prefs.summary(c) -> s(R.string.off)
                Prefs.summaryHour(c) < 0 -> s(R.string.summary_when_asked)
                else -> s(R.string.summary_daily, hour(Prefs.summaryHour(c)))
            }) { open("summary") })
            addView(Kit.switch(c, s(R.string.ai_ask_as_you_type), s(R.string.ai_ask_as_you_type_summary), Prefs.askAsYouType(c)) { Prefs.setAskAsYouType(c, it) })
            addView(Kit.switch(c, s(R.string.ai_chats_in_search), s(R.string.ai_chats_in_search_summary), Prefs.chatsInSearch(c)) { Prefs.setChatsInSearch(c, it) })
            addView(Kit.row(c, s(R.string.ai_assistants), s(R.string.ai_assistants_summary)) {
                runCatching { startActivity(Assistant.settingsIntent(messaging)) }.onFailure { toast(s(R.string.ai_settings_unavailable)) }
            })
        }
    }

    // ── News summary ────────────────────────────────────────────────────────────────────────────────────────────────

    private fun hour(h: Int): String = android.text.format.DateFormat.getTimeFormat(this).format(
        java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, 0) }.time)

    private fun summary() = scroll(s(R.string.news_summary)) {
        val c = this@SettingsActivity
        addView(Kit.switch(c, s(R.string.summary_switch), s(R.string.summary_switch_summary), Prefs.summary(c)) { on ->
            Prefs.setSummary(c, on); SummaryJob.schedule(c, again = true)
            if (on) Summaries.changed() else Summaries.forget(c)
            reload()
        })
        if (Prefs.summary(c)) {
            val at = Prefs.summaryHour(c)
            fun pick(hour: Int) { Prefs.setSummaryHour(c, hour); SummaryJob.schedule(c, again = true); reload() }
            addView(Kit.choice(c, s(R.string.summary_when), listOf(s(R.string.summary_when_asked), s(R.string.summary_once_a_day)), if (at < 0) 0 else 1) {
                pick(if (it == 0) -1 else 7)
            })
            if (at >= 0) addView(Kit.choice(c, s(R.string.summary_time), (0..23).map { hour(it) }, at) { pick(it) })
            if (at >= 0) addView(Kit.note(c, s(R.string.summary_daily_note)))
        }
        val main = assistant?.on
        val all = agents.orEmpty()
        if (main != null && all.isNotEmpty()) {
            val chosen = Prefs.summaryAgent(c)
            val gone = chosen.isNotEmpty() && all.none { it.id == chosen }
            val by = all.indexOfFirst { it.id == chosen }.takeIf { it >= 0 } ?: all.indexOfFirst { it.id == main.backend }.coerceAtLeast(0)
            val names = all.map { it.name }
            addView(Kit.row(c, s(R.string.summary_by), names[by], chevron = false) {
                // none is ticked when the one chosen is gone, so that the main one can be chosen too
                Kit.Sheet.choose(c, s(R.string.summary_by), names, if (gone) -1 else by) { Prefs.setSummaryAgent(c, all[it].id); reload() }
            })
            if (gone) addView(Kit.note(c, s(R.string.summary_by_gone, main.label)))
        }
        addView(Kit.header(c, s(R.string.summary_sent)))
        addView(Kit.note(c, s(R.string.summary_sent_note, Digest.STORIES)))
        if (all.isNotEmpty()) addView(Kit.note(c, s(R.string.summary_kept_note)))
        addView(Kit.header(c, s(R.string.summary_cost)))
        addView(Kit.note(c, s(R.string.summary_cost_note)))
        if (all.isEmpty()) main?.let { addView(Kit.note(c, s(R.string.summary_made_with, listOf(it.label, it.model).filter { t -> t.isNotEmpty() }.distinct().joinToString(", ")))) }
        addView(Kit.note(c, s(R.string.summary_right)))
    }

    private fun sourcesOn(): List<String> {
        val c = this
        val n = Subscriptions.all(c).size
        return listOfNotNull(s(R.string.google_news).takeIf { Prefs.googleNews(c) }, s(R.string.yahoo).takeIf { Prefs.yahoo(c) },
            s(R.string.feeds).takeIf { Prefs.feeds(c) && FeedsClient.available(c) },
            resources.getQuantityString(R.plurals.web_feeds_n, n, n).takeIf { n > 0 })
    }

    private fun searchCovers(): String {
        val c = this
        val on = listOf(s(R.string.source_apps)) + Setup.Need.entries.filter { Prefs.source(c, it.kind) && Setup.allowed(c, it) }.map { s(it.label) } +
            listOfNotNull(s(R.string.source_messages).takeIf { Prefs.source(c, Kind.MESSAGE) && Messaging.available(c) },
                s(R.string.source_settings).takeIf { Prefs.source(c, Kind.SETTING) }, s(R.string.source_news).takeIf { Prefs.source(c, Kind.NEWS) }) +
            com.bompotis.etesian.glance.search.StoresSource.installed(c).filter { it.answers && Prefs.store(c, it.pkg) }.map { it.name } +
            listOfNotNull(s(R.string.search_in_apps).takeIf { Prefs.source(c, Kind.SEARCH_IN) })
        return on.joinToString(", ")
    }

    // ── Search ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun searchIn() = scroll(s(R.string.search_covers)) {
        val c = this@SettingsActivity
        addView(Kit.note(c, s(R.string.search_covers_note)))
        addView(Kit.header(c, s(R.string.on_phone)))
        Setup.Need.entries.forEach { n ->
            val allowed = Setup.allowed(c, n)
            addView(Kit.switch(c, s(n.label), if (allowed) null else s(R.string.not_allowed), Prefs.source(c, n.kind) && allowed) { on ->
                Prefs.setSource(c, n.kind, on)
                if (on && !Setup.allowed(c, n)) Setup.request(c, n)
            })
            // Text messages keep their place after Contacts: a switch with Etesian Messaging, else one line saying so.
            if (n == Setup.Need.CONTACTS) addView(
                if (Messaging.available(c)) Kit.switch(c, s(R.string.source_messages), null, Prefs.source(c, Kind.MESSAGE)) { Prefs.setSource(c, Kind.MESSAGE, it) }
                else Kit.row(c, s(R.string.source_messages), s(R.string.messages_need_messaging), chevron = false) {}.apply { isClickable = false })
        }
        addView(Kit.switch(c, s(R.string.source_settings), null, Prefs.source(c, Kind.SETTING)) { Prefs.setSource(c, Kind.SETTING, it) })
        addView(Kit.row(c, s(R.string.source_shortcuts),
            s(if (ShortcutsSource.available(c)) R.string.shortcuts_on else R.string.shortcuts_off), chevron = false) {}.apply { isClickable = false })
        val stores = com.bompotis.etesian.glance.search.StoresSource.installed(c).filter { it.answers }
        if (stores.isNotEmpty()) addView(Kit.header(c, s(R.string.stores)))
        stores.forEach { st -> addView(Kit.switch(c, st.name, s(R.string.store_answers),
            Prefs.store(c, st.pkg)) { Prefs.setStore(c, st.pkg, it) }) }
        addView(Kit.header(c, s(R.string.news)))
        addView(Kit.switch(c, s(R.string.source_news), s(R.string.source_news_summary), Prefs.source(c, Kind.NEWS)) { Prefs.setSource(c, Kind.NEWS, it) })
        addView(Kit.header(c, s(R.string.search_in_apps)))
        addView(Kit.switch(c, s(R.string.search_in_apps), s(R.string.search_in_apps_summary), Prefs.source(c, Kind.SEARCH_IN)) { Prefs.setSource(c, Kind.SEARCH_IN, it); reload() })
        if (Prefs.source(c, Kind.SEARCH_IN)) addView(Kit.row(c, s(R.string.search_in_apps_which),
            InAppsSource.chosen(c).joinToString(", ") { it.name }.ifEmpty { s(R.string.none_on) }) { open("in_apps") })
    }

    /** Which apps are searched in, and their order. */
    private fun inApps() = scroll(s(R.string.search_in_apps)) {
        val c = this@SettingsActivity
        val apps = InAppsSource.ordered(c, fresh = true)
        addView(Kit.note(c, s(if (apps.isEmpty()) R.string.search_in_apps_none else R.string.search_in_apps_note)))
        addView(DragList(c) { Prefs.setInAppsOrder(c, it) }.apply {
            apps.forEach { a -> add(a.pkg, a.name, Kit.switch(c, a.name, null, Prefs.inApp(c, a.pkg)) { Prefs.setInApp(c, a.pkg, it) }) }
        })
    }

    /** How the results are laid out: the direction, the size, the order of the sections. */
    private fun results() = scroll(s(R.string.results_look)) {
        val c = this@SettingsActivity
        val up = Prefs.resultsUp(c)
        // it stays in view under the options, which scroll behind it
        val preview = ResultsPreview(c)
        addView(preview.also { p ->
            p.translationZ = 4 * resources.displayMetrics.density; p.outlineProvider = null
            p.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val page = p.parent?.parent as? ScrollView ?: return@addOnLayoutChangeListener
                fun stay() { p.translationY = (page.scrollY - p.top).coerceAtLeast(0).toFloat() }
                stay(); page.setOnScrollChangeListener { _, _, _, _, _ -> stay() }
            }
        })
        addView(Kit.header(c, s(R.string.results_direction)))
        addView(Kit.segmented(c, listOf(s(R.string.results_down), s(R.string.results_up)), if (up) 1 else 0) { Prefs.setResultsUp(c, it == 1); reload() })
        addView(Kit.note(c, s(if (up) R.string.results_up_summary else R.string.results_down_summary)))
        addView(Kit.switch(c, s(R.string.results_small), s(R.string.results_small_summary), Prefs.smallResults(c)) { Prefs.setSmallResults(c, it) })
        addView(Kit.slider(c, s(R.string.results_icon), s(R.string.results_icon_summary), Tiles.MIN, Tiles.MAX, Prefs.iconSize(c)) { Prefs.setIconSize(c, it) })
        addView(Kit.header(c, s(R.string.results_order)))
        addView(Kit.switch(c, s(R.string.results_best_first), s(R.string.results_best_first_summary), Prefs.bestFirst(c)) { Prefs.setBestFirst(c, it); reload() })
        addView(Kit.note(c, s(R.string.results_order_note)))
        // dragging one is choosing an order of one's own
        addView(DragList(c) { Prefs.setResultsOrder(c, it); reload() }.apply {
            Prefs.resultsOrder(c).forEach { k -> add(k.name, k.section, Kit.row(c, k.section, null, chevron = false) {}.apply { isClickable = false }) }
            alpha = if (Prefs.bestFirst(c)) 0.45f else 1f
            covered = { preview.height }
        })
    }

    // ── Cards ───────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun cards() = scroll(s(R.string.cards)) {
        val c = this@SettingsActivity
        addView(Kit.note(c, s(R.string.cards_note)))
        val list = CardsStore.follows(c)
        addView(Kit.switch(c, s(R.string.carousel), s(R.string.carousel_summary), Prefs.carousel(c)) {
            Prefs.of(c).edit().putBoolean(Prefs.CAROUSEL, it).apply(); contentResolver.notifyChange(CardsStore.URI, null) })
        addView(Kit.row(c, s(R.string.add_card), s(R.string.add_card_summary)) { open("add") })
        addView(Kit.header(c, s(R.string.following)))
        if (list.isEmpty()) addView(Kit.note(c, s(R.string.cards_none)))
        list.forEachIndexed { i, f ->
            val name = f.name.substringBefore(" · ")
            val buttons = listOfNotNull(
                Kit.iconButton(c, R.drawable.ic_up, s(R.string.move_up_x, name)) { move(list, i, -1) }.takeIf { i > 0 },
                Kit.iconButton(c, R.drawable.ic_down, s(R.string.move_down_x, name)) { move(list, i, 1) }.takeIf { i < list.size - 1 },
                Kit.iconButton(c, R.drawable.ic_remove, s(R.string.remove_x, name)) { CardsStore.remove(c, f.key); reload() })
            addView(Kit.actionsRow(c, if (f.flag.isEmpty() || f.kind == CardKind.FX) name else "$name ${f.flag}", kindLine(f), buttons, lead(f)))
        }
    }

    /** Every kind of card, on a page of its own: the Cards page keeps room for the ones followed. */
    private fun addCard() = scroll(s(R.string.add_card)) {
        val c = this@SettingsActivity
        addView(Kit.row(c, s(R.string.add_team), s(R.string.add_team_summary)) { open("teams") })
        addView(Kit.row(c, s(R.string.add_stock), s(R.string.add_stock_summary)) { open("stocks") })
        addView(Kit.row(c, s(R.string.add_fx), s(R.string.add_fx_summary)) { open("fx") })
        addView(Kit.row(c, s(R.string.add_weather), s(R.string.add_weather_summary)) { open("weather") })
        addView(Kit.row(c, s(R.string.add_sun), s(R.string.add_sun_summary)) { open("sun") })
        val moon = Follow(CardKind.MOON, "moon", s(R.string.moon))
        addView(Kit.tick(c, s(R.string.add_moon), s(R.string.add_moon_summary), followed(moon)) { toggle(moon); reload() })
    }

    private fun kindLine(f: Follow) = when (f.kind) {
        CardKind.TEAM -> teamLine(f).second
        CardKind.STOCK -> f.id + (f.name.substringAfter(" · ", "").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
        CardKind.WEATHER -> s(R.string.weather)
        CardKind.SUN -> s(R.string.sun)
        CardKind.MOON -> s(R.string.add_moon_summary)
        CardKind.FX -> f.flag.replace(" ", " → ") + "  ${Picks.currencyName(f.id.substringBefore("/"))} → ${Picks.currencyName(f.id.substringAfter("/"))}"
    }

    private fun move(list: List<Follow>, i: Int, by: Int) {
        val l = list.toMutableList(); java.util.Collections.swap(l, i, i + by); CardsStore.setFollows(this, l); reload()
    }

    private fun followed(f: Follow) = CardsStore.follows(this).any { it.key == f.key }
    private fun toggle(f: Follow) { if (followed(f)) CardsStore.remove(this, f.key) else CardsStore.add(this, f) }

    /** A row that follows [f] when ticked and stops when unticked; it redraws itself in place (a search stays as it is). */
    private fun followRow(f: Follow, title: String, sub: String?): View = Kit.tick(this, title, sub, followed(f), lead(f)) {}.also { row ->
        row.setOnClickListener {
            toggle(f)
            val p = row.parent as? ViewGroup ?: return@setOnClickListener
            val i = p.indexOfChild(row); p.removeViewAt(i); p.addView(followRow(f, title, sub), i)
        }
    }

    /** A team's badge (or its flag, or its ball); a rate's flags stand with its names. */
    private fun lead(f: Follow): View? = if (f.kind == CardKind.TEAM) Kit.badge(this, f.image, f.flag, f.ball) else null

    private fun stockLine(f: Follow) = f.name.substringBefore(" · ") to listOf(f.id, f.name.substringAfter(" · ", "")).filter { it.isNotEmpty() }.joinToString(" · ")
    /** "Greece 🇬🇷" over "🏀 Basketball · Men's national team". */
    private fun teamLine(f: Follow) = f.name.substringBefore(" · ") + (if (f.flag.isEmpty()) "" else " " + f.flag) to
        listOf((f.ball + " " + com.bompotis.etesian.glance.cards.Nations.sport(f.sport)).trim(), f.name.substringAfter(" · ", "")).filter { it.isNotEmpty() }.joinToString(" · ")

    /**
     * A picker: a search field on top; until something is typed, [idle] (the popular picks); then what [search] finds
     * on the web as the user types (after a short pause). Each row ticks on (a card) and off.
     */
    private fun picker(title: String, hint: String, note: String, idle: LinearLayout.() -> Unit, search: (String) -> List<Follow>,
                       line: (Follow) -> Pair<String, String?>): View {
        val c = this
        val results = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        var query = ""
        var seq = 0
        fun fill() {
            val mine = ++seq
            results.removeAllViews()
            if (query.isEmpty()) { results.idle(); return }
            results.addView(Kit.note(c, s(R.string.finding)))
            val q = query
            io.execute {
                val found = runCatching { search(q) }.getOrDefault(emptyList())
                runOnUiThread {
                    if (mine != seq) return@runOnUiThread
                    results.removeAllViews()
                    if (found.isEmpty()) results.addView(Kit.note(c, s(R.string.nothing_found)))
                    found.forEach { f -> val (t, sub) = line(f); results.addView(followRow(f, t, sub)) }
                }
            }
        }
        val later = Runnable { fill() }
        return scroll(title) {
            addView(Kit.boxed(c, Kit.field(c, hint, done = { main.removeCallbacks(later); query = it; fill() }) {
                if (it == query) return@field
                query = it; main.removeCallbacks(later); main.postDelayed(later, if (it.isEmpty()) 0 else 450)
            }))
            addView(Kit.note(c, note))
            addView(results)
            fill()
        }
    }

    private fun LinearLayout.follows(title: String, l: List<Follow>, line: (Follow) -> Pair<String, String?>) {
        if (l.isEmpty()) return
        addView(Kit.header(this@SettingsActivity, title))
        l.forEach { f -> val (t, sub) = line(f); addView(followRow(f, t, sub)) }
    }

    private fun teams() = picker(s(R.string.teams), s(R.string.team_hint), s(R.string.team_note), idle = {
        follows(s(R.string.following), CardsStore.follows(this@SettingsActivity).filter { it.kind == CardKind.TEAM }, ::teamLine)
    }, search = { Sports.searchAll(it) }, line = ::teamLine)

    private fun stocks() = picker(s(R.string.stocks), s(R.string.stock_hint), s(R.string.stock_note), idle = {
        val known = Picks.STOCKS.flatMap { g -> g.items.map { it.key } }.toSet()
        follows(s(R.string.following), CardsStore.follows(this@SettingsActivity).filter { it.kind == CardKind.STOCK && it.key !in known }, ::stockLine)
        Picks.STOCKS.forEach { g -> follows(g.title, g.items, ::stockLine) }
    }, search = { Markets.search(it) }, line = ::stockLine)

    /** A place, for its weather or its sun: searched for; before that, the places followed, also by the other kind. */
    private fun places(title: Int, kind: CardKind): View {
        fun line(f: Follow) = (f.name.substringBefore(" · ") + " " + f.flag).trim() to f.name.substringAfter(" · ", "")
        return picker(s(title), s(R.string.place_hint), s(R.string.place_note), idle = {
            // Built into Etesian: the place set in Etesian Settings, as one card that follows it; a new place is searched for.
            if (kind == CardKind.WEATHER) com.bompotis.etesian.glance.cards.EtesianPlace.follow(this@SettingsActivity)?.let { f ->
                addView(Kit.header(this@SettingsActivity, s(R.string.etesian_place)))
                addView(followRow(f, f.name.substringBefore(" · "), s(R.string.etesian_place_summary)))
            }
            follows(s(R.string.your_places), CardsStore.follows(this@SettingsActivity).filter { (it.kind == CardKind.WEATHER || it.kind == CardKind.SUN) && it.id != com.bompotis.etesian.glance.cards.EtesianPlace.ID }
                .map { it.copy(kind = kind) }.distinctBy { it.id }, ::line)
        }, search = { com.bompotis.etesian.glance.cards.Sky.places(it, kind) }, line = ::line)
    }

    // Exchange rates: popular pairs for the phone's currency, or any two the ECB publishes.
    private var fxFrom = ""
    private var fxTo = ""

    private fun fx() = scroll(s(R.string.fx)) {
        val c = this@SettingsActivity
        if (fxFrom.isEmpty()) { fxFrom = Picks.home(); fxTo = if (fxFrom == "USD") "EUR" else "USD" }
        addView(Kit.note(c, s(R.string.fx_note)))
        addView(Kit.header(c, s(R.string.fx_any)))
        val home = Picks.home()
        val codes = Markets.CURRENCIES.sortedBy { it != home }   // stable: the main ones stay first
        val names = codes.map { Picks.currencyName(it) }
        fun currency(label: Int, now: String, set: (String) -> Unit) = Kit.row(c, s(label), "$now · ${Picks.currencyName(now)}", chevron = false) {
            Kit.Sheet.choose(c, s(label), codes, codes.indexOf(now), names) { set(codes[it]); reload() }
        }
        addView(currency(R.string.from_currency, fxFrom) { fxFrom = it })
        addView(currency(R.string.to_currency, fxTo) { fxTo = it })
        addView(Kit.row(c, s(R.string.swap), s(R.string.swap_summary), chevron = false) { val t = fxFrom; fxFrom = fxTo; fxTo = t; reload() })
        val pair = Picks.fx(fxFrom, fxTo)
        addView(Kit.button(c, when {
            fxFrom == fxTo -> s(R.string.fx_same)
            followed(pair) -> s(R.string.fx_following, fxFrom, fxTo)
            else -> s(R.string.fx_add, fxFrom, fxTo)
        }) { if (fxFrom != fxTo && !followed(pair)) { CardsStore.add(c, pair); reload() } })
        addView(Kit.header(c, s(R.string.popular)))
        Picks.pairs().forEach { f ->
            val (a, b) = f.id.split("/")
            addView(followRow(f, "$a → $b", f.flag.replace(" ", " → ") + "  ${Picks.currencyName(a)} → ${Picks.currencyName(b)}"))
        }
    }

    // ── News ────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun newsSources() = scroll(s(R.string.news_sources)) {
        val c = this@SettingsActivity
        addView(Kit.note(c, s(R.string.news_sources_note)))
        addView(Kit.header(c, s(R.string.sources)))
        fun state(on: Boolean, more: String?) = s(if (on) R.string.on else R.string.off) + (more?.takeIf { on && it.isNotEmpty() }?.let { " · $it" } ?: "")
        val labels = resources.getStringArray(R.array.topic_labels)
        val topics = GoogleNews.TOPICS.indices.filter { GoogleNews.TOPICS[it] in Prefs.topics(c) }.joinToString(", ") { labels[it] }
        addView(Kit.row(c, s(R.string.google_news), state(Prefs.googleNews(c), listOf(priorityOf("GOOGLE"), topics).filter { it.isNotEmpty() }.joinToString(" · "))) { open("google") })
        addView(Kit.row(c, s(R.string.yahoo), state(Prefs.yahoo(c), listOf(priorityOf("YAHOO"), s(R.string.yahoo_short)).filter { it.isNotEmpty() }.joinToString(" · "))) { open("yahoo") })
        addView(Kit.row(c, s(R.string.feeds), if (!FeedsClient.available(c)) s(R.string.feeds_missing) else state(Prefs.feeds(c), listOf(priorityOf("FEEDS"), s(R.string.feeds_short)).filter { it.isNotEmpty() }.joinToString(" · "))) { open("feeds_app") })
        val n = Subscriptions.all(c).size
        addView(Kit.row(c, s(R.string.web_feeds), if (n == 0) s(R.string.web_feeds_none) else resources.getQuantityString(R.plurals.web_feeds_n, n, n)) { open("web_feeds") })
        addView(Kit.header(c, s(R.string.your_interests)))
        val k = Prefs.keywords(c)
        addView(Kit.row(c, s(R.string.keywords), if (k.isEmpty()) s(R.string.keywords_summary) else k.joinToString(", ")) { open("keywords") })
        addView(Kit.row(c, s(R.string.reset_interests), s(R.string.reset_interests_summary), chevron = false) {
            Kit.Sheet.menu(c, s(R.string.reset_interests_q), listOf(Kit.Sheet.Item(s(R.string.forget)) {
                NewsStore.resetInterests(c); toast(s(R.string.forgotten))
            }))
        })
    }

    private val levels = listOf(1, 0, -1)
    private fun levelNames() = listOf(s(R.string.priority_high), s(R.string.priority_normal), s(R.string.priority_low))
    private fun level(by: String) = levels.indexOf(Prefs.priorities(this)[by] ?: 0).coerceAtLeast(0)
    private fun setLevel(by: String, i: Int) { Prefs.setPriority(this, by, levels[i]); newsDirty = true; reload() }
    private fun priorityOf(by: String) = if (level(by) == 1) "" else s(R.string.priority_x, levelNames()[level(by)])
    /** How much a source's stories count: the same control on every source's page. */
    private fun LinearLayout.priority(by: String) {
        addView(Kit.header(context, s(R.string.priority)))
        addView(Kit.segmented(context, levelNames(), level(by)) { setLevel(by, it) })
        addView(Kit.note(context, s(R.string.priority_note)))
    }

    private fun setNews(key: String, on: Boolean) { Prefs.of(this).edit().putBoolean(key, on).apply(); newsDirty = true }

    private fun google() = scroll(s(R.string.google_news)) {
        val c = this@SettingsActivity
        addView(Kit.switch(c, s(R.string.use_source, s(R.string.google_news)), s(R.string.google_news_summary), Prefs.googleNews(c)) {
            setNews(Prefs.GOOGLE_NEWS, it); reload() })
        if (!Prefs.googleNews(c)) return@scroll
        priority("GOOGLE")
        val labels = resources.getStringArray(R.array.edition_labels).toList()
        val values = resources.getStringArray(R.array.edition_values).toList()
        addView(Kit.choice(c, s(R.string.edition), labels, values.indexOf(Prefs.of(c).getString(Prefs.EDITION, "")).coerceAtLeast(0)) { i ->
            Prefs.of(c).edit().putString(Prefs.EDITION, values[i]).apply(); newsDirty = true; reload()
        })
        addView(Kit.header(c, s(R.string.topics)))
        val tl = resources.getStringArray(R.array.topic_labels)
        GoogleNews.TOPICS.forEachIndexed { i, t ->
            val on = t in Prefs.topics(c)
            addView(Kit.tick(c, tl[i], null, on) {
                Prefs.of(c).edit().putStringSet(Prefs.TOPICS, if (on) Prefs.topics(c) - t else Prefs.topics(c) + t).apply()
                newsDirty = true; reload()
            })
        }
    }

    private fun yahoo() = scroll(s(R.string.yahoo)) {
        val c = this@SettingsActivity
        addView(Kit.switch(c, s(R.string.use_source, s(R.string.yahoo)), s(R.string.yahoo_summary), Prefs.yahoo(c)) {
            Prefs.setYahoo(c, it); newsDirty = true; reload() })
        if (!Prefs.yahoo(c)) return@scroll
        priority("YAHOO")
        addView(Kit.switch(c, s(R.string.keep_offline), s(R.string.offline_summary), Prefs.yahooOffline(c)) { Prefs.setYahooOffline(c, it) })
    }

    private fun feedsApp() = scroll(s(R.string.feeds)) {
        val c = this@SettingsActivity
        val there = FeedsClient.available(c)
        addView(Kit.switch(c, s(R.string.use_source, s(R.string.feeds)), s(if (there) R.string.feeds_summary else R.string.feeds_missing),
            Prefs.feeds(c) && there, enabled = there) { setNews(Prefs.FEEDS, it); reload(); syncFeeds() })
        if (there && Prefs.feeds(c)) priority("FEEDS")
        if (there) addView(Kit.row(c, s(R.string.feeds_open), s(R.string.feeds_open_summary)) {
            runCatching { startActivity(packageManager.getLaunchIntentForPackage(FeedsClient.PACKAGE)!!) }
        })
    }

    private val import = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = applicationContext
        io.execute {
            val n = runCatching {
                val subs = ctx.contentResolver.openInputStream(uri)!!.reader().use { Opml.read(it) }
                val have = Subscriptions.all(ctx).map { it.url }.toSet()
                subs.filter { it.url !in have }.onEach { Subscriptions.put(ctx, it) }.size.also { Subscriptions.sync(ctx) }
            }.getOrDefault(-1)
            runOnUiThread {
                toast(if (n < 0) s(R.string.opml_failed) else s(R.string.opml_imported, n))
                if (n > 0) { newsDirty = true; reload() }
            }
        }
    }

    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri == null) return@registerForActivityResult
        val ok = runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.writer().use { it.write(Opml.write(Subscriptions.all(this))) }
        }.isSuccess
        toast(s(if (ok) R.string.opml_exported else R.string.opml_failed))
    }

    private fun webFeeds() = scroll(s(R.string.web_feeds)) {
        val c = this@SettingsActivity
        addView(Kit.note(c, s(if (Subscriptions.shared) R.string.web_feeds_shared else R.string.web_feeds_note)))
        addView(Kit.boxed(c, Kit.field(c, s(R.string.feed_hint), done = { addFeed(it) })))
        addView(Kit.header(c, s(R.string.subscriptions)))
        val subs = Subscriptions.all(c)
        if (subs.isEmpty()) addView(Kit.note(c, s(R.string.web_feeds_none)))
        subs.forEach { sub ->
            val name = sub.title.ifBlank { sub.url }
            val by = "feed:" + sub.url
            addView(Kit.row(c, name, listOf(priorityOf(by), if (sub.offline) s(R.string.offline_on, sub.url) else sub.url).filter { it.isNotEmpty() }.joinToString(" · "), chevron = false) {
                Kit.Sheet.menu(c, name, listOfNotNull(
                    Kit.Sheet.Item(s(R.string.priority)) { Kit.Sheet.choose(c, s(R.string.priority), levelNames(), level(by)) { setLevel(by, it) } },
                    Kit.Sheet.Item(s(if (sub.offline) R.string.offline_stop else R.string.keep_offline)) {
                        Subscriptions.put(c, sub.copy(offline = !sub.offline)); reload() },
                    Kit.Sheet.Item(s(R.string.remove)) { removeFeed(sub.url, by) }.takeIf { Subscriptions.removable(sub) }))
            })
        }
        addView(Kit.header(c, s(R.string.opml)))
        addView(Kit.row(c, s(R.string.opml_import), s(R.string.opml_import_summary), chevron = false) {
            import.launch(arrayOf("text/x-opml", "text/xml", "application/xml", "application/octet-stream", "*/*")) })
        addView(Kit.row(c, s(R.string.opml_export), null, chevron = false) { export.launch("glance-subscriptions.opml") })
    }

    private fun addFeed(text: String) {
        if (text.isEmpty()) return
        val ctx = applicationContext
        toast(s(R.string.feed_looking))
        io.execute {
            val r = runCatching { Net.discover(text) }
            r.onSuccess { (title, url) -> Subscriptions.add(ctx, Subscription(url, title.ifBlank { android.net.Uri.parse(url).host.orEmpty() })) }
            runOnUiThread {
                r.onSuccess { (title, url) ->
                    toast(s(R.string.feed_added, title.ifBlank { url })); newsDirty = true; reload()
                }.onFailure { toast(s(R.string.feed_not_found)) }
            }
        }
    }

    private fun removeFeed(url: String, by: String) {
        val ctx = applicationContext
        io.execute {
            val gone = Subscriptions.remove(ctx, url)
            runOnUiThread {
                if (!gone) toast(s(R.string.feed_not_removed)) else { Prefs.setPriority(ctx, by, 0); newsDirty = true; reload() }
            }
        }
    }

    private fun keywords() = scroll(s(R.string.keywords)) {
        val c = this@SettingsActivity
        addView(Kit.note(c, s(R.string.keywords_note)))
        addView(Kit.boxed(c, Kit.field(c, s(R.string.keyword_hint), done = { t ->
            if (t.isNotEmpty()) { Prefs.setKeywords(c, Prefs.keywords(c) + t); newsDirty = true; reload() }
        })))
        val k = Prefs.keywords(c)
        if (k.isNotEmpty()) addView(Kit.header(c, s(R.string.keywords)))
        k.forEach { w ->
            addView(Kit.actionsRow(c, w, null, listOf(Kit.iconButton(c, R.drawable.ic_remove, s(R.string.remove_x, w)) {
                Prefs.setKeywords(c, Prefs.keywords(c) - w); newsDirty = true; reload()
            })))
        }
    }

    // ── Reading ─────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun reading() = scroll(s(R.string.reading)) {
        val c = this@SettingsActivity
        addView(Kit.switch(c, s(R.string.reader), s(R.string.reader_summary), Prefs.reader(c)) {
            Prefs.of(c).edit().putBoolean(Prefs.READER, it).apply() })
        addView(Kit.header(c, s(R.string.on_a_desktop)))
        addView(Kit.choice(c, s(R.string.news_panes), listOf(s(R.string.panes_by_category), s(R.string.panes_by_source)),
            if (Prefs.panesBySource(c)) 1 else 0) { Prefs.of(c).edit().putBoolean(Prefs.PANES_BY_SOURCE, it == 1).apply(); reload() })
        addView(Kit.header(c, s(R.string.offline_reading)))
        addView(Kit.note(c, s(R.string.offline_where)))
        val store = Offline.store(c)
        addView(Kit.row(c, s(R.string.offline_delete), s(R.string.offline_state, store.count(), Formatter.formatShortFileSize(c, store.bytes()),
            (OfflineStore.MAX_AGE_MS / 86_400_000L).toInt(), Formatter.formatShortFileSize(c, OfflineStore.MAX_BYTES)), chevron = false) {
            Kit.Sheet.menu(c, s(R.string.offline_delete_q), listOf(Kit.Sheet.Item(s(R.string.delete)) { store.clear(); reload() }))
        })
    }
}

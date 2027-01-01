package com.bompotis.etesian.glance

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bompotis.etesian.glance.desktop.DesktopNews
import com.bompotis.etesian.glance.desktop.SearchDropdown
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.news.Section
import com.bompotis.etesian.glance.news.Story
import com.bompotis.etesian.glance.news.Summaries
import com.bompotis.etesian.glance.search.AskSource
import com.bompotis.etesian.glance.search.Assistant
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.search.Searcher
import java.util.concurrent.Executors

/**
 * Glance's one screen, like Google News: the search bar on top (search everything on the phone, like Sesame),
 * the news under it (Top stories, then For you). Typing replaces the news with results; clearing brings it back.
 */
class MainActivity : Activity() {

    companion object {
        /** Opened from a search key or the launcher's search: the keyboard comes up at once. */
        const val EXTRA_FOCUS_SEARCH = "focus_search"
        /** Ask as you type waits this long after the last letter. */
        private const val ASK_PAUSE_MS = 600L
        /** How long after the last letter Enter waits for the phone's own results, which come before the web's. */
        private const val ENTER_WAIT_MS = 400L
    }

    private lateinit var field: EditText
    private lateinit var action: ImageButton
    private lateinit var list: RecyclerView
    private val adapter by lazy { Rows(this, ::onStoryMenu) }
    private val main = Handler(Looper.getMainLooper())
    private val searcher = Executors.newSingleThreadExecutor()
    @Volatile private var searchSeq = 0
    private var query = ""
    private val newsChanged: () -> Unit = { main.post { busy(NewsStore.refreshing); if (query.isEmpty()) showNews() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Back.on(this) { @Suppress("DEPRECATION") onBackPressed() }
        NewsJob.schedule(this)
        SummaryJob.schedule(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.color(this@MainActivity, Ui.BACKGROUND))
        }
        searchBarView = searchBar()
        root.addView(searchBarView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            clipToPadding = false
            // Scrolling the results hides the keyboard, as in Sesame.
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                    if (state == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard()
                }
            })
        }
        // Pull down to refresh (2026-11-22, N9 style: a line of text, no Android circle), as on the home screen's page.
        pull = PullRefresh(this) { android.util.Log.i("Glance", "refresh: pulled"); refresh() }.apply { setContent(list) }
        root.addView(pull, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // This first page has no bottom bar (2026-11-22): Refresh and Settings sit by the search bar, as on the home
        // screen's Glance page. The reader and Settings keep the bar.
        hideSystemBar()
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, 0); list.setPadding(0, 0, 0, bars.bottom)
            insets
        }
        setContentView(root)
        applyMode()
        handle(intent)
    }

    // ── On a desktop ────────────────────────────────────────────────────────────────────────────────────────────────
    // A window on a desktop (owner 2026-12-18) shows the news in panes (desktop/), and the search, Refresh and
    // Settings move into the window's title bar; what the search finds drops down under it. The phone is unchanged.

    private lateinit var searchBarView: View
    private lateinit var searchBox: LinearLayout
    private lateinit var searchRow: LinearLayout
    private lateinit var pull: PullRefresh
    private var desktop: DesktopNews? = null
    private var dropdown: SearchDropdown? = null

    /** A window on a desktop: as Etesian's other apps tell (Jelly, Calculator), or any PC. */
    private val onDesktop get() = !isInPictureInPictureMode && (isInMultiWindowMode ||
        (display?.displayId ?: android.view.Display.DEFAULT_DISPLAY) != android.view.Display.DEFAULT_DISPLAY ||
        packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PC))

    private fun applyMode() {
        val want = onDesktop
        if (want == (desktop != null)) { syncTitleBar(); return }
        val bar = com.bompotis.etesian.toolbar.EtesianToolbar.isAvailable(this)
        if (want) {
            root.removeView(pull)
            val dn = DesktopNews(this)
            desktop = dn
            root.addView(dn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            // the search goes up into the title bar where Etesian draws one; elsewhere it stays on top of the panes
            if (bar) { root.removeView(searchBarView); (searchBox.parent as? ViewGroup)?.removeView(searchBox); searchBox.background = titleField() }
            dropdown = SearchDropdown(if (bar) searchBox else field, ::resultMenu) { pickResult(it) }
            refreshButton.visibility = if (bar) View.GONE else View.VISIBLE
        } else {
            dropdown?.hide(); dropdown = null
            desktop?.let { it.destroy(); root.removeView(it) }; desktop = null
            if (searchBarView.parent == null) root.addView(searchBarView, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (searchBox.parent !== searchRow) { (searchBox.parent as? ViewGroup)?.removeView(searchBox); searchRow.addView(searchBox, 0, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
            searchBox.background = Ui.field(this)
            refreshButton.visibility = View.VISIBLE
            root.addView(pull, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        syncTitleBar()
        if (query.isEmpty()) showNews() else onQuery(field.text.toString())
    }

    /** On a desktop the title bar holds the search, Refresh and Settings; on the phone this page has no bar at all. */
    private fun syncTitleBar() {
        if (!com.bompotis.etesian.toolbar.EtesianToolbar.isAvailable(this)) return
        val t = com.bompotis.etesian.toolbar.EtesianToolbar.of(this)
        if (desktop == null) { t.setHeaderView(null).setHidden(true); return }
        t.setHidden(false).setBack(false).setHeaderView(searchBox).setItems({ id ->
            when (id) { "refresh" -> refresh(); "settings" -> startActivity(Intent(this, SettingsActivity::class.java)) }
        }, com.bompotis.etesian.toolbar.EtesianToolbar.Item.action("refresh", R.drawable.tb_refresh, getString(R.string.refresh)),
            com.bompotis.etesian.toolbar.EtesianToolbar.Item.action("settings", R.drawable.tb_settings, getString(R.string.settings)))
    }

    /** The search field in the title bar, with squircle ends, in the bar's own colours. */
    private fun titleField() = com.bompotis.etesian.controls.EtesianControls.shape(
        if (com.bompotis.etesian.toolbar.EtesianToolbar.userDark(this)) 0x2EFFFFFF else 0xB3FFFFFF.toInt())

    /** A result picked in the dropdown: a story opens as a pane, the rest as on the phone. */
    private fun pickResult(r: com.bompotis.etesian.glance.search.Result) {
        val link = Open.articleOf(r.open)
        val dn = desktop
        if (dn != null && link != null && (r.kind == com.bompotis.etesian.glance.search.Kind.NEWS || r.kind == com.bompotis.etesian.glance.search.Kind.FEED)) {
            field.setText(""); hideKeyboard(); dn.openLink(link, r.title); return
        }
        openResult(r)
    }

    override fun onMultiWindowModeChanged(inMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(inMultiWindowMode, newConfig)
        applyMode()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyMode()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        val q = i?.getStringExtra(android.app.SearchManager.QUERY)
        if (q != null) field.setText(q)
        if (i?.getBooleanExtra(EXTRA_FOCUS_SEARCH, false) == true || i?.action == Intent.ACTION_SEARCH ||
            i?.action == Intent.ACTION_ASSIST) showKeyboard()
    }

    private fun searchBar(): View {
        val d = resources.displayMetrics.density
        val bar = FrameLayout(this).apply { setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (8 * d).toInt()) }
        val box = LinearLayout(this).also { searchBox = it }.apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.field(this@MainActivity)
            setPadding((14 * d).toInt(), 0, (4 * d).toInt(), 0)
        }
        box.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.color(this@MainActivity, Ui.SECONDARY))
        }, LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()))
        field = EditText(this).apply {
            hint = getString(R.string.search_hint)
            background = null
            isSingleLine = true
            textSize = 17f
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding((10 * d).toInt(), 0, 0, 0)
            contentDescription = getString(R.string.search_hint)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) = onQuery(e?.toString().orEmpty())
            })
            // Enter opens the first result, as in Sesame.
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (ev == null || ev.action == KeyEvent.ACTION_DOWN) enter()
                    true
                } else false
            }
        }
        box.addView(field, LinearLayout.LayoutParams(0, (48 * d).toInt(), 1f))
        action = ImageButton(this).apply {
            background = null
            // Clears the search (Refresh and Settings are beside the field).
            setOnClickListener { field.setText("") }
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.color(this@MainActivity, Ui.SECONDARY))
        }
        box.addView(action, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()))
        val row = LinearLayout(this).also { searchRow = it }.apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        refreshButton = topButton(R.drawable.tb_refresh, R.string.refresh) { refresh() }
        row.addView(refreshButton, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()).apply { marginStart = (6 * d).toInt() })
        row.addView(topButton(R.drawable.tb_settings, R.string.settings) { startActivity(Intent(this, SettingsActivity::class.java)) },
            LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()))
        bar.addView(row)
        updateAction()
        return bar
    }

    private fun updateAction() {
        action.setImageResource(R.drawable.ic_clear)
        action.contentDescription = getString(R.string.clear)
        action.visibility = if (query.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    private fun onQuery(q: String) {
        val changed = q.trim() != query
        query = q.trim()
        updateAction()
        fresh = fresh || changed
        if (changed || asking == null && askAnswer.isEmpty()) askLater()
        val seq = ++searchSeq
        typedAt = android.os.SystemClock.uptimeMillis(); entered = false; arrived = false; main.removeCallbacks(openTop)
        if (query.isEmpty()) { dropdown?.hide(); showNews(); return }
        main.postDelayed({
            if (seq != searchSeq) return@postDelayed
            searcher.execute {
                if (seq != searchSeq) return@execute
                // Each source's results as they come: the phone's own at once, the web when it answers.
                val last = Searcher.search(this, query, order = if (Prefs.bestFirst(this)) null else Prefs.resultsOrder(this),
                    small = Prefs.smallKinds(this), most = Tiles.columns(this, list.width, Prefs.iconSize(this)) * Tiles.LINES, stale = { seq != searchSeq }) { sections ->
                    main.post { if (seq == searchSeq) results(sections) }
                }
                // The final answer even when no source found anything (the last query's results must not stay).
                main.post { if (seq == searchSeq) { results(last); if (entered) openTop.run() } }
            }
        }, 120)
    }

    // Enter opens the top result. Typed faster than the phone is searched, it waits a moment for this query's own results
    // (what shows until then is the last letter's), so that a slow web never holds it up and a contact still comes before it.
    private var typedAt = 0L
    private var arrived = false
    private var entered = false
    private val openTop = Runnable {
        if (!entered) return@Runnable
        val top = (if (desktop != null) dropdown?.first else adapter.first) ?: return@Runnable
        if (arrived) { entered = false; pickResult(top) }
    }

    private fun enter() {
        if (query.isEmpty()) return
        main.removeCallbacks(openTop)
        entered = true
        val wait = ENTER_WAIT_MS - (android.os.SystemClock.uptimeMillis() - typedAt)
        if (wait <= 0 && arrived) openTop.run() else main.postDelayed(openTop, wait.coerceAtLeast(0))
    }

    /** Whether a row among the results asks the user to allow more (search/Permit). */
    private var permitShown = false
    private var again = false

    /** Back from that question: search again. On a desktop Glance stays resumed beside it, so the focus tells. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && permitShown && query.isNotEmpty()) onQuery(field.text.toString())
        // after something that changes what is found: a moment later, a message is deleted after its question has gone
        if (hasFocus && again) { again = false; main.postDelayed({ if (query.isNotEmpty() && !isDestroyed) onQuery(field.text.toString()) }, 500) }
        if (hasFocus && android.os.SystemClock.elapsedRealtime() < allowingUntil) summarise()
    }

    /** The first results of what was just typed: the list goes back to its start. */
    private var fresh = false
    /** From the top down, or (the results only) from the bottom up. */
    private fun direction(up: Boolean) { (list.layoutManager as LinearLayoutManager).reverseLayout = up }

    /** On a desktop the results drop down under the title bar's search; on the phone they replace the news. */
    private fun results(sections: List<Searcher.Section>) {
        arrived = true
        permitShown = sections.any { s -> s.results.any { it.asks } }
        val dd = dropdown
        if (dd != null && desktop != null) dd.show(sections) else {
            val up = Prefs.resultsUp(this)
            direction(up)
            adapter.showResults(sections, up, Prefs.smallKinds(this) + Kind.SEARCH_IN, list.width)
            if (fresh) { fresh = false; list.scrollToPosition(0) }
        }
        if (entered && android.os.SystemClock.uptimeMillis() - typedAt >= ENTER_WAIT_MS) openTop.run()
    }

    // ── The summary of the news (news/Summaries, SummaryView) ───────────────────────────────────────────────────────

    /** Until then, back from Messaging's question about the summary means: go on with it. The question itself waits 2 minutes. */
    private var allowingUntil = 0L
    private val summaryChanged: () -> Unit = {
        if (Summaries.state.step == Summaries.Step.WRITING || Summaries.trouble(this) != null) allowingUntil = 0
        // switched on or off meanwhile (Settings beside it on a desktop): the news is laid out anew
        if (Prefs.summary(this) != summaryShown) { if (query.isEmpty() || desktop != null) showNews() }
        else desktop?.summaryChanged() ?: adapter.summaryChanged()
    }
    private var summaryShown = false

    /** Asked for by hand: it goes on when the user leaves Glance meanwhile. */
    fun summarise() { Summaries.make(this); if (Summaries.busy) SummaryJob.keepAlive(this) }

    fun stopSummary() { allowingUntil = 0; Summaries.stop() }

    /** Where the summary was asked for and written, in Messaging. */
    fun openConversation(s: com.bompotis.etesian.glance.news.Summary) { Messaging.open(this, s.open, s.pkg)?.let { open(it) } }

    /** The row that asks the user to let Glance ask an agent: Messaging's own question, then the summary. */
    fun allowSummary(r: com.bompotis.etesian.glance.search.Result) {
        allowingUntil = android.os.SystemClock.elapsedRealtime() + 130_000
        open(r.open)
    }

    private lateinit var root: LinearLayout
    private lateinit var refreshButton: ImageButton

    /** No system bottom bar on this page (its actions are at the top); a page that draws its own draws none. */
    private fun hideSystemBar() {
        if (com.bompotis.etesian.toolbar.EtesianToolbar.isAvailable(this))
            com.bompotis.etesian.toolbar.EtesianToolbar.of(this).setHidden(true)
    }

    private fun topButton(icon: Int, label: Int, onTap: () -> Unit) = ImageButton(this).apply {
        background = null
        setImageResource(icon)
        contentDescription = getString(label)
        imageTintList = android.content.res.ColorStateList.valueOf(Ui.color(this@MainActivity, Ui.PRIMARY))
        setOnClickListener { onTap() }
    }

    /** Refresh and the pull: the news and the cards are fetched anew. While a search is shown it stays, and runs again. */
    private fun refresh() {
        NewsStore.refresh(this, force = true); refreshCards(force = true)
        if (query.isEmpty() || desktop != null) showNews()
        if (query.isNotEmpty()) { busy(NewsStore.refreshing); onQuery(field.text.toString()) }
    }

    // Cards: the Etesian launcher refreshes them for its News screen; where Glance draws them (CardsHost) it does it itself.
    private val launcher by lazy { com.bompotis.etesian.glance.cards.CardsHost.launcherInstalled(this, intent.getBooleanExtra("debug_no_launcher", false)) }
    private fun refreshCards(force: Boolean = false) {
        if (com.bompotis.etesian.glance.cards.CardsHost.glanceDraws(desktop != null, launcher))
            com.bompotis.etesian.glance.cards.CardsStore.refresh(this, force)
    }
    private val cardsChanged = object : android.database.ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { if (query.isEmpty()) showNews() }
    }

    /** While the news loads, Refresh is off and the N9 loading arc runs round its squircle. */
    private var ring: LoadingRing? = null
    private fun busy(refreshing: Boolean) {
        refreshButton.isEnabled = !refreshing
        if (desktop != null && refreshButton.visibility != View.VISIBLE) return
        if (refreshing == (ring != null)) return
        ring?.stop(); ring = null
        if (refreshing) refreshButton.post { if (NewsStore.refreshing && ring == null) ring = LoadingRing.start(refreshButton, Ui.color(this, Ui.PRIMARY)) }
    }

    private fun showNews() {
        val stories = NewsStore.stories(this)
        busy(NewsStore.refreshing)
        summaryShown = Prefs.summary(this)
        desktop?.let { it.show(stories, com.bompotis.etesian.glance.cards.CardsStore.cards(this), summaryShown); return }
        val cards = if (com.bompotis.etesian.glance.cards.CardsHost.glanceDraws(false, launcher)) com.bompotis.etesian.glance.cards.CardsStore.cards(this) else emptyList()
        val back = (list.layoutManager as LinearLayoutManager).reverseLayout
        direction(false)
        adapter.showNews(stories, NewsStore.refreshing, NewsStore.lastRefresh(this), Setup.missing(this), cards, summaryShown)
        if (back) list.scrollToPosition(0)
    }

    private var menuFor = 0
    /** A result's long press: what can be done with it (search/Actions). */
    fun resultMenu(r: com.bompotis.etesian.glance.search.Result) {
        if (r.asks) return
        val n = ++menuFor
        asker.execute {
            val acts = com.bompotis.etesian.glance.search.Actions.of(applicationContext, r)
            main.post {
                if (n != menuFor || isFinishing || isDestroyed || acts.isEmpty()) return@post
                com.bompotis.etesian.glance.settings.Kit.Sheet.menu(this, r.title, acts.map { a ->
                    com.bompotis.etesian.glance.settings.Kit.Sheet.Item(a.title, a.subtitle.ifEmpty { null }) {
                        if (a.copy.isNotEmpty()) getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText(a.title, a.copy))
                        else a.open?.let { open(it); again = a.changes }
                    }
                })
            }
        }
    }

    /** A story's long press: the N9 menu, as in every Etesian app. */
    private fun onStoryMenu(v: View, s: Story) = storyMenu(v, s)

    fun storyMenu(@Suppress("UNUSED_PARAMETER") v: View, s: Story) {
        com.bompotis.etesian.toolbar.EtesianMenu.show(this, R.menu.story, null) { mi ->
            when (mi.itemId) {
                R.id.fewer -> NewsStore.fewerLike(this, s.lead)
                R.id.share -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "${s.lead.title}\n${s.lead.link}"), null))
                R.id.browser -> open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(s.lead.link)))
            }
            true
        }
    }

    override fun onResume() {
        super.onResume()
        icons.evictAll()
        NewsStore.listen(newsChanged)
        Summaries.listen(summaryChanged)
        NewsStore.refresh(this)
        contentResolver.registerContentObserver(com.bompotis.etesian.glance.cards.CardsStore.URI, false, cardsChanged)
        refreshCards()
        if (query.isEmpty()) showNews() else onQuery(field.text.toString())
    }

    override fun onDestroy() {
        desktop?.destroy(); dropdown?.hide()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        NewsStore.unlisten(newsChanged)
        Summaries.unlisten(summaryChanged)
        contentResolver.unregisterContentObserver(cardsChanged)
        // Nothing is asked while Glance is away.
        main.removeCallbacks(askRunnable); stopAsking()
    }

    // ── Ask as you type ─────────────────────────────────────────────────────────────────────────────────────────────
    // On (Settings → Ask as you type) and a question typed (3 words, or ending in "?"): after a pause the main agent in
    // Etesian Messaging answers under the Ask row as it streams (search/Assistant). A new letter cancels it. Messaging
    // keeps none of that; tapping Ask keeps this one exchange there, and opens it.

    private val asker = Executors.newCachedThreadPool()
    private var asking: Assistant.Asking? = null
    private var askQuery = ""
    private var askAnswer = ""
    private var askDone = false
    private var askBackend = ""
    private var askModel = ""
    private val askRunnable = Runnable { askNow() }

    /** Stops the answer being read; Messaging is told off the main thread. */
    private fun stopAsking() { asking?.let { a -> asker.execute { a.cancel() } }; asking = null }

    private fun askLater() {
        main.removeCallbacks(askRunnable)
        stopAsking()
        askAnswer = ""; askDone = false; askQuery = ""
        adapter.preview = null
        if (AskSource.worthAsking(query)) main.postDelayed(askRunnable, ASK_PAUSE_MS)
    }

    private fun askNow() {
        val q = query
        val call = Assistant.Asking().also { asking = it }
        askQuery = q
        asker.execute {
            val phone = Assistant.phone(this)
            // never a model on the phone while typing: loading it takes seconds and the battery
            val e = if (Prefs.askAsYouType(this) && Assistant.available(this)) Assistant.enabled(phone)?.takeIf { !it.onPhone } else null
            if (e == null || call.cancelled) { main.post { if (asking === call) asking = null }; return@execute }
            val text = StringBuilder()
            main.post { if (asking === call) { askBackend = e.backend; askModel = e.model; adapter.preview = "" } }
            val r = runCatching {
                Assistant.answer(phone, q, call, typing = true) { piece ->
                    text.append(piece); val now = text.toString()
                    main.post { if (asking === call) { askAnswer = now; adapter.preview = now } }
                }
            }
            main.post {
                if (asking !== call) return@post
                asking = null
                askDone = r.isSuccess && !call.cancelled
                r.exceptionOrNull()?.let { adapter.preview = it.message }
            }
        }
    }

    /** A result tapped (or Enter): Ask keeps the answer already shown instead of asking again. */
    fun openResult(r: com.bompotis.etesian.glance.search.Result) {
        if (r.asks) { open(r.open); return }
        if (r.kind == Kind.ASK && askDone && askQuery == query && askAnswer.isNotEmpty()) {
            val q = askQuery; val a = askAnswer; val b = askBackend; val m = askModel
            asker.execute {
                val saved = Assistant.save(Assistant.phone(this), q, a, b, m)
                val chat = saved?.let { (uri, pkg) -> Messaging.open(this, uri, pkg) }
                // not kept (Messaging went away meanwhile): the row's own tap, which asks again
                main.post { open(chat ?: r.open) }
            }
            return
        }
        if (r.kind == Kind.ASK) { main.removeCallbacks(askRunnable); stopAsking() }
        open(r.open)
    }

    @Deprecated("Back clears the search first")
    override fun onBackPressed() {
        if (query.isNotEmpty()) field.setText("")
        else if (desktop?.back() == true) return
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun showKeyboard() {
        field.requestFocus()
        field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    /** Opens what a row points at, through [Open]. */
    fun open(i: Intent) = runCatching { startActivity(i) }

    fun openStory(s: Story) { desktop?.let { it.openStory(s); return }; open(Open.article(this, s.lead.link)) }

    /** A story by its link, as [openStory]; it may be gone from the list. */
    fun openLink(link: String, title: String) { desktop?.let { it.openLink(link, title); return }; open(Open.article(this, link)) }

    fun isTop(s: Story) = s.section == Section.TOP
}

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
import com.bompotis.etesian.glance.ai.Ai
import com.bompotis.etesian.glance.ai.Auth
import com.bompotis.etesian.glance.ai.Backend
import com.bompotis.etesian.glance.ai.ChatActivity
import com.bompotis.etesian.glance.ai.Client
import com.bompotis.etesian.glance.ai.GlanceAiConfig
import com.bompotis.etesian.glance.ai.Mcp
import com.bompotis.etesian.glance.ai.McpServer
import com.bompotis.etesian.glance.ai.Providers
import com.bompotis.etesian.glance.ai.ApiStyle
import com.bompotis.etesian.glance.ai.CloudCompanion
import com.bompotis.etesian.glance.ai.Local
import com.bompotis.etesian.glance.ai.LocalCatalogue
import com.bompotis.etesian.glance.ai.ModelJob
import com.bompotis.etesian.glance.ai.ModelStore
import com.bompotis.etesian.glance.ai.Message
import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.CardsStore
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Picks
import com.bompotis.etesian.glance.cards.Sports
import com.bompotis.etesian.glance.news.FeedsClient
import com.bompotis.etesian.glance.news.GoogleNews
import com.bompotis.etesian.glance.news.Net
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.news.Offline
import com.bompotis.etesian.glance.news.OfflineStore
import com.bompotis.etesian.glance.news.Opml
import com.bompotis.etesian.glance.news.Subscription
import com.bompotis.etesian.glance.news.Subscriptions
import com.bompotis.etesian.glance.notifications.NotificationHistory
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Messaging
import com.bompotis.etesian.glance.search.ShortcutsSource
import com.bompotis.etesian.glance.settings.Kit
import java.util.concurrent.Executors

/**
 * Glance's settings (audit and redesign, owner 2026-12-03): Etesian pages, not Android preference screens, grouped:
 *
 *  Glance ─ On the News screen: Cards › (Teams, Stocks and indices, Exchange rates), News sources ›, Reading ›
 *         ├ Search: What search looks through ›, Search engine, Web suggestions, Clear notification history
 *         └ AI: Assistants › (backends ›, ask as you type, chats in search, chats)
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
        Local.init(this)
        ModelJob.listen(modelsChanged)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.color(this@SettingsActivity, Ui.BACKGROUND)) }
        frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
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
    override fun onResume() { super.onResume(); if (stack.last() in setOf("main", "search_in", "news", "feeds_app", "ai")) reload() }

    override fun onPause() {
        super.onPause()
        if (newsDirty) { newsDirty = false; NewsStore.settingsChanged(this) }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res); reload()
    }

    override fun onDestroy() { super.onDestroy(); ModelJob.unlisten(modelsChanged); main.removeCallbacksAndMessages(null); io.shutdown() }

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
        "ai" -> ai()
        "ai_add" -> aiAdd()
        else -> when {
            id.startsWith("ai_backend:") -> aiBackend(id.removePrefix("ai_backend:"))
            id.startsWith("ai_mcp:") -> aiMcp(id.removePrefix("ai_mcp:"))
            else -> mainPage()
        }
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

        addView(Kit.header(c, s(R.string.ai)))
        val backends = Ai.config(c).backends()
        addView(Kit.row(c, s(R.string.ai_assistants), if (backends.isEmpty()) s(R.string.ai_off_summary) else backends.joinToString(", ") { it.label }) { open("ai") })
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
                s(R.string.source_settings).takeIf { Prefs.source(c, Kind.SETTING) }, s(R.string.source_news).takeIf { Prefs.source(c, Kind.NEWS) })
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
        addView(Kit.header(c, s(R.string.news)))
        addView(Kit.switch(c, s(R.string.source_news), s(R.string.source_news_summary), Prefs.source(c, Kind.NEWS)) { Prefs.setSource(c, Kind.NEWS, it) })
    }

    // ── AI ──────────────────────────────────────────────────────────────────────────────────────────────────────────
    // Glance's own AI settings, or Etesian Settings' shown read-only (ai/AiConfig.kt, docs/ai-settings-contract.md).

    private fun ai() = scroll(s(R.string.ai)) {
        val c = this@SettingsActivity
        val config = Ai.config(c)
        val own = config as? GlanceAiConfig
        addView(Kit.note(c, s(if (own == null) R.string.ai_managed else R.string.ai_note)))
        addView(Kit.header(c, s(R.string.ai_backends)))
        val all = config.backends()
        if (all.isEmpty()) addView(Kit.note(c, s(R.string.ai_no_backends)))
        val def = config.default()?.id
        all.forEach { b ->
            val model = LocalCatalogue.of(b.model)?.name ?: b.model
            val sum = listOfNotNull(Providers.of(b.provider).name, model.ifEmpty { null }, s(R.string.ai_default).takeIf { b.id == def }).joinToString(" · ")
            addView(Kit.row(c, b.label, sum) { open("ai_backend:${b.id}") })
        }
        if (own != null) addView(Kit.row(c, s(R.string.ai_add), s(R.string.ai_add_summary)) { open("ai_add") })
        addView(Kit.header(c, s(R.string.ai_mcp)))
        val servers = config.mcpServers()
        addView(Kit.note(c, s(if (servers.isEmpty()) R.string.ai_mcp_none else R.string.ai_mcp_note)))
        servers.forEach { m -> addView(Kit.row(c, m.label, if (m.enabled) m.url else s(R.string.ai_mcp_off) + " · " + m.url) { open("ai_mcp:${m.id}") }) }
        if (own != null) addView(Kit.row(c, s(R.string.ai_mcp_add), s(R.string.ai_mcp_add_summary)) {
            val m = McpServer(Ai.newId(), s(R.string.ai_mcp_new), "")
            own.saveMcp(m); open("ai_mcp:${m.id}")
        })
        addView(Kit.header(c, s(R.string.search)))
        addView(Kit.switch(c, s(R.string.ai_ask_as_you_type), s(R.string.ai_ask_as_you_type_summary), config.askAsYouType(), enabled = own != null) {
            own?.setAskAsYouType(it) })
        addView(Kit.switch(c, s(R.string.ai_chats_in_search), s(R.string.ai_chats_in_search_summary), config.chatsInSearch(), enabled = own != null) {
            own?.setChatsInSearch(it) })
        addView(Kit.header(c, s(R.string.ai_chats)))
        addView(Kit.row(c, s(R.string.ai_chats), s(R.string.ai_chats_summary)) { startActivity(ChatActivity.list(c)) })
    }

    /** Every preset: picking one sets up a backend with its defaults and opens it. */
    private fun aiAdd() = scroll(s(R.string.ai_add)) {
        val c = this@SettingsActivity
        val own = Ai.config(c) as? GlanceAiConfig ?: return@scroll
        Providers.all.forEach { p ->
            val local = p.style == ApiStyle.ON_DEVICE
            if (local && !Local.available()) {
                addView(Kit.row(c, p.name, s(R.string.ai_local_unavailable), chevron = false) {}.apply { isEnabled = false; alpha = 0.5f })
                return@forEach
            }
            addView(Kit.row(c, p.name, p.notes) {
                // a model on the phone takes tools only once a model that can is chosen
                val b = Backend(Ai.newId(), p.id, p.name, if (p.ownServer || local) "" else p.defaultUrl, "", tools = !local)
                own.save(b)
                if (own.backends().size == 1) own.setDefault(b.id)
                stack.removeAt(stack.size - 1); open("ai_backend:${b.id}")
            })
        }
    }

    private fun aiBackend(id: String) = scroll(Ai.config(this).backend(id)?.label ?: s(R.string.ai)) {
        val c = this@SettingsActivity
        val config = Ai.config(c)
        val own = config as? GlanceAiConfig
        val b = config.backend(id) ?: return@scroll
        val p = b.preset
        fun edit(f: (Backend) -> Backend) { own?.backend(id)?.let { own.save(f(it)) } }
        addView(Kit.note(c, p.name + (if (p.notes.isEmpty()) "" else " · " + p.notes)))
        if (p.style == ApiStyle.ON_DEVICE) { localBackend(b, own, ::edit); return@scroll }
        if (p.id == Providers.CLOUD_COMPANION) cloudCompanion(b, own)
        // saved as typed: leaving the page without the keyboard's Done keeps what was typed
        fun field(label: Int, value: String, hint: String = s(label), set: (String) -> Unit) {
            addView(Kit.header(c, s(label)))
            addView(Kit.boxed(c, Kit.field(c, hint, value, changed = { set(it.trim()) }).apply { isEnabled = own != null }))
        }
        field(R.string.ai_label, b.label) { v -> if (v.isNotEmpty()) edit { it.copy(label = v) } }
        // a server of the user's own starts empty: the preset's address is only an example (a hint)
        val paired = CloudCompanion.viaBridge(b)
        if (paired) { addView(Kit.header(c, s(R.string.ai_url))); addView(Kit.note(c, s(R.string.ai_cc_via_pairing))) }
        else field(R.string.ai_url, b.baseUrl, hint = p.defaultUrl) { v -> edit { it.copy(baseUrl = v) } }
        if (p.auth != Auth.NONE && own != null && !paired) {
            addView(Kit.header(c, s(R.string.ai_key)))
            addView(Kit.boxed(c, Kit.field(c, s(R.string.ai_key), changed = { v -> if (v.isNotBlank()) own.save(own.backend(id)!!, v.trim()) }).apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }))
            if (own.key(id).isNotEmpty()) addView(Kit.note(c, s(R.string.ai_key_kept)))
        }
        val modelField = Kit.field(c, s(R.string.ai_model), b.model, changed = { v -> edit { it.copy(model = v.trim()) } }).apply { isEnabled = own != null }
        addView(Kit.header(c, s(R.string.ai_model)))
        addView(Kit.boxed(c, modelField))
        addView(Kit.row(c, s(R.string.ai_load_models), null, chevron = false) {
            toast(s(R.string.ai_loading_models))
            val withKey = config.withKey(config.backend(id) ?: return@row)
            io.execute {
                val r = runCatching { Client.models(withKey) }
                main.post {
                    r.onFailure { toast(it.message.orEmpty()) }.onSuccess { ms ->
                        if (ms.isEmpty()) { toast(s(R.string.ai_no_models)); return@onSuccess }
                        val shown = ms.map { if (it.name == it.id) CloudCompanion.modelName(withKey, it.id) else it.name }
                        Kit.Sheet.choose(c, s(R.string.ai_model), shown, ms.indexOfFirst { it.id == modelField.text.toString() },
                            ms.mapIndexed { i, m -> if (shown[i] == m.id) null else m.id }) { i -> if (own != null) { edit { it.copy(model = ms[i].id) }; reload() } }
                    }
                }
            }
        })
        // several lines, so Enter is a new line and never "done": saved as it is typed
        val sys = Kit.field(c, s(R.string.ai_system_prompt), b.systemPrompt, changed = { v -> edit { it.copy(systemPrompt = v.trim()) } }).apply {
            isSingleLine = false; minHeight = (48 * resources.displayMetrics.density).toInt(); maxLines = 6 // Kit.field fixes the height: set again
            setPadding(paddingLeft, (12 * resources.displayMetrics.density).toInt(), paddingRight, (12 * resources.displayMetrics.density).toInt())
            isEnabled = own != null
        }
        addView(Kit.header(c, s(R.string.ai_system_prompt)))
        addView(Kit.boxed(c, sys))
        addView(Kit.switch(c, s(R.string.ai_use_tools), s(R.string.ai_use_tools_summary), b.tools, enabled = own != null) { on -> edit { it.copy(tools = on) } })
        addView(Kit.button(c, s(R.string.ai_test)) {
            toast(s(R.string.ai_testing))
            val withKey = config.withKey(config.backend(id) ?: return@button)
            io.execute {
                val r = runCatching { Client.test(withKey) }
                main.post { toast(r.fold({ s(R.string.ai_test_ok, it) }, { it.message.orEmpty() })) }
            }
        })
        if (own == null) return@scroll
        if (config.default()?.id == id) addView(Kit.row(c, s(R.string.ai_is_default), null, chevron = false) {}.apply { isClickable = false })
        else addView(Kit.row(c, s(R.string.ai_make_default), null, chevron = false) { own.setDefault(id); reload() })
        addView(Kit.row(c, s(R.string.ai_remove), null, chevron = false) {
            Kit.Sheet.menu(c, s(R.string.ai_remove_q), listOf(Kit.Sheet.Item(s(R.string.ai_delete)) {
                own.remove(id); stack.removeAt(stack.size - 1); show(forward = false)
            }))
        })
    }

    /** The download line on an on-device backend's page: updated in place while a download runs. */
    private var modelProgress: android.widget.TextView? = null
    private var modelKeys: Set<String> = emptySet()
    private val modelsChanged: () -> Unit = {
        main.post {
            val now = ModelJob.status.entries.map { it.key + (it.value.error ?: "") + it.value.waiting }.toSet()
            // a download started, ended or failed: the page again; else only the line
            if (now != modelKeys && stack.lastOrNull()?.startsWith("ai_backend:") == true) reload() else modelProgress?.let { showProgress(it) }
        }
    }

    /** The line, or no line (and no gap) when nothing downloads. */
    private fun showProgress(v: android.widget.TextView) { val t = progressLine(); v.text = t; v.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }

    private fun progressLine(): String = ModelJob.status.entries.joinToString("\n") { (mid, st) ->
        val name = LocalCatalogue.all.firstOrNull { it.id == mid }?.name ?: mid
        when {
            st.error != null -> s(R.string.ai_local_failed, name, st.error)
            st.waiting -> s(if (ModelJob.wifiOnly(this)) R.string.ai_local_waiting_wifi else R.string.ai_local_waiting, name)
            else -> s(R.string.ai_local_progress, name, if (st.total > 0) (st.done * 100 / st.total).toInt() else 0,
                ModelStore.mb(st.done), ModelStore.mb(st.total))
        }
    }

    /** What Cloud Companion last said, by backend: shown on its page. */
    private val ccNotes = HashMap<String, String>()

    /**
     * A Cloud Companion backend: a phone paired with it (through the Companion app) asks where its AI models are and
     * fills the address in, once by itself when there is none yet; without the Companion app the address is typed.
     */
    private fun LinearLayout.cloudCompanion(b: Backend, own: GlanceAiConfig?) {
        val c = this@SettingsActivity
        val bridge = CloudCompanion.bridge
        addView(Kit.header(c, s(R.string.ai_cc)))
        if (bridge == null) { addView(Kit.note(c, s(R.string.ai_cc_manual))); return }
        ccNotes[b.id]?.let { addView(Kit.note(c, it)) }
        if (own == null) return
        fun ask() {
            ccNotes[b.id] = s(R.string.ai_cc_asking); reload()
            bridge.ai(c) { ai, err ->
                ccNotes[b.id] = when {
                    err != null -> err
                    ai == null || !ai.configured -> s(R.string.ai_cc_off)
                    ai.gateway != null -> {
                        own.backend(b.id)?.let { own.save(CloudCompanion.apply(it, ai)) }
                        s(R.string.ai_cc_found_gateway, ai.gateway.providers.values.joinToString(", ").ifEmpty { "—" })
                    }
                    else -> {
                        own.backend(b.id)?.let { own.save(CloudCompanion.apply(it, ai)) }
                        s(if (ai.ollama) R.string.ai_cc_found_ollama else R.string.ai_cc_found, ai.url) +
                            (if (ai.reachable) "" else " " + s(R.string.ai_cc_unreachable))
                    }
                }
                if (!isDestroyed) reload()
            }
        }
        addView(Kit.row(c, s(R.string.ai_cc_find), s(R.string.ai_cc_find_summary), chevron = false) { ask() })
        // a new one: ask straight away
        if (b.baseUrl.isEmpty() && b.id !in ccNotes) main.post { ask() }
    }

    /** Which backend a picked model file is for. */
    private var importFor: String? = null

    /**
     * An "On this phone" backend: the models (the catalogue's, downloaded on request; or a file the user picks),
     * which one it uses, Wi-Fi only, the system prompt, tools, and a quick try.
     */
    private fun LinearLayout.localBackend(b: Backend, own: GlanceAiConfig?, edit: ((Backend) -> Backend) -> Unit) {
        val c = this@SettingsActivity
        val store = ModelStore(c)
        addView(Kit.header(c, s(R.string.ai_label)))
        addView(Kit.boxed(c, Kit.field(c, s(R.string.ai_label), b.label, changed = { v -> if (v.isNotBlank()) edit { it.copy(label = v.trim()) } })
            .apply { isEnabled = own != null }))
        addView(Kit.header(c, s(R.string.ai_local_models)))
        if (!Local.available()) addView(Kit.note(c, s(R.string.ai_local_unavailable)))
        modelKeys = ModelJob.status.entries.map { it.key + (it.value.error ?: "") + it.value.waiting }.toSet()
        modelProgress = Kit.note(c, "").also { showProgress(it); addView(it) }
        fun use(file: String) {
            // a catalogue model says whether it can call tools; a picked file is left as the user set it
            edit { old -> old.copy(model = file, tools = LocalCatalogue.of(file)?.tools ?: old.tools) }; reload()
        }
        fun delete(file: String) {
            Kit.Sheet.menu(c, s(R.string.ai_local_delete_q), listOf(Kit.Sheet.Item(s(R.string.ai_delete)) {
                if (b.model == file) { Local.release(); edit { it.copy(model = "") } }
                store.delete(file); reload()
            }))
        }
        LocalCatalogue.all.forEach { m ->
            val have = store.has(m.file)
            val st = ModelJob.status[m.id]
            val state = when {
                b.model == m.file && have -> s(R.string.ai_local_in_use)
                have -> s(R.string.ai_local_on_phone)
                st != null && st.error == null -> s(R.string.ai_local_downloading)
                else -> s(R.string.ai_local_size, ModelStore.mb(m.bytes))
            }
            addView(Kit.row(c, m.name, listOf(state, m.licence, m.notes).joinToString(" · ")) {
                if (own == null) return@row
                val items = when {
                    have -> listOfNotNull(
                        Kit.Sheet.Item(s(R.string.ai_local_use)) { use(m.file) }.takeIf { b.model != m.file },
                        Kit.Sheet.Item(s(R.string.ai_delete)) { delete(m.file) })
                    st != null && st.error == null -> listOf(Kit.Sheet.Item(s(R.string.ai_local_stop)) { ModelJob.cancel(c, m) })
                    else -> listOf(Kit.Sheet.Item(s(R.string.ai_local_download, ModelStore.mb(m.bytes))) {
                        when {
                            !store.room(m.bytes) -> toast(s(R.string.ai_local_no_room, ModelStore.mb(m.bytes)))
                            !ModelJob.start(c, m) -> toast(s(R.string.ai_local_refused))
                        }
                    })
                }
                Kit.Sheet.menu(c, m.name, items)
            })
        }
        // files the user added themselves
        store.installed().filter { LocalCatalogue.of(it.name) == null }.forEach { f ->
            addView(Kit.row(c, f.name, listOf(s(if (b.model == f.name) R.string.ai_local_in_use else R.string.ai_local_on_phone),
                s(R.string.ai_local_size, ModelStore.mb(f.length()))).joinToString(" · ")) {
                if (own == null) return@row
                Kit.Sheet.menu(c, f.name, listOfNotNull(
                    Kit.Sheet.Item(s(R.string.ai_local_use)) { use(f.name) }.takeIf { b.model != f.name },
                    Kit.Sheet.Item(s(R.string.ai_delete)) { delete(f.name) }))
            })
        }
        if (own != null) addView(Kit.row(c, s(R.string.ai_local_add_file), s(R.string.ai_local_add_file_summary), chevron = false) {
            importFor = b.id; pickModel.launch(arrayOf("*/*"))
        })
        addView(Kit.switch(c, s(R.string.ai_local_wifi), s(R.string.ai_local_wifi_summary), ModelJob.wifiOnly(c), enabled = own != null) { on ->
            ModelJob.setWifiOnly(c, on)
        })
        val sys = Kit.field(c, s(R.string.ai_system_prompt), b.systemPrompt, changed = { v -> edit { it.copy(systemPrompt = v.trim()) } }).apply {
            isSingleLine = false; minHeight = (48 * resources.displayMetrics.density).toInt(); maxLines = 6 // Kit.field fixes the height: set again
            setPadding(paddingLeft, (12 * resources.displayMetrics.density).toInt(), paddingRight, (12 * resources.displayMetrics.density).toInt())
            isEnabled = own != null
        }
        addView(Kit.header(c, s(R.string.ai_system_prompt)))
        addView(Kit.boxed(c, sys))
        addView(Kit.switch(c, s(R.string.ai_use_tools), s(R.string.ai_local_tools_summary), b.tools, enabled = own != null) { on -> edit { it.copy(tools = on) } })
        addView(Kit.button(c, s(R.string.ai_local_try)) {
            val now = Ai.config(c).backend(b.id) ?: return@button
            if (now.model.isEmpty()) { toast(s(R.string.ai_local_choose)); return@button }
            toast(s(R.string.ai_local_trying))
            io.execute {
                val r = runCatching { Client.chat(now, listOf(Message(Message.USER, s(R.string.ai_local_try_prompt)))) }
                main.post { toast(r.fold({ s(R.string.ai_local_try_ok, it.trim().take(120)) }, { it.message.orEmpty() })) }
            }
        })
        if (own == null) return
        val config = Ai.config(c)
        if (config.default()?.id == b.id) addView(Kit.row(c, s(R.string.ai_is_default), null, chevron = false) {}.apply { isClickable = false })
        else addView(Kit.row(c, s(R.string.ai_make_default), null, chevron = false) { own.setDefault(b.id); reload() })
        addView(Kit.row(c, s(R.string.ai_remove), null, chevron = false) {
            Kit.Sheet.menu(c, s(R.string.ai_remove_q), listOf(Kit.Sheet.Item(s(R.string.ai_delete)) {
                own.remove(b.id); stack.removeAt(stack.size - 1); show(forward = false)
            }))
        })
    }

    /** A model file the user picked: copied into Glance's storage, then used by the backend it was picked for. */
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importFor ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val ctx = applicationContext
        var name = "model.litertlm"; var size = -1L
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) { name = cur.getString(0) ?: name; size = if (cur.isNull(1)) -1 else cur.getLong(1) }
        }
        toast(s(R.string.ai_local_copying, name))
        io.execute {
            val r = runCatching { ModelStore(ctx).import(name, size, ctx.contentResolver.openInputStream(uri)!!) }
            main.post {
                r.onFailure { toast(it.message.orEmpty()) }.onSuccess { file ->
                    (Ai.config(ctx) as? GlanceAiConfig)?.let { own -> own.backend(id)?.let { own.save(it.copy(model = file)) } }
                    toast(s(R.string.ai_local_copied, file)); reload()
                }
            }
        }
    }

    /** One MCP server: its name, address, token, whether its tools are offered; List its tools tests it. */
    private fun aiMcp(id: String) = scroll(Ai.config(this).mcpServers().firstOrNull { it.id == id }?.label ?: s(R.string.ai_mcp)) {
        val c = this@SettingsActivity
        val config = Ai.config(c)
        val own = config as? GlanceAiConfig
        val m = config.mcpServers().firstOrNull { it.id == id } ?: return@scroll
        fun edit(f: (McpServer) -> McpServer) { own?.mcpServer(id)?.let { own.saveMcp(f(it)) } }
        fun field(label: Int, value: String, hint: String = s(label), set: (String) -> Unit) {
            addView(Kit.header(c, s(label)))
            addView(Kit.boxed(c, Kit.field(c, hint, value, changed = { set(it.trim()) }).apply { isEnabled = own != null }))
        }
        field(R.string.ai_label, m.label) { v -> if (v.isNotEmpty()) edit { it.copy(label = v) } }
        field(R.string.ai_mcp_url, m.url, hint = "https://example.org/mcp") { v -> edit { it.copy(url = v) } }
        if (own != null) {
            addView(Kit.header(c, s(R.string.ai_mcp_token)))
            addView(Kit.boxed(c, Kit.field(c, s(R.string.ai_mcp_token), changed = { v -> if (v.isNotBlank()) own.saveMcp(own.mcpServer(id)!!, v.trim()) }).apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }))
            if (own.mcpToken(id).isNotEmpty()) addView(Kit.note(c, s(R.string.ai_mcp_token_kept)))
        }
        addView(Kit.switch(c, s(R.string.ai_mcp_on), null, m.enabled, enabled = own != null) { on -> edit { it.copy(enabled = on) } })
        addView(Kit.button(c, s(R.string.ai_mcp_test)) {
            toast(s(R.string.ai_testing))
            val now = config.mcpServers().firstOrNull { it.id == id }?.copy(token = config.mcpToken(id)) ?: return@button
            io.execute {
                val client = Mcp(now)
                val r = runCatching { client.initialize(); client.tools().also { client.close() } }
                main.post { toast(r.fold({ t -> s(R.string.ai_mcp_test_ok, t.size, t.joinToString(", ") { it.name }.take(200)) }, { it.message.orEmpty() })) }
            }
        })
        if (own == null) return@scroll
        addView(Kit.row(c, s(R.string.ai_mcp_remove), null, chevron = false) {
            Kit.Sheet.menu(c, s(R.string.ai_mcp_remove_q), listOf(Kit.Sheet.Item(s(R.string.ai_delete)) {
                own.removeMcp(id); stack.removeAt(stack.size - 1); show(forward = false)
            }))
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
            Prefs.feeds(c) && there, enabled = there) { setNews(Prefs.FEEDS, it); reload() })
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
                subs.filter { it.url !in have }.onEach { Subscriptions.put(ctx, it) }.size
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
        addView(Kit.note(c, s(R.string.web_feeds_note)))
        addView(Kit.boxed(c, Kit.field(c, s(R.string.feed_hint), done = { addFeed(it) })))
        addView(Kit.header(c, s(R.string.subscriptions)))
        val subs = Subscriptions.all(c)
        if (subs.isEmpty()) addView(Kit.note(c, s(R.string.web_feeds_none)))
        subs.forEach { sub ->
            val name = sub.title.ifBlank { sub.url }
            val by = "feed:" + sub.url
            addView(Kit.row(c, name, listOf(priorityOf(by), if (sub.offline) s(R.string.offline_on, sub.url) else sub.url).filter { it.isNotEmpty() }.joinToString(" · "), chevron = false) {
                Kit.Sheet.menu(c, name, listOf(
                    Kit.Sheet.Item(s(R.string.priority)) { Kit.Sheet.choose(c, s(R.string.priority), levelNames(), level(by)) { setLevel(by, it) } },
                    Kit.Sheet.Item(s(if (sub.offline) R.string.offline_stop else R.string.keep_offline)) {
                        Subscriptions.put(c, sub.copy(offline = !sub.offline)); reload() },
                    Kit.Sheet.Item(s(R.string.remove)) { Subscriptions.remove(c, sub.url); Prefs.setPriority(c, by, 0); newsDirty = true; reload() }))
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
            runOnUiThread {
                r.onSuccess { (title, url) ->
                    Subscriptions.put(ctx, Subscription(url, title.ifBlank { android.net.Uri.parse(url).host.orEmpty() }))
                    toast(s(R.string.feed_added, title.ifBlank { url })); newsDirty = true; reload()
                }.onFailure { toast(s(R.string.feed_not_found)) }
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

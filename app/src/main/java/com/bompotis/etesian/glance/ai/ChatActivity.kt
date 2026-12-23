package com.bompotis.etesian.glance.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.SettingsActivity
import com.bompotis.etesian.glance.Ui
import com.bompotis.etesian.glance.settings.Kit
import java.util.concurrent.Executors

/**
 * The chats with the AI backends: all of them (newest first), or one conversation. A conversation streams its answers
 * as they come, Stop ends one, and its menu (bottom bar) starts a new chat, picks the backend and model, or deletes it.
 * Opened from search: [ask] starts a chat with a prompt, [open] resumes one at a message.
 */
class ChatActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_CHAT = "chat"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_PROMPT = "prompt"
        private const val EXTRA_BACKEND = "backend"

        private fun base(ctx: Context) = Intent(ctx, ChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** All chats. */
        fun list(ctx: Context): Intent = base(ctx)

        /** Messaging's AI chat screen (docs/ai-chats-contract.md): the same extras as here. */
        const val MESSAGING_ACTION = "com.bompotis.etesian.messaging.AI_CHAT"
        private const val PERMISSION = "com.bompotis.etesian.glance.permission.AI_CHATS"

        /**
         * Where chats open: Messaging, which shows them beside the texts, when the ROM's Messaging has the screen (an app
         * holding the AI_CHATS permission); else here. Only such an app ever gets a prompt.
         */
        private fun where(ctx: Context, data: String): Intent {
            val pm = ctx.packageManager
            val m = Intent(MESSAGING_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val granted = android.content.pm.PackageManager.PERMISSION_GRANTED
            // ...and only a screen Glance may start: a Messaging that keeps the chats itself guards its screen with a
            // permission of its own, which this Glance does not hold; Glance's chats then open here
            val pkg = pm.queryIntentActivities(m, 0).map { it.activityInfo }
                .firstOrNull { pm.checkPermission(PERMISSION, it.packageName) == granted &&
                    (it.permission == null || pm.checkPermission(it.permission, ctx.packageName) == granted) }?.packageName
            return (if (pkg != null) m.setPackage(pkg) else base(ctx)).setData(android.net.Uri.parse(data))
        }

        /** A chat, at [message] when given. Distinct data so each is its own intent. */
        fun open(ctx: Context, chat: Long, message: Long = 0): Intent =
            where(ctx, "glance:chat/$chat/$message").putExtra(EXTRA_CHAT, chat).putExtra(EXTRA_MESSAGE, message)

        /** A new chat with [backend], [prompt] sent at once. */
        fun ask(ctx: Context, prompt: String, backend: String): Intent =
            where(ctx, "glance:ask/${prompt.hashCode()}").putExtra(EXTRA_PROMPT, prompt).putExtra(EXTRA_BACKEND, backend)
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var frame: LinearLayout
    private val config by lazy { Ai.config(this) }
    private val store by lazy { ChatStore.of(this) }

    /** 0: the list of chats; -1: a new chat not saved yet; else the chat shown. */
    private var chatId = 0L
    private var backendId: String? = null
    private var model = ""
    private var messages = mutableListOf<Stored>()

    private val d by lazy { resources.displayMetrics.density }
    private fun px(v: Float) = (v * d).toInt()
    private fun c(id: Int) = Ui.color(this, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Local.init(this)
        ChatEngine.watch(watcher)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c(Ui.BACKGROUND)) }
        frame = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
        }
        Ui.toolbar(this, root, back = true, actions = listOf(Ui.Action("menu", R.drawable.tb_menu, getString(R.string.menu)))) { menu() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back from a chat opened from the list goes to the list; from search, out.
                if (chatId != 0L && fromList) { showList() } else finish()
            }
        })
        val saved = savedInstanceState?.getLong(EXTRA_CHAT, Long.MIN_VALUE) ?: Long.MIN_VALUE
        if (saved != Long.MIN_VALUE) { if (saved > 0) showChat(saved) else showList(); return }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); fromList = false; handle(intent) }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putLong(EXTRA_CHAT, chatId.coerceAtLeast(0)) }

    // a model on the phone is let go with the chat: it never stays in memory for nothing
    // what was shown is read (Messaging's list marks unread answers)
    override fun onPause() { super.onPause(); val id = chatId; if (id > 0) io.execute { store.markSeen(id) } }

    // (a turn carries on without this screen: ChatEngine runs it, and Messaging may show it)
    override fun onDestroy() {
        super.onDestroy(); ChatEngine.unwatch(watcher); main.removeCallbacksAndMessages(null); io.shutdown()
        if (chatId <= 0 || !ChatEngine.busy(chatId)) Local.release()
    }

    private val watcher = object : ChatEngine.Watcher {
        override fun added(st: Stored) {
            if (st.chat != chatId || !::list.isInitialized || messages.any { it.id == st.id }) return
            add(st)
        }
        override fun changed(chat: Long, id: Long, text: String, extra: String?) { if (chat == chatId && ::list.isInitialized) replyChanged(id, text, extra) }
        override fun removed(chat: Long, id: Long) { if (chat == chatId && ::list.isInitialized) remove(id) }
        override fun state(chat: Long) { if (chat == chatId && ::sub.isInitialized) { updateHead(); showPending() } }
    }

    private var fromList = false

    private fun handle(i: Intent) {
        val prompt = i.getStringExtra(EXTRA_PROMPT)
        val chat = i.getLongExtra(EXTRA_CHAT, 0)
        when {
            prompt != null -> { newChat(i.getStringExtra(EXTRA_BACKEND)); send(prompt) }
            chat > 0 -> showChat(chat, i.getLongExtra(EXTRA_MESSAGE, 0))
            else -> showList()
        }
    }

    // ── All chats ───────────────────────────────────────────────────────────────────────────────────────────────────

    private fun showList() {
        chatId = 0
        frame.removeAllViews()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(Kit.title(this, getString(R.string.ai_chats)))
        if (config.backends().isEmpty()) {
            page.addView(Kit.note(this, getString(R.string.ai_set_up)))
            page.addView(Kit.row(this, getString(R.string.ai), getString(R.string.ai_off_summary)) {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", "ai"))
            })
        } else page.addView(Kit.button(this, getString(R.string.ai_new_chat)) { fromList = true; newChat(null) })
        val chats = store.chats()
        if (chats.isEmpty()) page.addView(Kit.note(this, getString(R.string.ai_no_chats)))
        chats.forEach { ch ->
            val where = listOfNotNull(config.backend(ch.backend)?.label, Ui.ago(ch.updated).takeIf { it.isNotEmpty() }).joinToString(" · ")
            page.addView(Kit.row(this, ch.title, where, chevron = true) { fromList = true; showChat(ch.id) }.apply {
                (getChildAt(0) as? LinearLayout)?.let { t -> (t.findViewWithTag<TextView>("title"))?.apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END } }
                setOnLongClickListener {
                    Kit.Sheet.menu(this@ChatActivity, getString(R.string.ai_delete_chat_q), listOf(Kit.Sheet.Item(getString(R.string.ai_delete)) {
                        io.execute { ChatEngine.delete(this@ChatActivity, ch.id); main.post { showList() } }
                    })); true
                }
            })
        }
        frame.addView(ScrollView(this).apply { isFillViewport = true; addView(page) }, LinearLayout.LayoutParams(-1, -1))
    }

    // ── A chat ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private lateinit var list: RecyclerView
    private lateinit var input: EditText
    private lateinit var sendButton: ImageView
    private lateinit var heading: TextView
    private lateinit var sub: TextView
    private val adapter = Adapter()

    private fun backend(): Backend? = config.backend(backendId) ?: config.default()

    private fun newChat(backend: String?) {
        chatId = -1
        backendId = (config.backend(backend) ?: config.default())?.id
        model = backend()?.model.orEmpty()
        messages = mutableListOf()
        buildChat(getString(R.string.ai_new_chat))
    }

    private fun showChat(id: Long, at: Long = 0) {
        val ch = store.chat(id) ?: return showList()
        chatId = id
        io.execute { store.markSeen(id) }
        backendId = ch.backend
        model = ch.model.ifEmpty { backend()?.model.orEmpty() }
        // an answer still being written: its text so far, not the store's (saved only every second or so)
        messages = store.messages(id).map { st -> ChatEngine.live(st.id)?.let { st.copy(message = st.message.copy(content = it)) } ?: st }.toMutableList()
        buildChat(ch.title)
        showPending()
        val i = messages.indexOfFirst { it.id == at }
        list.scrollToPosition(if (i >= 0) i else (adapter.itemCount - 1).coerceAtLeast(0))
    }

    private fun buildChat(title: String) {
        frame.removeAllViews()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16f), px(14f), px(16f), px(10f))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22808080), null,
                android.graphics.drawable.ColorDrawable(c(Ui.BACKGROUND)))
            setOnClickListener { chooseBackend() }
        }
        heading = TextView(this).apply {
            text = title; textSize = 22f; typeface = Kit.BOLD; setTextColor(c(Ui.PRIMARY)); maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        sub = TextView(this).apply { textSize = 15f; setTextColor(c(Ui.SECONDARY)); contentDescription = "chat:backend" }
        head.addView(heading); head.addView(sub)
        frame.addView(head)
        frame.addView(Kit.line(this), LinearLayout.LayoutParams(-1, px(1f).coerceAtLeast(1)))
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ChatActivity).apply { stackFromEnd = true }
            adapter = this@ChatActivity.adapter
            // a streaming answer changes many times a second: redraw in place, no cross-fade of old and new
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            clipToPadding = false
            setPadding(0, px(8f), 0, px(8f))
        }
        frame.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        confirmBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE
            setPadding(px(16f), px(10f), px(16f), px(4f)); contentDescription = "tool:confirm"
            background = Ui.rounded(this@ChatActivity, Ui.SURFACE, 14f)
        }
        confirmText = TextView(this).apply { textSize = 16f; setTextColor(c(Ui.PRIMARY)) }
        confirmBar.addView(confirmText)
        val choices = LinearLayout(this).apply { gravity = Gravity.END }
        fun choice(label: Int, yes: Boolean) = TextView(this).apply {
            text = getString(label); textSize = 16f; typeface = Kit.BOLD; setTextColor(c(Ui.ACCENT)); contentDescription = text
            setPadding(px(16f), px(12f), px(16f), px(12f)); setOnClickListener { answer(yes) }
        }
        choices.addView(choice(R.string.ai_tool_deny, false)); choices.addView(choice(R.string.ai_tool_allow, true))
        confirmBar.addView(choices)
        frame.addView(confirmBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(12f), px(4f), px(12f), 0) })
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12f), px(6f), px(8f), px(8f)) }
        input = Kit.field(this, getString(R.string.ai_message_hint)).apply {
            isSingleLine = false; minHeight = px(48f); maxLines = 5 // Kit.field fixes the height at 48 dp: min and max are set again here
            setPadding(px(18f), px(12f), px(8f), px(12f))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NONE
        }
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendButton = Kit.iconButton(this, R.drawable.ic_up, getString(R.string.ai_send)) { if (chatId > 0 && ChatEngine.busy(chatId)) stop() else send(input.text.toString()) }
        bar.addView(sendButton)
        frame.addView(bar)
        updateHead()
        adapter.notifyDataSetChanged()
    }

    private fun updateHead() {
        val b = backend()
        sub.text = when {
            b == null -> getString(R.string.ai_set_up)
            else -> listOf(b.label, (LocalCatalogue.of(model)?.name ?: CloudCompanion.modelName(b, model)).ifEmpty { getString(R.string.ai_model_none) }).joinToString(" · ") +
                ChatEngine.status(chatId).let { st -> if (st.isNotEmpty()) "\n$st" else "" }
        }
        val busy = chatId > 0 && ChatEngine.busy(chatId)
        sendButton.setImageResource(if (busy) R.drawable.ic_clear else R.drawable.ic_up)
        sendButton.contentDescription = getString(if (busy) R.string.ai_stop else R.string.ai_send)
    }

    private lateinit var confirmBar: LinearLayout
    private lateinit var confirmText: TextView
    /** Tool rows opened to show their arguments and result. */
    private val expanded = HashSet<Long>()

    private fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || (chatId > 0 && ChatEngine.busy(chatId))) return
        if (backend() == null) { toast(getString(R.string.ai_set_up)); return }
        input.setText("")
        val id = ChatEngine.send(this, chatId.coerceAtLeast(0), prompt, backendId, model) ?: return
        if (chatId <= 0) { chatId = id; heading.text = ChatStore.title(prompt) }
        updateHead()
    }

    private fun add(st: Stored) {
        messages += st
        adapter.notifyItemInserted(messages.size - 1); list.scrollToPosition(adapter.itemCount - 1)
    }

    private fun remove(id: Long) {
        val i = messages.indexOfFirst { it.id == id }
        if (i >= 0) { messages.removeAt(i); adapter.notifyItemRemoved(i) }
    }

    /** Shows the tool waiting for the user's yes (ChatEngine.pending): Allow runs it, Deny tells the model no. */
    private fun showPending() {
        if (!::confirmBar.isInitialized) return
        val line = if (chatId > 0) ChatEngine.pending(chatId) else null
        if (line == null) { confirmBar.visibility = android.view.View.GONE; return }
        confirmText.text = getString(R.string.ai_tool_allow_q, line)
        if (confirmBar.visibility != android.view.View.VISIBLE) {
            confirmBar.visibility = android.view.View.VISIBLE
            list.scrollToPosition((adapter.itemCount - 1).coerceAtLeast(0))
        }
    }

    private fun answer(yes: Boolean) { if (chatId > 0) ChatEngine.answer(chatId, yes); confirmBar.visibility = android.view.View.GONE }

    private fun replyChanged(id: Long, text: String, extra: String? = null) {
        val i = messages.indexOfFirst { it.id == id }
        if (i < 0) return
        val was = messages[i].message
        messages[i] = messages[i].copy(message = was.copy(content = text, extra = extra ?: was.extra))
        // at the bottom: follow the answer's newest lines; scrolled up: leave the reader where they are
        val follow = !list.canScrollVertically(1)
        adapter.notifyItemChanged(i)
        if (follow) list.post { list.scrollBy(0, Int.MAX_VALUE / 4) }
    }

    private fun stop() { if (chatId > 0) ChatEngine.stop(chatId) }

    private fun chooseBackend() {
        val all = config.backends()
        if (all.isEmpty()) return
        Kit.Sheet.choose(this, getString(R.string.ai_choose_backend), all.map { it.label }, all.indexOfFirst { it.id == backend()?.id },
            all.map { Providers.of(it.provider).name + " · " + CloudCompanion.modelName(it, it.model) }) { i ->
            backendId = all[i].id; model = all[i].model; saveChoice()
        }
    }

    private fun chooseModel() {
        val b = backend()?.let { config.withKey(it) } ?: return
        toast(getString(R.string.ai_loading_models))
        io.execute {
            val r = runCatching { Client.models(b) }
            main.post {
                r.onFailure { toast(it.message ?: "") }.onSuccess { ms ->
                    if (ms.isEmpty()) { toast(getString(R.string.ai_no_models)); return@onSuccess }
                    Kit.Sheet.choose(this, getString(R.string.ai_choose_model), ms.map { it.name }, ms.indexOfFirst { it.id == model },
                        ms.map { if (it.name == it.id) null else it.id }) { i -> model = ms[i].id; saveChoice() }
                }
            }
        }
    }

    private fun saveChoice() {
        val id = chatId; val b = backendId.orEmpty(); val m = model
        if (id > 0) io.execute { ChatEngine.setBackend(this, id, b, m) }
        updateHead()
    }

    private fun menu() {
        val items = mutableListOf<Kit.Sheet.Item>()
        if (config.backends().isNotEmpty()) items += Kit.Sheet.Item(getString(R.string.ai_new_chat)) { fromList = true; newChat(backendId) }
        if (chatId != 0L) {
            items += Kit.Sheet.Item(getString(R.string.ai_all_chats)) { showList() }
            if (config.backends().size > 1) items += Kit.Sheet.Item(getString(R.string.ai_choose_backend)) { chooseBackend() }
            if (backend() != null) items += Kit.Sheet.Item(getString(R.string.ai_choose_model)) { chooseModel() }
            if (chatId > 0) items += Kit.Sheet.Item(getString(R.string.ai_delete_chat)) {
                Kit.Sheet.menu(this, getString(R.string.ai_delete_chat_q), listOf(Kit.Sheet.Item(getString(R.string.ai_delete)) {
                    val id = chatId; io.execute { ChatEngine.delete(this, id); main.post { showList() } }
                }))
            }
        }
        items += Kit.Sheet.Item(getString(R.string.settings)) { startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", "ai")) }
        Kit.Sheet.menu(this, null, items)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    /**
     * The messages: the user's on the right in a bubble, the model's on the left as plain text, code in monospace; a
     * tool's step as one quiet line that opens to show what it was given and gave back. An answer that only called
     * tools shows nothing itself (its steps follow it).
     */
    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private inner class Holder(val box: LinearLayout, val text: TextView, val more: TextView, val md: LinearLayout) : RecyclerView.ViewHolder(box) {
            val views = MarkdownViews(md, { it.textSize = 17f; it.setTextColor(c(Ui.PRIMARY)); it.setLineSpacing(0f, 1.1f) },
                { Ui.rounded(this@ChatActivity, Ui.SURFACE, 8f) }, c(Ui.SECONDARY), ::px)
        }

        override fun getItemCount() = messages.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val t = TextView(this@ChatActivity).apply {
                textSize = 17f; setTextColor(c(Ui.PRIMARY)); setTextIsSelectable(true); setLineSpacing(0f, 1.1f)
            }
            val more = TextView(this@ChatActivity).apply {
                textSize = 13f; setTextColor(c(Ui.SECONDARY)); typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true)
                setPadding(0, px(4f), 0, px(6f))
            }
            val box = LinearLayout(this@ChatActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                setPadding(px(16f), px(6f), px(16f), px(6f))
                addView(t, LinearLayout.LayoutParams(-2, -2))
                addView(more, LinearLayout.LayoutParams(-1, -2))
            }
            val md = LinearLayout(this@ChatActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(4f), 0, px(4f)) }
            box.addView(md, LinearLayout.LayoutParams(-1, -2))
            return Holder(box, t, more, md)
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            h as Holder
            val st = messages[position]
            val m = st.message
            val tool = ToolJson.of(m)
            h.box.visibility = android.view.View.VISIBLE
            h.box.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            h.box.setOnClickListener(null); h.box.isClickable = false
            h.more.visibility = android.view.View.GONE
            h.md.visibility = android.view.View.GONE; h.text.visibility = android.view.View.VISIBLE
            h.text.setTextIsSelectable(tool == null)
            if (tool != null) {
                val (callMade, error) = tool
                val line = ToolJson.line(m).ifEmpty { callMade.name }
                h.box.gravity = Gravity.START
                (h.text.layoutParams as LinearLayout.LayoutParams).marginStart = 0
                h.text.background = null; h.text.setPadding(0, px(2f), 0, px(2f))
                h.text.textSize = 14f; h.text.setTextColor(c(Ui.SECONDARY))
                val open = st.id in expanded
                h.text.text = (if (open) "▾ " else "▸ ") + line + (if (error) " · " + getString(R.string.ai_tool_failed) else "")
                if (open) {
                    h.more.visibility = android.view.View.VISIBLE
                    h.more.text = getString(R.string.ai_tool_args) + "\n" + pretty(callMade.arguments) + "\n\n" +
                        getString(R.string.ai_tool_result) + "\n" + pretty(m.content).take(4000)
                }
                h.box.setOnClickListener { if (!expanded.add(st.id)) expanded.remove(st.id); notifyItemChanged(h.bindingAdapterPosition) }
                h.box.contentDescription = "tool:" + line
                return
            }
            h.text.textSize = 17f; h.text.setTextColor(c(Ui.PRIMARY))
            val mine = m.role == Message.USER
            if (!mine && m.content.isEmpty() && ToolJson.calls(m).isNotEmpty()) {
                h.box.visibility = android.view.View.GONE; h.box.layoutParams.height = 0; return
            }
            h.box.gravity = if (mine) Gravity.END else Gravity.START
            if (mine) h.text.text = m.content
            else { h.text.visibility = android.view.View.GONE; h.md.visibility = android.view.View.VISIBLE; h.views.show(m.content.ifEmpty { "…" }) }
            h.text.background = if (mine) Ui.rounded(this@ChatActivity, Ui.SURFACE, 14f) else null
            if (mine) h.text.setPadding(px(14f), px(10f), px(14f), px(10f)) else h.text.setPadding(0, px(4f), 0, px(4f))
            (h.text.layoutParams as LinearLayout.LayoutParams).marginStart = if (mine) px(48f) else 0
            h.box.contentDescription = (if (mine) "message:user:" else "message:assistant:") + m.content.take(40)
        }

        private fun pretty(s: String): String = runCatching {
            val t = s.trim()
            when { t.startsWith("{") -> org.json.JSONObject(t).toString(2); t.startsWith("[") -> org.json.JSONArray(t).toString(2); else -> s }
        }.getOrDefault(s)
    }
}

package com.bompotis.etesian.glance.desktop

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bompotis.etesian.glance.CardActivity
import com.bompotis.etesian.glance.Images
import com.bompotis.etesian.glance.MainActivity
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.ReaderView
import com.bompotis.etesian.glance.Tile
import com.bompotis.etesian.glance.Ui
import com.bompotis.etesian.glance.cards.Card
import com.bompotis.etesian.glance.news.Origin
import com.bompotis.etesian.glance.news.Story

/**
 * Glance's news on a desktop ([Panes]): the cards, the news in panes, a story as a pane beside its list. Panes keep
 * their views while shown, so a resize or a story opened does not reload the others; dividers between them drag.
 */
@SuppressLint("ViewConstructor")
class DesktopNews(private val activity: MainActivity) : FrameLayout(activity) {
    private val d = resources.displayMetrics.density
    private fun px(dp: Int) = (dp * d).toInt()
    private fun c(id: Int) = Ui.color(activity, id)

    private val row = LinearLayout(activity)
    private var stories: List<Story> = emptyList()
    private var cards: List<Card> = emptyList()

    /** The open story: its link, headline and the list pane it came from. */
    private var open: Story? = null
    private var from: String? = null
    private var shift = 0
    private var reader: ReaderView? = null

    /** Pane views by key, kept while their pane is shown. */
    private val views = HashMap<String, View>()
    private val lists = HashMap<String, StoryList>()
    private var shown: List<Panes.Pane> = emptyList()

    init {
        setBackgroundColor(c(Ui.BACKGROUND))
        addView(row, LayoutParams(-1, -1))
    }

    fun show(stories: List<Story>, cards: List<Card>) {
        if (cards != this.cards) views.remove(Panes.CARDS)
        this.stories = stories; this.cards = cards
        rebuild()
    }

    /** A story opened (from a list or the search): as a pane after the list it is in. */
    fun openStory(s: Story, list: String? = null) {
        if (open?.lead?.link != s.lead.link) { reader?.destroy(); reader = null; views.remove(Panes.ARTICLE) }
        open = s
        from = list ?: listFor(s)
        shift = 0
        rebuild()
    }

    fun openLink(link: String, title: String) {
        val s = stories.firstOrNull { it.lead.link == link }
            ?: Story(com.bompotis.etesian.glance.news.Article(title, "", link, 0), emptyList(), 0.0, com.bompotis.etesian.glance.news.Section.FOR_YOU)
        openStory(s)
    }

    fun closeStory() {
        reader?.destroy(); reader = null; views.remove(Panes.ARTICLE)
        open = null; from = null; shift = 0
        rebuild()
    }

    /** Back closes the article first; false when there is none. */
    fun back(): Boolean {
        if (reader?.back() == true) return true
        if (open == null) return false
        closeStory(); return true
    }

    fun destroy() { reader?.destroy(); reader = null }

    private val bySource get() = Prefs.panesBySource(activity)

    private fun groups() = Grouping.groups(stories, bySource, ::groupTitle)

    private fun groupTitle(k: String): String = when {
        bySource -> when (k) {
            Origin.GOOGLE.name -> activity.getString(R.string.source_google)
            Origin.YAHOO.name -> activity.getString(R.string.source_yahoo)
            else -> activity.getString(R.string.feeds_group)
        }
        k == Grouping.FEEDS -> activity.getString(R.string.feeds_group)
        k == Grouping.OTHER -> activity.getString(R.string.more_news)
        k == "NATION" -> activity.getString(R.string.topic_nation)
        else -> k.lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun base(cap: Int) = Panes.base(cap, groups(), cards.isNotEmpty(),
        activity.getString(R.string.all_news), activity.getString(R.string.today), activity.getString(R.string.more_news))

    private fun listFor(s: Story): String {
        val b = base(Panes.capacity(widthDp()))
        val g = "group:" + Grouping.key(s, bySource)
        return b.firstOrNull { it.key == g }?.key ?: b.firstOrNull { it.key == Panes.MORE || it.key == Panes.ALL }?.key ?: Panes.ALL
    }

    private fun widthDp() = (width / d).toInt()

    private var lastW = 0
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w != lastW) { lastW = w; post { rebuild() } }
    }

    /** Lays the panes out for the window's width now: kept views are reused, the rest made. */
    private fun rebuild() {
        if (width == 0) return
        val cap = Panes.capacity(widthDp())
        val b = base(cap)
        // the list a story came from may have merged into All news since
        val f = from?.takeIf { k -> b.any { it.key == k } } ?: open?.let { listFor(it) }
        from = f
        val l = Panes.layout(cap, b, f, open?.lead?.title, shift)
        shown = l.shown
        val keep = shown.map { it.key }.toSet()
        views.keys.retainAll(keep); lists.keys.retainAll(keep)
        row.removeAllViews()
        if (l.hiddenLeft > 0) row.addView(EdgeTab(activity, "‹ " + plural(l.hiddenLeft), true) { shift--; rebuild() },
            LinearLayout.LayoutParams(px(28), -1))
        val total = width - (if (l.hiddenLeft > 0) px(28) else 0) - (if (l.hiddenRight > 0) px(28) else 0)
        val widths = Panes.widths(shown, total, d, Prefs.paneWidths(activity))
        shown.forEachIndexed { i, p ->
            val v = views.getOrPut(p.key) { pane(p) }
            (v.parent as? ViewGroup)?.removeView(v)
            row.addView(v, LinearLayout.LayoutParams(widths[i], -1))
            if (i < shown.lastIndex) row.addView(divider(p, v), LinearLayout.LayoutParams(px(6), -1).apply { marginStart = -px(3); marginEnd = -px(3) })
        }
        if (l.hiddenRight > 0) row.addView(EdgeTab(activity, plural(l.hiddenRight) + " ›", false) {
            shift++; rebuild()
        }, LinearLayout.LayoutParams(px(28), -1))
        // the lists' stories, and which one is open
        val panes = b.map { it.key }
        lists.forEach { (k, list) -> list.show(Grouping.of(stories, k, bySource, panes), open?.lead?.link) }
    }

    private fun plural(n: Int) = resources.getQuantityString(R.plurals.hidden_panes, n, n)

    // ── Panes ───────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun pane(p: Panes.Pane): View {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c(if (p.kind == Panes.Kind.ARTICLE) Ui.SURFACE else Ui.BACKGROUND))
            contentDescription = "pane:" + p.key
        }
        val head = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), 0, px(6), 0) }
        head.addView(TextView(activity).apply {
            text = if (p.kind == Panes.Kind.ARTICLE) open?.lead?.source?.ifEmpty { null } ?: activity.getString(R.string.news) else p.title
            isAllCaps = true; letterSpacing = 0.08f; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(c(Ui.ACCENT)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (p.kind == Panes.Kind.ARTICLE) {
            head.addView(icon(R.drawable.tb_browser, R.string.open_in_browser) { reader?.openInBrowser() })
            head.addView(icon(R.drawable.tb_share, R.string.share) { reader?.share() })
            head.addView(icon(R.drawable.tb_menu, R.string.menu) { reader?.menu() })
            head.addView(icon(R.drawable.ic_clear, R.string.close_article) { closeStory() })
        }
        box.addView(head, LinearLayout.LayoutParams(-1, px(44)))
        box.addView(View(activity).apply { setBackgroundColor(c(Ui.DIVIDER)) }, LinearLayout.LayoutParams(-1, maxOf(1, px(1) / 2)))
        val body: View = when (p.kind) {
            Panes.Kind.CARDS -> cardsPane()
            Panes.Kind.LIST -> StoryList(p.key).also { lists[p.key] = it }.view
            Panes.Kind.ARTICLE -> (reader ?: ReaderView(activity, open!!.lead.link).also { reader = it }).also { (it.parent as? ViewGroup)?.removeView(it) }
        }
        box.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        // a pane's right edge, as in the mock
        return FrameLayout(activity).apply {
            addView(box, LayoutParams(-1, -1))
            addView(View(activity).apply { setBackgroundColor(c(Ui.DIVIDER)) }, LayoutParams(maxOf(1, px(1) / 2), -1, Gravity.END))
        }
    }

    private fun icon(res: Int, label: Int, onTap: () -> Unit) = ImageView(activity).apply {
        setImageResource(res); contentDescription = activity.getString(label)
        imageTintList = android.content.res.ColorStateList.valueOf(c(Ui.SECONDARY))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(px(7), px(7), px(7), px(7))
        background = ripple()
        setOnClickListener { onTap() }
        layoutParams = LinearLayout.LayoutParams(px(34), px(34))
    }

    private fun ripple() = android.util.TypedValue().let { tv ->
        activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        activity.getDrawable(tv.resourceId)
    }

    /** The cards, as small tiles: tapping one opens its page. */
    private fun cardsPane(): View {
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), px(8), px(12), px(8)) }
        cards.forEach { card ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply { setColor(c(Ui.SURFACE)); cornerRadius = 14 * d }
                elevation = 1 * d
                setPadding(px(14), px(12), px(14), px(12))
                contentDescription = "card:" + card.title
                setOnClickListener { activity.startActivity(Intent(activity, CardActivity::class.java).putExtra("key", card.key)) }
            }
            tile.addView(TextView(activity).apply {
                text = listOf(card.title, card.detail).filter { it.isNotEmpty() }.joinToString(" · ")
                textSize = 12f; setTextColor(c(Ui.SECONDARY)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            tile.addView(TextView(activity).apply {
                text = card.value; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c(Ui.PRIMARY))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, px(2), 0, 0)
            })
            col.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) })
        }
        return ScrollView(activity).apply { addView(col) }
    }

    /** A list pane: stories with a small square picture, the open one marked. */
    private inner class StoryList(val key: String) {
        private var items: List<Story> = emptyList()
        private var openLink: String? = null
        val view = RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            setPadding(0, px(6), 0, px(6)); clipToPadding = false
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        }
        private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(storyRow()) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) = bind(h.itemView as LinearLayout, items[i])
        }
        init { view.adapter = adapter }

        fun show(stories: List<Story>, open: String?) {
            val same = stories == items
            items = stories; openLink = open
            if (same) adapter.notifyItemRangeChanged(0, items.size) else adapter.notifyDataSetChanged()
        }

        private fun storyRow() = LinearLayout(activity).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            setPadding(px(16), px(10), px(16), px(10))
            addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 10 * d) }
                }
            }, LinearLayout.LayoutParams(px(56), px(56)))
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, 0, 0) }
            texts.addView(TextView(activity).apply {
                textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c(Ui.PRIMARY)); maxLines = 3
                ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f)
            })
            texts.addView(TextView(activity).apply { textSize = 12f; setTextColor(c(Ui.SECONDARY)); maxLines = 1; setPadding(0, px(4), 0, 0) })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        }

        private fun bind(row: LinearLayout, s: Story) {
            val img = row.getChildAt(0) as ImageView
            val texts = row.getChildAt(1) as LinearLayout
            val tile = Tile(s.lead.source.ifEmpty { s.lead.title }, d)
            if (s.image.isNotEmpty()) Images.load(s.image, img, tile) else { img.tag = null; img.setImageDrawable(tile) }
            (texts.getChildAt(0) as TextView).text = s.lead.title
            (texts.getChildAt(1) as TextView).text = listOf(s.lead.source, Ui.ago(s.lead.time)).filter { it.isNotEmpty() }.joinToString(" · ")
            val isOpen = s.lead.link == openLink
            row.background = if (isOpen) GradientDrawable().apply { setColor(c(Ui.ACCENT) and 0x00FFFFFF or 0x26000000) } else ripple()
            row.contentDescription = "story:" + s.lead.title
            row.setOnClickListener { openStory(s, key) }
            row.setOnLongClickListener { activity.storyMenu(it, s); true }
        }
    }

    // ── Dividers and edge tabs ──────────────────────────────────────────────────────────────────────────────────────

    /** Dragging the line after [p] sizes [p]; the width is kept for that pane. */
    @SuppressLint("ClickableViewAccessibility")
    private fun divider(p: Panes.Pane, paneView: View) = View(activity).apply {
        contentDescription = "divider:" + p.key
        // over both panes it sits between, so it gets the press, not the next pane's list
        translationZ = 2 * d
        var startX = 0f; var startW = 0; var nextW = 0
        var next: View? = null
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX; startW = paneView.width; parent.requestDisallowInterceptTouchEvent(true)
                    // the pane after the line gives up what this one takes, so the row still fills the window
                    next = row.getChildAt(row.indexOfChild(v) + 1); nextW = next?.width ?: 0
                }
                MotionEvent.ACTION_MOVE -> {
                    val min = px(Panes.MIN_DP)
                    val dx = (e.rawX - startX).toInt().coerceIn(min - startW, (nextW - min).coerceAtLeast(0))
                    paneView.layoutParams = (paneView.layoutParams as LinearLayout.LayoutParams).apply { width = startW + dx }
                    next?.let { n -> n.layoutParams = (n.layoutParams as LinearLayout.LayoutParams).apply { width = nextW - dx } }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    Prefs.setPaneWidth(activity, p.key, (paneView.width / d).toInt()); rebuild()
                }
            }
            true
        }
        // the desktop's resize pointer over it
        pointerIcon = android.view.PointerIcon.getSystemIcon(activity, android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)
    }

    /** A tab at the window's edge for the panes behind it: its label runs down the tab. */
    private class EdgeTab(ctx: android.content.Context, val label: String, val left: Boolean, onTap: () -> Unit) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.color(ctx, Ui.ACCENT); textSize = 12 * ctx.resources.displayMetrics.density; typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val line = Paint().apply { color = Ui.color(ctx, Ui.DIVIDER) }
        init {
            setBackgroundColor(Ui.color(ctx, Ui.SURFACE))
            contentDescription = "edge:" + (if (left) "left:" else "right:") + label
            setOnClickListener { onTap() }
        }
        override fun onDraw(cv: Canvas) {
            super.onDraw(cv)
            if (left) cv.drawRect(width - 1f, 0f, width.toFloat(), height.toFloat(), line) else cv.drawRect(0f, 0f, 1f, height.toFloat(), line)
            cv.save(); cv.translate(width / 2f, height / 2f); cv.rotate(90f)
            cv.drawText(label, 0f, -(paint.ascent() + paint.descent()) / 2, paint)
            cv.restore()
        }
    }
}

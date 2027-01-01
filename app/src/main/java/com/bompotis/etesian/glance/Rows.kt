package com.bompotis.etesian.glance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bompotis.etesian.glance.news.Section
import com.bompotis.etesian.glance.news.Story
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** The rows of Glance's list: section headings, stories, search results, the setup card and a status line. */
class Rows(
    private val activity: MainActivity,
    private val onStoryMenu: (View, Story) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    sealed class Row {
        class Heading(val text: String) : Row()
        class StoryRow(val story: Story, val lead: Boolean) : Row()
        class ResultRow(val result: Result) : Row()
        /** A line of results as icons ([Tiles]). */
        class TileRow(val results: List<Result>) : Row()
        class SetupCard(val needs: List<Setup.Need>) : Row()
        class Status(val text: String) : Row()
        /** The assistant's summary of the news ([SummaryView]). */
        object Summary : Row()
        /** The cards, where no Etesian launcher shows them (CardsHost): the launcher's tiles above the news (CardStrip). */
        class Cards(val cards: List<com.bompotis.etesian.glance.cards.Card>) : Row()
    }

    private var rows: List<Row> = emptyList()
    /** One strip for the adapter's life, so the arrow's open or closed and the drift's place outlive a refresh. */
    private val cardStrip = com.bompotis.etesian.glance.cards.CardStrip(activity)
    private val d = activity.resources.displayMetrics.density
    private fun px(dp: Int) = (dp * d).toInt()

    fun showNews(stories: List<Story>, refreshing: Boolean, last: Long, missing: List<Setup.Need>,
                 cards: List<com.bompotis.etesian.glance.cards.Card> = emptyList(), summary: Boolean = false) {
        rows = buildList {
            if (cards.isNotEmpty()) add(Row.Cards(cards))
            if (missing.isNotEmpty()) add(Row.SetupCard(missing))
            if (summary) add(Row.Summary)
            if (stories.isEmpty()) add(Row.Status(activity.getString(if (refreshing) R.string.loading_news else R.string.no_news)))
            var section: Section? = null
            stories.forEachIndexed { i, s ->
                if (s.section != section) { section = s.section; add(Row.Heading(s.section.title)) }
                add(Row.StoryRow(s, lead = i == 0))
            }
            if (stories.isNotEmpty() && last > 0)
                add(Row.Status(activity.getString(R.string.updated, Ui.ago(last))))
        }
        notifyDataSetChanged()
    }

    /** [up]: the list is laid out from the bottom up, so a heading comes after what stands under it. [small]: sections shown as icons. */
    fun showResults(sections: List<Searcher.Section>, up: Boolean, small: Set<Kind>, width: Int) {
        size = Prefs.iconSize(activity); columns = Tiles.columns(activity, width, size)
        rows = sections.flatMap { s ->
            val (tiles, lines) = s.results.partition { s.kind in small && !it.asks }
            val found = tiles.chunked(columns).map { Row.TileRow(it) } + lines.map { Row.ResultRow(it) }
            if (up) found + Row.Heading(s.title) else listOf(Row.Heading(s.title)) + found
        }
        notifyDataSetChanged()
    }

    private var columns = 5
    private var size = Tiles.DEFAULT

    /** The summary, or what is going on with it, is another. */
    fun summaryChanged() { rows.indexOf(Row.Summary).takeIf { it >= 0 }?.let { notifyItemChanged(it, Unit) } }

    /** The result Enter opens: the top one, whatever it is, but for a row that asks the user to allow more. */
    val first get() = rows.firstNotNullOfOrNull { r ->
        when (r) { is Row.ResultRow -> r.result.takeIf { !it.asks }; is Row.TileRow -> r.results.first(); else -> null }
    }

    /** Ask as you type: the answer so far under the Ask row ([Preview]); null puts the query back. */
    var preview: String? = null
        set(v) {
            field = v
            val i = rows.indexOfFirst { it is Row.ResultRow && it.result.kind == Kind.ASK && !it.result.asks }
            if (i >= 0) notifyItemChanged(i)
        }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = when (rows[position]) {
        is Row.Heading -> 0; is Row.StoryRow -> 1; is Row.ResultRow -> 2; is Row.SetupCard -> 3; is Row.Status -> 4; is Row.Cards -> 5; Row.Summary -> 6; is Row.TileRow -> 7
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v)

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder = Holder(when (type) {
        0 -> heading(activity)
        5 -> cardStrip.view.apply {
            (parent as? ViewGroup)?.removeView(this)
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        6 -> SummaryView(activity, compact = false)
        4 -> text(13f, Ui.SECONDARY).apply { gravity = Gravity.CENTER; setPadding(px(16), px(24), px(16), px(24)) }
        else -> LinearLayout(activity).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    })

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        when (val r = rows[position]) {
            is Row.Heading -> (h.itemView as TextView).text = r.text
            is Row.Status -> (h.itemView as TextView).text = r.text
            is Row.StoryRow -> bindStory(h.itemView as LinearLayout, r)
            is Row.ResultRow -> bindResult(h.itemView as LinearLayout, r.result)
            is Row.TileRow -> Tiles.fill(h.itemView as LinearLayout, r.results, columns, size, ::iconFor, activity::openResult, activity::resultMenu)
            is Row.SetupCard -> bindSetup(h.itemView as LinearLayout, r.needs)
            is Row.Cards -> cardStrip.show(r.cards)
            Row.Summary -> (h.itemView as SummaryView).show()
        }
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = text(activity, size, color, bold)

    private fun bindStory(row: LinearLayout, r: Row.StoryRow) {
        row.removeAllViews()
        row.orientation = LinearLayout.VERTICAL
        // As in Google News: the picture edge to edge, the headline and where it's from under it.
        row.setPadding(0, 0, 0, px(14))
        row.background = ripple()
        val s = r.story
        val img = Picture(activity)
        row.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = px(6); bottomMargin = px(12) })
        val tile = Tile(s.lead.source.ifEmpty { s.lead.title }, px(1).toFloat())
        if (s.image.isNotEmpty()) Images.load(s.image, img, tile) else { img.tag = null; img.setImageDrawable(tile) }
        row.addView(text(if (r.lead) 21f else 18f, Ui.PRIMARY, bold = true).apply {
            setPadding(px(16), 0, px(16), 0)
            text = s.lead.title
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.1f)
        })
        val outlets = s.sources.size
        val meta = listOfNotNull(
            s.lead.source.takeIf { it.isNotEmpty() },
            Ui.ago(s.lead.time).takeIf { it.isNotEmpty() },
            if (outlets > 1) activity.resources.getQuantityString(R.plurals.outlets, outlets, outlets) else null,
            topicLabel(s.lead.topic),
        ).joinToString(" · ")
        row.addView(text(13f, Ui.SECONDARY).apply { text = meta; setPadding(px(16), px(6), px(16), 0) })
        if (s.lead.summary.isNotEmpty() && s.lead.origin == com.bompotis.etesian.glance.news.Origin.FEEDS) {
            row.addView(text(14f, Ui.SECONDARY).apply {
                text = s.lead.summary; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(px(16), px(4), px(16), 0)
            })
        }
        row.contentDescription = "story:${s.lead.title}"
        row.setOnClickListener { activity.openStory(s) }
        row.setOnLongClickListener { onStoryMenu(it, s); true }
    }

    private fun topicLabel(t: String) = when (t) {
        "" -> null; "NATION" -> activity.getString(R.string.topic_nation)
        else -> t.lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun bindResult(row: LinearLayout, r: Result) {
        fill(row, r, preview?.takeIf { r.kind == Kind.ASK && !r.asks })
        row.background = ripple()
        row.contentDescription = "result:${r.kind.name.lowercase()}:${r.title}"
        row.setOnClickListener { activity.openResult(r) }
        row.setOnLongClickListener { activity.resultMenu(r); true }
    }

    private fun iconFor(r: Result) = resultIcon(activity, r)

    private fun bindSetup(row: LinearLayout, needs: List<Setup.Need>) {
        row.removeAllViews()
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(px(16), px(12), px(16), px(12))
        row.background = null
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(activity, Ui.SURFACE, 14f)
            setPadding(px(16), px(14), px(16), px(10))
        }
        card.addView(text(15f, Ui.PRIMARY, bold = true).apply { setText(R.string.setup_title) })
        card.addView(text(13.5f, Ui.SECONDARY).apply { setText(R.string.setup_text); setPadding(0, px(4), 0, px(6)) })
        needs.forEach { n ->
            card.addView(text(15f, Ui.ACCENT, bold = true).apply {
                text = activity.getString(n.label)
                setPadding(0, px(10), 0, px(10))
                background = ripple()
                contentDescription = "setup:${n.name.lowercase()}"
                setOnClickListener { Setup.request(activity, n) }
            })
        }
        row.addView(card)
    }

    private fun ripple(): Drawable? {
        val a = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return a.getDrawable(0).also { a.recycle() }
    }

    /** How a heading and a result look, here and in the settings' preview. */
    companion object {
        private fun text(ctx: android.content.Context, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
            textSize = size
            setTextColor(Ui.color(ctx, color))
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        fun heading(ctx: android.content.Context): TextView = text(ctx, 13f, Ui.ACCENT, bold = true).apply {
            fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()
            setPadding(px(16), px(18), px(16), px(6))
            isAllCaps = true
            letterSpacing = 0.06f
        }

        /** [answer]: what an agent has said so far, in place of the second line. */
        fun fill(row: LinearLayout, r: Result, answer: String? = null) {
            val ctx = row.context
            fun px(dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
            row.removeAllViews()
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(px(16), px(8), px(16), px(8))
            row.addView(ImageView(ctx).apply { setImageDrawable(resultIcon(ctx, r)) }, LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(14) })
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(text(ctx, 16f, if (r.asks) Ui.ACCENT else Ui.PRIMARY).apply { text = r.title; maxLines = if (r.asks) 3 else 1; ellipsize = TextUtils.TruncateAt.END })
            val sub = answer?.trim()?.replace(Regex("\\s+"), " ")?.ifEmpty { "…" } ?: r.subtitle
            if (sub.isNotEmpty()) texts.addView(text(ctx, 13.5f, if (answer != null) Ui.PRIMARY else Ui.SECONDARY).apply {
                text = sub; maxLines = if (answer != null) 4 else 2; ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (r.time > 0 && r.kind in setOf(Kind.MESSAGE, Kind.NOTIFICATION, Kind.FILE, Kind.NEWS, Kind.FEED, Kind.CHAT))
                row.addView(text(ctx, 12f, Ui.SECONDARY).apply { text = Ui.ago(r.time); setPadding(px(8), 0, 0, 0) })
        }
    }
}

/** Apps' icons as drawn: each section that answers draws the results again. Emptied when Glance comes back in front. */
val icons = LruCache<String, Drawable>(60)

/** A result's icon: its app's, else a glyph for its kind, else its first letter. */
fun resultIcon(ctx: android.content.Context, r: Result): Drawable {
    if (r.pkg.isNotEmpty()) runCatching {
        val d = icons.get(r.pkg) ?: squircleIcon(ctx, r.pkg).also { icons.put(r.pkg, it) }
        return d.constantState?.newDrawable(ctx.resources) ?: d
    }
    val res = when (r.kind) {
        Kind.WEB -> R.drawable.ic_search
        Kind.FILE -> R.drawable.ic_file
        Kind.NEWS, Kind.FEED -> R.drawable.ic_news
        else -> 0
    }
    if (res != 0) {
        val glyph = ctx.getDrawable(res)!!.mutate()
        // A search engine's suggestions stay small bare glyphs under the "Search the web" row; every other result
        // sits on a lit squircle, as on the N9 (rule 30: squircles for icons).
        if (r.kind == Kind.WEB && r.key.startsWith("suggest:"))
            return android.graphics.drawable.InsetDrawable(glyph.apply { setTint(Ui.color(ctx, Ui.SECONDARY)) }, (10 * ctx.resources.displayMetrics.density).toInt())
        return GlyphTile(glyph.apply { setTint(android.graphics.Color.WHITE) }, 0xFF3A3A3A.toInt())
    }
    return Letter(ctx, r.title, Ui.color(ctx, Ui.ACCENT))
}

/** A superellipse (n = 2.8), the N9's squircle, filling [b]. */
fun squircle(b: android.graphics.RectF): android.graphics.Path {
    val p = android.graphics.Path(); val n = 2.8
    for (i in 0..120) {
        val t = Math.toRadians(i * 3.0); val c = Math.cos(t); val sn = Math.sin(t)
        val x = (b.centerX() + b.width() / 2 * Math.signum(c) * Math.pow(Math.abs(c), 2 / n)).toFloat()
        val y = (b.centerY() + b.height() / 2 * Math.signum(sn) * Math.pow(Math.abs(sn), 2 / n)).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close(); return p
}

/** A lit squircle (lighter at the top) of [color] with a white glyph inset in it. */
class GlyphTile(private val glyph: Drawable, private val color: Int) : Drawable() {
    private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: android.graphics.Canvas) {
        val b = android.graphics.RectF(bounds)
        bg.shader = android.graphics.LinearGradient(0f, b.top, 0f, b.bottom,
            androidx.core.graphics.ColorUtils.blendARGB(color, android.graphics.Color.WHITE, 0.25f), color,
            android.graphics.Shader.TileMode.CLAMP)
        c.drawPath(squircle(b), bg)
        val i = (bounds.width() * 0.22f).toInt()
        glyph.setBounds(bounds.left + i, bounds.top + i, bounds.right - i, bounds.bottom - i); glyph.draw(c)
    }
    override fun setAlpha(alpha: Int) { bg.alpha = alpha; glyph.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { bg.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** An app's icon in Etesian's shape, whatever shape the phone cuts icons to; one that brings its own shape keeps it. */
fun squircleIcon(ctx: android.content.Context, pkg: String): Drawable {
    val icon = ctx.packageManager.getApplicationIcon(pkg)
    if (icon !is android.graphics.drawable.AdaptiveIconDrawable) return icon
    val n = (64 * ctx.resources.displayMetrics.density).toInt()
    // the layers reach past the shape by a quarter on every side
    val over = (n * android.graphics.drawable.AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
    val whole = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(whole).let { c -> listOfNotNull(icon.background, icon.foreground).forEach { it.setBounds(-over, -over, n + over, n + over); it.draw(c) } }
    val out = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).drawPath(squircle(android.graphics.RectF(0f, 0f, n.toFloat(), n.toFloat())),
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.BitmapShader(whole, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) })
    return android.graphics.drawable.BitmapDrawable(ctx.resources, out)
}

/** A squircle tile with a name's first letter (contacts without a photo, messages). */
class Letter(ctx: android.content.Context, name: String, private val color: Int) : Drawable() {
    private val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = this@Letter.color }
    private val fg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        val r = minOf(b.width(), b.height()) / 2f
        c.drawPath(squircle(android.graphics.RectF(b)), bg)
        fg.textSize = r
        c.drawText(letter, b.exactCenterX(), b.exactCenterY() - (fg.descent() + fg.ascent()) / 2, fg)
    }
    override fun setAlpha(alpha: Int) { bg.alpha = alpha; fg.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { bg.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** Story pictures, fetched once, kept in memory (a few MB), scaled down to the screen. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    /** Loads [url] into [into], showing [meanwhile] until it comes (and if it never does). */
    fun load(url: String, into: ImageView, meanwhile: Drawable? = null) {
        into.tag = url
        cache.get(url)?.let { into.setImageBitmap(it); return }
        into.setImageDrawable(meanwhile)
        pool.execute {
            val bmp = get(url) ?: return@execute
            cache.put(url, bmp)
            main.post { if (into.tag == url) into.setImageBitmap(bmp) }
        }
    }

    fun cached(url: String): Bitmap? = if (url.isEmpty()) null else cache.get(url)

    /** Asked for by the widget once, however it went: a picture that doesn't come is not asked for at every update. */
    private val fetched = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Fetches those of [urls] that were not asked for yet, then [done] if any of them came. */
    fun fetch(urls: List<String>, done: () -> Unit) {
        val fresh = urls.distinct().filter { cache.get(it) == null && fetched.add(it) }
        if (fresh.isEmpty()) return
        val left = java.util.concurrent.atomic.AtomicInteger(fresh.size)
        val came = java.util.concurrent.atomic.AtomicBoolean()
        fresh.forEach { url -> pool.execute {
            get(url)?.let { cache.put(url, it); came.set(true) }
            if (left.decrementAndGet() == 0 && came.get()) done()
        } }
    }

    private fun get(url: String): Bitmap? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        try {
            val bytes = c.inputStream.readBytes()
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (o.outWidth / (sample * 2) >= 1080) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
        } finally { c.disconnect() }
    }.getOrNull()
}

/** A story's picture: the width of the screen, 16:9, cropped to fill. */
class Picture(ctx: android.content.Context) : ImageView(ctx) {
    init { scaleType = ScaleType.CENTER_CROP }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, width * 9 / 16)
    }
}

/** No picture to show: a colour of the outlet's own (the same each time) with its name, so every story has one. */
class Tile(private val name: String, private val dp: Float) : Drawable() {
    private val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
    private val bg = android.graphics.Paint()
    private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt(); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = android.graphics.Paint.Align.CENTER
    }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        bg.shader = android.graphics.LinearGradient(0f, b.top.toFloat(), b.width().toFloat(), b.bottom.toFloat(),
            android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.55f)),
            android.graphics.Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.6f, 0.3f)), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(b, bg)
        ink.textSize = 26 * dp
        val label = TextUtils.ellipsize(name, android.text.TextPaint(ink), b.width() - 48 * dp, TextUtils.TruncateAt.END).toString()
        c.drawText(label, b.exactCenterX(), b.exactCenterY() - (ink.descent() + ink.ascent()) / 2, ink)
    }
    override fun setAlpha(a: Int) { ink.alpha = a }
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

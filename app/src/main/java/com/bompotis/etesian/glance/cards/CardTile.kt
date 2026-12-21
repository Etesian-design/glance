package com.bompotis.etesian.glance.cards

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bompotis.etesian.glance.CardActivity
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.SettingsActivity
import com.bompotis.etesian.glance.Ui
import com.bompotis.etesian.glance.settings.FieldDrawable
import com.bompotis.etesian.glance.settings.Images

/**
 * Who draws the cards. The Etesian launcher shows them on its News screen (through GlanceProvider) and asks for their
 * refresh; Glance on its own (the GitHub APK on another ROM, or a desktop window) draws and refreshes them itself.
 */
object CardsHost {
    /** The Etesian launcher's package: where it is, the phone's News screen is the launcher's. */
    const val LAUNCHER = "com.bompotis.etesian.launcher"

    /** Whether Glance's own screen shows the cards: always on a desktop; on a phone only without the Etesian launcher. */
    fun glanceDraws(desktop: Boolean, launcherInstalled: Boolean) = desktop || !launcherInstalled

    /**
     * [pretendNone]: a debuggable build started with the "debug_no_launcher" extra acts as if the launcher were not
     * there, to see the phone's row on a ROM that has it. Release builds are not debuggable and ignore it.
     */
    fun launcherInstalled(ctx: Context, pretendNone: Boolean = false): Boolean {
        if (pretendNone && ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return false
        return runCatching { ctx.packageManager.getPackageInfo(LAUNCHER, 0); true }.getOrDefault(false)
    }
}

/**
 * The cards as the Etesian launcher draws them on its News screen (NewsPage.kt there, moved here): small two-line
 * tiles, three to a row, the home team first with its badge, a currency's flag each side of the rate, a red dot while
 * live, the result or change coloured. One row until the arrow under it opens the rest; with "Move by themselves" on,
 * that row drifts slowly past while the page stays at its top. A tap opens the card's page, a long press the cards'
 * settings. [vertical] (the desktop's Today pane): the same tiles one under another, all of them.
 */
class CardStrip(private val activity: Activity, private val vertical: Boolean = false) {
    val view: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; contentDescription = "news:cards"
        if (vertical) setPadding(px(12f), px(8f), px(12f), px(8f)) else setPadding(px(16f), px(6f), px(16f), px(4f))
    }
    private var cards: List<Card> = emptyList()
    private var open = false
    private var drift: CardsDrift? = null
    private var drifted = 0f

    private fun px(v: Float) = (v * activity.resources.displayMetrics.density).toInt()
    private fun c(id: Int) = Ui.color(activity, id)

    fun show(list: List<Card>) { cards = list; bind() }

    private fun tile(desc: String, onTap: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = FieldDrawable(c(R.color.field), c(R.color.field_rim), resources.displayMetrics.density, corner = px(20f).toFloat())
        setPadding(px(8f), px(4f), px(8f), px(4f)); contentDescription = desc; isClickable = true
        setOnClickListener { onTap() }
        setOnLongClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); settings(); true }
    }
    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = t; textSize = size; typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        setTextColor(color); gravity = Gravity.CENTER
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }
    private fun settings() = activity.startActivity(Intent(activity, SettingsActivity::class.java).putExtra("page", "cards"))

    /** Two lines: "GRE - SRB FT" over the score, home always first, its badge or flag on its side. */
    private fun cardView(k: Card, label: String = "card:${k.title}") = tile(label) {
        activity.startActivity(Intent(activity, CardActivity::class.java).putExtra("key", k.key))
    }.apply {
        fun sign(s: String, start: Boolean): View? = when {
            s.isEmpty() -> null
            s.startsWith("https://") -> ImageView(activity).also { Images.load(s, it) }
            else -> text(s, 14f, c(Ui.PRIMARY))
        }?.apply {
            if (k.kind == CardKind.TEAM) contentDescription = if (start) "home" else "away"
            layoutParams = LinearLayout.LayoutParams(if (this is ImageView) px(18f) else ViewGroup.LayoutParams.WRAP_CONTENT,
                if (this is ImageView) px(18f) else ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { if (start) marginEnd = px(6f) else marginStart = px(6f) }
        }
        val colour = when { k.live -> RED; k.trend > 0 -> GREEN; k.trend < 0 -> RED; else -> c(Ui.SECONDARY) }
        addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            if (k.ball.isNotEmpty()) addView(text(k.ball, 9f, c(Ui.PRIMARY)).apply { setPadding(0, 0, px(4f), 0) })
            addView(text(k.title, 12f, c(Ui.SECONDARY)))
            if (k.live) addView(text("●", 9f, RED).apply { setPadding(px(5f), 0, 0, 0); contentDescription = "live" })
            if (k.detail.isNotEmpty()) addView(text(k.detail, 11f, colour, bold = true).apply { setPadding(px(if (k.live) 2f else 5f), 0, 0, 0) })
        })
        addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER; setPadding(0, px(3f), 0, 0)
            sign(k.left, true)?.let { addView(it) }
            addView(text(k.value, if (k.value.length > 9) 14f else 17f, c(Ui.PRIMARY), bold = true))
            sign(k.right, false)?.let { addView(it) }
        })
    }

    private fun addTile() = tile("cards:add") { settings() }.apply {
        addView(text("+", 20f, c(Ui.PRIMARY)))
        addView(text(if (cards.isEmpty()) "Teams, stocks, rates" else "Add a card", 11f, c(Ui.SECONDARY)))
    }

    private fun bind() {
        drift?.let { drifted = it.offset; it.stop() }; drift = null
        val strip = view
        strip.removeAllViews()
        strip.gravity = Gravity.CENTER_HORIZONTAL
        val gap = px(6f); val h = px(52f)
        fun put(v: View) = strip.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })
        if (vertical) {
            (cards.map { cardView(it) } + addTile()).forEach {
                strip.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { bottomMargin = gap })
            }
            return
        }
        val w = (activity.resources.displayMetrics.widthPixels - strip.paddingLeft - strip.paddingRight - 2 * gap) / 3
        val more = cards.size + 1 > 3
        fun row(tiles: List<View>) = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            tiles.forEachIndexed { i, t -> addView(t, LinearLayout.LayoutParams(if (cards.isEmpty()) w * 3 / 2 else w, h).apply { if (i > 0) marginStart = gap }) }
        }
        if (!more || open) (cards.map { cardView(it) } + addTile()).chunked(3).forEach { put(row(it)) }
        else if (Prefs.carousel(activity) && cards.size > 3 && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            // the row twice over, so it goes round without a seam; the copies are not announced
            val inner = row(cards.map { cardView(it) } + cards.map { cardView(it, "again:${it.title}").apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO } })
            drift = CardsDrift(activity, inner, (w + gap) * cards.size, drifted) { calm() }.also {
                put(it); it.layoutParams.height = h; it.contentDescription = "cards:moving"; it.start() }
        } else put(row(cards.take(3).map { cardView(it) }))
        if (more) strip.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_chevron); rotation = if (open) -90f else 90f; scaleType = ImageView.ScaleType.CENTER
            imageTintList = android.content.res.ColorStateList.valueOf(c(Ui.SECONDARY))
            contentDescription = if (open) "Fewer cards" else "All cards"; isClickable = true
            setOnClickListener { open = !open; bind() }
        }, LinearLayout.LayoutParams(px(72f), px(28f)))
    }

    /** The page is up, at its top and not being touched: the cards may move. */
    private fun calm(): Boolean {
        if (!view.isShown || !activity.hasWindowFocus()) return false
        var p = view.parent
        while (p != null && p !is RecyclerView) p = p.parent
        (p as? RecyclerView)?.let { if (it.scrollState != RecyclerView.SCROLL_STATE_IDLE || it.computeVerticalScrollOffset() > px(4f)) return false }
        return true
    }

    /** The launcher's green and red on a dark page; darker on Glance's light one, to read on white. */
    private val night = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val GREEN = if (night) 0xFF5FD35F.toInt() else 0xFF2E9E3E.toInt()
    private val RED = if (night) 0xFFFF5A4F.toInt() else 0xFFE5392E.toInt()
}

/**
 * One row of cards drifting slowly to the left, round and round ([period] px), after the page has been calm for a few
 * seconds. Any touch stops it for as long again, so a card never slides from under the finger; off screen it only looks
 * again once a second.
 */
@SuppressLint("ViewConstructor")
private class CardsDrift(ctx: Context, private val row: View, private val period: Int, var offset: Float, private val calm: () -> Boolean) : FrameLayout(ctx) {
    private val speed = 14 * resources.displayMetrics.density   // px a second
    private var calmSince = 0L
    private var last = 0L
    private var running = false
    private val frame: android.view.Choreographer.FrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(ns: Long) {
            if (!running) return
            val now = android.os.SystemClock.uptimeMillis()
            if (!calm()) { calmSince = 0; last = 0; postDelayed(look, 1000); return }
            if (calmSince == 0L) calmSince = now
            if (now - calmSince < WAIT) { postDelayed(look, 500); return }
            if (last > 0) { offset = (offset + (now - last).coerceAtMost(100) * speed / 1000f) % period; row.translationX = -offset }
            last = now
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private val look: Runnable = Runnable { if (running) android.view.Choreographer.getInstance().postFrameCallback(frame) }

    init {
        clipChildren = true
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.START))
        row.translationX = -offset
    }

    // the row is wider than the page
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        row.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }
    fun start() { if (running) return; running = true; look.run() }
    fun stop() { running = false; removeCallbacks(look); android.view.Choreographer.getInstance().removeFrameCallback(frame) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop(); calmSince = 0; last = 0 }
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { calmSince = 0; last = 0; return super.dispatchTouchEvent(e) }

    private companion object { const val WAIT = 5000L }
}

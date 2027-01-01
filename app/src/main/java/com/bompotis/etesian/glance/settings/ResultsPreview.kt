package com.bompotis.etesian.glance.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.Rows
import com.bompotis.etesian.glance.Tiles
import com.bompotis.etesian.glance.Ui
import com.bompotis.etesian.glance.resultIcon
import com.bompotis.etesian.glance.search.AppsSource
import com.bompotis.etesian.glance.search.InAppsSource
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher
import com.bompotis.etesian.glance.search.ShortcutsSource

/**
 * The search as the settings have it now, at half its size: the phone's own apps and made-up people and messages, arranged
 * and drawn by what draws the real results ([Searcher.arrange], [Rows], [Tiles]). Drawn again at every change.
 */
@SuppressLint("ViewConstructor")
class ResultsPreview(ctx: Context) : ViewGroup(ctx) {
    private val d = resources.displayMetrics.density
    private fun px(dp: Int) = (dp * d).toInt()
    /** The screen's own size: this phone's width, and as much of its height as shows over a keyboard. */
    private val wide = minOf(resources.displayMetrics.widthPixels, px(480))
    private val high = px(500)
    private val keys = px(44)
    private val bar = TextView(ctx).apply {
        text = QUERY; textSize = 17f; gravity = Gravity.CENTER_VERTICAL
        setTextColor(Ui.color(ctx, Ui.PRIMARY)); background = Ui.field(ctx); setPadding(px(18), 0, px(18), 0)
    }
    private val keyboard = View(ctx).apply { setBackgroundColor(Ui.color(ctx, Ui.DIVIDER)) }
    private val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val screen = object : ViewGroup(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            fun exactly(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.EXACTLY)
            bar.measure(exactly(wide - px(24)), exactly(px(48)))
            keyboard.measure(exactly(wide), exactly(keys))
            results.measure(exactly(wide), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(wide, high)
        }
        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
            keyboard.layout(0, high - keys, wide, high)
            bar.layout(px(12), px(10), wide - px(12), px(58))
            val top = if (Prefs.resultsUp(context)) high - keys - results.measuredHeight else px(66)
            results.layout(0, top, wide, top + results.measuredHeight)
            // what does not fit is cut off at the search bar and the keyboard
            results.clipBounds = android.graphics.Rect(0, px(66) - top, wide, high - keys - top)
        }
    }.apply { addView(results); addView(bar); addView(keyboard) }

    /** The phone's apps, those the letter finds first, and enough others for whole lines of any size: read once. */
    private val apps = (QUERY + "abcdeps").flatMap { AppsSource.search(ctx, "$it", 16) }.distinctBy { it.key }.take(16).mapIndexed { i, a -> a.copy(score = 90 - i) }
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> fill() }

    init {
        contentDescription = "preview:results"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setBackgroundColor(Ui.color(ctx, Ui.BACKGROUND))
        screen.background = GradientDrawable().apply { setColor(Ui.color(ctx, Ui.BACKGROUND)); cornerRadius = 20 * d; setStroke(px(2), Ui.color(ctx, Ui.DIVIDER)) }
        screen.clipToOutline = true
        screen.pivotX = 0f; screen.pivotY = 0f; screen.scaleX = SCALE; screen.scaleY = SCALE
        addView(screen)
        fill()
    }

    private fun fill() {
        val ctx = context
        fun of(kind: Kind, title: String, sub: String = "") = Result(kind, title, sub, apps.getOrNull(kind.ordinal)?.pkg.orEmpty().takeIf { kind == Kind.SHORTCUT }.orEmpty(), score = 50, open = Intent())
        val sample = apps + listOfNotNull(
            of(Kind.CONTACT, "Maria", "+30 210 000 0000").takeIf { Prefs.source(ctx, Kind.CONTACT) },
            of(Kind.MESSAGE, "Maria", "See you at the museum").takeIf { Prefs.source(ctx, Kind.MESSAGE) },
            Result(Kind.SETTING, "Mobile network", "Settings", "com.android.settings", score = 45, open = Intent()).takeIf { Prefs.source(ctx, Kind.SETTING) },
            of(Kind.WEB, "Search the web for “$QUERY”")) +
            (if (ShortcutsSource.available(ctx)) apps.mapIndexed { i, a -> a.copy(kind = Kind.SHORTCUT, title = NAMES[i % NAMES.size], score = 48, key = "sample:$i") } else emptyList()) +
            (if (Prefs.source(ctx, Kind.SEARCH_IN)) InAppsSource.search(ctx, QUERY, 0) else emptyList())
        val size = Prefs.iconSize(ctx); val columns = Tiles.columns(ctx, wide, size); val small = Prefs.smallKinds(ctx)
        val up = Prefs.resultsUp(ctx)
        val views = Searcher.arrange(sample, 2, if (Prefs.bestFirst(ctx)) null else Prefs.resultsOrder(ctx), small, columns * Tiles.LINES).flatMap { s ->
            val found: List<View> = if (s.kind in small || s.kind == Kind.SEARCH_IN) s.results.chunked(columns).map { l ->
                LinearLayout(ctx).also { Tiles.fill(it, l, columns, size, { r -> resultIcon(ctx, r) }, {}, {}) }
            } else s.results.map { r -> LinearLayout(ctx).also { Rows.fill(it, r) } }
            val heading = Rows.heading(ctx).apply { text = s.title }
            if (up) found + heading else listOf(heading) + found
        }
        results.removeAllViews()
        (if (up) views.reversed() else views).forEach { results.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        screen.requestLayout()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Prefs.of(context).registerOnSharedPreferenceChangeListener(changed) }
    override fun onDetachedFromWindow() { Prefs.of(context).unregisterOnSharedPreferenceChangeListener(changed); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) {
        screen.measure(0, 0)
        setMeasuredDimension(MeasureSpec.getSize(w), (high * SCALE).toInt() + px(20))
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val x = ((r - l) - wide * SCALE).toInt() / 2
        screen.layout(x, px(10), x + wide, px(10) + high)
    }

    /** A picture: nothing in it is touched. */
    override fun onInterceptTouchEvent(e: MotionEvent) = true

    private companion object {
        const val SCALE = 0.5f
        const val QUERY = "m"
        val NAMES = listOf("Maria", "New message", "My music", "Map of home", "Mute", "Memo")
    }
}

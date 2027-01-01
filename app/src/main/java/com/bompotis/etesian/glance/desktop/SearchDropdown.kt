package com.bompotis.etesian.glance.desktop

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.Tiles
import com.bompotis.etesian.glance.Ui
import com.bompotis.etesian.glance.resultIcon
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher

/**
 * On a desktop, what the title bar's search finds drops down under it (as in a browser's or a chat app's search):
 * sections of results; a tap opens one. The field keeps the keyboard while it shows.
 */
class SearchDropdown(private val anchor: View, private val hold: (Result) -> Unit, private val pick: (Result) -> Unit) {
    private val ctx = anchor.context
    private val d = ctx.resources.displayMetrics.density
    private fun px(dp: Int) = (dp * d).toInt()
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(6), 0, px(6)) }
    private val popup = PopupWindow(ScrollView(ctx).apply {
        addView(list)
        background = GradientDrawable().apply { setColor(Ui.color(ctx, Ui.SURFACE)); cornerRadius = 12 * d }
        elevation = 12 * d
        contentDescription = "search:dropdown"
    }, px(480), -2, false).apply {
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        elevation = 12 * d
    }
    var first: Result? = null; private set

    fun show(sections: List<Searcher.Section>) {
        list.removeAllViews()
        first = sections.firstNotNullOfOrNull { s -> s.results.firstOrNull { !it.asks } }
        val w = maxOf(anchor.width, px(420))
        sections.filter { it.results.isNotEmpty() }.forEach { s ->
            list.addView(TextView(ctx).apply {
                text = s.title; isAllCaps = true; letterSpacing = 0.08f; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(Ui.color(ctx, Ui.ACCENT)); setPadding(px(16), px(8), px(16), px(2))
            })
            val small = s.kind == Kind.SEARCH_IN || s.kind in Prefs.smallKinds(ctx)
            if (small) Tiles.columns(ctx, w, Prefs.iconSize(ctx)).let { n -> s.results.chunked(n).take(2).forEach { l ->
                list.addView(LinearLayout(ctx).also { Tiles.fill(it, l, n, Prefs.iconSize(ctx), { r -> resultIcon(ctx, r) }, { r -> hide(); pick(r) }, { r -> hide(); hold(r) }) })
            } }
            else s.results.take(5).forEach { r -> list.addView(row(r)) }
        }
        if (list.childCount == 0) { hide(); return }
        popup.width = w
        popup.height = -2
        // as tall as the window lets it be
        val max = (anchor.rootView.height * 0.7f).toInt()
        list.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        if (list.measuredHeight > max) popup.height = max
        if (popup.isShowing) popup.update(anchor, 0, px(4), w, popup.height)
        else if (anchor.windowToken != null) popup.showAsDropDown(anchor, 0, px(4), Gravity.START)
    }

    private fun row(r: Result) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(16), px(8), px(16), px(8))
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        background = ctx.getDrawable(tv.resourceId)
        contentDescription = "result:" + r.title
        addView(TextView(ctx).apply { text = r.title; textSize = 14f; setTextColor(Ui.color(ctx, if (r.asks) Ui.ACCENT else Ui.PRIMARY)); maxLines = if (r.asks) 3 else 1; ellipsize = TextUtils.TruncateAt.END })
        if (r.subtitle.isNotEmpty()) addView(TextView(ctx).apply {
            text = r.subtitle; textSize = 12f; setTextColor(Ui.color(ctx, Ui.SECONDARY)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        setOnClickListener { hide(); pick(r) }
        setOnLongClickListener { hide(); hold(r); true }
        setOnContextClickListener { hide(); hold(r); true }
    }

    fun hide() { if (popup.isShowing) popup.dismiss() }
    val showing get() = popup.isShowing
}

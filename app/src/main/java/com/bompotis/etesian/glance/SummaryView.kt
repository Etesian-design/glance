package com.bompotis.etesian.glance

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.bompotis.etesian.glance.news.Summaries
import com.bompotis.etesian.glance.news.Summary

/**
 * The summary at the top of the news ([Summaries]): on the phone the first row of the list, on a desktop the first of the
 * first news pane ([compact]: the smaller type of a pane). Its points as plain text, never as links: a tap opens the
 * point's story by the link Glance has for it. Under them when it was made and by which agent, which opens
 * their conversation in Messaging; what is going on, or went
 * wrong, is a line of words above them.
 */
@SuppressLint("ViewConstructor")
class SummaryView(private val activity: MainActivity, private val compact: Boolean) : LinearLayout(activity) {
    private val d = resources.displayMetrics.density
    private fun px(dp: Int) = (dp * d).toInt()

    init {
        orientation = VERTICAL
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        show()
    }

    /** As it is now. */
    fun show() {
        removeAllViews()
        val state = Summaries.state
        val last = Summaries.last(activity)
        val trouble = Summaries.trouble(activity)
        val busy = state.step != Summaries.Step.IDLE

        val head = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), if (compact) 0 else px(6), 0, 0) }
        head.addView(text(if (compact) 12f else 13f, Ui.ACCENT, bold = true).apply {
            setText(R.string.summary); isAllCaps = true; letterSpacing = 0.06f
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text(if (compact) 13f else 15f, Ui.ACCENT, bold = true).apply {
            setText(when { busy -> R.string.summary_stop; trouble != null -> R.string.try_again; last != null -> R.string.summarise_again; else -> R.string.summarise })
            gravity = Gravity.CENTER; minHeight = px(if (compact) 40 else 48); setPadding(px(16), 0, px(16), 0)
            background = ripple()
            setOnClickListener { if (busy) activity.stopSummary() else activity.summarise() }
        })
        addView(head)

        val words = when (state.step) {
            Summaries.Step.READING -> if (state.of > 0) activity.getString(R.string.summary_reading, state.done + 1, state.of) else activity.getString(R.string.summary_reading_first)
            Summaries.Step.WRITING -> activity.getString(R.string.summary_writing, state.by)
            Summaries.Step.IDLE -> trouble
        }
        words?.let { addView(text(if (compact) 13f else 14f, Ui.SECONDARY).apply { text = it; setPadding(px(16), px(2), px(16), px(8)) }) }
        if (!busy) Summaries.permit(activity)?.let { r -> addView(permit(r)) }

        last?.points?.forEach { addView(point(it)) }
        last?.let { addView(text(if (compact) 11.5f else 12.5f, Ui.SECONDARY).apply {
            text = made(it); setPadding(px(16), px(8), px(16), px(8))
            if (it.open.isNotEmpty()) {
                setTextColor(Ui.color(activity, Ui.ACCENT)); minHeight = px(if (compact) 36 else 48); gravity = Gravity.CENTER_VERTICAL; background = ripple()
                setOnClickListener { _ -> activity.openConversation(it) }
            }
        }) }
        if (compact) addView(View(activity).apply { setBackgroundColor(Ui.color(activity, Ui.DIVIDER)) },
            LayoutParams(LayoutParams.MATCH_PARENT, maxOf(1, px(1) / 2)).apply { topMargin = px(4); bottomMargin = px(4) })
    }

    private fun point(p: Summary.Point) = LinearLayout(activity).apply {
        orientation = VERTICAL
        setPadding(px(16), px(7), px(16), px(7))
        background = ripple()
        addView(text(if (compact) 14f else 16f, Ui.PRIMARY).apply { text = p.text; setLineSpacing(0f, 1.1f) })
        addView(text(if (compact) 12f else 13f, Ui.SECONDARY).apply {
            text = p.stories.map { it.source.ifEmpty { it.title } }.distinct().joinToString(" · "); setPadding(0, px(3), 0, 0)
        })
        p.stories.firstOrNull()?.let { s -> setOnClickListener { activity.openLink(s.link, s.title) } }
    }

    /** Messaging wants the user's yes first: its icon and words, as the row under a search's results. */
    private fun permit(r: com.bompotis.etesian.glance.search.Result) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(16), px(8), px(16), px(8))
        background = ripple()
        addView(ImageView(activity).apply {
            setImageDrawable(runCatching { activity.packageManager.getApplicationIcon(r.pkg) }.getOrNull())
        }, LayoutParams(px(if (compact) 32 else 40), px(if (compact) 32 else 40)).apply { marginEnd = px(14) })
        addView(text(if (compact) 14f else 16f, Ui.ACCENT).apply { text = r.title }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        setOnClickListener { activity.allowSummary(r) }
    }

    /** "07:02 · News editor"; with the day when it is not today's. An older Messaging has no agents: "07:02 · Claude, claude-sonnet". */
    private fun made(s: Summary): String {
        val day = if (DateUtils.isToday(s.time)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
        return activity.getString(R.string.summary_made, DateUtils.formatDateTime(activity, s.time, DateUtils.FORMAT_SHOW_TIME or day),
            listOf(s.backend, if (s.open.isEmpty()) s.model else "").filter { it.isNotEmpty() }.distinct().joinToString(", "))
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        textSize = size
        setTextColor(Ui.color(activity, color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun ripple(): Drawable? = android.util.TypedValue().let { tv ->
        activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        activity.getDrawable(tv.resourceId)
    }
}

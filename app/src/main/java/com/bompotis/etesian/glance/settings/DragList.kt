package com.bompotis.etesian.glance.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.Ui

/**
 * Settings rows the user puts in order by dragging, as in the launcher's settings: at once by the handle at a row's end,
 * or anywhere on it after a hold. The row follows the finger and the others make way; [moved] hears of the new order once
 * it is let go. A tap is still the row's own. A screen reader has Move up and Move down.
 */
@SuppressLint("ViewConstructor")
class DragList(ctx: Context, private val moved: (keys: List<String>) -> Unit) : LinearLayout(ctx) {
    private val keys = mutableListOf<String>()
    private var dragged: View? = null
    private var ground: Drawable? = null
    private var settling = false
    private var grab = 0f
    private var fingerY = 0f
    private var to = 0
    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    /** How much of the page's top is covered by something that stays there. */
    var covered: () -> Int = { 0 }

    init { orientation = VERTICAL; clipChildren = false }

    @SuppressLint("ClickableViewAccessibility")
    fun add(key: String, title: String, row: LinearLayout) {
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_drag)
            imageTintList = ColorStateList.valueOf(Ui.color(context, Ui.SECONDARY))
            setPadding(px(12), px(12), 0, px(12))
            contentDescription = "move:$title"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) start(row); true }
        }, LayoutParams(px(40), px(48)))
        row.setOnLongClickListener { start(row); true }
        row.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(v, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.move_up, context.getString(R.string.move_up)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.move_down, context.getString(R.string.move_down)))
            }
            override fun performAccessibilityAction(v: View, action: Int, args: Bundle?): Boolean {
                val by = when (action) { R.id.move_up -> -1; R.id.move_down -> 1; else -> return super.performAccessibilityAction(v, action, args) }
                val i = indexOfChild(v)
                return (i + by in 0 until childCount).also { if (it) place(v, i, i + by) }
            }
        }
        keys += key
        addView(row, LayoutParams(-1, -2))
    }

    private fun start(v: View) {
        if (dragged != null || childCount < 2) return
        dragged = v
        ground = v.background
        to = indexOfChild(v)
        grab = localY() - v.top
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        v.setBackgroundColor(Ui.color(context, Ui.SURFACE))
        v.animate().translationZ(px(8).toFloat()).setDuration(120).start()
        parent?.requestDisallowInterceptTouchEvent(true)
        postOnAnimation(scroll)
    }

    /** The finger, in this view: which moves under it as the page scrolls. */
    private fun localY() = fingerY - IntArray(2).also { getLocationOnScreen(it) }[1]

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        fingerY = e.rawY
        if (settling) return true
        if (dragged == null) return super.dispatchTouchEvent(e) || dragged != null
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> follow()
            MotionEvent.ACTION_UP -> { release(e); drop() }
            MotionEvent.ACTION_CANCEL -> { release(e); to = indexOfChild(dragged); drop() }
        }
        return true
    }

    /** The row under the finger is neither tapped nor left looking pressed. */
    private fun release(e: MotionEvent) {
        val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun follow() {
        val v = dragged ?: return
        val from = indexOfChild(v)
        val top = (localY() - grab).coerceIn(0f, (height - v.height).coerceAtLeast(0).toFloat())
        v.translationY = top - v.top
        val now = target((0 until childCount).map { getChildAt(it).top to getChildAt(it).height }, from, top)
        if (now == to) return
        to = now
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for (i in 0 until childCount) if (i != from) {
            val shift = if (i in (from + 1)..to) -v.height else if (i in to until from) v.height else 0
            getChildAt(i).animate().translationY(shift.toFloat()).setDuration(150).start()
        }
    }

    private fun drop() {
        val v = dragged ?: return
        val from = indexOfChild(v)
        val rest = if (to > from) (from + 1..to).sumOf { getChildAt(it).height } else -(to until from).sumOf { getChildAt(it).height }
        settling = true
        v.animate().translationY(rest.toFloat()).translationZ(0f).setDuration(150).withEndAction { place(v, from, to) }.start()
    }

    private fun place(v: View, from: Int, to: Int) {
        stop()
        if (from == to) return
        keys.add(to, keys.removeAt(from))
        removeViewAt(from); addView(v, to)
        moved(keys.toList())
    }

    /** Everything back where the layout has it. */
    private fun stop() {
        removeCallbacks(scroll)
        for (i in 0 until childCount) getChildAt(i).apply { animate().cancel(); translationY = 0f; translationZ = 0f }
        dragged?.background = ground
        dragged = null; settling = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    /** Held near the page's top or bottom edge, the page scrolls on under the row. */
    private val scroll = object : Runnable {
        override fun run() {
            if (dragged == null || settling) return
            val page = generateSequence(parent) { it.parent }.firstOrNull { it is ScrollView } as? ScrollView ?: return
            val top = IntArray(2).also { page.getLocationOnScreen(it) }[1] + covered()
            val by = if (fingerY < top + px(64)) -px(6) else if (fingerY > top - covered() + page.height - px(64)) px(6) else 0
            if (by != 0 && page.canScrollVertically(by)) { page.scrollBy(0, by); follow() }
            postOnAnimation(this)
        }
    }

    companion object {
        /** The place a row dragged from [from] would take with its top at [top]: past a row once over its middle. [rows]: top and height of each. */
        fun target(rows: List<Pair<Int, Int>>, from: Int, top: Float): Int {
            val bottom = top + rows[from].second
            var to = from
            for (i in from + 1 until rows.size) if (bottom > rows[i].first + rows[i].second / 2f) to = i
            for (i in from - 1 downTo 0) if (top < rows[i].first + rows[i].second / 2f) to = i
            return to
        }
    }
}

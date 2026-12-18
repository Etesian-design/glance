package com.bompotis.etesian.glance.ai

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.Selection
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.ArrowKeyMovementMethod
import android.text.style.BulletSpan
import android.text.style.ClickableSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * An answer's markdown as native views in [box]: runs of text blocks in one selectable TextView, each code block in
 * monospace that scrolls sideways. Views are reused by position, so redrawing a streaming answer only changes text.
 */
class MarkdownViews(private val box: LinearLayout, private val style: (TextView) -> Unit, private val codeBg: () -> android.graphics.drawable.Drawable,
                    private val codeColor: Int, private val dp: (Float) -> Int) {

    fun show(text: String) {
        // text blocks between code blocks go together, so selection runs across them
        val pieces = ArrayList<Any>()   // CharSequence or Markdown.Block.Code
        var group = ArrayList<Markdown.Block>()
        for (b in Markdown.parse(text)) {
            if (b is Markdown.Block.Code) { if (group.isNotEmpty()) pieces += spans(group); group = ArrayList(); pieces += b }
            else group += b
        }
        if (group.isNotEmpty() || pieces.isEmpty()) pieces += spans(group)
        pieces.forEachIndexed { i, p ->
            if (p is Markdown.Block.Code) code(i).text = p.text.ifEmpty { " " }
            else prose(i).text = p as CharSequence
        }
        while (box.childCount > pieces.size) box.removeViewAt(box.childCount - 1)
    }

    private fun prose(i: Int): TextView {
        val v = box.getChildAt(i)
        if (v is TextView) return v
        if (v != null) box.removeViewAt(i)
        val t = TextView(box.context).apply { style(this); setTextIsSelectable(true); movementMethod = Links }
        box.addView(t, i, LinearLayout.LayoutParams(-1, -2))
        return t
    }

    private fun code(i: Int): TextView {
        val v = box.getChildAt(i)
        if (v is HorizontalScrollView) return v.getChildAt(0) as TextView
        if (v != null) box.removeViewAt(i)
        val t = TextView(box.context).apply {
            typeface = Typeface.MONOSPACE; textSize = 14f; setTextColor(codeColor); setTextIsSelectable(true)
            setHorizontallyScrolling(true); setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val s = HorizontalScrollView(box.context).apply {
            background = codeBg(); isHorizontalScrollBarEnabled = false; contentDescription = "code"
            addView(t, android.widget.FrameLayout.LayoutParams(-2, -2))
        }
        box.addView(s, i, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f); bottomMargin = dp(6f) })
        return t
    }

    private fun spans(blocks: List<Markdown.Block>): CharSequence {
        val out = SpannableStringBuilder()
        blocks.forEachIndexed { n, b ->
            if (n > 0) out.append(if (b is Markdown.Block.Item && blocks[n - 1] is Markdown.Block.Item) "\n" else "\n\n")
            val start = out.length
            when (b) {
                is Markdown.Block.Heading -> {
                    runs(out, b.runs)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, X)
                    out.setSpan(RelativeSizeSpan(when (b.level) { 1 -> 1.35f; 2 -> 1.2f; 3 -> 1.1f; else -> 1f }), start, out.length, X)
                }
                is Markdown.Block.Paragraph -> runs(out, b.runs)
                is Markdown.Block.Item -> {
                    val indent = dp(8f) + b.depth * dp(18f)
                    if (b.marker == "•") {
                        runs(out, b.runs)
                        out.setSpan(LeadingMarginSpan.Standard(indent), start, out.length, X)
                        out.setSpan(BulletSpan(dp(10f)), start, out.length, X)
                    } else {
                        out.append(b.marker).append(' ')
                        runs(out, b.runs)
                        out.setSpan(LeadingMarginSpan.Standard(indent, indent + dp(20f)), start, out.length, X)
                    }
                }
                is Markdown.Block.Quote -> { runs(out, b.runs); out.setSpan(QuoteSpan(codeColor), start, out.length, X) }
                Markdown.Block.Rule -> out.append("———")
                is Markdown.Block.Code -> {}
            }
        }
        return out
    }

    private fun runs(out: SpannableStringBuilder, runs: List<Markdown.Run>) {
        for (r in runs) {
            val s = out.length
            out.append(r.text)
            val e = out.length
            if (e == s) continue
            if (r.bold && r.italic) out.setSpan(StyleSpan(Typeface.BOLD_ITALIC), s, e, X)
            else if (r.bold) out.setSpan(StyleSpan(Typeface.BOLD), s, e, X)
            else if (r.italic) out.setSpan(StyleSpan(Typeface.ITALIC), s, e, X)
            if (r.strike) out.setSpan(StrikethroughSpan(), s, e, X)
            if (r.code) out.setSpan(TypefaceSpan("monospace"), s, e, X)
            r.link?.let { out.setSpan(Link(it), s, e, X) }
        }
    }

    /** A link the user taps: opened straight away, as their own action (no Allow question, unlike a tool's). */
    class Link(val url: String) : ClickableSpan() {
        override fun onClick(v: View) {
            try { v.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
            catch (_: ActivityNotFoundException) {}
        }
        override fun updateDrawState(ds: TextPaint) { super.updateDrawState(ds); ds.isUnderlineText = true }
    }

    /** Selectable text whose links still open on a tap. */
    object Links : ArrowKeyMovementMethod() {
        override fun onTouchEvent(w: TextView, buffer: Spannable, e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_UP && !w.hasSelection()) {
                val l = w.layout ?: return super.onTouchEvent(w, buffer, e)
                val x = e.x.toInt() - w.totalPaddingLeft + w.scrollX
                val y = e.y.toInt() - w.totalPaddingTop + w.scrollY
                val line = l.getLineForVertical(y)
                if (x <= l.getLineRight(line)) {
                    val off = l.getOffsetForHorizontal(line, x.toFloat())
                    buffer.getSpans(off, off, Link::class.java).firstOrNull()?.let { it.onClick(w); Selection.removeSelection(buffer); return true }
                }
            }
            return super.onTouchEvent(w, buffer, e)
        }
    }

    private companion object { const val X = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE }
}

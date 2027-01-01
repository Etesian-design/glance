package com.bompotis.etesian.glance

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.bompotis.etesian.glance.search.Result

/** Results side by side: an icon each with its name under it, several on a line (small apps and shortcuts, Search in apps). */
object Tiles {
    /** The icon's size (dp), the user's ([Prefs.iconSize]). */
    const val MIN = 20; const val MAX = 64; const val DEFAULT = 44
    /** How many lines of icons a section shows at most. */
    const val LINES = 2

    /** How many icons of [size] go on a line of [width] px: with room between them, and for some of the name. */
    fun columns(width: Int, density: Float, size: Int) = ((width / density - 16) / maxOf(size + 20, 46)).toInt().coerceAtLeast(3)
    fun columns(ctx: Context, width: Int, size: Int) = columns(width, ctx.resources.displayMetrics.density, size)

    /** Fills [line] with [results], [columns] places wide. */
    fun fill(line: LinearLayout, results: List<Result>, columns: Int, size: Int, icon: (Result) -> Drawable, tap: (Result) -> Unit, hold: (Result) -> Unit) {
        val ctx = line.context
        fun px(dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
        line.removeAllViews()
        line.orientation = LinearLayout.HORIZONTAL
        line.gravity = Gravity.TOP
        line.background = null; line.contentDescription = null
        line.setOnClickListener(null); line.isClickable = false
        line.setOnLongClickListener(null); line.isLongClickable = false
        line.setPadding(px(8), px(4), px(8), px(4))
        line.weightSum = columns.toFloat()
        results.forEach { r ->
            line.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                (if (size < 36) 4 else 6).let { setPadding(px(2), px(it), px(2), px(it)) }
                addView(ImageView(ctx).apply { setImageDrawable(icon(r)) }, LinearLayout.LayoutParams(px(size), px(size)))
                addView(TextView(ctx).apply {
                    text = r.title; textSize = if (size < 36) 10f else 11.5f; gravity = Gravity.CENTER_HORIZONTAL
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setTextColor(Ui.color(ctx, Ui.PRIMARY)); setPadding(0, px(4), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                contentDescription = "result:${r.kind.name.lowercase()}:${r.title}"
                setOnClickListener { tap(r) }
                setOnLongClickListener { hold(r); true }
                setOnContextClickListener { hold(r); true }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }
}

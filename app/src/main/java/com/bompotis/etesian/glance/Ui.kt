package com.bompotis.etesian.glance

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils

/** Glance's colours (values / values-night) and shapes. */
object Ui {
    val BACKGROUND = R.color.background
    val SURFACE = R.color.surface
    val PRIMARY = R.color.text_primary
    val SECONDARY = R.color.text_secondary
    val ACCENT = R.color.accent
    val DIVIDER = R.color.divider

    fun color(ctx: Context, id: Int) = ctx.getColor(id)

    /** The Etesian text field: squircle-half ends (never a pill), dark with a thin rim, the rim blue while typing. */
    fun field(ctx: Context): android.graphics.drawable.Drawable {
        val d = ctx.resources.displayMetrics.density
        val fill = color(ctx, R.color.field)
        fun of(rim: Int) = com.bompotis.etesian.glance.settings.FieldDrawable(fill, rim, d)
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), of(color(ctx, ACCENT)))
            addState(intArrayOf(), of(color(ctx, R.color.field_rim)))
        }
    }

    fun rounded(ctx: Context, colorId: Int, radiusDp: Float) = GradientDrawable().apply {
        cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        setColor(color(ctx, colorId))
    }

    /** "5 min", "3 h", "Yesterday"... */
    fun ago(time: Long, now: Long = System.currentTimeMillis()): String {
        if (time <= 0) return ""
        val m = (now - time) / 60_000
        return when {
            m < 1 -> "Now"
            m < 60 -> "$m min"
            m < 24 * 60 -> "${m / 60} h"
            else -> DateUtils.getRelativeTimeSpanString(time, now, DateUtils.DAY_IN_MILLIS).toString()
        }
    }

    /** A bottom bar action. */
    class Action(val id: String, val icon: Int, val label: String, val enabled: Boolean = true)

    /**
     * The page's own toolbar, on phones without Etesian's. Where Android's gestures are on, the strip with their line
     * under it is left black, so the bar ends over the line; with navigation buttons nothing changes.
     */
    class Bar(private val activity: android.app.Activity, private val face: android.graphics.drawable.Drawable) : android.widget.LinearLayout(activity) {
        private val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        private var before: Int? = null

        init { background = face }

        /** True when only the gesture line is under the bar: navigation buttons take taps, the line does not. */
        fun overLine(insets: android.view.WindowInsets): Boolean =
            insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom > 0 &&
                insets.getInsets(android.view.WindowInsets.Type.tappableElement()).bottom == 0

        /** Keeps the buttons [px] over the window's lower edge. */
        fun lift(px: Int, insets: android.view.WindowInsets) {
            val line = overLine(insets)
            background = if (!line) face else android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(0xFF000000.toInt()), face)).apply { setLayerInsetBottom(1, px) }
            setPadding(0, 0, 0, px)
            // A white line on the black strip; back to the page's own when navigation buttons are switched on meanwhile.
            val system = activity.window.insetsController ?: return
            val own = before ?: (system.systemBarsAppearance and light).also { before = it }
            system.setSystemBarsAppearance(if (line) 0 else own, light)
        }
    }

    /** Pads [root] for the system's bars and the keyboard; a [Bar] in it goes down over the gesture line itself. */
    fun fit(root: android.widget.LinearLayout, insets: android.view.WindowInsets, types: Int) {
        val b = insets.getInsets(types)
        val bar = (0 until root.childCount).firstNotNullOfOrNull { root.getChildAt(it) as? Bar }
        val line = bar?.overLine(insets) == true
        root.setPadding(b.left, b.top, b.right, if (line) 0 else b.bottom)
        bar?.lift(if (line) b.bottom else 0, insets)
    }

    /**
     * The page's actions on the Etesian (N9) bottom bar, Back at its far left, as every Etesian app does (no buttons
     * on top). Off the ROM, or with the bar off, the page draws the same bar itself: returned, else null.
     */
    fun toolbar(activity: android.app.Activity, root: android.widget.LinearLayout?, back: Boolean, actions: List<Action>,
                onTap: (String) -> Unit): android.view.View? {
        if (com.bompotis.etesian.toolbar.EtesianToolbar.isAvailable(activity)) {
            com.bompotis.etesian.toolbar.EtesianToolbar.of(activity).setBack(back)
                .setItems(actions.map { com.bompotis.etesian.toolbar.EtesianToolbar.Item.action(it.id, it.icon, it.label).setEnabled(it.enabled) }) { onTap(it) }
            return null
        }
        if (root == null) return null
        activity.window.setDecorFitsSystemWindows(false) // as from Android 15 on: the strip under the bar is the page's
        val d = activity.resources.displayMetrics.density
        val bar = Bar(activity, android.graphics.drawable.ColorDrawable(color(activity, SURFACE)))
        val all = (if (back) listOf(Action("back", R.drawable.ic_back_bar, activity.getString(R.string.back))) else emptyList()) + actions
        for (a in all) bar.addView(android.widget.ImageView(activity).apply {
            setImageResource(a.icon)
            imageTintList = android.content.res.ColorStateList.valueOf(color(activity, PRIMARY))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = a.label
            isEnabled = a.enabled; alpha = if (a.enabled) 1f else 0.4f
            setPadding(0, (14 * d).toInt(), 0, (14 * d).toInt())
            setOnClickListener { if (a.id == "back") @Suppress("DEPRECATION") activity.onBackPressed() else onTap(a.id) }
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(bar, android.widget.LinearLayout.LayoutParams(-1, -2))
        return bar
    }
}

package com.bompotis.etesian.glance.settings

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.Ui

/**
 * Glance's settings, drawn the Etesian (N9) way as the launcher's own pages are (audit 2026-12-03): a 35sp light page
 * title over a hairline, small bold accent section headers, 70dp rows with a bold 22sp title and a 16sp grey summary,
 * a chevron on rows that open a page, the N9 switch, the N9 selection sheet. No Android preference screens or dialogs.
 * Colours are Glance's own (light pages by day, black at night).
 */
object Kit {
    val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val BOLD: Typeface = Typeface.DEFAULT_BOLD
    val PLAIN: Typeface = Typeface.DEFAULT

    private fun Context.px(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun Context.c(id: Int) = Ui.color(this, id)

    fun title(ctx: Context, text: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(ctx).apply {
            this.text = text; textSize = 35f; typeface = LIGHT; setTextColor(ctx.c(Ui.PRIMARY))
            setPadding(ctx.px(16f), ctx.px(16f), ctx.px(16f), ctx.px(10f))
            contentDescription = "page:$text"
        })
        addView(View(ctx).apply { setBackgroundColor(ctx.c(Ui.DIVIDER)) },
            LinearLayout.LayoutParams(-1, ctx.px(1f).coerceAtLeast(1)).apply { marginStart = ctx.px(16f); marginEnd = ctx.px(16f) })
    }

    fun header(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text; textSize = 14f; typeface = BOLD; setTextColor(ctx.c(Ui.ACCENT))
        setPadding(ctx.px(16f), ctx.px(22f), ctx.px(16f), ctx.px(6f))
    }

    fun note(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text; textSize = 16f; typeface = PLAIN; setTextColor(ctx.c(Ui.SECONDARY))
        setPadding(ctx.px(16f), ctx.px(8f), ctx.px(16f), ctx.px(8f))
    }

    private fun texts(ctx: Context, title: String, summary: String?, color: Int? = null) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(ctx).apply {
            text = title; textSize = 22f; typeface = BOLD; setTextColor(color ?: ctx.c(Ui.PRIMARY)); tag = "title"
        })
        if (!summary.isNullOrEmpty()) addView(TextView(ctx).apply {
            text = summary; textSize = 16f; typeface = PLAIN; setTextColor(ctx.c(Ui.SECONDARY)); tag = "summary"
        })
    }

    private fun base(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.px(70f)
        setPadding(ctx.px(16f), ctx.px(8f), ctx.px(16f), ctx.px(8f))
        background = RippleDrawable(ColorStateList.valueOf(0x22808080), null, ColorDrawable(ctx.c(Ui.BACKGROUND)))
    }

    /** A row that opens a page (a chevron at its end) or does something when tapped (no chevron). */
    fun row(ctx: Context, title: String, summary: String? = null, chevron: Boolean = true, color: Int? = null,
            onTap: () -> Unit): LinearLayout = base(ctx).apply {
        contentDescription = title
        addView(texts(ctx, title, summary, color), LinearLayout.LayoutParams(0, -2, 1f))
        if (chevron) addView(chevron(ctx))
        setOnClickListener { onTap() }
    }

    fun chevron(ctx: Context) = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(ctx.c(Ui.SECONDARY))
    }

    /** A row with the N9 switch: the whole row toggles it. */
    fun switch(ctx: Context, title: String, summary: String?, on: Boolean, enabled: Boolean = true,
               changed: (Boolean) -> Unit): LinearLayout = base(ctx).apply {
        val sw = SwitchCompat(ctx).apply {
            isChecked = on; isClickable = false; isFocusable = false; background = null
            setThumbResource(R.drawable.n9_switch_thumb); setTrackResource(R.drawable.n9_switch_track)
            thumbTintList = null; trackTintList = null; showText = false
            contentDescription = "switch:$title"
        }
        contentDescription = title
        addView(texts(ctx, title, summary), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ctx.px(12f) })
        addView(sw)
        isEnabled = enabled; alpha = if (enabled) 1f else 0.45f
        setOnClickListener { sw.isChecked = !sw.isChecked; changed(sw.isChecked) }
    }

    /** A slider, [min] to [max]: [changed] follows the finger. */
    fun slider(ctx: Context, title: String, summary: String?, min: Int, max: Int, now: Int, changed: (Int) -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.px(16f), ctx.px(8f), ctx.px(16f), ctx.px(8f))
        addView(texts(ctx, title, summary))
        addView(android.widget.SeekBar(ctx).apply {
            this.min = min; this.max = max; progress = now
            contentDescription = "slider:$title"
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: android.widget.SeekBar, v: Int, user: Boolean) { if (user) changed(v) }
                override fun onStartTrackingTouch(b: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(b: android.widget.SeekBar) {}
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(6f) })
    }

    /** A setting picked from a list: the choice under the title; the N9 selection sheet picks it. */
    fun choice(ctx: Context, title: String, labels: List<String>, selected: Int, picked: (Int) -> Unit): LinearLayout =
        row(ctx, title, labels.getOrNull(selected), chevron = false) {
            Sheet.choose(ctx, title, labels, selected) { picked(it) }
        }

    /** A row for something followed or ticked: a tick at the end when [on]. */
    fun tick(ctx: Context, title: String, summary: String?, on: Boolean, lead: View? = null, onTap: () -> Unit): LinearLayout = base(ctx).apply {
        contentDescription = (if (on) "on:" else "off:") + title
        lead?.let { addView(it) }
        addView(texts(ctx, title, summary, if (on) ctx.c(Ui.ACCENT) else null), LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(ctx).apply {
            text = "✓"; textSize = 24f; typeface = BOLD; setTextColor(ctx.c(Ui.ACCENT))
            visibility = if (on) View.VISIBLE else View.INVISIBLE
        })
        setOnClickListener { onTap() }
    }

    /** What stands before a followed thing's name: its badge, else its flag, else its ball; a fixed width, so names line up. */
    fun badge(ctx: Context, image: String, flag: String, ball: String, sizeDp: Float = 34f): View = FrameLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(ctx.px(sizeDp), ctx.px(sizeDp)).apply { marginEnd = ctx.px(14f) }
        val sign = flag.ifEmpty { ball }
        if (sign.isNotEmpty() && ' ' !in sign && image.isEmpty()) addView(TextView(ctx).apply { text = sign; textSize = sizeDp * 0.72f; gravity = Gravity.CENTER; includeFontPadding = false }, FrameLayout.LayoutParams(-1, -1))
        if (image.isNotEmpty()) addView(ImageView(ctx).also { Images.load(image, it) }, FrameLayout.LayoutParams(-1, -1))
    }

    /** A segmented control as the launcher's: squircle ends, the picked part flat blue. */
    fun segmented(ctx: Context, labels: List<String>, selected: Int, picked: (Int) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val shape = FieldDrawable(intArrayOf(ctx.getColor(R.color.seg_line)), 0, d, shade = false)
        return boxed(ctx, LinearLayout(ctx).apply {
            background = shape
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { shape.setBounds(0, 0, v.width, v.height); shape.getOutline(o) }
            }
            clipToOutline = true
            labels.forEachIndexed { i, l ->
                addView(TextView(ctx).apply {
                    text = l; gravity = Gravity.CENTER; setTextColor(if (i == selected) 0xFFFFFFFF.toInt() else ctx.getColor(R.color.seg_text)); textSize = 14f; typeface = BOLD; contentDescription = "range:$l"
                    isSelected = i == selected
                    background = if (i == selected) ColorDrawable(0xFF268CE1.toInt()) else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(ctx.getColor(R.color.seg_top), ctx.getColor(R.color.seg_bottom)))
                    setOnClickListener { if (i != selected) picked(i) }
                }, LinearLayout.LayoutParams(0, ctx.px(36f), 1f).apply { if (i > 0) marginStart = 1 })
            }
        })
    }

    /** A small squircle icon button, for a row's own actions (move, remove). */
    fun iconButton(ctx: Context, icon: Int, label: String, onTap: () -> Unit) = ImageView(ctx).apply {
        setImageResource(icon); contentDescription = label
        imageTintList = ColorStateList.valueOf(ctx.c(Ui.PRIMARY))
        scaleType = ImageView.ScaleType.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x33808080), com.bompotis.etesian.controls.EtesianControls.shape(ctx.c(Ui.BACKGROUND)), null)
        layoutParams = LinearLayout.LayoutParams(ctx.px(44f), ctx.px(44f)).apply { marginStart = ctx.px(4f) }
        setOnClickListener { onTap() }
    }

    /** A row with its own buttons at the end (a followed card: up, down, remove). */
    fun actionsRow(ctx: Context, title: String, summary: String?, buttons: List<View>, lead: View? = null): LinearLayout = base(ctx).apply {
        lead?.let { addView(it) }
        contentDescription = title; isClickable = false; background = null
        addView(texts(ctx, title, summary), LinearLayout.LayoutParams(0, -2, 1f))
        buttons.forEach { addView(it) }
    }

    /** The Etesian text field: squircle-half ends, a blue rim and cursor while typing, an x that clears it; [changed] on each edit, [done] on the keyboard's action. */
    fun field(ctx: Context, hint: String, text: String = "", done: ((String) -> Unit)? = null,
              changed: ((String) -> Unit)? = null): EditText = EditText(ctx).apply {
        this.hint = hint; setText(text); isSingleLine = true; textSize = 18f
        setTextColor(ctx.c(Ui.PRIMARY)); setHintTextColor(ctx.c(Ui.SECONDARY))
        background = Ui.field(ctx); setPadding(ctx.px(18f), 0, ctx.px(8f), 0)
        minHeight = ctx.px(48f); height = ctx.px(48f); gravity = Gravity.CENTER_VERTICAL; typeface = PLAIN
        textCursorDrawable = GradientDrawable().apply { setColor(ctx.c(Ui.ACCENT)); setSize(ctx.px(2f), 0) }
        highlightColor = (ctx.c(Ui.ACCENT) and 0xFFFFFF) or 0x55000000
        setTextSelectHandle(textSelectHandle!!.mutate().apply { setTint(ctx.c(Ui.ACCENT)) })
        val clear = ctx.getDrawable(R.drawable.ic_remove)!!.mutate().apply { setTint(ctx.c(Ui.SECONDARY)) }
        fun mark() = setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, if (this.text.isEmpty()) null else clear, null)
        mark()
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { mark() }
        })
        setOnTouchListener { v, e ->
            if (e.action == android.view.MotionEvent.ACTION_UP && this.text.isNotEmpty() && e.x > v.width - ctx.px(44f)) { this.text.clear(); true } else false
        }
        contentDescription = "field:$hint"
        imeOptions = EditorInfo.IME_ACTION_DONE
        setOnEditorActionListener { v, _, _ -> done?.invoke(v.text.toString().trim()); done != null }
        if (changed != null) addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { changed(s.toString().trim()) }
        })
    }

    /** A field with margins, as a page element. */
    fun boxed(ctx: Context, v: View): View = FrameLayout(ctx).apply {
        setPadding(ctx.px(16f), ctx.px(12f), ctx.px(16f), ctx.px(8f)); addView(v, FrameLayout.LayoutParams(-1, -2))
    }

    /** The N9 filled button (grey pill, bold), for a page's main action. */
    fun button(ctx: Context, text: String, onTap: () -> Unit): View = FrameLayout(ctx).apply {
        setPadding(ctx.px(16f), ctx.px(10f), ctx.px(16f), ctx.px(10f))
        addView(TextView(ctx).apply {
            this.text = text; textSize = 18f; typeface = BOLD; gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt()); contentDescription = text
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                FieldDrawable(ctx.c(Ui.ACCENT), 0, ctx.resources.displayMetrics.density), null)
            minHeight = ctx.px(52f)
            setOnClickListener { onTap() }
        }, FrameLayout.LayoutParams(-1, -2))
    }

    fun line(ctx: Context) = View(ctx).apply { setBackgroundColor(ctx.c(Ui.DIVIDER)) }

    /**
     * The N9 selection sheet (as the launcher's): a light panel at the bottom with bold rows, the current choice in the
     * accent colour with a tick; tapping a row closes it. [choose] picks one, [menu] runs an action.
     */
    object Sheet {
        private const val PANEL = 0xFFF4F3F6.toInt()
        private const val TEXT = 0xFF1A1A1A.toInt()
        private const val SUB = 0xFF6E6E6E.toInt()
        private const val LINE = 0xFFD6D5D9.toInt()
        private const val PICKED = 0xFF1C6FC0.toInt()
        private const val PICKED_BG = 0xFFE3EEF9.toInt()

        fun choose(ctx: Context, title: String?, labels: List<String>, selected: Int, subs: List<String?>? = null,
                   done: (Int) -> Unit): Dialog = sheet(ctx, title, labels.size) { d, i, row, t, s, tick ->
            val on = i == selected
            t.text = labels[i]; t.setTextColor(if (on) PICKED else TEXT)
            subs?.getOrNull(i)?.let { s.text = it; s.visibility = View.VISIBLE }
            tick.visibility = if (on) View.VISIBLE else View.INVISIBLE
            row.isSelected = on
            row.background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, ColorDrawable(if (on) PICKED_BG else 0xFFFFFFFF.toInt()))
            row.contentDescription = "sheet:${labels[i]}"
            row.setOnClickListener { d.dismiss(); if (!on) done(i) }
        }

        class Item(val title: String, val sub: String? = null, val run: () -> Unit)

        fun menu(ctx: Context, title: String?, items: List<Item>): Dialog = sheet(ctx, title, items.size) { d, i, row, t, s, _ ->
            items[i].sub?.let { s.text = it; s.visibility = View.VISIBLE }
            t.text = items[i].title; row.contentDescription = "sheet:${items[i].title}"
            row.setOnClickListener { d.dismiss(); items[i].run() }
        }

        private fun sheet(ctx: Context, title: String?, n: Int,
                          bind: (Dialog, Int, LinearLayout, TextView, TextView, TextView) -> Unit): Dialog {
            val d = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar)
            val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val panel = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; isClickable = true; clipToOutline = true
                background = GradientDrawable().apply { setColor(PANEL); cornerRadius = ctx.px(8f).toFloat(); setStroke(ctx.px(1f), LINE) }
                contentDescription = "Selection sheet"
            }
            title?.let {
                panel.addView(TextView(ctx).apply {
                    text = it; setTextColor(SUB); textSize = 15f; setPadding(ctx.px(16f), ctx.px(14f), ctx.px(16f), ctx.px(6f))
                })
                panel.addView(View(ctx).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, ctx.px(1f)))
            }
            val maxH = (ctx.resources.displayMetrics.heightPixels * 0.72f).toInt()
            val scroll = object : ScrollView(ctx) {
                override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
            }.apply { addView(rows) }
            panel.addView(scroll)
            for (i in 0 until n) {
                if (i > 0) rows.addView(View(ctx).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, ctx.px(1f)))
                val t = TextView(ctx).apply { setTextColor(TEXT); textSize = 23f; typeface = BOLD }
                val s = TextView(ctx).apply { setTextColor(0xFF777777.toInt()); textSize = 17f; visibility = View.GONE }
                val tick = TextView(ctx).apply { text = "✓"; textSize = 24f; setTextColor(PICKED); typeface = BOLD; visibility = View.INVISIBLE }
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = ctx.px(72f); setPadding(ctx.px(22f), ctx.px(8f), ctx.px(22f), ctx.px(8f))
                    background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, ColorDrawable(0xFFFFFFFF.toInt()))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(t); addView(s) },
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(tick)
                }
                bind(d, i, row, t, s, tick)
                rows.addView(row)
            }
            val root = FrameLayout(ctx).apply {
                setBackgroundColor(0x73000000); setOnClickListener { d.dismiss() }
                addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(ctx.px(15f), 0, ctx.px(15f), ctx.px(15f)) })
                setOnApplyWindowInsetsListener { v, ins ->
                    val b = ins.getInsets(android.view.WindowInsets.Type.systemBars()); v.setPadding(b.left, b.top, b.right, b.bottom); ins
                }
            }
            d.setContentView(root)
            d.window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            }
            d.show()
            rows.post { (0 until rows.childCount).map { rows.getChildAt(it) }.firstOrNull { it.isSelected }?.let { scroll.scrollTo(0, it.top - ctx.px(72f)) } }
            return d
        }
    }
}

package com.bompotis.etesian.glance.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import com.bompotis.etesian.glance.Ui

/** A price's line over time, green if it rose and red if it fell; a finger on it reads each point ([picked], null when lifted). */
@SuppressLint("ViewConstructor")
class Chart(ctx: Context, private val points: List<Pair<Long, Double>>, private val picked: (Pair<Long, Double>?) -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val up = points.size < 2 || points.last().second >= points.first().second
    private val color = if (up) GREEN else RED
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; strokeJoin = Paint.Join.ROUND; this.color = this@Chart.color }
    private val fill = Paint()
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Ui.color(ctx, Ui.SECONDARY); strokeWidth = d }
    private val path = Path(); private val area = Path()
    private var at = -1
    private val lo = points.minOfOrNull { it.second } ?: 0.0
    private val hi = points.maxOfOrNull { it.second } ?: 1.0

    init { contentDescription = "chart:${points.size}" }

    private fun x(i: Int) = if (points.size < 2) width / 2f else i * width.toFloat() / (points.size - 1)
    private fun y(v: Double) = if (hi == lo) height / 2f else (height - 10 * d) - ((v - lo) / (hi - lo)).toFloat() * (height - 20 * d)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        path.reset(); area.reset()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(i), y(p.second)) else path.lineTo(x(i), y(p.second)) }
        area.addPath(path); area.lineTo(w.toFloat(), h.toFloat()); area.lineTo(0f, h.toFloat()); area.close()
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), (color and 0xFFFFFF) or 0x55000000, color and 0xFFFFFF, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawPath(area, fill); c.drawPath(path, line)
        if (at in points.indices) {
            c.drawLine(x(at), 0f, x(at), height.toFloat(), mark)
            c.drawCircle(x(at), y(points[at].second), 5 * d, Paint(line).apply { style = Paint.Style.FILL })
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (points.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                at = Math.round(e.x / width * (points.size - 1)).coerceIn(points.indices); picked(points[at])
            }
            else -> { at = -1; picked(null) }
        }
        invalidate(); return true
    }

    companion object { const val GREEN = 0xFF3FB950.toInt(); const val RED = 0xFFFF5A4F.toInt() }
}

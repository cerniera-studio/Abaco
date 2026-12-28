package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha
import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the pair was worth before. Five figures, the rate a day, a week, a month, six months and a
 * year ago with the change since, all in view at once; the chosen one is drawn as a line above
 * them. Run a finger along the line to read any day, under the same champagne hairline as the
 * slide rule.
 */
@SuppressLint("ViewConstructor")
class HistoryPanel(ctx: Context, private val from: String, private val to: String, private val short: Boolean, private val snug: Boolean, dated: String,
                   private var period: Period, private val chosen: (Period) -> Unit, private val retry: () -> Unit) : LinearLayout(ctx) {

    private val head = ctx.text("", 13f, Kit.MUTED, 400).apply { isSingleLine = true }
    private val line = HistoryLine(ctx) { p -> touched(p) }
    private val cells = Period.values().map { Cell(it) }
    private var series: Series? = null
    /** How much of [from] the rates are quoted for: 1, or enough to read easily. */
    private var per = 1L
    private val unit get() = "${Fmt.group(per.toString())} $from"

    private inner class Cell(val p: Period) : LinearLayout(context) {
        val name: TextView = context.text(if (short && p == Period.HALF) "6 mths" else p.label, 12f, Kit.MUTED, 500)
        val value: TextView = context.text("—", 15f, Kit.INK, 450)
        val move: TextView = context.text("", 12f, Kit.MUTED, 400)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = context.px(48)
            setPadding(context.px(3), context.px(if (short) 3 else 7), context.px(3), context.px(if (short) 3 else 7))
            // One line by maxLines: a single-line view scrolls sideways, and never shrinks to fit
            listOf(name, value, move).forEach { v -> v.gravity = Gravity.CENTER; v.maxLines = 1; v.setLineSpacing(0f, 1f) }
            // The turned cover is short: the change sits beside the period, not beneath the rate
            if (short) {
                // Period and change share a line, centred together; in a cell too narrow for both at
                // full size (a small phone turned), the change steps down in size until it fits whole
                addView(object : LinearLayout(context) {
                    override fun onMeasure(w: Int, h: Int) {
                        super.onMeasure(w, h)
                        val room = MeasureSpec.getSize(w) - paddingLeft - paddingRight
                        fun over() = name.paint.measureText(name.text.toString()) + move.paint.measureText(move.text.toString()) + context.px(if (snug) 3 else 5) > room
                        var guard = 0
                        while (over() && move.textSize > context.resources.displayMetrics.scaledDensity * 8f && guard++ < 12) {
                            move.setTextSize(TypedValue.COMPLEX_UNIT_PX, move.textSize * 0.9f)
                            super.onMeasure(w, h)
                        }
                        // Still too narrow: the period in the trader's shorthand (1D, 1W, 1M, 6M, 1Y)
                        if (over() && name.text != p.code) { name.text = p.code; super.onMeasure(w, h) }
                    }
                }.apply {
                    orientation = HORIZONTAL; gravity = Gravity.CENTER
                    addView(name, LayoutParams(-2, -2)); addView(move, LayoutParams(-2, -2).apply { marginStart = context.px(if (snug) 3 else 5) })
                }, LayoutParams(-1, -2))
                addView(value, LayoutParams(-1, context.lineDp(22)))
            } else {
                // Each line's height grows with the phone's text size, so nothing is cut
                addView(name, LayoutParams(-1, context.lineDp(16))); addView(value, LayoutParams(-1, context.lineDp(20))); addView(move, LayoutParams(-1, -2))
            }
            value.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, TypedValue.COMPLEX_UNIT_SP)
            if (!short) name.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, TypedValue.COMPLEX_UNIT_SP) else { name.textSize = if (snug) 10f else 11.5f; move.textSize = if (snug) 10f else 11.5f }
            isClickable = true
            setOnClickListener {
                if (series?.start(p) == null) return@setOnClickListener
                Touch.choose()
                period = p; chosen(p); paint(animate = true)
            }
            pressable()
        }
    }

    init {
        orientation = VERTICAL
        head.setPadding(context.px(4), 0, context.px(4), 0)
        head.ellipsize = android.text.TextUtils.TruncateAt.END
        // The date of the rates shares the line where height is scarce
        if (short) addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(head, LayoutParams(0, -1, 1f))
            addView(context.text(dated, 12f, Kit.MUTED).apply { isSingleLine = true; setPadding(context.px(8), 0, context.px(4), 0) }, LayoutParams(-2, -1))
        }, LayoutParams(-1, -2))
        else addView(head, LayoutParams(-1, -2))
        head.gravity = Gravity.CENTER_VERTICAL
        head.minimumHeight = context.lineDp(18)
        line.minimumHeight = context.px(if (short) 36 else if (snug) 44 else 78)
        addView(line, LayoutParams(-1, 0, 1f).apply { topMargin = context.px(2); bottomMargin = context.px(4) })
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        cells.forEachIndexed { i, c -> row.addView(c, LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = context.px(4) }) }
        addView(row, LayoutParams(-1, -2))
        waiting()
    }

    /** Only the figures: the line gives way where a phone is too short for both. */
    private var figures = false
    fun figuresOnly() { figures = true; line.visibility = GONE }

    fun waiting() { head.text = "Fetching the past year…"; head.setTextColor(Kit.MUTED); head.setOnClickListener(null); head.isClickable = false; head.minimumHeight = context.lineDp(18) }

    fun failed() {
        if (series != null) return
        head.text = "The past year needs a connection. Try again"
        head.setTextColor(Kit.CHAMPAGNE)
        // A line that can be tapped is a full 48 dp to tap
        head.minimumHeight = context.px(48)
        head.setOnClickListener { Touch.choose(); waiting(); retry() }
    }

    fun show(s: Series) {
        series = s
        per = s.latest?.let { Quote.per(it.value) } ?: 1L
        head.setOnClickListener(null); head.isClickable = false; head.minimumHeight = context.lineDp(18)
        // Figures alone: once they're in, the heading's low and high give way too (the figures say it)
        if (figures) head.visibility = GONE
        cells.forEach { c ->
            val a = s.start(c.p)
            c.value.text = a?.let { quoted(it.value) } ?: "—"
            c.move.text = s.change(c.p)?.let { percent(it) } ?: ""
            c.contentDescription = if (a == null) "${c.p.words}: no record" else
                "${c.p.words}. On ${day(a)}, $unit was ${quoted(a.value)} $to. Change since, ${percent(s.change(c.p) ?: 0.0)}"
        }
        // A young currency may not have a year behind it: fall back to the longest it has
        if (s.start(period) == null) Period.values().lastOrNull { s.start(it) != null }?.let { period = it }
        paint(animate = false)
    }

    private fun paint(animate: Boolean) {
        val s = series ?: return
        cells.forEach { c ->
            val on = c.p == period && s.start(c.p) != null
            c.isSelected = on
            c.background = if (on) rounded(Kit.RAISED, context.px(14).toFloat(), Kit.HAIRLINE, context.px(1)) else null
            c.name.setTextColor(if (on) Kit.CHAMPAGNE else Kit.MUTED)
        }
        line.show(s.over(period), animate)
        rest()
    }

    /** At rest: the period, and the lowest and highest it reached. */
    private fun rest() {
        val over = series?.over(period).orEmpty()
        head.setTextColor(Kit.MUTED)
        if (over.isEmpty()) { head.text = "No earlier rates for this pair"; return }
        head.text = "${period.words} · low ${quoted(over.minOf { it.value })}, high ${quoted(over.maxOf { it.value })}" + if (per > 1) " for $unit" else ""
        line.contentDescription = "${head.text}. Drag along it to read a day"
    }

    private fun touched(p: Point?) {
        if (p == null) { rest(); return }
        head.setTextColor(Kit.INK)
        head.text = "${day(p)} · $unit = ${quoted(p.value)} $to"
    }

    private fun quoted(v: Double) = rate(v * per)

    companion object {
        private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
        fun day(p: Point): String = p.date.format(DAY)
        fun rate(v: Double): String = Fmt.rate(BigDecimal(v))
        fun percent(v: Double): String {
            val r = (v * 100).roundToInt() / 100.0
            return if (r == 0.0) "0.00%" else (if (r > 0) "+" else "−") + String.format(Locale.UK, "%,.2f%%", abs(r))
        }
    }
}

/** The line itself: the past in ivory, where it started as a fine dashed level, now in champagne. */
@SuppressLint("ViewConstructor")
private class HistoryLine(ctx: Context, private val touched: (Point?) -> Unit) : View(ctx) {
    private var pts: List<Point> = emptyList()
    private var shape = FloatArray(N) { 0.5f }
    private var old = shape
    private var t = 1f
    private var anim: ValueAnimator? = null
    private var at = -1
    private var downX = 0f; private var downY = 0f; private var claimed = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.px(1.8f).toFloat(); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val level = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.px(1).toFloat(); pathEffect = DashPathEffect(floatArrayOf(ctx.px(2).toFloat(), ctx.px(5).toFloat()), 0f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path(); private val under = Path()

    private val side get() = context.px(8).toFloat()
    private val pad get() = context.px(7).toFloat()

    fun show(p: List<Point>, animate: Boolean) {
        anim?.cancel()
        old = FloatArray(N) { mix(it) }
        pts = p; at = -1
        shape = sample()
        if (animate && isLaidOut) {
            t = 0f
            // One line bends into the next, rather than being swapped for it
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Kit.GLIDE; interpolator = Kit.ease
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        } else t = 1f
        invalidate()
    }

    private fun mix(i: Int) = old[i] + (shape[i] - old[i]) * t

    private fun first() = pts.first().date.toEpochDay()
    private fun days() = (pts.last().date.toEpochDay() - first()).coerceAtLeast(1)
    private fun u(i: Int) = (pts[i].date.toEpochDay() - first()).toFloat() / days()
    private fun v(i: Int): Float {
        val lo = pts.minOf { it.value }; val hi = pts.maxOf { it.value }
        return if (hi - lo <= abs(hi) * 1e-9) 0.5f else ((pts[i].value - lo) / (hi - lo)).toFloat()
    }

    private fun sample(): FloatArray {
        if (pts.size < 2) return FloatArray(N) { 0.5f }
        val us = FloatArray(pts.size) { u(it) }
        val lo = pts.minOf { it.value }; val span = (pts.maxOf { it.value } - lo)
        val vs = FloatArray(pts.size) { if (span <= abs(lo) * 1e-9) 0.5f else ((pts[it].value - lo) / span).toFloat() }
        var k = 0
        return FloatArray(N) { i ->
            val x = i / (N - 1f)
            while (k < us.size - 2 && us[k + 1] < x) k++
            val f = ((x - us[k]) / (us[k + 1] - us[k]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            vs[k] + (vs[k + 1] - vs[k]) * f
        }
    }

    private fun px(u: Float) = side + u * (width - side * 2)
    private fun py(v: Float) = height - pad - v * (height - pad * 2)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), withAlpha(Kit.CHAMPAGNE, 0.16f), withAlpha(Kit.CHAMPAGNE, 0f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        level.color = withAlpha(Kit.MUTED, 0.6f)
        if (pts.size < 2) { c.drawLine(side, height / 2f, width - side, height / 2f, level); return }
        val ys = py(mix(0))
        c.drawLine(side, ys, width - side, ys, level)
        path.rewind()
        if (t >= 1f) {
            path.moveTo(px(0f), py(shape[0]))
            val lo = pts.minOf { it.value }; val span = pts.maxOf { it.value } - lo
            for (i in 1 until pts.size) path.lineTo(px(u(i)), py(if (span <= abs(lo) * 1e-9) 0.5f else ((pts[i].value - lo) / span).toFloat()))
        } else for (i in 0 until N) { val x = px(i / (N - 1f)); val y = py(mix(i)); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        under.set(path); under.lineTo(px(1f), height.toFloat()); under.lineTo(px(0f), height.toFloat()); under.close()
        c.drawPath(under, fill)
        stroke.color = Kit.INK
        c.drawPath(path, stroke)
        val r = context.px(3).toFloat()
        // Few enough days to count are marked, each on its own
        if (pts.size <= 10 && t >= 1f) { dot.color = Kit.INK; for (i in 0 until pts.size - 1) c.drawCircle(px(u(i)), py(v(i)), r * 0.72f, dot) }
        dot.color = Kit.CHAMPAGNE
        if (at in pts.indices) {
            val x = px(u(at))
            c.drawRect(x - context.px(1), 0f, x + context.px(1), height.toFloat(), dot)
            c.drawCircle(x, py(v(at)), r * 1.5f, dot)
        } else c.drawCircle(px(1f), py(mix(N - 1)), r * 1.2f, dot)
    }

    /** Each day is a small mark; the first days of a month and of a year are firmer. */
    private fun passed(from: Int, to: Int): Detent.Mark {
        if (from !in pts.indices) return Detent.Mark.HALF
        val a = pts[minOf(from, to)].date; val b = pts[maxOf(from, to)].date
        return if (a.year != b.year || a.month != b.month) Detent.Mark.MAJOR else Detent.Mark.MINOR
    }

    private fun read(x: Float) {
        if (pts.size < 2) return
        val want = ((x - side) / (width - side * 2)).coerceIn(0f, 1f)
        val i = pts.indices.minByOrNull { abs(u(it) - want) } ?: return
        if (i != at) { Touch.mark(passed(at, i)); at = i; touched(pts[i]); invalidate() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; claimed = false; read(e.x) }
            MotionEvent.ACTION_MOVE -> {
                // Sideways is ours; a vertical move still scrolls a small window
                if (!claimed && abs(e.x - downX) > slop && abs(e.x - downX) > abs(e.y - downY)) { claimed = true; parent?.requestDisallowInterceptTouchEvent(true) }
                read(e.x)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { at = -1; touched(null); invalidate() }
        }
        return true
    }

    private companion object { const val N = 120 }
}

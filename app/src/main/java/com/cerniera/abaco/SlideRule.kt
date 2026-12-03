package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * The converter drawn as a slide rule: the top scale in the unit you have, the bottom in the unit
 * you want, both read under one champagne hairline. The scales are true to each other (an inch on
 * the top spans 2.54 cm on the bottom), so the picture is the conversion. Drag either scale and
 * the value under the hairline follows; the lower scale lags a breath behind the finger and
 * settles (principle 1, the membrane).
 *
 * [value] is read under the hairline on the top scale; [ratio] and [offset] give the bottom:
 * bottom = value × ratio + offset (offset is for temperature only).
 */
class SlideRule(ctx: Context, private val dragged: (Double) -> Unit) : View(ctx) {
    var value = 1.0
    var ratio = 1.0
    var offset = 0.0
    var topUnit = ""
    var bottomUnit = ""

    private var lag = 0.0          // the bottom scale's lag behind the finger, in top units
    private var settle: ValueAnimator? = null
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val type = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Kit.sans(ctx, 450) }
    private val hair = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.px(2).toFloat() }
    private var downX = 0f; private var startValue = 0.0; private var lastTick = 0.0
    private var dragging = false
    /** The value the scale's spacing was chosen for: held still while dragging, so the rule doesn't zoom. */
    private var scaleBase = 1.0

    fun set(v: Double, ratio: Double, offset: Double, top: String, bottom: String) {
        value = v; this.ratio = ratio; this.offset = offset; topUnit = top; bottomUnit = bottom
        if (!dragging) scaleBase = v
        invalidate()
    }

    /** A step of 1, 2 or 5 × 10ⁿ that puts a major tick every [px] pixels at [unitsPerPx]. */
    private fun niceStep(unitsPerPx: Double, px: Float): Double {
        val raw = unitsPerPx * px
        if (raw <= 0 || raw.isNaN() || raw.isInfinite()) return 1.0
        val p = 10.0.pow(floor(log10(raw)))
        val m = raw / p
        return p * when { m < 1.5 -> 1.0; m < 3.5 -> 2.0; m < 7.5 -> 5.0; else -> 10.0 }
    }

    private fun span(v: Double): Double = if (v == 0.0) 1.0 else abs(v) * 1.6

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val mid = w / 2f
        val band = h * 0.42f
        val gap = h * 0.08f
        // The top scale spans a range a little wider than the value; the bottom matches it exactly
        val unitsPerPx = span(scaleBase) / w
        drawScale(c, value, unitsPerPx, 0f, band, top = true)
        // The lower scale trails the finger a little, then settles under the hairline
        val bottomValue = (value - lag) * ratio + offset
        drawScale(c, bottomValue, unitsPerPx * abs(ratio), band + gap, h, top = false)
        hair.color = Kit.CHAMPAGNE
        c.drawLine(mid, 0f, mid, h, hair)
    }

    private fun drawScale(c: Canvas, centre: Double, upp: Double, y0: Float, y1: Float, top: Boolean) {
        val w = width.toFloat(); val mid = w / 2f
        val major = niceStep(upp, context.px(84).toFloat())
        val minor = major / 10
        val first = floor((centre - mid * upp) / minor).toLong()
        val last = ((centre + (w - mid) * upp) / minor).toLong() + 1
        if (last - first > 2000) return
        val edge = if (top) y1 else y0
        val dir = if (top) -1f else 1f
        ink.color = withAlpha(Kit.MUTED, 0.6f)
        ink.strokeWidth = context.px(1).toFloat()
        c.drawLine(0f, edge, w, edge, ink)
        type.textSize = context.px(12).toFloat()
        type.color = Kit.INK
        for (i in first..last) {
            val v = i * minor
            val x = mid + ((v - centre) / upp).toFloat()
            if (x < -context.px(40) || x > w + context.px(40)) continue
            val isMajor = (i % 10L) == 0L
            val isHalf = (i % 5L) == 0L
            val len = (y1 - y0) * when { isMajor -> 0.42f; isHalf -> 0.26f; else -> 0.15f }
            ink.color = if (isMajor) Kit.INK else withAlpha(Kit.MUTED, 0.8f)
            ink.strokeWidth = context.px(if (isMajor) 1.4f else 1f).toFloat()
            c.drawLine(x, edge, x, edge + dir * len, ink)
            if (isMajor) {
                val label = Fmt.show(BigDecimal(v).round(java.math.MathContext(12)))
                val ty = if (top) edge - len - context.px(6) else edge + len + context.px(6) - type.ascent()
                // Labels fade near the hairline, so the reading itself is never crowded
                type.color = withAlpha(Kit.INK, (abs(x - w / 2f) / context.px(28)).coerceIn(0.25f, 1f))
                c.drawText(label, x, ty, type)
            }
        }
        type.color = Kit.CHAMPAGNE
        type.textSize = context.px(11).toFloat()
        type.textAlign = Paint.Align.LEFT
        c.drawText(if (top) topUnit else bottomUnit, context.px(2).toFloat(), if (top) y0 - type.ascent() else y1 - context.px(4), type)
        type.textAlign = Paint.Align.CENTER
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val upp = span(scaleBase) / width.coerceAtLeast(1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                settle?.cancel(); downX = e.x; startValue = value; lastTick = value; dragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                val raw = startValue - (e.x - downX) * upp
                // Rounded to the minor tick, so a drag lands on readable numbers
                val step = niceStep(upp, context.px(84).toFloat()) / 10
                val v = (raw / step).roundToLong() * step
                lag = (lag + (v - value)) * 0.82
                if (abs(v - lastTick) >= step * 10) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); lastTick = v }
                value = v
                dragged(v)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                settle = ValueAnimator.ofFloat(1f, 0f).apply {
                    val from = lag
                    duration = Kit.GLIDE; interpolator = Kit.ease
                    addUpdateListener { lag = from * (it.animatedValue as Float); invalidate() }
                    // Once settled, the spacing is chosen afresh for where the rule now sits
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) { scaleBase = value; invalidate() }
                    })
                    start()
                }
            }
        }
        return true
    }

    init {
        contentDescription = "Slide rule. Drag sideways to change the value"
    }
}

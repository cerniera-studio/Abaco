package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import kotlin.math.abs
import kotlin.math.floor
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
 *
 * The units aren't named on the rule: the buttons directly above and below it name them once, and
 * the names used to sit on top of the numbers (Mechack, 19 Dec 2026).
 */
class SlideRule(ctx: Context, private val dragged: (Double) -> Unit) : View(ctx) {
    var value = 1.0
    var ratio = 1.0
    var offset = 0.0

    private var lag = 0.0          // the bottom scale's lag behind the finger, in top units
    private var settle: ValueAnimator? = null
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val type = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Kit.sans(ctx, 450) }
    private val hair = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.px(2).toFloat() }
    private var downX = 0f; private var startValue = 0.0; private var lastTick = 0L; private var moved = false
    private var dragging = false
    /** The value the scale's spacing was chosen for: held still while dragging, so the rule doesn't zoom. */
    private var scaleBase = 1.0

    /** What TalkBack says after a step: the two readings, as the screen shows them. */
    var spoken: (() -> String)? = null

    fun set(v: Double, ratio: Double, offset: Double) {
        // A value past what a double holds can't be drawn or dragged: the rule stays where it was
        if (!v.isFinite() || !ratio.isFinite() || ratio == 0.0 || !offset.isFinite()) return
        value = v; this.ratio = ratio; this.offset = offset
        if (!dragging) scaleBase = v
        invalidate()
    }

    /** The numbered step of a scale at [upp] units a pixel, spaced by its own labels. */
    private fun major(upp: Double, base: Double): Double {
        type.textSize = context.px(12).toFloat()
        return RuleScale.major(upp, abs(base) + upp * width / 2, context.px(58).toFloat(), context.px(16).toFloat()) { type.measureText(it) }
    }

    private fun span(v: Double): Double = if (v == 0.0) 1.0 else abs(v) * 1.6

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val mid = w / 2f
        val band = h * 0.42f
        val gap = h * 0.08f
        // The top scale spans a range a little wider than the value; the bottom matches it exactly
        val unitsPerPx = span(scaleBase) / w
        drawScale(c, value, unitsPerPx, major(unitsPerPx, scaleBase), 0f, band, top = true)
        // The lower scale trails the finger a little, then settles under the hairline
        val bottomValue = (value - lag) * ratio + offset
        val low = unitsPerPx * abs(ratio)
        drawScale(c, bottomValue, low, major(low, scaleBase * ratio + offset), band + gap, h, top = false)
        hair.color = Kit.CHAMPAGNE
        c.drawLine(mid, 0f, mid, h, hair)
    }

    private fun drawScale(c: Canvas, centre: Double, upp: Double, major: Double, y0: Float, y1: Float, top: Boolean) {
        val w = width.toFloat(); val mid = w / 2f
        val minor = major / 10
        val first = floor((centre - mid * upp) / minor).toLong()
        val last = ((centre + (w - mid) * upp) / minor).toLong() + 1
        if (last - first > 2000) return
        val edge = if (top) y1 else y0
        val dir = if (top) -1f else 1f
        // A low rule (a turned S22 Ultra) has shorter marks, so its numbers keep their full height
        val low = height < context.px(70)
        val off = context.px(if (low) 3 else 6)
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
            val len = (y1 - y0) * when { isMajor -> if (low) 0.3f else 0.42f; isHalf -> if (low) 0.2f else 0.26f; else -> if (low) 0.12f else 0.15f }
            ink.color = if (isMajor) Kit.INK else withAlpha(Kit.MUTED, 0.8f)
            ink.strokeWidth = context.px(if (isMajor) 1.4f else 1f).toFloat()
            c.drawLine(x, edge, x, edge + dir * len, ink)
            if (isMajor) {
                val label = RuleScale.label(v)
                val ty = if (top) edge - len - off else edge + len + off - type.ascent()
                // Never under the hairline, where the reading above already says it, nor cut by the edge
                type.color = withAlpha(Kit.INK, RuleScale.presence(x, type.measureText(label) / 2f, w, context.px(4).toFloat()))
                c.drawText(label, x, ty, type)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val upp = span(scaleBase) / width.coerceAtLeast(1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                settle?.cancel(); downX = e.x; startValue = value; dragging = true; moved = false
                val st = major(upp, scaleBase) / 10
                lastTick = (value / st).takeIf { it.isFinite() }?.roundToLong() ?: 0L
            }
            MotionEvent.ACTION_MOVE -> {
                val raw = startValue - (e.x - downX) * upp
                // Rounded to the minor tick, so a drag lands on readable numbers
                val step = major(upp, scaleBase) / 10
                if (!raw.isFinite() || !step.isFinite() || step <= 0.0 || !(raw / step).isFinite()) return true
                val tick = (raw / step).roundToLong()
                val v = tick * step
                lag = (lag + (v - value)) * 0.82
                // Every mark is felt as it passes the hairline: the small ones, the halves, the numbers, zero
                if (tick != lastTick) { Touch.mark(Detent.crossed(lastTick, tick)); lastTick = tick; moved = true }
                value = v
                dragged(v)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                if (moved) Touch.rest()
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

    // TalkBack takes a one-finger drag for itself, so the rule also steps by its numbered marks:
    // swipe up or down (or the volume keys) while it's focused
    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean {
        val dir = when (action) {
            android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, args)
        }
        val upp = span(scaleBase) / width.coerceAtLeast(1)
        val m = major(upp, scaleBase)
        if (!m.isFinite() || m <= 0.0) return false
        val v = (floor(value / m + 0.5) + dir) * m
        if (!v.isFinite()) return false
        value = v; scaleBase = v
        dragged(v)
        invalidate()
        spoken?.invoke()?.let { announceForAccessibility(it) }
        return true
    }

    init {
        contentDescription = "Slide rule. Drag sideways, or swipe up and down with TalkBack, to change the value"
    }
}

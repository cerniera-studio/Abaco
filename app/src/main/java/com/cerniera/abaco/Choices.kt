package com.cerniera.abaco

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text

/**
 * Choices that are all in view, never scrolled to (Mechack, 20 Dec 2026): the ten converters stand
 * in two rows of five on an upright cover and a main-screen pane, and in one row across the turned
 * cover. The names share one size, drawn in together if a narrow window needs it.
 */
@SuppressLint("ViewConstructor")
class Choices(ctx: Context, options: List<String>, private var index: Int, private val low: Boolean, private val picked: (Int) -> Unit) : ViewGroup(ctx) {
    private val size = 14f
    private val gap = ctx.px(6)
    private val tall = ctx.px(40)
    private val paint = Paint().apply { typeface = Kit.sans(ctx, 500); textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, ctx.resources.displayMetrics) }
    private val widths = options.map { paint.measureText(it) }
    private var plan = Grid.Plan(1, 1, 1f)

    init {
        options.forEachIndexed { i, o ->
            addView(ctx.text(o, size, Kit.INK, 500).apply {
                gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
                isClickable = true
                setOnClickListener { if (i != index) { Touch.choose(); index = i; paint(); picked(i) } }
                pressable()
            })
        }
        paint()
    }

    private fun paint() {
        for (i in 0 until childCount) (getChildAt(i) as TextView).let { c ->
            val on = i == index
            c.isSelected = on
            c.setTextColor(if (on) Kit.GROUND else Kit.INK)
            c.background = rounded(if (on) Kit.CHAMPAGNE else Kit.RAISED, tall / 2f)
        }
    }

    /** A pill's left edge and width within its row. */
    private fun place(i: Int, w: Int): Pair<Float, Float> {
        if (plan.rows > 1) {
            val each = (w - gap * (plan.columns - 1f)) / plan.columns
            return (i % plan.columns) * (each + gap) to each
        }
        // One row: each name takes its own width and an equal share of what is left over
        val share = (w - gap * (childCount - 1f) - widths.sum() * plan.shrink) / childCount
        return (0 until i).fold(0f) { x, k -> x + widths[k] * plan.shrink + share + gap } to widths[i] * plan.shrink + share
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        plan = Grid.plan(widths, w.toFloat(), context.px(4).toFloat(), gap.toFloat(), low)
        for (i in 0 until childCount) {
            val c = getChildAt(i) as TextView
            c.setTextSize(TypedValue.COMPLEX_UNIT_PX, paint.textSize * plan.shrink)
            c.measure(MeasureSpec.makeMeasureSpec(place(i, w).second.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, plan.rows * tall + (plan.rows - 1) * gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val x = place(i, r - l).first.toInt(); val y = (if (plan.rows > 1) i / plan.columns else 0) * (tall + gap)
            getChildAt(i).let { it.layout(x, y, x + it.measuredWidth, y + tall) }
        }
    }
}

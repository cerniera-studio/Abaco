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
class Choices(ctx: Context, options: List<String>, private var index: Int, private val low: Boolean, slim: Boolean = false, private val picked: (Int) -> Unit) : ViewGroup(ctx) {
    // Larger text is followed to 1.3 times, as far as two rows of five can hold; the pills grow with it
    private val size = 14f * capped(ctx)
    private val gap = ctx.px(6)
    /** Clear room above and below the pills for their 48 dp reach (see Reach); callers' margins give it back. */
    private val pad = REACH_PAD.let { ctx.px(it) }
    private val paint = Paint().apply { typeface = Kit.sans(ctx, 500); textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, ctx.resources.displayMetrics) }
    // Slim where a phone is short for room: 32 dp pills, still answering 48 dp through their reach
    private val tall = if (slim) maxOf(ctx.px(32), (paint.fontSpacing + ctx.px(10)).toInt()) else maxOf(ctx.px(40), (paint.fontSpacing + ctx.px(16)).toInt())
    private val widths = options.map { paint.measureText(it) }
    private var plan = Grid.Plan(1, 1, 1f)

    init {
        options.forEachIndexed { i, o ->
            addView(ctx.text(o, size, Kit.INK, 500).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
                gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
                isClickable = true
                setOnClickListener { if (i != index) { Touch.choose(); index = i; paint(); picked(i) } }
                pressable()
            })
        }
        paint()
        Reach.children(this)
    }

    private fun paint() {
        for (i in 0 until childCount) (getChildAt(i) as TextView).let { c ->
            val on = i == index
            c.isSelected = on
            c.setTextColor(if (on) Kit.GROUND else Kit.INK)
            c.background = rounded(if (on) Kit.CHAMPAGNE else Kit.RAISED, tall / 2f)
        }
    }

    /** A pill's left edge and width: its own name, and an equal share of what its row has left over. */
    private fun place(i: Int, w: Int): Pair<Float, Float> {
        val first = i - i % plan.columns
        val row = (first until minOf(first + plan.columns, childCount)).map { widths[it] * plan.shrink }
        val share = (w - gap * (row.size - 1f) - row.sum()) / row.size
        val at = i - first
        return (0 until at).fold(0f) { x, k -> x + row[k] + share + gap } to row[at] + share
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        plan = Grid.plan(widths, w.toFloat(), gap.toFloat(), context.px(1).toFloat(), low)
        for (i in 0 until childCount) {
            val c = getChildAt(i) as TextView
            c.setTextSize(TypedValue.COMPLEX_UNIT_PX, paint.textSize * plan.shrink)
            c.measure(MeasureSpec.makeMeasureSpec(place(i, w).second.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, plan.rows * tall + (plan.rows - 1) * gap + 2 * pad)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val x = place(i, r - l).first.toInt(); val y = pad + i / plan.columns * (tall + gap)
            getChildAt(i).let { it.layout(x, y, x + it.measuredWidth, y + tall) }
        }
    }
}

/** dp of reach room Choices keeps above and below its pills: its callers take it off their margins. */
const val REACH_PAD = 4

/** The phone's text size, followed up to 1.3 times: for compact rows (the head, the pills) that must stay on one line. */
fun capped(c: Context): Float = c.resources.configuration.fontScale.coerceIn(1f, 1.3f)

/** A height that holds a line of text: [dp] at normal size, growing with larger text (to twice). */
fun Context.lineDp(dp: Number): Int = px(dp.toFloat() * resources.configuration.fontScale.coerceIn(1f, 2f))

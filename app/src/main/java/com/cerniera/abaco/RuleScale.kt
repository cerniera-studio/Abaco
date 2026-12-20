package com.cerniera.abaco

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Where the slide rule's numbers may stand. The spacing is chosen from the labels themselves, so a
 * scale reading in millions (pounds to Jamaican dollars) takes wider steps than one reading in
 * tens, and no two numbers ever touch (20 Dec 2026).
 */
object RuleScale {
    /** The smallest step of 1, 2 or 5 × 10ⁿ that is at least [raw]. */
    fun niceStep(raw: Double): Double {
        if (raw <= 0 || raw.isNaN() || raw.isInfinite()) return 1.0
        val p = 10.0.pow(floor(log10(raw)))
        val m = raw / p
        // A hair of tolerance, so 5.000000001 is still 5
        return p * when { m < 1.0001 -> 1.0; m < 2.0001 -> 2.0; m < 5.0001 -> 5.0; else -> 10.0 }
    }

    fun label(v: Double): String = Fmt.show(BigDecimal(v).round(MathContext(12)))

    /**
     * The step between numbered ticks: at least [minPx] apart, and at least the widest label plus
     * [gap]. [reach] is the largest value the scale shows; [measure] gives a label's width.
     */
    fun major(unitsPerPx: Double, reach: Double, minPx: Float, gap: Float, measure: (String) -> Float): Double {
        var step = niceStep(unitsPerPx * minPx)
        repeat(6) {
            val k = floor(abs(reach) / step).toLong()
            // The sign is always allowed for, so dragging through zero never changes the spacing
            val widest = (0L..5L).maxOf { i -> measure("−" + label((k - i).coerceAtLeast(1L) * step)) }
            if (step / unitsPerPx >= widest + gap) return step
            step = niceStep(step * 1.01)
        }
        return step
    }

    /** How strongly a label shows: gone where the hairline or the edge of the rule would cut it. */
    fun presence(x: Float, half: Float, width: Float, soft: Float): Float {
        val clearOfHair = abs(x - width / 2f) - half
        val clearOfEdge = minOf(x - half, width - x - half)
        return minOf(clearOfHair / soft, 1f + clearOfEdge / soft).coerceIn(0f, 1f)
    }
}

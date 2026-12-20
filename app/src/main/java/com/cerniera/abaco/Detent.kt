package com.cerniera.abaco

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The marks a drag passes over, so each can be felt for what it is. */
object Detent {
    enum class Mark { NONE, MINOR, HALF, MAJOR, ZERO }

    /**
     * The strongest mark passed in going from tick [from] to tick [to], counting the one arrived at
     * and not the one left. Every tenth tick is numbered, every fifth is a half.
     */
    fun crossed(from: Long, to: Long): Mark {
        if (from == to) return Mark.NONE
        val lo = min(from, to) + if (to > from) 1 else 0
        val hi = max(from, to) - if (to > from) 0 else 1
        fun has(n: Long) = Math.floorDiv(hi, n) * n >= lo
        return when {
            lo <= 0 && hi >= 0 -> Mark.ZERO
            has(10) -> Mark.MAJOR
            has(5) -> Mark.HALF
            else -> Mark.MINOR
        }
    }
}

/**
 * How the converter's choices are set out so that every one is in view: one row if they all fit
 * across, otherwise equal columns in as few rows as the longest name allows.
 */
object Grid {
    data class Plan(val columns: Int, val rows: Int, /** How far the type must shrink to fit, 1 for not at all. */ val shrink: Float)

    /** [text] are the names' widths, [pad] the least room each side of a name, [gap] between
     * pills. In a [low] window height is scarcer than type, so one row may draw its names in to fit. */
    fun plan(text: List<Float>, width: Float, pad: Float, gap: Float, low: Boolean = false): Plan {
        val n = text.size
        if (n == 0) return Plan(1, 1, 1f)
        val one = (width - gap * (n - 1) - pad * 2 * n) / text.sum()
        if (one >= 1f || (low && one >= 0.78f)) return Plan(n, 1, min(1f, one))
        val widest = text.max()
        // Two rows before anything else, with the type drawn in a little if it must be; three only
        // where that would leave it too small to read
        for (rows in 2..n) {
            val cols = (n + rows - 1) / rows
            val room = (width - gap * (cols - 1)) / cols - pad * 2
            val s = min(1f, room / widest)
            if (s >= 0.82f || cols == 1) return Plan(cols, rows, max(s, 0.5f))
        }
        return Plan(1, n, 1f)
    }
}

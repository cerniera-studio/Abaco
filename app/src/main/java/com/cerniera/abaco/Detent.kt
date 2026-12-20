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
 * How the converter's choices are set out so that every one is in view: in as few rows as hold
 * them at full size, shared evenly. Within a row each pill follows its own name, so one long word
 * (Temperature) never makes the others small.
 */
object Grid {
    data class Plan(val columns: Int, val rows: Int, /** How far the type draws in to fit, 1 for not at all. */ val shrink: Float)

    /**
     * [text] are the names' widths, [gap] the space between pills. A [low] window (a turned cover)
     * has no height to spare, so there one row may draw its names in to fit.
     */
    fun plan(text: List<Float>, width: Float, gap: Float, unit: Float, low: Boolean = false): Plan {
        val n = text.size
        if (n == 0) return Plan(1, 1, 1f)
        for (rows in 1..n) {
            val cols = (n + rows - 1) / rows
            fun fit(pad: Float) = text.chunked(cols).minOf { r -> (width - gap * (r.size - 1) - pad * 2 * r.size) / r.sum() }
            if (fit(7 * unit) >= 1f) return Plan(cols, rows, 1f)
            if (low && rows == 1 && fit(3 * unit) >= 0.72f) return Plan(cols, rows, min(1f, fit(3 * unit)))
            if (rows == 2 && fit(3 * unit) >= 0.8f) return Plan(cols, rows, min(1f, fit(3 * unit)))
        }
        return Plan(1, n, 1f)
    }
}

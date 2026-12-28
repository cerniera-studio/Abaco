package com.cerniera.abaco

import java.time.LocalDate
import java.util.TreeMap

/** One day's rate. */
data class Point(val date: LocalDate, val value: Double)

/**
 * How much of a currency a rate is quoted for. One pound to the dollar reads well; one Jamaican
 * dollar to the pound is 0.004946, so it is quoted as the banks do, for 1,000: 4.946.
 */
object Quote {
    fun per(rate: Double): Long {
        if (rate <= 0 || rate.isNaN() || rate >= 0.1) return 1
        var n = 100L
        while (rate * n < 1 && n < 1_000_000_000_000L) n *= 10
        return n
    }
}

/** How far back to look: the five Mechack asked for (19 Dec 2026). */
enum class Period(val label: String, val words: String, val code: String) {
    DAY("Day", "Previous day", "1D"), WEEK("Week", "Past week", "1W"), MONTH("Month", "Past month", "1M"),
    HALF("6 months", "Past 6 months", "6M"), YEAR("Year", "Past year", "1Y");

    fun before(d: LocalDate): LocalDate = when (this) {
        DAY -> d.minusDays(1); WEEK -> d.minusWeeks(1); MONTH -> d.minusMonths(1)
        HALF -> d.minusMonths(6); YEAR -> d.minusYears(1)
    }
}

/**
 * A pair's daily rates over the past year, oldest first. Banks close at weekends and on holidays,
 * so a period starts from the last rate published on or before its first day; the previous day is
 * the last one published before the latest.
 */
class Series(val points: List<Point>) {
    val latest: Point? get() = points.lastOrNull()

    /** The rate the period starts from, or null when the record doesn't go back that far. */
    fun start(p: Period): Point? {
        val end = latest ?: return null
        val on = p.before(end.date)
        return points.lastOrNull { !it.date.isAfter(on) }
    }

    /** From the period's start to now. */
    fun over(p: Period): List<Point> {
        val from = start(p) ?: return emptyList()
        return points.filter { !it.date.isBefore(from.date) }
    }

    /** The change over the period, in per cent. */
    fun change(p: Period): Double? {
        val a = start(p)?.value ?: return null
        val b = latest?.value ?: return null
        return if (a == 0.0) null else (b / a - 1) * 100
    }

    companion object {
        /**
         * The rate from one currency to another out of two records kept against the pound, the same
         * way the converter crosses today's, so the last point is the rate in use. A null record is
         * the pound itself. On a day only one of the two published, the other's last rate stands.
         */
        fun cross(from: Map<LocalDate, Double>?, to: Map<LocalDate, Double>?, latest: Point? = null): Series {
            val days = sortedSetOf<LocalDate>().apply { from?.let { addAll(it.keys) }; to?.let { addAll(it.keys) } }
            val f = from?.let { TreeMap(it) }; val t = to?.let { TreeMap(it) }
            val out = ArrayList<Point>()
            for (d in days) {
                val a = if (f == null) 1.0 else f.floorEntry(d)?.value ?: continue
                val b = if (t == null) 1.0 else t.floorEntry(d)?.value ?: continue
                if (a > 0 && b > 0) out += Point(d, b / a)
            }
            if (latest != null && (from != null || to != null)) {
                out.removeAll { !it.date.isBefore(latest.date) }
                out += latest
            }
            return Series(out)
        }
    }
}

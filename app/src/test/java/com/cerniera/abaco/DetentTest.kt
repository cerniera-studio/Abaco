package com.cerniera.abaco

import com.cerniera.abaco.Detent.Mark.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetentTest {
    @Test fun eachMarkIsFeltForWhatItIs() {
        assertEquals(NONE, Detent.crossed(7, 7))
        assertEquals(MINOR, Detent.crossed(11, 12)); assertEquals(MINOR, Detent.crossed(12, 11))
        assertEquals(HALF, Detent.crossed(14, 15)); assertEquals(HALF, Detent.crossed(16, 15))
        assertEquals(MAJOR, Detent.crossed(19, 20)); assertEquals(MAJOR, Detent.crossed(21, 20))
        assertEquals(MAJOR, Detent.crossed(17, 33)); assertEquals(MAJOR, Detent.crossed(-19, -20))
        assertEquals(ZERO, Detent.crossed(1, 0)); assertEquals(ZERO, Detent.crossed(-4, 12))
    }

    @Test fun leavingAMarkIsNotPassingIt() {
        assertEquals(MINOR, Detent.crossed(20, 21)); assertEquals(MINOR, Detent.crossed(20, 19)); assertEquals(MINOR, Detent.crossed(0, 1))
    }

    // Names as they measure at 14 sp, in dp: Temperature is by far the longest
    private val names = listOf(56f, 29f, 41f, 76f, 45f, 37f, 34f, 43f, 33f, 20f)
    private fun at(w: Float, low: Boolean = false) = Grid.plan(names, w, 6f, 1f, low)

    @Test fun tenConvertersAreAlwaysInView() {
        assertEquals(Grid.Plan(5, 2, 1f), at(395f))   // the Fold's cover: two rows, full size
        assertEquals(Grid.Plan(5, 2, 1f), at(368f))   // an S22 Ultra
        at(304f).let { assertEquals(2, it.rows); assertTrue(it.shrink > 0.95f) }
        at(490f, low = true).let { assertEquals(1, it.rows); assertTrue(it.shrink > 0.85f) }   // the turned cover
        at(425f, low = true).let { assertEquals(1, it.rows) }                                   // an S22 Ultra, turned
        for (w in 150..900) at(w.toFloat()).let { assertTrue(it.columns * it.rows >= 10 && it.shrink in 0.5f..1f) }
    }
}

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

    // Names as measured at 14 sp, in dp
    private val names = listOf(45f, 23f, 33f, 61f, 36f, 30f, 28f, 36f, 30f, 18f)

    @Test fun tenConvertersAreAlwaysInView() {
        assertEquals(Grid.Plan(10, 1, 1f), Grid.plan(names, 490f, 4f, 6f))   // the turned cover
        assertEquals(Grid.Plan(5, 2, 1f), Grid.plan(names, 395f, 4f, 6f))    // the Fold's cover
        // An S22 Ultra turned: narrower, and shorter still, so the names draw in and stay on one row
        Grid.plan(names, 425f, 4f, 6f, low = true).let { assertEquals(1, it.rows); assertTrue(it.shrink > 0.8f) }
        val s22 = Grid.plan(names, 368f, 4f, 6f)
        assertEquals(5, s22.columns); assertTrue(s22.shrink > 0.9f)
        for (w in 150..900) Grid.plan(names, w.toFloat(), 4f, 6f).let { assertTrue(it.columns * it.rows >= 10 && it.shrink in 0.5f..1f) }
    }
}

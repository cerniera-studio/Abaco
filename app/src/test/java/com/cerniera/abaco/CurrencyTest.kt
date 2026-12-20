package com.cerniera.abaco

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrencyTest {
    // About 7 px a character, as 12 sp Jost is at density 1
    private val measure = { s: String -> s.length * 7f }

    @Test fun ruleLabelsNeverTouch() {
        for (reach in listOf(1.0, 18.0, 999.0, 18_000.0, 3_639_420.0, 0.0049, 8.2e11)) for (w in listOf(395f, 480f, 800f)) {
            val upp = reach * 1.6 / w
            val far = reach + upp * w / 2
            val step = RuleScale.major(upp, far, 58f, 16f, measure)
            val widest = measure("−" + RuleScale.label(Math.floor(far / step) * step))
            assertTrue("$reach over $w: step $step", step / upp >= widest + 15.9)
        }
    }

    @Test fun ruleStepsAreReadable() {
        assertEquals(1.0, RuleScale.niceStep(0.9), 1e-9); assertEquals(2.0, RuleScale.niceStep(1.2), 1e-9)
        assertEquals(5.0, RuleScale.niceStep(5.0), 1e-9); assertEquals(1000.0, RuleScale.niceStep(640.0), 1e-9)
    }

    @Test fun labelsGoUnderTheHairlineAndAtTheEdge() {
        assertEquals(0f, RuleScale.presence(200f, 30f, 400f, 8f), 0f)
        assertEquals(0f, RuleScale.presence(225f, 30f, 400f, 8f), 0f)
        assertEquals(1f, RuleScale.presence(100f, 30f, 400f, 8f), 0f)
        assertEquals(0f, RuleScale.presence(380f, 30f, 400f, 8f), 0f)
    }

    private val search = CurrencySearch(listOf("GBP", "EUR", "USD", "JMD", "CHF", "JPY", "STN", "BTC", "KYD", "AUD"),
        mapOf("GBP" to "British Pound", "EUR" to "Euro", "USD" to "United States Dollar", "JMD" to "Jamaican Dollar", "CHF" to "Swiss Franc",
            "JPY" to "Japanese Yen", "STN" to "São Tomé and Príncipe Second Dobra", "BTC" to "Bitcoin", "KYD" to "Cayman Islands Dollar", "AUD" to "Australian Dollar"))
    private fun codes(q: String) = search.find(q).map { it.code }

    @Test fun findsByCodeNameAndCountry() {
        assertEquals("JMD", codes("jmd").first())
        assertEquals("JMD", codes("jam").first())
        assertEquals("JMD", codes("Jamaica").first())
        assertEquals(listOf("BTC"), codes("bitcoin"))
        assertEquals("STN", codes("sao tome").first())
        assertEquals("CHF", codes("switzerland").first())
        val g = search.find("germany").first()
        assertEquals("EUR", g.code); assertEquals("Germany", g.via)
        for (q in listOf("£", "uk", "quid", "sterling", "england")) assertEquals(q, "GBP", codes(q).first())
        assertEquals("USD", codes("$").first()); assertEquals("USD", codes("usa").first())
        assertTrue(codes("dollar").containsAll(listOf("USD", "JMD", "KYD", "AUD")))
        assertTrue(codes("zzzz").isEmpty()); assertTrue(codes("  ").isEmpty())
    }

    private fun d(s: String) = LocalDate.parse(s)

    @Test fun periodsStartFromTheLastPublishedRate() {
        // Friday 18 Dec back through a weekend gap; the previous day is the last one published
        val s = Series(listOf(Point(d("2025-12-17"), 190.0), Point(d("2026-06-18"), 195.0), Point(d("2026-11-17"), 198.0),
            Point(d("2026-12-11"), 200.0), Point(d("2026-12-16"), 201.0), Point(d("2026-12-18"), 202.0)))
        assertEquals(201.0, s.start(Period.DAY)!!.value, 0.0)
        assertEquals(200.0, s.start(Period.WEEK)!!.value, 0.0)
        assertEquals(198.0, s.start(Period.MONTH)!!.value, 0.0)
        assertEquals(195.0, s.start(Period.HALF)!!.value, 0.0)
        assertEquals(190.0, s.start(Period.YEAR)!!.value, 0.0)
        assertEquals(1.0, s.change(Period.WEEK)!!, 1e-9)
        assertEquals(3, s.over(Period.WEEK).size)
    }

    @Test fun noRecordSaysSo() {
        val s = Series(listOf(Point(d("2026-12-17"), 1.0), Point(d("2026-12-18"), 1.1)))
        assertNull(s.start(Period.YEAR)); assertNull(s.change(Period.MONTH)); assertTrue(s.over(Period.YEAR).isEmpty())
        assertNull(Series(emptyList()).start(Period.DAY))
    }

    @Test fun pairsCrossThroughThePound() {
        val usd = mapOf(d("2026-12-16") to 1.25, d("2026-12-17") to 1.3)
        val jmd = mapOf(d("2026-12-16") to 200.0, d("2026-12-18") to 208.0)
        val s = Series.cross(usd, jmd)
        assertEquals(listOf(160.0, 200.0 / 1.3, 160.0), s.points.map { it.value })
        // The converter's own rate is the last word, so the line ends at the rate in use
        val now = Series.cross(usd, jmd, Point(d("2026-12-18"), 161.0))
        assertEquals(161.0, now.latest!!.value, 0.0); assertEquals(3, now.points.size)
        assertEquals(0.005, Series.cross(jmd, null).points.first().value, 1e-12)
        assertEquals(200.0, Series.cross(null, jmd).points.first().value, 0.0)
    }

    @Test fun ratesAreQuotedForAnAmountThatReads() {
        assertEquals(1L, Quote.per(202.2)); assertEquals(1L, Quote.per(1.14)); assertEquals(1L, Quote.per(0.87))
        assertEquals(1000L, Quote.per(0.004946)); assertEquals(100L, Quote.per(0.0486)); assertEquals(10_000_000L, Quote.per(0.0000001371))
        assertEquals(1L, Quote.per(0.0))
    }

    @Test fun smallAmountsAreNeverNothing() {
        assertEquals("−3,639,420.00", Fmt.currency(BigDecimal("-3639420")))
        assertEquals("0.004946", Fmt.currency(BigDecimal("0.00494600123")))
        assertEquals("0.50", Fmt.currency(BigDecimal("0.5"))); assertEquals("0.00", Fmt.currency(BigDecimal.ZERO))
        assertEquals("1.1432", Fmt.rate(BigDecimal("1.14321"))); assertEquals("202.19", Fmt.rate(BigDecimal("202.19")))
        assertEquals("1.00", Fmt.currency(BigDecimal("0.99999999")))
    }
}

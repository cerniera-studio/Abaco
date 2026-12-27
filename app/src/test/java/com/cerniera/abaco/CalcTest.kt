package com.cerniera.abaco

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalcTest {
    private fun ev(s: String, a: Calc.Angle = Calc.Angle.DEG) = Fmt.show(Calc.eval(s, a))
    private fun problem(s: String): String = try { Calc.eval(s); "no problem" } catch (p: Calc.Problem) { p.message!! }

    @Test fun exactDecimals() {
        assertEquals("0.3", ev("0.1+0.2"))
        assertEquals("1", ev("1÷3×3"))
        assertEquals("0.3333333333", ev("1÷3"))
        assertEquals("14", ev("2+3×4"))
        assertEquals("20", ev("(2+3)4"))
        assertEquals("−4", ev("−2^2"))
        assertEquals("1,000,000", ev("1000×1000"))
    }

    @Test fun percentAsSamsung() {
        assertEquals("55", ev("50+10%"))
        assertEquals("180", ev("200−10%"))
        assertEquals("5", ev("50×10%"))
        assertEquals("0.1", ev("10%"))
        assertEquals("3.2025", ev("21.35×15%"))
    }

    @Test fun brackets() {
        assertEquals("9", ev("(1+2)(1+2"))
        assertEquals("6", ev("2(3)"))
    }

    @Test fun scientific() {
        assertEquals("120", ev("5!"))
        assertEquals("4", ev("√16"))
        assertEquals("0.5", ev("sin(30)"))
        assertEquals("0", ev("sin(180)"))
        assertEquals("−1", ev("cos(180)"))
        assertEquals("1", ev("tan(45)"))
        assertEquals("2", ev("log(100)"))
        assertEquals("1", ev("ln(e)"))
        assertEquals("1,024", ev("2^10"))
        assertEquals("0.25", ev("2^−2"))
        assertEquals("25", ev("5²"))
        assertEquals("3.1415926536", ev("π"))
        assertEquals("0", ev("sin(π)", Calc.Angle.RAD))
    }

    @Test fun problems() {
        assertEquals("Can't divide by 0", problem("1÷0"))
        assertEquals("Not defined", problem("tan(90)"))
        assertEquals("Whole numbers only", problem("2.5!"))
        assertEquals("Check the sum", problem("×3"))
    }

    @Test fun preview() {
        assertNull(Calc.preview("12"))
        assertNull(Calc.preview("12+"))
        assertEquals("15", Fmt.show(Calc.preview("12+3")!!))
        assertEquals("15", Fmt.show(Calc.preview("12+3×")!!))
    }

    @Test fun formatting() {
        assertEquals("12,345.5", Fmt.show(BigDecimal("12345.5")))
        assertEquals("1.23456789E20", Fmt.show(BigDecimal("123456789000000000000")))
        assertEquals("12,345+6", Fmt.groupExpr("12345+6"))
        assertEquals("1,234.56789+1E20", Fmt.groupExpr("1234.56789+1E20"))
        assertEquals("3", Fmt.show(Calc.eval("1.5E−20×2E20")))
        assertEquals("21.35", Fmt.money(BigDecimal("21.349")))
    }

    // From the Play audit (27 Dec 2026)
    @Test fun auditEdges() {
        // Powers past BigDecimal's own exponent limit are a word, not a crash
        assertEquals("Out of range", problem("1E99980001^100"))
        // Exact degree checks give way on enormous angles rather than expand them digit by digit
        assertEquals("Out of range", problem("sin(1E99980001)"))
        assertEquals("Out of range", problem("tan(1E99980001)"))
        // Small answers keep their figures
        assertEquals("1.23456789E−9", Fmt.show(Calc.eval("123456789÷100000000000000000")))
        assertEquals("0.0002777778", Fmt.show(BigDecimal.ONE.divide(BigDecimal(3600), Calc.MC)))
        assertEquals("0.000001", Fmt.show(BigDecimal("0.000001")))
        // The exact form reads back through the keys
        val third = BigDecimal.ONE.divide(BigDecimal(3), Calc.MC)
        assertEquals(third, Calc.eval(Fmt.exact(third)))
    }

    @Test fun ratesAndDates() {
        assertNull(Money.convert(BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE))
        assertNull(Rates.usable("0"))
        assertNull(Rates.usable("-1.2"))
        assertNull(Rates.usable("abc"))
        assertEquals(BigDecimal("1.27"), Rates.usable("1.27"))
        assertEquals("3 Dec", Rates.shortDate("2026-12-03", 2026))
        assertEquals("3 Dec 2025", Rates.shortDate("2025-12-03", 2026))
    }
}

class UnitsTest {
    private fun cv(k: Kind, a: String, b: String, v: String): String {
        val ua = k.units.first { it.name == a }; val ub = k.units.first { it.name == b }
        return Fmt.show(Units.convert(k, ua, ub, BigDecimal(v)))
    }

    // Each figure is the one Samsung's calculator showed in Mechack's recording (3 Dec 2026)
    @Test fun matchesSamsung() {
        assertEquals("4,046.8564224", cv(Units.AREA, "Acres", "Square metres", "1"))
        assertEquals("2.54", cv(Units.LENGTH, "Inches", "Centimetres", "1"))
        assertEquals("−17.2222222222", cv(Units.TEMPERATURE, "Fahrenheit", "Celsius", "1"))
        assertEquals("0.001", cv(Units.DATA, "Kilobytes", "Megabytes", "1"))
        assertEquals("39.3700787402", cv(Units.SPEED, "Metres per second", "Inches per second", "1"))
        assertEquals("0.0002777778", cv(Units.TIME, "Seconds", "Hours", "1"))
    }

    @Test fun others() {
        assertEquals("212", cv(Units.TEMPERATURE, "Celsius", "Fahrenheit", "100"))
        assertEquals("273.15", cv(Units.TEMPERATURE, "Celsius", "Kelvin", "0"))
        assertEquals("1.609344", cv(Units.SPEED, "Miles per hour", "Kilometres per hour", "1"))
        assertEquals("8", cv(Units.DATA, "Bytes", "Bits", "1"))
        assertEquals("14", cv(Units.MASS, "Stone", "Pounds", "1"))
        assertEquals("1.8", Fmt.show(Units.ratio(Units.TEMPERATURE, Units.TEMPERATURE.units[0], Units.TEMPERATURE.units[1])))
    }

    @Test fun money() {
        // £10 at GBP 1, USD 1.27, EUR 1.16: $12.70, and €11.60 back to £10
        assertEquals("12.7", Fmt.show(Money.convert(BigDecimal(10), BigDecimal.ONE, BigDecimal("1.27"))!!))
        assertEquals("10", Fmt.show(Money.convert(BigDecimal("11.6"), BigDecimal("1.16"), BigDecimal.ONE)!!))
    }

    @Test fun tip() {
        val r = Tip.of(BigDecimal("1"), BigDecimal("15"), 1)
        assertEquals("0.15", Fmt.money(r.tip)); assertEquals("1.15", Fmt.money(r.total)); assertEquals("1.15", Fmt.money(r.each))
        val s = Tip.of(BigDecimal("100"), BigDecimal("12.5"), 3)
        assertEquals("112.50", Fmt.money(s.total)); assertEquals("37.50", Fmt.money(s.each))
        assertEquals("33.34", Fmt.money(Tip.of(BigDecimal("100"), BigDecimal.ZERO, 3).each))
        // A bill is never below nothing
        assertEquals("0.00", Fmt.money(Tip.of(BigDecimal("-100"), BigDecimal("15"), 3).each))
    }
}

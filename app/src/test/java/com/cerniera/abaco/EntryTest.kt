package com.cerniera.abaco

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class EntryTest {
    private fun type(keys: String): Entry = Entry().also { e ->
        for (k in keys) when (k) {
            in '0'..'9' -> e.digit(k)
            '.' -> e.point()
            '+', '−', '×', '÷', '^' -> e.op(k)
            '%', '!', '²' -> e.postfix(k)
            'b' -> e.brackets()
            's' -> e.sign()
            '<' -> e.back()
            '=' -> e.solve()
            'C' -> e.clear()
        }
    }

    // 1 ÷ 3 =, then × 3 =: the answer carried on in full, so 1 and not 0.9999999999 (audit, 27 Dec 2026)
    @Test fun carriesTheAnswerExactly() {
        val e = type("1÷3=")
        assertEquals("0.3333333333", e.expr)
        e.op('×'); e.digit('3')
        assertEquals("1", Fmt.show(e.preview!!))
        assertEquals("1", Fmt.show(e.solve()!!.result))
        // Typed over, the shown digits are just digits
        assertEquals("0.9999999999", Fmt.show(type("0.3333333333×3").preview!!))
    }

    @Test fun operatorsReplace() {
        assertEquals("5+", type("5×+").expr)
        assertEquals("5×−", type("5×−").expr)
        assertEquals("5+", type("5×−+").expr)
        assertEquals("−", type("−").expr)
        assertEquals("", type("×").expr)
    }

    @Test fun numbers() {
        assertEquals("0.5", type(".5").expr)
        assertEquals("1.25", type("1.2.5").expr)
        assertEquals("7", type("07").expr)
        assertEquals("1+0.", type("1+.").expr)
    }

    @Test fun bracketsKey() {
        assertEquals("(2+3)", type("b2+3b").expr)
        assertEquals("2(", type("2b").expr)
        assertEquals("((", type("bb").expr)
    }

    @Test fun signKey() {
        assertEquals("−5", type("5s").expr)
        assertEquals("5", type("5ss").expr)
        assertEquals("2+(−3", type("2+3s").expr)
        assertEquals("2+3", type("2+3ss").expr)
    }

    @Test fun equalsAndCarry() {
        val e = type("2+3×4=")
        assertEquals("14", e.expr)
        assertEquals("14+1", type("2+3×4=+1").expr)
        assertEquals("9", type("2+3×4=9").expr)
        assertEquals("6", type("2+(1+3=").expr)
        assertEquals("8", type("5+3+=").expr)
    }

    @Test fun doneCarriesTheSum() {
        val e = Entry(); "12+".forEach { if (it.isDigit()) e.digit(it) else e.op(it) }; e.digit('3')
        val d = e.solve()!!
        assertEquals("12+3", d.expr); assertEquals("15", Fmt.show(d.result))
    }

    @Test fun backspace() {
        assertEquals("12", type("123<").expr)
        val e = Entry(); e.insert("sin("); e.back(); assertEquals("", e.expr)
    }

    @Test fun useAResult() {
        val e = type("5+"); e.use(BigDecimal("2.5")); assertEquals("5+2.5", e.expr)
        val f = type("5+"); f.use(BigDecimal("-2")); assertEquals("5+(−2)", f.expr)
        val g = type("9"); g.use(BigDecimal("3")); assertEquals("3", g.expr)
        assertEquals("3", Fmt.show(Calc.eval(f.expr)))
    }

    @Test fun bigAnswersCarryOn() {
        val e = Entry(); e.use(BigDecimal("1E20")); e.op('×'); e.digit('2')
        assertEquals("2E20", Fmt.show(Calc.eval(e.expr)))
    }
}

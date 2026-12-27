package com.cerniera.abaco

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/**
 * Abaco's arithmetic: exact decimals (BigDecimal, 34 digits), never doubles, so 0.1 + 0.2 is 0.3
 * and 1 acre is 4,046.8564224 m². Only the scientific functions (sin, ln and so on) go through
 * doubles, and their answers are cut to 15 significant figures so sin 180° reads 0.
 *
 * Percent follows Samsung's calculator, which Mechack used: 50 + 10% = 55, 200 − 10% = 180,
 * 50 × 10% = 5, and 10% alone is 0.1.
 */
object Calc {
    val MC: MathContext = MathContext.DECIMAL128

    class Problem(message: String) : Exception(message)

    enum class Angle { DEG, RAD }

    /** Evaluates [expr] as typed on the keys. Throws [Problem] with a message fit to show. */
    fun eval(expr: String, angle: Angle = Angle.DEG): BigDecimal = try {
        val p = Parser(Lexer.lex(expr), angle)
        val v = p.expression()
        if (!p.done()) throw Problem("Check the sum")
        v.n.round(MC)
    } catch (e: ArithmeticException) {
        // An exponent past BigDecimal's own limit (10^9999, then ^9999, then ^100): a word, never a crash
        throw Problem("Out of range")
    } catch (e: NumberFormatException) {
        throw Problem("Check the sum")
    }

    /** Beyond this the exact degree checks would expand the number digit by digit; doubles answer instead. */
    private val EXACT_LIMIT = BigDecimal("1E15")

    /** The live answer while typing: null when there's nothing worth showing yet. */
    fun preview(expr: String, angle: Angle = Angle.DEG): BigDecimal? {
        var e = expr.trimEnd()
        while (e.isNotEmpty() && e.last() in "+−×÷^(.") e = e.dropLast(1)
        if (e.isEmpty()) return null
        // A bare number needs no preview
        if (e.none { it in "+−×÷^%!√²πe(" } && !Lexer.FUNCS.any { e.contains(it) }) return null
        return runCatching { eval(e, angle) }.getOrNull()
    }

    // ---- Lexing ------------------------------------------------------------------------------

    sealed class Tok {
        data class Num(val v: BigDecimal) : Tok()
        data class Op(val c: Char) : Tok()
        data class Fn(val name: String) : Tok()
    }

    object Lexer {
        val FUNCS = listOf("asin", "acos", "atan", "sin", "cos", "tan", "ln", "log", "abs")

        fun lex(s: String): List<Tok> {
            val out = mutableListOf<Tok>()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == ' ' || c == ',' -> i++
                    c.isDigit() || c == '.' -> {
                        val st = i
                        while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == ',')) i++
                        val raw = s.substring(st, i).replace(",", "")
                        if (raw.count { it == '.' } > 1) throw Problem("Check the sum")
                        val clean = if (raw == ".") "0" else (if (raw.startsWith(".")) "0$raw" else raw).trimEnd('.')
                        // An answer carried on in exponent form: 1.2E20, 3E−12
                        var exp = ""
                        if (i < s.length && s[i] == 'E') {
                            var j = i + 1
                            if (j < s.length && (s[j] == '−' || s[j] == '-')) j++
                            val ds = j
                            while (j < s.length && s[j].isDigit()) j++
                            if (j > ds) { exp = "E" + s.substring(i + 1, j).replace('−', '-'); i = j }
                        }
                        out += Tok.Num(BigDecimal(clean + exp))
                    }
                    c == 'π' -> { out += Tok.Num(PI); i++ }
                    c == 'e' -> { out += Tok.Num(E); i++ }
                    c == '-' -> { out += Tok.Op('−'); i++ }
                    c == '*' -> { out += Tok.Op('×'); i++ }
                    c == '/' -> { out += Tok.Op('÷'); i++ }
                    c in "+−×÷^()%!√²" -> { out += Tok.Op(c); i++ }
                    else -> {
                        val f = FUNCS.firstOrNull { s.startsWith(it, i) } ?: throw Problem("Check the sum")
                        out += Tok.Fn(f); i += f.length
                    }
                }
            }
            return out
        }
    }

    val PI = BigDecimal("3.141592653589793238462643383279503")
    val E = BigDecimal("2.718281828459045235360287471352662")

    // ---- Parsing -----------------------------------------------------------------------------

    /** A value, and whether it was written as a percentage (so + and − can take it of the left). */
    private class V(val n: BigDecimal, val pct: Boolean = false)

    private class Parser(val t: List<Tok>, val angle: Angle) {
        var i = 0
        fun done() = i >= t.size
        fun peekOp(): Char? = (t.getOrNull(i) as? Tok.Op)?.c
        fun eat(c: Char): Boolean = if (peekOp() == c) { i++; true } else false

        fun expression(): V {
            var left = term()
            while (true) {
                val op = peekOp()
                if (op != '+' && op != '−') break
                i++
                val r = term()
                val right = if (r.pct) left.n.multiply(r.n, MC) else r.n
                left = V(if (op == '+') left.n.add(right, MC) else left.n.subtract(right, MC))
            }
            return left
        }

        /** Can a value start here? Then two values side by side multiply: 2(3), (2)(3), 2π, 3√4. */
        fun startsValue(): Boolean = when (val k = t.getOrNull(i)) {
            is Tok.Num, is Tok.Fn -> true
            is Tok.Op -> k.c == '(' || k.c == '√'
            null -> false
        }

        fun term(): V {
            var left = unary()
            while (true) {
                val op = peekOp()
                when {
                    op == '×' -> { i++; left = V(left.n.multiply(unary().n, MC)) }
                    op == '÷' -> {
                        i++
                        val d = unary().n
                        if (d.signum() == 0) throw Problem("Can't divide by 0")
                        left = V(left.n.divide(d, MC))
                    }
                    startsValue() -> left = V(left.n.multiply(unary().n, MC))
                    else -> return left
                }
            }
        }

        fun unary(): V = when {
            eat('−') -> unary().let { V(it.n.negate(), it.pct) }
            eat('+') -> unary()
            else -> power()
        }

        fun power(): V {
            val base = postfix()
            if (!eat('^')) return base
            val ex = unary().n
            return V(pow(base.n, ex))
        }

        fun postfix(): V {
            var v = primary()
            while (true) {
                v = when {
                    eat('!') -> V(factorial(v.n))
                    eat('²') -> V(v.n.multiply(v.n, MC))
                    eat('%') -> V(v.n.divide(BigDecimal(100), MC), pct = true)
                    else -> return v
                }
            }
        }

        fun primary(): V {
            when (val k = t.getOrNull(i)) {
                null -> throw Problem("Check the sum")
                is Tok.Num -> { i++; return V(k.v) }
                is Tok.Fn -> {
                    i++
                    val arg = if (eat('(')) expression().n.also { eat(')') } else postfix().n
                    return V(fn(k.name, arg))
                }
                is Tok.Op -> when (k.c) {
                    '(' -> {
                        i++
                        val v = expression()
                        eat(')') // an unclosed bracket is closed at the end, as Samsung does
                        return V(v.n)
                    }
                    '√' -> {
                        i++
                        val v = unary().n
                        if (v.signum() < 0) throw Problem("Can't take the root of a negative")
                        return V(v.sqrt(MC))
                    }
                    else -> throw Problem("Check the sum")
                }
            }
        }

        fun fn(name: String, x: BigDecimal): BigDecimal {
            val d = x.toDouble()
            val toRad = if (angle == Angle.DEG) Math.PI / 180.0 else 1.0
            val r = when (name) {
                "sin" -> exactTrig(x, 0) ?: Math.sin(d * toRad)
                "cos" -> exactTrig(x, 90) ?: Math.cos(d * toRad)
                "tan" -> {
                    if (angle == Angle.DEG && x.abs() < EXACT_LIMIT && x.remainder(BigDecimal(180)).abs().compareTo(BigDecimal(90)) == 0) throw Problem("Not defined")
                    (exactTrig(x, 0)?.let { s -> exactTrig(x, 90)?.let { c -> if (c == 0.0) throw Problem("Not defined") else s / c } }) ?: Math.tan(d * toRad)
                }
                "asin", "acos" -> {
                    if (d < -1 || d > 1) throw Problem("Out of range")
                    (if (name == "asin") Math.asin(d) else Math.acos(d)) / toRad
                }
                "atan" -> Math.atan(d) / toRad
                "ln" -> { if (x.signum() <= 0) throw Problem("Out of range"); Math.log(d) }
                "log" -> { if (x.signum() <= 0) throw Problem("Out of range"); exactLog10(x) ?: Math.log10(d) }
                "abs" -> return x.abs()
                else -> throw Problem("Check the sum")
            }
            if (r.isNaN() || r.isInfinite()) throw Problem("Out of range")
            // Floating-point dust (sin π in radians is 1.2E−16) reads as the 0 it means
            if (kotlin.math.abs(r) < 1e-13) return BigDecimal.ZERO
            return BigDecimal(r).round(MathContext(15)).stripTrailingZeros()
        }

        /** sin and cos at whole multiples of 30° (degrees only) are exact: no 1.2E−16 for sin 180°. */
        fun exactTrig(x: BigDecimal, shift: Int): Double? {
            if (angle != Angle.DEG || x.abs() >= EXACT_LIMIT) return null
            val deg = x.add(BigDecimal(shift))
            if (deg.remainder(BigDecimal(30)).signum() != 0) return null
            val k = deg.divide(BigDecimal(30)).toBigInteger().mod(BigInteger.valueOf(12)).toInt()
            return doubleArrayOf(0.0, 0.5, Math.sqrt(3.0) / 2, 1.0, Math.sqrt(3.0) / 2, 0.5, 0.0, -0.5, -Math.sqrt(3.0) / 2, -1.0, -Math.sqrt(3.0) / 2, -0.5)[k]
        }

        fun exactLog10(x: BigDecimal): Double? {
            val s = x.stripTrailingZeros()
            return if (s.unscaledValue().abs() == BigInteger.ONE) (-s.scale()).toDouble() else null
        }
    }

    fun pow(b: BigDecimal, e: BigDecimal): BigDecimal {
        val ei = runCatching { e.stripTrailingZeros().intValueExact() }.getOrNull()
        if (ei != null && kotlin.math.abs(ei) <= 9999) {
            if (ei < 0 && b.signum() == 0) throw Problem("Can't divide by 0")
            return if (ei >= 0) b.pow(ei, MC) else BigDecimal.ONE.divide(b.pow(-ei, MC), MC)
        }
        val r = Math.pow(b.toDouble(), e.toDouble())
        if (r.isNaN() || r.isInfinite()) throw Problem("Out of range")
        return BigDecimal(r).round(MathContext(15))
    }

    fun factorial(n: BigDecimal): BigDecimal {
        val k = runCatching { n.stripTrailingZeros().intValueExact() }.getOrNull()
        if (k == null || k < 0) throw Problem("Whole numbers only")
        if (k > 3000) throw Problem("Too large")
        var r = BigInteger.ONE
        for (j in 2..k) r = r.multiply(BigInteger.valueOf(j.toLong()))
        return BigDecimal(r).round(MC)
    }
}

/** How numbers read on screen: UK grouping, up to ten decimals, exponents only for the very large or small. */
object Fmt {
    fun show(v: BigDecimal, places: Int = 10): String {
        if (v.signum() == 0) return "0"
        val a = v.abs()
        // Exponent form for the very large, and for the small whenever ten places would drop its
        // figures (below 0.00001, where fewer than six would show): 1.23456789E−9 keeps all nine, where 0.0000000012 kept two
        if (a >= BigDecimal("1E15") || (a < BigDecimal("1E-5") && a.stripTrailingZeros().scale() > places)) {
            val r = v.round(MathContext(10)).stripTrailingZeros()
            val exp = r.precision() - r.scale() - 1
            val mant = r.movePointLeft(exp).stripTrailingZeros().toPlainString()
            return "${mant}E$exp".replace("-", "−")
        }
        val r = v.setScale(places, RoundingMode.HALF_UP).round(MathContext(15)).stripTrailingZeros()
        return group(if (r.scale() < 0) r.setScale(0).toPlainString() else r.toPlainString())
    }

    /** Every figure kept (34), in exponent form the keys can read back: carries an answer on exactly. */
    fun exact(v: BigDecimal): String {
        if (v.signum() == 0) return "0"
        val r = v.round(Calc.MC).stripTrailingZeros()
        val exp = r.precision() - r.scale() - 1
        val mant = r.movePointLeft(exp).stripTrailingZeros().toPlainString()
        return "${mant}E$exp".replace("-", "−")
    }

    /** Money: two places, grouped. */
    fun money(v: BigDecimal): String = group(v.setScale(2, RoundingMode.HALF_UP).toPlainString())

    /**
     * An amount of currency: two places, but never "0.00" for something that isn't nothing. Under
     * one, four figures are kept, so a yen in pounds or a pound in bitcoin can be read.
     */
    fun currency(v: BigDecimal): String = small(v, 2)

    /** A rate: four figures at least, so a small move shows; two places once it reaches the hundreds. */
    fun rate(v: BigDecimal): String = small(v, if (v.abs() >= BigDecimal(100)) 2 else 4)

    private fun small(v: BigDecimal, places: Int): String {
        if (v.signum() == 0 || v.abs() >= BigDecimal.ONE) return group(v.setScale(places, RoundingMode.HALF_UP).toPlainString())
        val r = v.round(MathContext(4)).stripTrailingZeros()
        return group(r.setScale(maxOf(2, r.scale())).toPlainString())
    }

    /** Adds thousands separators to the whole part of a plain number, keeping its sign and decimals. */
    fun group(plain: String): String {
        val neg = plain.startsWith("-")
        val body = plain.removePrefix("-")
        val whole = body.substringBefore('.')
        val frac = if (body.contains('.')) "." + body.substringAfter('.') else ""
        val g = whole.reversed().chunked(3).joinToString(",").reversed()
        return (if (neg) "−" else "") + g + frac
    }

    /** The expression as typed, with its numbers grouped: 12345+6 reads 12,345+6. */
    fun groupExpr(expr: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < expr.length) {
            if (expr[i].isDigit()) {
                val st = i
                while (i < expr.length && expr[i].isDigit()) i++
                val run = expr.substring(st, i)
                // Decimals and exponents are never grouped
                val prev = if (st > 0) expr[st - 1] else ' '
                val afterE = prev == 'E' || (prev == '−' && st > 1 && expr[st - 2] == 'E')
                sb.append(if (prev == '.' || afterE) run else group(run))
            } else { sb.append(expr[i]); i++ }
        }
        return sb.toString()
    }
}

package com.cerniera.abaco

import java.math.BigDecimal

/**
 * What each key does to the sum being typed, kept apart from the screen so it can be tested.
 * Follows Samsung's habits: a second operator replaces the first, ( ) opens or closes as fits,
 * ± flips the number under the cursor, and after = a digit starts afresh while an operator
 * carries the answer on.
 */
class Entry {
    var expr = ""
        private set
    /** Set after = until the next key, so the answer can be carried or replaced. */
    var answered = false
        private set
    var angle = Calc.Angle.DEG

    data class Done(val expr: String, val result: BigDecimal)

    private val ops = "+−×÷^"
    private val last: Char? get() = expr.lastOrNull()

    /**
     * The last answer as shown (ten places) and as worked (34 figures). While the sum still begins
     * with it, the worked one is used: 1 ÷ 3 =, then × 3 = gives 1, not 0.9999999999.
     */
    private var carried: Pair<String, BigDecimal>? = null

    fun set(s: String) { expr = s; answered = false; carried = null }

    /** The sum as it's worked: the carried answer in full where the screen shows it rounded. */
    private fun worked(e: String): String {
        val (shown, v) = carried ?: return e
        if (!e.startsWith(shown)) return e
        val next = e.getOrNull(shown.length)
        if (next != null && (next.isDigit() || next == '.' || next == 'E')) return e
        return Fmt.exact(v) + e.substring(shown.length)
    }

    /** Where the number at the end starts, or -1 if the sum doesn't end in a number. */
    private fun numberStart(): Int {
        var i = expr.length
        while (i > 0 && (expr[i - 1].isDigit() || expr[i - 1] == '.' || expr[i - 1] == 'E' ||
                (expr[i - 1] == '−' && i >= 2 && expr[i - 2] == 'E'))) i--
        return if (i == expr.length) -1 else i
    }

    private fun currentNumber(): String = numberStart().let { if (it < 0) "" else expr.substring(it) }

    /** Can a value be followed here by a postfix (%, !, ²) or an operator? */
    private fun endsValue() = last?.let { it.isDigit() || it == ')' || it == '%' || it == '!' || it == '²' || it == 'π' || it == 'e' || it == '.' } ?: false

    fun digit(d: Char) {
        if (answered) { expr = ""; answered = false }
        val n = currentNumber()
        if (n.count { it.isDigit() } >= 15 || n.contains('E')) return
        expr = if (n == "0") expr.dropLast(1) + d else expr + d
    }

    fun point() {
        if (answered) { expr = "0."; answered = false; return }
        val n = currentNumber()
        if (n.contains('.') || n.contains('E')) return
        expr += if (n.isEmpty()) "0." else "."
    }

    fun op(o: Char) {
        answered = false
        when {
            expr.isEmpty() -> if (o == '−') expr = "−"
            last == '(' -> if (o == '−') expr += "−"
            last!! in ops -> {
                // × − and ÷ − and ^ − make the next number negative; otherwise the new operator wins
                if (o == '−' && last != '−' && last != '+') expr += "−"
                else {
                    expr = expr.dropLast(1)
                    while (expr.isNotEmpty() && expr.last() in ops) expr = expr.dropLast(1)
                    expr += if (expr.isEmpty()) (if (o == '−') "−" else "") else o.toString()
                }
            }
            last == '.' -> expr = expr.dropLast(1) + o
            else -> expr += o
        }
    }

    fun postfix(p: Char) {
        answered = false
        if (endsValue()) { if (last == '.') expr = expr.dropLast(1); expr += p }
    }

    fun brackets() {
        answered = false
        val open = expr.count { it == '(' } - expr.count { it == ')' }
        expr += when {
            expr.isEmpty() || last!! in ops || last == '(' || last == '√' -> "("
            open > 0 -> ")"
            else -> "("
        }
    }

    /** Adds to the end without starting afresh, so 1/x after = works on the answer. */
    fun append(s: String) { answered = false; expr += s }

    /** 1/x on whatever the sum ends with. */
    fun reciprocal() { if (endsValue()) { if (last == '.') expr = expr.dropLast(1); append("^(−1)") } }

    fun open() { answered = false; expr += "(" }
    fun close() {
        answered = false
        if (expr.count { it == '(' } > expr.count { it == ')' } && endsValue()) expr += ")"
    }

    /** sin(, ln(, √, π, e: written in as they are, a value beside a value multiplies. */
    fun insert(s: String) {
        if (answered) { expr = ""; answered = false }
        expr += s
    }

    fun sign() {
        if (answered) answered = false
        val s = numberStart()
        if (s < 0) { if (expr.isEmpty()) expr = "−"; return }
        expr = when {
            s >= 2 && expr.substring(s - 2, s) == "(−" -> expr.removeRange(s - 2, s)
            s == 1 && expr[0] == '−' -> expr.substring(1)
            s == 0 -> "−$expr"
            else -> expr.substring(0, s) + "(−" + expr.substring(s)
        }
    }

    fun back() {
        answered = false
        if (expr.isEmpty()) return
        val fn = Calc.Lexer.FUNCS.firstOrNull { expr.endsWith("$it(") }
        expr = if (fn != null) expr.dropLast(fn.length + 1) else expr.dropLast(1)
    }

    fun clear() { expr = ""; answered = false; carried = null }

    /** = : the answer and the sum it came from, or a [Calc.Problem]. */
    fun solve(): Done? {
        if (expr.isEmpty() || answered) return null
        var e = expr
        while (e.isNotEmpty() && e.last() in ops) e = e.dropLast(1)
        val closing = e.count { it == '(' } - e.count { it == ')' }
        if (closing > 0) e += ")".repeat(closing)
        val r = Calc.eval(worked(e), angle)
        expr = plain(r)
        carried = expr to r
        answered = true
        return Done(e, r)
    }

    /** Uses a result (from the tape or the converter): replaces the sum, or follows an operator. */
    fun use(v: BigDecimal) {
        val p = plain(v)
        val follows = !answered && expr.isNotEmpty() && (last!! in ops || last == '(')
        expr = if (follows) expr + (if (v.signum() < 0) "($p)" else p) else p
        if (!follows) carried = p to v
        answered = false
    }

    val preview: BigDecimal? get() = if (answered || Calc.preview(expr, angle) == null) null else Calc.preview(worked(expr), angle)

    /** The sum's value as worked, carried answer in full: what M+ and M− take. */
    fun value(): BigDecimal? = if (expr.isEmpty()) null else runCatching { Calc.eval(worked(expr), angle) }.getOrNull()

    companion object {
        /** An answer as the keys would type it: no grouping, − for minus, E for the very large or small. */
        fun plain(v: BigDecimal): String = Fmt.show(v).replace(",", "")
    }
}

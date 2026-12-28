package com.cerniera.abaco

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Segmented
import com.cerniera.kit.Sheet
import com.cerniera.kit.eyebrow
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import java.math.BigDecimal
import android.window.OnBackInvokedDispatcher
import android.window.OnBackInvokedCallback
import android.os.Build

class AbacoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Light mode in the deeper day inks (Sveglia's): champagne, warnings and muted words all
        // read at 4.5:1 or better on ivory; dark mode is unchanged
        Kit.deepDay = true
        Crash.install(this, "Abaco")
    }
}

/**
 * Abaco: the family's calculator, replacing Samsung's (3 Dec 2026).
 *
 * Calculator: the tape above, the sum and its live answer, the keys below. Convert: Currency, the
 * eight unit kinds and Tip, each (but Tip) read off a slide rule. Every shape of the Fold:
 * - cover upright: one column, the keys at the foot within reach of a thumb;
 * - cover turned: the tape and sum on the left, the keys on the right;
 * - main screen, either way round: the tape (or the converter) in the left pane, the keys in the
 *   right, and only here the scientific keys (Mechack's choice, 3 Dec).
 * Nothing that matters scrolls out of view at rest.
 */
class MainActivity : Activity() {

    private enum class Mode { CALC, CONVERT }

    private val prefs by lazy { getSharedPreferences("abaco", MODE_PRIVATE) }
    private val entry = Entry()
    private val store by lazy { TapeStore(this) }
    private val lines by lazy { store.load() }
    private val rates by lazy { Rates(this) }
    private var table: Rates.Table? = null

    private var mode = Mode.CALC
    /** False between = and the next key: the answer is on screen, not yet in the history. */
    private var printed = true
    private var memory: BigDecimal? = null
    private var memLabel: TextView? = null
    private var memKeys: Keypad? = null
    private var inverse = false
    private var problem: String? = null

    // Converter: 0 Currency, 1..8 Units.KINDS, 9 Tip
    private var kind = 1
    private var cin = "1"
    private var tipPercent = "15"
    private var people = 1

    // Views of the current layout
    private lateinit var host: FrameLayout
    private var sum: TextView? = null
    private var answer: TextView? = null
    private var tape: TapeView? = null
    private var pad: Keypad? = null
    private var fromValue: TextView? = null
    private var toValue: TextView? = null
    private var rule: SlideRule? = null
    private var tipOut: LinearLayout? = null
    private var past: HistoryPanel? = null
    private var kinds: Choices? = null

    // Concentrato: how fast the keys are going
    private var lastKeyAt = 0L
    private var hush = 0f
    private var hushAnim: ValueAnimator? = null

    private val main get() = resources.configuration.smallestScreenWidthDp >= 600
    private val wide get() = resources.configuration.let { it.screenWidthDp > it.screenHeightDp } || main

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Crash.show(this, "Abaco")) return
        Kit.follow(this)
        Touch.start(this)
        // Edge to edge on every Android version (16 on the Fold enforces it; 13 doesn't), so the
        // bars are kept clear once, by the insets below, never twice
        window.setDecorFitsSystemWindows(false)
        entry.set(prefs.getString("expr", "") ?: "")
        entry.angle = if (prefs.getBoolean("rad", false)) Calc.Angle.RAD else Calc.Angle.DEG
        mode = if (prefs.getString("mode", "calc") == "convert") Mode.CONVERT else Mode.CALC
        kind = prefs.getInt("kind", 1).coerceIn(0, 9)
        cin = prefs.getString("cin", "1") ?: "1"
        memory = prefs.getString("mem", null)?.let { runCatching { BigDecimal(it) }.getOrNull() }
        tipPercent = prefs.getString("tip", "15") ?: "15"
        table = rates.table()
        host = FrameLayout(this).apply { setBackgroundColor(Kit.GROUND) }
        setContentView(host)
        // Once the window has its decor: before it, there's no controller to ask
        bars()
        opened(intent)
        render()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); opened(i); render() }

    /**
     * For the emulator walk: --es open convert|calc, --ei kind N. Debug builds only (Officina's and the
     * tests'): in the Play build no other app can type a sum or set a currency pair through the launcher.
     */
    private fun opened(i: Intent?) {
        if (!BuildConfig.DEBUG) return
        when (i?.getStringExtra("open")) {
            "convert" -> mode = Mode.CONVERT
            "calc" -> mode = Mode.CALC
            // For the Back test: a sheet up as Abaco opens
            "settings" -> host.post { settings() }
            "units" -> { mode = Mode.CONVERT; kind = 1; host.post { pick("from") } }
        }
        i?.getIntExtra("kind", -1)?.takeIf { it in 0..9 }?.let { kind = it }
        // --es pair GBP,JMD
        i?.getStringExtra("pair")?.split(",")?.takeIf { it.size == 2 }?.let { prefs.edit().putString("cur.from", it[0]).putString("cur.to", it[1]).apply() }
        // ASCII stands in for the signs, as a shell types them: x times, / divide, - minus;
        // P is M+, N is M−, R is MR, Z is MC, ~ is ±
        i?.getStringExtra("type")?.let { t ->
            entry.clear()
            t.forEach { c ->
                press(when (c) { 'x', '*' -> "×"; '/' -> "÷"; '-' -> "−"; 'P' -> "M+"; 'N' -> "M−"; 'R' -> "MR"; 'Z' -> "MC"; '~' -> "±"; else -> c.toString() }, quiet = true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (rates.stale(table)) refreshRates()
    }

    override fun onPause() {
        super.onPause()
        prefs.edit().putString("expr", entry.expr).putString("mode", if (mode == Mode.CALC) "calc" else "convert")
            .putInt("kind", kind).putString("cin", cin).putString("tip", tipPercent)
            .putBoolean("rad", entry.angle == Calc.Angle.RAD)
            .putString("mem", memory?.toPlainString()).apply()
    }

    /** The clock, battery and gesture bar drawn dark on the light ground and light on the dark one. */
    private fun bars() {
        val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (Kit.dark) 0 else light, light)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val wasDark = Kit.dark
        Kit.follow(this)
        bars()
        // A sheet is drawn once in its colours: on a change of light it closes rather than stay in the old ones
        if (wasDark != Kit.dark) openSheet?.dismiss()
        // Only a change the layout depends on rebuilds it. The system also calls here when its
        // taskbar or navigation bar comes and goes; the views already refit themselves for that,
        // and rebuilding would drop a drag or a loading history halfway
        if (shape() == drawn) return
        host.setBackgroundColor(Kit.GROUND)
        render()
    }

    /** A fetch under way, and how the last one ended: the Currency screen says both. */
    private var fetching = false
    private var ratesError: String? = null
    private var onRates: (() -> Unit)? = null

    private fun refreshRates() {
        if (fetching) return
        fetching = true
        onRates?.invoke()
        rates.refresh { t, err ->
            runOnUiThread {
                fetching = false
                ratesError = if (t == null) err ?: "Couldn't reach the rates" else null
                if (t != null) table = t
                onRates?.invoke()
                if (mode == Mode.CONVERT && kind == 0 && openSheet == null) render()
            }
        }
    }

    // ---- Layout -------------------------------------------------------------------------------

    /** Everything the choice of layout, its sizes and its colours come from. */
    private fun shape() = listOf(main, wide, Kit.dark, resources.configuration.densityDpi, resources.configuration.fontScale,
        resources.configuration.screenWidthDp, resources.configuration.screenHeightDp)
    private var drawn: List<Any> = emptyList()

    /**
     * How far each screen has had to tighten to fit this phone (28 Dec 2026). Every screen is drawn
     * at its fullest first; if anything would be cut or would need scrolling, it is drawn again a
     * step tighter, up to four: closer rows, shorter keys, the past year as its figures alone, a
     * smaller slide rule. Kept per screen until the phone's shape, text size or colours change.
     */
    private val fits = HashMap<String, Int>()
    private var level = 0
    private var convScroll: ScrollView? = null

    private fun render() {
        if (drawn != shape()) fits.clear()
        drawn = shape()
        val key = "$mode/${if (mode == Mode.CONVERT) kind else 0}"
        level = fits[key] ?: 0
        convScroll = null
        onRates = null
        host.removeAllViews()
        sum = null; answer = null; tape = null; pad = null; memLabel = null; memKeys = null; fromValue = null; toValue = null; rule = null; tipOut = null; past = null; kinds = null
        val content = if (mode == Mode.CALC) calcLayout() else convertLayout()
        content.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left + px(8), b.top, b.right + px(8), b.bottom + px(6))
            WindowInsets.CONSUMED
        }
        host.addView(content, FrameLayout.LayoutParams(-1, -1))
        content.requestApplyInsets()
        if (mode == Mode.CALC) refreshSum() else refreshConvert()
        record(content)
        content.post { fit(content, key) }
    }

    /** After layout: if this screen doesn't fit the phone, it is drawn again a step tighter. */
    private fun fit(content: View, key: String) {
        if (host.childCount == 0 || host.getChildAt(0) !== content || content.height == 0) return
        if (level < 4 && overflows(content)) { fits[key] = level + 1; render() }
    }

    private fun overflows(content: View): Boolean {
        convScroll?.let { s -> if (s.childCount > 0 && s.getChildAt(0).height > s.height + 2) return true }
        past?.let { p -> if (p.childCount > 0 && p.getChildAt(p.childCount - 1).bottom > p.height + 2) return true }
        val keys = pad ?: return false
        val k = IntArray(2).also { keys.getLocationInWindow(it) }
        val c = IntArray(2).also { content.getLocationInWindow(it) }
        if (k[1] + keys.height > c[1] + content.height - content.paddingBottom + 2) return true
        // The upright calculator: the keys may not squeeze the history out of sight
        return mode == Mode.CALC && !wide && (tape?.height ?: 0) < px(40)
    }

    /** The keys' height for their width at this level of tightness, never under 48 dp a row. */
    private fun aspectFor(base: Float, floor: Float) = (base - 0.07f * level).coerceAtLeast(floor)

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun calcLayout(): View {
        val t = TapeView(this, use = { l -> commit(); entry.use(l.result); problem = null; refreshSum() }, torn = { lines.clear(); printed = true; store.save(lines) }, share = { shareTape() })
        // The sum just answered is on screen; it joins the history when the next one starts
        t.show(if (printed) lines else lines.dropLast(1))
        tape = t
        val keys = Keypad(this, if (main) SCI_ROWS else BASIC_ROWS) { press(it) }.apply {
            label = { id -> keyLabel(id) }
            say = { id ->
                when (id) {
                    "sin" -> if (inverse) "Inverse sine" else null
                    "cos" -> if (inverse) "Inverse cosine" else null
                    "tan" -> if (inverse) "Inverse tangent" else null
                    "Inv" -> if (inverse) "Inverse functions, on" else "Inverse functions, off"
                    else -> null
                }
            }
            aspect = aspectFor(0.82f, 0.6f)
        }
        pad = keys
        val mem = memoryRow()
        val readout = readout()
        return when {
            // Cover, upright: one column, the keys at the foot
            !wide -> column().apply {
                addView(bar(48), LinearLayout.LayoutParams(-1, -2))
                addView(t, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(readout, LinearLayout.LayoutParams(-1, -2))
                addView(mem, LinearLayout.LayoutParams(-1, px(48)))
                addView(keys, LinearLayout.LayoutParams(-1, -2))
            }
            // Cover, turned: history and the sum left, the keys right
            !main -> row().apply {
                addView(column().apply {
                    addView(bar(48), LinearLayout.LayoutParams(-1, -2))
                    addView(t, LinearLayout.LayoutParams(-1, 0, 1f))
                    addView(readout, LinearLayout.LayoutParams(-1, -2))
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(12) })
                addView(column().apply {
                    gravity = Gravity.BOTTOM
                    addView(mem, LinearLayout.LayoutParams(-1, px(48)))
                    addView(keys, LinearLayout.LayoutParams(-1, -2))
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }
            // Main screen, either way round: the head across the top; history in a narrow column
            // on the left; the sum and the scientific keys filling everything else, top to bottom
            else -> column().apply {
                addView(bar(52), LinearLayout.LayoutParams(-1, -2))
                addView(row().apply {
                    addView(t, LinearLayout.LayoutParams(0, -1, 0.42f).apply { marginEnd = px(16) })
                    addView(column().apply {
                        addView(readout, LinearLayout.LayoutParams(-1, -2))
                        addView(mem, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(4) })
                        addView(keys, LinearLayout.LayoutParams(-1, 0, 1f))
                    }, LinearLayout.LayoutParams(0, -1, 1.58f))
                }, LinearLayout.LayoutParams(-1, 0, 1f))
            }
        }
    }

    /** MC MR M+ M−: a slim row over the keys. MR and MC stay faint while memory is empty. */
    private fun memoryRow(): View = Keypad(this, listOf(listOf("MC", "MR", "M+", "M−"))) { press(it) }.apply {
        look = { Keypad.Look.FN }
        dim = { id -> memory == null && (id == "MC" || id == "MR") }
        memKeys = this
    }

    /** The sum as typed (large, shrinking to fit) and, under it, the live answer or what's wrong. */
    private fun readout(): View = column().apply {
        gravity = Gravity.END
        setPadding(px(10), px(6), px(10), px(4))
        val big = if (main) 72 else if (wide) 40 else 52
        memLabel = text("", 14f, Kit.CHAMPAGNE, 500).apply { gravity = Gravity.START; isSingleLine = true }
        addView(memLabel, LinearLayout.LayoutParams(-1, -2))
        val s = text("", 46f, Kit.INK, 350).apply {
            gravity = Gravity.END or Gravity.BOTTOM
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(22, big, 1, TypedValue.COMPLEX_UNIT_SP)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        // Polite: TalkBack reads the live answer, and what's wrong ("Can't divide by 0") as it appears
        val a = text("", if (main) 28f else 22f, Kit.MUTED, 400).apply { gravity = Gravity.END; isSingleLine = true; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        addView(s, LinearLayout.LayoutParams(-1, px(if (main) 160 else if (wide) 96 else 112)))
        addView(a, LinearLayout.LayoutParams(-1, -2))
        sum = s; answer = a
    }

    /** The head: Calculator and Convert, the angle (main screen), and Settings, named in words. */
    private fun bar(tall: Int): View = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(6), 0, 0, 0)
        // [tall] dp at least, more if larger text needs it; its words follow larger text to 1.3 times,
        // so Calculator, Convert and Settings still share one line on the cover
        minimumHeight = px(tall)
        val f = capped(this@MainActivity)
        fun TextView.fit(sp: Float) = setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp * f)
        fun tab(label: String, m: Mode) = text(label, 16f, if (mode == m) Kit.INK else Kit.MUTED, if (mode == m) 500 else 400).apply {
            fit(16f)
            setPadding(px(8), px(10), px(10), px(10))
            isClickable = true
            contentDescription = label + if (mode == m) ", selected" else ""
            setOnClickListener { if (mode != m) { Touch.choose(); commit(); mode = m; render() } }
            pressable()
        }
        addView(tab("Calculator", Mode.CALC))
        addView(tab("Convert", Mode.CONVERT))
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        if (main && mode == Mode.CALC) addView(text(if (entry.angle == Calc.Angle.DEG) "Deg" else "Rad", 14f, Kit.CHAMPAGNE, 500).apply {
            fit(14f)
            setPadding(px(12), px(10), px(12), px(10))
            contentDescription = if (entry.angle == Calc.Angle.DEG) "Angles in degrees. Tap for radians" else "Angles in radians. Tap for degrees"
            isClickable = true
            setOnClickListener {
                entry.angle = if (entry.angle == Calc.Angle.DEG) Calc.Angle.RAD else Calc.Angle.DEG
                Touch.choose(); render()
            }
        })
        addView(text("Settings", 14f, Kit.CHAMPAGNE, 500).apply {
            fit(14f)
            // The pill is drawn as it always was; the word itself stands the bar's full height, 48 dp
            // or more, so the whole of it answers (and Google's checks measure it so)
            gravity = Gravity.CENTER
            setPadding(px(14), 0, px(14), 0)
            addOnLayoutChangeListener { v, _, t, _, b, _, ot, _, ob ->
                if (b - t == ob - ot && v.background != null) return@addOnLayoutChangeListener
                val pill = (v as TextView).lineHeight + px(14)
                val inset = ((b - t - pill) / 2).coerceAtLeast(0)
                v.background = android.graphics.drawable.InsetDrawable(rounded(0, px(18).toFloat(), Kit.HAIRLINE, px(1)), 0, inset, 0, inset)
                // An InsetDrawable hands its insets to the view as padding: the word's own room is put back
                v.setPadding(px(14), 0, px(14), 0)
            }
            isClickable = true
            contentDescription = "Settings"
            setOnClickListener { Touch.choose(); settings() }
            pressable()
        }, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(6); marginEnd = px(4) })
        // The words answer the bar's full height and 48 dp across (Reach)
        Reach.children(this)
    }

    // ---- Calculator -----------------------------------------------------------------------------

    private fun keyLabel(id: String): String = when (id) {
        "sin", "cos", "tan" -> if (inverse) "$id⁻¹" else id
        "xʸ" -> "xʸ"; "x²" -> "x²"; "x!" -> "x!"; "1/x" -> "1/x"
        else -> id
    }

    private fun press(id: String, quiet: Boolean = false) {
        if (!quiet) pace()
        if (mode == Mode.CONVERT) { convertKey(id); return }
        if (id.startsWith("M")) { memoryKey(id); return }
        problem = null
        val was = entry.expr
        try {
            when (id) {
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9" -> entry.digit(id[0])
                "." -> entry.point()
                "+", "−", "×", "÷" -> entry.op(id[0])
                "%" -> entry.postfix('%')
                "()" -> entry.brackets()
                "⌫" -> entry.back()
                "C" -> entry.clear()
                "±" -> entry.sign()
                "=" -> {
                    commit()
                    entry.solve()?.let { d ->
                        // Kept straight away, shown in the history once the next sum starts
                        lines += Line(d.expr, d.result, System.currentTimeMillis())
                        store.save(lines); printed = false
                        settle()
                    }
                }
                "sin", "cos", "tan" -> entry.insert((if (inverse) "a$id" else id) + "(")
                "ln", "log" -> entry.insert("$id(")
                "|x|" -> entry.insert("abs(")
                "√" -> entry.insert("√")
                "π" -> entry.insert("π")
                "e" -> entry.insert("e")
                "x²" -> entry.postfix('²')
                "x!" -> entry.postfix('!')
                "xʸ" -> entry.op('^')
                "1/x" -> entry.reciprocal()
                "Inv" -> { inverse = !inverse; pad?.invalidate() }
            }
        } catch (p: Calc.Problem) {
            problem = p.message
        }
        if (id == "=" && problem != null) Touch.refuse()
        if (!entry.answered) commit()
        if (was != entry.expr || problem != null || id == "=") refreshSum()
    }

    /** Moves the last answer into the history, once the screen has moved on from it. */
    private fun commit() {
        if (printed) return
        printed = true
        lines.lastOrNull()?.let { tape?.print(it) }
    }

    /** What M+ and M− take: the answer on screen, or the live answer of the sum being typed. */
    private fun shown(): BigDecimal? = when {
        entry.expr.isEmpty() -> null
        entry.answered -> entry.value()
        else -> entry.preview ?: entry.value()
    }

    private fun memoryKey(id: String) {
        when (id) {
            "MC" -> memory = null
            "MR" -> memory?.let { commit(); entry.use(it); problem = null }
            "M+", "M−" -> shown()?.let { v ->
                val m = (memory ?: BigDecimal.ZERO).let { if (id == "M+") it.add(v, Calc.MC) else it.subtract(v, Calc.MC) }
                memory = m
            }
        }
        memKeys?.invalidate()
        refreshSum()
    }

    private fun refreshSum() {
        memLabel?.let { it.text = memory?.let { m -> "M  " + Fmt.show(m) } ?: ""; it.contentDescription = memory?.let { m -> "Memory holds ${Fmt.show(m)}" } }
        val s = sum ?: return
        s.text = Fmt.groupExpr(entry.expr).ifEmpty { "0" }
        s.setTextColor(if (entry.expr.isEmpty()) Kit.MUTED else Kit.INK)
        val a = answer ?: return
        when {
            problem != null -> { a.text = problem; a.setTextColor(Kit.WARN) }
            else -> { a.text = entry.preview?.let { "= " + Fmt.show(it) } ?: ""; a.setTextColor(Kit.MUTED) }
        }
        a.contentDescription = a.text
    }

    /** = : the answer grows into its place on the family's curve. */
    private fun settle() {
        val s = sum ?: return
        s.scaleX = 0.94f; s.scaleY = 0.94f; s.pivotX = s.width.toFloat(); s.pivotY = s.height.toFloat()
        s.animate().scaleX(1f).scaleY(1f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).start()
    }

    /** Concentrato: keys pressed faster than about three a second quiet the tape and the labels. */
    private fun pace() {
        val now = SystemClock.uptimeMillis()
        val dt = now - lastKeyAt
        lastKeyAt = now
        if (dt in 1..320) fadeTo(1f)
        host.removeCallbacks(rest)
        host.postDelayed(rest, 900)
    }

    private val rest = Runnable { fadeTo(0f) }

    private fun fadeTo(to: Float) {
        if (hush == to) return
        hushAnim?.cancel()
        hushAnim = ValueAnimator.ofFloat(hush, to).apply {
            duration = if (to > 0f) Kit.QUICK else Kit.GLIDE
            interpolator = Kit.ease
            addUpdateListener { hush = it.animatedValue as Float; tape?.hush(hush); pad?.hush = hush }
            start()
        }
    }

    private fun shareTape() {
        if (lines.isEmpty()) return
        val body = lines.joinToString("\n") { "${Fmt.groupExpr(it.expr)} = ${Fmt.show(it.result)}" }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), "Share the history"))
    }

    // ---- Converter ------------------------------------------------------------------------------

    private val kindNames = listOf("Currency") + Units.KINDS.map { it.name } + "Tip"
    private val unitKind get() = Units.KINDS.getOrNull(kind - 1)

    private fun unitIndex(which: String, k: Kind) = prefs.getInt("${k.name}.$which", if (which == "from") k.from else k.to).coerceIn(0, k.units.size - 1)
    /** The saved currency; one no longer in the day's rates gives way to the pound or the euro, never a false 1:1 rule. */
    private fun currency(which: String): String {
        val fallback = if (which == "from") "GBP" else "EUR"
        val code = prefs.getString("cur.$which", fallback)!!
        val r = table?.rates ?: return code
        return if (code in r) code else if (fallback in r) fallback else r.keys.first()
    }

    private fun convertLayout(): View {
        val panel = column()
        kinds = Choices(this, kindNames, kind, wide && !main, slim = level >= 3) { i -> kind = i; cin = if (i == 9) "" else "1"; render() }
        panel.addView(kinds, LinearLayout.LayoutParams(-1, -2).apply { val tight = wide && !main && kind == 0; topMargin = px(if (tight) REACH_PAD else 4) - px(REACH_PAD); bottomMargin = px(if (tight || level >= 2) 4 else 10) - px(REACH_PAD) })
        if (kind == 9) panel.addView(tipPanel()) else panel.addView(rulePanel(), LinearLayout.LayoutParams(-1, 0, 1f))
        val scroller = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = true; addView(panel) }
        convScroll = scroller
        val keys = Keypad(this, CONVERT_ROWS) { press(it) }.apply {
            label = { id -> if (id == "use") "Use" else id }
            look = { id ->
                when {
                    id.length == 1 && (id[0].isDigit() || id == ".") -> Keypad.Look.DIGIT
                    id == "use" -> Keypad.Look.EQUALS
                    else -> Keypad.Look.FN
                }
            }
            aspect = aspectFor(0.72f, 0.56f)
        }
        pad = keys
        return if (!wide) column().apply {
            addView(bar(48), LinearLayout.LayoutParams(-1, -2))
            addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(keys, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        } else row().apply {
            addView(column().apply {
                addView(bar(48), LinearLayout.LayoutParams(-1, -2))
                addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(12) })
            addView(column().apply {
                gravity = Gravity.BOTTOM
                // On the main screen the keys take the pane's full height; on the turned cover they fit it
                addView(keys, LinearLayout.LayoutParams(-1, if (main) 0 else -2, if (main) 1f else 0f).apply { if (main) topMargin = px(52) })
            }, LinearLayout.LayoutParams(0, -1, if (main) 1f else 0.9f))
        }
    }

    private fun unitButton(name: String, symbol: String, which: String): View = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(name, 15f, Kit.CHAMPAGNE, 500).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f * capped(this@MainActivity)) })
        addView(text("  ▾", 12f, Kit.CHAMPAGNE).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f * capped(this@MainActivity)) })
        setPadding(px(4), px(8), px(8), px(4))
        isClickable = true
        contentDescription = "$name. Change the unit"
        setOnClickListener { Touch.choose(); pick(which) }
        pressable()
        tag = symbol
    }

    private fun rulePanel(): View = column().apply {
        if (kind == 0 && (table?.rates?.size ?: 0) < 2) {
            // The first fetch: what's happening says so, and a failed try says why
            val state = text("", 14f, Kit.CHAMPAGNE, 500)
            fun say() {
                state.text = if (fetching) "Fetching…" else ratesError ?: "Try again"
                state.setTextColor(if (!fetching && ratesError != null) Kit.WARN else Kit.CHAMPAGNE)
            }
            say()
            onRates = { say() }
            addView(Card(this@MainActivity).apply {
                row(Row(this@MainActivity, "Rates need a connection once", "Abaco fetches the day's rates from Frankfurter and keeps them, so currency works offline afterwards.", state) { refreshRates() })
            })
            return@apply
        }
        val (fromName, toName) = names()
        // The turned cover is short: with the past year to fit as well, each currency and its amount share a line
        val short = wide && !main && kind == 0
        // On the upright cover too, where the converters now stand in two rows above
        // and on any phone short for room, every converter
        val shared = !main && (kind == 0 || level >= 2)
        // A cover shorter than the Fold's (an S22 Ultra) gives up a little everywhere, so the past still fits
        val snug = !main && (level >= 1 || kind == 0 && resources.configuration.screenHeightDp < (if (wide) 400 else 860))
        fun amount(button: View, value: TextView) {
            value.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(18, if (short) 32 else 40, 1, TypedValue.COMPLEX_UNIT_SP) }
            if (shared) addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(button, LinearLayout.LayoutParams(-2, -1))
                addView(value, LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, px(if (short) (if (snug) 42 else 44) else if (snug) 48 else 54)))
            else { addView(button); addView(value, LinearLayout.LayoutParams(-1, px(54))) }
        }
        fromValue = text("", 40f, Kit.INK, 350)
        val fromButton = unitButton(fromName.first, fromName.second, "from")
        amount(fromButton, fromValue!!)
        rule = SlideRule(this@MainActivity) { v -> if (v.isFinite()) { cin = Entry.plain(BigDecimal(v).round(java.math.MathContext(12))); refreshConvert(fromRule = true) } }
        rule?.spoken = { "${fromValue?.contentDescription}, is ${toValue?.contentDescription}" }
        addView(rule, LinearLayout.LayoutParams(-1, px(if (level >= 4) 50 else if (level >= 3) 56 else if (wide && !main) (if (snug) 62 else 78) else if (snug) 86 else 104)).apply { topMargin = px(if (short || level >= 3) 0 else 6); bottomMargin = px(if (short || level >= 3) 0 else 6) })
        toValue = text("", 40f, Kit.INK, 450)
        val toButton = unitButton(toName.first, toName.second, "to")
        amount(toButton, toValue!!)
        Reach.on(this) { listOf(fromButton, toButton) }
        if (kind == 0) table?.let { t ->
            // Old rates kept because the refresh failed are said to be old, not passed off as today's
            val offline = !fetching && ratesError != null && rates.stale(t)
            val dated = (if (offline) "Offline · rates of " else "Rates of ") + "${Rates.shortDate(t.date)} · Frankfurter"
            val alone = fromName.first == toName.first
            if ((!short || alone) && level < 3) addView(text(dated, 12f, if (offline) Kit.WARN else Kit.MUTED).apply { gravity = Gravity.END; setPadding(0, px(if (short) 0 else 4), px(4), 0) })
            if (!alone) {
                val panel = HistoryPanel(this@MainActivity, fromName.first, toName.first, short, snug, dated, period(), { p -> prefs.edit().putString("cur.period", p.name).apply() }) { loadPast() }
                past = panel
                // Tight for room, the past year keeps its figures and lets its line go
                if (level >= 2) panel.figuresOnly()
                addView(panel, LinearLayout.LayoutParams(-1, if (level >= 2) -2 else 0, if (level >= 2) 0f else 1f).apply { topMargin = px(if (short) 0 else if (snug) 2 else 8) })
                loadPast()
            }
        }
    }

    private fun period(): Period = Period.values().firstOrNull { it.name == prefs.getString("cur.period", null) } ?: Period.MONTH

    /** The pair's past year into the panel on screen, unless the screen has moved on by then. */
    private fun loadPast() {
        val panel = past ?: return
        val t = table ?: return
        rates.history(currency("from"), currency("to"), t,
            found = { s -> runOnUiThread { if (past === panel) panel.show(s) } },
            failed = { runOnUiThread { if (past === panel) panel.failed() } })
    }

    /** (name, symbol) of the two units on show. */
    private fun names(): Pair<Pair<String, String>, Pair<String, String>> {
        if (kind == 0) {
            val f = currency("from"); val t = currency("to")
            return (f to f) to (t to t)
        }
        val k = unitKind!!
        val a = k.units[unitIndex("from", k)]; val b = k.units[unitIndex("to", k)]
        return (a.name to a.symbol) to (b.name to b.symbol)
    }

    private fun converted(v: BigDecimal): BigDecimal? {
        if (kind == 0) {
            val t = table ?: return null
            val a = t.rates[currency("from")] ?: return null; val b = t.rates[currency("to")] ?: return null
            return Money.convert(v, a, b)
        }
        val k = unitKind ?: return null
        return Units.convert(k, k.units[unitIndex("from", k)], k.units[unitIndex("to", k)], v)
    }

    private fun ratioOffset(): Pair<Double, Double> {
        val zero = converted(BigDecimal.ZERO)?.toDouble() ?: 0.0
        val one = converted(BigDecimal.ONE)?.toDouble() ?: 1.0
        val ratio = one - zero
        return (if (ratio.isFinite() && ratio != 0.0) ratio else 1.0) to (if (zero.isFinite()) zero else 0.0)
    }

    private fun inputValue(): BigDecimal = runCatching { BigDecimal(cin.replace('−', '-').ifEmpty { "0" }.trimEnd('.')) }.getOrDefault(BigDecimal.ZERO)

    private fun refreshConvert(fromRule: Boolean = false) {
        if (kind == 9) { refreshTip(); return }
        val v = inputValue()
        val out = converted(v)
        fromValue?.text = Fmt.groupExpr(cin.ifEmpty { "0" })
        toValue?.text = out?.let { if (kind == 0) Fmt.currency(it) else Fmt.show(it) } ?: "—"
        val (fs, ts) = names().let { it.first.second to it.second.second }
        fromValue?.contentDescription = "${fromValue?.text} $fs"; toValue?.contentDescription = "${toValue?.text} $ts"
        if (!fromRule) rule?.let { r -> val (ratio, off) = ratioOffset(); v.toDouble().takeIf { it.isFinite() }?.let { r.set(it, ratio, off) } }
    }

    private fun convertKey(id: String) {
        when (id) {
            // A value the slide rule left in exponent form (1.02E15) is typed over, never added to:
            // a digit after it would land in the exponent
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9" -> {
                if (cin.contains('E')) cin = ""
                if (cin.count { it.isDigit() } < 15) cin = if (cin == "0") id else cin + id
            }
            "." -> {
                if (cin.contains('E')) cin = ""
                if (!cin.contains('.')) cin = if (cin.isEmpty() || cin == "−") "${cin}0." else "$cin."
            }
            "⌫" -> cin = if (cin.contains('E')) "" else cin.dropLast(1)
            "C" -> cin = ""
            // A bill is never below nothing, and Tip has nothing to turn round
            "±" -> { if (kind == 9) { Touch.refuse(); return }; cin = if (cin.startsWith("−")) cin.drop(1) else "−$cin" }
            "⇅" -> { if (kind == 9) { Touch.refuse(); return }; swap() }
            "use" -> {
                commit()
                val r = if (kind == 9) inputValue().let { Tip.of(it, BigDecimal(tipPercent), people).each } else converted(inputValue())
                r?.let { entry.use(it.stripTrailingZeros()); mode = Mode.CALC; render() }
                return
            }
        }
        refreshConvert()
    }

    private fun swap() {
        if (kind == 0) {
            val f = currency("from"); val t = currency("to")
            prefs.edit().putString("cur.from", t).putString("cur.to", f).apply()
        } else unitKind?.let { k ->
            val f = unitIndex("from", k); val t = unitIndex("to", k)
            prefs.edit().putInt("${k.name}.from", t).putInt("${k.name}.to", f).apply()
        }
        render()
    }

    /** Choosing a unit: a sheet of the kind's units, the current one marked. */
    private fun pick(which: String) {
        sheet(if (which == "from") "Convert from" else "Convert to") { sheet ->
            if (kind == 0) {
                val t = table ?: return@sheet
                val recent = (prefs.getString("cur.recent", "") ?: "").split(",").filter { it.isNotEmpty() }
                val was = currency(which)
                CurrencyPicker(this, sheet, t, Rates.FIRST + recent, was) { code ->
                    val rec = (listOf(code) + recent).distinct().take(6).joinToString(",")
                    val other = if (which == "from") "to" else "from"
                    val e = prefs.edit().putString("cur.recent", rec)
                    // Choosing the currency already on the other side means turning the pair round
                    if (code == currency(other)) e.putString("cur.$other", was)
                    e.putString("cur.$which", code).apply()
                    render()
                }
            } else {
                val card = Card(this)
                val k = unitKind ?: return@sheet
                val now = unitIndex(which, k)
                k.units.forEachIndexed { i, u ->
                    card.row(Row(this, u.name, u.symbol, if (i == now) text("✓", 16f, Kit.CHAMPAGNE, 500) else null) {
                        prefs.edit().putInt("${k.name}.$which", i).apply(); Touch.choose(); sheet.dismiss(); render()
                    })
                }
                sheet.body.addView(card)
            }
        }
    }

    // ---- Tip --------------------------------------------------------------------------------------

    private val tipChoices = listOf("10", "12.5", "15", "18", "20")

    private fun tipPanel(): View = column().apply {
        // The turned cover is short: the headings go and the answers move up under the subtotal,
        // so everything is in view at rest
        val short = wide && !main || level >= 2
        if (!short) addView(eyebrow("Subtotal"))
        fromValue = text("", 40f, Kit.INK, 350).apply {
            gravity = Gravity.END; maxLines = 1; contentDescription = "Subtotal"
            setAutoSizeTextTypeUniformWithConfiguration(20, if (short) 34 else 40, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        addView(fromValue, LinearLayout.LayoutParams(-1, px(if (level >= 3) 40 else if (short) 44 else 54)))
        val answers = column().apply { setPadding(0, px(if (short) 2 else 10), 0, 0) }
        tipOut = answers
        if (short) addView(answers)
        if (!short) addView(eyebrow("Tip"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8) })
        addView(Choices(this@MainActivity, tipChoices.map { "$it%" }, tipChoices.indexOf(tipPercent).coerceAtLeast(0), wide && !main, slim = level >= 3) { i -> tipPercent = tipChoices[i]; refreshTip() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(if (short) 8 else 6) - px(REACH_PAD); bottomMargin = -px(REACH_PAD) })
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            // 2 dp kept below and beside, so the steppers' 48 dp (a 44 dp ring) isn't clipped at the row's edge
            setPadding(0, px(if (short) 6 else 10), px(2), px(2))
            addView(eyebrow("Split between"), LinearLayout.LayoutParams(0, -2, 1f))
            val n = text("$people", 20f, Kit.INK, 450).apply { gravity = Gravity.CENTER; contentDescription = "$people people" }
            fun step(s: String, d: Int, say: String) = text(s, 22f, Kit.CHAMPAGNE, 500).apply {
                gravity = Gravity.CENTER; contentDescription = say; isClickable = true
                // The ring stays 44 dp; the key answers 48 dp (Reach)
                background = android.graphics.drawable.InsetDrawable(rounded(0, px(22).toFloat(), Kit.HAIRLINE, px(1)), px(2))
                setOnClickListener {
                    val was = people
                    people = (people + d).coerceIn(1, 99); n.text = "$people"; n.contentDescription = "$people people"
                    if (people == was) Touch.refuse() else Touch.choose(); refreshTip()
                }
            }
            addView(step("−", -1, "One fewer"), LinearLayout.LayoutParams(px(44) + 2 * px(2), px(44) + 2 * px(2)).apply { setMargins(-px(2), -px(2), -px(2), -px(2)) })
            addView(n, LinearLayout.LayoutParams(px(48), -2))
            addView(step("+", 1, "One more"), LinearLayout.LayoutParams(px(44) + 2 * px(2), px(44) + 2 * px(2)).apply { setMargins(-px(2), -px(2), -px(2), -px(2)) })
        })
        if (!short) addView(answers)
    }

    private fun refreshTip() {
        fromValue?.text = Fmt.groupExpr(cin.ifEmpty { "0" })
        val out = tipOut ?: return
        out.removeAllViews()
        val r = Tip.of(inputValue(), BigDecimal(tipPercent), people)
        // One row of three figures, so the answers stay in view above the keys on the cover
        fun cell(label: String, v: BigDecimal, strong: Boolean) = column().apply {
            gravity = Gravity.END
            addView(text(label, 13f, Kit.MUTED).apply { gravity = Gravity.END })
            addView(text(Fmt.money(v), if (strong) 28f else 22f, if (strong) Kit.INK else Kit.INK, if (strong) 450 else 400).apply {
                gravity = Gravity.END; maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(14, if (strong) 28 else 22, 1, TypedValue.COMPLEX_UNIT_SP)
            }, LinearLayout.LayoutParams(-1, px(if (strong) 38 else 32)))
            contentDescription = "$label ${Fmt.money(v)}"
        }
        out.addView(row().apply {
            addView(cell("Tip", r.tip, false), LinearLayout.LayoutParams(0, -2, 1f))
            addView(cell("Total", r.total, people == 1), LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginStart = px(8) })
            if (people > 1) addView(cell("Each", r.each, true), LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginStart = px(8) })
        })
    }

    // ---- Sheets and Back ----------------------------------------------------------------------------

    /** The sheet that's up, if any: Back closes it rather than Abaco. */
    private var openSheet: Sheet? = null

    /**
     * A Kit sheet that Back closes. An app built for Android 16 is never sent onBackPressed there, so
     * from Android 13 each sheet asks for Back itself and gives it up once closed (Cielo's fix, 22 Dec
     * 2026: Back in a sheet closed the whole app). Android 12 still comes through onBackPressed below.
     */
    private fun sheet(title: String, build: (Sheet) -> Unit): Sheet {
        var back: OnBackInvokedCallback? = null
        lateinit var s: Sheet
        s = Sheet.show(this, title, onClose = {
            back?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            back = null
            if (openSheet === s) { openSheet = null; host.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO }
        }) { built -> build(built) }
        openSheet = s
        // The sheet rises from the very bottom of the window: with three-button navigation (a Flip 7,
        // an S22 Ultra) its last lines sat under the buttons. Its panel ends above the navigation bar
        (s.body.parent?.parent as? View)?.let { panel ->
            val nav = window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: 0
            panel.setPadding(panel.paddingLeft, panel.paddingTop, panel.paddingRight, nav)
        }
        // TalkBack stays in the sheet: the calculator behind is hidden from it, and the shade over
        // it is named for what a tap there does
        host.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        (host.parent as? ViewGroup)?.let { content ->
            (0 until content.childCount).map { content.getChildAt(it) }
                .firstOrNull { it !== host && it.javaClass == View::class.java && it.isClickable }
                ?.contentDescription = "Close"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            back = OnBackInvokedCallback { s.dismiss() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
        return s
    }

    @Deprecated("Back closes a sheet first: Android 12 only, see sheet()")
    override fun onBackPressed() {
        val s = openSheet
        if (s != null) s.dismiss() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---- Settings ---------------------------------------------------------------------------------

    private fun settings() {
        sheet("Abaco") { sheet ->
            val b = sheet.body
            b.addView(eyebrow("How it works"))
            b.addView(text("Sums are worked in exact decimals, so 0.1 + 0.2 is 0.3. Percent works as you'd expect: 50 + 10% is 55. " +
                "Finished sums move into History when you start the next one: tap a line to use its answer, hold to copy it, drag sideways to clear it. " +
                "MC MR M+ M− keep a number in memory; M+ and M− take the answer on screen. " +
                "Scientific keys appear on the main screen. In Convert, drag the slide rule or type; Use sends the answer to the calculator. " +
                "Under a currency's answer are its rates a day, a week, a month, six months and a year ago: tap one to draw it, and run a finger along the line to read any day.",
                14f, Kit.MUTED).apply { setLineSpacing(0f, 1.25f); setPadding(0, px(6), 0, px(16)) })
            b.addView(eyebrow("Angles"))
            b.addView(Segmented(this, listOf("Degrees", "Radians"), if (entry.angle == Calc.Angle.DEG) 0 else 1) { i ->
                entry.angle = if (i == 0) Calc.Angle.DEG else Calc.Angle.RAD
                if (mode == Mode.CALC) { refreshSum(); host.post { render() } }
            }, LinearLayout.LayoutParams(-1, lineDp(48)).apply { topMargin = px(8); bottomMargin = px(16) })
            b.addView(eyebrow("Currency rates"))
            val t = table
            val note = text("Refresh", 14f, Kit.CHAMPAGNE, 500)
            lateinit var r: Row
            r = Row(this, if (t != null) "Rates of ${Rates.shortDate(t.date)}" else "No rates yet",
                "From Frankfurter (frankfurter.dev): reference rates blended from central banks, refreshed once a day, and the past year of the pair on screen. Only the currency codes are sent, never your amounts. Abaco's only use of the internet.", note) {
                note.text = "Fetching…"
                rates.refresh { nt, err ->
                    runOnUiThread {
                        ratesError = if (nt == null) err ?: "Couldn't reach the rates" else null
                        if (nt != null) {
                            table = nt; note.text = "Updated"
                            r.titleView.text = "Rates of ${Rates.shortDate(nt.date)}"
                        } else note.text = ratesError
                        // The Currency screen behind the sheet takes the new rates at once
                        if (mode == Mode.CONVERT && kind == 0) render()
                    }
                }
            }
            b.addView(Card(this).apply { row(r) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); bottomMargin = px(16) })
            b.addView(eyebrow("History"))
            b.addView(Card(this).apply {
                row(Row(this@MainActivity, "Clear the history", "${lines.size} line${if (lines.size == 1) "" else "s"}") {
                    lines.clear(); store.save(lines); tape?.show(lines); sheet.dismiss()
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); bottomMargin = px(16) })
            b.addView(eyebrow("Feel"))
            b.addView(Segmented(this, Touch.Strength.values().map { it.label }, Touch.strength.ordinal) { i ->
                Touch.set(this, Touch.Strength.values()[i]); Touch.sample()
            }, LinearLayout.LayoutParams(-1, lineDp(48)).apply { topMargin = px(8) })
            b.addView(text(if (Touch.silenced(this)) "Touch vibration is switched off on this phone, so Abaco is silent too. Turn it on in the phone's Sounds and vibration settings."
                else "How firmly the keys, the slide rule and the history line answer. The phone's own touch vibration strength applies on top.", 13f, Kit.MUTED).apply { setPadding(px(4), px(8), px(4), 0) })
            // Google asks every app to link its policy from inside the app
            b.addView(eyebrow("Privacy"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(16) })
            b.addView(Card(this).apply {
                row(Row(this@MainActivity, "Privacy policy", "No account, no adverts, no tracking. Only currency codes ever leave the phone.", text("Open", 14f, Kit.CHAMPAGNE, 500)) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY))) }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        }
    }

    // ---- Keyboard: a hardware keyboard or a Ribalta-style pad types straight into the sum ---------

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        val ch = e.unicodeChar.toChar()
        val id = when {
            code == KeyEvent.KEYCODE_DEL -> "⌫"
            code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_CLEAR -> "C"
            code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || ch == '=' -> if (mode == Mode.CALC) "=" else null
            ch in '0'..'9' -> ch.toString()
            ch == '.' || ch == ',' -> "."
            ch == '+' -> "+"; ch == '-' -> "−"; ch == '*' || ch == 'x' -> "×"; ch == '/' -> "÷"
            ch == '%' -> "%"
            ch == '^' -> "xʸ"
            ch == '(' -> { if (mode == Mode.CALC) { entry.open(); refreshSum() }; return true }
            ch == ')' -> { if (mode == Mode.CALC) { entry.close(); refreshSum() }; return true }
            else -> null
        } ?: return super.onKeyDown(code, e)
        press(id)
        return true
    }

    // ---- For the shapes test ------------------------------------------------------------------------

    private fun record(root: View) {
        // The shapes test reads layout.json; the Play build never writes it
        if (!BuildConfig.DEBUG) return
        root.viewTreeObserver.addOnGlobalLayoutListener {
            if (root.height <= 0) return@addOnGlobalLayoutListener
            fun box(v: View?): String? = v?.takeIf { it.height > 0 && it.isShown }?.let { val p = IntArray(2); it.getLocationInWindow(p); "[${p[0]}, ${p[1]}, ${p[0] + it.width}, ${p[1] + it.height}]" }
            val parts = when {
                mode == Mode.CALC -> mapOf("sum" to sum, "answer" to answer, "keys" to pad, "memory" to memKeys, "tape" to tape)
                kind == 9 -> mapOf("from" to fromValue, "tip" to tipOut, "kinds" to kinds, "keys" to pad)
                else -> mapOf("from" to fromValue, "to" to toValue, "rule" to rule, "past" to past, "kinds" to kinds, "keys" to pad)
            }
            val inset = root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())
            val o = IntArray(2).also { root.getLocationInWindow(it) }
            val boxes = parts.mapNotNull { (k, v) -> box(v)?.let { "\"$k\": $it" } }.joinToString(", ")
            val json = "{\"mode\": \"${if (mode == Mode.CALC) "calc" else if (kind == 9) "tip" else if (kind == 0) "currency" else "convert"}\", \"density\": ${resources.displayMetrics.density}, \"wide\": $wide, \"main\": $main, \"rotation\": ${display?.rotation ?: 0}, " +
                "\"origin\": [${o[0]}, ${o[1]}], \"view\": [${root.width}, ${root.height}], " +
                "\"insets\": [${inset?.left ?: 0}, ${inset?.top ?: 0}, ${inset?.right ?: 0}, ${inset?.bottom ?: 0}], " +
                "\"keyRow\": ${pad?.let { it.height / (if (mode == Mode.CALC) (if (main) SCI_ROWS else BASIC_ROWS).size else CONVERT_ROWS.size) } ?: 0}, \"parts\": {$boxes}}"
            // Whole or not at all: the test may read it while a tighter redraw writes it again
            runCatching {
                val part = java.io.File(filesDir, "layout.json.part")
                part.writeText(json.dropLast(1) + ", \"faults\": ${faults(root)}}")
                part.renameTo(java.io.File(filesDir, "layout.json"))
            }
        }
    }

    /**
     * For the shapes test: everything on screen that doesn't fit. Words cut short or crowded
     * (taller or wider than their view), parts that stick out of what holds them, and screens
     * that would have to scroll when they're meant to fit. The tape scrolls by design and is left out.
     */
    private fun faults(root: View): String {
        val out = mutableListOf<String>()
        val r = android.graphics.Rect(); val pr = android.graphics.Rect()
        fun name(v: View): String = ((v as? TextView)?.text?.toString()?.take(24) ?: v.contentDescription?.toString()?.take(24) ?: v.javaClass.simpleName).replace("\"", "'")
        fun walk(v: View, inTape: Boolean) {
            if (!v.isShown || v.alpha < 0.5f || v.width == 0 || v.height == 0) return
            val tape = inTape || v === this.tape
            if (v is TextView && !tape && v.text.isNotEmpty()) {
                val l = v.layout
                if (l != null) {
                    val h = v.height - v.compoundPaddingTop - v.compoundPaddingBottom
                    val w = v.width - v.compoundPaddingLeft - v.compoundPaddingRight
                    val wide = (0 until l.lineCount).maxOf { l.getLineWidth(it) }
                    if (l.height > h + 2) out += "cut (${l.height - h}px short): ${name(v)}"
                    else if (wide > w + 2 && v.maxLines == 1) out += "too wide: ${name(v)}"
                    else if (l.lineCount > 0 && l.getEllipsisCount(l.lineCount - 1) > 0) out += "ellipsised: ${name(v)}"
                }
            }
            val parent = v.parent as? ViewGroup
            if (!tape && parent != null && parent !is ScrollView && parent.clipChildren) {
                if (v.left < -2 || v.top < -2 || v.right > parent.width + 2 || v.bottom > parent.height + 2) {
                    if (v is TextView || v.isClickable || v is ViewGroup && v.childCount > 0) out += "outside its holder: ${name(v)}"
                }
            }
            if (v is ScrollView && !tape && v.childCount > 0 && v.getChildAt(0).height > v.height + 2) out += "scrolls ${v.getChildAt(0).height - v.height}px: ${name(v.getChildAt(0))}"
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), tape)
        }
        walk(root, false)
        return out.distinct().take(12).joinToString(", ", "[", "]") { "\"$it\"" }
    }

    companion object {
        const val PRIVACY = "https://cerniera-studio.github.io/privacy/abaco.html"

        val BASIC_ROWS = listOf(
            listOf("C", "⌫", "%", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("()", "0", ".", "="),
        )
        // The main screen only: three scientific columns before the usual four
        val SCI_ROWS = listOf(
            listOf("sin", "cos", "tan", "C", "⌫", "%", "÷"),
            listOf("ln", "log", "1/x", "7", "8", "9", "×"),
            listOf("x²", "xʸ", "√", "4", "5", "6", "−"),
            listOf("π", "e", "x!", "1", "2", "3", "+"),
            listOf("Inv", "±", "|x|", "()", "0", ".", "="),
        )
        val CONVERT_ROWS = listOf(
            listOf("7", "8", "9", "⌫"),
            listOf("4", "5", "6", "C"),
            listOf("1", "2", "3", "⇅"),
            listOf("±", "0", ".", "use"),
        )
    }
}

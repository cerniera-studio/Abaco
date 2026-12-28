package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider.HOST_VIEW_ID
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The keys, drawn as one surface rather than a grid of buttons (principle 1, the membrane): a
 * press dimples the key and draws its neighbours a little towards it, nearest most, and the
 * surface springs back on the family's curve. Digits in ivory, operators ringed in champagne,
 * functions in champagne type, and = the one solid rosso key.
 *
 * [rows] are key ids; [label] maps an id to what is printed. Measures itself to [aspect] (key
 * height ÷ width) within the space it's given, so the same pad fits the cover upright, the cover
 * turned and the main screen.
 */
@SuppressLint("ViewConstructor")
class Keypad(ctx: Context, private val rows: List<List<String>>, private val pressed: (String) -> Unit) : View(ctx) {

    enum class Look { DIGIT, OP, FN, EQUALS }

    var aspect = 0.8f
    var label: (String) -> String = { it }
    var look: (String) -> Look = { id ->
        when {
            id == "=" -> Look.EQUALS
            id in listOf("+", "−", "×", "÷") -> Look.OP
            id.length == 1 && (id[0].isDigit() || id == ".") || id == "00" -> Look.DIGIT
            else -> Look.FN
        }
    }
    /** Keys shown faded because they'd do nothing now (MR and MC with nothing in memory). */
    var dim: (String) -> Boolean = { false }

    /** Concentrato: 0 when resting, up to 1 while typing fast; quiets the function keys' type. */
    var hush = 0f
        set(v) { field = v; invalidate() }

    private val cols = rows.maxOf { it.size }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Kit.sans(ctx, 400) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.px(1.2f).toFloat() }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.px(1.7f).toFloat(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF()
    private val path = Path()

    // The dimple: where it is, and how deep (0..1)
    private var dx = -1f; private var dy = -1f
    private var depth = 0f
    private var held: String? = null
    private var anim: ValueAnimator? = null

    private fun cellW() = width.toFloat() / cols
    private fun cellH() = height.toFloat() / rows.size

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        // Never a row under 48 dp, however wide and short the window (Fitts: a key is a full target)
        val want = maxOf((w.toFloat() / cols * aspect * rows.size).toInt(), context.px(48) * rows.size)
        val h = when (MeasureSpec.getMode(hSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(hSpec)
            MeasureSpec.AT_MOST -> min(want, MeasureSpec.getSize(hSpec))
            else -> want
        }
        setMeasuredDimension(w, h)
    }

    private fun keyAt(x: Float, y: Float): Pair<Int, Int>? {
        val row = (y / cellH()).toInt(); if (row !in rows.indices) return null
        val col = (x / cellW()).toInt(); if (col !in rows[row].indices) return null
        return row to col
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val k = keyAt(e.x, e.y) ?: return false
                held = rows[k.first][k.second]
                dx = (k.second + 0.5f) * cellW(); dy = (k.first + 0.5f) * cellH()
                sink(1f, 70)
                when (held) { "=", "use" -> Touch.commit(); "⇅" -> Touch.swap(); else -> Touch.press() }
                pressed(held!!)
                // Backspace repeats while held, as a held key would
                if (held == "⌫") postDelayed(repeat, 450)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(repeat)
                // The key comes back up under the finger
                if (held != null && held != "=" && held != "use" && held != "⇅") Touch.release()
                held = null
                sink(0f, Kit.SETTLE)
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private val repeat = object : Runnable {
        override fun run() {
            if (held != "⌫") return
            Touch.press()
            pressed("⌫")
            postDelayed(this, 70)
        }
    }

    private fun sink(to: Float, ms: Long) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(depth, to).apply {
            duration = ms
            interpolator = if (to > 0f) Kit.lead else Kit.ease
            addUpdateListener { depth = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val cw = cellW(); val ch = cellH()
        val size = min(cw, ch)
        // Each key fills its cell, less a gap: round where the cell is square, a pill where it's
        // tall or wide, never more than 1.2 times as tall as wide
        val kw = cw * 0.84f
        val kh = min(ch * 0.82f, kw * 1.2f)
        val pull = context.px(3).toFloat()
        rows.forEachIndexed { ri, row ->
            row.forEachIndexed { ci, id ->
                if (id.isEmpty()) return@forEachIndexed
                var cx = (ci + 0.5f) * cw; var cy = (ri + 0.5f) * ch
                var scale = 1f
                if (depth > 0f && dx >= 0f) {
                    val d = hypot(cx - dx, cy - dy)
                    if (d < 1f) scale = 1f - 0.08f * depth
                    else {
                        // Neighbours lean towards the press, nearest most, fading by two keys away
                        val k = depth * pull * max(0f, 1f - d / (size * 2.2f))
                        cx += (dx - cx) / d * k; cy += (dy - cy) / d * k
                    }
                }
                drawKey(c, id, cx, cy, kw * scale, kh * scale)
            }
        }
    }

    private fun drawKey(c: Canvas, id: String, cx: Float, cy: Float, kw: Float, kh: Float) {
        val look = look(id)
        val dimmed = dim(id)
        val ink = when (look) {
            Look.DIGIT -> Kit.INK
            Look.EQUALS -> Kit.Fixed.IVORY
            else -> Kit.CHAMPAGNE
        }
        val half = min(kw, kh) / 2f
        r.set(cx - kw / 2f, cy - kh / 2f, cx + kw / 2f, cy + kh / 2f)
        when (look) {
            Look.EQUALS -> { fill.color = Kit.ROSSO; c.drawRoundRect(r, half, half, fill) }
            Look.OP -> { ring.color = withAlpha(Kit.CHAMPAGNE, 0.75f); r.inset(ring.strokeWidth / 2, ring.strokeWidth / 2); c.drawRoundRect(r, half, half, ring) }
            Look.DIGIT -> { fill.color = withAlpha(Kit.INK, 0.045f); c.drawRoundRect(r, half, half, fill) }
            Look.FN -> {}
        }
        // Type is sized to the key's short side, capped so a tall pill doesn't get giant numerals
        val rad = min(half, context.px(40).toFloat())
        if (id == "⌫") { drawBack(c, cx, cy, rad * 0.5f, if (dimmed) withAlpha(ink, 0.35f) else ink); return }
        val s = label(id)
        val big = look == Look.DIGIT || look == Look.OP || look == Look.EQUALS
        text.textSize = rad * when { big -> 0.78f; s.length >= 4 -> 0.46f; s.length == 3 -> 0.56f; else -> 0.66f }
        text.typeface = Kit.sans(context, if (big) 400 else 450)
        text.color = when {
            dimmed -> withAlpha(ink, 0.35f)
            look == Look.FN -> withAlpha(ink, 1f - 0.45f * hush)
            else -> ink
        }
        c.drawText(s, cx, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    /** ⌫ drawn, not typed: Jost has no glyph for it. */
    private fun drawBack(c: Canvas, cx: Float, cy: Float, s: Float, ink: Int) {
        glyph.color = ink
        path.reset()
        path.moveTo(cx - s * 1.05f, cy)
        path.lineTo(cx - s * 0.45f, cy - s * 0.62f)
        path.lineTo(cx + s * 1.05f, cy - s * 0.62f)
        path.lineTo(cx + s * 1.05f, cy + s * 0.62f)
        path.lineTo(cx - s * 0.45f, cy + s * 0.62f)
        path.close()
        c.drawPath(path, glyph)
        val x = cx + s * 0.3f; val k = s * 0.26f
        c.drawLine(x - k, cy - k, x + k, cy + k, glyph)
        c.drawLine(x - k, cy + k, x + k, cy - k, glyph)
    }

    // ---- Accessibility: each key is its own node, so TalkBack can find, read and press it ----

    private fun vid(ri: Int, ci: Int) = ri * 100 + ci
    private fun idOf(v: Int): String? = rows.getOrNull(v / 100)?.getOrNull(v % 100)?.takeIf { it.isNotEmpty() }
    private var hovered = -1
    /** The key TalkBack's focus is on (it moves key by key with a swipe), or -1. */
    private var focused = -1

    private val provider = object : android.view.accessibility.AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(v: Int): AccessibilityNodeInfo? {
            if (v == HOST_VIEW_ID) return AccessibilityNodeInfo.obtain(this@Keypad).apply {
                onInitializeAccessibilityNodeInfo(this)
                contentDescription = "Keypad"
                rows.forEachIndexed { ri, row -> row.forEachIndexed { ci, id -> if (id.isNotEmpty()) addChild(this@Keypad, vid(ri, ci)) } }
            }
            val id = idOf(v) ?: return null
            return AccessibilityNodeInfo.obtain(this@Keypad, v).apply {
                packageName = context.packageName
                className = "android.widget.Button"
                setParent(this@Keypad)
                text = label(id)
                contentDescription = spoken(id)
                // MR and MC with nothing in memory are said to be unavailable, as they're drawn faint
                isEnabled = !dim(id); isClickable = true; isFocusable = true; isVisibleToUser = true
                isAccessibilityFocused = v == focused
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                addAction(if (v == focused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                val cw = cellW(); val ch = cellH()
                val b = android.graphics.Rect(((v % 100) * cw).toInt(), ((v / 100) * ch).toInt(), ((v % 100 + 1) * cw).toInt(), ((v / 100 + 1) * ch).toInt())
                setBoundsInParent(b)
                val loc = IntArray(2); getLocationOnScreen(loc); b.offset(loc[0], loc[1]); setBoundsInScreen(b)
            }
        }

        override fun performAction(v: Int, action: Int, args: Bundle?): Boolean {
            if (v == HOST_VIEW_ID) return performAccessibilityAction(action, args)
            val id = idOf(v) ?: return false
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> { pressed(id); send(v, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED); return true }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (focused == v) return false
                    if (focused >= 0) send(focused, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    focused = v
                    send(v, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    return true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focused != v) return false
                    focused = -1
                    send(v, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    return true
                }
            }
            return false
        }
    }

    override fun getAccessibilityNodeProvider(): android.view.accessibility.AccessibilityNodeProvider = provider

    private fun send(v: Int, type: Int) {
        val e = android.view.accessibility.AccessibilityEvent.obtain(type).apply {
            packageName = context.packageName; setSource(this@Keypad, v); contentDescription = idOf(v)?.let { spoken(it) }
        }
        parent?.requestSendAccessibilityEvent(this, e)
    }

    override fun dispatchHoverEvent(e: MotionEvent): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        if (!am.isTouchExplorationEnabled) return super.dispatchHoverEvent(e)
        val k = keyAt(e.x, e.y)?.let { vid(it.first, it.second) } ?: -1
        if (k != hovered) {
            if (hovered >= 0) send(hovered, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            hovered = k
            if (k >= 0) send(k, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) hovered = -1
        return true
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    /** A spoken name that depends on the screen's state (the inverse functions), read before the fixed ones. */
    var say: (String) -> String? = { null }

    /** Spoken names for keys whose printed label is a symbol: the ids of every pad, scientific keys included. */
    fun spoken(id: String): String = say(id) ?: when (id) {
        "⌫" -> "Delete"; "C" -> "Clear"; "÷" -> "Divide"; "×" -> "Times"; "−" -> "Minus"; "+" -> "Plus"
        "=" -> "Equals"; "%" -> "Percent"; "()" -> "Brackets"; "." -> "Point"; "±" -> "Plus or minus"
        "√" -> "Square root"; "π" -> "Pi"; "e" -> "e, Euler's number"
        "xʸ" -> "Power"; "x!" -> "Factorial"; "x²" -> "Squared"; "1/x" -> "Reciprocal"; "|x|" -> "Absolute value"
        "sin" -> "Sine"; "cos" -> "Cosine"; "tan" -> "Tangent"; "ln" -> "Natural log"; "log" -> "Log, base 10"
        "Inv" -> "Inverse functions"
        "⇅" -> "Swap units"; "use" -> "Use the answer in the calculator"
        "MC" -> "Memory clear"; "MR" -> "Memory recall"; "M+" -> "Memory add"; "M−" -> "Memory subtract"
        else -> label(id)
    }
}

package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha
import java.math.BigDecimal
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One printed line: the sum and its answer. */
data class Line(val expr: String, val result: BigDecimal, val at: Long)

/** The tape's lines, kept on the phone (newest last), at most 200. */
class TapeStore(c: Context) {
    private val prefs = c.getSharedPreferences("tape", Context.MODE_PRIVATE)

    fun load(): MutableList<Line> = runCatching {
        val a = JSONArray(prefs.getString("lines", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Line(it.getString("e"), BigDecimal(it.getString("r")), it.getLong("t")) }.toMutableList()
    }.getOrDefault(mutableListOf())

    fun save(lines: List<Line>) {
        val a = JSONArray()
        lines.takeLast(200).forEach { a.put(JSONObject().put("e", it.expr).put("r", it.result.toPlainString()).put("t", it.at)) }
        prefs.edit().putString("lines", a.toString()).apply()
    }
}

/**
 * History as a paper tape, after Olivetti's printing calculators: a dashed tear line down the
 * left, each sum printed small with its answer, newest nearest the keys. Tap a line to use its
 * answer; hold to copy it; drag the tape sideways and let go past a third of its width to tear it
 * off. Share and Clear sit hidden in the tape's head and appear only while the tape is touched
 * (the Giulietta principle).
 */
@SuppressLint("ViewConstructor")
class TapeView(private val ctx: Context, private val use: (Line) -> Unit, private val torn: () -> Unit, private val share: () -> Unit) : FrameLayout(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    private val scroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; isFillViewport = true
        addView(list, LayoutParams(-1, -2))
    }
    private val empty = ctx.text("Your sums print here", 13f, Kit.MUTED).apply { gravity = Gravity.CENTER }
    private val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; alpha = 0f }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.px(1).toFloat(); pathEffect = DashPathEffect(floatArrayOf(ctx.px(4).toFloat(), ctx.px(4).toFloat()), 0f)
    }
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f; private var downY = 0f; private var dragging = false
    var count = 0
        private set

    init {
        setWillNotDraw(false)
        addView(scroll, LayoutParams(-1, -1).apply { topMargin = ctx.px(30) })
        addView(empty, LayoutParams(-1, -1, Gravity.CENTER))
        fun chip(s: String, tap: () -> Unit) = ctx.text(s, 13f, Kit.CHAMPAGNE, 500).apply {
            setPadding(ctx.px(12), ctx.px(6), ctx.px(4), ctx.px(6)); isClickable = true
            setOnClickListener { if (head.alpha > 0.5f) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); tap() } }
        }
        head.addView(chip("Share") { share() })
        head.addView(chip("Tear off") { tear() })
        addView(head, LayoutParams(-1, ctx.px(30), Gravity.TOP))
        setPadding(ctx.px(14), 0, 0, 0)
    }

    override fun onDraw(c: Canvas) {
        dash.color = withAlpha(Kit.MUTED, 0.5f)
        val x = ctx.px(4).toFloat()
        c.drawLine(x, ctx.px(30).toFloat(), x, height.toFloat(), dash)
    }

    fun show(lines: List<Line>) {
        list.removeAllViews()
        count = lines.size
        empty.visibility = if (lines.isEmpty()) VISIBLE else GONE
        lines.forEach { list.addView(row(it)) }
        scroll.post { scroll.fullScroll(FOCUS_DOWN) }
    }

    fun print(l: Line) {
        count++
        empty.visibility = GONE
        val v = row(l)
        list.addView(v)
        // The new line rolls up out of the keys
        v.alpha = 0f; v.translationY = ctx.px(14).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).start()
        scroll.post { scroll.smoothScrollTo(0, list.height) }
    }

    private fun row(l: Line): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(ctx.px(8), ctx.px(5), ctx.px(4), ctx.px(5))
        val sum = ctx.text(Fmt.groupExpr(l.expr) + " =", 14f, Kit.MUTED).apply { isSingleLine = false }
        val ans = ctx.text(Fmt.show(l.result), 16f, Kit.INK, 450).apply { gravity = Gravity.END }
        addView(sum, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ans, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.px(10) })
        contentDescription = "${l.expr} equals ${Fmt.show(l.result)}. Tap to use, hold to copy"
        isClickable = true
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); use(l) }
        setOnLongClickListener {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Abaco", Fmt.show(l.result).replace(",", "").replace('−', '-')))
            true
        }
    }

    fun tear() {
        if (count == 0) return
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        list.animate().translationX(width.toFloat()).alpha(0f).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).withEndAction {
            list.translationX = 0f; list.alpha = 1f
            show(emptyList()); torn()
        }.start()
    }

    // The head wakes while the tape is touched and recedes after, as the family's hidden controls do
    private val recede = Runnable { head.animate().alpha(0f).setDuration(Kit.SETTLE).start() }

    private fun wake() {
        removeCallbacks(recede)
        if (count > 0) head.animate().alpha(1f).setDuration(Kit.QUICK).start()
        postDelayed(recede, Kit.RECEDE_MS)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false; wake() }
            MotionEvent.ACTION_MOVE -> if (count > 0 && abs(e.x - downX) > slop * 2 && abs(e.x - downX) > abs(e.y - downY) * 1.5f) { dragging = true; return true }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val d = (e.x - downX).coerceAtLeast(0f)
                list.translationX = d; list.alpha = 1f - 0.6f * (d / width.coerceAtLeast(1))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                if (list.translationX > width / 3f && e.actionMasked == MotionEvent.ACTION_UP) tear()
                else list.animate().translationX(0f).alpha(1f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).start()
            }
        }
        return true
    }

    /** Concentrato: typing fast quiets the tape to a trace. */
    fun hush(h: Float) { scroll.alpha = 1f - 0.8f * h; empty.alpha = 1f - h }
}

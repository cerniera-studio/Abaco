package com.cerniera.abaco

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.eyebrow
import com.cerniera.kit.px
import com.cerniera.kit.text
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
 * History, kept like the paper tape of Olivetti's printing calculators: each finished sum printed
 * small with its answer, newest nearest the keys. The sum on screen isn't printed until the next
 * one starts, so an answer never shows twice. Tap a line to use its answer; hold to copy it; drag
 * the history sideways past a third of its width to tear it off. Share and Clear sit hidden
 * beside the History heading and appear while it's touched (the Giulietta principle).
 */
@SuppressLint("ViewConstructor")
class TapeView(private val ctx: Context, private val use: (Line) -> Unit, private val torn: () -> Unit, private val share: () -> Unit) : FrameLayout(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    private val scroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; isFillViewport = true
        // Older lines fade out under the head instead of being cut by its edge
        isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(ctx.px(18))
        addView(list, LayoutParams(-1, -2))
    }
    private val empty = ctx.text("Finished sums appear here", 13f, Kit.MUTED).apply { gravity = Gravity.CENTER }
    private val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val title = ctx.eyebrow("History")
    private val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; alpha = 0f }
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f; private var downY = 0f; private var dragging = false
    /** Were Share and Clear in view when this touch began? Only then can it press them. */
    private var awakeAtDown = false
    var count = 0
        private set

    init {
        // The head is a full 48 dp band and the tape starts beneath it: Share and Clear are 48 dp
        // themselves, and no touch meant for the top line of the history can reach them
        addView(scroll, LayoutParams(-1, -1).apply { topMargin = ctx.px(HEAD) })
        addView(empty, LayoutParams(-1, -1, Gravity.CENTER))
        fun chip(s: String, tap: () -> Unit) = ctx.text(s, 13f, Kit.CHAMPAGNE, 500).apply {
            setPadding(ctx.px(12), 0, ctx.px(4), 0); isClickable = true
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = ctx.px(48)
            // A press that began while they were hidden never fires them, however slowly it lifts
            setOnClickListener { if (awakeAtDown && actions.alpha > 0.5f) { Touch.choose(); tap() } }
        }
        actions.addView(chip("Share") { share() }, LinearLayout.LayoutParams(-2, -1))
        actions.addView(chip("Clear") { tear() }, LinearLayout.LayoutParams(-2, -1))
        // The eyebrow's own space above and below (made for the top of a settings section) would
        // overflow the 48 dp band: here it sits centred on the band, level with Share and Clear
        title.setPadding(ctx.px(4), 0, 0, 0)
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(actions, LinearLayout.LayoutParams(-2, -1))
        addView(head, LayoutParams(-1, ctx.px(HEAD), Gravity.TOP))
        setPadding(ctx.px(8), 0, 0, 0)
    }

    fun show(lines: List<Line>) {
        list.removeAllViews()
        count = lines.size
        empty.visibility = if (lines.isEmpty()) VISIBLE else GONE
        title.visibility = if (lines.isEmpty()) INVISIBLE else VISIBLE
        lines.forEach { list.addView(row(it)) }
        scroll.post { scroll.fullScroll(FOCUS_DOWN) }
    }

    fun print(l: Line) {
        count++
        empty.visibility = GONE
        title.visibility = VISIBLE
        val v = row(l)
        list.addView(v)
        // The new line rolls up out of the keys
        v.alpha = 0f; v.translationY = ctx.px(14).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).start()
        scroll.post { scroll.smoothScrollTo(0, list.height) }
    }

    private fun row(l: Line): View = object : LinearLayout(ctx) {
        // Sum and answer share one line while both fit; in a narrow tape (the main screen's side
        // column) the sum takes its own line and the answer sits under it, flush right, so neither
        // is ever broken letter by letter
        override fun onMeasure(w: Int, h: Int) {
            val sum = getChildAt(0); val ans = getChildAt(1)
            val free = MeasureSpec.getSize(w) - paddingLeft - paddingRight
            val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            sum.measure(any, any); ans.measure(any, any)
            val fits = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED || sum.measuredWidth + ans.measuredWidth + ctx.px(10) <= free
            val want = if (fits) HORIZONTAL else VERTICAL
            if (orientation != want) {
                orientation = want
                sum.layoutParams = if (fits) LayoutParams(0, -2, 1f) else LayoutParams(-1, -2)
                ans.layoutParams = if (fits) LayoutParams(-2, -2).apply { marginStart = ctx.px(10) } else LayoutParams(-1, -2)
            }
            super.onMeasure(w, h)
        }
    }.apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(ctx.px(2), ctx.px(5), ctx.px(4), ctx.px(5))
        val sum = ctx.text(Fmt.groupExpr(l.expr) + " =", 14f, Kit.MUTED).apply { isSingleLine = false }
        val ans = ctx.text(Fmt.show(l.result), 16f, Kit.INK, 450).apply { gravity = Gravity.END }
        addView(sum, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ans, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.px(10) })
        contentDescription = "${l.expr} equals ${Fmt.show(l.result)}. Tap to use, hold to copy"
        isClickable = true
        setOnClickListener { Touch.choose(); use(l) }
        setOnLongClickListener {
            Touch.commit()
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Abaco", Fmt.show(l.result).replace(",", "").replace('−', '-')))
            true
        }
    }

    fun tear() {
        if (count == 0) return
        Touch.commit()
        list.animate().translationX(width.toFloat()).alpha(0f).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).withEndAction {
            list.translationX = 0f; list.alpha = 1f
            show(emptyList()); torn()
        }.start()
    }

    // The head wakes while the tape is touched and recedes after, as the family's hidden controls do
    private val recede = Runnable { actions.animate().alpha(0f).setDuration(Kit.SETTLE).start() }

    private fun wake() {
        removeCallbacks(recede)
        if (count > 0) actions.animate().alpha(1f).setDuration(Kit.QUICK).start()
        postDelayed(recede, Kit.RECEDE_MS)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false; awakeAtDown = actions.alpha > 0.5f; wake() }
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

    private companion object { const val HEAD = 48 }

    /** Concentrato: typing fast quiets the tape to a trace. */
    fun hush(h: Float) { scroll.alpha = 1f - 0.8f * h; title.alpha = 1f - 0.8f * h; empty.alpha = 1f - h }
}

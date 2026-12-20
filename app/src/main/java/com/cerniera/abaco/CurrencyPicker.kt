package com.cerniera.abaco

import android.app.Activity
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.cerniera.kit.Card
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Sheet
import com.cerniera.kit.eyebrow
import com.cerniera.kit.field
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text

/**
 * Choosing a currency: a search field that stays at the head of the sheet however far the list is
 * scrolled, over the ones used most, the rest by code, then metals and crypto. Typing narrows the
 * list; Enter takes the first. The keyboard waits until the field is touched, since the currency
 * wanted is usually one of the first few.
 *
 * On the turned cover the keyboard leaves room for one line only, so there the matches stand beside
 * the field, in a strip that slides sideways.
 */
class CurrencyPicker(private val a: Activity, private val sheet: Sheet, private val t: Rates.Table, often: List<String>,
                     private val now: String, private val picked: (String) -> Unit) {

    private val search = CurrencySearch(t.rates.keys, t.names)
    private val often = often.distinct().filter { it in t.rates }
    private val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = sheet.body.parent as ScrollView
    private val panel = scroll.parent as ViewGroup
    private val field = a.field("Search name, code or country")
    private var first: String? = null
    private val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val beside = HorizontalScrollView(a).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; visibility = View.GONE
        addView(strip, FrameLayout.LayoutParams(-2, -1))
    }

    init {
        field.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // The turned cover would otherwise hand the whole screen to the keyboard
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setPadding(paddingLeft, paddingTop, a.px(52), paddingBottom)
        }
        val clear = a.text("×", 24f, Kit.CHAMPAGNE).apply {
            gravity = Gravity.CENTER
            contentDescription = "Clear the search"
            visibility = View.GONE
            isClickable = true
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); field.setText("") }
            pressable()
        }
        val box = FrameLayout(a).apply {
            addView(field, FrameLayout.LayoutParams(-1, -1))
            addView(clear, FrameLayout.LayoutParams(a.px(50), -1, Gravity.END))
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Kit.SURFACE)
            setPadding(0, 0, 0, a.px(10))
            // Over the rows, which pass beneath it
            translationZ = 1f
            outlineProvider = null
            addView(box, LinearLayout.LayoutParams(0, a.px(50), 1f))
            addView(beside, LinearLayout.LayoutParams(0, a.px(50), 1.1f).apply { marginStart = a.px(10) })
        }
        val body = sheet.body
        body.addView(head, LinearLayout.LayoutParams(-1, -2))
        body.addView(list, LinearLayout.LayoutParams(-1, -2))
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> head.translationY = y.toFloat() }

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, n: Int) {}
            override fun afterTextChanged(s: Editable) {
                clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
                scroll.scrollTo(0, 0)
                show(s.toString())
            }
        })
        field.setOnEditorActionListener { _, _, _ -> first?.let { take(it) }; true }

        // The sheet keeps its full height while the list shrinks, so the field never sinks behind the
        // keyboard; the list gains the keyboard's height at its foot, so its last line can clear it
        val foot = body.paddingBottom
        fun fit(ime: Int) {
            val room = (panel.parent as? View)?.height?.takeIf { it > 0 } ?: return
            val full = ((room * 0.9f).toInt() - a.px(96)).coerceAtLeast(a.px(120))
            body.minimumHeight = full
            // A short window (the turned cover): as soon as the field is touched the title steps aside,
            // the sheet rises to the top and the matches move up beside the field
            val tight = room < a.px(520) && (ime > 0 || field.hasFocus())
            body.setPadding(0, 0, 0, foot + maxOf(ime, if (tight) room * 2 / 3 else 0))
            beside.visibility = if (tight) View.VISIBLE else View.GONE
            val title = panel.getChildAt(1)
            title.visibility = if (tight) View.GONE else View.VISIBLE
            val lift = if (tight) (room - full - a.px(28) - top()).coerceAtLeast(0) else 0
            (panel.layoutParams as? FrameLayout.LayoutParams)?.let { if (it.bottomMargin != lift) { it.bottomMargin = lift; panel.layoutParams = it } }
        }
        fun refit() { fit(head.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0) }
        field.setOnFocusChangeListener { _, _ -> head.post { refit() } }
        head.setOnApplyWindowInsetsListener { _, i -> head.post { refit() }; i }
        head.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private val turned = View.OnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) head.post { refit() } }
            private var host: View? = null
            override fun onViewAttachedToWindow(v: View) { host = panel.parent as? View; host?.addOnLayoutChangeListener(turned); refit() }
            override fun onViewDetachedFromWindow(v: View) { host?.removeOnLayoutChangeListener(turned); host = null; hideKeyboard() }
        })
        show("")
    }

    private fun top(): Int = panel.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.top ?: 0

    private fun hideKeyboard() { a.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(a.window.decorView.windowToken, 0) }

    private fun take(code: String) { hideKeyboard(); sheet.dismiss(); picked(code) }

    private fun row(code: String, via: String? = null) = Row(a, code, listOfNotNull(t.names[code], via).joinToString(" · ").ifEmpty { null },
        if (code == now) a.text("✓", 16f, Kit.CHAMPAGNE, 500) else null) { take(code) }

    private fun show(query: String) {
        list.removeAllViews()
        beside.scrollTo(0, 0)
        if (query.isBlank()) {
            besides(often)
            first = null
            val rest = (t.rates.keys - often.toSet()).sorted()
            val (other, money) = rest.partition { t.kinds?.containsKey(it) == true }
            section("Often used", often, top = false); section("All currencies", money); section("Metals and crypto", other)
            return
        }
        val hits = search.find(query)
        first = hits.firstOrNull()?.code
        besides(hits.take(12).map { it.code })
        if (hits.isEmpty()) {
            list.addView(a.text("Nothing called “${query.trim()}”. Try a country, or a code such as JMD.", 15f, Kit.MUTED).apply { setPadding(a.px(4), a.px(14), a.px(4), 0) })
            return
        }
        list.addView(Card(a).apply { hits.forEach { row(this@CurrencyPicker.row(it.code, it.via)) } })
    }

    private fun besides(codes: List<String>) {
        strip.removeAllViews()
        if (codes.isEmpty()) strip.addView(a.text("No match", 15f, Kit.MUTED).apply { setPadding(a.px(8), 0, 0, 0) })
        codes.forEachIndexed { i, code ->
            strip.addView(a.text(listOfNotNull(code, t.names[code]).joinToString("  "), 14f, if (code == now) Kit.CHAMPAGNE else Kit.INK, 500).apply {
                gravity = Gravity.CENTER; isSingleLine = true
                setPadding(a.px(16), 0, a.px(16), 0)
                background = rounded(Kit.RAISED, a.px(24).toFloat(), Kit.HAIRLINE, a.px(1))
                isClickable = true
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); take(code) }
                pressable()
            }, LinearLayout.LayoutParams(-2, a.px(48)).apply { if (i > 0) marginStart = a.px(8) })
        }
    }

    private fun section(name: String, codes: List<String>, top: Boolean = true) {
        if (codes.isEmpty()) return
        list.addView(a.eyebrow(name).apply { if (!top) setPadding(paddingLeft, a.px(8), 0, paddingBottom) })
        list.addView(Card(a).apply { codes.forEach { row(this@CurrencyPicker.row(it)) } })
    }
}

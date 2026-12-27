package com.cerniera.abaco

import android.graphics.Rect
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import com.cerniera.kit.px

/**
 * A bigger touch for small controls, with nothing on screen moving (24 Dec 2026, Mechack's choice:
 * "Same look, bigger tap area"). Google asks for 48 dp a control; Abaco's converter pills are 40 dp,
 * the head's words a little under 48. Each control named here also answers a touch landing within
 * 48 dp of its centre, as long as the touch lands on its parent and on nothing else that takes taps.
 * A touch on a control itself goes to it as always; where two reaches overlap, the nearer control wins.
 *
 * One delegate holds every control of a parent (Android's own TouchDelegate takes only one), and the
 * reaches are measured again whenever the parent is laid out, so a turn or a fold keeps them true.
 */
class Reach private constructor(private val parent: ViewGroup, private val targets: () -> List<View>) :
    TouchDelegate(Rect(), parent) {

    private val min = parent.context.px(48)
    private val slop = android.view.ViewConfiguration.get(parent.context).scaledTouchSlop
    private var held: View? = null
    private val box = Rect()

    private fun reach(v: View, out: Rect): Boolean {
        if (!v.isShown || !v.isEnabled || !v.isClickable || v.width == 0) return false
        // Hidden helpers (the tape's Share and Clear wait at no opacity until woken) take no touch
        var a = v.alpha; var p = v.parent
        while (p is View && p !== parent) { a *= p.alpha; p = p.parent }
        if (a < 0.5f) return false
        out.set(0, 0, v.width, v.height)
        parent.offsetDescendantRectToMyCoords(v, out)
        val dx = maxOf(0, (min - out.width() + 1) / 2); val dy = maxOf(0, (min - out.height() + 1) / 2)
        out.inset(-dx, -dy)
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = null
                var best = Float.MAX_VALUE
                for (v in targets()) {
                    if (!reach(v, box) || !box.contains(e.x.toInt(), e.y.toInt())) continue
                    val d = (box.exactCenterX() - e.x).let { it * it } + (box.exactCenterY() - e.y).let { it * it }
                    if (d < best) { best = d; held = v }
                }
                held?.isPressed = true
                return held != null
            }
            // As a button does: a finger that slides out of the reach (past the touch slop) lets go,
            // and lifting later, even back inside, presses nothing
            MotionEvent.ACTION_MOVE -> {
                val v = held ?: return false
                if (!reach(v, box)) { v.isPressed = false; held = null; return true }
                box.inset(-slop, -slop)
                if (!box.contains(e.x.toInt(), e.y.toInt())) { v.isPressed = false; held = null }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val v = held ?: return false
                held = null; v.isPressed = false
                if (reach(v, box) && box.contains(e.x.toInt(), e.y.toInt())) v.performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { held?.isPressed = false; held = null; return true }
        }
        return held != null
    }

    companion object {
        /** Gives each of [targets] (read fresh at every touch) a 48 dp reach inside [parent]. */
        fun on(parent: ViewGroup, targets: () -> List<View>) {
            parent.touchDelegate = Reach(parent, targets)
        }

        /** Every clickable child of [parent]. */
        fun children(parent: ViewGroup) = on(parent) { (0 until parent.childCount).map { parent.getChildAt(it) } }
    }
}

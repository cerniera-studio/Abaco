package com.cerniera.abaco

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK
import android.os.VibrationEffect.Composition.PRIMITIVE_THUD
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * Abaco's feel (20 Dec 2026). It used Android's ready-made ticks, which each phone plays at a
 * strength of its own: subtle on the Fold 8 Ultra, all but absent on an S22 Ultra. Here Abaco asks
 * the motor itself for each stroke at a stated strength, and where a motor can't play those, for
 * the phone's own full click, so nothing the hand does goes unanswered.
 *
 * Everything keeps to the phone's touch-vibration setting: switched off there, it is off here.
 */
object Touch {
    enum class Strength(val label: String, val by: Float) { SOFT("Soft", 0.55f), FIRM("Firm", 1f), STRONG("Strong", 1.6f) }

    private class Stroke(val primitive: Int, val scale: Float, val after: Int = 0)

    private var motor: Vibrator? = null
    private var composes = false
    private var thuds = false
    var strength = Strength.FIRM
        private set

    /** Until when the last stroke is protected, so a small tick never cuts a numbered one short. */
    private var until = 0L
    private var weight = 0

    fun start(c: Context) {
        val app = c.applicationContext
        motor = app.getSystemService(VibratorManager::class.java)?.defaultVibrator?.takeIf { it.hasVibrator() }
        composes = motor?.areAllPrimitivesSupported(PRIMITIVE_CLICK, PRIMITIVE_TICK) == true
        thuds = motor?.areAllPrimitivesSupported(PRIMITIVE_THUD, PRIMITIVE_LOW_TICK) == true
        val kept = app.getSharedPreferences("touch", Context.MODE_PRIVATE).getString("strength", null)
        strength = Strength.values().firstOrNull { it.name == kept } ?: Strength.FIRM
    }

    fun set(c: Context, s: Strength) {
        strength = s
        c.getSharedPreferences("touch", Context.MODE_PRIVATE).edit().putString("strength", s.name).apply()
    }

    /** Whether the phone itself has touch vibration switched off, which Abaco follows. */
    @Suppress("DEPRECATION")
    fun silenced(c: Context): Boolean = motor == null || Settings.System.getInt(c.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0

    // ---- The strokes ------------------------------------------------------------------------------

    /** A key going down, and its lighter return as the finger lifts. */
    fun press() = play(2, 24, VibrationEffect.EFFECT_CLICK, Stroke(PRIMITIVE_CLICK, 0.8f))
    fun release() = play(1, 12, VibrationEffect.EFFECT_TICK, Stroke(PRIMITIVE_TICK, 0.5f))

    /** Choosing something: a converter, a unit, a period. */
    fun choose() = play(3, 30, VibrationEffect.EFFECT_CLICK, Stroke(PRIMITIVE_CLICK, 1f))

    /** Sending the answer on: the rosso key, the heaviest. */
    fun commit() = play(4, 60, VibrationEffect.EFFECT_HEAVY_CLICK, Stroke(PRIMITIVE_CLICK, 1f), Stroke(PRIMITIVE_THUD, 0.8f, 12))

    /** Two sides changing places: one, then the other. */
    fun swap() = play(4, 130, VibrationEffect.EFFECT_DOUBLE_CLICK, Stroke(PRIMITIVE_CLICK, 0.7f), Stroke(PRIMITIVE_CLICK, 1f, 70))

    /** Something that can't be done. */
    fun refuse() = play(4, 130, VibrationEffect.EFFECT_DOUBLE_CLICK, Stroke(PRIMITIVE_THUD, 0.9f), Stroke(PRIMITIVE_THUD, 0.6f, 70))

    /** The slide rule: every mark that passes the hairline, each with its own weight. */
    fun mark(m: Detent.Mark) = when (m) {
        Detent.Mark.NONE -> Unit
        Detent.Mark.MINOR -> play(0, 22, VibrationEffect.EFFECT_TICK, Stroke(PRIMITIVE_TICK, 0.6f))
        Detent.Mark.HALF -> play(1, 24, VibrationEffect.EFFECT_TICK, Stroke(PRIMITIVE_TICK, 0.9f))
        Detent.Mark.MAJOR -> play(2, 34, VibrationEffect.EFFECT_CLICK, Stroke(PRIMITIVE_CLICK, 1f))
        Detent.Mark.ZERO -> play(3, 60, VibrationEffect.EFFECT_HEAVY_CLICK, Stroke(PRIMITIVE_CLICK, 1f), Stroke(PRIMITIVE_THUD, 1f, 8))
    }

    /** The rule coming to rest as it is let go. */
    fun rest() = play(2, 40, VibrationEffect.EFFECT_TICK, Stroke(PRIMITIVE_THUD, 0.5f))

    /** Three marks and a number, to try a strength in Settings. */
    fun sample() {
        until = 0
        play(4, 220, VibrationEffect.EFFECT_HEAVY_CLICK, Stroke(PRIMITIVE_TICK, 0.6f), Stroke(PRIMITIVE_TICK, 0.6f, 55), Stroke(PRIMITIVE_TICK, 0.6f, 55), Stroke(PRIMITIVE_CLICK, 1f, 55))
    }

    private fun play(w: Int, ms: Long, ready: Int, vararg strokes: Stroke) {
        val v = motor ?: return
        val now = SystemClock.uptimeMillis()
        // Equal strokes keep their spacing; a heavier one may always cut in
        if (now < until && w <= weight) return
        until = now + ms; weight = w
        val effect = if (composes) composed(strokes) else VibrationEffect.createPredefined(heavier(ready))
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else @Suppress("DEPRECATION") v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }

    private fun composed(strokes: Array<out Stroke>): VibrationEffect {
        val c = VibrationEffect.startComposition()
        var owed = 0
        for (s in strokes) {
            val want = s.scale * strength.by
            val deep = s.primitive == PRIMITIVE_THUD || s.primitive == PRIMITIVE_LOW_TICK
            val p = if (deep && !thuds) PRIMITIVE_CLICK else s.primitive
            c.addPrimitive(p, want.coerceIn(0.05f, 1f), (s.after - owed).coerceAtLeast(0))
            owed = 0
            // A motor tops out at 1: what is left over lands as a lower stroke just behind
            val over = want - 1f
            if (over >= 0.15f && thuds) { c.addPrimitive(if (s.primitive == PRIMITIVE_TICK) PRIMITIVE_LOW_TICK else PRIMITIVE_THUD, over.coerceAtMost(1f), 6); owed = 6 }
        }
        return c.compose()
    }

    /** Ready-made effects have no strength of their own, so a stronger or softer one is chosen. */
    private fun heavier(e: Int): Int = when (strength) {
        Strength.FIRM -> e
        Strength.STRONG -> when (e) { VibrationEffect.EFFECT_TICK -> VibrationEffect.EFFECT_CLICK; VibrationEffect.EFFECT_CLICK -> VibrationEffect.EFFECT_HEAVY_CLICK; else -> e }
        Strength.SOFT -> when (e) { VibrationEffect.EFFECT_HEAVY_CLICK -> VibrationEffect.EFFECT_CLICK; VibrationEffect.EFFECT_CLICK -> VibrationEffect.EFFECT_TICK; else -> e }
    }
}

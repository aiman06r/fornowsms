package com.dhananjaytech.messages.design.motion

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.dhananjaytech.messages.design.theme.HapticLevel

/** Touch feedback. The phone's own touch feedback setting always wins. One pulse per action. */
@Stable
class AppHaptics internal constructor(private val view: View?, private val level: HapticLevel) {
    private var lastTick = 0L

    /** A button was pressed. */
    fun tap() = play(light = null, normal = HapticFeedbackConstants.KEYBOARD_TAP, strong = HapticFeedbackConstants.VIRTUAL_KEY)

    /** A finger crossed into a new slot, step or threshold. At most one each 60 ms. */
    fun tick() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTick < 60) return
        lastTick = now
        val soft = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        play(light = soft, normal = HapticFeedbackConstants.CLOCK_TICK, strong = HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Something worked: copied, sent, paid. */
    fun confirm() {
        val confirm = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        play(light = HapticFeedbackConstants.CLOCK_TICK, normal = confirm, strong = HapticFeedbackConstants.LONG_PRESS)
    }

    /** A long press took hold. */
    fun hold() = play(
        light = HapticFeedbackConstants.CLOCK_TICK, normal = HapticFeedbackConstants.LONG_PRESS, strong = HapticFeedbackConstants.LONG_PRESS,
    )

    private fun play(light: Int?, normal: Int, strong: Int) {
        val constant = when (level) {
            HapticLevel.Off -> null
            HapticLevel.Light -> light
            HapticLevel.Normal -> normal
            HapticLevel.Strong -> strong
        }
        if (constant != null) view?.performHapticFeedback(constant)
    }
}

val LocalHaptics = staticCompositionLocalOf { AppHaptics(null, HapticLevel.Off) }

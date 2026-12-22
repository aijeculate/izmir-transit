package com.aijec.izmirtransit.core.ui

import android.view.View
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat

/**
 * Light vibration for things the finger does. It follows the phone's own touch-feedback
 * setting as well as the app's, needs no permission, and newer effects fall back to the
 * closest one an older Android has.
 *
 * Kept rare on purpose: something was switched, saved or picked. Opening a screen or
 * scrolling stays silent.
 */
class Haptics internal constructor(private val view: View?, private val enabled: Boolean) {
    /** One step: another tab, another segment, a stop picked on the map. */
    fun tick() = perform(HapticFeedbackConstantsCompat.SEGMENT_TICK)

    /** Something went on (a favourite, a layer, a setting) or off. */
    fun toggle(on: Boolean) = perform(if (on) HapticFeedbackConstantsCompat.TOGGLE_ON else HapticFeedbackConstantsCompat.TOGGLE_OFF)

    /** Something was done: an alert set, a direction switched. */
    fun confirm() = perform(HapticFeedbackConstantsCompat.CONFIRM)

    /** A long press was taken (a pin dropped on the map). */
    fun longPress() = perform(HapticFeedbackConstantsCompat.LONG_PRESS)

    private fun perform(effect: Int) {
        if (enabled && view != null) ViewCompat.performHapticFeedback(view, effect)
    }
}

/** The app's haptics, provided by [IzmirTheme]; silent in previews. */
val LocalHaptics = staticCompositionLocalOf { Haptics(view = null, enabled = false) }

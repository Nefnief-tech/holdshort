package dev.fabi.holdshort.ui

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator

/** Milliseconds, silence and vibration in turn: over the bumps of the line, faster and faster, then up. */
internal val TAKEOFF_FEEL = longArrayOf(0, 40, 160, 40, 110, 40, 70, 40, 40, 260)

internal val NEWS_FEEL = longArrayOf(0, 60)

/**
 * For the few moments that matter, so it doesn't count as touch feedback: many people switch that off for the keyboard,
 * and then nothing would be felt here either.
 */
internal fun Context.vibrate(feel: LongArray) {
    val vibrator = getSystemService(Vibrator::class.java) ?: return
    val effect = VibrationEffect.createWaveform(feel, -1)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
    } else {
        vibrator.vibrate(effect)
    }
}

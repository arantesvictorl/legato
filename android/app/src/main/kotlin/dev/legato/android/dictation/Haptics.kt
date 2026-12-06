package dev.legato.android.dictation

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/** The small tick that marks the start and the end of a recording. */
internal class Haptics(context: Context) {
    private val vibrator: Vibrator? = try {
        context.applicationContext.getSystemService(Vibrator::class.java)
    } catch (_: Exception) {
        null
    }

    fun tick() {
        val vibrator = vibrator ?: return
        try {
            if (!vibrator.hasVibrator()) return
            val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            } else {
                VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
            // No vibration permission or no motor: dictation works the same without it.
        }
    }
}

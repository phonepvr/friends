package com.phonepvr.friends.data.incall

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.phonepvr.friends.domain.incall.CallBuzz
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays the "connected" and "call ended" buzzes (issue #85).
 *
 * Tagged as an alarm vibration on purpose: the user switched these on so they
 * can feel what a call is doing, and Silent mode is exactly when they rely on
 * that. Ringtone and notification vibrations are muted in Silent mode; alarm
 * ones are not, and they are also allowed while the app is in the background.
 */
@Singleton
class CallVibrator @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun play(buzz: CallBuzz) {
        val vibrator = vibrator()?.takeIf { it.hasVibrator() } ?: return
        val (timings, amplitudes) = when (buzz) {
            // One firm pulse.
            CallBuzz.CONNECTED -> longArrayOf(0L, 150L) to intArrayOf(0, 255)
            // Two short pulses, so the two can be told apart in a pocket.
            CallBuzz.ENDED -> longArrayOf(0L, 80L, 100L, 80L) to intArrayOf(0, 255, 0, 255)
        }
        runCatching {
            val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(
                    effect,
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
            }
        }
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
}

package com.example.util

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Provides tactile Android haptic energy pulses and crisp synthesized transfer chimes.
 */
class EnergyFeedbackManager(
    context: Context,
    private val isEnabledProvider: () -> Boolean
) {
    private val appContext = context.applicationContext

    private val vibrator: Vibrator? by lazy {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    fun playTapTick() {
        if (!isEnabledProvider()) return
        vibrateWaveform(longArrayOf(0, 18), intArrayOf(0, 90))
    }

    fun playBeamStart() {
        if (!isEnabledProvider()) return
        vibrateWaveform(longArrayOf(0, 28, 30, 42), intArrayOf(0, 120, 0, 185))
        playTone(ToneGenerator.TONE_PROP_ACK, 120)
    }

    fun playVictoryChime() {
        if (!isEnabledProvider()) return
        vibrateWaveform(longArrayOf(0, 35, 45, 35, 45, 70), intArrayOf(0, 140, 0, 175, 0, 240))
        playTone(ToneGenerator.TONE_PROP_PROMPT, 200)
    }

    private fun vibrateWaveform(timings: LongArray, amplitudes: IntArray) {
        val vib = vibrator ?: return
        runCatching {
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(timings, -1)
            }
        }
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 48)
            tg.startTone(toneType, durationMs)
            // Release gently after tone finishes on a lightweight daemon thread
            Thread {
                runCatching {
                    Thread.sleep(durationMs + 120L)
                    tg.release()
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

package com.avoenix.app.core

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The few vibration patterns Avoenix uses. */
enum class Haptic { TICK, CLICK, SUCCESS, WARNING, ERROR, HEAVY }

/**
 * The small vibrations that confirm something happened: a switch flipped, a flow finished or failed, a capture saved, the emergency stop,
 * an unlock. Settings has one switch to turn all of it off and a strength (light, medium, strong).
 * Uses the phone's vibration motor directly, so it works from the overlay and background services too.
 */
object Haptics {
    private var scope: CoroutineScope? = null

    private fun vibrator(ctx: Context): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    } catch (e: Exception) { null }

    /** Plays [h] unless haptics are switched off. Safe to call from any thread and never throws. */
    fun play(ctx: Context, h: Haptic) {
        try {
            val s = Core.store
            if (!s.hapticsOn) return
            play(ctx, h, s.hapticsLevel)
        } catch (e: Throwable) { /* haptics are never worth a crash */ }
    }

    /** Plays [h] at [level] (1 to 3) even when haptics are off. Used by the Test button. */
    fun play(ctx: Context, h: Haptic, level: Int) {
        try {
            val v = vibrator(ctx) ?: return
            if (!v.hasVibrator()) return
            val (timings, amps) = pattern(h)
            val scale = when (level) { 1 -> 0.45f; 3 -> 1f; else -> 0.75f }
            val a = IntArray(amps.size) { (amps[it] * scale).toInt().coerceIn(0, 255) }
            val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(timings, a, -1) else VibrationEffect.createWaveform(timings, -1)
            v.vibrate(effect)
        } catch (e: Throwable) { /* ignore */ }
    }

    /** Timings alternate off, on, off, on...; amplitudes line up with them (0 while off). */
    private fun pattern(h: Haptic): Pair<LongArray, IntArray> = when (h) {
        Haptic.TICK -> longArrayOf(0, 12) to intArrayOf(0, 150)
        Haptic.CLICK -> longArrayOf(0, 22) to intArrayOf(0, 200)
        Haptic.SUCCESS -> longArrayOf(0, 20, 60, 32) to intArrayOf(0, 170, 0, 255)
        Haptic.WARNING -> longArrayOf(0, 40, 50, 40) to intArrayOf(0, 210, 0, 210)
        Haptic.ERROR -> longArrayOf(0, 50, 60, 50, 60, 90) to intArrayOf(0, 255, 0, 255, 0, 255)
        Haptic.HEAVY -> longArrayOf(0, 45) to intArrayOf(0, 255)
    }

    /**
     * Listens for things that have no screen of their own: the emergency stop, a saved screenshot and recording starting or stopping.
     * Started once, from Core.init. Run results are announced by the Automation Engine itself.
     */
    fun start(appCtx: Context) {
        if (scope != null) return
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = sc
        sc.launch {
            Core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.EmergencyStop -> play(appCtx, Haptic.HEAVY)
                    is CoreEvent.ScreenshotSaved -> if (ev.path != null) play(appCtx, Haptic.CLICK)
                    else -> {}
                }
            }
        }
        sc.launch {
            var first = true
            var before = false
            Core.recording.collect { on ->
                if (!first && on != before) play(appCtx, if (on) Haptic.CLICK else Haptic.HEAVY)
                first = false; before = on
            }
        }
    }
}

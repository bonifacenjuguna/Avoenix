package com.avoenix.app.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Recognises a firm shake from accelerometer samples (the emergency-stop gesture). Pure Kotlin, unit-tested.
 * It needs [shakesNeeded] jolts above [thresholdG] within [windowMs]; resting the phone on a table or carrying it never does that.
 * After it fires it stays quiet for [cooldownMs].
 */
class ShakeDetector(
    private val thresholdG: Float = 2.7f,
    private val shakesNeeded: Int = 3,
    private val windowMs: Long = 1200L,
    private val cooldownMs: Long = 2000L
) {
    private val jolts = ArrayDeque<Long>()
    private var lastFire = Long.MIN_VALUE / 2

    /** One sample in m/s² (gravity included, so a phone at rest reads about 1 g). True when the shake completes. */
    fun onSample(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        val g = sqrt(x * x + y * y + z * z) / 9.80665f
        if (g < thresholdG) return false
        if (jolts.isNotEmpty() && nowMs - jolts.last() < 120L) return false   // one jolt counts once
        jolts.addLast(nowMs)
        while (jolts.isNotEmpty() && nowMs - jolts.first() > windowMs) jolts.removeFirst()
        if (jolts.size >= shakesNeeded && nowMs - lastFire >= cooldownMs) {
            lastFire = nowMs
            jolts.clear()
            return true
        }
        return false
    }
}

/** Both volume keys pressed together (within [windowMs]). Used by the accessibility service as a second emergency stop. */
class VolumeChord(private val windowMs: Long = 600L) {
    private var upAt = -1L
    private var downAt = -1L

    /** [isUp] says which key; [pressed] is true for key down and false for key up. True when the chord is complete. */
    fun onKey(isUp: Boolean, pressed: Boolean, nowMs: Long): Boolean {
        if (!pressed) { if (isUp) upAt = -1L else downAt = -1L; return false }
        if (isUp) upAt = nowMs else downAt = nowMs
        val both = upAt >= 0L && downAt >= 0L && abs(upAt - downAt) <= windowMs
        if (both) { upAt = -1L; downAt = -1L }
        return both
    }
}

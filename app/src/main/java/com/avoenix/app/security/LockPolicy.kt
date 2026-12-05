package com.avoenix.app.security

/** How long Avoenix may stay in the background before it asks again. */
enum class AutoLock(val label: String, val seconds: Int) {
    IMMEDIATELY("Immediately", 0),
    SEC_30("After 30 seconds", 30),
    MIN_1("After 1 minute", 60),
    MIN_5("After 5 minutes", 300),
    MIN_15("After 15 minutes", 900);

    companion object {
        fun fromSeconds(s: Int): AutoLock = entries.firstOrNull { it.seconds == s } ?: SEC_30
    }
}

/**
 * The rules of the app lock, with no Android classes so every one of them is unit-tested.
 * Times are plain milliseconds; the Android side passes SystemClock.elapsedRealtime() for "how long was I away"
 * (it cannot be set back by changing the clock) and the wall clock for the lock-out deadline.
 */
object LockPolicy {
    /** Wrong attempts allowed before a waiting time starts. */
    const val FREE_ATTEMPTS = 5
    const val BASE_COOLDOWN_MS = 30_000L
    const val MAX_COOLDOWN_MS = 15 * 60_000L

    /** After a successful check, a second sensitive action within this time does not ask again. */
    const val STEP_UP_GRACE_MS = 30_000L

    /**
     * After the app was unlocked, the overlay, tiles, widgets and shortcuts may act without asking again for as long as the
     * auto-lock time (so "Immediately" asks every time). Always at least 0.
     */
    fun entryGraceMs(autoLockSeconds: Int): Long = autoLockSeconds.coerceAtLeast(0) * 1000L

    /**
     * Whether the app must lock now. [leftAtMs] is when it went to the background (0 = never recorded).
     * A negative time away means the device restarted since, so the app locks.
     */
    fun shouldLock(nowMs: Long, leftAtMs: Long, delaySec: Int): Boolean {
        if (leftAtMs <= 0L) return true
        val away = nowMs - leftAtMs
        if (away < 0L) return true
        return away >= delaySec * 1000L
    }

    /** How long to wait after [failures] wrong attempts in a row. 0 while attempts are still free. */
    fun cooldownMs(failures: Int): Long {
        if (failures < FREE_ATTEMPTS) return 0L
        val doublings = (failures - FREE_ATTEMPTS).coerceIn(0, 10)
        return (BASE_COOLDOWN_MS shl doublings).coerceAtMost(MAX_COOLDOWN_MS)
    }

    fun remainingMs(untilMs: Long, nowMs: Long): Long = (untilMs - nowMs).coerceAtLeast(0L)

    /** "30 seconds", "1 minute", "4 minutes". Rounds up, so it never says 0 while there is still a wait. */
    fun describeWait(ms: Long): String {
        val secs = ((ms + 999L) / 1000L).coerceAtLeast(1L)
        if (secs < 60L) return if (secs == 1L) "1 second" else "$secs seconds"
        val mins = (secs + 59L) / 60L
        return if (mins == 1L) "1 minute" else "$mins minutes"
    }

    /** True while a recent successful check still covers [windowMs]. */
    fun withinGrace(nowMs: Long, authedAtMs: Long, windowMs: Long): Boolean =
        authedAtMs > 0L && nowMs >= authedAtMs && nowMs - authedAtMs < windowMs
}

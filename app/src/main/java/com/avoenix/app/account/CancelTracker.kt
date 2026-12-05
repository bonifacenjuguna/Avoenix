package com.avoenix.app.account

/**
 * Google reports a real back-press and some setup problems with the same "cancelled" answer, so a single cancel is
 * respected silently but cancels in a row are surfaced. Pure and clock-injected so it is unit tested.
 */
class CancelTracker(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val windowMs: Long = 3 * 60_000L,
    private val threshold: Int = 2
) {
    private var count = 0
    private var first = 0L

    /** Records a cancel. True when it is the [threshold]-th within [windowMs], i.e. the person should be told. */
    @Synchronized fun onCancel(): Boolean {
        val now = clock()
        if (count == 0 || now - first > windowMs) { count = 0; first = now }
        count++
        return count >= threshold
    }

    @Synchronized fun reset() { count = 0 }
}

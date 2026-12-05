package com.avoenix.app.security

import org.junit.Assert.*
import org.junit.Test

class LockPolicyTest {
    @Test fun `locks only after the chosen time away`() {
        assertFalse(LockPolicy.shouldLock(nowMs = 100_000, leftAtMs = 80_000, delaySec = 30))
        assertTrue(LockPolicy.shouldLock(nowMs = 111_000, leftAtMs = 80_000, delaySec = 30))
        assertTrue(LockPolicy.shouldLock(nowMs = 111_000, leftAtMs = 80_000, delaySec = 0))
    }

    @Test fun `exactly the delay counts as away`() = assertTrue(LockPolicy.shouldLock(130_000, 100_000, 30))

    @Test fun `never recorded or a restart locks`() {
        assertTrue(LockPolicy.shouldLock(5_000, 0, 900))
        assertTrue("clock went backwards (device restarted)", LockPolicy.shouldLock(1_000, 50_000, 900))
    }

    @Test fun `first attempts are free then the wait doubles up to the cap`() {
        assertEquals(0L, LockPolicy.cooldownMs(0)); assertEquals(0L, LockPolicy.cooldownMs(4))
        assertEquals(30_000L, LockPolicy.cooldownMs(5)); assertEquals(60_000L, LockPolicy.cooldownMs(6)); assertEquals(120_000L, LockPolicy.cooldownMs(7))
        assertEquals(LockPolicy.MAX_COOLDOWN_MS, LockPolicy.cooldownMs(50))
    }

    @Test fun `waiting time is described without ever saying zero`() {
        assertEquals("1 second", LockPolicy.describeWait(1)); assertEquals("30 seconds", LockPolicy.describeWait(29_001))
        assertEquals("1 minute", LockPolicy.describeWait(60_000)); assertEquals("2 minutes", LockPolicy.describeWait(61_000))
        assertEquals("1 second", LockPolicy.describeWait(0))
    }

    @Test fun `remaining time never goes below zero`() {
        assertEquals(0L, LockPolicy.remainingMs(1_000, 5_000)); assertEquals(4_000L, LockPolicy.remainingMs(9_000, 5_000))
    }

    @Test fun `a recent check covers a second action only inside the window`() {
        assertTrue(LockPolicy.withinGrace(110_000, 100_000, LockPolicy.STEP_UP_GRACE_MS))
        assertFalse(LockPolicy.withinGrace(131_000, 100_000, LockPolicy.STEP_UP_GRACE_MS))
        assertFalse("never checked", LockPolicy.withinGrace(10_000, 0, LockPolicy.STEP_UP_GRACE_MS))
    }

    @Test fun `entry points follow the auto lock time and Immediately always asks`() {
        assertEquals(0L, LockPolicy.entryGraceMs(0)); assertEquals(300_000L, LockPolicy.entryGraceMs(300))
        assertFalse(LockPolicy.withinGrace(100_000, 100_000, LockPolicy.entryGraceMs(0)))
    }

    @Test fun `auto lock choices round trip and unknown values fall back`() {
        AutoLock.entries.forEach { assertEquals(it, AutoLock.fromSeconds(it.seconds)) }
        assertEquals(AutoLock.SEC_30, AutoLock.fromSeconds(7))
    }
}

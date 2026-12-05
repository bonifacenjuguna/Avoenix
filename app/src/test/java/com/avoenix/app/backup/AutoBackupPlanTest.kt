package com.avoenix.app.backup

import org.junit.Assert.*
import org.junit.Test

class AutoBackupPlanTest {
    private val hour = 3_600_000L

    @Test fun `due when never made or after the interval`() {
        assertTrue(AutoBackupPlan.due(0, 1_000, 24)); assertFalse(AutoBackupPlan.due(1_000, 1_000 + 23 * hour, 24)); assertTrue(AutoBackupPlan.due(1_000, 1_000 + 24 * hour, 24))
    }

    @Test fun `a clock set back counts as due`() = assertTrue(AutoBackupPlan.due(10 * hour, 5 * hour, 24))

    @Test fun `names sort by date and only automatic ones are touched`() {
        val a = AutoBackupPlan.fileName(1_700_000_000_000); val b = AutoBackupPlan.fileName(1_700_000_000_000 + 2 * 86_400_000L)
        assertTrue(a < b); assertTrue(AutoBackupPlan.isAutoName(a)); assertFalse(AutoBackupPlan.isAutoName("avoenix-backup-2026-01-01-0000.avx")); assertFalse(AutoBackupPlan.isAutoName("avoenix-auto-x.txt"))
    }

    @Test fun `only the newest are kept`() {
        val names = (1..8).map { "avoenix-auto-2026-01-0$it-1200.avx" } + "my-own-backup.avx"
        val gone = AutoBackupPlan.toDelete(names.shuffled(), 3)
        assertEquals(listOf("avoenix-auto-2026-01-05-1200.avx", "avoenix-auto-2026-01-04-1200.avx", "avoenix-auto-2026-01-03-1200.avx",
            "avoenix-auto-2026-01-02-1200.avx", "avoenix-auto-2026-01-01-1200.avx"), gone)
        assertFalse("somebody else's file is never deleted", gone.contains("my-own-backup.avx"))
    }

    @Test fun `at least one is always kept`() = assertEquals(2, AutoBackupPlan.toDelete(listOf("avoenix-auto-1.avx", "avoenix-auto-2.avx", "avoenix-auto-3.avx"), 0).size)

    @Test fun `choices`() { assertEquals(AutoBackupEvery.WEEKLY, AutoBackupEvery.fromHours(5)); assertEquals(AutoBackupEvery.DAILY, AutoBackupEvery.fromHours(24)) }
}

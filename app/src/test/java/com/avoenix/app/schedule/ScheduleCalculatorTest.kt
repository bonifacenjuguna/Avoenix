package com.avoenix.app.schedule

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ScheduleCalculatorTest {
    private fun next(s: Schedule, after: Long, zone: String = NBO) = ScheduleCalculator.nextAfter(s, Instant.ofEpochMilli(after), ZoneId.of(zone))?.toEpochMilli()

    @Test fun `once in the future, in the past and later today`() {
        assertEquals(utc(2026, 12, 1, 6, 30), next(sched(ScheduleType.ONCE, 9, 30, start = "2026-12-01"), utc(2026, 11, 29)))
        assertNull(next(sched(ScheduleType.ONCE, 9, 30, start = "2026-11-01"), utc(2026, 11, 29)))
        assertEquals(utc(2026, 11, 29, 17), next(sched(ScheduleType.ONCE, 20, start = "2026-11-29"), utc(2026, 11, 29, 8)))
    }

    @Test fun `daily is strictly after`() {
        val s = sched(h = 8)
        assertEquals(utc(2026, 11, 29, 5), next(s, utc(2026, 11, 29, 4)))
        assertEquals(utc(2026, 11, 30, 5), next(s, utc(2026, 11, 29, 5)))
    }

    @Test fun `weekly on selected weekdays`() {
        val s = sched(ScheduleType.WEEKLY, 7, days = setOf(1, 3), start = "2026-11-01")
        assertEquals(utc(2026, 11, 30, 4), next(s, utc(2026, 11, 29, 12)))
        assertEquals(utc(2026, 12, 2, 4), next(s, utc(2026, 11, 30, 4)))
    }

    @Test fun `weekly every two weeks`() = assertEquals(utc(2026, 11, 16, 4), next(sched(ScheduleType.WEEKLY, 7, days = setOf(1), every = 2, start = "2026-11-02"), utc(2026, 11, 3)))

    @Test fun `custom every N hours, days, and with a weekday filter`() {
        val h = sched(ScheduleType.CUSTOM, 8, every = 6, unit = IntervalUnit.HOURS, start = "2026-11-29")
        assertEquals(utc(2026, 11, 29, 11), next(h, utc(2026, 11, 29, 5, 1)))
        assertEquals(utc(2026, 11, 29, 17), next(h, utc(2026, 11, 29, 11)))
        assertEquals(utc(2026, 11, 7, 5), next(sched(ScheduleType.CUSTOM, 8, every = 3, unit = IntervalUnit.DAYS, start = "2026-11-01"), utc(2026, 11, 5)))
        val f = sched(ScheduleType.CUSTOM, 8, days = setOf(1, 2, 3, 4, 5), every = 12, unit = IntervalUnit.HOURS, start = "2026-11-06")
        assertEquals(utc(2026, 11, 6, 17), next(f, utc(2026, 11, 6, 6)))
        assertEquals(utc(2026, 11, 9, 5), next(f, utc(2026, 11, 6, 17)))   // the weekend is skipped
    }

    @Test fun `start and end dates are inclusive`() {
        val s = sched(h = 8, end = "2026-12-01")
        assertEquals(utc(2026, 12, 1, 5), next(s, utc(2026, 12, 1, 4)))
        assertNull(next(s, utc(2026, 12, 1, 5)))
        assertEquals(utc(2027, 1, 10, 5), next(sched(h = 8, start = "2027-01-10"), utc(2026, 11, 29)))
    }

    @Test fun `daylight saving - a day can be 23 or 25 hours long, and the wall time stays 08-00`() {
        val spring = sched(h = 8, start = "2026-03-01")
        val a = next(spring, utc(2026, 3, 7, 12), NY)!!; val b = next(spring, a, NY)!!
        assertEquals(utc(2026, 3, 7, 13), a); assertEquals(utc(2026, 3, 8, 12), b); assertEquals(23L * 3600_000, b - a)
        val fall = sched(h = 8, start = "2026-10-01")
        val c = next(fall, utc(2026, 10, 31, 10), NY)!!; val d = next(fall, c, NY)!!
        assertEquals(25L * 3600_000, d - c)
    }

    @Test fun `a wall time that does not exist moves forward, one that happens twice runs the first time`() {
        assertEquals(utc(2026, 3, 8, 7, 30), next(sched(h = 2, m = 30, start = "2026-03-08"), utc(2026, 3, 8), NY))   // 02:30 is skipped -> 03:30 EDT
        assertEquals(utc(2026, 11, 1, 5, 30), next(sched(h = 1, m = 30, start = "2026-11-01"), utc(2026, 11, 1), NY)) // 01:30 happens twice -> the first (EDT)
    }

    @Test fun `time-zone change - unpinned schedules follow the phone, pinned ones do not`() {
        val s = sched(h = 8, start = "2026-11-01")
        assertEquals(utc(2026, 11, 29, 5), next(s, utc(2026, 11, 29), NBO))
        assertEquals(utc(2026, 11, 29, 8), next(s, utc(2026, 11, 29), LON))
        val pinned = sched(h = 8, start = "2026-11-01", zone = NY)
        assertEquals(next(pinned, utc(2026, 11, 29), NBO), next(pinned, utc(2026, 11, 29), LON))
        assertEquals(utc(2026, 11, 29, 13), next(pinned, utc(2026, 11, 29), LON))
    }

    @Test fun `a schedule that has ended never fires again`() = assertNull(next(sched(ScheduleType.WEEKLY, days = setOf(1), start = "2026-11-02", end = "2026-11-03"), utc(2026, 11, 4)))

    @Test fun `preview lists the next runs in order`() {
        val p = ScheduleCalculator.preview(sched(h = 8), Instant.ofEpochMilli(utc(2026, 11, 29)), ZoneId.of(NBO), 3)
        assertEquals(listOf(utc(2026, 11, 29, 5), utc(2026, 11, 30, 5), utc(2026, 12, 1, 5)), p.map { it.toEpochMilli() })
    }

    /** 324 cases computed by the independent Python reference (tools/schedule-checks): six zones, daylight-saving edges, every type. */
    @Test fun `golden vectors from the reference implementation`() {
        val text = javaClass.getResourceAsStream("/schedule/calc_vectors.json")!!.bufferedReader().readText()
        val arr = JSONArray(text)
        var checked = 0
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val s = Schedule.fromJson(c.getJSONObject("schedule"))
            val want = if (c.isNull("expected")) null else c.getLong("expected")
            assertEquals(c.getString("name"), want, next(s, c.getLong("after"), c.getString("device")))
            checked++
        }
        assertTrue(checked > 300)
    }
}
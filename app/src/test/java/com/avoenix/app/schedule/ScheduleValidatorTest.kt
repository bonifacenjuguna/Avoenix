package com.avoenix.app.schedule

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ScheduleValidatorTest {
    private val now = Instant.ofEpochMilli(utc(2026, 11, 29, 6))
    private val dev = ZoneId.of(NBO)
    private fun check(s: Schedule, exists: Boolean = true, ui: Boolean = false) = ScheduleValidator.validate(s, exists, ui, now, dev)

    @Test fun `a good schedule has no errors`() = assertTrue(check(sched(start = "2026-11-01")).isEmpty())
    @Test fun `a missing flow is an error`() = assertTrue(check(sched(), exists = false).any { it.contains("flow") })
    @Test fun `weekly needs a weekday`() = assertTrue(check(sched(ScheduleType.WEEKLY, days = emptySet())).any { it.contains("weekday") })
    @Test fun `custom interval below fifteen minutes is refused`() = assertTrue(check(sched(ScheduleType.CUSTOM, every = 10, unit = IntervalUnit.MINUTES)).any { it.contains("15") })
    @Test fun `custom every 15 minutes is accepted`() = assertTrue(check(sched(ScheduleType.CUSTOM, every = 15, unit = IntervalUnit.MINUTES)).isEmpty())
    @Test fun `end before start`() = assertTrue(check(sched(start = "2026-12-05", end = "2026-12-01")).any { it.contains("end date") })
    @Test fun `once in the past`() = assertTrue(check(sched(ScheduleType.ONCE, start = "2026-11-01")).any { it.contains("passed") })
    @Test fun `once needs a date`() = assertTrue(check(sched(ScheduleType.ONCE, start = null)).any { it.contains("day") })
    @Test fun `bad time and zone`() { assertTrue(check(sched(h = 25)).isNotEmpty()); assertTrue(check(sched(zone = "Mars/Olympus")).any { it.contains("time zone") }) }
    @Test fun `battery level range`() { assertTrue(check(sched(conditions = Conditions(minBattery = 2))).isNotEmpty()); assertTrue(check(sched(conditions = Conditions(minBattery = 30))).isEmpty()) }
    @Test fun `idle plus a screen flow is explained, not silently ignored`() = assertTrue(check(sched(conditions = Conditions(deviceIdle = true)), ui = true).any { it.contains("idle") })
    @Test fun `idle with a background flow is fine`() = assertTrue(check(sched(conditions = Conditions(deviceIdle = true)), ui = false).isEmpty())
    @Test fun `retry limits`() { assertTrue(check(sched(failure = FailurePolicy(maxRetries = 9))).isNotEmpty()); assertTrue(check(sched(failure = FailurePolicy(retryDelayMinutes = 0))).isNotEmpty()) }
    @Test fun `a schedule that ended in the past would never run`() = assertTrue(check(sched(start = "2026-01-01", end = "2026-02-01")).any { it.contains("never run") })
    @Test fun `json round trip keeps every field`() {
        val s = sched(ScheduleType.WEEKLY, 7, 45, setOf(1, 3), 2, start = "2026-11-02", end = "2027-01-01", zone = NY, conditions = Conditions(true, 30, NetworkNeed.UNMETERED, false),
            failure = FailurePolicy(3, 15, 5, false, true)).copy(exact = true, nextRunAt = 123, pausedReason = "x", consecutiveFailures = 2)
        assertEquals(s, Schedule.fromJson(s.toJson()))
    }
    @Test fun `damaged json falls back to safe defaults`() {
        val o = org.json.JSONObject().put("id", "a").put("flow", "f").put("type", "NOPE").put("days", org.json.JSONArray(listOf(0, 3, 99)))
        val s = Schedule.fromJson(o); assertEquals(ScheduleType.DAILY, s.type); assertEquals(setOf(3), s.days)
    }
}

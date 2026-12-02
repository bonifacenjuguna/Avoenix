package com.avoenix.app.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Works out when a schedule fires next. Pure functions of (schedule, instant, zone): no clock, no Android,
 * so every rule can be tested with fixed instants, including daylight-saving changes and time-zone moves.
 *
 * Rules:
 *  - Times are wall-clock in the schedule's zone (or the device zone when none is set).
 *  - A wall time that does not exist (spring-forward gap) fires at the same moment shifted forward by the gap;
 *    one that happens twice (fall-back overlap) fires the first time.
 *  - Start and end dates are local dates in that zone and both are inclusive.
 *  - "Every N minutes/hours" counts real elapsed time from the first run; "every N days" and weekly count wall-clock days.
 */
object ScheduleCalculator {
    const val MIN_INTERVAL_MINUTES = 15L
    private const val MAX_SCAN_DAYS = 3700
    private const val MAX_STEPS = 20_000

    fun zoneOf(s: Schedule, device: ZoneId): ZoneId =
        s.zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: device

    fun at(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): Instant =
        ZonedDateTime.ofLocal(LocalDateTime.of(date, LocalTime.of(hour, minute)), zone, null).toInstant()

    /** The first moment strictly after [after] when [s] fires, or null when it has ended or never fires again. */
    fun nextAfter(s: Schedule, after: Instant, device: ZoneId): Instant? {
        val zone = zoneOf(s, device)
        val afterDate = after.atZone(zone).toLocalDate()
        val start = s.startDate
        val end = s.endDate
        val anchor: LocalDate = start ?: Instant.ofEpochMilli(s.createdAt).atZone(zone).toLocalDate()

        fun inRange(d: LocalDate) = (start == null || !d.isBefore(start)) && (end == null || !d.isAfter(end))
        fun dayOk(d: LocalDate) = s.days.isEmpty() || d.dayOfWeek.value in s.days

        /** Walks local dates from [afterDate] (or the start date) and returns the first accepted one that is after [after]. */
        fun scan(accept: (LocalDate) -> Boolean): Instant? {
            var d = if (start != null && start.isAfter(afterDate)) start else afterDate
            var n = 0
            while (n++ < MAX_SCAN_DAYS) {
                if (end != null && d.isAfter(end)) return null
                if (inRange(d) && accept(d)) {
                    val c = at(d, s.hour, s.minute, zone)
                    if (c.isAfter(after)) return c
                }
                d = d.plusDays(1)
            }
            return null
        }

        return when (s.type) {
            ScheduleType.ONCE -> {
                val d = start ?: return null
                at(d, s.hour, s.minute, zone).takeIf { it.isAfter(after) }
            }
            ScheduleType.DAILY -> scan { true }
            ScheduleType.WEEKLY -> {
                val week0 = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                scan { d ->
                    d.dayOfWeek.value in s.days &&
                        Math.floorMod(ChronoUnit.WEEKS.between(week0, d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))), s.every.toLong()) == 0L
                }
            }
            ScheduleType.CUSTOM -> when (s.unit) {
                IntervalUnit.DAYS -> scan { d -> Math.floorMod(ChronoUnit.DAYS.between(anchor, d), s.every.toLong()) == 0L && dayOk(d) }
                else -> {
                    val stepMs = s.every.toLong() * s.unit.minutes * 60_000L
                    val first = at(anchor, s.hour, s.minute, zone)
                    var cand = first
                    if (!after.isBefore(first)) cand = Instant.ofEpochMilli(first.toEpochMilli() + ((after.toEpochMilli() - first.toEpochMilli()) / stepMs + 1) * stepMs)
                    var n = 0
                    while (n++ < MAX_STEPS) {
                        val d = cand.atZone(zone).toLocalDate()
                        if (end != null && d.isAfter(end)) return null
                        if (inRange(d) && dayOk(d) && cand.isAfter(after)) return cand
                        cand = cand.plusMillis(stepMs)
                    }
                    null
                }
            }
        }
    }

    /** The next [count] firing times after [after], for showing a preview. */
    fun preview(s: Schedule, after: Instant, device: ZoneId, count: Int): List<Instant> {
        val out = ArrayList<Instant>()
        var t = after
        while (out.size < count) { t = nextAfter(s, t, device) ?: break; out += t }
        return out
    }
}

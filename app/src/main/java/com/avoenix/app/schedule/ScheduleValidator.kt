package com.avoenix.app.schedule

import java.time.Instant
import java.time.ZoneId

/** Checks a schedule before it is saved. Every message is written for the person editing it. */
object ScheduleValidator {
    const val MAX_SCHEDULES = 50

    fun validate(s: Schedule, flowExists: Boolean, flowNeedsUi: Boolean, now: Instant, device: ZoneId): List<String> {
        val e = ArrayList<String>()
        if (!flowExists) e += "Choose a flow to run."
        if (s.hour !in 0..23 || s.minute !in 0..59) e += "The time is not valid."
        if (s.zoneId != null && runCatching { ZoneId.of(s.zoneId) }.isFailure) e += "That time zone is not valid."
        if (s.days.any { it !in 1..7 }) e += "A weekday is not valid."
        if (s.startDate != null && s.endDate != null && s.endDate.isBefore(s.startDate)) e += "The end date is before the start date."

        when (s.type) {
            ScheduleType.ONCE -> if (s.startDate == null) e += "Choose the day it should run."
            ScheduleType.DAILY -> {}
            ScheduleType.WEEKLY -> {
                if (s.days.isEmpty()) e += "Choose at least one weekday."
                if (s.every !in 1..52) e += "Weeks between runs must be 1 to 52."
            }
            ScheduleType.CUSTOM -> {
                if (s.every < 1) e += "The interval must be at least 1."
                else if (s.every.toLong() * s.unit.minutes < ScheduleCalculator.MIN_INTERVAL_MINUTES) e += "Android does not allow background work more often than every ${ScheduleCalculator.MIN_INTERVAL_MINUTES} minutes, so the interval must be at least that."
                if (s.every > 10_000) e += "That interval is too large."
            }
        }

        if (s.conditions.minBattery != 0 && s.conditions.minBattery !in 5..95) e += "The battery level must be between 5% and 95%."
        if (s.conditions.deviceIdle && flowNeedsUi) e += "This flow taps or opens apps, which cannot happen while the phone is idle. Turn off \"Only when idle\" or choose a flow that works in the background."
        if (s.graceMinutes !in 0..1440) e += "\"Run late up to\" must be between 0 and 24 hours."
        if (s.failure.maxRetries !in 0..5) e += "Retries must be 0 to 5."
        if (s.failure.retryDelayMinutes !in 1..240) e += "The retry delay must be 1 to 240 minutes."
        if (s.failure.pauseAfterFailures !in 0..20) e += "Pause after failures must be 0 to 20."

        if (e.isEmpty()) {
            val next = ScheduleCalculator.nextAfter(s, now, device)
            if (next == null) e += if (s.type == ScheduleType.ONCE) "That time has already passed." else "This schedule would never run again. Check the dates and weekdays."
        }
        return e
    }
}

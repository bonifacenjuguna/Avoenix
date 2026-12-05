package com.avoenix.app.schedule

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

enum class ScheduleType(val label: String) { ONCE("Once"), DAILY("Daily"), WEEKLY("Weekly"), CUSTOM("Custom") }

/** Units for "every N …". Weeks are covered by Weekly, so the smallest unit is minutes and the largest days. */
enum class IntervalUnit(val label: String, val minutes: Long) { MINUTES("minutes", 1), HOURS("hours", 60), DAYS("days", 1440) }

enum class NetworkNeed(val label: String) { NONE("Not needed"), ANY("Any connection"), UNMETERED("Wi-Fi or unmetered") }

enum class RunResult { SUCCESS, FAILED, MISSED }

/** Why a run is happening: it was due, it is a retry after a failure, or the user pressed Run now. */
enum class TriggerKind { DUE, RETRY, MANUAL }

/** What must be true for a run to start. Anything unmet makes the run wait, never silently skip. */
data class Conditions(
    val charging: Boolean = false,
    /** 0 = off, otherwise 5..95. */
    val minBattery: Int = 0,
    val network: NetworkNeed = NetworkNeed.NONE,
    val deviceIdle: Boolean = false
) {
    val any get() = charging || minBattery > 0 || network != NetworkNeed.NONE || deviceIdle
}

data class FailurePolicy(
    val maxRetries: Int = 2,
    val retryDelayMinutes: Int = 5,
    /** Pause the schedule after this many runs in a row that failed for good. 0 = never pause. */
    val pauseAfterFailures: Int = 3,
    val notifyOnFailure: Boolean = true,
    val notifyOnSuccess: Boolean = false
)

/**
 * One schedule. The first block is what the user configured; the second block is state the scheduler keeps.
 * Times are wall-clock in [zoneId] (null = follow the phone's time zone), so "08:00" stays 08:00 across daylight saving.
 */
data class Schedule(
    val id: String,
    val workflowId: String,
    val type: ScheduleType,
    val hour: Int,
    val minute: Int,
    /** 1 = Monday ... 7 = Sunday (java.time.DayOfWeek). Used by Weekly, and as an optional filter for Custom. */
    val days: Set<Int> = emptySet(),
    /** Weekly: every N weeks. Custom: every N [unit]. */
    val every: Int = 1,
    val unit: IntervalUnit = IntervalUnit.DAYS,
    /** Once: the day it runs. Recurring: the first day. */
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val zoneId: String? = null,
    /** Ask Android for an exact alarm (needs the "Alarms & reminders" access on newer Android). */
    val exact: Boolean = false,
    /** How late a run may still start when the phone was off, busy or conditions were unmet. */
    val graceMinutes: Int = 60,
    val conditions: Conditions = Conditions(),
    val failure: FailurePolicy = FailurePolicy(),
    val enabled: Boolean = true,
    val createdAt: Long,

    // ---- state kept by the scheduler
    val lastRunAt: Long? = null,
    val lastResult: RunResult? = null,
    val lastDetail: String = "",
    val nextRunAt: Long? = null,
    val retryAt: Long? = null,
    val retryOccurrence: Long? = null,
    val attempt: Int = 0,
    val consecutiveFailures: Int = 0,
    val pausedReason: String? = null,
    val completed: Boolean = false,
    /** The newest occurrence that has been dealt with; a job for an older or equal one is a duplicate. */
    val handledOccurrence: Long = 0,
    /** Set while a due run is waiting for a condition, so the dashboard can say why. */
    val waiting: String? = null
) {
    val isActive get() = enabled && pausedReason == null && !completed

    fun toJson(): JSONObject = JSONObject()
        .put("v", 1).put("id", id).put("flow", workflowId).put("type", type.name).put("h", hour).put("m", minute)
        .put("days", JSONArray(days.sorted())).put("every", every).put("unit", unit.name)
        .put("start", startDate?.toString() ?: JSONObject.NULL).put("end", endDate?.toString() ?: JSONObject.NULL)
        .put("zone", zoneId ?: JSONObject.NULL).put("exact", exact).put("grace", graceMinutes)
        .put("cond", JSONObject().put("charging", conditions.charging).put("bat", conditions.minBattery).put("net", conditions.network.name).put("idle", conditions.deviceIdle))
        .put("fail", JSONObject().put("retries", failure.maxRetries).put("delay", failure.retryDelayMinutes).put("pause", failure.pauseAfterFailures)
            .put("nf", failure.notifyOnFailure).put("ns", failure.notifyOnSuccess))
        .put("enabled", enabled).put("created", createdAt)
        .put("lastRun", lastRunAt ?: JSONObject.NULL).put("lastResult", lastResult?.name ?: JSONObject.NULL).put("lastDetail", lastDetail)
        .put("next", nextRunAt ?: JSONObject.NULL).put("retryAt", retryAt ?: JSONObject.NULL).put("retryOcc", retryOccurrence ?: JSONObject.NULL)
        .put("attempt", attempt).put("fails", consecutiveFailures).put("paused", pausedReason ?: JSONObject.NULL)
        .put("done", completed).put("handled", handledOccurrence).put("waiting", waiting ?: JSONObject.NULL)

    companion object {
        private fun JSONObject.long(k: String): Long? = if (isNull(k)) null else optLong(k)
        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).ifBlank { null }

        /** Reads a schedule defensively: anything missing or invalid falls back to a safe default, never throws on shape. */
        fun fromJson(o: JSONObject): Schedule {
            val cond = o.optJSONObject("cond") ?: JSONObject()
            val fail = o.optJSONObject("fail") ?: JSONObject()
            val d = o.optJSONArray("days")
            return Schedule(
                id = o.getString("id"), workflowId = o.getString("flow"),
                type = runCatching { ScheduleType.valueOf(o.optString("type")) }.getOrDefault(ScheduleType.DAILY),
                hour = o.optInt("h", 8), minute = o.optInt("m", 0),
                days = if (d == null) emptySet() else (0 until d.length()).map { d.optInt(it) }.filter { it in 1..7 }.toSet(),
                every = o.optInt("every", 1).coerceAtLeast(1),
                unit = runCatching { IntervalUnit.valueOf(o.optString("unit")) }.getOrDefault(IntervalUnit.DAYS),
                startDate = o.str("start")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                endDate = o.str("end")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                zoneId = o.str("zone"), exact = o.optBoolean("exact"), graceMinutes = o.optInt("grace", 60),
                conditions = Conditions(cond.optBoolean("charging"), cond.optInt("bat"),
                    runCatching { NetworkNeed.valueOf(cond.optString("net")) }.getOrDefault(NetworkNeed.NONE), cond.optBoolean("idle")),
                failure = FailurePolicy(fail.optInt("retries", 2), fail.optInt("delay", 5), fail.optInt("pause", 3), fail.optBoolean("nf", true), fail.optBoolean("ns")),
                enabled = o.optBoolean("enabled", true), createdAt = o.optLong("created"),
                lastRunAt = o.long("lastRun"), lastResult = o.str("lastResult")?.let { runCatching { RunResult.valueOf(it) }.getOrNull() },
                lastDetail = o.optString("lastDetail"), nextRunAt = o.long("next"), retryAt = o.long("retryAt"), retryOccurrence = o.long("retryOcc"),
                attempt = o.optInt("attempt"), consecutiveFailures = o.optInt("fails"), pausedReason = o.str("paused"),
                completed = o.optBoolean("done"), handledOccurrence = o.optLong("handled"), waiting = o.str("waiting")
            )
        }
    }
}

/** One line of schedule history: an attempt to run, with its outcome. */
data class ScheduleRun(
    val id: String,
    val scheduleId: String,
    val workflowId: String,
    val workflowName: String,
    val startedAt: Long,
    val endedAt: Long,
    val result: RunResult,
    val detail: String,
    val retryCount: Int,
    val kind: TriggerKind
) {
    val durationMs get() = (endedAt - startedAt).coerceAtLeast(0)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("s", scheduleId).put("f", workflowId).put("n", workflowName)
        .put("t0", startedAt).put("t1", endedAt).put("r", result.name).put("d", detail).put("c", retryCount).put("k", kind.name)

    companion object {
        fun fromJson(o: JSONObject) = ScheduleRun(
            o.getString("id"), o.getString("s"), o.optString("f"), o.optString("n"), o.optLong("t0"), o.optLong("t1"),
            runCatching { RunResult.valueOf(o.optString("r")) }.getOrDefault(RunResult.FAILED), o.optString("d"), o.optInt("c"),
            runCatching { TriggerKind.valueOf(o.optString("k")) }.getOrDefault(TriggerKind.DUE)
        )
    }
}

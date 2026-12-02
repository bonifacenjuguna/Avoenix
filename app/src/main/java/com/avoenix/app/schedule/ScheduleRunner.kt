package com.avoenix.app.schedule

import java.time.Instant
import java.time.ZoneId

/** What the runner needs to know about a flow. [needsUi] = it taps, scrolls, opens apps or takes screenshots. */
class FlowFacts(val id: String, val name: String, val needsUi: Boolean)

/** Result of checking whether a flow can run right now. [retryable] failures may clear up on their own. */
sealed class Preflight {
    object Ok : Preflight()
    class Fail(val reason: String, val retryable: Boolean) : Preflight()
}

/** How a run of the existing Automation Engine ended. [busy] = another flow was running, so it never started. */
class ExecOutcome(val started: Boolean, val success: Boolean, val detail: String, val busy: Boolean = false)

enum class Note { SUCCESS, FAILURE, PAUSED, MISSED }

/**
 * Everything the runner touches that is not plain logic. The Android implementation uses WorkManager, the real
 * Automation Engine and system services; the tests use a fake with a virtual clock.
 */
interface SchedulePorts {
    fun now(): Long
    fun deviceZone(): ZoneId
    fun load(id: String): Schedule?
    fun save(s: Schedule)
    fun flow(id: String): FlowFacts?
    /** May wait briefly (for example for the accessibility service to reconnect after the process restarted). */
    suspend fun preflight(flowId: String): Preflight
    /** Human-readable reasons the conditions are not met right now. Empty = go. */
    fun unmet(c: Conditions, needsUi: Boolean): List<String>
    suspend fun execute(flowId: String): ExecOutcome
    fun record(run: ScheduleRun)
    /** Arrange the next job for [s]: at its retryAt if set, otherwise its nextRunAt. Cancels when both are null. */
    fun plan(s: Schedule)
    fun notify(note: Note, s: Schedule, flowName: String, detail: String)
    fun tryLock(scheduleId: String): Boolean
    fun unlock(scheduleId: String)
    fun newRunId(): String
}

sealed class Handled {
    object Gone : Handled()
    class Skipped(val why: String) : Handled()
    class Deferred(val until: Long, val why: String) : Handled()
    class Ran(val result: RunResult, val detail: String) : Handled()
}

/**
 * Decides what happens when a schedule's job fires. It never runs a flow itself: it asks the existing
 * Automation Engine (through [SchedulePorts.execute]) and records and plans around the answer.
 *
 * Guarantees:
 *  - The same occurrence never runs twice (handledOccurrence plus a per-schedule lock).
 *  - A run is only attempted when the flow exists, passes the engine's own validation and the conditions hold.
 *  - Retries are bounded; a schedule that keeps failing is paused instead of looping.
 *  - Every attempt leaves a history entry and the next job is always planned (or the schedule is completed).
 */
class ScheduleRunner(private val p: SchedulePorts) {

    companion object {
        /** How long a waiting run waits before checking its conditions again. */
        const val RECHECK_MINUTES = 5L
        /** Even with "run late up to: 0" a run may start this late, because background timing is never exact. */
        const val BASE_TOLERANCE_MINUTES = 5L
    }

    suspend fun handle(id: String, kind: TriggerKind, occurrence: Long, attempt: Int): Handled {
        val first = p.load(id) ?: return Handled.Gone
        if (kind != TriggerKind.MANUAL) {
            if (!first.isActive) { p.plan(first.copy(nextRunAt = null, retryAt = null)); return Handled.Skipped("The schedule is switched off, paused or finished.") }
            if (kind == TriggerKind.DUE && occurrence <= first.handledOccurrence) return Handled.Skipped("This run was already handled.")
        }
        if (!p.tryLock(id)) return Handled.Skipped("This schedule is already running.")
        try {
            return run(first, kind, occurrence, attempt)
        } finally {
            p.unlock(id)
        }
    }

    private suspend fun run(s0: Schedule, kind: TriggerKind, occurrence: Long, attempt: Int): Handled {
        var s = s0
        val now = p.now()
        val manual = kind == TriggerKind.MANUAL
        val flow = p.flow(s.workflowId)

        // ---- the flow is gone: stop for good and say so
        if (flow == null) {
            val msg = "The flow this schedule runs no longer exists."
            p.record(entry(s, "", now, now, RunResult.FAILED, msg, attempt, kind))
            s = s.copy(lastRunAt = now, lastResult = RunResult.FAILED, lastDetail = msg, pausedReason = msg, nextRunAt = null, retryAt = null, retryOccurrence = null, waiting = null)
            p.save(s); p.plan(s)
            if (!manual) p.notify(Note.PAUSED, s, s.workflowId, msg)
            return Handled.Ran(RunResult.FAILED, msg)
        }

        val lateMs = (now - occurrence).coerceAtLeast(0)
        val toleranceMs = maxOf(s.graceMinutes.toLong(), BASE_TOLERANCE_MINUTES) * 60_000L

        // ---- too late to run: record it as missed and move on
        if (!manual && lateMs > toleranceMs) {
            val why = s.waiting?.let { "Waited too long: $it" } ?: "The phone was off or busy and the run was more than ${describeMinutes(maxOf(s.graceMinutes.toLong(), BASE_TOLERANCE_MINUTES))} late."
            return finish(s, flow, kind, occurrence, attempt, now, now, RunResult.MISSED, why, retryable = false)
        }

        // ---- conditions: wait, do not skip
        if (!manual) {
            val unmet = p.unmet(s.conditions, flow.needsUi)
            if (unmet.isNotEmpty()) return defer(s, occurrence, attempt, now, unmet.joinToString("; "))
        }

        // ---- can the engine run it at all?
        when (val pre = p.preflight(s.workflowId)) {
            is Preflight.Fail -> return finish(s, flow, kind, occurrence, attempt, now, p.now(), RunResult.FAILED, pre.reason, retryable = pre.retryable)
            Preflight.Ok -> {}
        }

        // ---- run through the existing engine
        val started = p.now()
        val out = p.execute(s.workflowId)
        val ended = p.now()
        if (out.busy) {
            if (manual) return finish(s, flow, kind, occurrence, attempt, started, ended, RunResult.FAILED, "Another flow is running. Try again in a moment.", retryable = false)
            return defer(s, occurrence, attempt, ended, "another flow is running")
        }
        return finish(s, flow, kind, occurrence, attempt, started, ended, if (out.success) RunResult.SUCCESS else RunResult.FAILED, out.detail, retryable = true)
    }

    /** The run cannot start yet: remember why and look again soon. Not a failure, not a retry. */
    private fun defer(s: Schedule, occurrence: Long, attempt: Int, now: Long, why: String): Handled {
        val until = now + RECHECK_MINUTES * 60_000L
        val next = s.copy(waiting = why, retryAt = until, retryOccurrence = occurrence, attempt = attempt)
        p.save(next); p.plan(next)
        return Handled.Deferred(until, why)
    }

    private fun finish(
        s0: Schedule, flow: FlowFacts, kind: TriggerKind, occurrence: Long, attempt: Int,
        started: Long, ended: Long, result: RunResult, detail: String, retryable: Boolean
    ): Handled {
        var s = s0
        val manual = kind == TriggerKind.MANUAL
        p.record(entry(s, flow.name, started, ended, result, detail, attempt, kind))

        // ---- a manual run records the outcome but never changes the plan
        if (manual) {
            s = s.copy(lastRunAt = ended, lastResult = result, lastDetail = detail, consecutiveFailures = if (result == RunResult.SUCCESS) 0 else s.consecutiveFailures)
            p.save(s)
            return Handled.Ran(result, detail)
        }

        // ---- a failure that may be retried
        if (result == RunResult.FAILED && retryable && attempt < s.failure.maxRetries) {
            val at = ended + s.failure.retryDelayMinutes * 60_000L
            s = s.copy(lastRunAt = ended, lastResult = result, lastDetail = detail, waiting = null, retryAt = at, retryOccurrence = occurrence, attempt = attempt + 1)
            p.save(s); p.plan(s)
            return Handled.Ran(result, detail)
        }

        // ---- the occurrence is finished (success, final failure, or missed)
        val fails = when (result) { RunResult.SUCCESS -> 0; RunResult.FAILED -> s.consecutiveFailures + 1; RunResult.MISSED -> s.consecutiveFailures }
        val next = if (s.type == ScheduleType.ONCE) null
            else ScheduleCalculator.nextAfter(s, Instant.ofEpochMilli(maxOf(ended, occurrence)), p.deviceZone())?.toEpochMilli()
        val pause = result == RunResult.FAILED && s.failure.pauseAfterFailures > 0 && fails >= s.failure.pauseAfterFailures
        s = s.copy(
            lastRunAt = ended, lastResult = result, lastDetail = detail, handledOccurrence = occurrence, waiting = null,
            retryAt = null, retryOccurrence = null, attempt = 0, consecutiveFailures = fails,
            nextRunAt = if (pause) null else next, completed = next == null && !pause,
            pausedReason = if (pause) "Paused after $fails failed runs in a row. The last problem: $detail" else null
        )
        p.save(s); p.plan(s)

        when {
            pause -> p.notify(Note.PAUSED, s, flow.name, detail)
            result == RunResult.FAILED && s.failure.notifyOnFailure -> p.notify(Note.FAILURE, s, flow.name, detail)
            result == RunResult.MISSED && s.failure.notifyOnFailure -> p.notify(Note.MISSED, s, flow.name, detail)
            result == RunResult.SUCCESS && s.failure.notifyOnSuccess -> p.notify(Note.SUCCESS, s, flow.name, detail)
        }
        return Handled.Ran(result, detail)
    }

    private fun entry(s: Schedule, flowName: String, t0: Long, t1: Long, r: RunResult, d: String, retry: Int, k: TriggerKind) =
        ScheduleRun(p.newRunId(), s.id, s.workflowId, flowName, t0, t1, r, d, retry, k)

    private fun describeMinutes(m: Long) = if (m % 60 == 0L && m >= 60) "${m / 60} h" else "$m min"

    // ------------------------------------------------------------------ recovery after the phone was off, or the clock changed

    /**
     * Brings every schedule back in line with "now" without running anything. Safe to call as often as needed
     * (boot, app start, time-zone or clock change): planning always replaces what was planned before, so a schedule
     * never ends up with two jobs.
     *  - Overdue: it is planned for immediately; the job then decides between running late and recording a missed run.
     *  - A retry or wait in progress is kept as it is.
     *  - Otherwise its next time is recomputed, which is what corrects a time-zone or clock change.
     */
    fun recover(ids: List<String>) {
        for (id in ids) {
            val s = p.load(id) ?: continue
            if (!s.isActive) { p.plan(s); continue }
            val now = p.now()
            val pending = s.retryAt ?: s.nextRunAt
            val occurrence = s.retryOccurrence ?: s.nextRunAt
            val alreadyHandled = s.retryAt == null && occurrence != null && occurrence <= s.handledOccurrence
            if (pending != null && occurrence != null && !alreadyHandled && (s.retryAt != null || pending <= now)) { p.plan(s); continue }
            val next = ScheduleCalculator.nextAfter(s, Instant.ofEpochMilli(now), p.deviceZone())?.toEpochMilli()
            val fixed = s.copy(nextRunAt = next, completed = next == null)
            p.save(fixed); p.plan(fixed)
        }
    }
}

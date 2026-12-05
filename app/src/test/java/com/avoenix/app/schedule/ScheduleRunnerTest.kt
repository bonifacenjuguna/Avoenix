package com.avoenix.app.schedule

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ScheduleRunnerTest {
    private val H = 3_600_000L; private val MIN = 60_000L

    private fun world(s: Schedule = sched(), flows: Map<String, FlowFacts> = mapOf("f1" to FlowFacts("f1", "Flow f1", true))): FakePorts {
        val next = ScheduleCalculator.nextAfter(s, Instant.ofEpochMilli(utc(2026, 11, 29)), ZoneId.of(NBO))!!.toEpochMilli()
        val scheduled = s.copy(nextRunAt = next)
        return FakePorts(scheduled, flows, clock = next)
    }
    private fun handle(p: FakePorts, kind: TriggerKind, occ: Long, attempt: Int = 0) = runBlocking { ScheduleRunner(p).handle("s1", kind, occ, attempt) }
    private fun st(p: FakePorts) = p.stored.getValue("s1")
    private fun followPlan(p: FakePorts): Handled { val pl = p.planned()!!; p.clock = pl.retryAt ?: pl.nextRunAt!!; return handle(p, if (pl.retryAt != null) TriggerKind.RETRY else TriggerKind.DUE, pl.retryOccurrence ?: pl.nextRunAt!!, pl.attempt) }

    @Test fun `success records, advances and plans the next run`() {
        val p = world(); val occ = st(p).nextRunAt!!
        val r = handle(p, TriggerKind.DUE, occ) as Handled.Ran
        assertEquals(RunResult.SUCCESS, r.result); assertEquals(1, p.executions.size)
        val s = st(p)
        assertEquals(occ, s.handledOccurrence); assertEquals(RunResult.SUCCESS, s.lastResult)
        assertEquals(ScheduleCalculator.nextAfter(s, Instant.ofEpochMilli(occ), ZoneId.of(NBO))!!.toEpochMilli(), s.nextRunAt)
        assertEquals(s.nextRunAt, p.plannedAt()); assertEquals(RunResult.SUCCESS, p.records.single().result); assertTrue(p.notes.isEmpty())
    }

    @Test fun `the same occurrence never runs twice`() {
        val p = world(); val occ = st(p).nextRunAt!!
        handle(p, TriggerKind.DUE, occ); val again = handle(p, TriggerKind.DUE, occ)
        assertTrue(again is Handled.Skipped); assertEquals(1, p.executions.size)
    }

    @Test fun `a schedule that is already running is not started again`() {
        val p = world(); p.lock("s1")
        assertTrue(handle(p, TriggerKind.DUE, st(p).nextRunAt!!) is Handled.Skipped); assertTrue(p.executions.isEmpty())
    }

    @Test fun `a disabled schedule does not run and its job is cancelled`() {
        val p = world(sched(enabled = false)); p.plans["s1"] = st(p)
        assertTrue(handle(p, TriggerKind.DUE, st(p).nextRunAt!!) is Handled.Skipped)
        assertTrue(p.executions.isEmpty()); assertNull(p.planned())
    }

    @Test fun `a deleted flow pauses the schedule and notifies`() {
        val p = world(flows = emptyMap()); handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        val s = st(p)
        assertTrue(p.executions.isEmpty()); assertNotNull(s.pausedReason); assertNull(s.nextRunAt); assertNull(p.planned()); assertEquals(listOf(Note.PAUSED), p.notes)
    }

    @Test fun `a missing permission fails clearly without retrying`() {
        val p = world(); p.pre = Preflight.Fail("Accessibility Engine is off", false); handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        val s = st(p)
        assertTrue(p.executions.isEmpty()); assertEquals(1, s.consecutiveFailures); assertNull(s.retryAt); assertNotNull(s.nextRunAt); assertEquals(listOf(Note.FAILURE), p.notes)
        assertEquals("Accessibility Engine is off", p.records.single().detail)
    }

    @Test fun `a transient problem is retried after the configured delay`() {
        val p = world(); p.pre = Preflight.Fail("not connected yet", true); handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        val s = st(p)
        assertEquals(p.clock + 5 * MIN, s.retryAt); assertEquals(1, s.attempt); assertTrue(p.notes.isEmpty())
    }

    @Test fun `retries are bounded to one plus maxRetries and only the final failure notifies`() {
        val p = world(sched(failure = FailurePolicy(maxRetries = 2, retryDelayMinutes = 5, pauseAfterFailures = 0)))
        repeat(10) { p.results.addLast(ExecOutcome(true, false, "boom")) }
        handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        var guard = 0
        while (p.planned()?.retryAt != null && guard++ < 20) followPlan(p)
        assertEquals(3, p.executions.size); assertEquals(1, st(p).consecutiveFailures); assertEquals(0, st(p).attempt)
        assertNull(p.planned()!!.retryAt); assertEquals(listOf(Note.FAILURE), p.notes); assertEquals(listOf(0, 1, 2), p.records.map { it.retryCount })
    }

    @Test fun `a retry that succeeds clears the failure`() {
        val p = world(); p.results.addLast(ExecOutcome(true, false, "boom")); p.results.addLast(ExecOutcome(true, true, "ok"))
        val occ = st(p).nextRunAt!!; handle(p, TriggerKind.DUE, occ); followPlan(p)
        assertEquals(RunResult.SUCCESS, st(p).lastResult); assertEquals(0, st(p).consecutiveFailures); assertEquals(occ, st(p).handledOccurrence); assertTrue(p.notes.isEmpty())
    }

    @Test fun `pauses after N failed runs in a row and then stays quiet`() {
        val p = world(sched(failure = FailurePolicy(maxRetries = 0, pauseAfterFailures = 3)))
        repeat(10) { p.results.addLast(ExecOutcome(true, false, "boom")) }
        repeat(3) { val occ = st(p).nextRunAt!!; p.clock = occ; handle(p, TriggerKind.DUE, occ) }
        val s = st(p)
        assertNotNull(s.pausedReason); assertNull(s.nextRunAt); assertNull(p.planned()); assertEquals(listOf(Note.FAILURE, Note.FAILURE, Note.PAUSED), p.notes); assertEquals(3, p.executions.size)
        assertTrue(handle(p, TriggerKind.DUE, 1) is Handled.Skipped); assertEquals(3, p.executions.size)
    }

    @Test fun `a success in between resets the failure count`() {
        val p = world(sched(failure = FailurePolicy(maxRetries = 0, pauseAfterFailures = 3)))
        listOf(false, false, true, false).forEach { ok -> p.results.addLast(ExecOutcome(true, ok, "x")) }
        repeat(4) { val occ = st(p).nextRunAt!!; p.clock = occ; handle(p, TriggerKind.DUE, occ) }
        assertNull(st(p).pausedReason); assertEquals(1, st(p).consecutiveFailures)
    }

    @Test fun `unmet conditions make the run wait, not fail, then it runs when they hold`() {
        val p = world(); p.unmet = listOf("the phone is not charging")
        val r = handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        assertTrue(r is Handled.Deferred); assertTrue(p.executions.isEmpty()); assertNotNull(st(p).waiting); assertEquals(p.clock + 5 * MIN, p.plannedAt()); assertTrue(p.records.isEmpty()); assertEquals(0, st(p).consecutiveFailures)
        p.unmet = emptyList(); val done = followPlan(p) as Handled.Ran
        assertEquals(RunResult.SUCCESS, done.result); assertEquals(1, p.executions.size); assertNull(st(p).waiting)
    }

    @Test fun `conditions never met within the grace time are recorded as missed`() {
        val p = world(sched(grace = 15)); p.unmet = listOf("no network"); val occ = st(p).nextRunAt!!
        handle(p, TriggerKind.DUE, occ)
        var guard = 0
        while (p.planned()?.retryAt != null && guard++ < 10) followPlan(p)
        assertTrue(p.executions.isEmpty()); assertEquals(RunResult.MISSED, st(p).lastResult); assertEquals(occ, st(p).handledOccurrence); assertEquals(listOf(Note.MISSED), p.notes); assertNull(p.planned()!!.retryAt)
    }

    @Test fun `another flow running defers the run and is not a failure`() {
        val p = world(); p.busy = true
        assertTrue(handle(p, TriggerKind.DUE, st(p).nextRunAt!!) is Handled.Deferred); assertEquals("another flow is running", st(p).waiting); assertEquals(0, st(p).consecutiveFailures)
    }

    @Test fun `late within the grace time still runs, later than that is missed`() {
        val a = world(sched(grace = 60)); val occ = st(a).nextRunAt!!; a.clock = occ + 40 * MIN
        assertEquals(RunResult.SUCCESS, (handle(a, TriggerKind.DUE, occ) as Handled.Ran).result)
        val b = world(sched(grace = 60)); b.clock = occ + 3 * H
        assertEquals(RunResult.MISSED, (handle(b, TriggerKind.DUE, occ) as Handled.Ran).result); assertTrue(b.executions.isEmpty()); assertTrue(st(b).nextRunAt!! > b.clock)
    }

    @Test fun `a one-time schedule completes and leaves nothing planned`() {
        val p = world(sched(ScheduleType.ONCE, start = "2026-11-29")); handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        assertTrue(st(p).completed); assertNull(st(p).nextRunAt); assertNull(p.planned())
    }

    @Test fun `run now records a result but never moves the plan, and a success clears failures`() {
        val p = world(); p.stored["s1"] = st(p).copy(consecutiveFailures = 2); p.plan(st(p)); val before = p.planned(); val next = st(p).nextRunAt
        handle(p, TriggerKind.MANUAL, p.clock)
        assertEquals(next, st(p).nextRunAt); assertEquals(before, p.planned()); assertEquals(RunResult.SUCCESS, st(p).lastResult); assertEquals(0, st(p).consecutiveFailures)
    }

    @Test fun `recovery re-plans, keeps one job per schedule and leaves overdue ones to the job`() {
        val p = world(); val next = st(p).nextRunAt!!
        p.clock = next - 3 * H; p.stored["s1"] = st(p).copy(nextRunAt = next + 10 * H); ScheduleRunner(p).recover(listOf("s1"))
        assertEquals(next, st(p).nextRunAt); assertEquals(next, p.plannedAt())
        p.clock = next + H; ScheduleRunner(p).recover(listOf("s1")); assertEquals(next, p.plannedAt())
        repeat(2) { ScheduleRunner(p).recover(listOf("s1")) }; assertEquals(1, p.plans.size)
    }

    @Test fun `after a time-zone change recovery moves the next run to 08-00 local`() {
        val p = world(); p.zone = LON; p.clock = utc(2026, 11, 29, 1); ScheduleRunner(p).recover(listOf("s1"))
        assertEquals(utc(2026, 11, 29, 8), st(p).nextRunAt); assertEquals(utc(2026, 11, 29, 8), p.plannedAt())
    }

    @Test fun `recovery cancels the job of a disabled schedule and keeps a waiting retry`() {
        val d = world(sched(enabled = false)); d.plans["s1"] = st(d); ScheduleRunner(d).recover(listOf("s1")); assertNull(d.planned())
        val w = world(); w.unmet = listOf("x"); handle(w, TriggerKind.DUE, st(w).nextRunAt!!); val before = w.planned(); w.clock += MIN; ScheduleRunner(w).recover(listOf("s1")); assertEquals(before, w.planned())
    }

    @Test fun `an always failing flow never loops`() {
        val p = world(sched(failure = FailurePolicy(maxRetries = 3, retryDelayMinutes = 1, pauseAfterFailures = 0)))
        repeat(1000) { p.results.addLast(ExecOutcome(true, false, "x")) }
        handle(p, TriggerKind.DUE, st(p).nextRunAt!!)
        var steps = 0
        while (steps < 500 && p.planned() != null && st(p).consecutiveFailures < 3) { followPlan(p); steps++ }
        assertTrue(steps < 500); assertTrue(p.executions.size.toDouble() / st(p).consecutiveFailures.coerceAtLeast(1) <= 4.0)
    }
}

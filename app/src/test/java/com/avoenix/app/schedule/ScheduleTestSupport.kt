package com.avoenix.app.schedule

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

fun utc(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0): Long = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

const val NBO = "Africa/Nairobi"
const val NY = "America/New_York"
const val LON = "Europe/London"

fun sched(
    type: ScheduleType = ScheduleType.DAILY, h: Int = 8, m: Int = 0, days: Set<Int> = emptySet(), every: Int = 1, unit: IntervalUnit = IntervalUnit.DAYS,
    start: String? = null, end: String? = null, zone: String? = null, grace: Int = 60, enabled: Boolean = true,
    failure: FailurePolicy = FailurePolicy(), conditions: Conditions = Conditions(), id: String = "s1", flow: String = "f1"
) = Schedule(id, flow, type, h, m, days, every, unit, start?.let { LocalDate.parse(it) }, end?.let { LocalDate.parse(it) }, zone, false, grace, conditions, failure, enabled, utc(2026, 1, 1))

/** In-memory ports with a virtual clock: nothing waits for real time. One planned job per schedule, as with WorkManager's unique work. */
class FakePorts(var schedule: Schedule?, flows: Map<String, FlowFacts> = mapOf("f1" to FlowFacts("f1", "Flow f1", true)), var zone: String = NBO, var clock: Long = 0) : SchedulePorts {
    val flows = flows.toMutableMap()
    val stored = HashMap<String, Schedule>().also { m -> schedule?.let { m[it.id] = it } }
    val executions = ArrayList<Long>(); val records = ArrayList<ScheduleRun>(); val notes = ArrayList<Note>()
    val plans = HashMap<String, Schedule>()
    var results = ArrayDeque<ExecOutcome>(); var pre: Preflight = Preflight.Ok; var unmet: List<String> = emptyList(); var busy = false
    private val locks = HashSet<String>(); private var n = 0

    fun planned(id: String = "s1") = plans[id]
    fun plannedAt(id: String = "s1") = plans[id]?.let { it.retryAt ?: it.nextRunAt }
    fun lock(id: String) { locks += id }

    override fun now() = clock
    override fun deviceZone(): ZoneId = ZoneId.of(zone)
    override fun load(id: String) = stored[id]
    override fun save(s: Schedule) { stored[s.id] = s }
    override fun flow(id: String) = flows[id]
    override suspend fun preflight(flowId: String) = pre
    override fun unmet(c: Conditions, needsUi: Boolean) = unmet
    override suspend fun execute(flowId: String): ExecOutcome {
        executions += clock
        if (busy) return ExecOutcome(false, false, "busy", busy = true)
        return results.removeFirstOrNull() ?: ExecOutcome(true, true, "ok")
    }
    override fun record(run: ScheduleRun) { records += run }
    override fun plan(s: Schedule) { if (s.isActive && (s.retryAt ?: s.nextRunAt) != null) plans[s.id] = s else plans.remove(s.id) }
    override fun notify(note: Note, s: Schedule, flowName: String, detail: String) { notes += note }
    override fun tryLock(scheduleId: String) = locks.add(scheduleId)
    override fun unlock(scheduleId: String) { locks.remove(scheduleId) }
    override fun newRunId() = "run-${n++}"
}

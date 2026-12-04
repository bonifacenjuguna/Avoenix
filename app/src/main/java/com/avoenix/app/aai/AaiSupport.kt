package com.avoenix.app.aai

import com.avoenix.app.core.Workflow
import com.avoenix.app.notifrules.NotifRule
import com.avoenix.app.schedule.Schedule
import com.avoenix.app.schedule.ScheduleType
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Shared context for one analysis run: the snapshot, derived indexes and the notes the analyzers add. */
internal class Ctx(val snap: AaiSnapshot, val opts: AaiOptions) {
    val profiles = Profiles(snap)
    val notes = ArrayList<String>()
    val appName: (String) -> String = profiles.appName

    private val flowName: Map<String, String> = snap.workflows.associate { it.id to it.name.ifBlank { "Untitled flow" } }
    fun nameOf(flowId: String): String = flowName[flowId] ?: "a deleted flow"

    val schedulesByFlow: Map<String, List<Schedule>> = snap.schedules.groupBy { it.workflowId }
    val rulesByFlow: Map<String, List<NotifRule>> = snap.rules.filter { it.workflowId != null }.groupBy { it.workflowId!! }

    fun activeSchedules(flowId: String) = schedulesByFlow[flowId].orEmpty().filter { it.isActive }
    fun activeRules(flowId: String) = rulesByFlow[flowId].orEmpty().filter { it.isActive }

    /** Something can start this flow right now: its own trigger is on, or an active schedule or rule points at it. */
    fun isLive(w: Workflow) = w.isEventDriven() || activeSchedules(w.id).isNotEmpty() || activeRules(w.id).isNotEmpty()

    /** True when the flow can also be started by something other than its own trigger (a schedule, a rule). */
    fun hasExternalStarter(w: Workflow) = activeSchedules(w.id).isNotEmpty() || activeRules(w.id).isNotEmpty()

    fun flowSubject(w: Workflow) = AaiSubject(SubjectKind.FLOW, w.id, w.name.ifBlank { "Untitled flow" })
    fun scheduleSubject(s: Schedule) = AaiSubject(SubjectKind.SCHEDULE, s.id, scheduleLabel(s))
    fun ruleSubject(r: NotifRule) = AaiSubject(SubjectKind.NOTIF_RULE, r.id, r.name.ifBlank { "Untitled rule" })
    fun appSubject(pkg: String) = AaiSubject(SubjectKind.APP, pkg, appName(pkg))

    fun scheduleLabel(s: Schedule): String = "Schedule for \"${nameOf(s.workflowId)}\" · ${scheduleWhen(s)}"

    fun startedBy(w: Workflow): List<String> = buildList {
        if (w.enabled && w.trigger in EVENT_TRIGGERS) add("Its trigger (${w.triggerWords()})")
        activeSchedules(w.id).forEach { add("Schedule · ${scheduleWhen(it)}") }
        activeRules(w.id).forEach { add("Notification rule \"${it.name.ifBlank { "Untitled rule" }}\"") }
    }

    /** One AAI finding, with the stable key filled in. */
    fun finding(
        code: String, area: AaiArea, severity: AaiSeverity, confidence: AaiConfidence,
        title: String, summary: String, subjects: List<AaiSubject>,
        evidence: List<String> = emptyList(), whenItHappens: String? = null, affected: List<String> = emptyList(),
        suggestions: List<String> = emptyList(), type: ConflictType? = null, observed: Boolean = false, keyExtra: String = ""
    ) = AaiFinding(
        code, area, severity, confidence, title, summary, subjects, evidence, whenItHappens, affected, suggestions, type, observed,
        stableKey(code, subjects.map { it.id }, keyExtra)
    )
}

internal fun two(n: Int) = n.toString().padStart(2, '0')

internal fun clock(h: Int, m: Int) = "${two(h)}:${two(m)}"

internal fun scheduleWhen(s: Schedule): String {
    val t = clock(s.hour, s.minute)
    fun day(d: Int) = runCatching { DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }.getOrDefault("?")
    return when (s.type) {
        ScheduleType.ONCE -> "once ${s.startDate ?: ""} $t".trim()
        ScheduleType.DAILY -> "daily $t"
        ScheduleType.WEEKLY -> "${s.days.sorted().joinToString(", ") { day(it) }} $t"
        ScheduleType.CUSTOM -> "every ${s.every} ${s.unit.label}"
    }
}

internal fun joinNames(names: List<String>, max: Int = 4): String {
    val q = names.map { "\"$it\"" }
    return if (q.size <= max) q.joinToString(", ") else q.take(max).joinToString(", ") + " and ${q.size - max} more"
}

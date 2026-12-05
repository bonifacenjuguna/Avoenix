package com.avoenix.app.aai

import com.avoenix.app.core.ActivityEntry
import com.avoenix.app.core.RunRecord
import com.avoenix.app.core.Workflow
import com.avoenix.app.notifrules.NotifRule
import com.avoenix.app.notifrules.TriggerRecord
import com.avoenix.app.schedule.Schedule
import com.avoenix.app.schedule.ScheduleRun
import java.time.ZoneId

/*
 * AAI (Avoenix Automation Intelligence): the data model.
 *
 * AAI is an analysis subsystem. It reads automations (flows, schedules, notification rules), their history and a few facts
 * about the device, and produces a report. It never runs, edits, enables or disables anything: the Automation Engine
 * stays the only thing that executes, and the person stays in control.
 *
 * Everything in this package is plain Kotlin with no Android types, so every rule can be unit tested on a laptop.
 * The Android side (reading app state, the screen) lives in AaiAndroid.kt and the UI package.
 */

/** Which of the four analyses a finding belongs to. */
enum class AaiArea(val label: String) {
    CONFLICT("Conflicts"),
    STRUCTURE("Structure"),
    DEPENDENCY("Dependencies"),
    LOGIC("Logic")
}

/** Ordered from least to most serious (the ordinal is used for sorting). */
enum class AaiSeverity(val label: String) { INFO("Info"), LOW("Low"), MEDIUM("Medium"), HIGH("High") }

/**
 * How sure AAI is. CERTAIN = follows directly from the configuration and the engine's documented behaviour.
 * LIKELY = follows unless the screen or timing behaves unusually. POSSIBLE = depends on what apps do at run time.
 * AAI says which one it is instead of pretending every finding is equally solid.
 */
enum class AaiConfidence(val label: String) { POSSIBLE("Possible"), LIKELY("Likely"), CERTAIN("Certain") }

/** What kind of interference a conflict finding describes. */
enum class ConflictType(val label: String) {
    /** Two flows start from the same event. The engine runs one flow at a time, so only the first runs. */
    SAME_EVENT("Same trigger"),
    /** Two flows start from events that can arrive close together; the later one is skipped while the first runs. */
    COMPETING_TRIGGERS("Competing triggers"),
    /** Two schedules fall due while the first is still running. */
    SCHEDULE_COLLISION("Schedule collision"),
    /** One flow's actions can start another flow, but the engine is busy while the first one runs. */
    TRIGGER_CHAIN("Trigger chain"),
    /** A flow can start itself or two flows can start each other. */
    FEEDBACK_LOOP("Feedback loop"),
    /** Two flows write the same thing in different ways (open different apps, scroll opposite ways). */
    CONFLICTING_WRITES("Conflicting actions"),
    /** Two flows do the same thing to the same target, so the effect may be doubled or undone. */
    DUPLICATE_ACTIONS("Duplicate actions"),
    /** A notification rule can never run because a higher priority rule always takes the notification first. */
    RULE_SHADOWED("Rule shadowed"),
    /** Two notification rules do the same job. */
    RULE_DUPLICATE("Duplicate rule"),
    /** Two rules both run for one notification, one after the other. */
    RULE_SEQUENCE("Rules run in sequence"),
    /** Two rules have the same priority and can match the same notification, so their order is an accident of creation time. */
    RULE_PRIORITY_TIE("Priority tie")
}

enum class SubjectKind(val label: String) { FLOW("Flow"), SCHEDULE("Schedule"), NOTIF_RULE("Notification rule"), APP("App"), SYSTEM("System") }

/** An automation (or app, or system capability) a finding is about. [id] is the flow, schedule or rule id; for apps it is the package name. */
data class AaiSubject(val kind: SubjectKind, val id: String, val name: String)

data class AaiFinding(
    /** Stable rule code, e.g. "AAI-CF-001". Documented in docs/SMART_ANALYSIS.md. */
    val code: String,
    val area: AaiArea,
    val severity: AaiSeverity,
    val confidence: AaiConfidence,
    val title: String,
    /** One or two sentences a person can read at a glance. */
    val summary: String,
    val subjects: List<AaiSubject>,
    /** The facts the finding rests on: configuration values, engine behaviour, history. */
    val evidence: List<String> = emptyList(),
    /** For conflicts: when and how the problem would actually occur. */
    val whenItHappens: String? = null,
    /** For conflicts: the actions involved ("Flow A: opens com.x"). */
    val affectedActions: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val conflictType: ConflictType? = null,
    /** True when the recorded history (runs, activity, schedule results) shows this problem has already happened. */
    val observed: Boolean = false,
    /** Stable across runs for the same problem, so a person can ignore a finding and it stays ignored. */
    val key: String
) {
    fun involves(id: String) = subjects.any { it.id == id }
}

/** Facts about the phone that AAI cannot work out from the automations alone. null = not known (AAI then says nothing about it). */
data class AaiSystem(
    val automationEngineOn: Boolean? = null,
    /** The accessibility service is switched on in Android settings. */
    val accessibilityOn: Boolean? = null,
    val notificationEngineOn: Boolean? = null,
    val overlayPermission: Boolean? = null
)

/** Everything AAI looks at, captured at one moment. Immutable, so an analysis can never see the app change under it. */
data class AaiSnapshot(
    val workflows: List<Workflow>,
    val schedules: List<Schedule> = emptyList(),
    val rules: List<NotifRule> = emptyList(),
    val flowRuns: List<RunRecord> = emptyList(),
    val scheduleRuns: List<ScheduleRun> = emptyList(),
    val triggerRecords: List<TriggerRecord> = emptyList(),
    val activity: List<ActivityEntry> = emptyList(),
    /** Apps the person selected in Supported Apps. */
    val supportedApps: Set<String> = emptySet(),
    /** Supported apps that were also approved for notifications. null = not known. */
    val notificationApps: Set<String>? = null,
    /** Packages that can be opened on this phone, among those the automations mention. null = not known. */
    val openablePackages: Set<String>? = null,
    val system: AaiSystem = AaiSystem(),
    val appLabels: Map<String, String> = emptyMap(),
    val nowMs: Long,
    val zone: ZoneId = ZoneId.systemDefault()
) {
    fun flow(id: String): Workflow? = workflows.firstOrNull { it.id == id }
    fun appName(pkg: String): String = appLabels[pkg]?.takeIf { it.isNotBlank() } ?: pkg
}

/** Knobs. The defaults are what the app uses; tests narrow them. */
data class AaiOptions(
    /** How far ahead schedule collisions are looked for. */
    val scheduleHorizonDays: Int = 14,
    val maxOccurrencesPerSchedule: Int = 400,
    /** Most paths walked through one flow before AAI gives up on path-based checks for it (it then says so). */
    val maxPathsPerFlow: Int = 4000,
    /** Most findings kept per rule code. The rest are summarised in the report notes. */
    val maxFindingsPerCode: Int = 30
)

/** Whether an automation looks fine, deserves a look, or has a real problem. Derived from its most serious finding. */
enum class AaiHealth(val label: String) { OK("No problems found"), REVIEW("Worth a look"), PROBLEM("Needs attention") }

data class AaiFlowSummary(
    val flowId: String,
    val name: String,
    val health: AaiHealth,
    val high: Int, val medium: Int, val low: Int, val info: Int,
    /** Fastest and slowest way through the flow, in milliseconds, from the engine's own timings. */
    val fastestMs: Long, val slowestMs: Long,
    val paths: Int,
    val pathsComplete: Boolean,
    /** What can start it, in words ("Notification rule \"Bank\"", "Schedule 08:00", "Trigger: app opens"). */
    val startedBy: List<String>
)

data class AaiStats(
    val flows: Int, val schedules: Int, val rules: Int,
    val high: Int, val medium: Int, val low: Int, val info: Int,
    val elapsedMs: Long
)

data class AaiReport(
    val generatedAt: Long,
    val findings: List<AaiFinding>,
    val graph: AaiGraph,
    val flowSummaries: Map<String, AaiFlowSummary>,
    val stats: AaiStats,
    /** Things AAI wants the reader to know about the analysis itself (a check was cut short, findings were capped). */
    val notes: List<String>
) {
    fun by(area: AaiArea) = findings.filter { it.area == area }
    fun forAutomation(id: String) = findings.filter { it.involves(id) }
}

internal fun stableKey(code: String, parts: List<String>, extra: String = ""): String =
    (listOf(code) + parts.sorted() + listOfNotNull(extra.takeIf { it.isNotEmpty() })).joinToString("|")

package com.avoenix.app.aai

import com.avoenix.app.core.ActionType
import com.avoenix.app.core.NodeKind
import com.avoenix.app.core.TriggerType
import com.avoenix.app.core.Workflow
import com.avoenix.app.notifrules.NotifRule
import com.avoenix.app.notifrules.TriggerResult
import com.avoenix.app.schedule.RunResult
import com.avoenix.app.schedule.Schedule
import com.avoenix.app.schedule.ScheduleCalculator
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A link from one flow to another: something flow [from] does can set off the trigger of flow [to].
 * [hasWorkAfter] says whether [from] still has steps to run after the step that sets it off (then the engine is busy
 * when the event arrives, and [to] is skipped).
 */
internal class EventLink(
    val from: Workflow, val to: Workflow, val certainty: ProducedEvent.Certainty,
    val via: String, val hasWorkAfter: Boolean
)

internal object EventLinks {
    fun compute(ctx: Ctx): List<EventLink> {
        val out = ArrayList<EventLink>()
        val receivers = ctx.snap.workflows.filter { it.isEventDriven() && it.targetPackage.isNotBlank() && ctx.profiles.of(it.id)?.let { p -> p.actions.isNotEmpty() } == true }
        for (a in ctx.snap.workflows) {
            val pa = ctx.profiles.of(a.id) ?: continue
            if (!ctx.isLive(a) && !a.enabled) continue
            for (node in pa.actions) {
                val step = node.step!!
                val events = Catalog.producedEvents(step, a)
                if (events.isEmpty()) continue
                val after = pa.graph.target(node.id, 0)?.let { id -> pa.graph.reachableFrom(id).mapNotNull { pa.graph.node(it) }.any { it.kind == NodeKind.CONDITION || (it.kind == NodeKind.ACTION && it.step?.action != ActionType.STOP) } } ?: false
                for (b in receivers) {
                    for (ev in events) {
                        if (ev.pkg != b.targetPackage) continue
                        val matches = when (b.trigger) {
                            TriggerType.APP_OPENED -> ev.kind == ProducedEvent.Kind.APP_OPENED
                            TriggerType.TEXT_DETECTED, TriggerType.ELEMENT_APPEARS -> ev.kind == ProducedEvent.Kind.UI_ACTIVITY && b.triggerValue.isNotBlank()
                            else -> false   // manual, and the phone's own events (nothing a flow does produces those)
                        }
                        if (!matches) continue
                        out += EventLink(a, b, ev.certainty, "${Catalog.describe(step, a, ctx.appName)} (${ev.via})", after)
                    }
                }
            }
        }
        // one link per (from, to, kind of certainty): keep the strongest, and "has work after" if any path does
        return out.groupBy { Triple(it.from.id, it.to.id, it.certainty) }.values.map { g -> g.first().let { f -> EventLink(f.from, f.to, f.certainty, f.via, g.any { it.hasWorkAfter }) } }
    }
}

/*
 * Smart Conflict Detection: automations that can get in each other's way.
 *
 * What "interfere" means in Avoenix is shaped by one fact: the Automation Engine runs ONE flow at a time. A flow that is
 * triggered while another is running is not queued, it is skipped. So the real conflicts are:
 *   - two flows that start from the same event (only the first one saved runs),
 *   - two schedules that fall due together (the later waits, and can miss its grace period),
 *   - a flow whose actions would start another flow (which is skipped while the first still runs),
 *   - notification rules where a higher-priority rule always takes the notification first,
 *   - flows that undo or double each other's actions.
 *
 *  AAI-CF-1xx  trigger competition      AAI-CF-2xx  schedule collisions     AAI-CF-3xx  chains and loops
 *  AAI-CF-4xx  notification rules       AAI-CF-5xx  incompatible or doubled actions (folded into the others as evidence)
 */
internal object ConflictAnalyzer {
    private val RECHECK_MS = Duration.ofMinutes(5).toMillis()          // ScheduleRunner.RECHECK_MINUTES
    private val BASE_TOLERANCE_MIN = 5L                                // ScheduleRunner.BASE_TOLERANCE_MINUTES

    fun run(ctx: Ctx, links: List<EventLink>): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        out += triggerCompetition(ctx)
        out += scheduleCollisions(ctx)
        out += chains(ctx, links)
        out += ruleConflicts(ctx)
        out += ruleFeedback(ctx)
        return out
    }

    // ------------------------------------------------------------------------------------------ incompatible actions

    private class Clash(val type: ConflictType, val text: String)

    /** How two flows' actions disagree when both act on the same thing. */
    private fun clashes(ctx: Ctx, a: Workflow, b: Workflow): List<Clash> {
        val ea = ctx.profiles.of(a.id)?.effects.orEmpty(); val eb = ctx.profiles.of(b.id)?.effects.orEmpty()
        val out = ArrayList<Clash>()
        fun add(type: ConflictType, text: String) { if (out.none { it.text == text }) out += Clash(type, text) }
        for (x in ea) for (y in eb) {
            if (x.resource != y.resource) continue
            when (x.resource) {
                ResourceKind.FOREGROUND_APP -> if (x.key != y.key) add(ConflictType.CONFLICTING_WRITES, "Both decide which app is in front: \"${a.name}\" does \"${x.verb}\", \"${b.name}\" does \"${y.verb}\".")
                    else add(ConflictType.DUPLICATE_ACTIONS, "Both do \"${x.verb}\".")
                ResourceKind.APP_UI -> if (x.scope == y.scope) {
                    if (x.inverseKey != null && x.inverseKey == y.key) add(ConflictType.CONFLICTING_WRITES, "They undo each other: \"${a.name}\" does \"${x.verb}\" and \"${b.name}\" does \"${y.verb}\".")
                    else if (x.key == y.key) add(ConflictType.DUPLICATE_ACTIONS, "Both do \"${x.verb}\". On a switch or a like button the second one undoes the first.")
                }
                ResourceKind.NAVIGATION -> if (x.key == y.key) add(ConflictType.DUPLICATE_ACTIONS, "Both do \"${x.verb}\", so the phone moves twice.")
                ResourceKind.SCREEN_CAPTURE -> add(ConflictType.DUPLICATE_ACTIONS, "Both take a screenshot.")
                ResourceKind.USER_MESSAGE -> {}
            }
        }
        return out
    }

    private fun mainActions(ctx: Ctx, w: Workflow, max: Int = 3): List<String> =
        ctx.profiles.of(w.id)?.actions.orEmpty().mapNotNull { n -> n.step?.takeIf { it.action != ActionType.WAIT && it.action != ActionType.STOP }?.let { Catalog.describe(it, w, ctx.appName) } }
            .distinct().take(max).map { "\"${w.name}\": $it" }

    // ------------------------------------------------------------------------------------------ same / competing triggers

    private fun skippedCount(ctx: Ctx, w: Workflow) = ctx.snap.activity.count { it.message == "'${w.name}' skipped: another flow is running" }

    private fun triggerCompetition(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        val flows = ctx.snap.workflows.filter {
            it.isEventDriven() && it.targetPackage.isNotBlank() && ctx.profiles.of(it.id)?.actions?.isNotEmpty() == true &&
                (it.trigger == TriggerType.APP_OPENED || it.triggerValue.isNotBlank())
        }
        for (i in flows.indices) for (j in i + 1 until flows.size) {
            val a = flows[i]; val b = flows[j]
            if (a.targetPackage != b.targetPackage) continue
            val same: Boolean
            val near: Boolean
            if (a.trigger == TriggerType.APP_OPENED && b.trigger == TriggerType.APP_OPENED) { same = true; near = false }
            else if (a.trigger != TriggerType.APP_OPENED && b.trigger != TriggerType.APP_OPENED) {
                val x = a.triggerValue.trim().lowercase(); val y = b.triggerValue.trim().lowercase()
                same = x.contains(y) || y.contains(x); near = !same
            } else { same = false; near = true }
            val app = ctx.appName(a.targetPackage)
            val clash = clashes(ctx, a, b)
            val loserSkips = skippedCount(ctx, b)
            val observed = loserSkips > 0
            val hard = clash.any { it.type == ConflictType.CONFLICTING_WRITES }
            val subj = listOf(ctx.flowSubject(a), ctx.flowSubject(b))
            val affected = mainActions(ctx, a) + mainActions(ctx, b)
            if (same) {
                out += ctx.finding(
                    "AAI-CF-101", AaiArea.CONFLICT, if (hard || observed) AaiSeverity.HIGH else AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                    "Two flows start from the same event",
                    "\"${a.name}\" and \"${b.name}\" both start when ${if (a.trigger == TriggerType.APP_OPENED) "$app opens" else "\"${a.triggerValue.trim()}\" / \"${b.triggerValue.trim()}\" shows up in $app"}. Avoenix runs one flow at a time, so only \"${a.name}\" runs and \"${b.name}\" is skipped.",
                    subj,
                    evidence = buildList {
                        add("Same app: $app. Same kind of trigger: ${a.trigger.label}.")
                        add("When several flows match one event the engine starts them in the order they were saved; the others are skipped, not queued.")
                        clash.forEach { add(it.text) }
                        if (observed) add("Seen in the activity log: \"${b.name}\" was skipped $loserSkips time(s) because another flow was running.")
                    },
                    whenItHappens = "Every time the event happens while both flows are switched on.",
                    affected = affected,
                    suggestions = listOf(
                        "Merge the two into one flow and use a condition to choose between their steps.",
                        "Give them different triggers (a different word or element), or",
                        "Switch one of them off."
                    ),
                    type = if (hard) ConflictType.CONFLICTING_WRITES else ConflictType.SAME_EVENT, observed = observed
                )
            } else if (near) {
                out += ctx.finding(
                    "AAI-CF-102", AaiArea.CONFLICT, if (hard || observed) AaiSeverity.MEDIUM else AaiSeverity.LOW, if (observed) AaiConfidence.LIKELY else AaiConfidence.POSSIBLE,
                    "Two flows can start in the same visit",
                    "\"${a.name}\" and \"${b.name}\" both watch $app. If both triggers fire close together, the one that starts second is skipped while the first is still running.",
                    subj,
                    evidence = buildList {
                        add("\"${a.name}\" starts when: ${a.triggerWords()}. \"${b.name}\" starts when: ${b.triggerWords()}.")
                        add("Opening an app and then showing text on its screen are separate events that arrive within moments of each other.")
                        clash.forEach { add(it.text) }
                        if (observed) add("Seen in the activity log: \"${b.name}\" was skipped $loserSkips time(s) because another flow was running.")
                    },
                    whenItHappens = "When $app is opened and the text or element appears while the first flow has not finished yet.",
                    affected = affected,
                    suggestions = listOf("Put both jobs into one flow, or start the second from the first flow's last step.", "Add a Wait or make the triggers happen further apart."),
                    type = if (hard) ConflictType.CONFLICTING_WRITES else ConflictType.COMPETING_TRIGGERS, observed = observed
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------------------------------------ schedules

    private fun busyMs(ctx: Ctx, w: Workflow): Long {
        val p = ctx.profiles.of(w.id)
        val measured = ctx.snap.scheduleRuns.filter { it.workflowId == w.id && it.result != RunResult.MISSED }.map { it.durationMs }.filter { it > 0 }
        val est = if (measured.size >= 2) measured.max() else minOf(p?.slowestMs ?: 0L, w.timeoutMs.coerceAtLeast(0))
        return est.coerceIn(1_000L, w.timeoutMs.coerceAtLeast(1_000L) + 20_000L)
    }

    private fun occurrences(ctx: Ctx, s: Schedule): List<Long> {
        val start = Instant.ofEpochMilli(ctx.snap.nowMs)
        val end = start.plus(Duration.ofDays(ctx.opts.scheduleHorizonDays.toLong()))
        val out = ArrayList<Long>()
        var t = start
        while (out.size < ctx.opts.maxOccurrencesPerSchedule) {
            t = runCatching { ScheduleCalculator.nextAfter(s, t, ctx.snap.zone) }.getOrNull() ?: break
            if (t.isAfter(end)) break
            out += t.toEpochMilli()
        }
        return out
    }

    private class Wait(val delayMs: Long, val missed: Boolean)

    /** What happens to the schedule that has to wait: it re-checks every 5 minutes and is missed once it is later than its tolerance. */
    private fun outcome(waiter: Schedule, busyUntil: Long, due: Long): Wait {
        val remaining = (busyUntil - due).coerceAtLeast(1)
        val k = ((remaining + RECHECK_MS - 1) / RECHECK_MS).coerceAtLeast(1)
        val tolerance = maxOf(waiter.graceMinutes.toLong(), BASE_TOLERANCE_MIN) * 60_000L
        return Wait(k * RECHECK_MS, k * RECHECK_MS >= tolerance)       // the run is late by a little more than k x 5 min
    }

    private fun scheduleCollisions(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        val active = ctx.snap.schedules.filter { it.isActive && ctx.snap.flow(it.workflowId) != null }
        if (active.size < 2) return out
        val occ = active.associate { it.id to occurrences(ctx, it) }
        val fmt = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH).withZone(ctx.snap.zone)
        for (i in active.indices) for (j in i + 1 until active.size) {
            val sa = active[i]; val sb = active[j]
            val fa = ctx.snap.flow(sa.workflowId)!!; val fb = ctx.snap.flow(sb.workflowId)!!
            val busyA = busyMs(ctx, fa); val busyB = busyMs(ctx, fb)
            val oa = occ.getValue(sa.id); val ob = occ.getValue(sb.id)
            var count = 0; var first: Long? = null; var missed = false; var worstDelay = 0L; var sameTime = false; var waiterName = ""
            var k = 0
            for (a in oa) {
                while (k < ob.size && ob[k] + busyB <= a) k++        // b windows that already ended before a starts
                var m = k
                while (m < ob.size && ob[m] < a + busyA) {
                    val b = ob[m]
                    count++
                    if (first == null) first = minOf(a, b)
                    if (a == b) sameTime = true
                    // the later one waits; at a tie, assume the worse of the two
                    val waits = when {
                        a < b -> listOf(Triple(sb, a + busyA, b))
                        b < a -> listOf(Triple(sa, b + busyB, a))
                        else -> listOf(Triple(sb, a + busyA, b), Triple(sa, b + busyB, a))
                    }
                    for ((who, until, due) in waits) {
                        val o = outcome(who, until, due)
                        if (o.missed && !missed) { missed = true; waiterName = ctx.nameOf(who.workflowId) }
                        if (o.delayMs > worstDelay) worstDelay = o.delayMs
                    }
                    m++
                }
            }
            if (count == 0) continue
            val seenMissed = ctx.snap.scheduleRuns.count { (it.scheduleId == sa.id || it.scheduleId == sb.id) && it.result == RunResult.MISSED && it.detail.contains("another flow", true) }
            val observed = seenMissed > 0
            val sev = if (missed || observed) AaiSeverity.HIGH else AaiSeverity.LOW
            val title = if (missed) "A schedule will be missed because another is still running" else "Two schedules run into each other"
            val tolA = maxOf(sa.graceMinutes.toLong(), BASE_TOLERANCE_MIN); val tolB = maxOf(sb.graceMinutes.toLong(), BASE_TOLERANCE_MIN)
            out += ctx.finding(
                "AAI-CF-201", AaiArea.CONFLICT, sev, if (observed || sameTime) AaiConfidence.CERTAIN else AaiConfidence.LIKELY,
                title,
                "\"${fa.name}\" (${scheduleWhen(sa)}) and \"${fb.name}\" (${scheduleWhen(sb)}) fall due while the other is still running, ${count} time(s) in the next ${ctx.opts.scheduleHorizonDays} days." +
                    if (missed) " The one that has to wait runs out of its \"run late up to\" time." else " The one that has to wait is delayed but still runs.",
                listOf(ctx.scheduleSubject(sa), ctx.scheduleSubject(sb)),
                evidence = buildList {
                    add("First overlap: ${fmt.format(Instant.ofEpochMilli(first!!))}${if (sameTime) " (they are due at the same minute)" else ""}.")
                    add("\"${fa.name}\" can keep the engine busy for about ${busyA / 1000} s and \"${fb.name}\" for about ${busyB / 1000} s${if (ctx.snap.scheduleRuns.any { it.workflowId == fa.id && it.result != RunResult.MISSED }) " (measured from past runs where available)" else " (from the flow's own timings)"}.")
                    add("The engine runs one flow at a time. A schedule that finds it busy re-checks every 5 minutes and is recorded as missed once it is later than its \"run late up to\" time (${tolA} min and ${tolB} min here; at least 5).")
                    if (missed) add("\"$waiterName\" would be late by about ${worstDelay / 60_000} min.")
                    if (observed) add("Seen in schedule history: $seenMissed missed run(s) that were waiting for another flow.")
                },
                whenItHappens = "When both are due within each other's running time, for example at ${fmt.format(Instant.ofEpochMilli(first!!))}.",
                affected = mainActions(ctx, fa, 2) + mainActions(ctx, fb, 2),
                suggestions = listOf(
                    "Move one schedule so the two are further apart than the longer flow takes.",
                    if (missed) "Or raise \"Run late up to\" on the schedule that waits, to at least ${(worstDelay / 60_000) + 5} minutes." else "Or leave it: the delayed run still happens.",
                    "Shorten waits and click timeouts so the flows finish sooner."
                ),
                type = ConflictType.SCHEDULE_COLLISION, observed = observed
            )
        }
        return out
    }

    // ------------------------------------------------------------------------------------------ chains and loops

    private fun chains(ctx: Ctx, links: List<EventLink>): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (l in links) {
            val a = l.from; val b = l.to
            val subj = listOf(ctx.flowSubject(a), ctx.flowSubject(b))
            val app = ctx.appName(b.targetPackage)
            if (a.id == b.id) {
                if (l.certainty == ProducedEvent.Certainty.LIKELY && ctx.hasExternalStarter(a) && b.trigger == TriggerType.APP_OPENED) out += ctx.finding(
                    "AAI-CF-302", AaiArea.CONFLICT, AaiSeverity.LOW, AaiConfidence.POSSIBLE,
                    "A flow can start itself",
                    "\"${a.name}\" opens $app, and it also starts when $app opens. A run started by a schedule or rule can therefore start it a second time.",
                    subj,
                    evidence = listOf("Step: ${l.via}.", "It only happens when $app was not already in front. The run limit (${if (a.maxRuns <= 0) "none" else a.maxRuns.toString()}) is what stops it going on."),
                    whenItHappens = "When the schedule or rule starts the flow while another app is in front.",
                    suggestions = listOf("Remove the Open app step if the trigger already guarantees the app is open, or set a run limit of 1."),
                    type = ConflictType.FEEDBACK_LOOP
                )
                continue
            }
            if (l.certainty == ProducedEvent.Certainty.LIKELY && b.trigger == TriggerType.APP_OPENED) {
                out += if (l.hasWorkAfter) ctx.finding(
                    "AAI-CF-301", AaiArea.CONFLICT, AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
                    "A flow cannot start another one this way",
                    "\"${a.name}\" opens $app, which is what starts \"${b.name}\". But \"${a.name}\" is still running when $app opens, so \"${b.name}\" is skipped.",
                    subj,
                    evidence = listOf("Step in \"${a.name}\": ${l.via}.", "\"${a.name}\" has more steps after it, so the Automation Engine is busy when the app-opened event arrives. Triggered flows are skipped while another flow runs, not queued."),
                    whenItHappens = "Every time \"${a.name}\" runs and $app was not already in front.",
                    suggestions = listOf("Move the work of \"${b.name}\" into \"${a.name}\", after the Open app step.", "Or make Open app the last step of \"${a.name}\", so it has finished when the event arrives."),
                    type = ConflictType.TRIGGER_CHAIN
                ) else ctx.finding(
                    "AAI-CF-303", AaiArea.CONFLICT, AaiSeverity.INFO, AaiConfidence.POSSIBLE,
                    "One flow starts another, depending on timing",
                    "\"${a.name}\" ends by opening $app, which starts \"${b.name}\". It works only if \"${a.name}\" has finished by the time $app reports that it opened.",
                    subj,
                    evidence = listOf("Step in \"${a.name}\": ${l.via}.", "Opening an app takes a moment and \"${a.name}\" ends a quarter of a second after the step, so it usually works, but nothing guarantees it."),
                    suggestions = listOf("If \"${b.name}\" must always run after \"${a.name}\", put its steps inside \"${a.name}\"."),
                    type = ConflictType.TRIGGER_CHAIN
                )
            }
        }
        // two or more flows starting each other
        val strong = links.filter { it.certainty == ProducedEvent.Certainty.LIKELY && !it.hasWorkAfter && it.from.id != it.to.id }
        val next = strong.groupBy { it.from.id }
        val reported = HashSet<Set<String>>()
        fun walk(start: String, cur: String, path: List<String>) {
            for (l in next[cur].orEmpty()) {
                if (l.to.id == start) {
                    val ids = (path).toSet()
                    if (reported.add(ids)) {
                        val flows = path.mapNotNull { ctx.snap.flow(it) }
                        val unlimited = flows.all { it.maxRuns <= 0 }
                        out += ctx.finding(
                            "AAI-CF-304", AaiArea.CONFLICT, if (unlimited) AaiSeverity.HIGH else AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
                            "Flows that start each other in a circle",
                            joinNames(flows.map { it.name }, 6) + " each open an app that starts the next one, and the last starts the first.",
                            flows.map { ctx.flowSubject(it) },
                            evidence = buildList {
                                add("Every link ends in an Open app step, so each flow has finished when the next one is triggered.")
                                add(if (unlimited) "None of them has a run limit, so the circle never stops until a flow is switched off." else "Only the run limits (maximum runs) stop the circle.")
                            },
                            whenItHappens = "Once any one of them runs.",
                            suggestions = listOf("Break the circle: remove one Open app step, change a trigger, or set a run limit of 1.", "Use Emergency stop if it is already looping."),
                            type = ConflictType.FEEDBACK_LOOP
                        )
                    }
                } else if (l.to.id !in path && path.size < 8) walk(start, l.to.id, path + l.to.id)
            }
        }
        for (id in next.keys) walk(id, id, listOf(id))
        return out
    }

    // ------------------------------------------------------------------------------------------ notification rules

    private fun ruleConflicts(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        // the dispatcher orders matching rules by priority, then creation time (a stable sort, so list order breaks any tie)
        val rules = ctx.snap.rules.filter { it.isActive && !TextLogic.verdict(it).never }.sortedWith(compareBy({ it.priority }, { it.createdAt }))
        fun rejected(r: NotifRule) = ctx.snap.triggerRecords.count { it.ruleId == r.id && it.result == TriggerResult.SUPPRESSED && it.detail.contains("Quiet window", true) }
        for (i in rules.indices) for (j in i + 1 until rules.size) {
            val a = rules[i]; val b = rules[j]
            if (!TextLogic.mayOverlap(a, b)) continue
            val subj = listOf(ctx.ruleSubject(a), ctx.ruleSubject(b))
            val covAB = TextLogic.ruleCovers(a, b); val covBA = TextLogic.ruleCovers(b, a)
            val fa = a.workflowId?.let { ctx.snap.flow(it) }; val fb = b.workflowId?.let { ctx.snap.flow(it) }
            val sameFlow = a.workflowId != null && a.workflowId == b.workflowId
            if (covAB && !a.alsoRunLower) {
                val duplicate = covBA
                out += ctx.finding(
                    if (duplicate) "AAI-CF-402" else "AAI-CF-401", AaiArea.CONFLICT, AaiSeverity.HIGH, AaiConfidence.CERTAIN,
                    if (duplicate) "Two rules do the same job" else "A rule can never run",
                    "\"${b.name}\" never runs. Every notification it would handle is taken first by \"${a.name}\" (priority ${a.priority}${if (a.priority == b.priority) ", created earlier" else " beats ${b.priority}"}).",
                    subj,
                    evidence = buildList {
                        add("\"${a.name}\" matches ${if (duplicate) "exactly the same notifications" else "every notification \"${b.name}\" matches, and more"}.")
                        add("The first matching rule owns the notification and \"Also run lower rules\" is off for \"${a.name}\".")
                        add("A rule that is in cooldown or over its hourly limit still owns the notification, so \"${b.name}\" does not take over then either.")
                    },
                    whenItHappens = "Every time a notification matches \"${b.name}\".",
                    affected = listOfNotNull(fa?.let { "\"${a.name}\": runs \"${it.name}\"" } ?: "\"${a.name}\": only records", fb?.let { "\"${b.name}\": would run \"${it.name}\"" }),
                    suggestions = listOf(
                        "Delete or merge \"${b.name}\".",
                        "Or make \"${b.name}\" more specific than \"${a.name}\" and give it a higher priority (a lower number).",
                        "Or turn on \"Also run lower rules\" for \"${a.name}\" if both should run."
                    ),
                    type = if (duplicate) ConflictType.RULE_DUPLICATE else ConflictType.RULE_SHADOWED
                )
                continue
            }
            if (a.alsoRunLower) {
                // both rules process the same notification, one after the other
                if (sameFlow) out += ctx.finding(
                    "AAI-CF-403", AaiArea.CONFLICT, AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                    "Two rules run the same flow for one notification",
                    "\"${a.name}\" and \"${b.name}\" both run \"${fa?.name ?: "the same flow"}\". The second run is always refused.",
                    subj,
                    evidence = listOf("\"${a.name}\" lets lower rules run too.", "A flow that just ended is ignored for 30 seconds (loop protection), so \"${b.name}\" is recorded as suppressed.") + (if (rejected(b) > 0) listOf("Seen in the rule history: ${rejected(b)} time(s) \"${b.name}\" was held back by the quiet window.") else emptyList()),
                    whenItHappens = "Whenever one notification matches both rules.",
                    suggestions = listOf("Turn off \"Also run lower rules\" on \"${a.name}\", or point the second rule at a different flow."),
                    type = ConflictType.RULE_SEQUENCE, observed = rejected(b) > 0
                ) else if (fa != null && fb != null && (ctx.profiles.of(fa.id)?.usesUi == true) && (ctx.profiles.of(fb.id)?.usesUi == true)) out += ctx.finding(
                    "AAI-CF-404", AaiArea.CONFLICT, AaiSeverity.LOW, AaiConfidence.POSSIBLE,
                    "Two rules run one after the other",
                    "When a notification matches both \"${a.name}\" and \"${b.name}\", \"${fb.name}\" starts after \"${fa.name}\" has finished, on whatever screen it left behind.",
                    subj,
                    evidence = buildList {
                        add("\"${a.name}\" lets lower rules run too, so both rules process the notification.")
                        val clash = clashes(ctx, fa, fb)
                        clash.forEach { add(it.text) }
                        if (a.dismissOriginal) add("\"${a.name}\" dismisses the notification after its flow, before \"${b.name}\" runs.")
                    },
                    whenItHappens = "Whenever one notification matches both rules.",
                    affected = mainActions(ctx, fa, 2) + mainActions(ctx, fb, 2),
                    suggestions = listOf("Start \"${fb.name}\" with Open app so it does not depend on where \"${fa.name}\" ended."),
                    type = ConflictType.RULE_SEQUENCE
                )
                continue
            }
            if (a.priority == b.priority && !covAB && !covBA) out += ctx.finding(
                "AAI-CF-405", AaiArea.CONFLICT, AaiSeverity.LOW, AaiConfidence.POSSIBLE,
                "Two rules with the same priority can match one notification",
                "\"${a.name}\" and \"${b.name}\" have priority ${a.priority} and can match the same notification. Only one of them runs, chosen by which was created first.",
                subj,
                evidence = listOf("Notifications that match both go to the rule created earlier (\"${a.name}\"); \"${b.name}\" gets none of them."),
                whenItHappens = "When a notification matches the conditions of both rules.",
                suggestions = listOf("Give them different priorities so the order is deliberate, or make their conditions not overlap."),
                type = ConflictType.RULE_PRIORITY_TIE
            )
        }
        return out
    }

    /** A rule's flow acts in an app that also posts the notifications the rule watches: its own side effects can start it again. */
    private fun ruleFeedback(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (r in ctx.snap.rules) {
            if (!r.isActive || r.apps.isEmpty()) continue
            val w = r.workflowId?.let { ctx.snap.flow(it) } ?: continue
            val p = ctx.profiles.of(w.id) ?: continue
            val pkgs = (setOf(w.targetPackage).filter { it.isNotBlank() && p.usesUi } + p.launches).toSet()
            val shared = pkgs.intersect(r.apps)
            if (shared.isEmpty()) continue
            out += ctx.finding(
                "AAI-CF-305", AaiArea.CONFLICT, AaiSeverity.LOW, AaiConfidence.POSSIBLE,
                "A rule's flow may trigger its own rule",
                "\"${r.name}\" watches ${joinNames(shared.map { ctx.appName(it) })}, and its flow \"${w.name}\" works inside the same app. Whatever the flow does there may post a new notification that starts the rule again.",
                listOf(ctx.ruleSubject(r), ctx.flowSubject(w)),
                evidence = listOf(
                    "Safeguards that already limit it: cooldown ${r.cooldownSeconds} s, at most ${r.maxPerHour} runs an hour, a 30 s quiet window after each run, and an automatic pause after 8 runs in 10 minutes.",
                    "Whether it really happens depends on what the app does in reaction to the flow."
                ),
                whenItHappens = "When the app answers the flow's actions with a notification that matches the rule.",
                suggestions = listOf("Make the rule's words specific to the notification you care about, so the app's replies do not match.")
            )
        }
        return out
    }
}

package com.avoenix.app.aai

import com.avoenix.app.core.ActionType
import com.avoenix.app.core.ConditionType
import com.avoenix.app.core.NodeKind
import com.avoenix.app.core.TriggerType
import com.avoenix.app.core.Workflow
import java.time.Duration
import java.time.Instant

/*
 * Smart Dependency Analysis: how automations lean on each other and on the phone.
 *
 * Edges point in the direction of influence, from the thing that starts, enables or feeds to the thing that is started,
 * enabled or fed:
 *   schedule -> flow     RUNS      (hard: the schedule exists only to run that flow)
 *   rule     -> flow     RUNS      (hard)
 *   flow     -> flow     TRIGGERS  (soft: one flow's action can set off another's trigger)
 *   flow     -> flow     PREPARES  (soft: one flow leaves an app open that the next flow assumes)
 *   app      -> flow     USES      (hard: the flow works in or opens that app)
 *   app      -> rule     WATCHES   (hard: the rule listens to that app's notifications)
 *   system   -> flow/rule NEEDS    (hard: an engine or permission must be on)
 * "Upstream" of X is everything that can influence X; "downstream" is everything X can influence.
 * Avoenix has no shared variables, so unlike many automation tools, the links that matter are events, schedules, apps and engines.
 */

enum class AaiNodeType(val label: String) { FLOW("Flow"), SCHEDULE("Schedule"), RULE("Notification rule"), APP("App"), SYSTEM("System") }

enum class AaiEdgeKind(val label: String) {
    RUNS("runs"), TRIGGERS("can trigger"), PREPARES("sets up"), USES("is used by"), WATCHES("notifications go to"), NEEDS("is needed by")
}

enum class AaiStrength { HARD, SOFT }

data class AaiNode(val id: String, val type: AaiNodeType, val name: String, val enabled: Boolean = true, val missing: Boolean = false)

data class AaiEdge(val from: String, val to: String, val kind: AaiEdgeKind, val strength: AaiStrength, val note: String = "")

/** What would be affected if a node stopped working. [broken] depends on it outright; [influenced] only loses one way of being started. */
data class AaiImpact(val broken: List<AaiNode>, val influenced: List<AaiNode>)

class AaiGraph(val nodes: List<AaiNode>, val edges: List<AaiEdge>) {
    private val byId = nodes.associateBy { it.id }
    private val out = edges.groupBy { it.from }
    private val inc = edges.groupBy { it.to }

    fun node(id: String): AaiNode? = byId[id]
    fun directUpstream(id: String): List<AaiEdge> = inc[id].orEmpty()
    fun directDownstream(id: String): List<AaiEdge> = out[id].orEmpty()

    private fun closure(start: String, next: (String) -> List<String>): List<AaiNode> {
        val seen = LinkedHashSet<String>()
        val stack = ArrayDeque<String>().also { it.add(start) }
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            for (n in next(cur)) if (n != start && seen.add(n)) stack.add(n)
        }
        return seen.mapNotNull { byId[it] }
    }

    /** Everything that can influence [id], directly or through other automations. */
    fun upstream(id: String): List<AaiNode> = closure(id) { cur -> inc[cur].orEmpty().map { it.from } }

    /** Everything [id] can influence, directly or through other automations. */
    fun downstream(id: String): List<AaiNode> = closure(id) { cur -> out[cur].orEmpty().map { it.to } }

    fun impactOf(id: String): AaiImpact {
        val broken = LinkedHashSet<String>()
        // things that need it outright: whatever it feeds through hard links ...
        fun forwardHard(cur: String) { for (e in out[cur].orEmpty()) if (e.strength == AaiStrength.HARD && broken.add(e.to)) forwardHard(e.to) }
        forwardHard(id)
        // ... and the schedules and rules that exist only to run it
        for (e in inc[id].orEmpty()) if (e.kind == AaiEdgeKind.RUNS) broken.add(e.from)
        broken.remove(id)
        val soft = LinkedHashSet<String>()
        fun forwardSoft(cur: String) { for (e in out[cur].orEmpty()) if (e.strength == AaiStrength.SOFT && e.to != id && soft.add(e.to)) forwardSoft(e.to) }
        forwardSoft(id)
        soft.removeAll(broken)
        return AaiImpact(broken.mapNotNull { byId[it] }, soft.mapNotNull { byId[it] })
    }

    /** The flows that can set off a flow, in a chain of TRIGGERS links, nearest first. */
    fun flowsTriggering(id: String): List<AaiNode> = closure(id) { cur -> inc[cur].orEmpty().filter { it.kind == AaiEdgeKind.TRIGGERS }.map { it.from } }

    /** A Mermaid diagram, for pasting into a note, an issue or any Markdown viewer. */
    fun toMermaid(): String {
        val ids = nodes.mapIndexed { i, n -> n.id to "n$i" }.toMap()
        fun esc(s: String) = s.replace("\"", "'").replace("\n", " ")
        val sb = StringBuilder("flowchart LR\n")
        for (n in nodes) {
            val i = ids.getValue(n.id); val t = esc(n.name) + if (n.missing) " (missing)" else if (!n.enabled && n.type != AaiNodeType.APP) " (off)" else ""
            sb.append("  ").append(i).append(when (n.type) {
                AaiNodeType.FLOW -> "[\"$t\"]"
                AaiNodeType.SCHEDULE -> "([\"$t\"])"
                AaiNodeType.RULE -> "{{\"$t\"}}"
                AaiNodeType.APP -> "((\"$t\"))"
                AaiNodeType.SYSTEM -> "[/\"$t\"/]"
            }).append('\n')
        }
        for (e in edges) {
            val a = ids[e.from] ?: continue; val b = ids[e.to] ?: continue
            sb.append("  ").append(a).append(if (e.strength == AaiStrength.HARD) " --> " else " -.-> ").append("|${esc(e.kind.label)}| ").append(b).append('\n')
        }
        return sb.toString()
    }

    companion object { val EMPTY = AaiGraph(emptyList(), emptyList()) }
}

internal object DependencyAnalyzer {
    fun flowId(id: String) = "flow:$id"
    fun scheduleId(id: String) = "schedule:$id"
    fun ruleId(id: String) = "rule:$id"
    fun appId(pkg: String) = "app:$pkg"
    const val SYS_AUTOMATION = "system:automation"
    const val SYS_ACCESSIBILITY = "system:accessibility"
    const val SYS_NOTIFICATIONS = "system:notifications"
    const val SYS_OVERLAY = "system:overlay"

    fun build(ctx: Ctx, links: List<EventLink>): AaiGraph {
        val nodes = LinkedHashMap<String, AaiNode>()
        val edges = ArrayList<AaiEdge>()
        val s = ctx.snap
        for (w in s.workflows) nodes[flowId(w.id)] = AaiNode(flowId(w.id), AaiNodeType.FLOW, w.name.ifBlank { "Untitled flow" }, w.enabled)
        fun flowNode(id: String): String {
            val fid = flowId(id)
            if (fid !in nodes) nodes[fid] = AaiNode(fid, AaiNodeType.FLOW, "Missing flow", enabled = false, missing = true)
            return fid
        }
        fun appNode(pkg: String): String = appId(pkg).also { if (it !in nodes) nodes[it] = AaiNode(it, AaiNodeType.APP, ctx.appName(pkg)) }
        fun sysNode(id: String, name: String): String = id.also { if (it !in nodes) nodes[it] = AaiNode(it, AaiNodeType.SYSTEM, name) }

        for (sc in s.schedules) {
            nodes[scheduleId(sc.id)] = AaiNode(scheduleId(sc.id), AaiNodeType.SCHEDULE, ctx.scheduleLabel(sc), sc.isActive)
            edges += AaiEdge(scheduleId(sc.id), flowNode(sc.workflowId), AaiEdgeKind.RUNS, AaiStrength.HARD, scheduleWhen(sc))
        }
        for (r in s.rules) {
            nodes[ruleId(r.id)] = AaiNode(ruleId(r.id), AaiNodeType.RULE, r.name.ifBlank { "Untitled rule" }, r.isActive)
            r.workflowId?.let { edges += AaiEdge(ruleId(r.id), flowNode(it), AaiEdgeKind.RUNS, AaiStrength.HARD) }
            r.apps.forEach { edges += AaiEdge(appNode(it), ruleId(r.id), AaiEdgeKind.WATCHES, AaiStrength.HARD) }
            if (r.isActive) edges += AaiEdge(sysNode(SYS_NOTIFICATIONS, "Notification Engine"), ruleId(r.id), AaiEdgeKind.NEEDS, AaiStrength.HARD)
        }
        for (w in s.workflows) {
            val p = ctx.profiles.of(w.id) ?: continue
            val fid = flowId(w.id)
            if (w.targetPackage.isNotBlank()) edges += AaiEdge(appNode(w.targetPackage), fid, AaiEdgeKind.USES, AaiStrength.HARD, "works in the app")
            p.launches.filter { it != w.targetPackage }.forEach { edges += AaiEdge(appNode(it), fid, AaiEdgeKind.USES, AaiStrength.HARD, "opens the app") }
            if (ctx.isLive(w)) {
                edges += AaiEdge(sysNode(SYS_AUTOMATION, "Automation Engine"), fid, AaiEdgeKind.NEEDS, AaiStrength.HARD)
                if (p.usesUi || w.trigger in EVENT_TRIGGERS) edges += AaiEdge(sysNode(SYS_ACCESSIBILITY, "Accessibility service"), fid, AaiEdgeKind.NEEDS, AaiStrength.HARD)
                if (p.launches.isNotEmpty()) edges += AaiEdge(sysNode(SYS_OVERLAY, "Display over other apps"), fid, AaiEdgeKind.NEEDS, AaiStrength.HARD, "to open apps from the background")
            }
        }
        for (l in links) edges += AaiEdge(flowId(l.from.id), flowId(l.to.id), AaiEdgeKind.TRIGGERS, AaiStrength.SOFT, l.via + if (l.hasWorkAfter) " (flow still busy)" else "")
        for (pr in prepares(ctx)) edges += AaiEdge(flowId(pr.first.id), flowId(pr.second.id), AaiEdgeKind.PREPARES, AaiStrength.SOFT, "leaves ${ctx.appName(pr.second.targetPackage)} open")
        return AaiGraph(nodes.values.toList(), edges.distinctBy { listOf(it.from, it.to, it.kind) })
    }

    /** (A, B): B acts in an app without opening it, A opens that app, and a schedule of A comes shortly before a schedule of B. */
    fun prepares(ctx: Ctx): List<Pair<Workflow, Workflow>> {
        val out = ArrayList<Pair<Workflow, Workflow>>()
        val horizon = Instant.ofEpochMilli(ctx.snap.nowMs).plus(Duration.ofDays(ctx.opts.scheduleHorizonDays.toLong())).toEpochMilli()
        fun times(sId: String): List<Long> {
            val sc = ctx.snap.schedules.firstOrNull { it.id == sId } ?: return emptyList()
            val res = ArrayList<Long>(); var t = Instant.ofEpochMilli(ctx.snap.nowMs)
            while (res.size < 40) {
                t = runCatching { com.avoenix.app.schedule.ScheduleCalculator.nextAfter(sc, t, ctx.snap.zone) }.getOrNull() ?: break
                if (t.toEpochMilli() > horizon) break
                res += t.toEpochMilli()
            }
            return res
        }
        for (b in ctx.snap.workflows) {
            val pb = ctx.profiles.of(b.id) ?: continue
            if (b.targetPackage.isBlank() || b.trigger != TriggerType.MANUAL || !pb.usesUi) continue
            if (pb.launches.contains(b.targetPackage) || pb.conditions.any { it.condition?.type == ConditionType.APP_ACTIVE }) continue
            val bTimes = ctx.activeSchedules(b.id).flatMap { times(it.id) }
            if (bTimes.isEmpty()) continue
            for (a in ctx.snap.workflows) {
                if (a.id == b.id) continue
                val pa = ctx.profiles.of(a.id) ?: continue
                if (b.targetPackage !in pa.launches) continue
                val aTimes = ctx.activeSchedules(a.id).flatMap { times(it.id) }
                if (aTimes.any { ta -> bTimes.any { tb -> tb - ta in 1..(30 * 60_000L) } }) out += a to b
            }
        }
        return out
    }

    fun findings(ctx: Ctx, links: List<EventLink>): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        val s = ctx.snap
        // ---- schedules and rules that point at nothing
        for (sc in s.schedules) if (s.flow(sc.workflowId) == null) out += ctx.finding(
            "AAI-DP-001", AaiArea.DEPENDENCY, if (sc.isActive) AaiSeverity.HIGH else AaiSeverity.INFO, AaiConfidence.CERTAIN,
            "A schedule runs a flow that no longer exists",
            "The schedule ${scheduleWhen(sc)} points at a flow that was deleted, so it can only fail.",
            listOf(ctx.scheduleSubject(sc)),
            evidence = listOf("Flow id ${sc.workflowId.take(8)}… is not among your flows."),
            suggestions = listOf("Delete the schedule, or pick another flow for it.")
        )
        for (r in s.rules) if (r.workflowId != null && s.flow(r.workflowId) == null) out += ctx.finding(
            "AAI-DP-002", AaiArea.DEPENDENCY, if (r.isActive) AaiSeverity.HIGH else AaiSeverity.INFO, AaiConfidence.CERTAIN,
            "A rule runs a flow that no longer exists",
            "\"${r.name}\" points at a flow that was deleted. It will pause itself the next time it matches.",
            listOf(ctx.ruleSubject(r)),
            suggestions = listOf("Choose another flow for the rule, or clear the flow to make it record only.")
        )

        // ---- apps
        for (w in s.workflows) {
            val live = ctx.isLive(w)
            val subj = listOf(ctx.flowSubject(w))
            if (w.targetPackage.isNotBlank() && w.targetPackage !in s.supportedApps) out += ctx.finding(
                "AAI-DP-003", AaiArea.DEPENDENCY, if (live) AaiSeverity.HIGH else AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                "The flow's app is not in Supported Apps",
                "\"${w.name}\" works in ${ctx.appName(w.targetPackage)}, which is not selected in Supported Apps, so Avoenix refuses to run it.",
                subj + ctx.appSubject(w.targetPackage),
                evidence = listOf("The Automation Engine checks the target app against Supported Apps before every run."),
                suggestions = listOf("Open Supported Apps and select ${ctx.appName(w.targetPackage)}.")
            )
            s.openablePackages?.let { openable ->
                val p = ctx.profiles.of(w.id)
                val missing = (listOf(w.targetPackage) + (p?.launches ?: emptySet())).filter { it.isNotBlank() && it !in openable }.distinct()
                if (missing.isNotEmpty() && (live || w.enabled)) out += ctx.finding(
                    "AAI-DP-004", AaiArea.DEPENDENCY, AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
                    "An app the flow needs cannot be found",
                    "\"${w.name}\" needs ${joinNames(missing.map { ctx.appName(it) })}, which is not installed or has no launcher icon on this phone.",
                    subj + missing.map { ctx.appSubject(it) },
                    evidence = missing.map { "Package: $it" },
                    suggestions = listOf("Install or update the app, or change the flow's app.")
                )
            }
        }
        s.notificationApps?.let { approved ->
            for (r in s.rules) {
                if (!r.isActive) continue
                val wanted = if (r.apps.isEmpty()) null else r.apps
                val missing = wanted?.filter { it !in approved }.orEmpty()
                val allMissing = if (wanted == null) approved.isEmpty() else missing.size == wanted.size
                if (allMissing) out += ctx.finding(
                    "AAI-DP-005", AaiArea.DEPENDENCY, AaiSeverity.HIGH, AaiConfidence.CERTAIN,
                    "A rule watches apps that are not approved for notifications",
                    "\"${r.name}\" will never fire: ${if (wanted == null) "no app is approved for notifications." else "none of its apps is approved for notifications."}",
                    listOf(ctx.ruleSubject(r)) + (wanted ?: emptySet<String>()).map { ctx.appSubject(it) },
                    evidence = listOf("Notifications from apps that are not selected in Supported Apps with the Notifications capability are ignored without being read."),
                    suggestions = listOf("Open Supported Apps and turn on Notifications for the app.")
                ) else if (missing.isNotEmpty()) out += ctx.finding(
                    "AAI-DP-006", AaiArea.DEPENDENCY, AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                    "A rule watches an app that is not approved",
                    "\"${r.name}\" also lists ${joinNames(missing.map { ctx.appName(it) })}, which ${if (missing.size == 1) "is" else "are"} not approved for notifications, so those are ignored.",
                    listOf(ctx.ruleSubject(r)) + missing.map { ctx.appSubject(it) },
                    suggestions = listOf("Approve the app in Supported Apps, or remove it from the rule.")
                )
            }
        }

        // ---- engines and permissions: one finding per requirement, listing everything affected
        val live = s.workflows.filter { ctx.isLive(it) }
        fun group(code: String, title: String, why: String, affected: List<AaiSubject>, fix: String, sev: AaiSeverity = AaiSeverity.MEDIUM) {
            if (affected.isEmpty()) return
            out += ctx.finding(code, AaiArea.DEPENDENCY, sev, AaiConfidence.CERTAIN, title,
                "$why ${affected.size} automation(s) are affected.", affected.take(12),
                evidence = listOf("Affected: " + affected.joinToString(", ") { it.name }), suggestions = listOf(fix))
        }
        if (s.system.automationEngineOn == false) group(
            "AAI-DP-010", "The Automation Engine is off", "Nothing can run while the Automation Engine is switched off.",
            live.map { ctx.flowSubject(it) }, "Turn the Automation Engine on in the Permission Centre.")
        if (s.system.accessibilityOn == false) group(
            "AAI-DP-011", "The Accessibility service is off", "Flows that tap, scroll, read the screen or start from the screen cannot run without it.",
            live.filter { ctx.profiles.of(it.id)?.usesUi == true || it.trigger in EVENT_TRIGGERS }.map { ctx.flowSubject(it) }, "Turn the Accessibility Engine on in the Permission Centre.")
        if (s.system.notificationEngineOn == false) group(
            "AAI-DP-012", "The Notification Engine is off", "Notification rules do nothing while the Notification Engine is switched off.",
            s.rules.filter { it.isActive }.map { ctx.ruleSubject(it) }, "Turn the Notification Engine on and allow Notification access.")
        if (s.system.overlayPermission == false) group(
            "AAI-DP-013", "\"Display over other apps\" is not allowed", "Android only lets Avoenix open an app from the background when this is allowed.",
            live.filter { ctx.profiles.of(it.id)?.launches?.isNotEmpty() == true && (ctx.hasExternalStarter(it) || it.isEventDriven()) }.map { ctx.flowSubject(it) },
            "Allow \"Display over other apps\" in the Permission Centre.", AaiSeverity.LOW)

        // ---- a switch that does not mean what it seems
        for (w in s.workflows) {
            if (w.enabled) continue
            val sch = ctx.activeSchedules(w.id); val rl = ctx.activeRules(w.id)
            if (sch.isEmpty() && rl.isEmpty()) continue
            out += ctx.finding(
                "AAI-DP-020", AaiArea.DEPENDENCY, AaiSeverity.LOW, AaiConfidence.CERTAIN,
                "Switching the flow off does not stop its schedule or rule",
                "\"${w.name}\" is switched off, but ${joinNames(sch.map { scheduleWhen(it) } + rl.map { it.name })} still run${if (sch.size + rl.size == 1) "s" else ""} it.",
                listOf(ctx.flowSubject(w)) + sch.map { ctx.scheduleSubject(it) } + rl.map { ctx.ruleSubject(it) },
                evidence = listOf("A flow's switch only controls its own trigger. Schedules, notification rules and the Run button start it regardless."),
                suggestions = listOf("To stop it completely, switch off the schedule or rule as well.")
            )
        }
        for (sc in s.schedules) if (sc.enabled && sc.pausedReason != null) out += ctx.finding(
            "AAI-DP-021", AaiArea.DEPENDENCY, AaiSeverity.LOW, AaiConfidence.CERTAIN,
            "A schedule paused itself",
            "The schedule for \"${ctx.nameOf(sc.workflowId)}\" is paused and will not run.",
            listOf(ctx.scheduleSubject(sc)), evidence = listOf(sc.pausedReason!!),
            suggestions = listOf("Fix the cause, then resume the schedule from Schedules.")
        )
        for (r in s.rules) if (r.enabled && r.pausedReason != null) out += ctx.finding(
            "AAI-DP-022", AaiArea.DEPENDENCY, AaiSeverity.LOW, AaiConfidence.CERTAIN,
            "A notification rule paused itself",
            "\"${r.name}\" is paused and will not run.",
            listOf(ctx.ruleSubject(r)), evidence = listOf(r.pausedReason!!),
            suggestions = listOf("Check what its flow does, then switch the rule back on.")
        )

        // ---- soft dependencies: one flow relying on another
        for ((a, b) in prepares(ctx)) out += ctx.finding(
            "AAI-DP-030", AaiArea.DEPENDENCY, AaiSeverity.LOW, AaiConfidence.POSSIBLE,
            "A flow may rely on another having opened the app",
            "\"${b.name}\" acts in ${ctx.appName(b.targetPackage)} without opening it, and \"${a.name}\" opens that app shortly before it is scheduled. If \"${a.name}\" is switched off, fails or moves, \"${b.name}\" has no app to work in.",
            listOf(ctx.flowSubject(a), ctx.flowSubject(b)),
            evidence = listOf("Not enforced anywhere: nothing makes \"${b.name}\" wait for \"${a.name}\"."),
            suggestions = listOf("Start \"${b.name}\" with Open app so it stands on its own.")
        )
        return out
    }
}

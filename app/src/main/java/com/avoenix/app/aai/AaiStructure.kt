package com.avoenix.app.aai

import com.avoenix.app.core.ActionType
import com.avoenix.app.core.ConditionType
import com.avoenix.app.core.FlowNode
import com.avoenix.app.core.NodeKind
import com.avoenix.app.core.RunRecord
import com.avoenix.app.core.TriggerType
import com.avoenix.app.core.Workflow

/*
 * Smart Automation Analysis: the weak spots in how one automation is put together.
 *
 *  AAI-ST-0xx  Can the flow start at all (the editor's own checks, reused so AAI and the editor never disagree).
 *  AAI-ST-1xx  Trigger and limits: too broad a trigger, no run limit, a time limit the flow cannot meet.
 *  AAI-ST-2xx  Action sequence: steps that race the screen, repeated steps, a flow that does nothing.
 *  AAI-ST-3xx  Missing requirements: no app anchor, a screenshot with nothing to capture it, locked-phone handling.
 *  AAI-ST-4xx  Notification rules.
 *  AAI-ST-5xx  What really happened (run history), when there is any.
 */
internal object StructureAnalyzer {

    /** The graph check reports this one; the dependency analysis owns it so it is not said twice. */
    private const val SUPPORTED_APPS_MESSAGE = "The target app is not in Supported Apps"

    fun run(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (w in ctx.snap.workflows) {
            val p = ctx.profiles.of(w.id) ?: continue
            out += flowStructure(ctx, w, p)
            out += history(ctx, w, p)
        }
        out += ruleStructure(ctx)
        return out
    }

    private fun flowStructure(ctx: Ctx, w: Workflow, p: FlowProfile): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        val me = listOf(ctx.flowSubject(w))
        val live = ctx.isLive(w)

        // ---- can it start? (the same checks the flow editor and the engine use)
        val issues = runCatching { p.graph.issues(w, ctx.snap.supportedApps) }.getOrDefault(emptyList())
            .filterNot { it.message.startsWith(SUPPORTED_APPS_MESSAGE) }
        val blocking = issues.filter { it.blocking }.map { it.message }.distinct()
        val soft = issues.filter { !it.blocking }.map { it.message }.distinct()
        if (blocking.isNotEmpty()) out += ctx.finding(
            "AAI-ST-001", AaiArea.STRUCTURE, if (w.enabled || live) AaiSeverity.HIGH else AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
            "This flow cannot start",
            "\"${w.name}\" is not complete, so Avoenix refuses to run it." + if (w.enabled) " It is switched on, so its trigger will fail every time." else "",
            me, evidence = blocking,
            suggestions = listOf("Open the flow and use Validate in the editor; each message above names the step to fix.")
        )
        if (soft.isNotEmpty()) out += ctx.finding(
            "AAI-ST-002", AaiArea.STRUCTURE, AaiSeverity.LOW, AaiConfidence.CERTAIN,
            "Paths that simply end",
            "\"${w.name}\" has paths that stop without doing anything more.",
            me, evidence = soft, suggestions = listOf("If stopping is intended, no change is needed. Otherwise connect the open path.")
        )

        // ---- trigger and limits
        val t = p.graph.trigger()
        if (w.graph != null && t != null) {
            val wantValue = if (t.trigger == TriggerType.TEXT_DETECTED || t.trigger == TriggerType.ELEMENT_APPEARS) t.value else ""
            if (t.trigger != w.trigger || wantValue != w.triggerValue) out += ctx.finding(
                "AAI-ST-103", AaiArea.STRUCTURE, AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                "The canvas and the real trigger disagree",
                "\"${w.name}\" shows one trigger on the canvas but Avoenix starts it from another.",
                me,
                evidence = listOf("Canvas trigger: ${t.trigger.label}${if (wantValue.isNotEmpty()) " \"$wantValue\"" else ""}", "Trigger Avoenix uses: ${w.trigger.label}${if (w.triggerValue.isNotEmpty()) " \"${w.triggerValue}\"" else ""}"),
                suggestions = listOf("Open the flow and save it again so both match. This can happen after a restore or an edit made outside the editor.")
            )
        }
        if (w.trigger == TriggerType.TEXT_DETECTED || w.trigger == TriggerType.ELEMENT_APPEARS) {
            val len = w.triggerValue.trim().length
            if (len in 1..2) out += ctx.finding(
                "AAI-ST-101", AaiArea.STRUCTURE, if (w.enabled) AaiSeverity.MEDIUM else AaiSeverity.LOW, AaiConfidence.LIKELY,
                "The trigger word is very short",
                "\"${w.name}\" starts when any text containing \"${w.triggerValue.trim()}\" appears, ignoring capital letters. A word this short is found on almost every screen.",
                me,
                evidence = listOf("Matching is \"contains\", not \"equals\": \"${w.triggerValue.trim()}\" also matches words like \"${w.triggerValue.trim()}k\" or \"b${w.triggerValue.trim()}\"."),
                suggestions = listOf("Use a longer, more specific word or phrase.", "Add a condition at the start of the flow that checks for the exact element.")
            )
        }
        if (w.isEventDriven() && w.maxRuns <= 0) out += ctx.finding(
            "AAI-ST-102", AaiArea.STRUCTURE, AaiSeverity.LOW, AaiConfidence.CERTAIN,
            "No limit on how often it runs",
            "\"${w.name}\" starts every time its trigger fires and has no run limit.",
            me,
            evidence = listOf("Maximum runs is ${w.maxRuns}. Flows started by a trigger have no cooldown of their own (only notification rules do)."),
            suggestions = listOf("Set a maximum number of runs unless you really want it every time.")
        )

        val limit = w.timeoutMs
        val fast = p.fastestMs; val slow = p.slowestMs
        if (limit <= 0) out += ctx.finding(
            "AAI-ST-110", AaiArea.STRUCTURE, AaiSeverity.HIGH, AaiConfidence.CERTAIN,
            "The time limit is zero",
            "\"${w.name}\" has a time limit of ${limit / 1000} s, so every run is cancelled as soon as it starts.",
            me, suggestions = listOf("Set a time limit longer than the flow needs.")
        ) else if (p.ordered.size > 1 && fast > limit) out += ctx.finding(
            "AAI-ST-111", AaiArea.STRUCTURE, AaiSeverity.HIGH, AaiConfidence.CERTAIN,
            "The flow cannot finish within its time limit",
            "Even the fastest way through \"${w.name}\" takes longer than its limit, so every run times out.",
            me,
            evidence = listOf("Fastest path: ${secs(fast)}. Time limit: ${secs(limit)}.", "Waits are counted in full; every other step costs 0.25 s."),
            suggestions = listOf("Raise the time limit to at least ${secs(fast + 5_000)}, or shorten the waits.")
        ) else if (p.ordered.size > 1 && slow > limit) out += ctx.finding(
            "AAI-ST-112", AaiArea.STRUCTURE, if (fast * 10 >= limit * 8) AaiSeverity.MEDIUM else AaiSeverity.LOW,
            if (fast * 10 >= limit * 8) AaiConfidence.LIKELY else AaiConfidence.POSSIBLE,
            "The flow may run out of time",
            "The slowest way through \"${w.name}\" is longer than its time limit.",
            me,
            evidence = listOf("Slowest path: ${secs(slow)} (a click that never finds its element waits out its whole timeout). Fastest path: ${secs(fast)}. Time limit: ${secs(limit)}."),
            suggestions = listOf("Raise the time limit, or lower the wait timeout on clicks that do not need to wait long.")
        )
        if (limit > 600_000) out += ctx.finding(
            "AAI-ST-113", AaiArea.STRUCTURE, AaiSeverity.INFO, AaiConfidence.CERTAIN,
            "A very long time limit",
            "\"${w.name}\" may run for up to ${secs(limit)}. While it runs, no other flow, schedule or rule can start.",
            me, suggestions = listOf("Use the shortest limit that works, so a stuck flow frees the engine sooner.")
        )

        // ---- action sequence
        for (n in p.actions) {
            val st = n.step!!
            val nextId = p.graph.target(n.id, 0)
            val next = nextId?.let { p.graph.node(it) }
            if (st.action == ActionType.LAUNCH_APP && next != null) {
                val na = next.step?.action
                if (next.kind == NodeKind.ACTION && (na == ActionType.SCREENSHOT || na == ActionType.SCROLL_FORWARD || na == ActionType.SCROLL_BACKWARD)) out += ctx.finding(
                    "AAI-ST-201", AaiArea.STRUCTURE, if (na == ActionType.SCREENSHOT) AaiSeverity.MEDIUM else AaiSeverity.LOW, AaiConfidence.LIKELY,
                    "Acting before the app has loaded",
                    "\"${w.name}\" ${if (na == ActionType.SCREENSHOT) "takes a screenshot" else "scrolls"} right after opening an app, with no wait in between.",
                    me,
                    evidence = listOf("Opening an app returns at once; the app needs a moment to draw its screen. Only Click waits for its element; ${if (na == ActionType.SCREENSHOT) "Screenshot" else "Scroll"} does not."),
                    suggestions = listOf("Add a Wait of 1500 to 3000 ms between opening the app and the next step."),
                    keyExtra = n.id.takeIf { w.graph != null } ?: ""
                )
                if (next.kind == NodeKind.CONDITION && next.condition?.type != ConditionType.APP_ACTIVE) out += ctx.finding(
                    "AAI-ST-202", AaiArea.STRUCTURE, AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
                    "Checking the screen before the app has loaded",
                    "\"${w.name}\" checks the screen a quarter of a second after opening an app, before the app has drawn it.",
                    me,
                    evidence = listOf("A condition looks once, at that moment. Right after opening an app the answer is usually \"does not exist\"."),
                    suggestions = listOf("Add a Wait before the condition, or turn the check into a Click, which waits for its element.")
                )
            }
            if (next != null && next.kind == NodeKind.ACTION && next.step != null) {
                val ns = next.step
                if (ns.action == st.action) when (st.action) {
                    ActionType.CLICK -> if (ns.target.trim().equals(st.target.trim(), true)) out += ctx.finding(
                        "AAI-ST-203", AaiArea.STRUCTURE, AaiSeverity.LOW, AaiConfidence.LIKELY,
                        "The same click twice in a row",
                        "\"${w.name}\" clicks \"${st.target}\" twice in a row. If it is a switch or a like button, the second click undoes the first.",
                        me, suggestions = listOf("Remove one of the clicks, or put a condition between them.")
                    )
                    ActionType.WAIT -> out += ctx.finding(
                        "AAI-ST-204", AaiArea.STRUCTURE, AaiSeverity.INFO, AaiConfidence.CERTAIN,
                        "Two waits in a row",
                        "\"${w.name}\" has two Wait steps one after the other (${Catalog.waitMs(st)} ms and ${Catalog.waitMs(ns)} ms).",
                        me, suggestions = listOf("Combine them into one wait of ${Catalog.waitMs(st) + Catalog.waitMs(ns)} ms."),
                        keyExtra = n.id.takeIf { w.graph != null } ?: ""
                    )
                    else -> {}
                }
            }
        }
        val doesSomething = p.actions.any { it.step!!.action != ActionType.WAIT && it.step.action != ActionType.STOP }
        if (p.actions.isNotEmpty() && !doesSomething) out += ctx.finding(
            "AAI-ST-210", AaiArea.STRUCTURE, AaiSeverity.LOW, AaiConfidence.CERTAIN,
            "The flow does nothing",
            "\"${w.name}\" only waits or stops. It never changes anything on the phone.",
            me, suggestions = listOf("Add the action you want, such as Click or Open app.")
        )
        if (p.reachable.size > 40 || p.pathCount > 200) out += ctx.finding(
            "AAI-ST-220", AaiArea.STRUCTURE, AaiSeverity.INFO, AaiConfidence.CERTAIN,
            "A large flow",
            "\"${w.name}\" has ${p.reachable.size} nodes and ${if (p.pathCount >= 1_000_000) "over a million" else p.pathCount.toString()} different paths, which is hard to test and to understand.",
            me, suggestions = listOf("Consider splitting it into smaller flows that each do one job.")
        )

        // ---- missing requirements
        anchor(p, w)?.let { first ->
            val external = ctx.hasExternalStarter(w)
            if (external || w.trigger == TriggerType.MANUAL) out += ctx.finding(
                "AAI-ST-301", AaiArea.STRUCTURE, if (external) AaiSeverity.MEDIUM else AaiSeverity.LOW, AaiConfidence.LIKELY,
                "Nothing makes sure the right app is in front",
                "\"${w.name}\" ${first.describe(ctx, w)} but never opens the app or checks that it is active first.",
                me,
                evidence = buildList {
                    add("It acts on whatever app is in front when it runs. Avoenix only taps inside Supported Apps, so in any other app the step simply fails.")
                    if (external) add("It is started by ${ctx.startedBy(w).filterNot { it.startsWith("Its trigger") }.joinToString("; ")}, which does not bring the app forward.")
                },
                suggestions = listOf("Start the flow with Open app, then a Wait.", "Or add an \"App is active\" condition so it stops safely in the wrong app.")
            )
        }
        if (p.actions.any { it.step!!.action == ActionType.SCREENSHOT } && ctx.hasExternalStarter(w)) out += ctx.finding(
            "AAI-ST-310", AaiArea.STRUCTURE, AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
            "Screenshots need a capture session that may not exist",
            "\"${w.name}\" takes screenshots but is started by a schedule or notification rule, when nobody has started a capture session.",
            me,
            evidence = listOf("Android asks for screen-capture permission once per session, so Avoenix refuses a screenshot run until you have taken one yourself.", "Started by: " + ctx.startedBy(w).joinToString("; ")),
            suggestions = listOf("Take a screenshot yourself before the run is due, or accept that these runs are recorded as failed when no session is active.")
        )
        return out
    }

    private class Anchor(val node: FlowNode) {
        fun describe(ctx: Ctx, w: Workflow) = node.step?.let { "does \"${Catalog.describe(it, w, ctx.appName)}\"" } ?: "acts on the screen"
    }

    /** The first click or scroll that can run before the flow has opened an app or confirmed which app is active. Null when none can. */
    private fun anchor(p: FlowProfile, w: Workflow): Anchor? {
        var found: Anchor? = null
        val seen = HashSet<String>()
        fun go(id: String?, established: Boolean) {
            if (id == null || found != null) return
            if (!seen.add("$id|$established")) return
            val n = p.graph.node(id) ?: return
            when (n.kind) {
                NodeKind.TRIGGER -> go(p.graph.target(id, 0), established)
                NodeKind.ACTION -> {
                    val a = n.step?.action
                    if (a == ActionType.CLICK || a == ActionType.SCROLL_FORWARD || a == ActionType.SCROLL_BACKWARD) {
                        if (!established) { found = Anchor(n); return }
                    }
                    go(if (n.ports == 0) null else p.graph.target(id, 0), established || a == ActionType.LAUNCH_APP)
                }
                NodeKind.CONDITION -> {
                    val isActive = n.condition?.type == ConditionType.APP_ACTIVE
                    go(p.graph.target(id, 0), established || isActive)      // the Yes path of "app is active" is anchored
                    go(p.graph.target(id, 1), established)
                }
            }
        }
        if (p.trigger != null) go(p.trigger.id, false)
        return found
    }

    private fun secs(ms: Long) = if (ms % 1000 == 0L) "${ms / 1000} s" else "%.2f s".format(java.util.Locale.ROOT, ms / 1000.0)

    // ---------------------------------------------------------------------------------------------------- notification rules

    private fun ruleStructure(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (r in ctx.snap.rules) {
            val subj = listOf(ctx.ruleSubject(r))
            val flow = r.workflowId?.let { ctx.snap.flow(it) }
            if (r.isActive && r.apps.isEmpty() && r.conditions.isEmpty()) out += ctx.finding(
                "AAI-ST-401", AaiArea.STRUCTURE, if (r.workflowId != null) AaiSeverity.MEDIUM else AaiSeverity.INFO, AaiConfidence.CERTAIN,
                "This rule matches every notification",
                "\"${r.name}\" has no app and no condition, so ${if (r.workflowId != null) "it runs its flow for" else "it records"} every notification from every approved app.",
                subj,
                evidence = listOf("Only cooldown (${r.cooldownSeconds} s), the hourly limit (${r.maxPerHour}) and the loop breaker hold it back."),
                suggestions = listOf("Choose the apps it should watch and add at least one word to look for.")
            )
            if (r.isActive && flow != null && ctx.profiles.of(flow.id)?.usesUi == true && r.waitForUnlockMinutes == 0) out += ctx.finding(
                "AAI-ST-402", AaiArea.STRUCTURE, AaiSeverity.LOW, AaiConfidence.LIKELY,
                "Skipped whenever the phone is locked",
                "\"${r.name}\" runs \"${flow.name}\", which needs the screen. A notification that arrives while the phone is locked is skipped, not delayed.",
                listOf(ctx.ruleSubject(r), ctx.flowSubject(flow)),
                evidence = listOf("\"Wait for unlock\" is set to 0 minutes."),
                suggestions = listOf("Set \"Wait for unlock\" so the flow runs when you next unlock the phone.")
            )
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------------- history

    private fun runsOf(ctx: Ctx, w: Workflow): List<RunRecord> =
        ctx.snap.flowRuns.filter { it.workflowId == w.id || (it.workflowId.isBlank() && it.workflowName == w.name) }.sortedByDescending { it.time }.take(10)

    private fun history(ctx: Ctx, w: Workflow, p: FlowProfile): List<AaiFinding> {
        val runs = runsOf(ctx, w)
        if (runs.size < 3) return emptyList()
        val failed = runs.filter { !it.success }
        if (failed.size * 2 < runs.size) return emptyList()
        val top = failed.groupBy { it.detail }.maxByOrNull { it.value.size }
        val timeouts = failed.count { it.detail.startsWith("Timed out") }
        val step = top?.key?.takeIf { it.startsWith("Step failed") }
        return listOf(ctx.finding(
            "AAI-ST-501", AaiArea.STRUCTURE, AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
            "This flow keeps failing",
            "\"${w.name}\" failed ${failed.size} of its last ${runs.size} runs.",
            listOf(ctx.flowSubject(w)),
            evidence = buildList {
                top?.let { add("Most common result: \"${it.key}\" (${it.value.size} time(s)).") }
                if (timeouts > 0) add("$timeouts run(s) hit the time limit of ${secs(w.timeoutMs)}.")
            },
            suggestions = buildList {
                if (step != null) add("Open the UI Inspector on the app and check the label or id used by the failing step.")
                if (timeouts > 0) add("Raise the time limit or shorten waits.")
                add("Run the flow from the editor with Test run and watch which node turns red.")
            },
            observed = true
        ))
    }
}

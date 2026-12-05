package com.avoenix.app.aai

import com.avoenix.app.core.ActionType
import com.avoenix.app.core.Condition
import com.avoenix.app.core.ConditionType
import com.avoenix.app.core.FlowNode
import com.avoenix.app.core.NodeKind
import com.avoenix.app.core.Workflow
import com.avoenix.app.notifrules.Combine
import com.avoenix.app.schedule.ScheduleValidator
import java.time.Instant

/*
 * Smart Logic Validation: mistakes in the logic itself, found before anything runs.
 *
 *  AAI-LG-1xx  Flow logic. Every way through the flow is walked with a running record of what earlier conditions already
 *              established. A condition whose answer is already known on every path makes one of its branches dead.
 *  AAI-LG-2xx  Notification rule logic. Conditions that can never be true together ("title is exactly A" and "title is exactly B").
 *  AAI-LG-3xx  Schedule logic. The schedule is re-checked with the same validator the editor uses, because a flow can change
 *              after a schedule was saved.
 *
 * About flow facts: Avoenix conditions look at the live screen, and the screen can change at any time. So what a condition
 * establishes is only kept until the next step that can change the screen (a click, a scroll, a wait, opening an app, Back or
 * Home). Between two conditions with nothing in between, the answer is treated as settled. That is why flow findings are
 * "Likely" and not "Certain".
 */
internal object LogicAnalyzer {

    fun run(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (w in ctx.snap.workflows) ctx.profiles.of(w.id)?.let { out += flowLogic(ctx, w, it) }
        out += ruleLogic(ctx)
        out += scheduleLogic(ctx)
        return out
    }

    // ---------------------------------------------------------------------------------------------------- flows

    private class Known(val truth: Boolean, val why: String)

    private class Facts(
        val exists: Map<String, Known> = emptyMap(),
        val textEquals: Map<String, Known> = emptyMap(),
        val textContains: Map<String, Known> = emptyMap(),
        val active: Known? = null,
        val notActive: Map<String, Known> = emptyMap(),
        val activePkg: String? = null
    )

    private class Decision(val yes: Boolean, val why: String)

    private fun plain(v: String) = !v.contains(':') && !v.contains('/')   // not a view id such as com.app:id/name

    private fun pkgOf(c: Condition, w: Workflow) = c.value.ifBlank { w.targetPackage }

    private fun condText(c: Condition, w: Workflow) =
        if (c.type == ConditionType.APP_ACTIVE) "${c.type.label}: ${pkgOf(c, w).ifBlank { "(no app)" }}" else "${c.type.label}: \"${c.value}\""

    private fun existsKnown(f: Facts, lv: String): Known? {
        f.exists[lv]?.let { return it }
        if (!plain(lv)) return null
        for ((k, e) in f.exists) {
            if (!plain(k)) continue
            if (e.truth && k.contains(lv)) return Known(true, e.why)            // "Save changes" is there, so something called "Save" is
            if (!e.truth && lv.contains(k)) return Known(false, e.why)          // nothing called "Save" is there, so no "Save changes" either
        }
        return null
    }

    private fun decide(c: Condition, f: Facts, w: Workflow): Decision? {
        val v = c.value
        val lv = v.trim().lowercase()
        return when (c.type) {
            ConditionType.ELEMENT_EXISTS -> existsKnown(f, lv)?.let { Decision(it.truth, it.why) }
            ConditionType.ELEMENT_MISSING -> existsKnown(f, lv)?.let { Decision(!it.truth, it.why) }
            ConditionType.TEXT_EQUALS -> {
                val e = existsKnown(f, lv)
                when {
                    e != null && !e.truth -> Decision(false, e.why)
                    f.textEquals[v] != null -> f.textEquals[v]!!.let { Decision(it.truth, it.why) }
                    f.textContains[lv]?.truth == false -> Decision(false, f.textContains[lv]!!.why)
                    else -> null
                }
            }
            ConditionType.TEXT_CONTAINS -> {
                val e = existsKnown(f, lv)
                when {
                    e != null && !e.truth -> Decision(false, e.why)
                    f.textContains[lv] != null -> f.textContains[lv]!!.let { Decision(it.truth, it.why) }
                    f.textEquals[v]?.truth == true -> Decision(true, f.textEquals[v]!!.why)
                    else -> null
                }
            }
            ConditionType.APP_ACTIVE -> {
                val p = pkgOf(c, w)
                when {
                    p.isBlank() -> null
                    f.activePkg != null -> Decision(f.activePkg == p, f.active!!.why)
                    f.notActive[p] != null -> Decision(false, f.notActive[p]!!.why)
                    else -> null
                }
            }
            // what a variable holds is only known while the flow runs, so the analysis cannot say how these will go
            ConditionType.VAR_EQUALS, ConditionType.VAR_CONTAINS, ConditionType.VAR_GREATER, ConditionType.VAR_LESS -> null
        }
    }

    private fun learn(c: Condition, yes: Boolean, f: Facts, w: Workflow): Facts {
        val why = "Earlier check \"${condText(c, w)}\" was ${if (yes) "Yes" else "No"}"
        val k = Known(true, why); val n = Known(false, why)
        val lv = c.value.trim().lowercase()
        return when (c.type) {
            ConditionType.ELEMENT_EXISTS -> f.withExists(lv, if (yes) k else n)
            ConditionType.ELEMENT_MISSING -> f.withExists(lv, if (yes) n else k)
            ConditionType.TEXT_EQUALS -> if (yes) f.withExists(lv, k).copyEq(c.value, k) else f.copyEq(c.value, n)
            ConditionType.TEXT_CONTAINS -> if (yes) f.withExists(lv, k).copyContains(lv, k) else f.copyContains(lv, n).copyEq(c.value, n)
            ConditionType.APP_ACTIVE -> {
                val p = pkgOf(c, w)
                if (p.isBlank()) f
                else if (yes) Facts(f.exists, f.textEquals, f.textContains, k, f.notActive, p)
                else Facts(f.exists, f.textEquals, f.textContains, f.active, f.notActive + (p to n), f.activePkg)
            }
            ConditionType.VAR_EQUALS, ConditionType.VAR_CONTAINS, ConditionType.VAR_GREATER, ConditionType.VAR_LESS -> f
        }
    }

    private fun Facts.withExists(lv: String, k: Known) = Facts(exists + (lv to k), textEquals, textContains, active, notActive, activePkg)
    private fun Facts.copyEq(v: String, k: Known) = Facts(exists, textEquals + (v to k), textContains, active, notActive, activePkg)
    private fun Facts.copyContains(lv: String, k: Known) = Facts(exists, textEquals, textContains + (lv to k), active, notActive, activePkg)

    private fun afterAction(a: ActionType, f: Facts): Facts =
        if (!Catalog.changesScreen(a)) f else Facts()          // the screen may have changed: forget everything learned about it

    private class Walk(val p: FlowProfile, val w: Workflow, val limit: Int) {
        var paths = 0
        var truncated = false
        val visited = HashSet<String>()
        val decisions = HashMap<String, MutableList<Decision?>>()

        fun go(id: String?, f: Facts, depth: Int) {
            if (truncated) return
            if (depth > 400) { truncated = true; return }
            if (id == null) { if (++paths > limit) truncated = true; return }
            val n = p.graph.node(id) ?: run { if (++paths > limit) truncated = true; return }
            visited += id
            when (n.kind) {
                NodeKind.TRIGGER -> go(p.graph.target(id, 0), f, depth + 1)
                NodeKind.ACTION -> {
                    val next = afterAction(n.step?.action ?: ActionType.STOP, f)
                    if (n.ports == 0) { if (++paths > limit) truncated = true } else go(p.graph.target(id, 0), next, depth + 1)
                }
                NodeKind.CONDITION -> {
                    val c = n.condition ?: run { if (++paths > limit) truncated = true; return }
                    val d = decide(c, f, w)
                    decisions.getOrPut(id) { ArrayList() }.add(d)
                    if (d == null) {
                        go(p.graph.target(id, 0), learn(c, true, f, w), depth + 1)
                        go(p.graph.target(id, 1), learn(c, false, f, w), depth + 1)
                    } else {
                        go(p.graph.target(id, if (d.yes) 0 else 1), learn(c, d.yes, f, w), depth + 1)
                    }
                }
            }
        }
    }

    private fun describeNode(ctx: Ctx, w: Workflow, n: FlowNode): String? = when (n.kind) {
        NodeKind.ACTION -> n.step?.let { Catalog.describe(it, w, ctx.appName) }
        NodeKind.CONDITION -> n.condition?.let { "Check: " + condText(it, w) }
        NodeKind.TRIGGER -> null
    }

    private fun signature(p: FlowProfile, id: String?, memo: HashMap<String, String>, seen: HashSet<String>): String {
        if (id == null) return "-"
        memo[id]?.let { return it }
        val n = p.graph.node(id) ?: return "-"
        if (!seen.add(id)) return "loop"
        val s = when (n.kind) {
            NodeKind.TRIGGER -> "T>" + signature(p, p.graph.target(id, 0), memo, seen)
            NodeKind.ACTION -> {
                val st = n.step
                "A:${st?.action}:${st?.target}:${st?.onFail}:${st?.waitTimeoutMs}:${st?.guard?.type}:${st?.guard?.value}>" + signature(p, p.graph.target(id, 0), memo, seen)
            }
            NodeKind.CONDITION -> "C:${n.condition?.type}:${n.condition?.value}>(" +
                signature(p, p.graph.target(id, 0), memo, seen) + "|" + signature(p, p.graph.target(id, 1), memo, seen) + ")"
        }
        seen.remove(id)
        memo[id] = s
        return s
    }

    private fun flowLogic(ctx: Ctx, w: Workflow, p: FlowProfile): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        if (p.trigger == null || p.ordered.size < 2 || p.hasCycle) return out
        val me = listOf(ctx.flowSubject(w))

        // --- a condition whose two branches do the same thing
        val memo = HashMap<String, String>()
        for (n in p.conditions) {
            val yes = p.graph.target(n.id, 0); val no = p.graph.target(n.id, 1)
            if (yes == null || no == null) continue
            val same = yes == no || signature(p, yes, memo, HashSet()) == signature(p, no, memo, HashSet())
            if (!same) continue
            val c = n.condition!!
            out += ctx.finding(
                "AAI-LG-104", AaiArea.LOGIC, AaiSeverity.LOW, AaiConfidence.CERTAIN,
                "This condition changes nothing",
                "In \"${w.name}\", the check \"${condText(c, w)}\" leads to exactly the same steps whether the answer is Yes or No.",
                me,
                evidence = listOf("Yes and No both continue with the same ${if (yes == no) "step" else "sequence of steps"}."),
                suggestions = listOf("Remove the condition, or give the Yes and No paths different steps.", "If you meant to stop on No, connect No to a Stop action."),
                keyExtra = condText(c, w)
            )
        }

        // --- walk every way through the flow
        val walk = Walk(p, w, ctx.opts.maxPathsPerFlow)
        walk.go(p.trigger.id, Facts(), 0)
        if (walk.truncated) {
            ctx.notes += "\"${w.name}\" has too many paths (more than ${ctx.opts.maxPathsPerFlow}) to check every branch, so unreachable-branch checks were skipped for it."
            return out
        }
        for (n in p.conditions) {
            val list = walk.decisions[n.id] ?: continue            // never reached on any consistent path: reported through its cause
            if (list.isEmpty() || list.any { it == null }) continue
            val yes = list.first()!!.yes
            if (list.any { it!!.yes != yes }) continue
            val c = n.condition!!
            val deadPort = if (yes) 1 else 0
            val deadStart = p.graph.target(n.id, deadPort)
            val dead = if (deadStart == null) emptyList()
            else p.graph.reachableFrom(deadStart).filter { it !in walk.visited && it in p.reachable }.mapNotNull { id -> p.graph.node(id) }
            val deadActions = dead.filter { it.kind == NodeKind.ACTION }
            val why = list.first()!!.why
            val branch = if (yes) "No" else "Yes"
            val repeated = why.contains("\"${condText(c, w)}\"")
            out += ctx.finding(
                "AAI-LG-101", AaiArea.LOGIC, if (deadActions.isEmpty()) AaiSeverity.LOW else AaiSeverity.MEDIUM, AaiConfidence.LIKELY,
                if (repeated) "A check repeats an answer already known" else "Conditions contradict each other",
                "In \"${w.name}\", the check \"${condText(c, w)}\" always ends up ${if (yes) "Yes" else "No"}, so its $branch path can never run.",
                me,
                evidence = buildList {
                    add(why + ", and nothing between the two checks changes the screen.")
                    if (dead.isNotEmpty()) add("Never runs: " + dead.mapNotNull { describeNode(ctx, w, it) }.take(5).joinToString("; ") + if (dead.size > 5) "; and ${dead.size - 5} more" else "")
                    add("Checked ${walk.paths} way(s) through the flow.")
                },
                suggestions = listOf(
                    if (repeated) "Remove the repeated check, or put a step that changes the screen between the two checks."
                    else "Change one of the two conditions so they can both be true, or remove the one that can never be reached.",
                    "If this is deliberate, ignore this finding."
                ),
                keyExtra = condText(c, w) + if (yes) "|yes" else "|no"
            )
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------------- notification rules

    private fun ruleLogic(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        for (r in ctx.snap.rules) {
            val subj = listOf(ctx.ruleSubject(r))
            val v = TextLogic.verdict(r)
            if (v.never) {
                out += ctx.finding(
                    "AAI-LG-201", AaiArea.LOGIC, if (r.isActive) AaiSeverity.HIGH else AaiSeverity.LOW, AaiConfidence.CERTAIN,
                    "This rule can never match",
                    "\"${r.name}\" can never match any notification, so it will never run.",
                    subj,
                    evidence = listOf((v.reason ?: "Its conditions contradict each other.").replaceFirstChar { it.uppercase() }, "Conditions are combined with ${if (r.combine == Combine.ALL) "AND (all must match)" else "OR (any may match)"}."),
                    suggestions = listOf(
                        if (r.combine == Combine.ALL) "If you want either condition to be enough, set \"Any condition (OR)\"." else "Fix or remove the condition that can never match.",
                        "Otherwise change one of the words so the conditions can both be true."
                    )
                )
            } else if (r.combine == Combine.ANY) {
                val empty = r.conditions.count { c -> c.terms.none { it.isNotEmpty() } }
                if (empty > 0 && empty < r.conditions.size) out += ctx.finding(
                    "AAI-LG-202", AaiArea.LOGIC, AaiSeverity.LOW, AaiConfidence.CERTAIN,
                    "A condition has no words",
                    "\"${r.name}\" has $empty condition(s) with nothing to look for. They are ignored.",
                    subj, suggestions = listOf("Fill in the words or delete the empty condition.")
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------------- schedules

    private fun scheduleLogic(ctx: Ctx): List<AaiFinding> {
        val out = ArrayList<AaiFinding>()
        val now = Instant.ofEpochMilli(ctx.snap.nowMs)
        for (s in ctx.snap.schedules) {
            if (!s.isActive) continue
            val flow = ctx.snap.flow(s.workflowId) ?: continue            // a missing flow is a dependency problem, reported there
            val needsUi = ctx.profiles.of(flow.id)?.usesUi ?: false
            val problems = runCatching { ScheduleValidator.validate(s, true, needsUi, now, ctx.snap.zone) }.getOrDefault(emptyList())
            if (problems.isEmpty()) continue
            out += ctx.finding(
                "AAI-LG-301", AaiArea.LOGIC, AaiSeverity.MEDIUM, AaiConfidence.CERTAIN,
                "This schedule is no longer valid",
                "The schedule for \"${flow.name}\" (${scheduleWhen(s)}) does not pass the editor's checks any more, usually because the flow or the clock moved on after it was saved.",
                listOf(ctx.scheduleSubject(s), ctx.flowSubject(flow)),
                evidence = problems,
                suggestions = listOf("Open Schedules, edit this schedule and save it again, or switch it off.")
            )
        }
        return out
    }
}

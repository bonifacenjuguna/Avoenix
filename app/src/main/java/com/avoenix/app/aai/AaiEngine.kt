package com.avoenix.app.aai

import com.avoenix.app.core.Workflow

/**
 * The entry point of AAI. Pure and deterministic: the same snapshot always gives the same report, nothing is read from the
 * phone, nothing is changed, and no automation is run. Safe to call from any thread.
 *
 * Every analyzer runs on its own inside a safety net. If one of them ever fails on an unusual configuration, the report
 * still carries the others' findings and says in its notes which check stopped early.
 */
object AaiEngine {

    fun analyze(snap: AaiSnapshot, opts: AaiOptions = AaiOptions()): AaiReport {
        val started = System.currentTimeMillis()
        val ctx = Ctx(snap, opts)
        val all = ArrayList<AaiFinding>()
        fun step(name: String, block: () -> List<AaiFinding>) {
            try { all += block() } catch (e: Exception) {
                ctx.notes += "The $name check stopped early (${e.javaClass.simpleName}). The other checks are not affected."
            } catch (e: StackOverflowError) {
                ctx.notes += "The $name check stopped early because a flow is nested too deeply. The other checks are not affected."
            }
        }
        val links = try { EventLinks.compute(ctx) } catch (e: Exception) { emptyList() }

        step("logic") { LogicAnalyzer.run(ctx) }
        step("structure") { StructureAnalyzer.run(ctx) }
        step("conflict") { ConflictAnalyzer.run(ctx, links) }
        step("dependency") { DependencyAnalyzer.findings(ctx, links) }
        val graph = try { DependencyAnalyzer.build(ctx, links) } catch (e: Exception) {
            ctx.notes += "The dependency map could not be built."; AaiGraph.EMPTY
        }

        // one finding per key, most serious first; what already happened comes before what might
        val unique = all.distinctBy { it.key }
        val sorted = unique.sortedWith(
            compareByDescending<AaiFinding> { it.severity.ordinal }
                .thenByDescending { it.observed }
                .thenByDescending { it.confidence.ordinal }
                .thenBy { it.area.ordinal }
                .thenBy { it.code }
                .thenBy { it.title }
                .thenBy { it.key }
        )
        val kept = ArrayList<AaiFinding>()
        val perCode = HashMap<String, Int>()
        val dropped = HashMap<String, Int>()
        for (f in sorted) {
            val n = perCode.merge(f.code, 1, Int::plus)!!
            if (n <= opts.maxFindingsPerCode) kept += f else dropped.merge(f.code, 1, Int::plus)
        }
        dropped.forEach { (code, n) -> ctx.notes += "$n more $code finding(s) were not listed. Fix the first ones and run the analysis again." }

        val summaries = snap.workflows.associate { w -> w.id to summarize(ctx, w, kept) }
        val stats = AaiStats(
            snap.workflows.size, snap.schedules.size, snap.rules.size,
            kept.count { it.severity == AaiSeverity.HIGH }, kept.count { it.severity == AaiSeverity.MEDIUM },
            kept.count { it.severity == AaiSeverity.LOW }, kept.count { it.severity == AaiSeverity.INFO },
            System.currentTimeMillis() - started
        )
        return AaiReport(snap.nowMs, kept, graph, summaries, stats, ctx.notes.toList())
    }

    private fun summarize(ctx: Ctx, w: Workflow, findings: List<AaiFinding>): AaiFlowSummary {
        val mine = findings.filter { it.involves(w.id) }
        val high = mine.count { it.severity == AaiSeverity.HIGH }
        val medium = mine.count { it.severity == AaiSeverity.MEDIUM }
        val low = mine.count { it.severity == AaiSeverity.LOW }
        val p = ctx.profiles.of(w.id)
        return AaiFlowSummary(
            w.id, w.name.ifBlank { "Untitled flow" },
            when { high > 0 -> AaiHealth.PROBLEM; medium + low > 0 -> AaiHealth.REVIEW; else -> AaiHealth.OK },
            high, medium, low, mine.count { it.severity == AaiSeverity.INFO },
            p?.fastestMs ?: 0L, p?.slowestMs ?: 0L, (p?.pathCount ?: 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            (p?.pathCount ?: 0L) <= ctx.opts.maxPathsPerFlow, ctx.startedBy(w)
        )
    }
}

/**
 * "Before you switch it on": what AAI would say about a flow if it were enabled right now.
 * Only findings that are likely and at least medium are returned, so the prompt stays rare and worth reading.
 */
object AaiPreflight {
    fun review(candidate: Workflow, snap: AaiSnapshot, opts: AaiOptions = AaiOptions()): List<AaiFinding> {
        val asEnabled = candidate.copy(enabled = true)
        val flows = if (snap.workflows.any { it.id == candidate.id }) snap.workflows.map { if (it.id == candidate.id) asEnabled else it } else snap.workflows + asEnabled
        val report = AaiEngine.analyze(snap.copy(workflows = flows), opts)
        return report.findings.filter {
            it.involves(candidate.id) && it.severity >= AaiSeverity.MEDIUM && it.confidence >= AaiConfidence.LIKELY &&
                !it.code.startsWith("AAI-DP-01")                       // engine and permission switches are shown elsewhere
        }
    }
}

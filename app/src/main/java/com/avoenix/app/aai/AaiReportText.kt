package com.avoenix.app.aai

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The report as plain Markdown text, to paste into a note or a bug report. Contains automation names and settings, never notification text. */
object AaiReportText {

    fun markdown(r: AaiReport, zone: ZoneId = ZoneId.systemDefault(), includeMap: Boolean = true): String {
        val sb = StringBuilder()
        val at = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH).withZone(zone).format(Instant.ofEpochMilli(r.generatedAt))
        sb.append("# Avoenix Smart Analysis\n\n")
        sb.append("Generated $at · ${r.stats.flows} flow(s), ${r.stats.schedules} schedule(s), ${r.stats.rules} rule(s) · ${r.stats.elapsedMs} ms\n\n")
        sb.append("Findings: ${r.stats.high} high, ${r.stats.medium} medium, ${r.stats.low} low, ${r.stats.info} info\n\n")
        if (r.findings.isEmpty()) sb.append("No problems found.\n\n")
        for (area in AaiArea.entries) {
            val list = r.by(area)
            if (list.isEmpty()) continue
            sb.append("## ${area.label} (${list.size})\n\n")
            for (f in list) {
                sb.append("### [${f.severity.label}] ${f.title}\n")
                sb.append("`${f.code}` · ${f.confidence.label}${f.conflictType?.let { " · ${it.label}" } ?: ""}${if (f.observed) " · seen in history" else ""}\n\n")
                sb.append(f.summary).append("\n\n")
                if (f.subjects.isNotEmpty()) sb.append("Involves: ").append(f.subjects.joinToString(", ") { "${it.kind.label} \"${it.name}\"" }).append("\n\n")
                f.whenItHappens?.let { sb.append("**When:** ").append(it).append("\n\n") }
                if (f.affectedActions.isNotEmpty()) { sb.append("**Affected actions**\n"); f.affectedActions.forEach { sb.append("- ").append(it).append('\n') }; sb.append('\n') }
                if (f.evidence.isNotEmpty()) { sb.append("**Evidence**\n"); f.evidence.forEach { sb.append("- ").append(it).append('\n') }; sb.append('\n') }
                if (f.suggestions.isNotEmpty()) { sb.append("**Suggested fix**\n"); f.suggestions.forEach { sb.append("- ").append(it).append('\n') }; sb.append('\n') }
            }
        }
        if (r.flowSummaries.isNotEmpty()) {
            sb.append("## Flows\n\n")
            r.flowSummaries.values.sortedBy { it.name.lowercase() }.forEach { s ->
                sb.append("- **${s.name}** — ${s.health.label}. ")
                sb.append("Fastest ${s.fastestMs / 1000.0} s, slowest ${s.slowestMs / 1000.0} s, ${s.paths} path(s). ")
                sb.append(if (s.startedBy.isEmpty()) "Started by: nothing (Run button only)." else "Started by: ${s.startedBy.joinToString("; ")}.").append('\n')
            }
            sb.append('\n')
        }
        if (includeMap && r.graph.nodes.isNotEmpty()) sb.append("## Dependency map\n\n```mermaid\n").append(r.graph.toMermaid()).append("```\n\n")
        if (r.notes.isNotEmpty()) { sb.append("## Notes\n\n"); r.notes.forEach { sb.append("- ").append(it).append('\n') } }
        return sb.toString().trimEnd() + "\n"
    }
}

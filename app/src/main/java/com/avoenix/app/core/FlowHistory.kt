package com.avoenix.app.core

import org.json.JSONArray
import org.json.JSONObject

/** One saved earlier state of a flow: when it was replaced, and the flow's JSON at that time. */
class FlowVersion(val time: Long, val json: String)

/**
 * Version history of flows: before a flow's content is overwritten, the old content is kept (newest first, at most
 * [KEEP_PER_FLOW] per flow and [MAX_TOTAL_CHARS] in all) so a change can be taken back. Pure Kotlin, unit-tested.
 * Switching a flow on or off, starring it or touching its dates is not a change of content and makes no version.
 */
object FlowHistory {
    const val KEEP_PER_FLOW = 10
    const val MAX_TOTAL_CHARS = 400_000

    /** The part of a flow that counts as "its content". */
    fun contentKey(w: Workflow): Workflow = w.copy(enabled = false, favorite = false, createdAt = 0L, modifiedAt = 0L)

    fun parse(text: String): Map<String, List<FlowVersion>> = runCatching {
        val o = JSONObject(text)
        val out = LinkedHashMap<String, List<FlowVersion>>()
        for (id in o.keys().asSequence().toList()) {
            val a = o.optJSONArray(id) ?: continue
            out[id] = (0 until a.length()).mapNotNull { i ->
                val e = a.optJSONObject(i) ?: return@mapNotNull null
                val j = e.optString("j")
                if (j.isBlank()) null else FlowVersion(e.optLong("t"), j)
            }
        }
        out
    }.getOrDefault(emptyMap())

    fun toJson(h: Map<String, List<FlowVersion>>): String {
        val o = JSONObject()
        h.forEach { (id, list) -> if (list.isNotEmpty()) o.put(id, JSONArray(list.map { JSONObject().put("t", it.time).put("j", it.json) })) }
        return o.toString()
    }

    /** Adds [oldJson] as the newest version of [id]. An identical newest version is not repeated. */
    fun push(h: Map<String, List<FlowVersion>>, id: String, oldJson: String, now: Long): Map<String, List<FlowVersion>> {
        val current = h[id].orEmpty()
        if (current.firstOrNull()?.json == oldJson) return h
        val next = LinkedHashMap(h)
        next[id] = (listOf(FlowVersion(now, oldJson)) + current).take(KEEP_PER_FLOW)
        return trim(next)
    }

    fun remove(h: Map<String, List<FlowVersion>>, id: String): Map<String, List<FlowVersion>> = if (id in h) h - id else h

    /** Drops the oldest versions of any flow until everything fits in [MAX_TOTAL_CHARS]. */
    private fun trim(h: LinkedHashMap<String, List<FlowVersion>>): Map<String, List<FlowVersion>> {
        var total = h.values.sumOf { l -> l.sumOf { it.json.length } }
        while (total > MAX_TOTAL_CHARS) {
            val oldest = h.entries.flatMap { (id, l) -> l.map { id to it } }.minByOrNull { it.second.time } ?: break
            val remaining = h.getValue(oldest.first).filter { it !== oldest.second }
            total -= oldest.second.json.length
            if (remaining.isEmpty()) h.remove(oldest.first) else h[oldest.first] = remaining
        }
        return h
    }

    /** A short sentence about what differs between two states of a flow, for the history list. */
    fun describeChange(older: Workflow, newer: Workflow): String {
        val parts = ArrayList<String>()
        if (older.name != newer.name) parts += "renamed"
        val a = older.allSteps().size; val b = newer.allSteps().size
        if (a != b) parts += if (b > a) "${b - a} step${if (b - a == 1) "" else "s"} added" else "${a - b} step${if (a - b == 1) "" else "s"} removed"
        if (older.trigger != newer.trigger || older.triggerValue != newer.triggerValue) parts += "trigger changed"
        if (older.targetPackage != newer.targetPackage) parts += "app changed"
        if (older.timeoutMs != newer.timeoutMs || older.maxRuns != newer.maxRuns) parts += "limits changed"
        if (parts.isEmpty()) parts += "edited"
        return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
    }
}

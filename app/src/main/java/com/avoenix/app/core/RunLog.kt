package com.avoenix.app.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Saving the flow run history and turning it into a shareable text. Pure Kotlin, unit-tested.
 * A run holds the flow name, how it ended and one line per step with its result. It never holds what was read from the screen:
 * variable values stay in memory while a flow runs and are gone when it ends.
 */
object RunLog {
    const val KEEP = 100
    private const val MAX_STEPS = 60

    fun toJson(runs: List<RunRecord>): String = JSONArray(runs.take(KEEP).map { r ->
        JSONObject().put("t", r.time).put("n", r.workflowName).put("ok", r.success).put("d", r.detail).put("id", r.workflowId)
            .put("s", JSONArray(r.steps.take(MAX_STEPS).map { JSONObject().put("l", it.label).put("r", it.result).put("m", it.ms) }))
    }).toString()

    fun parse(text: String): List<RunRecord> = runCatching {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val s = o.optJSONArray("s")
            RunRecord(
                o.optLong("t"), o.optString("n"), o.optBoolean("ok"), o.optString("d"), o.optString("id"),
                if (s == null) emptyList() else (0 until s.length()).mapNotNull { j ->
                    s.optJSONObject(j)?.let { StepResult(it.optString("l"), it.optInt("r"), it.optLong("m")) }
                }
            )
        }
    }.getOrDefault(emptyList())

    fun resultWord(code: Int) = when (code) { 1 -> "done"; 2 -> "FAILED"; 3 -> "skipped"; else -> "?" }

    /**
     * A plain-text report of [runs]. Every line goes through [LogRedactor] first, and flow names are replaced by "Flow 1", "Flow 2"...
     * when [anonymise] is on, so the file can be sent for support without saying what the flows are called.
     */
    fun export(runs: List<RunRecord>, anonymise: Boolean, stamp: (Long) -> String): String {
        val names = LinkedHashMap<String, String>()
        fun name(n: String): String = if (!anonymise) LogRedactor.redact(n) else names.getOrPut(n) { "Flow ${names.size + 1}" }
        val sb = StringBuilder("Avoenix flow run history\n")
        sb.append("Runs: ${runs.size}${if (anonymise) " (flow names replaced)" else ""}\n\n")
        for (r in runs) {
            sb.append(stamp(r.time)).append("  ").append(name(r.workflowName)).append("  ").append(if (r.success) "OK" else "FAILED").append('\n')
            sb.append("  ").append(LogRedactor.redact(r.detail)).append('\n')
            r.steps.forEachIndexed { i, s ->
                sb.append("   ${i + 1}. ").append(LogRedactor.redact(if (anonymise) s.label.substringBefore(':') else s.label))
                    .append(" - ").append(resultWord(s.result)).append(" (${s.ms} ms)\n")
            }
            sb.append('\n')
        }
        return sb.toString()
    }
}

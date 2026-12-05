package com.avoenix.app.notifrules

import org.json.JSONArray
import org.json.JSONObject

enum class MatchField(val label: String) { TITLE("Title"), TEXT("Text"), EITHER("Title or text") }

enum class MatchOp(val label: String) {
    CONTAINS("contains"), EQUALS("is exactly"), STARTS_WITH("starts with"), ENDS_WITH("ends with"),
    PATTERN("matches pattern (* and ?)")
}

/** For a condition with several terms: does any one of them have to match, or all of them? */
enum class TermsMode(val label: String) { ANY("any of these"), ALL("all of these") }

/** How the conditions of a rule combine. */
enum class Combine(val label: String) { ALL("All conditions (AND)"), ANY("Any condition (OR)") }

data class MatchCondition(
    val field: MatchField,
    val op: MatchOp,
    val terms: List<String>,
    val termsMode: TermsMode = TermsMode.ANY,
    val caseSensitive: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().put("f", field.name).put("o", op.name).put("t", JSONArray(terms)).put("m", termsMode.name).put("cs", caseSensitive)

    companion object {
        fun fromJson(o: JSONObject): MatchCondition {
            val t = o.optJSONArray("t")
            return MatchCondition(
                runCatching { MatchField.valueOf(o.optString("f")) }.getOrDefault(MatchField.EITHER),
                runCatching { MatchOp.valueOf(o.optString("o")) }.getOrDefault(MatchOp.CONTAINS),
                if (t == null) emptyList() else (0 until t.length()).map { t.optString(it) },
                runCatching { TermsMode.valueOf(o.optString("m")) }.getOrDefault(TermsMode.ANY),
                o.optBoolean("cs")
            )
        }
    }
}

/**
 * A rule: when a notification from one of [apps] matches [conditions], run [workflowId] (or just record it).
 * Rules store the words the user chose to look for, never the text of any notification.
 */
data class NotifRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    /** 1 is the highest priority, 5 the lowest. */
    val priority: Int = 3,
    /** Empty = any app that is approved for notifications. */
    val apps: Set<String> = emptySet(),
    val conditions: List<MatchCondition> = emptyList(),
    val combine: Combine = Combine.ALL,
    /** The flow to run. Null = only record that the rule matched. */
    val workflowId: String? = null,
    val cooldownSeconds: Int = 60,
    val maxPerHour: Int = 20,
    val includeOngoing: Boolean = false,
    /** By default the first matching rule (by priority) handles a notification; this lets lower ones run as well. */
    val alsoRunLower: Boolean = false,
    /** Flows that need the screen cannot run on a locked phone: wait this long for an unlock (0 = do not wait). */
    val waitForUnlockMinutes: Int = 0,
    /** Dismiss the original notification after the rule has done its job. Off unless the user turns it on. */
    val dismissOriginal: Boolean = false,
    val createdAt: Long = 0,
    // ---- state
    val pausedReason: String? = null,
    val lastFiredAt: Long = 0
) {
    val isActive get() = enabled && pausedReason == null

    fun toJson(): JSONObject = JSONObject().put("v", 1).put("id", id).put("name", name).put("on", enabled).put("pri", priority)
        .put("apps", JSONArray(apps.sorted())).put("conds", JSONArray(conditions.map { it.toJson() })).put("comb", combine.name)
        .put("flow", workflowId ?: JSONObject.NULL).put("cool", cooldownSeconds).put("max", maxPerHour).put("ong", includeOngoing)
        .put("lower", alsoRunLower).put("wait", waitForUnlockMinutes).put("dismiss", dismissOriginal).put("created", createdAt)
        .put("paused", pausedReason ?: JSONObject.NULL).put("last", lastFiredAt)

    companion object {
        fun fromJson(o: JSONObject): NotifRule {
            val apps = o.optJSONArray("apps"); val cs = o.optJSONArray("conds")
            return NotifRule(
                id = o.getString("id"), name = o.optString("name"), enabled = o.optBoolean("on", true), priority = o.optInt("pri", 3).coerceIn(1, 5),
                apps = if (apps == null) emptySet() else (0 until apps.length()).map { apps.optString(it) }.filter { it.isNotBlank() }.toSet(),
                conditions = if (cs == null) emptyList() else (0 until cs.length()).mapNotNull { cs.optJSONObject(it)?.let { c -> MatchCondition.fromJson(c) } },
                combine = runCatching { Combine.valueOf(o.optString("comb")) }.getOrDefault(Combine.ALL),
                workflowId = if (o.isNull("flow")) null else o.optString("flow").ifBlank { null },
                cooldownSeconds = o.optInt("cool", 60), maxPerHour = o.optInt("max", 20), includeOngoing = o.optBoolean("ong"),
                alsoRunLower = o.optBoolean("lower"), waitForUnlockMinutes = o.optInt("wait"), dismissOriginal = o.optBoolean("dismiss"),
                createdAt = o.optLong("created"), pausedReason = if (o.isNull("paused")) null else o.optString("paused").ifBlank { null }, lastFiredAt = o.optLong("last")
            )
        }
    }
}

/**
 * What the listener hands to the dispatcher. [title] and [text] can be null, blank or redacted by Android or the app,
 * and the code never assumes otherwise. This object is never stored.
 */
class NotifEvent(
    val pkg: String,
    val key: String,
    val id: Int,
    val tag: String?,
    val title: String?,
    val text: String?,
    val postTime: Long,
    val ongoing: Boolean,
    val groupSummary: Boolean,
    val clearable: Boolean
)

enum class TriggerResult { SUCCESS, FAILED, RECORDED, SUPPRESSED, SKIPPED, WAITING }

/** One line of history. By design it holds no notification text, only which rule fired for which app and what happened. */
data class TriggerRecord(
    val id: String, val time: Long, val ruleId: String, val ruleName: String, val pkg: String, val appLabel: String,
    val flowName: String, val result: TriggerResult, val detail: String
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("t", time).put("r", ruleId).put("rn", ruleName).put("p", pkg).put("a", appLabel).put("f", flowName).put("s", result.name).put("d", detail)

    companion object {
        fun fromJson(o: JSONObject) = TriggerRecord(
            o.getString("id"), o.optLong("t"), o.optString("r"), o.optString("rn"), o.optString("p"), o.optString("a"), o.optString("f"),
            runCatching { TriggerResult.valueOf(o.optString("s")) }.getOrDefault(TriggerResult.SKIPPED), o.optString("d")
        )
    }
}

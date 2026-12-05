package com.avoenix.app.notifrules

/**
 * Decides whether a notification matches a rule. Pure and deterministic.
 *
 * Safety rules:
 *  - A missing, blank or redacted field never matches anything. A rule cannot fire on content Android did not give us.
 *  - Text and terms are capped before matching, so a huge notification cannot slow matching down.
 *  - There is deliberately no regular-expression option. On Android the regex engine is native, so a pattern that backtracks
 *    badly cannot be stopped from Kotlin and could freeze the notification service. The pattern option (`*` and `?`) does at most
 *    (text length x pattern length) steps, which with the caps (2000 x 200) is a fixed, small amount of work.
 */
object NotifMatcher {
    const val MAX_FIELD_CHARS = 2000
    const val MAX_TERM_CHARS = 200

    fun matches(rule: NotifRule, e: NotifEvent): Boolean {
        if (rule.apps.isNotEmpty() && e.pkg !in rule.apps) return false
        if (rule.conditions.isEmpty()) return true
        return when (rule.combine) {
            Combine.ALL -> rule.conditions.all { conditionMatches(it, e) }
            Combine.ANY -> rule.conditions.any { conditionMatches(it, e) }
        }
    }

    fun conditionMatches(c: MatchCondition, e: NotifEvent): Boolean {
        val terms = c.terms.map { it.take(MAX_TERM_CHARS) }.filter { it.isNotEmpty() }
        if (terms.isEmpty()) return false
        val values = when (c.field) {
            MatchField.TITLE -> listOf(e.title)
            MatchField.TEXT -> listOf(e.text)
            MatchField.EITHER -> listOf(e.title, e.text)
        }.mapNotNull { it?.takeIf { v -> v.isNotBlank() }?.take(MAX_FIELD_CHARS) }
        if (values.isEmpty()) return false
        return values.any { v ->
            when (c.termsMode) {
                TermsMode.ANY -> terms.any { t -> termMatches(c.op, t, v, c.caseSensitive) }
                TermsMode.ALL -> terms.all { t -> termMatches(c.op, t, v, c.caseSensitive) }
            }
        }
    }

    fun termMatches(op: MatchOp, term: String, value: String, caseSensitive: Boolean): Boolean = when (op) {
        MatchOp.CONTAINS -> value.contains(term, ignoreCase = !caseSensitive)
        MatchOp.EQUALS -> value.equals(term, ignoreCase = !caseSensitive)
        MatchOp.STARTS_WITH -> value.startsWith(term, ignoreCase = !caseSensitive)
        MatchOp.ENDS_WITH -> value.endsWith(term, ignoreCase = !caseSensitive)
        MatchOp.PATTERN -> glob(term, value, caseSensitive)
    }

    /** `*` matches any run of characters (including none), `?` matches exactly one. The whole value must match. */
    fun glob(pattern: String, value: String, caseSensitive: Boolean): Boolean {
        val p = if (caseSensitive) pattern else pattern.lowercase()
        val v = if (caseSensitive) value else value.lowercase()
        var pi = 0; var vi = 0; var star = -1; var mark = 0
        while (vi < v.length) {
            when {
                pi < p.length && p[pi] == '*' -> { star = pi++; mark = vi }
                pi < p.length && (p[pi] == '?' || p[pi] == v[vi]) -> { pi++; vi++ }
                star >= 0 -> { pi = star + 1; vi = ++mark }
                else -> return false
            }
        }
        while (pi < p.length && p[pi] == '*') pi++
        return pi == p.length
    }
}

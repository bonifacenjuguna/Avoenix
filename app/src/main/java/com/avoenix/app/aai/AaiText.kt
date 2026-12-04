package com.avoenix.app.aai

import com.avoenix.app.notifrules.Combine
import com.avoenix.app.notifrules.MatchCondition
import com.avoenix.app.notifrules.MatchField
import com.avoenix.app.notifrules.MatchOp
import com.avoenix.app.notifrules.NotifMatcher
import com.avoenix.app.notifrules.NotifRule
import com.avoenix.app.notifrules.TermsMode

/*
 * Reasoning about notification-rule conditions without any notification in hand.
 *
 * A rule is a Boolean expression over text conditions (field, operator, terms, any/all, case). This file answers three
 * questions about such expressions: can the expression ever be true, does one expression imply another, and can two
 * expressions be true for the same notification.
 *
 * The rule of thumb is that AAI only reports what it can PROVE. "Cannot match" is only said when a contradiction is
 * shown; "this rule covers that one" only when implication is shown. Anything it cannot decide counts as "maybe", which is
 * silent. Matching itself always goes through [NotifMatcher], so AAI can never disagree with the real matcher.
 */

internal data class Constraint(val op: MatchOp, val term: String, val caseSensitive: Boolean)

internal object TextLogic {
    private const val MAX_CHOICES = 2048

    private fun low(s: String) = s.take(NotifMatcher.MAX_TERM_CHARS).lowercase()

    private fun opWords(op: MatchOp, term: String) = when (op) {
        MatchOp.CONTAINS -> "contain “$term”"
        MatchOp.EQUALS -> "be exactly “$term”"
        MatchOp.STARTS_WITH -> "start with “$term”"
        MatchOp.ENDS_WITH -> "end with “$term”"
        MatchOp.PATTERN -> "match the pattern “$term”"
    }

    /**
     * Null when the constraints (all on one piece of text) might be satisfiable. Otherwise the reason they cannot all hold.
     * Everything is compared in lower case. That is sound for a mix of case-sensitive and case-insensitive constraints:
     * if the lower-cased forms already clash, no capitalisation can save them.
     */
    fun contradiction(cs: List<Constraint>): String? {
        val list = cs.filter { it.term.isNotEmpty() }
        val eq = list.filter { it.op == MatchOp.EQUALS }
        val distinct = eq.map { low(it.term) }.distinct()
        if (distinct.size > 1) return "it cannot be exactly “${eq[0].term}” and exactly “${eq.first { low(it.term) != low(eq[0].term) }.term}” at the same time"
        if (eq.isNotEmpty()) {
            val value = low(eq[0].term)
            for (c in list) {
                if (c.op == MatchOp.EQUALS) continue
                if (!NotifMatcher.termMatches(c.op, low(c.term), value, false))
                    return "it is exactly “${eq[0].term}”, so it cannot also ${opWords(c.op, c.term)}"
            }
        }
        for (op in listOf(MatchOp.STARTS_WITH, MatchOp.ENDS_WITH)) {
            val group = list.filter { it.op == op }
            for (i in group.indices) for (j in i + 1 until group.size) {
                val a = low(group[i].term); val b = low(group[j].term)
                val ok = if (op == MatchOp.STARTS_WITH) a.startsWith(b) || b.startsWith(a) else a.endsWith(b) || b.endsWith(a)
                if (!ok) return "it cannot ${if (op == MatchOp.STARTS_WITH) "start" else "end"} with both “${group[i].term}” and “${group[j].term}”"
            }
        }
        return null
    }

    private fun terms(c: MatchCondition) = c.terms.map { it.take(NotifMatcher.MAX_TERM_CHARS) }.filter { it.isNotEmpty() }

    private fun fieldName(f: MatchField) = when (f) { MatchField.TITLE -> "The title"; MatchField.TEXT -> "The text"; MatchField.EITHER -> "The title or text" }

    /** The ways one condition can hold: each is a field plus constraints that must all hold on it. */
    private fun alternatives(c: MatchCondition): List<Pair<MatchField, List<Constraint>>> {
        val t = terms(c)
        if (t.isEmpty()) return emptyList()
        val fields = when (c.field) { MatchField.TITLE -> listOf(MatchField.TITLE); MatchField.TEXT -> listOf(MatchField.TEXT); MatchField.EITHER -> listOf(MatchField.TITLE, MatchField.TEXT) }
        val sets: List<List<Constraint>> = when (c.termsMode) {
            TermsMode.ANY -> t.map { listOf(Constraint(c.op, it, c.caseSensitive)) }
            TermsMode.ALL -> listOf(t.map { Constraint(c.op, it, c.caseSensitive) })
        }
        return fields.flatMap { f -> sets.map { f to it } }
    }

    class Verdict(val never: Boolean, val reason: String?)

    private val MAYBE = Verdict(false, null)

    /** Can this rule's conditions ever be true? [Verdict.never] is only set when that is impossible. Apps are not considered here. */
    fun verdict(rule: NotifRule): Verdict = verdict(rule.conditions, rule.combine)

    fun verdict(conditions: List<MatchCondition>, combine: Combine): Verdict {
        if (conditions.isEmpty()) return MAYBE
        // each condition on its own
        val own = conditions.map { c ->
            val alts = alternatives(c)
            when {
                alts.isEmpty() -> Verdict(true, "A condition has no words to look for, so it never matches.")
                alts.all { contradiction(it.second) != null } ->
                    Verdict(true, fieldName(alts[0].first) + ": " + contradiction(alts[0].second))
                else -> MAYBE
            }
        }
        if (combine == Combine.ANY) {
            return if (own.all { it.never }) Verdict(true, "None of its conditions can ever match. " + (own.first().reason ?: "")) else MAYBE
        }
        own.firstOrNull { it.never }?.let { return Verdict(true, it.reason) }
        if (conditions.size < 2) return MAYBE
        // conditions combined (AND): pick one way for each condition to hold and look for a clash on the same field
        val alts = conditions.map { alternatives(it) }
        var choices = 1L
        for (a in alts) { choices *= a.size; if (choices > MAX_CHOICES) return MAYBE }
        var firstReason: String? = null
        fun search(i: Int, picked: List<Pair<MatchField, List<Constraint>>>): Boolean {   // true = a consistent choice exists
            if (i == alts.size) {
                val reason = picked.groupBy { it.first }.entries.firstNotNullOfOrNull { (f, v) -> contradiction(v.flatMap { it.second })?.let { fieldName(f) + ": " + it } }
                if (reason != null) { if (firstReason == null) firstReason = reason; return false }
                return true
            }
            return alts[i].any { search(i + 1, picked + it) }
        }
        return if (search(0, emptyList())) MAYBE else Verdict(true, firstReason ?: "Its conditions contradict each other.")
    }

    // ------------------------------------------------------------------------------------------------ implication

    private fun hasWildcard(p: String) = p.any { it == '*' || it == '?' }
    private fun literalSegments(p: String) = p.split('*', '?').filter { it.isNotEmpty() }
    private fun leadingLiteral(p: String) = p.takeWhile { it != '*' && it != '?' }
    private fun trailingLiteral(p: String) = p.takeLastWhile { it != '*' && it != '?' }

    /** Does every text that satisfies [b] also satisfy [a]? Both on the same piece of text. Conservative: false when unsure. */
    fun singleImplies(b: Constraint, a: Constraint): Boolean {
        if (a.caseSensitive && !b.caseSensitive) return false
        val ci = !a.caseSensitive
        fun n(s: String) = (if (ci) s.lowercase() else s).take(NotifMatcher.MAX_TERM_CHARS)
        val x = n(b.term); val y = n(a.term)
        if (x.isEmpty() || y.isEmpty()) return false
        if (a.op == MatchOp.PATTERN && y.all { it == '*' }) return true
        return when (a.op) {
            MatchOp.CONTAINS -> when (b.op) {
                MatchOp.CONTAINS, MatchOp.EQUALS, MatchOp.STARTS_WITH, MatchOp.ENDS_WITH -> x.contains(y)
                MatchOp.PATTERN -> literalSegments(x).any { it.contains(y) }
            }
            MatchOp.EQUALS -> when (b.op) {
                MatchOp.EQUALS -> x == y
                MatchOp.PATTERN -> !hasWildcard(x) && x == y
                else -> false
            }
            MatchOp.STARTS_WITH -> when (b.op) {
                MatchOp.EQUALS, MatchOp.STARTS_WITH -> x.startsWith(y)
                MatchOp.PATTERN -> leadingLiteral(x).startsWith(y)
                else -> false
            }
            MatchOp.ENDS_WITH -> when (b.op) {
                MatchOp.EQUALS, MatchOp.ENDS_WITH -> x.endsWith(y)
                MatchOp.PATTERN -> trailingLiteral(x).endsWith(y)
                else -> false
            }
            MatchOp.PATTERN -> when (b.op) {
                MatchOp.EQUALS -> NotifMatcher.glob(y, x, !ci)
                MatchOp.PATTERN -> x == y
                else -> false
            }
        }
    }

    private fun fieldCovers(a: MatchField, b: MatchField) = a == MatchField.EITHER || a == b

    /** Every notification that satisfies [bc] also satisfies [ac]. */
    fun conditionImplies(bc: MatchCondition, ac: MatchCondition): Boolean {
        if (!fieldCovers(ac.field, bc.field)) return false
        val bt = terms(bc); val at = terms(ac)
        if (bt.isEmpty() || at.isEmpty()) return false
        fun b(t: String) = Constraint(bc.op, t, bc.caseSensitive)
        fun a(t: String) = Constraint(ac.op, t, ac.caseSensitive)
        fun implied(bTerm: String) = when (ac.termsMode) {
            TermsMode.ANY -> at.any { singleImplies(b(bTerm), a(it)) }
            TermsMode.ALL -> at.all { singleImplies(b(bTerm), a(it)) }
        }
        return when (bc.termsMode) {
            TermsMode.ANY -> bt.all { implied(it) }
            TermsMode.ALL -> when (ac.termsMode) {
                TermsMode.ANY -> bt.any { implied(it) }
                TermsMode.ALL -> at.all { x -> bt.any { y -> singleImplies(b(y), a(x)) } }
            }
        }
    }

    /** Whenever [b] matches a notification, [a] matches it too. (Cooldowns and limits are not part of matching.) */
    fun ruleCovers(a: NotifRule, b: NotifRule): Boolean {
        if (a.apps.isNotEmpty() && (b.apps.isEmpty() || !a.apps.containsAll(b.apps))) return false
        if (b.includeOngoing && !a.includeOngoing) return false
        if (a.conditions.isEmpty()) return true
        if (b.conditions.isEmpty()) return false
        fun bImplies(ac: MatchCondition) = when (b.combine) {
            Combine.ALL -> b.conditions.any { conditionImplies(it, ac) }
            Combine.ANY -> b.conditions.all { conditionImplies(it, ac) }
        }
        return when (a.combine) {
            Combine.ALL -> a.conditions.all { bImplies(it) }
            Combine.ANY -> a.conditions.any { bImplies(it) }
        }
    }

    /** False only when no notification can match both rules. Unsure counts as true. */
    fun mayOverlap(a: NotifRule, b: NotifRule): Boolean {
        if (a.apps.isNotEmpty() && b.apps.isNotEmpty() && a.apps.intersect(b.apps).isEmpty()) return false
        if (a.conditions.isEmpty() || b.conditions.isEmpty()) return true
        if (a.combine != Combine.ALL || b.combine != Combine.ALL) return true
        return !verdict(a.conditions + b.conditions, Combine.ALL).never
    }
}

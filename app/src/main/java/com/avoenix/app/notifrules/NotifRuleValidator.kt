package com.avoenix.app.notifrules

/** Checks a rule before it is saved, with messages written for the person editing it. */
object NotifRuleValidator {
    const val MAX_RULES = 50
    const val MIN_COOLDOWN_SECONDS = 5

    fun validate(r: NotifRule, flowExists: (String) -> Boolean, approved: Set<String>): List<String> {
        val e = ArrayList<String>()
        if (r.name.isBlank()) e += "Give the rule a name."
        if (r.name.length > 60) e += "The name is too long (60 characters at most)."
        if (r.priority !in 1..5) e += "Priority must be 1 to 5."

        val notApproved = r.apps.filter { it !in approved }
        if (notApproved.isNotEmpty()) e += "These apps are not approved for notifications: ${notApproved.joinToString()}."
        if (r.apps.isEmpty() && approved.isEmpty()) e += "Approve at least one app for notifications first."
        if (r.conditions.isEmpty() && r.apps.isEmpty()) e += "A rule with no conditions must name at least one app, otherwise it would fire for every notification."

        r.conditions.forEachIndexed { i, c ->
            val n = i + 1
            val terms = c.terms.map { it.trim() }
            if (terms.none { it.isNotEmpty() }) e += "MatchCondition $n needs at least one word to look for."
            terms.filter { it.length > NotifMatcher.MAX_TERM_CHARS }.forEach { _ -> e += "MatchCondition $n has a term longer than ${NotifMatcher.MAX_TERM_CHARS} characters." }
        }

        if (r.workflowId != null && !flowExists(r.workflowId)) e += "The flow chosen for this rule does not exist."
        if (r.cooldownSeconds !in MIN_COOLDOWN_SECONDS..86_400) e += "The cooldown must be between $MIN_COOLDOWN_SECONDS seconds and 24 hours."
        if (r.maxPerHour !in 1..200) e += "The hourly limit must be 1 to 200."
        if (r.waitForUnlockMinutes !in listOf(0, 5, 15, 60)) e += "Waiting for unlock can be off, 5, 15 or 60 minutes."
        if (r.dismissOriginal && r.workflowId == null && r.conditions.isEmpty()) e += "Dismissing needs at least one condition, so the rule cannot clear every notification."
        return e
    }

    /** Things worth knowing that do not block saving. */
    fun warnings(r: NotifRule): List<String> = buildList {
        if (r.conditions.isEmpty()) add("With no conditions this rule fires for every notification from its apps.")
        if (r.dismissOriginal) add("Matching notifications will be dismissed. Apps can mark some notifications as not clearable; those are left alone.")
    }
}

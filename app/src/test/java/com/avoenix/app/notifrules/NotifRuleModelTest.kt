package com.avoenix.app.notifrules

import org.junit.Assert.*
import org.junit.Test

class NotifRuleModelTest {
    private fun errors(r: NotifRule, flows: Set<String> = setOf("f1"), approved: Set<String> = setOf("com.chat")) = NotifRuleValidator.validate(r, { it in flows }, approved)

    @Test fun `a good rule has no errors`() = assertTrue(errors(rule(apps = setOf("com.chat"))).isEmpty())
    @Test fun `a rule needs a name`() = assertTrue(errors(rule().copy(name = "  ")).any { it.contains("name") })
    @Test fun `apps must be approved`() = assertTrue(errors(rule(apps = setOf("com.other"))).any { it.contains("not approved") })
    @Test fun `with nothing approved there is nothing to watch`() = assertTrue(errors(rule(), approved = emptySet()).any { it.contains("Approve") })
    @Test fun `no conditions and no app would fire for everything`() = assertTrue(errors(rule(conds = emptyList(), apps = emptySet())).any { it.contains("every notification") })
    @Test fun `a condition needs a word`() = assertTrue(errors(rule(conds = listOf(cond(terms = arrayOf(" "))))).any { it.contains("at least one word") })
    @Test fun `the chosen flow must exist`() = assertTrue(errors(rule(flow = "nope")).any { it.contains("does not exist") })
    @Test fun `cooldown has a floor`() = assertTrue(errors(rule(cool = 1)).any { it.contains("cooldown") })
    @Test fun `hourly limit range`() = assertTrue(errors(rule(max = 0)).isNotEmpty())
    @Test fun `waiting for unlock only takes the offered values`() = assertTrue(errors(rule(wait = 7)).isNotEmpty())
    @Test fun `dismissing everything is refused`() = assertTrue(errors(rule(conds = emptyList(), apps = setOf("com.chat"), dismiss = true, flow = null)).any { it.contains("Dismissing") })
    @Test fun `warnings explain what dismiss does`() = assertTrue(NotifRuleValidator.warnings(rule(dismiss = true)).any { it.contains("dismissed") })

    @Test fun `json round trip keeps every field`() {
        val r = rule(apps = setOf("com.chat", "com.mail"), conds = listOf(cond(MatchField.TITLE, MatchOp.PATTERN, "a*", "b?", mode = TermsMode.ALL, cs = true), cond(MatchField.TEXT, MatchOp.STARTS_WITH, "x")), combine = Combine.ANY,
            cool = 300, max = 50, pri = 2, ongoing = true, lower = true, wait = 15, dismiss = true).copy(pausedReason = "why", lastFiredAt = 77, createdAt = 5)
        assertEquals(r, NotifRule.fromJson(r.toJson()))
    }

    @Test fun `damaged json falls back to safe defaults and never throws on shape`() {
        val o = org.json.JSONObject().put("id", "a").put("pri", 99).put("comb", "NOPE").put("conds", org.json.JSONArray().put(org.json.JSONObject().put("o", "REGEX")))
        val r = NotifRule.fromJson(o); assertEquals(5, r.priority); assertEquals(Combine.ALL, r.combine); assertEquals(MatchOp.CONTAINS, r.conditions.single().op)
    }

    @Test fun `trigger records round trip and hold no text fields`() {
        val t = TriggerRecord("1", 5, "r", "Rule", "com.chat", "Chat", "Flow", TriggerResult.SUCCESS, "ok")
        assertEquals(t, TriggerRecord.fromJson(t.toJson())); assertEquals(setOf("id", "t", "r", "rn", "p", "a", "f", "s", "d"), t.toJson().keys().asSequence().toSet())
    }
}

package com.avoenix.app.aai

import com.avoenix.app.core.ActionType.*
import com.avoenix.app.core.TriggerType
import com.avoenix.app.notifrules.*
import com.avoenix.app.schedule.ScheduleType
import com.avoenix.app.schedule.sched
import org.junit.Assert.*
import org.junit.Test

class AaiConflictTest {
    private fun ev(id: String, value: String = "Checkout", pkg: String = "com.shop", vararg s: com.avoenix.app.core.Step) =
        flow(id, pkg = pkg, trigger = TriggerType.TEXT_DETECTED, value = value, steps = s.ifEmpty { arrayOf(step(CLICK, "Pay")) })

    @Test fun `two flows on the same event conflict and only one can run`() {
        val r = analyze(snap(listOf(ev("a"), ev("b"))))
        val c = r.code("AAI-CF-101").single()
        assertEquals(ConflictType.SAME_EVENT, c.conflictType)
        assertTrue(c.severity >= AaiSeverity.MEDIUM)
        assertEquals(setOf("a", "b"), c.subjects.map { it.id }.toSet())
    }

    @Test fun `the same event with conflicting writes is high`() {
        val r = analyze(snap(listOf(
            ev("a", s = arrayOf(step(LAUNCH_APP, "com.other"))), ev("b", s = arrayOf(step(LAUNCH_APP, "com.third"))))))
        assertEquals(AaiSeverity.HIGH, r.code("AAI-CF-101").single().severity)
    }

    @Test fun `different events on the same app do not clash`() {
        val r = analyze(snap(listOf(ev("a", "Checkout"), ev("b", "Cart empty"))))
        assertFalse(r.has("AAI-CF-101"))
    }

    @Test fun `a disabled flow is not in conflict`() {
        assertFalse(analyze(snap(listOf(ev("a"), ev("b").copy(enabled = false)))).has("AAI-CF-101"))
    }

    @Test fun `manual flows never conflict with each other`() {
        val r = analyze(snap(listOf(flow("a", steps = arrayOf(step(CLICK, "x"))), flow("b", steps = arrayOf(step(CLICK, "x"))))))
        assertTrue(r.by(AaiArea.CONFLICT).isEmpty())
    }

    @Test fun `two schedules at the same minute collide and one is missed`() {
        val f1 = flow("f1", steps = arrayOf(step(CLICK, "x")), timeout = 600_000)
        val f2 = flow("f2", steps = arrayOf(step(CLICK, "y")), timeout = 600_000)
        val r = analyze(snap(listOf(f1, f2), schedules = listOf(sched(id = "s1", flow = "f1", h = 8, grace = 1), sched(id = "s2", flow = "f2", h = 8, grace = 1))))
        assertTrue(r.has("AAI-CF-201"))
        assertEquals(ConflictType.SCHEDULE_COLLISION, r.code("AAI-CF-201").first().conflictType)
    }

    @Test fun `schedules hours apart do not collide`() {
        val f1 = flow("f1", steps = arrayOf(step(CLICK, "x"))); val f2 = flow("f2", steps = arrayOf(step(CLICK, "y")))
        val r = analyze(snap(listOf(f1, f2), schedules = listOf(sched(id = "s1", flow = "f1", h = 8), sched(id = "s2", flow = "f2", h = 14))))
        assertFalse(r.has("AAI-CF-201"))
    }

    @Test fun `a paused schedule is ignored`() {
        val f1 = flow("f1", steps = arrayOf(step(CLICK, "x"))); val f2 = flow("f2", steps = arrayOf(step(CLICK, "y")))
        val r = analyze(snap(listOf(f1, f2), schedules = listOf(sched(id = "s1", flow = "f1"), sched(id = "s2", flow = "f2", enabled = false))))
        assertFalse(r.has("AAI-CF-201"))
    }

    @Test fun `a flow that launches an app another flow listens for starts a chain`() {
        val a = flow("a", pkg = "com.x", trigger = TriggerType.MANUAL, steps = arrayOf(step(LAUNCH_APP, "com.shop")))
        val b = flow("b", pkg = "com.shop", trigger = TriggerType.APP_OPENED, steps = arrayOf(step(CLICK, "Go")))
        val r = analyze(snap(listOf(a, b)))
        assertTrue(r.has("AAI-DP-030") || r.has("AAI-CF-301") || r.has("AAI-CF-303"))
        assertTrue(r.graph.flowsTriggering("flow:b").any { it.id == "flow:a" })
    }

    @Test fun `flows that start each other in a loop are circular`() {
        val a = flow("a", pkg = "com.a", trigger = TriggerType.APP_OPENED, maxRuns = 0, steps = arrayOf(step(LAUNCH_APP, "com.b")))
        val b = flow("b", pkg = "com.b", trigger = TriggerType.APP_OPENED, maxRuns = 0, steps = arrayOf(step(LAUNCH_APP, "com.a")))
        val c = analyze(snap(listOf(a, b))).code("AAI-CF-304").single()
        assertEquals(AaiSeverity.HIGH, c.severity)
    }

    @Test fun `a flow that launches its own app trigger starts itself`() {
        val a = flow("a", pkg = "com.a", trigger = TriggerType.APP_OPENED, steps = arrayOf(step(LAUNCH_APP, "com.a")))
        assertTrue(analyze(snap(listOf(a), schedules = listOf(sched(id = "s1", flow = "a")))).has("AAI-CF-302"))
    }

    // ----- notification rules

    private val f = flow("f1", steps = arrayOf(step(CLICK, "x")))
    private val g = flow("f2", steps = arrayOf(step(CLICK, "y")))
    private fun r(vararg rs: NotifRule) = analyze(snap(listOf(f, g), rules = rs.toList(), apps = setOf("com.shop", "com.chat")))

    @Test fun `a broader rule above a narrower one shadows it`() {
        val broad = rule("r1", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice")), apps = setOf("com.chat"), pri = 1)
        val narrow = rule("r2", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice paid")), apps = setOf("com.chat"), pri = 5, flow = "f2")
        val c = r(broad, narrow).code("AAI-CF-401").single()
        assertEquals(setOf("r1", "r2"), c.subjects.map { it.id }.toSet())
        assertEquals(ConflictType.RULE_SHADOWED, c.conflictType)
    }

    @Test fun `with alsoRunLower the narrower rule still runs and it is a sequence not a shadow`() {
        val broad = rule("r1", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice")), apps = setOf("com.chat"), pri = 1, lower = true)
        val narrow = rule("r2", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice paid")), apps = setOf("com.chat"), pri = 5, flow = "f2")
        val x = r(broad, narrow)
        assertFalse(x.has("AAI-CF-401"))
    }

    @Test fun `disjoint rules do not conflict`() {
        val a = rule("r1", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice")), apps = setOf("com.chat"))
        val b = rule("r2", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "otp")), apps = setOf("com.chat"), flow = "f2", pri = 4)
        val x = r(a, b).by(AaiArea.CONFLICT).filter { it.code.startsWith("AAI-CF-4") }
        assertTrue(x.joinToString { it.code + " " + it.title }, x.isEmpty())
    }

    @Test fun `rules on different apps never overlap`() {
        val a = rule("r1", apps = setOf("com.chat")); val b = rule("r2", apps = setOf("com.mail"), flow = "f2")
        assertFalse(analyze(snap(listOf(f, g), rules = listOf(a, b), apps = setOf("com.chat", "com.mail", "com.shop"))).has("AAI-CF-401"))
    }

    @Test fun `identical rules are duplicates`() {
        val a = rule("r1"); val b = rule("r2")
        assertTrue(r(a, b).has("AAI-CF-402") || r(a, b).has("AAI-CF-401"))
    }

    @Test fun `two overlapping rules with the same priority are a tie`() {
        val a = rule("r1", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "invoice")), apps = setOf("com.chat"), pri = 3)
        val b = rule("r2", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "bill")), apps = setOf("com.chat"), pri = 3, flow = "f2")
        assertTrue(r(a, b).has("AAI-CF-405"))
    }

    @Test fun `a rule that listens to the app its own flow opens can feed itself`() {
        val ff = flow("f1", steps = arrayOf(step(LAUNCH_APP, "com.chat"), step(CLICK, "Send")))
        val a = rule("r1", apps = setOf("com.chat"))
        val x = analyze(snap(listOf(ff), rules = listOf(a), apps = setOf("com.shop", "com.chat")))
        assertTrue(x.has("AAI-CF-305") || x.has("AAI-CF-301"))
    }
}

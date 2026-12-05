package com.avoenix.app.aai

import com.avoenix.app.core.ActionType.*
import com.avoenix.app.core.TriggerType
import com.avoenix.app.notifrules.*
import com.avoenix.app.schedule.sched
import org.junit.Assert.*
import org.junit.Test

class AaiDependencyTest {
    private val f = flow("f1", steps = arrayOf(step(CLICK, "x")))

    @Test fun `a schedule pointing at a deleted flow is reported`() {
        val r = analyze(snap(listOf(f), schedules = listOf(sched(id = "s1", flow = "gone"))))
        assertTrue(r.has("AAI-DP-001"))
    }

    @Test fun `a rule pointing at a deleted flow is reported`() {
        val r = analyze(snap(listOf(f), rules = listOf(rule("r1", flow = "gone"))))
        assertTrue(r.has("AAI-DP-002"))
    }

    @Test fun `a disabled flow still run by a schedule is reported`() {
        val r = analyze(snap(listOf(f.copy(enabled = false)), schedules = listOf(sched(id = "s1", flow = "f1"))))
        assertTrue(r.has("AAI-DP-020"))
    }

    @Test fun `engine switched off is reported with the flows it affects`() {
        val ev = flow("e", trigger = TriggerType.APP_OPENED, steps = arrayOf(step(CLICK, "x")))
        val r = analyze(snap(listOf(ev)) { it.copy(system = AaiSystem(automationEngineOn = false)) })
        val d = r.code("AAI-DP-010").single()
        assertTrue(d.subjects.any { it.id == "e" })
    }

    @Test fun `unknown system state is not guessed`() {
        val ev = flow("e", trigger = TriggerType.APP_OPENED, steps = arrayOf(step(CLICK, "x")))
        assertTrue(analyze(snap(listOf(ev))).titles().none { it.startsWith("AAI-DP-01") })
    }

    @Test fun `a rule watching an app that is not approved is reported`() {
        val r = analyze(snap(listOf(f), rules = listOf(rule("r1", apps = setOf("com.chat"))), apps = setOf("com.shop")) { it.copy(notificationApps = setOf("com.mail")) })
        assertTrue(r.titles().any { it == "AAI-DP-005" || it == "AAI-DP-006" })
    }

    @Test fun `graph answers upstream and downstream`() {
        val s = sched(id = "s1", flow = "f1")
        val r = analyze(snap(listOf(f), schedules = listOf(s)))
        assertTrue(r.graph.upstream("flow:f1").any { it.id == "schedule:s1" })
        assertTrue(r.graph.downstream("schedule:s1").any { it.id == "flow:f1" })
    }

    @Test fun `impact of a flow includes what runs it`() {
        val s = sched(id = "s1", flow = "f1")
        val r = analyze(snap(listOf(f), schedules = listOf(s)))
        val im = r.graph.impactOf("app:com.shop")
        assertTrue((im.broken + im.influenced).any { it.id == "flow:f1" })
    }

    @Test fun `mermaid export is valid-looking and escapes quotes`() {
        val w = flow("f1", name = "Say \"hi\"", steps = arrayOf(step(CLICK, "x")))
        val m = analyze(snap(listOf(w), schedules = listOf(sched(id = "s1", flow = "f1")))).graph.toMermaid()
        assertTrue(m.startsWith("flowchart")); assertFalse(m.contains("\"hi\""))
    }
}

package com.avoenix.app.aai

import com.avoenix.app.core.ActionType.*
import com.avoenix.app.core.TriggerType
import com.avoenix.app.notifrules.*
import com.avoenix.app.schedule.sched
import org.junit.Assert.*
import org.junit.Test

class AaiEngineTest {
    @Test fun `an empty snapshot gives an empty report`() {
        val r = analyze(snap(emptyList()))
        assertTrue(r.findings.isEmpty()); assertEquals(0, r.stats.flows)
    }

    @Test fun `analysis is deterministic`() {
        val flows = (1..6).map { flow("f$it", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", steps = arrayOf(step(CLICK, "x$it"))) }
        val a = analyze(snap(flows)).findings.map { it.key to it.title }
        val b = analyze(snap(flows.reversed())).findings.map { it.key to it.title }
        assertEquals(a, b)
    }

    @Test fun `findings are sorted most severe first`() {
        val flows = listOf(
            flow("a", trigger = TriggerType.TEXT_DETECTED, value = "x", steps = arrayOf(step(LAUNCH_APP, "com.o"))),
            flow("b", trigger = TriggerType.TEXT_DETECTED, value = "x", steps = arrayOf(step(LAUNCH_APP, "com.p"))))
        val sev = analyze(snap(flows)).findings.map { it.severity.ordinal }
        assertEquals(sev.sortedDescending(), sev)
    }

    @Test fun `keys are stable between runs and unique`() {
        val flows = listOf(flow("a", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", steps = arrayOf(step(CLICK, "x"))), flow("b", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", steps = arrayOf(step(CLICK, "y"))))
        val k1 = analyze(snap(flows)).findings.map { it.key }; val k2 = analyze(snap(flows, now = T0 + 99_000)).findings.map { it.key }
        assertEquals(k1, k2); assertEquals(k1.size, k1.toSet().size)
    }

    @Test fun `a clean setup is healthy`() {
        val w = flow("f1", steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(WAIT, "2000"), step(CLICK, "Pay")), timeout = 600_000).copy(name = "Pay")
        val r = analyze(snap(listOf(w)))
        assertEquals(AaiHealth.OK, r.flowSummaries.getValue("f1").health)
    }

    @Test fun `findings are capped per code with a note`() {
        val flows = (1..60).map { flow("f$it", maxRuns = 1, steps = arrayOf(step(CLICK, "x"))) }
        val r = AaiEngine.analyze(snap(flows), AaiOptions(maxFindingsPerCode = 5))
        assertTrue(r.code("AAI-ST-301").size <= 5)
        assertTrue(r.notes.any { it.contains("5") })
    }

    @Test fun `a failing analyzer is isolated`() {
        // a snapshot whose zone is fine but with a flow whose graph has a dangling edge must not crash the engine
        val bad = graphFlow("bad") { t -> link(t, "nowhere") }
        val r = analyze(snap(listOf(bad, flow("ok", steps = arrayOf(step(CLICK, "x"))))))
        assertTrue(r.flowSummaries.containsKey("ok"))
    }

    @Test fun `preflight only returns serious findings about the candidate`() {
        val a = flow("a", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", enabled = true, steps = arrayOf(step(LAUNCH_APP, "com.o")))
        val b = flow("b", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", enabled = false, steps = arrayOf(step(LAUNCH_APP, "com.p")))
        val review = AaiPreflight.review(b, snap(listOf(a, b)))
        assertTrue(review.isNotEmpty())
        assertTrue(review.all { it.involves("b") && it.severity >= AaiSeverity.MEDIUM })
    }

    @Test fun `preflight of a harmless flow is empty`() {
        val b = flow("b", enabled = false, steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(WAIT, "2000"), step(CLICK, "Pay")), timeout = 600_000)
        assertTrue(AaiPreflight.review(b, snap(listOf(b))).isEmpty())
    }

    @Test fun `markdown report lists findings and the map`() {
        val flows = listOf(flow("a", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", steps = arrayOf(step(CLICK, "x"))), flow("b", trigger = TriggerType.TEXT_DETECTED, value = "Checkout", steps = arrayOf(step(CLICK, "y"))))
        val md = AaiReportText.markdown(analyze(snap(flows)), java.time.ZoneId.of("UTC"), true)
        assertTrue(md.contains("AAI-CF-101")); assertTrue(md.contains("mermaid"))
    }

    @Test fun `a large automation set analyses quickly`() {
        val flows = (1..150).map { flow("f$it", trigger = if (it % 2 == 0) TriggerType.TEXT_DETECTED else TriggerType.MANUAL, value = "word${it % 10}", steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(WAIT, "500"), step(CLICK, "b$it"))) }
        val sch = (1..80).map { sched(id = "s$it", flow = "f$it", h = it % 24, m = (it * 7) % 60) }
        val rls = (1..40).map { rule("r$it", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, "t$it")), apps = setOf("com.shop"), flow = "f$it") }
        val t0 = System.currentTimeMillis()
        val r = analyze(snap(flows, sch, rls))
        assertTrue("took ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 8000)
        assertEquals(150, r.stats.flows)
    }
}

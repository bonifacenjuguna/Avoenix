package com.avoenix.app.aai

import com.avoenix.app.core.ActionType.*
import com.avoenix.app.core.TriggerType
import org.junit.Assert.*
import org.junit.Test

class AaiStructureTest {
    @Test fun `taking a screenshot straight after a launch is flagged`() {
        val w = flow("f1", steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(SCREENSHOT)))
        assertTrue(analyze(snap(listOf(w))).has("AAI-ST-201"))
    }

    @Test fun `a wait between launch and screenshot is accepted`() {
        val w = flow("f1", steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(WAIT, "2000"), step(SCREENSHOT)))
        assertFalse(analyze(snap(listOf(w))).has("AAI-ST-201"))
    }

    @Test fun `a very short trigger word is flagged`() {
        val w = flow("f1", trigger = TriggerType.TEXT_DETECTED, value = "a", steps = arrayOf(step(CLICK, "x")))
        assertTrue(analyze(snap(listOf(w))).has("AAI-ST-101"))
    }

    @Test fun `a flow with no steps does nothing`() {
        assertTrue(analyze(snap(listOf(flow("f1", steps = arrayOf(step(WAIT, "1000")))))).has("AAI-ST-210"))
    }

    @Test fun `a timeout shorter than the fastest path can never finish`() {
        val w = flow("f1", timeout = 1000, steps = arrayOf(step(CLICK, "a"), step(CLICK, "b"), step(CLICK, "c"), step(CLICK, "d"), step(CLICK, "e")))
        val r = analyze(snap(listOf(w)))
        assertTrue(r.titles().any { it.startsWith("AAI-ST-11") })
    }

    @Test fun `a generous timeout is fine`() {
        val w = flow("f1", timeout = 600_000, steps = arrayOf(step(CLICK, "a"), step(CLICK, "b")))
        assertFalse(analyze(snap(listOf(w))).titles().any { it.startsWith("AAI-ST-11") })
    }

    @Test fun `clicking before any app is open has no anchor`() {
        val w = flow("f1", steps = arrayOf(step(CLICK, "Pay")))
        assertTrue(analyze(snap(listOf(w))).has("AAI-ST-301"))
    }

    @Test fun `launching first anchors the flow`() {
        val w = flow("f1", steps = arrayOf(step(LAUNCH_APP, "com.shop"), step(WAIT, "1000"), step(CLICK, "Pay")))
        assertFalse(analyze(snap(listOf(w))).has("AAI-ST-301"))
    }

    @Test fun `run history failures are reported as observed`() {
        val w = flow("f1", steps = arrayOf(step(CLICK, "x")))
        val runs = (1..5).map { com.avoenix.app.core.RunRecord(T0 - it * 1000L, "Flow f1", false, "Step 1 failed", "f1") }
        val r = analyze(snap(listOf(w)) { it.copy(flowRuns = runs) })
        assertTrue(r.code("AAI-ST-501").single().observed)
    }

    @Test fun `an unsupported target app is a dependency problem not a structure one`() {
        val w = flow("f1", pkg = "com.gone", steps = arrayOf(step(CLICK, "x")))
        val r = analyze(snap(listOf(w), apps = setOf("com.shop")))
        assertTrue(r.has("AAI-DP-003"))
    }
}

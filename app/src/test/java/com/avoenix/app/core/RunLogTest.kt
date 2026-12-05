package com.avoenix.app.core

import org.junit.Assert.*
import org.junit.Test

class RunLogTest {
    private val runs = listOf(
        RunRecord(2_000, "Pay Ann", false, "Step failed", "id1",
            listOf(StepResult("Click element: Send to ann@example.com", 1, 40), StepResult("Read text: price", 2, 5000))),
        RunRecord(1_000, "Morning", true, "Completed 3 steps", "id2")
    )

    @Test fun `json round trip keeps steps`() {
        val back = RunLog.parse(RunLog.toJson(runs))
        assertEquals(2, back.size); assertEquals("Pay Ann", back[0].workflowName); assertEquals(2, back[0].steps.size)
        assertEquals(StepResult("Read text: price", 2, 5000), back[0].steps[1]); assertTrue(back[1].steps.isEmpty()); assertTrue(back[1].success)
    }

    @Test fun `history is capped`() = assertEquals(RunLog.KEEP, RunLog.parse(RunLog.toJson(List(150) { RunRecord(it.toLong(), "f", true, "") })).size)

    @Test fun `bad text gives an empty history`() { assertTrue(RunLog.parse("nope").isEmpty()); assertTrue(RunLog.parse("").isEmpty()) }

    @Test fun `export is redacted`() {
        val text = RunLog.export(runs, anonymise = false) { "T$it" }
        assertFalse(text.contains("ann@example.com")); assertTrue(text.contains("Pay Ann")); assertTrue(text.contains("FAILED"))
    }

    @Test fun `anonymised export hides names and step targets`() {
        val text = RunLog.export(runs, anonymise = true) { "T$it" }
        assertFalse(text.contains("Pay Ann")); assertFalse(text.contains("Morning")); assertTrue(text.contains("Flow 1")); assertTrue(text.contains("Flow 2"))
        assertFalse("targets are dropped", text.contains("Send")); assertTrue(text.contains("Click element"))
    }

    @Test fun `result words`() { assertEquals("done", RunLog.resultWord(1)); assertEquals("FAILED", RunLog.resultWord(2)); assertEquals("skipped", RunLog.resultWord(3)) }
}

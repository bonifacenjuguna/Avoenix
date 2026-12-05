package com.avoenix.app.core

import org.junit.Assert.*
import org.junit.Test

class FlowSafetyTest {
    private fun wf(vararg steps: Step, trigger: TriggerType = TriggerType.MANUAL, maxRuns: Int = 1, guarded: Boolean = false, timeout: Long = 60_000) =
        Workflow("f", "Flow", steps = steps.toList(), trigger = trigger, maxRuns = maxRuns, guarded = guarded, timeoutMs = timeout)

    @Test fun `a plain manual flow looks plain`() {
        val n = FlowSafety.review(wf(Step(ActionType.WAIT, "500")))
        assertEquals(SafetyLevel.INFO, FlowSafety.worst(n)); assertTrue(n.any { it.text.contains("Nothing risky") })
    }

    @Test fun `taps on payment words are a warning`() {
        val n = FlowSafety.review(wf(Step(ActionType.CLICK, "Pay now"), Step(ActionType.CLICK, "Confirm purchase"), Step(ActionType.CLICK, "Next")))
        assertEquals(SafetyLevel.WARNING, FlowSafety.worst(n))
        val w = n.first { it.level == SafetyLevel.WARNING }
        assertTrue(w.text.contains("Pay now") && w.text.contains("Confirm purchase")); assertFalse(w.text.contains("Next"))
    }

    @Test fun `risky word matching ignores case`() =
        assertEquals(SafetyLevel.WARNING, FlowSafety.worst(FlowSafety.review(wf(Step(ActionType.CLICK, "DELETE ACCOUNT")))))

    @Test fun `starting by itself with no limit is flagged`() {
        val n = FlowSafety.review(wf(Step(ActionType.WAIT, "1"), trigger = TriggerType.WIFI_CONNECTED, maxRuns = 0))
        assertEquals(SafetyLevel.CAUTION, FlowSafety.worst(n)); assertTrue(n.any { it.text.contains("starts by itself") }); assertTrue(n.any { it.text.contains("no limit") })
    }

    @Test fun `screenshots and screen reading are mentioned`() {
        val n = FlowSafety.review(wf(Step(ActionType.SCREENSHOT), Step(ActionType.READ_OCR, "x")))
        assertTrue(n.any { it.text.contains("screenshots") }); assertTrue(n.any { it.text.contains("reads text from the screen") })
    }

    @Test fun `apps it works in are listed`() {
        val n = FlowSafety.review(wf(Step(ActionType.LAUNCH_APP, "com.bank.app")))
        assertTrue(n.any { it.text.contains("com.bank.app") })
    }

    @Test fun `places and long runs and protection are mentioned`() {
        val n = FlowSafety.review(wf(Step(ActionType.WAIT, "1"), trigger = TriggerType.LOCATION_ARRIVE, guarded = true, timeout = 30 * 60_000L))
        assertTrue(n.any { it.text.contains("place") }); assertTrue(n.any { it.text.contains("30 minutes") }); assertTrue(n.any { it.text.contains("Protected") })
    }

    @Test fun `most serious first`() {
        val n = FlowSafety.review(wf(Step(ActionType.CLICK, "Send money"), Step(ActionType.SCREENSHOT)))
        assertEquals(n.map { it.level.ordinal }.sortedDescending(), n.map { it.level.ordinal })
    }

    @Test fun `an empty flow says so`() = assertTrue(FlowSafety.review(wf()).any { it.text.contains("no steps") })
}

package com.avoenix.app.aai

import com.avoenix.app.core.ActionType.*
import com.avoenix.app.core.ConditionType.*
import com.avoenix.app.core.Step
import com.avoenix.app.core.TriggerType
import com.avoenix.app.notifrules.*
import com.avoenix.app.schedule.ScheduleType
import com.avoenix.app.schedule.sched
import org.junit.Assert.*
import org.junit.Test

class AaiLogicTest {

    // ------------------------------------------------------------------ flows

    @Test fun `a check that contradicts an earlier check makes its branch dead`() {
        val f = graphFlow("f1", "Checker") { t ->
            val c1 = cond(ELEMENT_EXISTS, "Save"); val c2 = cond(ELEMENT_MISSING, "Save")
            val a = act(CLICK, "A"); val b = act(CLICK, "B")
            link(t, c1); link(c1, c2, 0); link(c2, a, 0); link(c2, b, 1)
        }
        val r = analyze(snap(listOf(f)))
        val hit = r.code("AAI-LG-101").single()
        assertEquals(AaiSeverity.MEDIUM, hit.severity)
        assertEquals(AaiConfidence.LIKELY, hit.confidence)
        assertTrue(hit.title.contains("contradict"))
        assertTrue(hit.evidence.any { it.contains("Click \"A\"") })
    }

    @Test fun `a step that changes the screen in between clears what was learned`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(ELEMENT_EXISTS, "Save"); val c2 = cond(ELEMENT_MISSING, "Save")
            val click = act(CLICK, "Next"); val a = act(CLICK, "A"); val b = act(CLICK, "B")
            link(t, c1); link(c1, click, 0); link(click, c2); link(c2, a, 0); link(c2, b, 1)
        }
        assertFalse(analyze(snap(listOf(f))).has("AAI-LG-101"))
    }

    @Test fun `a screenshot does not change the screen so facts survive it`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(ELEMENT_EXISTS, "Save"); val shot = act(SCREENSHOT); val c2 = cond(ELEMENT_EXISTS, "Save")
            val a = act(CLICK, "A"); val b = act(CLICK, "B")
            link(t, c1); link(c1, shot, 0); link(shot, c2); link(c2, a, 0); link(c2, b, 1)
        }
        val hit = analyze(snap(listOf(f))).code("AAI-LG-101").single()
        assertTrue(hit.title.contains("repeats"))
    }

    @Test fun `text equals implies the element exists`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(TEXT_EQUALS, "Done"); val c2 = cond(ELEMENT_MISSING, "Done"); val a = act(CLICK, "A")
            link(t, c1); link(c1, c2, 0); link(c2, a, 0)
        }
        assertTrue(analyze(snap(listOf(f))).has("AAI-LG-101"))
    }

    @Test fun `a longer label that exists implies a shorter one exists`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(ELEMENT_EXISTS, "Save changes"); val c2 = cond(ELEMENT_EXISTS, "Save"); val a = act(CLICK, "Save")
            link(t, c1); link(c1, c2, 0); link(c2, a, 0)
        }
        assertTrue(analyze(snap(listOf(f))).has("AAI-LG-101"))
    }

    @Test fun `view ids are not compared by containment`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(ELEMENT_EXISTS, "com.shop:id/save_all"); val c2 = cond(ELEMENT_EXISTS, "com.shop:id/save"); val a = act(CLICK, "x")
            link(t, c1); link(c1, c2, 0); link(c2, a, 0)
        }
        assertFalse(analyze(snap(listOf(f))).has("AAI-LG-101"))
    }

    @Test fun `app is active twice for different apps contradicts`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(APP_ACTIVE, "com.a"); val c2 = cond(APP_ACTIVE, "com.b"); val a = act(CLICK, "x")
            link(t, c1); link(c1, c2, 0); link(c2, a, 0)
        }
        assertTrue(analyze(snap(listOf(f), apps = setOf("com.shop", "com.a", "com.b"))).has("AAI-LG-101"))
    }

    @Test fun `a condition decided on only some paths is not reported`() {
        val f = graphFlow("f1") { t ->
            val c1 = cond(ELEMENT_EXISTS, "Save"); val c2 = cond(ELEMENT_EXISTS, "Save"); val a = act(CLICK, "A"); val b = act(CLICK, "B")
            // c2 is reached with Save known (from c1 yes) and unknown (from c1 no, which also leads to c2)
            link(t, c1); link(c1, c2, 0); link(c1, c2, 1); link(c2, a, 0); link(c2, b, 1)
        }
        assertFalse(analyze(snap(listOf(f))).has("AAI-LG-101"))
    }

    @Test fun `both branches doing the same thing is a no-op condition`() {
        val f = graphFlow("f1") { t ->
            val c = cond(ELEMENT_EXISTS, "Ad"); val a = act(CLICK, "Continue")
            link(t, c); link(c, a, 0); link(c, a, 1)
        }
        assertEquals(AaiSeverity.LOW, analyze(snap(listOf(f))).code("AAI-LG-104").single().severity)
    }

    @Test fun `branches with identical steps are also a no-op`() {
        val f = graphFlow("f1") { t ->
            val c = cond(ELEMENT_EXISTS, "Ad"); val a = act(CLICK, "Continue"); val b = act(CLICK, "Continue")
            link(t, c); link(c, a, 0); link(c, b, 1)
        }
        assertTrue(analyze(snap(listOf(f))).has("AAI-LG-104"))
    }

    @Test fun `branches with different steps are fine`() {
        val f = graphFlow("f1") { t ->
            val c = cond(ELEMENT_EXISTS, "Ad"); val a = act(CLICK, "Skip"); val b = act(CLICK, "Continue")
            link(t, c); link(c, a, 0); link(c, b, 1)
        }
        val r = analyze(snap(listOf(f)))
        assertFalse(r.has("AAI-LG-104")); assertFalse(r.has("AAI-LG-101"))
    }

    @Test fun `legacy guarded steps are analysed too`() {
        val w = flow("f1", steps = arrayOf(
            Step(CLICK, "Go", guard = com.avoenix.app.core.Condition(ELEMENT_EXISTS, "Go")),
            Step(CLICK, "Later", guard = com.avoenix.app.core.Condition(ELEMENT_MISSING, "Go"))
        ))
        // the second guard is reached after a click, so nothing is claimed
        assertFalse(analyze(snap(listOf(w))).has("AAI-LG-101"))
    }

    @Test fun `a huge flow is skipped with a note instead of being guessed at`() {
        val f = graphFlow("big") { t ->
            var prev = t
            repeat(14) { i ->
                val c = cond(ELEMENT_EXISTS, "x$i"); val a = act(CLICK, "a$i"); val m = act(WAIT, "10")
                link(prev, c); link(c, a, 0); link(c, m, 1); link(a, m); prev = m
            }
        }
        val r = AaiEngine.analyze(snap(listOf(f)), AaiOptions(maxPathsPerFlow = 100))
        assertTrue(r.notes.any { it.contains("too many paths") })
    }

    // ------------------------------------------------------------------ notification rules

    private fun never(vararg c: MatchCondition, combine: Combine = Combine.ALL) = analyze(snap(listOf(flow("f1", steps = arrayOf(step(CLICK, "x")))), rules = listOf(rule("r1", conds = c.toList(), combine = combine)))).code("AAI-LG-201")

    @Test fun `two different exact titles can never both hold`() {
        val hit = never(cond(MatchField.TITLE, MatchOp.EQUALS, "Bank"), cond(MatchField.TITLE, MatchOp.EQUALS, "Mail")).single()
        assertEquals(AaiSeverity.HIGH, hit.severity)
        assertEquals(AaiConfidence.CERTAIN, hit.confidence)
        assertTrue(hit.evidence.first().contains("Bank") && hit.evidence.first().contains("Mail"))
    }

    @Test fun `the same words on different fields are fine`() = assertTrue(never(cond(MatchField.TITLE, MatchOp.EQUALS, "Bank"), cond(MatchField.TEXT, MatchOp.EQUALS, "Mail")).isEmpty())

    @Test fun `either field can satisfy both conditions`() = assertTrue(never(cond(MatchField.EITHER, MatchOp.EQUALS, "Bank"), cond(MatchField.EITHER, MatchOp.EQUALS, "Mail")).isEmpty())

    @Test fun `two different prefixes cannot both hold`() = assertEquals(1, never(cond(MatchField.TEXT, MatchOp.STARTS_WITH, "abc"), cond(MatchField.TEXT, MatchOp.STARTS_WITH, "xyz")).size)

    @Test fun `a longer prefix is compatible with a shorter one`() = assertTrue(never(cond(MatchField.TEXT, MatchOp.STARTS_WITH, "inv"), cond(MatchField.TEXT, MatchOp.STARTS_WITH, "invoice")).isEmpty())

    @Test fun `exactly one text cannot also contain something it lacks`() = assertEquals(1, never(cond(MatchField.TEXT, MatchOp.EQUALS, "abc"), cond(MatchField.TEXT, MatchOp.CONTAINS, "xyz")).size)

    @Test fun `exactly one text can contain part of itself`() = assertTrue(never(cond(MatchField.TEXT, MatchOp.EQUALS, "invoice due"), cond(MatchField.TEXT, MatchOp.CONTAINS, "due")).isEmpty())

    @Test fun `case is ignored when proving a clash`() = assertTrue(never(cond(MatchField.TEXT, MatchOp.EQUALS, "Bank"), cond(MatchField.TEXT, MatchOp.EQUALS, "bank")).isEmpty())

    @Test fun `all of several exact words in one condition is impossible`() =
        assertEquals(1, never(cond(MatchField.TEXT, MatchOp.EQUALS, "a", "b", mode = TermsMode.ALL)).size)

    @Test fun `any of several exact words is fine`() = assertTrue(never(cond(MatchField.TEXT, MatchOp.EQUALS, "a", "b", mode = TermsMode.ANY)).isEmpty())

    @Test fun `or combination survives one impossible pair`() =
        assertTrue(never(cond(MatchField.TITLE, MatchOp.EQUALS, "Bank"), cond(MatchField.TITLE, MatchOp.EQUALS, "Mail"), combine = Combine.ANY).isEmpty())

    @Test fun `a condition with no words never matches under and`() = assertEquals(1, never(cond(MatchField.TEXT, MatchOp.CONTAINS, "")).size)

    @Test fun `a blank condition under or is only ignored`() {
        val r = analyze(snap(listOf(flow("f1", steps = arrayOf(step(CLICK, "x")))), rules = listOf(rule("r1", conds = listOf(cond(MatchField.TEXT, MatchOp.CONTAINS, ""), cond(MatchField.TEXT, MatchOp.CONTAINS, "bill")), combine = Combine.ANY))))
        assertFalse(r.has("AAI-LG-201")); assertTrue(r.has("AAI-LG-202"))
    }

    @Test fun `an inactive impossible rule is still reported but only as low`() {
        val r = analyze(snap(listOf(flow("f1", steps = arrayOf(step(CLICK, "x")))), rules = listOf(rule("r1", enabled = false, conds = listOf(cond(MatchField.TITLE, MatchOp.EQUALS, "A"), cond(MatchField.TITLE, MatchOp.EQUALS, "B"))))))
        assertEquals(AaiSeverity.LOW, r.code("AAI-LG-201").single().severity)
    }

    // ------------------------------------------------------------------ schedules

    @Test fun `a schedule that no longer passes the editor's checks is flagged`() {
        val f = flow("f1", steps = arrayOf(step(CLICK, "x")))
        val r = analyze(snap(listOf(f), schedules = listOf(sched(ScheduleType.ONCE, start = "2026-11-01"))))
        assertTrue(r.has("AAI-LG-301"))
    }

    @Test fun `a healthy schedule is not flagged`() {
        val f = flow("f1", steps = arrayOf(step(CLICK, "x")))
        assertFalse(analyze(snap(listOf(f), schedules = listOf(sched(start = "2026-11-01")))).has("AAI-LG-301"))
    }
}

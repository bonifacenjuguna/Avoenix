package com.avoenix.app.core

import org.junit.Assert.*
import org.junit.Test

class FlowHistoryTest {
    private fun wf(name: String = "A", steps: Int = 1) = Workflow("id1", name, steps = List(steps) { Step(ActionType.WAIT, "100") })

    @Test fun `newest first and capped`() {
        var h: Map<String, List<FlowVersion>> = emptyMap()
        for (i in 1..15) h = FlowHistory.push(h, "id1", """{"v":$i}""", i.toLong())
        val l = h.getValue("id1")
        assertEquals(FlowHistory.KEEP_PER_FLOW, l.size); assertEquals("""{"v":15}""", l.first().json); assertEquals("""{"v":6}""", l.last().json)
    }

    @Test fun `an identical newest version is not repeated`() {
        val h1 = FlowHistory.push(emptyMap(), "x", "same", 1)
        assertEquals(1, FlowHistory.push(h1, "x", "same", 2).getValue("x").size)
    }

    @Test fun `json round trip`() {
        val h = FlowHistory.push(FlowHistory.push(emptyMap(), "a", "one", 5), "b", """{"k":"two"}""", 6)
        val back = FlowHistory.parse(FlowHistory.toJson(h))
        assertEquals("one", back.getValue("a").single().json); assertEquals(6L, back.getValue("b").single().time)
        assertTrue(FlowHistory.parse("not json").isEmpty())
    }

    @Test fun `total size is kept under the limit by dropping the oldest`() {
        var h: Map<String, List<FlowVersion>> = emptyMap()
        val big = "x".repeat(100_000)
        for (i in 1..8) h = FlowHistory.push(h, "f$i", big + i, i.toLong())
        val total = h.values.sumOf { l -> l.sumOf { it.json.length } }
        assertTrue(total <= FlowHistory.MAX_TOTAL_CHARS); assertTrue("the newest survives", h.containsKey("f8")); assertFalse("the oldest went first", h.containsKey("f1"))
    }

    @Test fun `removing a flow removes its history`() =
        assertTrue(FlowHistory.remove(FlowHistory.push(emptyMap(), "a", "x", 1), "a").isEmpty())

    @Test fun `switching on, starring and dates are not a change of content`() {
        val a = wf()
        assertEquals(FlowHistory.contentKey(a), FlowHistory.contentKey(a.copy(enabled = true, favorite = true, createdAt = 5, modifiedAt = 9)))
        assertNotEquals(FlowHistory.contentKey(a), FlowHistory.contentKey(a.copy(name = "B")))
        assertNotEquals(FlowHistory.contentKey(a), FlowHistory.contentKey(a.copy(guarded = true)))
    }

    @Test fun `describing what changed`() {
        assertEquals("Renamed", FlowHistory.describeChange(wf("A"), wf("B")))
        assertEquals("2 steps added", FlowHistory.describeChange(wf(steps = 1), wf(steps = 3)))
        assertEquals("1 step removed", FlowHistory.describeChange(wf(steps = 2), wf(steps = 1)))
        assertEquals("Trigger changed", FlowHistory.describeChange(wf(), wf().copy(trigger = TriggerType.CHARGING_STARTED)))
        assertEquals("Edited", FlowHistory.describeChange(wf(), wf()))
    }
}

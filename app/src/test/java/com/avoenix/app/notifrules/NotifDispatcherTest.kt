package com.avoenix.app.notifrules

import com.avoenix.app.schedule.ExecOutcome
import com.avoenix.app.schedule.FlowFacts
import com.avoenix.app.schedule.Preflight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NotifDispatcherTest {
    private fun world(vararg rules: NotifRule, flows: Map<String, FlowFacts>? = null): Pair<FakeNotifPorts, NotifDispatcher> {
        val p = if (flows != null) FakeNotifPorts(rules.toList(), flows) else FakeNotifPorts(rules.toList())
        return p to NotifDispatcher(p)
    }
    private fun NotifDispatcher.post(e: NotifEvent) = runBlocking { onPosted(e) }
    private fun last(p: FakeNotifPorts) = p.records.last()

    @Test fun `a match runs the flow and records success`() {
        val (p, d) = world(rule()); d.post(event())
        assertEquals(1, p.executions.size); assertEquals(TriggerResult.SUCCESS, p.records[0].result); assertEquals(p.clock, p.store.getValue("r1").lastFiredAt)
    }
    @Test fun `apps that were not approved are ignored, not even recorded`() { val (p, d) = world(rule()); d.post(event(pkg = "com.evil")); assertTrue(p.executions.isEmpty() && p.records.isEmpty()) }
    @Test fun `Avoenix's own notifications are always ignored`() { val (p, d) = world(rule()); d.post(event(pkg = "com.avoenix.app")); assertTrue(p.executions.isEmpty() && p.records.isEmpty()) }
    @Test fun `with the engine off nothing is processed`() { val (p, d) = world(rule()); p.engine = false; d.post(event()); assertTrue(p.executions.isEmpty() && p.records.isEmpty()) }

    @Test fun `group summaries and ongoing notifications are skipped unless the rule includes ongoing`() {
        val (p, d) = world(rule()); d.post(event(summary = true)); d.post(event(ongoing = true, key = "k2", id = 2)); assertTrue(p.executions.isEmpty())
        val (p2, d2) = world(rule(ongoing = true)); d2.post(event(ongoing = true)); assertEquals(1, p2.executions.size)
    }

    @Test fun `a notification that matches nothing leaves no trace`() { val (p, d) = world(rule()); d.post(event(title = "Hi", text = "there")); assertTrue(p.executions.isEmpty() && p.records.isEmpty()) }

    @Test fun `an identical repost is ignored for two minutes, then counts again`() {
        val (p, d) = world(rule(cool = 5)); d.post(event()); p.clock += 10 * MS; d.post(event()); assertEquals(1, p.executions.size)
        p.clock += 3 * 60 * MS; d.post(event()); assertEquals(2, p.executions.size)
    }

    @Test fun `cooldown holds back repeats, then lets the next one through`() {
        val (p, d) = world(rule(cool = 60)); d.post(event()); p.clock += 20 * MS; d.post(event(id = 2, key = "k2"))
        assertEquals(1, p.executions.size); assertEquals(TriggerResult.SUPPRESSED, last(p).result); assertTrue(last(p).detail.contains("Cooldown"))
        p.clock += 100 * MS; d.post(event(id = 3, key = "k3")); assertEquals(2, p.executions.size)
    }

    @Test fun `the hourly limit caps how often a rule fires`() {
        val (p, d) = world(rule(cool = 5, max = 3))
        for (i in 0 until 8) { p.clock += 240 * MS; d.post(event(id = 100 + i, key = "k$i")) }
        assertEquals(3, p.executions.size); assertNull(p.store.getValue("r1").pausedReason)
    }

    @Test fun `a global rate limit stops a flood across rules`() {
        val (p, d) = world(rule(id = "a", conds = listOf(cond(terms = arrayOf("x"))), flow = null, cool = 5))
        for (i in 0 until 30) { d.post(event(title = "x", text = "x", id = i, key = "k$i")); p.clock += 1000 }
        assertTrue(p.records.count { it.result == TriggerResult.RECORDED } <= NotifDispatcher.GLOBAL_MAX_PER_MINUTE + 1)
    }

    @Test fun `fifty notifications in a second start the flow once and do not flood the history`() {
        val (p, d) = world(rule(cool = 60))
        for (i in 0 until 50) { d.post(event(id = i, key = "k$i")); p.clock += 20 }
        assertEquals(1, p.executions.size); assertTrue(p.records.count { it.result == TriggerResult.SUPPRESSED } <= 2)
    }

    @Test fun `a second flow is not started while one triggered flow is running`() {
        val (p, d) = world(rule(id = "a", conds = listOf(cond(terms = arrayOf("invoice"))), flow = "f1", cool = 5), rule(id = "b", conds = listOf(cond(terms = arrayOf("receipt"))), flow = "f2", cool = 5))
        p.hook = { d.onPosted(event(title = "Receipt", text = "receipt", id = 9, key = "k9")) }     // a real second event, arriving mid-run
        d.post(event()); assertEquals(1, p.executions.size); assertTrue(p.records.any { it.detail.contains("still running") })
    }

    @Test fun `loop prevention ignores the flow's own side effects for 30 seconds after it ends`() {
        val (p, d) = world(rule(cool = 5)); d.post(event()); p.clock += 10 * MS; d.post(event(id = 2, key = "k2"))
        assertEquals(1, p.executions.size); assertTrue(last(p).detail.contains("Quiet"))
        p.clock += 40 * MS; d.post(event(id = 3, key = "k3")); assertEquals(2, p.executions.size)
    }

    @Test fun `another rule that runs the same flow is quiet too`() {
        val (p, d) = world(rule(id = "a", flow = "f1", cool = 5), rule(id = "b", conds = listOf(cond(terms = arrayOf("receipt"))), flow = "f1", cool = 5))
        d.post(event()); p.clock += 5 * MS; d.post(event(title = "Receipt", text = "receipt", id = 5, key = "k5")); assertEquals(1, p.executions.size)
    }

    @Test fun `a rule firing in a sustained stream is paused and the user is told`() {
        val (p, d) = world(rule(cool = 5, max = 200))
        for (i in 0 until 14) { p.clock += 61 * MS; d.post(event(id = 200 + i, key = "b$i")) }
        assertEquals(NotifDispatcher.BREAKER_COUNT, p.executions.size); assertNotNull(p.store.getValue("r1").pausedReason); assertEquals(listOf("r1"), p.pausedNotes)
        val n = p.executions.size; p.clock += 61 * MS; d.post(event(id = 999, key = "z")); assertEquals(n, p.executions.size)
    }

    @Test fun `ordinary busy use does not trip the breaker`() {
        val (p, d) = world(rule(cool = 60)); for (i in 0 until 7) { p.clock += 61 * MS; d.post(event(id = 300 + i, key = "n$i")) }
        assertEquals(7, p.executions.size); assertNull(p.store.getValue("r1").pausedReason)
        val (p2, d2) = world(rule(cool = 60)); for (i in 0 until 10) { p2.clock += 150 * MS; d2.post(event(id = 400 + i, key = "m$i")) }
        assertEquals(10, p2.executions.size); assertNull(p2.store.getValue("r1").pausedReason)
    }

    @Test fun `a slow loop is caught`() {
        val (p, d) = world(rule(cool = 5, max = 200)); for (i in 0 until 12) { p.clock += 70 * MS; d.post(event(id = 500 + i, key = "s$i")) }
        assertNotNull(p.store.getValue("r1").pausedReason); assertTrue(p.executions.size <= NotifDispatcher.BREAKER_COUNT)
    }

    @Test fun `a rule pointing at a deleted flow is paused with a clear reason`() {
        val (p, d) = world(rule(flow = "gone")); d.post(event())
        assertTrue(p.executions.isEmpty()); assertNotNull(p.store.getValue("r1").pausedReason); assertEquals(TriggerResult.FAILED, p.records[0].result); assertEquals(listOf("r1"), p.pausedNotes)
    }

    @Test fun `a missing permission is reported and nothing runs`() {
        val (p, d) = world(rule()); p.pre = Preflight.Fail("The Accessibility Engine is off.", false); d.post(event())
        assertTrue(p.executions.isEmpty()); assertEquals(TriggerResult.FAILED, p.records[0].result); assertTrue(p.records[0].detail.contains("Accessibility"))
    }

    @Test fun `a failed flow is recorded as failed`() { val (p, d) = world(rule()); p.results.addLast(ExecOutcome(true, false, "step 2 failed")); d.post(event()); assertEquals(TriggerResult.FAILED, p.records[0].result); assertEquals("step 2 failed", p.records[0].detail) }

    @Test fun `a screen flow on a locked phone is skipped with a reason`() {
        val (p, d) = world(rule(), flows = mapOf("f1" to FlowFacts("f1", "Flow 1", true))); p.screen = false; d.post(event())
        assertTrue(p.executions.isEmpty()); assertEquals(TriggerResult.SKIPPED, p.records[0].result)
    }

    @Test fun `waiting for unlock runs the flow once the phone is unlocked`() {
        val (p, d) = world(rule(wait = 5), flows = mapOf("f1" to FlowFacts("f1", "Flow 1", true))); p.screen = false; d.post(event())
        assertEquals(TriggerResult.WAITING, p.records[0].result); assertTrue(p.executions.isEmpty()); assertEquals(1, d.pendingCount())
        p.clock += 2 * 60 * MS; p.screen = true; runBlocking { d.onUnlocked() }
        assertEquals(1, p.executions.size); assertEquals(TriggerResult.SUCCESS, last(p).result); assertEquals(0, d.pendingCount())
    }

    @Test fun `a trigger that waited too long expires instead of running late`() {
        val (p, d) = world(rule(wait = 5), flows = mapOf("f1" to FlowFacts("f1", "Flow 1", true))); p.screen = false; d.post(event())
        p.clock += 6 * 60 * MS; d.sweep(); p.screen = true; runBlocking { d.onUnlocked() }
        assertTrue(p.executions.isEmpty()); assertEquals(TriggerResult.SKIPPED, last(p).result); assertTrue(last(p).detail.contains("Expired"))
    }

    @Test fun `the highest priority rule handles it unless it lets lower ones run too`() {
        val (p, d) = world(rule(id = "lo", pri = 4, flow = "f2", cool = 5), rule(id = "hi", pri = 1, flow = "f1", cool = 5)); d.post(event()); assertEquals(listOf("f1"), p.executions.map { it.second })
        val (p2, d2) = world(rule(id = "lo", pri = 4, flow = "f2", cool = 5), rule(id = "hi", pri = 1, flow = "f1", cool = 5, lower = true)); d2.post(event()); assertEquals(listOf("f1", "f2"), p2.executions.map { it.second })
    }

    @Test fun `a rule without a flow only records the match`() { val (p, d) = world(rule(flow = null)); d.post(event()); assertTrue(p.executions.isEmpty()); assertEquals(TriggerResult.RECORDED, p.records[0].result) }

    @Test fun `dismiss only when configured, only if clearable, only after success`() {
        val (p, d) = world(rule(dismiss = true)); d.post(event()); assertEquals(listOf("k1"), p.dismissed)
        val (p2, d2) = world(rule(dismiss = true)); d2.post(event(clearable = false)); assertTrue(p2.dismissed.isEmpty())
        val (p3, d3) = world(rule(dismiss = true)); p3.results.addLast(ExecOutcome(true, false, "x")); d3.post(event()); assertTrue(p3.dismissed.isEmpty())
        val (p4, d4) = world(rule()); d4.post(event()); assertTrue(p4.dismissed.isEmpty())
    }

    @Test fun `after an app restart the stored cooldown still holds`() {
        val (p, d) = world(rule(cool = 600)); d.post(event())
        val stored = NotifRule.fromJson(p.store.getValue("r1").toJson())                    // what was persisted
        val p2 = FakeNotifPorts(listOf(stored), clock = p.clock + 60 * MS); NotifDispatcher(p2).post(event(id = 7, key = "k7"))
        assertTrue(p2.executions.isEmpty()); assertEquals(TriggerResult.SUPPRESSED, p2.records.last().result)
    }

    @Test fun `the history never contains notification text`() {
        val (p, d) = world(rule()); d.post(event(title = "SECRET-TITLE invoice", text = "SECRET-BODY 4242"))
        val blob = p.records.joinToString { it.toJson().toString() }
        assertFalse(blob.contains("SECRET")); assertFalse(blob.contains("4242")); assertEquals(1, p.records.size)
    }

    @Test fun `switching the engine off clears what is held in memory`() {
        val (p, d) = world(rule(wait = 5), flows = mapOf("f1" to FlowFacts("f1", "Flow 1", true))); p.screen = false; d.post(event()); assertEquals(1, d.pendingCount())
        d.reset(); assertEquals(0, d.pendingCount())
    }
}

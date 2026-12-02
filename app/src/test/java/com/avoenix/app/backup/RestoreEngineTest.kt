package com.avoenix.app.backup

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** In-memory stand-in for the app's storage, with switches to simulate failures. */
private class FakePrefs(initial: Map<String, Any?>) : PrefsPort {
    val data = HashMap(initial)
    var failCommit = false
    var throwOnCommit = false
    var dropWrites = false          // pretends to succeed but stores nothing: the read-back check must catch it
    var commits = 0
    override fun all(): Map<String, Any?> = HashMap(data)
    override fun commit(set: Map<String, Any>, remove: Set<String>): Boolean {
        commits++
        if (throwOnCommit) throw RuntimeException("disk full")
        if (failCommit) return false
        if (dropWrites && commits == 1) return true
        remove.forEach { data.remove(it) }; data.putAll(set); return true
    }
}

class RestoreEngineTest {
    private fun flows(vararg f: String) = JSONArray(f.map { JSONObject(it) }).toString()
    private fun parsed(flows: List<String>, settings: Map<String, Any> = emptyMap()) =
        AvxCodec.read(AvxCodec.build(BackupContent(BackupKind.FULL, flows, settings), "0.0.1", 1))
    private fun engine(p: FakePrefs, ids: List<String> = listOf("new-1", "new-2", "new-3")): RestoreEngine {
        val it = ids.iterator()
        return RestoreEngine(p, validateFlow = { o -> if (o.optString("name") == "BROKEN") "broken" else null }, newId = { it.next() })
    }
    private fun storedIds(p: FakePrefs) = JSONArray(p.data["workflows"] as String).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
    private val recovery: (Map<String, Any?>) -> String = { "recovery-test.avx" }

    @Test fun `plan classifies new, identical and conflicting flows`() {
        val p = FakePrefs(mapOf("workflows" to flows(Fixtures.flow("same"), Fixtures.flow("clash", name = "Mine"))))
        val plan = engine(p).plan(parsed(listOf(Fixtures.flow("fresh"), Fixtures.flow("same"), Fixtures.flow("clash", name = "Theirs"))))
        val st = plan.flows.associate { it.parsed.id to it.status }
        assertEquals(FlowStatus.NEW, st["fresh"]); assertEquals(FlowStatus.IDENTICAL, st["same"]); assertEquals(FlowStatus.CONFLICT, st["clash"])
    }

    @Test fun `identical ignores the on-off state`() {
        val p = FakePrefs(mapOf("workflows" to flows(Fixtures.flow("x", enabled = true))))
        assertEquals(FlowStatus.IDENTICAL, engine(p).plan(parsed(listOf(Fixtures.flow("x", enabled = false)))).flows.single().status)
    }

    @Test fun `defaults never overwrite a conflict`() {
        val p = FakePrefs(mapOf("workflows" to flows(Fixtures.flow("clash", name = "Mine"))))
        val e = engine(p); val plan = e.plan(parsed(listOf(Fixtures.flow("clash", name = "Theirs"))))
        assertEquals(FlowAction.SKIP, e.defaults(plan).flowActions["clash"])
        val r = e.apply(plan, e.defaults(plan), recovery)
        assertEquals("Mine", JSONArray(p.data["workflows"] as String).getJSONObject(0).getString("name"))
        assertTrue(r.success)
    }

    @Test fun `skip, replace and copy do what they say`() {
        val p = FakePrefs(mapOf("workflows" to flows(Fixtures.flow("a", name = "Mine A"), Fixtures.flow("b", name = "Mine B"))))
        val e = engine(p)
        val plan = e.plan(parsed(listOf(Fixtures.flow("a", name = "Theirs A"), Fixtures.flow("b", name = "Theirs B"), Fixtures.flow("c"))))
        val r = e.apply(plan, RestoreOptions(mapOf("a" to FlowAction.REPLACE, "b" to FlowAction.COPY, "c" to FlowAction.IMPORT), emptySet(), AppsMode.SKIP, false), recovery)
        assertTrue(r.success); assertEquals(1, r.replaced); assertEquals(1, r.copied); assertEquals(1, r.imported)
        val arr = JSONArray(p.data["workflows"] as String)
        val byId = (0 until arr.length()).associate { arr.getJSONObject(it).getString("id") to arr.getJSONObject(it) }
        assertEquals("Theirs A", byId["a"]!!.getString("name")); assertEquals("Mine B", byId["b"]!!.getString("name"))
        assertEquals("Theirs B (imported)", byId["new-1"]!!.getString("name")); assertTrue(byId.containsKey("c"))
    }

    @Test fun `imported flows arrive switched off unless asked`() {
        val p = FakePrefs(emptyMap()); val e = engine(p)
        val plan = e.plan(parsed(listOf(Fixtures.flow("on", enabled = true))))
        e.apply(plan, e.defaults(plan), recovery)
        assertFalse(JSONArray(p.data["workflows"] as String).getJSONObject(0).getBoolean("enabled"))
        val p2 = FakePrefs(emptyMap())
        engine(p2).apply(plan, RestoreOptions(e.defaults(plan).flowActions, emptySet(), AppsMode.SKIP, keepEnabled = true), recovery)
        assertTrue(JSONArray(p2.data["workflows"] as String).getJSONObject(0).getBoolean("enabled"))
    }

    @Test fun `an invalid flow is reported and the rest still import`() {
        val p = FakePrefs(emptyMap()); val e = engine(p)
        val plan = e.plan(parsed(listOf(Fixtures.flow("ok"), Fixtures.flow("bad", name = "BROKEN"))))
        assertEquals(FlowStatus.INVALID, plan.flows.first { it.parsed.id == "bad" }.status)
        val r = e.apply(plan, e.defaults(plan), recovery)
        assertTrue(r.success); assertEquals(1, r.imported); assertEquals(emptyList<String>(), r.failed)
        assertEquals(listOf("ok"), storedIds(p))
    }

    @Test fun `settings replace a category and reset what the backup lacks`() {
        val p = FakePrefs(mapOf("ov_handle" to 60, "ov_radius" to 20, "rec_fps" to 60))
        val e = engine(p); val plan = e.plan(parsed(emptyList(), mapOf("ov_handle" to 48)))
        val r = e.apply(plan, RestoreOptions(emptyMap(), setOf(BackupCategory.OVERLAY), AppsMode.SKIP, false), recovery)
        assertTrue(r.success); assertEquals(48, p.data["ov_handle"]); assertFalse(p.data.containsKey("ov_radius")); assertEquals(60, p.data["rec_fps"])
    }

    @Test fun `apps merge adds only what is missing and keeps existing permissions`() {
        val p = FakePrefs(mapOf("apps" to setOf("com.a.a"), "appcap_com.a.a" to setOf("OBSERVE", "INTERACT")))
        val e = engine(p)
        val plan = e.plan(parsed(emptyList(), mapOf("apps" to setOf("com.a.a", "com.b.b"), "appcap_com.a.a" to setOf("OBSERVE"), "appcap_com.b.b" to setOf("CAPTURE"))))
        assertEquals(listOf("com.b.b"), plan.appsToAdd)
        e.apply(plan, RestoreOptions(emptyMap(), emptySet(), AppsMode.MERGE, false), recovery)
        assertEquals(setOf("com.a.a", "com.b.b"), (p.data["apps"] as Collection<*>).toSet())
        assertEquals(setOf("OBSERVE", "INTERACT"), (p.data["appcap_com.a.a"] as Collection<*>).toSet())
        assertEquals(setOf("CAPTURE"), (p.data["appcap_com.b.b"] as Collection<*>).toSet())
    }

    @Test fun `if the recovery point cannot be saved nothing changes`() {
        val p = FakePrefs(mapOf("ov_handle" to 60)); val e = engine(p)
        val plan = e.plan(parsed(emptyList(), mapOf("ov_handle" to 48)))
        val r = e.apply(plan, RestoreOptions(emptyMap(), setOf(BackupCategory.OVERLAY), AppsMode.SKIP, false), { throw java.io.IOException("no space") })
        assertFalse(r.success); assertEquals(60, p.data["ov_handle"]); assertEquals(0, p.commits)
    }

    @Test fun `a failed write leaves the data as it was`() {
        val p = FakePrefs(mapOf("ov_handle" to 60)); p.failCommit = true
        val e = engine(p); val plan = e.plan(parsed(listOf(Fixtures.flow("n")), mapOf("ov_handle" to 48)))
        val r = e.apply(plan, RestoreOptions(mapOf("n" to FlowAction.IMPORT), setOf(BackupCategory.OVERLAY), AppsMode.SKIP, false), recovery)
        assertFalse(r.success); assertEquals(60, p.data["ov_handle"]); assertFalse(p.data.containsKey("workflows"))
    }

    @Test fun `an interrupted write (exception) is reported and data is unchanged`() {
        val p = FakePrefs(mapOf("ov_handle" to 60)); p.throwOnCommit = true
        val e = engine(p); val plan = e.plan(parsed(emptyList(), mapOf("ov_handle" to 48)))
        val r = e.apply(plan, RestoreOptions(emptyMap(), setOf(BackupCategory.OVERLAY), AppsMode.SKIP, false), recovery)
        assertFalse(r.success); assertEquals(60, p.data["ov_handle"])
    }

    @Test fun `a write that did not really happen is caught by the read-back and rolled back`() {
        val p = FakePrefs(mapOf("ov_handle" to 60)); p.dropWrites = true
        val e = engine(p); val plan = e.plan(parsed(emptyList(), mapOf("ov_handle" to 48)))
        val r = e.apply(plan, RestoreOptions(emptyMap(), setOf(BackupCategory.OVERLAY), AppsMode.SKIP, false), recovery)
        assertFalse(r.success); assertEquals(60, p.data["ov_handle"])
    }

    @Test fun `damaged existing flows are never overwritten`() {
        val p = FakePrefs(mapOf("workflows" to "{this is not json"))
        val e = engine(p); val plan = e.plan(parsed(listOf(Fixtures.flow("n"))))
        val r = e.apply(plan, e.defaults(plan), recovery)
        assertFalse(r.success); assertEquals("{this is not json", p.data["workflows"]); assertEquals(0, p.commits)
    }

    @Test fun `recovery snapshot can be turned into a backup and read again`() {
        val snap = mapOf<String, Any?>("workflows" to flows(Fixtures.flow("a")), "ov_handle" to 52, "engine_OVERLAY" to true, "recent_search" to "secret")
        val content = BackupBuilder.fromPrefs(snap, BackupCategory.entries.toSet())
        val back = AvxCodec.read(AvxCodec.build(content, "0.0.1", 1))
        assertEquals(1, back.flows.size); assertEquals(52, back.settings["ov_handle"])
        assertFalse(back.settings.containsKey("engine_OVERLAY")); assertFalse(back.settings.containsKey("recent_search"))
    }

    @Test fun `exporting selected flows includes only those`() {
        val snap = mapOf<String, Any?>("workflows" to flows(Fixtures.flow("a"), Fixtures.flow("b"), Fixtures.flow("c")))
        val c = BackupBuilder.fromPrefs(snap, setOf(BackupCategory.FLOWS), setOf("a", "c"))
        assertEquals(2, c.flows.size); assertEquals(BackupKind.FLOWS, c.kind)
    }
}

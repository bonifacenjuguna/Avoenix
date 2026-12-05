package com.avoenix.app.notifrules

import com.avoenix.app.schedule.ExecOutcome
import com.avoenix.app.schedule.FlowFacts
import com.avoenix.app.schedule.Preflight

const val MS = 1000L

fun cond(field: MatchField = MatchField.EITHER, op: MatchOp = MatchOp.CONTAINS, vararg terms: String, mode: TermsMode = TermsMode.ANY, cs: Boolean = false) =
    MatchCondition(field, op, terms.toList(), mode, cs)

fun rule(
    id: String = "r1", conds: List<MatchCondition> = listOf(cond(terms = arrayOf("invoice"))), apps: Set<String> = emptySet(), flow: String? = "f1",
    cool: Int = 60, max: Int = 20, pri: Int = 3, ongoing: Boolean = false, lower: Boolean = false, wait: Int = 0, dismiss: Boolean = false,
    combine: Combine = Combine.ALL, enabled: Boolean = true
) = NotifRule(id, "Rule $id", enabled, pri, apps, conds, combine, flow, cool, max, ongoing, lower, wait, dismiss, createdAt = 0)

fun event(
    pkg: String = "com.chat", key: String = "k1", id: Int = 1, title: String? = "Invoice", text: String? = "Your invoice is ready",
    ongoing: Boolean = false, summary: Boolean = false, clearable: Boolean = true
) = NotifEvent(pkg, key, id, null, title, text, 0, ongoing, summary, clearable)

/** In-memory ports with a virtual clock: nothing waits for real time and no notification is ever faked on a device. */
class FakeNotifPorts(
    rules: List<NotifRule>,
    var flows: Map<String, FlowFacts> = mapOf("f1" to FlowFacts("f1", "Flow 1", false), "f2" to FlowFacts("f2", "Flow 2", false)),
    var approvedApps: Set<String> = setOf("com.chat", "com.mail"),
    var clock: Long = 1_000_000
) : NotifPorts {
    val store = LinkedHashMap<String, NotifRule>().also { m -> rules.forEach { m[it.id] = it } }
    var engine = true; var screen = true; var pre: Preflight = Preflight.Ok
    val results = ArrayDeque<ExecOutcome>()
    val executions = ArrayList<Pair<Long, String>>(); val records = ArrayList<TriggerRecord>(); val pausedNotes = ArrayList<String>(); val dismissed = ArrayList<String>()
    var hook: (suspend () -> Unit)? = null
    private var n = 0

    override fun now() = clock
    override val selfPackage = "com.avoenix.app"
    override fun engineOn() = engine
    override fun approved(pkg: String) = pkg in approvedApps
    override fun appLabel(pkg: String) = pkg
    override fun rules() = store.values.toList()
    override fun saveRule(r: NotifRule) { store[r.id] = r }
    override fun flow(id: String) = flows[id]
    override fun screenReady() = screen
    override suspend fun preflight(flowId: String) = pre
    override suspend fun execute(flowId: String): ExecOutcome {
        executions += clock to flowId
        hook?.let { h -> hook = null; h() }
        return results.removeFirstOrNull() ?: ExecOutcome(true, true, "ok")
    }
    override fun dismiss(key: String): Boolean { dismissed += key; return true }
    override fun record(r: TriggerRecord) { records += r }
    override fun notifyPaused(rule: NotifRule, reason: String) { pausedNotes += rule.id }
    override fun newId() = "rec-${n++}"
}

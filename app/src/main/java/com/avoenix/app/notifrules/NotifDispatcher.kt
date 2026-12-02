package com.avoenix.app.notifrules

import com.avoenix.app.schedule.ExecOutcome
import com.avoenix.app.schedule.FlowFacts
import com.avoenix.app.schedule.Preflight
import kotlinx.coroutines.CancellationException

/** The few things the dispatcher needs from the outside world. The Android implementation uses the real engine and services. */
interface NotifPorts {
    fun now(): Long
    val selfPackage: String
    /** The Notification Engine switch. Off means nothing is processed at all. */
    fun engineOn(): Boolean
    /** The app was explicitly approved for notifications (Supported Apps, capability "Notifications"). */
    fun approved(pkg: String): Boolean
    fun appLabel(pkg: String): String
    fun rules(): List<NotifRule>
    fun saveRule(r: NotifRule)
    fun flow(id: String): FlowFacts?
    /** The screen is on and the phone is unlocked. */
    fun screenReady(): Boolean
    suspend fun preflight(flowId: String): Preflight
    /** Runs the flow through the existing Automation Engine. */
    suspend fun execute(flowId: String): ExecOutcome
    /** Asks Android to dismiss the notification. False when Android refused or it is not clearable. */
    fun dismiss(key: String): Boolean
    fun record(r: TriggerRecord)
    fun notifyPaused(rule: NotifRule, reason: String)
    fun newId(): String
}

/**
 * Turns notifications into flow runs, safely. One notification goes through these gates, in order:
 *  1. Notification Engine on; not from Avoenix itself; not a group summary; the app is approved. Otherwise it is ignored
 *     (and not even recorded: apps the user did not approve are never processed).
 *  2. Rules that match are ordered by priority. A repeat of the same notification is ignored (duplicate detection).
 *  3. Per rule: cooldown, hourly limit, global rate limit, quiet window after a run (loop prevention), circuit breaker,
 *     and one-run-at-a-time. Anything refused is recorded as suppressed, with the reason.
 *  4. The flow must exist, the phone must be ready for it (or the rule waits for unlock), and the engine's own checks pass.
 *  5. The flow runs through the existing Automation Engine; the result is recorded. Only then may a notification be dismissed,
 *     and only if the rule was explicitly set to do so.
 * Notification text is read for matching and then dropped: it is never stored and never logged.
 */
class NotifDispatcher(private val p: NotifPorts) {

    companion object {
        const val DUPLICATE_WINDOW_MS = 2 * 60_000L
        /** After a rule's flow ends, notifications matching that rule (or any rule with the same flow) are ignored for this long. */
        const val QUIET_AFTER_RUN_MS = 30_000L
        const val BREAKER_COUNT = 8
        const val BREAKER_WINDOW_MS = 10 * 60_000L
        const val GLOBAL_MAX_PER_MINUTE = 10
        const val SUPPRESSED_RECORD_EVERY_MS = 60_000L
        private const val MAX_SEEN = 200
    }

    private class Pending(val ruleId: String, val key: String, val pkg: String, val clearable: Boolean, val expiresAt: Long)

    private val lock = Any()
    private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > MAX_SEEN }
    private val fires = HashMap<String, ArrayDeque<Long>>()
    private val globalFires = ArrayDeque<Long>()
    private val quietRule = HashMap<String, Long>()
    private val quietFlow = HashMap<String, Long>()
    private val lastSuppressedRecord = HashMap<String, Long>()
    private val suppressedSince = HashMap<String, Int>()
    private val pending = LinkedHashMap<String, Pending>()
    private var running = false

    fun isRunning() = synchronized(lock) { running }
    fun pendingCount() = synchronized(lock) { pending.size }

    /** Forgets everything in memory (used when the engine is switched off, so nothing lingers). */
    fun reset() = synchronized(lock) { seen.clear(); fires.clear(); globalFires.clear(); quietRule.clear(); quietFlow.clear(); lastSuppressedRecord.clear(); suppressedSince.clear(); pending.clear() }

    // ------------------------------------------------------------------ a notification arrived

    suspend fun onPosted(e: NotifEvent) {
        if (!p.engineOn()) return
        if (e.pkg == p.selfPackage || e.groupSummary) return
        if (!p.approved(e.pkg)) return
        val candidates = p.rules()
            .filter { it.isActive && (!e.ongoing || it.includeOngoing) && NotifMatcher.matches(it, e) }
            .sortedWith(compareBy({ it.priority }, { it.createdAt }))
        if (candidates.isEmpty()) return
        val now = p.now()
        if (isDuplicate(e, now)) return
        for (rule in candidates) {
            val owned = handleRule(rule, e, now)
            if (owned && !rule.alsoRunLower) break
        }
    }

    private fun fingerprint(e: NotifEvent): String = "${e.pkg}|${e.id}|${e.tag}|${(e.title ?: "").hashCode()}|${(e.text ?: "").hashCode()}"

    private fun isDuplicate(e: NotifEvent, now: Long): Boolean = synchronized(lock) {
        val k = fingerprint(e)
        val before = seen[k]
        seen[k] = now
        before != null && now - before < DUPLICATE_WINDOW_MS
    }

    /** Returns true when this rule took ownership of the notification (it matched, whatever happened next). */
    private suspend fun handleRule(rule: NotifRule, e: NotifEvent, now: Long): Boolean {
        val label = p.appLabel(e.pkg)
        val flowFacts = rule.workflowId?.let { p.flow(it) }
        val flowName = flowFacts?.name ?: if (rule.workflowId == null) "" else rule.workflowId

        // ---- gates. The check and the "a flow is running" reservation are ONE atomic step, so two notifications
        // arriving together cannot both start a flow.
        val refuse = synchronized(lock) { refusal(rule, now) ?: reserve(rule) }
        if (refuse != null) {
            if (refuse.pause != null) pauseRule(rule, refuse.pause, e.pkg, label, flowName)
            else suppressed(rule, e.pkg, label, flowName, refuse.reason, now)
            return true
        }

        // ---- record-only rule
        if (rule.workflowId == null) {
            stamp(rule, now)
            var detail = "Matched. No flow is set, so it was only recorded."
            if (rule.dismissOriginal && e.clearable && p.dismiss(e.key)) detail += " The notification was dismissed."
            record(rule, e.pkg, label, "", TriggerResult.RECORDED, detail)
            return true
        }

        // ---- the flow must exist
        if (flowFacts == null) {
            release()
            pauseRule(rule, "The flow this rule runs no longer exists.", e.pkg, label, flowName, failed = true)
            return true
        }

        // ---- flows that need the screen cannot run on a locked phone
        if (flowFacts.needsUi && !p.screenReady()) {
            release()
            if (rule.waitForUnlockMinutes > 0) {
                synchronized(lock) { pending[rule.id] = Pending(rule.id, e.key, e.pkg, e.clearable, now + rule.waitForUnlockMinutes * 60_000L) }
                record(rule, e.pkg, label, flowFacts.name, TriggerResult.WAITING, "The phone is locked. Waiting up to ${rule.waitForUnlockMinutes} min for it to be unlocked.")
            } else record(rule, e.pkg, label, flowFacts.name, TriggerResult.SKIPPED, "The phone is locked or the screen is off, and this flow needs the screen.")
            return true
        }

        runFlow(rule, flowFacts, e.pkg, label, e.key, e.clearable, now)
        return true
    }

    /** The reason a rule may not run right now, or null. Runs under the lock. */
    private class Refusal(val reason: String, val pause: String? = null)

    private fun refusal(rule: NotifRule, now: Long): Refusal? {
        val own = fires.getOrPut(rule.id) { ArrayDeque() }
        val last = maxOf(rule.lastFiredAt, own.lastOrNull() ?: 0L)
        if (last != 0L && now - last < rule.cooldownSeconds * 1000L) return Refusal("Cooldown: this rule fired less than ${rule.cooldownSeconds} s ago.")
        while (own.isNotEmpty() && now - own.first() > 3_600_000L) own.removeFirst()
        val recent = own.count { now - it <= BREAKER_WINDOW_MS }
        if (recent >= BREAKER_COUNT) return Refusal("Loop protection", pause = "Paused automatically: it fired $recent times in ${BREAKER_WINDOW_MS / 60_000} minutes, which looks like a loop. Check what the flow does, then switch the rule back on.")
        if (own.size >= rule.maxPerHour) return Refusal("Hourly limit: this rule already fired ${own.size} times in the last hour.")
        while (globalFires.isNotEmpty() && now - globalFires.first() > 60_000L) globalFires.removeFirst()
        if (globalFires.size >= GLOBAL_MAX_PER_MINUTE) return Refusal("Rate limit: too many flows were started in the last minute.")
        if ((quietRule[rule.id] ?: 0L) > now) return Refusal("Quiet window: a flow from this rule only just ended, so its own side effects are ignored.")
        rule.workflowId?.let { f -> if ((quietFlow[f] ?: 0L) > now) return Refusal("Quiet window: this flow only just ended, so its own side effects are ignored.") }
        if (rule.workflowId != null && running) return Refusal("Another triggered flow is still running.")
        return null
    }

    /** Reserves the single "a triggered flow is running" slot for a rule that has a flow. Returns null (nothing refused). */
    private fun reserve(rule: NotifRule): Refusal? { if (rule.workflowId != null) running = true; return null }

    private fun release() = synchronized(lock) { running = false }

    /** Marks that the rule fired, for cooldown, rate limits and loop detection. */
    private fun stamp(rule: NotifRule, now: Long) = synchronized(lock) {
        fires.getOrPut(rule.id) { ArrayDeque() }.addLast(now)
        globalFires.addLast(now)
        p.saveRule(p.rules().firstOrNull { it.id == rule.id }?.copy(lastFiredAt = now) ?: rule.copy(lastFiredAt = now))
    }

    private suspend fun runFlow(rule: NotifRule, flow: FlowFacts, pkg: String, label: String, key: String, clearable: Boolean, now: Long) {
        try {
            val pre = p.preflight(flow.id)
            if (pre is Preflight.Fail) {
                stamp(rule, now)                        // a refusal still counts, so a broken setup is not retried on every notification
                record(rule, pkg, label, flow.name, TriggerResult.FAILED, pre.reason)
                return
            }
            stamp(rule, now)
            val out = try { p.execute(flow.id) }
                catch (c: CancellationException) { throw c }
                catch (t: Exception) { ExecOutcome(false, false, "The flow could not be started.") }
            val end = p.now()
            synchronized(lock) {
                quietRule[rule.id] = end + QUIET_AFTER_RUN_MS
                quietFlow[flow.id] = end + QUIET_AFTER_RUN_MS
            }
            when {
                out.busy -> record(rule, pkg, label, flow.name, TriggerResult.SKIPPED, "Another flow was running, so this one was not started.")
                out.success -> {
                    var detail = out.detail
                    if (rule.dismissOriginal && clearable) detail += if (p.dismiss(key)) " The notification was dismissed." else " Android did not let the notification be dismissed."
                    record(rule, pkg, label, flow.name, TriggerResult.SUCCESS, detail)
                }
                else -> record(rule, pkg, label, flow.name, TriggerResult.FAILED, out.detail)
            }
        } finally {
            release()                                   // whatever happened, the slot is freed
        }
    }

    // ------------------------------------------------------------------ the phone was unlocked / time passed

    /** Runs the triggers that were waiting for the phone to be unlocked, if they have not expired. */
    suspend fun onUnlocked() {
        val now = p.now()
        val due = synchronized(lock) { val l = pending.values.toList(); pending.clear(); l }
        for (w in due) {
            val rule = p.rules().firstOrNull { it.id == w.ruleId } ?: continue
            val label = p.appLabel(w.pkg)
            val flow = rule.workflowId?.let { p.flow(it) }
            if (!rule.isActive || flow == null) continue
            if (now > w.expiresAt) { record(rule, w.pkg, label, flow.name, TriggerResult.SKIPPED, "Expired: the phone stayed locked for ${rule.waitForUnlockMinutes} min."); continue }
            val refuse = synchronized(lock) { refusal(rule, now) ?: reserve(rule) }
            if (refuse != null) { if (refuse.pause == null) suppressed(rule, w.pkg, label, flow.name, refuse.reason, now); continue }
            runFlow(rule, flow, w.pkg, label, w.key, w.clearable, now)
        }
    }

    /** Drops waiting triggers that ran out of time. Call now and then while something is waiting. */
    fun sweep() {
        val now = p.now()
        val expired = synchronized(lock) { val l = pending.values.filter { now > it.expiresAt }; l.forEach { pending.remove(it.ruleId) }; l }
        for (w in expired) {
            val rule = p.rules().firstOrNull { it.id == w.ruleId } ?: continue
            record(rule, w.pkg, p.appLabel(w.pkg), p.flowName(rule), TriggerResult.SKIPPED, "Expired: the phone stayed locked for ${rule.waitForUnlockMinutes} min.")
        }
    }

    // ------------------------------------------------------------------ bookkeeping

    private fun NotifPorts.flowName(rule: NotifRule) = rule.workflowId?.let { flow(it)?.name ?: it } ?: ""

    private fun pauseRule(rule: NotifRule, reason: String, pkg: String, label: String, flowName: String, failed: Boolean = false) {
        val paused = (p.rules().firstOrNull { it.id == rule.id } ?: rule).copy(pausedReason = reason)
        p.saveRule(paused)
        record(rule, pkg, label, flowName, if (failed) TriggerResult.FAILED else TriggerResult.SUPPRESSED, reason)
        p.notifyPaused(paused, reason)
    }

    /** Refusals can come in floods; one line per rule per minute is recorded, with a count of what was left out. */
    private fun suppressed(rule: NotifRule, pkg: String, label: String, flowName: String, reason: String, now: Long) {
        val more: Int
        synchronized(lock) {
            val last = lastSuppressedRecord[rule.id] ?: 0L
            if (now - last < SUPPRESSED_RECORD_EVERY_MS && last != 0L) { suppressedSince[rule.id] = (suppressedSince[rule.id] ?: 0) + 1; return }
            more = suppressedSince.remove(rule.id) ?: 0
            lastSuppressedRecord[rule.id] = now
        }
        record(rule, pkg, label, flowName, TriggerResult.SUPPRESSED, reason + if (more > 0) " ($more more ignored since the last entry)" else "")
    }

    private fun record(rule: NotifRule, pkg: String, label: String, flowName: String, result: TriggerResult, detail: String) =
        p.record(TriggerRecord(p.newId(), p.now(), rule.id, rule.name, pkg, label, flowName, result, detail))
}

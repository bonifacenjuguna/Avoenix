package com.avoenix.app.automation

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.widget.Toast
import com.avoenix.app.accessibility.AvoenixAccessibilityService
import com.avoenix.app.core.*
import kotlinx.coroutines.*

/**
 * Automation Engine. Runs only what the user configured. When nothing matches
 * or something unexpected happens the safe default is to stop.
 */
/** How a run ended. [started] is false when it was refused before any step ran; [busy] means another flow was running. */
data class RunOutcome(val started: Boolean, val success: Boolean, val detail: String, val busy: Boolean = false)

object AutomationEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val runCounts = HashMap<String, Int>()
    private lateinit var appCtx: Context
    private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        appCtx = context.applicationContext
        scope.launch {
            Core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.EmergencyStop -> stopCurrent("Emergency stop")
                    is CoreEvent.RunWorkflow -> Core.workflows.value.firstOrNull { it.id == ev.id }?.let { run(it, manual = true) }
                    is CoreEvent.AppChanged -> fireTriggers { it.trigger == TriggerType.APP_OPENED && it.targetPackage == ev.pkg }
                    is CoreEvent.UiEvent -> fireTriggers { w ->
                        w.targetPackage == ev.pkg && when (w.trigger) {
                            TriggerType.TEXT_DETECTED, TriggerType.ELEMENT_APPEARS ->
                                w.triggerValue.isNotBlank() && ev.texts.any { it.contains(w.triggerValue, true) }
                            else -> false
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    private fun fireTriggers(match: (Workflow) -> Boolean) {
        if (!Core.store.engineEnabled(Engine.AUTOMATION)) return
        Core.workflows.value.filter { it.enabled && it.trigger != TriggerType.MANUAL && match(it) }
            .forEach { run(it, manual = false) }
    }

    fun stopCurrent(reason: String) {
        job?.cancel()
        job = null
        val id = Core.activeWorkflowId.value
        if (id != null) {
            Core.activeWorkflowId.value = null
            Core.log(Engine.AUTOMATION, "Flow stopped: $reason", Severity.WARNING)
        }
    }

    /** Returns null when it starts, or a human-readable reason it didn't. */
    fun validate(w: Workflow, requireEnabledEngine: Boolean = true): String? {
        if (requireEnabledEngine && !Core.store.engineEnabled(Engine.AUTOMATION)) return "Automation Engine is disabled"
        val needsA11y = w.allSteps().any { it.action in FlowGraph.A11Y_ACTIONS } || w.hasConditions() || w.trigger != TriggerType.MANUAL
        if (needsA11y && AvoenixAccessibilityService.instance == null) return "Accessibility service is not connected"
        if (w.targetPackage.isBlank() && needsA11y) return "Choose a target app"
        if (w.targetPackage.isNotBlank() && w.targetPackage !in Core.store.selectedApps) return "Target app is not in Supported Apps"
        if (!w.hasContent()) return "Flow has no steps"
        val g = w.graph
        if (g != null) return g.issues(w, Core.store.selectedApps).firstOrNull { it.blocking }?.message
        if (w.allSteps().any { it.action == ActionType.CLICK && it.target.isBlank() }) return "A click step has no target"
        return null
    }

    /**
     * Starts a flow. [onFinished] (optional) is told how it ended, including when it was refused before starting.
     * Used by the Scheduler so it can record the result; everything else about running a flow is unchanged.
     */
    fun run(w: Workflow, manual: Boolean, onFinished: ((RunOutcome) -> Unit)? = null) {
        if (Core.activeWorkflowId.value != null) {   // duplicate-run protection
            Core.log(Engine.AUTOMATION, "'${w.name}' skipped: another flow is running", Severity.WARNING)
            onFinished?.invoke(RunOutcome(false, false, "Another flow is running", busy = true)); return
        }
        validate(w)?.let {
            Core.log(Engine.AUTOMATION, "'${w.name}' not started: $it", Severity.ERROR)
            Core.addRun(RunRecord(System.currentTimeMillis(), w.name, false, it))
            onFinished?.invoke(RunOutcome(false, false, it)); return
        }
        val count = runCounts.getOrDefault(w.id, 0)
        if (!manual && w.maxRuns > 0 && count >= w.maxRuns) { onFinished?.invoke(RunOutcome(false, false, "Run limit reached")); return }
        runCounts[w.id] = count + 1

        Core.nodeStates.value = emptyMap()
        Core.activeNodeId.value = null
        Core.activeWorkflowId.value = w.id
        Core.log(Engine.AUTOMATION, "Started '${w.name}'")
        job = scope.launch {
            var ok = false
            var detail = ""
            try {
                withTimeout(w.timeoutMs) {
                    detail = execute(w)
                    ok = true
                }
            } catch (e: TimeoutCancellationException) {
                detail = "Timed out after ${w.timeoutMs / 1000}s"
            } catch (e: CancellationException) {
                detail = "Cancelled"
            } catch (e: WorkflowStop) {
                detail = e.message ?: "Stopped"; ok = e.success
            } catch (e: Exception) {
                detail = "Error: ${e.message}"
            }
            Core.activeNodeId.value?.let { id -> if (!ok) Core.nodeStates.value = Core.nodeStates.value + (id to NODE_FAILED) }
            Core.activeNodeId.value = null
            if (Core.activeWorkflowId.value == w.id) Core.activeWorkflowId.value = null
            Core.addRun(RunRecord(System.currentTimeMillis(), w.name, ok, detail, w.id))
            Core.log(Engine.AUTOMATION, "'${w.name}': $detail", if (ok) Severity.INFO else Severity.WARNING)
            onFinished?.invoke(RunOutcome(true, ok, detail))
        }
    }

    fun resetRunCounts() = runCounts.clear()

    private class WorkflowStop(msg: String, val success: Boolean) : Exception(msg)

    const val NODE_OK = 1
    const val NODE_FAILED = 2
    const val NODE_SKIPPED = 3

    /** Walks a visual flow with the same step runner, conditions, timeouts and stop handling as any other flow. */
    private suspend fun executeGraph(w: Workflow, g: FlowGraph): String {
        val states = HashMap<String, Int>()
        fun mark(id: String, st: Int) { states[id] = st; Core.nodeStates.value = HashMap(states) }
        val trig = g.trigger() ?: throw WorkflowStop("Flow has no trigger", false)
        mark(trig.id, NODE_OK)
        var cur = g.next(trig.id, 0)
        var steps = 0
        var hops = 0
        while (cur != null) {
            currentCoroutineContext().ensureActive()
            if (++hops > 500) throw WorkflowStop("Stopped: too many steps", false)
            Core.activeNodeId.value = cur.id
            when (cur.kind) {
                NodeKind.CONDITION -> {
                    val c = cur.condition ?: throw WorkflowStop("A condition is not configured", false)
                    val yes = evaluate(c, w)
                    mark(cur.id, NODE_OK)
                    delay(150)
                    cur = g.next(cur.id, if (yes) 0 else 1)
                }
                NodeKind.ACTION -> {
                    val st = cur.step ?: throw WorkflowStop("An action is not configured", false)
                    try {
                        val ok = runStep(w, st)
                        mark(cur.id, if (ok) NODE_OK else NODE_SKIPPED)
                    } catch (e: WorkflowStop) {
                        mark(cur.id, if (e.success) NODE_OK else NODE_FAILED); throw e
                    }
                    steps++
                    cur = g.next(cur.id, 0)
                }
                NodeKind.TRIGGER -> cur = null
            }
        }
        Core.activeNodeId.value = null
        return "Completed $steps step(s)"
    }

    private suspend fun execute(w: Workflow): String {
        w.graph?.let { return executeGraph(w, it) }
        var n = 0
        for (s in w.steps) { runStep(w, s); n++ }
        if (w.branches.isNotEmpty()) {
            val branch = w.branches.firstOrNull { evaluate(it.condition, w) }
            if (branch != null) {
                for (s in branch.steps) { runStep(w, s); n++ }
            } else if (w.fallbackStop) {
                throw WorkflowStop("No branch matched; stopped (safe default)", false)
            }
        }
        return "Completed $n step(s)"
    }

    private suspend fun runStep(w: Workflow, s: Step): Boolean {
        currentCoroutineContext().ensureActive()
        val a11y = AvoenixAccessibilityService.instance
        if (s.guard != null && !evaluate(s.guard, w)) {
            if (s.onFail == FailureMode.STOP) throw WorkflowStop("Guard failed for '${s.action.label}'", false)
            return false
        }
        val success: Boolean = when (s.action) {
            ActionType.CLICK -> waitFor(s.waitTimeoutMs) { a11y?.clickNode(s.target) == true }
            ActionType.SCROLL_FORWARD -> a11y?.scrollNode(s.target, true) == true
            ActionType.SCROLL_BACKWARD -> a11y?.scrollNode(s.target, false) == true
            ActionType.WAIT -> { delay(s.target.toLongOrNull()?.coerceIn(0, 60_000) ?: 1000); true }
            ActionType.LAUNCH_APP -> launch(s.target.ifBlank { w.targetPackage })
            ActionType.SCREENSHOT -> { Core.emit(CoreEvent.RequestScreenshot); true }
            ActionType.NOTIFY -> {
                withContext(Dispatchers.Main) { Toast.makeText(appCtx, s.target.ifBlank { "Avoenix: ${w.name}" }, Toast.LENGTH_SHORT).show() }
                true
            }
            ActionType.BACK -> a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
            ActionType.HOME -> a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true
            ActionType.STOP -> throw WorkflowStop("Stopped by flow step", true)
        }
        if (!success && s.onFail == FailureMode.STOP) throw WorkflowStop("Step failed: ${s.action.label} ${s.target}".trim(), false)
        if (s.action != ActionType.WAIT) delay(250)
        return success
    }

    private suspend fun waitFor(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() <= end) {
            if (check()) return true
            delay(300)
        }
        return false
    }

    private fun evaluate(c: Condition, w: Workflow): Boolean {
        val a11y = AvoenixAccessibilityService.instance ?: return false
        return when (c.type) {
            ConditionType.ELEMENT_EXISTS -> a11y.findNode(c.value) != null
            ConditionType.ELEMENT_MISSING -> a11y.findNode(c.value) == null
            ConditionType.TEXT_EQUALS -> a11y.findNode(c.value)?.text?.toString() == c.value
            ConditionType.TEXT_CONTAINS -> a11y.findNode(c.value)?.text?.toString()?.contains(c.value, true) == true
            ConditionType.APP_ACTIVE -> a11y.activePackage() == (c.value.ifBlank { w.targetPackage })
        }
    }

    private fun launch(pkg: String): Boolean {
        val intent = appCtx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { appCtx.startActivity(intent) }.isSuccess
    }
}

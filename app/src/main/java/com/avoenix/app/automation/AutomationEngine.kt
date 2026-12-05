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
        SystemTriggers.start(appCtx)
        EmergencyGestures.start(appCtx)
        scope.launch {
            Core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.EmergencyStop -> stopCurrent("Emergency stop")
                    is CoreEvent.RunWorkflow -> Core.workflows.value.firstOrNull { it.id == ev.id }?.let { run(it, manual = true) }
                    is CoreEvent.SystemEvent -> fireTriggers { it.trigger == ev.type && (ev.detail.isEmpty() || it.id == ev.detail) }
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
        val needsA11y = w.allSteps().any { it.action in FlowGraph.A11Y_ACTIONS } || w.hasConditions() || (w.trigger != TriggerType.MANUAL && !w.trigger.system)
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

        vars.clear(); stepLog.clear(); activeFlow = w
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
            val steps = stepLog.toList()
            vars.clear()   // variables live only while a flow runs
            Core.addRun(RunRecord(System.currentTimeMillis(), w.name, ok, detail, w.id, steps))
            Core.log(Engine.AUTOMATION, "'${w.name}': $detail", if (ok) Severity.INFO else Severity.WARNING)
            if (detail != "Cancelled") Haptics.play(appCtx, if (ok) Haptic.SUCCESS else Haptic.ERROR)
            onFinished?.invoke(RunOutcome(true, ok, detail))
        }
    }

    fun resetRunCounts() = runCounts.clear()

    private class WorkflowStop(msg: String, val success: Boolean) : Exception(msg)

    // ---- variables and the step log (one flow runs at a time, so one set is enough) ----
    private val vars = HashMap<String, String>()
    private val stepLog = ArrayList<StepResult>()
    private var activeFlow: Workflow? = null

    /** Always-available variables, then the flow's own (which win if they share a name). */
    private fun allVars(w: Workflow): Map<String, String> {
        val now = java.util.Date()
        val base = mapOf(
            "time" to java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(now),
            "date" to java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(now),
            "app" to w.targetPackage
        )
        return base + vars
    }

    private fun x(w: Workflow, text: String) = FlowVars.expand(text, allVars(w))

    /** The line shown for a step in the run log. Never contains variable values or text read from the screen. */
    private fun label(s: Step): String = when (s.action) {
        ActionType.SET_VAR, ActionType.READ_TEXT, ActionType.READ_OCR -> "${s.action.label}: ${s.target.substringBefore('=').trim()}"
        ActionType.WAIT -> "Wait: ${s.target.ifBlank { "1000" }} ms"
        else -> if (s.target.isBlank()) s.action.label else "${s.action.label}: ${s.target.take(40)}"
    }

    /** Runs one step and records how it went (done, skipped or failed) and how long it took. */
    private suspend fun tracked(w: Workflow, s: Step): Boolean {
        val t0 = System.currentTimeMillis()
        fun ms() = System.currentTimeMillis() - t0
        try {
            val ok = runStep(w, s)
            if (stepLog.size < 60) stepLog += StepResult(label(s), if (ok) NODE_OK else NODE_SKIPPED, ms())
            return ok
        } catch (e: WorkflowStop) {
            if (stepLog.size < 60) stepLog += StepResult(label(s), if (e.success) NODE_OK else NODE_FAILED, ms())
            throw e
        } catch (e: CancellationException) {
            if (stepLog.size < 60) stepLog += StepResult(label(s), NODE_FAILED, ms())
            throw e
        }
    }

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
                    if (stepLog.size < 60) stepLog += StepResult("If ${c.type.label} → ${if (yes) "yes" else "no"}", NODE_OK, 0L)
                    mark(cur.id, NODE_OK)
                    delay(150)
                    cur = g.next(cur.id, if (yes) 0 else 1)
                }
                NodeKind.ACTION -> {
                    val st = cur.step ?: throw WorkflowStop("An action is not configured", false)
                    try {
                        val ok = tracked(w, st)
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
        for (s in w.steps) { tracked(w, s); n++ }
        if (w.branches.isNotEmpty()) {
            val branch = w.branches.firstOrNull { evaluate(it.condition, w) }
            if (branch != null) {
                for (s in branch.steps) { tracked(w, s); n++ }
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
            ActionType.CLICK -> { val t = x(w, s.target); waitFor(s.waitTimeoutMs) { a11y?.clickNode(t) == true } }
            ActionType.SCROLL_FORWARD -> a11y?.scrollNode(x(w, s.target), true) == true
            ActionType.SCROLL_BACKWARD -> a11y?.scrollNode(x(w, s.target), false) == true
            ActionType.WAIT -> { delay(s.target.toLongOrNull()?.coerceIn(0, 60_000) ?: 1000); true }
            ActionType.LAUNCH_APP -> launch(s.target.ifBlank { w.targetPackage })
            ActionType.SCREENSHOT -> { Core.emit(CoreEvent.RequestScreenshot); true }
            ActionType.NOTIFY -> {
                withContext(Dispatchers.Main) { Toast.makeText(appCtx, x(w, s.target).ifBlank { "Avoenix: ${w.name}" }, Toast.LENGTH_SHORT).show() }
                true
            }
            ActionType.BACK -> a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
            ActionType.HOME -> a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true
            ActionType.STOP -> throw WorkflowStop("Stopped by flow step", true)
            ActionType.SET_VAR -> {
                val (name, raw) = FlowVars.split(s.target) ?: throw WorkflowStop("Set variable needs a name and a value, like count=0", false)
                FlowVars.put(vars, name, FlowVars.resolve(raw, allVars(w)))
            }
            ActionType.READ_TEXT -> {
                val (name, selector) = FlowVars.split(s.target) ?: throw WorkflowStop("Read text needs a name and an element, like price=Total", false)
                val node = a11y?.findNode(x(w, selector))
                // never read what is typed into a password field
                val text = if (node == null || node.isPassword) null else (node.text ?: node.contentDescription)?.toString()
                text != null && FlowVars.put(vars, name, text)
            }
            ActionType.READ_OCR -> {
                val name = s.target.substringBefore('=').trim()
                if (!FlowVars.isValidName(name)) throw WorkflowStop("Read screen text needs a variable name", false)
                val text = if (a11y == null) null else OcrReader.read(a11y, a11y.activePackage())
                text != null && FlowVars.put(vars, name, text)
            }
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
        // conditions on variables look at nothing on the screen, so they work without the accessibility service
        when (c.type) {
            ConditionType.VAR_EQUALS -> return FlowVars.test(FlowVars.Op.EQUALS, c.value, allVars(w))
            ConditionType.VAR_CONTAINS -> return FlowVars.test(FlowVars.Op.CONTAINS, c.value, allVars(w))
            ConditionType.VAR_GREATER -> return FlowVars.test(FlowVars.Op.GREATER, c.value, allVars(w))
            ConditionType.VAR_LESS -> return FlowVars.test(FlowVars.Op.LESS, c.value, allVars(w))
            else -> {}
        }
        val a11y = AvoenixAccessibilityService.instance ?: return false
        val v = x(w, c.value)
        return when (c.type) {
            ConditionType.ELEMENT_EXISTS -> a11y.findNode(v) != null
            ConditionType.ELEMENT_MISSING -> a11y.findNode(v) == null
            ConditionType.TEXT_EQUALS -> a11y.findNode(v)?.text?.toString() == v
            ConditionType.TEXT_CONTAINS -> a11y.findNode(v)?.text?.toString()?.contains(v, true) == true
            ConditionType.APP_ACTIVE -> a11y.activePackage() == (c.value.ifBlank { w.targetPackage })
            else -> false
        }
    }

    private fun launch(pkg: String): Boolean {
        val intent = appCtx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { appCtx.startActivity(intent) }.isSuccess
    }
}

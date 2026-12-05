package com.avoenix.app.aai

import com.avoenix.app.core.ActionType
import com.avoenix.app.core.FlowGraph
import com.avoenix.app.core.FlowNode
import com.avoenix.app.core.NodeKind
import com.avoenix.app.core.Step
import com.avoenix.app.core.TriggerType
import com.avoenix.app.core.Workflow
import com.avoenix.app.schedule.FlowTraits

/*
 * What a flow does to the outside world, in one common vocabulary.
 *
 * Every action is translated into [Effect]s on shared resources (the foreground app, an app's screen, navigation, the
 * capture session, the messages shown to the person). Conflict and dependency analysis then only talk about effects, never
 * about individual action types. When a new action type is added to Avoenix, [Catalog.effectsOf] fails to compile until it is
 * mapped here, so the analysis cannot silently ignore it. Future resources (variables, Wi-Fi, ...) are new [ResourceKind]s.
 */

internal enum class ResourceKind(val label: String) {
    /** Which app is in front. One for the whole phone. */
    FOREGROUND_APP("the app in front"),
    /** The screen of one app. */
    APP_UI("an app's screen"),
    NAVIGATION("navigation (Back, Home)"),
    SCREEN_CAPTURE("the capture session"),
    USER_MESSAGE("messages shown to you")
}

internal enum class Access { WRITE, INTERACT, EMIT }

internal data class Effect(
    val resource: ResourceKind,
    /** "device" for phone-wide resources, the package name for one app's screen. */
    val scope: String,
    val access: Access,
    /** Human wording, used in reports: `Click "Next"`, `Open Maps`. */
    val verb: String,
    /** Two effects with the same key do the same thing. */
    val key: String,
    /** An effect whose key equals this one's [inverseKey] undoes it. */
    val inverseKey: String? = null,
    val nodeId: String? = null
)

/** What a step may set off on the phone, which other flows could notice. */
internal data class ProducedEvent(val kind: Kind, val pkg: String, val certainty: Certainty, val via: String) {
    enum class Kind { APP_OPENED, UI_ACTIVITY }
    enum class Certainty { LIKELY, POSSIBLE }
}

internal object Catalog {

    /** The engine reads waits as milliseconds from 0 to 60000 and treats anything else as one second. */
    fun waitMs(s: Step): Long = s.target.trim().toLongOrNull()?.coerceIn(0, 60_000) ?: 1000

    fun pkgOf(step: Step, w: Workflow): String = step.target.ifBlank { w.targetPackage }

    /** Exhaustive on purpose: a new [ActionType] must be mapped here before the project compiles. */
    fun effectsOf(step: Step, w: Workflow, nodeId: String?, appName: (String) -> String): List<Effect> = when (step.action) {
        ActionType.CLICK -> listOf(Effect(ResourceKind.APP_UI, w.targetPackage.ifBlank { "device" }, Access.INTERACT,
            "Click \"${step.target}\"", "click:${step.target.trim().lowercase()}", nodeId = nodeId))
        ActionType.SCROLL_FORWARD -> listOf(Effect(ResourceKind.APP_UI, w.targetPackage.ifBlank { "device" }, Access.INTERACT,
            "Scroll forward" + step.target.ifBlank { "" }.let { if (it.isEmpty()) "" else " in \"$it\"" },
            "scroll+:${step.target.trim().lowercase()}", "scroll-:${step.target.trim().lowercase()}", nodeId))
        ActionType.SCROLL_BACKWARD -> listOf(Effect(ResourceKind.APP_UI, w.targetPackage.ifBlank { "device" }, Access.INTERACT,
            "Scroll backward" + step.target.ifBlank { "" }.let { if (it.isEmpty()) "" else " in \"$it\"" },
            "scroll-:${step.target.trim().lowercase()}", "scroll+:${step.target.trim().lowercase()}", nodeId))
        ActionType.WAIT -> emptyList()
        ActionType.LAUNCH_APP -> pkgOf(step, w).let { p ->
            listOf(Effect(ResourceKind.FOREGROUND_APP, "device", Access.WRITE, "Open ${appName(p)}", "fg:$p", nodeId = nodeId))
        }
        ActionType.SCREENSHOT -> listOf(Effect(ResourceKind.SCREEN_CAPTURE, "device", Access.INTERACT, "Take a screenshot", "shot", nodeId = nodeId))
        ActionType.NOTIFY -> listOf(Effect(ResourceKind.USER_MESSAGE, "device", Access.EMIT, "Show a message", "msg", nodeId = nodeId))
        ActionType.BACK -> listOf(Effect(ResourceKind.NAVIGATION, "device", Access.WRITE, "Press Back", "back", nodeId = nodeId))
        ActionType.HOME -> listOf(
            Effect(ResourceKind.NAVIGATION, "device", Access.WRITE, "Press Home", "home", nodeId = nodeId),
            Effect(ResourceKind.FOREGROUND_APP, "device", Access.WRITE, "Go to the home screen", "fg:home", nodeId = nodeId)
        )
        ActionType.STOP -> emptyList()
        // variables live only inside one run and reading the screen changes nothing, so none of these touches a shared resource
        ActionType.SET_VAR, ActionType.READ_TEXT, ActionType.READ_OCR -> emptyList()
    }

    /** Does this action change what is on screen, so that anything learned about the screen earlier may no longer hold? */
    fun changesScreen(a: ActionType): Boolean = when (a) {
        ActionType.CLICK, ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD, ActionType.LAUNCH_APP,
        ActionType.BACK, ActionType.HOME, ActionType.WAIT -> true
        ActionType.SCREENSHOT, ActionType.NOTIFY, ActionType.STOP, ActionType.SET_VAR, ActionType.READ_TEXT, ActionType.READ_OCR -> false
    }

    fun producedEvents(step: Step, w: Workflow): List<ProducedEvent> = when (step.action) {
        ActionType.LAUNCH_APP -> pkgOf(step, w).takeIf { it.isNotBlank() }?.let { p ->
            listOf(
                ProducedEvent(ProducedEvent.Kind.APP_OPENED, p, ProducedEvent.Certainty.LIKELY, "opens the app"),
                ProducedEvent(ProducedEvent.Kind.UI_ACTIVITY, p, ProducedEvent.Certainty.POSSIBLE, "the app draws its screen")
            )
        } ?: emptyList()
        ActionType.CLICK, ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD ->
            w.targetPackage.takeIf { it.isNotBlank() }?.let { listOf(ProducedEvent(ProducedEvent.Kind.UI_ACTIVITY, it, ProducedEvent.Certainty.POSSIBLE, "changes the app's screen")) } ?: emptyList()
        ActionType.WAIT, ActionType.SCREENSHOT, ActionType.NOTIFY, ActionType.BACK, ActionType.HOME, ActionType.STOP,
        ActionType.SET_VAR, ActionType.READ_TEXT, ActionType.READ_OCR -> emptyList()
    }

    /** Short wording for an action, used in evidence lists. */
    fun describe(step: Step, w: Workflow, appName: (String) -> String): String = when (step.action) {
        ActionType.CLICK -> "Click \"${step.target}\""
        ActionType.SCROLL_FORWARD -> "Scroll forward" + if (step.target.isBlank()) "" else " in \"${step.target}\""
        ActionType.SCROLL_BACKWARD -> "Scroll backward" + if (step.target.isBlank()) "" else " in \"${step.target}\""
        ActionType.WAIT -> "Wait ${waitMs(step)} ms"
        ActionType.LAUNCH_APP -> "Open ${appName(pkgOf(step, w))}"
        ActionType.SCREENSHOT -> "Take a screenshot"
        ActionType.NOTIFY -> "Show a message"
        ActionType.BACK -> "Press Back"
        ActionType.HOME -> "Press Home"
        ActionType.STOP -> "Stop the flow"
        ActionType.SET_VAR -> "Set variable ${step.target.substringBefore('=').trim()}"
        ActionType.READ_TEXT -> "Read an element's text into ${step.target.substringBefore('=').trim()}"
        ActionType.READ_OCR -> "Read the screen text into ${step.target.substringBefore('=').trim()}"
    }

    // Engine timing, mirrored from AutomationEngine: every step except WAIT is followed by a 250 ms pause, a condition by 150 ms.
    const val STEP_PAUSE_MS = 250L
    const val CONDITION_PAUSE_MS = 150L

    /** Fastest and slowest time one step can take. A click that never finds its element waits out its whole timeout. */
    fun stepTiming(step: Step): Pair<Long, Long> = when (step.action) {
        ActionType.WAIT -> waitMs(step).let { it to it }
        ActionType.STOP -> 0L to 0L
        ActionType.CLICK -> STEP_PAUSE_MS to (step.waitTimeoutMs.coerceAtLeast(0) + STEP_PAUSE_MS)
        else -> STEP_PAUSE_MS to STEP_PAUSE_MS
    }
}

/** One flow, seen through the analysis: its graph (older flows are converted), reachable nodes, effects and timing. */
internal class FlowProfile(val flow: Workflow, appName: (String) -> String) {
    val graph: FlowGraph = flow.graph ?: FlowGraph.fromLegacy(flow)
    val trigger: FlowNode? = graph.trigger()

    /** Nodes reachable from the trigger, in the order the engine would meet them (depth first, Yes before No). */
    val ordered: List<FlowNode> = run {
        val out = ArrayList<FlowNode>()
        val seen = HashSet<String>()
        fun visit(id: String) {
            if (!seen.add(id)) return
            val n = graph.node(id) ?: return
            out += n
            for (port in 0 until n.ports) graph.target(id, port)?.let { visit(it) }
        }
        trigger?.let { visit(it.id) }
        out
    }
    val reachable: Set<String> = ordered.map { it.id }.toSet()
    val actions: List<FlowNode> = ordered.filter { it.kind == NodeKind.ACTION && it.step != null }
    val conditions: List<FlowNode> = ordered.filter { it.kind == NodeKind.CONDITION && it.condition != null }

    val effects: List<Effect> = actions.flatMap { Catalog.effectsOf(it.step!!, flow, it.id, appName) }
    val usesUi: Boolean = FlowTraits.needsUi(flow)

    /** Packages the flow opens. */
    val launches: Set<String> = actions.filter { it.step!!.action == ActionType.LAUNCH_APP }
        .map { Catalog.pkgOf(it.step!!, flow) }.filter { it.isNotBlank() }.toSet()

    val hasCycle: Boolean = graph.edges.any { e -> e.from in graph.reachableFrom(e.to) }

    private val memoMin = HashMap<String, Long>()
    private val memoMax = HashMap<String, Long>()
    private val memoPaths = HashMap<String, Long>()
    private val visiting = HashSet<String>()

    private fun walk(id: String?, min: Boolean): Long {
        if (id == null) return 0
        val memo = if (min) memoMin else memoMax
        memo[id]?.let { return it }
        if (!visiting.add(id)) return 0                       // a loop: the flow editor forbids them, never recurse forever
        val n = graph.node(id)
        val own: Long = when (n?.kind) {
            NodeKind.ACTION -> n?.step?.let { Catalog.stepTiming(it).let { t -> if (min) t.first else t.second } } ?: 0L
            NodeKind.CONDITION -> Catalog.CONDITION_PAUSE_MS
            else -> 0L
        }
        val tails = if (n == null) emptyList() else (0 until n.ports).map { walk(graph.target(id, it), min) }
        val tail = when {
            n == null || n.ports == 0 -> 0L
            n.kind == NodeKind.CONDITION -> if (min) tails.min() else tails.max()
            else -> tails.first()
        }
        visiting.remove(id)
        return (own + tail).also { memo[id] = it }
    }

    /** Time of the fastest way through the flow. If even this exceeds the timeout, every run times out. */
    val fastestMs: Long by lazy { trigger?.let { walk(graph.target(it.id, 0), true) } ?: 0L }
    /** Time of the slowest way through, with every wait and click timeout used in full. */
    val slowestMs: Long by lazy { trigger?.let { walk(graph.target(it.id, 0), false) } ?: 0L }

    private fun countPaths(id: String?): Long {
        if (id == null) return 1
        memoPaths[id]?.let { return it }
        if (!visiting.add(id)) return 1
        val n = graph.node(id)
        val total = if (n == null || n.ports == 0) 1L
        else (0 until n.ports).fold(0L) { acc, p -> (acc + countPaths(graph.target(id, p))).coerceAtMost(1_000_000L) }
        visiting.remove(id)
        return total.also { memoPaths[id] = it }
    }

    /** Number of distinct ways a run can go from the trigger to an end (capped at one million). */
    val pathCount: Long by lazy { trigger?.let { countPaths(graph.target(it.id, 0)) } ?: 0L }
}

internal class Profiles(snap: AaiSnapshot) {
    private val names = snap.appLabels
    val appName: (String) -> String = { p -> names[p]?.takeIf { it.isNotBlank() } ?: p }
    private val map: Map<String, FlowProfile> = snap.workflows.associate { it.id to FlowProfile(it, appName) }
    fun of(id: String): FlowProfile? = map[id]
    fun all(): Collection<FlowProfile> = map.values
}

internal val EVENT_TRIGGERS = setOf(TriggerType.APP_OPENED, TriggerType.ELEMENT_APPEARS, TriggerType.TEXT_DETECTED) + TriggerType.entries.filter { it.system }

/** True when the engine may start this flow by itself from an event. */
internal fun Workflow.isEventDriven() = enabled && trigger in EVENT_TRIGGERS

internal fun Workflow.triggerWords(): String = when (trigger) {
    TriggerType.MANUAL -> "run button"
    TriggerType.APP_OPENED -> "app opens"
    TriggerType.ELEMENT_APPEARS -> "element \"$triggerValue\" appears"
    TriggerType.TEXT_DETECTED -> "text \"$triggerValue\" is detected"
    else -> trigger.label.lowercase()   // the phone's own events: charger, Wi-Fi, Bluetooth, places
}

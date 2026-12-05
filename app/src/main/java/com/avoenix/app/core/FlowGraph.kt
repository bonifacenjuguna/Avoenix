package com.avoenix.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/**
 * Visual definition of a flow. It is plain, versioned data: the Automation Engine walks it with the same
 * step runner, condition evaluation, timeouts and safeguards it uses for every other flow.
 *
 * Execution model: one trigger node, then follow edges. An action continues through port 0. A condition
 * continues through port 0 (Yes) or port 1 (No). A node with nothing connected ends the flow.
 * Loops are not supported, so every path is finite.
 */
enum class NodeKind { TRIGGER, CONDITION, ACTION }

data class FlowNode(
    val id: String,
    val kind: NodeKind,
    val x: Float,
    val y: Float,
    val trigger: TriggerType = TriggerType.MANUAL,
    val value: String = "",
    val condition: Condition? = null,
    val step: Step? = null
) {
    /** Number of output ports. Stop has none; a condition has Yes and No. */
    val ports: Int get() = when {
        kind == NodeKind.CONDITION -> 2
        kind == NodeKind.ACTION && step?.action == ActionType.STOP -> 0
        else -> 1
    }
}

data class FlowEdge(val from: String, val port: Int, val to: String)

data class FlowIssue(val nodeId: String?, val message: String, val blocking: Boolean = true)

data class FlowGraph(
    val version: Int = CURRENT,
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList()
) {
    fun node(id: String): FlowNode? = nodes.firstOrNull { it.id == id }
    fun trigger(): FlowNode? = nodes.firstOrNull { it.kind == NodeKind.TRIGGER }
    fun next(id: String, port: Int): FlowNode? = edges.firstOrNull { it.from == id && it.port == port }?.let { node(it.to) }
    fun target(id: String, port: Int): String? = edges.firstOrNull { it.from == id && it.port == port }?.to

    fun reachableFrom(id: String): Set<String> {
        val seen = HashSet<String>()
        val stack = ArrayDeque<String>().also { it.add(id) }
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (!seen.add(cur)) continue
            edges.filter { it.from == cur }.forEach { stack.add(it.to) }
        }
        return seen
    }

    /** Null when the connection is allowed, otherwise the reason it is not. */
    fun canConnect(from: String, port: Int, to: String): String? {
        val a = node(from) ?: return "Unknown node"
        val b = node(to) ?: return "Unknown node"
        if (port !in 0 until a.ports) return if (a.ports == 0) "Stop ends the flow, nothing can follow it" else "That output does not exist"
        if (from == to) return "A node cannot connect to itself"
        if (b.kind == NodeKind.TRIGGER) return "Nothing can lead into the trigger"
        if (from in reachableFrom(to)) return "That would create a loop. Loops are not supported."
        return null
    }

    fun connect(from: String, port: Int, to: String): FlowGraph =
        copy(edges = edges.filterNot { it.from == from && it.port == port } + FlowEdge(from, port, to))

    fun disconnect(from: String, port: Int): FlowGraph = copy(edges = edges.filterNot { it.from == from && it.port == port })

    fun update(n: FlowNode): FlowGraph {
        val updated = copy(nodes = nodes.map { if (it.id == n.id) n else it })
        // a node that lost output ports (became Stop) cannot keep edges from them
        return updated.copy(edges = updated.edges.filter { e -> e.from != n.id || e.port < n.ports })
    }

    fun add(n: FlowNode): FlowGraph = copy(nodes = nodes + n)

    fun remove(id: String): FlowGraph = copy(nodes = nodes.filterNot { it.id == id }, edges = edges.filterNot { it.from == id || it.to == id })

    fun duplicate(id: String): Pair<FlowGraph, String?> {
        val n = node(id) ?: return this to null
        if (n.kind == NodeKind.TRIGGER) return this to null   // a flow has exactly one trigger
        val copyNode = n.copy(id = newId(), x = n.x + 28f, y = n.y + 28f)
        return add(copyNode) to copyNode.id
    }

    /** Top-down layers from the trigger; unreachable nodes go on a row of their own at the bottom. */
    fun autoLayout(): FlowGraph {
        if (nodes.isEmpty()) return this
        val depth = HashMap<String, Int>()
        val root = trigger()
        if (root != null) {
            val q = ArrayDeque<String>().also { it.add(root.id); depth[root.id] = 0 }
            while (q.isNotEmpty()) {
                val cur = q.removeFirst()
                edges.filter { it.from == cur }.sortedBy { it.port }.forEach { e ->
                    if (e.to !in depth) { depth[e.to] = depth.getValue(cur) + 1; q.add(e.to) }
                }
            }
        }
        val maxDepth = depth.values.maxOrNull() ?: -1
        nodes.forEach { if (it.id !in depth) depth[it.id] = maxDepth + 1 }
        val xs = HashMap<String, Float>()
        val gap = NODE_W + 36f
        val byLayer = nodes.groupBy { depth.getValue(it.id) }.toSortedMap()
        for ((_, layer) in byLayer) {
            val desired = layer.map { n ->
                val parents = edges.filter { it.to == n.id && it.from in xs }
                val px = if (parents.isEmpty()) n.x else parents.map { p ->
                    val pn = node(p.from)
                    xs.getValue(p.from) + if (pn?.kind == NodeKind.CONDITION) (if (p.port == 0) -gap / 4 else gap / 4) else 0f
                }.average().toFloat()
                n to px
            }.sortedBy { it.second }
            var last = -Float.MAX_VALUE
            for ((n, want) in desired) {
                val x = max(want, last + gap)
                xs[n.id] = x; last = x
            }
        }
        val minX = xs.values.minOrNull() ?: 0f
        return copy(nodes = nodes.map { n -> n.copy(x = MARGIN + xs.getValue(n.id) - minX, y = MARGIN + depth.getValue(n.id) * (NODE_H + 56f)) })
    }

    fun issues(w: Workflow, supportedApps: Set<String>): List<FlowIssue> {
        val out = ArrayList<FlowIssue>()
        val triggers = nodes.filter { it.kind == NodeKind.TRIGGER }
        if (triggers.isEmpty()) { out += FlowIssue(null, "The flow has no trigger. Add one to say when it starts."); return out }
        if (triggers.size > 1) triggers.drop(1).forEach { out += FlowIssue(it.id, "Only one trigger is allowed. Delete this one.") }
        val t = triggers.first()
        if (nodes.size == 1) out += FlowIssue(t.id, "Add at least one step after the trigger.")
        else if (next(t.id, 0) == null) out += FlowIssue(t.id, "Connect the trigger to the first step.")

        val reach = reachableFrom(t.id)
        nodes.filter { it.id !in reach && it.kind != NodeKind.TRIGGER }.forEach {
            out += FlowIssue(it.id, "${title(it)} is not connected to the trigger, so it never runs.")
        }
        // loops can only exist if a node can reach itself
        nodes.forEach { n -> if (edges.any { it.from == n.id && n.id in reachableFrom(it.to) }) { out += FlowIssue(n.id, "${title(n)} is part of a loop. Loops are not supported."); return@forEach } }

        val needsApp = w.allSteps().any { it.action in A11Y_ACTIONS } || w.hasConditions() || (t.trigger != TriggerType.MANUAL && !t.trigger.system)
        if (needsApp && w.targetPackage.isBlank()) out += FlowIssue(t.id, "Choose the app this flow works with.")
        else if (w.targetPackage.isNotBlank() && w.targetPackage !in supportedApps) out += FlowIssue(t.id, "The target app is not in Supported Apps.")

        for (n in nodes) when (n.kind) {
            NodeKind.TRIGGER -> {
                if ((n.trigger == TriggerType.ELEMENT_APPEARS || n.trigger == TriggerType.TEXT_DETECTED) && n.value.isBlank())
                    out += FlowIssue(n.id, if (n.trigger == TriggerType.TEXT_DETECTED) "Enter the text to detect." else "Enter the label of the element to wait for.")
                if ((n.trigger == TriggerType.LOCATION_ARRIVE || n.trigger == TriggerType.LOCATION_LEAVE) && Place.parse(n.value) == null)
                    out += FlowIssue(n.id, "Choose the place for this trigger.")
            }
            NodeKind.CONDITION -> {
                val c = n.condition
                if (c == null) out += FlowIssue(n.id, "This condition is not configured.")
                else {
                    if (c.type.name.startsWith("VAR_")) { if (FlowVars.split(c.value) == null) out += FlowIssue(n.id, "Enter a variable name and the value to compare it with.") }
                    else if (c.type != ConditionType.APP_ACTIVE && c.value.isBlank()) out += FlowIssue(n.id, "Enter the label or text to check.")
                    if (c.type == ConditionType.APP_ACTIVE && c.value.isBlank() && w.targetPackage.isBlank()) out += FlowIssue(n.id, "Choose which app to check.")
                }
                if (next(n.id, 0) == null) out += FlowIssue(n.id, "Connect the Yes path of this condition.")
                if (next(n.id, 1) == null) out += FlowIssue(n.id, "Nothing is connected to No, so the flow simply ends when this is false.", blocking = false)
            }
            NodeKind.ACTION -> {
                val s = n.step
                if (s == null) { out += FlowIssue(n.id, "This action is not configured."); continue }
                when (s.action) {
                    ActionType.CLICK -> if (s.target.isBlank()) out += FlowIssue(n.id, "Enter the label, text or id of the element to click.")
                    ActionType.WAIT -> { val ms = s.target.toLongOrNull(); if (ms == null || ms < 0 || ms > 60_000) out += FlowIssue(n.id, "Wait must be a number of milliseconds from 0 to 60000.") }
                    ActionType.LAUNCH_APP -> if (s.target.isBlank() && w.targetPackage.isBlank()) out += FlowIssue(n.id, "Choose the app to launch.")
                    ActionType.SET_VAR -> if (FlowVars.split(s.target) == null) out += FlowIssue(n.id, "Enter a variable name and a value, like count = 0.")
                    ActionType.READ_TEXT -> { val sp = FlowVars.split(s.target); if (sp == null || sp.second.isBlank()) out += FlowIssue(n.id, "Enter the element to read and the variable to put its text in.") }
                    ActionType.READ_OCR -> if (!FlowVars.isValidName(s.target.substringBefore('=').trim())) out += FlowIssue(n.id, "Enter the variable to put the screen text in.")
                    else -> {}
                }
            }
        }
        return out
    }

    private fun title(n: FlowNode) = when (n.kind) {
        NodeKind.TRIGGER -> "The trigger"
        NodeKind.CONDITION -> "Condition \"${n.condition?.type?.label ?: ""}\""
        NodeKind.ACTION -> "Action \"${n.step?.action?.label ?: ""}\""
    }

    fun toJson(): JSONObject = JSONObject().put("v", version)
        .put("nodes", JSONArray(nodes.map { n ->
            JSONObject().put("id", n.id).put("k", n.kind.name).put("x", n.x.toDouble()).put("y", n.y.toDouble())
                .put("trig", n.trigger.name).put("val", n.value)
                .apply { n.condition?.let { put("c", it.toJson()) }; n.step?.let { put("s", it.toJson()) } }
        }))
        .put("edges", JSONArray(edges.map { JSONObject().put("f", it.from).put("p", it.port).put("t", it.to) }))

    companion object {
        const val CURRENT = 1
        const val NODE_W = 168f
        const val NODE_H = 64f
        const val MARGIN = 40f
        val A11Y_ACTIONS = setOf(ActionType.CLICK, ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD, ActionType.BACK, ActionType.HOME, ActionType.READ_TEXT, ActionType.READ_OCR)

        fun newId(): String = UUID.randomUUID().toString().take(8)

        fun blank(): FlowGraph = FlowGraph(nodes = listOf(FlowNode(newId(), NodeKind.TRIGGER, MARGIN, MARGIN)))

        fun fromJson(o: JSONObject): FlowGraph {
            val na = o.getJSONArray("nodes"); val ea = o.getJSONArray("edges")
            val nodes = (0 until na.length()).map { i ->
                val n = na.getJSONObject(i)
                FlowNode(
                    n.getString("id"), NodeKind.valueOf(n.getString("k")), n.optDouble("x", 0.0).toFloat(), n.optDouble("y", 0.0).toFloat(),
                    TriggerType.valueOf(n.optString("trig", "MANUAL")), n.optString("val"),
                    n.optJSONObject("c")?.toCondition(), n.optJSONObject("s")?.toStep()
                )
            }
            val ids = nodes.map { it.id }.toSet()
            val edges = (0 until ea.length()).map { i ->
                val e = ea.getJSONObject(i); FlowEdge(e.getString("f"), e.optInt("p", 0), e.getString("t"))
            }.filter { it.from in ids && it.to in ids }
            return FlowGraph(o.optInt("v", 1), nodes, edges)
        }

        /** Builds the graph equivalent of a flow made before the visual builder existed. */
        fun fromLegacy(w: Workflow): FlowGraph {
            val nodes = ArrayList<FlowNode>(); val edges = ArrayList<FlowEdge>()
            val trig = FlowNode(newId(), NodeKind.TRIGGER, 0f, 0f, w.trigger, w.triggerValue)
            nodes += trig
            // (node id, port) the next node should hang from
            var tails: List<Pair<String, Int>> = listOf(trig.id to 0)
            fun attach(n: FlowNode) { nodes += n; tails.forEach { edges += FlowEdge(it.first, it.second, n.id) } }
            fun chain(steps: List<Step>) {
                for (s in steps) {
                    var step = s
                    if (s.guard != null) {
                        val c = FlowNode(newId(), NodeKind.CONDITION, 0f, 0f, condition = s.guard)
                        attach(c)
                        step = s.copy(guard = null)
                        val a = FlowNode(newId(), NodeKind.ACTION, 0f, 0f, step = step)
                        nodes += a; edges += FlowEdge(c.id, 0, a.id)
                        tails = if (s.onFail == FailureMode.CONTINUE) listOf(a.id to 0, c.id to 1) else listOf(a.id to 0)
                    } else {
                        val a = FlowNode(newId(), NodeKind.ACTION, 0f, 0f, step = step)
                        attach(a); tails = listOf(a.id to 0)
                    }
                }
            }
            chain(w.steps)
            var elseTails: List<Pair<String, Int>> = tails
            for (b in w.branches) {
                tails = elseTails
                val c = FlowNode(newId(), NodeKind.CONDITION, 0f, 0f, condition = b.condition)
                attach(c)
                tails = listOf(c.id to 0)
                chain(b.steps)
                elseTails = listOf(c.id to 1)
            }
            return FlowGraph(CURRENT, nodes, edges).autoLayout()
        }
    }
}

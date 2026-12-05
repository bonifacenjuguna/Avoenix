package com.avoenix.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.core.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class AddTarget(val parent: String?, val port: Int)

/** True while the full-screen flow editor is open; the main screen hides its bottom bar. */
object EditorState { var open by mutableStateOf(false) }

// ---------------------------------------------------------------- labels and icons

internal fun TriggerType.short() = when (this) {
    TriggerType.MANUAL -> "Manual"; TriggerType.APP_OPENED -> "App opened"
    TriggerType.ELEMENT_APPEARS -> "Element appears"; TriggerType.TEXT_DETECTED -> "Text detected"
    TriggerType.CHARGING_STARTED -> "Charger on"; TriggerType.CHARGING_STOPPED -> "Charger off"
    TriggerType.WIFI_CONNECTED -> "Wi-Fi on"; TriggerType.WIFI_DISCONNECTED -> "Wi-Fi off"
    TriggerType.BLUETOOTH_CONNECTED -> "Bluetooth on"; TriggerType.BLUETOOTH_DISCONNECTED -> "Bluetooth off"
    TriggerType.LOCATION_ARRIVE -> "Arrive at place"; TriggerType.LOCATION_LEAVE -> "Leave place"
}

internal fun ConditionType.short() = when (this) {
    ConditionType.ELEMENT_EXISTS -> "Element exists"; ConditionType.ELEMENT_MISSING -> "Element missing"
    ConditionType.TEXT_EQUALS -> "Text equals"; ConditionType.TEXT_CONTAINS -> "Text contains"; ConditionType.APP_ACTIVE -> "App is active"
    ConditionType.VAR_EQUALS -> "Variable equals"; ConditionType.VAR_CONTAINS -> "Variable contains"
    ConditionType.VAR_GREATER -> "Variable greater than"; ConditionType.VAR_LESS -> "Variable less than"
}

internal fun ActionType.short() = when (this) {
    ActionType.CLICK -> "Click element"; ActionType.SCROLL_FORWARD -> "Scroll forward"; ActionType.SCROLL_BACKWARD -> "Scroll back"
    ActionType.WAIT -> "Wait"; ActionType.LAUNCH_APP -> "Launch app"; ActionType.SCREENSHOT -> "Screenshot"
    ActionType.NOTIFY -> "Show message"; ActionType.BACK -> "Go back"; ActionType.HOME -> "Go home"; ActionType.STOP -> "Stop flow"
    ActionType.SET_VAR -> "Set variable"; ActionType.READ_TEXT -> "Read text"; ActionType.READ_OCR -> "Read screen (OCR)"
}

internal fun ActionType.icon(): ImageVector = when (this) {
    ActionType.CLICK -> Icons.Outlined.TouchApp; ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD -> Icons.Outlined.SwapVert
    ActionType.WAIT -> Icons.Outlined.Timer; ActionType.LAUNCH_APP -> Icons.Outlined.RocketLaunch; ActionType.SCREENSHOT -> Icons.Outlined.CameraAlt
    ActionType.NOTIFY -> Icons.Outlined.ChatBubbleOutline; ActionType.BACK -> Icons.AutoMirrored.Outlined.ArrowBack
    ActionType.HOME -> Icons.Outlined.Home; ActionType.STOP -> Icons.Outlined.StopCircle
    ActionType.SET_VAR -> Icons.Outlined.Calculate; ActionType.READ_TEXT -> Icons.Outlined.TextFields; ActionType.READ_OCR -> Icons.Outlined.FindInPage
}

internal fun nodeIcon(n: FlowNode): ImageVector = when (n.kind) {
    NodeKind.TRIGGER -> Icons.Outlined.Bolt
    NodeKind.CONDITION -> Icons.Outlined.Rule
    NodeKind.ACTION -> (n.step?.action ?: ActionType.CLICK).icon()
}

internal fun nodeTitle(n: FlowNode): String = when (n.kind) {
    NodeKind.TRIGGER -> n.trigger.short()
    NodeKind.CONDITION -> n.condition?.type?.short() ?: "Condition"
    NodeKind.ACTION -> n.step?.action?.short() ?: "Action"
}

private fun appLabel(ctx: android.content.Context, pkg: String): String =
    if (pkg.isBlank()) "Target app" else runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

private fun nodeSummary(n: FlowNode, w: Workflow, app: (String) -> String): String = when (n.kind) {
    NodeKind.TRIGGER -> when (n.trigger) {
        TriggerType.MANUAL -> "Run button"
        TriggerType.APP_OPENED -> if (w.targetPackage.isBlank()) "Choose an app" else app(w.targetPackage)
        TriggerType.ELEMENT_APPEARS, TriggerType.TEXT_DETECTED -> n.value.ifBlank { "Set the text" }
        TriggerType.LOCATION_ARRIVE, TriggerType.LOCATION_LEAVE -> Place.parse(n.value)?.let { it.name.ifBlank { "Chosen place" } } ?: "Choose a place"
        else -> n.trigger.label
    }
    NodeKind.CONDITION -> n.condition?.let { c -> if (c.type == ConditionType.APP_ACTIVE) app(c.value.ifBlank { w.targetPackage }) else c.value.ifBlank { "Set the value" } } ?: ""
    NodeKind.ACTION -> n.step?.let { s ->
        when (s.action) {
            ActionType.WAIT -> "${s.target.ifBlank { "1000" }} ms"
            ActionType.LAUNCH_APP -> app(s.target.ifBlank { w.targetPackage })
            ActionType.CLICK -> s.target.ifBlank { "Set the target" }
            ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD -> s.target.ifBlank { "Whole screen" }
            ActionType.NOTIFY -> s.target.ifBlank { "Default message" }
            ActionType.SET_VAR, ActionType.READ_TEXT, ActionType.READ_OCR -> s.target.ifBlank { "Set the variable" }
            else -> ""
        }
    } ?: ""
}

internal fun blurb(a: ActionType) = when (a) {
    ActionType.CLICK -> "Tap a label, text or view id"
    ActionType.SCROLL_FORWARD -> "Scroll a list or the screen forward"
    ActionType.SCROLL_BACKWARD -> "Scroll back"
    ActionType.WAIT -> "Pause for some milliseconds"
    ActionType.LAUNCH_APP -> "Open an app"
    ActionType.SCREENSHOT -> "Save a screenshot to the Library"
    ActionType.NOTIFY -> "Show a short message on screen"
    ActionType.BACK -> "Press the Back button"
    ActionType.HOME -> "Press the Home button"
    ActionType.STOP -> "End the flow successfully"
    ActionType.SET_VAR -> "Store a value, or count with {n}+1"
    ActionType.READ_TEXT -> "Copy an element's text into a variable"
    ActionType.READ_OCR -> "Read the words on screen into a variable"
}

internal fun blurb(c: ConditionType) = when (c) {
    ConditionType.ELEMENT_EXISTS -> "Yes if the element is on screen"
    ConditionType.ELEMENT_MISSING -> "Yes if the element is not on screen"
    ConditionType.TEXT_EQUALS -> "Yes if the element's text is exactly this"
    ConditionType.TEXT_CONTAINS -> "Yes if the element's text contains this"
    ConditionType.APP_ACTIVE -> "Yes if the app is in front"
    ConditionType.VAR_EQUALS -> "Yes if a variable equals a value"
    ConditionType.VAR_CONTAINS -> "Yes if a variable contains a text"
    ConditionType.VAR_GREATER -> "Yes if a variable is a bigger number"
    ConditionType.VAR_LESS -> "Yes if a variable is a smaller number"
}

// ---------------------------------------------------------------- geometry helpers (content units are dp)

private data class LinkDrag(val from: String, val port: Int, val pos: Offset)

private fun outPos(n: FlowNode, port: Int) = Offset(
    n.x + if (n.kind == NodeKind.CONDITION) FlowGraph.NODE_W * (if (port == 0) 0.3f else 0.7f) else FlowGraph.NODE_W / 2f,
    n.y + FlowGraph.NODE_H
)

private fun inPos(n: FlowNode) = Offset(n.x + FlowGraph.NODE_W / 2f, n.y)

private fun DrawScope.edge(p0: Offset, p1: Offset, color: Color, width: Float) {
    val dy = max(abs(p1.y - p0.y) * 0.5f, 36f * density)
    val path = Path().apply { moveTo(p0.x, p0.y); cubicTo(p0.x, p0.y + dy, p1.x, p1.y - dy, p1.x, p1.y) }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
    val a = 6f * density
    drawPath(Path().apply { moveTo(p1.x, p1.y); lineTo(p1.x - a * 0.8f, p1.y - a * 1.5f); lineTo(p1.x + a * 0.8f, p1.y - a * 1.5f); close() }, color)
}

/** The flow's name in the top bar: plain title text, editable by tapping it, with a small pencil as the hint. Left empty, the flow is saved under its suggested name. */
@Composable
private fun EditableFlowTitle(value: String, placeholder: String, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val titleStyle = MaterialTheme.typography.titleLarge
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = titleStyle.copy(color = cs.onBackground),
            cursorBrush = SolidColor(cs.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Sentences),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.weight(1f, fill = false).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Flow name. Tap to rename." },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = titleStyle, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Outlined.Edit, "Rename", Modifier.size(16.dp), tint = if (focused) cs.primary else cs.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- editor

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FlowEditor(initial: Workflow, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val dens = LocalDensity.current.density
    var apps by remember { mutableStateOf(Core.store.selectedApps.toList()) }
    fun app(p: String) = appLabel(ctx, p)

    DisposableEffect(Unit) { EditorState.open = true; onDispose { EditorState.open = false } }

    val startGraph = remember { initial.graph ?: FlowGraph.fromLegacy(initial) }
    val initialMeta = remember { initial.copy(steps = emptyList(), branches = emptyList(), graph = null) }
    var meta by remember { mutableStateOf(initialMeta) }
    val existing = remember { Core.workflows.value.any { it.id == initial.id } }
    // A flow nobody renamed is saved as "Flow 1", "Flow 2", ... so it never ends up unnamed.
    val suggestedName = remember { Core.suggestFlowName() }
    fun fallbackName() = if (initial.name.isNotBlank()) initial.name else Core.suggestFlowName()
    var graph by remember { mutableStateOf(startGraph) }

    fun compile(): Workflow {
        val t = graph.trigger()
        return meta.copy(
            trigger = t?.trigger ?: TriggerType.MANUAL,
            triggerValue = if (t != null && (t.trigger == TriggerType.TEXT_DETECTED || t.trigger == TriggerType.ELEMENT_APPEARS || t.trigger == TriggerType.LOCATION_ARRIVE || t.trigger == TriggerType.LOCATION_LEAVE)) t.value else "",
            steps = emptyList(), branches = emptyList(), graph = graph, schema = 2
        )
    }

    var baseline by remember { mutableStateOf(if (existing && initial.graph != null && initial.schema >= 2) compile() else null) }
    val dirty = if (baseline != null) compile() != baseline else (graph != startGraph || meta != initialMeta || (!existing && startGraph.nodes.size > 1))

    // undo / redo
    val undo = remember { mutableStateListOf<FlowGraph>() }
    val redo = remember { mutableStateListOf<FlowGraph>() }
    fun checkpoint() { undo.add(graph); if (undo.size > 80) undo.removeAt(0); redo.clear() }

    var selected by remember { mutableStateOf<String?>(null) }
    var sheetFor by remember { mutableStateOf<String?>(null) }
    var addAt by remember { mutableStateOf<AddTarget?>(null) }
    var viewMode by remember { mutableIntStateOf(Core.store.flowEditorView) }   // 0 Steps, 1 Canvas
    var reveal by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var revealCount by remember { mutableIntStateOf(0) }
    var appPick by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var showApps by remember { mutableStateOf(false) }
    var appsBefore by remember { mutableStateOf(emptySet<String>()) }
    var showSettings by remember { mutableStateOf(false) }
    var showIssues by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<LinkDrag?>(null) }

    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    val activeFlow by Core.activeWorkflowId.collectAsStateWithLifecycle()
    val activeNode by Core.activeNodeId.collectAsStateWithLifecycle()
    val states by Core.nodeStates.collectAsStateWithLifecycle()
    val runs by Core.runs.collectAsStateWithLifecycle()
    val running = activeFlow == meta.id

    val issues = remember(graph, meta.targetPackage) { graph.issues(compile(), Core.store.selectedApps) }
    val blocking = issues.filter { it.blocking }
    val issueNodes = blocking.mapNotNull { it.nodeId }.toSet()

    fun fit() {
        if (viewport.width == 0 || graph.nodes.isEmpty()) return
        val minX = graph.nodes.minOf { it.x }; val minY = graph.nodes.minOf { it.y }
        val maxX = graph.nodes.maxOf { it.x } + FlowGraph.NODE_W; val maxY = graph.nodes.maxOf { it.y } + FlowGraph.NODE_H
        val w = (maxX - minX) * dens; val h = (maxY - minY) * dens
        val pad = 40f * dens
        val s = min((viewport.width - 2 * pad) / w, (viewport.height - 2 * pad) / h).coerceIn(0.4f, 1.1f)
        scale = s
        pan = Offset(viewport.width / 2f - (minX * dens + w / 2f) * s, viewport.height / 2f - (minY * dens + h / 2f) * s)
    }
    fun focus(id: String) {
        val n = graph.node(id) ?: return
        selected = id
        pan = Offset(viewport.width / 2f - (n.x + FlowGraph.NODE_W / 2f) * dens * scale, viewport.height / 2f - (n.y + FlowGraph.NODE_H / 2f) * dens * scale)
    }
    var fitted by remember { mutableStateOf(false) }
    LaunchedEffect(viewport) { if (viewport.width > 0 && !fitted) { fitted = true; fit() } }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    fun save(close: Boolean): Boolean {
        if (meta.name.isBlank()) meta = meta.copy(name = fallbackName())
        val w = compile()
        val bad = w.graph!!.issues(w, Core.store.selectedApps).count { it.blocking }
        val final = if (bad > 0 && w.enabled) w.copy(enabled = false) else w
        Core.saveWorkflow(final)
        meta = meta.copy(enabled = final.enabled)
        baseline = compile()
        if (bad > 0) toast(if (w.enabled) "Saved and switched off: $bad problem(s) to fix." else "Saved. $bad problem(s) to fix.")
        if (close) onClose()
        return true
    }

    fun requestClose() { if (dirty) confirmClose = true else onClose() }
    BackHandler { requestClose() }

    fun fixFirst() {
        val id = blocking.firstOrNull()?.nodeId
        if (id == null) { showIssues = true; return }
        if (viewMode == 0) { revealCount++; reveal = id to revealCount } else { focus(id); sheetFor = id }
    }

    fun testRun() {
        if (blocking.isNotEmpty()) { fixFirst(); return }
        val w = compile()
        val err = AutomationEngine.validate(w)
        if (err != null) { toast(err); return }
        if (!EngineControl.ensure(ctx, Engine.AUTOMATION, "Running a flow needs the Automation and Accessibility engines.")) return
        selected = null
        AutomationEngine.run(w, manual = true)
    }

    /** Adds a node after [parent]'s [port]. Inserting in the middle keeps the rest of the flow connected after it. */
    fun createNode(parent: String?, port: Int, kind: NodeKind, cond: Condition?, step: Step?) {
        checkpoint()
        val p = parent?.let { graph.node(it) }
        val old = if (p != null) graph.target(p.id, port) else null
        var base = graph
        var x: Float; var y: Float
        if (p != null) {
            x = p.x + if (p.kind == NodeKind.CONDITION) (if (port == 0) -(FlowGraph.NODE_W / 2f + 16f) else (FlowGraph.NODE_W / 2f + 16f)) else 0f
            y = p.y + FlowGraph.NODE_H + 56f
            if (old != null) {
                val moving = base.reachableFrom(old) + old
                val shift = FlowGraph.NODE_H + 56f
                base = base.copy(nodes = base.nodes.map { if (it.id in moving) it.copy(y = it.y + shift) else it })
            }
        } else {
            var cx = (viewport.width / 2f - pan.x) / scale / dens - FlowGraph.NODE_W / 2f
            var cy = (viewport.height / 2f - pan.y) / scale / dens - FlowGraph.NODE_H / 2f
            while (graph.nodes.any { abs(it.x - cx) < 24f && abs(it.y - cy) < 24f }) { cx += 28f; cy += 28f }
            x = cx; y = cy
        }
        val n = FlowNode(FlowGraph.newId(), kind, max(0f, x), max(0f, y), condition = cond, step = step)
        var g = base.add(n)
        if (p != null && port in 0 until p.ports) {
            g = g.connect(p.id, port, n.id)
            if (old != null) {
                if (n.ports > 0 && g.canConnect(n.id, 0, old) == null) g = g.connect(n.id, 0, old)
                else toast("The steps after this one are no longer connected.")
            }
        }
        graph = g; selected = n.id; addAt = null
        if (viewMode == 1) { sheetFor = n.id; focus(n.id) }
    }

    fun tailOfMain(): FlowNode? {
        var cur = graph.trigger() ?: return null
        val seen = HashSet<String>()
        while (seen.add(cur.id)) { cur = graph.next(cur.id, 0) ?: break }
        return cur
    }

    fun openAdd() {
        val sel = if (viewMode == 1) selected?.let { graph.node(it) } else null
        if (sel != null) {
            val port = (0 until sel.ports).firstOrNull { graph.target(sel.id, it) == null }
            if (port != null) { addAt = AddTarget(sel.id, port); return }
        }
        val tail = tailOfMain()
        val port = tail?.let { t -> (0 until t.ports).firstOrNull { graph.target(t.id, it) == null } }
        addAt = if (tail != null && port != null) AddTarget(tail.id, port) else AddTarget(null, 0)
    }

    fun deleteNode(id: String) {
        val n = graph.node(id) ?: return
        if (n.kind == NodeKind.TRIGGER) { toast("A flow needs a trigger. Change its type instead."); return }
        checkpoint()
        // deleting a step in the middle joins its neighbours back together
        val incoming = graph.edges.filter { it.to == id }
        val next = if (n.kind == NodeKind.ACTION) graph.target(id, 0) else null
        var g = graph.remove(id)
        if (next != null) incoming.forEach { e -> if (g.canConnect(e.from, e.port, next) == null) g = g.connect(e.from, e.port, next) }
        graph = g
        if (selected == id) selected = null; if (sheetFor == id) sheetFor = null
    }

    fun attachLoose(id: String) {
        val reach = graph.trigger()?.let { graph.reachableFrom(it.id) + it.id } ?: emptySet()
        val slot = graph.nodes.filter { it.id in reach }.reversed().firstNotNullOfOrNull { n ->
            (0 until n.ports).firstOrNull { p -> graph.target(n.id, p) == null && graph.canConnect(n.id, p, id) == null }?.let { n.id to it }
        }
        if (slot == null) { toast("No free spot. Link it on the Canvas."); return }
        checkpoint(); graph = graph.connect(slot.first, slot.second, id)
    }

    fun finishLink() {
        val l = link ?: return
        link = null
        val target = graph.nodes.firstOrNull { it.id != l.from && l.pos.x in (it.x - 8f)..(it.x + FlowGraph.NODE_W + 8f) && l.pos.y in (it.y - 8f)..(it.y + FlowGraph.NODE_H + 8f) } ?: return
        val why = graph.canConnect(l.from, l.port, target.id)
        if (why != null) { toast(why); return }
        checkpoint(); graph = graph.connect(l.from, l.port, target.id)
    }

    val okC = Semantic.ok(mode); val warnC = Semantic.warn(mode); val dangerC = Semantic.danger(mode)
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val outline = MaterialTheme.colorScheme.outline

    val host = FlowHost(
        graph = graph, meta = meta, apps = apps, appName = ::app, issueNodes = issueNodes, states = states, activeNode = activeNode, running = running,
        onNode = { checkpoint(); graph = graph.update(it) },
        onFlow = { meta = it },
        onLink = { id, port, target -> checkpoint(); graph = if (target == null) graph.disconnect(id, port) else graph.connect(id, port, target) },
        onDuplicate = { id ->
            checkpoint(); val (g, nid) = graph.duplicate(id)
            if (nid == null) toast("The trigger cannot be duplicated.") else { graph = g; selected = nid; sheetFor = null }
        },
        onDelete = { deleteNode(it) },
        onAdd = { p, port -> addAt = AddTarget(p, port) },
        onAttachLoose = { attachLoose(it) },
        addApp = { cb -> appsBefore = Core.store.selectedApps; appPick = cb; showApps = true }
    )
    val tick = rememberTick(1500)
    val engineReady = remember(tick) { EngineControl.ready(ctx, Engine.AUTOMATION) && EngineControl.ready(ctx, Engine.ACCESSIBILITY) }
    val hasSteps = graph.nodes.any { it.kind != NodeKind.TRIGGER }

    Column(Modifier.fillMaxSize()) {
        AvTopBarCustom({ EditableFlowTitle(meta.name, if (initial.name.isNotBlank()) initial.name else suggestedName) { meta = meta.copy(name = it.take(60)) } }, { requestClose() }) {
            IconButton(onClick = { if (undo.isNotEmpty()) { val prev = undo.removeAt(undo.lastIndex); redo.add(graph); graph = prev; selected = null } }, enabled = undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
            IconButton(onClick = { if (redo.isNotEmpty()) { val nxt = redo.removeAt(redo.lastIndex); undo.add(graph); graph = nxt; selected = null } }, enabled = redo.isNotEmpty()) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo") }
            IconButton(onClick = { showHistory = true }) { Icon(Icons.Outlined.History, "Run history") }
            TextButton(onClick = { save(false) }, enabled = dirty) { Text("Save") }
        }

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            SegmentedButton(selected = viewMode == 0, onClick = { viewMode = 0; Core.store.flowEditorView = 0 }, shape = SegmentedButtonDefaults.itemShape(0, 2),
                icon = { Icon(Icons.Outlined.FormatListNumbered, null, Modifier.size(18.dp)) }) { Text("Steps") }
            SegmentedButton(selected = viewMode == 1, onClick = { viewMode = 1; Core.store.flowEditorView = 1 }, shape = SegmentedButtonDefaults.itemShape(1, 2),
                icon = { Icon(Icons.Outlined.AccountTree, null, Modifier.size(18.dp)) }) { Text("Canvas") }
        }

        if (viewMode == 0) StepsView(
            host, reveal, needsStep = !hasSteps,
            onTemplate = { t ->
                checkpoint()
                val (g, app) = t.build(graph, apps.singleOrNull() ?: "")
                graph = g
                if (app.isNotBlank()) meta = meta.copy(targetPackage = app)
            },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) else Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().background(MaterialTheme.colorScheme.background)
                .onSizeChanged { viewport = it }
        ) {
            // dotted grid that follows pan and zoom
            Canvas(Modifier.fillMaxSize()) {
                val step = 24f * density * scale
                if (step > 10f) {
                    val ox = ((pan.x % step) + step) % step; val oy = ((pan.y % step) + step) % step
                    var x = ox
                    while (x < size.width) { var y = oy; while (y < size.height) { drawCircle(outline.copy(alpha = 0.55f), 1.4f * density, Offset(x, y)); y += step }; x += step }
                }
            }
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val c = (down.position - pan) / (scale * dens)
                            val onCard = graph.nodes.any { c.x in (it.x - 20f)..(it.x + FlowGraph.NODE_W + 20f) && c.y in (it.y - 20f)..(it.y + FlowGraph.NODE_H + 24f) }
                            if (onCard) {
                                // a card or one of its ports owns this touch: the canvas must never pan because of it
                                do { val ev = awaitPointerEvent() } while (ev.changes.any { it.pressed })
                                return@awaitEachGesture
                            }
                            var past = false; var zoomed = 1f; var travel = Offset.Zero
                            val slop = viewConfiguration.touchSlop
                            do {
                                val ev = awaitPointerEvent()
                                if (ev.changes.any { it.isConsumed }) break
                                val z = ev.calculateZoom(); val p = ev.calculatePan(); val cen = ev.calculateCentroid(useCurrent = false)
                                if (!past) { zoomed *= z; travel += p; if (travel.getDistance() > slop || abs(1f - zoomed) > 0.03f) past = true }
                                if (past) {
                                    if (z != 1f || p != Offset.Zero) {
                                        val ns = (scale * z).coerceIn(0.4f, 2f); val f = ns / scale
                                        pan = cen - (cen - pan) * f + p; scale = ns
                                    }
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (!past) selected = null
                        }
                    }
            ) {
                val cw = (graph.nodes.maxOfOrNull { it.x } ?: 0f) + FlowGraph.NODE_W + 240f
                val ch = (graph.nodes.maxOfOrNull { it.y } ?: 0f) + FlowGraph.NODE_H + 240f
                // The canvas is larger than the screen. requiredSize alone centres an oversized child, so every time
                // a dragged card became the farthest one the canvas grew and ALL cards slid by half the growth.
                // Pinning it to the top-left keeps every card still while another is dragged.
                Box(
                    Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(cw.dp, ch.dp).graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y
                    }
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        fun px(o: Offset) = Offset(o.x * density, o.y * density)
                        graph.edges.forEach { e ->
                            val a = graph.node(e.from) ?: return@forEach
                            val b = graph.node(e.to) ?: return@forEach
                            val walked = states[e.from] == AutomationEngine.NODE_OK && (states.containsKey(e.to) || activeNode == e.to)
                            val col = when {
                                walked -> primary
                                a.kind == NodeKind.CONDITION && e.port == 0 -> okC.copy(alpha = 0.9f)
                                a.kind == NodeKind.CONDITION -> warnC.copy(alpha = 0.9f)
                                else -> muted.copy(alpha = 0.8f)
                            }
                            edge(px(outPos(a, e.port)), px(inPos(b)), col, (if (walked) 3f else 2f) * density)
                        }
                        link?.let { l -> graph.node(l.from)?.let { a -> edge(px(outPos(a, l.port)), px(l.pos), primary, 2.5f * density) } }
                    }

                    graph.nodes.forEachIndexed { idx, n ->
                        val isSel = selected == n.id
                        val col = when (n.kind) { NodeKind.TRIGGER -> okC; NodeKind.CONDITION -> warnC; NodeKind.ACTION -> primary }
                        val shape = when (n.kind) {
                            NodeKind.TRIGGER -> RoundedCornerShape(28.dp, 28.dp, 10.dp, 10.dp)
                            NodeKind.CONDITION -> CutCornerShape(14.dp)
                            NodeKind.ACTION -> RoundedCornerShape(12.dp)
                        }
                        val st = states[n.id]
                        val isActive = running && activeNode == n.id
                        val border = when {
                            isActive -> primary
                            st == AutomationEngine.NODE_FAILED -> dangerC
                            isSel -> col
                            n.id in issueNodes -> warnC
                            else -> outline
                        }
                        Box(
                            Modifier.offset { IntOffset((n.x * dens).roundToInt(), (n.y * dens).roundToInt()) }
                                .size(FlowGraph.NODE_W.dp, FlowGraph.NODE_H.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
                                .border(if (isSel || isActive) 2.5.dp else 1.dp, border, shape)
                                .pointerInput(n.id) { detectTapGestures(onTap = { selected = n.id; sheetFor = n.id }) }
                                .pointerInput(n.id) {
                                    detectDragGestures(
                                        onDragStart = { checkpoint(); selected = n.id },
                                        onDrag = { change, d ->
                                            change.consume()
                                            graph.node(n.id)?.let { cur ->
                                                graph = graph.update(cur.copy(x = (cur.x + d.x / dens).coerceIn(0f, 4000f), y = (cur.y + d.y / dens).coerceIn(0f, 4000f)))
                                            }
                                        }
                                    )
                                }
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(32.dp).background(col.copy(alpha = 0.18f), CircleShape), Alignment.Center) {
                                    Icon(nodeIcon(n), null, tint = col, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("${idx + 1} · ${nodeTitle(n)}", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(nodeSummary(n, compile(), ::app), fontSize = 11.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                when {
                                    isActive -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    st == AutomationEngine.NODE_OK -> Icon(Icons.Outlined.CheckCircle, "Done", tint = okC, modifier = Modifier.size(18.dp))
                                    st == AutomationEngine.NODE_FAILED -> Icon(Icons.Outlined.ErrorOutline, "Failed", tint = dangerC, modifier = Modifier.size(18.dp))
                                    st == AutomationEngine.NODE_SKIPPED -> Icon(Icons.Outlined.Block, "Skipped", tint = muted, modifier = Modifier.size(18.dp))
                                    n.id in issueNodes -> Icon(Icons.Outlined.ErrorOutline, "Needs attention", tint = warnC, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        // input port
                        if (n.kind != NodeKind.TRIGGER) {
                            val ip = inPos(n)
                            Box(Modifier.offset { IntOffset(((ip.x - 5f) * dens).roundToInt(), ((ip.y - 5f) * dens).roundToInt()) }.size(10.dp).background(MaterialTheme.colorScheme.background, CircleShape).border(2.dp, muted, CircleShape))
                        }
                        // output ports
                        for (port in 0 until n.ports) {
                            val op = outPos(n, port)
                            val connected = graph.target(n.id, port) != null
                            val pc = if (n.kind == NodeKind.CONDITION) (if (port == 0) okC else warnC) else muted
                            Box(
                                Modifier.offset { IntOffset(((op.x - 16f) * dens).roundToInt(), ((op.y - 16f) * dens).roundToInt()) }.size(32.dp)
                                    .pointerInput(n.id, port) {
                                        detectDragGestures(
                                            onDragStart = { link = LinkDrag(n.id, port, op) },
                                            onDrag = { change, d -> change.consume(); link = link?.let { it.copy(pos = it.pos + Offset(d.x / dens, d.y / dens)) } },
                                            onDragEnd = { finishLink() },
                                            onDragCancel = { link = null }
                                        )
                                    },
                                Alignment.Center
                            ) {
                                Box(Modifier.size(14.dp).background(if (connected) pc else MaterialTheme.colorScheme.background, CircleShape).border(2.dp, pc, CircleShape))
                            }
                            if (n.kind == NodeKind.CONDITION) {
                                Text(if (port == 0) "Yes" else "No", fontSize = 10.sp, color = pc, modifier = Modifier.offset { IntOffset(((op.x + 10f) * dens).roundToInt(), ((op.y + 2f) * dens).roundToInt()) })
                            }
                        }
                    }

                    // quick actions above the selected node
                    selected?.let { id -> graph.node(id) }?.let { n ->
                        Row(
                            Modifier.offset { IntOffset(((n.x + FlowGraph.NODE_W / 2f - 54f) * dens).roundToInt(), ((n.y - 44f) * dens).roundToInt()) }
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(20.dp)).padding(horizontal = 2.dp)
                        ) {
                            IconButton(onClick = { sheetFor = n.id }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.Edit, "Edit node", Modifier.size(18.dp)) }
                            IconButton(onClick = {
                                checkpoint(); val (g, nid) = graph.duplicate(n.id)
                                if (nid == null) toast("The trigger cannot be duplicated.") else { graph = g; selected = nid }
                            }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ContentCopy, "Duplicate node", Modifier.size(18.dp)) }
                            IconButton(onClick = { deleteNode(n.id) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.Delete, "Delete node", Modifier.size(18.dp), tint = dangerC) }
                        }
                    }
                }
            }

            // minimap
            if (graph.nodes.size > 3 && viewport.width > 0) {
                val minX = graph.nodes.minOf { it.x }; val minY = graph.nodes.minOf { it.y }
                val extW = graph.nodes.maxOf { it.x } + FlowGraph.NODE_W - minX; val extH = graph.nodes.maxOf { it.y } + FlowGraph.NODE_H - minY
                val mw = 112f; val mh = 84f
                val m = min(mw / extW, mh / extH)
                fun moveTo(o: Offset) {
                    val cx = o.x / dens / m + minX; val cy = o.y / dens / m + minY
                    pan = Offset(viewport.width / 2f - cx * dens * scale, viewport.height / 2f - cy * dens * scale)
                }
                Canvas(
                    Modifier.align(Alignment.BottomStart).padding(10.dp).size(mw.dp, mh.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f), RoundedCornerShape(8.dp))
                        .border(1.dp, outline, RoundedCornerShape(8.dp))
                        .pointerInput(graph.nodes.size) { detectTapGestures { moveTo(it) } }
                        .pointerInput(graph.nodes.size) { detectDragGestures { c, _ -> c.consume(); moveTo(c.position) } }
                ) {
                    val k = m * density
                    graph.edges.forEach { e ->
                        val a = graph.node(e.from); val b = graph.node(e.to)
                        if (a != null && b != null) drawLine(muted.copy(alpha = 0.5f), Offset((outPos(a, e.port).x - minX) * k, (outPos(a, e.port).y - minY) * k), Offset((inPos(b).x - minX) * k, (inPos(b).y - minY) * k), 1f * density)
                    }
                    graph.nodes.forEach { n ->
                        val c = when (n.kind) { NodeKind.TRIGGER -> okC; NodeKind.CONDITION -> warnC; NodeKind.ACTION -> primary }
                        drawRect(c, Offset((n.x - minX) * k, (n.y - minY) * k), Size(FlowGraph.NODE_W * k, FlowGraph.NODE_H * k))
                    }
                    val vx = (-pan.x / scale / dens - minX) * k; val vy = (-pan.y / scale / dens - minY) * k
                    drawRect(primary, Offset(vx, vy), Size(viewport.width / scale / dens * k, viewport.height / scale / dens * k), style = Stroke(1.5f * density))
                }
            }

            if (running) {
                val n = activeNode?.let { graph.node(it) }
                Surface(Modifier.align(Alignment.TopCenter).padding(10.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, tonalElevation = 3.dp) {
                    Text(if (n != null) "Running: ${nodeTitle(n)}" else "Running", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
                }

        // status bar: one line saying what to do next, and Test run always in reach
        val hintAction: () -> Unit
        val hintText: String
        val hintLevel: Int
        when {
            running -> { hintText = "Running. Emergency stop is always available."; hintLevel = 2; hintAction = {} }
            !hasSteps -> { hintText = "1 step needed. Tap the highlighted + to add it."; hintLevel = 1; hintAction = { openAdd() } }
            blocking.isNotEmpty() -> { hintText = "${blocking.size} to fix: ${blocking.first().message}"; hintLevel = 1; hintAction = { fixFirst() } }
            !engineReady -> {
                hintText = "Ready to build. Turn on automation to run it."; hintLevel = 2
                hintAction = { EngineControl.ensure(ctx, Engine.AUTOMATION, "Running a flow needs the Automation and Accessibility engines.") }
            }
            else -> { hintText = "Ready. Tap Test run to try it."; hintLevel = 0; hintAction = {} }
        }
        FlowStatusBar(hintText, hintLevel, running, onHint = hintAction) { if (running) Core.emit(CoreEvent.EmergencyStop) else testRun() }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                ToolbarButton(Icons.Outlined.Add, "Add") { openAdd() }
                if (viewMode == 1) {
                    ToolbarButton(Icons.Outlined.AutoFixHigh, "Tidy") { checkpoint(); graph = graph.autoLayout(); fit() }
                    ToolbarButton(Icons.Outlined.FitScreen, "Fit") { fit() }
                }
                ToolbarButton(Icons.Outlined.FactCheck, "Check", badge = if (blocking.isNotEmpty()) blocking.size else null) { showIssues = true }
                ToolbarButton(Icons.Outlined.Tune, "Flow") { showSettings = true }
            }
        }
    }

    // ---------------------------------------------------------------- sheets and dialogs

    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("Save changes?") },
        text = { Text("This flow has changes that are not saved.") },
        confirmButton = { TextButton(onClick = { confirmClose = false; save(true) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmClose = false }) { Text("Keep editing") }
                TextButton(onClick = { confirmClose = false; onClose() }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            }
        }
    )

    if (showApps) {
        fun closeApps() {
            showApps = false
            apps = Core.store.selectedApps.toList()
            (Core.store.selectedApps - appsBefore).firstOrNull()?.let { appPick?.invoke(it) }
            appPick = null
        }
        Dialog(onDismissRequest = { closeApps() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SupportedAppsScreen(onBack = { closeApps() }) }
        }
    }

    sheetFor?.let { id ->
        val node = graph.node(id)
        if (node == null) sheetFor = null else {
            ModalBottomSheet(onDismissRequest = { sheetFor = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
                var more by remember(id) { mutableStateOf(false) }
                Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
                    StepCard(node, host, more, { more = !more })
                }
            }
        }
    }

    addAt?.let { t -> AddStepSheet(onDismiss = { addAt = null }) { k, c, st -> createNode(t.parent, t.port, k, c, st) } }

    if (showIssues) ModalBottomSheet(onDismissRequest = { showIssues = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text("Check", style = MaterialTheme.typography.titleLarge)
            if (issues.isEmpty()) {
                Text("No problems found. This flow is ready to run.", style = MaterialTheme.typography.bodyMedium, color = okC, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                Text("${blocking.size} to fix, ${issues.size - blocking.size} note(s).", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
                Group {
                    issues.forEachIndexed { i, it ->
                        if (i > 0) RowDivider()
                        ListRow(it.message, it.nodeId?.let { nid -> graph.node(nid)?.let { n -> "${graph.nodes.indexOf(n) + 1} · ${nodeTitle(n)}" } },
                            if (it.blocking) Icons.Outlined.ErrorOutline else Icons.Outlined.Info,
                            onClick = it.nodeId?.let { nid -> { showIssues = false; focus(nid) } })
                    }
                }
            }
            if (initial.graph == null && existing && baseline == null) Text("Converted from an older flow. It runs as before until you save.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 12.dp))
        }
    }

    if (showHistory) ModalBottomSheet(onDismissRequest = { showHistory = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text("Run history", style = MaterialTheme.typography.titleLarge)
            val mine = runs.filter { it.workflowId == meta.id || (it.workflowId.isBlank() && it.workflowName == meta.name) }
            if (mine.isEmpty()) Text("This flow has not run yet. Use Test run.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(vertical = 12.dp))
            else Group(Modifier.padding(top = 8.dp)) {
                mine.take(30).forEachIndexed { i, r ->
                    if (i > 0) RowDivider()
                    ListRow(if (r.success) "Completed" else "Failed", "${fmtTime(r.time)} · ${r.detail}",
                        trailing = { StatusChip(if (r.success) "OK" else "Failed", if (r.success) okC else warnC) })
                }
            }
        }
    }

    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var tagText by remember { mutableStateOf(meta.tags.joinToString(", ")) }
        val folders = remember { Core.workflows.value.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted() }
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text("Flow settings", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(meta.name, { meta = meta.copy(name = it.take(60)) }, label = { Text("Name") }, placeholder = { Text(if (initial.name.isNotBlank()) initial.name else suggestedName) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            OutlinedTextField(meta.description, { meta = meta.copy(description = it) }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            OutlinedTextField(meta.folder, { meta = meta.copy(folder = it.take(40)) }, label = { Text("Folder") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            if (folders.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                folders.forEach { f -> AssistChip(onClick = { meta = meta.copy(folder = f) }, label = { Text(f) }) }
            }
            OutlinedTextField(tagText, { tagText = it; meta = meta.copy(tags = it.split(',').map { t -> t.trim().take(24) }.filter { t -> t.isNotEmpty() }.distinct().take(12)) },
                label = { Text("Tags, separated by commas") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            SectionHeader("Limits")
            Group {
                SliderRow("Timeout", meta.timeoutMs / 1000f, 5f..300f, "${meta.timeoutMs / 1000} s") { meta = meta.copy(timeoutMs = it.toLong() * 1000) }
                RowDivider()
                SliderRow("Automatic runs per session (0 = unlimited)", meta.maxRuns.toFloat(), 0f..20f, "${meta.maxRuns}") { meta = meta.copy(maxRuns = it.toInt()) }
            }
            Text("Stops the whole flow if it takes too long.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
        }
    }
}

@Composable
private fun ToolbarButton(icon: ImageVector, label: String, badge: Int? = null, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BadgedBox(badge = { if (badge != null) Badge { Text("$badge") } }) { Icon(icon, null, Modifier.size(22.dp)) }
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun FlowStatusBar(text: String, level: Int, running: Boolean, onHint: () -> Unit, onRun: () -> Unit) {
    val mode = themeMode()
    val dot = when (level) { 0 -> Semantic.ok(mode); 1 -> Semantic.warn(mode); else -> MaterialTheme.colorScheme.onSurfaceVariant }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(text, Modifier.weight(1f).clickable(onClick = onHint).padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onRun, shape = RoundedCornerShape(50),
                colors = if (running) ButtonDefaults.buttonColors(containerColor = Semantic.danger(mode), contentColor = Color.White) else ButtonDefaults.buttonColors()
            ) {
                Icon(if (running) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (running) "Stop" else "Test run")
            }
        }
    }
}

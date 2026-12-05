package com.avoenix.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.automation.SystemTriggers
import com.avoenix.app.core.*
import java.util.UUID

// =====================================================================================================
// The Steps view of the flow editor. It reads and edits the very same FlowGraph the Canvas draws, so
// switching between the two never loses anything. Each card is a plain sentence; the highlighted words
// are the parts you can change, each opening a small picker.
// =====================================================================================================

/** Everything the cards need from the editor, so the cards themselves stay free of editor state. */
internal class FlowHost(
    val graph: FlowGraph,
    val meta: Workflow,
    val apps: List<String>,
    val appName: (String) -> String,
    val issueNodes: Set<String>,
    val states: Map<String, Int>,
    val activeNode: String?,
    val running: Boolean,
    val onNode: (FlowNode) -> Unit,
    val onFlow: (Workflow) -> Unit,
    val onLink: (nodeId: String, port: Int, target: String?) -> Unit,
    val onDuplicate: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onAdd: (parent: String?, port: Int) -> Unit,
    val onAttachLoose: (String) -> Unit,
    /** Opens the Supported Apps list on top of the editor and reports the app that was added. */
    val addApp: (onAdded: (String) -> Unit) -> Unit
)

// ----------------------------------------------------------------- wording

internal fun TriggerType.phrase() = when (this) {
    TriggerType.MANUAL -> "I press Run"; TriggerType.APP_OPENED -> "An app opens"
    TriggerType.ELEMENT_APPEARS -> "An element appears"; TriggerType.TEXT_DETECTED -> "Some text appears"
    TriggerType.CHARGING_STARTED -> "I plug in the charger"; TriggerType.CHARGING_STOPPED -> "I unplug the charger"
    TriggerType.WIFI_CONNECTED -> "Wi-Fi connects"; TriggerType.WIFI_DISCONNECTED -> "Wi-Fi disconnects"
    TriggerType.BLUETOOTH_CONNECTED -> "Bluetooth connects"; TriggerType.BLUETOOTH_DISCONNECTED -> "Bluetooth disconnects"
    TriggerType.LOCATION_ARRIVE -> "I arrive at a place"; TriggerType.LOCATION_LEAVE -> "I leave a place"
}

internal fun ConditionType.phrase() = when (this) {
    ConditionType.ELEMENT_EXISTS -> "Something is on screen"; ConditionType.ELEMENT_MISSING -> "Something is not on screen"
    ConditionType.TEXT_EQUALS -> "A text is exactly…"; ConditionType.TEXT_CONTAINS -> "A text contains…"; ConditionType.APP_ACTIVE -> "An app is in front"
    ConditionType.VAR_EQUALS -> "A variable equals…"; ConditionType.VAR_CONTAINS -> "A variable contains…"
    ConditionType.VAR_GREATER -> "A variable is greater than…"; ConditionType.VAR_LESS -> "A variable is less than…"
}

private val ConditionType.isVar get() = name.startsWith("VAR_")
private fun cleanName(s: String) = s.filter { it.isLetterOrDigit() || it == '_' }.take(24)

internal fun ActionType.phrase() = when (this) {
    ActionType.CLICK -> "Tap something"; ActionType.SCROLL_FORWARD -> "Scroll forward"; ActionType.SCROLL_BACKWARD -> "Scroll back"
    ActionType.WAIT -> "Wait a moment"; ActionType.LAUNCH_APP -> "Open an app"; ActionType.SCREENSHOT -> "Take a screenshot"
    ActionType.NOTIFY -> "Show a message"; ActionType.BACK -> "Go back"; ActionType.HOME -> "Go home"; ActionType.STOP -> "Stop the flow"
    ActionType.SET_VAR -> "Set a variable"; ActionType.READ_TEXT -> "Read an element's text"; ActionType.READ_OCR -> "Read the words on screen"
}

private fun fmtMs(raw: String): String {
    val ms = raw.toLongOrNull() ?: return "1 s"
    return if (ms >= 1000 && ms % 1000 == 0L) "${ms / 1000} s" else "$ms ms"
}

private fun quoted(s: String) = "“$s”"

// ----------------------------------------------------------------- the words

@Composable
private fun Plain(text: String) =
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 3.dp))

/** A changeable part of a sentence. Amber means it still needs a value. */
@Composable
private fun Word(text: String, warn: Boolean = false, onClick: () -> Unit) {
    val c = if (warn) Semantic.warn(themeMode()) else MaterialTheme.colorScheme.primary
    Text(
        text, color = c, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.14f)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** A word that opens a short menu of choices. */
@Composable
private fun <T> PickWord(
    text: String, options: List<T>, label: (T) -> String, warn: Boolean = false,
    extra: List<Pair<String, () -> Unit>> = emptyList(), onPick: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Word(text, warn) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onPick(o) }) }
            if (extra.isNotEmpty()) {
                if (options.isNotEmpty()) HorizontalDivider()
                extra.forEach { (t, a) ->
                    DropdownMenuItem(
                        text = { Text(t, color = MaterialTheme.colorScheme.primary) },
                        leadingIcon = { Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = { open = false; a() }
                    )
                }
            }
        }
    }
}

/** A word that opens a tiny dialog with one text field. */
@Composable
private fun TextWord(
    value: String, placeholder: String, title: String, needed: Boolean, shown: String = quoted(value),
    numeric: Boolean = false, max: Int = 120, onValue: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Word(if (value.isBlank()) placeholder else shown, warn = value.isBlank() && needed) { open = true }
    if (open) {
        var t by remember { mutableStateOf(value) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    t, { t = if (numeric) it.filter { ch -> ch.isDigit() }.take(5) else it.take(max) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text)
                )
            },
            confirmButton = { TextButton(onClick = { open = false; onValue(t.trim()) }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }
        )
    }
}

/** A word that opens the place chooser (name, position, size) for the "I arrive at / leave" triggers. */
@Composable
private fun PlaceWord(value: String, onValue: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val place = Place.parse(value)
    Word(place?.let { it.name.ifBlank { "a chosen place" } } ?: "choose a place", warn = place == null) { open = true }
    if (open) PlaceDialog(place, onDismiss = { open = false }) { onValue(it.encode()); open = false }
}

@Composable
private fun PlaceDialog(initial: Place?, onDismiss: () -> Unit, onSave: (Place) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var lat by remember { mutableStateOf(initial?.let { "%.5f".format(java.util.Locale.US, it.lat) } ?: "") }
    var lng by remember { mutableStateOf(initial?.let { "%.5f".format(java.util.Locale.US, it.lng) } ?: "") }
    var radius by remember { mutableStateOf((initial?.radiusM ?: Place.DEFAULT_RADIUS).toFloat()) }
    var note by remember { mutableStateOf("") }
    var hasPerm by remember { mutableStateOf(SystemTriggers.hasLocationPermission(ctx)) }

    fun useHere() {
        val l = SystemTriggers.lastKnown(ctx)
        if (l == null) note = "No location is known yet. Open a maps app for a moment, then try again."
        else { lat = "%.5f".format(java.util.Locale.US, l.latitude); lng = "%.5f".format(java.util.Locale.US, l.longitude); note = "Using your last known location." }
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hasPerm = r.values.any { it } || SystemTriggers.hasLocationPermission(ctx)
        if (hasPerm) useHere() else note = "Location permission was not given."
    }
    val parsed = Place.parse("$lat,$lng,${radius.toInt()}|$name")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a place") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The place is compared with your phone's location on the phone. It is saved only inside this flow and never sent anywhere.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(lat, { lat = it.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(11) }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(lng, { lng = it.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(11) }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    if (SystemTriggers.hasLocationPermission(ctx)) useHere()
                    else ask.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                }, modifier = Modifier.fillMaxWidth()) { Text("Use my current location") }
                Text("Size: ${radius.toInt()} m around the place", style = MaterialTheme.typography.bodyMedium)
                Slider(radius, { radius = it }, valueRange = Place.MIN_RADIUS.toFloat()..1000f)
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (hasPerm) "For this to start by itself while Avoenix is in the background, set the app's location permission to \"Allow all the time\"."
                    else "Location permission is needed for this trigger to start by itself.",
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open the app's permission settings") }
            }
        },
        confirmButton = { TextButton(enabled = parsed != null, onClick = { parsed?.let(onSave) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** The app picker: supported apps, plus a row that adds one without leaving the editor. */
@Composable
private fun AppWord(pkg: String, h: FlowHost, fallback: String = "", blank: String = "choose an app", onPick: (String) -> Unit) {
    val eff = pkg.ifBlank { fallback }
    PickWord(
        text = if (eff.isBlank()) blank else h.appName(eff), options = h.apps, label = { h.appName(it) },
        warn = eff.isBlank() || eff !in h.apps,
        extra = listOf("Add a supported app" to { h.addApp(onPick) }), onPick = onPick
    )
}

// ----------------------------------------------------------------- a card's sentence

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun NodeSentence(n: FlowNode, h: FlowHost) {
    val meta = h.meta
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        when (n.kind) {
            NodeKind.TRIGGER -> {
                val app: @Composable () -> Unit = { AppWord(meta.targetPackage, h) { h.onFlow(meta.copy(targetPackage = it)) } }
                val type: @Composable (String) -> Unit = { t -> PickWord(t, TriggerType.entries, { it.phrase() }) { h.onNode(n.copy(trigger = it)) } }
                when (n.trigger) {
                    TriggerType.MANUAL -> { Plain("When"); type("I press Run") }
                    TriggerType.APP_OPENED -> { Plain("When"); app(); type("opens") }
                    TriggerType.ELEMENT_APPEARS -> {
                        Plain("When"); TextWord(n.value, "an element", "Label of the element", true) { h.onNode(n.copy(value = it)) }
                        type("appears"); Plain("in"); app()
                    }
                    TriggerType.TEXT_DETECTED -> {
                        Plain("When the text"); TextWord(n.value, "…", "Text to detect", true) { h.onNode(n.copy(value = it)) }
                        type("is seen"); Plain("in"); app()
                    }
                    TriggerType.CHARGING_STARTED, TriggerType.CHARGING_STOPPED, TriggerType.WIFI_CONNECTED, TriggerType.WIFI_DISCONNECTED,
                    TriggerType.BLUETOOTH_CONNECTED, TriggerType.BLUETOOTH_DISCONNECTED -> { Plain("When"); type(n.trigger.phrase()) }
                    TriggerType.LOCATION_ARRIVE, TriggerType.LOCATION_LEAVE -> {
                        Plain("When"); type(if (n.trigger == TriggerType.LOCATION_ARRIVE) "I arrive at" else "I leave")
                        PlaceWord(n.value) { h.onNode(n.copy(value = it)) }
                    }
                }
            }
            NodeKind.CONDITION -> {
                val c = n.condition ?: Condition(ConditionType.ELEMENT_EXISTS)
                fun set(x: Condition) = h.onNode(n.copy(condition = x))
                val type: @Composable (String) -> Unit = { t ->
                    PickWord(t, ConditionType.entries, { it.phrase() }) { nt ->
                        set(c.copy(type = nt, value = if ((nt == ConditionType.APP_ACTIVE) != (c.type == ConditionType.APP_ACTIVE) || nt.isVar != c.type.isVar) "" else c.value))
                    }
                }
                Plain("If")
                when (c.type) {
                    ConditionType.ELEMENT_EXISTS, ConditionType.ELEMENT_MISSING -> {
                        TextWord(c.value, "something", "Label, text or view id", true) { set(c.copy(value = it)) }
                        type(if (c.type == ConditionType.ELEMENT_EXISTS) "is on screen" else "is not on screen")
                    }
                    ConditionType.TEXT_EQUALS, ConditionType.TEXT_CONTAINS -> {
                        type(if (c.type == ConditionType.TEXT_EQUALS) "the text is exactly" else "the text contains")
                        TextWord(c.value, "…", "Text", true) { set(c.copy(value = it)) }
                    }
                    ConditionType.APP_ACTIVE -> { AppWord(c.value, h, meta.targetPackage) { set(c.copy(value = it)) }; type("is in front") }
                    ConditionType.VAR_EQUALS, ConditionType.VAR_CONTAINS, ConditionType.VAR_GREATER, ConditionType.VAR_LESS -> {
                        val nm = c.value.substringBefore('=', ""); val ex = c.value.substringAfter('=', "")
                        Plain("the variable")
                        TextWord(nm, "name", "Variable name (letters, digits, _)", true) { set(c.copy(value = cleanName(it) + "=" + ex)) }
                        type(when (c.type) { ConditionType.VAR_EQUALS -> "equals"; ConditionType.VAR_CONTAINS -> "contains"; ConditionType.VAR_GREATER -> "is greater than"; else -> "is less than" })
                        TextWord(ex, "a value", "Value to compare with. {other} uses another variable.", true) { set(c.copy(value = nm + "=" + it)) }
                    }
                }
            }
            NodeKind.ACTION -> {
                val s = n.step ?: Step(ActionType.CLICK)
                fun set(x: Step) = h.onNode(n.copy(step = x))
                val type: @Composable (String) -> Unit = { t ->
                    PickWord(t, ActionType.entries, { it.phrase() }) { a ->
                        set(s.copy(action = a, target = if (a == ActionType.WAIT) "1000" else if (a == s.action) s.target else ""))
                    }
                }
                when (s.action) {
                    ActionType.CLICK -> { type("Tap"); TextWord(s.target, "the button", "Label, text or view id of what to tap", true) { set(s.copy(target = it)) } }
                    ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD -> {
                        type(if (s.action == ActionType.SCROLL_FORWARD) "Scroll forward" else "Scroll back"); Plain("in")
                        TextWord(s.target, "the screen", "Container label or id (leave empty for the whole screen)", false) { set(s.copy(target = it)) }
                    }
                    ActionType.WAIT -> { type("Wait"); TextWord(s.target, "1 s", "Milliseconds, 0 to 60000", true, shown = fmtMs(s.target), numeric = true) { set(s.copy(target = it)) } }
                    ActionType.LAUNCH_APP -> { type("Open"); AppWord(s.target, h, meta.targetPackage) { set(s.copy(target = it)) } }
                    ActionType.SCREENSHOT -> type("Take a screenshot")
                    ActionType.NOTIFY -> { type("Show message"); TextWord(s.target, "a message", "Message", false, max = 120) { set(s.copy(target = it)) } }
                    ActionType.BACK -> type("Go back")
                    ActionType.HOME -> type("Go home")
                    ActionType.STOP -> type("Stop the flow")
                    ActionType.SET_VAR -> {
                        val nm = s.target.substringBefore('=', ""); val vl = s.target.substringAfter('=', "")
                        type("Set"); TextWord(nm, "a variable", "Variable name (letters, digits, _)", true) { set(s.copy(target = cleanName(it) + "=" + vl)) }
                        Plain("to")
                        TextWord(vl, "a value", "Value. {other} uses another variable; {n}+1 counts up.", false, max = 120) { set(s.copy(target = nm + "=" + it)) }
                    }
                    ActionType.READ_TEXT -> {
                        val nm = s.target.substringBefore('=', ""); val sel = s.target.substringAfter('=', "")
                        type("Read the text of"); TextWord(sel, "an element", "Label, text or view id of the element", true) { set(s.copy(target = nm + "=" + it)) }
                        Plain("into"); TextWord(nm, "a variable", "Variable name (letters, digits, _)", true) { set(s.copy(target = cleanName(it) + "=" + sel)) }
                    }
                    ActionType.READ_OCR -> {
                        type("Read the words on screen into")
                        TextWord(s.target.substringBefore('='), "a variable", "Variable name (letters, digits, _)", true) { set(s.copy(target = cleanName(it))) }
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------- one card

@Composable
internal fun StepCard(n: FlowNode, h: FlowHost, expanded: Boolean, onToggle: () -> Unit, compact: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val mode = themeMode()
    val accent = when (n.kind) { NodeKind.TRIGGER -> Semantic.ok(mode); NodeKind.CONDITION -> Semantic.warn(mode); NodeKind.ACTION -> cs.primary }
    val label = when (n.kind) { NodeKind.TRIGGER -> "WHEN"; NodeKind.CONDITION -> "IF"; NodeKind.ACTION -> "THEN" }
    val st = h.states[n.id]
    val active = h.running && h.activeNode == n.id
    val border = when {
        active -> cs.primary
        st == AutomationEngine.NODE_FAILED -> Semantic.danger(mode)
        n.id in h.issueNodes -> Semantic.warn(mode).copy(alpha = 0.55f)
        else -> cs.outline
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerLow, border = BorderStroke(if (active) 2.dp else 1.dp, border)) {
        Column(Modifier.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).background(accent.copy(alpha = 0.18f), CircleShape), Alignment.Center) {
                    Icon(nodeIcon(n), null, tint = accent, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                when {
                    active -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    st == AutomationEngine.NODE_OK -> Icon(Icons.Outlined.CheckCircle, "Done", tint = Semantic.ok(mode), modifier = Modifier.size(18.dp))
                    st == AutomationEngine.NODE_FAILED -> Icon(Icons.Outlined.ErrorOutline, "Failed", tint = Semantic.danger(mode), modifier = Modifier.size(18.dp))
                    st == AutomationEngine.NODE_SKIPPED -> Icon(Icons.Outlined.Block, "Skipped", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(start = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (expanded) "Less" else "More", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            NodeSentence(n, h)
            AnimatedVisibility(expanded) { CardMore(n, h) }
        }
    }
}

/** The advanced part of a card: waits, failure handling, connections, test, duplicate, delete. */
@Composable
private fun CardMore(n: FlowNode, h: FlowHost) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 10.dp)) {
        HorizontalDivider(color = cs.outline)
        Spacer(Modifier.height(8.dp))
        when (n.kind) {
            NodeKind.TRIGGER ->
                Text(
                    if (n.trigger == TriggerType.MANUAL) "Starts when you press Run."
                    else "Runs while this app is in front.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            NodeKind.CONDITION -> Text(blurb((n.condition ?: Condition(ConditionType.ELEMENT_EXISTS)).type), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            NodeKind.ACTION -> {
                val s = n.step ?: Step(ActionType.CLICK)
                Text(blurb(s.action), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (s.action == ActionType.CLICK) {
                    SliderRow("Wait up to for it to appear", s.waitTimeoutMs / 1000f, 1f..60f, "${s.waitTimeoutMs / 1000} s") { h.onNode(n.copy(step = s.copy(waitTimeoutMs = it.toLong() * 1000))) }
                }
                if (s.action != ActionType.STOP && s.action != ActionType.WAIT) {
                    DropdownField("If this step fails", FailureMode.entries, s.onFail, { it.label }, Modifier.padding(top = 8.dp)) { h.onNode(n.copy(step = s.copy(onFail = it))) }
                }
                if (s.action != ActionType.STOP) {
                    SecondaryButton("Test this step", Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Outlined.PlayArrow) {
                        if (EngineControl.ensure(ctx, Engine.AUTOMATION, "Testing needs the Automation and Accessibility engines.")) {
                            AutomationEngine.run(Workflow(UUID.randomUUID().toString(), "Test: ${s.action.short()}", targetPackage = h.meta.targetPackage, steps = listOf(s), timeoutMs = 20_000), manual = true)
                        }
                    }
                }
            }
        }
        if (n.ports > 0) {
            Spacer(Modifier.height(10.dp))
            for (port in 0 until n.ports) {
                val current = h.graph.target(n.id, port)
                val options: List<String?> = listOf<String?>(null) + h.graph.nodes.filter { it.id != n.id && (it.id == current || h.graph.canConnect(n.id, port, it.id) == null) }.map { it.id }
                DropdownField(
                    if (n.kind == NodeKind.CONDITION) (if (port == 0) "If yes, continue with" else "If no, continue with") else "Continue with", options, current,
                    { id -> if (id == null) "Nothing, the flow ends" else h.graph.node(id)?.let { "${h.graph.nodes.indexOf(it) + 1} · ${nodeTitle(it)}" } ?: "Unknown" },
                    Modifier.padding(bottom = 8.dp)
                ) { h.onLink(n.id, port, it) }
            }
        }
        if (n.kind != NodeKind.TRIGGER) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Duplicate", Modifier.weight(1f), Icons.Outlined.ContentCopy) { h.onDuplicate(n.id) }
                DangerButton("Delete", Modifier.weight(1f), Icons.Outlined.Delete) { h.onDelete(n.id) }
            }
        }
    }
}

// ----------------------------------------------------------------- the list

private sealed interface Blk
private class CardBlk(val id: String) : Blk
private class BranchBlk(val id: String, val yes: List<Blk>, val no: List<Blk>) : Blk
private class LinkBlk(val id: String) : Blk

/** Walks the graph from a node into a tree of blocks. A node reached a second time becomes a link, never a copy. */
private fun chain(g: FlowGraph, start: String?, seen: MutableSet<String>): List<Blk> {
    val out = ArrayList<Blk>()
    var cur = start
    while (cur != null) {
        val n = g.node(cur) ?: break
        if (!seen.add(cur)) { out += LinkBlk(cur); break }
        if (n.kind == NodeKind.CONDITION) {
            out += BranchBlk(cur, chain(g, g.target(cur, 0), seen), chain(g, g.target(cur, 1), seen))
            break
        }
        out += CardBlk(cur)
        cur = g.target(cur, 0)
    }
    return out
}

@Composable
private fun Connector(onAdd: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.width(2.dp).height(10.dp).background(MaterialTheme.colorScheme.outline))
        if (onAdd != null) AddStepButton(highlight = false, big = false, onClick = onAdd)
        Box(Modifier.width(2.dp).height(10.dp).background(MaterialTheme.colorScheme.outline))
    }
}

/** The round "+" that adds a step. When the flow still needs one it is filled and gently pulses. */
@Composable
private fun AddStepButton(highlight: Boolean, big: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val pulse by rememberInfiniteTransition(label = "add").animateFloat(
        1f, if (highlight) 1.12f else 1f,
        infiniteRepeatable(tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "scale"
    )
    Box(
        Modifier.size(if (big) 52.dp else 30.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }
            .clip(CircleShape).background(if (highlight) cs.primary else cs.surfaceContainerHighest)
            .border(1.dp, if (highlight) cs.primary else cs.outline, CircleShape)
            .clickable(onClick = onClick),
        Alignment.Center
    ) {
        Icon(Icons.Outlined.Add, "Add a step", tint = if (highlight) cs.onPrimary else cs.primary, modifier = Modifier.size(if (big) 28.dp else 18.dp))
    }
}

@Composable
private fun Blocks(
    list: List<Blk>, tailParent: String?, tailPort: Int, h: FlowHost, compact: Boolean, open: String?, onOpen: (String) -> Unit, needsStep: Boolean
) {
    list.forEachIndexed { i, b ->
        when (b) {
            is CardBlk -> {
                val n = h.graph.node(b.id) ?: return@forEachIndexed
                StepCard(n, h, open == b.id, { onOpen(b.id) }, compact)
                if (i < list.lastIndex) Connector(onAdd = { h.onAdd(b.id, 0) })
            }
            is BranchBlk -> {
                val n = h.graph.node(b.id) ?: return@forEachIndexed
                StepCard(n, h, open == b.id, { onOpen(b.id) }, compact)
                Connector()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Lane("Yes", Semantic.ok(themeMode()), b.yes, b.id, 0, h, open, onOpen, Modifier.weight(1f))
                    Lane("No", Semantic.warn(themeMode()), b.no, b.id, 1, h, open, onOpen, Modifier.weight(1f))
                }
            }
            is LinkBlk -> {
                val n = h.graph.node(b.id)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.SubdirectoryArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Continues at “${n?.let { nodeTitle(it) } ?: "another step"}” above", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    // the "+" at the end of this lane or of the whole flow
    val last = list.lastOrNull()
    val lastNode = (last as? CardBlk)?.let { h.graph.node(it.id) }
    when {
        list.isEmpty() && tailParent != null -> {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { AddStepButton(highlight = false, big = false) { h.onAdd(tailParent, tailPort) } }
        }
        lastNode != null && lastNode.ports > 0 -> {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(2.dp).height(if (compact) 8.dp else 14.dp).background(MaterialTheme.colorScheme.outline))
                AddStepButton(highlight = needsStep && !compact, big = !compact) { h.onAdd(lastNode.id, 0) }
            }
        }
    }
}

@Composable
private fun Lane(
    title: String, color: androidx.compose.ui.graphics.Color, blocks: List<Blk>, cond: String, port: Int, h: FlowHost,
    open: String?, onOpen: (String) -> Unit, modifier: Modifier
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 3.dp)
        )
        Box(Modifier.width(2.dp).height(8.dp).background(MaterialTheme.colorScheme.outline))
        Blocks(blocks, cond, port, h, compact = true, open = open, onOpen = onOpen, needsStep = false)
    }
}

// ----------------------------------------------------------------- starter ideas

internal class FlowTemplate(val title: String, val body: String, val icon: ImageVector, val build: (FlowGraph, String) -> Pair<FlowGraph, String>)

private fun withSteps(g: FlowGraph, trigger: (FlowNode) -> FlowNode, steps: List<Step>, app: String): Pair<FlowGraph, String> {
    val t = g.trigger() ?: return g to app
    var out = g.update(trigger(t))
    var prev = t.id
    steps.forEachIndexed { i, s ->
        val n = FlowNode(FlowGraph.newId(), NodeKind.ACTION, t.x, t.y + (FlowGraph.NODE_H + 56f) * (i + 1), step = s)
        out = out.add(n).connect(prev, 0, n.id)
        prev = n.id
    }
    return out to app
}

internal val flowTemplates = listOf(
    FlowTemplate("When an app opens, do something", "Starts the moment the app comes to the front", Icons.Outlined.RocketLaunch) { g, app ->
        withSteps(g, { it.copy(trigger = TriggerType.APP_OPENED) }, listOf(Step(ActionType.NOTIFY, "Hello from Avoenix")), app)
    },
    FlowTemplate("Take a screenshot when text appears", "Watches an app for a word or phrase", Icons.Outlined.CameraAlt) { g, app ->
        withSteps(g, { it.copy(trigger = TriggerType.TEXT_DETECTED) }, listOf(Step(ActionType.SCREENSHOT)), app)
    },
    FlowTemplate("Open an app and tap a button", "Run it yourself with the Run button", Icons.Outlined.TouchApp) { g, app ->
        withSteps(g, { it }, listOf(Step(ActionType.LAUNCH_APP), Step(ActionType.WAIT, "1500"), Step(ActionType.CLICK)), app)
    }
)

// ----------------------------------------------------------------- the whole Steps view

@Composable
internal fun StepsView(
    h: FlowHost, reveal: Pair<String, Int>?, needsStep: Boolean, onTemplate: (FlowTemplate) -> Unit, modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reveal) { reveal?.let { open = it.first } }
    var templatesHidden by remember { mutableStateOf(false) }
    var tipSeen by remember { mutableStateOf(Core.store.flowTipSeen) }

    val seen = remember(h.graph) { HashSet<String>() }
    val root = remember(h.graph) { seen.clear(); chain(h.graph, h.graph.trigger()?.id, seen) }
    val loose = remember(h.graph, root) { h.graph.nodes.filter { it.id !in seen && it.kind != NodeKind.TRIGGER } }
    val blank = h.graph.nodes.size == 1 && h.graph.trigger()?.trigger == TriggerType.MANUAL

    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (!tipSeen) {
            Surface(Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) {
                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.Lightbulb, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Tap a highlighted word to change it. Tap + to add a step.",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall
                    )
                    IconButton(onClick = { Core.store.flowTipSeen = true; tipSeen = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Close, "Dismiss tip", Modifier.size(16.dp)) }
                }
            }
        }

        Blocks(root, null, 0, h, compact = false, open = open, onOpen = { id -> open = if (open == id) null else id }, needsStep = needsStep)

        if (blank && !templatesHidden) {
            SectionHeader("Or start from an idea")
            flowTemplates.forEach { t ->
                Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { onTemplate(t) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.titleSmall)
                            Text(t.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            TextButton(onClick = { templatesHidden = true }) { Text("Start blank") }
        }

        if (loose.isNotEmpty()) {
            SectionHeader("Not connected")
            Text("Not linked to the trigger, so these never run.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            loose.forEach { n ->
                StepCard(n, h, open == n.id, { open = if (open == n.id) null else n.id }, compact = true)
                TextButton(onClick = { h.onAttachLoose(n.id) }) { Text("Connect to the flow") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ----------------------------------------------------------------- adding a step

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
internal fun AddStepSheet(onDismiss: () -> Unit, onPick: (NodeKind, Condition?, Step?) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text("Add a step", style = MaterialTheme.typography.titleLarge)
            SectionHeader("Do something")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionType.entries.forEach { a ->
                    AssistChip(
                        onClick = { onPick(NodeKind.ACTION, null, Step(a, target = if (a == ActionType.WAIT) "1000" else "")) },
                        label = { Text(a.phrase()) }, leadingIcon = { Icon(a.icon(), null, Modifier.size(18.dp)) }
                    )
                }
            }
            SectionHeader("Only if… (splits into Yes and No)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConditionType.entries.forEach { c ->
                    AssistChip(onClick = { onPick(NodeKind.CONDITION, Condition(c, ""), null) }, label = { Text(c.phrase()) }, leadingIcon = { Icon(Icons.Outlined.Rule, null, Modifier.size(18.dp)) })
                }
            }
        }
    }
}

package com.avoenix.app.ui

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.aai.AaiFinding
import com.avoenix.app.aai.AaiService
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.core.*
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun <T> DropdownField(label: String, options: List<T>, selected: T, name: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                Text(name(selected), Modifier.weight(1f), maxLines = 1)
                Icon(Icons.Outlined.KeyboardArrowDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(name(o)) }, onClick = { open = false; onSelect(o) }) }
            }
        }
    }
}

private enum class FlowDialog { RENAME, FOLDER, TAGS, INFO, DELETE }

/** Starts with no name: the editor suggests "Flow N" and saves that unless the person types their own. */
private fun newFlow() = Workflow(UUID.randomUUID().toString(), "")

private fun templates(): List<Workflow> = listOf(
    Workflow(UUID.randomUUID().toString(), "Click when label appears",
        description = "Waits for a label, then taps it.",
        steps = listOf(Step(ActionType.CLICK, target = "OK", waitTimeoutMs = 10_000)), timeoutMs = 30_000),
    Workflow(UUID.randomUUID().toString(), "Launch app and screenshot",
        description = "Opens an app and takes a screenshot.",
        steps = listOf(Step(ActionType.LAUNCH_APP), Step(ActionType.WAIT, "2500"), Step(ActionType.SCREENSHOT)), timeoutMs = 30_000),
    Workflow(UUID.randomUUID().toString(), "Dismiss a dialog if it shows",
        description = "Taps a label if it is on screen.",
        branches = listOf(Branch(Condition(ConditionType.ELEMENT_EXISTS, "Not now"), listOf(Step(ActionType.CLICK, target = "Not now")))), timeoutMs = 30_000, fallbackStop = false)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationStudioScreen() {
    val ctx = LocalContext.current
    val mode = themeMode()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val active by Core.activeWorkflowId.collectAsStateWithLifecycle()
    val runs by Core.runs.collectAsStateWithLifecycle()
    val tick = rememberTick()
    var editing by remember { mutableStateOf<Workflow?>(null) }

    editing?.let { w -> FlowEditor(w) { editing = null }; return }

    var query by remember { mutableStateOf("") }
    var folderFilter by remember { mutableStateOf<String?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<Pair<FlowDialog, Workflow>?>(null) }
    var templateMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Smart Analysis looks a flow over before it is switched on; this holds the flow and what it found while the person decides.
    var review by remember { mutableStateOf<Pair<Workflow, List<AaiFinding>>?>(null) }

    val folders = flows.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    val tags = flows.flatMap { it.tags }.distinct().sorted()
    // a filter that no longer matches anything is dropped
    if (folderFilter != null && folderFilter !in folders) folderFilter = null
    if (tagFilter != null && tagFilter !in tags) tagFilter = null

    val q = query.trim()
    val shown = flows.filter { f ->
        (folderFilter == null || f.folder == folderFilter) &&
            (tagFilter == null || tagFilter in f.tags) &&
            (q.isEmpty() || f.name.contains(q, true) || f.description.contains(q, true) || f.folder.contains(q, true) || f.tags.any { it.contains(q, true) })
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Automation Studio")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            EngineHint(Engine.AUTOMATION, "Turn on the Automation Engine to run flows.")
            if (active != null) {
                Spacer(Modifier.height(10.dp))
                DangerButton("Emergency stop: ${flows.firstOrNull { it.id == active }?.name ?: ""}", Modifier.fillMaxWidth(), Icons.Outlined.Stop) { Core.emit(CoreEvent.EmergencyStop) }
            }

            SectionHeader("Flows")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("New flow", Modifier.weight(1f), Icons.Outlined.Add) { editing = newFlow() }
                Box(Modifier.weight(1f)) {
                    SecondaryButton("Templates", Modifier.fillMaxWidth()) { templateMenu = true }
                    DropdownMenu(expanded = templateMenu, onDismissRequest = { templateMenu = false }) {
                        templates().forEach { t ->
                            DropdownMenuItem(
                                text = { Column { Text(t.name); Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                onClick = { templateMenu = false; editing = t }
                            )
                        }
                    }
                }
            }

            if (flows.isNotEmpty()) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, placeholder = { Text("Search flows") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear search") } },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                )
                if (folders.isNotEmpty() || tags.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(folderFilter == null && tagFilter == null, { folderFilter = null; tagFilter = null }, { Text("All") })
                        folders.forEach { f ->
                            FilterChip(folderFilter == f, { folderFilter = if (folderFilter == f) null else f }, { Text(f) },
                                leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp)) })
                        }
                        tags.forEach { t ->
                            FilterChip(tagFilter == t, { tagFilter = if (tagFilter == t) null else t }, { Text("#$t") })
                        }
                    }
                }
            }

            if (flows.isEmpty()) {
                EmptyState(Icons.Outlined.AccountTree, "No flows yet",
                    "Start from a template or build your own.",
                    "Create a flow", onAction = { editing = newFlow() })
            } else if (shown.isEmpty()) {
                EmptyState(Icons.Outlined.SearchOff, "No matching flows", "Nothing matches your search or filter.", "Clear", onAction = { query = ""; folderFilter = null; tagFilter = null })
            }

            val groups = shown.groupBy { it.folder }.toSortedMap(compareBy<String> { it.isEmpty() }.thenBy { it })
            groups.forEach { (folder, list) ->
                if (groups.size > 1 || folder.isNotEmpty()) {
                    Row(Modifier.padding(top = 12.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(6.dp))
                        Text(folder.ifEmpty { "No folder" }.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                list.forEach { w ->
                    val last = runs.firstOrNull { it.workflowId == w.id }
                    val size = w.graph?.nodes?.count { it.kind != NodeKind.TRIGGER } ?: (w.steps.size + w.branches.sumOf { it.steps.size })
                    var menu by remember(w.id) { mutableStateOf(false) }
                    Group(Modifier.padding(top = 8.dp)) {
                        ListRow(
                            w.name,
                            w.trigger.short() + " · $size ${if (size == 1) "node" else "nodes"}" +
                                (last?.let { " · last run " + if (it.success) "ok" else "failed" } ?: "") + if (active == w.id) " · running" else "",
                            trailing = {
                                AvSwitch(checked = w.enabled, onCheckedChange = { on ->
                                    if (on) {
                                        val err = AutomationEngine.validate(w, requireEnabledEngine = false)
                                        if (err != null) Toast.makeText(ctx, "Cannot enable: $err", Toast.LENGTH_LONG).show()
                                        else scope.launch {
                                            val found = runCatching { AaiService.preflight(ctx, w) }.getOrDefault(emptyList())   // the check must never stop a flow being switched on
                                            if (found.isEmpty()) { AutomationEngine.resetRunCounts(); Core.saveWorkflow(w.copy(enabled = true)) } else review = w to found
                                        }
                                    } else Core.saveWorkflow(w.copy(enabled = false))
                                })
                            }
                        )
                        if (w.tags.isNotEmpty()) {
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                w.tags.forEach { t -> AssistChip(onClick = { tagFilter = t }, label = { Text("#$t", style = MaterialTheme.typography.labelSmall) }) }
                            }
                        }
                        RowDivider()
                        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (active == w.id) TextButton(onClick = { Core.emit(CoreEvent.EmergencyStop) }) { Icon(Icons.Outlined.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop") }
                            else TextButton(onClick = {
                                if (EngineControl.ensure(ctx, Engine.AUTOMATION, "Running a flow needs the Automation and Accessibility engines.")) Core.emit(CoreEvent.RunWorkflow(w.id))
                            }) { Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Run") }
                            TextButton(onClick = { editing = w }) { Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Edit") }
                            Spacer(Modifier.weight(1f))
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More options for ${w.name}") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) }, onClick = { menu = false; dialog = FlowDialog.RENAME to w })
                                    DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = { menu = false; Core.duplicateWorkflow(w.id) })
                                    DropdownMenuItem(text = { Text("Move to folder") }, leadingIcon = { Icon(Icons.Outlined.Folder, null) }, onClick = { menu = false; dialog = FlowDialog.FOLDER to w })
                                    DropdownMenuItem(text = { Text("Edit tags") }, leadingIcon = { Icon(Icons.Outlined.Sell, null) }, onClick = { menu = false; dialog = FlowDialog.TAGS to w })
                                    DropdownMenuItem(text = { Text("Analyse") }, leadingIcon = { Icon(Icons.Outlined.Insights, null) }, onClick = { menu = false; AaiNav.open(w.id) })
                                    DropdownMenuItem(text = { Text("Info") }, leadingIcon = { Icon(Icons.Outlined.Info, null) }, onClick = { menu = false; dialog = FlowDialog.INFO to w })
                                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) }, onClick = { menu = false; dialog = FlowDialog.DELETE to w })
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    review?.let { (w, found) ->
        val close = { review = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Check before turning on \"${w.name}\"") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    found.take(3).forEach { f ->
                        Column {
                            Text(f.title, style = MaterialTheme.typography.titleSmall)
                            Text(f.suggestions.firstOrNull() ?: f.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (found.size > 3) Text("and ${found.size - 3} more", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { close(); AutomationEngine.resetRunCounts(); Core.saveWorkflow(w.copy(enabled = true)) }) { Text("Turn on anyway") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { close(); AaiNav.open(w.id) }) { Text("Details") }
                    TextButton(onClick = close) { Text("Cancel") }
                }
            }
        )
    }

    dialog?.let { (kind, w) ->
        val close = { dialog = null }
        when (kind) {
            FlowDialog.RENAME -> {
                var text by remember { mutableStateOf(w.name) }
                AlertDialog(onDismissRequest = close, title = { Text("Rename flow") },
                    text = { OutlinedTextField(text, { text = it.take(60) }, singleLine = true, label = { Text("Name") }) },
                    confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { Core.saveWorkflow(w.copy(name = text.trim())); close() }) { Text("Save") } },
                    dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
            }
            FlowDialog.FOLDER -> {
                var text by remember { mutableStateOf(w.folder) }
                AlertDialog(onDismissRequest = close, title = { Text("Move to folder") },
                    text = {
                        Column {
                            OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text("Folder, blank for none") })
                            if (folders.isNotEmpty()) {
                                Text("Existing folders", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    folders.forEach { f -> AssistChip(onClick = { text = f }, label = { Text(f) }) }
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { Core.saveWorkflow(w.copy(folder = text.trim())); close() }) { Text("Move") } },
                    dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
            }
            FlowDialog.TAGS -> {
                var text by remember { mutableStateOf(w.tags.joinToString(", ")) }
                AlertDialog(onDismissRequest = close, title = { Text("Edit tags") },
                    text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Tags, separated by commas") }) },
                    confirmButton = {
                        TextButton(onClick = {
                            Core.saveWorkflow(w.copy(tags = text.split(',').map { it.trim().take(24) }.filter { it.isNotEmpty() }.distinct().take(12))); close()
                        }) { Text("Save") }
                    },
                    dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
            }
            FlowDialog.INFO -> FlowInfoDialog(w, runs, active == w.id, close)
            FlowDialog.DELETE -> AlertDialog(onDismissRequest = close, title = { Text("Delete \"${w.name}\"?") },
                text = { Text("This flow will be removed. This cannot be undone.") },
                confirmButton = { TextButton(onClick = { Core.deleteWorkflow(w.id); close() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
    }
}


private fun fmtWhen(t: Long) = if (t <= 0L) "Not recorded" else java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(t))

private fun ago(t: Long): String {
    val d = System.currentTimeMillis() - t
    return when {
        d < 60_000L -> "just now"
        d < 3_600_000L -> "${d / 60_000L} min ago"
        d < 86_400_000L -> "${d / 3_600_000L} h ago"
        else -> "${d / 86_400_000L} d ago"
    }
}

/** Details about one flow: when it was made and changed, when it last ran, and how it is set up. */
@Composable
private fun FlowInfoDialog(w: Workflow, runs: List<RunRecord>, running: Boolean, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mine = runs.filter { it.workflowId == w.id || (it.workflowId.isBlank() && it.workflowName == w.name) }
    val last = mine.firstOrNull()
    val ok = mine.count { it.success }
    val size = w.graph?.nodes?.count { it.kind != NodeKind.TRIGGER } ?: (w.steps.size + w.branches.sumOf { it.steps.size })
    val rows = buildList {
        add("Created" to if (w.createdAt > 0) fmtWhen(w.createdAt) else "Before dates were kept")
        add("Last modified" to if (w.modifiedAt > 0) fmtWhen(w.modifiedAt) else "Not changed since dates were kept")
        add("Last run" to (last?.let { fmtWhen(it.time) + "  (" + ago(it.time) + ")" } ?: "Never run"))
        if (last != null) add("Last result" to (if (last.success) "Succeeded" else "Failed") + (last.detail.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""))
        if (mine.isNotEmpty()) add("Recent runs" to "${mine.size} recorded · $ok succeeded · ${mine.size - ok} failed")
        add("Status" to if (running) "Running now" else if (w.enabled) "On" else "Off")
        add("Trigger" to w.trigger.short())
        add("Size" to "$size ${if (size == 1) "node" else "nodes"}")
        if (w.targetPackage.isNotBlank()) add("Target app" to w.targetPackage)
        add("Time limit" to "${w.timeoutMs / 1000} s")
        add("Folder" to w.folder.ifBlank { "None" })
        add("Tags" to if (w.tags.isEmpty()) "None" else w.tags.joinToString(", ") { "#$it" })
        if (w.description.isNotBlank()) add("Description" to w.description)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(w.name, maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEachIndexed { i, (k, v) ->
                    if (i > 0) HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 8.dp))
                    Text(k.uppercase(), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Text(v, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                }
                Text("Run history keeps the most recent 200 runs across all flows.", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

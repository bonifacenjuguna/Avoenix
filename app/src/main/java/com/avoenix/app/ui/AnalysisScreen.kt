package com.avoenix.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.aai.*
import com.avoenix.app.core.Core
import com.avoenix.app.notifrules.NotifRepo
import com.avoenix.app.schedule.ScheduleRepo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lets any screen open the Analysis page, optionally focused on one flow: AaiNav.open(flowId).
 * MainActivity sets [go] so this can switch to the page.
 */
object AaiNav {
    var focusFlowId by mutableStateOf<String?>(null)
    var go: (() -> Unit)? = null
    fun open(flowId: String? = null) { focusFlowId = flowId; go?.invoke() }
}

@Composable
private fun severityColor(s: AaiSeverity): Color = when (s) {
    AaiSeverity.HIGH -> Semantic.danger(themeMode())
    AaiSeverity.MEDIUM -> Semantic.warn(themeMode())
    AaiSeverity.LOW -> MaterialTheme.colorScheme.primary
    AaiSeverity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun healthColor(h: AaiHealth): Color = when (h) {
    AaiHealth.OK -> Semantic.ok(themeMode())
    AaiHealth.REVIEW -> Semantic.warn(themeMode())
    AaiHealth.PROBLEM -> Semantic.danger(themeMode())
}

private val TABS = listOf("Overview", "Conflicts", "Logic", "Structure", "Dependencies")
private val TAB_AREA = listOf<AaiArea?>(null, AaiArea.CONFLICT, AaiArea.LOGIC, AaiArea.STRUCTURE, AaiArea.DEPENDENCY)

/** Smart Analysis: conflicts, logic, structure and dependencies for every flow, schedule and notification rule. Read-only: it never changes anything. */
@Composable
fun AnalysisScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { ScheduleRepo.init(ctx); NotifRepo.init(ctx); true }
    val report by AaiService.report.collectAsStateWithLifecycle()
    val running by AaiService.running.collectAsStateWithLifecycle()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val schedules by ScheduleRepo.schedules.collectAsStateWithLifecycle()
    val rules by NotifRepo.rules.collectAsStateWithLifecycle()
    var ignored by remember { mutableStateOf(AaiService.ignored()) }
    var showIgnored by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(setOf<String>()) }
    val focus = AaiNav.focusFlowId
    // the focus belongs to one visit: leaving the page forgets it
    DisposableEffect(Unit) { onDispose { AaiNav.focusFlowId = null } }

    // Re-analyse (after a short pause, so a burst of edits is one analysis) whenever the things AAI reads change.
    LaunchedEffect(flows, schedules, rules) { delay(300); AaiService.refresh(ctx) }

    val r = report
    val focusName = focus?.let { id -> flows.firstOrNull { it.id == id }?.name?.ifBlank { "Untitled flow" } }
    fun visible(area: AaiArea?): List<AaiFinding> = r?.findings.orEmpty().filter {
        (area == null || it.area == area) && (focus == null || it.involves(focus)) && (showIgnored || it.key !in ignored)
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Smart Analysis", onBack) {
            IconButton(onClick = { scope.launch { AaiService.refresh(ctx) } }, enabled = !running) { Icon(Icons.Outlined.Refresh, "Analyse again") }
            IconButton(onClick = {
                r?.let { copyToClipboard(ctx, "Avoenix analysis", AaiReportText.markdown(it, java.time.ZoneId.systemDefault(), true), "Report copied") }
            }, enabled = r != null) { Icon(Icons.Outlined.ContentCopy, "Copy report") }
        }
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp, containerColor = MaterialTheme.colorScheme.background) {
            TABS.forEachIndexed { i, t ->
                val n = TAB_AREA[i]?.let { a -> visible(a).count { it.severity >= AaiSeverity.LOW } } ?: 0
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(if (n > 0) "$t · $n" else t, maxLines = 1) })
            }
        }
        if (r == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { if (running) CircularProgressIndicator() else EmptyState(Icons.Outlined.Insights, "No analysis yet", "Tap the refresh button to analyse your flows, schedules and rules.") }
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (focusName != null) item(key = "focus") {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Showing only \"$focusName\"", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { AaiNav.focusFlowId = null }) { Text("Show all") }
                    }
                }
            }
            if (tab == 0) overview(r, flows.map { it.id }.toSet(), focus, ::visible, onTab = { tab = it }) else {
                val area = TAB_AREA[tab]!!
                if (area == AaiArea.DEPENDENCY) dependencyMap(r, focus, ctx)
                val list = visible(area)
                if (list.isEmpty()) item(key = "empty-$tab") {
                    EmptyState(Icons.Outlined.CheckCircle, "Nothing to report", "AAI found no ${area.label.lowercase()} problems it can prove" + if (focusName != null) " for this flow." else ".")
                }
                items(list, key = { it.key }) { f ->
                    FindingCard(f, expanded = f.key in open, ignored = f.key in ignored,
                        onToggle = { open = if (f.key in open) open - f.key else open + f.key },
                        onIgnore = { if (f.key in ignored) AaiService.restore(f.key) else AaiService.ignore(f.key); ignored = AaiService.ignored() })
                }
            }
            item(key = "foot") {
                Column(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                    if (ignored.isNotEmpty()) TextButton(onClick = { showIgnored = !showIgnored }) { Text(if (showIgnored) "Hide ignored findings" else "Show ${ignored.size} ignored finding${if (ignored.size == 1) "" else "s"}") }
                    r.notes.forEach { Caption(it) }
                    Caption("AAI only reads your automations. It never runs, changes or switches anything. Findings marked Possible are worth a look, not proof.")
                    HelpLink("analysis", "How Smart Analysis works")
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.overview(
    r: AaiReport, existing: Set<String>, focus: String?, visible: (AaiArea?) -> List<AaiFinding>, onTab: (Int) -> Unit
) {
    item(key = "summary") {
        val all = visible(null)
        val high = all.count { it.severity == AaiSeverity.HIGH }; val med = all.count { it.severity == AaiSeverity.MEDIUM }; val low = all.count { it.severity <= AaiSeverity.LOW }
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (all.isEmpty()) "No problems found" else "${all.size} thing${if (all.size == 1) "" else "s"} worth a look",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (high > 0) StatusChip("$high high", Semantic.danger(themeMode()))
                    if (med > 0) StatusChip("$med medium", Semantic.warn(themeMode()))
                    if (low > 0) StatusChip("$low low or info", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Checked ${r.stats.flows} flow${if (r.stats.flows == 1) "" else "s"}, ${r.stats.schedules} schedule${if (r.stats.schedules == 1) "" else "s"} and ${r.stats.rules} notification rule${if (r.stats.rules == 1) "" else "s"}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val top = visible(null).filter { it.severity >= AaiSeverity.MEDIUM }.take(5)
    if (top.isNotEmpty()) {
        item(key = "top-h") { SectionHeader("Most important") }
        items(top, key = { "top-" + it.key }) { f ->
            Group {
                ListRow(f.title, f.summary, Icons.Outlined.ReportProblem, onClick = { onTab(TAB_AREA.indexOf(f.area).coerceAtLeast(1)) },
                    trailing = { StatusChip(f.severity.label, severityColor(f.severity)) })
            }
        }
    }
    val summaries = r.flowSummaries.values.filter { it.flowId in existing && (focus == null || it.flowId == focus) }.sortedWith(compareByDescending<AaiFlowSummary> { it.health.ordinal }.thenBy { it.name.lowercase() })
    if (summaries.isNotEmpty()) {
        item(key = "flows-h") { SectionHeader("Flows") }
        item(key = "flows") {
            Group {
                summaries.forEachIndexed { i, s ->
                    if (i > 0) RowDivider()
                    val n = s.high + s.medium + s.low
                    ListRow(s.name, if (n == 0) s.health.label else "$n finding${if (n == 1) "" else "s"}" + if (s.startedBy.isNotEmpty()) " · " + s.startedBy.first() else "",
                        onClick = { AaiNav.focusFlowId = s.flowId },
                        trailing = { StatusChip(s.health.label, healthColor(s.health)) })
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.dependencyMap(r: AaiReport, focus: String?, ctx: android.content.Context) {
    val flows = r.flowSummaries.values.filter { focus == null || it.flowId == focus }.sortedBy { it.name.lowercase() }
    if (flows.isEmpty()) return
    item(key = "map-h") { SectionHeader("Who depends on whom") }
    items(flows, key = { "map-" + it.flowId }) { s ->
        val id = "flow:${s.flowId}"
        val up = r.graph.upstream(id).map { "${it.type.label}: ${it.name}" }
        val down = r.graph.downstream(id).filter { it.type == AaiNodeType.FLOW }.map { it.name }
        val impact = r.graph.impactOf(id)
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleSmall)
                MapLine("Needs", up)
                MapLine("Can start", down)
                MapLine("Stops working if it is removed", impact.broken.filter { it.type == AaiNodeType.FLOW }.map { it.name })
            }
        }
    }
    item(key = "map-copy") {
        SecondaryButton("Copy map as diagram text", Modifier.fillMaxWidth(), Icons.Outlined.AccountTree) { copyToClipboard(ctx, "Avoenix dependency map", r.graph.toMermaid(), "Diagram text copied") }
    }
}

@Composable
private fun MapLine(label: String, items: List<String>) {
    Row {
        Text(label, Modifier.width(112.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (items.isEmpty()) "nothing" else items.distinct().take(8).joinToString("\n") + if (items.distinct().size > 8) "\nand ${items.distinct().size - 8} more" else "", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun FindingCard(f: AaiFinding, expanded: Boolean, ignored: Boolean, onToggle: () -> Unit, onIgnore: () -> Unit) {
    Group {
        Column(Modifier.clickable(onClick = onToggle).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusChip(f.severity.label, severityColor(f.severity))
                Text(f.confidence.label + if (f.observed) " · seen in history" else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(f.title, style = MaterialTheme.typography.titleSmall)
            Text(f.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (expanded) {
                f.conflictType?.let { Detail("Type", it.label) }
                if (f.subjects.isNotEmpty()) Detail("Involves", f.subjects.joinToString(", ") { it.name })
                f.whenItHappens?.let { Detail("When it happens", it) }
                if (f.affectedActions.isNotEmpty()) Detail("Affected actions", f.affectedActions.joinToString("\n"))
                if (f.evidence.isNotEmpty()) Detail("Evidence", f.evidence.joinToString("\n") { "• $it" })
                if (f.suggestions.isNotEmpty()) Detail("What you can do", f.suggestions.joinToString("\n") { "• $it" })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(f.code, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onIgnore) { Text(if (ignored) "Show again" else "Ignore") }
                }
            }
        }
    }
}

@Composable
private fun Detail(label: String, text: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

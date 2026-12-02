package com.avoenix.app.ui

import android.text.format.DateFormat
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.schedule.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

// ------------------------------------------------------------------------------------------ wording

private val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private fun timeText(h: Int, m: Int): String = LocalTime.of(h, m).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()))

private fun daysText(d: Set<Int>): String = when {
    d.size == 7 -> "every day"
    d == setOf(1, 2, 3, 4, 5) -> "weekdays"
    d == setOf(6, 7) -> "weekends"
    else -> d.sorted().joinToString(", ") { DAY_SHORT[it - 1] }
}

/** One plain sentence for what a schedule does and when. */
private fun describe(s: Schedule): String {
    val t = timeText(s.hour, s.minute)
    return when (s.type) {
        ScheduleType.ONCE -> "Once on ${s.startDate?.let { dateText(it) } ?: "?"} at $t"
        ScheduleType.DAILY -> "Every day at $t"
        ScheduleType.WEEKLY -> (if (s.every == 1) "" else "Every ${s.every} weeks, ") + daysText(s.days).replaceFirstChar { it.uppercase() } + " at $t"
        ScheduleType.CUSTOM -> "Every ${if (s.every == 1) s.unit.label.dropLast(1) else "${s.every} ${s.unit.label}"} from $t" + if (s.days.isNotEmpty()) ", ${daysText(s.days)} only" else ""
    }
}

private fun dateText(d: LocalDate) = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))

private fun whenText(ms: Long, zone: ZoneId): String {
    val z = Instant.ofEpochMilli(ms).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val day = when (z.toLocalDate()) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> z.toLocalDate().format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())) }
    return "$day, ${timeText(z.hour, z.minute)}"
}

private fun inText(ms: Long, now: Long): String {
    val m = (ms - now) / 60_000
    return when {
        m < 1 -> "any moment"
        m < 60 -> "in $m min"
        m < 48 * 60 -> "in ${m / 60} h" + if (m % 60 != 0L) " ${m % 60} min" else ""
        else -> "in ${m / (24 * 60)} days"
    }
}

private fun zoneName(id: ZoneId) = id.getDisplayName(TextStyle.FULL, Locale.getDefault())

// ------------------------------------------------------------------------------------------ the dashboard

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SchedulerScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    remember { ScheduleRepo.init(ctx) }
    val schedules by ScheduleRepo.schedules.collectAsStateWithLifecycle()
    val runs by ScheduleRepo.runs.collectAsStateWithLifecycle()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val tick = rememberTick(20_000)
    val now = remember(tick) { System.currentTimeMillis() }
    val zone = remember(tick) { TimeZone.getDefault().toZoneId() }
    var tab by remember { mutableIntStateOf(0) }
    var editor by remember { mutableStateOf<Pair<Schedule?, String?>?>(null) }     // (existing, preselected flow)
    var detailId by remember { mutableStateOf<String?>(null) }
    var onlyFailed by remember { mutableStateOf(false) }

    fun flowName(id: String) = flows.firstOrNull { it.id == id }?.name
    val active = schedules.filter { it.isActive }.sortedBy { it.retryAt ?: it.nextRunAt ?: Long.MAX_VALUE }
    val paused = schedules.filter { !it.isActive && !it.completed }
    val completed = schedules.filter { it.completed }
    val attention = schedules.count { it.lastResult == RunResult.FAILED && !it.completed }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Schedules", onBack) {
            IconButton(onClick = {
                if (schedules.size >= ScheduleValidator.MAX_SCHEDULES) android.widget.Toast.makeText(ctx, "You can have up to ${ScheduleValidator.MAX_SCHEDULES} schedules.", android.widget.Toast.LENGTH_SHORT).show()
                else editor = null to null
            }) { Icon(Icons.Outlined.Add, "New schedule") }
        }
        TabRow(selectedTabIndex = tab, containerColor = androidx.compose.ui.graphics.Color.Transparent) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Schedules") })
            Tab(tab == 1, { tab = 1 }, text = { Text("History") })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (tab == 0) {
                if (schedules.isEmpty()) {
                    EmptyState(Icons.Outlined.Schedule, "Nothing scheduled", "Pick a flow and a time.", "New schedule", onAction = { editor = null to null })
                } else {
                    val next = active.firstOrNull { (it.retryAt ?: it.nextRunAt) != null }
                    if (next != null) {
                        val at = next.retryAt ?: next.nextRunAt!!
                        Surface(Modifier.fillMaxWidth().padding(top = 4.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) {
                            Column(Modifier.padding(16.dp)) {
                                Text("Next run", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(flowName(next.workflowId) ?: "Missing flow", style = MaterialTheme.typography.titleMedium)
                                Text("${whenText(at, ScheduleCalculator.zoneOf(next, zone))} · ${inText(at, now)}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (attention > 0) Caption("$attention failed last time. Tap to retry.")
                    if (!Permissions.batteryUnrestricted(ctx)) {
                        Group { ListRow("Make timing more reliable", "Allow unrestricted battery", Icons.Outlined.BatteryAlert, onClick = { Permissions.batterySettings(ctx) }) }
                    }
                    if (active.isNotEmpty()) { SectionHeader("Active"); Group { active.forEachIndexed { i, s -> if (i > 0) RowDivider(); ScheduleRow(s, flowName(s.workflowId), zone, now, mode) { detailId = s.id } } } }
                    if (paused.isNotEmpty()) { SectionHeader("Paused"); Group { paused.forEachIndexed { i, s -> if (i > 0) RowDivider(); ScheduleRow(s, flowName(s.workflowId), zone, now, mode) { detailId = s.id } } } }
                    if (completed.isNotEmpty()) { SectionHeader("Completed"); Group { completed.forEachIndexed { i, s -> if (i > 0) RowDivider(); ScheduleRow(s, flowName(s.workflowId), zone, now, mode) { detailId = s.id } } } }
                    HelpLink("schedules", "About schedule timing")
                }
            } else {
                val failed = runs.count { it.result != RunResult.SUCCESS }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    FilterChip(!onlyFailed, { onlyFailed = false }, label = { Text("All (${runs.size})") })
                    FilterChip(onlyFailed, { onlyFailed = true }, label = { Text("Failed or missed ($failed)") })
                }
                val shown = runs.filter { !onlyFailed || it.result != RunResult.SUCCESS }
                if (shown.isEmpty()) EmptyState(Icons.Outlined.History, "No runs yet", "Runs and misses appear here.")
                else {
                    Spacer(Modifier.height(10.dp))
                    Group {
                        shown.forEachIndexed { i, r ->
                            if (i > 0) RowDivider()
                            val col = when (r.result) { RunResult.SUCCESS -> Semantic.ok(mode); RunResult.FAILED -> Semantic.danger(mode); RunResult.MISSED -> Semantic.warn(mode) }
                            ListRow(
                                r.workflowName.ifBlank { flowName(r.workflowId) ?: "Flow" },
                                "${fmtDate(r.startedAt)} · ${r.durationMs / 1000}s" + (if (r.retryCount > 0) " · retry ${r.retryCount}" else "") + (if (r.kind == TriggerKind.MANUAL) " · manual" else "") + "\n" + r.detail,
                                trailing = { StatusChip(r.result.name.lowercase().replaceFirstChar { it.uppercase() }, col) }
                            )
                        }
                    }
                    var confirm by remember { mutableStateOf(false) }
                    TextButton(onClick = { confirm = true }) { Text("Clear history") }
                    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear schedule history?") }, text = { Text("Your schedules are kept. Only this list is cleared.") },
                        confirmButton = { TextButton(onClick = { confirm = false; ScheduleRepo.clearRuns() }) { Text("Clear", color = MaterialTheme.colorScheme.error) } },
                        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    detailId?.let { id ->
        val s = schedules.firstOrNull { it.id == id }
        if (s == null) detailId = null
        else ScheduleDetail(s, flowName(s.workflowId), runs.filter { it.scheduleId == id }.take(5), zone, now, onDismiss = { detailId = null }, onEdit = { detailId = null; editor = s to null })
    }
    editor?.let { (existing, pre) -> ScheduleEditor(existing, pre, onClose = { editor = null }) }
}

@Composable
private fun ScheduleRow(s: Schedule, flow: String?, zone: ZoneId, now: Long, mode: ThemeMode, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val at = s.retryAt ?: s.nextRunAt
    val z = ScheduleCalculator.zoneOf(s, zone)
    val line2 = when {
        flow == null -> "The flow was deleted"
        s.completed -> "Finished" + (s.lastRunAt?.let { " · last run ${whenText(it, z)}" } ?: "")
        s.pausedReason != null -> "Paused"
        !s.enabled -> "Switched off"
        s.waiting != null -> "Waiting: ${s.waiting}"
        s.retryAt != null -> "Retry ${s.attempt} of ${s.failure.maxRetries} · ${whenText(s.retryAt, z)}"
        at != null -> "${whenText(at, z)} · ${inText(at, now)}"
        else -> ""
    }
    ListRow(flow ?: "Missing flow", describe(s) + "\n" + line2, onClick = onClick, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.lastResult == RunResult.FAILED && !s.completed) StatusChip("Failed", Semantic.danger(mode))
            if (!s.completed) AvSwitch(checked = s.isActive, onCheckedChange = { Scheduler.setEnabled(ctx, s.id, it) })
        }
    })
}

// ------------------------------------------------------------------------------------------ one schedule

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ScheduleDetail(s: Schedule, flow: String?, history: List<ScheduleRun>, zone: ZoneId, now: Long, onDismiss: () -> Unit, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    var confirmDelete by remember { mutableStateOf(false) }
    val z = ScheduleCalculator.zoneOf(s, zone)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(flow ?: "Missing flow", style = MaterialTheme.typography.titleLarge)
            Text(describe(s), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.pausedReason?.let {
                Surface(Modifier.fillMaxWidth().padding(top = 12.dp), shape = MaterialTheme.shapes.medium, color = Semantic.warn(mode).copy(alpha = 0.14f)) { Text(it, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium) }
            }
            SectionHeader("Timing")
            Group {
                ListRow("Next run", (s.retryAt ?: s.nextRunAt)?.let { "${whenText(it, z)} · ${inText(it, now)}" } ?: "None planned", Icons.Outlined.Schedule)
                RowDivider()
                ListRow("Last run", s.lastRunAt?.let { "${whenText(it, z)} · ${s.lastResult?.name?.lowercase()}\n${s.lastDetail}" } ?: "Never", Icons.Outlined.History)
                RowDivider()
                ListRow("Time zone", if (s.zoneId == null) "Follows your phone (${zoneName(zone)})" else zoneName(z), Icons.Outlined.Public)
                RowDivider()
                ListRow("Precision", if (s.exact && Scheduler.canScheduleExact(ctx)) "Exact alarm" else if (s.exact) "Approximate (exact alarms are not allowed right now)" else "Approximate", Icons.Outlined.Alarm)
            }
            if (s.conditions.any) {
                SectionHeader("Only when")
                Group { conditionLines(s.conditions).forEachIndexed { i, t -> if (i > 0) RowDivider(); ListRow(t) } }
            }
            SectionHeader("If it fails")
            Group { ListRow(failureText(s.failure)) }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Run now", Modifier.weight(1f), Icons.Outlined.PlayArrow) { Scheduler.runNow(ctx, s.id); android.widget.Toast.makeText(ctx, "Running now. See History for the result.", android.widget.Toast.LENGTH_SHORT).show() }
                SecondaryButton("Edit", Modifier.weight(1f), Icons.Outlined.Edit) { onEdit() }
            }
            if (s.pausedReason != null || !s.enabled) SecondaryButton("Resume", Modifier.fillMaxWidth().padding(top = 8.dp), Icons.Outlined.PlayCircle) { Scheduler.resume(ctx, s.id); onDismiss() }
            if (history.isNotEmpty()) {
                SectionHeader("Recent runs")
                Group {
                    history.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        val col = when (r.result) { RunResult.SUCCESS -> Semantic.ok(mode); RunResult.FAILED -> Semantic.danger(mode); RunResult.MISSED -> Semantic.warn(mode) }
                        ListRow(fmtDate(r.startedAt) + if (r.retryCount > 0) " · retry ${r.retryCount}" else "", r.detail, trailing = { StatusChip(r.result.name.lowercase().replaceFirstChar { it.uppercase() }, col) })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            DangerButton("Delete schedule", Modifier.fillMaxWidth(), Icons.Outlined.Delete) { confirmDelete = true }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text("Delete this schedule?") },
        text = { Text("The flow itself is not deleted. Its run history in Schedules is removed.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; Scheduler.delete(ctx, s.id); onDismiss() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
    )
}

private fun conditionLines(c: Conditions): List<String> = buildList {
    if (c.charging) add("The phone is charging")
    if (c.minBattery > 0) add("Battery is at least ${c.minBattery}%")
    if (c.network != NetworkNeed.NONE) add(if (c.network == NetworkNeed.ANY) "There is a network connection" else "Connected to Wi-Fi or another unmetered network")
    if (c.deviceIdle) add("The phone is idle (Android's idle mode)")
}

private fun failureText(f: FailurePolicy) = buildString {
    append(if (f.maxRetries == 0) "Does not retry" else "Retries up to ${f.maxRetries} time${if (f.maxRetries == 1) "" else "s"}, ${f.retryDelayMinutes} min apart")
    append(if (f.pauseAfterFailures == 0) ". Never pauses itself" else ". Pauses after ${f.pauseAfterFailures} failed runs in a row")
    append(if (f.notifyOnFailure) ". Notifies you when it fails." else ". No failure notification.")
}

// ------------------------------------------------------------------------------------------ the editor

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun ScheduleEditor(existing: Schedule?, preFlow: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val device = remember { TimeZone.getDefault().toZoneId() }
    val tick = rememberTick(1500)
    val today = remember { LocalDate.now() }
    val e = existing

    var flowId by remember { mutableStateOf(e?.workflowId ?: preFlow ?: flows.firstOrNull()?.id ?: "") }
    var type by remember { mutableStateOf(e?.type ?: ScheduleType.DAILY) }
    var hour by remember { mutableIntStateOf(e?.hour ?: 8) }
    var minute by remember { mutableIntStateOf(e?.minute ?: 0) }
    var days by remember { mutableStateOf(e?.days ?: setOf(1, 2, 3, 4, 5)) }
    var every by remember { mutableIntStateOf(e?.every ?: 1) }
    var unit by remember { mutableStateOf(e?.unit ?: IntervalUnit.HOURS) }
    var start by remember { mutableStateOf(e?.startDate ?: today) }
    var end by remember { mutableStateOf(e?.endDate) }
    var pinZone by remember { mutableStateOf(e?.zoneId != null) }
    var exact by remember { mutableStateOf(e?.exact ?: false) }
    var grace by remember { mutableIntStateOf(e?.graceMinutes ?: 60) }
    var charging by remember { mutableStateOf(e?.conditions?.charging ?: false) }
    var minBattery by remember { mutableIntStateOf(e?.conditions?.minBattery ?: 0) }
    var network by remember { mutableStateOf(e?.conditions?.network ?: NetworkNeed.NONE) }
    var idle by remember { mutableStateOf(e?.conditions?.deviceIdle ?: false) }
    var retries by remember { mutableIntStateOf(e?.failure?.maxRetries ?: 2) }
    var delayMin by remember { mutableIntStateOf(e?.failure?.retryDelayMinutes ?: 5) }
    var pauseAfter by remember { mutableIntStateOf(e?.failure?.pauseAfterFailures ?: 3) }
    var notifyFail by remember { mutableStateOf(e?.failure?.notifyOnFailure ?: true) }
    var notifySuccess by remember { mutableStateOf(e?.failure?.notifyOnSuccess ?: false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var showTime by remember { mutableStateOf(false) }
    var datePicker by remember { mutableStateOf<String?>(null) }       // "start" or "end"
    var exactExplain by remember { mutableStateOf(false) }

    val flow = flows.firstOrNull { it.id == flowId }
    val needsUi = flow?.let { FlowTraits.needsUi(it) } ?: false
    val canExact = remember(tick) { Scheduler.canScheduleExact(ctx) }
    val zoneId: String? = if (pinZone) (e?.zoneId ?: device.id) else null

    fun build() = Schedule(
        id = e?.id ?: UUID.randomUUID().toString(), workflowId = flowId, type = type, hour = hour, minute = minute,
        days = if (type == ScheduleType.WEEKLY || type == ScheduleType.CUSTOM) days else emptySet(),
        every = every, unit = if (type == ScheduleType.CUSTOM) unit else IntervalUnit.DAYS,
        startDate = start, endDate = if (type == ScheduleType.ONCE) null else end,
        zoneId = zoneId, exact = exact, graceMinutes = grace,
        conditions = Conditions(charging, minBattery, network, idle),
        failure = FailurePolicy(retries, delayMin, pauseAfter, notifyFail, notifySuccess),
        enabled = e?.enabled ?: true, createdAt = e?.createdAt ?: System.currentTimeMillis(),
        lastRunAt = e?.lastRunAt, lastResult = e?.lastResult, lastDetail = e?.lastDetail ?: "",
        consecutiveFailures = e?.consecutiveFailures ?: 0, pausedReason = e?.pausedReason, handledOccurrence = e?.handledOccurrence ?: 0
    )

    val draft = build()
    val preview = remember(draft, tick) { if (ScheduleValidator.validate(draft, flow != null, needsUi, Instant.now(), device).isEmpty()) ScheduleCalculator.preview(draft, Instant.now(), device, 3) else emptyList() }
    val zone = ScheduleCalculator.zoneOf(draft, device)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                AvTopBar(if (e == null) "New schedule" else "Edit schedule", onClose)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {

                    SectionHeader("Flow")
                    if (flows.isEmpty()) Group { Text("No flows yet. Build one in Automate.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
                    else DropdownField("Run this flow", flows, flow ?: flows.first(), { it.name }) { flowId = it.id }
                    if (flow != null) {
                        val hints = buildList {
                            if (needsUi) add("Runs only while the phone is on and unlocked.")
                            if (FlowTraits.launchesApps(flow) && android.os.Build.VERSION.SDK_INT >= 29 && !Permissions.overlay(ctx)) add("Opening apps needs Display over other apps.")
                            if (FlowTraits.screenshots(flow)) add("Screenshots need an active capture session.")
                            if (flow.trigger != TriggerType.MANUAL) add("The flow's own trigger is ignored.")
                        }
                        hints.forEach { Caption(it) }
                    }

                    SectionHeader("When")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ScheduleType.entries.forEachIndexed { i, t -> SegmentedButton(selected = type == t, onClick = { type = t }, shape = SegmentedButtonDefaults.itemShape(i, 4)) { Text(t.label, maxLines = 1) } }
                    }
                    Spacer(Modifier.height(10.dp))
                    Group {
                        ListRow(if (type == ScheduleType.CUSTOM) "First run at" else "Time", timeText(hour, minute), Icons.Outlined.Schedule, onClick = { showTime = true })
                        RowDivider()
                        ListRow(if (type == ScheduleType.ONCE) "Date" else "Starts", dateText(start), Icons.Outlined.Event, onClick = { datePicker = "start" })
                        if (type != ScheduleType.ONCE) {
                            RowDivider()
                            ListRow("Ends", end?.let { dateText(it) } ?: "Never", Icons.Outlined.EventBusy, onClick = { datePicker = "end" },
                                trailing = { if (end != null) TextButton(onClick = { end = null }) { Text("Clear") } })
                        }
                    }
                    if (type == ScheduleType.WEEKLY || type == ScheduleType.CUSTOM) {
                        Spacer(Modifier.height(10.dp))
                        Text(if (type == ScheduleType.WEEKLY) "On these days" else "Only on these days (optional)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DAY_SHORT.forEachIndexed { i, d -> FilterChip(selected = (i + 1) in days, onClick = { days = if ((i + 1) in days) days - (i + 1) else days + (i + 1) }, label = { Text(d.take(3)) }) }
                        }
                    }
                    if (type == ScheduleType.WEEKLY) { Spacer(Modifier.height(8.dp)); DropdownField("Repeat every", (1..8).toList(), every.coerceIn(1, 8), { if (it == 1) "Week" else "$it weeks" }) { every = it } }
                    if (type == ScheduleType.CUSTOM) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                            OutlinedTextField(every.toString(), { t -> every = t.filter { it.isDigit() }.take(4).toIntOrNull() ?: 0 }, label = { Text("Every") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                            Box(Modifier.weight(1.3f)) { DropdownField("Unit", IntervalUnit.entries, unit, { it.label.replaceFirstChar { c -> c.uppercase() } }) { unit = it } }
                        }
                        Caption("Minimum: every 15 minutes.")
                    }

                    SectionHeader("Time zone")
                    Group { SwitchRow("Stay on ${zoneName(if (pinZone) (e?.zoneId?.let { ZoneId.of(it) } ?: device) else device)}", if (pinZone) "Fixed to this zone" else "Follows your phone", pinZone) { pinZone = it } }

                    SectionHeader("Timing")
                    Group {
                        SwitchRow("Run at the exact time", if (canExact) null else "Needs Alarms & reminders access", exact && canExact) {
                            if (it && !canExact) exactExplain = true else exact = it
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    DropdownField("If the phone was off, busy or waiting", listOf(0, 15, 60, 360, 1440), grace, { when (it) { 0 -> "Do not run late"; 15 -> "Run late up to 15 min"; 60 -> "Run late up to 1 hour"; 360 -> "Run late up to 6 hours"; else -> "Run late up to 24 hours" } }) { grace = it }

                    SectionHeader("Only run when")
                    Group {
                        SwitchRow("The phone is charging", null, charging) { charging = it }
                        RowDivider()
                        Box(Modifier.padding(16.dp)) { DropdownField("Battery level", listOf(0, 20, 30, 50, 80), minBattery, { if (it == 0) "Any level" else "At least $it%" }) { minBattery = it } }
                        RowDivider()
                        Box(Modifier.padding(16.dp)) { DropdownField("Network", NetworkNeed.entries, network, { it.label }) { network = it } }
                        RowDivider()
                        SwitchRow("The phone is idle", null, idle) { idle = it }
                    }

                    SectionHeader("If it fails")
                    Group {
                        Box(Modifier.padding(16.dp)) { DropdownField("Retries", (0..5).toList(), retries, { if (it == 0) "Do not retry" else "$it time${if (it == 1) "" else "s"}" }) { retries = it } }
                        if (retries > 0) { RowDivider(); Box(Modifier.padding(16.dp)) { DropdownField("Wait between retries", listOf(1, 5, 15, 30, 60), delayMin, { "$it min" }) { delayMin = it } } }
                        RowDivider()
                        Box(Modifier.padding(16.dp)) { DropdownField("Pause the schedule after", listOf(0, 2, 3, 5, 10), pauseAfter, { if (it == 0) "Never pause" else "$it failed runs in a row" }) { pauseAfter = it } }
                        RowDivider()
                        SwitchRow("Notify me when it fails", null, notifyFail) { notifyFail = it }
                        RowDivider()
                        SwitchRow("Notify me when it succeeds", null, notifySuccess) { notifySuccess = it }
                    }

                    if (preview.isNotEmpty()) {
                        SectionHeader("Next runs")
                        Group { preview.forEachIndexed { i, t -> if (i > 0) RowDivider(); ListRow(whenText(t.toEpochMilli(), zone), "${zoneName(zone)}") } }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                        if (errors.isNotEmpty()) Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)) {
                            Column(Modifier.padding(12.dp)) { errors.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton("Cancel", Modifier.weight(1f)) { onClose() }
                            PrimaryButton("Save", Modifier.weight(1f)) {
                                val s = build()
                                val problems = ScheduleValidator.validate(s, flow != null, needsUi, Instant.now(), device)
                                if (problems.isNotEmpty()) errors = problems
                                else { Scheduler.commit(ctx, s); if (s.failure.notifyOnFailure && !Permissions.notifications(ctx)) android.widget.Toast.makeText(ctx, "Notifications are off, so you will not be told about failures.", android.widget.Toast.LENGTH_LONG).show(); onClose() }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTime) {
        val st = rememberTimePickerState(hour, minute, DateFormat.is24HourFormat(ctx))
        AlertDialog(onDismissRequest = { showTime = false }, text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = { hour = st.hour; minute = st.minute; showTime = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } })
    }
    datePicker?.let { which ->
        val initial = (if (which == "start") start else end ?: start).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val st = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(onDismissRequest = { datePicker = null },
            confirmButton = { TextButton(onClick = {
                st.selectedDateMillis?.let { ms -> val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate(); if (which == "start") start = d else end = d }
                datePicker = null
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { datePicker = null }) { Text("Cancel") } }) { DatePicker(st) }
    }
    if (exactExplain) AlertDialog(
        onDismissRequest = { exactExplain = false }, icon = { Icon(Icons.Outlined.Alarm, null) },
        title = { Text("Allow exact alarms?") },
        text = { Text("Exact timing needs the “Alarms & reminders” access. Avoenix uses it only for schedules you mark as exact.") },
        confirmButton = { TextButton(onClick = { exactExplain = false; Scheduler.exactAlarmSettings(ctx); exact = true }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { exactExplain = false }) { Text("Not now") } }
    )
}

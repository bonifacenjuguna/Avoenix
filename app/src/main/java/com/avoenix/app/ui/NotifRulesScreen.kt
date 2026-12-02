package com.avoenix.app.ui

import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.core.*
import com.avoenix.app.notifrules.*
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.schedule.FlowTraits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

// ------------------------------------------------------------------------------------------ helpers

private object AppIcons {
    private val cache = LruCache<String, ImageBitmap>(80)
    fun load(ctx: android.content.Context, pkg: String): ImageBitmap? = cache.get(pkg) ?: runCatching {
        ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap().also { cache.put(pkg, it) }
    }.getOrNull()
}

/** An app's own icon, loaded off the main thread and cached. */
@Composable
private fun AppIcon(pkg: String, size: Dp = 40.dp) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, pkg) { value = withContext(Dispatchers.IO) { AppIcons.load(ctx, pkg) } }
    val shape = RoundedCornerShape(10.dp)
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(size).clip(shape))
    else Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
}

private fun labelOf(ctx: android.content.Context, pkg: String): String =
    runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

private fun approvedApps(): List<String> = Core.store.selectedApps.filter { "NOTIFICATIONS" in Core.store.appCapabilities(it) }

private fun quoteList(c: MatchCondition) = c.terms.filter { it.isNotBlank() }.joinToString(if (c.termsMode == TermsMode.ANY) " or " else " and ") { "“$it”" }

private fun conditionText(c: MatchCondition) = "${c.field.label.lowercase()} ${c.op.label} ${quoteList(c)}"

private fun ruleSummary(ctx: android.content.Context, r: NotifRule, flowName: String?): String {
    val apps = if (r.apps.isEmpty()) "Any approved app" else r.apps.joinToString { labelOf(ctx, it) }
    val cond = if (r.conditions.isEmpty()) "any notification" else r.conditions.joinToString(if (r.combine == Combine.ALL) " and " else " or ") { conditionText(it) }
    return "$apps · $cond\n" + (if (r.workflowId == null) "Records only" else "Runs ${flowName ?: "a missing flow"}") + " · P${r.priority}"
}

private val COOLDOWNS = listOf(5, 30, 60, 300, 900, 3600)
private fun cooldownText(s: Int) = when { s < 60 -> "$s seconds"; s < 3600 -> "${s / 60} minute${if (s / 60 == 1) "" else "s"}"; else -> "${s / 3600} hour" }

// ------------------------------------------------------------------------------------------ the dashboard

/** The Rules and History tabs of the Notifications page. The page owns the top bar and the tab row. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun NotifRulesPane(history: Boolean) {
    val ctx = LocalContext.current
    val mode = themeMode()
    remember { NotifRepo.init(ctx) }
    val rules by NotifRepo.rules.collectAsStateWithLifecycle()
    val records by NotifRepo.records.collectAsStateWithLifecycle()
    val samples by NotifRepo.samples.collectAsStateWithLifecycle()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val tick = rememberTick(2000)
    var appsVersion by remember { mutableIntStateOf(0) }
    val approved = remember(tick, appsVersion) { approvedApps() }
    val engine = remember(tick) { Core.status(ctx, Engine.NOTIFICATION) }
    var editor by remember { mutableStateOf<Pair<NotifRule?, Boolean>?>(null) }
    var showApps by remember { mutableStateOf(false) }
    var onlyProblems by remember { mutableStateOf(false) }
    var samplesOn by remember { mutableStateOf(Core.store.notifSamples) }

    fun flowName(id: String?) = flows.firstOrNull { it.id == id }?.name
    fun newRule() { when {
        rules.size >= NotifRuleValidator.MAX_RULES -> android.widget.Toast.makeText(ctx, "You can have up to ${NotifRuleValidator.MAX_RULES} rules.", android.widget.Toast.LENGTH_SHORT).show()
        approved.isEmpty() -> { android.widget.Toast.makeText(ctx, "Approve an app for notifications first.", android.widget.Toast.LENGTH_SHORT).show(); showApps = true }
        else -> editor = null to true
    } }
    val active = rules.filter { it.isActive }.sortedWith(compareBy({ it.priority }, { it.createdAt }))
    val inactive = rules.filter { !it.isActive }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (!history) {
                // ---- setup: engine + approved apps together
                SectionHeader("Setup")
                Group {
                    val (txt, col) = when (engine) {
                        EngineStatus.ENABLED -> "Ready" to Semantic.ok(mode)
                        EngineStatus.AUTH_REQUIRED -> "Needs access" to Semantic.warn(mode)
                        else -> "Switched off" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ListRow("Notification Engine", if (engine == EngineStatus.ENABLED) "On" else "Rules wait until it is on", Icons.Outlined.NotificationsActive,
                        trailing = { StatusChip(txt, col) })
                    RowDivider()
                    ListRow("Approved apps", if (approved.isEmpty()) "None approved" else "${approved.size} approved", Icons.Outlined.Apps, onClick = { showApps = true })
                }
                EngineHint(Engine.NOTIFICATION, "Rules need the Notification Engine.")
                HelpLink("notifrules", "How notification rules work")
                if (Build.VERSION.SDK_INT >= 33 && engine == EngineStatus.AUTH_REQUIRED) {
                    Caption("If Android says “Restricted setting”, open App info, tap ⋮ and choose Allow restricted settings.")
                    TextButton(onClick = { Permissions.appDetails(ctx) }) { Text("Open App info") }
                }

                // ---- rules
                SectionHeader("Rules")
                if (rules.isEmpty()) {
                    EmptyState(Icons.Outlined.Rule, "No rules yet", "Run a flow when a notification matches.", "New rule",
                        onAction = { newRule() })
                } else {
                    PrimaryButton("New rule", Modifier.fillMaxWidth(), Icons.Outlined.Add) { newRule() }
                    if (active.isNotEmpty()) { SectionHeader("Active rules (${active.size})"); Group { active.forEachIndexed { i, r -> if (i > 0) RowDivider(); RuleRow(ctx, r, flowName(r.workflowId), mode) { editor = r to false } } } }
                    if (inactive.isNotEmpty()) { SectionHeader("Off or paused (${inactive.size})"); Group { inactive.forEachIndexed { i, r -> if (i > 0) RowDivider(); RuleRow(ctx, r, flowName(r.workflowId), mode) { editor = r to false } } } }
                }

                // ---- samples
                SectionHeader("Help me write rules")
                Group {
                    SwitchRow("Show recent notifications", "Kept in memory only", samplesOn) {
                        samplesOn = it; Core.store.notifSamples = it; if (!it) NotifRepo.clearSamples()
                    }
                }
                if (samplesOn) {
                    Spacer(Modifier.height(8.dp))
                    if (samples.isEmpty()) Caption("Nothing yet.")
                    else Group { samples.forEachIndexed { i, s -> if (i > 0) RowDivider(); ListRow(s.title?.ifBlank { null } ?: "(no title)", "${s.label} · ${s.text?.ifBlank { null } ?: "(no text)"}") } }
                }
            } else {
                val problems = records.count { it.result == TriggerResult.FAILED || it.result == TriggerResult.SKIPPED || it.result == TriggerResult.SUPPRESSED }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    FilterChip(!onlyProblems, { onlyProblems = false }, label = { Text("All (${records.size})") })
                    FilterChip(onlyProblems, { onlyProblems = true }, label = { Text("Not run ($problems)") })
                }
                val shown = records.filter { !onlyProblems || it.result in listOf(TriggerResult.FAILED, TriggerResult.SKIPPED, TriggerResult.SUPPRESSED) }
                if (shown.isEmpty()) EmptyState(Icons.Outlined.History, "No triggers yet", "Matches and held-back runs appear here.")
                else {
                    Spacer(Modifier.height(10.dp))
                    Group {
                        shown.forEachIndexed { i, r ->
                            if (i > 0) RowDivider()
                            val col = when (r.result) {
                                TriggerResult.SUCCESS, TriggerResult.RECORDED -> Semantic.ok(mode)
                                TriggerResult.FAILED -> Semantic.danger(mode)
                                TriggerResult.WAITING, TriggerResult.SKIPPED, TriggerResult.SUPPRESSED -> Semantic.warn(mode)
                            }
                            ListRow(r.ruleName, "${fmtDate(r.time)} · ${r.appLabel}" + (if (r.flowName.isNotBlank()) " → ${r.flowName}" else "") + "\n" + r.detail,
                                trailing = { StatusChip(r.result.name.lowercase().replaceFirstChar { it.uppercase() }, col) })
                        }
                    }
                    var confirm by remember { mutableStateOf(false) }
                    TextButton(onClick = { confirm = true }) { Text("Clear history") }
                    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear trigger history?") }, text = { Text("Your rules are kept. Only this list is cleared.") },
                        confirmButton = { TextButton(onClick = { confirm = false; NotifRepo.clearRecords() }) { Text("Clear", color = MaterialTheme.colorScheme.error) } },
                        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showApps) ApprovedAppsSheet(onDismiss = { showApps = false; appsVersion++ })
    editor?.let { (existing, _) -> RuleEditor(existing, approved, onClose = { editor = null }) }
}

@Composable
private fun RuleRow(ctx: android.content.Context, r: NotifRule, flow: String?, mode: ThemeMode, onClick: () -> Unit) {
    ListRow(r.name, ruleSummary(ctx, r, flow) + (r.pausedReason?.let { "\n$it" } ?: ""), onClick = onClick, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.pausedReason != null) StatusChip("Paused", Semantic.warn(mode))
            AvSwitch(checked = r.isActive, onCheckedChange = { on -> NotifRepo.save(if (on) r.copy(enabled = true, pausedReason = null) else r.copy(enabled = false)) })
        }
    })
}

// ------------------------------------------------------------------------------------------ approving apps

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ApprovedAppsSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var addApps by remember { mutableStateOf(false) }
    val supported = remember(version) { Core.store.selectedApps.toList().sortedBy { labelOf(ctx, it).lowercase() } }

    fun set(pkg: String, on: Boolean) {
        val caps = Core.store.appCapabilities(pkg)
        Core.store.setAppCapabilities(pkg, if (on) caps + "NOTIFICATIONS" else caps - "NOTIFICATIONS")
        version++
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Approved apps", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { supported.forEach { set(it, true) } }, enabled = supported.isNotEmpty()) { Text("All") }
                TextButton(onClick = { supported.forEach { set(it, false) } }, enabled = supported.isNotEmpty()) { Text("None") }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (supported.isEmpty()) Group { Text("No supported apps yet.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
                else Group {
                    supported.forEachIndexed { i, pkg ->
                        if (i > 0) RowDivider()
                        val on = "NOTIFICATIONS" in Core.store.appCapabilities(pkg)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(pkg)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(labelOf(ctx, pkg), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            AvSwitch(checked = on, onCheckedChange = { set(pkg, it) })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Add apps to Avoenix", Modifier.fillMaxWidth(), Icons.Outlined.Add) { addApps = true }
            }
        }
    }
    if (addApps) Dialog(onDismissRequest = { addApps = false; version++ }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SupportedAppsScreen(onBack = { addApps = false; version++ }) }
    }
}

// ------------------------------------------------------------------------------------------ the rule editor

private data class CondDraft(val field: MatchField = MatchField.EITHER, val op: MatchOp = MatchOp.CONTAINS, val text: String = "", val mode: TermsMode = TermsMode.ANY, val cs: Boolean = false) {
    fun toCondition() = MatchCondition(field, op, text.split(",").map { it.trim() }.filter { it.isNotEmpty() }, mode, cs)
    companion object { fun of(c: MatchCondition) = CondDraft(c.field, c.op, c.terms.joinToString(", "), c.termsMode, c.caseSensitive) }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun RuleEditor(existing: NotifRule?, approved: List<String>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val flows by Core.workflows.collectAsStateWithLifecycle()
    val samples by NotifRepo.samples.collectAsStateWithLifecycle()
    val rules by NotifRepo.rules.collectAsStateWithLifecycle()
    val mode = themeMode()
    val e = existing

    var name by remember { mutableStateOf(e?.name ?: "") }
    var apps by remember { mutableStateOf(e?.apps ?: emptySet()) }
    val conds = remember { mutableStateListOf<CondDraft>().apply { if (e != null) addAll(e.conditions.map { CondDraft.of(it) }) else add(CondDraft()) } }
    var combine by remember { mutableStateOf(e?.combine ?: Combine.ALL) }
    var flowId by remember { mutableStateOf(e?.workflowId) }
    var priority by remember { mutableIntStateOf(e?.priority ?: 3) }
    var cooldown by remember { mutableIntStateOf(e?.cooldownSeconds ?: 60) }
    var maxPerHour by remember { mutableIntStateOf(e?.maxPerHour ?: 20) }
    var ongoing by remember { mutableStateOf(e?.includeOngoing ?: false) }
    var lower by remember { mutableStateOf(e?.alsoRunLower ?: false) }
    var waitUnlock by remember { mutableIntStateOf(e?.waitForUnlockMinutes ?: 0) }
    var dismiss by remember { mutableStateOf(e?.dismissOriginal ?: false) }
    var confirmDismiss by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var testTitle by remember { mutableStateOf("") }
    var testText by remember { mutableStateOf("") }

    val flow = flows.firstOrNull { it.id == flowId }
    val needsUi = flow?.let { FlowTraits.needsUi(it) } ?: false

    fun build() = NotifRule(
        id = e?.id ?: UUID.randomUUID().toString(), name = name.trim(), enabled = e?.enabled ?: true, priority = priority, apps = apps,
        conditions = conds.map { it.toCondition() }, combine = combine, workflowId = flowId, cooldownSeconds = cooldown, maxPerHour = maxPerHour,
        includeOngoing = ongoing, alsoRunLower = lower, waitForUnlockMinutes = if (needsUi) waitUnlock else 0, dismissOriginal = dismiss,
        createdAt = e?.createdAt ?: System.currentTimeMillis(), pausedReason = e?.pausedReason, lastFiredAt = e?.lastFiredAt ?: 0
    )

    val draft = build()
    val testEvent = NotifEvent("test", "test", 0, null, testTitle.ifBlank { null }, testText.ifBlank { null }, System.currentTimeMillis(), false, false, true)
    val perCondition = draft.conditions.map { NotifMatcher.conditionMatches(it, testEvent) }
    val wouldMatch = NotifMatcher.matches(draft.copy(apps = emptySet()), testEvent)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                AvTopBar(if (e == null) "New rule" else "Edit rule", onClose)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
                    SectionHeader("Name")
                    OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Rule name") }, modifier = Modifier.fillMaxWidth())

                    SectionHeader("Apps")
                    if (approved.isEmpty()) Caption("No approved apps yet.")
                    else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            approved.forEach { pkg ->
                                FilterChip(selected = pkg in apps, onClick = { apps = if (pkg in apps) apps - pkg else apps + pkg },
                                    label = { Text(labelOf(ctx, pkg)) }, leadingIcon = { AppIcon(pkg, 20.dp) })
                            }
                        }
                        Caption(if (apps.isEmpty()) "Any approved app" else "Only these apps")
                    }

                    SectionHeader("When a notification…")
                    conds.forEachIndexed { i, c ->
                        Group(Modifier.padding(bottom = 10.dp)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("MatchCondition ${i + 1}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    if (conds.size > 1) IconButton(onClick = { conds.removeAt(i) }) { Icon(Icons.Outlined.Delete, "Remove condition") }
                                }
                                DropdownField("Look in", MatchField.entries, c.field, { it.label }) { conds[i] = c.copy(field = it) }
                                DropdownField("Match", MatchOp.entries, c.op, { it.label }) { conds[i] = c.copy(op = it) }
                                OutlinedTextField(c.text, { conds[i] = c.copy(text = it.take(400)) }, label = { Text("Words to look for") }, modifier = Modifier.fillMaxWidth(),
                                    supportingText = { Text("Separate several with commas.") })
                                if (c.toCondition().terms.size > 1) DropdownField("Needs", TermsMode.entries, c.mode, { it.label }) { conds[i] = c.copy(mode = it) }
                                SwitchRow("Match capital letters exactly", null, c.cs) { conds[i] = c.copy(cs = it) }
                            }
                        }
                    }
                    SecondaryButton("Add a condition", Modifier.fillMaxWidth(), Icons.Outlined.Add) { conds.add(CondDraft()) }
                    if (conds.size > 1) { Spacer(Modifier.height(10.dp)); DropdownField("Combine conditions", Combine.entries, combine, { it.label }) { combine = it } }

                    SectionHeader("Then")
                    DropdownField("Run this flow", listOf<Workflow?>(null) + flows, flow, { it?.name ?: "Nothing, just record that it matched" }) { flowId = it?.id }
                    if (flow != null && needsUi) {
                        Caption("This flow needs an unlocked phone.")
                        Spacer(Modifier.height(8.dp))
                        DropdownField("If the phone is locked", listOf(0, 5, 15, 60), waitUnlock, { if (it == 0) "Skip and record why" else "Wait up to $it min for an unlock" }) { waitUnlock = it }
                    }
                    Spacer(Modifier.height(8.dp))
                    Group {
                        SwitchRow("Dismiss the notification afterwards", null, dismiss) {
                            if (it) confirmDismiss = true else dismiss = false
                        }
                    }

                    SectionHeader("Limits")
                    Group {
                        Box(Modifier.padding(16.dp)) { DropdownField("Priority", (1..5).toList(), priority, { if (it == 1) "1 (highest)" else if (it == 5) "5 (lowest)" else "$it" }) { priority = it } }
                        RowDivider()
                        Box(Modifier.padding(16.dp)) { DropdownField("Cooldown after it fires", COOLDOWNS, cooldown.takeIf { it in COOLDOWNS } ?: 60, { cooldownText(it) }) { cooldown = it } }
                        RowDivider()
                        Box(Modifier.padding(16.dp)) { DropdownField("At most per hour", listOf(5, 10, 20, 50, 100), maxPerHour.takeIf { it in listOf(5, 10, 20, 50, 100) } ?: 20, { "$it times" }) { maxPerHour = it } }
                        RowDivider()
                        SwitchRow("Include ongoing notifications", "Music players, timers", ongoing) { ongoing = it }
                        RowDivider()
                        SwitchRow("Let lower-priority rules run too", null, lower) { lower = it }
                    }
                    HelpLink("notifrules", "About limits and protection")

                    SectionHeader("Test with sample text")
                    Caption("Nothing runs. Type sample text to test.")
                    if (samples.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        DropdownField<NotifRepo.Sample?>("Fill from a recent notification", samples, null, { s -> s?.let { "${it.label}: ${(it.title ?: it.text ?: "").take(30)}" } ?: "Choose one" }) { s ->
                            if (s != null) { testTitle = s.title ?: ""; testText = s.text ?: "" }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(testTitle, { testTitle = it.take(300) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(testText, { testText = it.take(1000) }, label = { Text("Text") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Spacer(Modifier.height(8.dp))
                    if (testTitle.isBlank() && testText.isBlank()) Caption("Enter a title or text above.")
                    else {
                        Group {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusChip(if (wouldMatch) "Would match" else "Would not match", if (wouldMatch) Semantic.ok(mode) else Semantic.warn(mode))
                                perCondition.forEachIndexed { i, ok -> Text("MatchCondition ${i + 1}: ${if (ok) "matches" else "does not match"}", style = MaterialTheme.typography.bodySmall) }
                                Text("The app filter is not part of this test.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    if (e != null) {
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton("Duplicate", Modifier.weight(1f), Icons.Outlined.ContentCopy) {
                                NotifRepo.save(e.copy(id = UUID.randomUUID().toString(), name = (e.name + " (copy)").take(60), enabled = false, lastFiredAt = 0, pausedReason = null, createdAt = System.currentTimeMillis())); onClose()
                            }
                            DangerButton("Delete", Modifier.weight(1f), Icons.Outlined.Delete) { confirmDelete = true }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                        val warn = remember(draft) { NotifRuleValidator.warnings(draft) }
                        if (errors.isEmpty()) warn.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = Semantic.warn(mode)) }
                        if (errors.isNotEmpty()) Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)) {
                            Column(Modifier.padding(12.dp)) { errors.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton("Cancel", Modifier.weight(1f)) { onClose() }
                            PrimaryButton("Save", Modifier.weight(1f)) {
                                val r = build()
                                val problems = NotifRuleValidator.validate(r, { id -> flows.any { it.id == id } }, approved.toSet())
                                if (problems.isNotEmpty()) errors = problems
                                else { NotifRepo.save(r); onClose() }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmDismiss) AlertDialog(
        onDismissRequest = { confirmDismiss = false }, icon = { Icon(Icons.Outlined.Warning, null) },
        title = { Text("Dismiss matching notifications?") },
        text = { Text("Avoenix asks Android to remove the matching notification once the rule has run. Notifications that cannot be cleared are left alone.") },
        confirmButton = { TextButton(onClick = { confirmDismiss = false; dismiss = true }) { Text("Dismiss them") } },
        dismissButton = { TextButton(onClick = { confirmDismiss = false }) { Text("Keep them") } }
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text("Delete this rule?") }, text = { Text("The flow it ran is not deleted. Its trigger history is kept until you clear it.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; e?.let { NotifRepo.delete(it.id) }; onClose() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
    )
}

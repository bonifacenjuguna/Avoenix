package com.avoenix.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.avoenix.app.backup.*
import com.avoenix.app.core.*
import com.avoenix.app.security.Biometrics
import com.avoenix.app.security.GateKey
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun friendly(e: Throwable): String =
    if (e is BackupException) (e.message ?: "The backup could not be used.") else "Something went wrong. Nothing was changed."

sealed interface RestoreStage {
    object Idle : RestoreStage
    object Reading : RestoreStage
    class Password(val wrong: Boolean) : RestoreStage
    class Preview(val plan: RestorePlan, val defaults: RestoreOptions, val isPasswordProtected: Boolean, val flowsOnly: Boolean, val rollback: Boolean) : RestoreStage
    class Working(val done: Int, val total: Int, val label: String) : RestoreStage
    class Done(val report: RestoreReport) : RestoreStage
    class Failed(val message: String) : RestoreStage
}

/** Holds everything about one restore in progress. Passwords live only in memory and are cleared after use. */
@Stable
class RestoreState(private val ctx: Context, private val scope: CoroutineScope, private val onFinished: () -> Unit) {
    var stage by mutableStateOf<RestoreStage>(RestoreStage.Idle)
        private set
    private var bytes: ByteArray? = null
    private var flowsOnly = false
    private var rollback = false
    private var protectedFile = false

    fun openUri(uri: Uri, flowsOnly: Boolean) {
        this.flowsOnly = flowsOnly; rollback = false
        stage = RestoreStage.Reading
        scope.launch {
            try { bytes = withContext(Dispatchers.IO) { BackupManager.readFrom(ctx, uri) }; inspect(null) }
            catch (e: Exception) { stage = RestoreStage.Failed(friendly(e)) }
        }
    }

    fun openRecovery(file: File) {
        flowsOnly = false; rollback = true
        stage = RestoreStage.Reading
        scope.launch {
            try { bytes = withContext(Dispatchers.IO) { file.readBytes() }; inspect(null) }
            catch (e: Exception) { stage = RestoreStage.Failed(friendly(e)) }
        }
    }

    fun submitPassword(pw: String) = inspect(pw.toCharArray())

    private fun inspect(pw: CharArray?) {
        val data = bytes ?: return
        protectedFile = BackupManager.isProtected(data)
        if (protectedFile && (pw == null || pw.isEmpty())) { stage = RestoreStage.Password(false); return }
        stage = RestoreStage.Reading
        scope.launch {
            try {
                val (plan, defaults) = withContext(Dispatchers.IO) {
                    val parsed = BackupManager.load(data, pw)
                    val engine = BackupManager.engine()
                    val plan = engine.plan(parsed)
                    var d = engine.defaults(plan)
                    if (rollback) {
                        // a recovery point means "put it all back as it was"
                        d = RestoreOptions(
                            plan.flows.filter { it.status != FlowStatus.INVALID }.associate { it.parsed.id to (if (it.status == FlowStatus.NEW) FlowAction.IMPORT else FlowAction.REPLACE) },
                            plan.changes.map { it.category }.toSet(), AppsMode.REPLACE, keepEnabled = true
                        )
                    }
                    plan to d
                }
                if (flowsOnly && plan.flows.isEmpty()) { stage = RestoreStage.Failed("This backup contains no flows."); return@launch }
                stage = RestoreStage.Preview(plan, defaults, protectedFile, flowsOnly, rollback)
            } catch (e: BackupException) {
                stage = if (e.code == BackupException.Code.WRONG_PASSWORD) RestoreStage.Password(true) else RestoreStage.Failed(friendly(e))
            } catch (e: Exception) { stage = RestoreStage.Failed(friendly(e)) }
            finally { pw?.fill('\u0000') }
        }
    }

    fun apply(plan: RestorePlan, opts: RestoreOptions) {
        stage = RestoreStage.Working(0, 5, "Starting")
        scope.launch {
            val report = try {
                withContext(Dispatchers.IO) {
                    BackupManager.engine().apply(plan, opts, writeRecovery = { BackupManager.writeRecovery(ctx, it) },
                        progress = { d, t, l -> stage = RestoreStage.Working(d, t, l) })
                }
            } catch (e: Exception) { RestoreReport(false, "The restore stopped unexpectedly. Your data was left as it was.") }
            if (report.success) BackupManager.refreshRuntime(ctx)
            stage = RestoreStage.Done(report)
            onFinished()
        }
    }

    fun close() { stage = RestoreStage.Idle; bytes = null }
}

@Composable
fun RestoreFlowUi(state: RestoreState) {
    when (val s = state.stage) {
        RestoreStage.Idle -> {}
        RestoreStage.Reading -> Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp)); Text("Checking the backup")
                }
            }
        }
        is RestoreStage.Password -> PasswordDialog(s.wrong, onCancel = { state.close() }, onSubmit = { state.submitPassword(it) })
        is RestoreStage.Working -> Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(24.dp)) {
                    Text("Restoring", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { s.done / s.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(s.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is RestoreStage.Failed -> AlertDialog(
            onDismissRequest = { state.close() }, icon = { Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Cannot use this backup") }, text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { state.close() }) { Text("OK") } }
        )
        is RestoreStage.Done -> ReportDialog(s.report) { state.close() }
        is RestoreStage.Preview -> PreviewDialog(s, onCancel = { state.close() }, onApply = { o -> state.apply(s.plan, o) })
    }
}

@Composable
private fun PasswordDialog(wrong: Boolean, onCancel: () -> Unit, onSubmit: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val activity = remember(ctx) { Biometrics.activityOf(ctx) }
    val saved = Core.store.savedBackupPassword
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Password needed") },
        text = {
            Column {
                Text("Enter the password to open this backup.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
                    isError = wrong, supportingText = { if (wrong) Text("Wrong password, or the file is damaged.") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                if (saved != null && activity != null) {
                    TextButton(onClick = {
                        GateKey.open(activity, saved) { chars ->
                            if (chars != null) { val p = String(chars); chars.fill('\u0000'); onSubmit(p) }
                            else android.widget.Toast.makeText(ctx, "The saved password could not be opened.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Use the saved password (fingerprint or face)") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { val p = pw; pw = ""; onSubmit(p) }, enabled = pw.isNotEmpty()) { Text("Open") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
private fun ReportDialog(r: RestoreReport, onClose: () -> Unit) {
    val mode = themeMode()
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(if (r.success) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, tint = if (r.success) Semantic.ok(mode) else MaterialTheme.colorScheme.error) },
        title = { Text(if (r.success) "Restore complete" else "Restore did not finish") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(r.message)
                if (r.success) {
                    val rows = listOf("Imported" to r.imported, "Replaced" to r.replaced, "Imported as copy" to r.copied, "Skipped" to r.skipped, "Settings applied" to r.settingsApplied, "Supported apps added" to r.appsAdded).filter { it.second > 0 }
                    if (rows.isNotEmpty()) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        rows.forEach { (k, v) -> Row { Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text("$v", style = MaterialTheme.typography.bodyMedium) } }
                    }
                }
                if (r.failed.isNotEmpty()) {
                    Text("Could not be imported", style = MaterialTheme.typography.labelLarge, color = Semantic.warn(mode), modifier = Modifier.padding(top = 12.dp))
                    r.failed.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
                if (r.warnings.isNotEmpty()) {
                    Text("Notes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    r.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
                if (r.recoveryPoint != null) Text("A recovery point was saved first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}

// ---------------------------------------------------------------------------------------- preview

@Composable
private fun PreviewDialog(p: RestoreStage.Preview, onCancel: () -> Unit, onApply: (RestoreOptions) -> Unit) {
    val mode = themeMode()
    val plan = p.plan
    val m = plan.parsed.manifest
    val actions: SnapshotStateMap<String, FlowAction> = remember { mutableStateMapOf<String, FlowAction>().apply { putAll(p.defaults.flowActions) } }
    var cats by remember { mutableStateOf(if (p.flowsOnly) emptySet<BackupCategory>() else p.defaults.settingCategories) }
    var appsMode by remember { mutableStateOf(if (p.flowsOnly) AppsMode.SKIP else p.defaults.appsMode) }
    var keepEnabled by remember { mutableStateOf(p.defaults.keepEnabled) }
    var trustSigner by remember { mutableStateOf(false) }

    val chosen = plan.flows.filter { (actions[it.parsed.id] ?: FlowAction.SKIP) != FlowAction.SKIP }
    val settingCount = plan.changes.filter { it.category in cats && it.changed }.size
    val nothing = chosen.isEmpty() && settingCount == 0 && appsMode == AppsMode.SKIP

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                AvTopBar(if (p.rollback) "Restore recovery point" else if (p.flowsOnly) "Import flows" else "Restore backup", onCancel)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    SectionHeader("This backup")
                    Group {
                        ListRow("Created", fmtDate(m.createdAt) + if (m.appVersion.isNotBlank()) " · Avoenix ${m.appVersion}" else "", Icons.Outlined.Schedule)
                        RowDivider()
                        ListRow("Contains", buildString {
                            append("${m.workflowCount} flow${if (m.workflowCount == 1) "" else "s"}")
                            if (m.settingCount > 0) append(" · ${m.settingCount} settings")
                        }, Icons.Outlined.Inventory2, trailing = { if (p.isPasswordProtected) StatusChip("Protected", Semantic.ok(mode)) })
                        RowDivider()
                        ListRow("Verified", "Checksums passed", Icons.Outlined.VerifiedUser)
                    }
                    p.plan.parsed.warnings.forEach { Caption(it) }
                    SignerAndSafety(p, trustSigner) { trustSigner = it }

                    if (plan.flows.isNotEmpty()) {
                        SectionHeader("Flows")
                        Group {
                            plan.flows.forEachIndexed { i, f ->
                                if (i > 0) RowDivider()
                                FlowRowItem(f, actions[f.parsed.id] ?: FlowAction.SKIP) { actions[f.parsed.id] = it }
                            }
                        }
                        Caption("Nothing is overwritten unless you choose Replace.")
                    }

                    if (!p.flowsOnly && plan.changes.isNotEmpty()) {
                        SectionHeader("Settings")
                        val byCat = plan.changes.groupBy { it.category }
                        Group {
                            byCat.entries.forEachIndexed { i, (cat, list) ->
                                if (i > 0) RowDivider()
                                val changed = list.filter { it.changed }
                                SwitchRow("Replace ${cat.label.lowercase()}", if (changed.isEmpty()) "Already the same as now" else "${changed.size} change${if (changed.size == 1) "" else "s"}", cat in cats, enabled = changed.isNotEmpty()) {
                                    cats = if (it) cats + cat else cats - cat
                                }
                                if (changed.isNotEmpty() && cat in cats) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                                    changed.take(6).forEach { c -> Text("${c.label}: ${c.current ?: "default"} → ${c.incoming}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    if (changed.size > 6) Text("and ${changed.size - 6} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    val hasApps = plan.parsed.settings.keys.any { SettingsSchema.categoryOf(it) == BackupCategory.APPS }
                    if (!p.flowsOnly && hasApps) {
                        SectionHeader("Supported apps")
                        Group {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    when {
                                        plan.appsToAdd.isEmpty() && plan.appsOnlyHere.isEmpty() -> "The same apps are supported already."
                                        else -> (if (plan.appsToAdd.isNotEmpty()) "${plan.appsToAdd.size} app${if (plan.appsToAdd.size == 1) "" else "s"} would be added. " else "") +
                                            (if (plan.appsOnlyHere.isNotEmpty()) "${plan.appsOnlyHere.size} supported here ${if (plan.appsOnlyHere.size == 1) "is" else "are"} not in the backup." else "")
                                    }, style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(Modifier.height(10.dp))
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    listOf(AppsMode.SKIP to "Skip", AppsMode.MERGE to "Add missing", AppsMode.REPLACE to "Replace").forEachIndexed { i, (md, l) ->
                                        SegmentedButton(selected = appsMode == md, onClick = { appsMode = md }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                                    }
                                }
                            }
                        }
                        Caption("Add missing only adds. Replace matches the backup.")
                    }

                    if (plan.flows.isNotEmpty()) {
                        SectionHeader("Options")
                        Group { SwitchRow("Keep flows switched on", null, keepEnabled) { keepEnabled = it } }
                    }
                    Caption("A recovery point is saved first.")
                    Spacer(Modifier.height(16.dp))
                }
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                        Text(
                            if (nothing) "Nothing selected to restore" else buildList {
                                if (chosen.isNotEmpty()) add("${chosen.size} flow${if (chosen.size == 1) "" else "s"}")
                                if (settingCount > 0) add("$settingCount setting${if (settingCount == 1) "" else "s"}")
                                if (appsMode != AppsMode.SKIP) add("supported apps")
                            }.joinToString(", ", prefix = "Will restore: "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton("Cancel", Modifier.weight(1f)) { onCancel() }
                            PrimaryButton("Restore", Modifier.weight(1f), enabled = !nothing) {
                                val sig = p.plan.parsed.signature
                                if (trustSigner && sig != null && sig.valid) Core.store.trustedSigners = Core.store.trustedSigners + sig.fingerprint
                                onApply(RestoreOptions(actions.toMap(), if (p.flowsOnly) emptySet<BackupCategory>() else cats, appsMode, keepEnabled))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun FlowRowItem(f: FlowItem, action: FlowAction, onAction: (FlowAction) -> Unit) {
    val mode = themeMode()
    val (chip, color) = when (f.status) {
        FlowStatus.NEW -> "New" to Semantic.ok(mode)
        FlowStatus.IDENTICAL -> "Identical" to MaterialTheme.colorScheme.onSurfaceVariant
        FlowStatus.CONFLICT -> "Conflict" to Semantic.warn(mode)
        FlowStatus.INVALID -> "Cannot import" to MaterialTheme.colorScheme.error
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.parsed.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Text(f.detail + (f.existingName?.takeIf { f.status == FlowStatus.CONFLICT }?.let { " (here: “$it”)" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            StatusChip(chip, color)
        }
        when (f.status) {
            FlowStatus.NEW -> Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(action == FlowAction.IMPORT, { onAction(if (it) FlowAction.IMPORT else FlowAction.SKIP) })
                Text("Import this flow", style = MaterialTheme.typography.bodyMedium)
            }
            FlowStatus.CONFLICT -> FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(FlowAction.SKIP to "Skip", FlowAction.REPLACE to "Replace", FlowAction.COPY to "Import as copy").forEach { (a, l) ->
                    FilterChip(selected = action == a, onClick = { onAction(a) }, label = { Text(l) })
                }
            }
            else -> {}
        }
    }
}


/**
 * Who signed a shared flow file, and a plain-words review of what each flow would do. Shown before anything is imported.
 * The review only reads the flows and never runs them (see core/FlowSafety.kt).
 */
@Composable
private fun SignerAndSafety(p: RestoreStage.Preview, trust: Boolean, onTrust: (Boolean) -> Unit) {
    val mode = themeMode()
    val sig = p.plan.parsed.signature
    val known = sig != null && sig.valid && sig.fingerprint in Core.store.trustedSigners
    if (p.plan.flows.isNotEmpty() && (p.flowsOnly || sig != null)) {
        SectionHeader("Who it came from")
        Group {
            when {
                sig == null -> ListRow("Not signed", "Anyone could have made this file. Read the review below before importing.", Icons.Outlined.Info)
                !sig.valid -> ListRow("The signature does not match", "The file was changed after it was signed. Do not import it unless you know why.", Icons.Outlined.ErrorOutline,
                    trailing = { StatusChip("Changed", MaterialTheme.colorScheme.error) })
                known -> ListRow("Signed by someone you trust", (sig.signerName.ifBlank { "No name given" }) + "\n" + sig.fingerprint, Icons.Outlined.VerifiedUser,
                    trailing = { StatusChip("Trusted", Semantic.ok(mode)) })
                else -> {
                    ListRow("Signed, first time seen", (sig.signerName.ifBlank { "No name given" }) + "\n" + sig.fingerprint, Icons.Outlined.VerifiedUser,
                        trailing = { StatusChip("New signer", Semantic.warn(mode)) })
                    RowDivider()
                    SwitchRow("Trust this signer next time", "Only if you know who it is and checked the fingerprint with them", trust, onChange = onTrust)
                }
            }
        }
        Caption("A signature shows the file was not changed after it was signed and that it comes from the same key as before. It does not show who the person is, and it does not make a flow safe.")
    }
    val reviewed = p.plan.flows.mapNotNull { f ->
        runCatching { org.json.JSONObject(f.parsed.json).toWorkflow() }.getOrNull()?.let { f.parsed.name to FlowSafety.review(it) }
    }
    if (reviewed.isNotEmpty() && (p.flowsOnly || reviewed.any { FlowSafety.worst(it.second) != SafetyLevel.INFO })) {
        SectionHeader("Safety review")
        reviewed.forEach { (name, notes) ->
            val worst = FlowSafety.worst(notes)
            Group(Modifier.padding(bottom = 8.dp)) {
                ListRow(name, null, Icons.Outlined.AccountTree, trailing = {
                    when (worst) {
                        SafetyLevel.WARNING -> StatusChip("Check first", MaterialTheme.colorScheme.error)
                        SafetyLevel.CAUTION -> StatusChip("Note", Semantic.warn(mode))
                        SafetyLevel.INFO -> StatusChip("Looks plain", Semantic.ok(mode))
                    }
                })
                notes.forEach { n ->
                    RowDivider()
                    ListRow(n.text, null, if (n.level == SafetyLevel.WARNING) Icons.Outlined.ErrorOutline else Icons.Outlined.Info)
                }
            }
        }
        Caption("This review only reads the flow and describes what it would do. It never runs it. It cannot prove a flow is safe, so look at what it taps before you switch it on.")
    }
}

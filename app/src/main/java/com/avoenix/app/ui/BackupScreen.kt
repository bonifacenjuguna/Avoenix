package com.avoenix.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.avoenix.app.security.AppLock
import com.avoenix.app.security.Biometrics
import com.avoenix.app.security.GateKey
import com.avoenix.app.security.StepUp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.backup.*
import com.avoenix.app.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A finished backup waiting for the user to pick where to save it. */
private class BackupSaveRequest(val created: CreatedBackup, val password: CharArray?)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun BackupRestoreScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode = themeMode()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    var sheet by remember { mutableIntStateOf(0) }                    // 0 none, 1 full backup, 2 export flows
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(BackupManager.history(ctx)) }
    var recovery by remember { mutableStateOf(BackupManager.recoveryPoints(ctx)) }
    var pending by remember { mutableStateOf<BackupSaveRequest?>(null) }
    var deleteRecovery by remember { mutableStateOf<RecoveryPoint?>(null) }
    var flowsOnlyPick by remember { mutableStateOf(false) }
    val activity = remember(ctx) { Biometrics.activityOf(ctx) }
    // making, sharing or restoring a backup can ask for the fingerprint / face / screen lock again, if the person chose that in Security
    fun ask(action: String, reason: String, go: () -> Unit) { if (activity != null) AppLock.stepUp(activity, action, reason, go) else go() }

    fun refreshLists() { history = BackupManager.history(ctx); recovery = BackupManager.recoveryPoints(ctx) }
    val restore = remember { RestoreState(ctx, scope) { refreshLists() } }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupManager.MIME)) { uri: Uri? ->
        val p = pending; pending = null
        if (uri == null || p == null) { p?.password?.fill('\u0000'); return@rememberLauncherForActivityResult }
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { BackupManager.writeTo(ctx, uri, p.created, p.password) }
                message = true to "Backup saved and verified: it was read back and matched."
            } catch (e: Exception) { message = false to friendly(e) }
            finally { p.password?.fill('\u0000'); busy = false; refreshLists() }
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restore.openUri(uri, flowsOnlyPick)
    }

    /** Builds the file off the main thread (password protection takes a moment on purpose), then saves or shares it. */
    fun make(cats: Set<BackupCategory>, ids: Set<String>?, pw: String, share: Boolean) {
        val chars = if (pw.isEmpty()) null else pw.toCharArray()
        sheet = 0
        scope.launch {
            busy = true
            try {
                val created = withContext(Dispatchers.IO) { BackupManager.create(ctx, cats, ids, chars) }
                if (share) { ctx.startActivity(BackupManager.share(ctx, created)); chars?.fill('\u0000'); refreshLists() }
                else { pending = BackupSaveRequest(created, chars); saveLauncher.launch(created.name) }
            } catch (e: Exception) { chars?.fill('\u0000'); message = false to friendly(e) }
            finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AvTopBar("Backup & Restore", onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                message?.let { (ok, text) ->
                    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.medium, color = (if (ok) Semantic.ok(mode) else MaterialTheme.colorScheme.error).copy(alpha = 0.14f)) {
                        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, tint = if (ok) Semantic.ok(mode) else MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(12.dp))
                            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { message = null }) { Icon(Icons.Outlined.Close, "Dismiss") }
                        }
                    }
                }

                SectionHeader("Back up")
                Group {
                    ListRow("Create a backup", "One .avx file", Icons.Outlined.Backup, onClick = { ask(StepUp.EXPORT, "Make a backup") { sheet = 1 } }, enabled = !busy)
                    RowDivider()
                    ListRow("Export flows", if (flows.isEmpty()) "No flows yet" else "${flows.size} flows", Icons.Outlined.IosShare,
                        onClick = { ask(StepUp.EXPORT, "Export flows") { sheet = 2 } }, enabled = !busy && flows.isNotEmpty())
                }

                SectionHeader("Restore")
                Group {
                    ListRow("Restore a backup", "Preview before anything changes", Icons.Outlined.SettingsBackupRestore, onClick = { ask(StepUp.RESTORE, "Restore a backup") { flowsOnlyPick = false; openLauncher.launch(arrayOf("*/*")) } }, enabled = !busy)
                    RowDivider()
                    ListRow("Import flows", "From a backup or someone else", Icons.Outlined.FileOpen, onClick = { ask(StepUp.RESTORE, "Import flows") { flowsOnlyPick = true; openLauncher.launch(arrayOf("*/*")) } }, enabled = !busy)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                HelpLink("backup", "How backups work")

                SectionHeader("Recovery points")
                if (recovery.isEmpty()) Group { Text("None yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                else Group {
                    recovery.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        ListRow("Before a restore", "${fmtDate(r.time)} · ${fmtSize(r.size)}", Icons.Outlined.History, trailing = {
                            Row {
                                TextButton(onClick = { restore.openRecovery(r.file) }) { Text("Restore") }
                                IconButton(onClick = { deleteRecovery = r }) { Icon(Icons.Outlined.Delete, "Delete recovery point") }
                            }
                        })
                    }
                }

                SectionHeader("Backup history")
                if (history.isEmpty()) Group { Text("No backups yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                else {
                    Group {
                        history.forEachIndexed { i, h ->
                            if (i > 0) RowDivider()
                            ListRow(h.name, buildString {
                                append(fmtDate(h.time)).append(" · ")
                                if (h.flows > 0) append("${h.flows} flow${if (h.flows == 1) "" else "s"}")
                                if (h.settings > 0) append(if (h.flows > 0) " · ${h.settings} settings" else "${h.settings} settings")
                                append(" · ${fmtSize(h.size)} · ${h.how}")
                            }, Icons.Outlined.Description, trailing = { if (h.isPasswordProtected) StatusChip("Protected", Semantic.ok(mode)) })
                        }
                    }
                    TextButton(onClick = { BackupManager.clearHistory(ctx); refreshLists() }) { Text("Clear history") }
                }

                HelpLink("backup", "What is and is not included")
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    when (sheet) {
        1 -> CreateSheet(flows.size, onDismiss = { sheet = 0 }) { cats, pw, share -> make(cats, null, pw, share) }
        2 -> ExportSheet(flows, onDismiss = { sheet = 0 }) { ids, pw, share -> make(setOf(BackupCategory.FLOWS), ids, pw, share) }
    }
    RestoreFlowUi(restore)
    deleteRecovery?.let { r ->
        AlertDialog(
            onDismissRequest = { deleteRecovery = null }, title = { Text("Delete this recovery point?") },
            text = { Text("Saved on ${fmtDate(r.time)}. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { BackupManager.deleteRecovery(r); deleteRecovery = null; refreshLists() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleteRecovery = null }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------------------------------- sheets

/** Optional password with confirmation. [valid] reports whether the current input is acceptable. */
@Composable
private fun PasswordFields(
    enabled: Boolean, onEnabled: (Boolean) -> Unit, pw: String, onPw: (String) -> Unit, confirm: String, onConfirm: (String) -> Unit,
    canRemember: Boolean = false, remember: Boolean = false, onRemember: (Boolean) -> Unit = {}, onUseSaved: (() -> Unit)? = null
) {
    Group { SwitchRow("Protect with a password", null, enabled, onChange = onEnabled) }
    if (enabled) {
        if (onUseSaved != null) TextButton(onClick = onUseSaved) { Text("Use the saved password (fingerprint or face)") }
        OutlinedTextField(pw, onPw, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
            supportingText = { Text("At least 8 characters") }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
        OutlinedTextField(confirm, onConfirm, singleLine = true, label = { Text("Repeat password") }, visualTransformation = PasswordVisualTransformation(),
            isError = confirm.isNotEmpty() && confirm != pw, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        Caption("A forgotten password cannot be recovered.")
        if (canRemember) Group { SwitchRow("Remember it with my fingerprint or face", "Kept in a key that only opens after a fingerprint or face check", remember, onChange = onRemember) }
    }
}

/** What the two backup sheets share: the saved password, and saving a new one after a fingerprint or face check. */
private class PasswordHelper(val activity: androidx.fragment.app.FragmentActivity?, val ctx: android.content.Context) {
    val canRemember get() = activity != null && Biometrics.hasStrongBiometric(ctx)
    val saved get() = Core.store.savedBackupPassword
    fun useSaved(onOpen: (String) -> Unit) {
        val a = activity ?: return; val s = saved ?: return
        GateKey.open(a, s) { chars ->
            if (chars != null) { val p = String(chars); chars.fill('\u0000'); onOpen(p) }
            else android.widget.Toast.makeText(ctx, "The saved password could not be opened. It may have been removed when fingerprints changed.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    fun rememberThen(pw: String, go: () -> Unit) {
        val a = activity ?: run { go(); return }
        GateKey.save(a, pw.toCharArray()) { sealed ->
            if (sealed != null) Core.store.savedBackupPassword = sealed
            else android.widget.Toast.makeText(ctx, "The password was not saved.", android.widget.Toast.LENGTH_SHORT).show()
            go()
        }
    }
}

private fun passwordOk(enabled: Boolean, pw: String, confirm: String) = !enabled || (pw.length >= 8 && pw == confirm)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CreateSheet(flowCount: Int, onDismiss: () -> Unit, onGo: (Set<BackupCategory>, String, Boolean) -> Unit) {
    val s = Core.store
    val cats = remember { mutableStateListOf(*BackupCategory.entries.toTypedArray()) }
    var protect by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var rememberPw by remember { mutableStateOf(false) }
    val helper = PasswordHelper(Biometrics.activityOf(LocalContext.current), LocalContext.current)
    fun go(share: Boolean) { val run = { onGo(cats.toSet(), if (protect) pw else "", share) }; if (protect && rememberPw) helper.rememberThen(pw, run) else run() }
    val ok = cats.isNotEmpty() && passwordOk(protect, pw, confirm)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Create a backup", style = MaterialTheme.typography.titleLarge)
            Group {
                BackupCategory.entries.forEachIndexed { i, c ->
                    if (i > 0) RowDivider()
                    val detail = when (c) {
                        BackupCategory.FLOWS -> "$flowCount flow${if (flowCount == 1) "" else "s"}"
                        BackupCategory.APPS -> "${s.selectedApps.size} app${if (s.selectedApps.size == 1) "" else "s"}"
                        else -> c.blurb
                    }
                    SwitchRow(c.label, detail, c in cats) { if (it) cats.add(c) else cats.remove(c) }
                }
            }
            PasswordFields(protect, { protect = it }, pw, { pw = it }, confirm, { confirm = it },
                canRemember = helper.canRemember, remember = rememberPw, onRemember = { rememberPw = it },
                onUseSaved = if (helper.saved != null && helper.activity != null) { { helper.useSaved { p -> pw = p; confirm = p } } } else null)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Share", Modifier.weight(1f), Icons.Outlined.IosShare, enabled = ok) { go(true) }
                PrimaryButton("Save to file", Modifier.weight(1f), Icons.Outlined.Save, enabled = ok) { go(false) }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ExportSheet(flows: List<Workflow>, onDismiss: () -> Unit, onGo: (Set<String>, String, Boolean) -> Unit) {
    val picked = remember { mutableStateListOf<String>().apply { addAll(flows.map { it.id }) } }
    var protect by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var rememberPw by remember { mutableStateOf(false) }
    val helper = PasswordHelper(Biometrics.activityOf(LocalContext.current), LocalContext.current)
    fun go(share: Boolean) { val run = { onGo(picked.toSet(), if (protect) pw else "", share) }; if (protect && rememberPw) helper.rememberThen(pw, run) else run() }
    val ok = picked.isNotEmpty() && passwordOk(protect, pw, confirm)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Export flows", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { if (picked.size == flows.size) picked.clear() else { picked.clear(); picked.addAll(flows.map { it.id }) } }) { Text(if (picked.size == flows.size) "None" else "All") }
            }
            Group {
                flows.forEachIndexed { i, f ->
                    if (i > 0) RowDivider()
                    SwitchRow(f.name, listOfNotNull(f.folder.takeIf { it.isNotBlank() }, f.tags.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" · ").ifBlank { null }, f.id in picked) {
                        if (it) picked.add(f.id) else picked.remove(f.id)
                    }
                }
            }
            PasswordFields(protect, { protect = it }, pw, { pw = it }, confirm, { confirm = it },
                canRemember = helper.canRemember, remember = rememberPw, onRemember = { rememberPw = it },
                onUseSaved = if (helper.saved != null && helper.activity != null) { { helper.useSaved { p -> pw = p; confirm = p } } } else null)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Share", Modifier.weight(1f), Icons.Outlined.IosShare, enabled = ok) { go(true) }
                PrimaryButton("Save to file", Modifier.weight(1f), Icons.Outlined.Save, enabled = ok) { go(false) }
            }
        }
    }
}

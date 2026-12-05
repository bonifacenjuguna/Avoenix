package com.avoenix.app.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.ui.unit.dp
import com.avoenix.app.backup.AutoBackupEvery
import com.avoenix.app.backup.AutoBackupPlan
import com.avoenix.app.backup.AutoBackupWorker
import com.avoenix.app.backup.BackupManager
import com.avoenix.app.core.Core
import com.avoenix.app.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings > Automatic backups: how often, how many to keep, an optional second copy in a folder you pick, and the password that protects them. */
@Composable
fun AutoBackupScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = Core.store
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(store.autoBackupOn) }
    var hours by remember { mutableStateOf(AutoBackupEvery.fromHours(store.autoBackupHours).hours) }
    var keep by remember { mutableStateOf(store.autoBackupKeep) }
    var folder by remember { mutableStateOf(store.autoBackupFolder) }
    var hasPw by remember { mutableStateOf(store.autoBackupPassword != null) }
    var lastText by remember { mutableStateOf(store.autoBackupLastResult) }
    var lastTime by remember { mutableStateOf(store.autoBackupLast) }
    var kept by remember { mutableStateOf(BackupManager.autoBackups(ctx).size) }
    var working by remember { mutableStateOf(false) }
    var pwDialog by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            store.autoBackupFolder = uri.toString(); folder = uri.toString()
            if (!hasPw) pwDialog = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Automatic backups", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Group {
                SwitchRow("Back up automatically", "Flows and settings, checked by reading each backup back", on) { on = it; store.autoBackupOn = it; AutoBackupWorker.apply(ctx) }
            }
            HelpLink("autobackup", "How automatic backups work")

            SectionHeader("How often")
            Group {
                AutoBackupEvery.entries.forEachIndexed { i, e ->
                    if (i > 0) RowDivider()
                    ListRow(e.label, onClick = { hours = e.hours; store.autoBackupHours = e.hours },
                        trailing = { RadioButton(selected = hours == e.hours, onClick = { hours = e.hours; store.autoBackupHours = e.hours }) })
                }
            }

            SectionHeader("How many to keep")
            Group {
                AutoBackupPlan.KEEP_CHOICES.forEachIndexed { i, n ->
                    if (i > 0) RowDivider()
                    ListRow("The newest $n", onClick = { keep = n; store.autoBackupKeep = n },
                        trailing = { RadioButton(selected = keep == n, onClick = { keep = n; store.autoBackupKeep = n }) })
                }
            }

            SectionHeader("A copy outside the app")
            Group {
                ListRow("Folder", folder?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Chosen" } ?: "None chosen",
                    Icons.Outlined.Folder, onClick = { pick.launch(null) })
                if (folder != null) {
                    RowDivider()
                    ListRow("Stop copying to the folder", icon = Icons.Outlined.Close, onClick = {
                        runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        store.autoBackupFolder = null; folder = null
                    })
                }
            }
            Caption("Only copied when a password is set.")

            SectionHeader("Password")
            Group {
                ListRow(if (hasPw) "Change the password" else "Set a password", if (hasPw) "Automatic backups are password-protected" else "Backups in the app are unprotected until you set one",
                    Icons.Outlined.Key, onClick = { pwDialog = true })
                if (hasPw) {
                    RowDivider()
                    ListRow("Remove the password", "Also stops copying to the folder", Icons.Outlined.Close, onClick = {
                        store.autoBackupPassword = null; hasPw = false
                        store.autoBackupFolder = null; folder = null
                    })
                }
            }
            Caption("Write it down. A forgotten password cannot be recovered.")

            SectionHeader("Status")
            Group {
                ListRow("Last backup", if (lastTime == 0L) "None yet" else fmtDate(lastTime) + (if (lastText.isNotBlank()) "\n$lastText" else ""))
                RowDivider()
                ListRow("Kept inside the app", "$kept backup${if (kept == 1) "" else "s"}")
                RowDivider()
                ListRow(if (working) "Backing up…" else "Back up now", icon = Icons.Outlined.Backup, enabled = !working, onClick = {
                    working = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { BackupManager.runAutoBackup(ctx) }
                        working = false; lastText = Core.store.autoBackupLastResult; lastTime = Core.store.autoBackupLast; kept = BackupManager.autoBackups(ctx).size
                        Toast.makeText(ctx, if (r.ok) "Backup saved." else "Backup failed: ${r.message}", Toast.LENGTH_LONG).show()
                    }
                })
            }
            Caption("Backups inside the app are lost if you uninstall.")
            Spacer(Modifier.height(24.dp))
        }
    }

    if (pwDialog) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        val ok = a.length >= 8 && a == b
        AlertDialog(
            onDismissRequest = { pwDialog = false },
            title = { Text("Backup password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("At least 8 characters. A forgotten one cannot be recovered.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(a, { a = it.take(64) }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(b, { b = it.take(64) }, label = { Text("Repeat it") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = ok, onClick = {
                    val sealed = Vault.seal(a, "ab_pw")
                    if (sealed == null) Toast.makeText(ctx, "This phone's Keystore could not be used, so the password was not saved.", Toast.LENGTH_LONG).show()
                    else { store.autoBackupPassword = sealed; hasPw = true; pwDialog = false }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pwDialog = false }) { Text("Cancel") } }
        )
    }
}

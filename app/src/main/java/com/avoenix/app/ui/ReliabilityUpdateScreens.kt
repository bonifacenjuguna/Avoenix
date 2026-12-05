package com.avoenix.app.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.avoenix.app.core.Core
import com.avoenix.app.update.ReleaseInfo
import com.avoenix.app.update.UpdateChecker
import com.avoenix.app.update.UpdateRules
import kotlinx.coroutines.launch
import java.io.File

/** Settings > Keep Avoenix running: the battery setting that stops Android from cutting off the overlay, schedules and triggers. */
@Composable
fun ReliabilityScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val tick = rememberTick(1500)
    val unrestricted = remember(tick) { (ctx.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName) }
    val mode = themeMode()
    Column(Modifier.fillMaxSize()) {
        AvTopBar("Keep Avoenix running", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Group {
                ListRow("Battery optimisation", if (unrestricted) "Avoenix is not restricted" else "Android may stop Avoenix in the background",
                    Icons.Outlined.BatteryChargingFull,
                    trailing = { StatusChip(if (unrestricted) "Good" else "Restricted", if (unrestricted) Semantic.ok(mode) else Semantic.warn(mode)) })
                RowDivider()
                ListRow("Open battery settings", "Find Avoenix in the list and choose Don't optimise", Icons.Outlined.Settings, onClick = {
                    val i = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { ctx.startActivity(i) }.onFailure { Toast.makeText(ctx, "Open Settings, Apps, Avoenix, Battery.", Toast.LENGTH_LONG).show() }
                })
                RowDivider()
                ListRow("Open Avoenix's app settings", "Battery, permissions and notifications for Avoenix", Icons.Outlined.Info, onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
            }
            HelpLink("running", "Why Avoenix needs to keep running")
            SectionHeader("If flows still stop by themselves")
            Group {
                ListRow("Allow background activity", "Choose Unrestricted if your phone offers it")
                RowDivider()
                ListRow("Allow auto-start", "Often under Security, Battery or App launch")
                RowDivider()
                ListRow("Lock Avoenix in Recents", "Long-press Avoenix in the app switcher")
            }
                        Spacer(Modifier.height(24.dp))
        }
    }
}

/** Settings > Check for updates. Only runs when you tap; the download is verified before the installer is offered. */
@Composable
fun UpdatesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = remember { appVersionName(ctx) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<ReleaseInfo?>(null) }
    var status by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1) }
    var verified by remember { mutableStateOf<File?>(null) }
    val newer = info?.let { UpdateRules.isNewer(it.version, current) } == true

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Check for updates", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Group {
                ListRow("Installed version", current)
                RowDivider()
                ListRow(if (busy && progress < 0) "Checking…" else "Check now", "Asks GitHub for the newest release information", Icons.Outlined.SystemUpdate, enabled = !busy, onClick = {
                    busy = true; verified = null; progress = -1; status = ""
                    scope.launch {
                        try {
                            val r = UpdateChecker.fetchLatest()
                            info = r; Core.store.updateLastChecked = System.currentTimeMillis()
                            status = if (UpdateRules.isNewer(r.version, current)) "Version ${r.version} is available." else "You have the newest version."
                        } catch (e: Exception) { info = null; status = e.message ?: "The check failed." }
                        busy = false
                    }
                })
            }
            if (status.isNotBlank()) Caption(status)
            if (Core.store.updateLastChecked > 0L) Caption("Last checked ${fmtDate(Core.store.updateLastChecked)}.")

            val r = info
            if (r != null && newer) {
                SectionHeader("Version ${r.version}")
                Group {
                    ListRow("Released", r.date.ifBlank { "Date not listed" })
                    RowDivider()
                    ListRow("SHA-256 published for it", r.sha256.chunked(16).joinToString("\n"))
                    RowDivider()
                    if (verified == null) {
                        ListRow(if (busy) (if (progress >= 0) "Downloading… $progress%" else "Working…") else "Download and verify", "The file is checked before you can install it", Icons.Outlined.Download, enabled = !busy, onClick = {
                            busy = true; progress = 0
                            scope.launch {
                                try {
                                    verified = UpdateChecker.downloadAndVerify(ctx, r) { progress = it }
                                    status = "Verified: the SHA-256 matches and it is signed with the same certificate as your Avoenix."
                                } catch (e: Exception) { status = e.message ?: "The download failed." }
                                busy = false; progress = -1
                            }
                        })
                    } else {
                        ListRow("Install", "Android will ask you to confirm", Icons.Outlined.CheckCircle, onClick = {
                            UpdateChecker.install(ctx, verified!!)?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() }
                        })
                    }
                }
                Caption("A failed check deletes the file and installs nothing.")
            }
            SectionHeader("Prefer to do it yourself?")
            Group {
                ListRow("Open the releases page", "Compare the SHA-256 shown there with the file you download", Icons.Outlined.Public, onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateRules.RELEASES_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
            }
            HelpLink("updates", "How update checks work")
            Spacer(Modifier.height(24.dp))
        }
    }
}

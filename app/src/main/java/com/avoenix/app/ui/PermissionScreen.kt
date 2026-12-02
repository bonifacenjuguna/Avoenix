package com.avoenix.app.ui

import android.widget.Toast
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
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions

private data class PermRow(
    val title: String,
    val purpose: String,
    val usedBy: String,
    val granted: Boolean,
    val required: Boolean,
    val grant: () -> Unit
)

@Composable
fun PermissionCentreScreen(toggle: (Engine, Boolean) -> Unit, requestPerm: (Array<String>, (Boolean) -> Unit) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val tick = rememberTick(1500)
    var bump by remember { mutableIntStateOf(0) }
    val observing by Core.observing.collectAsStateWithLifecycle()
    var cats by remember { mutableStateOf(Core.store.categories) }
    val apps = Core.store.selectedApps
    fun note(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

    // Re-evaluated on every tick so returning from Android settings shows the new state.
    val rows = remember(tick) {
        listOf(
            PermRow("Display over other apps", "Floating controls", "Overlay Engine",
                Permissions.overlay(ctx), true, { Permissions.overlaySettings(ctx) }),
            PermRow("Accessibility service", "Reads and taps selected apps", "Accessibility and Automation engines",
                Permissions.accessibility(ctx), false, { Permissions.accessibilitySettings(ctx) }),
            PermRow("Notifications", "Status and Stop actions", "Overlay and Capture engines",
                Permissions.notifications(ctx), false, {
                    requestPerm(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS)) { ok -> if (!ok) Permissions.notificationSettings(ctx) }
                }),
            PermRow("Microphone", "Audio in recordings", "Capture Engine (optional)",
                Permissions.microphone(ctx), false, {
                    requestPerm(arrayOf(android.Manifest.permission.RECORD_AUDIO)) { ok -> if (!ok) Permissions.appDetails(ctx) }
                }),
            PermRow("Photos and videos", "Lists earlier captures", "Library",
                Permissions.mediaRead(ctx), false, {
                    requestPerm(Permissions.mediaReadPermissions()) { ok -> if (!ok) Permissions.appDetails(ctx) }
                }),
        ) + (if (Permissions.needsLegacyWrite()) listOf(
            PermRow("Storage write (Android 9 and older)", "Saves captures", "Capture Engine",
                Permissions.legacyWrite(ctx), true, {
                    requestPerm(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) Permissions.appDetails(ctx) }
                })
        ) else emptyList()) + listOf(
            PermRow("Notification access", "Starts your notification rules", "Notification Engine",
                Permissions.notificationListener(ctx), false, { Permissions.notificationListenerSettings(ctx) }),
            PermRow("Unrestricted battery", "Keeps the overlay alive", "Overlay Engine (optional)",
                Permissions.batteryUnrestricted(ctx), false, { Permissions.batterySettings(ctx) })
        )
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Permission and Privacy Centre", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionHeader("Engines")
            Group {
                Engine.entries.forEachIndexed { i, e ->
                    if (i > 0) RowDivider()
                    val st = remember(tick, bump) { Core.status(ctx, e) }
                    val on = remember(tick, bump) { Core.store.engineEnabled(e) }
                    val (txt, col) = when (st) {
                        EngineStatus.ENABLED -> "On" to Semantic.ok(mode)
                        EngineStatus.DISABLED -> "Off" to MaterialTheme.colorScheme.onSurfaceVariant
                        EngineStatus.AUTH_REQUIRED -> "Needs permission" to Semantic.warn(mode)
                        EngineStatus.UNAVAILABLE -> "Unavailable" to Semantic.danger(mode)
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.label, style = MaterialTheme.typography.bodyLarge)
                            Text(engineWhy(e).first, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            StatusChip(txt, col)
                        }
                        Spacer(Modifier.width(12.dp))
                        AvSwitch(checked = on, onCheckedChange = { toggle(e, it); bump++ })
                    }
                }
            }
            HelpLink("permissions", "What each permission does")

            SectionHeader("Permissions")
            rows.forEachIndexed { i, r ->
                Group(Modifier.padding(bottom = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            StatusChip(if (r.granted) "Granted" else if (r.required) "Required" else "Not granted", if (r.granted) Semantic.ok(mode) else Semantic.warn(mode))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(r.purpose, style = MaterialTheme.typography.bodyMedium)
                        Text("Used by: ${r.usedBy}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        if (!r.granted) {
                            Spacer(Modifier.height(10.dp))
                            SecondaryButton("Grant", icon = Icons.Outlined.Check) { r.grant() }
                        }
                    }
                }
            }
            Group(Modifier.padding(bottom = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Screen capture", style = MaterialTheme.typography.titleSmall)
                    Text("Asked by Android each session", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }

            SectionHeader("Observation")
            Group {
                ListRow("Observation", when {
                    !Permissions.accessibility(ctx) -> "Needs the accessibility service"
                    apps.isEmpty() -> "Add a supported app first"
                    observing -> "Running on ${apps.size} selected app(s)"
                    else -> "Off"
                }, trailing = {
                    StatusChip(if (observing) "On" else "Off", if (observing) Semantic.ok(mode) else MaterialTheme.colorScheme.onSurfaceVariant)
                })
            }

            SectionHeader("What may be collected")
            Group {
                DataCategory.entries.forEachIndexed { i, c ->
                    if (i > 0) RowDivider()
                    SwitchRow(c.label, null, c in cats) { on ->
                        cats = if (on) cats + c else cats - c
                        Core.store.categories = cats
                    }
                }
            }

            SectionHeader("What is stored")
            Group {
                ListRow("Flows and settings", "This device only")
                RowDivider()
                ListRow("Observations", "Memory only, never saved")
                RowDivider()
                ListRow("Screenshots and recordings", "Pictures and Movies")
            }
            HelpLink("privacy", "Your data and privacy")
            PermissionLegalLinks()
            Spacer(Modifier.height(24.dp))
        }
    }
}

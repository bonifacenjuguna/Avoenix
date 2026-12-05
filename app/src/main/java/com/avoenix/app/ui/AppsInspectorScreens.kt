package com.avoenix.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.accessibility.AvoenixAccessibilityService
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppEntry(val pkg: String, val label: String)

private fun loadApps(ctx: Context): List<AppEntry> {
    val pm = ctx.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.pkg != ctx.packageName }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

/** App icons are loaded off the main thread and kept in memory so scrolling the list stays smooth. */
private val iconCache = LruCache<String, Bitmap>(160)

@Composable
fun SupportedAppIcon(pkg: String, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(iconCache.get(pkg), pkg) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching {
                val px = (size.value * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(48)
                ctx.packageManager.getApplicationIcon(pkg).toBitmap(px, px).also { iconCache.put(pkg, it) }
            }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(10.dp)))
    else Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        Icon(Icons.Outlined.Apps, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(size / 2))
    }
}

@Composable
fun SupportedAppsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = Core.store
    val apps by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { loadApps(ctx) } }
    var selected by remember { mutableStateOf(s.selectedApps) }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    val fg by Core.foregroundPackage.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Supported Apps", onBack)
        val list = apps
        if (list == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search apps") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selected.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HelpLink("apps", "What selecting does", Modifier.padding(top = 0.dp))
                }
            }
            val shown = list.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
            if (shown.isEmpty()) item { EmptyState(Icons.Outlined.Search, "No apps found", "Try a different name.") }
            items(shown, key = { it.pkg }) { a ->
                val on = a.pkg in selected
                Group(Modifier.padding(vertical = 3.dp)) {
                    ListRow(
                        a.label,
                        a.pkg + "\n" + (if (!on) "Not selected" else capLine(s.appCapabilities(a.pkg))) + if (fg == a.pkg) " · active now" else "",
                        leading = { SupportedAppIcon(a.pkg) },
                        onClick = if (on) ({ open = if (open == a.pkg) null else a.pkg }) else null,
                        trailing = {
                            AvSwitch(checked = on, onCheckedChange = {
                                selected = if (it) selected + a.pkg else selected - a.pkg
                                s.selectedApps = selected
                                Core.log(Engine.ACCESSIBILITY, (if (it) "Added " else "Removed ") + a.label + " in Supported Apps")
                            })
                        }
                    )
                    if (on && open == a.pkg) {
                        var caps by remember(a.pkg) { mutableStateOf(s.appCapabilities(a.pkg)) }
                        listOf("OBSERVE" to "Observe and collect data", "INTERACT" to "Let flows tap and scroll", "CAPTURE" to "Let flows take screenshots", "NOTIFICATIONS" to "Use its notifications to start rules").forEach { (k, label) ->
                            RowDivider()
                            SwitchRow(label, null, k in caps) { v -> caps = if (v) caps + k else caps - k; s.setAppCapabilities(a.pkg, caps) }
                        }
                    }
                }
            }
        }
    }
}

private fun capLine(c: Set<String>) =
    "Selected · " + (listOf("OBSERVE" to "observe", "INTERACT" to "interact", "CAPTURE" to "capture", "NOTIFICATIONS" to "notifications").filter { it.first in c }.joinToString(", ") { it.second }.ifBlank { "no capabilities" })

@Composable
fun InspectorScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val tree by Core.inspectorTree.collectAsStateWithLifecycle()
    val connected by Core.accessibilityConnected.collectAsStateWithLifecycle()
    val mode = themeMode()
    var auto by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val tick = rememberTick(2000)

    fun refresh() {
        if (!EngineControl.ensure(ctx, Engine.ACCESSIBILITY, "The inspector needs the Accessibility Engine.")) { auto = false; return }
        val svc = AvoenixAccessibilityService.instance
        if (svc == null) { msg = "The accessibility service is starting. Try again in a moment."; return }
        val t = svc.snapshotTree()
        Core.setInspectorTree(t)
        msg = if (t.isEmpty()) "Nothing to show. Add the app in Supported Apps, then use Inspect screen." else null
    }
    LaunchedEffect(tick, auto) { if (auto) refresh() }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("UI Inspector", onBack) {
            IconButton(onClick = { Core.setInspectorTree(emptyList()); msg = null }) { Icon(Icons.Outlined.Close, "Clear") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                EngineHint(Engine.ACCESSIBILITY, "The Accessibility Engine is off.")
                Group {
                    SwitchRow("Auto-refresh every 2 s", null, auto) { auto = it }
                }
                Spacer(Modifier.height(10.dp))
                PrimaryButton("Capture hierarchy now", Modifier.fillMaxWidth(), Icons.Outlined.Refresh) { refresh() }
                HelpLink("apps", "Fastest way to inspect")
                msg?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Semantic.warn(mode), modifier = Modifier.padding(bottom = 8.dp)) }
                if (tree.isNotEmpty()) SectionHeader("${tree.size} elements")
            }
            items(tree.size) { i ->
                val n = tree[i]
                Column(Modifier.padding(start = (n.depth.coerceAtMost(10) * 8).dp, top = 6.dp, bottom = 6.dp)) {
                    Text(n.className + (if (n.clickable) "  clickable" else "") + (if (n.scrollable) "  scrollable" else ""), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    n.text?.takeIf { it.isNotBlank() }?.let { Text("text: $it", style = MaterialTheme.typography.bodySmall) }
                    n.description?.takeIf { it.isNotBlank() }?.let { Text("description: $it", style = MaterialTheme.typography.bodySmall) }
                    n.viewId?.let { Text("id: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace) }
                    Text("bounds: ${n.bounds}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (tree.isEmpty() && msg == null) item { EmptyState(Icons.Outlined.Search, "No snapshot yet", "Capture a supported app to see its elements.") }
        }
    }
}

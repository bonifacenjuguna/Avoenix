package com.avoenix.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.capture.CaptureService
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.storage.MediaItem
import kotlinx.coroutines.delay

/** Home: search, what is running now, and quick actions. History lives in Activity and History only. */
@Composable
fun HomeScreen(vm: LibraryViewModel, go: (Dest) -> Unit, onMenu: () -> Unit, openItem: (MediaItem) -> Unit) {
    val ctx = LocalContext.current
    val recording by Core.recording.collectAsStateWithLifecycle()
    val secs by Core.recordingSeconds.collectAsStateWithLifecycle()
    val observing by Core.observing.collectAsStateWithLifecycle()
    val paused by Core.observationPaused.collectAsStateWithLifecycle()
    val active by Core.activeWorkflowId.collectAsStateWithLifecycle()
    val workflows by Core.workflows.collectAsStateWithLifecycle()
    val activity by Core.activity.collectAsStateWithLifecycle()
    val lib by vm.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp)) {
        var query by rememberSaveable { mutableStateOf("") }
        var focused by remember { mutableStateOf(false) }
        var recents by remember { mutableStateOf(Core.store.recentSearches) }
        val focus = LocalFocusManager.current
        val showSearch = focused || query.isNotEmpty()
        fun closeSearch() { query = ""; focus.clearFocus() }
        BackHandler(enabled = showSearch) { closeSearch() }
        fun saveRecent(q: String) { Core.store.addRecentSearch(q); recents = Core.store.recentSearches }

        SearchRow(query, { query = it }, { focused = it }, showSearch, { closeSearch() }, onMenu, onSubmit = { saveRecent(query); focus.clearFocus() })

        if (showSearch) {
            val hits = remember(query, workflows, lib.items, activity) {
                buildHits(query, workflows, lib.items, activity, go, openItem)
            }
            SearchPanel(query, hits, recents,
                onPick = { query = it },
                onClearRecents = { Core.store.recentSearches = emptyList(); recents = emptyList() },
                onHit = { h -> saveRecent(query); closeSearch(); h.action() })
            return@Column
        }

        val workflowName = workflows.firstOrNull { it.id == active }?.name
        SectionHeader("Running now")
        Group {
            if (!recording && workflowName == null && !observing) {
                Text("Nothing is running.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            if (recording) {
                ListRow("Recording", "%02d:%02d".format(secs / 60, secs % 60), Icons.Outlined.Videocam, trailing = {
                    SecondaryButton("Stop", icon = Icons.Outlined.Stop) { CaptureService.send(ctx, CaptureService.ACTION_REC_STOP) }
                })
            }
            if (workflowName != null) {
                if (recording) RowDivider()
                ListRow(workflowName, "Flow running", Icons.Outlined.AccountTree, trailing = {
                    DangerButton("Stop", icon = Icons.Outlined.Stop) { Core.emit(CoreEvent.EmergencyStop) }
                })
            }
            if (observing) {
                if (recording || workflowName != null) RowDivider()
                ListRow(if (paused) "Observation paused" else "Observing selected apps", null, Icons.Outlined.Visibility, trailing = {
                    SecondaryButton("Stop") { Core.observing.value = false; Core.observationPaused.value = false }
                })
            }
        }

        SectionHeader("Quick actions")

        // Setup tile: only while an essential permission is missing. When the last one is granted the ring turns green,
        // the tile shows "All set" for a moment, then the grid closes up without it.
        val tick = rememberTick(1500)
        val missingNow = remember(tick) { Permissions.missingEssentials(ctx) }
        var showSetup by remember { mutableStateOf(missingNow.isNotEmpty()) }
        LaunchedEffect(missingNow.isEmpty()) { if (missingNow.isEmpty()) { delay(1200); showSetup = false } else showSetup = true }

        val tiles = buildList<@Composable (Modifier) -> Unit> {
            if (showSetup) add { m ->
                SetupTile(granted = (Permissions.ESSENTIAL_COUNT - missingNow.size).coerceIn(0, Permissions.ESSENTIAL_COUNT), total = Permissions.ESSENTIAL_COUNT, modifier = m) { go(Dest.PERMISSIONS) }
            }
            add { m ->
                QuickTile(Icons.Outlined.CameraAlt, "Screenshot", m) {
                    if (EngineControl.ensure(ctx, Engine.CAPTURE, "Screenshots need the Capture Engine.")) CaptureService.send(ctx, CaptureService.ACTION_SHOT)
                }
            }
            add { m ->
                if (recording) QuickTile(Icons.Outlined.Stop, "Stop recording", m, danger = true) { CaptureService.send(ctx, CaptureService.ACTION_REC_STOP) }
                else QuickTile(Icons.Outlined.Videocam, "Record screen", m) {
                    if (EngineControl.ensure(ctx, Engine.CAPTURE, "Recording needs the Capture Engine.")) CaptureService.send(ctx, CaptureService.ACTION_REC_START)
                }
            }
            add { m -> QuickTile(Icons.Outlined.Search, "Inspect an app", m) { go(Dest.INSPECTOR) } }
            add { m -> QuickTile(Icons.Outlined.AccountTree, "Build a flow", m) { go(Dest.AUTOMATION) } }
            add { m -> QuickTile(Icons.Outlined.Schedule, "Schedule", m) { go(Dest.SCHEDULES) } }
            add { m -> QuickTile(Icons.Outlined.History, "Activity & history", m, maxLines = 2) { go(Dest.ACTIVITY) } }
            add { m -> QuickTile(Icons.Outlined.Lightbulb, "Help", m) { go(Dest.HELP) } }
        }
        tiles.chunked(2).forEachIndexed { i, pair ->
            if (i > 0) Spacer(Modifier.height(10.dp))
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { tile -> tile(Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Every shortcut has the same footprint: an icon tile on top, the name underneath, nothing else. */
private val TileMinHeight = 112.dp

@Composable
private fun QuickTile(icon: ImageVector, label: String, modifier: Modifier, enabled: Boolean = true, danger: Boolean = false, maxLines: Int = 1, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.avCardButton(tint = if (danger) cs.error else null, enabled = enabled, onClick = onClick).heightIn(min = TileMinHeight).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon, if (danger) cs.error else cs.primary, enabled)
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (enabled) cs.onSurface else cs.onSurfaceVariant, maxLines = maxLines)
    }
}

/** Red with nothing granted, amber halfway, green when everything is. */
private fun setupColor(fraction: Float, mode: ThemeMode): Color {
    val bad = Semantic.danger(mode); val mid = Semantic.warn(mode); val good = Semantic.ok(mode)
    val f = fraction.coerceIn(0f, 1f)
    return if (f < 0.5f) androidx.compose.ui.graphics.lerp(bad, mid, f * 2f) else androidx.compose.ui.graphics.lerp(mid, good, (f - 0.5f) * 2f)
}

/**
 * The Permission Centre shortcut, same size as the others. The ring around the shield is the progress and the count sits
 * opposite it. Only the ring is coloured; the card itself stays neutral.
 */
@Composable
private fun SetupTile(granted: Int, total: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mode = themeMode()
    val fraction = if (total <= 0) 1f else granted / total.toFloat()
    val done = granted >= total
    val progress by animateFloatAsState(fraction, tween(500), label = "setupProgress")
    val ring by animateColorAsState(setupColor(fraction, mode), tween(500), label = "setupRing")
    Column(
        modifier.avCardButton(onClick = onClick).heightIn(min = TileMinHeight).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp), Alignment.Center) {
                CircularProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxSize(), color = ring.copy(alpha = 0.16f), strokeWidth = 4.dp, strokeCap = androidx.compose.ui.graphics.StrokeCap.Round)
                CircularProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxSize(), color = ring, strokeWidth = 4.dp, strokeCap = androidx.compose.ui.graphics.StrokeCap.Round)
                Icon(if (done) Icons.Outlined.Check else Icons.Outlined.Shield, null, tint = ring, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            Text("$granted/$total", style = MaterialTheme.typography.titleMedium, color = ring)
        }
        Text(if (done) "All set" else "Finish setup", style = MaterialTheme.typography.titleSmall, color = cs.onSurface, maxLines = 1)
    }
}

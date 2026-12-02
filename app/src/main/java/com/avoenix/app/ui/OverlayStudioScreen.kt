package com.avoenix.app.ui

import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.R
import com.avoenix.app.core.*
import com.avoenix.app.overlay.OverlayService
import kotlin.math.roundToInt

private val toolInfo = mapOf(
    "screenshot" to Pair("Screenshot", R.drawable.ic_camera),
    "record" to Pair("Record", R.drawable.ic_video),
    "observe" to Pair("Observe", R.drawable.ic_eye),
    "inspector" to Pair("Inspect screen", R.drawable.ic_inspect),
    "flows" to Pair("Flows", R.drawable.ic_flow),
    "app" to Pair("Open Avoenix", R.drawable.ic_app),
    "close" to Pair("Turn off overlay", R.drawable.ic_power),
    "lock" to Pair("Lock overlay", R.drawable.ic_lock)
)

private fun previewCaption(kind: Int) = when (kind) {
    0 -> "The orb. Hold to move it."
    1 -> "Tap the orb and your tools fan out."
    2 -> "The window. Drag a corner to resize."
    else -> "The pill shows while a flow runs."
}

@Composable
fun OverlayStudioScreen() {
    val ctx = LocalContext.current
    val s = Core.store
    val appTheme = themeMode()
    fun apply() = OverlayService.refresh(ctx)

    var ovTheme by remember { mutableStateOf(s.overlayTheme) }
    var radius by remember { mutableFloatStateOf(s.cornerRadiusDp.toFloat()) }
    var icon by remember { mutableFloatStateOf(s.iconSizeDp.toFloat()) }
    var handle by remember { mutableFloatStateOf(s.handleSizeDp.toFloat()) }
    var handleA by remember { mutableFloatStateOf(s.handleOpacity) }
    var panelA by remember { mutableFloatStateOf(s.panelOpacity) }
    var statusA by remember { mutableFloatStateOf(s.statusOpacity) }
    var snap by remember { mutableStateOf(s.edgeSnap) }
    var sideLock by remember { mutableStateOf(s.orbLocked) }
    var collapse by remember { mutableStateOf(s.collapseAfterAction) }
    var outside by remember { mutableStateOf(s.outsideTapMinimises) }
    var statusOn by remember { mutableStateOf(s.statusWindowEnabled) }
    var openMode by remember { mutableStateOf(if (s.defaultWindowMode == WindowMode.COMPACT) WindowMode.COMPACT else WindowMode.EXPANDED) }
    var tools by remember { mutableStateOf(s.overlayTools) }
    var orbStart by remember { mutableStateOf(s.orbStart) }
    var alwaysHere by remember { mutableStateOf(s.orbAlwaysStartHere) }
    var fanSpeed by remember { mutableStateOf(s.fanSpeed) }
    var autoClose by remember { mutableIntStateOf(s.fanAutoCloseSec) }
    var recShow by remember { mutableStateOf(s.overlayWhileRecording) }
    var recSize by remember { mutableFloatStateOf(s.recordOrbSizeDp.toFloat()) }
    var recAlpha by remember { mutableFloatStateOf(s.recordOrbOpacity) }
    var previewKind by remember { mutableIntStateOf(2) }
    var panelW by remember { mutableIntStateOf(s.panelWidthDp) }
    var panelH by remember { mutableIntStateOf(s.panelHeightDp) }
    var confirmReset by remember { mutableStateOf(false) }
    val lockedNow by Core.overlayLocked.collectAsStateWithLifecycle()
    var locked by remember { mutableStateOf(lockedNow) }
    LaunchedEffect(lockedNow) { locked = lockedNow }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Overlay Studio")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            EngineHint(Engine.OVERLAY, "The overlay is off.")

            SectionHeader("Live preview")
            PillTabs(listOf("Orb", "Actions", "Window", "Pill"), previewKind, { previewKind = it })
            Spacer(Modifier.height(10.dp))
            OverlayPreview(
                previewKind, Tokens.overlay(ovTheme, appTheme), radius.toInt(), icon.toInt(), handle.toInt(),
                when (previewKind) { 0 -> handleA; 3 -> statusA; else -> panelA }, snap, sideLock, tools
            )
            AvoSays(previewCaption(previewKind))

            AfterFirstFrame {
            SectionHeader("Behaviour")
            Group {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Opens as", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                    PillTabs(listOf("Quick actions", "Window"), if (openMode == WindowMode.COMPACT) 0 else 1, { i ->
                        openMode = if (i == 0) WindowMode.COMPACT else WindowMode.EXPANDED
                        s.defaultWindowMode = openMode
                        previewKind = if (i == 0) 1 else 2
                    })
                }
                RowDivider()
                SwitchRow("Snap to screen edge", null, snap) { snap = it; s.edgeSnap = it; apply(); previewKind = 0 }
                RowDivider()
                SwitchRow("Lock orb to a side", null, sideLock) {
                    sideLock = it; s.orbLocked = it
                    // A side-locked orb cannot sit mid-way along the top or bottom: pick the nearest start it can honour.
                    if (it && orbStart.needsFreeX) { orbStart = orbStart.forLockedSide(); s.orbStart = orbStart }
                    apply()
                }
                RowDivider()
                SwitchRow("Lock overlay", "Touch-through", locked) {
                    locked = it; Core.setOverlayLocked(it); OverlayService.refresh(ctx)
                }
                RowDivider()
                SwitchRow("Minimise after an action", null, collapse) { collapse = it; s.collapseAfterAction = it }
                RowDivider()
                SwitchRow("Tap outside to minimise", null, outside) { outside = it; s.outsideTapMinimises = it; apply() }
                RowDivider()
                SwitchRow("Status pill", null, statusOn) { statusOn = it; s.statusWindowEnabled = it; apply(); previewKind = 3 }
            }

            SectionHeader("Orb and quick actions")
            Group {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Where the orb starts", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (sideLock) "Locked to a side: top and bottom are off, corners still work."
                        else "Tap a spot. The orb glides there and keeps its place until you drag it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    OrbStartPicker(orbStart, sideLock) {
                        orbStart = it; s.orbStart = it; s.applyOrbStart(); previewKind = 0
                        OverlayService.moveToStart(ctx)
                    }
                }
                RowDivider()
                SwitchRow("Always start here", if (alwaysHere) "Back at ${orbStart.label.lowercase()} each time the overlay starts" else "Otherwise it starts where you left it",
                    alwaysHere) { alwaysHere = it; s.orbAlwaysStartHere = it }
                RowDivider()
                Box(Modifier.padding(16.dp)) {
                    DropdownField("Quick actions speed", FanSpeed.entries, fanSpeed, { it.label }) {
                        fanSpeed = it; s.fanSpeed = it; previewKind = 1
                    }
                }
                RowDivider()
                Box(Modifier.padding(16.dp)) {
                    DropdownField("Close quick actions after", listOf(0, 3, 5, 8, 15, 30), autoClose, { if (it == 0) "Never" else "$it seconds" }) {
                        autoClose = it; s.fanAutoCloseSec = it; previewKind = 1
                    }
                }
            }
            Caption(if (autoClose == 0) "Quick actions stay open until you tap the orb or outside them." else "Quick actions fold back into the orb after $autoClose seconds without a touch.")

            SectionHeader("While recording")
            Group {
                SwitchRow("Show the orb while recording",
                    if (recShow) "It will be in the video" else "Hidden, so it stays out of the video",
                    recShow) { recShow = it; s.overlayWhileRecording = it; apply(); previewKind = 0 }
                RowDivider()
                // Size and opacity only mean something while the orb is shown during a recording.
                Box {
                    Column(Modifier.alpha(if (recShow) 1f else 0.4f)) {
                        StudioSliderRow("Orb size", recSize, 24f..64f, "${recSize.toInt()} dp", onStart = { previewKind = 0 }, onFinished = { apply() }) { recSize = it; s.recordOrbSizeDp = it.toInt() }
                        RowDivider()
                        StudioSliderRow("Orb opacity", recAlpha, 0.2f..1f, "${(recAlpha * 100).toInt()}%", onStart = { previewKind = 0 }, onFinished = { apply() }) { recAlpha = it; s.recordOrbOpacity = it }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (!recShow) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })   // blocks the sliders while off
                }
            }
            Caption(if (recShow) "A smaller, fainter orb disturbs the video less. Screenshots taken during a recording hide it for a moment."
                    else "Switch this on if you want to reach the orb while recording. Its size and opacity can then be set separately.")

            SectionHeader("Appearance")
            Group {
                Box(Modifier.padding(16.dp)) {
                    DropdownField("Overlay theme", OverlayThemeMode.entries, ovTheme, { it.label }) { ovTheme = it; s.overlayTheme = it; apply() }
                }
                RowDivider()
                StudioSliderRow("Corner radius", radius, 4f..28f, "${radius.toInt()} dp", onStart = { previewKind = 2 }, onFinished = { apply() }) { radius = it; s.cornerRadiusDp = it.toInt() }
                RowDivider()
                StudioSliderRow("Icon size", icon, 18f..28f, "${icon.toInt()} dp", onStart = { previewKind = 2 }, onFinished = { apply() }) { icon = it; s.iconSizeDp = it.toInt() }
                RowDivider()
                StudioSliderRow("Handle size", handle, 40f..64f, "${handle.toInt()} dp", onStart = { previewKind = 0 }, onFinished = { apply() }) { handle = it; s.handleSizeDp = it.toInt() }
                RowDivider()
                StudioSliderRow("Handle opacity", handleA, 0.4f..1f, "${(handleA * 100).toInt()}%", onStart = { previewKind = 0 }, onFinished = { apply() }) { handleA = it; s.handleOpacity = it }
                RowDivider()
                StudioSliderRow("Window opacity", panelA, 0.6f..1f, "${(panelA * 100).toInt()}%", onStart = { previewKind = 2 }, onFinished = { apply() }) { panelA = it; s.panelOpacity = it }
                RowDivider()
                StudioSliderRow("Status pill opacity", statusA, 0.6f..1f, "${(statusA * 100).toInt()}%", onStart = { previewKind = 3 }, onFinished = { apply() }) { statusA = it; s.statusOpacity = it }
                RowDivider()
                ListRow("Reset appearance", null, Icons.Outlined.Refresh, onClick = {
                    ovTheme = OverlayThemeMode.FOLLOW; s.overlayTheme = ovTheme
                    radius = 18f; s.cornerRadiusDp = 18
                    icon = 22f; s.iconSizeDp = 22
                    handle = 48f; s.handleSizeDp = 48
                    handleA = 0.92f; s.handleOpacity = 0.92f
                    panelA = 0.97f; s.panelOpacity = 0.97f
                    statusA = 0.95f; s.statusOpacity = 0.95f
                    apply()
                })
            }

            SectionHeader("Tools in the overlay")
            Group {
                ToolsEditor(tools) { tools = it; s.overlayTools = it; apply() }
            }
            Caption("Drag the handle to reorder.")

            QuickTilesSection()

            SectionHeader("Window")
            Group {
                ListRow("Remembered size", "$panelW x $panelH dp")
                RowDivider()
                ListRow("Reset position and size", "Back to ${orbStart.label.lowercase()} at the default size", Icons.Outlined.Refresh, onClick = { confirmReset = true })
            }

            HelpLink("overlay", "Gestures and tips")
            Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        icon = { Icon(Icons.Outlined.Refresh, null) },
        title = { Text("Reset position and size?") },
        text = { Text("The overlay moves back to its start position (${orbStart.label.lowercase()}), closes to its orb, and the window returns to its default size (288 x 340 dp). Your tools, colours and other settings stay as they are.") },
        confirmButton = {
            TextButton(onClick = {
                confirmReset = false
                s.applyOrbStart(); s.panelWidthDp = 288; s.panelHeightDp = 340
                s.windowMode = WindowMode.MINIMISED; s.orbLocked = false; sideLock = false
                panelW = 288; panelH = 340
                apply()
                Toast.makeText(ctx, "Overlay position and size reset", Toast.LENGTH_SHORT).show()
            }) { Text("Reset") }
        },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
    )
}

/**
 * A little phone with eight spots around its edge: the four corners and the middle of each side. Spots the orb cannot
 * honour right now (top and bottom while it is locked to a side) are dimmed and do nothing.
 */
@Composable
private fun OrbStartPicker(selected: OrbStart, sideLocked: Boolean, onPick: (OrbStart) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        Box(
            Modifier.width(170.dp).height(250.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh)
                .border(2.dp, cs.outline, RoundedCornerShape(24.dp)).padding(10.dp)
        ) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(selected.label, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Text("start", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            fun spot(o: OrbStart, a: Alignment) = Pair(o, a)
            listOf(
                spot(OrbStart.TOP_LEFT, Alignment.TopStart), spot(OrbStart.TOP, Alignment.TopCenter), spot(OrbStart.TOP_RIGHT, Alignment.TopEnd),
                spot(OrbStart.LEFT, Alignment.CenterStart), spot(OrbStart.RIGHT, Alignment.CenterEnd),
                spot(OrbStart.BOTTOM_LEFT, Alignment.BottomStart), spot(OrbStart.BOTTOM, Alignment.BottomCenter), spot(OrbStart.BOTTOM_RIGHT, Alignment.BottomEnd)
            ).forEach { (o, a) ->
                val enabled = !(sideLocked && o.needsFreeX)
                val on = o == selected
                Box(
                    Modifier.align(a).size(40.dp).alpha(if (enabled) 1f else 0.25f).clip(CircleShape)
                        .background(if (on) cs.primary else cs.surface)
                        .border(1.5.dp, if (on) cs.primary else cs.outline, CircleShape)
                        .then(if (enabled) Modifier.clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(o) } else Modifier),
                    Alignment.Center
                ) {
                    if (on) Icon(painterResource(R.drawable.ic_logo), o.label, tint = cs.onPrimary, modifier = Modifier.size(20.dp))
                    else Box(Modifier.size(8.dp).clip(CircleShape).background(cs.onSurfaceVariant.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

/** Visible tools in a drag-to-reorder list, then any hidden tools underneath. */
@Composable
private fun ToolsEditor(tools: List<String>, onChange: (List<String>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val hidden = Store.ALL_TOOLS.filter { it !in tools }
    Column {
        if (tools.isEmpty()) {
            Text("No tools are shown. Switch one on below.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        } else {
            ToolOrderList(tools, onMove = onChange, onHide = { id -> onChange(tools - id) })
        }
        if (hidden.isNotEmpty()) {
            HorizontalDivider(color = cs.outline)
            Text("HIDDEN", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            hidden.forEach { id ->
                val info = toolInfo.getValue(id)
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(52.dp))
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(cs.onSurface.copy(alpha = 0.06f)), Alignment.Center) {
                        Icon(painterResource(info.second), null, tint = cs.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(info.first, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
                    AvSwitch(checked = false, onCheckedChange = { onChange(tools + id) })
                    Spacer(Modifier.width(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ToolOrderList(tools: List<String>, onMove: (List<String>) -> Unit, onHide: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rowH = 60.dp
    val rowPx = with(density) { rowH.toPx() }
    val latest = rememberUpdatedState(tools)
    val onMoveNow = rememberUpdatedState(onMove)
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var fromIdx by remember { mutableIntStateOf(0) }
    val toIdx = if (dragId == null) -1 else (fromIdx + (dragY / rowPx).roundToInt()).coerceIn(0, (tools.size - 1).coerceAtLeast(0))

    fun finish() {
        val id = dragId
        if (id != null) {
            val cur = latest.value
            val from = cur.indexOf(id)
            if (from >= 0) {
                val to = (from + (dragY / rowPx).roundToInt()).coerceIn(0, cur.size - 1)
                if (to != from) onMoveNow.value(cur.toMutableList().also { it.add(to, it.removeAt(from)) })
            }
        }
        dragId = null; dragY = 0f
    }

    Box(Modifier.fillMaxWidth().height(rowH * tools.size)) {
        tools.forEachIndexed { i, id ->
            key(id) {
                val info = toolInfo.getValue(id)
                val isDrag = id == dragId
                val shiftTarget = when {
                    dragId == null || isDrag -> 0f
                    fromIdx < toIdx && i in (fromIdx + 1)..toIdx -> -rowPx
                    fromIdx > toIdx && i in toIdx until fromIdx -> rowPx
                    else -> 0f
                }
                val shift by animateFloatAsState(shiftTarget, if (dragId == null) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "shift")
                val y = rowPx * i + (if (isDrag) dragY else shift)
                val shape = RoundedCornerShape(14.dp)
                Box(
                    Modifier.fillMaxWidth().height(rowH).offset { IntOffset(0, y.roundToInt()) }.zIndex(if (isDrag) 1f else 0f)
                        .then(if (isDrag) Modifier.shadow(10.dp, shape).background(cs.surfaceContainerHighest, shape) else Modifier)
                ) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(52.dp, rowH).pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = {
                                        fromIdx = latest.value.indexOf(id).coerceAtLeast(0)
                                        dragY = 0f; dragId = id
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val n = latest.value.size
                                        dragY = (dragY + amount.y).coerceIn(-fromIdx * rowPx, (n - 1 - fromIdx).coerceAtLeast(0) * rowPx)
                                    },
                                    onDragEnd = { finish() },
                                    onDragCancel = { finish() }
                                )
                            },
                            Alignment.Center
                        ) {
                            Icon(Icons.Outlined.DragHandle, "Drag to reorder ${info.first}", tint = if (isDrag) cs.primary else cs.onSurfaceVariant)
                        }
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(cs.primary.copy(alpha = 0.12f)), Alignment.Center) {
                            Icon(painterResource(info.second), null, tint = cs.primary, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(info.first, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        AvSwitch(checked = true, onCheckedChange = { onHide(id) })
                        Spacer(Modifier.width(16.dp))
                    }
                    if (i < tools.size - 1 && !isDrag) HorizontalDivider(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp), color = cs.outline)
                }
            }
        }
    }
}

/** A stand-in for an app behind the overlay, so transparency and shadows read the way they will on a real screen. */
@Composable
private fun MockScreen() {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(cs.surfaceContainerHigh, cs.surfaceContainerLow)))) {
        Box(Modifier.align(Alignment.TopEnd).offset(x = 50.dp, y = (-50).dp).size(170.dp).background(cs.primary.copy(alpha = 0.10f), CircleShape))
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(120.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(cs.onSurface.copy(alpha = 0.18f)))
            repeat(4) {
                Row(
                    Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp)).background(cs.onSurface.copy(alpha = 0.06f)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(34.dp).background(cs.primary.copy(alpha = 0.25f), CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.fillMaxWidth(0.7f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(cs.onSurface.copy(alpha = 0.16f)))
                        Box(Modifier.fillMaxWidth(0.45f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(cs.onSurface.copy(alpha = 0.10f)))
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayPreview(kind: Int, t: Tokens.Set, radius: Int, icon: Int, handle: Int, opacity: Float, snap: Boolean, sideLock: Boolean, tools: List<String>) {
    val surface = Color(t.surface); val raised = Color(t.raised); val stroke = Color(t.stroke)
    val text = Color(t.text); val muted = Color(t.muted)
    val frame = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().height(380.dp).clip(frame).border(1.dp, MaterialTheme.colorScheme.outline, frame)
    ) {
        MockScreen()
        Crossfade(kind, animationSpec = tween(220), label = "previewKind") { k ->
            Box(Modifier.fillMaxSize()) {
                when (k) {
                    0 -> {
                        val r = (handle / 2f).dp
                        val shape = if (snap) RoundedCornerShape(topStart = r, bottomStart = r, topEnd = 0.dp, bottomEnd = 0.dp) else CircleShape
                        Box(
                            Modifier.align(Alignment.CenterEnd).size(handle.dp).alpha(opacity).shadow(8.dp, shape).background(surface, shape).border(1.dp, stroke, shape),
                            contentAlignment = Alignment.Center
                        ) { Icon(painterResource(R.drawable.ic_logo), null, tint = text, modifier = Modifier.size(icon.dp)) }
                    }
                    1 -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        val w = maxWidth.value.toInt(); val h = maxHeight.value.toInt()
                        val orb = handle
                        val cx = w - orb / 2; val cy = h / 2
                        val ids = tools + "expand"
                        val bubble = 40
                        val pts = com.avoenix.app.overlay.Geo.ring(cx, cy, ids.size, orb / 2f, bubble.toFloat(), 10f, 0, 0, w, h, bubble / 2 + 2, w / 2, h / 2, 88f)
                        Box(Modifier.offset((cx - orb / 2).dp, (cy - orb / 2).dp).size(orb.dp).alpha(opacity).shadow(8.dp, CircleShape).background(surface, CircleShape).border(1.dp, stroke, CircleShape), Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_close), null, tint = text, modifier = Modifier.size(20.dp))
                        }
                        ids.forEachIndexed { i, id ->
                            val p = pts.getOrNull(i)
                            val info = toolInfo[id]
                            if (p != null && (id == "expand" || info != null)) {
                                Box(
                                    Modifier.offset((p.x - bubble / 2).dp, (p.y - bubble / 2).dp).size(bubble.dp).shadow(6.dp, CircleShape).background(surface, CircleShape).border(1.dp, stroke, CircleShape),
                                    Alignment.Center
                                ) {
                                    val res = if (id == "expand") R.drawable.ic_expand else (info?.second ?: R.drawable.ic_expand)
                                    Icon(painterResource(res), null, tint = if (id == "expand") muted else text, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    2 -> {
                        val shape = if (sideLock) RoundedCornerShape(topStart = radius.dp, bottomStart = radius.dp) else RoundedCornerShape(radius.dp)
                        Column(
                            Modifier.align(if (sideLock) Alignment.CenterEnd else Alignment.Center).width(288.dp).height(340.dp).alpha(opacity).shadow(8.dp, shape).background(surface, shape).border(1.dp, stroke, shape).clip(shape)
                        ) {
                            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Avoenix", color = text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    Text("Ready", color = muted, fontSize = 11.sp)
                                }
                                listOf(if (sideLock) R.drawable.ic_float else R.drawable.ic_dock, R.drawable.ic_collapse, R.drawable.ic_minimize, R.drawable.ic_close).forEach {
                                    Box(Modifier.size(36.dp), Alignment.Center) { Icon(painterResource(it), null, tint = muted, modifier = Modifier.size(18.dp)) }
                                }
                            }
                            Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().background(raised, RoundedCornerShape(10.dp)).padding(3.dp)) {
                                listOf("Tools", "Flows", "Status").forEachIndexed { i, l ->
                                    Box(Modifier.weight(1f).height(32.dp).background(if (i == 0) Color(t.raisedHigh) else Color.Transparent, RoundedCornerShape(8.dp)), Alignment.Center) {
                                        Text(l, color = if (i == 0) text else muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                tools.filter { toolInfo.containsKey(it) }.chunked(2).take(3).forEach { pair ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { id ->
                                            val info = toolInfo.getValue(id)
                                            Column(
                                                Modifier.weight(1f).height(64.dp).background(raised, RoundedCornerShape((radius * 0.6f).coerceAtMost(14f).dp)),
                                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                                            ) {
                                                Icon(painterResource(info.second), null, tint = text, modifier = Modifier.size(icon.dp))
                                                Spacer(Modifier.height(5.dp))
                                                Text(info.first, color = text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        Row(
                            Modifier.align(Alignment.TopCenter).padding(top = 28.dp).alpha(opacity).shadow(6.dp, CircleShape)
                                .background(surface, CircleShape).border(1.dp, stroke, CircleShape)
                                .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(8.dp).background(Color(t.accent), CircleShape))
                            Spacer(Modifier.width(10.dp))
                            Text("Running: Morning flow", color = text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(40.dp), Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_stop), null, tint = Color(t.danger), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

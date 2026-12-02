package com.avoenix.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.avoenix.app.core.*

private fun engineIcon(e: Engine): ImageVector = when (e) {
    Engine.OVERLAY -> Icons.Outlined.Layers
    Engine.ACCESSIBILITY -> Icons.Outlined.Visibility
    Engine.AUTOMATION -> Icons.Outlined.AccountTree
    Engine.CAPTURE -> Icons.Outlined.Videocam
    Engine.NOTIFICATION -> Icons.Outlined.NotificationsActive
}

/** What the person gets from an engine, and what Android is asked to allow for it. */
internal fun engineWhy(e: Engine): Pair<String, String> = when (e) {
    Engine.OVERLAY -> "Floating controls" to "Draws the orb and quick actions above other apps."
    Engine.ACCESSIBILITY -> "Read and tap other apps" to "Sees and taps screen elements in apps you choose."
    Engine.AUTOMATION -> "Run your flows" to "Runs the flows you build."
    Engine.CAPTURE -> "Screenshots and recording" to "Saves screenshots and recordings."
    Engine.NOTIFICATION -> "Notification rules" to "Reads approved apps' notifications to start flows."
}

/**
 * The one permission prompt. It appears on first launch, when a permission was taken back, and when a feature
 * needs an engine that is off. Engine switches themselves live only in the Permission Centre.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionSheet(prompt: Core.PermissionPrompt, onGrant: (Engine) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val tick = rememberTick(1000)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pending = remember(tick, prompt) { prompt.engines.filter { !EngineControl.ready(ctx, it) } }

    // everything granted: close by itself
    LaunchedEffect(pending.isEmpty()) { if (pending.isEmpty()) onDismiss() }

    // Any way of leaving (tap outside, swipe down, back, the button) goes through onDismiss, so the sheet can never trap the user.
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            // The content scrolls; the button row below stays pinned and always visible.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), Alignment.Center) {
                    Icon(if (prompt.firstRun) Icons.Outlined.RocketLaunch else Icons.Outlined.Shield, null, tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(14.dp))
                Text(if (prompt.firstRun) "Set up Avoenix" else prompt.title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (prompt.firstRun) "Switch on only what you need."
                    else prompt.body,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                prompt.engines.forEach { e ->
                    val ok = e !in pending
                    val (head, why) = engineWhy(e)
                    Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                            Icon(engineIcon(e), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(head, style = MaterialTheme.typography.titleSmall)
                                Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(10.dp))
                                if (ok) StatusChip("Ready", Semantic.ok(mode))
                                else Button(onClick = { onGrant(e) }, shape = MaterialTheme.shapes.small) { Text("Allow") }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                if (prompt.firstRun) Button(onClick = onDismiss, shape = MaterialTheme.shapes.small) { Text("Continue") }
                else TextButton(onClick = onDismiss) { Text("Not now") }
            }
        }
    }
}

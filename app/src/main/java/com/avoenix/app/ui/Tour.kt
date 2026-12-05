package com.avoenix.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Lets Settings and Help replay the tour. Set by AvoenixApp. */
object TourNav { var show: () -> Unit = {} }

private class TourPage(val icon: ImageVector, val title: String, val body: String)

private val PAGES = listOf(
    TourPage(Icons.Outlined.Layers, "Welcome to Avoenix", "Avoenix puts a small floating control on top of your apps and automates taps for you. Everything runs on your phone."),
    TourPage(Icons.Outlined.AccountTree, "Flows do the work", "A flow is a short list of steps: when something happens, tap, scroll, read text, wait. Build one on the Automate tab, then run it, schedule it or let a trigger start it."),
    TourPage(Icons.Outlined.Bolt, "Triggers and variables", "Start a flow from an app opening, the charger, Wi-Fi, Bluetooth or a place. Use variables to count, read text from the screen and choose between paths."),
    TourPage(Icons.Outlined.Lock, "You stay in control", "Turn on the Avoenix lock in Settings, mark flows Protected, and shake the phone or press both volume keys to stop a running flow at once."),
    TourPage(Icons.Outlined.SettingsBackupRestore, "Keep it safe", "Back up your flows, share one with a safety check, and let Avoenix make automatic backups. You can replay this tour from Help.")
)

/** The first-run tour: five short cards. Covers the screen, so nothing underneath can be tapped by accident. */
@Composable
fun TourOverlay(onDone: () -> Unit) {
    var i by remember { mutableStateOf(0) }
    val page = PAGES[i]
    BackHandler { if (i > 0) i-- else onDone() }
    // Surface supplies the readable content colour; a bare Column leaves titles black on the dark background.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
    Column(
        Modifier.fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onDone) { Text("Skip") } }
        Spacer(Modifier.weight(1f))
        Icon(page.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(24.dp))
        Text(page.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(page.body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PAGES.indices.forEach { n ->
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (n == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (i > 0) OutlinedButton(onClick = { i-- }, modifier = Modifier.weight(1f)) { Text("Back") }
            Button(onClick = { if (i < PAGES.lastIndex) i++ else onDone() }, modifier = Modifier.weight(1f)) { Text(if (i < PAGES.lastIndex) "Next" else "Get started") }
        }
    }
    }
}

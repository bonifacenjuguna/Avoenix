package com.avoenix.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.avoenix.app.R
import com.avoenix.app.core.*

/** Everything the menu offers, in the order it is shown. null is a divider. */
private val menuItems: List<Dest?> = listOf(
    Dest.CAPTURE, Dest.SCHEDULES, Dest.ANALYSIS, Dest.ACTIVITY, Dest.INSPECTOR, Dest.PERMISSIONS, Dest.NOTIFICATIONS,
    null,
    Dest.DEVELOPER, Dest.BACKUP, Dest.HELP, Dest.LEGAL
)

/** Side menu: compact, logo and version on top, About last as a button. */
@Composable
fun AppDrawer(onGo: (Dest) -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val tick = rememberTick(1500)
    val attention = remember(tick) {
        Engine.entries.count { e -> Core.store.engineEnabled(e) && Core.status(ctx, e) == EngineStatus.AUTH_REQUIRED }
    }

    ModalDrawerSheet(
        modifier = Modifier.fillMaxWidth(0.74f).widthIn(max = 300.dp),
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.padding(start = 12.dp, top = 22.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
                    Image(painterResource(R.drawable.ic_logo), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Avoenix", style = MaterialTheme.typography.titleMedium)
                    Text("Version ${appVersionName(ctx)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                menuItems.forEach { d ->
                    if (d == null) { HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 8.dp), color = MaterialTheme.colorScheme.outline); return@forEach }
                    NavigationDrawerItem(
                        label = { Text(menuTitle(d), style = MaterialTheme.typography.bodyMedium) },
                        icon = { Icon(d.icon, null, Modifier.size(22.dp)) },
                        selected = false,
                        onClick = { onGo(d) },
                        badge = { if (d == Dest.PERMISSIONS && attention > 0) StatusChip("$attention", Semantic.warn(mode)) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp)
                    )
                }
            }

            // About closes the menu as a button of its own.
            FilledTonalButton(
                onClick = { onGo(Dest.ABOUT) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp).heightIn(min = 46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.Info, null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("About")
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

private fun menuTitle(d: Dest) = when (d) {
    Dest.ACTIVITY -> "Activity and History"
    Dest.PERMISSIONS -> "Permission Centre"
    else -> d.title
}

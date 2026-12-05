package com.avoenix.app.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon as MIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.avoenix.app.R
import com.avoenix.app.core.Core
import com.avoenix.app.tiles.OverlayTile
import com.avoenix.app.tiles.RecordTile
import com.avoenix.app.tiles.ScreenshotTile

private class TileInfo(val name: String, val title: String, val about: String, val cls: Class<*>, val icon: Int)

private val tileList = listOf(
    TileInfo("ScreenshotTile", "Screenshot", "One tap", ScreenshotTile::class.java, R.drawable.ic_camera),
    TileInfo("RecordTile", "Record", "Start and stop", RecordTile::class.java, R.drawable.ic_video),
    TileInfo("OverlayTile", "Overlay", "On or off", OverlayTile::class.java, R.drawable.ic_float)
)

/**
 * Puts Avoenix tiles into the Quick Settings panel. Each tile is drawn here the way it will look in the panel, lit
 * once it has been added. Android 13 and newer ask for confirmation with one tap (that small popup is drawn by
 * Android itself); older versions only let the person drag tiles in from the panel's edit screen.
 */
@Composable
fun QuickTilesSection() {
    val ctx = LocalContext.current
    val canAsk = Build.VERSION.SDK_INT >= 33
    val tick = rememberTick()
    var bump by remember { mutableIntStateOf(0) }
    SectionHeader("Quick Settings tiles")
    Group {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            tileList.forEach { t ->
                val added = remember(tick, bump) { inPanel(ctx, t) }
                TileCard(t, added, canAsk, Modifier.weight(1f)) { askToAdd(ctx, t) { bump++ } }
            }
        }
    }
    Caption(
        if (canAsk) "Tap a tile to add it to your panel. Android will ask you to confirm. If a tile says Added but you removed it, tap it again: Android re-checks and offers to add it."
        else "Pull the panel down, tap the pencil, and drag the Avoenix tiles into it."
    )
}

@Composable
private fun TileCard(t: TileInfo, added: Boolean, canAsk: Boolean, modifier: Modifier, onAdd: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tappable = canAsk      // an added tile can be tapped too: Android then confirms it is there, or offers to add it again
    Column(modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The tile as it looks in the panel: lit when it is there, plain when it is not.
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(22.dp))
                .background(if (added) cs.primary else cs.surfaceContainerHigh)
                .then(if (tappable) Modifier.clickable(role = Role.Button, onClickLabel = "Add ${t.title} tile", onClick = onAdd) else Modifier),
            Alignment.Center
        ) {
            MIcon(painterResource(t.icon), null, tint = if (added) cs.onPrimary else cs.onSurfaceVariant, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(t.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Text(t.about, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        when {
            added -> Row(
                Modifier.clip(CircleShape).background(cs.primary.copy(alpha = 0.14f))
                    .then(if (canAsk) Modifier.clickable(role = Role.Button, onClickLabel = "Check ${t.title} tile", onClick = onAdd) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MIcon(Icons.Outlined.Check, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Added", style = MaterialTheme.typography.labelMedium, color = cs.primary)
            }
            canAsk -> Box(
                Modifier.clip(CircleShape).background(cs.primary).clickable(role = Role.Button, onClick = onAdd).padding(horizontal = 16.dp, vertical = 5.dp)
            ) { Text("Add", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary) }
            else -> Text("Drag in", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

/**
 * Android has no call that says whether a tile is in the panel, and it does not always tell an app when a tile is
 * removed. So the panel's own list (a system setting most phones let apps read) is used when it is readable and looks
 * like the usual format; otherwise the last thing Android told the tiles is used, and tapping a tile re-checks it.
 */
private fun inPanel(ctx: Context, t: TileInfo): Boolean {
    val list = runCatching { Settings.Secure.getString(ctx.contentResolver, "sysui_qs_tiles") }.getOrNull()
    val readable = !list.isNullOrBlank() && list.contains(',') && listOf("wifi", "bt", "cell", "airplane", "flashlight").any { list.contains(it) }
    if (!readable) return Core.store.tileAdded(t.name)
    val there = list!!.split(',').any { it.contains(ctx.packageName) && it.contains(t.name) }
    if (Core.store.tileAdded(t.name) != there) Core.store.setTileAdded(t.name, there)
    return there
}

private fun askToAdd(ctx: Context, t: TileInfo, changed: () -> Unit) {
    if (Build.VERSION.SDK_INT < 33) return
    val sbm = ctx.getSystemService(StatusBarManager::class.java) ?: return
    runCatching {
        sbm.requestAddTileService(ComponentName(ctx, t.cls), t.title, Icon.createWithResource(ctx, t.icon), ctx.mainExecutor) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> { Core.store.setTileAdded(t.name, true); changed() }
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> { Core.store.setTileAdded(t.name, false); changed() }   // it was not there after all
                else -> {}
            }
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                Toast.makeText(ctx, "${t.title} is already in your panel", Toast.LENGTH_SHORT).show()
        }
    }
}

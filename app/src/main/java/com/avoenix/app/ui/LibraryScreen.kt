package com.avoenix.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.storage.MediaItem
import com.avoenix.app.storage.MediaKind
import com.avoenix.app.storage.MediaThumbs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun Thumb(item: MediaItem, modifier: Modifier = Modifier, px: Int = 320) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri, item.dateMs, item.sizeBytes) { value = MediaThumbs.thumbnail(ctx, item, px) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(if (item.isVideo) Icons.Outlined.Movie else Icons.Outlined.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun dayLabel(ms: Long): String {
    val now = Calendar.getInstance()
    val d = Calendar.getInstance().apply { timeInMillis = ms }
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (same(now, d)) return "Today"
    now.add(Calendar.DAY_OF_YEAR, -1)
    if (same(now, d)) return "Yesterday"
    return SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ms))
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, onBack: () -> Unit, onOpen: (MediaItem) -> Unit, onCaptureStudio: () -> Unit) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var searching by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<MediaItem?>(null) }
    var renaming by remember { mutableStateOf<MediaItem?>(null) }
    var deleting by remember { mutableStateOf<List<MediaItem>?>(null) }
    var askedRead by remember { mutableStateOf(false) }
    var readDenied by remember { mutableStateOf(false) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refresh() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val readLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        askedRead = true; readDenied = !res.values.all { it }; vm.refresh()
    }

    val visible = st.visible

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (st.selectionMode) {
                TopAppBar(
                    title = { Text("${st.selected.size} selected", style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = { IconButton(onClick = { vm.clearSelection() }) { Icon(Icons.Outlined.Close, "Clear selection") } },
                    actions = {
                        IconButton(onClick = { vm.selectAllVisible() }) { Icon(Icons.Outlined.SelectAll, "Select all") }
                        IconButton(onClick = { shareItems(ctx, vm.selectedItems()) }) { Icon(Icons.Outlined.Share, "Share") }
                        IconButton(onClick = { deleting = vm.selectedItems() }) { Icon(Icons.Outlined.Delete, "Delete") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            } else {
                AvTopBar("Library", onBack) {
                    IconButton(onClick = { searching = !searching; if (!searching) vm.setQuery("") }) { Icon(Icons.Outlined.Search, "Search") }
                    IconButton(onClick = { vm.toggleGrid() }) {
                        Icon(if (st.grid) Icons.Outlined.ViewList else Icons.Outlined.GridView, if (st.grid) "List view" else "Grid view")
                    }
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.Outlined.Sort, "Sort") }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            LibSort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    leadingIcon = { if (st.sort == s) Icon(Icons.Outlined.Check, null) else Spacer(Modifier.size(24.dp)) },
                                    onClick = { vm.setSort(s); sortMenu = false }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (st.ascending) "Ascending" else "Descending") },
                                leadingIcon = { Icon(if (st.ascending) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, null) },
                                onClick = { vm.toggleAscending(); sortMenu = false }
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(text = { Text("Refresh") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) }, onClick = { vm.refresh(); moreMenu = false })
                            DropdownMenuItem(text = { Text("Capture Studio") }, leadingIcon = { Icon(Icons.Outlined.Videocam, null) }, onClick = { onCaptureStudio(); moreMenu = false })
                        }
                    }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (st.busy != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(st.busy ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            when {
                st.loading && st.items.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                st.error != null -> EmptyState(Icons.Outlined.ErrorOutline, "Couldn't load the library", st.error ?: "", "Retry", { vm.refresh() }, Modifier.fillMaxSize())
                else -> {
                    val cols = if (st.grid) GridCells.Adaptive(112.dp) else GridCells.Fixed(1)
                    LazyVerticalGrid(
                        columns = cols, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                if (searching) {
                                    OutlinedTextField(
                                        value = st.query, onValueChange = vm::setQuery, singleLine = true,
                                        placeholder = { Text("Search by file name") },
                                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                                        trailingIcon = { if (st.query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Outlined.Close, "Clear") } },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                    )
                                }
                                StorageOverview(st)
                                if (!st.readGranted) {
                                    PermissionBanner(
                                        denied = askedRead && readDenied,
                                        onAllow = { if (askedRead && readDenied) Permissions.appDetails(ctx) else readLauncher.launch(Permissions.mediaReadPermissions()) }
                                    )
                                }
                                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LibFilter.entries.forEach { f ->
                                        FilterChip(selected = st.filter == f, onClick = { vm.setFilter(f) }, label = { Text(f.label) })
                                    }
                                }
                            }
                        }
                        if (st.items.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(Icons.Outlined.PhotoLibrary, "No captures yet",
                                    "Screenshots and recordings appear here.",
                                    "Open Capture Studio", onCaptureStudio)
                            }
                        } else if (visible.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(Icons.Outlined.Search, "No matches", "Nothing fits the current search and filter.", "Clear", { vm.setQuery(""); vm.setFilter(LibFilter.ALL) })
                            }
                        } else {
                            var lastLabel = ""
                            visible.forEachIndexed { idx, m ->
                                val label = if (st.sort == LibSort.DATE) dayLabel(m.dateMs) else ""
                                if (label.isNotEmpty() && label != lastLabel) {
                                    lastLabel = label
                                    item(key = "h_$label", span = { GridItemSpan(maxLineSpan) }) { SectionHeader(label, Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                                }
                                item(key = m.uri.toString()) {
                                    val selected = m.uri.toString() in st.selected
                                    val click = { if (st.selectionMode) vm.toggleSelect(m) else onOpen(m) }
                                    if (st.grid) GridCell(m, selected, click, { vm.toggleSelect(m) })
                                    else ListCell(m, selected, click, { vm.toggleSelect(m) }, { details = m })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    details?.let { m ->
        ModalBottomSheet(onDismissRequest = { details = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileDetails(m, onOpen = { openItem(ctx, m); details = null }, onShare = { shareItems(ctx, listOf(m)); details = null },
                onRename = { renaming = m; details = null }, onDelete = { deleting = listOf(m); details = null })
        }
    }
    renaming?.let { m -> RenameDialog(m, onDismiss = { renaming = null }, onConfirm = { vm.rename(m, it); renaming = null }) }
    deleting?.let { list ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(if (list.size == 1) "Delete file?" else "Delete ${list.size} files?") },
            text = { Text("${if (list.size == 1) list[0].name else "The selected files"} will be permanently removed.") },
            confirmButton = { TextButton(onClick = { vm.delete(list); deleting = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun StorageOverview(st: LibraryState) {
    Group(Modifier.padding(top = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            val shots = st.items.count { it.kind == MediaKind.SCREENSHOT }
            val vids = st.items.count { it.kind == MediaKind.RECORDING }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Storage, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${fmtSize(st.usedBytes)} in Avoenix files", style = MaterialTheme.typography.titleSmall)
                    Text("$shots screenshots, $vids recordings", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (st.totalBytes > 0) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { ((st.totalBytes - st.freeBytes).toFloat() / st.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("${fmtSize(st.freeBytes)} free of ${fmtSize(st.totalBytes)} on this device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HelpLink("capture", "Where captures are saved")
        }
    }
}

@Composable
private fun PermissionBanner(denied: Boolean, onAllow: () -> Unit) {
    Group(Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Limited view", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "Showing only files from this install.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton(if (denied) "Open app settings" else "Allow media access", onClick = onAllow)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCell(m: MediaItem, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = onClick, onLongClick = onLong)
    ) {
        Thumb(m, Modifier.fillMaxSize())
        if (m.isVideo) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color(0xB3000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.PlayArrow, null, tint = Color.White, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(2.dp))
                Text(fmtDuration(m.durationMs), style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
        if (selected) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)))
            SelectBadge(Modifier.align(Alignment.TopStart).padding(6.dp), true)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListCell(m: MediaItem, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Thumb(m, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)), 160)
            if (selected) SelectBadge(Modifier.align(Alignment.TopStart).padding(3.dp), true)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (m.isVideo) "Recording, ${fmtDuration(m.durationMs)}" else "Screenshot") + " · ${fmtSize(m.sizeBytes)} · ${fmtDate(m.dateMs)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onMore) { Icon(Icons.Outlined.Info, "Details for ${m.name}") }
    }
}

@Composable
private fun SelectBadge(modifier: Modifier, on: Boolean) {
    Box(modifier.size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        if (on) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun FileDetails(m: MediaItem, onOpen: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        DetailLine("Type", if (m.isVideo) "Screen recording (${m.mime})" else "Screenshot (${m.mime})")
        DetailLine("Size", fmtSize(m.sizeBytes))
        DetailLine("Saved", fmtDate(m.dateMs))
        if (m.width > 0 && m.height > 0) DetailLine("Resolution", "${m.width} x ${m.height}")
        if (m.isVideo && m.durationMs > 0) DetailLine("Duration", fmtDuration(m.durationMs))
        DetailLine("Location", m.location)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Open", Modifier.weight(1f), Icons.Outlined.OpenInNew, onClick = onOpen)
            SecondaryButton("Share", Modifier.weight(1f), Icons.Outlined.Share, onClick = onShare)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Rename", Modifier.weight(1f), Icons.Outlined.DriveFileRenameOutline, onClick = onRename)
            SecondaryButton("Delete", Modifier.weight(1f), Icons.Outlined.Delete, onClick = onDelete)
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(84.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
fun RenameDialog(m: MediaItem, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(m.name.substringBeforeLast('.')) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("File name") }) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

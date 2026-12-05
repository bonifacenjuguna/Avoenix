package com.avoenix.app.ui

import android.graphics.Bitmap
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.avoenix.app.storage.MediaItem
import com.avoenix.app.storage.MediaThumbs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewScreen(item: MediaItem?, vm: LibraryViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sheet by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var wasDeleting by remember { mutableStateOf(false) }

    // Leave the preview once the file is gone (deleted here or removed by another app).
    LaunchedEffect(item) { if (item == null && wasDeleting) onBack() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            AvTopBar(item?.name ?: "Preview", onBack) {
                if (item != null) {
                    IconButton(onClick = { shareItems(ctx, listOf(item)) }) { Icon(Icons.Outlined.Share, "Share") }
                    IconButton(onClick = { openItem(ctx, item) }) { Icon(Icons.Outlined.OpenInNew, "Open with another app") }
                    IconButton(onClick = { sheet = true }) { Icon(Icons.Outlined.Info, "Details") }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), Alignment.Center) {
            when {
                item == null -> EmptyState(Icons.Outlined.ErrorOutline, "File not available", "It was moved, renamed or deleted outside Avoenix.", "Back to library", onBack)
                item.isVideo -> VideoPlayer(item)
                else -> ZoomImage(item)
            }
        }
    }

    if (sheet && item != null) {
        ModalBottomSheet(onDismissRequest = { sheet = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            FileDetails(item, onOpen = { openItem(ctx, item); sheet = false }, onShare = { shareItems(ctx, listOf(item)); sheet = false },
                onRename = { renaming = true; sheet = false }, onDelete = { deleting = true; sheet = false })
        }
    }
    if (renaming && item != null) RenameDialog(item, { renaming = false }) { vm.rename(item, it); renaming = false }
    if (deleting && item != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete file?") },
        text = { Text("${item.name} will be permanently removed.") },
        confirmButton = { TextButton(onClick = { wasDeleting = true; vm.delete(listOf(item)); deleting = false }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } }
    )
}

@Composable
private fun ZoomImage(item: MediaItem) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri, item.sizeBytes) { value = MediaThumbs.image(ctx, item) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val b = bmp
    if (b == null) { CircularProgressIndicator(); return }
    Image(
        b.asImageBitmap(), item.name, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
    )
}

@Composable
private fun VideoPlayer(item: MediaItem) {
    var holder by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(item.uri) { onDispose { holder?.stopPlayback() } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            FrameLayout(c).also { frame ->
                val v = VideoView(c).apply {
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER)
                    val mc = MediaController(c); mc.setAnchorView(frame); setMediaController(mc)
                    setVideoURI(item.uri)
                    setOnPreparedListener { start() }
                }
                holder = v
                frame.addView(v)
            }
        }
    )
}

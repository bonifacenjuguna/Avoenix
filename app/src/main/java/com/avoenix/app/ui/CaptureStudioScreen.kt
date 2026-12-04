package com.avoenix.app.ui

import android.Manifest
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.capture.CaptureService
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions

@Composable
fun CaptureStudioScreen(
    vm: LibraryViewModel,
    requestPerm: (Array<String>, (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit,
    openLibrary: () -> Unit
) {
    val ctx = LocalContext.current
    val s = Core.store
    val mode = themeMode()
    val tick = rememberTick()
    val recording by Core.recording.collectAsStateWithLifecycle()
    val paused by Core.recordingPaused.collectAsStateWithLifecycle()
    val secs by Core.recordingSeconds.collectAsStateWithLifecycle()
    val ready by Core.projectionReady.collectAsStateWithLifecycle()
    var fps by remember { mutableFloatStateOf(s.recordFps.toFloat()) }
    var bitrate by remember { mutableFloatStateOf(s.recordBitrateMbps.toFloat()) }
    var scale by remember { mutableFloatStateOf(s.recordScalePercent.toFloat()) }
    var audio by remember { mutableStateOf(s.recordAudio && Permissions.microphone(ctx)) }
    val lib by vm.state.collectAsStateWithLifecycle()
    fun shot() { if (EngineControl.ensure(ctx, Engine.CAPTURE, "Screenshots need the Capture Engine.")) CaptureService.send(ctx, CaptureService.ACTION_SHOT) }
    fun record() { if (EngineControl.ensure(ctx, Engine.CAPTURE, "Recording needs the Capture Engine.")) CaptureService.send(ctx, CaptureService.ACTION_REC_START) }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Capture", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            EngineHint(Engine.CAPTURE, "Capture is off.")

            SectionHeader("Capture")
            Group {
                Column(Modifier.padding(16.dp)) {
                    val line = when {
                        recording -> (if (paused) "Recording paused  " else "Recording  ") + "%02d:%02d".format(secs / 60, secs % 60)
                        ready -> "Ready for this session"
                        else -> "Not started"
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        StatusChip(if (recording) "Recording" else if (ready) "Ready" else "Idle",
                            if (recording) Semantic.danger(mode) else if (ready) Semantic.ok(mode) else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Screenshot", Modifier.weight(1f), Icons.Outlined.CameraAlt) { shot() }
                        if (!recording) SecondaryButton("Record", Modifier.weight(1f), Icons.Outlined.Videocam) { record() }
                        else DangerButton("Stop", Modifier.weight(1f), Icons.Outlined.Stop) { CaptureService.send(ctx, CaptureService.ACTION_REC_STOP) }
                    }
                    if (recording) {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(if (paused) "Resume" else "Pause", Modifier.fillMaxWidth(), if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause) {
                            CaptureService.send(ctx, if (paused) CaptureService.ACTION_REC_RESUME else CaptureService.ACTION_REC_PAUSE)
                        }
                    }
                    if (ready && !recording) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { CaptureService.send(ctx, CaptureService.ACTION_RELEASE) }) { Text("End capture session") }
                    }
                }
            }

            SectionHeader("Library")
            Group {
                val shots = lib.items.count { !it.isVideo }; val vids = lib.items.count { it.isVideo }
                ListRow("Open Library", if (lib.loading) "Loading" else "$shots screenshots · $vids recordings",
                    Icons.Outlined.PhotoLibrary, onClick = openLibrary)
                RowDivider()
                ListRow("Screenshots", "Pictures/Avoenix (PNG)", Icons.Outlined.Image)
                RowDivider()
                ListRow("Recordings", "Movies/Avoenix (MP4)", Icons.Outlined.Movie)
            }
            HelpLink("capture", "Where captures are saved")

            QuickTilesSection()

            SectionHeader("Recording quality")
            Group {
                SliderRow("Frame rate", fps, 15f..60f, "${fps.toInt()} fps", onFinished = { s.recordFps = fps.toInt() }) { fps = it }
                RowDivider()
                SliderRow("Bitrate", bitrate, 1f..20f, "${bitrate.toInt()} Mbps", onFinished = { s.recordBitrateMbps = bitrate.toInt() }) { bitrate = it }
                RowDivider()
                SliderRow("Resolution", scale, 25f..100f, "${scale.toInt()}%", onFinished = { s.recordScalePercent = scale.toInt() }) { scale = it }
                RowDivider()
                SwitchRow("Record sound", "Your voice and anything the speaker plays out loud. Needs microphone access.", audio) { on ->
                    if (!on) { audio = false; s.recordAudio = false }
                    else if (Permissions.microphone(ctx)) { audio = true; s.recordAudio = true }
                    else requestPerm(arrayOf(Manifest.permission.RECORD_AUDIO)) { ok ->
                        audio = ok; s.recordAudio = ok
                        if (!ok) Toast.makeText(ctx, "Microphone denied. Recordings will have no sound.", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            HelpLink("capture", "Capture limits")
            Spacer(Modifier.height(24.dp))
        }
    }
}

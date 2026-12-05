package com.avoenix.app.overlay

import android.content.Context
import android.view.WindowManager
import com.avoenix.app.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

/**
 * Owns every Avoenix overlay window (control window + status pill) and keeps them in step with
 * app state: capture hiding, user hiding, rotation, theme and settings changes.
 */
class OverlayManager(private val ctx: Context, host: OverlayHost) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val area = ScreenArea(ctx, wm)
    private val control = ControlWindow(ctx, wm, area, host)
    private val status = StatusWindow(ctx, wm, area) { control.visibleRect() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var captureHidden = false
    var userHidden = false
        private set

    /** While recording the orb stays out of the video, unless the person chose to keep it visible. */
    private val recordingHides get() = Core.recording.value && !Core.store.overlayWhileRecording
    private val visible get() = !captureHidden && !userHidden && !recordingHides

    fun start() {
        apply()
        scope.launch {
            combine(
                Core.recording, Core.observing, Core.observationPaused, Core.activeWorkflowId, Core.accessibilityConnected
            ) { _, _, _, _, _ -> Unit }.collect {
                if (visible) { control.refresh(); status.sync(true) }
            }
        }
        scope.launch { Core.recording.collect { apply() } }
        scope.launch { Core.overlayLocked.collect { control.setLocked(it) } }
        scope.launch { Core.workflows.collect { if (visible) control.refresh() } }
        scope.launch { Core.theme.collect { if (visible) { control.restyle(); status.sync(true) } } }
        scope.launch { Core.systemDark.collect { if (visible) { control.restyle(); status.sync(true) } } }
        scope.launch {
            Core.events.collect {
                when (it) {
                    is CoreEvent.OverlayHideForCapture -> { captureHidden = true; apply() }
                    is CoreEvent.OverlayRestoreAfterCapture -> { captureHidden = false; apply() }
                    else -> {}
                }
            }
        }
    }

    fun setUserHidden(v: Boolean) {
        userHidden = v
        if (v && !captureHidden && control.isAttached) {
            status.detach()
            control.exit { }            // glides off toward its edge; the window is removed when it has gone
        } else apply()
    }

    fun moveToStart() { if (visible) control.goToStart() }

    fun applySettings() { apply(); if (visible) { control.restyle(); status.sync(true) } }

    fun onConfigChanged() { if (visible) { control.relayout(); status.sync(true) } }

    private fun apply() {
        if (visible) { control.attach(); status.sync(true) }
        else { control.detach(); status.detach() }
    }

    fun stop() {
        scope.cancel()
        control.detach()
        status.detach()
    }
}

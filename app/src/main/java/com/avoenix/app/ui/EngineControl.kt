package com.avoenix.app.ui

import android.content.Context
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.capture.CaptureService
import com.avoenix.app.core.*
import com.avoenix.app.overlay.OverlayService
import com.avoenix.app.permissions.Permissions

/** Single place where engines are switched on/off so each stays independent. */
object EngineControl {

    /** Returns a message when the switch needs the user to grant something first. */
    fun setEnabled(ctx: Context, e: Engine, on: Boolean): String? {
        val store = Core.store
        when (e) {
            Engine.OVERLAY -> {
                if (on) {
                    if (!Permissions.overlay(ctx)) {
                        Permissions.overlaySettings(ctx)
                        return "Allow \"Display over other apps\" for Avoenix, then switch the overlay on again."
                    }
                    store.setEngineEnabled(e, true)
                    OverlayService.start(ctx)
                } else {
                    store.setEngineEnabled(e, false)
                    OverlayService.stop(ctx)
                }
            }
            Engine.ACCESSIBILITY -> {
                if (on) {
                    store.setEngineEnabled(e, true)
                    if (!Permissions.accessibility(ctx)) {
                        Permissions.accessibilitySettings(ctx)
                        return "Turn on Avoenix in Accessibility settings."
                    }
                    Core.log(e, "Accessibility Engine enabled")
                } else {
                    store.setEngineEnabled(e, false)
                    Core.observing.value = false
                    Core.observationPaused.value = false
                    Core.log(e, "Accessibility Engine disabled")
                }
            }
            Engine.AUTOMATION -> {
                if (on) {
                    store.setEngineEnabled(e, true)
                    AutomationEngine.start(ctx)
                    Core.log(e, "Automation Engine enabled")
                    if (!Permissions.accessibility(ctx)) return "Flows also need the Accessibility Engine."
                } else {
                    store.setEngineEnabled(e, false)
                    AutomationEngine.stopCurrent("Automation Engine disabled")
                    Core.log(e, "Automation Engine disabled")
                }
            }
            Engine.NOTIFICATION -> {
                if (on) {
                    store.setEngineEnabled(e, true)
                    if (!Permissions.notificationListener(ctx)) {
                        Permissions.notificationListenerSettings(ctx)
                        return "Turn on Avoenix under Notification access."
                    }
                    com.avoenix.app.notifrules.AvoenixNotificationListener.requestRebindIfNeeded(ctx)
                    Core.log(e, "Notification Engine enabled")
                } else {
                    store.setEngineEnabled(e, false)
                    com.avoenix.app.notifrules.NotifRuntime.stop()     // forget everything in memory and let Android unbind the listener
                    Core.log(e, "Notification Engine disabled")
                }
            }
            Engine.CAPTURE -> {
                if (on) {
                    store.setEngineEnabled(e, true)
                    Core.log(e, "Capture Engine enabled (Android asks for screen-capture permission at the first capture)")
                } else {
                    store.setEngineEnabled(e, false)
                    if (Core.recording.value) CaptureService.send(ctx, CaptureService.ACTION_REC_STOP)
                    CaptureService.send(ctx, CaptureService.ACTION_RELEASE)
                    Core.log(e, "Capture Engine disabled")
                }
            }
        }
        return null
    }

    // ----- readiness and the permission prompt -----

    /** Engines a feature needs. Flows tap and read other apps, so they need the Accessibility Engine too. */
    fun needs(e: Engine): List<Engine> = when (e) {
        Engine.AUTOMATION -> listOf(Engine.AUTOMATION, Engine.ACCESSIBILITY)
        else -> listOf(e)
    }

    fun ready(ctx: Context, e: Engine) = Core.status(ctx, e) == EngineStatus.ENABLED

    /**
     * Call before a feature that needs an engine. Returns true when everything is in place; otherwise it
     * raises the permission sheet (which explains what is needed and offers one button) and returns false.
     */
    fun ensure(ctx: Context, e: Engine, reason: String): Boolean {
        val missing = needs(e).filter { !ready(ctx, it) }
        if (missing.isEmpty()) return true
        Core.permissionPrompt.value = Core.PermissionPrompt(
            title = if (missing.size == 1) "Turn on the ${missing[0].label}" else "A couple of things first",
            body = reason, engines = missing
        )
        return false
    }

    /**
     * Brings running services in line with saved state and recovers from permission changes.
     * Called whenever the app comes to the foreground. When a permission an engine relied on has gone,
     * the permission sheet is raised once for it.
     */
    fun reconcile(ctx: Context) {
        val s = Core.store
        val lost = LinkedHashSet<Engine>()
        if (s.engineEnabled(Engine.OVERLAY) && !Permissions.overlay(ctx)) lost += Engine.OVERLAY
        if (s.engineEnabled(Engine.NOTIFICATION)) {
            if (!Permissions.notificationListener(ctx)) lost += Engine.NOTIFICATION
            else com.avoenix.app.notifrules.AvoenixNotificationListener.requestRebindIfNeeded(ctx)
        }
        if ((s.engineEnabled(Engine.ACCESSIBILITY) || s.engineEnabled(Engine.AUTOMATION)) && !Permissions.accessibility(ctx)) lost += Engine.ACCESSIBILITY

        if (s.engineEnabled(Engine.AUTOMATION)) AutomationEngine.start(ctx)
        if (s.engineEnabled(Engine.OVERLAY)) {
            if (!Permissions.overlay(ctx)) {
                s.setEngineEnabled(Engine.OVERLAY, false)
                OverlayService.stop(ctx)
                Core.log(Engine.OVERLAY, "Overlay permission was revoked; overlay turned off", Severity.WARNING)
            } else if (!Core.overlayRunning.value) {
                runCatching { OverlayService.start(ctx) }
            }
        } else if (Core.overlayRunning.value) OverlayService.stop(ctx)

        val told = s.alertedEngines
        val fresh = lost.filter { it.name !in told }
        s.alertedEngines = lost.map { it.name }.toSet()
        if (fresh.isNotEmpty() && s.onboardingDone && Core.permissionPrompt.value == null) {
            Core.permissionPrompt.value = Core.PermissionPrompt(
                title = "Permission needed",
                body = "Allow it again to keep them working.",
                engines = lost.toList()
            )
        }
    }
}

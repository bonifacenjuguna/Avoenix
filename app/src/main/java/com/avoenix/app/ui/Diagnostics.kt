package com.avoenix.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import com.avoenix.app.core.*
import com.avoenix.app.permissions.Permissions

fun copyToClipboard(ctx: Context, label: String, text: String, toast: String = "Copied") {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show()
}

/** A plain-text snapshot of the app's state for bug reports. Nothing in it leaves the device unless the user shares it. */
object Diagnostics {
    fun build(ctx: Context): String = buildString {
        val s = Core.store
        appendLine("Avoenix diagnostics")
        appendLine("Version: ${appVersionName(ctx)}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Theme: ${s.themeMode.label} (phone is dark: ${Core.systemDark.value})")
        appendLine()
        appendLine("Engines")
        Engine.entries.forEach { appendLine("  ${it.label}: ${Core.status(ctx, it)} (switch ${if (s.engineEnabled(it)) "on" else "off"})") }
        appendLine()
        appendLine("Permissions")
        appendLine("  Display over other apps: ${Permissions.overlay(ctx)}")
        appendLine("  Accessibility service: ${Permissions.accessibility(ctx)}")
        appendLine("  Notifications: ${Permissions.notifications(ctx)}")
        appendLine("  Notification access: ${Permissions.notificationListener(ctx)}")
        appendLine("  Microphone: ${Permissions.microphone(ctx)}")
        appendLine("  Photos and videos: ${Permissions.mediaRead(ctx)}")
        appendLine("  Unrestricted battery: ${Permissions.batteryUnrestricted(ctx)}")
        appendLine()
        appendLine("Overlay")
        appendLine("  Running: ${Core.overlayRunning.value}, locked: ${Core.overlayLocked.value}, orb locked to side: ${s.orbLocked}")
        appendLine("  Window mode: ${s.windowMode}, snap to edge: ${s.edgeSnap}, theme: ${s.overlayTheme.label}")
        appendLine("  Orb ${s.handleSizeDp} dp, window ${s.panelWidthDp} x ${s.panelHeightDp} dp, position ${"%.2f".format(s.anchorFx)}, ${"%.2f".format(s.anchorFy)}")
        appendLine("  Tools: ${s.overlayTools.joinToString()}")
        appendLine()
        appendLine("State")
        appendLine("  Supported apps: ${s.selectedApps.size}, flows: ${Core.workflows.value.size}")
        appendLine("  Observing: ${Core.observing.value}, recording: ${Core.recording.value}, active flow: ${Core.activeWorkflowId.value != null}")
        CrashLog.last(ctx)?.let { appendLine(); appendLine("Last crash (first lines)"); it.lines().take(6).forEach { l -> appendLine("  $l") } }
        val recent = Core.activity.value.take(10)
        if (recent.isNotEmpty()) { appendLine(); appendLine("Recent events"); recent.forEach { appendLine("  ${fmtTime(it.time)} [${it.severity}] ${it.engine.label}: ${it.message}") } }
    }
}

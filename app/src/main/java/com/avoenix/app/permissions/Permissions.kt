package com.avoenix.app.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.avoenix.app.core.Core

/** One place that answers "is this permission granted" and knows how to ask for it. */
object Permissions {

    /** Display over other apps. Some phone makers answer canDrawOverlays wrongly, so the system's own app-ops record is checked too. */
    fun overlay(ctx: Context): Boolean {
        if (Settings.canDrawOverlays(ctx)) return true
        return runCatching {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow("android:system_alert_window", android.os.Process.myUid(), ctx.packageName) == android.app.AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun accessibility(ctx: Context) = Core.isAccessibilityEnabled(ctx)

    /** What Android will really show: true only when the permission is granted and notifications are not switched off for the app. */
    fun notifications(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun microphone(ctx: Context) = granted(ctx, Manifest.permission.RECORD_AUDIO)

    /** Permission needed to list files Avoenix saved before (after a reinstall) or that other apps changed. */
    fun mediaReadPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun mediaRead(ctx: Context) = mediaReadPermissions().all { granted(ctx, it) }

    /** Android 9 and older need this to write into Pictures and Movies. Newer versions need nothing. */
    fun needsLegacyWrite() = Build.VERSION.SDK_INT <= 28
    fun legacyWrite(ctx: Context) = !needsLegacyWrite() || granted(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    /** Names of the essential permissions that are still missing. Empty when everything the app needs is granted. */
    fun missingEssentials(ctx: Context): List<String> = buildList {
        if (!overlay(ctx)) add("Display over apps")
        if (!accessibility(ctx)) add("Accessibility")
        if (!notificationListener(ctx)) add("Notification access")
        if (!notifications(ctx)) add("Notifications")
    }

    /** How many essential permissions exist, for "2 of 4" style progress. */
    const val ESSENTIAL_COUNT = 4

    fun batteryUnrestricted(ctx: Context): Boolean =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    // ---- settings intents ----
    fun overlaySettings(ctx: Context) = ctx.startActivity(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    /** Whether the user has given Avoenix notification access (the permission a NotificationListenerService needs). */
    fun notificationListener(ctx: Context): Boolean {
        if (NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)) return true
        if (Build.VERSION.SDK_INT >= 27) {
            val cn = android.content.ComponentName(ctx, com.avoenix.app.notifrules.AvoenixNotificationListener::class.java)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (runCatching { nm.isNotificationListenerAccessGranted(cn) }.getOrDefault(false)) return true
        }
        return false
    }

    fun notificationListenerSettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun accessibilitySettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun appDetails(ctx: Context) = ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    fun batterySettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun notificationSettings(ctx: Context) = ctx.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

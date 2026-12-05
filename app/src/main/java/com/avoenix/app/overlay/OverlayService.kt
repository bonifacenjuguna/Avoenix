package com.avoenix.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.avoenix.app.R
import com.avoenix.app.accessibility.AvoenixAccessibilityService
import com.avoenix.app.capture.CaptureService
import com.avoenix.app.core.*
import com.avoenix.app.security.AuthGate
import com.avoenix.app.security.AuthLevel
import com.avoenix.app.ui.MainActivity

/**
 * Hosts the overlay windows. It is a foreground service because overlay windows must outlive the
 * app's UI; the notification always offers Hide/Show and Stop.
 */
class OverlayService : Service(), OverlayHost {

    private var manager: OverlayManager? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Core.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_REMOVE) {          // switched off inside Avoenix: nothing is left behind, not even the card
            Core.store.setEngineEnabled(Engine.OVERLAY, false)
            shutdown(park = false); return START_NOT_STICKY
        }
        startFg()                                // must happen right away after startForegroundService
        when (action) {
            ACTION_STOP -> { Core.store.setEngineEnabled(Engine.OVERLAY, false); shutdown(park = true); return START_NOT_STICKY }
            ACTION_ON -> {
                if (!Settings.canDrawOverlays(this)) {
                    toast("Allow \"Display over other apps\" for Avoenix first")
                    shutdown(park = true); onOpenApp(null); return START_NOT_STICKY
                }
                Core.store.setEngineEnabled(Engine.OVERLAY, true)
                manager?.setUserHidden(false)
            }
            ACTION_SHOW -> manager?.setUserHidden(false)
            ACTION_HIDE -> manager?.setUserHidden(true)
            ACTION_REFRESH -> manager?.applySettings()
            ACTION_MOVE_START -> manager?.moveToStart()
            ACTION_LOCK -> Core.setOverlayLocked(true)
            ACTION_UNLOCK -> Core.setOverlayLocked(false)
        }
        // Permission revoked (or engine switched off) while the process was gone: stop cleanly.
        if (!Settings.canDrawOverlays(this)) {
            Core.store.setEngineEnabled(Engine.OVERLAY, false)
            Core.log(Engine.OVERLAY, "Overlay permission was revoked; overlay turned off", Severity.WARNING)
            shutdown(park = false); return START_NOT_STICKY
        }
        if (!Core.store.engineEnabled(Engine.OVERLAY)) { shutdown(park = false); return START_NOT_STICKY }
        if (manager == null) {
            if (Core.store.orbAlwaysStartHere) Core.store.applyOrbStart()
            manager = OverlayManager(this, this).also { it.start() }
            Core.overlayRunning.value = true
            Core.log(Engine.OVERLAY, "Overlay started")
        }
        startFg()   // refresh the card to the real state (icons, tints, captions)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Core.updateSystemDark(this)
        manager?.onConfigChanged()
        if (manager != null) startFg()          // the notification shade may have switched between light and dark
    }

    // ------------------------------------------------------------------ OverlayHost

    override fun onTool(tool: String) {
        when (tool) {
            "lock" -> {
                Core.setOverlayLocked(true)
                startFg()
                toast("Locked. Unlock from the notification.")
            }
            "close" -> {
                // Same as the notification's "Turn off". Posted so the tap that triggered it finishes before the windows go.
                toast("Overlay turned off. Turn it back on from the notification.")
                main.post {
                    Core.store.setEngineEnabled(Engine.OVERLAY, false)
                    Core.log(Engine.OVERLAY, "Overlay turned off from its own menu")
                    shutdown(park = true)
                }
            }
            // with the Avoenix lock and its guard on, starting a capture from the overlay asks for the fingerprint / face / screen lock first
            "screenshot" -> AuthGate.require(this, "Overlay: take a screenshot") { CaptureService.send(this, CaptureService.ACTION_SHOT) }
            "record" -> if (Core.recording.value) CaptureService.send(this, CaptureService.ACTION_REC_STOP)
                        else AuthGate.require(this, "Overlay: start a recording") { CaptureService.send(this, CaptureService.ACTION_REC_START) }
            "observe" -> {
                Core.observing.value = !Core.observing.value
                Core.observationPaused.value = false
                Core.log(Engine.ACCESSIBILITY, if (Core.observing.value) "Observation started" else "Observation stopped")
            }
            "inspector" -> {
                val svc = AvoenixAccessibilityService.instance
                if (svc == null) { toast("Enable the Accessibility Engine first"); return }
                // Snapshot after the window has minimised so the target app is the active window.
                main.postDelayed({
                    val t = svc.snapshotTree()
                    Core.setInspectorTree(t)
                    if (t.isEmpty()) toast("Nothing to inspect. Add this app in Supported Apps first.")
                    else { Core.log(Engine.ACCESSIBILITY, "Inspector snapshot: ${t.size} elements"); onOpenApp("INSPECTOR") }
                }, 350)
            }
        }
    }

    override fun onRunWorkflow(id: String) {
        val w = Core.workflows.value.firstOrNull { it.id == id }
        // a Protected flow always asks; any other flow asks only when the guard for the overlay and tiles is on
        AuthGate.require(this, "Overlay: run \"${w?.name ?: "a flow"}\"", if (w?.guarded == true) AuthLevel.FLOW else AuthLevel.ENTRY) { Core.emit(CoreEvent.RunWorkflow(id)) }
    }
    override fun onEmergencyStop() = Core.emit(CoreEvent.EmergencyStop)

    override fun onOpenApp(screen: String?) {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("screen", screen))
    }

    override fun onClose() {
        manager?.setUserHidden(true)
        startFg()
        toast("Overlay hidden. Tap the eye in the notification to bring it back.")
    }

    override fun toast(msg: String) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    // ------------------------------------------------------------------ lifecycle

    /** [park] keeps a card in the shade with a single Turn on button; without it the notification goes away entirely. */
    private fun shutdown(park: Boolean = false) {
        manager?.stop(); manager = null
        main.removeCallbacksAndMessages(null)
        if (Core.overlayRunning.value) Core.log(Engine.OVERLAY, "Overlay stopped")
        Core.overlayRunning.value = false
        if (park) {
            // Leave the notification behind (detached from the service) and swap it for the "off" card.
            stopForeground(STOP_FOREGROUND_DETACH)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, parkedNotification(this))
        } else stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        manager?.stop(); manager = null
        main.removeCallbacksAndMessages(null)
        Core.overlayRunning.value = false
        super.onDestroy()
    }

    private fun startFg() {
        val n = liveNotification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    /**
     * The card while the overlay is on. No sentence of status text: three tiles whose icon, tint and caption are the
     * status, so it can never say something stale. Tapping a tile flips that state and the card redraws.
     */
    private fun liveNotification(): Notification {
        ensureChannel(this)
        val hidden = manager?.userHidden == true
        val locked = Core.overlayLocked.value
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val rest = if (night) 0xFFFFFFFF.toInt() else 0xFF14141A.toInt()      // icon and caption of a resting tile: full contrast
        val accent = 0xFFFFFFFF.toInt()                                       // a tile in a non-default state is solid blue with white
        val danger = if (night) 0xFFFF9A9E.toInt() else 0xFFC4161C.toInt()

        val rv = RemoteViews(packageName, R.layout.notif_overlay)
        fun tile(btn: Int, ic: Int, lb: Int, icon: Int, label: String, desc: String, active: Boolean, bg: Int, tint: Int, action: String) {
            rv.setImageViewResource(ic, icon)
            rv.setInt(ic, "setColorFilter", tint)
            rv.setTextViewText(lb, label)
            rv.setTextColor(lb, tint)
            rv.setInt(btn, "setBackgroundResource", bg)
            rv.setContentDescription(btn, desc)
            rv.setOnClickPendingIntent(btn, servicePi(this, action))
        }
        tile(R.id.notif_btn_visibility, R.id.notif_ic_visibility, R.id.notif_lb_visibility,
            if (hidden) R.drawable.ic_eye_off else R.drawable.ic_eye,
            if (hidden) "Hidden" else "Visible", if (hidden) "Overlay hidden. Tap to show" else "Overlay visible. Tap to hide",
            hidden, if (hidden) R.drawable.bg_notif_chip_on else R.drawable.bg_notif_chip, if (hidden) accent else rest,
            if (hidden) ACTION_SHOW else ACTION_HIDE)
        tile(R.id.notif_btn_lock, R.id.notif_ic_lock, R.id.notif_lb_lock,
            if (locked) R.drawable.ic_lock else R.drawable.ic_unlock,
            if (locked) "Locked" else "Unlocked", if (locked) "Overlay locked. Tap to unlock" else "Overlay unlocked. Tap to lock",
            locked, if (locked) R.drawable.bg_notif_chip_on else R.drawable.bg_notif_chip, if (locked) accent else rest,
            if (locked) ACTION_UNLOCK else ACTION_LOCK)
        tile(R.id.notif_btn_off, R.id.notif_ic_off, R.id.notif_lb_off,
            R.drawable.ic_power, "Turn off", "Turn off overlay", false, R.drawable.bg_notif_chip_danger, danger, ACTION_STOP)

        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("Avoenix overlay")
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())   // keeps the system header (icon, name, time, chevron)
            .setCustomContentView(rv)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // Android 12+ holds a foreground-service notification back for about 10 seconds unless told otherwise.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    companion object {
        const val ACTION_STOP = "avoenix.overlay.STOP"
        const val ACTION_SHOW = "avoenix.overlay.SHOW"
        const val ACTION_HIDE = "avoenix.overlay.HIDE"
        const val ACTION_REFRESH = "avoenix.overlay.REFRESH"
        const val ACTION_LOCK = "avoenix.overlay.LOCK"
        const val ACTION_UNLOCK = "avoenix.overlay.UNLOCK"
        const val ACTION_MOVE_START = "avoenix.overlay.MOVE_START"
        const val ACTION_ON = "avoenix.overlay.ON"          // from the "off" card: switch the overlay back on
        const val ACTION_REMOVE = "avoenix.overlay.REMOVE"  // switched off inside Avoenix: take the card away too
        private const val CHANNEL = "avoenix_overlay"
        private const val NOTIF_ID = 4201

        private fun ensureChannel(ctx: Context) {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_overlay), NotificationManager.IMPORTANCE_LOW))
        }

        private fun servicePi(ctx: Context, a: String): PendingIntent {
            val i = Intent(ctx, OverlayService::class.java).setAction(a)
            val f = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            // ON may start a service that is not running, which only a foreground-service PendingIntent is allowed to do.
            return if (a == ACTION_ON) PendingIntent.getForegroundService(ctx, a.hashCode(), i, f)
            else PendingIntent.getService(ctx, a.hashCode(), i, f)
        }

        /** The card left in the shade while the overlay is off: one button, nothing else. */
        private fun parkedNotification(ctx: Context): Notification {
            ensureChannel(ctx)
            val rv = RemoteViews(ctx.packageName, R.layout.notif_overlay_off)
            rv.setOnClickPendingIntent(R.id.notif_btn_on, servicePi(ctx, ACTION_ON))
            rv.setContentDescription(R.id.notif_btn_on, "Turn on overlay")
            return NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_logo)
                .setContentTitle("Avoenix overlay is off")
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(rv)
                .setOngoing(false)                      // it is only a shortcut, so the person may swipe it away
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build()
        }

        fun start(context: Context) { context.startForegroundService(Intent(context, OverlayService::class.java)) }
        /** Switched off from inside Avoenix: stops the overlay and removes the card (the "off" card too). */
        fun stop(context: Context) {
            if (Core.overlayRunning.value) context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_REMOVE))
            else (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        }
        /** Same as the notification's Turn off: the overlay goes away and the one-button "off" card stays. */
        fun turnOff(context: Context) {
            if (Core.overlayRunning.value) runCatching { context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_STOP)) }
        }
        /** Same as the "off" card's Turn on. Call it from a visible activity (it starts a foreground service). */
        fun turnOn(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java).setAction(ACTION_ON))
        }
        /** The start position changed: the running orb glides to it. */
        fun moveToStart(context: Context) {
            if (Core.overlayRunning.value) context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_MOVE_START))
        }
        /** Apply changed settings to running windows. */
        fun refresh(context: Context) {
            if (Core.overlayRunning.value) context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_REFRESH))
        }
    }
}

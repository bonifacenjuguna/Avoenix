package com.avoenix.app.ui

import android.Manifest
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.R
import com.avoenix.app.core.*
import com.avoenix.app.overlay.OverlayService
import com.avoenix.app.permissions.Permissions

// ======================================================================================================
// Notifications
// ======================================================================================================

@Composable
fun NotificationsScreen(requestPerm: (Array<String>, (Boolean) -> Unit) -> Unit, onBack: () -> Unit, startTab: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    Column(Modifier.fillMaxSize()) {
        AvTopBar("Notifications", onBack)
        TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Overview") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Rules") })
            Tab(tab == 2, { tab = 2 }, text = { Text("History") })
        }
        when (tab) {
            0 -> NotificationsOverview(requestPerm, openRules = { tab = 1 }, openHistory = { tab = 2 })
            1 -> NotifRulesPane(history = false)
            else -> NotifRulesPane(history = true)
        }
    }
}

@Composable
private fun NotificationsOverview(requestPerm: (Array<String>, (Boolean) -> Unit) -> Unit, openRules: () -> Unit, openHistory: () -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val tick = rememberTick(1500)
    val allowed = remember(tick) { Permissions.notifications(ctx) }
    remember { com.avoenix.app.notifrules.NotifRepo.init(ctx) }
    val rules by com.avoenix.app.notifrules.NotifRepo.rules.collectAsStateWithLifecycle()
    val records by com.avoenix.app.notifrules.NotifRepo.records.collectAsStateWithLifecycle()
    val engine = remember(tick) { Core.status(ctx, Engine.NOTIFICATION) }
    val activeRules = rules.count { it.isActive }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SectionHeader("Avoenix notifications")
        Group {
            ListRow("Show notifications", null,
                Icons.Outlined.Notifications,
                trailing = { StatusChip(if (allowed) "Allowed" else "Blocked", if (allowed) Semantic.ok(mode) else Semantic.warn(mode)) })
        }
        if (!allowed) {
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Allow notifications", Modifier.fillMaxWidth(), Icons.Outlined.NotificationsActive) {
                if (Build.VERSION.SDK_INT >= 33) requestPerm(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) { ok -> if (!ok) Permissions.notificationSettings(ctx) }
                else Permissions.notificationSettings(ctx)
            }
        }

        SectionHeader("Notification rules")
        Group {
            val (txt, col) = when (engine) {
                EngineStatus.ENABLED -> "Ready" to Semantic.ok(mode)
                EngineStatus.AUTH_REQUIRED -> "Needs access" to Semantic.warn(mode)
                else -> "Off" to MaterialTheme.colorScheme.onSurfaceVariant
            }
            ListRow("Rules", if (rules.isEmpty()) "No rules yet" else "$activeRules active of ${rules.size}", Icons.Outlined.Rule,
                trailing = { StatusChip(txt, col) }, onClick = openRules)
            RowDivider()
            ListRow("Trigger history", if (records.isEmpty()) "None yet" else "${records.size} recent trigger${if (records.size == 1) "" else "s"}", Icons.Outlined.History, onClick = openHistory)
        }

        SectionHeader("Manage")
        Group {
            ListRow("System notification settings", "Channels, sound, lock screen", Icons.Outlined.Tune, onClick = { Permissions.notificationSettings(ctx) })
        }
        HelpLink("notifications", "What Avoenix notifies about")
        Spacer(Modifier.height(24.dp))
    }
}

// ======================================================================================================
// Developer
// ======================================================================================================

@Composable
fun DeveloperScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = Core.store
    val mode = themeMode()
    val activity by Core.activity.collectAsStateWithLifecycle()
    val tick = rememberTick(1500)
    var crash by remember { mutableStateOf(CrashLog.last(ctx)) }
    var debug by remember { mutableStateOf(s.overlayDebug) }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Developer", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionHeader("Crash report")
            Group {
                if (crash == null) ListRow("No crash recorded", "The last crash or handled error is kept here", Icons.Outlined.BugReport)
                else Column(Modifier.padding(16.dp)) {
                    Text(crash!!, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 12, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Copy", Modifier.weight(1f), Icons.Outlined.ContentCopy) { copyToClipboard(ctx, "Avoenix crash", crash!!) }
                        SecondaryButton("Clear", Modifier.weight(1f), Icons.Outlined.Delete) { CrashLog.clear(ctx); crash = null }
                    }
                }
            }

            SectionHeader("App log")
            var logBytes by remember { mutableStateOf(AppLog.sizeBytes(ctx)) }
            var logOn by remember { mutableStateOf(AppLog.enabled) }
            Group {
                SwitchRow("Save app log", "Keeps a short, cleaned log on this phone to help find bugs. Turn off to stop saving.", logOn) { logOn = it; AppLog.enabled = it }
                RowDivider()
                ListRow("Share log file", "Passwords, tokens and e-mail addresses are removed before anything is saved", Icons.Outlined.Share,
                    onClick = { ctx.startActivity(AppLog.shareIntent(ctx, Diagnostics.build(ctx)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) })
                RowDivider()
                ListRow("Copy recent log", "The last 150 lines", Icons.Outlined.ContentCopy,
                    onClick = { copyToClipboard(ctx, "Avoenix log", AppLog.recent(ctx).ifBlank { "(empty)" }, "Log copied") })
                RowDivider()
                ListRow("Clear log", "${logBytes / 1024} KB saved on this phone, never uploaded", Icons.Outlined.Delete,
                    onClick = { AppLog.clear(ctx); logBytes = 0L })
            }

            SectionHeader("Diagnostics")
            Group {
                ListRow("Copy diagnostics", "Version, device, engine and permission state, recent events", Icons.Outlined.ContentCopy,
                    onClick = { copyToClipboard(ctx, "Avoenix diagnostics", Diagnostics.build(ctx), "Diagnostics copied") })
            }

            SectionHeader("Overlay")
            Group {
                SwitchRow("Overlay debug log", "Writes every window change and ring layout to the event log below", debug) { debug = it; s.overlayDebug = it }
                RowDivider()
                ListRow("Reset overlay position", "Puts the orb back on the right edge, minimised", Icons.Outlined.Refresh, onClick = {
                    s.anchorFx = 1f; s.anchorFy = 0.4f; s.windowMode = WindowMode.MINIMISED
                    OverlayService.refresh(ctx)
                    android.widget.Toast.makeText(ctx, "Overlay position reset", android.widget.Toast.LENGTH_SHORT).show()
                })
            }

            SectionHeader("Engine states")
            Group {
                Engine.entries.forEachIndexed { i, e ->
                    if (i > 0) RowDivider()
                    val st = remember(tick) { Core.status(ctx, e) }
                    val col = when (st) {
                        EngineStatus.ENABLED -> Semantic.ok(mode); EngineStatus.AUTH_REQUIRED -> Semantic.warn(mode)
                        EngineStatus.UNAVAILABLE -> Semantic.danger(mode); EngineStatus.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ListRow(e.label, "Switch ${if (s.engineEnabled(e)) "on" else "off"}", trailing = { StatusChip(st.name.lowercase().replace('_', ' '), col) })
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("LIVE EVENT LOG", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 4.dp))
                TextButton(onClick = { Core.clearActivity() }) { Text("Clear") }
            }
            Group {
                if (activity.isEmpty()) Text("Waiting for events.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                else Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    activity.take(40).forEach { e ->
                        val col = when (e.severity) { Severity.ERROR -> Semantic.danger(mode); Severity.WARNING -> Semantic.warn(mode); else -> MaterialTheme.colorScheme.onSurface }
                        Text("${fmtTimeShort(e.time)}  ${e.engine.name.take(3)}  ${e.message}", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), fontFamily = FontFamily.Monospace, color = col)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun fmtTimeShort(t: Long) = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(t))

// ======================================================================================================
// Help
// ======================================================================================================

private class HelpTopic(val id: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: String, val body: String)

private val helpTopics = listOf(
    HelpTopic("start", Icons.Outlined.RocketLaunch, "Getting started",
        "Avoenix works through four engines: Overlay (floating controls), Capture (screenshots and recording), Accessibility (reading and tapping other apps) and Automation (flows you build).\n\n" +
            "You only turn on what you need, in the Permission Centre. The first time you open the app, and whenever a feature needs an engine that is off, Avoenix asks and takes you straight to the right permission.\n\n" +
            "Flows can be built any time. To run them, the Automation Engine must be on."),
    HelpTopic("overlay", Icons.Outlined.Layers, "Overlay",
        "Tap the orb to open quick actions. The actions fan out on the side with room, so they never run off the screen.\n\n" +
            "Press and hold the orb, or drag the window header, to move it. The window turns into an orb while you carry it. Bring it to an edge and the window comes back; drop it in open space and it returns there. Flick it and it settles on the nearest edge. Drag a corner of the window, or pinch with two fingers, to resize it.\n\n" +
            "Settings in Overlay Studio:\n" +
            "• Snap to screen edge: the orb settles on the nearest edge (top, bottom or side) and goes flat against it.\n" +
            "• Lock orb to a side: the orb stays on its edge and slides only up and down. The open window follows it.\n" +
            "• Lock overlay: visible but touch-through, so taps reach the apps below. Unlock it from the notification.\n" +
            "• Tap outside to minimise: a tap outside the expanded window minimises it and still reaches the app underneath.\n" +
            "• Status pill: a small separate window while a flow runs or observation is on. It keeps clear of the control window.\n" +
            "• Tools: hold the handle and drag a tool up or down to reorder. Switch a tool off to hide it from the overlay. \"Turn off overlay\" adds a button that switches the overlay off from its own menu (turn it back on in Avoenix). \"Lock overlay\" is hidden by default.\n" +
            "• Reset position and size moves the window back to the right edge at its default size.\n\n" +
            "Touches outside the overlay always reach the app below. Avoenix never covers system bars or display cutouts. During screen recording the overlay is hidden, because Android would otherwise record it; use the notification to pause or stop. If you revoke Display over other apps, the overlay turns itself off."),
    HelpTopic("permissions", Icons.Outlined.Shield, "Permissions and engines",
        "The Permission Centre is the only place engines are switched on or off. Other pages ask there when they need one.\n\n" +
            "• Display over other apps lets the overlay appear. Without it the overlay cannot appear.\n" +
            "• The accessibility service lets Avoenix read screen elements and tap, only in apps you choose in Supported Apps, and never in password fields. Android only lets you enable it in Settings. Without it, observation, the inspector and automation stay off; overlay and capture still work.\n" +
            "• Notifications show the status of the overlay and recordings. Without them the services still run, but you will not see their status notification.\n" +
            "• Microphone is only for recordings with audio. Without it recordings are silent.\n" +
            "• Photos and videos let the Library list captures made by Avoenix after a reinstall, or edited by other apps. Without it new captures are still saved, but the Library may not list files that Avoenix did not create in this install.\n" +
            "• Notification access lets Avoenix read notifications from the apps you approve, to start your notification rules. Without it, rules cannot start flows.\n" +
            "• Unrestricted battery keeps the overlay alive longer on aggressive power managers. Without it, Android may stop the overlay when the device idles.\n\n" +
            "Screen capture is asked by Android each time a capture session starts and cannot be granted ahead of time. Avoenix ends the session after two idle minutes.\n\n" +
            "You can take any permission back in Android settings. Avoenix notices and tells you what stopped working."),
    HelpTopic("capture", Icons.Outlined.Videocam, "Screenshots, recording and Library",
        "Captures are saved to Pictures/Avoenix and Movies/Avoenix in shared storage, so the gallery and file managers can see them. They stay on your device if you clear Avoenix's data or uninstall it. Older Android versions need storage permission to write there; newer ones do not.\n\n" +
            "Screenshots hide the floating overlay for an instant so it does not appear. Video cannot exclude it, so the overlay is hidden while recording; use the notification to pause or stop. Apps that block capture (banking, secure screens and some video apps) appear black. A capture session ends by itself after two idle minutes to save battery.\n\n" +
            "Record microphone is separate from video. Internal device audio is not captured.\n\n" +
            "Library lists your screenshots and recordings. You can browse, share, rename and delete them. Deleting removes the file from your device storage and cannot be undone. Without media access, Avoenix lists only files created by this install; allow access to see earlier captures and changes made by other apps."),
    HelpTopic("apps", Icons.Outlined.Apps, "Supported apps and the inspector",
        "Selecting an app lets Avoenix observe only that app, only for the capabilities you enable. Whether an app is observable or automatable depends on what it exposes to accessibility. Password fields are skipped and nothing leaves your device.\n\n" +
            "The UI Inspector shows the accessible elements of a screen. The fastest way: open the target app and tap Inspect screen in the floating window. The result appears in the inspector. Avoenix cannot inspect itself, unselected apps or protected screens."),
    HelpTopic("flows", Icons.Outlined.AccountTree, "Building a flow",
        "A flow is a trigger, conditions and actions you connect. Start from a template or build your own. Open Automate and tap New flow. The editor opens on Steps, a list that reads top to bottom: When something happens, Then do this.\n\n" +
            "Tap a highlighted word to change it. Amber words still need a value. Tap the round + under a card to add the next step, or a small + between cards to insert one. " +
            "An Only if… step splits into Yes and No lanes. Steps that are not linked to the trigger never run.\n\n" +
            "Tap More on a card for waits, what happens if a step fails, and connections. The bar at the bottom tells you what to do next, and Test run is always there. The timeout stops the whole flow if it takes too long. Emergency stop always works.\n\n" +
            "Automatic triggers run only while the chosen app is in front, and steps act on that app. A flow needs a trigger, so it cannot be deleted; change its type instead. Flows made before the visual builder are converted to nodes and keep running as before until you save.\n\n" +
            "Switch to Canvas for the same flow as a map: drag cards, pull from a dot to link them, pinch to zoom. Both views edit the same flow.\n\n" +
            "Tap the name at the top of the editor to rename the flow. If you leave it empty, it is saved as Flow 1, Flow 2 and so on. In the flow list, the three-dot menu has Info, which shows when the flow was created, last changed and last run."),
    HelpTopic("triggers", Icons.Outlined.Bolt, "Triggers, variables and shortcuts",
        "Besides a button, an app opening or text on screen, a flow can start when the charger is connected or disconnected, Wi-Fi connects or disconnects, a Bluetooth device connects or disconnects, or you arrive at or leave a place. Avoenix only learns that it connected or disconnected: no network or device names. " +
            "A place trigger needs location permission (set \"Allow all the time\" for it to work in the background), compares your position on the phone and never stores or sends it.\n\n" +
            "Variables let a flow count and decide. Set variable stores a value (name=value; use {other} for another variable and {n}+1 to count). Read an element's text copies text from the screen into a variable, and Read the words on screen does the same with text recognition (Android 11 or newer, only in your Supported Apps). " +
            "Then use If with Variable equals, contains, is greater than or is less than. {time}, {date} and {app} are always available. Variables exist only while the flow runs.\n\n" +
            "Star a flow to list it first, show it on the Avoenix flows widget (up to three) and in the Avoenix icon's long-press menu (up to four). The flow menu also has Version history (the last ten versions, restorable), Protect with fingerprint or lock, and Share…, which makes a signed file with that flow only.\n\n" +
            "Stop a running flow with Emergency stop, by shaking the phone firmly, or by pressing both volume keys. Each can be switched off in Settings, Security and lock."),
    HelpTopic("lock", Icons.Outlined.Lock, "Lock, protection and backups",
        "Settings, Security and lock turns on a lock that asks for your fingerprint, face or screen lock (Android does the check; Avoenix never sees it). Choose when it locks again, hide Avoenix in Recents, and choose which actions ask again: restoring or making a backup, sharing a flow, turning on the Accessibility Engine, opening the Library, signing out. " +
            "The overlay, tiles, widget and shortcuts can ask first as well. The lock covers the app only; schedules, rules and triggers keep running.\n\n" +
            "Your flows, schedules, rules and history are stored encrypted on the phone, which protects them if someone copies the app's files. That does not need your fingerprint, so background work keeps going. Backups are always readable by Avoenix and can be password-protected. A check also covers a second action within 30 seconds, and Protected flows always ask.\n\n" +
            "Automatic backups (Settings, Automatic backups) make a backup on a schedule and can copy it to a folder you choose, if it is protected with a password. You can save the backup password behind your fingerprint. Importing a flow shows who signed it and a safety review before anything changes.\n\n" +
            "Check for updates (Settings) runs only when you tap it, and checks the download's SHA-256 and signing certificate on the phone before it offers to install. If flows stop running by themselves, see Keep Avoenix running in Settings."),
    HelpTopic("schedules", Icons.Outlined.Schedule, "Schedules",
        "Schedules in the menu run one of your flows at a time you choose: once, every day, on certain weekdays, or every few hours. Each schedule shows when it runs next. Android allows background work at most every 15 minutes, and you can have a limited number of schedules.\n\n" +
            "Android decides exactly when background work runs, so timing is approximate: a few minutes late, and longer while the phone is idle or Avoenix is battery-restricted. Allow unrestricted battery to improve it, or turn on Run at the exact time for a schedule. That uses an exact alarm, costs a little more battery and needs the Alarms & reminders access, which Avoenix uses only for schedules you mark as exact. Even then Android may not run it on the dot if the phone is off.\n\n" +
            "Stay on a time zone keeps a schedule at the same clock time wherever you travel. Off, the time follows your phone's time zone.\n\n" +
            "Flows that tap, scroll or open apps need the phone awake and unlocked, because Android does not let an app unlock the phone. Opening apps from the background also needs Display over other apps. If the phone is locked, the run waits and can run late up to the time you set (Run late up to), otherwise it is recorded as missed, never skipped silently. " +
            "Scheduled screenshots only work after you have taken one, because Android asks for capture permission each session. A flow's own trigger is ignored in a schedule: it runs at the scheduled time.\n\n" +
            "You can also require charging, a battery level, Wi-Fi, or an idle phone (Android's Doze mode, usually overnight; it can delay the run a lot, and flows that tap the screen cannot run then). A run waits until these are true.\n\n" +
            "If a run fails it retries a limited number of times, then tells you. After several failed runs in a row the schedule pauses itself, and Run now lets you try again by hand. Deleting a schedule does not delete its flow."),
    HelpTopic("analysis", Icons.Outlined.Insights, "Smart Analysis",
        "Smart Analysis (in the menu) reads your flows, schedules and notification rules and points out problems before they bite. It only reads: it never runs, changes or switches anything on, and nothing leaves your phone.\n\n" +
            "• Conflicts: two flows waiting for the same event (only one runs), schedules that land on the same minute, a flow that starts another by opening its app, loops, and notification rules that hide or duplicate each other.\n" +
            "• Logic: checks that contradict an earlier check so a branch can never run, the same check twice, branches that do the same thing, and notification rules whose words can never all match.\n" +
            "• Structure: timeouts shorter than the flow needs, screenshots right after opening an app, steps with no app open, flows that keep failing in your history.\n" +
            "• Dependencies: a map of what starts what, missing flows or apps, engines that are off, and what would stop working if a flow were removed.\n\n" +
            "Each finding says how sure AAI is. Certain means it is provable from your settings. Likely and Possible mean it depends on timing or on what is on screen, so treat them as a prompt to look, not as a fault. Seen in history means it already happened.\n\n" +
            "Ignore hides a finding you have looked at; Show ignored brings it back. When you switch a flow on, Avoenix checks it first and tells you about serious problems, and you can still turn it on anyway. Copy report puts a plain-text report on the clipboard."),
    HelpTopic("notifrules", Icons.Outlined.Rule, "Notification rules",
        "A rule watches notifications from apps you approve and runs a flow when one matches words you choose, in its title or text. You build rules in the Rules tab of Notifications in the menu.\n\n" +
            "First turn on the Notification Engine in the Permission Centre and grant Notification access in Android settings. Then approve the apps you want, and write a rule. Apps you do not approve are never read. " +
            "If Android says the setting is restricted, open Avoenix's App info, tap the ⋮ menu and choose Allow restricted settings.\n\n" +
            "Avoenix looks at a notification only long enough to check it against your rules. It never stores or uploads the text, and the history shows which rule ran, not what the notification said. Android can hide the text of sensitive notifications, and a rule never matches text it cannot see. Notifications from Avoenix itself are ignored. Switch the engine off and it stops at once.\n\n" +
            "When several rules match one notification, the one with the highest priority (P1) handles it, unless you let lower ones run too. Ongoing notifications (music players, timers) are ignored unless you include them. Show recent notifications is off by default; when on, the last few notifications from approved apps are kept in memory only, never saved, so you can pick words, and are wiped when the engine is switched off.\n\n" +
            "To stop loops and floods, repeats are ignored, each rule has a cooldown and an hourly limit, a flow's own side effects are ignored for 30 seconds, and a rule that keeps firing is paused. " +
            "Flows that tap or open apps cannot run on a locked phone: the rule can wait for an unlock, or skip and say why. Dismissing the original notification is off unless you turn it on for that rule; then only notifications the app allows to be cleared are removed, after the rule has done its job."),
    HelpTopic("notifications", Icons.Outlined.NotificationsActive, "Notifications from Avoenix",
        "• Overlay is running: a quiet notification with Hide and Show, and Lock or Unlock.\n" +
            "• Recording in progress: shows the time with Pause and Stop. Android requires it while the screen is recorded.\n" +
            "• Scheduled flows: only when a scheduled run fails, is missed, or pauses a schedule (and successes, if you ask).\n" +
            "• Notification rules: only when a rule stops itself because it looks like a loop. Never the text of any notification.\n\n" +
            "Avoenix never sends promotions or anything to other devices. Notifications only mirror what is running on this phone."),
    HelpTopic("backup", Icons.Outlined.SettingsBackupRestore, "Backup and restore",
        "Backup & Restore in the menu saves your flows, overlay, supported apps and settings to a .avx file. You choose where it goes: a folder, a cloud drive app, or the share sheet. Nothing is uploaded by Avoenix, and it works with no network at all.\n\n" +
            "Add a password and the file is encrypted. Avoenix cannot recover a forgotten password.\n\n" +
            "When you restore, you first see exactly what is in the file and what would change. Nothing is overwritten unless you choose Replace, and a recovery point of your current data is saved first; if anything fails, it is all put back. " +
            "Add missing keeps everything you have and only adds. Replace makes the list match the backup exactly. Imported flows arrive switched off unless you change that.\n\n" +
            "The last 5 recovery points are kept on this phone only. Restoring one puts back what it held; flows you created since are kept.\n\n" +
            "Not included: screenshots, recordings, history, crash logs and search history. Schedules and notification rules are not part of backups yet, so note them down before wiping the phone. Engine switches and permissions cannot be restored; you switch engines on again."),
    HelpTopic("haptics", Icons.Outlined.Vibration, "Haptic feedback",
        "Haptic feedback is a small vibration for switches, finished flows, captures, unlocks and the emergency stop. Light, Medium and Strong change how firm it feels; Try it plays the finished-flow pattern.\n\n" +
            "Switch it off in Settings, Appearance and Avoenix never vibrates. Your phone's own touch feedback setting is separate and is not changed."),
    HelpTopic("autobackup", Icons.Outlined.Backup, "Automatic backups",
        "Avoenix checks every few hours and makes a backup when one is due. Each backup is read back to check it. Nothing is uploaded: a copy only leaves the app if you pick a folder.\n\n" +
            "Folder: pick any folder, including one a cloud drive app offers, to keep a copy that survives losing the phone. A copy outside the app is only made when it is protected with a password.\n\n" +
            "Password: it is kept on this phone, locked with a key in the Android Keystore, so backups can run while the phone is locked. Write it down: without it a protected backup cannot be opened, and Avoenix cannot recover it.\n\n" +
            "Backups kept inside the app are removed if Avoenix is uninstalled, so choose a folder to keep one safe. To restore, use Backup and restore and pick the file."),
    HelpTopic("running", Icons.Outlined.BatteryChargingFull, "Keeping Avoenix running",
        "Android saves battery by stopping apps it thinks you are not using. For schedules, notification rules and triggers (the charger, Wi-Fi, Bluetooth and places) to start on time, Avoenix needs to be left alone.\n\n" +
            "If flows still stop by themselves: allow background activity (choose Unrestricted if your phone offers it), allow auto-start (Xiaomi, Oppo, Vivo, Huawei, Samsung and others hide it under Security, Battery or App launch), and lock Avoenix in Recents (long-press it in the app switcher and choose Lock).\n\n" +
            "Avoenix never asks for these without telling you why, and none of them let it do anything more than keep running."),
    HelpTopic("updates", Icons.Outlined.SystemUpdate, "Check for updates",
        "Avoenix asks GitHub for the newest release information only when you tap Check now. It never checks in the background and never installs anything by itself.\n\n" +
            "Download and verify checks the file's SHA-256, package, version and signing certificate on your phone. If the check fails, the file is deleted and nothing is installed. Android asks you to confirm the install, and your flows and settings are kept.\n\n" +
            "You can also open the releases page and compare the SHA-256 shown there with the file you download."),
    HelpTopic("tiles", Icons.Outlined.GridView, "Quick tiles",
        "Tap a tile to add it to your quick settings panel. Android asks you to confirm. If a tile says Added but you removed it, tap it again: Android re-checks and offers to add it.\n\n" +
            "On phones that cannot ask, pull the panel down, tap the pencil, and drag the Avoenix tiles into it."),
    HelpTopic("account", Icons.Outlined.AccountCircle, "Your account",
        "Signing in is optional, and everything in Avoenix works without it. Settings, then Account, lets you sign in with Google. That creates a profile with a name and picture that lives on this phone only. Your photo is copied into Avoenix and is never uploaded.\n\n" +
            "At least one sign-in method always stays linked. Signing out keeps your profile, name and linked methods, and signing back in with any linked method brings it back.\n\n" +
            "Email and picture come from your linked sign-in method and are shown for reference only; they are never used to match or merge accounts.\n\n" +
            "When you sign in, Avoenix counts the sign-in on its website: your Google name and email, an install ID, your phone model and the app version. Your flows, files and recordings are never sent. Remove my record from Avoenix servers on the Account screen deletes it."),
    HelpTopic("privacy", Icons.Outlined.Lock, "Your data and privacy",
        "Avoenix keeps your data on this phone and sends none of it anywhere. It only uses the internet when you sign in with Google.\n\n" +
            "Only the apps you select are observed, and password fields are skipped. Observations are kept in memory for the retention period you choose, never written to disk. You can delete them any time in About.\n\n" +
            "Screenshots and recordings live in Pictures/Avoenix and Movies/Avoenix and stay after uninstall; manage them in Library.\n\n" +
            "Delete all app data erases your flows, overlay settings, selected apps and history. Your screenshots, recordings and account profile are kept. It cannot be undone."),
    HelpTopic("trouble", Icons.Outlined.Build, "Troubleshooting",
        "The overlay does not appear: check Display over other apps in the Permission Centre, then look in the notification for Show.\n\n" +
            "Flows do not tap anything: the Accessibility Engine must be on and the target app must be in Supported Apps.\n\n" +
            "Screenshots are black: the app blocks capture (banking and some video apps do).\n\nRecordings are silent: allow the microphone and switch on Record microphone in Capture.\n\n" +
            "The overlay is stuck somewhere odd: Developer has Reset overlay position, and Overlay Studio has Reset position and size.\n\n" +
            "Schedules run late: see Schedules above for timing options.")
)

@Composable
fun HelpScreen(onBack: () -> Unit, initialTopic: String? = null) {
    val ctx = LocalContext.current
    val focus = helpTopics.firstOrNull { it.id == initialTopic }
    var open by remember(initialTopic) { mutableStateOf(focus?.id) }

    @Composable
    fun Topic(t: HelpTopic) {
        Group {
            Row(Modifier.fillMaxWidth().clickable { open = if (open == t.id) null else t.id }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(16.dp))
                Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (open == t.id) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open == t.id) Text(t.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 54.dp, end = 16.dp, bottom = 16.dp))
        }
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Help", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (focus != null) {
                SectionHeader("About the page you came from")
                Topic(focus)
                SectionHeader("All topics")
            }
            helpTopics.filter { it.id != focus?.id }.forEach { Topic(it) }
            SectionHeader("Still stuck?")
            Group {
                ListRow("Show the flow editor tip again", "The short note at the top of the Steps view", Icons.Outlined.Lightbulb, onClick = {
                    Core.store.flowTipSeen = false
                    android.widget.Toast.makeText(ctx, "It will show next time you open a flow", android.widget.Toast.LENGTH_SHORT).show()
                })
            }
            Spacer(Modifier.height(16.dp))
            ActionCard(Icons.Outlined.BugReport, "Copy diagnostics", "A plain-text summary of your setup to paste into a bug report. Nothing is sent anywhere.", "Copy diagnostics") {
                copyToClipboard(ctx, "Avoenix diagnostics", Diagnostics.build(ctx), "Diagnostics copied")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ======================================================================================================
// About: app info and data
// ======================================================================================================

/** Opens the person's mail app with the support address, app version and device filled in. No data is sent by Avoenix itself. */
private fun emailSupport(ctx: android.content.Context) {
    val body = "\n\n---\nAvoenix ${appVersionName(ctx)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val uri = android.net.Uri.parse("mailto:${AppInfo.SUPPORT_EMAIL}").buildUpon()
        .appendQueryParameter("subject", "Avoenix ${appVersionName(ctx)} support")
        .appendQueryParameter("body", body).build()
    try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(ctx, "No email app found. Write to ${AppInfo.SUPPORT_EMAIL}", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val observations by Core.observations.collectAsStateWithLifecycle()
    val flows by Core.workflows.collectAsStateWithLifecycle()
    var retention by remember { mutableFloatStateOf(Core.store.retentionDays.toFloat()) }
    var confirmObs by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("About", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
                    Image(painterResource(R.drawable.ic_logo_color), null, Modifier.size(34.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Avoenix", style = MaterialTheme.typography.titleLarge)
                    Text("Version ${appVersionName(ctx)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SectionHeader("App info")
            Group {
                ListRow("Avoenix", "Android Interaction and Control Platform")
                RowDivider()
                ListRow("Device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                RowDivider()
                ListRow("App info", "Permissions and storage in Android settings", Icons.Outlined.Info, onClick = { Permissions.appDetails(ctx) })
            }
            HelpLink("privacy", "Your data and privacy")

            SectionHeader("Developer and support")
            Group {
                ListRow("Developer", AppInfo.DEVELOPER, Icons.Outlined.Person)
                RowDivider()
                ListRow("Support", AppInfo.SUPPORT_EMAIL, Icons.Outlined.Email, onClick = { emailSupport(ctx) })
            }

            SectionHeader("Data")
            Group {
                SliderRow("Keep observations for", retention, 1f..30f, "${retention.toInt()} days",
                    onFinished = { Core.store.retentionDays = retention.toInt(); Core.pruneByRetention() }) { retention = it }
            }
            Spacer(Modifier.height(12.dp))
            ActionCard(Icons.Outlined.DeleteSweep, "Stored observations",
                if (observations.isEmpty()) "None right now" else "${observations.size} items in memory",
                "Delete stored observations") { confirmObs = true }
            ActionCard(Icons.Outlined.DeleteForever, "All app data",
                "Flows, settings, apps and history",
                "Delete all app data", danger = true) { confirmWipe = true }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmObs) AlertDialog(
        onDismissRequest = { confirmObs = false },
        title = { Text("Delete stored observations?") },
        text = { Text("Collected app data is removed. Flows and settings stay.") },
        confirmButton = { TextButton(onClick = { confirmObs = false; Core.clearObservations() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmObs = false }) { Text("Cancel") } }
    )

    if (confirmWipe) AlertDialog(
        onDismissRequest = { confirmWipe = false },
        title = { Text("Delete all app data?") },
        text = {
            Text("This erases ${flows.size} flow${if (flows.size == 1) "" else "s"}, your overlay settings, the apps you selected and all history. " +
                "Screenshots, recordings and your profile are kept. This cannot be undone.")
        },
        confirmButton = {
            TextButton(onClick = {
                confirmWipe = false
                Core.workflows.value.forEach { Core.deleteWorkflow(it.id) }
                Core.clearActivity(); Core.clearRuns(); Core.clearObservations()
                Core.store.selectedApps = emptySet()
                Core.store.resetOverlayAppearance()
                OverlayService.refresh(ctx)
            }) { Text("Delete everything", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } }
    )
}

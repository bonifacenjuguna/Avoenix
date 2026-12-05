package com.avoenix.app.aai

import android.content.Context
import android.provider.Settings
import com.avoenix.app.core.ActionType
import com.avoenix.app.core.Core
import com.avoenix.app.core.Engine
import com.avoenix.app.core.Workflow
import com.avoenix.app.notifrules.NotifRepo
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.schedule.ScheduleRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The only place AAI touches Android. It reads what the app already stores, builds an immutable [AaiSnapshot] and hands it to
 * the pure [AaiEngine]. It never changes a flow, schedule or rule, and never starts anything.
 */
object AaiService {
    private val _report = MutableStateFlow<AaiReport?>(null)
    val report: StateFlow<AaiReport?> = _report.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** Reads the app's current data. Cheap; safe to call from any thread. */
    fun snapshot(ctx: Context): AaiSnapshot {
        val app = ctx.applicationContext
        Core.init(app); ScheduleRepo.init(app); NotifRepo.init(app)
        val store = Core.store
        val flows = Core.workflows.value
        val rules = NotifRepo.rules.value
        val pm = app.packageManager
        val mentioned = HashSet<String>()
        flows.forEach { w ->
            if (w.targetPackage.isNotBlank()) mentioned += w.targetPackage
            w.allSteps().filter { it.action == ActionType.LAUNCH_APP && it.target.isNotBlank() }.forEach { mentioned += it.target }
        }
        rules.forEach { mentioned += it.apps }
        mentioned += store.selectedApps
        val labels = HashMap<String, String>()
        val openable = HashSet<String>()
        for (pkg in mentioned) {
            runCatching { labels[pkg] = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
            if (runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)) openable += pkg
        }
        val system = AaiSystem(
            automationEngineOn = store.engineEnabled(Engine.AUTOMATION),
            accessibilityOn = Core.isAccessibilityEnabled(app),
            notificationEngineOn = store.engineEnabled(Engine.NOTIFICATION) && Permissions.notificationListener(app),
            overlayPermission = Settings.canDrawOverlays(app)
        )
        return AaiSnapshot(
            workflows = flows,
            schedules = ScheduleRepo.schedules.value,
            rules = rules,
            flowRuns = Core.runs.value,
            scheduleRuns = ScheduleRepo.runs.value,
            triggerRecords = NotifRepo.records.value,
            activity = Core.activity.value,
            supportedApps = store.selectedApps,
            notificationApps = store.selectedApps.filter { "NOTIFICATIONS" in store.appCapabilities(it) }.toSet(),
            openablePackages = openable,
            system = system,
            appLabels = labels,
            nowMs = System.currentTimeMillis(),
            zone = java.time.ZoneId.systemDefault()
        )
    }

    /** Runs a full analysis off the main thread and publishes it. Concurrent calls simply wait their turn and re-read the data. */
    suspend fun refresh(ctx: Context): AaiReport {
        _running.value = true
        try {
            val r = withContext(Dispatchers.Default) { AaiEngine.analyze(snapshot(ctx)) }
            _report.value = r
            return r
        } finally { _running.value = false }
    }

    /** Findings about a flow that is switched off, as it would be if it were on. For the "turn on" check. */
    suspend fun preflight(ctx: Context, flow: Workflow): List<AaiFinding> =
        withContext(Dispatchers.Default) { AaiPreflight.review(flow, snapshot(ctx)) }

    // ----- findings the person chose to hide -----
    fun ignored(): Set<String> = Core.store.aaiIgnored
    fun ignore(key: String) { Core.store.aaiIgnored = Core.store.aaiIgnored + key }
    fun restore(key: String) { Core.store.aaiIgnored = Core.store.aaiIgnored - key }
    fun restoreAll() { Core.store.aaiIgnored = emptySet() }
}

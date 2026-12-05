package com.avoenix.app.schedule

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.avoenix.app.automation.FlowReadiness
import com.avoenix.app.core.*
import java.time.ZoneId
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What kind of work a flow does, and so what a scheduled run needs from the phone. */
object FlowTraits {
    private val UI = setOf(
        ActionType.CLICK, ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD,
        ActionType.LAUNCH_APP, ActionType.SCREENSHOT, ActionType.BACK, ActionType.HOME
    )

    /** True when the flow acts on the screen (taps, scrolls, opens apps, screenshots) and so needs the phone awake and unlocked. */
    fun needsUi(w: Workflow) = w.allSteps().any { it.action in UI } || w.hasConditions()
    fun launchesApps(w: Workflow) = w.allSteps().any { it.action == ActionType.LAUNCH_APP }
    fun screenshots(w: Workflow) = w.allSteps().any { it.action == ActionType.SCREENSHOT }
}

/** The real-world side of the scheduler: the Automation Engine, system services and WorkManager. */
class AndroidSchedulePorts(private val ctx: Context) : SchedulePorts {
    private companion object { val locks: MutableSet<String> = ConcurrentHashMap.newKeySet() }

    override fun now() = System.currentTimeMillis()
    override fun deviceZone(): ZoneId = TimeZone.getDefault().toZoneId()
    override fun load(id: String) = ScheduleRepo.get(id)
    override fun save(s: Schedule) = ScheduleRepo.save(s)
    override fun record(run: ScheduleRun) = ScheduleRepo.addRun(run)
    override fun plan(s: Schedule) = Scheduler.plan(ctx, s)
    override fun notify(note: Note, s: Schedule, flowName: String, detail: String) = ScheduleNotifier.notify(ctx, note, s, flowName, detail)
    override fun tryLock(scheduleId: String) = locks.add(scheduleId)
    override fun unlock(scheduleId: String) { locks.remove(scheduleId) }
    override fun newRunId(): String = UUID.randomUUID().toString()

    private fun workflow(id: String) = Core.workflows.value.firstOrNull { it.id == id }

    override fun flow(id: String): FlowFacts? = workflow(id)?.let { FlowFacts(it.id, it.name, FlowTraits.needsUi(it)) }

    override suspend fun preflight(flowId: String): Preflight = FlowReadiness.check(ctx, flowId)

    override fun unmet(c: Conditions, needsUi: Boolean): List<String> {
        val out = ArrayList<String>()
        if (needsUi) {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (!pm.isInteractive) out += "the screen is off"
            else if (km.isKeyguardLocked) out += "the phone is locked"
        }
        if (c.charging || c.minBattery > 0) {
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val level = b?.let { val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val sc = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100); if (l < 0) -1 else l * 100 / sc } ?: -1
            if (c.charging && !charging) out += "the phone is not charging"
            if (c.minBattery > 0 && level in 0 until c.minBattery) out += "the battery is at $level% (needs ${c.minBattery}%)"
        }
        if (c.network != NetworkNeed.NONE) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> out += "there is no network connection"
                c.network == NetworkNeed.UNMETERED && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> out += "the connection is metered, not Wi-Fi"
            }
        }
        // "Only when idle" is enforced by Android itself (a WorkManager constraint); it cannot be re-checked while we are running.
        return out
    }

    override suspend fun execute(flowId: String): ExecOutcome = FlowReadiness.execute(flowId)
}

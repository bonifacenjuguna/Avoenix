package com.avoenix.app.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.avoenix.app.core.Core

/** An exact alarm rang: start the schedule's job now. */
class ScheduleAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Core.init(context)
        val id = intent.getStringExtra("id") ?: return
        val kind = runCatching { TriggerKind.valueOf(intent.getStringExtra("kind") ?: "DUE") }.getOrDefault(TriggerKind.DUE)
        Scheduler.fire(context, id, kind, intent.getLongExtra("occ", System.currentTimeMillis()), intent.getIntExtra("attempt", 0))
    }
}

/**
 * The phone restarted (alarms do not survive that), the clock or time zone changed, or the app was updated:
 * recompute and re-plan every schedule. Nothing runs here; overdue schedules are planned for immediately and decided by the job.
 */
class ScheduleSystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { Core.init(context); Scheduler.replanAll(context) } finally { pending.finish() }
        }.start()
    }
}

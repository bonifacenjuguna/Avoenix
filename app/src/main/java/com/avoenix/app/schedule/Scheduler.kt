package com.avoenix.app.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.core.Core
import com.avoenix.app.core.Engine
import com.avoenix.app.core.Severity
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Plans the jobs. Mechanisms, and why:
 *  - WorkManager carries every schedule: it survives reboots, supports the battery/charging/network/idle conditions,
 *    and a unique work name per schedule means a schedule can never have two pending jobs.
 *  - AlarmManager is added only for schedules that asked for exact timing AND when Android allows it. The alarm
 *    does nothing but start the same job immediately, so there is still only one way a run happens.
 * Android may delay approximate runs while the phone is idle; that is stated in the UI rather than promised away.
 */
object Scheduler {
    const val TAG = "avx-schedule"
    private const val K_ID = "id"; private const val K_KIND = "kind"; private const val K_OCC = "occ"; private const val K_ATT = "attempt"

    private fun workName(id: String) = "avx-schedule-$id"

    // ------------------------------------------------------------------ planning

    /** Makes the system's pending job (and alarm) for [s] match its state. Cancels both when nothing should run. */
    fun plan(ctx: Context, s: Schedule) {
        val app = ctx.applicationContext
        val at = if (s.isActive) (s.retryAt ?: s.nextRunAt) else null
        if (at == null) { cancel(app, s.id); return }
        val kind = if (s.retryAt != null) TriggerKind.RETRY else TriggerKind.DUE
        val occurrence = s.retryOccurrence ?: s.nextRunAt ?: at
        val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
        WorkManager.getInstance(app).enqueueUniqueWork(workName(s.id), ExistingWorkPolicy.REPLACE, request(s, kind, occurrence, delay, expedite = false))
        if (s.exact && canScheduleExact(app)) setAlarm(app, s, at, kind, occurrence) else cancelAlarm(app, s.id)
    }

    fun cancel(ctx: Context, id: String) {
        WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(workName(id))
        cancelAlarm(ctx.applicationContext, id)
    }

    /** What the alarm does when it rings: start the job now (replacing the waiting one). */
    fun fire(ctx: Context, id: String, kind: TriggerKind, occurrence: Long, attempt: Int) {
        val app = ctx.applicationContext
        ScheduleRepo.init(app)
        val s = ScheduleRepo.get(id) ?: return
        if (!s.isActive) return
        WorkManager.getInstance(app).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, request(s, kind, occurrence, 0, expedite = true, attempt = attempt))
    }

    /** Runs a schedule's flow right now, outside its plan ("Run now" and manual retry). */
    fun runNow(ctx: Context, id: String) {
        val app = ctx.applicationContext
        val req = OneTimeWorkRequest.Builder(ScheduleWorker::class.java)
            .setInputData(workDataOf(K_ID to id, K_KIND to TriggerKind.MANUAL.name, K_OCC to System.currentTimeMillis(), K_ATT to 0))
            .addTag(TAG).build()
        WorkManager.getInstance(app).enqueueUniqueWork("avx-schedule-manual-$id", ExistingWorkPolicy.KEEP, req)
    }

    /** Called at boot, on clock or time-zone change, after an update and when the app starts. Idempotent. */
    fun replanAll(ctx: Context) {
        val app = ctx.applicationContext
        ScheduleRepo.init(app)
        ScheduleRunner(AndroidSchedulePorts(app)).recover(ScheduleRepo.schedules.value.map { it.id })
    }

    private fun request(s: Schedule, kind: TriggerKind, occurrence: Long, delayMs: Long, expedite: Boolean, attempt: Int = s.attempt): OneTimeWorkRequest {
        val c = s.conditions
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(when (c.network) { NetworkNeed.NONE -> NetworkType.NOT_REQUIRED; NetworkNeed.ANY -> NetworkType.CONNECTED; NetworkNeed.UNMETERED -> NetworkType.UNMETERED })
            .setRequiresCharging(c.charging)
            .setRequiresDeviceIdle(c.deviceIdle)
            .setRequiresBatteryNotLow(c.minBattery > 0)   // coarse system check; the exact percentage is checked when the job runs
            .build()
        val b = OneTimeWorkRequest.Builder(ScheduleWorker::class.java)
            .setInputData(workDataOf(K_ID to s.id, K_KIND to kind.name, K_OCC to occurrence, K_ATT to attempt))
            .setConstraints(constraints).addTag(TAG)
        if (delayMs > 0) b.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        // Expedited jobs cannot carry charging/idle/battery constraints, and exist without a foreground notification only on Android 12+.
        if (expedite && delayMs == 0L && Build.VERSION.SDK_INT >= 31 && !c.charging && !c.deviceIdle && c.minBattery == 0)
            b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        return b.build()
    }

    // ------------------------------------------------------------------ management (what the screens call)

    private fun deviceZone() = java.util.TimeZone.getDefault().toZoneId()

    /** Saves a new or edited schedule: works out its next time, stores it and plans its job. Call after validating. */
    fun commit(ctx: Context, s: Schedule): Schedule {
        val app = ctx.applicationContext
        ScheduleRepo.init(app)
        val next = ScheduleCalculator.nextAfter(s, java.time.Instant.now(), deviceZone())?.toEpochMilli()
        val ready = s.copy(nextRunAt = next, retryAt = null, retryOccurrence = null, attempt = 0, waiting = null, completed = next == null)
        ScheduleRepo.save(ready)
        plan(app, ready)
        return ready
    }

    fun setEnabled(ctx: Context, id: String, on: Boolean) {
        val app = ctx.applicationContext
        ScheduleRepo.init(app)
        val cur = ScheduleRepo.get(id) ?: return
        if (!on) { plan(app, ScheduleRepo.update(id) { it.copy(enabled = false, waiting = null, retryAt = null, retryOccurrence = null, attempt = 0) } ?: return); return }
        // switching on starts clean: forget earlier failures and pauses, and count from now
        commit(app, cur.copy(enabled = true, pausedReason = null, consecutiveFailures = 0, completed = false))
    }

    /** Resumes a paused schedule from now. */
    fun resume(ctx: Context, id: String) = setEnabled(ctx, id, true)

    fun delete(ctx: Context, id: String) {
        cancel(ctx, id)
        ScheduleRepo.delete(id)
    }

    // ------------------------------------------------------------------ exact alarms

    fun canScheduleExact(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    /** Opens Android's "Alarms & reminders" screen for this app (only exists, and is only needed, on Android 12+). */
    fun exactAlarmSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 31)
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun alarmIntent(ctx: Context, id: String, kind: TriggerKind?, occurrence: Long, attempt: Int, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            ctx, id.hashCode(),
            Intent(ctx, ScheduleAlarmReceiver::class.java).putExtra(K_ID, id).putExtra(K_KIND, kind?.name ?: "DUE").putExtra(K_OCC, occurrence).putExtra(K_ATT, attempt),
            flags or PendingIntent.FLAG_IMMUTABLE
        )

    private fun setAlarm(ctx: Context, s: Schedule, at: Long, kind: TriggerKind, occurrence: Long) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = alarmIntent(ctx, s.id, kind, occurrence, s.attempt, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
            .onFailure { Core.log(Engine.AUTOMATION, "Exact alarm could not be set; using approximate timing", Severity.WARNING) }
    }

    private fun cancelAlarm(ctx: Context, id: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmIntent(ctx, id, null, 0, 0, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
    }

    // ------------------------------------------------------------------ the job

    class ScheduleWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
        override suspend fun doWork(): Result {
            val app = applicationContext
            Core.init(app); ScheduleRepo.init(app); AutomationEngine.start(app)
            val id = inputData.getString(K_ID) ?: return Result.success()
            val kind = runCatching { TriggerKind.valueOf(inputData.getString(K_KIND) ?: "DUE") }.getOrDefault(TriggerKind.DUE)
            val occurrence = inputData.getLong(K_OCC, System.currentTimeMillis())
            val attempt = inputData.getInt(K_ATT, 0)
            try {
                ScheduleRunner(AndroidSchedulePorts(app)).handle(id, kind, occurrence, attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never loop on an unexpected error: stop the schedule, say why, and let the person decide.
                Core.log(Engine.AUTOMATION, "Scheduler error: ${e.message}", Severity.ERROR)
                ScheduleRepo.update(id) { it.copy(pausedReason = "Stopped after an unexpected error: ${e.message}", nextRunAt = null, retryAt = null) }?.let { cancel(app, it.id) }
            }
            return Result.success()
        }
    }
}

package com.avoenix.app.backup

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.avoenix.app.core.Core
import java.util.concurrent.TimeUnit

/** Wakes up every few hours and makes a backup when one is due. Does nothing when automatic backups are off. */
class AutoBackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Core.init(applicationContext)
        val s = Core.store
        if (!s.autoBackupOn) return Result.success()
        if (!AutoBackupPlan.due(s.autoBackupLast, System.currentTimeMillis(), s.autoBackupHours)) return Result.success()
        BackupManager.runAutoBackup(applicationContext)
        return Result.success()   // a failure is shown in Settings; retrying every few minutes would not help
    }

    companion object {
        private const val NAME = "avoenix_auto_backup"

        /** Makes the background check match the setting. Safe to call as often as needed. */
        fun apply(ctx: Context) {
            val wm = WorkManager.getInstance(ctx.applicationContext)
            if (Core.store.autoBackupOn) {
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<AutoBackupWorker>(6, TimeUnit.HOURS).build())
            } else wm.cancelUniqueWork(NAME)
        }
    }
}

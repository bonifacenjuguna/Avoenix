package com.avoenix.app.schedule

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.avoenix.app.R
import com.avoenix.app.permissions.Permissions
import com.avoenix.app.ui.MainActivity

/** Notifications for scheduled runs: failures, pauses, missed runs and (if asked for) successes. Never anything else. */
object ScheduleNotifier {
    private const val CHANNEL = "avx_schedules"

    fun notify(ctx: Context, note: Note, s: Schedule, flowName: String, detail: String) {
        if (!Permissions.notifications(ctx)) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Scheduled flows", NotificationManager.IMPORTANCE_DEFAULT))
        val (title, text) = when (note) {
            Note.SUCCESS -> "“$flowName” ran" to detail
            Note.FAILURE -> "“$flowName” failed" to detail
            Note.MISSED -> "“$flowName” was missed" to detail
            Note.PAUSED -> "Schedule paused for “$flowName”" to (s.pausedReason ?: detail)
        }
        val open = PendingIntent.getActivity(
            ctx, s.id.hashCode(), Intent(ctx, MainActivity::class.java).putExtra("screen", "SCHEDULES").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_logo).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
            .setPriority(if (note == Note.SUCCESS) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT).build()
        runCatching { nm.notify(("avx-" + s.id).hashCode(), n) }
    }
}

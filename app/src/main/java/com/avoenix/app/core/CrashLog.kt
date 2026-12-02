package com.avoenix.app.core

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash (or the last error the overlay handled itself) on the device so it can be read
 * in Settings and copied, even when no debugger is attached. Nothing leaves the device.
 */
object CrashLog {
    private var installed = false
    private const val KEY = "last_crash"

    fun install(app: Context) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { write(app, "CRASH on thread ${thread.name}", e) }
            previous?.uncaughtException(thread, e)
        }
    }

    fun record(ctx: Context, where: String, e: Throwable) {
        runCatching { write(ctx.applicationContext, "Handled error in $where", e) }
    }

    fun last(ctx: Context): String? =
        ctx.applicationContext.getSharedPreferences("avoenix", Context.MODE_PRIVATE).getString(KEY, null)

    fun clear(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("avoenix", Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun write(app: Context, title: String, e: Throwable) {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val text = "$title\n$time\n\n" + Log.getStackTraceString(e).take(4500)
        app.getSharedPreferences("avoenix", Context.MODE_PRIVATE).edit().putString(KEY, text).commit()
        AppLog.crash(title, e)
    }
}

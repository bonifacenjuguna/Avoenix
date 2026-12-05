package com.avoenix.app.core

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A small on-device log that survives restarts, for bug reports. Nothing leaves the phone unless the person
 * shares the file themselves.
 *
 * - Every line passes through [LogRedactor] before it is written, so passwords, tokens, e-mail addresses and
 *   long opaque strings never reach the file. Callers must still never pass secrets in.
 * - Two files of at most [MAX_FILE_BYTES] each (current and previous), so the log can never grow without limit.
 * - Lines are also sent to Android's Logcat (already redacted), so `adb logcat -s <tag>` keeps working.
 * - Export adds a snapshot of this app's own Logcat (Android only ever shows an app its own entries), redacted line by line.
 */
object AppLog {
    private const val MAX_FILE_BYTES = 200_000L
    private const val DIR = "logs"
    private const val CURRENT = "avoenix.log"
    private const val PREVIOUS = "avoenix.1.log"
    private const val LOGCAT_LINES = 400

    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "avoenix-log").apply { isDaemon = true } }
    private const val PREF_KEY = "app_log_on"
    @Volatile private var app: Context? = null
    @Volatile private var on = true

    /** Developer switch. When off, nothing is written to the log file (Logcat still gets its usual lines). On by default. */
    var enabled: Boolean
        get() = on
        set(v) {
            if (v == on) return
            if (!v) i("AppLog", "Logging turned off")
            on = v
            app?.getSharedPreferences("avoenix", Context.MODE_PRIVATE)?.edit()?.putBoolean(PREF_KEY, v)?.apply()
            if (v) i("AppLog", "Logging turned on")
        }

    fun install(context: Context) {
        if (app != null) return
        app = context.applicationContext
        on = app!!.getSharedPreferences("avoenix", Context.MODE_PRIVATE).getBoolean(PREF_KEY, true)
        i("AppLog", "Session started: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }

    fun d(tag: String, msg: String) = add('D', tag, msg, null)
    fun i(tag: String, msg: String) = add('I', tag, msg, null)
    fun w(tag: String, msg: String, t: Throwable? = null) = add('W', tag, msg, t)
    fun e(tag: String, msg: String, t: Throwable? = null) = add('E', tag, msg, t)

    private fun add(level: Char, tag: String, msg: String, t: Throwable?) {
        val text = LogRedactor.redact(if (t == null) msg else "$msg | ${t.javaClass.simpleName}: ${t.message ?: ""}")
        when (level) {
            'D' -> Log.d(tag, text)
            'I' -> Log.i(tag, text)
            'W' -> Log.w(tag, text)
            else -> Log.e(tag, text)
        }
        val ctx = app ?: return
        if (!on) return
        val line = "${stamp()} $level/$tag: $text\n"
        runCatching { io.execute { runCatching { append(ctx, line) } } }
    }

    /** Crash path: written on the calling thread, because the process is about to die. */
    fun crash(title: String, t: Throwable) {
        val ctx = app ?: return
        if (!on) return
        val trace = Log.getStackTraceString(t).lines().take(40).joinToString("\n") { LogRedactor.redact(it) }
        runCatching { append(ctx, "${stamp()} E/Crash: ${LogRedactor.redact(title)}\n$trace\n") }
    }

    private fun append(ctx: Context, line: String) = synchronized(lock) {
        val dir = File(ctx.filesDir, DIR).apply { mkdirs() }
        val cur = File(dir, CURRENT)
        if (cur.length() + line.length > MAX_FILE_BYTES) {
            val prev = File(dir, PREVIOUS)
            prev.delete()
            cur.renameTo(prev)
        }
        File(dir, CURRENT).appendText(line)
    }

    /** Older entries first. */
    fun read(ctx: Context): String = synchronized(lock) {
        val dir = File(ctx.applicationContext.filesDir, DIR)
        listOf(PREVIOUS, CURRENT).joinToString("") { n -> File(dir, n).takeIf { it.exists() }?.readText().orEmpty() }
    }

    fun recent(ctx: Context, lines: Int = 150): String = read(ctx).lines().filter { it.isNotBlank() }.takeLast(lines).joinToString("\n")

    fun sizeBytes(ctx: Context): Long = synchronized(lock) {
        val dir = File(ctx.applicationContext.filesDir, DIR)
        listOf(PREVIOUS, CURRENT).sumOf { File(dir, it).takeIf { f -> f.exists() }?.length() ?: 0L }
    }

    fun clear(ctx: Context) = synchronized(lock) {
        File(ctx.applicationContext.filesDir, DIR).listFiles()?.forEach { it.delete() }
        Unit
    }

    /** This app's own Logcat entries, redacted. Best effort: some phones block it, and then this is simply empty. */
    private fun logcatSnapshot(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", LOGCAT_LINES.toString(), "--pid=${android.os.Process.myPid()}")
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines().joinToString("\n") { LogRedactor.redact(it) }
        p.destroy()
        out
    }.getOrDefault("")

    /** Writes a shareable text file into the app's share cache and returns the share-sheet intent. [header] is the diagnostics text. */
    fun shareIntent(ctx: Context, header: String): Intent {
        val app = ctx.applicationContext
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "avoenix-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val f = File(dir, name)
        val logcat = logcatSnapshot()
        f.writeText(buildString {
            appendLine(LogRedactor.redact(header).lines().joinToString("\n") { it })
            appendLine()
            appendLine("===== App log (passwords, tokens and e-mail addresses are removed) =====")
            appendLine(read(app).ifBlank { "(empty)" })
            appendLine()
            appendLine("===== Logcat snapshot of this app (last $LOGCAT_LINES lines, redacted) =====")
            appendLine(logcat.ifBlank { "(not available on this phone)" })
        })
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share log"
        )
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}

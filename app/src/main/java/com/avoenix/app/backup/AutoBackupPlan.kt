package com.avoenix.app.backup

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How often an automatic backup is made. */
enum class AutoBackupEvery(val label: String, val hours: Int) {
    DAILY("Every day", 24), WEEKLY("Every week", 168), MONTHLY("Every 30 days", 720);

    companion object { fun fromHours(h: Int): AutoBackupEvery = entries.firstOrNull { it.hours == h } ?: WEEKLY }
}

/** The scheduling and housekeeping rules of automatic backups. Pure Kotlin, unit-tested. */
object AutoBackupPlan {
    const val PREFIX = "avoenix-auto-"
    val KEEP_CHOICES = listOf(3, 5, 10)

    fun due(lastMs: Long, nowMs: Long, everyHours: Int): Boolean =
        lastMs <= 0L || nowMs < lastMs || nowMs - lastMs >= everyHours * 3_600_000L

    fun fileName(nowMs: Long): String = PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(nowMs)) + ".avx"

    fun isAutoName(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(".avx")

    /** The names to delete so only the newest [keep] automatic backups remain. Names carry their date, so sorting them sorts by age. */
    fun toDelete(names: List<String>, keep: Int): List<String> =
        names.filter { isAutoName(it) }.sortedDescending().drop(keep.coerceAtLeast(1))
}

package com.avoenix.app.notifrules

import android.content.Context
import com.avoenix.app.core.Core
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Where notification rules and their short history live (the app's own SharedPreferences, like flows).
 * The history never holds notification text. The "samples" buffer, which does hold text, is off by default, lives
 * only in memory, and is wiped when the Notification Engine is switched off or the app process ends.
 */
object NotifRepo {
    private const val MAX_RECORDS = 200
    private const val MAX_SAMPLES = 15
    private val lock = Any()
    private var loaded = false

    class Sample(val time: Long, val pkg: String, val label: String, val title: String?, val text: String?)

    private val _rules = MutableStateFlow<List<NotifRule>>(emptyList())
    val rules: StateFlow<List<NotifRule>> = _rules.asStateFlow()
    private val _records = MutableStateFlow<List<TriggerRecord>>(emptyList())
    val records: StateFlow<List<TriggerRecord>> = _records.asStateFlow()
    private val _samples = MutableStateFlow<List<Sample>>(emptyList())
    val samples: StateFlow<List<Sample>> = _samples.asStateFlow()

    fun init(ctx: Context) = synchronized(lock) {
        if (loaded) return@synchronized
        Core.init(ctx)
        _rules.value = parse(Core.store.notifRulesJson) { NotifRule.fromJson(it) }
        _records.value = parse(Core.store.notifRecordsJson) { TriggerRecord.fromJson(it) }
        loaded = true
    }

    private fun <T> parse(text: String, make: (org.json.JSONObject) -> T): List<T> = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { runCatching { make(a.getJSONObject(it)) }.getOrNull() }   // one damaged entry never hides the rest
    } catch (e: Exception) { emptyList() }

    fun get(id: String): NotifRule? = _rules.value.firstOrNull { it.id == id }

    fun save(r: NotifRule) = synchronized(lock) {
        val l = _rules.value
        _rules.value = if (l.any { it.id == r.id }) l.map { if (it.id == r.id) r else it } else l + r
        Core.store.notifRulesJson = JSONArray(_rules.value.map { it.toJson() }).toString()
    }

    fun delete(id: String) = synchronized(lock) {
        _rules.value = _rules.value.filterNot { it.id == id }
        Core.store.notifRulesJson = JSONArray(_rules.value.map { it.toJson() }).toString()
    }

    fun addRecord(r: TriggerRecord) = synchronized(lock) {
        _records.value = (listOf(r) + _records.value).take(MAX_RECORDS)
        Core.store.notifRecordsJson = JSONArray(_records.value.map { it.toJson() }).toString()
    }

    fun clearRecords() = synchronized(lock) { _records.value = emptyList(); Core.store.notifRecordsJson = "[]" }

    fun addSample(s: Sample) { if (Core.store.notifSamples) _samples.value = (listOf(s) + _samples.value).take(MAX_SAMPLES) }
    fun clearSamples() { _samples.value = emptyList() }
}

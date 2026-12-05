package com.avoenix.app.schedule

import android.content.Context
import com.avoenix.app.core.Core
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Where schedules and their history live. Same storage as flows (SharedPreferences JSON), so it survives restarts and reboots. */
object ScheduleRepo {
    private const val MAX_RUNS = 300
    private val lock = Any()
    private var loaded = false
    private val _schedules = MutableStateFlow<List<Schedule>>(emptyList())
    val schedules: StateFlow<List<Schedule>> = _schedules.asStateFlow()
    private val _runs = MutableStateFlow<List<ScheduleRun>>(emptyList())
    val runs: StateFlow<List<ScheduleRun>> = _runs.asStateFlow()

    fun init(ctx: Context) = synchronized(lock) {
        if (loaded) return@synchronized
        Core.init(ctx)
        _schedules.value = parse(Core.store.schedulesJson) { Schedule.fromJson(it) }
        _runs.value = parse(Core.store.scheduleRunsJson) { ScheduleRun.fromJson(it) }
        loaded = true
    }

    private fun <T> parse(text: String, make: (org.json.JSONObject) -> T): List<T> = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { runCatching { make(a.getJSONObject(it)) }.getOrNull() }   // one damaged entry never hides the rest
    } catch (e: Exception) { emptyList() }

    fun get(id: String): Schedule? = _schedules.value.firstOrNull { it.id == id }

    fun save(s: Schedule) = synchronized(lock) {
        val list = _schedules.value
        _schedules.value = if (list.any { it.id == s.id }) list.map { if (it.id == s.id) s else it } else list + s
        persistSchedules()
    }

    /** Read-modify-write under one lock, so the UI and a running job cannot overwrite each other. */
    fun update(id: String, change: (Schedule) -> Schedule): Schedule? = synchronized(lock) {
        val cur = get(id) ?: return@synchronized null
        val next = change(cur)
        save(next)
        next
    }

    fun delete(id: String) = synchronized(lock) {
        _schedules.value = _schedules.value.filterNot { it.id == id }
        _runs.value = _runs.value.filterNot { it.scheduleId == id }
        persistSchedules(); persistRuns()
    }

    fun addRun(r: ScheduleRun) = synchronized(lock) {
        _runs.value = (listOf(r) + _runs.value).take(MAX_RUNS)
        persistRuns()
    }

    fun clearRuns() = synchronized(lock) { _runs.value = emptyList(); persistRuns() }

    private fun persistSchedules() { Core.store.schedulesJson = JSONArray(_schedules.value.map { it.toJson() }).toString() }
    private fun persistRuns() { Core.store.scheduleRunsJson = JSONArray(_runs.value.map { it.toJson() }).toString() }
}

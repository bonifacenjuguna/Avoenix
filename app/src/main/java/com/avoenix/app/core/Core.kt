package com.avoenix.app.core

import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared application state + event channel. Engines never call each other directly;
 * they publish state here and exchange [CoreEvent]s, so each can be disabled independently.
 */
object Core {
    lateinit var store: Store
        private set

    /** Current app theme; the overlay and Compose UI both observe this. */
    val theme = MutableStateFlow(ThemeMode.SYSTEM)

    /** Whether the phone itself is in dark mode. Only matters for the "Device default" theme. */
    val systemDark = MutableStateFlow(false)
    fun updateSystemDark(context: Context) {
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        systemDark.value = night == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** A request for the permission sheet. Set by first run, by a revoked permission or by a feature that needs an engine. */
    data class PermissionPrompt(val title: String, val body: String, val engines: List<Engine>, val firstRun: Boolean = false)
    val permissionPrompt = MutableStateFlow<PermissionPrompt?>(null)

    /** The application context, kept so the home-screen widget and shortcuts can be refreshed when a flow is starred or removed. */
    @Volatile var appContext: Context? = null

    fun init(context: Context) {
        if (!::store.isInitialized) {
            appContext = context.applicationContext
            store = Store(context.applicationContext)
            updateSystemDark(context)
            theme.value = store.themeMode
            overlayLocked.value = store.overlayLocked
            _workflows.value = store.loadWorkflows()
            _runs.value = RunLog.parse(store.runHistoryJson)
            Haptics.start(context.applicationContext)
            AppLog.install(context.applicationContext)
            CrashLog.install(context.applicationContext)
        }
    }

    /** True while the overlay is visible but ignores every touch. */
    val overlayLocked = MutableStateFlow(false)
    fun setOverlayLocked(v: Boolean) { store.overlayLocked = v; overlayLocked.value = v }

    fun setTheme(mode: ThemeMode) { store.themeMode = mode; theme.value = mode }

    // ----- running states (what is actually active right now) -----
    val overlayRunning = MutableStateFlow(false)
    val observing = MutableStateFlow(false)
    val observationPaused = MutableStateFlow(false)
    val recording = MutableStateFlow(false)
    val recordingPaused = MutableStateFlow(false)
    val recordingSeconds = MutableStateFlow(0)
    val activeWorkflowId = MutableStateFlow<String?>(null)
    /** Node being executed right now and the result of nodes already run (1 ok, 2 failed, 3 skipped). */
    val activeNodeId = MutableStateFlow<String?>(null)
    val nodeStates = MutableStateFlow<Map<String, Int>>(emptyMap())
    val accessibilityConnected = MutableStateFlow(false)
    val projectionReady = MutableStateFlow(false)
    val foregroundPackage = MutableStateFlow("")

    // ----- data -----
    private val _workflows = MutableStateFlow<List<Workflow>>(emptyList())
    val workflows: StateFlow<List<Workflow>> = _workflows.asStateFlow()

    private val _activity = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activity: StateFlow<List<ActivityEntry>> = _activity.asStateFlow()

    private val _runs = MutableStateFlow<List<RunRecord>>(emptyList())
    val runs: StateFlow<List<RunRecord>> = _runs.asStateFlow()

    private val _observations = MutableStateFlow<List<Observation>>(emptyList())
    val observations: StateFlow<List<Observation>> = _observations.asStateFlow()

    private val _inspectorTree = MutableStateFlow<List<UiNode>>(emptyList())
    val inspectorTree: StateFlow<List<UiNode>> = _inspectorTree.asStateFlow()

    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

    fun emit(e: CoreEvent) { _events.tryEmit(e) }

    fun log(engine: Engine, msg: String, severity: Severity = Severity.INFO) {
        _activity.value = (listOf(ActivityEntry(System.currentTimeMillis(), engine, severity, msg)) + _activity.value).take(500)
    }

    fun addRun(r: RunRecord) {
        _runs.value = (listOf(r) + _runs.value).take(200)
        persistRuns()
    }

    /** The flow run history is kept (encrypted) so it survives a restart; only the newest [RunLog.KEEP] runs are saved. */
    private fun persistRuns() { runCatching { store.runHistoryJson = RunLog.toJson(_runs.value) } }

    fun addObservation(o: Observation) { _observations.value = (listOf(o) + _observations.value).take(300) }

    fun setInspectorTree(t: List<UiNode>) { _inspectorTree.value = t }

    fun clearObservations() { _observations.value = emptyList(); log(Engine.ACCESSIBILITY, "Stored observations cleared") }
    fun clearActivity() { _activity.value = emptyList() }
    fun clearRuns() { _runs.value = emptyList(); persistRuns() }

    fun pruneByRetention() {
        val cutoff = System.currentTimeMillis() - store.retentionDays * 86_400_000L
        _observations.value = _observations.value.filter { it.time >= cutoff }
    }

    // ----- workflows -----
    /** Re-reads flows from storage, after a restore changed them behind the app's back. */
    fun reloadWorkflows() { _workflows.value = store.loadWorkflows() }

    fun saveWorkflow(w: Workflow) {
        val list = _workflows.value.toMutableList()
        val i = list.indexOfFirst { it.id == w.id }
        val now = System.currentTimeMillis()
        val prev = if (i >= 0) list[i] else null
        // Dates: created is kept from the first save; modified moves only when something other than the on/off switch changed.
        // (a flow saved before dates existed keeps "unknown" instead of being given today's date)
        val created = if (prev != null) prev.createdAt else (w.createdAt.takeIf { it > 0 } ?: now)
        val onlySwitched = prev != null && prev.copy(enabled = w.enabled, favorite = w.favorite) == w.copy(createdAt = prev.createdAt, modifiedAt = prev.modifiedAt)
        val modified = if (onlySwitched) (prev?.modifiedAt?.takeIf { it > 0 } ?: 0L) else now
        val stamped = w.copy(createdAt = created, modifiedAt = modified)
        // Version history: when the content changes, the old content is kept so the change can be taken back.
        if (prev != null && FlowHistory.contentKey(prev) != FlowHistory.contentKey(stamped)) runCatching {
            store.flowHistoryJson = FlowHistory.toJson(FlowHistory.push(FlowHistory.parse(store.flowHistoryJson), prev.id, prev.toJson().toString(), now))
        }
        if (i >= 0) list[i] = stamped else list.add(stamped)
        _workflows.value = list
        store.saveWorkflows(list)
        if (prev == null || prev.favorite != stamped.favorite || prev.name != stamped.name) refreshShortcuts()
    }

    private fun refreshShortcuts() { appContext?.let { runCatching { com.avoenix.app.widget.FlowShortcuts.refresh(it) } } }

    /** The saved earlier versions of a flow, newest first. */
    fun versionsOf(id: String): List<FlowVersion> = FlowHistory.parse(store.flowHistoryJson)[id].orEmpty()

    /** Brings back an earlier version. The version being replaced becomes a version itself, so a restore can be undone too. */
    fun restoreVersion(id: String, v: FlowVersion): Boolean {
        val current = _workflows.value.firstOrNull { it.id == id } ?: return false
        val old = runCatching { org.json.JSONObject(v.json).toWorkflow() }.getOrNull() ?: return false
        saveWorkflow(old.copy(id = id, enabled = current.enabled, favorite = current.favorite, guarded = current.guarded, createdAt = current.createdAt))
        return true
    }

    /** "Flow 1", "Flow 2", ... the lowest number no other flow is using. */
    fun suggestFlowName(): String {
        val used = _workflows.value.map { it.name.trim().lowercase() }.toSet()
        var n = 1
        while ("flow $n" in used) n++
        return "Flow $n"
    }

    fun duplicateWorkflow(id: String): Workflow? {
        val src = _workflows.value.firstOrNull { it.id == id } ?: return null
        val copy = src.copy(id = java.util.UUID.randomUUID().toString(), name = src.name + " copy", enabled = false, createdAt = 0L, modifiedAt = 0L)
        saveWorkflow(copy)
        return copy
    }

    fun deleteWorkflow(id: String) {
        _workflows.value = _workflows.value.filterNot { it.id == id }
        store.saveWorkflows(_workflows.value)
        runCatching { store.flowHistoryJson = FlowHistory.toJson(FlowHistory.remove(FlowHistory.parse(store.flowHistoryJson), id)) }
        refreshShortcuts()
    }

    // ----- status derivation for the Permission Centre -----
    fun status(context: Context, e: Engine): EngineStatus = when (e) {
        Engine.OVERLAY -> when {
            !Settings.canDrawOverlays(context) -> EngineStatus.AUTH_REQUIRED
            store.engineEnabled(e) -> EngineStatus.ENABLED
            else -> EngineStatus.DISABLED
        }
        Engine.ACCESSIBILITY -> when {
            !isAccessibilityEnabled(context) -> EngineStatus.AUTH_REQUIRED
            store.engineEnabled(e) -> EngineStatus.ENABLED
            else -> EngineStatus.DISABLED
        }
        Engine.AUTOMATION -> when {
            !isAccessibilityEnabled(context) -> EngineStatus.AUTH_REQUIRED
            store.engineEnabled(e) -> EngineStatus.ENABLED
            else -> EngineStatus.DISABLED
        }
        Engine.CAPTURE -> if (store.engineEnabled(e)) EngineStatus.ENABLED else EngineStatus.DISABLED
        Engine.NOTIFICATION -> when {
            !com.avoenix.app.permissions.Permissions.notificationListener(context) -> EngineStatus.AUTH_REQUIRED
            store.engineEnabled(e) -> EngineStatus.ENABLED
            else -> EngineStatus.DISABLED
        }
    }

    /**
     * Whether the accessibility service is switched on. Phones store the service name in different forms (full class name,
     * or the short ".accessibility.Name" form), so each stored entry is turned into a component and compared properly.
     * A service that is already connected counts as on, whatever the setting string looks like.
     */
    fun isAccessibilityEnabled(context: Context): Boolean {
        if (accessibilityConnected.value) return true
        val me = android.content.ComponentName(context, com.avoenix.app.accessibility.AvoenixAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        if (!enabled.isNullOrBlank()) {
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                val item = splitter.next()
                if (android.content.ComponentName.unflattenFromString(item) == me) return true
                if (item.equals(me.flattenToString(), ignoreCase = true) || item.equals(me.flattenToShortString(), ignoreCase = true)) return true
            }
        }
        // Last check: ask the system which services are running.
        return runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
            am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
        }.getOrDefault(false)
    }
}

sealed class CoreEvent {
    data class AppChanged(val pkg: String) : CoreEvent()
    data class UiEvent(val pkg: String, val type: String, val texts: List<String>) : CoreEvent()
    data object EmergencyStop : CoreEvent()
    data object RequestScreenshot : CoreEvent()
    data class ScreenshotSaved(val path: String?) : CoreEvent()
    data object OverlayHideForCapture : CoreEvent()
    data object OverlayRestoreAfterCapture : CoreEvent()
    /** Emitted by the storage layer after MediaStore content was added or removed by Avoenix. */
    data object LibraryChanged : CoreEvent()
    data class RunWorkflow(val id: String) : CoreEvent()
    /** A trigger from the phone itself (charger, Wi-Fi, Bluetooth, a place). [detail] is the flow id for place triggers, empty otherwise. */
    data class SystemEvent(val type: TriggerType, val detail: String = "") : CoreEvent()
}

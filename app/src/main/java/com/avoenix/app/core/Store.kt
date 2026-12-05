package com.avoenix.app.core

import android.content.Context
import android.content.SharedPreferences
import com.avoenix.app.security.AutoLock
import com.avoenix.app.security.Vault
import org.json.JSONArray

enum class ThemeMode(val label: String) { SYSTEM("Device default"), DARK("Dark"), AMOLED("AMOLED Black"), LIGHT("Light") }

/** Which theme the overlay windows use. */
enum class OverlayThemeMode(val label: String) { FOLLOW("Follow app"), SYSTEM("Device default"), DARK("Dark"), AMOLED("AMOLED Black"), LIGHT("Light") }

enum class WindowMode { MINIMISED, COMPACT, EXPANDED }

/**
 * Where the orb starts: a corner or the middle of a side. [fx]/[fy] are fractions of the free screen area (0 = left/top,
 * 1 = right/bottom). Top and bottom put the orb mid-way along the edge, which a side-locked orb cannot do
 * ([needsFreeX]): it only moves up and down along a left or right edge.
 */
enum class OrbStart(val label: String, val fx: Float, val fy: Float, val needsFreeX: Boolean) {
    TOP_LEFT("Top left", 0f, 0f, false), TOP("Top", 0.5f, 0f, true), TOP_RIGHT("Top right", 1f, 0f, false),
    LEFT("Left", 0f, 0.5f, false), RIGHT("Right", 1f, 0.5f, false),
    BOTTOM_LEFT("Bottom left", 0f, 1f, false), BOTTOM("Bottom", 0.5f, 1f, true), BOTTOM_RIGHT("Bottom right", 1f, 1f, false);

    /** The nearest start a side-locked orb can honour. */
    fun forLockedSide(): OrbStart = when (this) { TOP -> TOP_RIGHT; BOTTOM -> BOTTOM_RIGHT; else -> this }
}

/** How fast the quick-action ring opens and folds back, in milliseconds. */
enum class FanSpeed(val label: String, val openMs: Long, val closeMs: Long) {
    INSTANT("Instant", 0, 0), FAST("Fast", 280, 200), NORMAL("Normal", 480, 260), SLOW("Slow", 760, 300)
}

/**
 * Local-only persistence for settings, workflows and privacy choices.
 * Media files themselves live in shared storage (MediaStore); this holds only metadata/settings.
 */
class Store(context: Context) {
    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("avoenix", Context.MODE_PRIVATE)

    init {
        Vault.init(context.applicationContext)
        if (encryptAtRest) migrateToEncrypted()
    }

    // ---- encryption at rest ----
    // Flows, schedules, notification rules and run history are kept encrypted with a key that lives in the Android Keystore
    // (see security/Vault.kt). Everything else here is a plain setting. Backups always see the readable text (rawValues / commitRaw).

    /** Whether the data above is written encrypted. On by default. Reading always copes with both forms. */
    var encryptAtRest: Boolean
        get() = p.getBoolean("vault_on", true)
        set(v) { p.edit().putBoolean("vault_on", v).commit(); rewriteSecureValues() }

    private fun secureGet(key: String, default: String): String {
        val raw = p.getString(key, null) ?: return default
        return Vault.decrypt(raw, key) ?: default
    }

    private fun securePut(key: String, value: String) {
        p.edit().putString(key, if (encryptAtRest) Vault.encrypt(value, key) else value).apply()
    }

    private fun migrateToEncrypted() {
        if (!Vault.available()) return
        val e = p.edit(); var any = false
        for (k in SECURE_KEYS) {
            val raw = p.getString(k, null) ?: continue
            if (!com.avoenix.app.security.VaultCodec.isEncrypted(raw)) { e.putString(k, Vault.encrypt(raw, k)); any = true }
        }
        if (any) e.apply()
    }

    /** Re-writes every protected value in the form the current choice asks for (encrypted or readable). */
    private fun rewriteSecureValues() {
        val e = p.edit()
        for (k in SECURE_KEYS) {
            val raw = p.getString(k, null) ?: continue
            val plain = Vault.decrypt(raw, k) ?: continue
            e.putString(k, if (encryptAtRest) Vault.encrypt(plain, k) else plain)
        }
        e.apply()
    }

    // ---- appearance ----
    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(p.getString("theme", ThemeMode.SYSTEM.name)!!) }.getOrDefault(ThemeMode.SYSTEM)
        set(v) = p.edit().putString("theme", v.name).apply()

    // ---- engine switches ----
    fun engineEnabled(e: Engine, default: Boolean = false) = p.getBoolean("engine_${e.name}", default)
    fun setEngineEnabled(e: Engine, v: Boolean) = p.edit().putBoolean("engine_${e.name}", v).apply()

    // ---- overlay: control window ----
    var overlayTheme: OverlayThemeMode
        get() = runCatching { OverlayThemeMode.valueOf(p.getString("ov_theme", OverlayThemeMode.FOLLOW.name)!!) }.getOrDefault(OverlayThemeMode.FOLLOW)
        set(v) = p.edit().putString("ov_theme", v.name).apply()
    var handleSizeDp: Int
        get() = p.getInt("ov_handle", 48); set(v) = p.edit().putInt("ov_handle", v).apply()
    var handleOpacity: Float
        get() = p.getFloat("ov_handle_a", 0.92f); set(v) = p.edit().putFloat("ov_handle_a", v).apply()
    var panelOpacity: Float
        get() = p.getFloat("ov_panel_a", 0.97f); set(v) = p.edit().putFloat("ov_panel_a", v).apply()
    var cornerRadiusDp: Int
        get() = p.getInt("ov_radius", 18); set(v) = p.edit().putInt("ov_radius", v).apply()
    var iconSizeDp: Int
        get() = p.getInt("ov_icon", 22); set(v) = p.edit().putInt("ov_icon", v).apply()
    var panelWidthDp: Int
        get() = p.getInt("ov_panel_w", 288); set(v) = p.edit().putInt("ov_panel_w", v).apply()
    var panelHeightDp: Int
        get() = p.getInt("ov_panel_h", 340); set(v) = p.edit().putInt("ov_panel_h", v).apply()
    var edgeSnap: Boolean
        get() = p.getBoolean("ov_snap", true); set(v) = p.edit().putBoolean("ov_snap", v).apply()
    /** The orb stays on a side edge and moves only up and down. The open window follows it. */
    var orbLocked: Boolean
        get() = p.getBoolean("ov_orb_lock", false); set(v) = p.edit().putBoolean("ov_orb_lock", v).apply()
    /** Developer option: the overlay writes what it is doing to the event log. */
    var overlayDebug: Boolean
        get() = p.getBoolean("ov_debug", false); set(v) = p.edit().putBoolean("ov_debug", v).apply()
    var windowMode: WindowMode
        get() = runCatching { WindowMode.valueOf(p.getString("ov_mode", WindowMode.MINIMISED.name)!!) }.getOrDefault(WindowMode.MINIMISED)
        set(v) = p.edit().putString("ov_mode", v.name).apply()
    var defaultWindowMode: WindowMode
        get() = runCatching { WindowMode.valueOf(p.getString("ov_default_mode", WindowMode.MINIMISED.name)!!) }.getOrDefault(WindowMode.MINIMISED)
        set(v) = p.edit().putString("ov_default_mode", v.name).apply()
    /** Position of the window as a fraction of the free area, so it survives rotation and size changes. */
    var anchorFx: Float
        get() = p.getFloat("ov_fx", 1f); set(v) = p.edit().putFloat("ov_fx", v).apply()
    var anchorFy: Float
        get() = p.getFloat("ov_fy", 0.4f); set(v) = p.edit().putFloat("ov_fy", v).apply()
    /** Where the orb starts. Picking one in the studio moves the orb there; it still remembers where it is dragged afterwards. */
    var orbStart: OrbStart
        get() = runCatching { OrbStart.valueOf(p.getString("ov_orb_start", OrbStart.RIGHT.name)!!) }.getOrDefault(OrbStart.RIGHT)
        set(v) = p.edit().putString("ov_orb_start", v.name).apply()
    /** When on, the orb goes back to [orbStart] every time the overlay starts instead of where it was left. */
    var orbAlwaysStartHere: Boolean
        get() = p.getBoolean("ov_orb_always", false); set(v) = p.edit().putBoolean("ov_orb_always", v).apply()
    fun applyOrbStart() { anchorFx = orbStart.fx; anchorFy = orbStart.fy }
    var fanSpeed: FanSpeed
        get() = runCatching { FanSpeed.valueOf(p.getString("ov_fan_speed", FanSpeed.FAST.name)!!) }.getOrDefault(FanSpeed.FAST)
        set(v) = p.edit().putString("ov_fan_speed", v.name).apply()
    /** Seconds before the open quick actions fold back into the orb; 0 keeps them open until you close them. */
    var fanAutoCloseSec: Int
        get() = p.getInt("ov_fan_auto", 8); set(v) = p.edit().putInt("ov_fan_auto", v).apply()
    /** Off by default: the orb is hidden while recording so it is not in the video. */
    var overlayWhileRecording: Boolean
        get() = p.getBoolean("ov_rec_show", false); set(v) = p.edit().putBoolean("ov_rec_show", v).apply()
    var recordOrbSizeDp: Int
        get() = p.getInt("ov_rec_size", 36); set(v) = p.edit().putInt("ov_rec_size", v).apply()
    var recordOrbOpacity: Float
        get() = p.getFloat("ov_rec_alpha", 0.5f); set(v) = p.edit().putFloat("ov_rec_alpha", v).apply()
    /** Remembered by the tiles themselves (Android tells a tile when it is added or removed). */
    fun tileAdded(name: String) = p.getBoolean("tile_$name", false)
    fun setTileAdded(name: String, v: Boolean) = p.edit().putBoolean("tile_$name", v).apply()
    var collapseAfterAction: Boolean
        get() = p.getBoolean("ov_collapse_after", true); set(v) = p.edit().putBoolean("ov_collapse_after", v).apply()
    var outsideTapMinimises: Boolean
        get() = p.getBoolean("ov_outside", true); set(v) = p.edit().putBoolean("ov_outside", v).apply()

    /** Restores every overlay appearance and window setting to its default. */
    fun resetOverlayAppearance() {
        val e = p.edit()
        listOf("ov_theme","ov_handle","ov_handle_a","ov_panel_a","ov_radius","ov_icon","ov_panel_w","ov_panel_h","ov_snap","ov_orb_lock",
            "ov_mode","ov_default_mode","ov_fx","ov_fy","ov_collapse_after","ov_outside","ov_auto_min","ov_orb_start","ov_orb_always","ov_fan_speed","ov_fan_auto","ov_rec_show","ov_rec_size","ov_rec_alpha","ov_tools2","ov_status","ov_status_a").forEach { e.remove(it) }
        e.apply()
    }

    /** Tools shown in the overlay, in order. */
    var overlayTools: List<String>
        get() = (p.getString("ov_tools2", null) ?: DEFAULT_TOOLS.joinToString(",")).split(",").filter { it in ALL_TOOLS }
        set(v) = p.edit().putString("ov_tools2", v.joinToString(",")).apply()

    /** Locked overlay is visible but ignores touches, so taps reach the app below. */
    var overlayLocked: Boolean
        get() = p.getBoolean("ov_locked", false); set(v) = p.edit().putBoolean("ov_locked", v).apply()

    // ---- overlay: status window ----
    var statusWindowEnabled: Boolean
        get() = p.getBoolean("ov_status", true); set(v) = p.edit().putBoolean("ov_status", v).apply()
    var statusOpacity: Float
        get() = p.getFloat("ov_status_a", 0.95f); set(v) = p.edit().putFloat("ov_status_a", v).apply()

    // ---- supported apps (package names) ----
    var selectedApps: Set<String>
        get() = p.getStringSet("apps", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("apps", v).apply()

    fun appCapabilities(pkg: String): Set<String> =
        p.getStringSet("appcap_$pkg", setOf("OBSERVE")) ?: setOf("OBSERVE")
    fun setAppCapabilities(pkg: String, caps: Set<String>) =
        p.edit().putStringSet("appcap_$pkg", caps).apply()

    // ---- data categories ----
    var categories: Set<DataCategory>
        get() = (p.getStringSet("cats", null) ?: setOf(DataCategory.TEXT.name, DataCategory.ROLES.name))
            .mapNotNull { runCatching { DataCategory.valueOf(it) }.getOrNull() }.toSet()
        set(v) = p.edit().putStringSet("cats", v.map { it.name }.toSet()).apply()

    var retentionDays: Int
        get() = p.getInt("retention", 7); set(v) = p.edit().putInt("retention", v).apply()

    // ---- capture ----
    var recordAudio: Boolean
        get() = p.getBoolean("rec_audio", true); set(v) = p.edit().putBoolean("rec_audio", v).apply()
    var recordFps: Int
        get() = p.getInt("rec_fps", 30); set(v) = p.edit().putInt("rec_fps", v).apply()
    var recordBitrateMbps: Int
        get() = p.getInt("rec_bitrate", 6); set(v) = p.edit().putInt("rec_bitrate", v).apply()
    var recordScalePercent: Int
        get() = p.getInt("rec_scale", 100); set(v) = p.edit().putInt("rec_scale", v).apply()
    var legacyMigrated: Boolean
        get() = p.getBoolean("legacy_migrated", false); set(v) = p.edit().putBoolean("legacy_migrated", v).apply()

    // ---- home search ----
    var recentSearches: List<String>
        get() = (p.getString("recent_search", "") ?: "").split('\u001F').filter { it.isNotBlank() }
        set(v) = p.edit().putString("recent_search", v.take(6).joinToString("\u001F")).apply()
    fun addRecentSearch(q: String) {
        val t = q.trim(); if (t.length < 2) return
        recentSearches = listOf(t) + recentSearches.filterNot { it.equals(t, true) }
    }

    // ---- library view prefs ----
    var librarySort: String
        get() = p.getString("lib_sort", "DATE") ?: "DATE"; set(v) = p.edit().putString("lib_sort", v).apply()
    var libraryAscending: Boolean
        get() = p.getBoolean("lib_asc", false); set(v) = p.edit().putBoolean("lib_asc", v).apply()
    var libraryGrid: Boolean
        get() = p.getBoolean("lib_grid", true); set(v) = p.edit().putBoolean("lib_grid", v).apply()

    // ---- workflows ----
    fun loadWorkflows(): List<Workflow> = runCatching {
        val arr = JSONArray(secureGet("workflows", "[]"))
        (0 until arr.length()).map { arr.getJSONObject(it).toWorkflow() }
    }.getOrDefault(emptyList())

    fun saveWorkflows(list: List<Workflow>) =
        securePut("workflows", JSONArray(list.map { it.toJson() }).toString())

    // ---- backup support: raw access, used only by the backup engine ----
    fun rawValues(): Map<String, Any?> {
        val m = HashMap<String, Any?>(p.all)
        for (k in SECURE_KEYS) (m[k] as? String)?.let { m[k] = Vault.decrypt(it, k) ?: "[]" }
        return m
    }

    /** Applies removals and writes in one commit, so a restore is all-or-nothing. */
    fun commitRaw(set: Map<String, Any>, remove: Set<String>): Boolean {
        val e = p.edit()
        remove.forEach { e.remove(it) }
        set.forEach { (k, v) ->
            when (v) {
                is String -> e.putString(k, if (k in SECURE_KEYS && encryptAtRest) Vault.encrypt(v, k) else v)
                is Int -> e.putInt(k, v)
                is Float -> e.putFloat(k, v)
                is Boolean -> e.putBoolean(k, v)
                is Collection<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
            }
        }
        return e.commit()
    }

    // ---- scheduler ----
    var schedulesJson: String
        get() = secureGet("schedules", "[]"); set(v) = securePut("schedules", v)
    var scheduleRunsJson: String
        get() = secureGet("schedule_runs", "[]"); set(v) = securePut("schedule_runs", v)

    // ---- notification rules (rules and a short trigger history; never notification text) ----
    var notifRulesJson: String
        get() = secureGet("notif_rules", "[]"); set(v) = securePut("notif_rules", v)
    var notifRecordsJson: String
        get() = secureGet("notif_records", "[]"); set(v) = securePut("notif_records", v)
    /** Off by default. When on, the last few notifications from approved apps are kept in memory (never saved) to help write rules. */
    var notifSamples: Boolean
        get() = p.getBoolean("notif_samples", false); set(v) = p.edit().putBoolean("notif_samples", v).apply()

    // ---- smart analysis (AAI): findings the person chose to hide, by stable key. Local only, not part of backups. ----
    var aaiIgnored: Set<String>
        get() = p.getStringSet("aai_ignored", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("aai_ignored", v).apply()

    // ---- flow editor ----
    var flowTipSeen: Boolean
        get() = p.getBoolean("flow_tip_seen", false); set(v) = p.edit().putBoolean("flow_tip_seen", v).apply()
    /** 0 = Steps list, 1 = Canvas. */
    var flowEditorView: Int
        get() = p.getInt("flow_editor_view", 0); set(v) = p.edit().putInt("flow_editor_view", v).apply()


    // ---- app lock (v0.0.3). None of these are part of a backup. ----
    var appLockEnabled: Boolean
        get() = p.getBoolean("lock_on", false); set(v) = p.edit().putBoolean("lock_on", v).apply()
    var autoLockSeconds: Int
        get() = AutoLock.fromSeconds(p.getInt("lock_delay", 30)).seconds; set(v) = p.edit().putInt("lock_delay", v).apply()
    /** Hide Avoenix in the Recents list and block screenshots of it. */
    var secureWindow: Boolean
        get() = p.getBoolean("lock_secure", true); set(v) = p.edit().putBoolean("lock_secure", v).apply()
    /** Ask again before the overlay, Quick Settings tiles, widgets and shortcuts start a capture or a flow. */
    var guardEntryPoints: Boolean
        get() = p.getBoolean("lock_entry", true); set(v) = p.edit().putBoolean("lock_entry", v).apply()
    var lockFailures: Int
        get() = p.getInt("lock_fail", 0); set(v) = p.edit().putInt("lock_fail", v).apply()
    /** Wall-clock time until which unlocking is paused after too many wrong attempts. */
    var lockedUntil: Long
        get() = p.getLong("lock_until", 0L); set(v) = p.edit().putLong("lock_until", v).apply()
    /** Which sensitive actions ask again (names in security/StepUp.kt). */
    fun stepUpOn(action: String): Boolean = p.getBoolean("su_$action", true)
    fun setStepUp(action: String, v: Boolean) = p.edit().putBoolean("su_$action", v).apply()
    /** The backup password, encrypted with a key that needs a fingerprint to open. "iv:ciphertext" in Base64. */
    var savedBackupPassword: String?
        get() = p.getString("bk_pw_bio", null)
        set(v) = p.edit().apply { if (v == null) remove("bk_pw_bio") else putString("bk_pw_bio", v) }.apply()
    /** Fingerprints of signers of shared flow files that the person chose to trust. */
    var trustedSigners: Set<String>
        get() = p.getStringSet("trusted_signers", emptySet()) ?: emptySet(); set(v) = p.edit().putStringSet("trusted_signers", v).apply()

    // ---- haptics ----
    var hapticsOn: Boolean
        get() = p.getBoolean("haptics_on", true); set(v) = p.edit().putBoolean("haptics_on", v).apply()
    /** 1 light, 2 medium, 3 strong. */
    var hapticsLevel: Int
        get() = p.getInt("haptics_level", 2).coerceIn(1, 3); set(v) = p.edit().putInt("haptics_level", v.coerceIn(1, 3)).apply()

    // ---- emergency stop gestures ----
    var stopOnShake: Boolean
        get() = p.getBoolean("stop_shake", true); set(v) = p.edit().putBoolean("stop_shake", v).apply()
    var stopOnVolumeKeys: Boolean
        get() = p.getBoolean("stop_volume", true); set(v) = p.edit().putBoolean("stop_volume", v).apply()

    // ---- flow history and run history (kept encrypted) ----
    var flowHistoryJson: String
        get() = secureGet("flow_history", "{}"); set(v) = securePut("flow_history", v)
    var runHistoryJson: String
        get() = secureGet("run_history", "[]"); set(v) = securePut("run_history", v)

    // ---- automatic backups ----
    var autoBackupOn: Boolean
        get() = p.getBoolean("ab_on", false); set(v) = p.edit().putBoolean("ab_on", v).apply()
    var autoBackupHours: Int
        get() = p.getInt("ab_hours", 168); set(v) = p.edit().putInt("ab_hours", v).apply()
    var autoBackupKeep: Int
        get() = p.getInt("ab_keep", 5).coerceIn(1, 20); set(v) = p.edit().putInt("ab_keep", v.coerceIn(1, 20)).apply()
    /** The folder the person chose for a second copy (any folder, including a cloud drive's), as a persisted document-tree address. */
    var autoBackupFolder: String?
        get() = p.getString("ab_folder", null)
        set(v) = p.edit().apply { if (v == null) remove("ab_folder") else putString("ab_folder", v) }.apply()
    /** The password for automatic backups, encrypted with the device-bound key (no fingerprint needed, because it must work in the background). */
    var autoBackupPassword: String?
        get() = p.getString("ab_pw", null)
        set(v) = p.edit().apply { if (v == null) remove("ab_pw") else putString("ab_pw", v) }.apply()
    var autoBackupLast: Long
        get() = p.getLong("ab_last", 0L); set(v) = p.edit().putLong("ab_last", v).apply()
    var autoBackupLastResult: String
        get() = p.getString("ab_last_result", "") ?: ""; set(v) = p.edit().putString("ab_last_result", v.take(200)).apply()

    // ---- updates (only ever checked when the person asks) ----
    var updateLastChecked: Long
        get() = p.getLong("upd_checked", 0L); set(v) = p.edit().putLong("upd_checked", v).apply()

    // ---- tour and tips ----
    var tourDone: Boolean
        get() = p.getBoolean("tour_done", false); set(v) = p.edit().putBoolean("tour_done", v).apply()

    // ---- first run and permission alerts ----
    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false); set(v) = p.edit().putBoolean("onboarding_done", v).apply()
    /** Engines whose missing permission the user was already told about, so the prompt does not repeat. */
    var alertedEngines: Set<String>
        get() = p.getStringSet("alerted_engines", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("alerted_engines", v).apply()

    fun disclosureSeen(e: Engine) = p.getBoolean("disc_${e.name}", false)
    fun markDisclosure(e: Engine) = p.edit().putBoolean("disc_${e.name}", true).apply()

    companion object {
        /** Settings whose value is kept encrypted at rest. */
        val SECURE_KEYS = listOf("workflows", "schedules", "schedule_runs", "notif_rules", "notif_records", "flow_history", "run_history")

        val ALL_TOOLS = listOf("screenshot", "record", "observe", "inspector", "flows", "app", "close", "lock")
        /** Lock stays off by default so adding "close" does not make the ring any bigger. Both can be switched on in Overlay Studio. */
        val DEFAULT_TOOLS = ALL_TOOLS - "lock"
    }
}

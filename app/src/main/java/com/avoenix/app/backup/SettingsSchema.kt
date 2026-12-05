package com.avoenix.app.backup

import org.json.JSONArray
import org.json.JSONObject

enum class SType(val tag: String) { BOOL("b"), INT("i"), FLOAT("f"), STRING("s"), STRINGSET("ss") }

class SettingSpec(
    val key: String, val type: SType, val category: BackupCategory, val label: String,
    val min: Double? = null, val max: Double? = null, val allowed: Set<String>? = null
)

/**
 * The only settings a backup may carry, with the type and range each one must have. A restore accepts nothing
 * outside this list, so a crafted file cannot write arbitrary keys into the app's storage.
 * Keys and ranges mirror Store.kt and the sliders in Overlay Studio.
 */
object SettingsSchema {
    const val APPCAP_PREFIX = "appcap_"
    val CAPABILITIES = setOf("OBSERVE", "INTERACT", "CAPTURE", "NOTIFICATIONS")
    private val TOOLS = setOf("screenshot", "record", "observe", "inspector", "flows", "app", "lock")
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val TOKEN = Regex("^[A-Z_]{1,16}$")
    private val THEMES = setOf("SYSTEM", "DARK", "AMOLED", "LIGHT")
    private val OVERLAY_THEMES = setOf("FOLLOW", "SYSTEM", "DARK", "AMOLED", "LIGHT")
    private val WINDOW_MODES = setOf("MINIMISED", "COMPACT", "EXPANDED")
    private val DATA_CATEGORIES = setOf("TEXT", "DESCRIPTIONS", "ROLES", "HIERARCHY", "PROPERTIES", "TIMESTAMPS")

    private val O = BackupCategory.OVERLAY
    private val C = BackupCategory.CAPTURE
    private val P = BackupCategory.PREFERENCES
    private val A = BackupCategory.APPS

    val specs: List<SettingSpec> = listOf(
        SettingSpec("ov_theme", SType.STRING, O, "Overlay theme", allowed = OVERLAY_THEMES),
        SettingSpec("ov_handle", SType.INT, O, "Orb size", 24.0, 96.0),
        SettingSpec("ov_handle_a", SType.FLOAT, O, "Orb opacity", 0.2, 1.0),
        SettingSpec("ov_panel_a", SType.FLOAT, O, "Window opacity", 0.2, 1.0),
        SettingSpec("ov_radius", SType.INT, O, "Corner radius", 0.0, 40.0),
        SettingSpec("ov_icon", SType.INT, O, "Icon size", 12.0, 40.0),
        SettingSpec("ov_panel_w", SType.INT, O, "Window width", 200.0, 700.0),
        SettingSpec("ov_panel_h", SType.INT, O, "Window height", 200.0, 1000.0),
        SettingSpec("ov_snap", SType.BOOL, O, "Snap to screen edge"),
        SettingSpec("ov_orb_lock", SType.BOOL, O, "Lock orb to a side"),
        SettingSpec("ov_default_mode", SType.STRING, O, "Orb opens as", allowed = WINDOW_MODES),
        SettingSpec("ov_fx", SType.FLOAT, O, "Position across", 0.0, 1.0),
        SettingSpec("ov_fy", SType.FLOAT, O, "Position down", 0.0, 1.0),
        SettingSpec("ov_collapse_after", SType.BOOL, O, "Close after an action"),
        SettingSpec("ov_outside", SType.BOOL, O, "Outside tap minimises"),
        SettingSpec("ov_tools2", SType.STRING, O, "Quick actions"),
        SettingSpec("ov_status", SType.BOOL, O, "Status pill"),
        SettingSpec("ov_status_a", SType.FLOAT, O, "Status pill opacity", 0.2, 1.0),

        SettingSpec("rec_audio", SType.BOOL, C, "Record microphone"),
        SettingSpec("rec_fps", SType.INT, C, "Frame rate", 5.0, 120.0),
        SettingSpec("rec_bitrate", SType.INT, C, "Bitrate", 1.0, 100.0),
        SettingSpec("rec_scale", SType.INT, C, "Recording size", 10.0, 200.0),

        SettingSpec("theme", SType.STRING, P, "Theme", allowed = THEMES),
        SettingSpec("cats", SType.STRINGSET, P, "Data that may be collected", allowed = DATA_CATEGORIES),
        SettingSpec("retention", SType.INT, P, "Keep observations for", 1.0, 365.0),
        SettingSpec("flow_editor_view", SType.INT, P, "Flow editor view", 0.0, 1.0),
        SettingSpec("lib_sort", SType.STRING, P, "Library sort"),
        SettingSpec("lib_asc", SType.BOOL, P, "Library sort direction"),
        SettingSpec("lib_grid", SType.BOOL, P, "Library grid view"),

        SettingSpec("apps", SType.STRINGSET, A, "Supported apps")
    )

    private val byKey = specs.associateBy { it.key }

    fun isKnown(key: String) = key in byKey || appCapPackage(key) != null
    fun spec(key: String): SettingSpec? = byKey[key]

    private fun appCapPackage(key: String): String? =
        if (key.startsWith(APPCAP_PREFIX)) key.removePrefix(APPCAP_PREFIX).takeIf { PACKAGE.matches(it) && it.length <= 200 } else null

    fun categoryOf(key: String): BackupCategory? = byKey[key]?.category ?: if (appCapPackage(key) != null) A else null

    fun label(key: String): String = byKey[key]?.label ?: appCapPackage(key)?.let { "Permissions of $it" } ?: key

    /** The value in its canonical form, or null when it is not acceptable for that key. */
    fun normalise(key: String, raw: Any?): Any? {
        val cap = appCapPackage(key)
        if (cap != null) {
            val set = (raw as? Collection<*>)?.filterIsInstance<String>() ?: return null
            if (set.size > 8) return null
            return if (set.all { it in CAPABILITIES }) set.toSet() else null
        }
        val s = byKey[key] ?: return null
        return when (s.type) {
            SType.BOOL -> raw as? Boolean
            SType.INT -> {
                val n = raw as? Number ?: return null
                val d = n.toDouble()
                if (d != Math.rint(d) || d.isNaN()) return null
                if (s.min != null && d < s.min) return null
                if (s.max != null && d > s.max) return null
                n.toInt()
            }
            SType.FLOAT -> {
                val n = raw as? Number ?: return null
                val d = n.toDouble()
                if (d.isNaN() || d.isInfinite()) return null
                if (s.min != null && d < s.min) return null
                if (s.max != null && d > s.max) return null
                n.toFloat()
            }
            SType.STRING -> {
                val t = raw as? String ?: return null
                when {
                    t.length > 256 -> null
                    s.allowed != null -> t.takeIf { it in s.allowed }
                    key == "ov_tools2" -> t.takeIf { v -> v.isEmpty() || v.split(",").all { it in TOOLS } }
                    key == "lib_sort" -> t.takeIf { TOKEN.matches(it) }
                    else -> t
                }
            }
            SType.STRINGSET -> {
                val set = (raw as? Collection<*>)?.filterIsInstance<String>() ?: return null
                if (set.size > 1000) return null
                when {
                    key == "apps" -> set.takeIf { l -> l.all { PACKAGE.matches(it) && it.length <= 200 } }?.toSet()
                    s.allowed != null -> set.takeIf { l -> l.all { it in s.allowed } }?.toSet()
                    else -> set.toSet()
                }
            }
        }
    }

    // ------------------------------------------------------------ JSON form

    fun toJson(values: Map<String, Any>): String {
        val o = JSONObject()
        values.toSortedMap().forEach { (k, v) ->
            val e = JSONObject()
            when (v) {
                is Boolean -> e.put("t", "b").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is String -> e.put("t", "s").put("v", v)
                is Set<*> -> e.put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> return@forEach
            }
            o.put(k, e)
        }
        return JSONObject().put("version", 1).put("values", o).toString()
    }

    class Parsed(val values: Map<String, Any>, val warnings: List<String>)

    /** Reads settings from JSON, keeping only known keys whose values pass [normalise]. */
    fun fromJson(text: String): Parsed {
        val root = JSONObject(text)
        val vals = root.getJSONObject("values")
        val out = LinkedHashMap<String, Any>()
        var unknown = 0
        val warnings = ArrayList<String>()
        val keys = vals.keys().asSequence().toList()
        for (k in keys) {
            if (!isKnown(k)) { unknown++; continue }
            val e = vals.optJSONObject(k) ?: run { warnings += "${label(k)} was unreadable and was left out"; null } ?: continue
            val raw: Any? = when (e.optString("t")) {
                "b" -> if (e.has("v")) e.get("v") else null
                "i", "f" -> e.opt("v")
                "s" -> e.opt("v")
                "ss" -> e.optJSONArray("v")?.let { a -> (0 until a.length()).map { a.opt(it) } }
                else -> null
            }
            val n = normalise(k, raw)
            if (n == null) warnings += "${label(k)} had a value that is not allowed and was left out" else out[k] = n
        }
        if (unknown > 0) warnings += "$unknown setting${if (unknown == 1) "" else "s"} from a newer version ${if (unknown == 1) "was" else "were"} ignored"
        return Parsed(out, warnings)
    }
}

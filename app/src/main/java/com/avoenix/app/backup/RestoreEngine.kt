package com.avoenix.app.backup

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** The few things the engine needs from the app's storage. The Android implementation wraps SharedPreferences. */
interface PrefsPort {
    fun all(): Map<String, Any?>
    /** Writes and removes in ONE atomic step. Returns false when nothing could be written. */
    fun commit(set: Map<String, Any>, remove: Set<String>): Boolean
}

/** Builds backup content from a snapshot of the app's stored values. Used for backups and for recovery points. */
object BackupBuilder {
    fun fromPrefs(all: Map<String, Any?>, categories: Set<BackupCategory>, flowIds: Set<String>? = null): BackupContent {
        val flows = ArrayList<String>()
        if (BackupCategory.FLOWS in categories) {
            val arr = runCatching { JSONArray(all["workflows"] as? String ?: "[]") }.getOrDefault(JSONArray())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (flowIds == null || o.optString("id") in flowIds) flows += o.toString()
            }
        }
        val settings = LinkedHashMap<String, Any>()
        for ((k, v) in all) {
            val c = SettingsSchema.categoryOf(k) ?: continue
            if (c !in categories) continue
            SettingsSchema.normalise(k, v)?.let { settings[k] = it }
        }
        val kind = if (categories == setOf(BackupCategory.FLOWS)) BackupKind.FLOWS else BackupKind.FULL
        return BackupContent(kind, flows, settings)
    }
}

enum class FlowStatus { NEW, IDENTICAL, CONFLICT, INVALID }
enum class FlowAction { SKIP, IMPORT, REPLACE, COPY }
enum class AppsMode { SKIP, MERGE, REPLACE }

class FlowItem(val parsed: ParsedFlow, val status: FlowStatus, val detail: String, val existingName: String?)
class SettingChange(val key: String, val label: String, val category: BackupCategory, val current: String?, val incoming: String, val changed: Boolean)

class RestorePlan(
    val parsed: ParsedBackup,
    val flows: List<FlowItem>,
    val changes: List<SettingChange>,
    val appsToAdd: List<String>,
    val appsOnlyHere: List<String>
)

class RestoreOptions(
    val flowActions: Map<String, FlowAction>,
    val settingCategories: Set<BackupCategory>,
    val appsMode: AppsMode,
    val keepEnabled: Boolean
)

class RestoreReport(
    val success: Boolean, val message: String,
    val imported: Int = 0, val replaced: Int = 0, val copied: Int = 0, val skipped: Int = 0,
    val failed: List<String> = emptyList(), val settingsApplied: Int = 0, val appsAdded: Int = 0,
    val recoveryPoint: String? = null, val warnings: List<String> = emptyList()
)

/**
 * Plans and applies a restore without ever overwriting anything silently.
 *
 * Safety rules, in order:
 *  1. A recovery point of the current data is written first; if that fails the restore stops, nothing changed.
 *  2. Every incoming flow is validated before anything is written.
 *  3. All changes are applied in a single atomic commit, so the app is never half-restored.
 *  4. The result is read back and compared; on any mismatch or error the previous values are put back.
 */
class RestoreEngine(
    private val prefs: PrefsPort,
    /** Returns null when the flow JSON can be loaded by the app, otherwise a reason. */
    private val validateFlow: (JSONObject) -> String?,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    // ------------------------------------------------------------------ preview

    fun plan(parsed: ParsedBackup): RestorePlan {
        val now = prefs.all()
        val existing = existingFlows(now) ?: emptyList()
        val byId = existing.associateBy { it.optString("id") }
        val names = existing.map { it.optString("name").lowercase() }.toSet()

        val items = parsed.flows.map { f ->
            val bad = runCatching { validateFlow(JSONObject(f.json)) }.getOrElse { "it is not readable" }
            val cur = byId[f.id]
            when {
                bad != null -> FlowItem(f, FlowStatus.INVALID, "Cannot be imported: $bad", null)
                cur == null -> FlowItem(f, FlowStatus.NEW, if (f.name.lowercase() in names) "Another flow already has this name" else "New", null)
                same(cur, JSONObject(f.json)) -> FlowItem(f, FlowStatus.IDENTICAL, "Already here and identical", cur.optString("name"))
                else -> FlowItem(f, FlowStatus.CONFLICT, "A flow with this ID already exists and is different", cur.optString("name"))
            }
        }

        val changes = ArrayList<SettingChange>()
        for ((k, v) in parsed.settings.toSortedMap()) {
            val cat = SettingsSchema.categoryOf(k) ?: continue
            if (cat == BackupCategory.APPS) continue
            val cur = now[k]?.let { SettingsSchema.normalise(k, it) }
            changes += SettingChange(k, SettingsSchema.label(k), cat, cur?.let { show(it) }, show(v), cur != v)
        }
        val localApps = (now["apps"] as? Collection<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
        val incomingApps = (parsed.settings["apps"] as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
        return RestorePlan(parsed, items, changes, (incomingApps - localApps).sorted(), (localApps - incomingApps).sorted())
    }

    /** Safe defaults: new flows import, identical ones are skipped, conflicts are skipped until the user chooses. */
    fun defaults(plan: RestorePlan): RestoreOptions {
        val actions = plan.flows.mapNotNull { f ->
            when (f.status) {
                FlowStatus.NEW -> f.parsed.id to FlowAction.IMPORT
                FlowStatus.IDENTICAL, FlowStatus.CONFLICT -> f.parsed.id to FlowAction.SKIP
                FlowStatus.INVALID -> null
            }
        }.toMap()
        val cats = plan.changes.filter { it.changed }.map { it.category }.toSet()
        val hasApps = plan.parsed.settings.keys.any { SettingsSchema.categoryOf(it) == BackupCategory.APPS }
        return RestoreOptions(actions, cats, if (hasApps && plan.appsToAdd.isNotEmpty()) AppsMode.MERGE else AppsMode.SKIP, keepEnabled = false)
    }

    // ------------------------------------------------------------------ apply

    fun apply(
        plan: RestorePlan, opts: RestoreOptions,
        writeRecovery: (Map<String, Any?>) -> String,
        progress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> }
    ): RestoreReport {
        val before = HashMap(prefs.all())
        val total = 5
        progress(0, total, "Saving a recovery point")
        val recovery = try { writeRecovery(before) } catch (e: Exception) {
            return RestoreReport(false, "A recovery point could not be saved, so nothing was changed.")
        }

        val set = LinkedHashMap<String, Any>()
        val remove = LinkedHashSet<String>()
        val failed = ArrayList<String>()
        var imported = 0; var replaced = 0; var copied = 0; var skipped = 0
        var settingsApplied = 0; var appsAdded = 0

        progress(1, total, "Checking what will change")
        // ---- flows
        if (plan.flows.any { opts.flowActions[it.parsed.id].let { a -> a != null && a != FlowAction.SKIP } }) {
            val list = existingFlows(before)
                ?: return RestoreReport(false, "Your existing flows could not be read, so the restore was stopped to protect them. Nothing was changed.", recoveryPoint = recovery)
            val out = list.toMutableList()
            for (item in plan.flows) {
                val action = opts.flowActions[item.parsed.id] ?: continue
                if (action == FlowAction.SKIP) { skipped++; continue }
                if (item.status == FlowStatus.INVALID) { failed += "${item.parsed.name}: ${item.detail}"; continue }
                val o = JSONObject(item.parsed.json)
                if (!opts.keepEnabled) o.put("enabled", false)
                when (action) {
                    FlowAction.IMPORT -> if (out.any { it.optString("id") == item.parsed.id }) { failed += "${item.parsed.name}: it already exists; choose Replace or Import as copy" } else { out += o; imported++ }
                    FlowAction.REPLACE -> {
                        val i = out.indexOfFirst { it.optString("id") == item.parsed.id }
                        if (i >= 0) { out[i] = o; replaced++ } else { out += o; imported++ }
                    }
                    FlowAction.COPY -> {
                        o.put("id", newId())
                        o.put("name", uniqueName(item.parsed.name + " (imported)", out))
                        out += o; copied++
                    }
                    FlowAction.SKIP -> {}
                }
            }
            set["workflows"] = JSONArray(out).toString()
        } else skipped += plan.flows.size

        // ---- settings (replace per category)
        for (cat in opts.settingCategories) {
            if (cat == BackupCategory.FLOWS || cat == BackupCategory.APPS) continue
            val incoming = plan.parsed.settings.filterKeys { SettingsSchema.categoryOf(it) == cat }
            if (incoming.isEmpty()) continue
            incoming.forEach { (k, v) -> set[k] = v; settingsApplied++ }
            before.keys.filter { SettingsSchema.categoryOf(it) == cat && it !in incoming }.forEach { remove += it }   // absent in backup = default
        }

        // ---- supported apps
        if (opts.appsMode != AppsMode.SKIP) {
            val inApps = (plan.parsed.settings["apps"] as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            val localApps = (before["apps"] as? Collection<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            val caps = plan.parsed.settings.filterKeys { it.startsWith(SettingsSchema.APPCAP_PREFIX) }
            if (opts.appsMode == AppsMode.MERGE) {
                val add = inApps - localApps
                if (add.isNotEmpty()) {
                    set["apps"] = localApps + add; appsAdded = add.size
                    add.forEach { p -> caps[SettingsSchema.APPCAP_PREFIX + p]?.let { set[SettingsSchema.APPCAP_PREFIX + p] = it } }
                }
            } else {
                set["apps"] = inApps; appsAdded = (inApps - localApps).size
                caps.forEach { (k, v) -> set[k] = v }
                before.keys.filter { it.startsWith(SettingsSchema.APPCAP_PREFIX) && it !in caps }.forEach { remove += it }
            }
        }

        if (set.isEmpty() && remove.isEmpty()) {
            return RestoreReport(failed.isEmpty(), if (failed.isEmpty()) "Nothing needed to change." else "Nothing could be imported.", skipped = skipped, failed = failed, recoveryPoint = recovery, warnings = plan.parsed.warnings)
        }

        progress(2, total, "Applying changes")
        val ok = try { prefs.commit(set, remove) } catch (e: Exception) { false }
        if (!ok) {
            rollback(before, set.keys + remove)
            return RestoreReport(false, "The changes could not be saved. Your data is unchanged.", recoveryPoint = recovery)
        }

        progress(3, total, "Verifying")
        val after = prefs.all()
        val bad = set.entries.firstOrNull { (k, v) -> !sameValue(after[k], v) }?.key ?: remove.firstOrNull { it in after }
        if (bad != null) {
            rollback(before, set.keys + remove)
            return RestoreReport(false, "The restored data did not read back correctly, so it was rolled back. Your data is unchanged.", recoveryPoint = recovery)
        }
        progress(total, total, "Done")
        val parts = ArrayList<String>()
        if (imported + replaced + copied > 0) parts += "${imported + replaced + copied} flow${if (imported + replaced + copied == 1) "" else "s"}"
        if (settingsApplied > 0) parts += "$settingsApplied setting${if (settingsApplied == 1) "" else "s"}"
        if (appsAdded > 0) parts += "$appsAdded supported app${if (appsAdded == 1) "" else "s"}"
        val msg = (if (parts.isEmpty()) "Done." else "Restored " + parts.joinToString(", ") + ".") + if (failed.isNotEmpty()) " ${failed.size} item${if (failed.size == 1) "" else "s"} could not be imported." else ""
        return RestoreReport(true, msg, imported, replaced, copied, skipped, failed, settingsApplied, appsAdded, recovery, plan.parsed.warnings)
    }

    // ------------------------------------------------------------------ helpers

    private fun rollback(before: Map<String, Any?>, touched: Set<String>) {
        val restore = LinkedHashMap<String, Any>(); val drop = LinkedHashSet<String>()
        touched.forEach { k -> val v = before[k]; if (v == null) drop += k else restore[k] = v }
        // best effort: a failure here leaves the recovery point as the way back
        runCatching { prefs.commit(restore, drop) }
    }

    /** The stored flows, or null when the stored text is damaged (we must not overwrite what we cannot read). */
    private fun existingFlows(all: Map<String, Any?>): List<JSONObject>? {
        val raw = all["workflows"] as? String ?: return emptyList()
        return try { val a = JSONArray(raw); (0 until a.length()).map { a.getJSONObject(it) } } catch (e: Exception) { null }
    }

    /** Two flows are the same when everything except the on/off switch matches, whatever order the keys are in. */
    private fun same(a: JSONObject, b: JSONObject): Boolean {
        fun strip(o: JSONObject) = JSONObject(o.toString()).also { it.remove("enabled"); it.remove("created"); it.remove("modified") }
        return canon(strip(a)) == canon(strip(b))
    }

    private fun canon(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canon(v.get(k)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.get(it)) }
        is String -> JSONObject.quote(v)
        else -> v.toString()
    }

    private fun uniqueName(base: String, list: List<JSONObject>): String {
        val taken = list.map { it.optString("name").lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var i = 2
        while ("$base $i".lowercase() in taken) i++
        return "$base $i"
    }

    private fun sameValue(a: Any?, b: Any): Boolean = when {
        a is Collection<*> && b is Collection<*> -> a.toSet() == b.toSet()
        else -> a == b
    }

    private fun show(v: Any): String = when (v) {
        is Boolean -> if (v) "On" else "Off"
        is Float -> if (v == Math.rint(v.toDouble()).toFloat()) v.toInt().toString() else "%.2f".format(v)
        is Set<*> -> if (v.isEmpty()) "none" else v.joinToString(", ")
        else -> v.toString()
    }
}

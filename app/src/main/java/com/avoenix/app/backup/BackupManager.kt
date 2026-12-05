package com.avoenix.app.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.avoenix.app.core.*
import com.avoenix.app.core.toWorkflow
import com.avoenix.app.overlay.OverlayService
import com.avoenix.app.ui.appVersionName
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryEntry(val time: Long, val name: String, val kind: BackupKind, val flows: Int, val settings: Int, val isPasswordProtected: Boolean, val size: Long, val how: String)

class RecoveryPoint(val file: File, val time: Long, val size: Long)

class CreatedBackup(val bytes: ByteArray, val name: String, val flows: Int, val settings: Int, val categories: Set<BackupCategory>, val isPasswordProtected: Boolean)

/**
 * The Android side of Backup & Restore: files, sharing, history and recovery points.
 * The rules themselves live in AvxCodec and RestoreEngine, which contain no Android code and are unit-tested.
 */
object BackupManager {
    const val MIME = "application/octet-stream"
    private const val KEEP_RECOVERY = 5
    private const val KEEP_HISTORY = 30

    private fun stamp(now: Long) = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(now))

    fun fileName(kind: BackupKind, now: Long = System.currentTimeMillis()) =
        (if (kind == BackupKind.FLOWS) "avoenix-flows-" else "avoenix-backup-") + stamp(now) + ".avx"

    private fun port(store: Store) = object : PrefsPort {
        override fun all() = store.rawValues()
        override fun commit(set: Map<String, Any>, remove: Set<String>) = store.commitRaw(set, remove)
    }

    fun engine(): RestoreEngine = RestoreEngine(port(Core.store), validateFlow = { o ->
        try { o.toWorkflow(); null } catch (e: Exception) { "it uses a format this version cannot read" }
    })

    // ------------------------------------------------------------------ create

    /**
     * Builds a backup of the chosen categories and checks it by reading it back before it is handed over.
     * [flowIds] limits the flows (null = all). A blank [password] means no protection.
     */
    fun create(ctx: Context, categories: Set<BackupCategory>, flowIds: Set<String>?, password: CharArray?, now: Long = System.currentTimeMillis(), signer: AvxCodec.Signer? = null): CreatedBackup {
        val content = BackupBuilder.fromPrefs(Core.store.rawValues(), categories, flowIds)
        if (content.flows.isEmpty() && content.settings.isEmpty()) throw BackupException(BackupException.Code.INVALID, "There is nothing to back up in the selected categories.")
        val plain = AvxCodec.build(content, appVersionName(ctx), now, signer)
        val protectedFile = password != null && password.isNotEmpty()
        val bytes = if (protectedFile) AvxCrypto.encrypt(plain, password!!) else plain
        // verify: what we are about to hand over must open again and match
        val check = load(bytes, password)
        if (check.flows.size != content.flows.size || check.settings.size != content.settings.size)
            throw BackupException(BackupException.Code.CORRUPTED, "The backup could not be verified, so it was not saved.")
        return CreatedBackup(bytes, fileName(content.kind, now), content.flows.size, content.settings.size, check.manifest.categories, protectedFile)
    }

    /**
     * One flow as a signed .avx for sharing. The signature (made with a key that lives only on this phone) lets the person who opens it
     * see that the file was not changed after it left you. [signerName] is optional and goes into the file, so leave it empty to stay anonymous.
     */
    fun createFlowShare(ctx: Context, flowId: String, signerName: String, now: Long = System.currentTimeMillis()): CreatedBackup {
        val c = create(ctx, setOf(BackupCategory.FLOWS), setOf(flowId), null, now, FlowSigner.signer(signerName))
        val flowName = Core.workflows.value.firstOrNull { it.id == flowId }?.name.orEmpty()
        val slug = flowName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifBlank { "flow" }
        return CreatedBackup(c.bytes, "avoenix-flow-$slug-${stamp(now)}.avx", c.flows, c.settings, c.categories, c.isPasswordProtected)
    }

    // ------------------------------------------------------------------ automatic backups

    class AutoResult(val ok: Boolean, val message: String)

    /**
     * Makes one automatic backup: the full set, protected with the saved password when there is one, kept in the app's own storage
     * (the newest few) and, if the person chose a folder, copied there too. A copy outside the app is only made when it is password-protected.
     * Checked by reading it back, like every backup. Never throws; the outcome is returned and remembered for the settings screen.
     */
    fun runAutoBackup(ctx: Context, now: Long = System.currentTimeMillis()): AutoResult {
        Core.init(ctx)
        val s = Core.store
        return try {
            val pw = s.autoBackupPassword?.let { com.avoenix.app.security.Vault.decrypt(it, "ab_pw") }?.toCharArray()
            val folder = s.autoBackupFolder
            if (folder != null && (pw == null || pw.isEmpty())) throw BackupException(BackupException.Code.INVALID, "Set a password to save a copy outside the app.")
            val made = create(ctx, BackupCategory.entries.toSet(), null, pw, now)
            val name = AutoBackupPlan.fileName(now)
            val dir = File(ctx.filesDir, "auto").apply { mkdirs() }
            File(dir, name).writeBytes(made.bytes)
            AutoBackupPlan.toDelete(dir.list()?.toList().orEmpty(), s.autoBackupKeep).forEach { File(dir, it).delete() }
            var msg = "Saved $name" + if (made.isPasswordProtected) " (password-protected)" else ""
            if (folder != null) { copyToTree(ctx, Uri.parse(folder), name, made.bytes, s.autoBackupKeep); msg += " and a copy in your folder" }
            s.autoBackupLast = now; s.autoBackupLastResult = msg
            record(ctx, CreatedBackup(made.bytes, name, made.flows, made.settings, made.categories, made.isPasswordProtected), "Automatic")
            AutoResult(true, msg)
        } catch (e: Exception) {
            val m = e.message ?: "unknown problem"
            s.autoBackupLastResult = "Failed: $m"
            Core.log(Engine.AUTOMATION, "Automatic backup failed: $m", Severity.WARNING)
            AutoResult(false, m)
        }
    }

    /** Names and ids of the automatic backups kept inside the app, newest first. */
    fun autoBackups(ctx: Context): List<File> =
        File(ctx.filesDir, "auto").listFiles { f -> AutoBackupPlan.isAutoName(f.name) }?.sortedByDescending { it.name } ?: emptyList()

    private fun copyToTree(ctx: Context, tree: Uri, name: String, bytes: ByteArray, keep: Int) {
        val r = ctx.contentResolver
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
        val doc = DocumentsContract.createDocument(r, parent, MIME, name) ?: throw java.io.IOException("Could not create the file in that folder.")
        (r.openOutputStream(doc, "w") ?: throw java.io.IOException("Could not write to that folder.")).use { it.write(bytes); it.flush() }
        if (!readFrom(ctx, doc).contentEquals(bytes)) throw BackupException(BackupException.Code.CORRUPTED, "The copy in your folder did not read back correctly.")
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val found = ArrayList<Pair<String, String>>()
        r.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) found += c.getString(0) to c.getString(1)
        }
        val doomed = AutoBackupPlan.toDelete(found.map { it.second }, keep).toSet()
        found.filter { it.second in doomed }.forEach { runCatching { DocumentsContract.deleteDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, it.first)) } }
    }

    // ------------------------------------------------------------------ open

    /** Decrypts when needed, then runs every check in [AvxCodec.read]. */
    fun load(bytes: ByteArray, password: CharArray?): ParsedBackup {
        val plain = if (AvxCrypto.isEncrypted(bytes)) AvxCrypto.decrypt(bytes, password ?: CharArray(0)) else bytes
        return AvxCodec.read(plain)
    }

    fun isProtected(bytes: ByteArray) = AvxCrypto.isEncrypted(bytes)

    /** Reads a file the user picked, refusing anything larger than a backup can be. */
    fun readFrom(ctx: Context, uri: Uri): ByteArray {
        val ins = ctx.contentResolver.openInputStream(uri) ?: throw BackupException(BackupException.Code.NOT_A_BACKUP, "That file could not be opened.")
        ins.use {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                total += n
                if (total > AvxCodec.MAX_FILE_BYTES) throw BackupException(BackupException.Code.TOO_LARGE, "This file is too large to be an Avoenix backup.")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /** Writes to a location chosen with the system file picker, then reads it back to confirm it is intact. */
    fun writeTo(ctx: Context, uri: Uri, created: CreatedBackup, password: CharArray?) {
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw BackupException(BackupException.Code.INVALID, "That location could not be written to.")
        out.use { it.write(created.bytes); it.flush() }
        val back = readFrom(ctx, uri)
        if (!back.contentEquals(created.bytes)) throw BackupException(BackupException.Code.CORRUPTED, "The saved file did not read back correctly. Try another location.")
        record(ctx, created, "Saved to a file")
    }

    /** Opens the system share sheet with a temporary copy of the backup. */
    fun share(ctx: Context, created: CreatedBackup): Intent {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, created.name)
        f.writeBytes(created.bytes)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        record(ctx, created, "Shared")
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(MIME).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share backup"
        )
    }

    // ------------------------------------------------------------------ history (metadata only, never the data)

    private fun historyFile(ctx: Context) = File(ctx.filesDir, "backups/history.json")

    private fun record(ctx: Context, c: CreatedBackup, how: String) {
        runCatching {
            val f = historyFile(ctx); f.parentFile?.mkdirs()
            val arr = history(ctx).take(KEEP_HISTORY - 1)
            val all = JSONArray()
            all.put(JSONObject().put("t", System.currentTimeMillis()).put("n", c.name).put("k", if (c.flows > 0 && c.settings == 0) "FLOWS" else "FULL")
                .put("f", c.flows).put("s", c.settings).put("p", c.isPasswordProtected).put("z", c.bytes.size).put("h", how))
            arr.forEach { e -> all.put(JSONObject().put("t", e.time).put("n", e.name).put("k", e.kind.name).put("f", e.flows).put("s", e.settings).put("p", e.isPasswordProtected).put("z", e.size).put("h", e.how)) }
            f.writeText(all.toString())
        }
    }

    fun history(ctx: Context): List<HistoryEntry> = runCatching {
        val a = JSONArray(historyFile(ctx).takeIf { it.exists() }?.readText() ?: "[]")
        (0 until a.length()).map { val o = a.getJSONObject(it)
            HistoryEntry(o.getLong("t"), o.getString("n"), runCatching { BackupKind.valueOf(o.getString("k")) }.getOrDefault(BackupKind.FULL),
                o.optInt("f"), o.optInt("s"), o.optBoolean("p"), o.optLong("z"), o.optString("h")) }
    }.getOrDefault(emptyList())

    fun clearHistory(ctx: Context) { historyFile(ctx).delete() }

    // ------------------------------------------------------------------ recovery points

    private fun recoveryDir(ctx: Context) = File(ctx.filesDir, "recovery")

    /** Everything the app holds, written before a restore changes anything. Returns its file name. */
    fun writeRecovery(ctx: Context, snapshot: Map<String, Any?>): String {
        val now = System.currentTimeMillis()
        val content = BackupBuilder.fromPrefs(snapshot, BackupCategory.entries.toSet())
        val bytes = AvxCodec.build(content, appVersionName(ctx), now)
        AvxCodec.read(bytes)                                   // it must open again, or it is no recovery point
        val dir = recoveryDir(ctx).apply { mkdirs() }
        val name = "recovery-${stamp(now)}-${now % 100000}.avx"
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(File(dir, name))) throw java.io.IOException("could not finalise the recovery point")
        dir.listFiles { f -> f.name.endsWith(".avx") }?.sortedByDescending { it.lastModified() }?.drop(KEEP_RECOVERY)?.forEach { it.delete() }
        return name
    }

    fun recoveryPoints(ctx: Context): List<RecoveryPoint> =
        recoveryDir(ctx).listFiles { f -> f.name.endsWith(".avx") }?.sortedByDescending { it.lastModified() }?.map { RecoveryPoint(it, it.lastModified(), it.length()) } ?: emptyList()

    fun deleteRecovery(p: RecoveryPoint) { p.file.delete() }

    // ------------------------------------------------------------------ after a restore

    /** Brings the running app in line with the restored values. */
    fun refreshRuntime(ctx: Context) {
        Core.reloadWorkflows()
        Core.theme.value = Core.store.themeMode
        if (Core.overlayRunning.value) runCatching { OverlayService.refresh(ctx) }
        Core.log(Engine.AUTOMATION, "Backup restored", Severity.INFO)
    }
}

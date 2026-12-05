package com.avoenix.app.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The .avx package: a ZIP holding manifest.json, one JSON file per flow and one settings file.
 * See docs/BACKUP_FORMAT.md for the schema. This object is plain JVM code with no Android classes,
 * so every rule here can be unit-tested.
 *
 * Reading never writes anything to disk: entries are read into memory with hard size limits, so a hostile
 * archive cannot escape a directory (there is no directory) or exhaust storage.
 */
object AvxCodec {
    const val FORMAT = "avoenix-backup"
    const val FORMAT_VERSION = 1
    const val MAX_FILE_BYTES = 32L * 1024 * 1024         // the whole .avx file
    const val MAX_ENTRY_BYTES = 8L * 1024 * 1024         // one file inside it
    const val MAX_TOTAL_BYTES = 32L * 1024 * 1024        // everything once unpacked
    const val MAX_ENTRIES = 2000
    const val MAX_FLOWS = 1000

    private val ENTRY_NAME = Regex("^(manifest\\.json|settings/settings\\.json|workflows/[0-9]{3,5}\\.json|signature\\.json)$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // ------------------------------------------------------------------ writing

    /** Signs a manifest (see [FlowSignature]); the signature goes in its own entry and is not listed in the manifest. */
    fun interface Signer { fun sign(manifest: ByteArray): ByteArray }

    fun build(content: BackupContent, appVersion: String, now: Long, signer: Signer? = null): ByteArray {
        val files = LinkedHashMap<String, ByteArray>()
        content.flows.forEachIndexed { i, json -> files["workflows/%03d.json".format(i + 1)] = json.toByteArray(Charsets.UTF_8) }
        if (content.settings.isNotEmpty()) files["settings/settings.json"] = SettingsSchema.toJson(content.settings).toByteArray(Charsets.UTF_8)

        val categories = LinkedHashSet<BackupCategory>()
        if (content.flows.isNotEmpty()) categories += BackupCategory.FLOWS
        content.settings.keys.mapNotNull { SettingsSchema.categoryOf(it) }.forEach { categories += it }

        val fileInfo = JSONObject()
        files.forEach { (name, data) -> fileInfo.put(name, JSONObject().put("size", data.size).put("sha256", sha256(data))) }
        val manifest = JSONObject()
            .put("format", FORMAT).put("formatVersion", FORMAT_VERSION)
            .put("app", JSONObject().put("name", "Avoenix").put("version", appVersion))
            .put("createdAt", now)
            .put("createdAtIso", java.time.Instant.ofEpochMilli(now).toString())
            .put("kind", content.kind.name)
            .put("categories", JSONArray(categories.map { it.name }))
            .put("counts", JSONObject().put("workflows", content.flows.size).put("settings", content.settings.size))
            .put("files", fileInfo)

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name).apply { time = now })
                zip.write(data); zip.closeEntry()
            }
            val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
            put("manifest.json", manifestBytes)
            files.forEach { (n, d) -> put(n, d) }
            if (signer != null) put(FlowSignature.ENTRY, signer.sign(manifestBytes))
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ reading

    /** Reads, checks and parses a plain (not password-protected) package. Throws [BackupException] on any problem. */
    fun read(bytes: ByteArray): ParsedBackup {
        if (bytes.size > MAX_FILE_BYTES) throw BackupException(BackupException.Code.TOO_LARGE, "This file is too large to be an Avoenix backup.")
        if (AvxCrypto.isEncrypted(bytes)) throw BackupException(BackupException.Code.NEEDS_PASSWORD, "This backup is protected with a password.")
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte() || bytes[2].toInt() != 3 || bytes[3].toInt() != 4)
            throw BackupException(BackupException.Code.NOT_A_BACKUP, "This is not an Avoenix backup file.")

        val entries = unpack(bytes)
        val manifestBytes = entries["manifest.json"]
            ?: throw BackupException(BackupException.Code.NOT_A_BACKUP, "This is not an Avoenix backup: it has no manifest.")
        val manifest = parseManifest(manifestBytes)

        // every listed file must exist and match its size and checksum; nothing unlisted may be present
        for ((name, info) in manifest.files) {
            val data = entries[name] ?: throw BackupException(BackupException.Code.CORRUPTED, "The backup is damaged: $name is missing.")
            if (data.size.toLong() != info.size || sha256(data) != info.sha256)
                throw BackupException(BackupException.Code.CORRUPTED, "The backup is damaged: $name does not match its checksum.")
        }
        entries.keys.filter { it != "manifest.json" && it != FlowSignature.ENTRY && it !in manifest.files }.firstOrNull()?.let {
            throw BackupException(BackupException.Code.CORRUPTED, "The backup contains a file that is not listed in its manifest: $it.")
        }

        val flows = ArrayList<ParsedFlow>()
        for (name in manifest.files.keys.filter { it.startsWith("workflows/") }.sorted()) {
            val text = String(entries.getValue(name), Charsets.UTF_8)
            val o = try { JSONObject(text) } catch (e: Exception) { throw BackupException(BackupException.Code.INVALID, "$name is not valid.") }
            val id = o.optString("id").trim(); val title = o.optString("name").trim()
            if (id.isEmpty() || id.length > 120 || title.isEmpty() || !o.has("steps") || !o.has("branches"))
                throw BackupException(BackupException.Code.INVALID, "$name is not a valid flow.")
            flows += ParsedFlow(id, title.take(120), text)
        }
        if (flows.size != manifest.workflowCount)
            throw BackupException(BackupException.Code.CORRUPTED, "The backup is damaged: its flow count does not match.")
        if (flows.map { it.id }.toSet().size != flows.size)
            throw BackupException(BackupException.Code.INVALID, "The backup contains the same flow more than once.")

        var settings: Map<String, Any> = emptyMap()
        var warnings: List<String> = emptyList()
        entries["settings/settings.json"]?.let {
            val p = try { SettingsSchema.fromJson(String(it, Charsets.UTF_8)) } catch (e: Exception) { throw BackupException(BackupException.Code.INVALID, "The settings in this backup are not valid.") }
            settings = p.values; warnings = p.warnings
        }
        val signature = entries[FlowSignature.ENTRY]?.let { FlowSignature.verify(it, manifestBytes) }
        return ParsedBackup(manifest, flows, settings, warnings, signature)
    }

    /** Streams the ZIP with hard limits. Names are checked against a fixed list of shapes before anything is kept. */
    private fun unpack(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (entry.isDirectory) { zip.closeEntry(); entry = zip.nextEntry; continue }
                    if (out.size >= MAX_ENTRIES) throw BackupException(BackupException.Code.UNSAFE, "The backup contains too many files.")
                    if (name.contains("..") || name.contains('\\') || name.startsWith("/") || !ENTRY_NAME.matches(name))
                        throw BackupException(BackupException.Code.UNSAFE, "The backup contains a file name that is not allowed.")
                    if (name in out) throw BackupException(BackupException.Code.UNSAFE, "The backup contains the same file twice.")
                    val buf = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var size = 0L
                    while (true) {
                        val n = zip.read(chunk)
                        if (n < 0) break
                        size += n; total += n
                        if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES)
                            throw BackupException(BackupException.Code.TOO_LARGE, "The backup expands to more data than Avoenix accepts.")
                        buf.write(chunk, 0, n)
                    }
                    out[name] = buf.toByteArray()
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (e: BackupException) { throw e }
        catch (e: Exception) { throw BackupException(BackupException.Code.CORRUPTED, "The file is damaged and could not be read.") }
        return out
    }

    private fun parseManifest(bytes: ByteArray): Manifest {
        val o = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (e: Exception) { throw BackupException(BackupException.Code.NOT_A_BACKUP, "The manifest of this file is not readable.") }
        if (o.optString("format") != FORMAT) throw BackupException(BackupException.Code.NOT_A_BACKUP, "This is not an Avoenix backup file.")
        val version = o.optInt("formatVersion", -1)
        if (version < 1) throw BackupException(BackupException.Code.INVALID, "The backup has no valid version.")
        if (version > FORMAT_VERSION)
            throw BackupException(BackupException.Code.UNSUPPORTED_VERSION, "This backup was made by a newer version of Avoenix. Update the app to restore it.")
        val created = o.optLong("createdAt", -1L)
        if (created < 0) throw BackupException(BackupException.Code.INVALID, "The backup has no valid creation time.")
        val kind = runCatching { BackupKind.valueOf(o.optString("kind", "FULL")) }.getOrDefault(BackupKind.FULL)
        val cats = o.optJSONArray("categories")?.let { a -> (0 until a.length()).mapNotNull { runCatching { BackupCategory.valueOf(a.getString(it)) }.getOrNull() }.toSet() } ?: emptySet()
        val counts = o.optJSONObject("counts")
        val filesObj = o.optJSONObject("files") ?: throw BackupException(BackupException.Code.INVALID, "The backup has no file list.")
        val files = LinkedHashMap<String, FileInfo>()
        for (name in filesObj.keys().asSequence().toList()) {
            if (!ENTRY_NAME.matches(name) || name == "manifest.json" || name == FlowSignature.ENTRY) throw BackupException(BackupException.Code.UNSAFE, "The backup lists a file name that is not allowed.")
            val f = filesObj.optJSONObject(name) ?: throw BackupException(BackupException.Code.INVALID, "The backup has a malformed file list.")
            val size = f.optLong("size", -1L); val hash = f.optString("sha256")
            if (size < 0 || size > MAX_ENTRY_BYTES || !HEX64.matches(hash)) throw BackupException(BackupException.Code.INVALID, "The backup has a malformed file list.")
            files[name] = FileInfo(size, hash)
        }
        if (files.size > MAX_ENTRIES || files.keys.count { it.startsWith("workflows/") } > MAX_FLOWS) throw BackupException(BackupException.Code.UNSAFE, "The backup contains too many files.")
        return Manifest(
            version, o.optJSONObject("app")?.optString("version").orEmpty(), created, kind, cats,
            counts?.optInt("workflows", 0) ?: files.keys.count { it.startsWith("workflows/") },
            counts?.optInt("settings", 0) ?: 0, files
        )
    }
}

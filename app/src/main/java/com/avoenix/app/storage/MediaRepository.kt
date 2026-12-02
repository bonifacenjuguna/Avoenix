package com.avoenix.app.storage

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import com.avoenix.app.core.Core
import com.avoenix.app.core.CoreEvent
import com.avoenix.app.core.Engine
import com.avoenix.app.core.Severity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MediaKind { SCREENSHOT, RECORDING }

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val kind: MediaKind,
    val mime: String,
    val sizeBytes: Long,
    val dateMs: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    /** Absolute path when the provider exposes it, otherwise the relative media folder. */
    val location: String
) {
    val isVideo get() = kind == MediaKind.RECORDING
}

sealed interface OpResult {
    data object Done : OpResult
    /** Android needs the user to approve changing files this app does not own. */
    data class NeedsConsent(val sender: IntentSender) : OpResult
    data class Failed(val message: String) : OpResult
}

/** Handle for a recording that is being written straight into shared storage. */
class RecordingTarget(val uri: Uri?, val pfd: ParcelFileDescriptor?, val file: File?, val name: String) {
    val displayPath: String get() = file?.absolutePath ?: "Movies/${MediaRepository.APP_DIR}/$name"
}

/**
 * All shared-storage access goes through here (MediaStore). Files are written to
 * Pictures/Avoenix and Movies/Avoenix, so they show up in the gallery and file managers and
 * survive uninstall. The library is always read back from MediaStore, never from a private list.
 */
class MediaRepository(context: Context) {
    private val ctx = context.applicationContext
    private val resolver: ContentResolver get() = ctx.contentResolver
    private val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    val imagesUri: Uri = if (modern) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val videosUri: Uri = if (modern) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    // ------------------------------------------------------------------ writing

    fun saveScreenshot(bitmap: Bitmap): Uri {
        val name = "Avoenix_${stamp()}.png"
        if (!modern) {
            val f = File(legacyDir(Environment.DIRECTORY_PICTURES), name)
            FileOutputStream(f).use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) error("PNG encode failed") }
            return registerLegacy(f, "image/png", false)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$APP_DIR")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(imagesUri, values) ?: error("MediaStore insert failed")
        try {
            val out = resolver.openOutputStream(uri) ?: error("Could not open output stream")
            out.use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) error("PNG encode failed") }
            publish(uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        notifyChanged()
        return uri
    }

    /** Opens a pending entry in Movies/Avoenix. It is invisible to other apps until [finishRecording]. */
    fun beginRecording(): RecordingTarget {
        val name = "Avoenix_${stamp()}.mp4"
        if (!modern) {
            return RecordingTarget(null, null, File(legacyDir(Environment.DIRECTORY_MOVIES), name), name)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$APP_DIR")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(videosUri, values) ?: error("MediaStore insert failed")
        val pfd = try { resolver.openFileDescriptor(uri, "w") ?: error("No file descriptor") }
        catch (e: Exception) { runCatching { resolver.delete(uri, null, null) }; throw e }
        return RecordingTarget(uri, pfd, null, name)
    }

    /** Makes a finished recording visible. Returns its Uri. */
    fun finishRecording(t: RecordingTarget): Uri? {
        runCatching { t.pfd?.close() }
        return if (t.uri != null) { publish(t.uri); notifyChanged(); t.uri }
        else t.file?.takeIf { it.exists() && it.length() > 0 }?.let { registerLegacy(it, "video/mp4", true).also { notifyChanged() } }
    }

    /** Throws away a recording that failed or was interrupted so no broken file is left behind. */
    fun cancelRecording(t: RecordingTarget) {
        runCatching { t.pfd?.close() }
        if (t.uri != null) runCatching { resolver.delete(t.uri, null, null) }
        t.file?.let { runCatching { it.delete() } }
    }

    private fun publish(uri: Uri) {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(uri, v, null, null)
    }

    @Suppress("DEPRECATION")
    private fun registerLegacy(f: File, mime: String, video: Boolean): Uri {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DATA, f.absolutePath)
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.SIZE, f.length())
            put(MediaStore.MediaColumns.DATE_ADDED, System.currentTimeMillis() / 1000)
        }
        val uri = resolver.insert(if (video) videosUri else imagesUri, v) ?: error("MediaStore insert failed")
        MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
        return uri
    }

    @Suppress("DEPRECATION")
    private fun legacyDir(type: String): File =
        File(Environment.getExternalStoragePublicDirectory(type), APP_DIR).apply { mkdirs() }

    private fun notifyChanged() = Core.emit(CoreEvent.LibraryChanged)

    // ------------------------------------------------------------------ reading

    suspend fun list(): List<MediaItem> = withContext(Dispatchers.IO) {
        queryCollection(imagesUri, MediaKind.SCREENSHOT) + queryCollection(videosUri, MediaKind.RECORDING)
    }

    @Suppress("DEPRECATION")
    private fun queryCollection(collection: Uri, kind: MediaKind): List<MediaItem> {
        val video = kind == MediaKind.RECORDING
        val proj = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.DATA
        )
        if (video) proj += MediaStore.Video.VideoColumns.DURATION
        if (modern) proj += MediaStore.MediaColumns.RELATIVE_PATH
        val root = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val (sel, args) =
            if (modern) "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("$root/$APP_DIR/%")
            else "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/$root/$APP_DIR/%")
        val out = ArrayList<MediaItem>()
        try {
            resolver.query(collection, proj.toTypedArray(), sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val iData = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val iDur = if (video) c.getColumnIndexOrThrow(MediaStore.Video.VideoColumns.DURATION) else -1
                val iRel = if (modern) c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: continue
                    val data = c.getString(iData)
                    val rel = if (iRel >= 0) c.getString(iRel) else null
                    out.add(
                        MediaItem(
                            id = id, uri = android.content.ContentUris.withAppendedId(collection, id), name = name, kind = kind,
                            mime = c.getString(iMime) ?: if (video) "video/mp4" else "image/png",
                            sizeBytes = c.getLong(iSize), dateMs = c.getLong(iAdded) * 1000L,
                            durationMs = if (iDur >= 0) c.getLong(iDur) else 0L,
                            width = c.getInt(iW), height = c.getInt(iH),
                            location = data ?: ((rel ?: "") + name)
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            Core.log(Engine.CAPTURE, "Media library not readable: ${e.message}", Severity.WARNING)
        }
        return out
    }

    /** Emits whenever MediaStore changes, including edits made by other apps. */
    fun changes(): Flow<Unit> = callbackFlow {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val uris = listOf(
            imagesUri, videosUri,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).distinct()
        uris.forEach { resolver.registerContentObserver(it, true, obs) }
        awaitClose { resolver.unregisterContentObserver(obs) }
    }.conflate()

    // ------------------------------------------------------------------ rename / delete

    suspend fun rename(item: MediaItem, baseName: String): OpResult = withContext(Dispatchers.IO) {
        val clean = baseName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        if (clean.isEmpty()) return@withContext OpResult.Failed("Enter a name.")
        val ext = item.name.substringAfterLast('.', "")
        val newName = if (ext.isEmpty() || clean.endsWith(".$ext", true)) clean else "$clean.$ext"
        if (newName == item.name) return@withContext OpResult.Done
        if (nameTaken(item, newName)) return@withContext OpResult.Failed("A file named \"$newName\" already exists in this folder.")
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        try {
            if (resolver.update(item.uri, v, null, null) > 0) { notifyChanged(); OpResult.Done }
            else OpResult.Failed("This file no longer exists.")
        } catch (e: SecurityException) {
            consent(e, listOf(item.uri), delete = false)
        } catch (e: Exception) {
            OpResult.Failed(e.message ?: "Rename failed.")
        }
    }

    @Suppress("DEPRECATION")
    private fun nameTaken(item: MediaItem, newName: String): Boolean {
        val folder = if (item.location.startsWith("/")) File(item.location).parent ?: return false else return false
        val coll = if (item.isVideo) videosUri else imagesUri
        return runCatching {
            resolver.query(coll, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA} = ?", arrayOf("$folder/$newName"), null)
                ?.use { it.count > 0 } ?: false
        }.getOrDefault(false)
    }

    suspend fun delete(items: List<MediaItem>): OpResult = withContext(Dispatchers.IO) {
        val blocked = ArrayList<MediaItem>()
        var firstError: SecurityException? = null
        for (i in items) {
            try { resolver.delete(i.uri, null, null) }
            catch (e: SecurityException) { blocked += i; if (firstError == null) firstError = e }
            catch (e: Exception) { return@withContext OpResult.Failed(e.message ?: "Delete failed.") }
        }
        notifyChanged()
        if (blocked.isEmpty()) OpResult.Done else consent(firstError!!, blocked.map { it.uri }, delete = true)
    }

    private fun consent(e: SecurityException, uris: List<Uri>, delete: Boolean): OpResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pi = if (delete) MediaStore.createDeleteRequest(resolver, uris) else MediaStore.createWriteRequest(resolver, uris)
            return OpResult.NeedsConsent(pi.intentSender)
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
            return OpResult.NeedsConsent(e.userAction.actionIntent.intentSender)
        }
        return OpResult.Failed("Android did not allow changing this file.")
    }

    // ------------------------------------------------------------------ housekeeping

    /** Deletes unfinished (pending) entries left behind by an interrupted recording or screenshot. */
    suspend fun cleanupIncomplete(keep: Set<Uri> = emptySet()): Int = withContext(Dispatchers.IO) {
        if (!modern) return@withContext 0
        var removed = 0
        for (coll in listOf(imagesUri, videosUri)) {
            runCatching {
                val extras = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?")
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%/$APP_DIR/%"))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
                }
                val q = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) coll else MediaStore.setIncludePending(coll)
                resolver.query(q, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_PENDING), extras, null)?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getInt(1) != 1) continue
                        val uri = android.content.ContentUris.withAppendedId(coll, c.getLong(0))
                        if (uri in keep) continue
                        if (resolver.delete(uri, null, null) > 0) removed++
                    }
                }
            }
        }
        if (removed > 0) Core.log(Engine.CAPTURE, "Removed $removed incomplete capture file(s) left by an interrupted session", Severity.WARNING)
        removed
    }

    /** One-time move of files from the pre-0.0.1 private folder into shared storage. */
    suspend fun migrateLegacyPrivateFiles(): Int = withContext(Dispatchers.IO) {
        if (Core.store.legacyMigrated) return@withContext 0
        var moved = 0
        val base = ctx.getExternalFilesDir(null)
        for ((sub, video) in listOf("Screenshots" to false, "Recordings" to true)) {
            val files = File(base, sub).listFiles()?.filter { it.isFile } ?: continue
            for (f in files) {
                runCatching {
                    if (!modern) {
                        val dest = File(legacyDir(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES), f.name)
                        f.copyTo(dest, overwrite = false); registerLegacy(dest, if (video) "video/mp4" else "image/png", video); f.delete()
                    } else {
                        val v = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "${if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/$APP_DIR")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val uri = resolver.insert(if (video) videosUri else imagesUri, v) ?: error("insert failed")
                        try {
                            resolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                            publish(uri)
                        } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
                        f.delete()
                    }
                    moved++
                }
            }
        }
        Core.store.legacyMigrated = true
        if (moved > 0) { Core.log(Engine.CAPTURE, "Moved $moved earlier capture(s) to shared storage"); notifyChanged() }
        moved
    }

    // ------------------------------------------------------------------ storage stats

    fun deviceStorage(): Pair<Long, Long> = runCatching {
        @Suppress("DEPRECATION")
        val s = StatFs(Environment.getExternalStorageDirectory().path)
        s.availableBytes to s.totalBytes
    }.getOrDefault(0L to 0L)

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    companion object {
        const val APP_DIR = "Avoenix"
    }
}

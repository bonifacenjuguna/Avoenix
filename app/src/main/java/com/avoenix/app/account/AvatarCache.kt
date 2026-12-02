package com.avoenix.app.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps a provider profile picture on the phone so it still shows offline after a restart. Only https URLs are fetched,
 * the download is size-limited, and no credentials are sent. Nothing here is a token or a secret.
 */
object AvatarCache {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_DIM = 1024

    /** Returns the picture, from disk if cached, otherwise downloaded once. Null when unavailable (offline, invalid...). Blocking. */
    fun load(context: Context, url: String): Bitmap? {
        val safe = AccountManager.cleanPictureUrl(url) ?: return null
        val file = File(File(context.applicationContext.filesDir, "account/avatars"), sha256(safe) + ".img")
        decode(file)?.let { return it }
        return try {
            val bytes = download(enlarge(safe)) ?: return null
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) { tmp.delete(); return null }
            decode(file) ?: run { file.delete(); null }
        } catch (e: Exception) { null }
    }

    /** Google serves small sizes by default ("=s96-c"); ask for a sharper one for the large avatar. */
    private fun enlarge(url: String) =
        if ("googleusercontent.com" in url) url.replace(Regex("=s\\d+-c$"), "=s256-c") else url

    private fun download(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000; c.requestMethod = "GET"
            if (c.responseCode != 200 || !c.url.protocol.equals("https", true)) return null
            if (c.contentLengthLong > MAX_BYTES) return null
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
            }
            return out.toByteArray()
        } finally { c.disconnect() }
    }

    private fun decode(file: File): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 8192 || bounds.outHeight > 8192) return null
        var sample = 1
        while (bounds.outWidth / sample > MAX_DIM || bounds.outHeight / sample > MAX_DIM) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

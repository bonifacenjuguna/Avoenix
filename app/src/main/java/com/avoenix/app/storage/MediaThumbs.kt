package com.avoenix.app.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Thumbnail and preview decoding with a small in-memory cache. Never touches the main thread. */
object MediaThumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun thumbnail(ctx: Context, item: MediaItem, px: Int = 320): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${item.uri}|${item.dateMs}|${item.sizeBytes}|$px"
        cache.get(key)?.let { return@withContext it }
        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ctx.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
            else if (item.isVideo) videoFrame(ctx, item)
            else decodeSampled(ctx, item, px)
        }.getOrNull()
        if (bmp != null) cache.put(key, bmp)
        bmp
    }

    /** Larger decode for the in-app image preview. */
    suspend fun image(ctx: Context, item: MediaItem, maxPx: Int = 2048): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { decodeSampled(ctx, item, maxPx) }.getOrNull()
    }

    private fun decodeSampled(ctx: Context, item: MediaItem, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxPx * 2 || bounds.outHeight / sample > maxPx * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun videoFrame(ctx: Context, item: MediaItem): Bitmap? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(ctx, item.uri); r.getFrameAtTime(0) } finally { runCatching { r.release() } }
    }
}

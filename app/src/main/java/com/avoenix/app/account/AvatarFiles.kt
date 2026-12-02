package com.avoenix.app.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.util.UUID

/**
 * The profile picture the person picks from their own photos. It is copied into the app's private storage as a small
 * square JPEG (centre-cropped, upright) and never leaves the phone. One file per account.
 */
object AvatarFiles {
    private const val SIZE = 512
    private const val MAX_SOURCE_PIXELS = 100_000_000L

    private fun dir(context: Context) = File(context.applicationContext.filesDir, "account")

    /** Reads, rotates, crops and saves the picked image. Blocking: call from a background thread. Returns the new reference, or null. */
    fun save(context: Context, uri: Uri, userId: UUID): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // With inJustDecodeBounds the decoder returns null by design and only fills in the size, so the result is ignored.
        val opened = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds); true } ?: return null
        if (!opened) return null
        val w = bounds.outWidth; val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_SOURCE_PIXELS) return null

        var sample = 1
        while (minOf(w, h) / (sample * 2) >= SIZE) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }

        val upright = rotate(decoded, orientation)
        val side = minOf(upright.width, upright.height)
        val out = minOf(side, SIZE)
        val square = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        Canvas(square).apply {
            drawColor(0xFF1F2328.toInt()) // behind transparent PNGs, since JPEG has no alpha
            val src = android.graphics.Rect((upright.width - side) / 2, (upright.height - side) / 2, (upright.width + side) / 2, (upright.height + side) / 2)
            drawBitmap(upright, src, android.graphics.Rect(0, 0, out, out), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        if (upright !== decoded) decoded.recycle()
        upright.recycle()

        val folder = dir(context).also { it.mkdirs() }
        val name = AvatarRefs.fileName(userId)
        val target = File(folder, name)
        val temp = File(folder, "$name.tmp")
        val ok = try { temp.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) } } finally { square.recycle() }
        if (!ok) { temp.delete(); return null }
        if (!temp.renameTo(target)) {
            try { temp.copyTo(target, overwrite = true) } catch (_: Exception) { temp.delete(); return null }
            temp.delete()
        }
        return AvatarRefs.fileRef(userId)
    }

    /** The saved picture for this reference, or null when the file is missing or unreadable. Blocking. */
    fun load(context: Context, ref: String): Bitmap? {
        val name = AvatarRefs.fileNameOf(ref) ?: return null
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val f = File(dir(context), name)
        return if (f.isFile) BitmapFactory.decodeFile(f.path) else null
    }

    fun delete(context: Context, userId: UUID) {
        File(dir(context), AvatarRefs.fileName(userId)).delete()
    }

    private fun rotate(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(-90f); m.postScale(-1f, 1f) }
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }
}

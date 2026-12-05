package com.avoenix.app.automation

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.avoenix.app.core.Core
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Reads the words on the screen by recognising the picture of it, for apps whose text is not available to accessibility
 * (games, canvases, images). Everything happens on the phone: the screenshot is taken by the accessibility service, handed to the
 * text recogniser that is built into Avoenix (no download, no network) and thrown away at once. Only the recognised text is returned,
 * and it goes into a flow variable that lives until the flow ends. It is never saved or sent.
 *
 * It works only while one of your Supported Apps is on screen, like every other thing the Accessibility Engine does, and needs Android 11 or newer.
 */
object OcrReader {
    private val executor = Executors.newSingleThreadExecutor()
    const val MAX_CHARS = 500

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 30

    /** The recognised text, or null when the screen could not be read (wrong app on screen, old Android, throttled by the system). */
    suspend fun read(service: AccessibilityService, activePackage: String): String? {
        if (!isSupported() || activePackage !in Core.store.selectedApps) return null
        val bmp = screenshot(service) ?: return null
        return try { recognise(bmp)?.take(MAX_CHARS) } finally { bmp.recycle() }
    }

    private suspend fun screenshot(service: AccessibilityService): Bitmap? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < 30) { cont.resume(null); return@suspendCancellableCoroutine }
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, executor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val hw = result.hardwareBuffer
                    val soft = try {
                        Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.let { b -> b.copy(Bitmap.Config.ARGB_8888, false).also { b.recycle() } }
                    } catch (e: Exception) { null } finally { hw.close() }
                    if (cont.isActive) cont.resume(soft)
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
            })
        } catch (e: Exception) { if (cont.isActive) cont.resume(null) }
    }

    private suspend fun recognise(bmp: Bitmap): String? = suspendCancellableCoroutine { cont ->
        val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        rec.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { t -> rec.close(); if (cont.isActive) cont.resume(t.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")) }
            .addOnFailureListener { rec.close(); if (cont.isActive) cont.resume(null) }
    }
}

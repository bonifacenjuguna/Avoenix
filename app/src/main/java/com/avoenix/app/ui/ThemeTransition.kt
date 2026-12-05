package com.avoenix.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Changes the theme with a slide instead of a cut. A picture of the screen as it is now is laid over the window,
 * the theme is switched underneath, and the picture then glides away in the direction you swiped, with a soft shadow on
 * its edge. If anything about this is not possible (no window, an old frame, a failed copy) the theme simply changes
 * at once, exactly as before, so it can never leave the app stuck.
 */
object ThemeTransition {
    private const val DURATION_MS = 520L
    private val handler = Handler(Looper.getMainLooper())
    private var cover: ImageView? = null
    private var edge: View? = null
    private var bitmap: Bitmap? = null

    private tailrec fun Context.hostActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.hostActivity()
        else -> null
    }

    /** [towardsLeft] true when the old look should leave to the left (the user swiped left, to the next look). */
    fun run(context: Context, towardsLeft: Boolean, enabled: Boolean = true, change: () -> Unit) {
        val activity = context.hostActivity()
        val decor = activity?.window?.decorView as? ViewGroup
        if (!enabled || activity == null || decor == null || decor.width <= 0 || decor.height <= 0) { change(); return }
        clear(decor)
        val bmp = try { Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888) } catch (e: Throwable) { change(); return }
        try {
            PixelCopy.request(activity.window, bmp, { result ->
                if (result == PixelCopy.SUCCESS && decor.isAttachedToWindow) start(decor, bmp, towardsLeft, change)
                else { bmp.recycle(); change() }
            }, handler)
        } catch (e: Throwable) {
            bmp.recycle(); change()
        }
    }

    private fun start(decor: ViewGroup, bmp: Bitmap, towardsLeft: Boolean, change: () -> Unit) {
        clear(decor)
        val w = decor.width.toFloat()
        val shadowW = (28 * decor.resources.displayMetrics.density).toInt()
        val iv = ImageView(decor.context).apply {
            setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_XY
            isClickable = true   // swallow touches while the picture is still on screen
        }
        val shadow = View(decor.context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (towardsLeft) intArrayOf(0x47000000, 0x00000000) else intArrayOf(0x00000000, 0x47000000)
            )
        }
        decor.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        decor.addView(shadow, FrameLayout.LayoutParams(shadowW, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            leftMargin = if (towardsLeft) decor.width else -shadowW
        })
        cover = iv; edge = shadow; bitmap = bmp
        change()   // the new theme is composed underneath while the old picture still covers it
        val dx = if (towardsLeft) -w else w
        val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
        shadow.animate().translationX(dx).setStartDelay(90).setDuration(DURATION_MS).setInterpolator(ease).start()
        iv.animate().translationX(dx).setStartDelay(90).setDuration(DURATION_MS).setInterpolator(ease)
            .withEndAction { clear(decor) }.start()
    }

    private fun clear(decor: ViewGroup) {
        cover?.animate()?.cancel(); edge?.animate()?.cancel()
        cover?.let { decor.removeView(it) }; edge?.let { decor.removeView(it) }
        cover = null; edge = null
        bitmap?.let { if (!it.isRecycled) it.recycle() }; bitmap = null
    }
}

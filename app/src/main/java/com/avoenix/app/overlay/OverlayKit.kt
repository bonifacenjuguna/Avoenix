package com.avoenix.app.overlay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.avoenix.app.core.Tokens

/** Lightweight view factory so every overlay surface shares type, icon and shape rules. */
class Kit(val ctx: Context, val p: Tokens.Set) {
    private val density = ctx.resources.displayMetrics.density
    fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    fun dpf(v: Float): Float = v * density

    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    enum class Style { TITLE, LABEL, ACTION, BODY, STATUS }

    fun text(s: String, style: Style, color: Int = p.text): TextView = TextView(ctx).apply {
        text = s; setTextColor(color); includeFontPadding = false
        when (style) {
            Style.TITLE -> { textSize = 15f; typeface = medium }
            Style.LABEL -> { textSize = 11f; typeface = medium; letterSpacing = 0.08f; isAllCaps = true }
            Style.ACTION -> { textSize = 12f; typeface = medium }
            Style.BODY -> { textSize = 13f; typeface = regular }
            Style.STATUS -> { textSize = 11f; typeface = regular }
        }
    }

    fun icon(res: Int, color: Int = p.text, sizeDp: Int = 22): ImageView = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(color)
        layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun shape(fill: Int, radii: FloatArray, stroke: Int = Color.TRANSPARENT, strokeDp: Float = 0f) = GradientDrawable().apply {
        setColor(fill); cornerRadii = radii
        if (strokeDp > 0f) setStroke(maxOf(1, dpf(strokeDp).toInt()), stroke)
    }

    fun uniform(r: Float) = FloatArray(8) { r }

    fun ripple(fill: Int, radii: FloatArray): Drawable =
        RippleDrawable(ColorStateList.valueOf((p.text and 0x00FFFFFF) or 0x24000000), shape(fill, radii), shape(Color.WHITE, radii))

    /** Round icon button with a 40 or 44 dp touch target and a description for accessibility. */
    fun iconButton(res: Int, desc: String, tint: Int = p.text, sizeDp: Int = 20, targetDp: Int = 40, onClick: () -> Unit): FrameLayout =
        FrameLayout(ctx).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(targetDp), dp(targetDp))
            background = ripple(Color.TRANSPARENT, uniform(dpf(targetDp / 2f)))
            contentDescription = desc
            isClickable = true; isFocusable = true
            addView(icon(res, tint, sizeDp))
            setOnClickListener { onClick() }
        }

    fun divider(): View = View(ctx).apply { setBackgroundColor(p.stroke) }
}

/** Free area of the display after system bars and cutouts, in screen coordinates. */
class ScreenArea(private val ctx: Context, private val wm: WindowManager) {

    fun full(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Rect(wm.currentWindowMetrics.bounds)
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        return Rect(0, 0, dm.widthPixels, dm.heightPixels)
    }

    fun safe(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val m = wm.currentWindowMetrics
            val ins = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val b = m.bounds
            return Rect(b.left + ins.left, b.top + ins.top, b.right - ins.right, b.bottom - ins.bottom)
        }
        val f = full()
        val top = dimen("status_bar_height")
        val portrait = f.height() >= f.width()
        val bottom = if (portrait) dimen("navigation_bar_height") else 0
        return Rect(f.left, f.top + top, f.right, f.bottom - bottom)
    }

    private fun dimen(name: String): Int {
        val id = ctx.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }
}

/** Animation duration that honours the system "remove animations" / animator scale setting. */
fun animMs(ctx: Context, base: Long): Long {
    val scale = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)
    return if (scale <= 0f) 0L else base
}

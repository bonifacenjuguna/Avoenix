package com.avoenix.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.avoenix.app.R
import com.avoenix.app.core.*

/**
 * Second, independent overlay window: a small status pill shown only while a workflow runs or
 * observation is active. It places itself where it does not cover the control window.
 */
class StatusWindow(
    private val ctx: Context,
    private val wm: WindowManager,
    private val area: ScreenArea,
    private val avoid: () -> Rect?
) {
    private val store get() = Core.store
    private var view: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false

    /** Shows, updates or removes the pill depending on current state. [allowed] is false while overlays are hidden. */
    fun sync(allowed: Boolean) {
        val wf = Core.workflows.value.firstOrNull { it.id == Core.activeWorkflowId.value }
        val observing = Core.observing.value
        val want = allowed && store.statusWindowEnabled && (wf != null || observing)
        if (!want) { detach(); return }
        detach()   // tiny view: rebuilding is cheaper than diffing
        val kit = Kit(ctx, Tokens.overlay(store.overlayTheme, Core.theme.value))
        val p = kit.p
        val pad = kit.dp(ControlWindow.SHADOW_PAD)

        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(14), kit.dp(4), kit.dp(4), kit.dp(4))
            background = kit.shape(p.surface, kit.uniform(kit.dpf(24f)), p.stroke, 1f)
            elevation = kit.dpf(6f)
            clipToOutline = true
            alpha = store.statusOpacity
        }
        val col = if (wf != null) p.accent else if (Core.observationPaused.value) p.warn else p.ok
        pill.addView(View(ctx).apply {
            background = kit.shape(col, kit.uniform(kit.dpf(4f)))
            layoutParams = LinearLayout.LayoutParams(kit.dp(8), kit.dp(8)).apply { rightMargin = kit.dp(10) }
        })
        val label = when {
            wf != null -> "Running: ${wf.name}"
            Core.observationPaused.value -> "Observation paused"
            else -> "Observing"
        }
        pill.addView(kit.text(label, Kit.Style.ACTION).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = kit.dp(180)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = kit.dp(6) }
        })
        if (wf != null) {
            pill.addView(kit.iconButton(R.drawable.ic_stop, "Emergency stop", p.danger, 18, 40) { Core.emit(CoreEvent.EmergencyStop) })
        } else {
            pill.addView(kit.iconButton(if (Core.observationPaused.value) R.drawable.ic_play else R.drawable.ic_pause,
                if (Core.observationPaused.value) "Resume observation" else "Pause observation", p.text, 18, 40) {
                Core.observationPaused.value = !Core.observationPaused.value
            })
            pill.addView(kit.iconButton(R.drawable.ic_stop, "Stop observation", p.danger, 18, 40) {
                Core.observing.value = false; Core.observationPaused.value = false
                Core.log(Engine.ACCESSIBILITY, "Observation stopped")
            })
        }
        val root = FrameLayout(ctx).apply { setPadding(pad, pad, pad, pad); clipChildren = false; clipToPadding = false }
        root.addView(pill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val s = area.safe()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(s.width(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(s.height(), View.MeasureSpec.AT_MOST)
        )
        val w = root.measuredWidth; val h = root.measuredHeight
        val prm = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Avoenix status"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Conflict prevention: prefer the top centre, fall back to the bottom centre if the control window is there.
        val gap = kit.dp(8)
        val x = s.centerX() - w / 2
        val top = s.top + gap - pad
        val bottom = s.bottom - gap - h + pad
        val avoidRect = avoid()?.also { it.inset(-gap, -gap) }
        fun hits(y: Int) = avoidRect != null && Rect.intersects(avoidRect, Rect(x + pad, y + pad, x + w - pad, y + h - pad))
        prm.x = x
        prm.y = if (!hits(top)) top else if (!hits(bottom)) bottom else top
        view = root; params = prm
        added = runCatching { wm.addView(root, prm); true }.getOrElse {
            Core.log(Engine.OVERLAY, "Could not show status window: ${it.message}", Severity.WARNING); false
        }
    }

    fun detach() {
        view?.let { v -> if (added) runCatching { wm.removeViewImmediate(v) } }
        added = false; view = null; params = null
    }
}

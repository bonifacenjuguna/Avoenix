package com.avoenix.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import kotlin.math.cos
import kotlin.math.sin

/**
 * Quick actions arranged on a ring around the orb. Each action is its own small window, so the empty space
 * between the bubbles stays touch-through and never blocks the app underneath.
 *
 * The layout comes from [Geo.ring]: it adapts to where the orb sits, never lets bubbles touch and never leaves
 * the screen. Opening sweeps every bubble out along its arc from the arc's middle with a small stagger and a
 * soft settle; closing plays the same motion backwards.
 */
internal class FanWindows(private val ctx: Context, private val wm: WindowManager, private val kit: Kit) {

    class Item(
        val icon: Int, val label: String, val tint: Int, val enabled: Boolean,
        val ring: Int?, val onClick: () -> Unit, val onHold: () -> Unit
    )

    /** [from] is the angle where this bubble begins its sweep: the first bubble's angle on the same ring. */
    private class Bubble(val view: FrameLayout, val lp: WindowManager.LayoutParams, val pt: Geo.RingPt, val from: Double) {
        var lastX = Int.MIN_VALUE; var lastY = Int.MIN_VALUE
    }

    private val bubbles = ArrayList<Bubble>()
    private var anim: ValueAnimator? = null
    private var progress = 0f
    private var originX = 0; private var originY = 0
    private var orbR = 0f
    private var bounds = Rect()
    private val bubbleDp = 44
    private val padDp = 6
    private val size get() = kit.dp(bubbleDp + 2 * padDp)

    val isShown: Boolean get() = bubbles.isNotEmpty()

    /** Screen rectangles of the bubbles, used to tell a tap on a bubble from a tap outside. */
    fun contains(x: Int, y: Int): Boolean = bubbles.any {
        Rect(it.lp.x, it.lp.y, it.lp.x + it.lp.width, it.lp.y + it.lp.height).contains(x, y)
    }

    /** Returns a one-line description of the layout (used by the developer debug log). */
    fun show(cx: Int, cy: Int, orbRadius: Float, items: List<Item>, bounds: Rect, towardX: Int, towardY: Int, onTouchDown: () -> Unit): String {
        hide()
        if (items.isEmpty()) return "no actions"
        val s = size
        this.bounds = Rect(bounds); originX = cx; originY = cy; orbR = orbRadius
        val pts = Geo.ring(
            cx, cy, items.size, orbRadius, kit.dpf(bubbleDp.toFloat()), kit.dpf(10f),
            bounds.left, bounds.top, bounds.right, bounds.bottom, s / 2, towardX, towardY, kit.dpf(88f)
        )
        val ringStart = HashMap<Int, Double>()
        pts.forEach { ringStart.putIfAbsent(it.ring, it.angle) }
        items.forEachIndexed { i, item ->
            val pt = pts[i]
            val v = bubbleView(item, onTouchDown)
            val lp = WindowManager.LayoutParams(
                s, s, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                title = "Avoenix action"
                x = cx - s / 2; y = cy - s / 2
            }
            v.alpha = 0f
            if (runCatching { wm.addView(v, lp); true }.getOrDefault(false)) bubbles += Bubble(v, lp, pt, ringStart.getValue(pt.ring))
        }
        val ms = animMs(ctx, com.avoenix.app.core.Core.store.fanSpeed.openMs)
        if (ms == 0L) { apply(1f); progress = 1f }
        else run(0f, 1f, ms) { apply(1f) }
        val rings = (pts.maxOfOrNull { it.ring } ?: 0) + 1
        return "${items.size} actions on $rings ring${if (rings > 1) "s" else ""}, radius ${pts.map { it.radius.toInt() }.distinct().joinToString("/")} px"
    }

    /** Closes the ring. With [animated] the bubbles sweep back into the orb before their windows go. */
    fun hide(animated: Boolean = false) {
        anim?.cancel(); anim = null
        if (bubbles.isEmpty()) return
        val ms = animMs(ctx, com.avoenix.app.core.Core.store.fanSpeed.closeMs)
        if (!animated || ms == 0L) {
            bubbles.forEach { b -> runCatching { wm.removeViewImmediate(b.view) } }
            bubbles.clear()
            return
        }
        val closing = ArrayList(bubbles)
        bubbles.clear()                     // no longer shown or tappable as far as the control window is concerned
        closing.forEach { it.view.isClickable = false }
        val from = progress
        val a = ValueAnimator.ofFloat(from, 0f)
        a.duration = ms
        a.interpolator = LinearInterpolator()      // the easing lives in placeClosing, per bubble
        fun remove() { closing.forEach { b -> runCatching { wm.removeViewImmediate(b.view) } } }
        a.addUpdateListener { placeClosing(closing, it.animatedValue as Float) }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true; remove() }
            override fun onAnimationEnd(animation: Animator) { if (!cancelled) remove() }
        })
        a.start()
    }

    // ------------------------------------------------------------------ motion

    private fun run(from: Float, to: Float, ms: Long, onEnd: () -> Unit) {
        val a = ValueAnimator.ofFloat(from, to)
        a.duration = ms
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { progress = it.animatedValue as Float; apply(progress) }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) { if (!cancelled) { progress = to; onEnd() } }
        })
        anim = a
        a.start()
    }

    /** Radius leaves the orb with a soft overshoot; the sweep itself is smooth with no wobble; the icon pops in last. */
    private val reach = OvershootInterpolator(0.45f)
    private val pop = OvershootInterpolator(1.4f)
    private fun easeOut(t: Float): Float { val u = 1f - t; return 1f - u * u * u * u * u }

    private fun apply(f: Float) = place(bubbles, f)

    /**
     * f runs 0..1 for the whole ring. The bubbles unfurl one after another like a hand of cards: each leaves the orb
     * from the start of its arc, glides along the circle to its own place on an ease-out curve, and spins its icon
     * upright as it lands. The final positions are exactly the ring from [Geo.ring]. Closing plays it backwards, so the
     * last bubble folds in first.
     */
    private fun place(list: List<Bubble>, f: Float) {
        val n = list.size
        if (n == 0) return
        val stagger = if (n > 1) minOf(0.06f, 0.4f / (n - 1)) else 0f
        val span = 1f - stagger * (n - 1)
        val s = size
        val m = s / 2
        list.forEachIndexed { i, b ->
            val t = Geo.clamp((f - stagger * i) / span, 0f, 1f)
            val sweep = easeOut(t)
            val r = b.pt.radius * reach.getInterpolation(t)
            val ang = Math.toRadians(b.from + (b.pt.angle - b.from) * sweep)
            val xf = Geo.clamp((originX + r * cos(ang)).toFloat(), (bounds.left + m).toFloat(), (bounds.right - m).toFloat())
            val yf = Geo.clamp((originY + r * sin(ang)).toFloat(), (bounds.top + m).toFloat(), (bounds.bottom - m).toFloat())
            val x = kotlin.math.floor(xf).toInt()
            val y = kotlin.math.floor(yf).toInt()
            b.view.alpha = Geo.clamp(t * 3f, 0f, 1f)
            b.view.getChildAt(0)?.let { c ->
                val sc = 0.35f + 0.65f * pop.getInterpolation(t)
                c.scaleX = sc; c.scaleY = sc
                c.rotation = (1f - sweep) * -70f
                // window position is whole pixels; carry the fraction here so the glide has no 1px steps
                c.translationX = xf - x
                c.translationY = yf - y
            }
            if (x != b.lastX || y != b.lastY) {
                b.lastX = x; b.lastY = y
                b.lp.x = x - m; b.lp.y = y - m
                runCatching { wm.updateViewLayout(b.view, b.lp) }
            }
        }
    }

    /**
     * The way back. Nothing piles up in the middle of the orb any more: every bubble keeps to its own spoke, drifts a
     * little way along its arc, spins its icon over and shrinks into the orb's rim while fading, one after another with
     * the last bubble leaving first. The orb answers with a small pulse (see ControlWindow.catchPulse).
     */
    private fun placeClosing(list: List<Bubble>, f: Float) {
        val n = list.size
        if (n == 0) return
        val stagger = if (n > 1) minOf(0.06f, 0.4f / (n - 1)) else 0f
        val span = 1f - stagger * (n - 1)
        val s = size
        val m = s / 2
        list.forEachIndexed { i, b ->
            val t = Geo.clamp((f - stagger * i) / span, 0f, 1f)
            val u = 1f - t                               // 0 = at its place on the ring, 1 = inside the orb
            val e = u * u * (1.6f - 0.6f * u)            // slow start, quick finish: it is pulled in
            val r = b.pt.radius + (orbR * 0.45f - b.pt.radius) * e
            val ang = Math.toRadians(b.pt.angle + (b.from - b.pt.angle) * 0.22 * e)
            val xf = Geo.clamp((originX + r * cos(ang)).toFloat(), (bounds.left + m).toFloat(), (bounds.right - m).toFloat())
            val yf = Geo.clamp((originY + r * sin(ang)).toFloat(), (bounds.top + m).toFloat(), (bounds.bottom - m).toFloat())
            val x = kotlin.math.floor(xf).toInt()
            val y = kotlin.math.floor(yf).toInt()
            b.view.alpha = 1f - Geo.clamp((u - 0.5f) / 0.5f, 0f, 1f)
            b.view.getChildAt(0)?.let { c ->
                val sc = 1f - 0.72f * e
                c.scaleX = sc; c.scaleY = sc
                c.rotation = e * 90f
                c.translationX = xf - x
                c.translationY = yf - y
            }
            if (x != b.lastX || y != b.lastY) {
                b.lastX = x; b.lastY = y
                b.lp.x = x - m; b.lp.y = y - m
                runCatching { wm.updateViewLayout(b.view, b.lp) }
            }
        }
    }

    private fun bubbleView(item: Item, onTouchDown: () -> Unit): FrameLayout {
        val p = kit.p
        val root = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
        val b = FrameLayout(ctx).apply {
            background = kit.shape(p.surface, kit.uniform(kit.dpf(40f)), item.ring ?: p.stroke, if (item.ring != null) 2f else 1f)
            elevation = kit.dpf(6f)
            alpha = if (item.enabled) 1f else 0.5f
            contentDescription = item.label + if (!item.enabled) ", unavailable" else ""
            isClickable = true; isFocusable = true
            addView(kit.icon(item.icon, item.tint, 22))
            setOnClickListener { item.onClick() }
            setOnLongClickListener { item.onHold(); true }
            setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) onTouchDown(); false }
        }
        root.addView(b, FrameLayout.LayoutParams(kit.dp(bubbleDp), kit.dp(bubbleDp), Gravity.CENTER))
        root.layoutParams = ViewGroup.LayoutParams(size, size)
        return root
    }
}

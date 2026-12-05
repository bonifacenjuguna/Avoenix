package com.avoenix.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.avoenix.app.R
import com.avoenix.app.core.*
import kotlin.math.abs
import kotlin.math.hypot

/** What the control window asks its host (the service) to do. */
interface OverlayHost {
    fun onTool(tool: String)
    fun onRunWorkflow(id: String)
    fun onEmergencyStop()
    fun onOpenApp(screen: String?)
    /** The user dismissed the control window. It can be restored from the notification. */
    fun onClose()
    fun toast(msg: String)
}

/**
 * The main Avoenix overlay. One window with three presentations:
 *  - MINIMISED: a round orb (flat on the side that touches a screen edge)
 *  - COMPACT:   the orb with quick actions fanned out around it (each action is its own small window)
 *  - EXPANDED:  a resizable control window with Tools / Flows / Status
 *
 * All touch handling lives on the root view, so a drag keeps working even while the content is rebuilt
 * (for example when the panel morphs into the orb under the finger). Every gesture entry point is
 * guarded: a bug logs the error, resets the position and keeps the service alive instead of crashing it.
 */
class ControlWindow(
    private val ctx: Context,
    private val wm: WindowManager,
    private val area: ScreenArea,
    private val host: OverlayHost
) {
    private val store get() = Core.store
    private val handler = Handler(Looper.getMainLooper())
    private var kit = Kit(ctx, palette())
    private var root: Root? = null
    private var card: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false
    private var mode = WindowMode.MINIMISED
    private var tab = 0
    private var locked = false
    private var snapAnim: ValueAnimator? = null
    private var fan: FanWindows? = null
    private var headerH = 0
    private var dragging = false
    private var resizing = false
    private var failures = 0
    private var lastFailure = 0L
    private var pulse: android.animation.ObjectAnimator? = null
    private var slideAnim: ValueAnimator? = null
    private var exiting = false

    val isAttached: Boolean get() = added

    private class Range(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

    private fun palette() = Tokens.overlay(store.overlayTheme, Core.theme.value)
    private val pad get() = kit.dp(SHADOW_PAD)

    // ------------------------------------------------------------------ safety

    private fun fail(what: String, t: Throwable) {
        CrashLog.record(ctx, "overlay $what", t)
        Core.log(Engine.OVERLAY, "Overlay error in $what: ${t.javaClass.simpleName} ${t.message ?: ""}".trim(), Severity.ERROR)
        resetTouch()
        val now = SystemClock.uptimeMillis()
        failures = if (now - lastFailure < 3000) failures + 1 else 1
        lastFailure = now
        if (failures >= 3) {
            runCatching { detach() }
            Core.log(Engine.OVERLAY, "Overlay hidden after repeated errors. Use Show in the notification.", Severity.ERROR)
            runCatching { host.onClose() }
            return
        }
        runCatching {
            hideFan()
            store.anchorFx = 1f; store.anchorFy = 0.4f
            mode = WindowMode.MINIMISED; store.windowMode = WindowMode.MINIMISED
            if (added) render()
        }
    }

    private inline fun guard(what: String, block: () -> Unit) {
        try { block() } catch (t: Throwable) { fail(what, t) }
    }

    // ------------------------------------------------------------------ lifecycle

    fun attach() {
        if (exiting) { exiting = false; detach() }      // shown again while it was still leaving: start fresh
        if (added) return
        kit = Kit(ctx, palette())
        locked = Core.overlayLocked.value
        mode = store.windowMode.let { if (it == WindowMode.COMPACT) WindowMode.MINIMISED else it }
        val r = Root()
        r.clipChildren = false
        r.clipToPadding = false
        root = r
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flagsFor(), PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Avoenix control"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        guard("attach") {
            render(addToWindow = true)
            card?.let { enterFromEdge(it) }
        }
    }

    /** Removes the window but keeps all remembered state. */
    fun detach() {
        handler.removeCallbacksAndMessages(null)
        snapAnim?.cancel()
        slideAnim?.cancel(); slideAnim = null
        pulse?.cancel(); pulse = null
        hideFan()
        root?.let { v -> if (added) runCatching { wm.removeViewImmediate(v) } }
        added = false; root = null; card = null; params = null
        resetTouch()
    }

    fun refresh() { if (added && !dragging && !resizing && touch == Touch.NONE) guard("refresh") { render() } }

    fun restyle() {
        if (!added) return
        guard("restyle") {
            kit = Kit(ctx, palette())
            mode = store.windowMode.let { if (it == WindowMode.COMPACT) WindowMode.MINIMISED else it }
            render()
        }
    }

    /** Call after rotation or any display-size change. */
    fun relayout() { if (added) guard("relayout") { render() } }

    fun setLocked(v: Boolean) {
        if (locked == v) return
        locked = v
        if (!added) return
        guard("lock") {
            resetTouch()
            if (v && mode == WindowMode.COMPACT) { mode = WindowMode.MINIMISED }
            render()
        }
    }

    fun visibleRect(): android.graphics.Rect? {
        val p = params ?: return null
        if (!added) return null
        return android.graphics.Rect(p.x + pad, p.y + pad, p.x + p.width - pad, p.y + p.height - pad)
    }

    private fun flagsFor(): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or      // touches outside go through to the app below
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (locked) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else if ((mode == WindowMode.EXPANDED && store.outsideTapMinimises) || mode == WindowMode.COMPACT)
            f = f or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        return f
    }

    // ------------------------------------------------------------------ rendering

    /** Recording with the orb kept visible: it can be smaller and fainter so it disturbs the video less. */
    private fun recStyle() = Core.recording.value && store.overlayWhileRecording
    private fun orbPx() = kit.dp(if (recStyle()) store.recordOrbSizeDp.coerceIn(24, 72) else store.handleSizeDp.coerceIn(40, 72))

    private fun render(addToWindow: Boolean = false, anchor: Anchor? = null) {
        val r = root ?: return
        val prm = params ?: return
        val s = area.safe()
        val pad = pad
        pulse?.cancel(); pulse = null
        r.removeAllViews()
        r.setPadding(pad, pad, pad, pad)
        val c = if (mode == WindowMode.EXPANDED) buildPanel() else buildOrb()
        val cw: Int
        val ch: Int
        if (mode == WindowMode.EXPANDED) {
            cw = Geo.clamp(kit.dp(store.panelWidthDp), minOf(kit.dp(MIN_W), s.width()), s.width())
            ch = Geo.clamp(kit.dp(store.panelHeightDp), minOf(kit.dp(MIN_H), s.height()), s.height())
        } else { cw = orbPx(); ch = orbPx() }
        c.alpha = (if (mode == WindowMode.EXPANDED) store.panelOpacity else if (recStyle()) store.recordOrbOpacity else store.handleOpacity) * (if (locked) 0.55f else 1f)
        r.addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        card = c
        prm.width = cw + 2 * pad
        prm.height = ch + 2 * pad
        prm.flags = flagsFor()
        place(anchor)
        applyShape(c)
        if (addToWindow) {
            added = runCatching { wm.addView(r, prm); true }.getOrElse {
                Core.log(Engine.OVERLAY, "Could not show overlay: ${it.message}", Severity.ERROR); false
            }
            if (!added) { root = null; card = null; params = null; return }
        } else applyLayout()
        if (mode == WindowMode.COMPACT && !locked) r.post { guard("fan") { showFan() } } else hideFan()
    }

    private class Anchor(val left: Int, val top: Int, val right: Int, val rightAnchored: Boolean)

    private fun range(): Range {
        val s = area.safe(); val prm = params
        val w = prm?.width ?: 0; val h = prm?.height ?: 0
        val pad = pad
        val minX = s.left - pad; val minY = s.top - pad
        return Range(minX, maxOf(minX, s.right - w + pad), minY, maxOf(minY, s.bottom - h + pad))
    }

    private fun place(anchor: Anchor? = null) {
        val prm = params ?: return
        val rg = range()
        if (anchor != null) {
            prm.x = if (anchor.rightAnchored) anchor.right - prm.width else anchor.left
            prm.y = anchor.top
        } else {
            prm.x = rg.minX + ((rg.maxX - rg.minX) * store.anchorFx).toInt()
            prm.y = rg.minY + ((rg.maxY - rg.minY) * store.anchorFy).toInt()
        }
        prm.x = Geo.clamp(prm.x, rg.minX, rg.maxX)
        prm.y = Geo.clamp(prm.y, rg.minY, rg.maxY)
        if (store.orbLocked) prm.x = if (prm.x - rg.minX < rg.maxX - prm.x) rg.minX else rg.maxX   // locked to a side: only y is free
        if (anchor != null) savePosition()
    }

    private fun touching(): IntArray {
        val prm = params ?: return intArrayOf(0, 0, 0, 0)
        val rg = range()
        return intArrayOf(
            if (prm.x <= rg.minX + 2) 1 else 0, if (prm.x >= rg.maxX - 2) 1 else 0,
            if (prm.y <= rg.minY + 2) 1 else 0, if (prm.y >= rg.maxY - 2) 1 else 0
        )
    }

    private var shapeKey = -1

    /** The orb is a circle that goes flat on any side touching a screen edge. */
    private fun applyShape(c: View) {
        val p = kit.p
        val t = touching()
        val orb = mode != WindowMode.EXPANDED
        val l: Boolean; val r: Boolean; val tp: Boolean; val b: Boolean
        if (orb) { val f = store.edgeSnap; l = f && t[0] == 1; r = f && t[1] == 1; tp = f && t[2] == 1; b = f && t[3] == 1 }
        else { l = store.orbLocked && t[0] == 1; r = store.orbLocked && t[1] == 1; tp = false; b = false }
        val key = (if (orb) 16 else 0) or (if (l) 1 else 0) or (if (r) 2 else 0) or (if (tp) 4 else 0) or (if (b) 8 else 0)
        if (key == shapeKey && c === shapeFor) return
        shapeKey = key; shapeFor = c
        val rad = if (orb) orbPx() / 2f else kit.dpf(store.cornerRadiusDp.toFloat())
        fun k(flat: Boolean) = if (flat) 0f else rad
        val tl = k(l || tp); val tr = k(r || tp); val br = k(r || b); val bl = k(l || b)
        val ringColor = if (orb) activityColor() else null
        c.background = kit.shape(p.surface, floatArrayOf(tl, tl, tr, tr, br, br, bl, bl), ringColor ?: p.stroke, if (ringColor != null) 2.5f else 1f)
        c.elevation = kit.dpf(8f)
        c.clipToOutline = true
    }
    private var shapeFor: View? = null

    private fun applyLayout() {
        val r = root ?: return; val prm = params ?: return
        if (added) runCatching { wm.updateViewLayout(r, prm) }
    }

    private fun savePosition() {
        val prm = params ?: return
        val rg = range()
        store.anchorFx = if (rg.maxX > rg.minX) Geo.clamp((prm.x - rg.minX).toFloat() / (rg.maxX - rg.minX), 0f, 1f) else 0f
        store.anchorFy = if (rg.maxY > rg.minY) Geo.clamp((prm.y - rg.minY).toFloat() / (rg.maxY - rg.minY), 0f, 1f) else 0f
    }

    // ------------------------------------------------------------------ mode changes

    /** Tap on the orb: open or close the quick actions (or the window, if that is the chosen default). */
    fun toggleOpen() {
        when (mode) {
            WindowMode.COMPACT -> setMode(WindowMode.MINIMISED)
            WindowMode.EXPANDED -> setMode(WindowMode.MINIMISED)
            WindowMode.MINIMISED -> setMode(if (store.defaultWindowMode == WindowMode.EXPANDED) WindowMode.EXPANDED else WindowMode.COMPACT)
        }
    }

    fun setMode(m: WindowMode) {
        val prm = params ?: return
        if (!added || m == mode) return
        val s = area.safe()
        val anchor = Anchor(prm.x, prm.y, prm.x + prm.width, (prm.x + prm.width / 2) > s.centerX())
        val sizeChange = (m == WindowMode.EXPANDED) != (mode == WindowMode.EXPANDED)
        val ringClosing = mode == WindowMode.COMPACT && m == WindowMode.MINIMISED
        if (mode == WindowMode.COMPACT) hideFan(animated = true)    // bubbles fold back into the orb
        debug("mode ${mode.name} -> ${m.name}")
        mode = m
        store.windowMode = if (m == WindowMode.COMPACT) WindowMode.MINIMISED else m
        shapeKey = -1
        guard("mode") {
            if (sizeChange) render(anchor = anchor) else render()
            // The orb is already on screen while the ring folds into it, so it must not blink: it answers with a pulse.
            card?.let { if (ringClosing) catchPulse(it) else enterAnim(it) }
            if (m == WindowMode.MINIMISED && store.edgeSnap) snapOrb(0f, 0f)
        }
    }

    /** Glides to the position saved in the store (used after the start position is changed in the studio). */
    fun goToStart() {
        if (!added || touch != Touch.NONE) return
        guard("start") {
            val prm = params ?: return
            val rg = range()
            var tx = rg.minX + ((rg.maxX - rg.minX) * store.anchorFx).toInt()
            val ty = Geo.clamp(rg.minY + ((rg.maxY - rg.minY) * store.anchorFy).toInt(), rg.minY, rg.maxY)
            tx = Geo.clamp(tx, rg.minX, rg.maxX)
            if (store.orbLocked) tx = if (tx - rg.minX < rg.maxX - tx) rg.minX else rg.maxX
            if (mode == WindowMode.COMPACT) setMode(WindowMode.MINIMISED)
            slideTo(tx, ty, animMs(ctx, 380), OvershootInterpolator(0.8f), snapOnCancel = true) {
                guard("start") { savePosition(); shapeKey = -1; card?.let { applyShape(it) } }
            }
        }
    }

    private fun enterAnim(c: View) {
        val ms = animMs(ctx, 170)
        if (ms == 0L) return
        val prm = params ?: return
        val rightSide = prm.x + prm.width / 2 > area.safe().centerX()
        c.pivotX = if (rightSide) (prm.width - 2 * pad).toFloat() else 0f
        c.pivotY = if (mode == WindowMode.EXPANDED) 0f else c.height / 2f
        if (mode != WindowMode.EXPANDED) { c.pivotX = c.width / 2f; c.pivotY = c.height / 2f }
        val target = c.alpha
        c.alpha = 0f; c.scaleX = 0.88f; c.scaleY = 0.88f
        c.animate().alpha(target).scaleX(1f).scaleY(1f).setDuration(ms).setInterpolator(DecelerateInterpolator()).start()
    }

    /** The orb swallows the returning bubbles: a small swell once they have arrived, then a soft settle. */
    private fun catchPulse(c: View) {
        val ms = animMs(ctx, store.fanSpeed.closeMs)
        if (ms == 0L) return
        c.animate().cancel()
        c.scaleX = 1f; c.scaleY = 1f
        c.pivotX = c.width / 2f; c.pivotY = c.height / 2f
        c.animate().setStartDelay((ms * 0.55f).toLong()).scaleX(1.17f).scaleY(1.17f).setDuration(110)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                c.animate().setStartDelay(0).scaleX(1f).scaleY(1f).setDuration(240)
                    .setInterpolator(OvershootInterpolator(2.4f)).start()
            }.start()
    }

    /** Edge the window is nearest to (0 left, 1 right, 2 top, 3 bottom) and the unit step that leads off-screen there. */
    private fun exitVector(): IntArray {
        val prm = params ?: return intArrayOf(1, 0)
        val s = area.safe()
        val (edge, _) = nearestEdge((prm.x + prm.width / 2).toFloat(), (prm.y + prm.height / 2).toFloat(), s)
        return when (edge) { 0 -> intArrayOf(-1, 0); 1 -> intArrayOf(1, 0); 2 -> intArrayOf(0, -1); else -> intArrayOf(0, 1) }
    }

    /** Moves the window from where it is to ([tx],[ty]) with the given curve; [done] runs only if it finishes. */
    private fun slideTo(tx: Int, ty: Int, ms: Long, interp: android.view.animation.Interpolator, snapOnCancel: Boolean, done: () -> Unit) {
        val prm = params ?: return
        slideAnim?.cancel()
        val x0 = prm.x; val y0 = prm.y
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = ms; a.interpolator = interp
        a.addUpdateListener {
            val f = it.animatedValue as Float
            val p = params ?: return@addUpdateListener
            p.x = x0 + ((tx - x0) * f).toInt(); p.y = y0 + ((ty - y0) * f).toInt()
            applyLayout()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: android.animation.Animator) {
                cancelled = true
                if (snapOnCancel) params?.let { p -> p.x = tx; p.y = ty; applyLayout() }
            }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (cancelled) return
                params?.let { p -> p.x = tx; p.y = ty; applyLayout() }
                done()
            }
        })
        slideAnim = a
        a.start()
    }

    /**
     * Coming back: the window glides in from the edge it lives on and settles with a small overshoot, instead of
     * fading up at its own spot. The saved position is the landing point, so it always returns exactly where it was.
     */
    private fun enterFromEdge(c: View) {
        val ms = animMs(ctx, 380)
        val prm = params ?: return
        if (ms == 0L) return
        val tx = prm.x; val ty = prm.y
        val v = exitVector()
        val travel = if (mode == WindowMode.EXPANDED) kit.dp(96) else prm.width
        val target = c.alpha
        prm.x = tx + v[0] * travel; prm.y = ty + v[1] * travel
        applyLayout()
        c.alpha = 0f
        c.animate().alpha(target).setDuration((ms * 0.6f).toLong()).setInterpolator(DecelerateInterpolator()).start()
        slideTo(tx, ty, ms, OvershootInterpolator(1.1f), snapOnCancel = true) { guard("enter") { savePosition() } }
    }

    /** Going away (Hide): the window slips off toward its nearest edge and fades; [onDone] runs once it is removed. */
    fun exit(onDone: () -> Unit) {
        val prm = params; val c = card
        val ms = animMs(ctx, 260)
        if (!added || prm == null || c == null || ms == 0L || exiting) { if (!exiting) { detach(); onDone() }; return }
        guard("exit") {
            exiting = true
            resetTouch()
            handler.removeCallbacksAndMessages(null)
            snapAnim?.cancel()
            hideFan(animated = true)
            val v = exitVector()
            val travel = if (mode == WindowMode.EXPANDED) kit.dp(96) else prm.width
            c.animate().cancel()
            c.animate().alpha(0f).setDuration(ms).setInterpolator(DecelerateInterpolator()).start()
            slideTo(prm.x + v[0] * travel, prm.y + v[1] * travel, ms, android.view.animation.AccelerateInterpolator(1.4f), snapOnCancel = false) {
                exiting = false
                detach()
                onDone()
            }
        }
    }

    // ------------------------------------------------------------------ fan (quick actions)

    private val fanTimeout = Runnable { if (mode == WindowMode.COMPACT && touch == Touch.NONE) setMode(WindowMode.MINIMISED) }

    private fun showFan() {
        val prm = params ?: return
        if (mode != WindowMode.COMPACT || !added) return
        hideFan()
        val f = FanWindows(ctx, wm, kit)
        val s = area.safe()
        val cx = prm.x + prm.width / 2; val cy = prm.y + prm.height / 2
        val items = tools().map { t ->
            val tint = when { t.active && t.danger -> kit.p.danger; t.active -> kit.p.accent; else -> kit.p.text }
            FanWindows.Item(t.icon, t.label, tint, t.enabled, if (t.active) (if (t.danger) kit.p.danger else kit.p.accent) else null,
                { handler.removeCallbacks(fanTimeout); invoke(t) }, { host.toast(t.label) })
        } + FanWindows.Item(R.drawable.ic_expand, "Open window", kit.p.muted, true, null,
            { handler.removeCallbacks(fanTimeout); setMode(WindowMode.EXPANDED) }, { host.toast("Open window") })
        val info = f.show(cx, cy, orbPx() / 2f, items, s, s.centerX(), s.centerY()) { handler.removeCallbacks(fanTimeout) }
        debug("ring at ($cx, $cy): $info")
        fan = f
        handler.removeCallbacks(fanTimeout)
        val auto = store.fanAutoCloseSec
        if (auto > 0) handler.postDelayed(fanTimeout, auto * 1000L)      // 0 = stay open until closed by hand
    }

    private fun hideFan(animated: Boolean = false) {
        handler.removeCallbacks(fanTimeout)
        fan?.hide(animated); fan = null
    }

    // ------------------------------------------------------------------ touch handling (root level)

    private enum class Touch { NONE, PENDING, CARRY, RESIZE, PINCH }

    private var touch = Touch.NONE
    private var downRawX = 0f; private var downRawY = 0f; private var downLx = 0f; private var downLy = 0f
    private var lastRawX = 0f; private var lastRawY = 0f
    private var winX0 = 0; private var winY0 = 0; private var winW0 = 0; private var winH0 = 0
    private var zone = 0
    private var vt: VelocityTracker? = null
    private var carryDx = 0f; private var carryDy = 0f
    private var carryFromPanel = false
    private var carryMagnet = false
    private var carryEdge = 0
    private var carryLong = false
    private var carryPanelLocked = false
    private var carrySide = 1
    private var pinchD0 = 1f

    private fun slop() = kit.dp(8)
    private fun longPressMs() = (android.view.ViewConfiguration.getLongPressTimeout() * 0.7f).toLong()
    private fun flingSpeed() = kit.dpf(1f) * 1500f

    private val longPressRun = Runnable {
        guard("long-press") {
            if (touch == Touch.PENDING && !locked && inDragZoneOrBody()) {
                root?.cancelChildren()
                beginCarry(lastRawX, lastRawY, true)
            }
        }
    }

    private fun inDragZoneOrBody() = true

    private fun resetTouch() {
        handler.removeCallbacks(longPressRun)
        touch = Touch.NONE
        dragging = false; resizing = false
        carryFromPanel = false; carryMagnet = false; carryPanelLocked = false
        vt?.recycle(); vt = null
        card?.animate()?.cancel()
        card?.let { it.scaleX = 1f; it.scaleY = 1f; it.translationZ = 0f }
    }

    private inner class Root : FrameLayout(ctx) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
            try { onTouch(this, ev) } catch (t: Throwable) { fail("touch", t); true }

        fun pass(ev: MotionEvent): Boolean = super.dispatchTouchEvent(ev)

        fun cancelChildren() {
            val n = SystemClock.uptimeMillis()
            val c = MotionEvent.obtain(n, n, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { super.dispatchTouchEvent(c) } finally { c.recycle() }
        }
    }

    private fun onTouch(r: Root, ev: MotionEvent): Boolean {
        val prm = params ?: return r.pass(ev)
        lastRawX = ev.rawX; lastRawY = ev.rawY
        when (ev.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> { onOutside(ev); return r.pass(ev) }
            MotionEvent.ACTION_DOWN -> {
                resetTouch()
                snapAnim?.cancel()
                downRawX = ev.rawX; downRawY = ev.rawY; downLx = ev.x; downLy = ev.y
                winX0 = prm.x; winY0 = prm.y; winW0 = prm.width; winH0 = prm.height
                vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                zone = if (locked) 0 else resizeZoneAt(ev.x, ev.y)
                if (zone != 0) { touch = Touch.RESIZE; resizing = true; return true }
                touch = Touch.PENDING
                if (!locked) handler.postDelayed(longPressRun, longPressMs())
                return r.pass(ev)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!locked && mode == WindowMode.EXPANDED && ev.pointerCount == 2 && (touch == Touch.PENDING || touch == Touch.NONE)) {
                    handler.removeCallbacks(longPressRun)
                    r.cancelChildren()
                    pinchD0 = maxOf(1f, hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1)))
                    winX0 = prm.x; winY0 = prm.y; winW0 = prm.width; winH0 = prm.height
                    touch = Touch.PINCH; resizing = true
                    return true
                }
                return if (touch == Touch.PINCH || touch == Touch.CARRY || touch == Touch.RESIZE) true else r.pass(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                return when (touch) {
                    Touch.PENDING -> {
                        if (hypot(ev.rawX - downRawX, ev.rawY - downRawY) > slop()) {
                            handler.removeCallbacks(longPressRun)
                            if (!locked && inDragZone(downLx, downLy)) {
                                r.cancelChildren()
                                beginCarry(ev.rawX, ev.rawY, false)
                                carryMove(ev.rawX, ev.rawY)
                                true
                            } else { touch = Touch.NONE; r.pass(ev) }
                        } else r.pass(ev)
                    }
                    Touch.CARRY -> { carryMove(ev.rawX, ev.rawY); true }
                    Touch.RESIZE -> { resizeMove(ev); true }
                    Touch.PINCH -> { if (ev.pointerCount >= 2) pinchMove(ev); true }
                    Touch.NONE -> r.pass(ev)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> return if (touch == Touch.PINCH || touch == Touch.CARRY || touch == Touch.RESIZE) true else r.pass(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRun)
                vt?.addMovement(ev)
                val was = touch
                touch = Touch.NONE
                val handled = when (was) {
                    Touch.CARRY -> { endCarry(ev.rawX, ev.rawY, ev.actionMasked == MotionEvent.ACTION_CANCEL); true }
                    Touch.RESIZE, Touch.PINCH -> { endResize(); true }
                    else -> false
                }
                vt?.recycle(); vt = null
                return if (handled) true else r.pass(ev)
            }
        }
        return r.pass(ev)
    }

    private fun onOutside(ev: MotionEvent) {
        if (locked || touch != Touch.NONE || dragging || resizing) return
        guard("outside") {
            when (mode) {
                WindowMode.EXPANDED -> if (store.outsideTapMinimises) setMode(WindowMode.MINIMISED)
                WindowMode.COMPACT -> if (fan?.contains(ev.rawX.toInt(), ev.rawY.toInt()) != true) setMode(WindowMode.MINIMISED)
                else -> {}
            }
        }
    }

    /** Orb: anywhere. Panel: the header. The body keeps its own scrolling and buttons. */
    private fun inDragZone(lx: Float, ly: Float): Boolean {
        if (mode != WindowMode.EXPANDED) return true
        val h = if (headerH > 0) headerH else kit.dp(52)
        return ly < pad + h
    }

    // ---- carry (move) ----

    private fun beginCarry(rawX: Float, rawY: Float, long: Boolean) {
        val prm = params ?: return
        touch = Touch.CARRY
        dragging = true
        carryLong = long
        hideFan()
        carryFromPanel = mode == WindowMode.EXPANDED
        carryPanelLocked = carryFromPanel && store.orbLocked
        carryMagnet = false
        carrySide = if (prm.x + prm.width / 2 > area.safe().centerX()) 1 else 0
        if (carryFromPanel && !carryPanelLocked) {
            // The panel shrinks into the orb under the finger while it is carried.
            mode = WindowMode.MINIMISED
            shapeKey = -1
            render()
            val p2 = params ?: return
            carryDx = p2.width / 2f; carryDy = p2.height / 2f
        } else {
            if (!carryPanelLocked && mode == WindowMode.COMPACT) { mode = WindowMode.MINIMISED; shapeKey = -1; render() }
            val p2 = params ?: return
            carryDx = rawX - p2.x; carryDy = rawY - p2.y
        }
        if (long) root?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (!carryPanelLocked) liftVisual(true)
    }

    private fun liftVisual(on: Boolean) {
        val c = card ?: return
        c.animate().cancel()
        if (on) c.animate().scaleX(1.1f).scaleY(1.1f).translationZ(kit.dpf(5f)).setDuration(animMs(ctx, 120)).start()
        else c.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(animMs(ctx, 140)).start()
    }

    private fun nearestEdge(x: Float, y: Float, s: android.graphics.Rect): Pair<Int, Float> {
        val d = floatArrayOf(x - s.left, s.right - x, y - s.top, s.bottom - y)   // left, right, top, bottom
        var i = 0
        for (k in 1..3) if (d[k] < d[i]) i = k
        return i to d[i]
    }

    private fun carryMove(rawX: Float, rawY: Float) {
        val prm = params ?: return
        val s = area.safe()
        if (carryFromPanel && !carryPanelLocked) {
            val (edge, dist) = nearestEdge(rawX, rawY, s)
            if (!carryMagnet && dist < kit.dpf(36f)) {
                carryMagnet = true; carryEdge = edge
                mode = WindowMode.EXPANDED; shapeKey = -1; render(); liftVisual(true)
            } else if (carryMagnet && dist > kit.dpf(72f)) {
                carryMagnet = false
                mode = WindowMode.MINIMISED; shapeKey = -1; render(); liftVisual(true)
            }
            val p = params ?: return
            if (carryMagnet) {
                val rg = range()
                val hc = kit.dp(26)
                when (carryEdge) {
                    0 -> { p.x = rg.minX; p.y = Geo.clamp((rawY - pad - hc).toInt(), rg.minY, rg.maxY) }
                    1 -> { p.x = rg.maxX; p.y = Geo.clamp((rawY - pad - hc).toInt(), rg.minY, rg.maxY) }
                    2 -> { p.y = rg.minY; p.x = Geo.clamp((rawX - p.width / 2f).toInt(), rg.minX, rg.maxX) }
                    else -> { p.y = rg.maxY; p.x = Geo.clamp((rawX - p.width / 2f).toInt(), rg.minX, rg.maxX) }
                }
                applyLayout()
                card?.let { applyShape(it) }
                return
            }
        }
        val p = params ?: return
        val rg = range()
        var nx = Geo.clamp((rawX - carryDx).toInt(), rg.minX, rg.maxX)
        var ny = Geo.clamp((rawY - carryDy).toInt(), rg.minY, rg.maxY)
        if (store.edgeSnap) {                       // live magnet: the orb goes flat as it meets an edge
            val m = kit.dp(18)
            if (nx - rg.minX < m) nx = rg.minX else if (rg.maxX - nx < m) nx = rg.maxX
            if (ny - rg.minY < m) ny = rg.minY else if (rg.maxY - ny < m) ny = rg.maxY
        }
        if (store.orbLocked) nx = if (carrySide == 0) rg.minX else rg.maxX    // locked: vertical movement only
        p.x = nx; p.y = ny
        applyLayout()
        card?.let { applyShape(it) }
    }

    private fun endCarry(rawX: Float, rawY: Float, cancelled: Boolean) {
        dragging = false
        val t = vt
        var vx = 0f; var vy = 0f
        if (t != null) { t.computeCurrentVelocity(1000); vx = t.xVelocity; vy = t.yVelocity }
        val fast = hypot(vx, vy) > flingSpeed()
        if (carryPanelLocked) {
            store.windowMode = WindowMode.EXPANDED
            savePosition(); card?.let { applyShape(it) }
        } else if (carryFromPanel) {
            val hc = kit.dp(26)
            when {
                carryMagnet -> {
                    mode = WindowMode.EXPANDED
                    store.windowMode = WindowMode.EXPANDED
                    savePosition(); card?.let { applyShape(it) }; liftVisual(false)
                }
                fast && !cancelled -> {          // flicked away: stay minimised as an orb
                    store.windowMode = WindowMode.MINIMISED
                    liftVisual(false)
                    snapOrb(vx, vy)
                }
                else -> {                        // dropped in open space: the window comes back where it was dropped
                    mode = WindowMode.EXPANDED; shapeKey = -1
                    store.windowMode = WindowMode.EXPANDED
                    render()
                    val p = params
                    if (p != null) {
                        val rg = range()
                        p.x = Geo.clamp((rawX - p.width / 2f).toInt(), rg.minX, rg.maxX)
                        p.y = Geo.clamp((rawY - pad - hc).toInt(), rg.minY, rg.maxY)
                        if (store.orbLocked) p.x = if (p.x - rg.minX < rg.maxX - p.x) rg.minX else rg.maxX
                        applyLayout(); savePosition(); card?.let { applyShape(it) }
                    }
                }
            }
        } else {
            store.windowMode = WindowMode.MINIMISED
            liftVisual(false)
            if (store.edgeSnap) snapOrb(if (fast) vx else 0f, if (fast) vy else 0f) else savePosition()
        }
        carryFromPanel = false; carryMagnet = false; carryPanelLocked = false
    }

    /** Settles the orb on the nearest screen edge; a flick picks the edge it is thrown toward. */
    private fun snapOrb(vx: Float, vy: Float) {
        val prm = params ?: return
        val rg = range()
        val cx = prm.x + vx * 0.12f; val cy = prm.y + vy * 0.12f
        val dl = cx - rg.minX; val dr = rg.maxX - cx; val dt = cy - rg.minY; val db = rg.maxY - cy
        val m = minOf(minOf(dl, dr), minOf(dt, db))
        var tx = Geo.clamp(prm.x, rg.minX, rg.maxX); var ty = Geo.clamp(prm.y, rg.minY, rg.maxY)
        if (store.orbLocked) {      // stays on its side: only the height settles
            tx = if (prm.x - rg.minX < rg.maxX - prm.x) rg.minX else rg.maxX
            ty = Geo.clamp((prm.y + vy * 0.12f).toInt(), rg.minY, rg.maxY)
        } else when (m) { dl -> tx = rg.minX; dr -> tx = rg.maxX; dt -> ty = rg.minY; else -> ty = rg.maxY }
        animateTo(tx, ty) { guard("snap") { savePosition(); card?.let { applyShape(it) } } }
    }

    private fun animateTo(tx: Int, ty: Int, done: () -> Unit) {
        val prm = params ?: return
        snapAnim?.cancel()
        if (prm.x == tx && prm.y == ty) { done(); return }
        val x0 = prm.x; val y0 = prm.y
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = animMs(ctx, 220)
        a.interpolator = OvershootInterpolator(0.6f)
        var cancelled = false
        a.addUpdateListener {
            val f = it.animatedValue as Float
            val p = params ?: return@addUpdateListener
            p.x = x0 + ((tx - x0) * f).toInt(); p.y = y0 + ((ty - y0) * f).toInt()
            applyLayout()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (cancelled) return
                val p = params ?: return
                p.x = tx; p.y = ty; applyLayout(); done()
            }
        })
        snapAnim = a
        if (a.duration == 0L) { prm.x = tx; prm.y = ty; applyLayout(); done() } else a.start()
    }

    /** Lock the orb (and the window that opens from it) to the side edge it is on; it then moves only up and down. */
    private fun toggleLock() {
        store.orbLocked = !store.orbLocked
        val prm = params; val rg = if (prm != null) range() else null
        if (store.orbLocked && prm != null && rg != null) {
            debug("orb locked to the ${if (prm.x - rg.minX < rg.maxX - prm.x) "left" else "right"} side")
            animateTo(if (prm.x - rg.minX < rg.maxX - prm.x) rg.minX else rg.maxX, prm.y) { guard("lock") { savePosition(); shapeKey = -1; render() } }
        } else { debug("orb unlocked"); shapeKey = -1; render() }
    }

    private fun debug(msg: String) { if (store.overlayDebug) Core.log(Engine.OVERLAY, "debug: $msg") }

    // ---- resize (edges, corners, pinch) ----

    private fun resizeZoneAt(x: Float, y: Float): Int {
        val prm = params ?: return 0
        if (mode != WindowMode.EXPANDED) return 0
        val edge = kit.dpf(EDGE_ZONE.toFloat()); val corner = kit.dpf(CORNER_ZONE.toFloat())
        val left = x - pad; val right = (prm.width - pad) - x; val top = y - pad; val bottom = (prm.height - pad) - y
        val rg = range()
        val dockLeft = store.orbLocked && prm.x <= rg.minX + 2
        val dockRight = store.orbLocked && prm.x >= rg.maxX - 2
        var z = 0
        if (left < corner && !dockLeft) z = z or L
        if (right < corner && !dockRight) z = z or RIGHT_EDGE
        if (bottom < corner) z = z or B
        if (top < kit.dpf(18f)) z = z or T
        // corners need both an x and a y zone; edges only need their own
        val hasX = z and (L or RIGHT_EDGE) != 0
        return when {
            hasX && (z and (B or T) != 0) -> z and (L or RIGHT_EDGE or B or T)
            else -> {
                var e = 0
                if (left < edge && !dockLeft) e = e or L
                if (right < edge && !dockRight) e = e or RIGHT_EDGE
                if (bottom < edge) e = e or B
                e
            }
        }
    }

    private fun limits(): FloatArray {
        val s = area.safe()
        return floatArrayOf(
            minOf(kit.dp(MIN_W), s.width()).toFloat(), s.width().toFloat(),
            minOf(kit.dp(MIN_H), s.height()).toFloat(), s.height().toFloat()
        )
    }

    private fun applySize(nw: Int, nh: Int, nx: Int, ny: Int) {
        val prm = params ?: return
        prm.width = nw + 2 * pad; prm.height = nh + 2 * pad
        val rg = range()
        prm.x = Geo.clamp(nx, rg.minX, rg.maxX); prm.y = Geo.clamp(ny, rg.minY, rg.maxY)
        applyLayout()
    }

    private fun resizeMove(ev: MotionEvent) {
        val dx = ev.rawX - downRawX; val dy = ev.rawY - downRawY
        val w0 = (winW0 - 2 * pad).toFloat(); val h0 = (winH0 - 2 * pad).toFloat()
        val lim = limits()
        val isCorner = (zone and (L or RIGHT_EDGE)) != 0 && (zone and (B or T)) != 0
        if (isCorner) {
            val sx = if (zone and RIGHT_EDGE != 0) 1 else -1
            val sy = if (zone and B != 0) 1 else -1
            val (lo, hi) = Geo.scaleLimits(w0, h0, lim[0], lim[1], lim[2], lim[3])
            val sc = Geo.clamp(Geo.cornerScale(dx, dy, sx, sy, w0, h0), lo, hi)
            val nw = (w0 * sc).toInt(); val nh = (h0 * sc).toInt()
            val nx = if (zone and L != 0) winX0 + (winW0 - (nw + 2 * pad)) else winX0
            val ny = if (zone and T != 0) winY0 + (winH0 - (nh + 2 * pad)) else winY0
            applySize(nw, nh, nx, ny)
        } else {
            var nw = w0
            if (zone and RIGHT_EDGE != 0) nw = w0 + dx
            if (zone and L != 0) nw = w0 - dx
            nw = Geo.clamp(nw, lim[0], lim[1])
            val nh = if (zone and B != 0) Geo.clamp(h0 + dy, lim[2], lim[3]) else h0
            val nx = if (zone and L != 0) winX0 + (winW0 - (nw.toInt() + 2 * pad)) else winX0
            applySize(nw.toInt(), nh.toInt(), nx, winY0)
        }
    }

    private fun pinchMove(ev: MotionEvent) {
        val d = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
        val w0 = (winW0 - 2 * pad).toFloat(); val h0 = (winH0 - 2 * pad).toFloat()
        val lim = limits()
        val (lo, hi) = Geo.scaleLimits(w0, h0, lim[0], lim[1], lim[2], lim[3])
        val sc = Geo.clamp(d / pinchD0, lo, hi)
        val nw = (w0 * sc).toInt(); val nh = (h0 * sc).toInt()
        applySize(nw, nh, winX0 + (winW0 - (nw + 2 * pad)) / 2, winY0 + (winH0 - (nh + 2 * pad)) / 2)
    }

    private fun endResize() {
        resizing = false
        val prm = params ?: return
        store.panelWidthDp = ((prm.width - 2 * pad) / kit.dpf(1f)).toInt()
        store.panelHeightDp = ((prm.height - 2 * pad) / kit.dpf(1f)).toInt()
        savePosition()
    }

    // ------------------------------------------------------------------ tools

    private class Tool(
        val id: String, val label: String, val icon: Int, val enabled: Boolean, val reason: String?,
        val active: Boolean, val danger: Boolean, val group: Int
    )

    private fun tools(): List<Tool> {
        val s = store
        val capOn = s.engineEnabled(Engine.CAPTURE)
        val a11yOn = s.engineEnabled(Engine.ACCESSIBILITY) && Core.accessibilityConnected.value
        val rec = Core.recording.value
        val obs = Core.observing.value
        return s.overlayTools.mapNotNull { id ->
            when (id) {
                "screenshot" -> Tool(id, "Screenshot", R.drawable.ic_camera, capOn, "Enable the Capture Engine first", false, false, 0)
                "record" -> Tool(id, if (rec) "Stop recording" else "Record", if (rec) R.drawable.ic_stop else R.drawable.ic_video,
                    capOn || rec, "Enable the Capture Engine first", rec, rec, 0)
                "observe" -> Tool(id, if (obs) "Stop observing" else "Observe", R.drawable.ic_eye,
                    a11yOn || obs, "Enable the Accessibility Engine first", obs, false, 1)
                "inspector" -> Tool(id, "Inspect screen", R.drawable.ic_inspect, a11yOn, "Enable the Accessibility Engine first", false, false, 1)
                "flows" -> Tool(id, "Flows", R.drawable.ic_flow, true, null, Core.activeWorkflowId.value != null, false, 2)
                "app" -> Tool(id, "Open Avoenix", R.drawable.ic_app, true, null, false, false, 2)
                "close" -> Tool(id, "Turn off overlay", R.drawable.ic_power, true, null, false, false, 2)
                "lock" -> Tool(id, "Lock overlay", R.drawable.ic_lock, true, null, false, false, 2)
                else -> null
            }
        }
    }

    private fun collapseAfter() { if (store.collapseAfterAction) setMode(WindowMode.MINIMISED) }

    private fun invoke(t: Tool) {
        guard("tool ${t.id}") {
            if (!t.enabled) { host.toast(t.reason ?: "Unavailable"); return }
            when (t.id) {
                "flows" -> { tab = 1; if (mode != WindowMode.EXPANDED) setMode(WindowMode.EXPANDED) else render() }
                "app" -> { host.onOpenApp(null); collapseAfter() }
                "lock" -> { host.onTool("lock") }
                "close" -> { host.onTool("close") }
                else -> { host.onTool(t.id); collapseAfter() }
            }
        }
    }

    private fun statusLine(): String {
        val wf = Core.workflows.value.firstOrNull { it.id == Core.activeWorkflowId.value }
        return when {
            Core.recording.value -> "Recording"
            wf != null -> "Running: ${wf.name}"
            Core.observing.value -> if (Core.observationPaused.value) "Observation paused" else "Observing"
            else -> "Ready"
        }
    }

    private fun activityColor(): Int? = when {
        Core.recording.value -> kit.p.danger
        Core.activeWorkflowId.value != null -> kit.p.accent
        Core.observing.value -> kit.p.ok
        else -> null
    }

    // ------------------------------------------------------------------ content: orb

    private fun buildOrb(): View {
        val p = kit.p
        val c = FrameLayout(ctx)
        val open = mode == WindowMode.COMPACT
        val iconDp = (if (open) 20 else store.iconSizeDp.coerceIn(18, 30)).coerceAtMost((orbPx() / kit.dpf(1f) * 0.58f).toInt().coerceAtLeast(12))
        c.addView(kit.icon(if (open) R.drawable.ic_close else R.drawable.ic_logo, p.text, iconDp))
        if (locked) {
            c.addView(kit.icon(R.drawable.ic_lock, p.muted, 12).apply {
                layoutParams = FrameLayout.LayoutParams(kit.dp(12), kit.dp(12), Gravity.BOTTOM or Gravity.END).apply { rightMargin = kit.dp(7); bottomMargin = kit.dp(7) }
            })
        }
        c.contentDescription = when {
            locked -> "Avoenix overlay, locked. Unlock from the notification."
            open -> "Close quick actions"
            else -> "Avoenix overlay. ${statusLine()}. Tap for quick actions, press and hold to move."
        }
        if (!locked) { c.isClickable = true; c.setOnClickListener { guard("tap") { toggleOpen() } } }
        if (Core.recording.value && animMs(ctx, 1) > 0) {
            pulse = android.animation.ObjectAnimator.ofFloat(c, "alpha", c.alpha.coerceAtLeast(0.6f), 0.55f).apply {
                duration = 700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            }
        }
        return c
    }

    // ------------------------------------------------------------------ content: panel

    private fun buildPanel(): View {
        val p = kit.p
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(14), kit.dp(6), kit.dp(EDGE_ZONE + 8), kit.dp(6))
            contentDescription = "Avoenix window header. Drag to move."
            addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ -> headerH = b - t }
        }
        val dot = activityColor()
        val titleBlock = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            contentDescription = "Open Avoenix"
            isClickable = true
            setOnClickListener { guard("title") { host.onOpenApp(null); collapseAfter() } }
        }
        titleBlock.addView(kit.text("Avoenix", Kit.Style.TITLE))
        titleBlock.addView(kit.text(statusLine(), Kit.Style.STATUS, dot ?: p.muted).apply { setPadding(0, kit.dp(2), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        header.addView(titleBlock)
        header.addView(kit.iconButton(if (store.orbLocked) R.drawable.ic_float else R.drawable.ic_dock,
            if (store.orbLocked) "Unlock from side" else "Lock to a side", p.muted, 18, 36) { guard("lock") { toggleLock() } })
        header.addView(kit.iconButton(R.drawable.ic_collapse, "Quick actions", p.muted, 18, 36) { guard("fan") { setMode(WindowMode.COMPACT) } })
        header.addView(kit.iconButton(R.drawable.ic_minimize, "Minimise to orb", p.muted, 18, 36) { guard("min") { setMode(WindowMode.MINIMISED) } })
        header.addView(kit.iconButton(R.drawable.ic_close, "Hide overlay", p.muted, 18, 36) { guard("close") { host.onClose() } })
        col.addView(header)

        col.addView(segmented(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = kit.dp(14); rightMargin = kit.dp(14); bottomMargin = kit.dp(4)
        })

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14), kit.dp(4), kit.dp(14), kit.dp(18)) }
        when (tab) { 0 -> fillTools(body); 1 -> fillFlows(body); else -> fillStatus(body) }
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(body) }
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        if (Core.activeWorkflowId.value != null) {
            val stop = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                background = kit.ripple(p.danger, kit.uniform(kit.dpf(10f)))
                isClickable = true; contentDescription = "Emergency stop"
                setOnClickListener { host.onEmergencyStop() }
            }
            stop.addView(kit.icon(R.drawable.ic_stop, Color.WHITE, 18).apply { layoutParams = LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)).apply { rightMargin = kit.dp(8) } })
            stop.addView(kit.text("Emergency stop", Kit.Style.ACTION, Color.WHITE))
            col.addView(stop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(44)).apply {
                leftMargin = kit.dp(14); rightMargin = kit.dp(14); bottomMargin = kit.dp(14)
            })
        }
        return col
    }

    private fun segmented(): View {
        val p = kit.p
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = kit.shape(p.raised, kit.uniform(kit.dpf(10f)))
            setPadding(kit.dp(3), kit.dp(3), kit.dp(3), kit.dp(3))
        }
        listOf("Tools", "Flows", "Status").forEachIndexed { i, label ->
            val sel = i == tab
            row.addView(kit.text(label, Kit.Style.ACTION, if (sel) p.text else p.muted).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, kit.dp(32), 1f)
                background = if (sel) kit.shape(p.raisedHigh, kit.uniform(kit.dpf(8f))) else kit.ripple(Color.TRANSPARENT, kit.uniform(kit.dpf(8f)))
                contentDescription = label + if (sel) ", selected" else ""
                isClickable = true
                setOnClickListener { guard("tab") { if (tab != i) { tab = i; render() } } }
            })
        }
        return row
    }

    private fun fillTools(body: LinearLayout) {
        val all = tools()
        val groups = listOf(0 to "Capture", 1 to "Observe", 2 to "Avoenix")
        for ((g, name) in groups) {
            val list = all.filter { it.group == g }
            if (list.isEmpty()) continue
            body.addView(kit.text(name, Kit.Style.LABEL, kit.p.muted).apply { setPadding(kit.dp(2), kit.dp(10), 0, kit.dp(6)) })
            list.chunked(2).forEach { pair ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEachIndexed { idx, t ->
                    row.addView(tile(t), LinearLayout.LayoutParams(0, kit.dp(72), 1f).apply {
                        if (idx == 0 && pair.size == 2) rightMargin = kit.dp(4)
                        if (idx == 1) leftMargin = kit.dp(4)
                        bottomMargin = kit.dp(8)
                    })
                }
                if (pair.size == 1) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                body.addView(row)
            }
        }
        if (all.isEmpty()) body.addView(kit.text("No tools are visible. Choose tools in Overlay Studio.", Kit.Style.BODY, kit.p.muted))
    }

    private fun tile(t: Tool): View {
        val p = kit.p
        val fill = if (t.active) (if (t.danger) (p.danger and 0x00FFFFFF) or 0x33000000 else p.raisedHigh) else p.raised
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(kit.dp(10), kit.dp(8), kit.dp(10), kit.dp(8))
            background = kit.ripple(fill, kit.uniform(kit.dpf(minOf(store.cornerRadiusDp * 0.6f, 14f))))
            alpha = if (t.enabled) 1f else 0.45f
            isClickable = true; isFocusable = true
            contentDescription = t.label + if (!t.enabled) ", unavailable" else ""
            addView(kit.icon(t.icon, if (t.active && t.danger) p.danger else p.text, store.iconSizeDp).apply {
                layoutParams = LinearLayout.LayoutParams(kit.dp(store.iconSizeDp), kit.dp(store.iconSizeDp)).apply { bottomMargin = kit.dp(6); gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(kit.text(t.label, Kit.Style.ACTION, if (t.active && t.danger) p.danger else p.text).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            setOnClickListener { invoke(t) }
        }
    }

    private fun fillFlows(body: LinearLayout) {
        val p = kit.p
        val autoOn = store.engineEnabled(Engine.AUTOMATION)
        val list = Core.workflows.value
        if (!autoOn) body.addView(kit.text("Automation Engine is off.", Kit.Style.BODY, p.warn).apply { setPadding(0, kit.dp(8), 0, kit.dp(8)) })
        if (list.isEmpty()) {
            body.addView(kit.text("No flows yet", Kit.Style.TITLE).apply { setPadding(0, kit.dp(12), 0, kit.dp(4)) })
            body.addView(kit.text("Build one in Automation Studio, then run it from here.", Kit.Style.BODY, p.muted))
            body.addView(pillButton("Open Automation") { host.onOpenApp("AUTOMATION"); collapseAfter() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(40)).apply { topMargin = kit.dp(12) })
            return
        }
        list.forEach { w ->
            val running = Core.activeWorkflowId.value == w.id
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = kit.shape(p.raised, kit.uniform(kit.dpf(10f)))
                setPadding(kit.dp(12), kit.dp(6), kit.dp(4), kit.dp(6))
            }
            val tb = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            tb.addView(kit.text(w.name, Kit.Style.ACTION).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            tb.addView(kit.text(if (running) "Running" else w.trigger.label, Kit.Style.STATUS, if (running) p.accent else p.muted).apply { setPadding(0, kit.dp(2), 0, 0) })
            row.addView(tb)
            row.addView(kit.iconButton(if (running) R.drawable.ic_stop else R.drawable.ic_play, if (running) "Stop ${w.name}" else "Run ${w.name}",
                if (running) p.danger else p.text, 20, 44) {
                if (running) host.onEmergencyStop()
                else if (!autoOn) host.toast("Enable the Automation Engine first")
                else { host.onRunWorkflow(w.id); collapseAfter() }
            }.apply { alpha = if (autoOn || running) 1f else 0.4f })
            body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.dp(6) })
        }
    }

    private fun pillButton(label: String, onClick: () -> Unit): View {
        val p = kit.p
        return kit.text(label, Kit.Style.ACTION, p.onAccent).apply {
            gravity = Gravity.CENTER
            setPadding(kit.dp(16), 0, kit.dp(16), 0)
            background = kit.ripple(p.accent, kit.uniform(kit.dpf(20f)))
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun fillStatus(body: LinearLayout) {
        val p = kit.p
        body.addView(kit.text("Engines", Kit.Style.LABEL, p.muted).apply { setPadding(kit.dp(2), kit.dp(10), 0, kit.dp(6)) })
        Engine.entries.forEach { e ->
            val st = Core.status(ctx, e)
            val (txt, col) = when (st) {
                EngineStatus.ENABLED -> "On" to p.ok
                EngineStatus.DISABLED -> "Off" to p.muted
                EngineStatus.AUTH_REQUIRED -> "Needs permission" to p.warn
                EngineStatus.UNAVAILABLE -> "Unavailable" to p.danger
            }
            body.addView(statusRow(e.label.removeSuffix(" Engine"), txt, col))
        }
        body.addView(kit.text("Now", Kit.Style.LABEL, p.muted).apply { setPadding(kit.dp(2), kit.dp(14), 0, kit.dp(6)) })
        body.addView(statusRow("Observation", if (!Core.observing.value) "Off" else if (Core.observationPaused.value) "Paused" else "Running",
            if (Core.observing.value) p.ok else p.muted))
        body.addView(statusRow("Recording", if (Core.recording.value) "On" else "Off", if (Core.recording.value) p.danger else p.muted))
        val wf = Core.workflows.value.firstOrNull { it.id == Core.activeWorkflowId.value }
        body.addView(statusRow("Flow", wf?.name ?: "Idle", if (wf != null) p.accent else p.muted))
    }

    private fun statusRow(name: String, value: String, valueColor: Int): View {
        val p = kit.p
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(2), kit.dp(7), kit.dp(2), kit.dp(7))
            addView(kit.text(name, Kit.Style.BODY, p.text).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            addView(View(ctx).apply {
                background = kit.shape(valueColor, kit.uniform(kit.dpf(4f)))
                layoutParams = LinearLayout.LayoutParams(kit.dp(8), kit.dp(8)).apply { rightMargin = kit.dp(8) }
            })
            addView(kit.text(value, Kit.Style.STATUS, p.muted))
        }
    }

    companion object {
        const val SHADOW_PAD = 14
        const val MIN_W = 272
        const val MIN_H = 280
        const val EDGE_ZONE = 14
        const val CORNER_ZONE = 26
        private const val L = 1
        private const val RIGHT_EDGE = 2
        private const val B = 4
        private const val T = 8
    }
}

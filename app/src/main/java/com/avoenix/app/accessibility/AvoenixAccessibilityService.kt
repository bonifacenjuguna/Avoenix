package com.avoenix.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import com.avoenix.app.core.*

/**
 * Accessibility Engine. Only reads events/content from apps the user selected,
 * and only collects the data categories the user allowed.
 */
class AvoenixAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Core.init(this)
        Core.accessibilityConnected.value = true
        Core.log(Engine.ACCESSIBILITY, "Accessibility service connected")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        Core.accessibilityConnected.value = false
        Core.observing.value = false
        Core.log(Engine.ACCESSIBILITY, "Accessibility service disconnected", Severity.WARNING)
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    private val chord = VolumeChord()

    /**
     * The volume-keys emergency stop: pressing both volume keys together stops a running flow. Only while a flow is running and only if the
     * person left this on in Settings; at any other time every key goes straight through untouched, and key presses are never stored.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (!Core.store.stopOnVolumeKeys || Core.activeWorkflowId.value == null) return false
        val both = chord.onKey(code == KeyEvent.KEYCODE_VOLUME_UP, event.action == KeyEvent.ACTION_DOWN, SystemClock.elapsedRealtime())
        if (both) {
            Core.log(Engine.ACCESSIBILITY, "Both volume keys pressed: stopping the flow", Severity.WARNING)
            Core.emit(CoreEvent.EmergencyStop)
            return true
        }
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val store = Core.store
        if (!store.engineEnabled(Engine.ACCESSIBILITY)) return
        if (pkg !in store.selectedApps) return   // strictly limited to user-selected apps

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && Core.foregroundPackage.value != pkg) {
            Core.foregroundPackage.value = pkg
            Core.emit(CoreEvent.AppChanged(pkg))
        }

        val typeName = AccessibilityEvent.eventTypeToString(event.eventType)
        // Texts used by automation triggers (not stored unless observation is on).
        val live = collectTexts(rootInActiveWindow, pkg)
        Core.emit(CoreEvent.UiEvent(pkg, typeName, live))

        if (Core.observing.value && !Core.observationPaused.value &&
            "OBSERVE" in store.appCapabilities(pkg)
        ) {
            val cats = store.categories
            val texts = if (DataCategory.TEXT in cats || DataCategory.DESCRIPTIONS in cats) live else emptyList()
            Core.addObservation(
                Observation(
                    time = if (DataCategory.TIMESTAMPS in cats) System.currentTimeMillis() else 0L,
                    packageName = pkg,
                    eventType = if (DataCategory.ROLES in cats) typeName else "EVENT",
                    texts = texts.take(40)
                )
            )
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun collectTexts(root: AccessibilityNodeInfo?, pkg: String): List<String> {
        root ?: return emptyList()
        if (root.packageName?.toString() != pkg) return emptyList()
        val out = LinkedHashSet<String>()
        val cats = Core.store.categories
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            n ?: return
            if (depth > 40 || out.size > 120) return
            if (!n.isVisibleToUser) return
            if (n.isPassword) return   // never read password fields
            if (DataCategory.TEXT in cats) n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it.take(200)) }
            if (DataCategory.DESCRIPTIONS in cats) n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it.take(200)) }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out.toList()
    }

    fun snapshotTree(): List<UiNode> {
        val root = rootInActiveWindow ?: return emptyList()
        val pkg = root.packageName?.toString() ?: return emptyList()
        if (pkg == packageName) return emptyList()
        if (pkg !in Core.store.selectedApps) return emptyList()   // inspector respects the selected-app scope
        val out = ArrayList<UiNode>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            n ?: return
            if (depth > 30 || out.size > 400) return
            val r = Rect(); n.getBoundsInScreen(r)
            out.add(
                UiNode(
                    depth, n.className?.toString()?.substringAfterLast('.') ?: "?",
                    if (n.isPassword) "••••" else n.text?.toString()?.take(80),
                    n.contentDescription?.toString()?.take(80),
                    n.viewIdResourceName, n.isClickable, n.isScrollable, r.flattenToString()
                )
            )
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    fun findNode(selector: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() !in Core.store.selectedApps) return null
        if (selector.isBlank()) return null
        root.findAccessibilityNodeInfosByViewId(selector).firstOrNull()?.let { return it }
        root.findAccessibilityNodeInfosByText(selector).firstOrNull { it.text?.toString() == selector || it.contentDescription?.toString() == selector }?.let { return it }
        return root.findAccessibilityNodeInfosByText(selector).firstOrNull()
    }

    fun clickNode(selector: String): Boolean {
        var n: AccessibilityNodeInfo? = findNode(selector) ?: return false
        while (n != null && !n.isClickable) n = n.parent
        return n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    fun scrollNode(selector: String, forward: Boolean): Boolean {
        var n: AccessibilityNodeInfo? = if (selector.isBlank()) rootInActiveWindow else findNode(selector)
        while (n != null && !n.isScrollable) n = n.parent
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return n?.performAction(action) ?: false
    }

    fun activePackage(): String = rootInActiveWindow?.packageName?.toString() ?: ""

    companion object {
        @Volatile var instance: AvoenixAccessibilityService? = null
    }
}

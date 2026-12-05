package com.avoenix.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.fragment.app.FragmentActivity
import com.avoenix.app.R
import com.avoenix.app.automation.AutomationEngine
import com.avoenix.app.core.Core
import com.avoenix.app.core.Haptic
import com.avoenix.app.core.Haptics
import com.avoenix.app.core.Workflow
import com.avoenix.app.security.AppLock
import com.avoenix.app.security.AuthLevel

/**
 * Home-screen shortcuts and the home-screen widget for starred flows. Starring a flow (the star on the flow list) puts it on the widget
 * (up to three) and in the long-press menu of the Avoenix icon (up to four). Both only start a flow the person starred; a Protected flow
 * asks for the fingerprint, face or screen lock first, and so does anything else when the guard for tiles and shortcuts is on.
 */
object FlowShortcuts {
    const val ACTION_RUN = "com.avoenix.app.RUN_FLOW"
    const val EXTRA_ID = "flow_id"
    const val MAX_SHORTCUTS = 4
    private val BUTTONS = intArrayOf(R.id.widget_b1, R.id.widget_b2, R.id.widget_b3)

    private fun starred(): List<Workflow> = Core.workflows.value.filter { it.favorite }.sortedBy { it.name.lowercase() }

    /** Brings the widget and the long-press shortcuts in line with the starred flows. Safe to call as often as needed. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        runCatching {
            val flows = starred()
            val shortcuts = flows.take(MAX_SHORTCUTS).map { w ->
                ShortcutInfoCompat.Builder(app, "flow_" + w.id)
                    .setShortLabel(w.name.take(20).ifBlank { "Flow" }).setLongLabel(w.name.take(40).ifBlank { "Flow" })
                    .setIcon(IconCompat.createWithResource(app, R.drawable.ic_flow))
                    .setIntent(runIntent(app, w.id)).build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(app, shortcuts)
        }
        runCatching {
            val mgr = AppWidgetManager.getInstance(app)
            val ids = mgr.getAppWidgetIds(ComponentName(app, FlowWidgetProvider::class.java))
            if (ids.isNotEmpty()) ids.forEach { mgr.updateAppWidget(it, views(app)) }
        }
    }

    fun runIntent(ctx: Context, flowId: String) = Intent(ctx, RunFlowActivity::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ID, flowId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

    fun views(ctx: Context): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_flows)
        val flows = starred().take(BUTTONS.size)
        rv.setViewVisibility(R.id.widget_empty, if (flows.isEmpty()) View.VISIBLE else View.GONE)
        BUTTONS.forEachIndexed { i, id ->
            val w = flows.getOrNull(i)
            if (w == null) rv.setViewVisibility(id, View.GONE)
            else {
                rv.setViewVisibility(id, View.VISIBLE)
                rv.setTextViewText(id, "▶  " + w.name.take(28).ifBlank { "Flow" })
                rv.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, w.id.hashCode(), runIntent(ctx, w.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
        return rv
    }
}

/** The widget. It lists the starred flows as buttons. */
class FlowWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Core.init(context)
        ids.forEach { manager.updateAppWidget(it, FlowShortcuts.views(context)) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle?) {
        Core.init(context)
        manager.updateAppWidget(id, FlowShortcuts.views(context))
    }
}

/**
 * A see-through screen that starts one flow for a widget button or a shortcut, then closes. Runs the flow only if the Automation Engine is
 * on and the flow is valid, and says so in a short message when it cannot.
 */
class RunFlowActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.init(this)
        val w = intent?.takeIf { it.action == FlowShortcuts.ACTION_RUN }?.getStringExtra(FlowShortcuts.EXTRA_ID)?.let { id -> Core.workflows.value.firstOrNull { it.id == id } }
        if (w == null || savedInstanceState != null) { finish(); return }
        val level = if (w.guarded) AuthLevel.FLOW else AuthLevel.ENTRY
        if (AppLock.needsAuth(level)) {
            AppLock.authenticate(this, "Run \"${w.name}\"", "Confirm it is you") { ok -> if (ok) start(w); finish() }
        } else { start(w); finish() }
    }

    private fun start(w: Workflow) {
        val app = applicationContext
        AutomationEngine.start(app)
        val problem = AutomationEngine.validate(w)
        if (problem != null) { Toast.makeText(app, "${w.name}: $problem", Toast.LENGTH_LONG).show(); return }
        Haptics.play(app, Haptic.CLICK)
        AutomationEngine.run(w, manual = true)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

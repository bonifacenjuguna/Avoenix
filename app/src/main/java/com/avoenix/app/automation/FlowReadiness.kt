package com.avoenix.app.automation

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.avoenix.app.accessibility.AvoenixAccessibilityService
import com.avoenix.app.core.Core
import com.avoenix.app.schedule.ExecOutcome
import com.avoenix.app.schedule.FlowTraits
import com.avoenix.app.schedule.Preflight
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Whether a flow can run right now, and the one way to run it unattended. Shared by the Scheduler and by Notification Rules so
 * both apply identical checks. It adds nothing to how flows execute: running always goes through [AutomationEngine.run].
 */
object FlowReadiness {

    /** Checks what the engine itself checks, plus what only matters when nobody is looking at the screen. */
    suspend fun check(ctx: Context, flowId: String): Preflight {
        val w = Core.workflows.value.firstOrNull { it.id == flowId } ?: return Preflight.Fail("The flow no longer exists.", false)

        // After the process was restarted the accessibility service can take a few seconds to reconnect. Give it a moment.
        if (Core.isAccessibilityEnabled(ctx) && AvoenixAccessibilityService.instance == null) {
            var waited = 0
            while (AvoenixAccessibilityService.instance == null && waited < 20_000) { delay(500); waited += 500 }
        }
        val engine = AutomationEngine.validate(w)
        if (engine != null) {
            val transient = engine.startsWith("Accessibility service is not connected") && Core.isAccessibilityEnabled(ctx)
            val friendly = when {
                engine == "Automation Engine is disabled" -> "The Automation Engine is switched off. Turn it on in the Permission Centre."
                engine.startsWith("Accessibility service is not connected") ->
                    if (Core.isAccessibilityEnabled(ctx)) "The accessibility service did not reconnect in time." else "The Accessibility Engine is off. Turn it on in the Permission Centre."
                else -> engine
            }
            return Preflight.Fail(friendly, transient)
        }
        if (FlowTraits.launchesApps(w) && Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(ctx))
            return Preflight.Fail("Opening an app from the background needs “Display over other apps”. Allow it in the Permission Centre.", false)
        if (FlowTraits.screenshots(w) && !Core.projectionReady.value)
            return Preflight.Fail("Screenshots need an active capture session. Android asks for permission each session, so take one screenshot first.", false)
        return Preflight.Ok
    }

    /** Runs the flow through the Automation Engine and waits for its outcome, never longer than the flow's own timeout plus a margin. */
    suspend fun execute(flowId: String): ExecOutcome {
        val w = Core.workflows.value.firstOrNull { it.id == flowId } ?: return ExecOutcome(false, false, "The flow no longer exists.")
        val done = CompletableDeferred<RunOutcome>()
        // manual = true so the trigger run-count cap does not apply: whoever asked for this run has already decided it should happen.
        AutomationEngine.run(w, manual = true) { done.complete(it) }
        return try {
            val o = withTimeout(w.timeoutMs + 20_000) { done.await() }
            ExecOutcome(o.started, o.success, o.detail, o.busy)
        } catch (e: TimeoutCancellationException) {
            AutomationEngine.stopCurrent("Timed out while running unattended")
            ExecOutcome(true, false, "Timed out after ${w.timeoutMs / 1000}s")
        }
    }
}

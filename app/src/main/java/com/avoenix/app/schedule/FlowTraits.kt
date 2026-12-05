package com.avoenix.app.schedule

import com.avoenix.app.core.*

/** What kind of work a flow does, and so what a scheduled run needs from the phone. */
object FlowTraits {
    private val UI = setOf(
        ActionType.CLICK, ActionType.SCROLL_FORWARD, ActionType.SCROLL_BACKWARD,
        ActionType.LAUNCH_APP, ActionType.SCREENSHOT, ActionType.BACK, ActionType.HOME,
        ActionType.READ_TEXT, ActionType.READ_OCR
    )

    /** True when the flow acts on the screen (taps, scrolls, opens apps, screenshots) and so needs the phone awake and unlocked. */
    fun needsUi(w: Workflow) = w.allSteps().any { it.action in UI } || w.hasConditions()
    fun launchesApps(w: Workflow) = w.allSteps().any { it.action == ActionType.LAUNCH_APP }
    fun screenshots(w: Workflow) = w.allSteps().any { it.action == ActionType.SCREENSHOT }
}

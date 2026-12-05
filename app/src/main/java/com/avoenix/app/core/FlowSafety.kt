package com.avoenix.app.core

/** What a safety review says about a flow, most serious first. */
enum class SafetyLevel { INFO, CAUTION, WARNING }

class SafetyNote(val level: SafetyLevel, val text: String)

/**
 * The safety review shown before a shared flow is imported. It reads the flow and says in plain words what it would do.
 * It never runs anything. It cannot prove a flow is safe; it points out what to look at. Pure Kotlin, unit-tested.
 */
object FlowSafety {
    /** Words on a button that often mean money moves, something is sent or something is deleted. */
    val RISKY_WORDS = listOf(
        "pay", "buy", "purchase", "order", "checkout", "transfer", "send", "confirm", "delete", "remove", "uninstall",
        "erase", "reset", "withdraw", "donate", "subscribe", "install", "sign out", "log out", "unlock"
    )

    fun review(w: Workflow): List<SafetyNote> {
        val out = ArrayList<SafetyNote>()
        val steps = w.allSteps()

        if (w.trigger != TriggerType.MANUAL) {
            out += SafetyNote(SafetyLevel.CAUTION,
                "It starts by itself (${w.trigger.label.lowercase()}) once it is switched on. Imported flows arrive switched off, so you decide when.")
            if (w.maxRuns <= 0) out += SafetyNote(SafetyLevel.CAUTION, "It has no limit on how many times it may start by itself.")
        }

        val apps = linkedSetOf<String>()
        if (w.targetPackage.isNotBlank()) apps += w.targetPackage
        steps.filter { it.action == ActionType.LAUNCH_APP && it.target.isNotBlank() }.forEach { apps += it.target }
        if (apps.isNotEmpty()) out += SafetyNote(SafetyLevel.INFO, "It works in: ${apps.joinToString(", ")}.")

        val clicks = steps.filter { it.action == ActionType.CLICK }
        if (clicks.isNotEmpty()) out += SafetyNote(SafetyLevel.INFO, "It taps ${clicks.size} thing${if (clicks.size == 1) "" else "s"} on screen.")

        val risky = clicks.map { it.target.trim() }.filter { t -> t.isNotEmpty() && RISKY_WORDS.any { t.contains(it, ignoreCase = true) } }.distinct()
        if (risky.isNotEmpty()) out += SafetyNote(SafetyLevel.WARNING,
            "It taps ${risky.take(4).joinToString(", ") { "\"$it\"" }}, words that often confirm a payment, a message or a deletion. Check what they do in the app.")

        if (steps.any { it.action == ActionType.SCREENSHOT }) out += SafetyNote(SafetyLevel.CAUTION, "It takes screenshots and saves them to your Library.")
        if (steps.any { it.action == ActionType.READ_TEXT || it.action == ActionType.READ_OCR })
            out += SafetyNote(SafetyLevel.CAUTION, "It reads text from the screen into variables while it runs. Variables are never saved.")
        if (w.trigger == TriggerType.LOCATION_ARRIVE || w.trigger == TriggerType.LOCATION_LEAVE)
            out += SafetyNote(SafetyLevel.CAUTION, "It uses a place on the map as its trigger, so it needs location permission to start by itself.")
        if (w.timeoutMs > 10 * 60_000L) out += SafetyNote(SafetyLevel.CAUTION, "It may run for more than ${w.timeoutMs / 60_000L} minutes in one go.")
        if (w.guarded) out += SafetyNote(SafetyLevel.INFO, "It is marked Protected: running or editing it asks for your fingerprint or screen lock.")
        if (steps.isEmpty()) out += SafetyNote(SafetyLevel.INFO, "It has no steps yet.")

        if (out.none { it.level != SafetyLevel.INFO })
            out += SafetyNote(SafetyLevel.INFO, "Nothing risky stood out. You are still the one who decides to run it.")
        return out.sortedByDescending { it.level.ordinal }
    }

    /** The most serious level in a review, so the screen can colour its heading. */
    fun worst(notes: List<SafetyNote>): SafetyLevel = notes.maxByOrNull { it.level.ordinal }?.level ?: SafetyLevel.INFO
}

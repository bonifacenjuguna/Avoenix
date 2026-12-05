package com.avoenix.app.security

import android.os.SystemClock
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import com.avoenix.app.core.Core
import com.avoenix.app.core.Haptic
import com.avoenix.app.core.Haptics
import kotlinx.coroutines.flow.MutableStateFlow

/** What a check is being asked for. It decides how long an earlier successful check still counts. */
enum class AuthLevel {
    /** Overlay, tiles, widgets, shortcuts: covered for as long as the auto-lock time. */
    ENTRY,
    /** A sensitive action inside the app: covered for a few seconds only. */
    STEP,
    /** A protected flow: covered for a few seconds only, and asked for even if the app lock is off. */
    FLOW
}

/**
 * The app lock. It holds whether the app is locked right now, when it was last left and last unlocked, and runs the checks.
 * What is allowed when is in [LockPolicy]. The fingerprint / face / screen-lock check itself is the system's ([Biometrics]).
 */
object AppLock {
    /** True while the lock screen covers the app. */
    val locked = MutableStateFlow(false)

    /** Wall-clock time until which unlocking is paused after too many wrong attempts (0 = not paused). */
    val pausedUntil = MutableStateFlow(0L)

    /** Whether the window hides itself in Recents and blocks screenshots. Follows the settings. */
    val secureWindow = MutableStateFlow(false)

    private var initialised = false
    private var leftAt = 0L
    private var authedAt = 0L

    private fun now() = SystemClock.elapsedRealtime()

    fun enabled(): Boolean = Core.store.appLockEnabled

    fun refreshFlags() { secureWindow.value = enabled() && Core.store.secureWindow }

    /** Called when the main screen is created. The first time in a process the app starts locked. */
    fun onCreate() {
        pausedUntil.value = Core.store.lockedUntil
        if (!initialised) { initialised = true; if (enabled()) locked.value = true }
        refreshFlags()
    }

    fun onStart() {
        if (!enabled()) { locked.value = false; return }
        if (!locked.value && LockPolicy.shouldLock(now(), leftAt, Core.store.autoLockSeconds)) locked.value = true
    }

    fun onStop() { if (enabled() && !locked.value) leftAt = now() }

    /** Locks right away (used by the "Lock now" button). */
    fun lockNow() { if (enabled()) locked.value = true }

    private fun covered(window: Long) = LockPolicy.withinGrace(now(), authedAt, window)

    /** Whether an action at [level] has to be checked right now. [action] names the setting for [AuthLevel.STEP]. */
    fun needsAuth(level: AuthLevel, action: String = ""): Boolean = when (level) {
        AuthLevel.ENTRY -> enabled() && Core.store.guardEntryPoints && !covered(LockPolicy.entryGraceMs(Core.store.autoLockSeconds))
        AuthLevel.STEP -> enabled() && Core.store.stepUpOn(action) && !covered(LockPolicy.STEP_UP_GRACE_MS)
        AuthLevel.FLOW -> !covered(LockPolicy.STEP_UP_GRACE_MS)
    }

    private fun registerFailure(extra: Boolean = false) {
        val s = Core.store
        val n = s.lockFailures + 1
        s.lockFailures = n
        var wait = LockPolicy.cooldownMs(n)
        if (extra && wait < LockPolicy.BASE_COOLDOWN_MS) wait = LockPolicy.BASE_COOLDOWN_MS
        if (wait > 0L) { val until = System.currentTimeMillis() + wait; s.lockedUntil = until; pausedUntil.value = until }
    }

    private fun registerSuccess(unlockApp: Boolean) {
        val s = Core.store
        s.lockFailures = 0; s.lockedUntil = 0L; pausedUntil.value = 0L
        authedAt = now()
        if (unlockApp) locked.value = false
    }

    /**
     * Runs one check. [onResult] gets true only after a successful fingerprint, face or screen-lock check. After too many wrong tries in a
     * row there is a growing wait. If the phone has no screen lock any more, nothing can be checked: the app lock switches itself off
     * (the phone itself is unprotected) and the action is allowed.
     */
    fun authenticate(activity: FragmentActivity, title: String, subtitle: String?, unlockApp: Boolean = false, onResult: (Boolean) -> Unit) {
        val wait = LockPolicy.remainingMs(Core.store.lockedUntil, System.currentTimeMillis())
        if (wait > 0L) {
            Toast.makeText(activity, "Too many wrong tries. Try again in ${LockPolicy.describeWait(wait)}.", Toast.LENGTH_SHORT).show()
            onResult(false); return
        }
        if (!Biometrics.canAuthenticate(activity)) {
            if (enabled()) {
                Core.store.appLockEnabled = false; locked.value = false; refreshFlags()
                Toast.makeText(activity, "No screen lock is set on this phone, so the Avoenix lock was switched off.", Toast.LENGTH_LONG).show()
            }
            onResult(true); return
        }
        Biometrics.prompt(
            activity, title, subtitle,
            onFailedTry = { registerFailure(); Haptics.play(activity, Haptic.ERROR) },
            onLockout = { registerFailure(extra = true) }
        ) { ok ->
            if (ok) { registerSuccess(unlockApp); Haptics.play(activity, Haptic.SUCCESS) }
            onResult(ok)
        }
    }

    /** Asks before a sensitive action inside the app, if the settings say it should. */
    fun stepUp(activity: FragmentActivity, action: String, reason: String, onOk: () -> Unit) {
        if (!needsAuth(AuthLevel.STEP, action)) { onOk(); return }
        authenticate(activity, "Confirm it is you", reason) { ok -> if (ok) onOk() }
    }

    /** Asks before a protected flow is opened or run. Works even when the app lock itself is off. */
    fun guardFlow(activity: FragmentActivity, reason: String, onOk: () -> Unit) {
        if (!needsAuth(AuthLevel.FLOW)) { onOk(); return }
        authenticate(activity, "This flow is protected", reason) { ok -> if (ok) onOk() }
    }
}

/** The names of the sensitive actions that can ask again, with the words shown in Settings. */
object StepUp {
    const val RESTORE = "restore"
    const val EXPORT = "export"
    const val ENGINE = "engine"
    const val LIBRARY = "library"
    const val ACCOUNT = "account"
    const val SHARE = "share"

    val ALL = listOf(
        RESTORE to "Restoring a backup",
        EXPORT to "Making or sharing a backup",
        SHARE to "Sharing a flow",
        ENGINE to "Turning on the Accessibility Engine",
        LIBRARY to "Opening the Library of captures",
        ACCOUNT to "Signing out or removing your record"
    )
}

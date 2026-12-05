package com.avoenix.app.security

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import com.avoenix.app.core.Core
import java.util.UUID

/**
 * Lets things that run outside the app (the overlay, widgets, shortcuts) ask for a fingerprint, face or screen lock first.
 * A service cannot show the system prompt, so it starts [AuthGateActivity], which shows it over whatever is on screen and then
 * runs the waiting action, once, only if the check succeeded.
 */
object AuthGate {
    private val pending = HashMap<String, () -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /**
     * Runs [action] now if no check is needed, otherwise after a successful check. [level] says which rule applies
     * ([AuthLevel.ENTRY] for the overlay and tiles, [AuthLevel.FLOW] for a protected flow).
     */
    fun require(ctx: Context, reason: String, level: AuthLevel = AuthLevel.ENTRY, action: () -> Unit) {
        Core.init(ctx)
        if (!AppLock.needsAuth(level)) { action(); return }
        val token = UUID.randomUUID().toString()
        synchronized(pending) { pending[token] = action }
        main.postDelayed({ synchronized(pending) { pending.remove(token) } }, 120_000L)
        ctx.startActivity(
            Intent(ctx, AuthGateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(AuthGateActivity.EXTRA_TOKEN, token).putExtra(AuthGateActivity.EXTRA_REASON, reason)
        )
    }

    internal fun complete(token: String?) {
        val a = synchronized(pending) { pending.remove(token) } ?: return
        main.postDelayed({ a() }, 350L)   // the system prompt needs a moment to leave the screen (a screenshot must not catch it)
    }
}

/** A see-through screen that only shows the system check and then closes. */
class AuthGateActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.init(this)
        val token = intent?.getStringExtra(EXTRA_TOKEN)
        val reason = intent?.getStringExtra(EXTRA_REASON)
        if (savedInstanceState != null) { finish(); return }
        AppLock.authenticate(this, "Confirm it is you", reason) { ok ->
            if (ok) AuthGate.complete(token)
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_TOKEN = "token"
        const val EXTRA_REASON = "reason"
    }
}

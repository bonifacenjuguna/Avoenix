package com.avoenix.app.account

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import com.avoenix.app.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How a UI action ended, in words the screen can show as they are. */
data class ActionResult(val kind: Kind, val message: String = "") {
    enum class Kind { SUCCESS, CANCELLED, ERROR }
    val isError get() = kind == Kind.ERROR
    val shouldShow get() = kind != Kind.CANCELLED && message.isNotBlank()
}

/**
 * The one door the UI uses for accounts. It joins the provider sign-ins (Android SDKs) to the [AccountManager] (rules),
 * and turns every outcome into plain text. Screens never see SDK types or exceptions.
 *
 * Observe [state] for the account, [busy] for a sign-in in progress.
 */
object Accounts {
    private lateinit var manager: AccountManager

    private val cancels = CancelTracker()
    private val _busy = MutableStateFlow<Provider?>(null)
    /** The provider whose sign-in sheet is currently open, or null. Use it to disable the buttons. */
    val busy: StateFlow<Provider?> = _busy.asStateFlow()

    val state: StateFlow<AccountState> get() = manager.state

    fun init(context: Context) {
        if (!::manager.isInitialized) {
            val log: (String) -> Unit = { AppLog.i("Accounts", it) }
            manager = AccountManager(FileAccountStore(File(context.applicationContext.filesDir, "account/account.json"), log), log = log)
        }
    }

    fun isConfigured(p: Provider) = AuthConfig.isConfigured(p)

    // ---- sign in / link ----

    suspend fun signIn(activity: ComponentActivity, p: Provider): ActionResult =
        withProvider(activity, p) { identity, idToken ->
            when (val r = manager.signIn(identity)) {
                is AccountResult.Ok -> {
                    // Count this sign-in on the Avoenix website (admin dashboard). Runs in the background and never blocks or breaks sign-in.
                    if (idToken != null) ServerSync.register(activity, idToken, r.value.account.userId.toString(), r.value.account.displayName)
                    ActionResult(
                    ActionResult.Kind.SUCCESS,
                    if (r.value.created) "Welcome, ${r.value.account.displayName}. Your profile is saved on this phone."
                    else "Welcome back, ${r.value.account.displayName}."
                    )
                }
                is AccountResult.Err -> fail(r.error, p)
            }
        }

    /** Needs a signed-in account and a fresh sign-in with the provider being linked. */
    suspend fun link(activity: ComponentActivity, p: Provider): ActionResult {
        if (!state.value.isSignedIn) return fail(AccountError.NOT_SIGNED_IN, p)
        if (state.value.active?.isLinked(p) == true) return fail(AccountError.PROVIDER_ALREADY_LINKED, p)
        return withProvider(activity, p) { identity, _ ->
            when (val r = manager.link(identity)) {
                is AccountResult.Ok -> ActionResult(ActionResult.Kind.SUCCESS, "${p.label} is now linked.")
                is AccountResult.Err -> fail(r.error, p)
            }
        }
    }

    // ---- everything below is local and instant ----

    fun unlink(p: Provider): ActionResult = when (val r = manager.unlink(p)) {
        is AccountResult.Ok -> ActionResult(ActionResult.Kind.SUCCESS, "${p.label} was unlinked. Your profile is unchanged.")
        is AccountResult.Err -> fail(r.error, p)
    }

    suspend fun signOut(context: Context): ActionResult {
        val r = manager.signOut()
        if (r is AccountResult.Err) { AppLog.w("Accounts", "Sign-out refused: ${r.error}"); return fail(r.error, null) }
        AppLog.i("Accounts", "Session cleared (sign-out)")
        GoogleAuth.clearState(context)
        return ActionResult(ActionResult.Kind.SUCCESS, "Signed out. Your profile stays on this phone.")
    }

    /** Called whenever the app opens: a light "still here" signal for the admin dashboard (at most every 6 hours). */
    fun onAppOpen(context: Context) {
        val me = state.value.active ?: return
        ServerSync.pingIfDue(context.applicationContext, me.userId.toString(), me.displayName)
    }

    /** Deletes this person's record from the Avoenix server. The profile on the phone is not touched. */
    suspend fun deleteServerData(context: Context): ActionResult {
        val me = state.value.active ?: return fail(AccountError.NOT_SIGNED_IN, null)
        return if (ServerSync.deleteRemote(context.applicationContext, me.userId.toString()))
            ActionResult(ActionResult.Kind.SUCCESS, "Your record was removed from the Avoenix server.")
        else ActionResult(ActionResult.Kind.ERROR, "Could not reach the server. Check your internet and try again.")
    }

    /** Saves a picture chosen from the person's own photos. Everything stays on this phone. */
    suspend fun updateAvatar(context: Context, uri: Uri): ActionResult = withContext(Dispatchers.IO) {
        val me = state.value.active ?: return@withContext fail(AccountError.NOT_SIGNED_IN, null)
        try {
            val ref = AvatarFiles.save(context, uri, me.userId)
                ?: return@withContext ActionResult(ActionResult.Kind.ERROR, "That image could not be used. Choose another picture.")
            when (manager.updateAvatar(ref)) {
                is AccountResult.Ok -> ActionResult(ActionResult.Kind.SUCCESS, "Profile picture updated.")
                is AccountResult.Err -> ActionResult(ActionResult.Kind.ERROR, "Could not save your profile picture. Try again.")
            }
        } catch (_: Exception) {
            ActionResult(ActionResult.Kind.ERROR, "Could not save that picture. Check storage and try again.")
        }
    }

    /** Goes back to the default picture and deletes the saved photo from this phone. */
    suspend fun removeAvatar(context: Context): ActionResult = withContext(Dispatchers.IO) {
        val me = state.value.active ?: return@withContext fail(AccountError.NOT_SIGNED_IN, null)
        when (manager.updateAvatar(AvatarRefs.DEFAULT)) {
            is AccountResult.Ok -> { AvatarFiles.delete(context, me.userId); ActionResult(ActionResult.Kind.SUCCESS, "Profile picture removed.") }
            is AccountResult.Err -> ActionResult(ActionResult.Kind.ERROR, "Could not update your profile picture. Try again.")
        }
    }

    fun updateDisplayName(name: String): ActionResult = when (val r = manager.updateDisplayName(name)) {
        is AccountResult.Ok -> ActionResult(ActionResult.Kind.SUCCESS, "Name updated.")
        is AccountResult.Err -> fail(r.error, null)
    }

    // ---- plumbing ----

    private suspend fun withProvider(activity: ComponentActivity, p: Provider, onIdentity: (ProviderIdentity, String?) -> ActionResult): ActionResult {
        if (_busy.value != null) { AppLog.i("Accounts", "Sign-in ignored: another attempt is already open"); return ActionResult(ActionResult.Kind.CANCELLED) }
        _busy.value = p
        try {
            val auth = when (p) {
                Provider.GOOGLE -> GoogleAuth.authenticate(activity)
            }
            return when (auth) {
                is AuthResult.Success -> {
                    cancels.reset()
                    val applied = onIdentity(auth.identity, auth.idToken)
                    AppLog.i("Accounts", "Auth result applied: ${applied.kind}")
                    applied
                }
                AuthResult.Cancelled ->
                    if (cancels.onCancel()) {
                        AppLog.w("Accounts", "Google reported 'cancelled' repeatedly; telling the person. Nothing changed.")
                        ActionResult(ActionResult.Kind.ERROR, authMessage(AuthFailure.CLOSED_EARLY, p))
                    } else {
                        AppLog.i("Accounts", "Google reported 'cancelled'; nothing changed")
                        ActionResult(ActionResult.Kind.CANCELLED)
                    }
                is AuthResult.Failure -> { AppLog.w("Accounts", "Auth failed: ${auth.kind}; nothing changed, retry is possible"); ActionResult(ActionResult.Kind.ERROR, authMessage(auth.kind, p)) }
            }
        } finally {
            _busy.value = null
        }
    }

    private fun authMessage(f: AuthFailure, p: Provider) = when (f) {
        AuthFailure.NOT_CONFIGURED -> "${p.label} sign-in is not set up in this build yet."
        AuthFailure.NETWORK -> "No connection. Check your internet and try again."
        AuthFailure.NO_ACCOUNT -> "No Google account was found on this phone. Add one in Android settings, then try again."
        AuthFailure.REJECTED -> "${p.label} could not confirm your sign-in, so it was not used. Please try again."
        AuthFailure.UNAVAILABLE -> "${p.label} sign-in is not available on this phone right now."
        AuthFailure.CLOSED_EARLY -> "${p.label} closed the sign-in again. If you did not cancel it, this install may not be registered with Google. Share the log from Settings so it can be checked."
        AuthFailure.UNKNOWN -> "${p.label} sign-in did not work. Please try again."
    }

    private fun fail(e: AccountError, p: Provider?) = ActionResult(ActionResult.Kind.ERROR, when (e) {
        AccountError.NOT_SIGNED_IN -> "Sign in first."
        AccountError.ALREADY_SIGNED_IN -> "You are already signed in."
        AccountError.INVALID_IDENTITY -> "${p?.label ?: "The provider"} did not return a usable account."
        AccountError.PROVIDER_ALREADY_LINKED -> "${p?.label ?: "That provider"} is already linked to this account."
        AccountError.IDENTITY_LINKED_TO_ANOTHER_ACCOUNT ->
            "That ${p?.label ?: "provider"} account is already linked to a different Avoenix profile on this phone. Accounts are never merged automatically. " +
                "Sign out and sign in with it to use that profile."
        AccountError.PROVIDER_NOT_LINKED -> "${p?.label ?: "That provider"} is not linked."
        AccountError.LAST_SIGN_IN_METHOD -> "This is your only sign-in method. Link another one first."
        AccountError.INVALID_NAME -> "Use 1 to ${AccountManager.MAX_NAME} characters for your name."
        AccountError.STORAGE_FAILED -> "Could not save to this phone. Check free storage and try again."
    })
}

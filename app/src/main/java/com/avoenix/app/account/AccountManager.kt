package com.avoenix.app.account

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * All account rules live here and nowhere else, so they hold no matter which screen (or future caller) asks.
 * It has no Android or provider dependencies: it receives an already-verified [ProviderIdentity] and decides what that
 * means for the local accounts. Every change is saved first and only then shown, so a failed write changes nothing.
 *
 * Rules:
 *  - a provider identity belongs to at most one local account on this phone;
 *  - signing in with an identity that is already linked opens that account, it never creates another;
 *  - an unknown identity creates a new local account only when nobody is signed in;
 *  - linking needs a signed-in account, and one identity per provider;
 *  - the last sign-in method can never be unlinked;
 *  - nothing here deletes an account, and signing out only ends the session.
 */
class AccountManager(
    private val store: AccountStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> UUID = { UUID.randomUUID() },
    /** Structured, secret-free diagnostics (the app wires this to AppLog). Never receives tokens or emails. */
    private val log: (String) -> Unit = {}
) {
    private val lock = Any()

    /** What startup found. Exposed so tests (and diagnostics) can tell "restored" from "rejected" from "nothing to restore". */
    val restore: SessionRestore
    private var data: AccountData

    init {
        val loaded = store.load()
        val checked = validate(loaded)
        data = checked.data
        restore = checked.restore
        when (val r = restore) {
            is SessionRestore.Restored -> log("Session restored (accounts=${data.accounts.size})")
            is SessionRestore.Rejected -> log("Session rejected: ${r.reason} (accounts kept=${data.accounts.size})")
            SessionRestore.NoSession -> log("No stored session (accounts=${data.accounts.size})")
        }
        if (checked.changed && !store.save(data)) log("Validated account data could not be saved; using it in memory only")
    }

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<AccountState> = _state.asStateFlow()

    private fun snapshot() = AccountState(data.accounts.firstOrNull { it.userId == data.activeUserId }, data.accounts.size)

    private fun commit(next: AccountData): Boolean {
        if (!store.save(next)) { log("State change not saved; state unchanged"); return false }
        val before = data.activeUserId
        data = next
        _state.value = snapshot()
        if (before != next.activeUserId) log("State transition: ${if (next.activeUserId == null) "signed in -> signed out" else "signed out -> signed in"}")
        return true
    }

    private fun active(): LocalAccount? = data.accounts.firstOrNull { it.userId == data.activeUserId }

    private fun owner(provider: Provider, providerUserId: String): LocalAccount? =
        data.accounts.firstOrNull { a -> a.linkedProviders.any { it.provider == provider && it.providerUserId == providerUserId } }

    private fun newLink(i: ProviderIdentity, now: Long) = LinkedProvider(
        i.provider, i.providerUserId, now, cleanEmail(i.email), cleanEmail(i.email) != null && i.emailVerified, cleanPictureUrl(i.pictureUrl)
    )

    /** Updates only the link that matches this exact provider id. The display name the person chose is never overwritten. */
    private fun refreshed(acc: LocalAccount, i: ProviderIdentity): LocalAccount {
        val email = cleanEmail(i.email)
        val updatedLinks = acc.linkedProviders.map {
            if (it.provider == i.provider && it.providerUserId == i.providerUserId)
                it.copy(
                    // keep what we had if the provider did not share it this time (e.g. permission declined)
                    email = email ?: it.email,
                    emailVerified = if (email != null) i.emailVerified else it.emailVerified,
                    pictureUrl = cleanPictureUrl(i.pictureUrl) ?: it.pictureUrl
                )
            else it
        }
        return if (updatedLinks == acc.linkedProviders) acc else acc.copy(linkedProviders = updatedLinks, updatedAt = clock())
    }

    private fun replace(updated: LocalAccount) = data.accounts.map { if (it.userId == updated.userId) updated else it }

    /** Sign in with a verified identity. Opens the linked account, or creates a new local account for a new identity. */
    fun signIn(identity: ProviderIdentity): AccountResult<SignInOutcome> = synchronized(lock) {
        if (identity.providerUserId.isBlank()) return AccountResult.Err(AccountError.INVALID_IDENTITY)
        if (active() != null) return AccountResult.Err(AccountError.ALREADY_SIGNED_IN)
        val existing = owner(identity.provider, identity.providerUserId)
        if (existing != null) {
            // Refresh what the provider reports (this also fills the new fields for accounts saved before they existed).
            val refreshed = refreshed(existing, identity)
            return if (commit(data.copy(accounts = replace(refreshed), activeUserId = existing.userId))) AccountResult.Ok(SignInOutcome(refreshed, false))
            else AccountResult.Err(AccountError.STORAGE_FAILED)
        }
        val now = clock()
        val account = LocalAccount(
            userId = newId(),
            displayName = cleanName(identity.displayName?.take(MAX_NAME)) ?: DEFAULT_NAME,
            avatar = AvatarRefs.DEFAULT,
            linkedProviders = listOf(newLink(identity, now)),
            createdAt = now, updatedAt = now
        )
        if (commit(AccountData(data.accounts + account, account.userId))) AccountResult.Ok(SignInOutcome(account, true))
        else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    /** Add a second sign-in method to the signed-in account. The identity must come from a fresh provider sign-in. */
    fun link(identity: ProviderIdentity): AccountResult<LocalAccount> = synchronized(lock) {
        val me = active() ?: return AccountResult.Err(AccountError.NOT_SIGNED_IN)
        if (identity.providerUserId.isBlank()) return AccountResult.Err(AccountError.INVALID_IDENTITY)
        if (me.isLinked(identity.provider)) return AccountResult.Err(AccountError.PROVIDER_ALREADY_LINKED)
        val other = owner(identity.provider, identity.providerUserId)
        if (other != null) return AccountResult.Err(AccountError.IDENTITY_LINKED_TO_ANOTHER_ACCOUNT)
        val now = clock()
        val updated = me.copy(
            linkedProviders = me.linkedProviders + newLink(identity, now), updatedAt = now
        )
        if (commit(data.copy(accounts = replace(updated)))) AccountResult.Ok(updated) else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    /** Remove one sign-in method. Refused when it is the only one left. Keeps the account, its id and its profile. */
    fun unlink(provider: Provider): AccountResult<LocalAccount> = synchronized(lock) {
        val me = active() ?: return AccountResult.Err(AccountError.NOT_SIGNED_IN)
        if (!me.isLinked(provider)) return AccountResult.Err(AccountError.PROVIDER_NOT_LINKED)
        if (me.linkedProviders.size <= 1) return AccountResult.Err(AccountError.LAST_SIGN_IN_METHOD)
        val updated = me.copy(linkedProviders = me.linkedProviders.filterNot { it.provider == provider }, updatedAt = clock())
        if (commit(data.copy(accounts = replace(updated)))) AccountResult.Ok(updated) else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    /** Ends the session only. The account, its id, profile and linked methods stay on the phone. */
    fun signOut(): AccountResult<Unit> = synchronized(lock) {
        if (active() == null) return AccountResult.Err(AccountError.NOT_SIGNED_IN)
        if (commit(data.copy(activeUserId = null))) AccountResult.Ok(Unit) else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    fun updateAvatar(reference: String): AccountResult<LocalAccount> = synchronized(lock) {
        val me = active() ?: return AccountResult.Err(AccountError.NOT_SIGNED_IN)
        if (reference != AvatarRefs.DEFAULT && reference != AvatarRefs.fileRef(me.userId))
            return AccountResult.Err(AccountError.INVALID_IDENTITY)
        val updated = me.copy(avatar = reference, updatedAt = clock())
        if (commit(data.copy(accounts = replace(updated)))) AccountResult.Ok(updated)
        else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    fun updateDisplayName(name: String): AccountResult<LocalAccount> = synchronized(lock) {
        val me = active() ?: return AccountResult.Err(AccountError.NOT_SIGNED_IN)
        val clean = cleanName(name) ?: return AccountResult.Err(AccountError.INVALID_NAME)
        val updated = me.copy(displayName = clean, updatedAt = clock())
        if (commit(data.copy(accounts = replace(updated)))) AccountResult.Ok(updated) else AccountResult.Err(AccountError.STORAGE_FAILED)
    }

    companion object {
        const val DEFAULT_NAME = "Avoenix user"
        const val MAX_NAME = 40

        private class Checked(val data: AccountData, val restore: SessionRestore, val changed: Boolean)

        /**
         * Never trusts stored data just because it exists. Drops what cannot be valid (duplicate user ids, links with no
         * provider id, an identity claimed by two accounts, a blank name) and ends a session that no longer stands on a
         * real account with at least one sign-in method. Accounts themselves are kept: ending a session never deletes a profile.
         */
        private fun validate(d: AccountData): Checked {
            var changed = false
            val seenUsers = HashSet<UUID>()
            val seenIdentities = HashSet<Pair<Provider, String>>()
            val accounts = d.accounts.mapNotNull { a ->
                if (!seenUsers.add(a.userId)) { changed = true; return@mapNotNull null }
                val links = a.linkedProviders.filter { l ->
                    val ok = l.providerUserId.isNotBlank() && seenIdentities.add(l.provider to l.providerUserId)
                    if (!ok) changed = true
                    ok
                }
                val name = cleanName(a.displayName) ?: DEFAULT_NAME
                if (links.size != a.linkedProviders.size || name != a.displayName) { changed = true; a.copy(linkedProviders = links, displayName = name) } else a
            }
            val wanted = d.activeUserId
            val active = accounts.firstOrNull { it.userId == wanted }
            val restore = when {
                wanted == null -> SessionRestore.NoSession
                active == null -> SessionRestore.Rejected("signed-in profile is missing")
                active.linkedProviders.isEmpty() -> SessionRestore.Rejected("signed-in profile has no valid sign-in method")
                else -> SessionRestore.Restored
            }
            val keepActive = if (restore == SessionRestore.Restored) wanted else null
            if (keepActive != wanted) changed = true
            return Checked(AccountData(accounts, keepActive), restore, changed)
        }

        /** Minimal sanity check for display only. An email is never used to identify or merge accounts. */
        fun cleanEmail(raw: String?): String? {
            val s = raw?.trim() ?: return null
            if (s.length > 254 || s.any { it.isISOControl() || it.isWhitespace() }) return null
            val at = s.indexOf('@')
            return s.takeIf { at > 0 && at == s.lastIndexOf('@') && at < s.length - 1 }
        }

        /** Only https links are kept; the picture is fetched later for display, never trusted for anything else. */
        fun cleanPictureUrl(raw: String?): String? {
            val s = raw?.trim() ?: return null
            return s.takeIf { it.length <= 2048 && it.startsWith("https://", ignoreCase = true) && it.none { c -> c.isISOControl() || c.isWhitespace() } }
        }

        /** Trims, collapses spaces, drops control characters. Null when nothing usable is left or it is too long. */
        fun cleanName(raw: String?): String? {
            val s = raw?.replace(Regex("\\s+"), " ")?.filter { !it.isISOControl() }?.trim() ?: return null
            return s.takeIf { it.isNotEmpty() && it.length <= MAX_NAME }
        }
    }
}

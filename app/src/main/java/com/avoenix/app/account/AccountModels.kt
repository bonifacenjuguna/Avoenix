package com.avoenix.app.account

import java.util.UUID

/**
 * The local account is the identity inside Avoenix. Google is only a way of proving who is at the
 * keyboard; they never own the profile. The [LocalAccount.userId] is generated on this device, never changes, and is
 * the id a future backend would register.
 */
enum class Provider(val label: String, val logoResName: String) {
    GOOGLE("Google", "ic_google_logo")
}

/**
 * [email], [emailVerified] and [pictureUrl] are what that provider last reported. They are display information only:
 * an email is never used to match, merge or sign in accounts. Null when the provider did not share it (or for
 * accounts stored before these fields existed, until the next sign-in with that provider).
 */
data class LinkedProvider(
    val provider: Provider,
    val providerUserId: String,
    val linkedAt: Long,
    val email: String? = null,
    val emailVerified: Boolean = false,
    val pictureUrl: String? = null
)

data class LocalAccount(
    val userId: UUID,
    val displayName: String,
    /** A reference, not an image: "builtin:avo", or "file:avatar-<id>.jpg" for a picture the person chose on this phone. */
    val avatar: String,
    val linkedProviders: List<LinkedProvider>,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun link(p: Provider): LinkedProvider? = linkedProviders.firstOrNull { it.provider == p }
    fun isLinked(p: Provider) = link(p) != null

    /** First linked provider (oldest link) that shared an email. Falls back automatically when a provider is unlinked. */
    val emailSource: LinkedProvider? get() = linkedProviders.firstOrNull { !it.email.isNullOrBlank() }
    val email: String? get() = emailSource?.email
    val emailVerified: Boolean get() = emailSource?.emailVerified == true
    /** HTTPS URL of the provider profile picture, or null (then [avatar] is used). */
    val pictureUrl: String? get() = linkedProviders.firstOrNull { !it.pictureUrl.isNullOrBlank() }?.pictureUrl
}

/** Who the provider says the person is. Id, name, email and picture URL are kept; never a token. */
data class ProviderIdentity(
    val provider: Provider,
    val providerUserId: String,
    val displayName: String?,
    val email: String? = null,
    val emailVerified: Boolean = false,
    val pictureUrl: String? = null
)

/** What the UI observes. [active] is null while signed out; [localAccountCount] tells "welcome back" from "first time". */
data class AccountState(val active: LocalAccount?, val localAccountCount: Int) {
    val isSignedIn: Boolean get() = active != null
}

/** Everything that is persisted. Saved as one document so a write either happens completely or not at all. */
data class AccountData(val accounts: List<LocalAccount> = emptyList(), val activeUserId: UUID? = null)

enum class AccountError {
    NOT_SIGNED_IN,
    ALREADY_SIGNED_IN,
    INVALID_IDENTITY,
    /** This account already has a (different or the same) identity for that provider. */
    PROVIDER_ALREADY_LINKED,
    /** The identity is already linked to another local account on this phone. Accounts are never merged automatically. */
    IDENTITY_LINKED_TO_ANOTHER_ACCOUNT,
    PROVIDER_NOT_LINKED,
    /** At least one sign-in method must always stay linked. */
    LAST_SIGN_IN_METHOD,
    INVALID_NAME,
    STORAGE_FAILED
}

sealed interface AccountResult<out T> {
    data class Ok<T>(val value: T) : AccountResult<T>
    data class Err(val error: AccountError) : AccountResult<Nothing>
}

data class SignInOutcome(val account: LocalAccount, val created: Boolean)

object AvatarRefs {
    const val DEFAULT = "builtin:avo"
    private const val FILE_PREFIX = "file:"

    /** Each account keeps its own picture file, so two profiles on one phone never overwrite each other's. */
    fun fileName(userId: UUID) = "avatar-$userId.jpg"
    fun fileRef(userId: UUID) = FILE_PREFIX + fileName(userId)
    fun isFile(ref: String) = ref.startsWith(FILE_PREFIX)
    fun fileNameOf(ref: String): String? = ref.takeIf { isFile(it) }?.removePrefix(FILE_PREFIX)
}

/** The result of checking the stored session at startup. [Rejected] ends the session but never deletes a profile. */
sealed interface SessionRestore {
    data object NoSession : SessionRestore
    data object Restored : SessionRestore
    data class Rejected(val reason: String) : SessionRestore
}

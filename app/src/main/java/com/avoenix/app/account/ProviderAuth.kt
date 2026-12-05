package com.avoenix.app.account

import com.avoenix.app.BuildConfig

/** What a provider sign-in can come back with. The UI only ever sees these, never an SDK exception. */
sealed interface AuthResult {
    data class Success(val identity: ProviderIdentity, val idToken: String? = null) : AuthResult
    /** The person backed out. Not an error: nothing is shown. */
    data object Cancelled : AuthResult
    data class Failure(val kind: AuthFailure) : AuthResult
}

enum class AuthFailure {
    /** This build has no credentials for the provider (see docs/ACCOUNTS.md). */
    NOT_CONFIGURED,
    NETWORK,
    /** Google: no account on the phone to choose from. */
    NO_ACCOUNT,
    /** The provider's answer failed verification, so it was not trusted. */
    REJECTED,
    /** Google Play services or the provider's login screen is not available. */
    UNAVAILABLE,
    /**
     * Google's sheet closed almost instantly and reported "cancelled". A person cannot read and dismiss the sheet that
     * fast, and Play services is known to report setup problems this way, so it is surfaced instead of swallowed.
     */
    CLOSED_EARLY,
    UNKNOWN
}

/** Credentials come from the build (local.properties), never from source code. Blank means "not set up". */
object AuthConfig {
    val googleWebClientId: String get() = BuildConfig.GOOGLE_WEB_CLIENT_ID

    fun isConfigured(p: Provider): Boolean = when (p) {
        Provider.GOOGLE -> googleWebClientId.isNotBlank()
    }
}

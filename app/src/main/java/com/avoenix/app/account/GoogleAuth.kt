package com.avoenix.app.account

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import com.avoenix.app.core.AppLog
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Base64

/**
 * Google Sign-In through Android's Credential Manager (the current recommended API). Every call shows Google's own
 * account sheet, so the person always confirms, which is what linking needs. The ID token is verified here and then
 * thrown away: Avoenix keeps the Google user id, name, email and picture URL from it, never the token.
 */
object GoogleAuth {
    private const val TAG = "GoogleAuth"
    private const val JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs"

    /** A real person needs longer than this to see Google's sheet and dismiss it. Below it, "cancelled" is suspect. */
    internal const val EARLY_CANCEL_MS = 800L

    /** Colon-separated upper-case hex, the format Google Cloud Console shows for a SHA-1. Public information, not a secret. */
    internal fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString(":") { "%02X".format(it) }

    /** First digits of a Google client id are the Cloud project number: public, and enough to confirm both clients share a project. */
    internal fun projectNumber(clientId: String): String = clientId.substringBefore('-').takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: "?"

    /**
     * What Google sees of this install: package name and signing-certificate SHA-1. A Google "Android" OAuth client only
     * works when both match what is registered in Cloud Console, so this line lets the log prove or rule that out.
     */
    private fun buildIdentity(context: Context): String = try {
        val pm = context.packageManager
        val pkg = context.packageName
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners.orEmpty().toList()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures.orEmpty().toList()
        }
        val sha = sigs.joinToString(" | ") { sha1Hex(it.toByteArray()) }.ifEmpty { "none" }
        "package=$pkg signingSha1=$sha webClientProject=${projectNumber(AuthConfig.googleWebClientId)}"
    } catch (e: Exception) {
        "build identity unavailable (${e.javaClass.simpleName})"
    }

    /** True when a "cancelled" answer came back too fast to be a deliberate choice. Pure, so it is unit tested. */
    internal fun isSuspiciouslyEarlyCancel(elapsedMs: Long) = elapsedMs in 0 until EARLY_CANCEL_MS

    /** [context] must be an Activity: Credential Manager shows its sheet on top of it. */
    suspend fun authenticate(context: Context): AuthResult {
        if (!AuthConfig.isConfigured(Provider.GOOGLE)) return AuthResult.Failure(AuthFailure.NOT_CONFIGURED)
        val flow = flowId()
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun ms() = android.os.SystemClock.elapsedRealtime() - t0
        AppLog.i(TAG, "[$flow] Auth flow started (build=${if (com.avoenix.app.BuildConfig.DEBUG) "debug" else "release"}) ${buildIdentity(context)}")
        val nonce = newNonce()
        val credential = try {
            val option = GetSignInWithGoogleOption.Builder(AuthConfig.googleWebClientId).setNonce(nonce).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            CredentialManager.create(context).getCredential(context, request).credential
        } catch (e: GetCredentialCancellationException) {
            val elapsed = ms()
            val early = isSuspiciouslyEarlyCancel(elapsed)
            AppLog.w(TAG, "[$flow] Google reported 'cancelled' after ${elapsed}ms (earlyCancel=$early; a real back-press and a setup mismatch look identical here): type=${e.type} msg=${e.message}")
            return if (early) AuthResult.Failure(AuthFailure.CLOSED_EARLY) else AuthResult.Cancelled
        } catch (e: NoCredentialException) {
            AppLog.w(TAG, "[$flow] Auth failed after ${ms()}ms: no credential: type=${e.type} msg=${e.message}")
            return AuthResult.Failure(AuthFailure.NO_ACCOUNT)
        } catch (e: GetCredentialInterruptedException) {
            AppLog.w(TAG, "[$flow] Auth failed after ${ms()}ms: interrupted: type=${e.type} msg=${e.message}")
            return AuthResult.Failure(AuthFailure.NETWORK)
        } catch (e: GetCredentialProviderConfigurationException) {
            AppLog.w(TAG, "[$flow] Auth failed after ${ms()}ms: provider configuration: type=${e.type} msg=${e.message}")
            return AuthResult.Failure(AuthFailure.UNAVAILABLE)
        } catch (e: GetCredentialUnsupportedException) {
            AppLog.w(TAG, "[$flow] Auth failed after ${ms()}ms: unsupported: type=${e.type} msg=${e.message}")
            return AuthResult.Failure(AuthFailure.UNAVAILABLE)
        } catch (e: CancellationException) {
            AppLog.i(TAG, "[$flow] Auth coroutine cancelled after ${ms()}ms (screen left or app stopped)")
            throw e
        } catch (e: GetCredentialException) {
            AppLog.w(TAG, "[$flow] Auth failed after ${ms()}ms: type=${e.type} msg=${e.message}")
            return AuthResult.Failure(AuthFailure.UNKNOWN)
        } catch (e: Exception) {
            // Anything the SDK throws that is not a GetCredentialException must still end as a visible failure.
            AppLog.e(TAG, "[$flow] Auth failed after ${ms()}ms: unexpected", e)
            return AuthResult.Failure(AuthFailure.UNKNOWN)
        }
        AppLog.i(TAG, "[$flow] Credential request completed in ${ms()}ms (credentialType=${credential.type})")

        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            AppLog.w(TAG, "[$flow] Auth failed: unexpected credential type ${credential.type}")
            return AuthResult.Failure(AuthFailure.UNKNOWN)
        }
        val idToken = try {
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (e: GoogleIdTokenParsingException) {
            AppLog.w(TAG, "[$flow] Auth failed: credential could not be parsed", e)
            return AuthResult.Failure(AuthFailure.REJECTED)
        }

        return try {
            val keys = withContext(Dispatchers.IO) { GoogleIdTokenVerifier.parseJwks(fetchJwks()) }
            val v = GoogleIdTokenVerifier.verify(idToken, AuthConfig.googleWebClientId, nonce, System.currentTimeMillis() / 1000, keys)
            AppLog.i(TAG, "[$flow] Token validation: accepted (total ${ms()}ms)")
            AuthResult.Success(ProviderIdentity(Provider.GOOGLE, v.subject, v.name, v.email, v.emailVerified, v.picture), idToken)
        } catch (e: TokenRejected) {
            AppLog.w(TAG, "[$flow] Token validation: rejected (reason=${e.reason})")
            AuthResult.Failure(AuthFailure.REJECTED)
        } catch (e: IOException) {
            AppLog.w(TAG, "[$flow] Token validation: could not fetch Google's signing keys", e)
            AuthResult.Failure(AuthFailure.NETWORK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "[$flow] Token validation: unexpected error", e)
            AuthResult.Failure(AuthFailure.UNKNOWN)
        }
    }

    /**
     * Tells Credential Manager to forget the signed-in Google state for this app. Best effort: a failure does not block
     * sign-out (the local session is already ended), but it is logged so it is never invisible.
     */
    suspend fun clearState(context: Context) {
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
            AppLog.i(TAG, "Credential Manager state cleared")
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { AppLog.w(TAG, "Credential Manager state could not be cleared (local sign-out is unaffected)", e) }
    }

    /** Short random id so every line of one sign-in attempt can be found together. Not secret, not an identifier of the person. */
    private fun flowId(): String = Integer.toHexString(SecureRandom().nextInt() and 0xFFFFFF).padStart(6, '0')

    private fun fetchJwks(): String {
        val c = URL(JWKS_URL).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000; c.requestMethod = "GET"
            if (c.responseCode != 200) throw IOException("keys unavailable")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun newNonce(): String {
        val b = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }
}

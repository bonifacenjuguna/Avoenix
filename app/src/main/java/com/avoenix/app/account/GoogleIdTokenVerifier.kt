package com.avoenix.app.account

import org.json.JSONObject
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

class TokenRejected(val reason: String) : Exception(reason)

data class VerifiedGoogleToken(
    val subject: String,
    val name: String?,
    val email: String? = null,
    val emailVerified: Boolean = false,
    val picture: String? = null
)

/**
 * Checks a Google ID token the way Google documents it, on the device: the RS256 signature against Google's published
 * keys, then issuer, audience (this app's web client id), expiry and the nonce this sign-in generated.
 * Merely decoding the token proves nothing, so [verify] never returns the subject unless every check passes.
 *
 * This is still local trust: with no backend there is no server that independently confirms the account.
 */
object GoogleIdTokenVerifier {
    private val ISSUERS = setOf("https://accounts.google.com", "accounts.google.com")
    private const val CLOCK_SKEW_SEC = 120L

    /** [keys] maps key id to Google's public key (see [parseJwks]). */
    fun verify(idToken: String, audience: String, nonce: String, nowEpochSec: Long, keys: Map<String, PublicKey>): VerifiedGoogleToken {
        val parts = idToken.split('.')
        if (parts.size != 3) throw TokenRejected("malformed")
        val dec = Base64.getUrlDecoder()
        val (header, payload, sig) = try {
            Triple(
                JSONObject(String(dec.decode(parts[0]), Charsets.UTF_8)),
                JSONObject(String(dec.decode(parts[1]), Charsets.UTF_8)),
                dec.decode(parts[2])
            )
        } catch (e: Exception) { throw TokenRejected("malformed") }

        if (header.optString("alg") != "RS256") throw TokenRejected("algorithm")
        val key = keys[header.optString("kid")] ?: throw TokenRejected("unknown key")
        val ok = try {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key); update((parts[0] + "." + parts[1]).toByteArray(Charsets.US_ASCII)); verify(sig)
            }
        } catch (e: Exception) { false }
        if (!ok) throw TokenRejected("signature")

        if (payload.optString("iss") !in ISSUERS) throw TokenRejected("issuer")
        if (payload.optString("aud") != audience) throw TokenRejected("audience")
        if (payload.optLong("exp", 0L) + CLOCK_SKEW_SEC < nowEpochSec) throw TokenRejected("expired")
        if (payload.optString("nonce") != nonce) throw TokenRejected("nonce")
        val sub = payload.optString("sub")
        if (sub.isBlank()) throw TokenRejected("no subject")
        // Profile claims are read only here, after the signature, issuer, audience, expiry and nonce checks passed.
        val verifiedFlag = payload.opt("email_verified").let { it == true || it == "true" }
        return VerifiedGoogleToken(
            sub,
            payload.optString("name").ifBlank { null },
            payload.optString("email").ifBlank { null },
            verifiedFlag,
            payload.optString("picture").ifBlank { null }
        )
    }

    /** Parses Google's JWKS document (https://www.googleapis.com/oauth2/v3/certs) into usable public keys. */
    fun parseJwks(json: String): Map<String, PublicKey> {
        val arr = JSONObject(json).getJSONArray("keys")
        val dec = Base64.getUrlDecoder()
        val kf = KeyFactory.getInstance("RSA")
        val out = HashMap<String, PublicKey>()
        for (i in 0 until arr.length()) {
            val k = arr.getJSONObject(i)
            if (k.optString("kty") != "RSA") continue
            val spec = RSAPublicKeySpec(BigInteger(1, dec.decode(k.getString("n"))), BigInteger(1, dec.decode(k.getString("e"))))
            out[k.getString("kid")] = kf.generatePublic(spec)
        }
        return out
    }
}

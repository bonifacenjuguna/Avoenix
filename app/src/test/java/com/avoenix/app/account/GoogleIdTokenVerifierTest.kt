package com.avoenix.app.account

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class GoogleIdTokenVerifierTest {
    private val aud = "web-client.apps.googleusercontent.com"
    private val now = 1_800_000_000L
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val keys: Map<String, PublicKey> = mapOf("k1" to pair.public)

    private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    private fun token(
        kid: String = "k1", alg: String = "RS256", iss: String = "https://accounts.google.com", audience: String = aud,
        exp: Long = now + 3600, nonce: String = "n-1", sub: String? = "1234567890", signWith: PrivateKey = pair.private,
        mutatePayload: Boolean = false
    ): String {
        val header = b64(JSONObject().put("alg", alg).put("kid", kid).put("typ", "JWT").toString().toByteArray())
        val body = JSONObject().put("iss", iss).put("aud", audience).put("exp", exp).put("nonce", nonce).put("name", "Ada")
        if (sub != null) body.put("sub", sub)
        val payload = b64(body.toString().toByteArray())
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(signWith); update("$header.$payload".toByteArray()); sign() }
        val signed = "$header.$payload.${b64(sig)}"
        if (!mutatePayload) return signed
        val evil = b64(JSONObject(body.toString()).put("sub", "attacker").toString().toByteArray())
        return "$header.$evil.${b64(sig)}"
    }

    private fun rejected(t: String, reason: String, nonce: String = "n-1") {
        try { GoogleIdTokenVerifier.verify(t, aud, nonce, now, keys); fail("should be rejected: $reason") }
        catch (e: TokenRejected) { assertEquals(reason, e.reason) }
    }

    @Test fun validTokenIsAccepted() {
        val v = GoogleIdTokenVerifier.verify(token(), aud, "n-1", now, keys)
        assertEquals("1234567890", v.subject); assertEquals("Ada", v.name)
    }

    @Test fun legacyIssuerIsAccepted() {
        GoogleIdTokenVerifier.verify(token(iss = "accounts.google.com"), aud, "n-1", now, keys)
    }

    @Test fun decodingAloneIsNotEnough_forgedSignatureIsRejected() {
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        rejected(token(signWith = other.private), "signature")
    }

    @Test fun tamperedPayloadIsRejected() = rejected(token(mutatePayload = true), "signature")
    @Test fun wrongAudienceIsRejected() = rejected(token(audience = "someone-else"), "audience")
    @Test fun wrongIssuerIsRejected() = rejected(token(iss = "https://evil.example"), "issuer")
    @Test fun expiredTokenIsRejected() = rejected(token(exp = now - 3600), "expired")
    @Test fun replayedTokenWithOtherNonceIsRejected() = rejected(token(), "nonce", nonce = "n-2")
    @Test fun unknownKeyIdIsRejected() = rejected(token(kid = "nope"), "unknown key")
    @Test fun nonRs256IsRejected() = rejected(token(alg = "none"), "algorithm")
    @Test fun missingSubjectIsRejected() = rejected(token(sub = null), "no subject")
    @Test fun garbageIsRejected() = rejected("a.b", "malformed")
    @Test fun garbageThreePartsIsRejected() = rejected("a.b.c", "malformed")

    @Test fun slightClockSkewIsTolerated() {
        GoogleIdTokenVerifier.verify(token(exp = now - 60), aud, "n-1", now, keys)
    }

    @Test fun jwksDocumentIsParsedIntoWorkingKeys() {
        val pub = pair.public as RSAPublicKey
        fun enc(n: java.math.BigInteger): String { var b = n.toByteArray(); if (b[0] == 0.toByte()) b = b.copyOfRange(1, b.size); return b64(b) }
        val json = """{"keys":[{"kty":"RSA","kid":"k1","alg":"RS256","use":"sig","n":"${enc(pub.modulus)}","e":"${enc(pub.publicExponent)}"},{"kty":"EC","kid":"skip"}]}"""
        val parsed = GoogleIdTokenVerifier.parseJwks(json)
        assertEquals(setOf("k1"), parsed.keys)
        GoogleIdTokenVerifier.verify(token(), aud, "n-1", now, parsed)
    }
}

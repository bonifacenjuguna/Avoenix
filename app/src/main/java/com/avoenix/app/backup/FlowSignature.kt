package com.avoenix.app.backup

import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Who signed a shared flow file and whether the signature still matches the file. */
class SignatureInfo(val fingerprint: String, val publicKey: ByteArray, val valid: Boolean, val signerName: String)

/**
 * Signatures on shared flow files. The signing key is made on the phone and never leaves it (see FlowSigner). The signature covers the
 * file's manifest, and the manifest holds the SHA-256 of every flow in the file, so changing any flow after signing breaks it.
 *
 * What a signature proves: the file has not been changed since it was signed, and it came from whoever holds that key. It does NOT prove
 * who that person is. The app shows the key's fingerprint, remembers keys you chose to trust, and says "new signer" for any other.
 * Plain Kotlin (java.security only), so it is unit-tested.
 */
object FlowSignature {
    const val ENTRY = "signature.json"
    const val ALGORITHM = "ECDSA-P256-SHA256"
    private const val JCA = "SHA256withECDSA"

    /** "3F:A2:..." from the first 10 bytes of the key's SHA-256. Short enough to compare by eye. */
    fun fingerprint(publicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKey).take(10).joinToString(":") { "%02X".format(it) }

    fun create(privateKey: PrivateKey, publicKey: ByteArray, manifest: ByteArray, signerName: String): ByteArray {
        val s = Signature.getInstance(JCA)
        s.initSign(privateKey)
        s.update(manifest)
        val sig = s.sign()
        val enc = Base64.getEncoder()
        return JSONObject().put("alg", ALGORITHM).put("pub", enc.encodeToString(publicKey)).put("sig", enc.encodeToString(sig))
            .put("signer", fingerprint(publicKey)).put("name", signerName.trim().take(60)).toString(2).toByteArray(Charsets.UTF_8)
    }

    /** Reads signature.json and checks it against the manifest. Null when the entry is not a signature at all. */
    fun verify(signatureJson: ByteArray, manifest: ByteArray): SignatureInfo? = try {
        val o = JSONObject(String(signatureJson, Charsets.UTF_8))
        if (o.optString("alg") != ALGORITHM) null
        else {
            val dec = Base64.getDecoder()
            val pub = dec.decode(o.getString("pub"))
            val sig = dec.decode(o.getString("sig"))
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pub))
            val v = Signature.getInstance(JCA)
            v.initVerify(key)
            v.update(manifest)
            SignatureInfo(fingerprint(pub), pub, v.verify(sig), o.optString("name").take(60))
        }
    } catch (e: Exception) {
        null
    }
}

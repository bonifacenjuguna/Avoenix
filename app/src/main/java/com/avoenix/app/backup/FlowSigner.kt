package com.avoenix.app.backup

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

/**
 * The phone's signing key for shared flows: an EC P-256 key made inside the Android Keystore the first time a flow is shared.
 * The private part never leaves the Keystore; only the public key and the signature go into the shared file (see [FlowSignature]).
 * The key needs no fingerprint, because sharing is already behind the app lock's "Sharing a flow" check.
 */
object FlowSigner {
    private const val ALIAS = "avoenix_flow_signing"

    private fun keys(): Pair<PrivateKey, ByteArray> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            gen.initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            gen.generateKeyPair()
        }
        return (ks.getKey(ALIAS, null) as PrivateKey) to ks.getCertificate(ALIAS).publicKey.encoded
    }

    fun signer(signerName: String) = AvxCodec.Signer { manifest ->
        val (priv, pub) = keys()
        FlowSignature.create(priv, pub, manifest, signerName)
    }

    /** This phone's own signing fingerprint, so a person can read it out to a friend, or null if the Keystore cannot be used. */
    fun myFingerprint(): String? = runCatching { FlowSignature.fingerprint(keys().second) }.getOrNull()
}

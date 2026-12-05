package com.avoenix.app.security

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The format of one encrypted value kept in the app's storage: "enc1:" + Base64(iv | ciphertext+tag).
 * It is the platform's AES-256-GCM, nothing custom. The name of the setting is bound to the value as associated data,
 * so an encrypted value copied from one setting to another does not open.
 *
 * Plain Kotlin on purpose (no Android classes) so it is unit-tested. The key itself is looked after by [Vault].
 */
object VaultCodec {
    const val PREFIX = "enc1:"
    const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun isEncrypted(s: String?): Boolean = s != null && s.startsWith(PREFIX)

    fun newKey(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(KEY_BYTES).also { random.nextBytes(it) }

    fun encrypt(key: ByteArray, plain: String, context: String, random: SecureRandom = SecureRandom()): String {
        require(key.size == KEY_BYTES) { "key must be 32 bytes" }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        c.updateAAD(context.toByteArray(Charsets.UTF_8))
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().withoutPadding().encodeToString(iv + ct)
    }

    /**
     * The original text, or null when the value cannot be opened (wrong key, wrong setting, damaged).
     * A value that was never encrypted (saved by an older version) is returned as it is.
     */
    fun decrypt(key: ByteArray, stored: String, context: String): String? {
        if (!isEncrypted(stored)) return stored
        return try {
            val raw = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
            if (raw.size < IV_BYTES + TAG_BITS / 8) return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, IV_BYTES)))
            c.updateAAD(context.toByteArray(Charsets.UTF_8))
            String(c.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }
}

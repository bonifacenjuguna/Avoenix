package com.avoenix.app.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional password protection. Nothing here is custom cryptography: it is the platform's AES-256-GCM
 * (authenticated encryption) with a key derived by PBKDF2-HMAC-SHA256 from the password and a random salt.
 *
 * File layout of a protected backup:
 *   "AVXE" | version(1) | kdf(1: PBKDF2-SHA256) | iterations(4, big endian) | saltLen(1) | salt | nonceLen(1) | nonce | ciphertext+tag
 * Every byte before the ciphertext is bound to it as GCM associated data, so the header cannot be altered
 * without the file failing to open. The plain package inside is the ZIP described in AvxCodec.
 */
object AvxCrypto {
    private val MAGIC = byteArrayOf('A'.code.toByte(), 'V'.code.toByte(), 'X'.code.toByte(), 'E'.code.toByte())
    const val VERSION = 1
    private const val KDF_PBKDF2_SHA256 = 1
    const val DEFAULT_ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 5_000_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    fun isEncrypted(b: ByteArray): Boolean = b.size > 4 && (0..3).all { b[it] == MAGIC[it] }

    fun encrypt(plain: ByteArray, password: CharArray, iterations: Int = DEFAULT_ITERATIONS, random: SecureRandom = SecureRandom()): ByteArray {
        require(password.isNotEmpty()) { "A password is required" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val header = ByteBuffer.allocate(4 + 1 + 1 + 4 + 1 + salt.size + 1 + nonce.size)
            .put(MAGIC).put(VERSION.toByte()).put(KDF_PBKDF2_SHA256.toByte()).putInt(iterations)
            .put(salt.size.toByte()).put(salt).put(nonce.size.toByte()).put(nonce).array()
        val key = deriveKey(password, salt, iterations)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
            c.updateAAD(header)
            header + c.doFinal(plain)
        } finally { runCatching { key.encoded.fill(0) } }
    }

    fun decrypt(blob: ByteArray, password: CharArray): ByteArray {
        if (!isEncrypted(blob)) throw BackupException(BackupException.Code.NOT_A_BACKUP, "This is not a protected backup.")
        if (password.isEmpty()) throw BackupException(BackupException.Code.NEEDS_PASSWORD, "Enter the password for this backup.")
        val buf = ByteBuffer.wrap(blob)
        try {
            buf.position(4)
            val version = buf.get().toInt(); val kdf = buf.get().toInt(); val iterations = buf.int
            if (version > VERSION) throw BackupException(BackupException.Code.UNSUPPORTED_VERSION, "This backup was protected by a newer version of Avoenix. Update the app to open it.")
            if (version < 1 || kdf != KDF_PBKDF2_SHA256 || iterations !in MIN_ITERATIONS..MAX_ITERATIONS)
                throw BackupException(BackupException.Code.CORRUPTED, "The protection header of this backup is not valid.")
            val saltLen = buf.get().toInt() and 0xFF
            if (saltLen < 8 || saltLen > 64) throw BackupException(BackupException.Code.CORRUPTED, "The protection header of this backup is not valid.")
            val salt = ByteArray(saltLen).also { buf.get(it) }
            val nonceLen = buf.get().toInt() and 0xFF
            if (nonceLen != NONCE_BYTES) throw BackupException(BackupException.Code.CORRUPTED, "The protection header of this backup is not valid.")
            val nonce = ByteArray(nonceLen).also { buf.get(it) }
            val headerLen = buf.position()
            if (blob.size - headerLen < TAG_BITS / 8) throw BackupException(BackupException.Code.CORRUPTED, "The backup is damaged.")
            val key = deriveKey(password, salt, iterations)
            try {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
                c.updateAAD(blob, 0, headerLen)
                return c.doFinal(blob, headerLen, blob.size - headerLen)
            } finally { runCatching { key.encoded.fill(0) } }
        } catch (e: BackupException) { throw e }
        catch (e: AEADBadTagException) { throw BackupException(BackupException.Code.WRONG_PASSWORD, "Wrong password, or the file is damaged.") }
        catch (e: GeneralSecurityException) { throw BackupException(BackupException.Code.WRONG_PASSWORD, "Wrong password, or the file is damaged.") }
        catch (e: java.nio.BufferUnderflowException) { throw BackupException(BackupException.Code.CORRUPTED, "The backup is damaged.") }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword() }
    }
}

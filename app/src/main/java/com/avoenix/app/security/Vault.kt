package com.avoenix.app.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Looks after the key that protects Avoenix's stored flows, schedules, rules and history.
 *
 * A random 256-bit data key does the encryption (see [VaultCodec]). That key is itself stored only in wrapped form, locked by an
 * Android Keystore key that never leaves the secure hardware (or the Keystore service on phones without it) and cannot be exported.
 * This key needs no fingerprint: the scheduler and the notification rules have to work while the phone is locked and Avoenix is closed.
 * What it protects against is the stored data being read from a copy of the app's files (a backup, a file manager with root, a lost device
 * that was taken apart). It does not protect against someone who can use Avoenix itself; that is what the app lock is for.
 *
 * If the Keystore cannot be used on a phone, [available] is false and Avoenix works as before (data readable in private storage).
 */
object Vault {
    private const val TAG = "AvoenixVault"
    private const val KEK_ALIAS = "avoenix_vault_kek"
    private const val PREFS = "avoenix_vault"
    private const val WRAPPED = "dek"

    private val lock = Any()
    @Volatile private var dek: ByteArray? = null
    @Volatile private var broken = false
    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs == null) prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** True when values can be encrypted and opened on this phone. */
    fun available(): Boolean = key() != null

    /** The encrypted form of [plain], or [plain] itself when the Keystore is not usable. [context] is the name of the setting. */
    fun encrypt(plain: String, context: String): String {
        val k = key() ?: return plain
        return try { VaultCodec.encrypt(k, plain, context) } catch (e: Exception) { plain }
    }

    /** The original text, or null when the value is encrypted and cannot be opened. A value that was never encrypted is returned as it is. */
    fun decrypt(stored: String, context: String): String? {
        if (!VaultCodec.isEncrypted(stored)) return stored
        val k = key() ?: return null
        return VaultCodec.decrypt(k, stored, context)
    }

    /** Seals a short secret (such as the automatic-backup password). Null when the Keystore cannot be used, so a secret is never saved readable. */
    fun seal(plain: String, context: String): String? {
        val k = key() ?: return null
        return try { VaultCodec.encrypt(k, plain, context) } catch (e: Exception) { null }
    }

    private fun key(): ByteArray? {
        dek?.let { return it }
        if (broken) return null
        synchronized(lock) {
            dek?.let { return it }
            val pr = prefs ?: return null
            try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val wrapped = pr.getString(WRAPPED, null)
                if (wrapped != null && ks.containsAlias(KEK_ALIAS)) {
                    val opened = try { unwrap(ks, wrapped) } catch (e: Exception) { null }
                    if (opened != null) { dek = opened; return opened }
                    Log.w(TAG, "The stored data key could not be opened; a new one is made. Data encrypted with the old key cannot be read.")
                }
                val fresh = VaultCodec.newKey()
                pr.edit().putString(WRAPPED, wrap(kek(ks), fresh)).commit()
                dek = fresh
                return fresh
            } catch (e: Exception) {
                broken = true
                Log.w(TAG, "Keystore not usable (${e.javaClass.simpleName}); data stays in private storage unencrypted.")
                return null
            }
        }
    }

    private fun kek(ks: KeyStore): SecretKey {
        (ks.getKey(KEK_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEK_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun wrap(kek: SecretKey, data: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, kek)
        val ct = c.doFinal(data)
        val enc = Base64.getEncoder()
        return enc.encodeToString(c.iv) + ":" + enc.encodeToString(ct)
    }

    private fun unwrap(ks: KeyStore, wrapped: String): ByteArray {
        val kek = ks.getKey(KEK_ALIAS, null) as SecretKey
        val dec = Base64.getDecoder()
        val parts = wrapped.split(':')
        require(parts.size == 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, dec.decode(parts[0])))
        return c.doFinal(dec.decode(parts[1]))
    }
}

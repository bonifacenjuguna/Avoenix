package com.avoenix.app.security

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What this phone can do to check that it is you. */
enum class DeviceAuth(val label: String) {
    BIOMETRIC_AND_LOCK("Fingerprint or face, with your screen lock as a back-up"),
    LOCK_ONLY("Your screen lock (no fingerprint or face is set up)"),
    NONE("Nothing is set up on this phone yet")
}

/** Everything about the fingerprint / face / screen-lock check that needs Android. The rules live in [LockPolicy]. */
object Biometrics {
    /** Which checks to accept. Fingerprint or face (strong) with the screen lock as a back-up; on Android 9 and 10 the platform only allows "weak" in that mix. */
    fun authenticators(): Int =
        if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun status(ctx: Context): DeviceAuth {
        val bm = BiometricManager.from(ctx)
        return when {
            bm.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS -> DeviceAuth.BIOMETRIC_AND_LOCK
            bm.canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS -> DeviceAuth.LOCK_ONLY
            else -> DeviceAuth.NONE
        }
    }

    fun canAuthenticate(ctx: Context): Boolean = status(ctx) != DeviceAuth.NONE
    fun hasStrongBiometric(ctx: Context): Boolean = status(ctx) == DeviceAuth.BIOMETRIC_AND_LOCK

    /** The activity behind a Compose context, if it is a FragmentActivity (the biometric prompt needs one). */
    fun activityOf(ctx: Context): FragmentActivity? {
        var c: Context? = ctx
        while (c is ContextWrapper) { if (c is FragmentActivity) return c; c = c.baseContext }
        return null
    }

    /**
     * Shows the system prompt. [onResult] gets true only for a successful check. [onFailedTry] is told about each unrecognised finger or
     * face (the prompt stays open). [onLockout] is told when Android itself locks the sensor for a while.
     */
    fun prompt(
        activity: FragmentActivity, title: String, subtitle: String?,
        onFailedTry: () -> Unit = {}, onLockout: () -> Unit = {}, onResult: (Boolean) -> Unit
    ) {
        val auth = authenticators()
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationFailed() = onFailedTry()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode == BiometricPrompt.ERROR_LOCKOUT || errorCode == BiometricPrompt.ERROR_LOCKOUT_PERMANENT) onLockout()
                onResult(false)
            }
        }
        try {
            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).apply { if (subtitle != null) setSubtitle(subtitle) }
                .setAllowedAuthenticators(auth).setConfirmationRequired(false).build()
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), cb).authenticate(info)
        } catch (e: Exception) {
            onResult(false)
        }
    }
}

/**
 * A Keystore key that can only be used right after a fingerprint or face check (a "crypto-bound" prompt). It protects the backup password
 * if the person chooses to save it: opening it needs the fingerprint every time. If fingerprints are added or removed on the phone, Android
 * invalidates the key and the saved password is dropped, so a newly added finger cannot open it.
 */
object GateKey {
    private const val ALIAS = "avoenix_gate_key"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        val ks = store()
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return try {
            val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            if (Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            else @Suppress("DEPRECATION") b.setUserAuthenticationValidityDurationSeconds(-1)
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(b.build())
            gen.generateKey()
        } catch (e: Exception) { null }
    }

    fun forget() { runCatching { store().deleteEntry(ALIAS) } }

    private fun encryptCipher(): Cipher? {
        return try {
            val k = key(true) ?: return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k)
            c
        } catch (e: KeyPermanentlyInvalidatedException) { forget(); null } catch (e: Exception) { null }
    }

    private fun decryptCipher(iv: ByteArray): Cipher? {
        return try {
            val k = key(false) ?: return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            c
        } catch (e: KeyPermanentlyInvalidatedException) { forget(); null } catch (e: Exception) { null }
    }

    private fun cryptoPrompt(activity: FragmentActivity, title: String, subtitle: String?, cipher: Cipher, onDone: (Cipher?) -> Unit) {
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onDone(result.cryptoObject?.cipher)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onDone(null)
        }
        try {
            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).apply { if (subtitle != null) setSubtitle(subtitle) }
                .setAllowedAuthenticators(BIOMETRIC_STRONG).setNegativeButtonText("Cancel").setConfirmationRequired(false).build()
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), cb).authenticate(info, BiometricPrompt.CryptoObject(cipher))
        } catch (e: Exception) { onDone(null) }
    }

    /** Asks for a fingerprint or face, then stores [secret] encrypted. [onDone] gets true when it was saved. */
    fun save(activity: FragmentActivity, secret: CharArray, onDone: (String?) -> Unit) {
        val c = encryptCipher() ?: run { onDone(null); return }
        cryptoPrompt(activity, "Save the backup password", "Your fingerprint or face will open it next time", c) { cipher ->
            if (cipher == null) { onDone(null); return@cryptoPrompt }
            val bytes = String(secret).toByteArray(Charsets.UTF_8)
            try {
                val ct = cipher.doFinal(bytes)
                val enc = Base64.getEncoder()
                onDone(enc.encodeToString(cipher.iv) + ":" + enc.encodeToString(ct))
            } catch (e: Exception) { onDone(null) } finally { bytes.fill(0) }
        }
    }

    /** Asks for a fingerprint or face, then returns the saved secret (the caller must wipe it after use). */
    fun open(activity: FragmentActivity, saved: String, onDone: (CharArray?) -> Unit) {
        val parts = saved.split(':')
        if (parts.size != 2) { onDone(null); return }
        val dec = Base64.getDecoder()
        val iv = try { dec.decode(parts[0]) } catch (e: Exception) { onDone(null); return }
        val c = decryptCipher(iv) ?: run { onDone(null); return }
        cryptoPrompt(activity, "Use the saved backup password", null, c) { cipher ->
            if (cipher == null) { onDone(null); return@cryptoPrompt }
            try {
                val plain = cipher.doFinal(dec.decode(parts[1]))
                val chars = String(plain, Charsets.UTF_8).toCharArray()
                plain.fill(0)
                onDone(chars)
            } catch (e: Exception) { onDone(null) }
        }
    }
}

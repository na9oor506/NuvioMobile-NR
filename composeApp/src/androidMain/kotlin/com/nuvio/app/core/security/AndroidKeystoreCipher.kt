package com.nuvio.app.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts local sensitive credentials (API keys, passwords) using
 * an AES-256-GCM key stored in AndroidKeyStore.
 *
 * Values encrypted by this helper are prefixed with "v1:".
 */
internal object AndroidKeystoreCipher {
    private const val TAG = "AndroidKeystoreCipher"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "nuvio_nr_secrets_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "v1:"
    private const val IV_LEN_BYTES = 12
    private const val TAG_BITS = 128

    fun needsMigration(stored: String?): Boolean {
        val raw = stored.orEmpty()
        return raw.isNotBlank() && !raw.startsWith(PREFIX)
    }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
    }.onFailure { err ->
        Log.e(TAG, "AndroidKeyStore unavailable: ${err.javaClass.simpleName}: ${err.message}")
    }.getOrNull()

    fun encrypt(plaintext: String): String {
        val trimmed = plaintext.trim()
        if (trimmed.isEmpty()) return ""
        val key = getOrCreateKey() ?: return trimmed
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.onFailure { err ->
            Log.e(TAG, "Keystore encryption failed: ${err.javaClass.simpleName}: ${err.message}")
        }.getOrElse { trimmed }
    }

    fun decrypt(stored: String?): String {
        val raw = stored.orEmpty()
        if (raw.isEmpty()) return ""
        if (!raw.startsWith(PREFIX)) return raw
        val key = getOrCreateKey() ?: return ""
        return runCatching {
            val payload = Base64.decode(raw.removePrefix(PREFIX), Base64.NO_WRAP)
            if (payload.size <= IV_LEN_BYTES) return ""
            val iv = payload.copyOfRange(0, IV_LEN_BYTES)
            val ct = payload.copyOfRange(IV_LEN_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.onFailure { err ->
            Log.e(TAG, "Keystore decryption failed (key rotated or corrupted): ${err.javaClass.simpleName}: ${err.message}")
        }.getOrElse { "" }
    }
}

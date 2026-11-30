package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encryption engine for Rebitto's
 * 100% on-device encrypted Room database and private local file vault.
 */
class LocalVaultCrypto(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    private val lock = Any()
    @Volatile
    private var cachedKey: SecretKey? = null

    fun encryptString(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val encryptedBytes = encryptBytes(plaintext.toByteArray(Charsets.UTF_8))
        return ENCRYPTED_PREFIX + Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
    }

    fun decryptString(ciphertext: String): String {
        if (ciphertext.isEmpty()) return ""
        if (!ciphertext.startsWith(ENCRYPTED_PREFIX)) {
            return ciphertext
        }
        return try {
            val raw = Base64.decode(ciphertext.removePrefix(ENCRYPTED_PREFIX), Base64.NO_WRAP)
            String(decryptBytes(raw), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt local vault string", e)
            "[Unable to decrypt local record]"
        }
    }

    fun encryptBytes(plainBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainBytes)
        return ByteBuffer.allocate(4 + iv.size + cipherBytes.size)
            .putInt(iv.size)
            .put(iv)
            .put(cipherBytes)
            .array()
    }

    fun decryptBytes(payload: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(payload)
        val ivLength = buffer.int
        require(ivLength in 12..16) { "Invalid AES-GCM IV length: $ivLength" }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val cipherBytes = ByteArray(buffer.remaining())
        buffer.get(cipherBytes)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateSecretKey(),
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        )
        return cipher.doFinal(cipherBytes)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(lock) {
            cachedKey?.let { return it }
            val key = try {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = keyStore.getKey(keyAlias, null) as? SecretKey
                existing ?: generateKeyStoreKey()
            } catch (e: Exception) {
                // Fallback solely for local JVM/Robolectric tests where AndroidKeyStore is unavailable.
                Log.w(TAG, "AndroidKeyStore unavailable; using ephemeral in-memory AES-256 key", e)
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES).apply {
                    init(KEY_SIZE_BITS)
                }.generateKey()
            }
            cachedKey = key
            return key
        }
    }

    private fun generateKeyStoreKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val TAG = "LocalVaultCrypto"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "rebitto_local_vault_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val ENCRYPTED_PREFIX = "enc_v1:"
    }
}

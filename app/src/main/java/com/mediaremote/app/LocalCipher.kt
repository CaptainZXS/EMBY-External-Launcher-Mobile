package com.mediaremote.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed field encryption for user-specific metadata stored
 * in the local SQLite database (raw Emby item JSON, overviews, original file
 * names and local file paths). Uses authenticated AES-256-GCM.
 *
 * Decryption failures (corrupted value or invalidated keystore key) return
 * null instead of crashing or deleting recoverable rows. New encryption
 * recreates an invalidated key safely.
 */
object LocalCipher {
    private const val KEY_ALIAS = "media_remote_launcher_metadata_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val PREFIX = "v1:"

    fun encrypt(plain: String?): String {
        if (plain.isNullOrEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val combined = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: InvalidKeyException) {
            // Only a genuinely invalidated key (e.g. device credential reset)
            // may be recreated. Generic/transient failures must never delete the
            // active key, which would make all previously encrypted rows unreadable.
            try {
                deleteKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val combined = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
                PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
            } catch (_: Exception) {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    fun decrypt(value: String?): String? {
        if (value.isNullOrEmpty()) return ""
        if (!value.startsWith(PREFIX)) return value // already plaintext (legacy/corrupt fallback)
        return try {
            val raw = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size <= IV_LENGTH) return null
            val iv = raw.copyOfRange(0, IV_LENGTH)
            val encrypted = raw.copyOfRange(IV_LENGTH, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun deleteKey() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        } catch (_: Exception) { }
    }
}

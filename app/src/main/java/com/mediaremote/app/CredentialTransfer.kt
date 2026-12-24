package com.mediaremote.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-protected encrypted credential transfer between installations.
 *
 * The export file never contains plaintext passwords or access tokens: the
 * profile/token payload is encrypted with AES-256-GCM using a key derived from
 * the user's passphrase via PBKDF2-HMAC-SHA256 (120,000 iterations, random salt
 * and IV). Files are validated strictly before any import touches local data.
 */
object CredentialTransfer {
    const val FORMAT = "emby-launcher-credentials-v1"
    const val MIN_PASSPHRASE_LENGTH = 8
    const val MAX_FILE_BYTES = 512 * 1024
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF = "PBKDF2WithHmacSHA256"

    class InvalidCredentialsFile(message: String) : Exception(message)

    fun export(snapshot: CredentialSnapshot, passphrase: String): String {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Use a passphrase of at least $MIN_PASSPHRASE_LENGTH characters."
        }
        val payload = JSONObject().apply {
            put("format", FORMAT)
            put("exportedAt", System.currentTimeMillis())
            put("activeKey", snapshot.activeKey)
            val profiles = JSONArray()
            for (profile in snapshot.profiles) {
                val url = EmbyUrlUtils.normalizeServerUrl(profile.serverUrl) ?: continue
                profiles.put(JSONObject()
                    .put("key", profile.key)
                    .put("serverUrl", url)
                    .put("serverId", profile.serverId)
                    .put("serverName", profile.serverName)
                    .put("serverVersion", profile.serverVersion)
                    .put("userId", profile.userId)
                    .put("userName", profile.userName)
                    .put("accessToken", profile.accessToken))
            }
            put("profiles", profiles)
            snapshot.remembered?.let { remembered ->
                val url = EmbyUrlUtils.normalizeServerUrl(remembered.serverUrl) ?: return@let
                put("remembered", JSONObject()
                    .put("serverUrl", url)
                    .put("username", remembered.username)
                    .put("password", remembered.password))
            }
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("format", FORMAT)
            .put("kdf", KDF)
            .put("iterations", ITERATIONS)
            .put("salt", b64(salt))
            .put("iv", b64(iv))
            .put("ciphertext", b64(encrypted))
            .toString()
    }

    fun import(exportedText: String, passphrase: String): CredentialSnapshot {
        if (exportedText.length > MAX_FILE_BYTES) {
            throw InvalidCredentialsFile("This credentials file is too large.")
        }
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            throw InvalidCredentialsFile("Use a passphrase of at least $MIN_PASSPHRASE_LENGTH characters.")
        }
        val outer = try {
            JSONObject(exportedText)
        } catch (_: Exception) {
            throw InvalidCredentialsFile("This is not a valid credentials file.")
        }
        if (outer.optString("format") != FORMAT || outer.optString("kdf") != KDF) {
            throw InvalidCredentialsFile("Unsupported credentials file format.")
        }
        val iterations = outer.optInt("iterations")
        if (iterations != ITERATIONS) {
            throw InvalidCredentialsFile("Unsupported credentials file protection settings.")
        }
        val salt = try { unb64(outer.optString("salt")) } catch (_: Exception) {
            throw InvalidCredentialsFile("Corrupted credentials file.")
        }
        val iv = try { unb64(outer.optString("iv")) } catch (_: Exception) {
            throw InvalidCredentialsFile("Corrupted credentials file.")
        }
        val ciphertext = try { unb64(outer.optString("ciphertext")) } catch (_: Exception) {
            throw InvalidCredentialsFile("Corrupted credentials file.")
        }
        if (salt.size != SALT_BYTES || iv.size != IV_BYTES || ciphertext.isEmpty()) {
            throw InvalidCredentialsFile("Corrupted credentials file.")
        }
        val plaintext = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            throw InvalidCredentialsFile("Incorrect passphrase or corrupted credentials file.")
        }
        val inner = try {
            JSONObject(plaintext)
        } catch (_: Exception) {
            throw InvalidCredentialsFile("Corrupted credentials payload.")
        }
        if (inner.optString("format") != FORMAT) {
            throw InvalidCredentialsFile("Unexpected credentials payload.")
        }
        val profiles = mutableListOf<ExportedProfile>()
        val array = inner.optJSONArray("profiles") ?: JSONArray()
        if (array.length() > 200) throw InvalidCredentialsFile("Too many profiles in credentials file.")
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = EmbyUrlUtils.normalizeServerUrl(obj.optString("serverUrl"))
                ?: throw InvalidCredentialsFile("Invalid server address in credentials file.")
            val key = obj.optString("key").trim().ifBlank {
                EmbySessionStore.profileKey(url, obj.optString("userId"), obj.optString("serverId"))
            }
            val userId = obj.optString("userId").trim()
            val token = obj.optString("accessToken").trim()
            if (token.isNotBlank() && userId.isBlank()) {
                throw InvalidCredentialsFile("Credentials file contains a token without a user ID.")
            }
            profiles.add(
                ExportedProfile(
                    key = key,
                    serverUrl = url,
                    serverId = obj.optString("serverId").trim(),
                    serverName = obj.optString("serverName").trim(),
                    serverVersion = obj.optString("serverVersion").trim(),
                    userId = userId,
                    userName = obj.optString("userName").trim(),
                    accessToken = token
                )
            )
        }
        val rememberedObj = inner.optJSONObject("remembered")
        val remembered = rememberedObj?.let { obj ->
            val url = EmbyUrlUtils.normalizeServerUrl(obj.optString("serverUrl"))
                ?: throw InvalidCredentialsFile("Invalid remembered server address.")
            val username = obj.optString("username").trim()
            val password = obj.optString("password")
            if (username.isBlank() || password.isEmpty()) {
                throw InvalidCredentialsFile("Invalid remembered credentials.")
            }
            RememberedCredentials(url, username, password)
        }
        return CredentialSnapshot(
            profiles = profiles,
            remembered = remembered,
            activeKey = inner.optString("activeKey").trim()
        )
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            val raw = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    internal interface Base64Codec {
        fun encode(bytes: ByteArray): String
        fun decode(text: String): ByteArray
    }

    private val androidBase64 = object : Base64Codec {
        override fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
        override fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
    }

    @Volatile
    internal var codec: Base64Codec = androidBase64

    private fun b64(bytes: ByteArray): String = codec.encode(bytes)

    private fun unb64(text: String): ByteArray = codec.decode(text)

    /** Suggested unique export filename (no credentials included). */
    fun suggestedFileName(): String = "emby-launcher-credentials-${UUID.randomUUID().toString().take(8)}.json"
}

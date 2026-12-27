package com.mediaremote.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Emby session data held by the native layer.
 *
 * The access token is persisted only in Android Keystore AES-GCM encrypted
 * storage. JavaScript receives the non-secret snapshot ([infoJson]) and never
 * sees the token after sign-in.
 */
data class EmbySession(
    val profileKey: String = "",
    val serverUrl: String,
    val accessToken: String,
    val userId: String,
    val userName: String,
    val serverId: String,
    val serverName: String = "",
    val serverVersion: String = ""
) {
    fun infoJson(): JSONObject = JSONObject()
        .put("hasSession", true)
        .put("profileKey", profileKey)
        .put("serverUrl", serverUrl)
        .put("userId", userId)
        .put("userName", userName)
        .put("serverId", serverId)
        .put("serverName", serverName)
        .put("serverVersion", serverVersion)
}

/**
 * Multi-entry Android Keystore secret store using AES-256-GCM.
 *
 * Each entry is encrypted independently with the same non-exportable Keystore
 * key and bound to its entry name via GCM AAD. Entries are stored as base64
 * (12-byte IV + ciphertext) in private SharedPreferences. Secrets are never
 * written to Room, DataStore, localStorage, logs or URLs.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun put(key: String, value: String): Boolean {
        if (key.isBlank()) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, encryptableMasterKey())
            cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
            val combined = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(entryKey(key), Base64.encodeToString(combined, Base64.NO_WRAP)).commit()
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun get(key: String): String? {
        if (key.isBlank()) return null
        return try {
            val blob = prefs.getString(entryKey(key), null) ?: return null
            decrypt(blob, key)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun remove(key: String) {
        if (key.isBlank()) return
        prefs.edit().remove(entryKey(key)).commit()
    }

    /** All logical secret keys (without the internal storage prefix). */
    @Synchronized
    fun keys(): Set<String> = prefs.all.keys
        .filter { it.startsWith("entry_") }
        .map { it.removePrefix("entry_") }
        .toSet()

    /** Decrypt the pre-multi-profile session blob (no AAD) once for migration. */
    @Synchronized
    fun decryptLegacy(blob: String): String? = try {
        decrypt(blob, null)
    } catch (_: Exception) {
        null
    }

    private fun decrypt(blob: String, aad: String?): String? {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        if (raw.size <= IV_LENGTH) return null
        val iv = raw.copyOfRange(0, IV_LENGTH)
        val encrypted = raw.copyOfRange(IV_LENGTH, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, iv))
        if (aad != null) cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun entryKey(key: String): String = "entry_$key"

    private fun masterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return generateMasterKey()
    }

    /**
     * Returns a key that can actually encrypt. If Android permanently
     * invalidated the installed key (credential/biometric reset, OS upgrade),
     * unreadable legacy blobs are already unrecoverable; recreating the key
     * allows new sign-ins and Remember Me to work again instead of silently
     * failing every save with SESSION_SAVE_FAILED. Existing blobs are never
     * deleted here.
     */
    private fun encryptableMasterKey(): SecretKey {
        val key = masterKey()
        return try {
            val probe = Cipher.getInstance(TRANSFORMATION)
            probe.init(Cipher.ENCRYPT_MODE, key)
            key
        } catch (e: java.security.InvalidKeyException) {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
            generateMasterKey()
        }
    }

    private fun generateMasterKey(): SecretKey {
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

    companion object {
        const val PREFS_NAME = "media_remote_secrets_v1"
        const val KEY_ALIAS = "media_remote_emby_session_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
    }
}

/** One exported/imported server profile with its encrypted-at-rest access token. */
data class ExportedProfile(
    val key: String,
    val serverUrl: String,
    val serverId: String,
    val serverName: String,
    val serverVersion: String,
    val userId: String,
    val userName: String,
    val accessToken: String
)

/** Complete account snapshot for passphrase-protected transfer between installations. */
data class CredentialSnapshot(
    val profiles: List<ExportedProfile> = emptyList(),
    val remembered: RememberedCredentials? = null,
    val activeKey: String = ""
)

/** Credentials retained only when the user explicitly enables Remember Me. */
data class RememberedCredentials(
    val serverUrl: String,
    val username: String,
    val password: String
)

/**
 * Persistent Emby profiles and their secure access tokens.
 *
 * - Profile metadata (server URL/name/id/version, last user, timestamps) lives
 *   in private SharedPreferences without secrets.
 * - Access tokens live in [SecretStore] under `emby_token_<profileKey>`.
 * - Multiple server/user profiles are supported; one is active at a time.
 * - Logging out only removes the active token: transient network failures,
 *   app restarts and device reboots never destroy a valid saved session.
 * - Legacy single-session data (`emby_session_v1`) is migrated once.
 */
class EmbySessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PROFILES_PREFS, Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
    private val secrets = SecretStore(appContext)

    init {
        migrateLegacyIfNeeded()
    }

    private fun isLocalServerSession(serverUrl: String, serverId: String): Boolean {
        val manager = try { com.mediaremote.app.server.ServerManager.get(appContext) } catch (_: Exception) { return false }
        if (!manager.config.initialized) return false
        return serverId == manager.config.serverId ||
            EmbyUrlUtils.normalizeServerUrl(serverUrl) == EmbyUrlUtils.normalizeServerUrl(manager.baseUrl)
    }

    private fun isStandaloneSession(serverUrl: String, serverId: String): Boolean {
        if (isLocalServerSession(serverUrl, serverId)) return true
        var connection: java.net.HttpURLConnection? = null
        return try {
            connection = (java.net.URL(serverUrl.trimEnd('/') + "/System/Info/Public")
                .openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 1500
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Connection", "close")
            }
            if (connection.responseCode !in 200..299) return false
            val body = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val obj = JSONObject(body)
            obj.optString("ProductName").contains("Standalone", ignoreCase = true) ||
                obj.optString("ServerType").equals("standalone", ignoreCase = true)
        } catch (_: Exception) {
            false
        } finally {
            try { connection?.disconnect() } catch (_: Exception) { }
        }
    }

    fun profiles(): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        val list = profilesMutable()
        for (i in 0 until list.length()) list.optJSONObject(i)?.let { result.add(it) }
        return result
    }

    fun activeProfile(): JSONObject? {
        val active = prefs.getString(KEY_ACTIVE, null) ?: return null
        return profiles().firstOrNull { it.optString("key") == active }
    }

    fun activeSession(): EmbySession? {
        val profile = activeProfile() ?: return null
        val key = profile.optString("key").trim()
        val token = secrets.get(tokenKey(key)) ?: return null
        val serverUrl = EmbyUrlUtils.normalizeServerUrl(profile.optString("serverUrl")) ?: return null
        val userId = profile.optString("userId").trim()
        if (key.isBlank() || token.isBlank() || userId.isBlank()) return null
        return EmbySession(
            profileKey = key,
            serverUrl = serverUrl,
            accessToken = token,
            userId = userId,
            userName = profile.optString("userName"),
            serverId = profile.optString("serverId"),
            serverName = profile.optString("serverName"),
            serverVersion = profile.optString("serverVersion")
        )
    }

    /** Non-secret snapshot of every saved server/user profile. */
    fun profileList(): List<EmbyProfile> {
        val snapshot = snapshotJson()
        val array = snapshot.optJSONArray("profiles") ?: return emptyList()
        val result = mutableListOf<EmbyProfile>()
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { result.add(EmbyProfile.fromJson(it)) }
        }
        return result
    }

    fun activeProfileKey(): String = prefs.getString(KEY_ACTIVE, "").orEmpty()

    /**
     * Remove the active token after the server rejected it (HTTP 401) while
     * keeping the server/user profile for a one-tap re-authentication.
     */
    @Synchronized
    fun expireActive() {
        val key = prefs.getString(KEY_ACTIVE, null) ?: return
        secrets.remove(tokenKey(key))
    }

    /** Backwards-compatible alias for the active session. */
    fun load(): EmbySession? = activeSession()

    /** Backwards-compatible alias used by the existing WebView bridge. */
    fun save(session: EmbySession): Boolean = saveSession(session)

    /** Explicit sign-out of the active profile; never touches other profiles. */
    fun clear() = logoutActive()

    /** Update non-secret server metadata for a saved profile without changing its token. */
    @Synchronized
    fun updateServerMetadata(profileKey: String, serverName: String, serverVersion: String, serverId: String): Boolean {
        val key = profileKey.trim()
        if (key.isBlank()) return false
        val list = profilesMutable()
        var updated = false
        for (i in 0 until list.length()) {
            val profile = list.optJSONObject(i) ?: continue
            if (profile.optString("key") != key) continue
            if (serverName.isNotBlank()) profile.put("serverName", serverName.trim())
            if (serverVersion.isNotBlank()) profile.put("serverVersion", serverVersion.trim())
            if (serverId.isNotBlank()) profile.put("serverId", serverId.trim())
            updated = true
            break
        }
        return if (updated) saveProfiles(list, activeKey = prefs.getString(KEY_ACTIVE, "").orEmpty()) else false
    }

    /**
     * Update the saved endpoint after rediscovery matched the server's stable
     * Emby server ID. Updates every profile for that server so other users on
     * the same server keep working after a DHCP address change; access tokens
     * are keyed by the stable profile key and are never discarded.
     */
    @Synchronized
    fun updateServerEndpoint(
        serverId: String,
        profileKey: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean {
        val normalizedUrl = EmbyUrlUtils.normalizeServerUrl(serverUrl) ?: return false
        val sid = serverId.trim()
        val key = profileKey.trim()
        if (sid.isBlank() && key.isBlank()) return false
        val list = profilesMutable()
        var updated = false
        for (i in 0 until list.length()) {
            val profile = list.optJSONObject(i) ?: continue
            val matches = (sid.isNotBlank() && profile.optString("serverId").equals(sid, ignoreCase = true)) ||
                (sid.isBlank() && profile.optString("key") == key)
            if (!matches) continue
            profile.put("serverUrl", normalizedUrl)
            if (sid.isNotBlank()) profile.put("serverId", sid)
            if (serverName.isNotBlank()) profile.put("serverName", serverName.trim())
            if (serverVersion.isNotBlank()) profile.put("serverVersion", serverVersion.trim())
            updated = true
        }
        if (!updated) return false
        return saveProfiles(list, activeKey = prefs.getString(KEY_ACTIVE, "").orEmpty())
    }

    /** Record a successful authenticated connection and refreshed server metadata. */
    @Synchronized
    fun markConnected(
        profileKey: String,
        serverId: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean {
        val normalizedUrl = EmbyUrlUtils.normalizeServerUrl(serverUrl) ?: return false
        val key = profileKey.trim()
        if (key.isBlank()) return false
        val sid = serverId.trim()
        val list = profilesMutable()
        var updated = false
        val now = System.currentTimeMillis()
        for (i in 0 until list.length()) {
            val profile = list.optJSONObject(i) ?: continue
            val matches = profile.optString("key") == key ||
                (sid.isNotBlank() && profile.optString("serverId").equals(sid, ignoreCase = true))
            if (!matches) continue
            profile.put("serverUrl", normalizedUrl)
            if (sid.isNotBlank()) profile.put("serverId", sid)
            if (serverName.isNotBlank()) profile.put("serverName", serverName.trim())
            if (serverVersion.isNotBlank()) profile.put("serverVersion", serverVersion.trim())
            if (profile.optString("key") == key) {
                profile.put("lastUsedAt", now)
                profile.put("lastConnectedAt", now)
            }
            updated = true
        }
        if (!updated) return false
        return saveProfiles(list, activeKey = prefs.getString(KEY_ACTIVE, "").orEmpty())
    }

    /** Securely persist the sign-in credentials using the existing [SecretStore] encryption. */
    @Synchronized
    fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean {
        val normalized = EmbyUrlUtils.normalizeServerUrl(serverUrl) ?: return false
        if (username.isBlank() || password.isEmpty()) return false
        val json = JSONObject()
            .put("serverUrl", normalized)
            .put("username", username.trim())
            .put("password", password)
            .toString()
        return secrets.put(REMEMBER_KEY, json)
    }

    @Synchronized
    fun rememberedCredentials(): RememberedCredentials? {
        val raw = secrets.get(REMEMBER_KEY) ?: return null
        return try {
            val obj = JSONObject(raw)
            val url = EmbyUrlUtils.normalizeServerUrl(obj.optString("serverUrl")) ?: return null
            val user = obj.optString("username").trim()
            val pw = obj.optString("password")
            if (url.isBlank() || user.isBlank() || pw.isEmpty()) null
            else RememberedCredentials(url, user, pw)
        } catch (_: Exception) { null }
    }

    @Synchronized
    fun clearRememberedCredentials() {
        secrets.remove(REMEMBER_KEY)
    }

    @Synchronized
    fun saveSession(session: EmbySession, serverNameHint: String = "", serverVersionHint: String = ""): Boolean {
        val serverUrl = EmbyUrlUtils.normalizeServerUrl(session.serverUrl) ?: return false
        val userId = session.userId.trim()
        val serverId = session.serverId.trim()
        if (session.accessToken.isBlank() || userId.isBlank()) return false
        val list = profilesMutable()
        val now = System.currentTimeMillis()
        val localServer = isLocalServerSession(serverUrl, serverId)
        val standalone = localServer || isStandaloneSession(serverUrl, serverId)

        // Find an existing identity before generating a key: profiles saved by
        // older builds use URL-based keys, and a server IP change must reuse
        // that key so the encrypted token reference stays valid.
        val existingIndex = findProfileIndex(list, serverId, userId, session.userName, serverUrl, session.profileKey)
        val key = session.profileKey.ifBlank {
            if (existingIndex >= 0) list.optJSONObject(existingIndex)?.optString("key").orEmpty() else ""
        }.ifBlank { profileKey(serverUrl, userId, serverId) }
        if (!secrets.put(tokenKey(key), session.accessToken.trim())) return false

        var found = false
        var serverName = serverNameHint.ifBlank { session.serverName }
        var serverVersion = serverVersionHint.ifBlank { session.serverVersion }
        for (i in 0 until list.length()) {
            val existing = list.optJSONObject(i) ?: continue
            if (existing.optString("key") == key) {
                found = true
                if (serverName.isBlank()) serverName = existing.optString("serverName")
                if (serverVersion.isBlank()) serverVersion = existing.optString("serverVersion")
                existing.put("serverUrl", serverUrl)
                existing.put("serverName", serverName.ifBlank { hostOf(serverUrl) })
                existing.put("serverId", serverId)
                existing.put("serverVersion", serverVersion)
                existing.put("userId", userId)
                existing.put("userName", session.userName)
                existing.put("lastUsedAt", now)
                existing.put("lastConnectedAt", now)
                existing.put("isLocalServer", localServer)
                existing.put("isStandalone", standalone)
                break
            }
        }
        if (!found) {
            list.put(JSONObject()
                .put("key", key)
                .put("serverUrl", serverUrl)
                .put("serverName", serverName.ifBlank { hostOf(serverUrl) })
                .put("serverId", serverId)
                .put("serverVersion", serverVersion)
                .put("userId", userId)
                .put("userName", session.userName)
                .put("lastUsedAt", now)
                .put("lastConnectedAt", now)
                .put("isLocalServer", localServer)
                .put("isStandalone", standalone))
        }
        // Keep all other saved users of the same stable Emby server on the new
        // endpoint, without touching their encrypted tokens.
        if (serverId.isNotBlank()) {
            for (i in 0 until list.length()) {
                val profile = list.optJSONObject(i) ?: continue
                if (profile.optString("key") == key) continue
                if (!profile.optString("serverId").equals(serverId, ignoreCase = true)) continue
                profile.put("serverUrl", serverUrl)
                if (serverName.isNotBlank()) profile.put("serverName", serverName)
                if (serverVersion.isNotBlank()) profile.put("serverVersion", serverVersion)
            }
        }
        val saved = saveProfiles(list, activeKey = key)
        if (!saved) {
            secrets.remove(tokenKey(key))
            return false
        }
        return true
    }

    /**
     * Locate a saved profile for the same authenticated identity. Matching by
     * the stable Emby server ID (plus user) is authoritative across IP changes;
     * URL+user matching remains for legacy profiles saved without a server ID.
     */
    private fun findProfileIndex(
        list: JSONArray,
        serverId: String,
        userId: String,
        userName: String,
        serverUrl: String,
        preferKey: String
    ): Int {
        if (preferKey.isNotBlank()) {
            for (i in 0 until list.length()) {
                val profile = list.optJSONObject(i) ?: continue
                if (profile.optString("key") == preferKey) return i
            }
        }
        if (serverId.isNotBlank()) {
            for (i in 0 until list.length()) {
                val profile = list.optJSONObject(i) ?: continue
                if (!profile.optString("serverId").equals(serverId, ignoreCase = true)) continue
                if (profile.optString("userId").equals(userId, ignoreCase = true)) return i
            }
            // A profile that was logged out keeps its last user name but has no
            // user ID; reuse it when the same named user signs in again.
            for (i in 0 until list.length()) {
                val profile = list.optJSONObject(i) ?: continue
                if (!profile.optString("serverId").equals(serverId, ignoreCase = true)) continue
                if (profile.optString("userId").isBlank() &&
                    userName.isNotBlank() &&
                    profile.optString("userName").equals(userName, ignoreCase = true)
                ) return i
            }
        }
        // Legacy match by URL + user ID for profiles stored before server IDs
        // were persisted reliably.
        for (i in 0 until list.length()) {
            val profile = list.optJSONObject(i) ?: continue
            val savedUrl = EmbyUrlUtils.normalizeServerUrl(profile.optString("serverUrl")) ?: continue
            if (savedUrl == serverUrl && profile.optString("userId").equals(userId, ignoreCase = true)) return i
        }
        return -1
    }

    fun switchProfile(key: String): Boolean {
        val found = profiles().any { it.optString("key") == key }
        if (!found) return false
        return prefs.edit().putString(KEY_ACTIVE, key).commit()
    }

    @Synchronized
    fun logoutActive() {
        val key = prefs.getString(KEY_ACTIVE, null) ?: return
        secrets.remove(tokenKey(key))
        val list = profilesMutable()
        for (i in 0 until list.length()) {
            val profile = list.optJSONObject(i) ?: continue
            if (profile.optString("key") == key) {
                // Keep server/last-user metadata for quick sign-in, but clear
                // the authenticated user id and token reference.
                profile.put("userId", "")
                profile.put("lastUsedAt", System.currentTimeMillis())
                break
            }
        }
        saveProfiles(list, activeKey = key)
    }

    @Synchronized
    fun removeProfile(key: String): Boolean {
        val list = profilesMutable()
        var removed = false
        for (i in list.length() - 1 downTo 0) {
            if (list.optJSONObject(i)?.optString("key") == key) {
                list.remove(i)
                removed = true
            }
        }
        if (!removed) return false
        secrets.remove(tokenKey(key))
        val currentActive = prefs.getString(KEY_ACTIVE, null)
        var nextActive = if (currentActive == key) "" else (currentActive ?: "")
        if (nextActive.isBlank() && list.length() > 0) {
            nextActive = list.optJSONObject(0)?.optString("key").orEmpty()
        }
        saveProfiles(list, activeKey = nextActive)
        return true
    }

    /** In-memory, unencrypted snapshot used only as input to passphrase-encrypted export. */
    @Synchronized
    fun exportSnapshot(): CredentialSnapshot {
        val exported = profiles().mapNotNull { profile ->
            val key = profile.optString("key").trim()
            val token = secrets.get(tokenKey(key)).orEmpty()
            val url = EmbyUrlUtils.normalizeServerUrl(profile.optString("serverUrl")) ?: return@mapNotNull null
            ExportedProfile(
                key = key,
                serverUrl = url,
                serverId = profile.optString("serverId"),
                serverName = profile.optString("serverName"),
                serverVersion = profile.optString("serverVersion"),
                userId = profile.optString("userId"),
                userName = profile.optString("userName"),
                accessToken = token
            )
        }
        return CredentialSnapshot(
            profiles = exported,
            remembered = rememberedCredentials(),
            activeKey = activeProfileKey()
        )
    }

    /**
     * Merge an imported snapshot into existing data without deleting or
     * resetting any current profiles, tokens, settings or remembered login.
     */
    @Synchronized
    fun restoreSnapshot(snapshot: CredentialSnapshot): Int {
        var restored = 0
        for (entry in snapshot.profiles) {
            val session = EmbySession(
                profileKey = entry.key,
                serverUrl = entry.serverUrl,
                accessToken = entry.accessToken,
                userId = entry.userId,
                userName = entry.userName,
                serverId = entry.serverId,
                serverName = entry.serverName,
                serverVersion = entry.serverVersion
            )
            if (entry.accessToken.isNotBlank() && entry.userId.isNotBlank()) {
                if (saveSession(session, entry.serverName, entry.serverVersion)) restored++
            } else if (entry.key.isNotBlank()) {
                // Preserve a server association even when its token was revoked.
                val list = profilesMutable()
                val exists = (0 until list.length()).any {
                    list.optJSONObject(it)?.optString("key") == entry.key
                }
                if (!exists) {
                    list.put(JSONObject()
                        .put("key", entry.key)
                        .put("serverUrl", entry.serverUrl)
                        .put("serverId", entry.serverId)
                        .put("serverName", entry.serverName)
                        .put("serverVersion", entry.serverVersion)
                        .put("userId", "")
                        .put("userName", entry.userName)
                        .put("lastUsedAt", System.currentTimeMillis())
                        .put("lastConnectedAt", 0L))
                    if (saveProfiles(list, activeKey = activeProfileKey())) restored++
                }
            }
        }
        snapshot.remembered?.let { remembered ->
            saveRememberedCredentials(remembered.serverUrl, remembered.username, remembered.password)
        }
        if (snapshot.activeKey.isNotBlank() &&
            profiles().any { it.optString("key") == snapshot.activeKey } &&
            activeProfileKey().isBlank()
        ) {
            switchProfile(snapshot.activeKey)
        }
        return restored
    }

    fun snapshotJson(): JSONObject {
        val list = profiles()
        val active = prefs.getString(KEY_ACTIVE, null).orEmpty()
        val session = activeSession()
        val profilesArray = JSONArray()
        for (profile in list) {
            val key = profile.optString("key")
            val hasToken = !secrets.get(tokenKey(key)).isNullOrBlank()
            profilesArray.put(JSONObject()
                .put("key", key)
                .put("serverUrl", profile.optString("serverUrl"))
                .put("serverName", profile.optString("serverName"))
                .put("serverId", profile.optString("serverId"))
                .put("serverVersion", profile.optString("serverVersion"))
                .put("userId", profile.optString("userId"))
                .put("userName", profile.optString("userName"))
                .put("lastUsedAt", profile.optLong("lastUsedAt"))
                .put("lastConnectedAt", profile.optLong("lastConnectedAt"))
                .put("hasSession", hasToken && profile.optString("userId").isNotBlank()))
        }
        return JSONObject()
            .put("hasSession", session != null)
            .put("session", session?.infoJson() ?: JSONObject.NULL)
            .put("profiles", profilesArray)
            .put("activeProfileKey", active)
            .put("state", if (session != null) "active" else "signed_out")
    }

    private fun profilesMutable(): JSONArray {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveProfiles(list: JSONArray, activeKey: String): Boolean {
        return prefs.edit()
            .putString(KEY_PROFILES, list.toString())
            .putString(KEY_ACTIVE, activeKey)
            .commit()
    }

    private fun migrateLegacyIfNeeded() {
        // An empty profiles array from an interrupted migration or sign-out must
        // not prevent a still-present legacy single-session blob from migrating.
        if (prefs.contains(KEY_PROFILES) && profilesMutable().length() > 0) return
        try {
            val blob = legacyPrefs.getString(LEGACY_KEY_BLOB, null) ?: return
            val jsonText = secrets.decryptLegacy(blob) ?: return
            val obj = JSONObject(jsonText)
            val serverUrl = EmbyUrlUtils.normalizeServerUrl(obj.optString("serverUrl")) ?: return
            val token = obj.optString("accessToken")
            val userId = obj.optString("userId")
            if (token.isBlank() || userId.isBlank()) return
            val legacy = EmbySession(
                profileKey = profileKey(serverUrl, userId),
                serverUrl = serverUrl,
                accessToken = token,
                userId = userId,
                userName = obj.optString("userName"),
                serverId = obj.optString("serverId"),
                serverName = hostOf(serverUrl)
            )
            if (saveSession(legacy)) {
                legacyPrefs.edit().remove(LEGACY_KEY_BLOB).commit()
            }
        } catch (_: Exception) {
            // Leave legacy data untouched if migration could not complete.
        }
    }

    companion object {
        private const val PROFILES_PREFS = "media_remote_profiles_v1"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE = "active_profile_key"
        private const val LEGACY_PREFS = "media_remote_secure"
        private const val LEGACY_KEY_BLOB = "emby_session_v1"
        private const val REMEMBER_KEY = "emby_remember_credentials"

        /**
         * Stable profile key. When the Emby server ID is known it is derived
         * from server ID + user ID so a server IP/URL change never creates a
         * new profile or orphans the saved token. URL-based keys are kept only
         * for legacy sessions without a server ID.
         */
        fun profileKey(serverUrl: String, userId: String, serverId: String = ""): String {
            val normalizedUrl = EmbyUrlUtils.normalizeServerUrl(serverUrl)
                ?: serverUrl.trim().trimEnd('/')
            val sid = serverId.trim().lowercase()
            val uid = userId.trim().lowercase()
            val identity = if (sid.isNotBlank()) "sid:$sid|uid:$uid" else "url:$normalizedUrl|uid:$uid"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(identity.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
            return "${hex}_${userId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)}"
        }

        private fun tokenKey(profileKey: String) = "emby_token_$profileKey"

        private fun hostOf(url: String): String = try {
            java.net.URI(url).host ?: url
        } catch (_: Exception) {
            url
        }
    }
}

/**
 * Encrypted storage for Windows receiver pairing secrets, keyed by receiver
 * address (`host:port`). Completely independent from Emby credentials.
 */
class RemoteSecretStore(context: Context) {
    private val secrets = SecretStore(context.applicationContext)

    fun save(receiverKey: String, token: String, pin: String): Boolean {
        val key = receiverKey.trim()
        if (key.isEmpty()) return false
        val obj = JSONObject()
        if (token.isNotBlank()) obj.put("token", token.trim())
        // Keep the pairing PIN alongside any issued token so the user can
        // re-pair after a receiver token expires without hunting for the PIN.
        if (pin.isNotBlank()) obj.put("pin", pin.trim())
        if (obj.length() == 0) {
            secrets.remove(entryKey(key))
            return true
        }
        return secrets.put(entryKey(key), obj.toString())
    }

    fun load(receiverKey: String): JSONObject {
        val raw = secrets.get(entryKey(receiverKey.trim())) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    fun clear(receiverKey: String) {
        secrets.remove(entryKey(receiverKey.trim()))
    }

    private fun entryKey(receiverKey: String) = "remote_secret_$receiverKey"
}

package com.mediaremote.app.remote.data

import android.content.Context
import com.mediaremote.app.SecretStore
import com.mediaremote.app.remote.domain.RemoteSecretStorage
import com.mediaremote.app.remote.domain.RemoteStoredConnection
import org.json.JSONObject

/**
 * Keystore-backed storage for remote pairing secrets and TOFU certificate
 * fingerprints. Reuses the app's Android Keystore AES-256-GCM [SecretStore];
 * passwords and PINs are never written to plain SharedPreferences or logs.
 */
class RemoteSecureStore(context: Context) : RemoteSecretStorage {
    private val secrets = SecretStore(context.applicationContext)
    private val meta = context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)

    override fun saveConnection(connection: RemoteStoredConnection): Boolean {
        if (connection.host.isBlank()) return false
        val obj = JSONObject()
            .put("host", connection.host)
            .put("port", connection.port)
            .put("tls", connection.tls)
            .put("scheme", connection.scheme)
            .put("authMode", connection.authMode)
            .put("token", connection.token)
            .put("pin", connection.pin)
            .put("embyAccessToken", connection.embyAccessToken)
            .put("expiresAt", connection.expiresAt)
            .put("serverId", connection.serverId)
        val key = connectionKey(connection.host, connection.port)
        val ok = secrets.put(entryKey(key), obj.toString())
        if (ok) meta.edit().putString(KEY_LAST_CONNECTION, key).apply()
        return ok
    }

    override fun loadConnection(host: String, port: Int): RemoteStoredConnection? {
        val key = connectionKey(host, port)
        return fromJson(secrets.get(entryKey(key)), host, port)
    }

    override fun loadLastConnection(): RemoteStoredConnection? {
        val key = meta.getString(KEY_LAST_CONNECTION, "") ?: return null
        if (key.isBlank()) return null
        val json = secrets.get(entryKey(key)) ?: return null
        val parts = key.split('|')
        return fromJson(json, parts.firstOrNull().orEmpty(), parts.getOrNull(1)?.toIntOrNull() ?: 8765)
    }

    override fun updateToken(host: String, port: Int, token: String, expiresAt: String, embyAccessToken: String) {
        val current = loadConnection(host, port)
            ?: RemoteStoredConnection(host, port, tls = false, scheme = "http")
        saveConnection(current.copy(
            token = token,
            expiresAt = expiresAt,
            embyAccessToken = embyAccessToken.ifBlank { current.embyAccessToken },
            authMode = "token"
        ))
    }

    override fun clearToken(host: String, port: Int) {
        val current = loadConnection(host, port) ?: return
        saveConnection(current.copy(token = "", expiresAt = "", authMode = "pin"))
    }

    override fun clearAll() {
        // Remove every saved receiver connection, not just the most recent one.
        for (key in secrets.keys()) {
            if (key.startsWith(ENTRY_PREFIX)) secrets.remove(key)
        }
        meta.edit().remove(KEY_LAST_CONNECTION).apply()
    }

    /** Remembers a TOFU SHA-256 fingerprint (colon-separated uppercase hex) per receiver. */
    override fun trustFingerprint(connectionKey: String, fingerprint: String): Boolean {
        val normalized = RemoteTlsTrust.normalizeFingerprint(fingerprint) ?: return false
        val obj = loadFingerprintsJson()
        obj.put(connectionKey, normalized)
        val ok = secrets.put(TOFU_ENTRY_KEY, obj.toString())
        if (ok) meta.edit().putBoolean(KEY_TOFU_CONFIGURED, true).apply()
        return ok
    }

    override fun trustedFingerprint(connectionKey: String): String? {
        val value = loadFingerprintsJson().optString(connectionKey, "")
        return value.ifBlank { null }
    }

    override fun allTrustedFingerprints(): Set<String> {
        val obj = loadFingerprintsJson()
        val names = obj.names() ?: return emptySet()
        return (0 until names.length()).mapNotNull { i ->
            obj.optString(names.getString(i), "").ifBlank { null }
        }.toSet()
    }

    fun clearTrustedFingerprints() {
        secrets.remove(TOFU_ENTRY_KEY)
        meta.edit().remove(KEY_TOFU_CONFIGURED).apply()
    }

    private fun loadFingerprintsJson(): JSONObject {
        val raw = secrets.get(TOFU_ENTRY_KEY) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }

    private fun fromJson(raw: String?, host: String, port: Int): RemoteStoredConnection? {
        if (raw.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(raw)
            RemoteStoredConnection(
                host = obj.optString("host", host),
                port = obj.optInt("port", port),
                tls = obj.optBoolean("tls", false),
                scheme = obj.optString("scheme", if (obj.optBoolean("tls", false)) "https" else "http"),
                authMode = obj.optString("authMode", ""),
                token = obj.optString("token", ""),
                pin = obj.optString("pin", ""),
                embyAccessToken = obj.optString("embyAccessToken", ""),
                expiresAt = obj.optString("expiresAt", ""),
                serverId = obj.optString("serverId", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val META_PREFS = "emby_remote_controller_meta"
        private const val KEY_LAST_CONNECTION = "last_connection_key"
        private const val KEY_TOFU_CONFIGURED = "tof_configured"
        private const val TOFU_ENTRY_KEY = "remote|tofufingerprints"
        private const val ENTRY_PREFIX = "remote|conn|"

        fun connectionKey(host: String, port: Int): String = "$host|$port"
        private fun entryKey(connectionKey: String): String = ENTRY_PREFIX + connectionKey
    }
}

/** SHA-256 DER certificate fingerprint helpers matching the Windows receiver. */
object RemoteTlsTrust {
    fun fingerprintOf(certificate: java.security.cert.X509Certificate): String =
        toColonHex(sha256(certificate.encoded))

    fun normalizeFingerprint(raw: String?): String? {
        val cleaned = raw?.trim()?.uppercase()?.replace(":", "")?.replace(" ", "") ?: return null
        if (cleaned.length != 64 || !cleaned.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return cleaned.chunked(2).joinToString(":")
    }

    fun fingerprintsEqual(a: String?, b: String?): Boolean {
        val left = normalizeFingerprint(a) ?: return false
        val right = normalizeFingerprint(b) ?: return false
        return left == right
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun toColonHex(bytes: ByteArray): String =
        bytes.joinToString(":") { "%02X".format(it) }
}

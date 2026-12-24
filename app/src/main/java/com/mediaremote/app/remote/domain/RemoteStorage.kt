package com.mediaremote.app.remote.domain

/** Non-secret receiver address/state for reconnection. No credentials. */
data class RemoteStoredConnection(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val scheme: String,
    val authMode: String = "",
    val token: String = "",
    val pin: String = "",
    val embyAccessToken: String = "",
    val expiresAt: String = "",
    /** Stable desktop receiver instance id used to follow DHCP address changes. */
    val serverId: String = ""
)

/** Storage boundary for pairing secrets and TOFU fingerprints (Keystore in production). */
interface RemoteSecretStorage {
    fun saveConnection(connection: RemoteStoredConnection): Boolean
    fun loadConnection(host: String, port: Int): RemoteStoredConnection?
    fun loadLastConnection(): RemoteStoredConnection?
    fun updateToken(host: String, port: Int, token: String, expiresAt: String, embyAccessToken: String)
    fun clearToken(host: String, port: Int)
    fun clearAll()
    fun trustFingerprint(connectionKey: String, fingerprint: String): Boolean
    fun trustedFingerprint(connectionKey: String): String?
    fun allTrustedFingerprints(): Set<String>
}

/** Storage boundary for Android-side UI and input preferences. */
interface RemoteSettingsStorage {
    fun current(): RemoteUserSettings
    fun update(transform: (RemoteUserSettings) -> RemoteUserSettings)
    fun restoreDefaults()
}

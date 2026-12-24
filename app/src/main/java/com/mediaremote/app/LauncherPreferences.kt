package com.mediaremote.app

import android.content.Context

/**
 * Lightweight local preference store for launcher-engine settings that must be
 * available offline even before the WebView UI loads. Personalization/UI
 * preferences remain in the existing local WebView storage; this store owns
 * native configuration such as automatic server discovery and last scan/sync
 * diagnostics.
 */
class LauncherPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var autoDiscoveryEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DISCOVERY, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_DISCOVERY, value).apply() }

    var autoReconnectEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_RECONNECT, value).apply() }

    var lastLocalServerJson: String
        get() = prefs.getString(KEY_LAST_LOCAL_SERVER, "") ?: ""
        set(value) { prefs.edit().putString(KEY_LAST_LOCAL_SERVER, value).apply() }

    var lastLocalServerCheckAt: Long
        get() = prefs.getLong(KEY_LAST_LOCAL_CHECK, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_LOCAL_CHECK, value).apply() }

    /** Portrait gesture sensitivity for the general video player (0.5..2.0). */
    var playerGestureSensitivity: Float
        get() = GeneralPlayerGestureRules.normalizeSensitivity(
            prefs.getFloat(KEY_PLAYER_GESTURE_SENSITIVITY, GeneralPlayerGestureRules.DEFAULT_SENSITIVITY)
        )
        set(value) { prefs.edit().putFloat(KEY_PLAYER_GESTURE_SENSITIVITY, value).apply() }

    /** Horizontal swipe seek span for the general video player, in milliseconds. */
    var playerSeekIncrementMs: Long
        get() = GeneralPlayerGestureRules.normalizeSeekIncrement(
            prefs.getLong(KEY_PLAYER_SEEK_INCREMENT_MS, GeneralPlayerGestureRules.DEFAULT_SEEK_INCREMENT_MS)
        )
        set(value) { prefs.edit().putLong(KEY_PLAYER_SEEK_INCREMENT_MS, value).apply() }

    fun getString(key: String, default: String = ""): String =
        prefs.getString(key, default) ?: default

    fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    private companion object {
        const val PREFS_NAME = "media_remote_launcher_prefs"
        const val KEY_AUTO_DISCOVERY = "auto_discovery_enabled"
        const val KEY_AUTO_RECONNECT = "auto_reconnect_enabled"
        const val KEY_LAST_LOCAL_SERVER = "last_local_server_json"
        const val KEY_LAST_LOCAL_CHECK = "last_local_server_check_at"
        const val KEY_PLAYER_GESTURE_SENSITIVITY = "player_gesture_sensitivity"
        const val KEY_PLAYER_SEEK_INCREMENT_MS = "player_seek_increment_ms"
    }
}

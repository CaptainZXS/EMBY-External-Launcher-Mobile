package com.mediaremote.app.remote.data

import android.content.Context
import com.mediaremote.app.remote.domain.RemoteButtonLayout
import com.mediaremote.app.remote.domain.RemoteButtonSlot
import com.mediaremote.app.remote.domain.RemoteKeyBindingsConfig
import com.mediaremote.app.remote.domain.RemotePreferredLayout
import com.mediaremote.app.remote.domain.RemoteSettingsStorage
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Persistent Android-side remote preferences. Changes are stored and emitted
 * immediately so the controller UI and input translation update without
 * requiring a reconnection.
 */
class RemoteSettingsStore(context: Context) : RemoteSettingsStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<RemoteUserSettings> = _settings.asStateFlow()

    override fun current(): RemoteUserSettings = _settings.value

    override fun update(transform: (RemoteUserSettings) -> RemoteUserSettings) {
        val next = transform(_settings.value).normalized()
        persist(next)
        _settings.value = next
    }

    override fun restoreDefaults() = update { RemoteUserSettings.defaults() }

    private fun load(): RemoteUserSettings {
        val bindings = try {
            parseKeyBindings(prefs.getString(KEY_KEY_BINDINGS, ""))
        } catch (_: Exception) {
            RemoteKeyBindingsConfig.defaults()
        }
        return RemoteUserSettings(
            mouseSpeed = prefs.getFloat(KEY_MOUSE_SPEED, 1.0f),
            scrollSensitivity = prefs.getFloat(KEY_SCROLL_SENSITIVITY, 1.0f),
            buttonLayout = RemoteButtonLayout.fromWire(prefs.getString(KEY_BUTTON_LAYOUT, "")),
            hapticFeedback = prefs.getBoolean(KEY_HAPTIC, true),
            preferredLayout = RemotePreferredLayout.fromWire(prefs.getString(KEY_PREFERRED_LAYOUT, "")),
            keyBindings = bindings
        ).normalized()
    }

    private fun persist(settings: RemoteUserSettings) {
        val payload = JSONObject()
            .put("commands", JSONObject().apply {
                RemoteButtonSlot.entries.forEach { put(it.name, settings.keyBindings.commandFor(it)) }
            })
            .put("keyCombos", JSONObject().apply {
                settings.keyBindings.keyCombos.forEach { (slot, combo) -> put(slot.name, combo) }
            })
        prefs.edit()
            .putFloat(KEY_MOUSE_SPEED, settings.mouseSpeed)
            .putFloat(KEY_SCROLL_SENSITIVITY, settings.scrollSensitivity)
            .putString(KEY_BUTTON_LAYOUT, settings.buttonLayout.wire)
            .putBoolean(KEY_HAPTIC, settings.hapticFeedback)
            .putString(KEY_PREFERRED_LAYOUT, settings.preferredLayout.wire)
            .putString(KEY_KEY_BINDINGS, payload.toString())
            .apply()
    }

    private fun parseKeyBindings(raw: String?): RemoteKeyBindingsConfig {
        if (raw.isNullOrBlank()) return RemoteKeyBindingsConfig.defaults()
        val obj = JSONObject(raw)
        val commands = mutableMapOf<RemoteButtonSlot, String>()
        val cmdObj = obj.optJSONObject("commands")
        if (cmdObj != null) {
            for (slot in RemoteButtonSlot.entries) {
                val value = cmdObj.optString(slot.name, "")
                if (value.isNotBlank()) commands[slot] = value
            }
        }
        val combos = mutableMapOf<RemoteButtonSlot, String>()
        val comboObj = obj.optJSONObject("keyCombos")
        if (comboObj != null) {
            for (slot in RemoteButtonSlot.entries) {
                val value = comboObj.optString(slot.name, "")
                if (value.isNotBlank()) combos[slot] = value
            }
        }
        return RemoteKeyBindingsConfig(commands, combos).normalized()
    }

    private companion object {
        const val PREFS_NAME = "emby_remote_controller_settings_v1"
        const val KEY_MOUSE_SPEED = "mouse_speed"
        const val KEY_SCROLL_SENSITIVITY = "scroll_sensitivity"
        const val KEY_BUTTON_LAYOUT = "button_layout"
        const val KEY_HAPTIC = "haptic_feedback"
        const val KEY_PREFERRED_LAYOUT = "preferred_layout"
        const val KEY_KEY_BINDINGS = "key_bindings"
    }
}

package com.mediaremote.app.remote.presentation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mediaremote.app.EmbyLauncherApp
import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.controller.RemoteSessionController
import com.mediaremote.app.remote.domain.RemoteDiscovery
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Lifecycle-aware presentation state for the native remote controller.
 * Delegates all protocol behavior to the single [RemoteSessionController].
 */
class RemoteControllerViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as EmbyLauncherApp).container
    val controller: RemoteSessionController = container.remoteController
    private val settingsStore = container.remoteSettingsStore

    val state: StateFlow<RemoteControllerState> = controller.state
    val settings: StateFlow<RemoteUserSettings> = settingsStore.settings
    val notices = controller.notices

    private val _discovered = MutableStateFlow<List<RemoteDiscovery>>(emptyList())
    val discovered: StateFlow<List<RemoteDiscovery>> = _discovered.asStateFlow()

    private val _discovering = MutableStateFlow(false)
    val discovering: StateFlow<Boolean> = _discovering.asStateFlow()

    private var discoveryJob: Job? = null
    private var discoveryTimeoutJob: Job? = null

    init {
        controller.start()
    }

    fun startDiscovery() {
        if (discoveryJob?.isActive == true) return
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        _discovered.value = emptyList()
        _discovering.value = true
        controller.setDiscovering(true)
        discoveryJob = viewModelScope.launch {
            try {
                controller.discover().collect { found ->
                    _discovered.value = (_discovered.value + found).distinctBy { it.id }
                }
            } finally {
                if (_discovering.value) {
                    _discovering.value = false
                    controller.setDiscovering(false)
                }
                discoveryTimeoutJob?.cancel()
                discoveryTimeoutJob = null
            }
        }
        discoveryTimeoutJob = viewModelScope.launch {
            // UDP discovery has a bounded window; settle the UI even if no
            // callback arrives so the user can retry or use manual entry.
            kotlinx.coroutines.delay(3_200)
            if (_discovering.value) {
                discoveryJob?.cancel()
                discoveryJob = null
                _discovering.value = false
                controller.setDiscovering(false)
            }
        }
    }

    fun stopDiscovery() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        discoveryJob?.cancel()
        discoveryJob = null
        if (_discovering.value) {
            _discovering.value = false
            controller.setDiscovering(false)
        }
    }

    fun connect(target: RemoteConnectionTarget) = controller.connect(target)

    fun authenticateWithPin(pin: String) = controller.authenticateWithPin(pin)
    fun authenticateWithEmby(username: String, password: String, serverUrl: String = "") =
        controller.authenticateWithEmby(username, password, serverUrl)

    fun acceptTofu(fingerprint: String): Boolean = controller.acceptTofu(fingerprint)
    fun reconnectNow() = controller.reconnectNow()
    fun disconnect() = controller.disconnect()
    fun logout() = controller.logout()
    fun requestBindings() = controller.requestBindings()
    fun requestStatus() = controller.requestStatus()

    fun sendCommand(command: String): Boolean = controller.sendCommand(command)
    fun sendMouse(
        action: RemoteMouseAction,
        dx: Float = 0f,
        dy: Float = 0f,
        delta: Float = 0f
    ): Boolean = controller.sendMouse(action, dx, dy, delta)

    fun releaseHeldInputs() = controller.releaseHeldInputs()

    fun updateSettings(transform: (RemoteUserSettings) -> RemoteUserSettings) =
        controller.updateSettings(transform)

    fun restoreDefaults() = settingsStore.restoreDefaults()

    fun onBackground() = releaseHeldInputs()

    override fun onCleared() {
        stopDiscovery()
        // Keep the process-scoped controller alive across configuration changes;
        // only release held mouse buttons when the UI goes away.
        releaseHeldInputs()
        super.onCleared()
    }
}

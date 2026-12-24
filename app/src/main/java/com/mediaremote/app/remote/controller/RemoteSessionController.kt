package com.mediaremote.app.remote.controller

import com.mediaremote.app.remote.data.RemoteDiscoveryDataSource
import com.mediaremote.app.remote.data.RemoteHttpApi
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.data.RemoteTransport
import com.mediaremote.app.remote.data.RemoteWebSocketTransport
import com.mediaremote.app.remote.data.RemoteTlsTrust
import com.mediaremote.app.remote.domain.RemoteAuthMethod
import com.mediaremote.app.remote.domain.RemoteAuthRequest
import com.mediaremote.app.remote.domain.RemoteCommand
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemoteCommandInfo
import com.mediaremote.app.remote.domain.RemoteDiscovery
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteMouse
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.remote.domain.RemotePlayback
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteRateLimiter
import com.mediaremote.app.remote.domain.RemoteReady
import com.mediaremote.app.remote.domain.RemoteSecretStorage
import com.mediaremote.app.remote.domain.RemoteServerEvent
import com.mediaremote.app.remote.domain.RemoteSettingsStorage
import com.mediaremote.app.remote.domain.RemoteStoredConnection
import com.mediaremote.app.remote.domain.RemoteTarget
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

enum class RemoteStatus {
    OFFLINE,
    DISCOVERING,
    CONNECTING,
    AUTHENTICATING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class TofuRequest(
    val host: String,
    val port: Int,
    val connectionKey: String,
    val fingerprint: String,
    val serverName: String
)

data class RemoteControllerState(
    val status: RemoteStatus = RemoteStatus.OFFLINE,
    val serverName: String = "",
    val serverVersion: String = "",
    val serverAddress: String = "",
    val tls: Boolean = false,
    val authMode: String = "",
    val authModes: List<String> = emptyList(),
    val target: RemoteTarget? = null,
    val playback: RemotePlayback? = null,
    val commands: Map<String, RemoteCommandInfo> = emptyMap(),
    val lastErrorCode: String? = null,
    val lastError: String? = null,
    val pendingTofu: TofuRequest? = null,
    val reconnectAttempt: Int = 0,
    val isHoldingLeft: Boolean = false,
    val isHoldingRight: Boolean = false,
    val resultCount: Int = 0,
    val lastResultId: String = "",
    val lastResultOk: Boolean? = null,
    val mouseAckCount: Int = 0,
    val lastMouseActionOk: Boolean? = null,
    val hasSavedPin: Boolean = false,
    val hasSavedToken: Boolean = false,
    val savedServerName: String = ""
) {
    val isConnected: Boolean get() = status == RemoteStatus.CONNECTED
    val desktopName: String get() = serverName.ifBlank { target?.title.orEmpty().ifBlank { serverAddress } }
}

/** Transient UI notifications (toasts), never carrying secrets. */
data class RemoteNotice(val message: String, val isError: Boolean = false, val id: Long = System.currentTimeMillis())

/** Connection target produced by UDP discovery, QR pairing-info, or manual entry. */
data class RemoteConnectionTarget(
    val host: String,
    val port: Int = RemoteProtocol.DEFAULT_PORT,
    val tls: Boolean = false,
    val pin: String = "",
    val token: String = "",
    val expectedFingerprint: String? = null,
    val displayName: String = "",
    val authModes: List<String> = emptyList(),
    val embyServerUrl: String = "",
    val username: String = "",
    val password: String = ""
) {
    val connectionKey: String get() = "$host|$port"
    val scheme: String get() = if (tls) "https" else "http"
    val baseUrl: String get() = "$scheme://${RemoteProtocol.formatHost(host)}:$port"
    val webSocketUrl: String get() = "${if (tls) "wss" else "ws"}://${RemoteProtocol.formatHost(host)}:$port/ws"

    companion object {
        fun fromDiscovery(discovery: RemoteDiscovery, pin: String = "", token: String = ""): RemoteConnectionTarget =
            RemoteConnectionTarget(
                host = discovery.host,
                port = discovery.port,
                tls = discovery.tls,
                pin = pin,
                token = token,
                displayName = discovery.name,
                authModes = discovery.auth
            )

        fun fromPairingInfo(info: RemotePairingInfo, pin: String = ""): RemoteConnectionTarget =
            RemoteConnectionTarget(
                host = info.effectiveHost,
                port = info.effectivePort,
                tls = info.tls || info.effectiveScheme == "https",
                pin = pin.ifBlank { info.pairing.pin },
                expectedFingerprint = info.certificateFingerprint,
                displayName = info.name,
                authModes = info.authModes
            )
    }
}

/**
 * Single protocol brain for the Android remote controller.
 *
 * Owns discovery, TOFU certificate verification, hello -> auth -> ready
 * handshake, token persistence, reconnect backoff, rate limiting, command
 * whitelist enforcement, mouse input and stuck-button cleanup. No screen
 * duplicates any of this logic.
 */
class RemoteSessionController(
    private val discoveryDataSource: RemoteDiscoveryDataSource = RemoteDiscoveryDataSource(),
    private val secureStore: RemoteSecretStorage,
    private val settingsStore: RemoteSettingsStorage,
    private val transport: RemoteTransport = RemoteWebSocketTransport(),
    private val httpClientFactory: (Set<String>) -> RemoteHttpApi = { com.mediaremote.app.remote.data.RemoteHttpClient(it) },
    private val deviceName: String = "Android remote",
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _state = MutableStateFlow(RemoteControllerState())
    val state: StateFlow<RemoteControllerState> = _state.asStateFlow()

    private val _notices = MutableSharedFlow<RemoteNotice>(extraBufferCapacity = 32)
    val notices: SharedFlow<RemoteNotice> = _notices.asSharedFlow()

    private val rateLimiter = RemoteRateLimiter(clock)
    private val lifecycleMutex = Mutex()
    private var connectionJob: Job? = null
    private var collectorJob: Job? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var generation = 0
    private var sequence = 0
    private var manualDisconnect = false
    private var activeIsReconnect = false
    private var activeTarget: RemoteConnectionTarget? = null
    private var authAttempt: RemoteAuthRequest? = null
    private var pendingAuthMethod: RemoteAuthMethod? = null
    private var lastRateLimitNoticeAt = 0L
    private var httpClient: RemoteHttpApi = httpClientFactory(emptySet())

    init {
        refreshSavedState()
    }

    fun discover(): Flow<RemoteDiscovery> = discoveryDataSource.discover()

    fun setDiscovering(discovering: Boolean) {
        if (discovering && _state.value.status == RemoteStatus.OFFLINE) {
            _state.value = _state.value.copy(status = RemoteStatus.DISCOVERING)
        } else if (!discovering && _state.value.status == RemoteStatus.DISCOVERING) {
            _state.value = _state.value.copy(status = RemoteStatus.OFFLINE)
        }
    }

    /** Restores the last saved receiver and auto-connects when credentials exist. */
    fun start() {
        refreshSavedState()
        val status = _state.value.status
        if (status == RemoteStatus.CONNECTED || status == RemoteStatus.CONNECTING ||
            status == RemoteStatus.AUTHENTICATING || status == RemoteStatus.RECONNECTING
        ) {
            return
        }
        val saved = secureStore.loadLastConnection() ?: return
        val target = RemoteConnectionTarget(
            host = saved.host,
            port = saved.port,
            tls = saved.tls,
            pin = saved.pin,
            token = saved.token,
            displayName = savedServerName(saved)
        )
        activeTarget = target
        if (saved.token.isBlank() && saved.pin.isBlank()) return
        connect(target, isReconnect = true)
    }

    /** Connects using a target from UDP discovery, QR scan or manual entry. */
    fun connect(target: RemoteConnectionTarget, isReconnect: Boolean = false) {
        val host = com.mediaremote.app.remote.domain.RemotePairingInfo.sanitizeHost(target.host)
        if (host.isEmpty() || target.port !in 1..65535 ||
            !com.mediaremote.app.remote.domain.RemotePairingInfo.isLocalNetworkHost(host)
        ) {
            fail(RemoteErrorMessages.BAD_REQUEST, "Enter a valid local network PC address and port.")
            return
        }
        val saved = secureStore.loadConnection(host, target.port)
        // An explicitly entered PIN always wins over a stale saved token unless
        // the receiver explicitly advertises that PIN auth is disabled.
        val pinAllowed = target.authModes.isEmpty() || target.authModes.any { it.equals("pin", ignoreCase = true) }
        val preferPin = target.pin.isNotBlank() && target.token.isBlank() && pinAllowed
        val merged = target.copy(
            pin = target.pin.ifBlank { saved?.pin.orEmpty() },
            token = if (preferPin) "" else target.token.ifBlank { saved?.token.orEmpty() },
            tls = target.tls || saved?.tls == true
        )
        cancelReconnect()
        cancelConnectionJobs()
        manualDisconnect = false
        activeTarget = merged
        launchConnection(merged, isReconnect)
    }

    private fun launchConnection(target: RemoteConnectionTarget, isReconnect: Boolean) {
        val myGen = ++generation
        activeIsReconnect = isReconnect
        cancelConnectionJobs()
        _state.value = _state.value.copy(
            status = if (isReconnect) RemoteStatus.RECONNECTING else RemoteStatus.CONNECTING,
            serverName = target.displayName.ifBlank { target.host },
            serverAddress = "${RemoteProtocol.formatHost(target.host)}:${target.port}",
            tls = target.tls,
            lastError = null,
            lastErrorCode = null,
            pendingTofu = null,
            isHoldingLeft = false,
            isHoldingRight = false,
            resultCount = 0,
            lastResultId = "",
            lastResultOk = null,
            mouseAckCount = 0,
            lastMouseActionOk = null
        )
        connectionJob = scope.launch {
            lifecycleMutex.withLock {
                if (myGen != generation) return@withLock
                // TOFU: TLS targets need an explicit user-accepted fingerprint
                // before any authenticated traffic may be sent.
                if (target.tls) {
                    val trusted = secureStore.trustedFingerprint(target.connectionKey)
                    val expected = target.expectedFingerprint?.let { RemoteTlsTrust.normalizeFingerprint(it) }
                    val expectedConflict = trusted != null && expected != null &&
                        !RemoteTlsTrust.fingerprintsEqual(trusted, expected)
                    if (trusted == null || expectedConflict) {
                        val http = httpClientFactory(emptySet())
                        val info = http.fetchPairingInfo(target.baseUrl, target.expectedFingerprint)
                        val fingerprint = info.observedFingerprint ?: info.info?.certificateFingerprint
                        if (myGen != generation) return@withLock
                        if (info.errorCode != null && fingerprint == null) {
                            fail(info.errorCode, info.errorMessage ?: "Pairing info unavailable.")
                            return@withLock
                        }
                        if (fingerprint == null) {
                            fail(RemoteProtocol.TOFU_REQUIRED, "The receiver did not present a TLS fingerprint.")
                            return@withLock
                        }
                        val normalized = RemoteTlsTrust.normalizeFingerprint(fingerprint)
                        val infoFingerprint = info.info?.certificateFingerprint?.let {
                            RemoteTlsTrust.normalizeFingerprint(it)
                        }
                        if (normalized != null && (
                                (infoFingerprint != null && !RemoteTlsTrust.fingerprintsEqual(infoFingerprint, normalized)) ||
                                (expected != null && !RemoteTlsTrust.fingerprintsEqual(expected, normalized))
                            )
                        ) {
                            fail(RemoteProtocol.TOFU_REQUIRED, info.errorMessage ?: "Certificate fingerprint mismatch.")
                            return@withLock
                        }
                        _state.value = _state.value.copy(
                            status = RemoteStatus.ERROR,
                            lastErrorCode = RemoteProtocol.TOFU_REQUIRED,
                            lastError = if (expectedConflict) {
                                "The saved receiver certificate changed. Verify the new fingerprint to continue."
                            } else {
                                "Verify the receiver certificate fingerprint to continue."
                            },
                            pendingTofu = TofuRequest(
                                host = target.host,
                                port = target.port,
                                connectionKey = target.connectionKey,
                                fingerprint = normalized ?: fingerprint,
                                serverName = info.info?.name?.ifBlank { target.displayName } ?: target.displayName
                            )
                        )
                        return@withLock
                    }
                }

                // Pin only this receiver's accepted certificate, never the union
                // of fingerprints accepted for other receivers.
                httpClient = httpClientFactory(
                    secureStore.trustedFingerprint(target.connectionKey)?.let { setOf(it) } ?: emptySet()
                )
                val opened = transport.open(target.webSocketUrl, httpClient.webSocketClient())
                if (myGen != generation) return@withLock
                if (!opened) {
                    val detail = transport.lastOpenError()?.trim().orEmpty()
                    val message = if (target.tls) {
                        "Could not reach the PC securely at ${target.host}:${target.port}." +
                            " Check the address, port, LAN access and certificate. " +
                            "If the PC certificate changed, scan a fresh QR code." +
                            " Enable LAN access in desktop Settings → Remote Controls if it is off." +
                            detail.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    } else {
                        "Could not reach the PC at ${target.host}:${target.port}." +
                            " Check the address and port, that Remote Control is running on the PC, " +
                            "and that LAN access is enabled in desktop Settings → Remote Controls." +
                            detail.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    }
                    if (isReconnect) {
                        _state.value = _state.value.copy(
                            lastErrorCode = "NETWORK_ERROR",
                            lastError = message
                        )
                        scheduleReconnect(target)
                    } else {
                        fail("NETWORK_ERROR", message)
                    }
                    return@withLock
                }
                startCollector(myGen, target)
                rateLimiter.reset()
                val hello = awaitHello(myGen)
                if (myGen != generation) return@withLock
                if (hello == null) {
                    if (_state.value.status == RemoteStatus.CONNECTING) {
                        val message = "The receiver did not complete the WebSocket handshake." +
                            " Check that the PC Remote Control receiver is running."
                        if (isReconnect) {
                            _state.value = _state.value.copy(lastErrorCode = "NETWORK_ERROR", lastError = message)
                            scheduleReconnect(target)
                        } else {
                            fail("NETWORK_ERROR", message)
                        }
                    }
                    return@withLock
                }
                val modes = hello.authModes.ifEmpty { target.authModes }
                _state.value = _state.value.copy(
                    status = RemoteStatus.AUTHENTICATING,
                    authModes = modes,
                    tls = hello.tls || target.tls,
                    serverVersion = hello.version.ifBlank { _state.value.serverVersion },
                    serverName = hello.launcher?.name?.ifBlank { target.displayName }
                        ?: target.displayName.ifBlank { target.host }
                )
                val request = chooseAuth(target, modes)
                if (request == null) {
                    collectorJob?.cancel()
                    collectorJob = null
                    transport.close()
                    fail(
                        RemoteErrorMessages.AUTH_FAILED,
                        "This PC does not allow PIN pairing. Enable PIN pairing on the PC or scan a fresh QR code."
                    )
                    return@withLock
                }
                authAttempt = request
                pendingAuthMethod = methodOf(request)
                if (!sendJson(RemoteJson.auth(request))) {
                    if (isReconnect) {
                        _state.value = _state.value.copy(
                            lastErrorCode = "NETWORK_ERROR",
                            lastError = "The connection to the PC closed before authentication."
                        )
                        scheduleReconnect(target)
                    } else {
                        fail("NETWORK_ERROR", "The connection to the PC closed before authentication.")
                    }
                    return@withLock
                }
                // ready/error arrives via the collector; a 6s auth timeout is
                // enforced by the receiver and by awaitReady below.
                val authenticated = awaitReady(myGen)
                if (myGen != generation) return@withLock
                if (!authenticated && _state.value.status == RemoteStatus.AUTHENTICATING) {
                    fail(RemoteErrorMessages.AUTH_REQUIRED, "Authentication timed out. Try again.")
                }
            }
        }
    }


    private suspend fun awaitHello(myGen: Int): com.mediaremote.app.remote.domain.RemoteHello? {
        val deadline = clock() + RemoteProtocol.WS_CONNECT_TIMEOUT_MS
        while (clock() < deadline && myGen == generation && transport.isOpen &&
            _state.value.status == RemoteStatus.CONNECTING
        ) {
            val event = eventChannel.receiveOrNull(200)
            if (event is RemoteServerEvent.Hello) return event.hello
        }
        return null
    }

    private suspend fun awaitReady(myGen: Int): Boolean {
        val deadline = clock() + RemoteProtocol.WS_AUTH_TIMEOUT_MS
        while (clock() < deadline && myGen == generation && transport.isOpen) {
            if (_state.value.status != RemoteStatus.AUTHENTICATING) return false
            val event = eventChannel.receiveOrNull(200)
            if (event is RemoteServerEvent.Ready) {
                handleReady(event.ready)
                return true
            }
        }
        return false
    }

    private fun chooseAuth(target: RemoteConnectionTarget, modes: List<String>): RemoteAuthRequest? {
        val canUse = { mode: String -> modes.isEmpty() || modes.any { it.equals(mode, ignoreCase = true) } }
        if (target.token.isNotBlank() && canUse(RemoteAuthMethod.TOKEN.wire)) {
            return RemoteAuthRequest(token = target.token, client = RemoteProtocol.CLIENT, deviceName = deviceName)
        }
        if (target.password.isNotBlank() && target.username.isNotBlank() && canUse(RemoteAuthMethod.EMBY.wire)) {
            return RemoteAuthRequest(
                username = target.username,
                password = target.password,
                serverUrl = target.embyServerUrl.ifBlank { null },
                client = RemoteProtocol.CLIENT,
                deviceName = deviceName
            )
        }
        if (target.pin.isNotBlank() && canUse(RemoteAuthMethod.PIN.wire)) {
            return RemoteAuthRequest(pin = target.pin, client = RemoteProtocol.CLIENT, deviceName = deviceName)
        }
        return null
    }

    private fun methodOf(request: RemoteAuthRequest): RemoteAuthMethod = when {
        request.token != null -> RemoteAuthMethod.TOKEN
        request.pin != null -> RemoteAuthMethod.PIN
        else -> RemoteAuthMethod.EMBY
    }

    private fun startCollector(myGen: Int, target: RemoteConnectionTarget) {
        collectorJob?.cancel()
        collectorJob = scope.launch {
            transport.events.collect { event ->
                if (myGen != generation) return@collect
                when (event) {
                    is RemoteServerEvent.Hello, is RemoteServerEvent.Ready -> {
                        // Handshake messages are consumed exactly once by
                        // awaitHello/awaitReady in launchConnection.
                        val handshake = _state.value.status == RemoteStatus.CONNECTING ||
                            _state.value.status == RemoteStatus.AUTHENTICATING
                        if (handshake) eventChannel.trySend(event)
                    }
                    else -> handleEvent(event, target)
                }
            }
        }
    }

    private val eventChannel = kotlinx.coroutines.channels.Channel<RemoteServerEvent>(64)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun <T> kotlinx.coroutines.channels.ReceiveChannel<T>.receiveOrNull(timeoutMs: Long): T? =
        try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { receive() }
        } catch (_: Exception) {
            null
        }

    private fun handleEvent(event: RemoteServerEvent, target: RemoteConnectionTarget) {
        when (event) {
            is RemoteServerEvent.Status -> {
                _state.value = _state.value.copy(
                    target = event.target ?: _state.value.target,
                    playback = event.playback ?: _state.value.playback
                )
            }
            is RemoteServerEvent.Bindings -> {
                _state.value = _state.value.copy(commands = event.commands)
                notify("Windows key bindings updated")
            }
            is RemoteServerEvent.Result -> {
                val r = event.result
                _state.value = _state.value.copy(
                    target = r.target ?: _state.value.target,
                    playback = r.playback ?: _state.value.playback,
                    resultCount = _state.value.resultCount + 1,
                    lastResultId = r.id,
                    lastResultOk = r.ok
                )
                if (!r.ok) {
                    if (r.code == RemoteErrorMessages.UNKNOWN_COMMAND && r.command.isNotBlank()) {
                        _state.value = _state.value.copy(commands = _state.value.commands - r.command)
                    }
                    notify(RemoteErrorMessages.text(r.code, r.message), isError = true)
                }
            }
            is RemoteServerEvent.MouseResult -> {
                _state.value = _state.value.copy(
                    mouseAckCount = _state.value.mouseAckCount + 1,
                    lastMouseActionOk = event.ok
                )
                if (!event.ok) {
                    notify(RemoteErrorMessages.text(event.code, event.message), isError = true)
                }
            }
            is RemoteServerEvent.Error -> handleProtocolError(event.error, target)
            is RemoteServerEvent.Hello, is RemoteServerEvent.Ready, is RemoteServerEvent.Pong,
            is RemoteServerEvent.PlayerSettings, is RemoteServerEvent.PlayItemResult,
            is RemoteServerEvent.Unknown -> Unit
        }
    }

    private fun handleReady(ready: RemoteReady) {
        val target = activeTarget ?: return
        val method = pendingAuthMethod
        val resolvedAuthMode = ready.authMode.ifBlank { method?.wire.orEmpty() }
        authAttempt = null
        pendingAuthMethod = null
        cancelReconnect()
        val existing = secureStore.loadConnection(target.host, target.port)
        val token = ready.token?.takeIf { it.isNotBlank() }
            ?: if (resolvedAuthMode.equals("pin", ignoreCase = true)) {
                null
            } else {
                existing?.token?.takeIf { it.isNotBlank() }
            }
        val pin = target.pin.trim().takeIf { it.isNotBlank() } ?: existing?.pin.orEmpty()
        val embyToken = ready.emby?.accessToken?.takeIf { it.isNotBlank() } ?: existing?.embyAccessToken.orEmpty()
        // Persist the full receiver metadata (TLS/scheme/auth mode) so saved
        // session reconnect uses the exact transport that was authenticated.
        secureStore.saveConnection(
            RemoteStoredConnection(
                host = target.host,
                port = target.port,
                tls = target.tls,
                scheme = target.scheme,
                authMode = resolvedAuthMode.ifBlank { existing?.authMode.orEmpty() },
                token = token.orEmpty(),
                pin = pin,
                embyAccessToken = embyToken,
                expiresAt = ready.expiresAt ?: existing?.expiresAt.orEmpty()
            )
        )
        _state.value = _state.value.copy(
            status = RemoteStatus.CONNECTED,
            authMode = resolvedAuthMode.ifBlank { _state.value.authMode },
            authModes = ready.authModes(),
            serverName = ready.launcher?.name?.ifBlank { ready.service }
                ?: _state.value.serverName.ifBlank { target.displayName },
            serverVersion = ready.version.ifBlank { _state.value.serverVersion },
            target = ready.target ?: _state.value.target,
            playback = ready.playback ?: _state.value.playback,
            commands = ready.commands,
            lastErrorCode = null,
            lastError = null,
            reconnectAttempt = 0,
            hasSavedToken = secureStore.loadConnection(target.host, target.port)?.token?.isNotBlank() == true,
            hasSavedPin = secureStore.loadConnection(target.host, target.port)?.pin?.isNotBlank() == true
        )
        startPing()
    }

    private fun RemoteReady.authModes(): List<String> = when (authMode) {
        "emby" -> listOf("emby", "token", "pin")
        "pin" -> listOf("pin", "token", "emby")
        else -> _state.value.authModes
    }

    private fun handleProtocolError(error: com.mediaremote.app.remote.domain.RemoteError, target: RemoteConnectionTarget) {
        val code = error.code
        val text = RemoteErrorMessages.text(code, error.message)
        when (code) {
            RemoteErrorMessages.AUTH_EXPIRED,
            RemoteErrorMessages.AUTH_FAILED -> {
                val wasToken = pendingAuthMethod == RemoteAuthMethod.TOKEN
                if (code == RemoteErrorMessages.AUTH_EXPIRED || wasToken) {
                    secureStore.clearToken(target.host, target.port)
                    activeTarget = target.copy(token = "")
                }
                stopSession()
                _state.value = _state.value.copy(
                    status = RemoteStatus.ERROR,
                    lastErrorCode = code,
                    lastError = text,
                    hasSavedToken = false,
                    hasSavedPin = secureStore.loadConnection(target.host, target.port)?.pin?.isNotBlank() == true
                )
                notify(text, isError = true)
            }
            RemoteErrorMessages.DEVICE_DISCONNECTED, RemoteErrorMessages.SERVER_SHUTDOWN -> {
                stopSession()
                _state.value = _state.value.copy(
                    status = RemoteStatus.ERROR, lastErrorCode = code, lastError = text
                )
                notify(text, isError = true)
            }
            RemoteErrorMessages.RATE_LIMITED, RemoteErrorMessages.QUEUE_BUSY -> {
                if (_state.value.status == RemoteStatus.CONNECTED) {
                    notify(text, isError = true)
                } else {
                    stopSession()
                    fail(code, text)
                }
            }
            "NETWORK_ERROR" -> {
                // Transport dropped: clear held inputs immediately. Established
                // sessions (and saved-session reconnects) reconnect with backoff;
                // a fresh manual/QR attempt fails with a clear error instead.
                val wasConnected = _state.value.status == RemoteStatus.CONNECTED
                _state.value = _state.value.copy(isHoldingLeft = false, isHoldingRight = false)
                stopSession()
                if (manualDisconnect) return
                if (wasConnected || activeIsReconnect) {
                    _state.value = _state.value.copy(
                        lastErrorCode = "NETWORK_ERROR",
                        lastError = text
                    )
                    scheduleReconnect(target)
                } else {
                    fail("NETWORK_ERROR", text)
                }
            }
            RemoteErrorMessages.AUTH_REQUIRED -> {
                stopSession()
                _state.value = _state.value.copy(
                    status = RemoteStatus.ERROR, lastErrorCode = code, lastError = text
                )
                notify(text, isError = true)
            }
            else -> {
                notify(text, isError = true)
                if (_state.value.status != RemoteStatus.CONNECTED) {
                    fail(code, text)
                }
            }
        }
    }

    /** Explicit re-authentication using a PIN entered by the user. */
    fun authenticateWithPin(pin: String) {
        val target = activeTarget ?: secureStore.loadLastConnection()?.let {
            RemoteConnectionTarget(it.host, it.port, it.tls, displayName = savedServerName(it))
        } ?: return
        val clean = pin.trim()
        if (clean.isEmpty()) return
        secureStore.saveConnection(
            RemoteStoredConnection(
                host = target.host, port = target.port, tls = target.tls, scheme = target.scheme,
                pin = clean, token = "", authMode = "pin"
            )
        )
        connect(target.copy(pin = clean, token = ""))
    }

    /** Explicit Emby sign-in; password is never persisted. */
    fun authenticateWithEmby(username: String, password: String, serverUrl: String = "") {
        val target = activeTarget ?: secureStore.loadLastConnection()?.let {
            RemoteConnectionTarget(it.host, it.port, it.tls, displayName = savedServerName(it))
        } ?: return
        if (username.isBlank() || password.isBlank()) return
        connect(target.copy(username = username.trim(), password = password, embyServerUrl = serverUrl.trim(), token = ""))
    }

    fun acceptTofu(fingerprint: String): Boolean {
        val request = _state.value.pendingTofu ?: return false
        val normalized = RemoteTlsTrust.normalizeFingerprint(fingerprint) ?: return false
        if (!secureStore.trustFingerprint(request.connectionKey, normalized)) return false
        val target = activeTarget?.copy(expectedFingerprint = normalized) ?: return false
        activeTarget = target
        _state.value = _state.value.copy(pendingTofu = null, lastErrorCode = null, lastError = null)
        connect(target)
        return true
    }

    /** Refreshes the desktop shortcut catalog (bindings response). */
    fun requestBindings(): Boolean = sendJson(RemoteJson.simple("bindings"))

    /** Requests an immediate status snapshot. */
    fun requestStatus(): Boolean = sendJson(RemoteJson.simple("status"))

    /** Sends one canonical, receiver-advertised logical command. */
    fun sendCommand(rawCommand: String): Boolean {
        val command = RemoteCommandCatalog.canonical(rawCommand) ?: return false
        if (_state.value.status != RemoteStatus.CONNECTED) {
            notify("Not connected to the PC", isError = true)
            return false
        }
        // Only send command IDs supplied in the receiver catalog.
        if (_state.value.commands.isNotEmpty() && !_state.value.commands.containsKey(command)) {
            notify("That control is not enabled on the receiver", isError = true)
            return false
        }
        if (!rateLimiter.tryConsumeGeneral()) {
            notifyRateLimited()
            return false
        }
        val id = nextId("c")
        val sent = sendJson(RemoteJson.command(RemoteCommand(id, command)))
        if (!sent) scheduleReconnect(activeTarget ?: return false)
        return sent
    }

    /** Sends one whitelisted mouse/trackpad action, scaled by saved sensitivity. */
    fun sendMouse(
        action: RemoteMouseAction,
        dx: Float = 0f,
        dy: Float = 0f,
        delta: Float = 0f
    ): Boolean {
        if (_state.value.status != RemoteStatus.CONNECTED) return false
        if (!rateLimiter.tryConsumeMouse()) {
            notifyRateLimited()
            return false
        }
        val settings = settingsStore.current()
        val scaledDx = (dx * settings.mouseSpeed).toInt().coerceIn(-2000, 2000)
        val scaledDy = (dy * settings.mouseSpeed).toInt().coerceIn(-2000, 2000)
        val scaledDelta = (delta * settings.scrollSensitivity).toInt().coerceIn(-1200, 1200)
        val message = RemoteMouse(
            id = nextId("m"),
            action = action,
            dx = scaledDx,
            dy = scaledDy,
            delta = scaledDelta
        )
        val sent = sendJson(RemoteJson.mouse(message))
        if (sent) {
            when (action) {
                RemoteMouseAction.LEFT_DOWN -> _state.value = _state.value.copy(isHoldingLeft = true)
                RemoteMouseAction.LEFT_UP -> _state.value = _state.value.copy(isHoldingLeft = false)
                RemoteMouseAction.RIGHT_DOWN -> _state.value = _state.value.copy(isHoldingRight = true)
                RemoteMouseAction.RIGHT_UP -> _state.value = _state.value.copy(isHoldingRight = false)
                else -> Unit
            }
        } else {
            scheduleReconnect(activeTarget ?: return false)
        }
        return sent
    }

    /**
     * Releases any held mouse button. Called on disconnect, leaving the
     * touchpad, and when the activity goes to the background so a button can
     * never remain stuck down on the PC.
     */
    fun releaseHeldInputs() {
        val holdingLeft = _state.value.isHoldingLeft
        val holdingRight = _state.value.isHoldingRight
        _state.value = _state.value.copy(isHoldingLeft = false, isHoldingRight = false)
        if (holdingLeft) sendJson(RemoteJson.mouse(RemoteMouse(nextId("m"), RemoteMouseAction.LEFT_UP)))
        if (holdingRight) sendJson(RemoteJson.mouse(RemoteMouse(nextId("m"), RemoteMouseAction.RIGHT_UP)))
    }

    fun updateSettings(transform: (RemoteUserSettings) -> RemoteUserSettings) {
        settingsStore.update(transform)
    }

    /** Revokes the saved session on the receiver and disconnects cleanly. */
    fun logout() {
        val target = activeTarget ?: secureStore.loadLastConnection()?.let { saved ->
            RemoteConnectionTarget(
                host = saved.host,
                port = saved.port,
                tls = saved.tls,
                pin = saved.pin,
                token = saved.token,
                displayName = savedServerName(saved)
            )
        }
        if (target != null) {
            val saved = secureStore.loadConnection(target.host, target.port)
            val token = saved?.token?.takeIf { it.isNotBlank() }
            if (token != null) {
                scope.launch {
                    httpClient.postLogout(target.baseUrl, token)
                }
            }
        }
        secureStore.clearAll()
        disconnect()
        activeTarget = null
        refreshSavedState()
    }

    fun reconnectNow() {
        val target = activeTarget ?: secureStore.loadLastConnection()?.let {
            RemoteConnectionTarget(it.host, it.port, it.tls, it.pin, it.token, displayName = savedServerName(it))
        }
        if (target == null) {
            _state.value = _state.value.copy(status = RemoteStatus.OFFLINE, pendingTofu = null)
            return
        }
        connect(target)
    }

    fun disconnect() {
        manualDisconnect = true
        generation++
        cancelReconnect()
        releaseHeldInputs()
        stopSession()
        _state.value = _state.value.copy(
            status = RemoteStatus.OFFLINE,
            target = null,
            playback = null,
            pendingTofu = null,
            lastErrorCode = null,
            lastError = null
        )
    }

    /** Called when the controller UI leaves the foreground. */
    fun onBackground() {
        releaseHeldInputs()
    }

    fun dispose() {
        disconnect()
        scope.cancel()
    }

    private fun startPing() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && _state.value.status == RemoteStatus.CONNECTED) {
                delay(RemoteProtocol.PING_INTERVAL_MS)
                if (_state.value.status == RemoteStatus.CONNECTED) {
                    if (!sendJson(RemoteJson.simple("ping"))) {
                        val target = activeTarget ?: break
                        handleProtocolError(
                            com.mediaremote.app.remote.domain.RemoteError(
                                "NETWORK_ERROR", "Connection to the PC was lost."
                            ),
                            target
                        )
                        break
                    }
                }
            }
        }
    }

    private fun scheduleReconnect(target: RemoteConnectionTarget) {
        if (manualDisconnect || reconnectJob?.isActive == true) return
        val attempt = _state.value.reconnectAttempt
        val delayMs = minOf(
            RemoteProtocol.RECONNECT_MAX_MS,
            (RemoteProtocol.RECONNECT_BASE_MS * (1L shl minOf(attempt, 4)))
        ) + Random.nextLong(0, 250)
        _state.value = _state.value.copy(
            status = RemoteStatus.RECONNECTING,
            reconnectAttempt = (attempt + 1).coerceAtMost(6),
            isHoldingLeft = false,
            isHoldingRight = false
        )
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!manualDisconnect) connect(target.copy(username = "", password = ""), isReconnect = true)
        }
    }

    private fun sendJson(json: String): Boolean = transport.send(json)

    private fun nextId(prefix: String): String = "${prefix}${++sequence}_${(clock() % 1_000_000)}"

    private fun notify(message: String, isError: Boolean = false) {
        _notices.tryEmit(RemoteNotice(message, isError))
    }

    private fun notifyRateLimited() {
        val now = clock()
        if (now - lastRateLimitNoticeAt < 1_500L) return
        lastRateLimitNoticeAt = now
        notify(RemoteErrorMessages.text(RemoteErrorMessages.RATE_LIMITED), isError = true)
    }

    private fun fail(code: String, message: String) {
        _state.value = _state.value.copy(
            status = RemoteStatus.ERROR, lastErrorCode = code, lastError = message, pendingTofu = null
        )
        notify(message, isError = true)
    }

    private fun refreshSavedState() {
        val saved = secureStore.loadLastConnection()
        _state.value = _state.value.copy(
            hasSavedPin = !saved?.pin.isNullOrBlank(),
            hasSavedToken = !saved?.token.isNullOrBlank(),
            savedServerName = savedServerName(saved)
        )
    }

    private fun savedServerName(saved: RemoteStoredConnection?): String =
        "${saved?.host.orEmpty()}:${saved?.port ?: RemoteProtocol.DEFAULT_PORT}".let { addr ->
            if (addr == ":${RemoteProtocol.DEFAULT_PORT}") "" else addr
        }

    private fun cancelReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
    }

    private fun cancelConnectionJobs() {
        collectorJob?.cancel()
        collectorJob = null
        pingJob?.cancel()
        pingJob = null
        connectionJob?.cancel()
        connectionJob = null
        while (eventChannel.tryReceive().isSuccess) { /* drain stale events */ }
    }

    private fun stopSession() {
        releaseHeldInputs()
        cancelConnectionJobs()
        transport.close()
    }
}

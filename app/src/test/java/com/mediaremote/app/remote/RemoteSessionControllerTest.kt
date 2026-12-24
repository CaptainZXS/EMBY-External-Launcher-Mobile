package com.mediaremote.app.remote

import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteSessionController
import com.mediaremote.app.remote.data.HttpAuthResult
import com.mediaremote.app.remote.data.PairingInfoResult
import com.mediaremote.app.remote.data.RemoteHttpApi
import com.mediaremote.app.remote.data.RemoteHttpClient
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemoteSecretStorage
import com.mediaremote.app.remote.domain.RemoteServerEvent
import com.mediaremote.app.remote.domain.RemoteSettingsStorage
import com.mediaremote.app.remote.domain.RemoteStoredConnection
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** Pass 2: deterministic behavior audit of handshake, dispatch, mouse, limits and cleanup. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSessionControllerTest {

    private lateinit var scope: CoroutineScope
    private lateinit var transport: FakeTransport
    private lateinit var secrets: InMemorySecrets
    private lateinit var settings: InMemorySettings
    private lateinit var controller: RemoteSessionController
    private var fixedClock = 1_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        transport = FakeTransport()
        secrets = InMemorySecrets()
        settings = InMemorySettings()
        controller = RemoteSessionController(
            secureStore = secrets,
            settingsStore = settings,
            transport = transport,
            httpClientFactory = { FakeHttpApi() },
            deviceName = "Pixel 7",
            scope = scope,
            clock = { fixedClock }
        )
    }

    @After
    fun tearDown() {
        controller.dispose()
        Dispatchers.resetMain()
    }

    private fun connectWithPin(pin: String = "48291734", onAuth: (JSONObject) -> Unit = { emitReady() }) {
        transport.onAuth = onAuth
        controller.connect(RemoteConnectionTarget("192.168.1.42", 8765, pin = pin))
        transport.emitHello()
        assertTrue("Expected connected state: ${controller.state.value}", controller.state.value.isConnected)
    }

    private fun emitReady() {
        transport.emit(RemoteJson.parseServerEvent("""{"type":"ready","authMode":"pin","commands":{"play.toggle":{"label":"Play / Pause","shortcut":"Space","category":"Playback"},"nav.back":{"label":"Back","shortcut":"Alt+Left","category":"Navigation"},"volume.up":{"label":"Volume Up","shortcut":"F10","category":"Audio"}},"playback":{"hasMedia":true,"title":"Movie","isPlaying":true},"target":{"detected":true,"title":"Emby External Launcher"}}"""))
    }

    @Test
    fun handshakeHelloThenAuthThenReady() {
        transport.autoHello = true
        connectWithPin()
        val messages = transport.sent.map { JSONObject(it) }
        assertEquals("auth", messages.first().getString("type"))
        assertEquals("48291734", messages.first().getString("pin"))
        assertEquals("Pixel 7", messages.first().getString("deviceName"))
        assertEquals("android-native", messages.first().getString("client"))
        assertEquals("Emby External Launcher", controller.state.value.target?.title)
        assertEquals("Movie", controller.state.value.playback?.title)
        assertEquals(3, controller.state.value.commands.size)
    }

    @Test
    fun reconnectHandshakeSendsAuthWhileStatusIsReconnecting() {
        transport.onAuth = { emitReady() }
        secrets.saveConnection(
            RemoteStoredConnection("192.168.1.42", 8765, false, "http", "pin", pin = "48291734")
        )
        // Saved-session restore and automatic Wi-Fi recovery both use isReconnect=true,
        // which sets status RECONNECTING before hello/auth/ready.
        controller.start()
        transport.emitHello()
        assertTrue(
            "Reconnect handshake must authenticate: ${controller.state.value}",
            controller.state.value.isConnected
        )
        val auth = JSONObject(transport.sent.first())
        assertEquals("auth", auth.getString("type"))
        assertEquals("48291734", auth.getString("pin"))
    }

    @Test
    fun tokenAuthResumeAndExpiryClearsToken() {
        transport.autoHello = true
        secrets.saveConnection(
            RemoteStoredConnection("192.168.1.42", 8765, false, "http", "token", token = "opaque-token", pin = "48291734")
        )
        transport.onAuth = { emitReady() }
        controller.connect(RemoteConnectionTarget("192.168.1.42", 8765, token = "opaque-token"))
        transport.emitHello()
        assertEquals("auth", JSONObject(transport.sent.first()).getString("type"))
        assertEquals("opaque-token", JSONObject(transport.sent.first()).getString("token"))
        assertTrue(controller.state.value.isConnected)

        transport.emit(RemoteServerEvent.Error(com.mediaremote.app.remote.domain.RemoteError(RemoteErrorMessages.AUTH_EXPIRED)))
        assertEquals(RemoteSessionController::class.java.simpleName, "RemoteSessionController")
        assertEquals(RemoteErrorMessages.AUTH_EXPIRED, controller.state.value.lastErrorCode)
        assertFalse(secrets.loadConnection("192.168.1.42", 8765)!!.token.isNotBlank())
        assertTrue(controller.state.value.hasSavedPin)
    }

    @Test
    fun explicitPinOverridesStaleSavedToken() {
        secrets.saveConnection(
            RemoteStoredConnection("192.168.1.42", 8765, false, "http", "token", token = "stale-token", pin = "48291734")
        )
        connectWithPin()
        val auth = JSONObject(transport.sent.first())
        assertTrue(auth.has("pin"))
        assertFalse(auth.has("token"))
    }

    @Test
    fun commandDispatchEnforcesWhitelistAndReceiverCatalog() {
        connectWithPin()
        assertTrue(controller.sendCommand("PLAY_PAUSE"))
        assertEquals("play.toggle", JSONObject(transport.sent.last()).getString("command"))
        assertFalse(controller.sendCommand("KEYCODE_A"))
        assertFalse(controller.sendCommand("cmd /c calc.exe"))
        assertFalse(controller.sendCommand("nav.home")) // not in receiver catalog
        assertFalse(controller.sendCommand("volume.mute")) // not in receiver catalog

        transport.emit(RemoteJson.parseServerEvent("""{"type":"result","id":"c1","ok":false,"command":"play.toggle","code":"UNKNOWN_COMMAND","message":"Unknown"}"""))
        assertFalse(controller.state.value.commands.containsKey("play.toggle"))
        assertFalse(controller.sendCommand("play.toggle"))
    }

    @Test
    fun bindingsPushUpdatesCatalogAndStatusUpdatesPlayback() {
        connectWithPin()
        transport.emit(RemoteJson.parseServerEvent("""{"type":"bindings","commands":{"play.audio":{"label":"Next Audio","shortcut":"Ctrl+Shift+A","category":"Audio"}}}"""))
        assertEquals("Ctrl+Shift+A", controller.state.value.commands["play.audio"]?.shortcut)
        assertTrue(controller.sendCommand("play.audio"))
        transport.emit(RemoteJson.parseServerEvent("""{"type":"status","target":{"detected":true,"title":"PotPlayer"},"playback":{"hasMedia":true,"title":"New Movie","isPlaying":false,"isPaused":true}}"""))
        assertEquals("New Movie", controller.state.value.playback?.title)
        assertTrue(controller.state.value.playback?.isPaused == true)
        assertEquals("PotPlayer", controller.state.value.target?.title)
    }

    @Test
    fun mouseSensitivityScalingAndHeldButtonCleanup() {
        connectWithPin()
        settings.update { it.copy(mouseSpeed = 2.0f, scrollSensitivity = 1.5f) }
        assertTrue(controller.sendMouse(RemoteMouseAction.MOVE, dx = 6.4f, dy = -3.2f))
        val move = JSONObject(transport.sent.last())
        assertEquals("mouse", move.getString("type"))
        assertEquals("move", move.getString("action"))
        assertEquals(12, move.getInt("dx"))
        assertEquals(-6, move.getInt("dy"))

        assertTrue(controller.sendMouse(RemoteMouseAction.WHEEL, delta = -100f))
        assertEquals(-150, JSONObject(transport.sent.last()).getInt("delta"))

        controller.sendMouse(RemoteMouseAction.LEFT_DOWN)
        controller.sendMouse(RemoteMouseAction.RIGHT_DOWN)
        assertTrue(controller.state.value.isHoldingLeft)
        assertTrue(controller.state.value.isHoldingRight)
        controller.onBackground()
        assertFalse(controller.state.value.isHoldingLeft)
        assertFalse(controller.state.value.isHoldingRight)
        val actions = transport.sent.takeLast(2).map { JSONObject(it).getString("action") }
        assertEquals(listOf("leftUp", "rightUp"), actions)
    }

    @Test
    fun mouseRateLimitIsEnforcedLocally() {
        connectWithPin()
        repeat(250) { controller.sendMouse(RemoteMouseAction.MOVE, dx = 1f, dy = 0f) }
        val mouseCount = transport.sent.filter { JSONObject(it).getString("type") == "mouse" }.size
        assertEquals(240, mouseCount)
    }

    @Test
    fun unexpectedDisconnectReleasesHeldInputsAndReconnectsWithBackoff() {
        transport.autoHello = true
        connectWithPin()
        controller.sendMouse(RemoteMouseAction.LEFT_DOWN)
        assertTrue(controller.state.value.isHoldingLeft)
        transport.close()
        assertFalse(controller.state.value.isHoldingLeft)
        assertTrue(controller.state.value.reconnectAttempt >= 1)
    }

    @Test
    fun deviceDisconnectedStopsSessionWithoutReconnectLoop() {
        connectWithPin()
        transport.emit(RemoteServerEvent.Error(com.mediaremote.app.remote.domain.RemoteError(RemoteErrorMessages.DEVICE_DISCONNECTED)))
        assertEquals(RemoteErrorMessages.DEVICE_DISCONNECTED, controller.state.value.lastErrorCode)
        assertEquals(com.mediaremote.app.remote.controller.RemoteStatus.ERROR, controller.state.value.status)
        assertEquals(0, controller.state.value.reconnectAttempt)
    }

    @Test
    fun pinAuthPersistsReceiverMetadataIncludingPinAndScheme() {
        connectWithPin()
        val saved = secrets.loadConnection("192.168.1.42", 8765)
        assertTrue(saved != null)
        assertEquals("48291734", saved!!.pin)
        assertEquals("pin", saved.authMode)
        assertFalse(saved.tls)
        assertTrue(controller.state.value.hasSavedPin)
    }

    @Test
    fun receiverWithoutPinAuthModeFailsClearlyAndDoesNotSendAuth() {
        transport.helloPayload = """{"type":"hello","service":"emby-launcher-remote","version":"1.0.0","tls":false,"authModes":["emby","token"]}"""
        controller.connect(RemoteConnectionTarget("192.168.1.42", 8765, pin = "48291734"))
        transport.emit(transport.helloPayload)
        assertFalse(transport.sent.any { JSONObject(it).optString("type") == "auth" })
        assertEquals(RemoteErrorMessages.AUTH_FAILED, controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.lastError.orEmpty().contains("does not allow PIN"))
    }

    @Test
    fun publicReceiverAddressIsRejectedBeforeOpeningNetwork() {
        controller.connect(RemoteConnectionTarget("8.8.8.8", 8765, pin = "48291734"))
        assertEquals(com.mediaremote.app.remote.controller.RemoteStatus.ERROR, controller.state.value.status)
        assertEquals(RemoteErrorMessages.BAD_REQUEST, controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.lastError.orEmpty().contains("local network"))
        assertEquals(0, transport.openCalls)
    }

    @Test
    fun initialConnectFailureSurfacesClearErrorInsteadOfSilentRetryLoop() {
        transport.openResult = false
        transport.openError = "Connection refused"
        controller.connect(RemoteConnectionTarget("192.168.1.42", 8765, pin = "48291734"))
        assertEquals(com.mediaremote.app.remote.controller.RemoteStatus.ERROR, controller.state.value.status)
        assertEquals("NETWORK_ERROR", controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.lastError.orEmpty().contains("Could not reach the PC"))
        assertEquals(0, controller.state.value.reconnectAttempt)
    }

    @Test
    fun tlsRequiresExplicitTofuAcceptanceBeforeConnecting() {
        val target = RemoteConnectionTarget("192.168.1.42", 8765, tls = true, pin = "48291734")
        controller.connect(target)
        assertEquals(RemoteErrorMessages.TOFU_REQUIRED, controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.pendingTofu != null)
        assertEquals(0, transport.openCalls)

        val fingerprint = "AA:" + (0..30).joinToString(":") { "%02X".format(it) }
        assertTrue(controller.acceptTofu(fingerprint))
        assertEquals(fingerprint, secrets.trustedFingerprint(target.connectionKey))
    }

    private class FakeTransport : com.mediaremote.app.remote.data.RemoteTransport {
        private val _events = MutableSharedFlow<RemoteServerEvent>(extraBufferCapacity = 64)
        override val events: Flow<RemoteServerEvent> = _events
        override var isOpen: Boolean = false
        var autoHello: Boolean = false
        var openCalls: Int = 0
        var openResult: Boolean = true
        var openError: String? = null
        var helloPayload: String =
            """{"type":"hello","service":"emby-launcher-remote","version":"1.0.0","tls":false,"authModes":["emby","token","pin"]}"""
        var onAuth: (JSONObject) -> Unit = {}
        val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override suspend fun open(url: String, client: OkHttpClient): Boolean {
            openCalls++
            if (!openResult) return false
            isOpen = true
            if (autoHello) {
                _events.tryEmit(RemoteJson.parseServerEvent(helloPayload))
            }
            return true
        }

        override fun lastOpenError(): String? = openError

        override fun send(json: String): Boolean {
            sent.add(json)
            val obj = JSONObject(json)
            if (obj.optString("type") == "auth") onAuth(obj)
            return true
        }

        override fun close(code: Int, reason: String) {
            val wasOpen = isOpen
            isOpen = false
            if (wasOpen) {
                emit(RemoteServerEvent.Error(com.mediaremote.app.remote.domain.RemoteError("NETWORK_ERROR", reason)))
            }
        }

        fun emit(event: RemoteServerEvent) {
            _events.tryEmit(event)
        }

        fun emitHello() = emit("""{"type":"hello","service":"emby-launcher-remote","version":"1.0.0","tls":false,"authModes":["emby","token","pin"]}""")

        fun emit(json: String) = emit(RemoteJson.parseServerEvent(json))
    }

    private class FakeHttpApi : RemoteHttpApi {
        override suspend fun fetchPairingInfo(baseUrl: String, expectedFingerprint: String?): PairingInfoResult =
            PairingInfoResult(
                info = com.mediaremote.app.remote.domain.RemotePairingInfo(
                    name = "TLS-PC", address = "192.168.1.42", port = 8765, tls = true,
                    certificateFingerprint = "AA:" + (0..30).joinToString(":") { "%02X".format(it) }
                ),
                observedFingerprint = "AA:" + (0..30).joinToString(":") { "%02X".format(it) },
                tofuRequired = true,
                errorCode = RemoteErrorMessages.TOFU_REQUIRED
            )
        override suspend fun postAuth(baseUrl: String, auth: com.mediaremote.app.remote.domain.RemoteAuthRequest): HttpAuthResult =
            HttpAuthResult(false, "", 400)
        override suspend fun postLogout(baseUrl: String, token: String?) = Unit
        override fun webSocketClient(): OkHttpClient = OkHttpClient()
    }

    private class InMemorySecrets : RemoteSecretStorage {
        private val map = mutableMapOf<String, RemoteStoredConnection>()
        private val fingerprints = mutableMapOf<String, String>()
        override fun saveConnection(connection: RemoteStoredConnection): Boolean {
            map["${connection.host}|${connection.port}"] = connection
            return true
        }
        override fun loadConnection(host: String, port: Int): RemoteStoredConnection? = map["$host|$port"]
        override fun loadLastConnection(): RemoteStoredConnection? = map.values.lastOrNull()
        override fun updateToken(host: String, port: Int, token: String, expiresAt: String, embyAccessToken: String) {
            val key = "$host|$port"
            val current = map[key] ?: RemoteStoredConnection(host, port, false, "http")
            map[key] = current.copy(token = token, expiresAt = expiresAt, embyAccessToken = embyAccessToken, authMode = "token")
        }
        override fun clearToken(host: String, port: Int) {
            loadConnection(host, port)?.let { map["$host|$port"] = it.copy(token = "", expiresAt = "") }
        }
        override fun clearAll() = map.clear()
        override fun trustFingerprint(connectionKey: String, fingerprint: String): Boolean {
            fingerprints[connectionKey] = fingerprint
            return true
        }
        override fun trustedFingerprint(connectionKey: String): String? = fingerprints[connectionKey]
        override fun allTrustedFingerprints(): Set<String> = fingerprints.values.toSet()
    }

    private class InMemorySettings : RemoteSettingsStorage {
        private var current = RemoteUserSettings.defaults()
        override fun current(): RemoteUserSettings = current
        override fun update(transform: (RemoteUserSettings) -> RemoteUserSettings) {
            current = transform(current).normalized()
        }
        override fun restoreDefaults() {
            current = RemoteUserSettings.defaults()
        }
    }
}

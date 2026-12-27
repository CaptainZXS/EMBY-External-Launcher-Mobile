package com.mediaremote.app.remote

import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteSessionController
import com.mediaremote.app.remote.data.RemoteDiscoveryDataSource
import com.mediaremote.app.remote.data.RemoteHttpClient
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteSecretStorage
import com.mediaremote.app.remote.domain.RemoteServerEvent
import com.mediaremote.app.remote.domain.RemoteSettingsStorage
import com.mediaremote.app.remote.domain.RemoteStoredConnection
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * End-to-end integration against the REAL Windows desktop receiver
 * (EmbyLauncher.Core.Remote.EmbyRemoteServer) running via the local harness.
 *
 * No mock success responses are used: discovery, /api/pairing-info, WebSocket
 * hello/auth/ready, command dispatch, mouse injection, TOFU TLS and disconnect
 * cleanup all execute against the actual C# receiver implementation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteReceiverIntegrationTest {

    companion object {
        private const val PORT = 18765
        private const val TLS_PORT = 18766
        private const val DISCOVERY_PORT = 8765
        private const val PIN = "48291734"
        private var harness: Process? = null
        private var tlsHarness: Process? = null
        private var discoveryHarness: Process? = null
        private var harnessOutput: File? = null
        private var harnessAvailable = false
        private var discoveryHarnessAvailable = false

        @BeforeClass
        @JvmStatic
        fun startDesktopReceiver() {
            val dll = System.getProperty("emby.remote.harness")
                ?: System.getenv("EMBY_REMOTE_HARNESS")
                ?: """C:\Users\DELL\AppData\Local\Temp\opencode\remote-harness\bin\Debug\net8.0-windows\RemoteHarness.dll"""
            if (!File(dll).exists()) {
                System.err.println("Desktop receiver harness not found at $dll; integration tests skipped.")
                return
            }
            harnessOutput = File.createTempFile("remote-harness-stdout", ".txt")
            harness = startHarness(dll, PORT.toString(), PIN, "plain", "127.0.0.1")
            harnessAvailable = harness != null
            if (harnessAvailable) {
                tlsHarness = startHarness(dll, TLS_PORT.toString(), PIN, "tls", "0.0.0.0")
                // Lan-bound plain receiver on the documented default port so
                // the real UDP discovery flow can be exercised end to end.
                discoveryHarness = startHarness(dll, DISCOVERY_PORT.toString(), PIN, "plain", "0.0.0.0")
                discoveryHarnessAvailable = discoveryHarness != null
            }
        }

        private fun startHarness(dll: String, vararg args: String): Process? {
            return try {
                val process = ProcessBuilder("dotnet", dll, *args)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(harnessOutput))
                    .start()
                val deadline = System.currentTimeMillis() + 20_000
                while (System.currentTimeMillis() < deadline) {
                    val log = harnessOutput?.readText().orEmpty()
                    if (log.contains("READY port=${args[0]}")) return process
                    if (!process.isAlive) return null
                    Thread.sleep(150)
                }
                process.destroyForcibly()
                null
            } catch (e: Exception) {
                System.err.println("Could not start desktop receiver harness: ${e.message}")
                null
            }
        }

        @AfterClass
        @JvmStatic
        fun stopDesktopReceiver() {
            harness?.destroyForcibly()
            tlsHarness?.destroyForcibly()
            discoveryHarness?.destroyForcibly()
        }
    }

    private lateinit var scope: CoroutineScope
    private lateinit var secrets: InMemorySecrets
    private lateinit var settings: InMemorySettings
    private lateinit var controller: RemoteSessionController

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "remote-integration").apply { isDaemon = true }
    }

    @Before
    fun setUp() {
        assumeTrue("Real desktop receiver harness required", harnessAvailable)
        // Real-time dispatcher: the real OkHttp WebSocket handshake must be
        // allowed to progress on real network time (not virtual test time).
        scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        secrets = InMemorySecrets()
        settings = InMemorySettings()
        controller = RemoteSessionController(
            secureStore = secrets,
            settingsStore = settings,
            deviceName = "Emby Remote Integration Test",
            scope = scope
        )
    }

    @org.junit.After
    fun tearDown() {
        if (::controller.isInitialized) controller.dispose()
        executor.shutdownNow()
    }

    private fun waitForConnected() {
        runBlocking {
            withTimeout(10_000) {
                while (!controller.state.value.isConnected) {
                    kotlinx.coroutines.delay(50)
                }
            }
        }
    }

    private fun waitForResultCount(expected: Int, label: String) {
        runBlocking {
            try {
                withTimeout(8_000) {
                    while (controller.state.value.resultCount < expected) kotlinx.coroutines.delay(30)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                org.junit.Assert.fail("$label not acknowledged by receiver: ${controller.state.value}")
            }
        }
        assertEquals(true, controller.state.value.lastResultOk)
    }

    private fun waitForMouseAcks(expected: Int) {
        runBlocking {
            try {
                withTimeout(8_000) {
                    while (controller.state.value.mouseAckCount < expected) kotlinx.coroutines.delay(30)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                org.junit.Assert.fail("Mouse actions not acknowledged: ${controller.state.value}")
            }
        }
    }

    @Test
    fun realUdpDiscoveryFromDesktopReceiver() = runBlocking {
        val socket = DatagramSocket().apply { soTimeout = 1200; broadcast = true }
        val probe = RemoteProtocol.DISCOVERY_PROBE.toByteArray(Charsets.UTF_8)
        repeat(3) {
            try {
                socket.send(DatagramPacket(probe, probe.size, InetAddress.getByName("127.0.0.1"), PORT))
            } catch (_: Exception) { }
        }
        val buffer = ByteArray(4096)
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        socket.close()
        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
        val d = RemoteJson.parseDiscovery(text, packet.address?.hostAddress.orEmpty())!!
        assertEquals(PORT, d.port)
        assertFalse(d.name.isBlank())
        assertFalse(d.tls)
        assertTrue(d.auth.contains("pin"))
        assertTrue(d.id.isNotBlank())
    }

    @Test
    fun realControllerDiscoveryFindsDesktopReceiver() = runBlocking {
        assumeTrue("Real default-port discovery harness required", discoveryHarnessAvailable)
        val found = withTimeout(8_000) {
            controller.discover().toList()
        }
        assertTrue(
            "Expected the real desktop receiver on UDP discovery: $found",
            found.any { it.port == DISCOVERY_PORT }
        )
        val receiver = found.first { it.port == DISCOVERY_PORT }
        assertTrue(receiver.name.isNotBlank())
        assertTrue(receiver.id.isNotBlank())
        assertTrue(receiver.host.isNotBlank())
    }

    @Test
    fun realPairingInfoEndpointReturnsCurrentPinAndMetadata() = runBlocking {
        val client = RemoteHttpClient(emptySet())
        val result = client.fetchPairingInfo("http://127.0.0.1:$PORT")
        assertTrue("pairing-info failed: ${result.errorMessage}", result.ok)
        val info = result.info!!
        assertEquals(PIN, info.pairing.pin)
        assertEquals("emby-launcher-remote", info.service)
        assertEquals(listOf("emby", "token", "pin"), info.authModes)
        assertFalse(info.tls)
        assertTrue(info.lanAddresses.isNotEmpty() || info.address.isNotBlank())
    }

    @Test
    fun realWebsocketHandshakeAuthCommandsMouseAndBindings() = runBlocking {
        // Bad PIN first: receiver must return AUTH_FAILED.
        controller.connect(RemoteConnectionTarget("127.0.0.1", PORT, pin = "00000000"))
        try {
            withTimeout(8_000) {
                while (controller.state.value.lastErrorCode == null) kotlinx.coroutines.delay(50)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            org.junit.Assert.fail("Bad PIN did not produce error: ${controller.state.value}")
        }
        assertEquals(RemoteErrorMessages.AUTH_FAILED, controller.state.value.lastErrorCode)
        controller.disconnect()

        // Correct PIN: real hello -> auth -> ready.
        controller.connect(RemoteConnectionTarget("127.0.0.1", PORT, pin = PIN))
        waitForConnected()
        assertEquals("pin", controller.state.value.authMode)
        assertEquals(28, controller.state.value.commands.size)
        assertEquals("Harness Movie", controller.state.value.playback?.title)
        assertTrue(controller.state.value.target?.detected == true)
        assertEquals("Harness Movie", controller.state.value.target?.title)
        assertEquals("Space", controller.state.value.commands["play.toggle"]?.shortcut)

        // Whitelisted command IDs (canonical + uppercase alias) execute on the
        // real receiver; wait for each "result" before continuing.
        assertTrue(controller.sendCommand("play.toggle"))
        waitForResultCount(1, "play.toggle")
        assertEquals(false, controller.state.value.playback?.isPlaying)
        assertTrue(controller.sendCommand("PLAY_PAUSE"))
        waitForResultCount(2, "PLAY_PAUSE")
        assertEquals(true, controller.state.value.playback?.isPlaying)
        assertTrue(controller.sendCommand("nav.back"))
        waitForResultCount(3, "nav.back")
        assertFalse(controller.sendCommand("KEYCODE_A"))

        // Bindings request receives the desktop's current shortcut catalog.
        assertTrue(controller.requestBindings())
        assertTrue(controller.requestStatus())

        // Mouse actions including scaled movement, wheel, clicks and held buttons.
        settings.update { it.copy(mouseSpeed = 1.5f, scrollSensitivity = 2.0f) }
        assertTrue(controller.sendMouse(RemoteMouseAction.MOVE, dx = 8f, dy = -4f))
        assertTrue(controller.sendMouse(RemoteMouseAction.WHEEL, delta = -60f))
        assertTrue(controller.sendMouse(RemoteMouseAction.LEFT_DOWN))
        assertTrue(controller.state.value.isHoldingLeft)
        assertTrue(controller.sendMouse(RemoteMouseAction.LEFT_UP))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.DOUBLE_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.MIDDLE_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_DOWN))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_UP))
        waitForMouseAcks(9)
        assertEquals(true, controller.state.value.lastMouseActionOk)
        controller.onBackground()
        assertFalse(controller.state.value.isHoldingLeft)
        assertFalse(controller.state.value.isHoldingRight)

        // Logout revokes session and disconnects.
        controller.logout()
        assertEquals(com.mediaremote.app.remote.controller.RemoteStatus.OFFLINE, controller.state.value.status)
    }

    @Test
    fun realPairingEndpointPayloadAsQrTargetConnectsAndDeliversCommands() = runBlocking {
        // Fetch the real desktop receiver's structured pairing payload and feed
        // it through the exact QR parser path used by the Android scanner.
        val raw = java.net.URL("http://127.0.0.1:$PORT/api/pairing-info").readText()
        val root = com.google.gson.JsonParser.parseString(raw).asJsonObject
        val pairingJson = root.getAsJsonObject("pairing").toString()
        val info = RemoteJson.parsePairingInfo(pairingJson)!!
        assertEquals(PIN, info.pairing.pin)
        assertEquals("emby-launcher-remote", info.service)
        assertEquals(null, info.validationError())

        val target = RemoteConnectionTarget.fromPairingInfo(info).copy(
            host = "127.0.0.1",
            port = PORT
        )
        controller.connect(target)
        waitForConnected()
        assertEquals("pin", controller.state.value.authMode)
        assertTrue(controller.state.value.commands.isNotEmpty())
        assertTrue(controller.sendCommand("nav.back"))
        waitForResultCount(1, "nav.back from real pairing payload")
        controller.disconnect()
    }

    @Test
    fun realManualAddressPinParserConnectsAndReconnects() = runBlocking {
        val parsed = com.mediaremote.app.remote.domain.RemoteAddressParser.parse(
            "127.0.0.1:$PORT",
            PORT.toString()
        )
        assertTrue(parsed is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        parsed as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertTrue(com.mediaremote.app.remote.domain.RemoteAddressParser.validatePin(PIN) == null)
        controller.connect(
            RemoteConnectionTarget(
                host = parsed.address.host,
                port = parsed.address.port,
                tls = parsed.address.tls,
                pin = PIN
            )
        )
        waitForConnected()
        assertTrue(controller.sendCommand("nav.back"))
        waitForResultCount(1, "nav.back from manual pairing")

        controller.disconnect()
        assertEquals(com.mediaremote.app.remote.controller.RemoteStatus.OFFLINE, controller.state.value.status)
        controller.reconnectNow()
        waitForConnected()
        assertEquals("pin", controller.state.value.authMode)
        controller.disconnect()
    }

    @Test
    fun realUnreachableReceiverSurfacesClearNetworkError() = runBlocking {
        controller.connect(RemoteConnectionTarget("127.0.0.1", 23765, pin = PIN))
        withTimeout(8_000) {
            while (controller.state.value.status != com.mediaremote.app.remote.controller.RemoteStatus.ERROR &&
                controller.state.value.lastErrorCode == null
            ) {
                kotlinx.coroutines.delay(50)
            }
        }
        assertEquals(
            com.mediaremote.app.remote.controller.RemoteStatus.ERROR,
            controller.state.value.status
        )
        assertEquals("NETWORK_ERROR", controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.lastError.orEmpty().contains("Could not reach the PC"))
    }

    @Test
    fun realTlsPairingInfoWithFingerprintConnectsViaQrTargetAndReconnects() = runBlocking {
        val client = RemoteHttpClient(emptySet())
        val result = client.fetchPairingInfo("https://127.0.0.1:$TLS_PORT")
        val info = result.info!!
        assertNotNull(info.certificateFingerprint)
        val target = RemoteConnectionTarget.fromPairingInfo(info).copy(
            host = "127.0.0.1",
            port = TLS_PORT
        )
        assertTrue(target.tls)
        controller.connect(target)
        withTimeout(8_000) {
            while (controller.state.value.pendingTofu == null) kotlinx.coroutines.delay(50)
        }
        assertEquals(RemoteErrorMessages.TOFU_REQUIRED, controller.state.value.lastErrorCode)
        val pending = controller.state.value.pendingTofu!!
        assertTrue(controller.acceptTofu(pending.fingerprint))
        waitForConnected()
        assertTrue(controller.state.value.tls)
        assertTrue(controller.sendCommand("nav.back"))
        waitForResultCount(1, "nav.back over TLS QR connection")
        val saved = secrets.loadConnection("127.0.0.1", TLS_PORT)
        assertNotNull(saved)
        assertTrue(saved!!.tls)
        assertEquals("https", saved.scheme)

        controller.disconnect()
        controller.reconnectNow()
        waitForConnected()
        assertTrue(controller.state.value.tls)
        controller.disconnect()
    }

    @Test
    fun realTlsTofuFingerprintVerificationAgainstDesktopReceiver() = runBlocking {
        val target = RemoteConnectionTarget("127.0.0.1", TLS_PORT, tls = true, pin = PIN)
        val client = RemoteHttpClient(emptySet())
        val info = client.fetchPairingInfo(target.baseUrl)
        assertTrue("TLS pairing-info failed: ${info.errorMessage}", info.info != null)
        assertEquals(true, info.tofuRequired)
        val fingerprint = info.observedFingerprint
        assertNotNull(fingerprint)
        assertEquals(fingerprint, info.info!!.certificateFingerprint)
        assertEquals(64, fingerprint!!.replace(":", "").length)

        // Connecting without accepting TOFU must NOT open a WebSocket.
        controller.connect(target)
        withTimeout(8_000) {
            while (controller.state.value.pendingTofu == null) kotlinx.coroutines.delay(50)
        }
        assertEquals(RemoteErrorMessages.TOFU_REQUIRED, controller.state.value.lastErrorCode)

        // Accepting fingerprint enables strict pinned WSS connection to real server.
        assertTrue(controller.acceptTofu(fingerprint))
        waitForConnected()
        assertTrue(controller.state.value.tls)
        assertTrue(controller.sendCommand("play.toggle"))
        assertTrue(controller.sendMouse(RemoteMouseAction.MOVE, dx = 5f, dy = 2f))

        // A mismatched trusted fingerprint must be rejected by the trust manager.
        val bogus = "FF:" + (0..30).joinToString(":") { "%02X".format(it) }
        val pinned = RemoteHttpClient(setOf(bogus))
        val rejected = pinned.fetchPairingInfo(target.baseUrl, bogus)
        assertFalse(rejected.ok)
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

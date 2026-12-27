package com.mediaremote.app.remote

import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.controller.RemoteSessionController
import com.mediaremote.app.remote.controller.RemoteStatus
import com.mediaremote.app.remote.data.RemoteDiscoveryDataSource
import com.mediaremote.app.remote.data.RemoteHttpClient
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteSecretStorage
import com.mediaremote.app.remote.domain.RemoteSettingsStorage
import com.mediaremote.app.remote.domain.RemoteStoredConnection
import com.mediaremote.app.remote.domain.RemoteUserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * Real Android↔Desktop end-to-end verification over the machine's LAN address
 * using the exact configuration a user enables in the desktop app: TLS on
 * 0.0.0.0:8765-class port, UDP LAN discovery, TOFU trust, PIN auth, WebSocket
 * commands/mouse and reconnection after a desktop service restart.
 *
 * The desktop side is the real EmbyRemoteServer hosted by RemoteHarness.dll
 * (built from the desktop repository's EmbyLauncher.Core project), not a mock.
 */
class RemoteLanEndToEndTest {
    companion object {
        private const val PORT = RemoteProtocol.DEFAULT_PORT
        private const val PIN = "48291734"
        private const val UNUSED_PORT = 23767
        private var harness: Process? = null
        private var harnessLog: File? = null
        private var harnessAvailable = false
        private var lanHost = "127.0.0.1"
        private var harnessDll: String = ""

        @BeforeClass
        @JvmStatic
        fun startRealDesktopReceiver() {
            harnessDll = System.getProperty("emby.remote.harness")
                ?: System.getenv("EMBY_REMOTE_HARNESS")
                ?: """C:\Users\DELL\AppData\Local\Temp\opencode\remote-harness\bin\Debug\net8.0-windows\RemoteHarness.dll"""
            if (!File(harnessDll).exists()) {
                System.err.println("Desktop receiver harness not found at $harnessDll; LAN E2E test skipped.")
                return
            }
            lanHost = detectLanHost()
            harnessLog = File.createTempFile("emby-lan-harness", ".log")
            harnessAvailable = startHarness()
        }

        private fun detectLanHost(): String {
            try {
                for (iface in NetworkInterface.getNetworkInterfaces()) {
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    for (address in iface.inetAddresses) {
                        if (address is java.net.Inet4Address && !address.isLoopbackAddress &&
                            !address.isLinkLocalAddress && !address.hostAddress.startsWith("169.254.")
                        ) {
                            return address.hostAddress
                        }
                    }
                }
            } catch (_: Exception) { }
            return "127.0.0.1"
        }

        internal fun startHarness(): Boolean {
            val log = harnessLog ?: return false
            return try {
                val startOffset = log.length().toInt()
                val process = ProcessBuilder("dotnet", harnessDll, PORT.toString(), PIN, "tls", "0.0.0.0")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                    .start()
                val deadline = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < deadline) {
                    val fresh = if (log.length() > startOffset) log.readText().substring(startOffset) else ""
                    if (fresh.contains("READY port=$PORT")) {
                        harness = process
                        return true
                    }
                    if (!process.isAlive) return false
                    Thread.sleep(150)
                }
                process.destroyForcibly()
                false
            } catch (e: Exception) {
                System.err.println("Could not start LAN desktop receiver harness: ${e.message}")
                false
            }
        }

        internal fun stopHarness() {
            harness?.destroyForcibly()
            harness?.waitFor()
            harness = null
        }

        @AfterClass
        @JvmStatic
        fun stopRealDesktopReceiver() {
            stopHarness()
        }

        internal fun logText(): String = try { harnessLog?.readText().orEmpty() } catch (_: Exception) { "" }
    }

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "remote-lan-e2e").apply { isDaemon = true }
    }

    private lateinit var secrets: InMemorySecrets
    private lateinit var controller: RemoteSessionController

    @Before
    fun setUp() {
        assumeTrue("Real LAN desktop receiver harness required", harnessAvailable)
        secrets = InMemorySecrets()
        controller = RemoteSessionController(
            secureStore = secrets,
            settingsStore = InMemorySettings(),
            deviceName = "Emby Remote LAN E2E",
            scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        )
    }

    @After
    fun tearDown() {
        if (::controller.isInitialized) controller.dispose()
    }

    private fun waitUntil(label: String, timeoutMs: Long = 12_000, condition: (RemoteControllerState) -> Boolean) {
        runBlocking {
            try {
                withTimeout(timeoutMs) {
                    while (!condition(controller.state.value)) kotlinx.coroutines.delay(40)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                org.junit.Assert.fail("$label timed out. State=${controller.state.value}")
            }
        }
    }

    private fun sendCommandAndWait(command: String, label: String) {
        val base = controller.state.value.resultCount
        assertTrue("sendCommand failed for $command", controller.sendCommand(command))
        waitUntil(label, 10_000) { it.resultCount >= base + 1 && it.lastResultOk == true }
    }

    @Test
    fun lanUdpDiscoveryFindsRealTlsDesktopReceiver() = runBlocking {
        val found = withTimeout(8_000) {
            RemoteDiscoveryDataSource(scanBudgetMs = 3_200L).discover().toList()
        }
        val receiver = found.firstOrNull { it.port == PORT }
        assertNotNull("Desktop receiver not discovered over LAN broadcast: $found", receiver)
        assertEquals(lanHost, receiver!!.host)
        assertTrue(receiver.tls)
        assertTrue(receiver.auth.contains("pin"))
        assertTrue(receiver.id.isNotBlank())
    }

    @Test
    fun lanPairingInfoUsesDocumentedCamelCaseAndTofu() = runBlocking {
        val client = RemoteHttpClient(emptySet())
        val result = client.fetchPairingInfo("https://$lanHost:$PORT")
        assertTrue("Pairing info failed: ${result.errorMessage}", result.info != null)
        assertTrue(result.tofuRequired)
        assertEquals(result.observedFingerprint, result.info!!.certificateFingerprint)
        assertEquals(RemoteProtocol.SERVICE, result.info!!.service)
        assertEquals(null, result.info!!.validationError())

        // The /api/pairing-info JSON and QR payload must use the camelCase contract.
        val raw = fetchRawPairingInfo("https://$lanHost:$PORT/api/pairing-info")
        assertTrue(raw.contains("\"service\":\"emby-launcher-remote\""))
        assertTrue(raw.contains("\"certificateFingerprint\""))
        assertTrue(raw.contains("\"lanAddresses\""))
        val parsed = RemoteJson.parsePairingInfo(
            com.google.gson.JsonParser.parseString(raw).asJsonObject.getAsJsonObject("pairing").toString()
        )
        assertNotNull(parsed)
        assertEquals(PIN, parsed!!.pairing.pin)
    }

    @Test
    fun lanEndToEndDiscoveryTofuAuthEveryCommandMouseAndServiceRestart() = runBlocking {
        // 1. Discovery on the same Wi-Fi/LAN.
        val discovered = withTimeout(8_000) {
            RemoteDiscoveryDataSource(scanBudgetMs = 3_200L).discover().toList()
        }.firstOrNull { it.port == PORT }
        assertNotNull("LAN discovery did not find the desktop receiver", discovered)

        // 2. TOFU TLS trust + PIN authentication.
        controller.connect(RemoteConnectionTarget.fromDiscovery(discovered!!, pin = PIN))
        waitUntil("state condition") { it.pendingTofu != null }
        val fingerprint = controller.state.value.pendingTofu!!.fingerprint
        assertTrue(controller.acceptTofu(fingerprint))
        waitUntil("state condition") { it.isConnected }
        assertEquals("pin", controller.state.value.authMode)
        assertTrue(controller.state.value.tls)
        assertEquals(RemoteCommandCatalog.ALL.size, controller.state.value.commands.size)
        assertEquals("Harness Movie", controller.state.value.playback?.title)

        // 3. Every whitelisted Android remote command reaches and executes on the desktop.
        for (command in RemoteCommandCatalog.ALL) {
            sendCommandAndWait(command, "desktop command $command")
        }
        for (command in RemoteCommandCatalog.ALL) {
            waitUntil("desktop execution log for $command", 3_000) { logText().contains("KEY $command") }
        }

        // 4. Every mouse action reaches the desktop input executor.
        assertTrue(controller.sendMouse(RemoteMouseAction.MOVE, dx = 12f, dy = -4f))
        assertTrue(controller.sendMouse(RemoteMouseAction.WHEEL, delta = -120f))
        assertTrue(controller.sendMouse(RemoteMouseAction.LEFT_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.DOUBLE_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.MIDDLE_CLICK))
        assertTrue(controller.sendMouse(RemoteMouseAction.LEFT_DOWN))
        assertTrue(controller.sendMouse(RemoteMouseAction.LEFT_UP))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_DOWN))
        assertTrue(controller.sendMouse(RemoteMouseAction.RIGHT_UP))
        waitUntil("state condition") { it.mouseAckCount >= 10 && it.lastMouseActionOk == true }
        for (expected in listOf(
            "MOUSE Move dx=12 dy=-4 delta=0",
            "MOUSE Wheel dx=0 dy=0 delta=-120",
            "MOUSE LeftClick", "MOUSE RightClick", "MOUSE DoubleClick", "MOUSE MiddleClick",
            "MOUSE LeftDown", "MOUSE LeftUp", "MOUSE RightDown", "MOUSE RightUp"
        )) {
            waitUntil("desktop mouse log $expected", 3_000) { logText().contains(expected) }
        }

        // 5. Desktop service restart: connection loss, then automatic reconnect
        // with saved PIN and TOFU trust (no manual re-pairing).
        stopHarness()
        waitUntil("connection loss after desktop shutdown", 10_000) {
            it.status == RemoteStatus.RECONNECTING || it.lastErrorCode == "NETWORK_ERROR"
        }
        assertTrue(startHarness())
        waitUntil("automatic reconnect after desktop restart", 20_000) { it.isConnected }
        sendCommandAndWait(RemoteCommandCatalog.PLAY_TOGGLE, "command after desktop service restart")
        waitUntil("desktop log after restart", 3_000) { logText().contains("KEY play.toggle") }
        controller.disconnect()
    }

    @Test
    fun lanUnavailableDesktopProducesActionableError() {
        controller.connect(RemoteConnectionTarget(lanHost, UNUSED_PORT, tls = false, pin = PIN))
        waitUntil("state condition") { it.status == RemoteStatus.ERROR && it.lastErrorCode != null }
        assertEquals("NETWORK_ERROR", controller.state.value.lastErrorCode)
        assertTrue(controller.state.value.lastError.orEmpty().contains("Could not reach the PC"))
    }

    /** Inspects the credential-free pairing-info payload on a self-signed TLS receiver. */
    private fun fetchRawPairingInfo(url: String): String {
        val trustAll = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ssl = javax.net.ssl.SSLContext.getInstance("TLS")
        ssl.init(null, arrayOf<javax.net.ssl.TrustManager>(trustAll), java.security.SecureRandom())
        val client = okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .build()
        return client.newCall(
            okhttp3.Request.Builder().url(url).header("Origin", RemoteProtocol.ORIGIN).build()
        ).execute().use { response -> response.body?.string().orEmpty() }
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

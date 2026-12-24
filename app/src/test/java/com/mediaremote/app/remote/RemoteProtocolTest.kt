package com.mediaremote.app.remote

import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.data.RemoteHttpClient
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.data.RemoteTlsTrust
import com.mediaremote.app.remote.domain.RemoteAuthRequest
import com.mediaremote.app.remote.domain.RemoteCommand
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteMouse
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteRateLimiter
import com.mediaremote.app.remote.domain.RemoteServerEvent
import com.mediaremote.app.remote.domain.RemoteUserSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pass 1: protocol audit against ANDROID_IMPLEMENTATION.md and remote-protocol.json. */
class RemoteProtocolTest {

    @Test
    fun discoveryProbeAndReplyMatchContractExactly() {
        assertEquals("who is EmbyLauncherRemote?", RemoteProtocol.DISCOVERY_PROBE)
        assertEquals("emby-launcher-remote", RemoteProtocol.SERVICE)
        assertEquals(8765, RemoteProtocol.DEFAULT_PORT)
        assertEquals("http://appassets.local", RemoteProtocol.ORIGIN)
        val reply = """{"service":"emby-launcher-remote","version":"1.0.0","id":"a1b2c3","name":"DESKTOP-PC","port":8765,"protocol":2,"tls":false,"auth":["emby","token","pin"]}"""
        val d = RemoteJson.parseDiscovery(reply, "192.168.1.42")!!
        assertEquals("a1b2c3", d.id)
        assertEquals("DESKTOP-PC", d.name)
        assertEquals("192.168.1.42", d.host)
        assertEquals(8765, d.port)
        assertEquals(2, d.protocol)
        assertFalse(d.tls)
        assertEquals(listOf("emby", "token", "pin"), d.auth)
        assertEquals("ws://192.168.1.42:8765/ws", d.webSocketUrl)
        assertNull(RemoteJson.parseDiscovery("""{"service":"other"}""", "1.2.3.4"))
    }

    @Test
    fun pairingInfoParsesQrAndHttpEnvelope() {
        val payload = """{"ok":true,"pairing":{"protocol":2,"service":"emby-launcher-remote","version":"1.0.0","id":"a1b2c3d4","name":"DESKTOP-PC","address":"192.168.1.42","port":8765,"scheme":"http","url":"http://192.168.1.42:8765","tls":false,"certificateFingerprint":null,"authModes":["emby","token","pin"],"pairing":{"pin":"48291734","pinRegenerable":true,"instructions":"Scan this code"},"lanAddresses":["192.168.1.42"]}}"""
        val info = RemoteJson.parsePairingInfo(payload)!!
        assertEquals(2, info.protocol)
        assertEquals("a1b2c3d4", info.id)
        assertEquals("DESKTOP-PC", info.name)
        assertEquals("192.168.1.42", info.effectiveHost)
        assertEquals(8765, info.effectivePort)
        assertEquals("48291734", info.pairing.pin)
        assertTrue(info.pairing.pinRegenerable)
        assertEquals(listOf("emby", "token", "pin"), info.authModes)
        assertEquals(listOf("192.168.1.42"), info.lanAddresses)
        assertEquals("ws://192.168.1.42:8765/ws", info.webSocketUrl)
        assertNull(RemoteJson.parsePairingInfo("{}"))
        val direct = RemoteJson.parsePairingInfo(JSONObject(payload).getJSONObject("pairing").toString())!!
        assertEquals("48291734", direct.pairing.pin)
    }

    @Test
    fun parsesActualDesktopPascalCaseIndentedQrPayload() {
        // Exact shape produced by RemoteViewModel: JsonSerializer.Serialize(GetPairingInfo(), WriteIndented=true).
        val payload = """
            {
              "Protocol": 2,
              "Service": "emby-launcher-remote",
              "Version": "1.0.0",
              "Id": "7e4aeb749eb44b8586834de42b040f7d",
              "Name": "DESKTOP-HC6OTTK",
              "Address": "192.168.0.110",
              "Port": 8765,
              "Scheme": "http",
              "Url": "http://192.168.0.110:8765",
              "Tls": false,
              "CertificateFingerprint": null,
              "AuthModes": ["emby", "token", "pin"],
              "Pairing": {
                "Pin": "48291734",
                "PinRegenerable": true,
                "Instructions": "Scan this code with the Emby Remote Android app, or enter the address and PIN manually."
              },
              "LanAddresses": ["192.168.0.110"]
            }
        """.trimIndent()
        val info = RemoteJson.parsePairingInfo(payload)!!
        assertEquals("emby-launcher-remote", info.service)
        assertEquals("DESKTOP-HC6OTTK", info.name)
        assertEquals("192.168.0.110", info.effectiveHost)
        assertEquals(8765, info.effectivePort)
        assertEquals("48291734", info.pairing.pin)
        assertEquals("ws://192.168.0.110:8765/ws", info.webSocketUrl)
        assertNull(info.validationError())
        val target = RemoteConnectionTarget.fromPairingInfo(info)
        assertEquals("192.168.0.110", target.host)
        assertEquals(48291734.toString(), target.pin)
        assertFalse(target.tls)
    }

    @Test
    fun pairingInfoDerivesHostPortSchemeAndRejectsIncompleteCodes() {
        val tlsFromUrl = RemoteJson.parsePairingInfo(
            """{"service":"emby-launcher-remote","url":"https://192.168.1.50:9443","pairing":{"pin":"12345678"}}"""
        )!!
        assertEquals("192.168.1.50", tlsFromUrl.effectiveHost)
        assertEquals(9443, tlsFromUrl.effectivePort)
        assertEquals("https", tlsFromUrl.effectiveScheme)
        assertTrue(tlsFromUrl.tls)

        assertNull(RemoteJson.parsePairingInfo("""{"service":"emby-launcher-remote"}"""))
        assertNull(RemoteJson.parsePairingInfo("""{"service":"other","address":"192.168.1.50"}"""))
        assertNull(RemoteJson.parsePairingInfo("not json"))
        val missingPin = RemoteJson.parsePairingInfo(
            """{"service":"emby-launcher-remote","address":"192.168.1.50","port":8765}"""
        )!!
        assertNotNull(missingPin.validationError())
        val publicHost = RemoteJson.parsePairingInfo(
            """{"service":"emby-launcher-remote","address":"8.8.8.8","port":8765,"pairing":{"pin":"12345678"}}"""
        )!!
        assertTrue(publicHost.validationError()!!.contains("local network", ignoreCase = true))
        val badPin = RemoteJson.parsePairingInfo(
            """{"service":"emby-launcher-remote","address":"192.168.1.50","port":8765,"pairing":{"pin":"1234"}}"""
        )!!
        assertTrue(badPin.validationError()!!.contains("8 digits"))
    }

    @Test
    fun tlsPairingInfoAndTargetUseBracketedIpv6() {
        val payload = """{"protocol":2,"service":"emby-launcher-remote","version":"1.0.0","id":"tls1","name":"PC","address":"::1","port":8765,"scheme":"https","url":"https://[::1]:8765","tls":true,"certificateFingerprint":"AA:BB","authModes":["emby","token","pin"],"pairing":{"pin":"12345678","pinRegenerable":true},"lanAddresses":[]}"""
        val info = RemoteJson.parsePairingInfo(payload)!!
        assertEquals("wss://[::1]:8765/ws", info.webSocketUrl)
        val target = RemoteConnectionTarget.fromPairingInfo(info)
        assertTrue(target.tls)
        assertEquals("wss://[::1]:8765/ws", target.webSocketUrl)
        assertEquals("https://[::1]:8765", target.baseUrl)
        assertEquals("12345678", target.pin)
    }

    @Test
    fun commandWhitelistMatchesDesktopExactlyAndRejectsArbitraryInput() {
        assertEquals(28, RemoteCommandCatalog.ALL.size)
        assertEquals(28, RemoteCommandCatalog.ALL.toSet().size)
        assertTrue(RemoteCommandCatalog.isWhitelisted("nav.backAlt"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.toggleAlt"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.skipBackward"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.skipForward"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.rewindArrow"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.fastForwardArrow"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("play.stop"))
        assertTrue(RemoteCommandCatalog.isWhitelisted("volume.muteAlt"))
        assertEquals("play.toggle", RemoteCommandCatalog.canonical("PLAY_PAUSE"))
        assertEquals("chapter.next", RemoteCommandCatalog.canonical("NEXT_CHAPTER"))
        assertEquals("play.audio", RemoteCommandCatalog.canonical("PLAY_AUDIO"))
        assertEquals("play.subtitle", RemoteCommandCatalog.canonical("TOGGLE_SUBTITLES"))
        assertEquals("nav.back", RemoteCommandCatalog.canonical("NAV_BACK"))
        assertNull(RemoteCommandCatalog.canonical("KEYCODE_A"))
        assertNull(RemoteCommandCatalog.canonical("cmd /c calc.exe"))
        assertNull(RemoteCommandCatalog.canonical(""))
        assertNull(RemoteCommandCatalog.canonical(null))
    }

    @Test
    fun outboundMessagesSerializeNullsFalseAndNeverLeakSecrets() {
        val auth = RemoteJson.auth(RemoteAuthRequest(username = "alice", password = "s3cr3t", pin = null, token = null, deviceName = "Pixel 7"))
        val obj = JSONObject(auth)
        assertEquals("auth", obj.getString("type"))
        assertEquals("alice", obj.getString("username"))
        assertEquals("s3cr3t", obj.getString("password"))
        assertFalse(obj.has("pin"))
        assertFalse(obj.has("token"))
        assertFalse(obj.has("serverUrl"))
        assertTrue(RemoteAuthRequest(username = "alice", password = "s3cr3t").toString().contains("REDACTED"))
        assertFalse(RemoteAuthRequest(username = "alice", password = "s3cr3t").toString().contains("s3cr3t"))

        val cmd = JSONObject(RemoteJson.command(RemoteCommand("cmd-1", "play.toggle")))
        assertEquals("command", cmd.getString("type"))
        assertEquals("cmd-1", cmd.getString("id"))
        assertEquals("play.toggle", cmd.getString("command"))

        val move = JSONObject(RemoteJson.mouse(RemoteMouse("mv1", RemoteMouseAction.MOVE, 12, -4, 0)))
        assertEquals("mouse", move.getString("type"))
        assertEquals("move", move.getString("action"))
        assertEquals(12, move.getInt("dx"))
        assertEquals(-4, move.getInt("dy"))
        assertEquals(0, move.getInt("delta"))
        val wheel = JSONObject(RemoteJson.mouse(RemoteMouse("mw1", RemoteMouseAction.WHEEL, 0, 0, -120)))
        assertEquals(-120, wheel.getInt("delta"))
    }

    @Test
    fun inboundServerEventsAreNullSafeForPartialPayloads() {
        val ready = RemoteJson.parseServerEvent("""{"type":"ready","authMode":"pin","commands":{"play.toggle":{"label":"Play / Pause","shortcut":"Space","category":"Playback"}},"playback":{"hasMedia":true,"title":"Movie"},"target":{"detected":true,"title":"Launcher"}}""")
        assertTrue(ready is RemoteServerEvent.Ready)
        ready as RemoteServerEvent.Ready
        assertEquals("pin", ready.ready.authMode)
        assertEquals("Space", ready.ready.commands["play.toggle"]?.shortcut)
        assertEquals("Movie", ready.ready.playback?.title)
        assertTrue(ready.ready.target?.detected == true)
        assertEquals(false, ready.ready.playback?.isMuted)
        assertEquals(100, ready.ready.playback?.volume)

        val minimal = RemoteJson.parseServerEvent("""{"type":"error","code":"AUTH_EXPIRED"}""")
        assertTrue(minimal is RemoteServerEvent.Error)
        assertEquals("AUTH_EXPIRED", (minimal as RemoteServerEvent.Error).error.code)
        val status = RemoteJson.parseServerEvent("""{"type":"status","target":{"detected":false},"playback":{"hasMedia":false}}""")
        assertTrue(status is RemoteServerEvent.Status)
        assertFalse((status as RemoteServerEvent.Status).target!!.detected)
        assertFalse(status.playback!!.hasMedia)
        assertTrue(RemoteJson.parseServerEvent("""not json""") is RemoteServerEvent.Unknown)
        val result = RemoteJson.parseServerEvent("""{"type":"result","id":"c1","ok":false,"command":"play.toggle","code":"NO_BINDING","message":"No key"}""")
        assertTrue(result is RemoteServerEvent.Result)
        assertEquals("NO_BINDING", (result as RemoteServerEvent.Result).result.code)
    }

    @Test
    fun allDocumentedErrorCodesAreHandled() {
        for (code in listOf(
            "AUTH_REQUIRED", "AUTH_FAILED", "AUTH_EXPIRED", "RATE_LIMITED", "BAD_REQUEST",
            "UNKNOWN_COMMAND", "QUEUE_BUSY", "SERVER_SHUTDOWN", "DEVICE_DISCONNECTED"
        )) {
            assertTrue(RemoteErrorMessages.text(code).isNotBlank())
            assertNotEquals("Remote error.", RemoteErrorMessages.text(code))
        }
    }

    @Test
    fun rateLimitersMirrorDesktopBucketsAndRefill() {
        var now = 1_000L
        val limiter = RemoteRateLimiter { now }
        repeat(RemoteProtocol.GENERAL_BUCKET_CAPACITY) { assertTrue(limiter.tryConsumeGeneral()) }
        assertFalse(limiter.tryConsumeGeneral())
        now += 1_000
        repeat(RemoteProtocol.GENERAL_REFILL_PER_SECOND) { assertTrue(limiter.tryConsumeGeneral()) }
        assertFalse(limiter.tryConsumeGeneral())
        repeat(RemoteProtocol.MOUSE_BUCKET_CAPACITY) { assertTrue(limiter.tryConsumeMouse()) }
        assertFalse(limiter.tryConsumeMouse())
        now += 1_000
        repeat(RemoteProtocol.MOUSE_REFILL_PER_SECOND) { assertTrue(limiter.tryConsumeMouse()) }
        assertFalse(limiter.tryConsumeMouse())
    }

    @Test
    fun settingsAndTofuFingerprintHelpers() {
        val defaults = RemoteUserSettings.defaults()
        assertEquals(1.0f, defaults.mouseSpeed)
        assertEquals(RemoteUserSettings.defaults().keyBindings, defaults.keyBindings.normalized())
        val fp = RemoteTlsTrust.normalizeFingerprint("aa:bb:cc")
        assertNull(fp)
        val valid = "AA:BB:CC:" + (0..28).joinToString(":") { "%02X".format(it) }
        assertEquals(valid, RemoteTlsTrust.normalizeFingerprint(valid.lowercase().replace(":", "")))
        assertTrue(RemoteTlsTrust.fingerprintsEqual(valid, valid.lowercase().replace(":", "")))
        assertFalse(RemoteTlsTrust.fingerprintsEqual(valid, valid.replace("AA", "FF")))
        assertEquals("http://192.168.0.10:8765", RemoteHttpClient.normalizeBaseUrl("192.168.0.10"))
        assertEquals("https://[::1]:8765", RemoteHttpClient.normalizeBaseUrl("https://[::1]:8765"))
    }

    @Test
    fun manualAddressParserHandlesHostPortSchemesIpv6AndValidation() {
        val bare = com.mediaremote.app.remote.domain.RemoteAddressParser.parse("192.168.1.42", "8765")
        assertTrue(bare is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        bare as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertEquals("192.168.1.42", bare.address.host)
        assertEquals(8765, bare.address.port)
        assertFalse(bare.address.tls)

        val hostPort = com.mediaremote.app.remote.domain.RemoteAddressParser.parse("192.168.1.42:9000", "8765")
        assertTrue(hostPort is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        hostPort as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertEquals(9000, hostPort.address.port)

        val https = com.mediaremote.app.remote.domain.RemoteAddressParser.parse("https://192.168.1.42:8765/", "8765")
        assertTrue(https is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        https as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertTrue(https.address.tls)
        assertEquals(8765, https.address.port)

        val ws = com.mediaremote.app.remote.domain.RemoteAddressParser.parse("WS://192.168.1.42:8766", "")
        assertTrue(ws is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        ws as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertFalse(ws.address.tls)
        assertEquals(8766, ws.address.port)

        val ipv6 = com.mediaremote.app.remote.domain.RemoteAddressParser.parse("[fd00::1]:8765", "")
        assertTrue(ipv6 is com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid)
        ipv6 as com.mediaremote.app.remote.domain.RemoteAddressParseResult.Valid
        assertEquals("fd00::1", ipv6.address.host)
        assertEquals(8765, ipv6.address.port)

        assertTrue(com.mediaremote.app.remote.domain.RemoteAddressParser.parse("8.8.8.8", "8765") is
            com.mediaremote.app.remote.domain.RemoteAddressParseResult.Invalid)
        assertTrue(com.mediaremote.app.remote.domain.RemoteAddressParser.parse("192.168.1.42/path", "8765") is
            com.mediaremote.app.remote.domain.RemoteAddressParseResult.Invalid)
        assertTrue(com.mediaremote.app.remote.domain.RemoteAddressParser.parse("192.168.1.42", "99999") is
            com.mediaremote.app.remote.domain.RemoteAddressParseResult.Invalid)
        assertNull(com.mediaremote.app.remote.domain.RemoteAddressParser.validatePin("48291734"))
        assertNotNull(com.mediaremote.app.remote.domain.RemoteAddressParser.validatePin("1234"))
        assertNotNull(com.mediaremote.app.remote.domain.RemoteAddressParser.validatePin("1234567x"))
    }

    @Test
    fun zxingLuminanceDecoderReadsQrAndRotationFallback() {
        val payload = """{"Service":"emby-launcher-remote","Address":"192.168.1.42","Port":8765,"Pairing":{"Pin":"48291734"}}"""
        val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
            payload,
            com.google.zxing.BarcodeFormat.QR_CODE,
            360,
            360
        )
        val luminance = ByteArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                luminance[y * matrix.width + x] = if (matrix[x, y]) 0 else 0xFF.toByte()
            }
        }
        val decoded = com.mediaremote.app.remote.data.RemoteQrDecoder.decodeLuminance(
            luminance,
            matrix.width,
            matrix.height
        )
        assertEquals(payload, decoded)

        val rotated = com.mediaremote.app.remote.data.RemoteQrDecoder.rotateClockwise90(
            luminance,
            matrix.width,
            matrix.height
        )
        val decodedRotated = com.mediaremote.app.remote.data.RemoteQrDecoder.decodeLuminance(
            rotated.data,
            rotated.width,
            rotated.height,
            rotationDegrees = 90
        )
        assertEquals(payload, decodedRotated)

        val width = 4
        val height = 3
        val rowStride = 6
        val bytes = ByteArray(rowStride * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                bytes[y * rowStride + x] = (y * width + x).toByte()
            }
        }
        val plane = java.nio.ByteBuffer.wrap(bytes)
        val extracted = com.mediaremote.app.remote.data.RemoteQrDecoder.luminanceFromYPlane(
            plane,
            width,
            height,
            rowStride,
            pixelStride = 1
        )!!
        assertEquals(width * height, extracted.size)
        assertEquals(0, extracted[0].toInt())
        assertEquals(11, extracted[width * height - 1].toInt())
    }

    @Test
    fun receiverHostValidationRejectsUserinfoPathsAndPublicHosts() {
        assertNull(RemoteHttpClient.normalizeBaseUrl("evil.com@127.0.0.1:8765"))
        assertNull(RemoteHttpClient.normalizeBaseUrl("attacker.com:9000/x"))
        assertNull(RemoteHttpClient.normalizeBaseUrl("192.168.0.10:8765?pin=1234"))
        assertNull(RemoteHttpClient.normalizeBaseUrl("192.168.0.10:8765#frag"))
        assertEquals("", RemotePairingInfo.sanitizeHost("evil.com@127.0.0.1"))
        assertEquals("", RemotePairingInfo.sanitizeHost("attacker.com:9000/x"))
        assertEquals("127.0.0.1", RemotePairingInfo.sanitizeHost("[127.0.0.1]"))
        assertEquals("::1", RemotePairingInfo.sanitizeHost("::1"))
        assertTrue(RemotePairingInfo.isLocalNetworkHost("127.0.0.1"))
        assertTrue(RemotePairingInfo.isLocalNetworkHost("192.168.1.42"))
        assertTrue(RemotePairingInfo.isLocalNetworkHost("10.0.0.5"))
        assertTrue(RemotePairingInfo.isLocalNetworkHost("172.16.0.2"))
        assertTrue(RemotePairingInfo.isLocalNetworkHost("fd00::1"))
        assertFalse(RemotePairingInfo.isLocalNetworkHost("8.8.8.8"))
        assertFalse(RemotePairingInfo.isLocalNetworkHost("169.254.169.254"))
        assertFalse(RemotePairingInfo.isLocalNetworkHost("evil.com@127.0.0.1"))
    }
}

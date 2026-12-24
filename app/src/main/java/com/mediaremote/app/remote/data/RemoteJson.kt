package com.mediaremote.app.remote.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mediaremote.app.remote.domain.RemoteAuthRequest
import com.mediaremote.app.remote.domain.RemoteCommand
import com.mediaremote.app.remote.domain.RemoteCommandInfo
import com.mediaremote.app.remote.domain.RemoteCommandResult
import com.mediaremote.app.remote.domain.RemoteDiscovery
import com.mediaremote.app.remote.domain.RemoteEmbySession
import com.mediaremote.app.remote.domain.RemoteError
import com.mediaremote.app.remote.domain.RemoteHello
import com.mediaremote.app.remote.domain.RemoteLauncher
import com.mediaremote.app.remote.domain.RemoteMouse
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemotePairing
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.remote.domain.RemotePlayback
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.domain.RemoteReady
import com.mediaremote.app.remote.domain.RemoteServerEvent
import com.mediaremote.app.remote.domain.RemoteServerInfo
import com.mediaremote.app.remote.domain.RemoteTarget
import com.mediaremote.app.remote.domain.RemoteUser

/**
 * Gson serialization boundary for the remote protocol.
 *
 * All inbound DTO fields are nullable so missing or JSON-null members never
 * break Kotlin null safety. Outbound serialization uses serializeNulls=false,
 * matching the wire contract where optional fields are genuinely omitted.
 */
object RemoteJson {
    /** Outbound Gson with serializeNulls = false so optional fields are omitted. */
    val wire: Gson = GsonBuilder().create()

    // ------------------------------------------------------------ outbound

    fun auth(request: RemoteAuthRequest): String = wire.toJson(
        mapOf(
            "type" to "auth",
            "username" to request.username,
            "password" to request.password,
            "serverUrl" to request.serverUrl,
            "client" to request.client,
            "deviceName" to request.deviceName,
            "pin" to request.pin,
            "token" to request.token
        ).filterValues { it != null }
    )

    fun command(command: RemoteCommand): String =
        wire.toJson(mapOf("type" to "command", "id" to command.id, "command" to command.command))

    fun mouse(mouse: RemoteMouse): String = buildMap<String, Any> {
        put("type", "mouse")
        put("id", mouse.id)
        put("action", mouse.action.wire)
        if (mouse.action == RemoteMouseAction.MOVE || mouse.action == RemoteMouseAction.WHEEL) {
            put("dx", mouse.dx)
            put("dy", mouse.dy)
            put("delta", mouse.delta)
        }
    }.let { wire.toJson(it) }

    fun simple(type: String): String = wire.toJson(mapOf("type" to type))

    fun logout(token: String?): String =
        if (token.isNullOrBlank()) simple("logout") else wire.toJson(mapOf("type" to "logout", "token" to token))

    fun requestWithId(type: String, id: String, extra: Map<String, Any?> = emptyMap()): String =
        (mapOf<String, Any?>("type" to type, "id" to id) + extra)
            .filterValues { it != null }
            .let { wire.toJson(it) }

    // ------------------------------------------------------------ inbound

    fun parseDiscovery(json: String, sourceHost: String): RemoteDiscovery? {
        val obj = asObject(json) ?: return null
        if (text(obj, "service") != RemoteProtocol.SERVICE) return null
        val port = int(obj, "port", RemoteProtocol.DEFAULT_PORT).takeIf { it in 1..65535 }
            ?: RemoteProtocol.DEFAULT_PORT
        val id = text(obj, "id").ifBlank { "$sourceHost:$port" }
        return RemoteDiscovery(
            id = id,
            name = text(obj, "name").ifBlank { sourceHost },
            host = sourceHost,
            port = port,
            version = text(obj, "version"),
            protocol = int(obj, "protocol", RemoteProtocol.PROTOCOL_VERSION),
            tls = bool(obj, "tls"),
            auth = stringList(obj, "auth")
        )
    }

    /**
     * Parses either the direct pairing-info object (the QR payload) or the
     * /api/pairing-info envelope `{"ok":true,"pairing":{...}}`.
     *
     * .NET serializes `RemotePairingInfo` with PascalCase names while the docs
     * use camelCase, so all lookups are case-insensitive. Missing service or
     * address information is rejected instead of being treated as a valid code.
     */
    fun parsePairingInfo(json: String): RemotePairingInfo? {
        val root = asObject(json) ?: return null
        // /api/pairing-info wraps the structured payload as {"ok":true,"pairing":{...}},
        // while the QR code contains the structured payload directly.
        val rootService = nullableText(root, "service")?.trim().orEmpty()
        val rootPairingObj = nullableObject(root, "pairing")
        val obj = if (rootService.isEmpty() && rootPairingObj != null) rootPairingObj else root
        val service = text(obj, "service").trim()
        if (service.isNotEmpty() && service != RemoteProtocol.SERVICE) return null
        if (service.isEmpty() && field(obj, "address") == null && field(obj, "url") == null) return null

        val rawUrl = text(obj, "url").trim()
        val urlParts = RemotePairingInfo.parseUrlAuthority(rawUrl)
        val rawScheme = text(obj, "scheme").trim().lowercase()
        val urlScheme = urlParts?.scheme?.lowercase()
        val addressText = text(obj, "address").trim()
            .ifBlank { urlParts?.host.orEmpty() }
            .ifBlank { stringList(obj, "lanAddresses").firstOrNull().orEmpty() }
        val resolvedHost = RemotePairingInfo.sanitizeHost(addressText)
        if (resolvedHost.isBlank()) return null

        val rawPort = int(obj, "port", 0)
        if (field(obj, "port") != null && rawPort !in 1..65535) return null
        val explicitPort = rawPort.takeIf { it in 1..65535 }
        val port = explicitPort ?: urlParts?.port ?: RemoteProtocol.DEFAULT_PORT
        val tls = bool(obj, "tls") ||
            rawScheme == "https" || rawScheme == "wss" ||
            urlScheme == "https" || urlScheme == "wss"
        val scheme = when {
            rawScheme == "https" || rawScheme == "wss" -> "https"
            rawScheme == "http" || rawScheme == "ws" -> "http"
            tls -> "https"
            else -> "http"
        }
        val pairingObj = nullableObject(obj, "pairing")
        val pairing = RemotePairing(
            pin = text(pairingObj, "pin").trim(),
            pinRegenerable = bool(pairingObj, "pinRegenerable", default = true),
            instructions = text(pairingObj, "instructions")
        )
        val fingerprint = nullableText(obj, "certificateFingerprint")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        return RemotePairingInfo(
            protocol = int(obj, "protocol", RemoteProtocol.PROTOCOL_VERSION),
            service = service.ifBlank { RemoteProtocol.SERVICE },
            version = text(obj, "version"),
            id = text(obj, "id"),
            name = text(obj, "name"),
            address = resolvedHost,
            port = port,
            scheme = scheme,
            url = rawUrl.ifBlank { "$scheme://${RemoteProtocol.formatHost(resolvedHost)}:$port" },
            tls = tls,
            certificateFingerprint = fingerprint,
            authModes = (stringList(obj, "authModes").ifEmpty { stringList(obj, "auth") })
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct(),
            pairing = pairing,
            lanAddresses = stringList(obj, "lanAddresses")
        )
    }

    fun parseServerEvent(json: String): RemoteServerEvent {
        val obj = asObject(json) ?: return RemoteServerEvent.Unknown("")
        return when (text(obj, "type")) {
            "hello" -> RemoteServerEvent.Hello(
                RemoteHello(
                    service = text(obj, "service"),
                    version = text(obj, "version"),
                    pinRequired = bool(obj, "pinRequired"),
                    tls = bool(obj, "tls"),
                    authModes = stringList(obj, "authModes"),
                    launcher = launcher(obj)
                )
            )
            "ready" -> RemoteServerEvent.Ready(
                RemoteReady(
                    authMode = text(obj, "authMode"),
                    token = nullableText(obj, "token"),
                    expiresAt = nullableText(obj, "expiresAt"),
                    user = nullableObject(obj, "user")?.let { u ->
                        RemoteUser(nullableText(u, "id"), nullableText(u, "name"))
                    },
                    server = nullableObject(obj, "server")?.let { s -> RemoteServerInfo(nullableText(s, "id")) },
                    emby = nullableObject(obj, "emby")?.let { e ->
                        RemoteEmbySession(
                            serverUrl = nullableText(e, "serverUrl"),
                            accessToken = nullableText(e, "accessToken"),
                            userId = nullableText(e, "userId"),
                            serverId = nullableText(e, "serverId"),
                            userName = nullableText(e, "userName")
                        )
                    },
                    commands = commandCatalog(nullableObject(obj, "commands")),
                    target = nullableObject(obj, "target")?.let(::target),
                    playback = nullableObject(obj, "playback")?.let(::playback),
                    launcher = launcher(obj),
                    service = text(obj, "service"),
                    id = text(obj, "id"),
                    version = text(obj, "version")
                )
            )
            "status" -> RemoteServerEvent.Status(
                target = nullableObject(obj, "target")?.let(::target),
                playback = nullableObject(obj, "playback")?.let(::playback),
                launcher = launcher(obj)
            )
            "bindings", "commands" -> RemoteServerEvent.Bindings(
                commandCatalog(nullableObject(obj, "commands"))
            )
            "result" -> RemoteServerEvent.Result(
                RemoteCommandResult(
                    id = text(obj, "id"),
                    ok = bool(obj, "ok"),
                    command = text(obj, "command"),
                    label = text(obj, "label"),
                    shortcut = text(obj, "shortcut"),
                    target = nullableObject(obj, "target")?.let(::target),
                    playback = nullableObject(obj, "playback")?.let(::playback),
                    code = nullableText(obj, "code"),
                    message = nullableText(obj, "message")
                )
            )
            "mouseResult" -> RemoteServerEvent.MouseResult(
                id = text(obj, "id"),
                ok = bool(obj, "ok"),
                action = text(obj, "action"),
                code = nullableText(obj, "code"),
                message = nullableText(obj, "message")
            )
            "pong" -> RemoteServerEvent.Pong(long(obj, "time"))
            "error" -> RemoteServerEvent.Error(
                RemoteError(code = text(obj, "code").ifBlank { "ERROR" }, message = text(obj, "message"))
            )
            "playerSettings" -> RemoteServerEvent.PlayerSettings(
                id = text(obj, "id"),
                ok = bool(obj, "ok"),
                message = nullableText(obj, "message")
            )
            "playItemResult" -> RemoteServerEvent.PlayItemResult(
                id = text(obj, "id"),
                ok = bool(obj, "ok"),
                code = nullableText(obj, "code"),
                message = nullableText(obj, "message")
            )
            else -> RemoteServerEvent.Unknown(text(obj, "type"))
        }
    }

    fun parseHttpError(json: String): RemoteError? {
        val obj = asObject(json) ?: return null
        val code = nullableText(obj, "code") ?: return null
        return RemoteError(code, text(obj, "message"))
    }

    // ------------------------------------------------------------ helpers

    private fun asObject(json: String): JsonObject? = try {
        val element = JsonParser.parseString(json)
        if (element.isJsonObject) element.asJsonObject else null
    } catch (_: Exception) {
        null
    }

    /** Case-insensitive lookup: .NET DTOs serialize PascalCase while the docs use camelCase. */
    private fun field(obj: JsonObject?, key: String): com.google.gson.JsonElement? {
        if (obj == null) return null
        obj.get(key)?.let { return it }
        val lower = key.lowercase()
        for ((name, value) in obj.entrySet()) {
            if (name.lowercase() == lower) return value
        }
        return null
    }

    private fun nullableObject(obj: JsonObject, key: String): JsonObject? =
        field(obj, key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun text(obj: JsonObject?, key: String, default: String = ""): String =
        nullableText(obj, key) ?: default

    private fun nullableText(obj: JsonObject?, key: String): String? {
        val el = field(obj, key) ?: return null
        return if (el.isJsonPrimitive && !el.isJsonNull) el.asString else null
    }

    private fun bool(obj: JsonObject?, key: String, default: Boolean = false): Boolean {
        val el = field(obj, key) ?: return default
        return if (el.isJsonPrimitive && !el.isJsonNull) runCatching { el.asBoolean }.getOrDefault(default)
        else default
    }

    private fun int(obj: JsonObject?, key: String, default: Int = 0): Int {
        val el = field(obj, key) ?: return default
        return if (el.isJsonPrimitive && !el.isJsonNull) runCatching { el.asInt }.getOrDefault(default)
        else default
    }

    private fun long(obj: JsonObject?, key: String, default: Long = 0L): Long {
        val el = field(obj, key) ?: return default
        return if (el.isJsonPrimitive && !el.isJsonNull) runCatching { el.asLong }.getOrDefault(default)
        else default
    }

    private fun double(obj: JsonObject?, key: String, default: Double = 0.0): Double {
        val el = field(obj, key) ?: return default
        return if (el.isJsonPrimitive && !el.isJsonNull) runCatching { el.asDouble }.getOrDefault(default)
        else default
    }

    private fun stringList(obj: JsonObject?, key: String): List<String> {
        val array = field(obj, key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return array.mapNotNull { if (it.isJsonPrimitive && !it.isJsonNull) it.asString else null }
    }

    private fun launcher(obj: JsonObject): RemoteLauncher? =
        nullableObject(obj, "launcher")?.let {
            RemoteLauncher(nullableText(it, "name"), nullableText(it, "version"))
        }

    private fun target(obj: JsonObject): RemoteTarget = RemoteTarget(
        detected = bool(obj, "detected"),
        title = text(obj, "title"),
        process = text(obj, "process"),
        minimized = bool(obj, "minimized"),
        focused = bool(obj, "focused")
    )

    private fun playback(obj: JsonObject): RemotePlayback = RemotePlayback(
        hasMedia = bool(obj, "hasMedia"),
        isPlaying = bool(obj, "isPlaying"),
        isPaused = bool(obj, "isPaused"),
        isAudio = bool(obj, "isAudio"),
        canSeek = bool(obj, "canSeek", default = true),
        positionTicks = long(obj, "positionTicks"),
        durationTicks = long(obj, "durationTicks"),
        positionSeconds = double(obj, "positionSeconds"),
        durationSeconds = double(obj, "durationSeconds"),
        volume = int(obj, "volume", 100),
        isMuted = bool(obj, "isMuted"),
        itemId = nullableText(obj, "itemId"),
        title = text(obj, "title"),
        subtitle = text(obj, "subtitle"),
        mediaType = nullableText(obj, "mediaType"),
        playbackState = text(obj, "playbackState", "idle"),
        chapterTitle = text(obj, "chapterTitle")
    )

    private fun commandCatalog(obj: JsonObject?): Map<String, RemoteCommandInfo> {
        if (obj == null) return emptyMap()
        return obj.entrySet().associate { (key, value) ->
            val info = value.takeIf { it.isJsonObject }?.asJsonObject
            key to RemoteCommandInfo(
                label = text(info, "label"),
                shortcut = text(info, "shortcut"),
                category = text(info, "category")
            )
        }
    }
}

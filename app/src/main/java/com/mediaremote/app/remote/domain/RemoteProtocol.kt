package com.mediaremote.app.remote.domain

/**
 * Pure Kotlin protocol contract for the EMBY External Launcher Android remote
 * controller. Mirrors ANDROID_IMPLEMENTATION.md and remote-protocol.json.
 *
 * The Windows desktop is strictly the receiver; Android only discovers, pairs,
 * authenticates and sends whitelisted logical commands or mouse actions.
 */
object RemoteProtocol {
    const val SERVICE = "emby-launcher-remote"
    const val DEFAULT_PORT = 8765
    const val DISCOVERY_PROBE = "who is EmbyLauncherRemote?"
    const val ORIGIN = "http://appassets.local"
    const val CLIENT = "android-native"
    const val PROTOCOL_VERSION = 2

    /** Server-enforced token buckets, mirrored locally to avoid needless rejections. */
    const val GENERAL_BUCKET_CAPACITY = 45
    const val GENERAL_REFILL_PER_SECOND = 30
    const val MOUSE_BUCKET_CAPACITY = 240
    const val MOUSE_REFILL_PER_SECOND = 180

    const val WS_CONNECT_TIMEOUT_MS = 8_000L
    const val WS_AUTH_TIMEOUT_MS = 6_000L
    const val RECONNECT_BASE_MS = 750L
    const val RECONNECT_MAX_MS = 8_000L
    const val PING_INTERVAL_MS = 15_000L
    const val RESPONSE_TIMEOUT_MS = 5_000L
    const val TOFU_REQUIRED = "TOFU_REQUIRED"

    /** Brackets bare IPv6 literals so they are valid in http/ws URLs. */
    fun formatHost(host: String): String {
        val trimmed = host.trim().trim('[', ']')
        return if (trimmed.contains(':') && !trimmed.startsWith('[')) "[$trimmed]" else trimmed
    }
}

/** Canonical command IDs from the receiver whitelist (RemoteCommands.cs). */
object RemoteCommandCatalog {
    const val NAV_BACK = "nav.back"
    const val NAV_BACK_ALT = "nav.backAlt"
    const val NAV_FORWARD = "nav.forward"
    const val NAV_HOME = "nav.home"
    const val NAV_SCROLL_UP = "nav.scrollUp"
    const val NAV_SCROLL_DOWN = "nav.scrollDown"
    const val NAV_END = "nav.end"

    const val PLAY_TOGGLE = "play.toggle"
    const val PLAY_TOGGLE_ALT = "play.toggleAlt"
    const val PLAY_SELECTED = "play.selected"
    const val PLAY_STOP = "play.stop"
    const val PLAY_PREVIOUS = "play.previous"
    const val PLAY_NEXT = "play.next"
    const val PLAY_REWIND = "play.rewind"
    const val PLAY_FAST_FORWARD = "play.fastForward"
    const val PLAY_SKIP_BACKWARD = "play.skipBackward"
    const val PLAY_SKIP_FORWARD = "play.skipForward"
    const val PLAY_REWIND_ARROW = "play.rewindArrow"
    const val PLAY_FAST_FORWARD_ARROW = "play.fastForwardArrow"

    const val CHAPTER_PREVIOUS = "chapter.previous"
    const val CHAPTER_NEXT = "chapter.next"

    const val VOLUME_UP = "volume.up"
    const val VOLUME_DOWN = "volume.down"
    const val VOLUME_MUTE = "volume.mute"
    const val VOLUME_MUTE_ALT = "volume.muteAlt"
    const val PLAY_AUDIO = "play.audio"
    const val PLAY_SUBTITLE = "play.subtitle"
    const val PLAY_FULLSCREEN = "play.fullscreen"

    val ALL: List<String> = listOf(
        NAV_BACK, NAV_BACK_ALT, NAV_FORWARD, NAV_HOME, NAV_SCROLL_UP, NAV_SCROLL_DOWN, NAV_END,
        PLAY_TOGGLE, PLAY_TOGGLE_ALT, PLAY_SELECTED, PLAY_STOP, PLAY_PREVIOUS, PLAY_NEXT,
        PLAY_REWIND, PLAY_FAST_FORWARD, PLAY_SKIP_BACKWARD, PLAY_SKIP_FORWARD,
        PLAY_REWIND_ARROW, PLAY_FAST_FORWARD_ARROW,
        CHAPTER_PREVIOUS, CHAPTER_NEXT,
        VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE, VOLUME_MUTE_ALT,
        PLAY_AUDIO, PLAY_SUBTITLE, PLAY_FULLSCREEN
    )

    /** UI grouping metadata only. Labels and shortcuts always come from the receiver catalog. */
    val GROUPS: List<CommandGroup> = listOf(
        CommandGroup("Navigation", listOf(NAV_BACK, NAV_HOME, NAV_FORWARD, NAV_BACK_ALT, NAV_SCROLL_UP, NAV_SCROLL_DOWN, NAV_END)),
        CommandGroup("Playback", listOf(PLAY_TOGGLE, PLAY_PREVIOUS, PLAY_NEXT, PLAY_STOP, PLAY_REWIND, PLAY_FAST_FORWARD,
            PLAY_SKIP_BACKWARD, PLAY_SKIP_FORWARD, PLAY_REWIND_ARROW, PLAY_FAST_FORWARD_ARROW, PLAY_TOGGLE_ALT, PLAY_SELECTED)),
        CommandGroup("Chapters", listOf(CHAPTER_PREVIOUS, CHAPTER_NEXT)),
        CommandGroup("Audio", listOf(VOLUME_DOWN, VOLUME_MUTE, VOLUME_UP, VOLUME_MUTE_ALT, PLAY_AUDIO, PLAY_SUBTITLE)),
        CommandGroup("Display", listOf(PLAY_FULLSCREEN))
    )

    /** Uppercase alias resolution matching the desktop receiver (e.g. PLAY_PAUSE -> play.toggle). */
    private val ALIASES: Map<String, String> = buildMap {
        for (id in ALL) {
            put(id, id)
            put(id.replace('.', '_').uppercase(), id)
        }
        put("NEXT_CHAPTER", CHAPTER_NEXT)
        put("PREVIOUS_CHAPTER", CHAPTER_PREVIOUS)
        put("PLAY_PAUSE", PLAY_TOGGLE)
        put("PLAY_TOGGLE", PLAY_TOGGLE)
        put("NEXT_AUDIO_TRACK", PLAY_AUDIO)
        put("TOGGLE_SUBTITLES", PLAY_SUBTITLE)
        put("CYCLE_SUBTITLES", PLAY_SUBTITLE)
        put("FULLSCREEN", PLAY_FULLSCREEN)
    }

    fun canonical(raw: String?): String? = raw?.trim()?.let { ALIASES[it] }

    fun isWhitelisted(raw: String?): Boolean = canonical(raw) != null

    fun labelFor(id: String): String = DEFAULT_LABELS[id] ?: id

    private val DEFAULT_LABELS = mapOf(
        NAV_BACK to "Back", NAV_BACK_ALT to "Back (alternate)", NAV_FORWARD to "Forward",
        NAV_HOME to "Home", NAV_SCROLL_UP to "Page up", NAV_SCROLL_DOWN to "Page down", NAV_END to "End",
        PLAY_TOGGLE to "Play / Pause", PLAY_TOGGLE_ALT to "Play / Pause (alternate)",
        PLAY_SELECTED to "Play selected", PLAY_STOP to "Stop", PLAY_PREVIOUS to "Previous", PLAY_NEXT to "Next",
        PLAY_REWIND to "Rewind", PLAY_FAST_FORWARD to "Fast forward", PLAY_SKIP_BACKWARD to "Skip backward",
        PLAY_SKIP_FORWARD to "Skip forward", PLAY_REWIND_ARROW to "Rewind (arrow)",
        PLAY_FAST_FORWARD_ARROW to "Fast forward (arrow)", CHAPTER_PREVIOUS to "Previous chapter",
        CHAPTER_NEXT to "Next chapter", VOLUME_UP to "Volume up", VOLUME_DOWN to "Volume down",
        VOLUME_MUTE to "Mute", VOLUME_MUTE_ALT to "Mute (alternate)", PLAY_AUDIO to "Next audio track",
        PLAY_SUBTITLE to "Subtitles", PLAY_FULLSCREEN to "Fullscreen"
    )
}

data class CommandGroup(val title: String, val commandIds: List<String>)

/** All canonical mouse/trackpad actions accepted by the receiver. */
enum class RemoteMouseAction(val wire: String) {
    MOVE("move"),
    LEFT_CLICK("leftClick"),
    RIGHT_CLICK("rightClick"),
    DOUBLE_CLICK("doubleClick"),
    MIDDLE_CLICK("middleClick"),
    LEFT_DOWN("leftDown"),
    LEFT_UP("leftUp"),
    RIGHT_DOWN("rightDown"),
    RIGHT_UP("rightUp"),
    WHEEL("wheel");

    companion object {
        fun fromWire(value: String?): RemoteMouseAction? = entries.firstOrNull { it.wire == value }
    }
}

enum class RemoteAuthMethod(val wire: String) { PIN("pin"), EMBY("emby"), TOKEN("token") }

data class RemoteCommandInfo(
    val label: String = "",
    val shortcut: String = "",
    val category: String = ""
)

data class RemoteDiscovery(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val version: String = "",
    val protocol: Int = RemoteProtocol.PROTOCOL_VERSION,
    val tls: Boolean = false,
    val auth: List<String> = emptyList()
) {
    val baseUrl: String get() = "${if (tls) "https" else "http"}://$host:$port"
    val webSocketUrl: String get() = "${if (tls) "wss" else "ws"}://$host:$port/ws"
    val connectionKey: String get() = "$host|$port"
}

data class RemotePairing(
    val pin: String = "",
    val pinRegenerable: Boolean = true,
    val instructions: String = ""
)

data class RemotePairingInfo(
    val protocol: Int = RemoteProtocol.PROTOCOL_VERSION,
    val service: String = RemoteProtocol.SERVICE,
    val version: String = "",
    val id: String = "",
    val name: String = "",
    val address: String = "",
    val port: Int = RemoteProtocol.DEFAULT_PORT,
    val scheme: String = "http",
    val url: String = "",
    val tls: Boolean = false,
    val certificateFingerprint: String? = null,
    val authModes: List<String> = emptyList(),
    val pairing: RemotePairing = RemotePairing(),
    val lanAddresses: List<String> = emptyList()
) {
    val effectiveHost: String
        get() {
            val explicit = sanitizeHost(address)
            if (explicit.isNotBlank()) return explicit
            return parseUrlAuthority(url)?.host?.let(::sanitizeHost).orEmpty()
        }
    val effectivePort: Int
        get() {
            port.takeIf { it in 1..65535 }?.let { return it }
            return parseUrlAuthority(url)?.port?.takeIf { it in 1..65535 } ?: RemoteProtocol.DEFAULT_PORT
        }
    val effectiveScheme: String
        get() {
            if (tls) return "https"
            val schemeValue = scheme.trim().lowercase()
            if (schemeValue == "https" || schemeValue == "wss") return "https"
            if (schemeValue == "http" || schemeValue == "ws") return "http"
            val urlScheme = parseUrlAuthority(url)?.scheme?.lowercase()
            return if (urlScheme == "https" || urlScheme == "wss") "https" else "http"
        }
    val baseUrl: String get() = "$effectiveScheme://${RemoteProtocol.formatHost(effectiveHost)}:$effectivePort"
    val webSocketUrl: String get() = "${if (effectiveScheme == "https") "wss" else "ws"}://${RemoteProtocol.formatHost(effectiveHost)}:$effectivePort/ws"
    val connectionKey: String get() = "$effectiveHost|$effectivePort"

    fun validationError(requirePin: Boolean = true): String? {
        if (service.trim().isNotEmpty() && service.trim() != RemoteProtocol.SERVICE) {
            return "This QR code is not an EMBY External Launcher receiver pairing code."
        }
        if (service.trim().isEmpty()) {
            return "This QR code is not an EMBY External Launcher receiver pairing code."
        }
        val host = effectiveHost
        if (host.isBlank() || sanitizeHost(host).isBlank()) {
            return "The pairing code does not include a valid receiver address."
        }
        if (!isLocalNetworkHost(host)) {
            return "The receiver address is not on the local network."
        }
        if (effectivePort !in 1..65535) {
            return "The pairing code has an invalid receiver port."
        }
        val resolvedScheme = effectiveScheme
        if (resolvedScheme != "http" && resolvedScheme != "https") {
            return "The pairing code uses an unsupported connection scheme."
        }
        if (requirePin) {
            val cleanPin = pairing.pin.trim()
            if (cleanPin.isEmpty()) return "The pairing code does not include a pairing PIN."
            if (!cleanPin.matches(Regex("^\\d{8}$"))) {
                return "The pairing PIN in the code must be exactly 8 digits."
            }
        }
        return null
    }

    data class UrlAuthority(val scheme: String, val host: String, val port: Int?)

    companion object {
        /** Accepts only bare IPv4/IPv6 literals or RFC hostnames; rejects userinfo/path/query. */
        fun sanitizeHost(input: String): String {
            val host = input.trim().trim('[', ']')
            if (host.isBlank() || host.any { it.isWhitespace() || it in "\\@/?#," }) return ""
            val ipv6 = host.count { it == ':' } >= 2 && host.all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.'
            }
            val hostname = ':' !in host && host.all {
                it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' || it == '_'
            }
            return if (ipv6 || hostname) host else ""
        }

        /** Best-effort parser for pairing `url` values (http/https/ws/wss, IPv4/IPv6/host). */
        fun parseUrlAuthority(rawUrl: String?): UrlAuthority? {
            val text = rawUrl?.trim().orEmpty()
            if (text.isEmpty()) return null
            val scheme = text.substringBefore("://", "").lowercase()
            if (scheme.isEmpty() || scheme !in setOf("http", "https", "ws", "wss")) return null
            val after = text.substringAfter("://")
            val authority = after.substringBefore('/').substringBefore('?').substringBefore('#')
            if (authority.isBlank() || authority.contains('@')) return null
            val host: String
            val port: Int?
            if (authority.startsWith("[")) {
                if (!authority.contains("]")) return null
                host = authority.substringBefore(']').removePrefix("[")
                val tail = authority.substringAfter(']')
                port = if (tail.startsWith(":")) tail.removePrefix(":").toIntOrNull() else null
                if (tail.isNotEmpty() && !tail.startsWith(":")) return null
            } else {
                val firstColon = authority.indexOf(':')
                val colonCount = authority.count { it == ':' }
                if (colonCount > 1) {
                    // Bare IPv6 without brackets, no port.
                    host = authority
                    port = null
                } else if (firstColon > 0) {
                    host = authority.substring(0, firstColon)
                    port = authority.substring(firstColon + 1).toIntOrNull()
                    if (port == null) return null
                } else {
                    host = authority
                    port = null
                }
            }
            val cleanHost = sanitizeHost(host)
            if (cleanHost.isBlank()) return null
            if (port != null && port !in 1..65535) return null
            return UrlAuthority(scheme, cleanHost, port)
        }

        /** True for loopback, RFC1918 and IPv6 ULA/link-local receiver addresses. */
        fun isLocalNetworkHost(input: String): Boolean {
            val host = sanitizeHost(input)
            if (host.isEmpty()) return false
            if (host.equals("localhost", true) || host == "::1") return true
            if (":" in host) {
                val lower = host.lowercase()
                return lower.startsWith("fc") || lower.startsWith("fd") || lower.startsWith("fe80:")
            }
            val parts = host.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            return parts[0] == 127 || parts[0] == 10 ||
                (parts[0] == 172 && parts[1] in 16..31) ||
                (parts[0] == 192 && parts[1] == 168)
        }
    }
}

/** Wire request for both HTTP /api/auth and WS auth (never logged or persisted). */
data class RemoteAuthRequest(
    val username: String? = null,
    val password: String? = null,
    val serverUrl: String? = null,
    val client: String? = RemoteProtocol.CLIENT,
    val deviceName: String? = null,
    val pin: String? = null,
    val token: String? = null
) {
    override fun toString(): String = "RemoteAuthRequest(mode=${when {
        token != null -> "token"
        pin != null -> "pin"
        else -> "emby"
    }}, username=$username, secrets=REDACTED)"

    private companion object { const val REDACTED = "***" }
}

data class RemoteUser(val id: String? = null, val name: String? = null)
data class RemoteServerInfo(val id: String? = null)
data class RemoteEmbySession(
    val serverUrl: String? = null,
    val accessToken: String? = null,
    val userId: String? = null,
    val serverId: String? = null,
    val userName: String? = null
) {
    override fun toString(): String =
        "RemoteEmbySession(serverUrl=$serverUrl, userId=$userId, serverId=$serverId, accessToken=REDACTED)"
}

data class RemoteLauncher(val name: String? = null, val version: String? = null)

data class RemotePlayback(
    val hasMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isAudio: Boolean = false,
    val canSeek: Boolean = false,
    val positionTicks: Long = 0L,
    val durationTicks: Long = 0L,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val volume: Int = 100,
    val isMuted: Boolean = false,
    val itemId: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val mediaType: String? = null,
    val playbackState: String = "idle",
    val chapterTitle: String = ""
)

data class RemoteTarget(
    val detected: Boolean = false,
    val title: String = "",
    val process: String = "",
    val minimized: Boolean = false,
    val focused: Boolean = false
)

data class RemoteHello(
    val service: String = "",
    val version: String = "",
    val pinRequired: Boolean = false,
    val tls: Boolean = false,
    val authModes: List<String> = emptyList(),
    val launcher: RemoteLauncher? = null
)

data class RemoteReady(
    val authMode: String = "",
    val token: String? = null,
    val expiresAt: String? = null,
    val user: RemoteUser? = null,
    val server: RemoteServerInfo? = null,
    val emby: RemoteEmbySession? = null,
    val commands: Map<String, RemoteCommandInfo> = emptyMap(),
    val target: RemoteTarget? = null,
    val playback: RemotePlayback? = null,
    val launcher: RemoteLauncher? = null,
    val service: String = "",
    val id: String = "",
    val version: String = ""
) {
    override fun toString(): String =
        "RemoteReady(authMode=$authMode, hasToken=${!token.isNullOrBlank()}, commands=${commands.size}, " +
            "launcher=$launcher, service=$service, version=$version)"
}

data class RemoteCommand(val id: String, val command: String)

data class RemoteCommandResult(
    val id: String = "",
    val ok: Boolean = false,
    val command: String = "",
    val label: String = "",
    val shortcut: String = "",
    val target: RemoteTarget? = null,
    val playback: RemotePlayback? = null,
    val code: String? = null,
    val message: String? = null
)

data class RemoteMouse(
    val id: String,
    val action: RemoteMouseAction,
    val dx: Int = 0,
    val dy: Int = 0,
    val delta: Int = 0
)

data class RemoteError(val code: String, val message: String = "")

/** Typed inbound WebSocket events produced by the protocol decoder. */
sealed interface RemoteServerEvent {
    data class Hello(val hello: RemoteHello) : RemoteServerEvent
    data class Ready(val ready: RemoteReady) : RemoteServerEvent
    data class Status(val target: RemoteTarget?, val playback: RemotePlayback?, val launcher: RemoteLauncher?) : RemoteServerEvent
    data class Bindings(val commands: Map<String, RemoteCommandInfo>) : RemoteServerEvent
    data class Result(val result: RemoteCommandResult) : RemoteServerEvent
    data class MouseResult(val id: String, val ok: Boolean, val action: String, val code: String?, val message: String?) : RemoteServerEvent
    data class Pong(val time: Long) : RemoteServerEvent
    data class Error(val error: RemoteError) : RemoteServerEvent
    data class PlayerSettings(val id: String, val ok: Boolean, val message: String?) : RemoteServerEvent
    data class PlayItemResult(val id: String, val ok: Boolean, val code: String?, val message: String?) : RemoteServerEvent
    data class Unknown(val type: String) : RemoteServerEvent
}

/** Documented error codes and calm, actionable user-facing text. */
object RemoteErrorMessages {
    const val AUTH_REQUIRED = "AUTH_REQUIRED"
    const val AUTH_FAILED = "AUTH_FAILED"
    const val AUTH_EXPIRED = "AUTH_EXPIRED"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val BAD_REQUEST = "BAD_REQUEST"
    const val UNKNOWN_COMMAND = "UNKNOWN_COMMAND"
    const val QUEUE_BUSY = "QUEUE_BUSY"
    const val SERVER_SHUTDOWN = "SERVER_SHUTDOWN"
    const val DEVICE_DISCONNECTED = "DEVICE_DISCONNECTED"
    const val FORBIDDEN_USER = "FORBIDDEN_USER"
    const val FORBIDDEN_ORIGIN = "FORBIDDEN_ORIGIN"
    const val TOFU_REQUIRED = "TOFU_REQUIRED"

    fun text(code: String?, fallback: String? = null): String {
        val serverMessage = fallback?.trim().orEmpty()
        return when (code) {
            AUTH_REQUIRED -> serverMessage.ifEmpty { "Sign-in required. Choose a pairing method." }
            AUTH_FAILED -> serverMessage.ifEmpty { "Incorrect PIN or credentials. Check them and try again." }
            AUTH_EXPIRED -> serverMessage.ifEmpty { "Remote session expired or the pairing PIN changed. Enter the current 8-digit PIN or scan a fresh QR code." }
            RATE_LIMITED -> serverMessage.ifEmpty { "Too many requests. Wait a moment and try again." }
            BAD_REQUEST -> serverMessage.ifEmpty { "The receiver could not read that request." }
            UNKNOWN_COMMAND -> serverMessage.ifEmpty { "That control is not enabled on the receiver." }
            QUEUE_BUSY -> serverMessage.ifEmpty { "Too many commands at once. Slow down." }
            SERVER_SHUTDOWN -> serverMessage.ifEmpty { "The receiver is shutting down." }
            DEVICE_DISCONNECTED -> serverMessage.ifEmpty { "Disconnected by the PC." }
            FORBIDDEN_USER -> serverMessage.ifEmpty { "This Emby account is not authorized to control this PC." }
            FORBIDDEN_ORIGIN -> serverMessage.ifEmpty { "The receiver rejected the connection origin." }
            TOFU_REQUIRED -> serverMessage.ifEmpty { "Verify the receiver certificate fingerprint before connecting over TLS." }
            else -> serverMessage.ifEmpty { "Remote error." }
        }
    }
}

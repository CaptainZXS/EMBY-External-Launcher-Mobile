package com.mediaremote.app.remote.domain

data class ParsedRemoteAddress(
    val host: String,
    val port: Int,
    val tls: Boolean
)

sealed interface RemoteAddressParseResult {
    data class Valid(val address: ParsedRemoteAddress) : RemoteAddressParseResult
    data class Invalid(val message: String) : RemoteAddressParseResult
}

/**
 * Parses manual pairing input against the documented receiver address format.
 * Accepts a bare host, `host:port`, `[IPv6]:port`, or an explicit
 * `http(s)://` / `ws(s)://` URL. Paths, queries, fragments and userinfo are
 * rejected because the receiver is addressed only by host and port.
 */
object RemoteAddressParser {
    fun parse(
        addressInput: String,
        portInput: String = "",
        useTls: Boolean = false
    ): RemoteAddressParseResult {
        val raw = addressInput.trim()
        if (raw.isEmpty()) return RemoteAddressParseResult.Invalid("Enter the PC address.")
        if (raw.any { it.isWhitespace() }) {
            return RemoteAddressParseResult.Invalid("Enter a PC address without spaces.")
        }

        val schemeMatch = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://(.*)$").matchEntire(raw)
        var schemeTls = false
        val withoutScheme: String
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            if (scheme != "http" && scheme != "https" && scheme != "ws" && scheme != "wss") {
                return RemoteAddressParseResult.Invalid("Use an http://, https://, ws:// or wss:// address.")
            }
            schemeTls = scheme == "https" || scheme == "wss"
            withoutScheme = schemeMatch.groupValues[2]
        } else {
            withoutScheme = raw
        }

        val cleaned = withoutScheme.trimEnd('/')
        if (cleaned.isEmpty()) return RemoteAddressParseResult.Invalid("Enter the PC address.")
        if (cleaned.any { it in "\\@/?#" }) {
            return RemoteAddressParseResult.Invalid("Enter only the PC address or host:port, without a path or query.")
        }
        if (cleaned.count { it == ':' } > 1 && !cleaned.startsWith("[")) {
            // Bare IPv6 literal with no port.
            val ipv6 = RemotePairingInfo.sanitizeHost(cleaned)
            if (ipv6.isBlank()) return RemoteAddressParseResult.Invalid("Enter a valid PC address.")
            if (!RemotePairingInfo.isLocalNetworkHost(ipv6)) {
                return RemoteAddressParseResult.Invalid("Enter the PC's local network address.")
            }
            val fieldPort = parsePort(portInput)
            if (fieldPort is PortResult.Invalid) return RemoteAddressParseResult.Invalid(fieldPort.message)
            val port = (fieldPort as PortResult.Valid).port
            return RemoteAddressParseResult.Valid(ParsedRemoteAddress(ipv6, port, schemeTls || useTls))
        }

        val host: String
        val addressPort: Int?
        if (cleaned.startsWith("[")) {
            val close = cleaned.indexOf(']')
            if (close <= 1) return RemoteAddressParseResult.Invalid("Enter a valid IPv6 address.")
            host = cleaned.substring(1, close)
            val tail = cleaned.substring(close + 1)
            if (tail.isNotEmpty() && !tail.startsWith(":")) {
                return RemoteAddressParseResult.Invalid("Enter the PC address as host or host:port.")
            }
            addressPort = if (tail.startsWith(":")) {
                tail.removePrefix(":").toIntOrNull()
                    ?: return RemoteAddressParseResult.Invalid("Enter a valid port number.")
            } else null
        } else {
            val colon = cleaned.lastIndexOf(':')
            if (colon >= 0) {
                host = cleaned.substring(0, colon)
                val portText = cleaned.substring(colon + 1)
                if (portText.isEmpty()) return RemoteAddressParseResult.Invalid("Enter a valid port number.")
                addressPort = portText.toIntOrNull()
                    ?: return RemoteAddressParseResult.Invalid("Enter a valid port number.")
            } else {
                host = cleaned
                addressPort = null
            }
        }

        val safeHost = RemotePairingInfo.sanitizeHost(host)
        if (safeHost.isBlank()) return RemoteAddressParseResult.Invalid("Enter a valid PC address.")
        if (!RemotePairingInfo.isLocalNetworkHost(safeHost)) {
            return RemoteAddressParseResult.Invalid("Enter the PC's local network address (for example 192.168.1.42).")
        }

        val port = if (addressPort != null) {
            if (addressPort !in 1..65535) return RemoteAddressParseResult.Invalid("Enter a port between 1 and 65535.")
            addressPort
        } else {
            when (val parsed = parsePort(portInput)) {
                is PortResult.Invalid -> return RemoteAddressParseResult.Invalid(parsed.message)
                is PortResult.Valid -> parsed.port
            }
        }
        return RemoteAddressParseResult.Valid(ParsedRemoteAddress(safeHost, port, schemeTls || useTls))
    }

    fun validatePin(pinInput: String): String? {
        val pin = pinInput.trim()
        if (pin.isEmpty()) return "Enter the 8-digit pairing PIN shown on the PC."
        if (!pin.matches(Regex("^\\d{8}$"))) return "The pairing PIN must be exactly 8 digits."
        return null
    }

    private sealed interface PortResult {
        data class Valid(val port: Int) : PortResult
        data class Invalid(val message: String) : PortResult
    }

    private fun parsePort(raw: String): PortResult {
        val text = raw.trim()
        if (text.isEmpty()) return PortResult.Valid(RemoteProtocol.DEFAULT_PORT)
        val port = text.toIntOrNull() ?: return PortResult.Invalid("Enter a port between 1 and 65535.")
        if (port !in 1..65535) return PortResult.Invalid("Enter a port between 1 and 65535.")
        return PortResult.Valid(port)
    }
}

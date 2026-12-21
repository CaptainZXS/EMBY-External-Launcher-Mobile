package com.mediaremote.app

import java.net.URI

/**
 * Pure Emby / receiver address helpers. Kept free of Android dependencies so
 * the normalization rules can be unit-tested on the JVM.
 */
object EmbyUrlUtils {
    /** Normalize a user-entered Emby server URL. Returns null for unsafe input. */
    fun normalizeServerUrl(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty() || text.length > 320) return null
        val hasExplicitScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(text)
        if (!text.startsWith("http://", ignoreCase = true) &&
            !text.startsWith("https://", ignoreCase = true)
        ) {
            if (hasExplicitScheme) return null
            text = "http://$text"
        }
        return try {
            val uri = URI(text)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host ?: return null
            if (host.isBlank()) return null
            if (!uri.userInfo.isNullOrEmpty()) return null
            if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) return null
            if (uri.rawPath?.contains("..") == true) return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            val path = (uri.rawPath ?: "").trimEnd('/')
            "$scheme://${host.lowercase()}$port$path"
        } catch (_: Exception) {
            null
        }
    }

    /** Escape a value embedded inside the X-Emby-Authorization header. */
    fun escapeAuthValue(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\r\n", " ").replace("\r", " ").replace("\n", " ")

    /** Normalize a Windows receiver host/address entered manually. */
    fun normalizeReceiverHost(raw: String): String? {
        var host = raw.trim()
        if (host.isEmpty()) return null
        if (Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(host)) {
            return try {
                val uri = URI(host)
                val protocol = uri.scheme?.lowercase()
                if (protocol != "http" && protocol != "https" && protocol != "ws" && protocol != "wss") return null
                val h = uri.host ?: return null
                if (h.isBlank() || !uri.userInfo.isNullOrEmpty()) return null
                h
            } catch (_: Exception) {
                null
            }
        }
        host = host.replace(Regex("/.*$"), "")
        if (host.startsWith("[")) {
            val match = Regex("^\\[([^]]+)](?::(\\d{1,5}))?$").matchEntire(host) ?: return null
            return match.groupValues[1]
        }
        if (host.count { it == ':' } == 1) {
            val idx = host.lastIndexOf(':')
            val after = host.substring(idx + 1)
            if (Regex("^\\d{1,5}$").matches(after)) host = host.substring(0, idx)
        }
        host = host.trim('[', ']')
        if (host.isEmpty() || Regex("[\\s/@?#\\[\\]\\\\]").containsMatchIn(host)) return null
        if (!Regex("^[A-Za-z0-9.:_-]+$").matches(host) || Regex("^[.:-]+$").matches(host)) return null
        return host
    }
}

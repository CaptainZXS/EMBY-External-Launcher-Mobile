package com.mediaremote.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

data class EmbyApiResponse(
    val status: Int = 0,
    val body: String = "",
    val error: String = ""
)

/** Cancellation handle for a single authenticated Emby API request. */
class EmbyApiJob {
    val cancelled = AtomicBoolean(false)

    @Volatile
    var connection: HttpURLConnection? = null

    fun cancel() {
        cancelled.set(true)
        try { connection?.disconnect() } catch (_: Exception) { }
    }
}

/**
 * Authenticated Emby REST transport for the standalone launcher.
 *
 * - Uses the Android device's network directly (no desktop receiver in path).
 * - Adds the Emby session token via `X-Emby-Token` headers only; tokens are
 *   never placed in URLs or logs.
 * - Supports GET/POST/DELETE/PUT, redirects within the same host (never an
 *   HTTPS -> HTTP downgrade), bounded response/body sizes, cancellable jobs
 *   and structured transport errors.
 */
class EmbyHttpClient(private val deviceName: String, private val deviceId: String) {
    fun request(
        session: EmbySession,
        method: String,
        path: String,
        body: String?,
        job: EmbyApiJob = EmbyApiJob()
    ): EmbyApiResponse {
        val verb = method.trim().uppercase()
        if (verb !in ALLOWED_METHODS) return EmbyApiResponse(0, "", "BAD_REQUEST")
        if (!isSafePath(path)) return EmbyApiResponse(0, "", "BAD_REQUEST")
        val base = EmbyUrlUtils.normalizeServerUrl(session.serverUrl)
            ?: return EmbyApiResponse(0, "", "INVALID_SERVER")
        if (session.accessToken.isBlank()) return EmbyApiResponse(401, "", "NO_SESSION")
        val startUrl = base.trimEnd('/') + path
        val headers = linkedMapOf(
            "Accept" to "application/json",
            "X-Emby-Token" to session.accessToken,
            "X-Emby-Client" to CLIENT_NAME,
            "X-Emby-Device-Name" to deviceName.ifBlank { "Android device" },
            "X-Emby-Device-Id" to deviceId,
            "X-Emby-Client-Version" to VERSION
        )
        return execute(job, verb, startUrl, headers, body)
    }

    fun execute(
        job: EmbyApiJob,
        method: String,
        urlString: String,
        headers: Map<String, String>,
        body: String?
    ): EmbyApiResponse {
        if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
        val original = try { URL(urlString) } catch (_: Exception) {
            return EmbyApiResponse(0, "", "INVALID_SERVER")
        }
        var connection: HttpURLConnection? = null
        var currentUrl = urlString
        try {
            for (redirect in 0..2) {
                if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
                val url = URL(currentUrl)
                if (url.protocol != "http" && url.protocol != "https") {
                    return EmbyApiResponse(0, "", "INVALID_SERVER")
                }
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    useCaches = false
                    defaultUseCaches = false
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Connection", "close")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("User-Agent", "EMBY External Launcher Android/$VERSION")
                    for ((key, value) in headers) setRequestProperty(key, value)
                }
                connection = conn
                job.connection = conn
                if (job.cancelled.get()) {
                    try { conn.disconnect() } catch (_: Exception) { }
                    return EmbyApiResponse(0, "", "CANCELLED")
                }
                if (method == "POST" || method == "PUT") {
                    conn.doOutput = true
                    if (!headers.keys.any { it.equals("Content-Type", ignoreCase = true) }) {
                        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    val bytes = (body ?: "{}").toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                } else if (method == "DELETE" && body != null) {
                    conn.doOutput = true
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val status = conn.responseCode
                if (status in 300..399) {
                    val location = conn.getHeaderField("Location")
                    try { conn.disconnect() } catch (_: Exception) { }
                    connection = null
                    job.connection = null
                    if (location.isNullOrBlank()) return EmbyApiResponse(status, "", "UNEXPECTED_REDIRECT")
                    val next = URL(url, location)
                    // Only follow redirects that keep the exact original origin
                    // (scheme, host, port) so credentials are never replayed to
                    // another port or a downgraded protocol.
                    val sameOrigin = next.protocol.equals(original.protocol, ignoreCase = true) &&
                        next.host.equals(original.host, ignoreCase = true) &&
                        next.port == original.port &&
                        next.userInfo.isNullOrEmpty()
                    if (!sameOrigin) return EmbyApiResponse(status, "", "UNSAFE_REDIRECT")
                    currentUrl = next.toString()
                    continue
                }
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val text = try {
                    stream?.use { readLimited(it, MAX_RESPONSE_BYTES) } ?: ""
                } catch (_: ResponseTooLargeException) {
                    return EmbyApiResponse(0, "", "RESPONSE_TOO_LARGE")
                }
                return EmbyApiResponse(status, text, "")
            }
            return EmbyApiResponse(0, "", "TOO_MANY_REDIRECTS")
        } catch (_: SocketTimeoutException) {
            if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
            return EmbyApiResponse(0, "", "EMBY_TIMEOUT")
        } catch (_: SSLException) {
            if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
            return EmbyApiResponse(0, "", "EMBY_TLS_ERROR")
        } catch (_: UnknownHostException) {
            if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
            return EmbyApiResponse(0, "", "EMBY_DNS_ERROR")
        } catch (_: ConnectException) {
            if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
            return EmbyApiResponse(0, "", "EMBY_UNAVAILABLE")
        } catch (e: Exception) {
            if (job.cancelled.get()) return EmbyApiResponse(0, "", "CANCELLED")
            val text = e.message.orEmpty()
            if (text.contains("cleartext", ignoreCase = true)) return EmbyApiResponse(0, "", "EMBY_CLEARTEXT_BLOCKED")
            return EmbyApiResponse(0, "", "EMBY_UNAVAILABLE")
        } finally {
            job.connection = null
            try { connection?.disconnect() } catch (_: Exception) { }
        }
    }

    fun errorMessage(code: String): String = when (code) {
        "EMBY_TIMEOUT" -> "The Emby server did not respond in time."
        "EMBY_TLS_ERROR" -> "The secure HTTPS connection to the Emby server failed."
        "EMBY_UNAVAILABLE" -> "Could not reach the Emby server. Check the address and network."
        "EMBY_DNS_ERROR" -> "The Emby server hostname could not be resolved."
        "EMBY_CLEARTEXT_BLOCKED" -> "Android blocked the unencrypted connection to this Emby server."
        "RESPONSE_TOO_LARGE" -> "The Emby server returned a response that is too large to process."
        "TOO_MANY_REDIRECTS" -> "The Emby server redirected too many times."
        "UNSAFE_REDIRECT" -> "The Emby server redirected to an unexpected address."
        "NO_SESSION" -> "Sign in to your Emby server first."
        "INVALID_SERVER" -> EmbyAuthClient.invalidServerMessage()
        "BAD_REQUEST" -> "Invalid Emby API request."
        else -> "The Emby request failed."
    }

    private fun isSafePath(path: String): Boolean {
        val value = path.trim()
        if (!value.startsWith("/") || value.length > 2048) return false
        if (value.contains("://") || value.contains("..") || value.contains("\\")) return false
        if (value.contains("#") || value.any { it.code < 32 || it.code == 127 }) return false
        if (value.contains(" ")) return false
        return true
    }

    private class ResponseTooLargeException : Exception("Response exceeded limit")

    private fun readLimited(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw ResponseTooLargeException()
            out.write(buffer, 0, read)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    companion object {
        const val CLIENT_NAME = "Emby External Launcher"
        const val VERSION = "2.0.4.1"
        private val ALLOWED_METHODS = setOf("GET", "POST", "DELETE", "PUT")
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

        /** JSON error payload expected by the WebView layer. */
        fun responseJson(status: Int, body: String, error: String = ""): JSONObject =
            JSONObject().put("status", status).put("body", body).put("error", error)
    }
}

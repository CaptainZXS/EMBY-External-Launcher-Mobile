package com.mediaremote.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight loopback-only detection of an Emby Server running on the same
 * Android device. Never probes LAN/remote hosts here, so a remote server is
 * never mistaken for a local one. Probe timeouts are intentionally short and
 * detection is invoked on lifecycle/network/retry/background events, not in a
 * tight loop.
 */
class LocalServerDetector(context: Context) {
    data class DetectedServer(
        val url: String,
        val serverId: String,
        val serverName: String,
        val version: String,
        val isStandalone: Boolean = false,
        val platform: String = ""
    ) {
        fun toJson(savedServerId: String): JSONObject = JSONObject()
            .put("detected", true)
            .put("isLocal", true)
            .put("url", url)
            .put("serverId", serverId)
            .put("serverName", serverName)
            .put("version", version)
            .put("isStandalone", isStandalone)
            .put("platform", platform)
            .put("matchesSavedServer", savedServerId.isNotBlank() && serverId.equals(savedServerId, ignoreCase = true))
    }

    fun detect(): DetectedServer? {
        for (port in LOCAL_PORTS) {
            val url = "http://127.0.0.1:$port"
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("$url/System/Info/Public").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    useCaches = false
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Connection", "close")
                    setRequestProperty("User-Agent", "EMBY External Launcher Android/2.0.5")
                }
                if (connection.responseCode !in 200..299) continue
                val body = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val obj = JSONObject(body)
                val id = obj.optString("Id").trim()
                val name = obj.optString("ServerName").ifBlank { obj.optString("Name") }.trim()
                if (id.isBlank() || name.isBlank()) continue
                val productName = obj.optString("ProductName")
                return DetectedServer(
                    url = url,
                    serverId = id,
                    serverName = name,
                    version = obj.optString("Version"),
                    isStandalone = productName.contains("Standalone", ignoreCase = true) ||
                        obj.optString("ServerType").equals("standalone", ignoreCase = true),
                    platform = obj.optString("Platform")
                )
            } catch (_: Exception) {
                // Probe is best effort; try the next local port.
            } finally {
                try { connection?.disconnect() } catch (_: Exception) { }
            }
        }
        return null
    }

    fun detectJson(savedServerId: String): JSONObject {
        val detected = detect()
        return detected?.toJson(savedServerId) ?: JSONObject()
            .put("detected", false)
            .put("isLocal", true)
            .put("matchesSavedServer", false)
            .put("checkedAt", System.currentTimeMillis())
    }

    companion object {
        // Default Emby HTTP ports on the same device. Loopback only.
        private val LOCAL_PORTS = listOf(8098, 8096, 8097)
        private const val CONNECT_TIMEOUT_MS = 700
        private const val READ_TIMEOUT_MS = 1200
    }
}

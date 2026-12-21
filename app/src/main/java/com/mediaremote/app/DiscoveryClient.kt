package com.mediaremote.app

import android.os.Build
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Collections

/**
 * LAN discovery for Emby servers (UDP 7359) and Windows EMBY External Launcher remote
 * receivers (UDP 8765). Best effort only: every caller must keep a manual
 * address/port fallback.
 *
 * A scan sends the probe repeatedly over several seconds and keeps listening
 * after each probe. A single broadcast can be lost (Wi-Fi power save, busy
 * router, interface still coming up) and a response can arrive late; the old
 * implementation stopped on the first timeout/exception and missed both.
 */
class DiscoveryClient {
    fun discoverEmbyServers(): List<JSONObject> = receiveScan(
        port = EMBY_DISCOVERY_PORT,
        probe = "who is EmbyServer?".toByteArray(Charsets.UTF_8),
        scanBudgetMs = EMBY_SCAN_BUDGET_MS,
        probeOffsetsMs = EMBY_PROBE_OFFSETS_MS,
        receiveTimeoutMs = 200,
        bufferSize = 8192
    ) { text, sourceIp ->
        val obj = try { JSONObject(text) } catch (_: Exception) { return@receiveScan null }
        val name = firstNonEmpty(obj, "Name", "name")
        val id = firstNonEmpty(obj, "Id", "id")
        val reported = firstNonEmpty(obj, "Address", "address")
        if (name.isEmpty() && id.isEmpty()) return@receiveScan null
        val url = buildEmbyEndpointUrl(reported, sourceIp)
        val dedupe = id.ifEmpty { url }
        val portValue = try {
            val parsed = URL(url)
            if (parsed.port > 0) parsed.port else if (parsed.protocol == "https") 443 else 80
        } catch (_: Exception) {
            8096
        }
        val result = JSONObject()
            .put("id", dedupe)
            .put("name", name.ifEmpty { sourceIp })
            .put("url", url)
            .put("host", sourceIp)
            .put("port", portValue)
            .put("address", reported)
        dedupe to result
    }

    fun discoverRemoteReceivers(): List<JSONObject> = receiveScan(
        port = REMOTE_DISCOVERY_PORT,
        probe = "who is EmbyLauncherRemote?".toByteArray(Charsets.UTF_8),
        scanBudgetMs = REMOTE_SCAN_BUDGET_MS,
        probeOffsetsMs = REMOTE_PROBE_OFFSETS_MS,
        receiveTimeoutMs = 220,
        bufferSize = 4096
    ) { text, sourceIp ->
        val obj = try { JSONObject(text) } catch (_: Exception) { return@receiveScan null }
        if (obj.optString("service") != SERVICE_REMOTE) return@receiveScan null
        val serverPort = obj.optInt("port", REMOTE_DISCOVERY_PORT).let { if (it in 1..65535) it else REMOTE_DISCOVERY_PORT }
        val id = obj.optString("id", "$sourceIp:$serverPort").ifBlank { "$sourceIp:$serverPort" }
        val result = JSONObject()
            .put("id", id)
            .put("name", obj.optString("name", sourceIp))
            .put("host", sourceIp)
            .put("port", serverPort)
            .put("version", obj.optString("version", ""))
            .put("url", "http://$sourceIp:$serverPort")
        id to result
    }

    /**
     * Shared UDP scan loop. Probes are sent at each offset while responses are
     * collected until the scan budget expires. Transient receive errors (for
     * example ICMP port-unreachable on a busy LAN) are ignored instead of
     * aborting the scan.
     */
    private fun receiveScan(
        port: Int,
        probe: ByteArray,
        scanBudgetMs: Long,
        probeOffsetsMs: LongArray,
        receiveTimeoutMs: Int,
        bufferSize: Int,
        parse: (text: String, sourceIp: String) -> Pair<String, JSONObject>?
    ): List<JSONObject> {
        val results = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        val socket = try {
            DatagramSocket().apply {
                broadcast = true
                soTimeout = receiveTimeoutMs
            }
        } catch (_: Exception) {
            return results
        }
        try {
            val buffer = ByteArray(bufferSize)
            val start = System.currentTimeMillis()
            val deadline = start + scanBudgetMs
            var nextProbe = 0
            var firstResultAt = 0L
            var targets = broadcastTargets()
            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (firstResultAt > 0L && now - firstResultAt >= FIRST_RESULT_GRACE_MS) break
                val elapsed = now - start
                while (nextProbe < probeOffsetsMs.size && elapsed >= probeOffsetsMs[nextProbe]) {
                    if (nextProbe > 0) targets = broadcastTargets()
                    for (target in targets) {
                        try {
                            socket.send(DatagramPacket(probe, probe.size, target, port))
                        } catch (_: Exception) {
                            // Try the remaining interfaces/targets.
                        }
                    }
                    nextProbe++
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val sourceIp = packet.address?.hostAddress ?: continue
                    val (key, result) = parse(text, sourceIp) ?: continue
                    if (seen.add(key)) {
                        results.add(result)
                        if (firstResultAt == 0L) firstResultAt = System.currentTimeMillis()
                    }
                } catch (_: SocketTimeoutException) {
                    // Normal between probes/responses; keep listening until deadline.
                } catch (_: Exception) {
                    // Transient socket error: keep the scan alive.
                    try {
                        Thread.sleep(20)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // Discovery is best effort; the UI still offers manual entry.
        } finally {
            try { socket.close() } catch (_: Exception) { }
        }
        return results
    }

    private fun broadcastTargets(): Set<InetAddress> {
        val targets = mutableSetOf<InetAddress>()
        try { targets.add(InetAddress.getByName("255.255.255.255")) } catch (_: Exception) { }
        // On the Android emulator, 10.0.2.2 reaches the host machine.
        val isEmulator = Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
            Build.MODEL.contains("sdk", ignoreCase = true) ||
            Build.PRODUCT.contains("sdk", ignoreCase = true)
        if (isEmulator) {
            try { targets.add(InetAddress.getByName("10.0.2.2")) } catch (_: Exception) { }
            try { targets.add(InetAddress.getByName("10.0.3.2")) } catch (_: Exception) { }
        }
        try {
            for (iface in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!iface.isUp || iface.isLoopback) continue
                for (address in iface.interfaceAddresses) {
                    if (address.address !is Inet4Address) continue
                    val broadcast = address.broadcast ?: continue
                    if (broadcast is Inet4Address) targets.add(broadcast)
                }
            }
        } catch (_: Exception) { }
        return targets
    }

    private fun firstNonEmpty(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = obj.optString(key, "")
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    fun buildEmbyEndpointUrl(reportedAddress: String, sourceIp: String): String {
        if (reportedAddress.isBlank()) return "http://$sourceIp:8096"
        var value = reportedAddress.trim()
        var scheme = "http"
        if (value.startsWith("https://", ignoreCase = true)) {
            scheme = "https"
            value = value.substring(8)
        } else if (value.startsWith("http://", ignoreCase = true)) {
            value = value.substring(7)
        }
        val slash = value.indexOf('/')
        if (slash >= 0) value = value.substring(0, slash)
        var port = if (scheme == "https") 8920 else 8096
        val lastColon = value.lastIndexOf(':')
        if (lastColon > 0 && lastColon < value.length - 1) {
            val parsedPort = value.substring(lastColon + 1).toIntOrNull()
            if (parsedPort != null && parsedPort in 1..65535) {
                port = parsedPort
                if (parsedPort == 443 || parsedPort == 8920) scheme = "https"
            }
        }
        return "$scheme://$sourceIp:$port"
    }

    companion object {
        const val SERVICE_REMOTE = "emby-launcher-remote"

        private const val EMBY_DISCOVERY_PORT = 7359
        private const val REMOTE_DISCOVERY_PORT = 8765

        // Repeated probes + a longer listening window tolerate delayed replies.
        private const val EMBY_SCAN_BUDGET_MS = 2_600L
        private val EMBY_PROBE_OFFSETS_MS = longArrayOf(0L, 350L, 800L, 1300L, 1800L)

        private const val REMOTE_SCAN_BUDGET_MS = 2_600L
        private val REMOTE_PROBE_OFFSETS_MS = longArrayOf(0L, 450L, 1000L, 1600L)

        /** After the first response, keep listening briefly for other servers. */
        private const val FIRST_RESULT_GRACE_MS = 600L
    }
}

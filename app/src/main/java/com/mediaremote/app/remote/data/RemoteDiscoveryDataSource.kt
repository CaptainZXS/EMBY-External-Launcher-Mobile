package com.mediaremote.app.remote.data

import android.os.Build
import com.mediaremote.app.remote.domain.RemoteDiscovery
import com.mediaremote.app.remote.domain.RemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections

/**
 * LAN UDP discovery for the Windows receiver.
 *
 * Sends the exact documented probe ("who is EmbyLauncherRemote?") to UDP 8765
 * on all local broadcast addresses plus 255.255.255.255 (and the emulator host
 * route when applicable). The connection host is always taken from the UDP
 * reply's sender endpoint because the reply payload carries no LAN IP.
 */
class RemoteDiscoveryDataSource(
    private val scanBudgetMs: Long = 2_600L,
    private val probeOffsetsMs: LongArray = longArrayOf(0L, 450L, 1_000L, 1_600L)
) {
    fun discover(): Flow<RemoteDiscovery> = flow {
        val socket = try {
            DatagramSocket().apply {
                broadcast = true
                soTimeout = 220
            }
        } catch (_: Exception) {
            return@flow
        }
        val probe = RemoteProtocol.DISCOVERY_PROBE.toByteArray(Charsets.UTF_8)
        val buffer = ByteArray(4096)
        val seen = mutableSetOf<String>()
        val start = System.currentTimeMillis()
        val deadline = start + scanBudgetMs
        var nextProbe = 0
        var firstResultAt = 0L
        var targets = broadcastTargets()
        try {
            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (firstResultAt > 0L && now - firstResultAt >= FIRST_RESULT_GRACE_MS) break
                val elapsed = now - start
                while (nextProbe < probeOffsetsMs.size && elapsed >= probeOffsetsMs[nextProbe]) {
                    if (nextProbe > 0) targets = broadcastTargets()
                    for (target in targets) {
                        try {
                            socket.send(DatagramPacket(probe, probe.size, target, RemoteProtocol.DEFAULT_PORT))
                        } catch (_: Exception) {
                            // Some interfaces refuse broadcast; keep trying others.
                        }
                    }
                    nextProbe++
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val host = packet.address?.hostAddress ?: continue
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val discovery = RemoteJson.parseDiscovery(text, host) ?: continue
                    if (seen.add(discovery.id)) {
                        emit(discovery)
                        if (firstResultAt == 0L) firstResultAt = System.currentTimeMillis()
                    }
                } catch (_: SocketTimeoutException) {
                    // Normal between probes/responses.
                } catch (_: Exception) {
                    // Transient ICMP/socket errors must not abort an active scan.
                }
            }
        } finally {
            try { socket.close() } catch (_: Exception) { }
        }
    }.flowOn(Dispatchers.IO)

    internal fun broadcastTargets(): Set<InetAddress> {
        val targets = mutableSetOf<InetAddress>()
        try { targets.add(InetAddress.getByName("255.255.255.255")) } catch (_: Exception) { }
        val fingerprint = try { Build.FINGERPRINT.orEmpty() } catch (_: Exception) { "" }
        val model = try { Build.MODEL.orEmpty() } catch (_: Exception) { "" }
        val product = try { Build.PRODUCT.orEmpty() } catch (_: Exception) { "" }
        val isEmulator = fingerprint.contains("generic", true) ||
            model.contains("sdk", true) || product.contains("sdk", true)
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

    private companion object {
        const val FIRST_RESULT_GRACE_MS = 600L
    }
}

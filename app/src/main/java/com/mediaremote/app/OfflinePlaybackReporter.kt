package com.mediaremote.app

import org.json.JSONObject
import java.util.concurrent.Executors

data class OfflinePlaybackResult(
    val pendingId: Long,
    val acknowledged: Boolean,
    val error: String = ""
)

/**
 * Persists playback events locally first, then attempts delivery to Emby when
 * a matching runtime session is available. Pending operations are acknowledged
 * only after a 2xx response and otherwise remain queued for reconnection or the
 * deferred background job.
 */
object OfflinePlaybackReporter {
    private val networkExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "EmbyOfflinePlaybackReport").apply { isDaemon = true }
    }

    fun submit(
        app: EmbyLauncherApp,
        session: EmbySession?,
        itemId: String,
        action: String,
        endpoint: String,
        payload: JSONObject,
        positionTicks: Long,
        runtimeTicks: Long
    ): OfflinePlaybackResult {
        // Local/offline files have no Emby item identity and must never enter the
        // server playback-report queue (they are rejected by Emby and retried forever).
        if (itemId.startsWith("local:")) {
            return OfflinePlaybackResult(-1L, true, "LOCAL_MEDIA_NOT_REPORTED")
        }
        val container = app.container
        val repository = container.launcherRepository
        val serverId = session?.serverId ?: container.sessionStore.activeSession()?.serverId.orEmpty()
        val userId = session?.userId ?: container.sessionStore.activeSession()?.userId.orEmpty()
        val accountKey = if (serverId.isBlank() || userId.isBlank()) "local|local" else repository.accountKey(serverId, userId)
        val pendingId = repository.recordPlaybackEvent(
            accountKey, serverId, userId, itemId, action, positionTicks, runtimeTicks,
            endpoint, payload.toString()
        )
        if (pendingId <= 0) return OfflinePlaybackResult(pendingId, false, "LOCAL_PERSIST_FAILED")
        val canSend = session != null && session.serverId == serverId && session.userId == userId &&
            itemId.isNotBlank() && !itemId.startsWith("local:")
        if (!canSend) return OfflinePlaybackResult(pendingId, false, "OFFLINE_QUEUED")
        try {
            networkExecutor.execute {
                try {
                    val job = EmbyApiJob()
                    val res = container.httpClient.request(session!!, "POST", endpoint, payload.toString(), job)
                    if (res.status in 200..299) {
                        repository.acknowledgePending(pendingId, accountKey)
                    } else {
                        val error = if (res.status == 0) res.error.ifBlank { "NETWORK_ERROR" } else "HTTP_${res.status}"
                        repository.markPendingFailed(pendingId, error)
                    }
                } catch (e: Exception) {
                    repository.markPendingFailed(pendingId, e.message.orEmpty())
                }
            }
        } catch (_: Exception) { }
        return OfflinePlaybackResult(pendingId, false, "QUEUED")
    }
}

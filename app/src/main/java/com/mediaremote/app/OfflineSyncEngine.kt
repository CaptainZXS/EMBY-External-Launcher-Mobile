package com.mediaremote.app

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Offline-first synchronization engine for the standalone launcher.
 *
 * Emby remains authoritative for server metadata, watched status and Continue
 * Watching, while locally persisted playback positions and pending operations
 * are reconciled first so stale server data never overwrites newer offline
 * progress. Every request is bounded/cancellable and individual failures keep
 * the existing local cache intact.
 */
class OfflineSyncEngine(
    context: Context,
    private val repository: LauncherRepository,
    private val sessionStore: EmbySessionStore,
    private val preferences: LauncherPreferences,
    private val httpClient: EmbyHttpClient,
    private val localServerDetector: LocalServerDetector,
    private val localIndexer: LocalMediaIndexer
) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "EmbyOfflineSync").apply { isDaemon = true }
    }

    fun accountKey(session: EmbySession): String = repository.accountKey(session.serverId, session.userId)

    fun onSessionConnected(session: EmbySession) {
        try {
            executor.execute {
                try {
                    syncSession(session)
                } catch (e: Exception) {
                    Log.w(TAG, "Background sync failed: ${e.message.orEmpty()}")
                }
            }
        } catch (_: Exception) { }
    }

    fun syncSession(session: EmbySession): JSONObject {
        val job = EmbyApiJob()
        val key = accountKey(session)
        val result = JSONObject()
        result.put("flushedPlayback", flushPendingPlayback(session, job))
        result.put("libraries", fetchLibraries(session, key, job))
        result.put("resume", fetchResume(session, key, job))
        result.put("items", fetchLibraryItems(session, key, job))
        try {
            localIndexer.indexAppAccessibleMediaFolders()
            localIndexer.rebuildMappings(key)
        } catch (_: Exception) { }
        try {
            val local = localServerDetector.detectJson(session.serverId)
            preferences.lastLocalServerJson = local.toString()
            preferences.lastLocalServerCheckAt = System.currentTimeMillis()
        } catch (_: Exception) { }
        repository.setMeta("last_sync:$key", System.currentTimeMillis().toString())
        result.put("syncedAt", System.currentTimeMillis())
        return result
    }

    private fun fetchLibraries(session: EmbySession, accountKey: String, job: EmbyApiJob): Int {
        return try {
            val path = "/Users/${enc(session.userId)}/Views?IncludeExternalContent=false"
            val res = httpClient.request(session, "GET", path, null, job)
            if (res.status !in 200..299) return 0
            val body = JSONObject(res.body)
            val items = body.optJSONArray("Items") ?: return 0
            repository.saveLibraries(accountKey, session.serverId, session.userId, items)
            items.length()
        } catch (e: Exception) {
            Log.w(TAG, "fetchLibraries failed: ${e.message.orEmpty()}")
            0
        }
    }

    private fun fetchResume(session: EmbySession, accountKey: String, job: EmbyApiJob): Int {
        return try {
            val fields = "Overview,OriginalTitle,OriginalFilename,Path,ProductionYear,PremiereDate,RunTimeTicks,Genres,CommunityRating,MediaSources,MediaStreams,UserData,SeriesId,SeriesName,SeasonId,ParentIndexNumber,IndexNumber,ChildCount,ImageTags,BackdropImageTags"
            val path = "/Users/${enc(session.userId)}/Items/Resume?Limit=24&Fields=${enc(fields)}"
            val res = httpClient.request(session, "GET", path, null, job)
            if (res.status !in 200..299) return 0
            val body = JSONObject(res.body)
            val items = body.optJSONArray("Items") ?: return 0
            repository.saveContinueWatching(accountKey, session.serverId, session.userId, items)
            items.length()
        } catch (e: Exception) {
            Log.w(TAG, "fetchResume failed: ${e.message.orEmpty()}")
            0
        }
    }

    private fun fetchLibraryItems(session: EmbySession, accountKey: String, job: EmbyApiJob): Int {
        val libs = repository.getLibraries(accountKey)
        var saved = 0
        val fields = "Overview,OriginalTitle,OriginalFilename,Path,ProductionYear,PremiereDate,RunTimeTicks,Genres,CommunityRating,MediaSources,MediaStreams,UserData,SeriesId,SeriesName,SeasonId,ParentIndexNumber,IndexNumber,ChildCount,ImageTags,BackdropImageTags,CollectionType"
        for (i in 0 until libs.length()) {
            val lib = libs.optJSONObject(i) ?: continue
            val libraryId = lib.optString("Id")
            if (libraryId.isBlank()) continue
            try {
                var start = 0
                var pages = 0
                var complete = false
                val seenIds = mutableSetOf<String>()
                while (pages < MAX_PAGES_PER_LIBRARY) {
                    val path = "/Users/${enc(session.userId)}/Items" +
                        "?ParentId=${enc(libraryId)}&Recursive=true&SortBy=SortName&Limit=$PAGE_SIZE&StartIndex=$start" +
                        "&Fields=${enc(fields)}"
                    val res = httpClient.request(session, "GET", path, null, job)
                    if (res.status !in 200..299) break
                    val body = JSONObject(res.body)
                    val items = body.optJSONArray("Items") ?: break
                    if (items.length() == 0) {
                        complete = true
                        break
                    }
                    for (k in 0 until items.length()) {
                        val id = items.optJSONObject(k)?.optString("Id").orEmpty()
                        if (id.isNotBlank()) seenIds += id
                    }
                    repository.saveItems(accountKey, session.serverId, session.userId, items, null, libraryId)
                    saved += items.length()
                    start += items.length()
                    pages++
                    val total = body.optInt("TotalRecordCount", 0)
                    if (total <= 0 || start >= total) {
                        complete = true
                        break
                    }
                }
                if (complete) {
                    repository.pruneStaleLibraryItems(accountKey, libraryId, seenIds)
                    repository.setMeta("library_sync_complete:$accountKey:$libraryId", "1")
                }
            } catch (e: Exception) {
                Log.w(TAG, "fetchLibraryItems failed for $libraryId: ${e.message.orEmpty()}")
            }
        }
        return saved
    }

    /**
     * Flushes queued playback reports in order. An operation is acknowledged
     * only after Emby returns 2xx; network/timeout/401 failures remain queued.
     */
    fun flushPendingPlayback(session: EmbySession, job: EmbyApiJob = EmbyApiJob()): Int {
        val accountKey = accountKey(session)
        repository.discardLocalPendingPlayback()
        val pending = repository.pendingPlayback(accountKey, 100)
        var acknowledged = 0
        for (i in 0 until pending.length()) {
            val op = pending.optJSONObject(i) ?: continue
            if (job.cancelled.get()) break
            val id = op.optLong("id", -1L)
            val endpoint = op.optString("endpoint")
            val payload = op.optString("payload")
            if (id <= 0 || endpoint.isBlank()) continue
            val res = httpClient.request(session, "POST", endpoint, payload, job)
            if (res.status in 200..299) {
                repository.acknowledgePending(id, accountKey)
                acknowledged++
            } else {
                val error = if (res.status == 0) res.error.ifBlank { "NETWORK_ERROR" } else "HTTP_${res.status}"
                repository.markPendingFailed(id, error)
                if (res.status == 0 || res.status == 401 || res.status == 403 || res.status >= 500) break
            }
        }
        return acknowledged
    }

    /** Deferred JobScheduler reconciliation; never blocks UI or active playback. */
    fun runBackgroundSync(): JSONObject {
        val result = JSONObject()
        try {
            val session = sessionStore.activeSession()
            val savedId = session?.serverId.orEmpty()
            val local = localServerDetector.detectJson(savedId)
            preferences.lastLocalServerJson = local.toString()
            preferences.lastLocalServerCheckAt = System.currentTimeMillis()
            result.put("localServer", local)
            if (session == null) {
                try { localIndexer.indexAppAccessibleMediaFolders() } catch (_: Exception) { }
                result.put("skipped", "no_session")
                return result
            }
            val key = accountKey(session)
            try {
                localIndexer.indexAppAccessibleMediaFolders()
                localIndexer.rebuildMappings(key)
            } catch (_: Exception) { }
            if (!AppContainer.hasActiveNetwork(appContext)) {
                result.put("offline", true)
                return result
            }
            result.put("synced", syncSession(session))
        } catch (e: Exception) {
            Log.w(TAG, "runBackgroundSync failed: ${e.message.orEmpty()}")
            result.put("error", e.message.orEmpty())
        }
        return result
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val TAG = "OfflineSyncEngine"
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES_PER_LIBRARY = 3
    }
}

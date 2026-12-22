package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Adapts the centralized [LauncherRepository] cache to the standalone
 * launcher's UI/domain models so Home, Libraries and Continue Watching remain
 * usable when the Emby server is unavailable. All reads are synchronous,
 * account-scoped SQLite reads intended to run on an IO dispatcher.
 */
class OfflineCacheProvider(private val repository: LauncherRepository) {

    fun accountKey(session: EmbySession): String =
        repository.accountKey(session.serverId, session.userId)

    fun cachedContinueWatching(session: EmbySession, limit: Int = 24): List<EmbyItem> =
        EmbyItem.listFromJson(repository.loadContinueWatching(accountKey(session), limit))

    fun cachedLibraries(session: EmbySession): List<EmbyItem> =
        EmbyItem.listFromJson(repository.getLibraries(accountKey(session)))

    fun cachedPaged(session: EmbySession, parentId: String?, startIndex: Int, limit: Int): EmbyPagedResult {
        val key = accountKey(session)
        val all = repository.getItems(key, parentId?.takeIf { it.isNotBlank() }, 5000, 0)
        val items = mutableListOf<EmbyItem>()
        var i = startIndex.coerceAtLeast(0)
        while (i < all.length() && items.size < limit.coerceIn(1, 500)) {
            EmbyItem.fromJson(all.optJSONObject(i))?.let { items.add(it) }
            i++
        }
        return EmbyPagedResult(items, all.length(), startIndex.coerceAtLeast(0))
    }

    fun cachedHome(session: EmbySession): HomeLoadResult? {
        val key = accountKey(session)
        val continueWatching = cachedContinueWatching(session, 24)
        val libraries = cachedLibraries(session)
        val sections = mutableListOf<EmbyHomeSection>()
        if (libraries.isNotEmpty()) {
            sections.add(
                EmbyHomeSection(
                    id = "cached-my-media",
                    title = "My Media",
                    type = "mymedia",
                    viewType = "horizontal",
                    items = libraries,
                    fromServer = false
                )
            )
        }
        if (continueWatching.isNotEmpty()) {
            sections.add(
                EmbyHomeSection(
                    id = "cached-continue-watching",
                    title = "Continue Watching",
                    type = "resume",
                    viewType = "vertical",
                    items = continueWatching,
                    fromServer = false
                )
            )
        }
        // Include a bounded page of cached library items as an offline discovery row.
        val cachedItems = cachedPaged(session, null, 0, 24).items
        if (cachedItems.isNotEmpty()) {
            sections.add(
                EmbyHomeSection(
                    id = "cached-recent",
                    title = "Cached Library",
                    type = "latest",
                    viewType = "horizontal",
                    items = cachedItems,
                    fromServer = false
                )
            )
        }
        if (sections.isEmpty()) return null
        val lastSync = repository.getMeta("last_sync:$key").toLongOrNull() ?: 0L
        return HomeLoadResult(
            sections = sections,
            serverDriven = false,
            warning = if (lastSync > 0) "Showing cached content from your last Emby sync." else "Showing cached content."
        )
    }

    fun cachedHomeJson(session: EmbySession): JSONObject {
        val key = accountKey(session)
        val home = repository.getCachedHome(key)
        return home
    }

    fun offlineLibrary(session: EmbySession): JSONObject =
        repository.getOfflineLibrary(accountKey(session))

    fun offlineLibraryLocalOnly(accountKey: String): JSONObject =
        repository.getOfflineLibrary(accountKey)

    fun directories(): JSONArray = repository.getLocalDirectories()

    fun localFileCount(accountKey: String, treeUri: String): Int {
        var count = 0
        val dirs = repository.getLocalDirectories()
        for (i in 0 until dirs.length()) {
            val d = dirs.optJSONObject(i) ?: continue
            if (d.optString("treeUri") == treeUri) {
                count = d.optInt("fileCount", d.optInt("indexedCount", 0))
                break
            }
        }
        return count
    }

    fun findLocalFileForItem(accountKey: String, itemId: String): String? =
        repository.findLocalFileForItem(accountKey, itemId)
}

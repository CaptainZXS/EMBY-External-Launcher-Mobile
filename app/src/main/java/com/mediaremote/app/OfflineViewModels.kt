package com.mediaremote.app

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class OfflineDirectoryUi(
    val treeUri: String,
    val displayName: String,
    val accessible: Boolean,
    val fileCount: Int,
    val lastError: String
)

data class OfflineLocalItemUi(
    val itemId: String,
    val name: String,
    val localUri: String,
    val relativePath: String,
    val matched: Boolean,
    val verified: Boolean,
    val matchMethod: String,
    val metadataAvailable: Boolean,
    val resumeTicks: Long,
    val seriesName: String,
    val season: Int,
    val episode: Int,
    val productionYear: Int,
    val mediaType: String,
    val overview: String,
    val localSize: Long
)

data class OfflineGroupUi(val key: String, val name: String, val unmatched: Boolean, val items: List<OfflineLocalItemUi>)

data class OfflineStorageUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val autoDiscoveryEnabled: Boolean = true,
    val localServerLabel: String = "Local Emby server: not detected on this device.",
    val localServerMatches: Boolean = false,
    val directories: List<OfflineDirectoryUi> = emptyList(),
    val localFileCount: Int = 0,
    val matchedCount: Int = 0,
    val unmatchedCount: Int = 0,
    val cachedItemCount: Int = 0,
    val pendingPlaybackCount: Int = 0,
    val artworkCacheBytes: Long = 0,
    val databaseBytes: Long = 0,
    val lastScanAt: Long = 0,
    val lastSyncAt: Long = 0,
    val accessError: String = "",
    val databaseError: String = "",
    val message: String = ""
)

class OfflineStorageViewModel(private val container: AppContainer) : ViewModel() {
    private val repository = container.launcherRepository
    private val preferences = container.launcherPreferences
    private val _state = MutableStateFlow(OfflineStorageUiState(autoDiscoveryEnabled = preferences.autoDiscoveryEnabled))
    val state: StateFlow<OfflineStorageUiState> = _state.asStateFlow()

    /**
     * Serializes mutating local-storage operations so concurrent snapshots
     * never clobber busy/message. Must be initialized before [init] calls
     * [refresh], because viewModelScope uses Dispatchers.Main.immediate and
     * starts the coroutine inline on the main thread.
     */
    private val mutationMutex = Mutex()

    init { refresh() }

    private fun accountKey(): String {
        val session = container.sessionStore.activeSession()
        return if (session != null && session.serverId.isNotBlank() && session.userId.isNotBlank()) {
            repository.accountKey(session.serverId, session.userId)
        } else "local|local"
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val snapshot = withContext(Dispatchers.IO) { buildSnapshot() }
                    _state.update { snapshot }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        busy = false,
                        message = e.message.orEmpty().ifBlank { "Could not refresh offline storage." }
                    )
                }
            }
        }
    }

    private fun buildSnapshot(): OfflineStorageUiState {
        val dirs = mutableListOf<OfflineDirectoryUi>()
        val directoryArray = repository.getLocalDirectories()
        for (i in 0 until directoryArray.length()) {
            val d = directoryArray.optJSONObject(i) ?: continue
            dirs.add(
                OfflineDirectoryUi(
                    treeUri = d.optString("treeUri"),
                    displayName = d.optString("displayName").ifBlank { "Selected folder" },
                    accessible = d.optBoolean("accessible", true),
                    fileCount = d.optInt("fileCount", d.optInt("indexedCount", 0)),
                    lastError = d.optString("lastError")
                )
            )
        }
        val offline = repository.getOfflineLibrary(accountKey())
        val stats = offline.optJSONObject("stats") ?: JSONObject()
        val local = try {
            if (preferences.lastLocalServerJson.isBlank()) JSONObject().put("detected", false)
            else JSONObject(preferences.lastLocalServerJson)
        } catch (_: Exception) { JSONObject().put("detected", false) }
        val detected = local.optBoolean("detected", false)
        val matches = local.optBoolean("matchesSavedServer", false)
        val serverLabel = if (detected) {
            "Local Emby server: ${local.optString("serverName", "Emby")} at ${local.optString("url", "127.0.0.1")} " +
                if (matches) "(same server as your saved account)" else "(different server — credentials are not shared automatically)"
        } else {
            "Local Emby server: not detected on this device."
        }
        return OfflineStorageUiState(
            loading = false,
            busy = false,
            autoDiscoveryEnabled = preferences.autoDiscoveryEnabled,
            localServerLabel = serverLabel,
            localServerMatches = matches,
            directories = dirs,
            localFileCount = stats.optInt("localFileCount"),
            matchedCount = stats.optInt("matchedCount"),
            unmatchedCount = stats.optInt("unmatchedCount"),
            cachedItemCount = stats.optInt("cachedItemCount"),
            pendingPlaybackCount = stats.optInt("pendingPlaybackCount"),
            artworkCacheBytes = stats.optLong("artworkCacheBytes"),
            databaseBytes = stats.optLong("databaseBytes"),
            lastScanAt = stats.optLong("lastScanAt"),
            lastSyncAt = stats.optLong("lastSyncAt"),
            accessError = stats.optString("accessError"),
            databaseError = stats.optString("databaseError")
        )
    }

    fun setAutoDiscovery(enabled: Boolean) {
        preferences.autoDiscoveryEnabled = enabled
        _state.value = _state.value.copy(autoDiscoveryEnabled = enabled, message = if (enabled) "Automatic server detection enabled." else "Automatic server detection disabled.")
    }

    fun addDirectory(context: android.content.Context, treeUri: Uri, displayName: String, replaceUri: String? = null) {
        viewModelScope.launch {
            mutationMutex.withLock {
            _state.update { it.copy(busy = true, message = "Indexing folder…") }
            val snapshot = withContext(Dispatchers.IO) {
                try {
                    try {
                        context.contentResolver.takePersistableUriPermission(
                            treeUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) { }
                    if (!replaceUri.isNullOrBlank() && replaceUri != treeUri.toString()) {
                        repository.removeLocalDirectory(replaceUri)
                        try {
                            if (replaceUri.startsWith("content://")) {
                                context.contentResolver.releasePersistableUriPermission(
                                    Uri.parse(replaceUri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            }
                        } catch (_: Exception) { }
                    }
                    repository.addLocalDirectory(treeUri.toString(), displayName.ifBlank { "Selected folder" })
                    container.localIndexer.indexDirectory(treeUri.toString())
                    container.localIndexer.rebuildMappings(accountKey())
                } catch (_: Exception) { }
                buildSnapshot().copy(message = "Folder added and indexed.")
            }
            _state.update { snapshot }
            }
        }
    }

    fun removeDirectory(context: android.content.Context, treeUri: String) {
        viewModelScope.launch {
            mutationMutex.withLock {
            _state.update { it.copy(busy = true, message = "Removing folder…") }
            val snapshot = withContext(Dispatchers.IO) {
                repository.removeLocalDirectory(treeUri)
                try {
                    if (treeUri.startsWith("content://")) {
                        context.contentResolver.releasePersistableUriPermission(
                            Uri.parse(treeUri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                } catch (_: Exception) { }
                buildSnapshot().copy(message = "Folder removed.")
            }
            _state.update { snapshot }
            }
        }
    }

    fun rescan() {
        if (_state.value.busy) return
        viewModelScope.launch {
            mutationMutex.withLock {
            _state.update { it.copy(busy = true, message = "Rescanning folders…") }
            val snapshot = withContext(Dispatchers.IO) {
                try {
                    val key = accountKey()
                    container.localIndexer.indexAppAccessibleMediaFolders()
                    container.localIndexer.rescanAll(key)
                    val local = container.localServerDetector.detectJson(container.sessionStore.activeSession()?.serverId.orEmpty())
                    preferences.lastLocalServerJson = local.toString()
                    preferences.lastLocalServerCheckAt = System.currentTimeMillis()
                } catch (_: Exception) { }
                buildSnapshot().copy(message = "Rescan complete.")
            }
            _state.update { snapshot }
            }
        }
    }

    fun detectLocalServer() {
        viewModelScope.launch {
            val local = withContext(Dispatchers.IO) {
                container.localServerDetector.detectJson(container.sessionStore.activeSession()?.serverId.orEmpty())
            }
            preferences.lastLocalServerJson = local.toString()
            preferences.lastLocalServerCheckAt = System.currentTimeMillis()
            refresh()
        }
    }

    fun clearMessage() { _state.update { it.copy(message = "") } }
}

data class OfflineLibraryUiState(
    val loading: Boolean = true,
    val groups: List<OfflineGroupUi> = emptyList(),
    val localFileCount: Int = 0,
    val matchedCount: Int = 0,
    val unmatchedCount: Int = 0,
    val pendingPlaybackCount: Int = 0,
    val accessError: String = "",
    val message: String = ""
)

class OfflineLibraryViewModel(private val container: AppContainer) : ViewModel() {
    private val repository = container.launcherRepository
    private val _state = MutableStateFlow(OfflineLibraryUiState())
    val state: StateFlow<OfflineLibraryUiState> = _state.asStateFlow()

    /** Serializes mutating local-storage operations so concurrent snapshots never clobber busy/message. */
    private val mutationMutex = Mutex()

    init { refresh() }

    private fun accountKey(): String {
        val session = container.sessionStore.activeSession()
        return if (session != null && session.serverId.isNotBlank() && session.userId.isNotBlank()) {
            repository.accountKey(session.serverId, session.userId)
        } else "local|local"
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, message = "")
            val result = withContext(Dispatchers.IO) {
                try {
                    val offline = repository.getOfflineLibrary(accountKey())
                    val stats = offline.optJSONObject("stats") ?: JSONObject()
                    val groups = mutableListOf<OfflineGroupUi>()
                    val arr = offline.optJSONArray("groups")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val g = arr.optJSONObject(i) ?: continue
                            val items = mutableListOf<OfflineLocalItemUi>()
                            val itemArr = g.optJSONArray("items")
                            if (itemArr != null) {
                                for (j in 0 until itemArr.length()) {
                                    val it = itemArr.optJSONObject(j) ?: continue
                                    items.add(
                                        OfflineLocalItemUi(
                                            itemId = it.optString("Id"),
                                            name = it.optString("Name").ifBlank { "Local media" },
                                            localUri = it.optString("_localUri"),
                                            relativePath = it.optString("_localRelativePath"),
                                            matched = it.optBoolean("_offlineMatched", false),
                                            verified = it.optBoolean("_matchVerified", false),
                                            matchMethod = it.optString("_matchMethod"),
                                            metadataAvailable = it.optBoolean("_metadataAvailable", false),
                                            resumeTicks = it.optLong("_offlineResumeTicks", 0L),
                                            seriesName = it.optString("SeriesName"),
                                            season = it.optInt("ParentIndexNumber", 0),
                                            episode = it.optInt("IndexNumber", 0),
                                            productionYear = it.optInt("ProductionYear", 0),
                                            mediaType = it.optString("MediaType").ifBlank { "Video" },
                                            overview = it.optString("Overview"),
                                            localSize = it.optLong("_localSize", 0L)
                                        )
                                    )
                                }
                            }
                            if (items.isNotEmpty()) {
                                groups.add(
                                    OfflineGroupUi(
                                        key = g.optString("libraryId"),
                                        name = g.optString("name").ifBlank { "Offline media" },
                                        unmatched = g.optBoolean("unmatched", false),
                                        items = items
                                    )
                                )
                            }
                        }
                    }
                    OfflineLibraryUiState(
                        loading = false,
                        groups = groups,
                        localFileCount = stats.optInt("localFileCount"),
                        matchedCount = stats.optInt("matchedCount"),
                        unmatchedCount = stats.optInt("unmatchedCount"),
                        pendingPlaybackCount = stats.optInt("pendingPlaybackCount"),
                        accessError = stats.optString("accessError")
                    )
                } catch (e: Exception) {
                    OfflineLibraryUiState(loading = false, message = e.message.orEmpty().ifBlank { "Could not read local media." })
                }
            }
            _state.value = result
        }
    }
}

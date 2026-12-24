package com.mediaremote.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [ShortsMediaSource] backed by the existing authenticated Emby repository. */
class RepositoryShortsMediaSource(
    private val repository: EmbyRepository
) : ShortsMediaSource {
    override suspend fun libraries(): ApiResult<List<EmbyItem>> = repository.getViews()

    override suspend fun videoPage(
        libraryId: String,
        startIndex: Int,
        limit: Int
    ): ApiResult<EmbyPagedResult> = repository.getShortsVideoPage(libraryId, startIndex, limit)

    override suspend fun itemDetails(itemId: String): ApiResult<EmbyItem> = repository.getItem(itemId)
}

/** Observable state of the persistent Shorts index and synchronization. */
data class ShortsRepositoryState(
    val loaded: Boolean = false,
    val ownerKey: String = "",
    /** Portrait short-form entries used by the vertical Shorts feed. */
    val shorts: List<ShortsIndexEntry> = emptyList(),
    /**
     * Every persisted video entry (portrait and landscape), with the real
     * width/height/duration metadata from Emby. The horizontal video feed
     * filters this list independently from the vertical Shorts feed.
     */
    val allVideos: List<ShortsIndexEntry> = emptyList(),
    val scanning: Boolean = false,
    val progress: ShortsScanProgress = ShortsScanProgress(),
    val scanStatus: ShortsScanStatus = ShortsScanStatus.NEVER,
    val scanError: String = "",
    val lastSuccessfulScanAt: Long = 0L,
    val lastAttemptAt: Long = 0L,
    val lastScannedLibraries: Int = 0,
    val lastScannedTotalLibraries: Int = 0,
    val lastScanItems: Int = 0
) {
    val detectedCount: Int get() = shorts.size
    /** Number of indexed entries with real landscape dimensions (width > height). */
    val landscapeCount: Int
        get() = allVideos.count { entry ->
            val width = entry.width ?: return@count false
            val height = entry.height ?: return@count false
            width > height
        }
}

/**
 * Coordinates the independent Shorts detection pipeline with the existing
 * authenticated Emby session and persisted preferences.
 *
 * - The index is scoped to the active server/account owner; switching server or
 *   user clears a foreign index so media from one server is never shown for
 *   another.
 * - A single scan can run at a time; duplicate requests are rejected.
 * - Automatic scans run once per process/owner when detection is enabled, and
 *   explicit library refresh / manual rescan trigger a fresh synchronization.
 * - Scanning runs on a background dispatcher owned by the application scope, so
 *   it continues when the Shorts screen is closed.
 */
class ShortsRepository(
    private val embyRepository: EmbyRepository,
    private val store: ShortsIndexStore,
    private val preferences: AppPreferences,
    private val source: ShortsMediaSource = RepositoryShortsMediaSource(embyRepository),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
) {
    private val _state = MutableStateFlow(ShortsRepositoryState())
    val state: StateFlow<ShortsRepositoryState> = _state.asStateFlow()

    private val scanMutex = Mutex()
    private val scanLock = Any()
    private var scanJob: Job? = null
    private var autoScanOwner: String? = null

    init {
        scope.launch(ioDispatcher) {
            scanMutex.withLock { loadStateLocked() }
        }
    }

    /** Called after the active Emby account is restored or changed. */
    fun onSessionActive() {
        scope.launch(ioDispatcher) { prepareForActiveSession() }
    }

    /**
     * Ensure the index belongs to the active server/user, load persisted
     * entries, and schedule the automatic scan when enabled.
     */
    suspend fun prepareForActiveSession(): ShortsRepositoryState = withContext(ioDispatcher) {
        val session = embyRepository.activeSessionOrNull()
        if (session == null) {
            scanMutex.withLock { loadStateLocked() }
            return@withContext _state.value
        }
        val owner = ownerKey(session)
        val knownOwner = _state.value.ownerKey
        if (knownOwner.isNotBlank() && knownOwner != owner) {
            // Wait for any scan belonging to the previous owner to finish
            // cancelling before switching its index and scheduling again.
            val staleScan = synchronized(scanLock) { scanJob }
            if (staleScan != null) {
                staleScan.cancel()
                try {
                    staleScan.join()
                } catch (_: CancellationException) {
                }
            }
        }
        scanMutex.withLock {
            ensureOwnerLocked(session)
            loadStateLocked()
        }
        maybeScheduleAutoScan(owner)
        _state.value
    }

    /**
     * Run a scan now and wait for it. Returns null when no Emby session is
     * active. Safe to call from tests; UI uses [requestScan].
     */
    suspend fun scan(force: Boolean = false): ShortsScanReport? = withContext(ioDispatcher) {
        scanMutex.withLock {
            val session = embyRepository.activeSessionOrNull() ?: run {
                loadStateLocked()
                _state.update { it.copy(scanning = false) }
                return@withLock null
            }
            ensureOwnerLocked(session)
            val owner = ownerKey(session)
            val settings = preferences.shortsSettings.value
            _state.update { it.copy(
                scanning = true,
                scanStatus = ShortsScanStatus.SCANNING,
                scanError = "",
                progress = ShortsScanProgress()
            ) }
            val scanner = ShortsScanner(source, store, clock)
            val report = try {
                scanner.scan(
                    ownerKey = owner,
                    config = ShortsScanConfig(
                        aspectRatioThreshold = settings.aspectRatioThreshold,
                        maxDurationSeconds = settings.maxDurationSeconds,
                        forceReclassification = force
                    ),
                    onProgress = { progress ->
                        _state.update { it.copy(progress = progress, scanning = true) }
                    }
                )
            } finally {
                try {
                    loadStateLocked()
                } catch (_: Exception) {
                    // Keep the last known state if reloading fails.
                }
                _state.update { it.copy(scanning = false) }
            }
            report
        }
    }

    /**
     * Schedule a background scan. Returns false when a scan is already active
     * so duplicate scanning jobs are never created.
     */
    fun requestScan(force: Boolean = false): Boolean = synchronized(scanLock) {
        if (scanJob?.isActive == true) return false
        scheduleScanLocked(force)
        true
    }

    /** Re-evaluate every indexed item with a manual rescan. */
    fun requestFullRescan(): Boolean = requestScan(force = true)

    /** Called when the user enables automatic detection in Settings. */
    fun onAutoDetectEnabled() {
        val settings = preferences.shortsSettings.value
        if (!settings.autoDetect) return
        scope.launch(ioDispatcher) {
            if (embyRepository.activeSessionOrNull() == null) return@launch
            // Re-enabling automatic detection should run a fresh automatic
            // synchronization even if an earlier scan already ran this process.
            synchronized(scanLock) { autoScanOwner = null }
            prepareForActiveSession()
        }
    }

    /** Synchronize the Shorts index after an Emby library refresh (user action). */
    fun onLibraryRefreshRequested() {
        requestScan(force = false)
    }

    /** Cancel pending work and remove the index after an explicit logout. */
    fun notifyLoggedOut() {
        scope.launch(ioDispatcher) {
            scanJob?.cancel()
            scanMutex.withLock {
                try {
                    store.deleteAll()
                } catch (_: Exception) {
                }
                synchronized(scanLock) {
                    autoScanOwner = null
                }
                _state.update { ShortsRepositoryState(loaded = true) }
            }
        }
    }

    /** Reload persisted metadata (used by the Shorts settings screen). */
    fun refreshState() {
        scope.launch(ioDispatcher) {
            scanMutex.withLock { loadStateLocked() }
        }
    }

    /**
     * Reflect a favorite change persisted on the Emby server in the in-memory
     * index state so both feeds show the new state immediately without waiting
     * for the next scan (the server remains the source of truth on rescan).
     */
    fun updateUserFavorite(itemId: String, favorite: Boolean) {
        if (itemId.isBlank()) return
        _state.update { current ->
            current.copy(
                shorts = current.shorts.updateFavorite(itemId, favorite),
                allVideos = current.allVideos.updateFavorite(itemId, favorite)
            )
        }
    }

    private fun List<ShortsIndexEntry>.updateFavorite(
        itemId: String,
        favorite: Boolean
    ): List<ShortsIndexEntry> = map { entry ->
        if (entry.item.id != itemId || entry.item.userData.favorite == favorite) entry
        else entry.copy(
            item = entry.item.copy(
                userData = entry.item.userData.copy(favorite = favorite)
            )
        )
    }

    /** Clear an index that belongs to another server/user. */
    private fun ensureOwnerLocked(session: EmbySession) {
        val owner = ownerKey(session)
        val meta = try {
            store.readMeta()
        } catch (_: Exception) {
            emptyMap()
        }
        val storedOwner = meta[ShortsMetaKeys.OWNER_KEY].orEmpty()
        if (storedOwner.isNotBlank() && storedOwner != owner) {
            try {
                store.deleteAll()
            } catch (_: Exception) {
            }
            synchronized(scanLock) {
                autoScanOwner = null
            }
        }
        if (storedOwner != owner) {
            try {
                store.putMeta(mapOf(ShortsMetaKeys.OWNER_KEY to owner))
            } catch (_: Exception) {
            }
        }
    }

    private fun maybeScheduleAutoScan(owner: String) {
        if (!preferences.shortsSettings.value.autoDetect) return
        synchronized(scanLock) {
            if (autoScanOwner == owner) return
            if (scanJob?.isActive == true) {
                // A manual scan for this owner is already running.
                autoScanOwner = owner
                return
            }
            autoScanOwner = owner
            scheduleScanLocked(force = false)
        }
    }

    private fun scheduleScanLocked(force: Boolean) {
        _state.update { it.copy(scanning = true, scanError = "") }
        val job = scope.launch(ioDispatcher) {
            try {
                scan(force)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _state.update { it.copy(scanning = false) }
            } finally {
                val finishedJob = coroutineContext[Job]
                synchronized(scanLock) {
                    if (scanJob == null || scanJob === finishedJob) {
                        scanJob = null
                        _state.update { it.copy(scanning = false) }
                    }
                }
            }
        }
        scanJob = job
    }

    /** Load persisted entries and metadata into [state]. Runs on IO. */
    private fun loadStateLocked() {
        val allVideos = try {
            store.entries()
        } catch (_: Exception) {
            emptyList()
        }
        val entries = allVideos.filter { it.isShort }
        val meta = try {
            store.readMeta()
        } catch (_: Exception) {
            emptyMap()
        }
        var status = ShortsScanStatus.fromStorage(meta[ShortsMetaKeys.LAST_SCAN_STATUS])
        var scanError = meta[ShortsMetaKeys.LAST_SCAN_ERROR].orEmpty()
        if (status == ShortsScanStatus.SCANNING) {
            // A previous process died mid-scan; never present it as complete.
            status = ShortsScanStatus.INTERRUPTED
            scanError = "The previous Shorts scan was interrupted before it finished. Rescan to update the index."
            try {
                store.putMeta(
                    mapOf(
                        ShortsMetaKeys.LAST_SCAN_STATUS to status.storageValue,
                        ShortsMetaKeys.LAST_SCAN_ERROR to scanError
                    )
                )
            } catch (_: Exception) {
            }
        }
        _state.update { current ->
            current.copy(
                loaded = true,
                ownerKey = meta[ShortsMetaKeys.OWNER_KEY].orEmpty(),
                shorts = entries,
                allVideos = allVideos,
                scanStatus = status,
                scanError = scanError,
                lastSuccessfulScanAt = meta[ShortsMetaKeys.LAST_SUCCESSFUL_SCAN_AT]?.toLongOrNull() ?: 0L,
                lastAttemptAt = meta[ShortsMetaKeys.LAST_ATTEMPT_AT]?.toLongOrNull() ?: 0L,
                lastScannedLibraries = meta[ShortsMetaKeys.LAST_SCAN_LIBRARIES]?.toIntOrNull() ?: 0,
                lastScannedTotalLibraries = meta[ShortsMetaKeys.LAST_SCAN_TOTAL_LIBRARIES]?.toIntOrNull() ?: 0,
                lastScanItems = meta[ShortsMetaKeys.LAST_SCAN_ITEMS]?.toIntOrNull() ?: 0
            )
        }
    }

    companion object {
        fun ownerKey(session: EmbySession): String {
            val profile = session.profileKey.ifBlank {
                EmbySessionStore.profileKey(session.serverUrl, session.userId)
            }
            return "$profile|${session.serverId}|${session.userId}"
        }
    }
}

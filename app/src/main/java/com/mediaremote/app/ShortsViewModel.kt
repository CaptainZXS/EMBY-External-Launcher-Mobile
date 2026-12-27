package com.mediaremote.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/** One-shot UI events emitted by the Shorts feed. */
sealed interface ShortsUiEvent {
    /** The active Short ended and the feed should move to the next Short. */
    data object AdvanceToNext : ShortsUiEvent
}

/** One-shot UI events emitted by the landscape Shorts feed. */
sealed interface ShortsLandscapeUiEvent {
    /** The active landscape Short ended and the feed should move to the next Short. */
    data object AdvanceToNext : ShortsLandscapeUiEvent
}

/** One playlist shown in the landscape Add to Playlist picker. */
data class ShortsPlaylistOption(
    val id: String,
    val name: String,
    val containsItem: Boolean
)

/** State of the landscape Add to Playlist picker, backed by Emby playlists. */
data class ShortsPlaylistPickerState(
    val open: Boolean = false,
    val itemId: String? = null,
    val itemName: String = "",
    val loading: Boolean = false,
    val busy: Boolean = false,
    val playlists: List<ShortsPlaylistOption> = emptyList(),
    val message: String = "",
    val error: String = ""
)

/** Observable UI state of the Shorts feed. */
data class ShortsUiState(
    val loaded: Boolean = false,
    val items: List<ShortsIndexEntry> = emptyList(),
    /** Item at the current feed page; null with non-empty items means end page. */
    val anchorItemId: String? = null,
    val scanning: Boolean = false,
    val scanStatus: ShortsScanStatus = ShortsScanStatus.NEVER,
    val scanError: String = "",
    val scanProgress: ShortsScanProgress = ShortsScanProgress(),
    val lastSuccessfulScanAt: Long = 0L,
    val detectedCount: Int = 0,
    val autoDetect: Boolean = true,
    val maxDurationSeconds: Int = ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS,
    val aspectRatioThreshold: Double = ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD,
    val holdToSeek2x: Boolean = true,
    val holdToSeekSpeed: Float = ShortsSettings.DEFAULT_HOLD_TO_SEEK_SPEED,
    /** Full Shorts player/gesture/appearance preferences (applied immediately). */
    val settings: ShortsSettings = ShortsSettings(),
    /** Global Skip Intro setting shared with the normal player. */
    val skipIntro: SkipIntroSettings = SkipIntroSettings(),
    val feedOrder: ShortsFeedOrder = ShortsFeedOrder.RECENTLY_ADDED,
    val player: ShortsPlayerState = ShortsPlayerState(),
    /** When true, the Shorts screen shows landscape videos instead of the
     * vertical portrait Shorts feed. */
    val landscapeMode: Boolean = false,
    /** Landscape video candidates, sorted most recently indexed first. */
    val landscapeItems: List<ShortsIndexEntry> = emptyList(),
    /** Item at the current landscape feed page; null with non-empty items
     * means the end page. */
    val landscapeAnchorItemId: String? = null,
    /** Active sort tab of the independent landscape feed. */
    val landscapeFeedOrder: ShortsLandscapeFeedOrder = ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST,
    /** Seed used for deterministic Random ordering until the user reshuffles. */
    val landscapeRandomSeed: Int = 0,
    /** Transient confirmation/error shown by the landscape player. */
    val landscapeActionMessage: String = "",
    /** Add to Playlist dialog state for the landscape player. */
    val playlistPicker: ShortsPlaylistPickerState = ShortsPlaylistPickerState()
)

/**
 * ViewModel for the full-screen Shorts feed.
 *
 * Responsibilities are deliberately separated from the detection pipeline and
 * the player controller:
 *  - maps the persisted index into a periodically refreshed, sorted feed;
 *  - keeps the user's feed position across index updates/interruptions;
 *  - schedules loading only after a page settles (debounced), stops the
 *    previous Short immediately on page change, and prefetches the next one;
 *  - forwards lifecycle and user controls to the Media3 controller.
 */
class ShortsViewModel(
    private val container: AppContainer,
    initialLandscape: Boolean = false
) : ViewModel() {
    private val embyRepository = container.repository
    private val shortsRepository = container.shortsRepository
    private val preferences = container.preferences
    private val appContext = container.applicationContext

    private val _state = MutableStateFlow(
        ShortsUiState(
            autoDetect = preferences.shortsSettings.value.autoDetect,
            skipIntro = preferences.skipIntro.value,
            landscapeMode = initialLandscape
        )
    )
    val state: StateFlow<ShortsUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ShortsUiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ShortsUiEvent> = _events.asSharedFlow()

    private val _landscapeEvents = MutableSharedFlow<ShortsLandscapeUiEvent>(extraBufferCapacity = 1)
    val landscapeEvents: SharedFlow<ShortsLandscapeUiEvent> = _landscapeEvents.asSharedFlow()

    private var controller: ShortsPlaybackController? = null
    private var playerStateJob: Job? = null
    private var pendingLoadJob: Job? = null
    private var prefetchJob: Job? = null
    private var playlistLoadJob: Job? = null
    private var actionMessageJob: Job? = null

    private var screenEntered = false
    private var currentPageItemId: String? = null
    private var lastPageIndex = 0
    private var landscapePageItemId: String? = null
    private var landscapeLastPageIndex = 0
    private var landscapeItems: List<ShortsIndexEntry> = emptyList()
    private var landscapeInitialized = false
    private var landscapeUserSelectedPage = false
    private var onEndPage = false
    private var userSelectedPage = false
    private var anchorInitialized = false
    private var feedOrder: ShortsFeedOrder = ShortsFeedOrder.RECENTLY_ADDED
    private var landscapeFeedOrder: ShortsLandscapeFeedOrder = preferences.shortsLandscapeFeedOrder
    private var landscapeRandomSeed: Int = 0
    private var landscapeFeedSyncing = false
    private var landscapeSyncGuardUntilNanos = 0L

    // Complete candidate collections from the latest repository state. Feed
    // order is derived from these once per viewing session, never per render.
    private var portraitCandidates: List<ShortsIndexEntry> = emptyList()
    private var landscapeCandidates: List<ShortsIndexEntry> = emptyList()
    // Independent shuffled session state for each feed mode; each view model
    // and each mode keep their own order so one feed never overwrites another.
    private val portraitShuffleSession = ShortsFeedShuffleSession()
    private val landscapeShuffleSession = ShortsFeedShuffleSession()
    private var lastPersistedVerticalOrderIds: List<String> = emptyList()
    private var lastPersistedLandscapeOrderIds: List<String> = emptyList()

    init {
        _state.update { it.copy(landscapeFeedOrder = landscapeFeedOrder) }
        viewModelScope.launch { shortsRepository.prepareForActiveSession() }
        viewModelScope.launch {
            shortsRepository.state.collect { repoState -> applyRepositoryState(repoState) }
        }
        viewModelScope.launch {
            preferences.shortsSettings.collect { settings ->
                _state.update {
                    it.copy(
                        autoDetect = settings.autoDetect,
                        maxDurationSeconds = settings.maxDurationSeconds,
                        aspectRatioThreshold = settings.aspectRatioThreshold,
                        holdToSeek2x = settings.holdToSeek2x,
                        holdToSeekSpeed = settings.holdToSeekSpeed,
                        settings = settings
                    )
                }
            }
        }
        viewModelScope.launch {
            preferences.skipIntro.collect { skipIntro ->
                _state.update { it.copy(skipIntro = skipIntro) }
            }
        }
    }

    // ------------------------------------------------------------------ screen lifecycle

    fun onScreenEntered() {
        screenEntered = true
        // Every entry into either Shorts mode starts a fresh randomized order
        // of the complete available collection for this session.
        beginShuffleForActiveFeed()
        val session = embyRepository.activeSessionOrNull() ?: return
        ensureController(session)
        val ctrl = controller ?: return
        playerStateJob?.cancel()
        playerStateJob = viewModelScope.launch {
            ctrl.state.collect { playerState ->
                _state.update { it.copy(player = playerState) }
            }
        }
        ctrl.ensurePlayer()
        _state.update { it.copy(player = ctrl.state.value) }
        // If the feed was already loaded and this is a re-entry, resume the
        // current Short. Normal first entry is driven by the pager settling.
        if (_state.value.landscapeMode) {
            landscapePageItemId?.let { itemId ->
                if (ctrl.state.value.activeItemId != itemId) scheduleLandscapeLoad(itemId)
            }
        } else {
            currentPageItemId?.let { itemId ->
                if (ctrl.state.value.activeItemId != itemId) scheduleLoad(itemId)
            }
        }
    }

    fun onScreenLeft() {
        endHoldToSeek2x()
        screenEntered = false
        portraitShuffleSession.cancelPendingShuffle()
        landscapeShuffleSession.cancelPendingShuffle()
        landscapeFeedSyncing = false
        pendingLoadJob?.cancel()
        prefetchJob?.cancel()
        pendingLoadJob = null
        prefetchJob = null
        controller?.release()
        _state.update { it.copy(player = controller?.state?.value ?: ShortsPlayerState()) }
    }

    fun onHostPaused() {
        endHoldToSeek2x()
        controller?.pauseForHost()
    }

    fun onHostResumed() {
        controller?.resumeAfterHost()
        if (!screenEntered) return
        val player = controller?.state?.value ?: return
        // If playback reached the end while the host was backgrounded, finish
        // that transition now instead of leaving the feed on a finished item.
        val endedItemId = player.activeItemId ?: return
        if (!player.ended || player.error != null) return
        if (_state.value.landscapeMode && landscapePageItemId == endedItemId) {
            if (landscapeItems.size <= 1) {
                controller?.restartCurrent()
            } else {
                handleLandscapePlaybackEnded(endedItemId)
            }
        } else if (_state.value.items.size <= 1) {
            controller?.restartCurrent()
        } else {
            handlePlaybackEnded(endedItemId)
        }
    }

    // ------------------------------------------------------------------ pager callbacks

    /**
     * Called whenever the pager's current page changes (including mid-swipe).
     * Stops the previous Short immediately so audio never overlaps and rapid
     * swiping does not create playback sessions.
     */
    fun onPageChanged(index: Int, itemId: String?) {
        userSelectedPage = true
        lastPageIndex = index.coerceAtLeast(0)
        currentPageItemId = itemId
        onEndPage = itemId == null && _state.value.items.isNotEmpty()
        if (itemId != null) preferences.shortsLastItemId = itemId
        _state.update { it.copy(anchorItemId = itemId) }

        val activeId = controller?.state?.value?.activeItemId
        val pageChangedAway = itemId == null || (activeId != null && activeId != itemId)
        if (pageChangedAway) {
            endHoldToSeek2x()
            cancelPendingLoads()
            controller?.stopForPageSwitch()
        } else if (activeId == null) {
            // Swiping through pages before the settled load starts.
            cancelPendingLoads()
        }
    }

    /**
     * Called when the pager finishes scrolling onto [index]. Loading is
     * debounced briefly so quick successive swipes never start extra sessions.
     */
    fun onPageSettled(index: Int, itemId: String?) {
        userSelectedPage = true
        lastPageIndex = index.coerceAtLeast(0)
        currentPageItemId = itemId
        onEndPage = itemId == null && _state.value.items.isNotEmpty()
        if (itemId != null) preferences.shortsLastItemId = itemId
        _state.update { it.copy(anchorItemId = itemId) }
        cancelPendingLoads()
        if (!screenEntered) return
        if (itemId == null) {
            endHoldToSeek2x()
            controller?.stopForPageSwitch()
            return
        }
        scheduleLoad(itemId)
    }

    // ------------------------------------------------------------------ controls

    fun togglePlayPause() {
        controller?.togglePlayPause()
    }

    fun toggleMute() {
        controller?.toggleMute()
    }

    /** Tap-and-hold fast-forward (right side) or rewind (left side) while the setting is enabled. */
    fun beginHoldToSeek2x(onRightSide: Boolean = true) {
        val state = _state.value
        if (!state.holdToSeek2x) return
        if (onRightSide) {
            controller?.beginFastForward2x(state.holdToSeekSpeed)
        } else {
            controller?.beginRewind(state.holdToSeekSpeed)
        }
    }

    /** End temporary speed/rewind before a page switch or interruption. */
    fun endHoldToSeek2x() {
        controller?.endFastForward2x()
        controller?.endRewind()
    }

    fun smartChaptersFor(itemId: String?): List<SmartChapter> {
        val session = activeSmartSession() ?: return emptyList()
        if (itemId == null) return emptyList()
        val engine = container.smartChapters
        if (!engine.settings.value.enabled) return emptyList()
        val accountKey = container.launcherRepository.accountKey(session.serverId, session.userId)
        return engine.chapters(accountKey, itemId)
    }

    fun ensureSmartChapters(itemId: String?) {
        if (itemId == null) return
        val engine = container.smartChapters
        if (!engine.settings.value.enabled || !engine.settings.value.autoAnalyze) return
        val session = activeSmartSession() ?: return
        engine.ensureAnalyzed(session, itemId, null)
    }

    fun seekToChapter(targetMs: Long) {
        controller?.seekTo(targetMs)
    }

    fun addManualSmartChapter(itemId: String, title: String, startMs: Long): SmartChapter? {
        val session = activeSmartSession() ?: return null
        val accountKey = container.launcherRepository.accountKey(session.serverId, session.userId)
        return container.smartChapters.addManualChapter(accountKey, itemId, title, startMs)
    }

    fun deleteSmartChapter(itemId: String, chapterId: String) {
        val session = activeSmartSession() ?: return
        val accountKey = container.launcherRepository.accountKey(session.serverId, session.userId)
        container.smartChapters.deleteChapter(accountKey, itemId, chapterId)
    }

    private fun activeSmartSession(): EmbySession? =
        embyRepository.activeSessionOrNull()

    fun retry() {
        controller?.retry()
    }

    /** Manual full reclassification from the empty state or end page. */
    fun rescan() {
        shortsRepository.requestFullRescan()
    }

    /** Switches between the vertical portrait Shorts feed and the horizontal
     *  landscape video feed. The shared playback controller is stopped so the
     *  current item does not keep playing across the mode switch. */
    fun setLandscapeMode(enabled: Boolean) {
        val changed = _state.value.landscapeMode != enabled
        _state.update { it.copy(landscapeMode = enabled) }
        cancelPendingLoads()
        controller?.stopForPageSwitch()
        if (changed && screenEntered) beginShuffleForActiveFeed()
    }

    /** Called whenever the landscape pager's current page changes
     *  (including mid-swipe). Stops the previous Short immediately so audio
     *  never overlaps and rapid swiping does not create playback sessions. */
    fun onLandscapePageChanged(index: Int, itemId: String?) {
        // Programmatic pager repositioning during a sort change must not stop
        // the active playback session or emit a new feed anchor. The short grace
        // window covers any snapshotFlow emissions that lag behind scrollToPage.
        if (landscapeFeedSyncing || System.nanoTime() < landscapeSyncGuardUntilNanos) return
        landscapeUserSelectedPage = true
        landscapeLastPageIndex = index.coerceAtLeast(0)
        landscapePageItemId = itemId
        if (itemId != null) preferences.shortsLastLandscapeItemId = itemId
        _state.update { it.copy(landscapeAnchorItemId = itemId) }

        val activeId = controller?.state?.value?.activeItemId
        val pageChangedAway = itemId == null || (activeId != null && activeId != itemId)
        if (pageChangedAway) {
            endHoldToSeek2x()
            cancelPendingLoads()
            controller?.stopForPageSwitch()
        } else if (activeId == null) {
            cancelPendingLoads()
        }
    }

    /** Called when the landscape pager finishes scrolling onto [index].
     *  Loading is debounced briefly so quick successive swipes never start
     *  extra playback sessions. */
    fun onLandscapePageSettled(index: Int, itemId: String?) {
        if (landscapeFeedSyncing) return
        landscapeUserSelectedPage = true
        landscapeLastPageIndex = index.coerceAtLeast(0)
        landscapePageItemId = itemId
        if (itemId != null) preferences.shortsLastLandscapeItemId = itemId
        _state.update { it.copy(landscapeAnchorItemId = itemId) }
        cancelPendingLoads()
        if (!screenEntered) return
        if (itemId == null) {
            controller?.stopForPageSwitch()
            return
        }
        scheduleLandscapeLoad(itemId)
    }

    /** Advances to the next landscape Short when the active Short ends. */
    fun handleLandscapePlaybackEnded(itemId: String): Boolean {
        val items = landscapeItems
        if (items.size <= 1) return false
        val index = items.indexOfFirst { it.item.id == itemId }
        if (index < 0) return true
        _landscapeEvents.tryEmit(ShortsLandscapeUiEvent.AdvanceToNext)
        return true
    }

    fun setFeedOrder(order: ShortsFeedOrder) {
        if (feedOrder == order) return
        feedOrder = order
        val sorted = ShortsFeedSorter.sort(_state.value.items, order)
        _state.update { it.copy(feedOrder = order, items = sorted, anchorItemId = currentPageItemId) }
    }

    // ------------------------------------------------------------------ landscape feed actions

    /** True while the landscape pager is being repositioned after a sort change. */
    val isLandscapeFeedSyncing: Boolean get() = landscapeFeedSyncing

    /** Ends sort repositioning and reconciles the anchor without restarting playback. */
    fun endLandscapeFeedSync() {
        landscapeFeedSyncing = false
        landscapeSyncGuardUntilNanos = System.nanoTime() + LANDSCAPE_SYNC_GUARD_NANOS
        val anchor = landscapePageItemId ?: return
        val index = landscapeItems.indexOfFirst { it.item.id == anchor }
        if (index < 0) return
        landscapeLastPageIndex = index
        val ctrl = controller
        if (screenEntered && ctrl != null && ctrl.state.value.activeItemId != anchor) {
            scheduleLandscapeLoad(anchor)
        }
    }

    /**
     * Changes the landscape sorting tab. Date added sorts by Emby's DateCreated;
     * selecting Random generates a fresh shuffle seed (and tapping Random again
     * reshuffles). The current anchor stays active through the reorder.
     */
    fun setLandscapeOrder(order: ShortsLandscapeFeedOrder) {
        val reshuffle = order == ShortsLandscapeFeedOrder.RANDOM
        if (landscapeFeedOrder == order && !reshuffle) return
        val seed = if (reshuffle) Random.nextInt() else landscapeRandomSeed
        // Suppress intermediate pager callbacks while the pager repositions to
        // the same anchor in the newly sorted list.
        landscapeFeedSyncing = true
        landscapeFeedOrder = order
        landscapeRandomSeed = seed
        preferences.shortsLandscapeFeedOrder = order
        landscapeItems = when (order) {
            ShortsLandscapeFeedOrder.RANDOM -> {
                // Manual reshuffle from the sort tab: fresh random order that
                // never immediately repeats the current one.
                landscapeShuffleSession.reshuffle(landscapeCandidates)
            }
            ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST,
            ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST -> {
                val sorted = ShortsFeedSorter.sortLandscape(
                    landscapeCandidates,
                    preferences.landscapeAspectRatioThreshold,
                    order
                )
                landscapeShuffleSession.applyOrder(landscapeCandidates, sorted)
            }
        }
        persistLandscapeShuffleOrder()
        _state.update {
            it.copy(
                landscapeItems = landscapeItems,
                landscapeFeedOrder = order,
                landscapeRandomSeed = seed,
                landscapeAnchorItemId = landscapePageItemId
            )
        }
    }

    /** Toggle the active landscape item's Emby favorite status. */
    fun toggleLandscapeFavorite(itemId: String) {
        if (itemId.isBlank()) return
        val entry = landscapeItems.firstOrNull { it.item.id == itemId } ?: return
        val target = !entry.item.userData.favorite
        viewModelScope.launch {
            when (val result = embyRepository.setFavorite(itemId, target)) {
                is ApiResult.Success -> {
                    shortsRepository.updateUserFavorite(itemId, target)
                    showLandscapeActionMessage(
                        if (target) "Added to favorites" else "Removed from favorites"
                    )
                }
                is ApiResult.Error -> showLandscapeActionMessage(
                    result.message.ifBlank { "Could not update favorites on Emby." }
                )
            }
        }
    }

    /** Open the Emby playlist picker for a landscape video. */
    fun openPlaylistPicker(itemId: String) {
        val entry = landscapeItems.firstOrNull { it.item.id == itemId } ?: return
        playlistLoadJob?.cancel()
        _state.update {
            it.copy(
                playlistPicker = ShortsPlaylistPickerState(
                    open = true,
                    itemId = itemId,
                    itemName = entry.item.name,
                    loading = true
                )
            )
        }
        playlistLoadJob = viewModelScope.launch {
            when (val result = embyRepository.getPlaylists()) {
                is ApiResult.Error -> _state.update {
                    it.copy(playlistPicker = it.playlistPicker.copy(
                        loading = false,
                        error = result.message.ifBlank { "Could not load playlists from Emby." }
                    ))
                }
                is ApiResult.Success -> {
                    val playlists = result.value.take(24)
                    val options = coroutineScope {
                        playlists.map { playlist ->
                            async {
                                val ids = embyRepository.getPlaylistItemIds(playlist.id)
                                    .getOrNull().orEmpty()
                                ShortsPlaylistOption(
                                    id = playlist.id,
                                    name = playlist.name,
                                    containsItem = itemId in ids
                                )
                            }
                        }.awaitAll()
                    }
                    _state.update {
                        it.copy(playlistPicker = it.playlistPicker.copy(
                            loading = false,
                            playlists = options
                        ))
                    }
                }
            }
        }
    }

    fun closePlaylistPicker() {
        playlistLoadJob?.cancel()
        playlistLoadJob = null
        _state.update { it.copy(playlistPicker = ShortsPlaylistPickerState()) }
    }

    fun addItemToPlaylist(playlistId: String) {
        val picker = _state.value.playlistPicker
        val itemId = picker.itemId ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(playlistPicker = it.playlistPicker.copy(busy = true, error = "", message = ""))
            }
            when (val result = embyRepository.addToPlaylist(playlistId, itemId)) {
                is ApiResult.Success -> {
                    _state.update { current ->
                        val name = current.playlistPicker.playlists
                            .firstOrNull { it.id == playlistId }?.name.orEmpty()
                        current.copy(
                            playlistPicker = current.playlistPicker.copy(
                                busy = false,
                                playlists = current.playlistPicker.playlists.map { option ->
                                    if (option.id == playlistId) option.copy(containsItem = true)
                                    else option
                                },
                                message = if (name.isNotBlank()) "Added to $name" else "Added to playlist"
                            )
                        )
                    }
                    showLandscapeActionMessage("Added to playlist")
                }
                is ApiResult.Error -> _state.update {
                    it.copy(playlistPicker = it.playlistPicker.copy(
                        busy = false,
                        error = result.message.ifBlank { "Could not add to playlist on Emby." }
                    ))
                }
            }
        }
    }

    fun createPlaylistAndAdd(name: String) {
        val itemId = _state.value.playlistPicker.itemId ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(playlistPicker = it.playlistPicker.copy(busy = true, error = "", message = ""))
            }
            when (val result = embyRepository.createPlaylist(name, itemId)) {
                is ApiResult.Success -> {
                    _state.update { current ->
                        current.copy(playlistPicker = current.playlistPicker.copy(
                            busy = false,
                            playlists = current.playlistPicker.playlists +
                                ShortsPlaylistOption(result.value.id, result.value.name, true),
                            message = "Created ${result.value.name}"
                        ))
                    }
                    showLandscapeActionMessage("Created playlist")
                }
                is ApiResult.Error -> _state.update {
                    it.copy(playlistPicker = it.playlistPicker.copy(
                        busy = false,
                        error = result.message.ifBlank { "Could not create the playlist on Emby." }
                    ))
                }
            }
        }
    }

    fun clearLandscapeActionMessage() {
        actionMessageJob?.cancel()
        actionMessageJob = null
        _state.update { it.copy(landscapeActionMessage = "") }
    }

    private fun showLandscapeActionMessage(message: String) {
        actionMessageJob?.cancel()
        _state.update { it.copy(landscapeActionMessage = message) }
        actionMessageJob = viewModelScope.launch {
            delay(LANDSCAPE_MESSAGE_MS)
            _state.update { current ->
                if (current.landscapeActionMessage == message) {
                    current.copy(landscapeActionMessage = "")
                } else current
            }
        }
    }

    fun playerForView() = controller?.currentPlayer()

    fun currentPositionMs(): Long = controller?.currentPositionMs() ?: 0L

    fun durationMs(): Long = controller?.durationMs() ?: 0L

    // ------------------------------------------------------------------ internals

    private fun ensureController(session: EmbySession) {
        if (controller != null) return
        val ctrl = ShortsPlaybackController(
            context = appContext,
            repository = embyRepository,
            preferences = preferences,
            session = session,
            deviceId = container.deviceId,
            deviceName = container.deviceName,
            scope = viewModelScope
        )
        ctrl.onPlaybackEnded = { itemId ->
            // Portrait and landscape feeds share one playback controller, so
            // the ended callback must route to the active feed.
            if (_state.value.landscapeMode && landscapePageItemId == itemId) {
                handleLandscapePlaybackEnded(itemId)
            } else {
                handlePlaybackEnded(itemId)
            }
        }
        controller = ctrl
        _state.update { it.copy(player = ctrl.state.value) }
    }

    private fun handlePlaybackEnded(itemId: String): Boolean {
        val items = _state.value.items
        if (items.size <= 1) return false // loop the single Short in the same session
        val index = items.indexOfFirst { it.item.id == itemId }
        if (index < 0) return true
        _events.tryEmit(ShortsUiEvent.AdvanceToNext)
        return true
    }

    private fun scheduleLoad(itemId: String) {
        pendingLoadJob?.cancel()
        prefetchJob?.cancel()
        pendingLoadJob = viewModelScope.launch {
            delay(LOAD_SETTLE_DEBOUNCE_MS)
            if (!screenEntered || currentPageItemId != itemId) return@launch
            val entry = _state.value.items.firstOrNull { it.item.id == itemId } ?: return@launch
            val ctrl = controller ?: return@launch
            // Already active for this item (loading, playing, paused or showing
            // an error with Retry): never restart it implicitly.
            if (ctrl.state.value.activeItemId == itemId) return@launch
            ctrl.load(entry)
            schedulePrefetchNext(itemId)
        }
    }

    private fun schedulePrefetchNext(itemId: String) {
        prefetchJob?.cancel()
        val items = _state.value.items
        if (items.size <= 1) return
        val index = items.indexOfFirst { it.item.id == itemId }
        if (index < 0) return
        val nextIndex = if (index + 1 < items.size) index + 1 else 0
        val nextId = items[nextIndex].item.id
        prefetchJob = viewModelScope.launch {
            delay(PREFETCH_DELAY_MS)
            if (!screenEntered || currentPageItemId != itemId) return@launch
            controller?.prefetch(nextId)
        }
    }

    private fun cancelPendingLoads() {
        pendingLoadJob?.cancel()
        pendingLoadJob = null
        prefetchJob?.cancel()
        prefetchJob = null
    }

    private fun scheduleLandscapeLoad(itemId: String) {
        pendingLoadJob?.cancel()
        prefetchJob?.cancel()
        pendingLoadJob = viewModelScope.launch {
            delay(LOAD_SETTLE_DEBOUNCE_MS)
            if (!screenEntered || landscapePageItemId != itemId) return@launch
            val entry = landscapeItems.firstOrNull { it.item.id == itemId } ?: return@launch
            val ctrl = controller ?: return@launch
            // Already active for this item: never restart it implicitly.
            if (ctrl.state.value.activeItemId == itemId) return@launch
            ctrl.load(entry)
            schedulePrefetchLandscapeNext(itemId)
        }
    }

    private fun schedulePrefetchLandscapeNext(itemId: String) {
        prefetchJob?.cancel()
        val items = landscapeItems
        if (items.size <= 1) return
        val index = items.indexOfFirst { it.item.id == itemId }
        if (index < 0) return
        val nextIndex = if (index + 1 < items.size) index + 1 else 0
        val nextId = items[nextIndex].item.id
        prefetchJob = viewModelScope.launch {
            delay(PREFETCH_DELAY_MS)
            if (!screenEntered || landscapePageItemId != itemId) return@launch
            controller?.prefetch(nextId)
        }
    }

    private fun applyRepositoryState(repoState: ShortsRepositoryState) {
        // Keep the complete candidate collection from the persistent index.
        // Portrait and landscape feeds filter independently and never share
        // candidate pools or session order.
        portraitCandidates = ShortsFeedSorter.sort(repoState.shorts, feedOrder)
        landscapeCandidates = ShortsFeedSorter.sortLandscape(
            repoState.allVideos.ifEmpty { repoState.shorts },
            preferences.landscapeAspectRatioThreshold,
            ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST
        )
        val portraitItems = resolvePortraitItems()
        landscapeItems = resolveLandscapeItems()
        reconcilePortraitAnchor(portraitItems)
        reconcileLandscapeAnchor(landscapeItems)
        _state.update { current ->
            current.copy(
                loaded = repoState.loaded,
                items = portraitItems,
                anchorItemId = currentPageItemId,
                landscapeItems = landscapeItems,
                landscapeAnchorItemId = landscapePageItemId,
                landscapeFeedOrder = landscapeFeedOrder,
                landscapeRandomSeed = landscapeRandomSeed,
                scanning = repoState.scanning,
                scanStatus = repoState.scanStatus,
                scanError = repoState.scanError,
                scanProgress = repoState.progress,
                lastSuccessfulScanAt = repoState.lastSuccessfulScanAt,
                detectedCount = portraitItems.size,
                player = controller?.state?.value ?: current.player
            )
        }
    }

    // ------------------------------------------------------------------ session shuffle

    /** Starts a fresh randomized order for the feed that is being opened. */
    private fun beginShuffleForActiveFeed() {
        if (_state.value.landscapeMode) {
            beginLandscapeShuffleSession()
        } else {
            beginPortraitShuffleSession()
        }
    }

    private fun beginPortraitShuffleSession() {
        val entries = portraitShuffleSession.beginSession(
            candidates = portraitCandidates,
            previousOrderIds = preferences.shortsLastVerticalShuffleOrder
        )
        persistVerticalShuffleOrder()
        reconcilePortraitAnchor(entries)
        _state.update {
            it.copy(
                items = entries,
                anchorItemId = currentPageItemId
            )
        }
    }

    private fun beginLandscapeShuffleSession() {
        // Each open of Horizontal Shorts starts on the Randomized order tab
        // with a fresh session seed; the persisted tab preference is left
        // untouched until the user selects a sort order explicitly.
        landscapeFeedOrder = ShortsLandscapeFeedOrder.RANDOM
        landscapeRandomSeed = Random.nextInt()
        val entries = landscapeShuffleSession.beginSession(
            candidates = landscapeCandidates,
            previousOrderIds = preferences.shortsLastLandscapeShuffleOrder
        )
        persistLandscapeShuffleOrder()
        landscapeItems = entries
        reconcileLandscapeAnchor(entries)
        _state.update {
            it.copy(
                landscapeItems = landscapeItems,
                landscapeAnchorItemId = landscapePageItemId,
                landscapeFeedOrder = landscapeFeedOrder,
                landscapeRandomSeed = landscapeRandomSeed
            )
        }
    }

    private fun resolvePortraitItems(): List<ShortsIndexEntry> {
        if (!portraitShuffleSession.active) return portraitCandidates
        val entries = portraitShuffleSession.refresh(portraitCandidates)
        persistVerticalShuffleOrder()
        return entries
    }

    private fun resolveLandscapeItems(): List<ShortsIndexEntry> {
        if (!landscapeShuffleSession.active) {
            return ShortsFeedSorter.sortLandscape(
                landscapeCandidates,
                preferences.landscapeAspectRatioThreshold,
                landscapeFeedOrder,
                landscapeRandomSeed
            )
        }
        if (landscapeFeedOrder != ShortsLandscapeFeedOrder.RANDOM) {
            // Explicit date-added tabs keep their documented ordering when the
            // index gains new videos; only the shuffled session is frozen.
            val sorted = ShortsFeedSorter.sortLandscape(
                landscapeCandidates,
                preferences.landscapeAspectRatioThreshold,
                landscapeFeedOrder
            )
            if (sorted.isNotEmpty()) {
                landscapeShuffleSession.applyOrder(landscapeCandidates, sorted)
            }
            persistLandscapeShuffleOrder()
            return sorted
        }
        val entries = landscapeShuffleSession.refresh(landscapeCandidates)
        persistLandscapeShuffleOrder()
        return entries
    }

    private fun persistVerticalShuffleOrder() {
        val ids = portraitShuffleSession.orderIds
        if (!portraitShuffleSession.pendingFreshShuffle &&
            ids.isNotEmpty() &&
            ids != lastPersistedVerticalOrderIds
        ) {
            lastPersistedVerticalOrderIds = ids
            preferences.shortsLastVerticalShuffleOrder = ids
        }
    }

    private fun persistLandscapeShuffleOrder() {
        val ids = landscapeShuffleSession.orderIds
        if (!landscapeShuffleSession.pendingFreshShuffle &&
            ids.isNotEmpty() &&
            ids != lastPersistedLandscapeOrderIds
        ) {
            lastPersistedLandscapeOrderIds = ids
            preferences.shortsLastLandscapeShuffleOrder = ids
        }
    }

    private fun reconcilePortraitAnchor(items: List<ShortsIndexEntry>) {
        if (items.isEmpty()) {
            if (controller?.state?.value?.activeItemId != null) {
                cancelPendingLoads()
                controller?.stopForPageSwitch()
            }
            currentPageItemId = null
            lastPageIndex = 0
            anchorInitialized = false
            userSelectedPage = false
            onEndPage = false
            return
        }
        val preferred = currentPageItemId?.takeIf { id -> items.any { it.item.id == id } }
            ?: preferences.shortsLastItemId.takeIf { id -> id.isNotBlank() && items.any { it.item.id == id } }
        val index = when {
            preferred != null -> items.indexOfFirst { it.item.id == preferred }
            anchorInitialized -> lastPageIndex.coerceIn(0, items.lastIndex)
            else -> 0
        }
        currentPageItemId = items[index].item.id
        lastPageIndex = index
        anchorInitialized = true
        onEndPage = false
    }

    private fun reconcileLandscapeAnchor(items: List<ShortsIndexEntry>) {
        if (items.isEmpty()) {
            landscapePageItemId = null
            landscapeLastPageIndex = 0
            landscapeInitialized = false
            return
        }
        val preferred = landscapePageItemId?.takeIf { id -> items.any { it.item.id == id } }
            ?: preferences.shortsLastLandscapeItemId.takeIf { id ->
                id.isNotBlank() && items.any { it.item.id == id }
            }
        val index = when {
            preferred != null -> items.indexOfFirst { it.item.id == preferred }
            landscapeInitialized -> landscapeLastPageIndex.coerceIn(0, items.lastIndex)
            else -> 0
        }
        landscapePageItemId = items[index].item.id
        landscapeLastPageIndex = index
        landscapeInitialized = true
    }

    override fun onCleared() {
        pendingLoadJob?.cancel()
        prefetchJob?.cancel()
        playlistLoadJob?.cancel()
        actionMessageJob?.cancel()
        playerStateJob?.cancel()
        controller?.release()
        controller = null
        super.onCleared()
    }

    companion object {
        private const val LOAD_SETTLE_DEBOUNCE_MS = 140L
        private const val PREFETCH_DELAY_MS = 450L
        private const val LANDSCAPE_MESSAGE_MS = 2200L
        private const val LANDSCAPE_SYNC_GUARD_NANOS = 350L * 1_000_000L
    }
}

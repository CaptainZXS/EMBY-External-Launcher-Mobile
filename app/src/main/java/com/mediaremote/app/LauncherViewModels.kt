package com.mediaremote.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Launcher / authentication
// ---------------------------------------------------------------------------

data class AuthUiState(
    val busy: Boolean = false,
    val discovering: Boolean = false,
    val discoveredServers: List<EmbyServerInfo> = emptyList(),
    val discoveryMessage: String = "",
    val selectedServer: EmbyServerInfo? = null,
    val prefillUsername: String = "",
    val rememberMe: Boolean = true,
    val error: String = "",
    val notice: String = "",
    val standaloneServers: List<EmbyServerInfo> = emptyList(),
    val standaloneScanning: Boolean = false,
    val standaloneMessage: String = ""
)

class LauncherViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as EmbyLauncherApp
    private val repository = app.container.repository
    private val shortsRepository = app.container.shortsRepository
    private val preferences = app.container.preferences

    val sessionState: StateFlow<SessionState> = repository.sessionState

    val hasLocalServerSession: Boolean
        get() = app.container.sessionStore.profiles()
            .any { it.optBoolean("isLocalServer", false) && it.optBoolean("hasSession", false) }
    val hasEmbyServerSession: Boolean
        get() = app.container.sessionStore.profiles()
            .any { !it.optBoolean("isLocalServer", false) && it.optBoolean("hasSession", false) }

    /** Persisted Shorts settings; drives navigation visibility without waiting for Settings. */
    val shortsSettings: StateFlow<ShortsSettings> = preferences.shortsSettings

    /** Real indexed content counts used by the floating Home feed buttons. */
    val shortsRepositoryState: StateFlow<ShortsRepositoryState> = shortsRepository.state

    private val _auth = MutableStateFlow(AuthUiState(rememberMe = preferences.rememberMeEnabled))
    val auth: StateFlow<AuthUiState> = _auth.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var reconnectJob: Job? = null
    private var signOutJob: Job? = null
    private var rememberedRestoreAttempted = false

    init {
        // If the standalone local server is configured, start it in the
        // foreground service and prefer its saved session so app launch opens
        // Home directly, skipping the startup connection wizard.
        val manager = com.mediaremote.app.server.ServerManager.get(getApplication())
        if (manager.config.initialized) {
            com.mediaremote.app.server.ServerForegroundService.start(getApplication())
            val local = app.container.sessionStore.profiles()
                .firstOrNull { it.optBoolean("isLocalServer", false) && it.optBoolean("hasSession", false) }
            if (local != null) app.container.sessionStore.switchProfile(local.optString("key"))
        }
        restore()
        observeNetwork()
    }

    fun setRememberMe(enabled: Boolean) {
        preferences.rememberMeEnabled = enabled
        if (!enabled) app.container.sessionStore.clearRememberedCredentials()
        _auth.value = _auth.value.copy(rememberMe = enabled)
    }

    /** Re-authenticate from securely remembered credentials after token loss/restart. */
    private fun restoreRememberedIfNeeded() {
        if (rememberedRestoreAttempted || preferences.rememberMeEnabled.not()) return
        val remembered = app.container.sessionStore.rememberedCredentials() ?: return
        rememberedRestoreAttempted = true
        viewModelScope.launch {
            _auth.value = _auth.value.copy(busy = true, error = "")
            val result = repository.login(
                remembered.serverUrl,
                remembered.username,
                remembered.password,
                remember = true
            )
            when (result) {
                is ApiResult.Success -> {
                    _auth.value = AuthUiState(rememberMe = true)
                    shortsRepository.onSessionActive()
                }
                is ApiResult.Error -> {
                    _auth.value = _auth.value.copy(
                        busy = false,
                        prefillUsername = remembered.username,
                        selectedServer = EmbyServerInfo(
                            id = "",
                            name = EmbyProfile.hostOf(remembered.serverUrl),
                            url = remembered.serverUrl
                        ),
                        error = result.message
                    )
                }
            }
        }
    }

    /**
     * Startup restoration. The repository publishes Restoring/Reconnecting
     * states while it validates the encrypted token, so the sign-in screen is
     * never briefly shown for a saved session.
     */
    fun restore() = launchRestore(force = false)

    private fun launchRestore(force: Boolean) {
        if (reconnectJob?.isActive == true) return
        reconnectJob = viewModelScope.launch {
            val state = repository.restoreSession(force = force)
            syncAuthFromSession(state)
            if (state is SessionState.Active) {
                shortsRepository.onSessionActive()
            }
        }
    }

    /** Called from the launcher Activity when the app returns to foreground. */
    fun onAppResumed() {
        val state = repository.sessionState.value
        val hasSaved = repository.activeSessionOrNull() != null
        if (state is SessionState.Offline || (state is SessionState.Error && hasSaved)) {
            launchRestore(force = true)
        }
    }

    /** Called when a login/expired screen is shown: discover Emby servers once. */
    fun startDiscovery(force: Boolean = false) {
        if (_auth.value.discovering) return
        _auth.value = _auth.value.copy(discovering = true, discoveryMessage = "", error = "")
        viewModelScope.launch {
            try {
                val servers = repository.discoverServers(force = force)
                _auth.value = _auth.value.copy(
                    discovering = false,
                    discoveredServers = servers,
                    discoveryMessage = if (servers.isEmpty()) {
                        "No Emby servers found on this network. Enter the server address below."
                    } else ""
                )
            } catch (_: Exception) {
                _auth.value = _auth.value.copy(
                    discovering = false,
                    discoveryMessage = "Automatic discovery is unavailable. Enter the server address below."
                )
            }
        }
    }

    /**
     * Discover standalone media servers on this device and the local network:
     * loopback port 8098, UDP Emby-compatible discovery (standalone servers
     * answer the documented 7359 probe) and any already discovered endpoints.
     */
    fun discoverStandaloneServers() {
        if (_auth.value.standaloneScanning) return
        _auth.value = _auth.value.copy(standaloneScanning = true, standaloneMessage = "", error = "")
        viewModelScope.launch {
            val found = LinkedHashMap<String, EmbyServerInfo>()
            try {
                val candidates = LinkedHashSet<String>()
                candidates.add("http://127.0.0.1:8098")
                try { repository.discoverServers(force = true).forEach { candidates.add(it.url) } } catch (_: Exception) { }
                try { app.container.localServerDetector.detect()?.let { candidates.add(it.url) } } catch (_: Exception) { }
                for (url in candidates) {
                    when (val probe = repository.probeServer(url)) {
                        is ApiResult.Success -> if (probe.value.isStandalone) found[probe.value.url] = probe.value
                        is ApiResult.Error -> Unit
                    }
                }
                _auth.value = _auth.value.copy(
                    standaloneScanning = false,
                    standaloneServers = found.values.toList(),
                    standaloneMessage = if (found.isEmpty()) {
                        "No standalone server found. Make sure it is running on this device or the local network, or enter its address."
                    } else ""
                )
            } catch (_: Exception) {
                _auth.value = _auth.value.copy(
                    standaloneScanning = false,
                    standaloneMessage = "Discovery failed. Enter the server address manually."
                )
            }
        }
    }

    /** Validate a discovered/manual server URL through GET /System/Info/Public. */
    fun selectServer(rawUrl: String, prefillUsername: String = "") {
        val url = rawUrl.trim()
        if (url.isEmpty()) {
            _auth.value = _auth.value.copy(error = "Enter your Emby server address.")
            return
        }
        viewModelScope.launch {
            _auth.value = _auth.value.copy(busy = true, error = "")
            val result = repository.probeServer(url)
            when (result) {
                is ApiResult.Success -> {
                    _auth.value = _auth.value.copy(
                        busy = false,
                        error = "",
                        selectedServer = result.value,
                        prefillUsername = prefillUsername
                    )
                }
                is ApiResult.Error -> {
                    _auth.value = _auth.value.copy(busy = false, error = result.message)
                }
            }
        }
    }

    fun chooseProfile(profile: EmbyProfile) {
        if (profile.hasSession && profile.key != repository.activeSessionOrNull()?.profileKey) {
            viewModelScope.launch {
                _auth.value = _auth.value.copy(busy = true, error = "")
                val state = repository.switchProfile(profile.key)
                _auth.value = _auth.value.copy(busy = false)
                syncAuthFromSession(state)
                if (state is SessionState.Active || state is SessionState.Offline) return@launch
                // No valid token for this profile yet: prefill a direct sign-in.
                if (state is SessionState.NoSession || state is SessionState.Expired) {
                    prefillSignIn(profile)
                }
            }
        } else {
            prefillSignIn(profile)
        }
    }

    private fun prefillSignIn(profile: EmbyProfile) {
        if (profile.serverUrl.isBlank()) return
        _auth.value = _auth.value.copy(
            selectedServer = EmbyServerInfo(
                id = profile.serverId,
                name = profile.serverName.ifBlank { EmbyProfile.hostOf(profile.serverUrl) },
                url = profile.serverUrl,
                version = profile.serverVersion
            ),
            prefillUsername = profile.userName,
            error = ""
        )
    }

    fun clearSelectedServer() {
        _auth.value = _auth.value.copy(selectedServer = null, error = "", prefillUsername = "")
    }

    /** Prefill the sign-in form for a profile whose saved token expired. */
    fun prepareReauth(profile: EmbyProfile) = prefillSignIn(profile)

    fun login(username: String, password: String) {
        val server = _auth.value.selectedServer ?: run {
            _auth.value = _auth.value.copy(error = "Choose or enter an Emby server first.")
            return
        }
        if (username.trim().isEmpty()) {
            _auth.value = _auth.value.copy(error = "Enter your Emby username.")
            return
        }
        if (password.isEmpty()) {
            _auth.value = _auth.value.copy(error = "Enter your Emby password.")
            return
        }
        viewModelScope.launch {
            _auth.value = _auth.value.copy(busy = true, error = "")
            val result = repository.login(server.url, username, password, remember = _auth.value.rememberMe)
            when (result) {
                is ApiResult.Success -> {
                    _auth.value = AuthUiState(rememberMe = _auth.value.rememberMe)
                    shortsRepository.onSessionActive()
                }
                is ApiResult.Error -> {
                    _auth.value = _auth.value.copy(busy = false, error = result.message)
                }
            }
        }
    }

    /**
     * Connects the existing launcher client (Emby-compatible adapter) to a
     * standalone server created on this device, reusing the hardened encrypted
     * session store, restore/reconnect and logout machinery.
     */
    fun connectLocalStandaloneServer(baseUrl: String, username: String, password: String) {
        viewModelScope.launch {
            connectLocalStandaloneServerForSetup(baseUrl, username, password)
        }
    }

    /**
     * Signs the application client in to a newly created local standalone
     * server (through the existing Emby-compatible adapter), saving it in the
     * encrypted profile store, setting it active and refreshing server-scoped
     * caches. Returns null on success or a user-facing error message.
     */
    suspend fun connectLocalStandaloneServerForSetup(
        baseUrl: String,
        username: String,
        password: String
    ): String? {
        com.mediaremote.app.server.ServerForegroundService.start(getApplication())
        _auth.value = _auth.value.copy(busy = true, error = "")
        return when (val result = repository.login(baseUrl, username, password, remember = true)) {
            is ApiResult.Success -> {
                _auth.value = AuthUiState(rememberMe = true)
                shortsRepository.onSessionActive()
                null
            }
            is ApiResult.Error -> {
                _auth.value = _auth.value.copy(busy = false, error = result.message)
                result.message
            }
        }
    }

    fun switchToLocalServer() {
        val manager = com.mediaremote.app.server.ServerManager.get(getApplication())
        if (!manager.config.initialized) return
        com.mediaremote.app.server.ServerForegroundService.start(getApplication())
        val local = app.container.sessionStore.profiles()
            .firstOrNull { it.optBoolean("isLocalServer", false) && it.optBoolean("hasSession", false) }
        if (local != null) {
            app.container.sessionStore.switchProfile(local.optString("key"))
            retrySession()
        } else {
            _auth.value = _auth.value.copy(
                selectedServer = com.mediaremote.app.EmbyServerInfo(
                    id = manager.config.serverId, name = manager.config.serverName,
                    url = manager.baseUrl, version = manager.config.version
                ),
                error = "Sign in to your local server to connect Home and Libraries."
            )
        }
    }

    fun switchToEmbyServer() {
        val emby = app.container.sessionStore.profiles()
            .firstOrNull { !it.optBoolean("isLocalServer", false) && it.optBoolean("hasSession", false) }
        if (emby == null) return
        app.container.sessionStore.switchProfile(emby.optString("key"))
        retrySession()
    }

    fun clearAuthMessage() {
        _auth.value = _auth.value.copy(error = "", notice = "")
    }

    fun signOut() {
        if (signOutJob?.isActive == true) return
        signOutJob = viewModelScope.launch {
            rememberedRestoreAttempted = true
            _auth.value = AuthUiState(rememberMe = _auth.value.rememberMe)
            repository.logout()
            shortsRepository.notifyLoggedOut()
        }
    }

    /** Reliable Try Again: revalidate + rediscover + reconnect without leaking a stale job. */
    fun retrySession() = launchRestore(force = true)

    fun dismissConnectionNotice() = repository.clearConnectionNotice()

    fun removeProfile(key: String) {
        viewModelScope.launch {
            repository.removeProfile(key)
        }
    }

    fun switchProfile(key: String) {
        viewModelScope.launch {
            _auth.value = _auth.value.copy(busy = true, error = "")
            val state = repository.switchProfile(key)
            _auth.value = _auth.value.copy(busy = false)
            syncAuthFromSession(state)
            if (repository.activeSessionOrNull() != null) {
                shortsRepository.onSessionActive()
            }
        }
    }

    private fun syncAuthFromSession(state: SessionState = repository.sessionState.value) {
        when (state) {
            is SessionState.NoSession -> {
                // Drop any stale selection after an explicit sign-out.
                if (_auth.value.selectedServer?.url != null &&
                    state.profiles.none { it.serverUrl == _auth.value.selectedServer?.url }
                ) {
                    _auth.value = _auth.value.copy(selectedServer = null)
                }
                restoreRememberedIfNeeded()
            }
            is SessionState.Expired -> {
                val profile = state.profile
                if (profile != null && _auth.value.selectedServer == null) {
                    _auth.value = _auth.value.copy(
                        selectedServer = EmbyServerInfo(
                            id = profile.serverId,
                            name = profile.serverName.ifBlank { EmbyProfile.hostOf(profile.serverUrl) },
                            url = profile.serverUrl,
                            version = profile.serverVersion
                        ),
                        prefillUsername = profile.userName,
                        error = "Your Emby session expired. Sign in again to continue."
                    )
                }
                restoreRememberedIfNeeded()
            }
            else -> Unit
        }
    }

    private fun observeNetwork() {
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            // The callback fires once for the network that is already active at
            // registration; only later network changes should trigger a reconnect.
            val initialNetwork = try { cm.activeNetwork } catch (_: Exception) { null }
            var ignoreInitialCallback = initialNetwork != null
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (ignoreInitialCallback && network == initialNetwork) {
                        ignoreInitialCallback = false
                        return
                    }
                    ignoreInitialCallback = false
                    val state = repository.sessionState.value
                    val hasSaved = repository.activeSessionOrNull() != null
                    when {
                        state is SessionState.Offline ||
                            (state is SessionState.Error && hasSaved) -> {
                            // Network returned: reconnect with the saved session.
                            launchRestore(force = true)
                        }
                        state is SessionState.Active && hasSaved -> {
                            // Wi-Fi <-> mobile or LAN change while already active:
                            // revalidate and rediscover so a changed server IP is found.
                            launchRestore(force = true)
                        }
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: Exception) {
            // Connectivity callbacks are best effort.
        }
    }

    override fun onCleared() {
        networkCallback?.let { callback ->
            try {
                val cm = getApplication<Application>()
                    .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
        super.onCleared()
    }
}

// ---------------------------------------------------------------------------
// Home dashboard
// ---------------------------------------------------------------------------

data class HomeUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val sections: List<EmbyHomeSection> = emptyList(),
    /** True when the server/fallback returned sections, even if all are hidden. */
    val hasLoadedSections: Boolean = false,
    val serverDriven: Boolean = false,
    val artwork: ArtworkSettings = ArtworkSettings(),
    val error: String = "",
    val warning: String = ""
)

class HomeViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences
) : ViewModel() {
    private data class HomeData(
        val loading: Boolean = true,
        val refreshing: Boolean = false,
        val sections: List<EmbyHomeSection> = emptyList(),
        val serverDriven: Boolean = false,
        val error: String = "",
        val warning: String = "",
        val lastLoadedAt: Long = 0L
    )

    private val _data = MutableStateFlow(HomeData())

    val state: StateFlow<HomeUiState> = combine(
        _data,
        preferences.homeLayout,
        preferences.artwork
    ) { data, layout, artwork ->
        data.toUiState(layout, artwork)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = _data.value.toUiState(preferences.homeLayout.value, preferences.artwork.value)
    )

    private var loadJob: Job? = null
    private var started = false

    var savedScrollIndex: Int = 0
        private set
    var savedScrollOffset: Int = 0
        private set

    /**
     * Stable key of the first visible lazy item (e.g. `section-<id>`), used to
     * restore the feed position after sections reorder or banners appear and
     * disappear. Falls back to the saved index when the key is gone.
     */
    var savedScrollKey: String? = null
        private set

    /** Preserve the feed scroll position while navigating to other screens. */
    fun saveScrollPosition(index: Int, offset: Int, key: String? = null) {
        savedScrollIndex = index.coerceAtLeast(0)
        savedScrollOffset = offset.coerceAtLeast(0)
        savedScrollKey = key
    }

    fun loadIfNeeded() {
        if (!started) {
            started = true
            load(refresh = false)
        }
    }

    fun refresh() = load(refresh = true)

    fun retry() = load(refresh = false)

    /**
     * Refresh when returning to Home, but avoid re-fetching the whole feed for a
     * quick round-trip (e.g. opening Settings) or while a load is in flight.
     */
    fun onResume() {
        if (!started) {
            loadIfNeeded()
            return
        }
        if (loadJob?.isActive == true) return
        val data = _data.value
        if (data.lastLoadedAt > 0L) {
            val elapsed = System.currentTimeMillis() - data.lastLoadedAt
            if (elapsed in 0 until RESUME_REFRESH_MIN_MS) return
        }
        load(refresh = true)
    }

    private fun load(refresh: Boolean) {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val current = _data.value
            val hasSections = current.sections.isNotEmpty()
            _data.value = if (refresh && hasSections) {
                current.copy(refreshing = true, error = "")
            } else {
                current.copy(
                    loading = !hasSections,
                    refreshing = hasSections,
                    error = "",
                    warning = if (hasSections) current.warning else ""
                )
            }
            when (val result = repository.loadHome()) {
                is ApiResult.Success -> {
                    val value = result.value
                    _data.value = HomeData(
                        loading = false,
                        refreshing = false,
                        sections = value.sections,
                        serverDriven = value.serverDriven,
                        error = "",
                        warning = value.warning,
                        lastLoadedAt = System.currentTimeMillis()
                    )
                }
                is ApiResult.Error -> {
                    _data.value = _data.value.copy(
                        loading = false,
                        refreshing = false,
                        error = result.message,
                        lastLoadedAt = System.currentTimeMillis()
                    )
                }
            }
        }
    }

    private fun HomeData.toUiState(
        layout: List<HomeSectionPreference>,
        artwork: ArtworkSettings
    ): HomeUiState = HomeUiState(
        loading = loading,
        refreshing = refreshing,
        sections = HomeLayoutRules.applyLayout(layout, sections),
        hasLoadedSections = sections.isNotEmpty(),
        serverDriven = serverDriven,
        artwork = artwork,
        error = error,
        warning = warning
    )

    companion object {
        private const val RESUME_REFRESH_MIN_MS = 15_000L
    }
}

// ---------------------------------------------------------------------------
// Customize Home
// ---------------------------------------------------------------------------

data class CustomizeHomeUiState(
    val loading: Boolean = true,
    val entries: List<HomeSectionPreference> = emptyList(),
    val serverDriven: Boolean = false,
    val error: String = "",
    val message: String = ""
)

class HomeLayoutViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences
) : ViewModel() {
    private val _state = MutableStateFlow(CustomizeHomeUiState())
    val state: StateFlow<CustomizeHomeUiState> = _state.asStateFlow()

    private var catalog: List<EmbyHomeSection> = emptyList()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            preferences.homeLayout.collect { layout ->
                if (catalog.isNotEmpty()) {
                    _state.value = _state.value.copy(
                        entries = HomeLayoutRules.customizationEntries(layout, catalog)
                    )
                }
            }
        }
        load()
    }

    fun load() = loadFromRepository(useCache = true)

    fun reload() = loadFromRepository(useCache = false)

    private fun loadFromRepository(useCache: Boolean) {
        if (loadJob?.isActive == true) return
        if (useCache) {
            val cached = repository.cachedHome()
            if (cached != null) {
                applyCatalog(cached)
                return
            }
        }
        loadJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = "")
            when (val result = repository.loadHome()) {
                is ApiResult.Success -> applyCatalog(result.value)
                is ApiResult.Error -> _state.value = _state.value.copy(
                    loading = false,
                    error = result.message
                )
            }
        }
    }

    private fun applyCatalog(result: HomeLoadResult) {
        catalog = result.sections
        _state.value = _state.value.copy(
            loading = false,
            entries = HomeLayoutRules.customizationEntries(preferences.homeLayout.value, catalog),
            serverDriven = result.serverDriven,
            error = if (catalog.isEmpty() && result.warning.isNotBlank()) result.warning else ""
        )
    }

    fun move(fromIndex: Int, toIndex: Int) {
        val current = _state.value.entries
        val moved = HomeLayoutRules.move(current, fromIndex, toIndex)
        if (moved == current) return
        persist(moved)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val current = _state.value.entries
        val updated = HomeLayoutRules.setEnabled(current, id, enabled)
        if (updated == current) return
        persist(updated)
    }

    fun restoreDefaultLayout() {
        val sections = catalog.ifEmpty { repository.cachedHome()?.sections.orEmpty() }
        preferences.resetHomeLayout()
        _state.value = _state.value.copy(
            entries = HomeLayoutRules.customizationEntries(emptyList(), sections),
            message = "Default home layout restored"
        )
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = "")
    }

    private fun persist(entries: List<HomeSectionPreference>) {
        val sanitized = HomeLayoutRules.sanitize(entries)
        _state.value = _state.value.copy(entries = sanitized)
        preferences.setHomeLayout(sanitized)
    }
}

// ---------------------------------------------------------------------------
// Library browsing
// ---------------------------------------------------------------------------

data class LibraryStackEntry(
    val parentId: String,
    val title: String,
    val recursive: Boolean
)

data class SortOption(
    val key: String,
    val label: String,
    val sortBy: List<String>,
    val defaultAscending: Boolean
)

/** Played-state filter for library browsing (maps to Emby's `IsPlayed` query). */
enum class PlayedFilter(val label: String) {
    ALL("All"),
    UNPLAYED("Unwatched"),
    PLAYED("Watched")
}

data class LibraryUiState(
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val items: List<EmbyItem> = emptyList(),
    val totalCount: Int = 0,
    val stack: List<LibraryStackEntry> = emptyList(),
    val sortKey: String = "name",
    val ascending: Boolean = true,
    val gridView: Boolean = true,
    val artworkSize: ArtworkSize = ArtworkSize.MEDIUM,
    val searchActive: Boolean = false,
    val searchQuery: String = "",
    val playedFilter: PlayedFilter = PlayedFilter.ALL,
    val favoritesOnly: Boolean = false,
    val genre: String? = null,
    val year: Int? = null,
    val filterOptions: EmbyLibraryFilters = EmbyLibraryFilters(),
    val filterOptionsLoading: Boolean = false,
    val error: String = "",
    val endReached: Boolean = false
) {
    val hasActiveFilters: Boolean
        get() = playedFilter != PlayedFilter.ALL ||
            favoritesOnly ||
            !genre.isNullOrBlank() ||
            year != null

    val activeFilterCount: Int
        get() = (if (playedFilter != PlayedFilter.ALL) 1 else 0) +
            (if (favoritesOnly) 1 else 0) +
            (if (!genre.isNullOrBlank()) 1 else 0) +
            (if (year != null) 1 else 0)
}

class LibraryViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences,
    viewId: String,
    title: String,
    val collectionType: String,
    initialParentId: String = ""
) : ViewModel() {
    private val rootId = viewId
    private val sortOptions: List<SortOption> = buildSortOptions(collectionType)
    private val initialSort: SortOption =
        sortOptions.firstOrNull { it.key == preferences.librarySortFor(viewId, collectionType) }
            ?: sortOptions.first()

    private val initialStack: List<LibraryStackEntry> = buildList {
        add(LibraryStackEntry(viewId, title, rootRecursive(collectionType)))
        // A folder opened as its own NavController destination starts with the
        // library root plus that folder so the toolbar can show its title and
        // nested state while system/bar back pops the real navigation stack.
        if (initialParentId.isNotBlank() && initialParentId != viewId) {
            add(LibraryStackEntry(initialParentId, title, recursive = false))
        }
    }

    private val _state = MutableStateFlow(
        LibraryUiState(
            stack = initialStack,
            sortKey = initialSort.key,
            ascending = if (initialSort.sortBy == listOf("Random")) {
                true
            } else {
                preferences.librarySortAscendingFor(viewId, initialSort.defaultAscending)
            },
            gridView = preferences.gridView,
            artworkSize = preferences.libraryArtworkSizeFor(viewId, collectionType)
        )
    )
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    val sorts: List<SortOption> get() = sortOptions

    private var activeJob: Job? = null
    private var searchJob: Job? = null
    private var filterOptionsJob: Job? = null
    private var filterOptionsLoaded = false

    init {
        load(reset = true)
        ensureFilterOptionsLoaded()
    }

    private val currentSort: SortOption
        get() = sortOptions.firstOrNull { it.key == _state.value.sortKey } ?: sortOptions.first()

    fun load(reset: Boolean) {
        activeJob?.cancel()
        val snapshot = _state.value
        val current = snapshot.stack.lastOrNull() ?: return
        if (reset) {
            _state.value = snapshot.copy(
                loading = true,
                loadingMore = false,
                error = "",
                endReached = false
            )
        } else {
            if (snapshot.loading || snapshot.loadingMore || snapshot.endReached) return
            if (snapshot.items.isNotEmpty() && snapshot.items.size >= snapshot.totalCount) {
                _state.value = snapshot.copy(endReached = true)
                return
            }
            _state.value = snapshot.copy(loadingMore = true, error = "")
        }
        val sort = currentSort
        val querySnapshot = _state.value
        val query = ItemQuery(
            parentId = current.parentId,
            includeItemTypes = if (current.parentId == rootId) rootIncludeTypes(collectionType) else emptyList(),
            recursive = current.recursive,
            sortBy = sort.sortBy,
            sortOrder = if (sort.sortBy == listOf("Random")) {
                "Ascending"
            } else if (querySnapshot.ascending) {
                "Ascending"
            } else {
                "Descending"
            },
            startIndex = if (reset) 0 else querySnapshot.items.size,
            limit = PAGE_SIZE,
            fields = EmbyRepository.CARD_DETAIL_FIELDS,
            searchTerm = querySnapshot.searchQuery.trim().takeIf { it.isNotBlank() },
            filters = if (querySnapshot.favoritesOnly) listOf("IsFavorite") else emptyList(),
            genres = listOfNotNull(querySnapshot.genre?.takeIf { it.isNotBlank() }),
            years = listOfNotNull(querySnapshot.year),
            isPlayed = when (querySnapshot.playedFilter) {
                PlayedFilter.ALL -> null
                PlayedFilter.PLAYED -> true
                PlayedFilter.UNPLAYED -> false
            },
            isFavorite = if (querySnapshot.favoritesOnly) true else null,
            enableUserData = true,
            enableImages = true
        )
        activeJob = viewModelScope.launch {
            when (val result = repository.getItems(query)) {
                is ApiResult.Success -> {
                    val page = result.value
                    val latest = _state.value
                    val merged = if (reset) page.items else (latest.items + page.items).distinctBy { it.id }
                    _state.value = latest.copy(
                        loading = false,
                        loadingMore = false,
                        items = merged,
                        totalCount = maxOf(page.totalRecordCount, merged.size),
                        error = "",
                        endReached = !page.hasMore || page.items.isEmpty(),
                        filterOptions = mergeFilterOptions(latest.filterOptions, merged)
                    )
                }
                is ApiResult.Error -> {
                    val latest = _state.value
                    _state.value = latest.copy(
                        loading = false,
                        loadingMore = false,
                        error = result.message
                    )
                }
            }
        }
    }

    fun loadMore() = load(reset = false)

    fun retry() = load(reset = true)

    /** Re-query from Emby when returning to the library (e.g. after playback). */
    fun refresh() {
        if (activeJob?.isActive == true) return
        load(reset = true)
    }

    fun setSort(key: String) {
        val option = sortOptions.firstOrNull { it.key == key } ?: return
        val current = _state.value
        val newAscending = if (option.key == current.sortKey) !current.ascending else option.defaultAscending
        val effectiveAscending = if (option.sortBy == listOf("Random")) true else newAscending
        _state.value = current.copy(sortKey = option.key, ascending = effectiveAscending)
        preferences.setLibrarySort(rootId, collectionType, option.key)
        preferences.setLibrarySortAscending(rootId, effectiveAscending)
        load(reset = true)
    }

    fun toggleSortDirection() {
        val current = _state.value
        if (currentSort.sortBy == listOf("Random")) return
        val newAscending = !current.ascending
        _state.value = current.copy(ascending = newAscending)
        preferences.setLibrarySortAscending(rootId, newAscending)
        load(reset = true)
    }

    /** Persisted, library-specific artwork size used by the grid and list thumbnails. */
    fun setArtworkSize(size: ArtworkSize) {
        preferences.setLibraryArtworkSize(rootId, collectionType, size)
        _state.value = _state.value.copy(artworkSize = size)
    }

    // ------------------------------------------------------------ contextual toolbar

    fun setSearchActive(active: Boolean) {
        if (active) {
            _state.value = _state.value.copy(searchActive = true)
            return
        }
        searchJob?.cancel()
        val hadQuery = _state.value.searchQuery.isNotBlank()
        _state.value = _state.value.copy(searchActive = false, searchQuery = "")
        if (hadQuery) load(reset = true)
    }

    fun onSearchQueryChanged(raw: String) {
        val query = raw.take(80)
        _state.value = _state.value.copy(searchActive = true, searchQuery = query)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            load(reset = true)
        }
    }

    fun submitSearch() {
        searchJob?.cancel()
        load(reset = true)
    }

    fun clearSearch() {
        searchJob?.cancel()
        _state.value = _state.value.copy(searchActive = false, searchQuery = "")
        load(reset = true)
    }

    fun setPlayedFilter(filter: PlayedFilter) {
        if (_state.value.playedFilter == filter) return
        _state.value = _state.value.copy(playedFilter = filter)
        load(reset = true)
    }

    fun toggleFavorites() {
        _state.value = _state.value.copy(favoritesOnly = !_state.value.favoritesOnly)
        load(reset = true)
    }

    fun setGenre(genre: String?) {
        val value = genre?.trim()?.takeIf { it.isNotBlank() }
        if (_state.value.genre == value) return
        _state.value = _state.value.copy(genre = value)
        load(reset = true)
    }

    fun setYear(year: Int?) {
        if (_state.value.year == year) return
        _state.value = _state.value.copy(year = year)
        load(reset = true)
    }

    fun clearFilters() {
        if (!_state.value.hasActiveFilters) return
        _state.value = _state.value.copy(
            playedFilter = PlayedFilter.ALL,
            favoritesOnly = false,
            genre = null,
            year = null
        )
        load(reset = true)
    }

    /** Load real server genre/filter choices for the contextual toolbar. */
    fun ensureFilterOptionsLoaded(force: Boolean = false) {
        if (filterOptionsJob?.isActive == true) return
        if (filterOptionsLoaded && !force) return
        _state.value = _state.value.copy(filterOptionsLoading = true)
        filterOptionsJob = viewModelScope.launch {
            when (val result = repository.getLibraryFilterOptions(rootId, rootIncludeTypes(collectionType))) {
                is ApiResult.Success -> {
                    filterOptionsLoaded = true
                    val current = _state.value
                    _state.value = current.copy(
                        filterOptions = mergeFilterOptions(current.filterOptions, current.items)
                            .let { merged ->
                                merged.copy(
                                    genres = (merged.genres + result.value.genres).distinct()
                                        .sortedWith(String.CASE_INSENSITIVE_ORDER),
                                    years = (merged.years + result.value.years).distinct().sortedDescending()
                                )
                            },
                        filterOptionsLoading = false
                    )
                }
                is ApiResult.Error -> {
                    _state.value = _state.value.copy(filterOptionsLoading = false)
                }
            }
        }
    }

    private fun mergeFilterOptions(
        current: EmbyLibraryFilters,
        items: List<EmbyItem>
    ): EmbyLibraryFilters {
        val itemGenres = items.flatMap { it.genres }.map { it.trim() }.filter { it.isNotEmpty() }
        val itemYears = items.mapNotNull { it.productionYear }.filter { it > 0 }
        if (itemGenres.isEmpty() && itemYears.isEmpty()) return current
        return current.copy(
            genres = (current.genres + itemGenres).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
            years = (current.years + itemYears).distinct().sortedDescending()
        )
    }

    /** Enter a nested folder (box set, collection folder, etc.). */
    fun enterFolder(item: EmbyItem) {
        val current = _state.value
        val stack = current.stack + LibraryStackEntry(item.id, item.name, recursive = false)
        _state.value = current.copy(
            stack = stack,
            items = emptyList(),
            totalCount = 0,
            sortKey = "name",
            ascending = true
        )
        load(reset = true)
    }

    /** Pop the navigation stack. Returns true if handled. */
    fun navigateBack(): Boolean {
        val current = _state.value
        if (current.stack.size <= 1) return false
        _state.value = current.copy(
            stack = current.stack.dropLast(1),
            items = emptyList(),
            totalCount = 0
        )
        load(reset = true)
        return true
    }

    companion object {
        const val PAGE_SIZE = 60

        fun rootRecursive(collectionType: String): Boolean =
            collectionType.lowercase() in setOf("movies", "tvshows", "boxsets", "playlists", "musicvideos")

        fun rootIncludeTypes(collectionType: String): List<String> = when (collectionType.lowercase()) {
            "movies" -> listOf("Movie")
            "tvshows" -> listOf("Series")
            "boxsets" -> listOf("BoxSet")
            "playlists" -> listOf("Playlist")
            "musicvideos" -> listOf("MusicVideo")
            "homevideos" -> listOf("Video")
            "photos" -> listOf("Photo")
            "books" -> listOf("Book")
            "mixed" -> emptyList()
            else -> emptyList()
        }

        fun buildSortOptions(collectionType: String): List<SortOption> {
            val common = mutableListOf(
                SortOption("name", "Name", listOf("SortName"), true),
                SortOption("date", "Date Added", listOf("DateCreated"), false),
                SortOption("year", "Release Year", listOf("ProductionYear"), false),
                SortOption("rating", "Rating", listOf("CommunityRating"), false),
                SortOption("random", "Random", listOf("Random"), true)
            )
            if (collectionType.equals("musicvideos", true) || collectionType.equals("music", true)) {
                common.add(1, SortOption("artist", "Artist", listOf("Artist"), true))
                common.add(2, SortOption("album", "Album", listOf("Album"), true))
            }
            return common
        }
    }
}

/** Music library browser with Albums / Artists / Songs tabs. */
enum class MusicTab(val label: String, val includeItemTypes: List<String>) {
    ALBUMS("Albums", listOf("MusicAlbum")),
    ARTISTS("Artists", listOf("MusicArtist")),
    SONGS("Songs", listOf("Audio"))
}

data class MusicTabState(
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val items: List<EmbyItem> = emptyList(),
    val totalCount: Int = 0,
    val error: String = "",
    val endReached: Boolean = false
)

enum class MusicSort(val key: String, val label: String) {
    NAME("name", "Name"),
    DATE("date", "Recently Added"),
    YEAR("year", "Release Year")
}

data class MusicUiState(
    val selectedTab: MusicTab = MusicTab.ALBUMS,
    val tabs: Map<MusicTab, MusicTabState> = MusicTab.values().associateWith { MusicTabState() },
    val artworkSize: ArtworkSize = ArtworkSize.MEDIUM,
    val searchActive: Boolean = false,
    val searchQuery: String = "",
    val sortKey: String = MusicSort.NAME.key
)

class MusicViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences,
    private val viewId: String,
    val viewTitle: String
) : ViewModel() {
    private val initialSort = MusicSort.values()
        .firstOrNull { it.key == preferences.librarySortFor(viewId, "music") } ?: MusicSort.NAME

    private val _state = MutableStateFlow(
        MusicUiState(
            tabs = MusicTab.values().associateWith { MusicTabState(loading = true) },
            artworkSize = preferences.libraryArtworkSizeFor(viewId, "music"),
            sortKey = initialSort.key
        )
    )
    val state: StateFlow<MusicUiState> = _state.asStateFlow()
    val sorts: List<MusicSort> get() = MusicSort.values().toList()
    private val jobs = mutableMapOf<MusicTab, Job>()
    private val loaded = mutableSetOf<MusicTab>()
    private var searchJob: Job? = null

    fun ensureLoaded() {
        val tab = _state.value.selectedTab
        if (tab !in loaded) load(tab, reset = true)
    }

    fun selectTab(tab: MusicTab) {
        _state.value = _state.value.copy(selectedTab = tab)
        if (tab !in loaded) load(tab, reset = true)
    }

    fun retry() = load(_state.value.selectedTab, reset = true)

    fun loadMore() {
        val tab = _state.value.selectedTab
        val tabState = _state.value.tabs[tab] ?: return
        if (tabState.loading || tabState.loadingMore || tabState.endReached) return
        if (tabState.items.isNotEmpty() && tabState.items.size >= tabState.totalCount) {
            updateTab(tab) { it.copy(endReached = true) }
            return
        }
        load(tab, reset = false)
    }

    fun setSort(key: String) {
        val sort = MusicSort.values().firstOrNull { it.key == key } ?: return
        if (_state.value.sortKey == sort.key) return
        preferences.setLibrarySort(viewId, "music", sort.key)
        _state.value = _state.value.copy(sortKey = sort.key)
        reloadTabs()
    }

    fun setArtworkSize(size: ArtworkSize) {
        preferences.setLibraryArtworkSize(viewId, "music", size)
        _state.value = _state.value.copy(artworkSize = size)
    }

    fun setSearchActive(active: Boolean) {
        if (active) {
            _state.value = _state.value.copy(searchActive = true)
            return
        }
        searchJob?.cancel()
        val hadQuery = _state.value.searchQuery.isNotBlank()
        _state.value = _state.value.copy(searchActive = false, searchQuery = "")
        if (hadQuery) reloadTabs()
    }

    fun onSearchQueryChanged(raw: String) {
        val query = raw.take(80)
        _state.value = _state.value.copy(searchActive = true, searchQuery = query)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            reloadTabs()
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _state.value = _state.value.copy(searchActive = false, searchQuery = "")
        reloadTabs()
    }

    private fun reloadTabs() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        loaded.clear()
        val selected = _state.value.selectedTab
        _state.value = _state.value.copy(
            tabs = MusicTab.values().associateWith { MusicTabState(loading = false) }
        )
        load(selected, reset = true)
    }

    private fun sortSpec(): Pair<List<String>, String> = when (_state.value.sortKey) {
        MusicSort.DATE.key -> listOf("DateCreated") to "Descending"
        MusicSort.YEAR.key -> listOf("ProductionYear") to "Descending"
        else -> listOf("SortName") to "Ascending"
    }

    private fun load(tab: MusicTab, reset: Boolean) {
        jobs[tab]?.cancel()
        val current = _state.value.tabs[tab] ?: MusicTabState()
        if (!reset && (current.loading || current.loadingMore || current.endReached)) return
        updateTab(tab) {
            if (reset) it.copy(loading = true, loadingMore = false, error = "", endReached = false)
            else it.copy(loadingMore = true, error = "")
        }
        val (sortBy, sortOrder) = sortSpec()
        val querySnapshot = _state.value
        val query = ItemQuery(
            parentId = viewId,
            includeItemTypes = tab.includeItemTypes,
            recursive = true,
            sortBy = sortBy,
            sortOrder = sortOrder,
            startIndex = if (reset) 0 else current.items.size,
            limit = LibraryViewModel.PAGE_SIZE,
            fields = EmbyRepository.CARD_DETAIL_FIELDS,
            searchTerm = querySnapshot.searchQuery.trim().takeIf { it.isNotBlank() },
            enableUserData = true,
            enableImages = true
        )
        jobs[tab] = viewModelScope.launch {
            when (val result = repository.getItems(query)) {
                is ApiResult.Success -> {
                    loaded.add(tab)
                    val page = result.value
                    updateTab(tab) { latest ->
                        val merged = if (reset) page.items else (latest.items + page.items).distinctBy { it.id }
                        latest.copy(
                            loading = false,
                            loadingMore = false,
                            items = merged,
                            totalCount = maxOf(page.totalRecordCount, merged.size),
                            error = "",
                            endReached = !page.hasMore || page.items.isEmpty()
                        )
                    }
                }
                is ApiResult.Error -> {
                    updateTab(tab) {
                        it.copy(loading = false, loadingMore = false, error = result.message)
                    }
                }
            }
        }
    }

    private fun updateTab(tab: MusicTab, transform: (MusicTabState) -> MusicTabState) {
        _state.value = _state.value.copy(
            tabs = _state.value.tabs + (tab to transform(_state.value.tabs[tab] ?: MusicTabState()))
        )
    }
}

/** Lists the authenticated user's Emby libraries (GET /Users/{id}/Views). */
data class LibrariesUiState(
    val loading: Boolean = true,
    val views: List<EmbyItem> = emptyList(),
    val error: String = "",
    val selectedViewId: String = ""
)

class LibrariesViewModel(private val repository: EmbyRepository) : ViewModel() {
    private val _state = MutableStateFlow(LibrariesUiState())
    val state: StateFlow<LibrariesUiState> = _state.asStateFlow()
    private var started = false

    fun loadIfNeeded() {
        if (!started) {
            started = true
            load()
        }
    }

    fun retry() = load()

    /** Switch the content-first library view without leaving the Library tab. */
    fun selectView(viewId: String) {
        if (viewId.isBlank() || _state.value.views.none { it.id == viewId }) return
        if (_state.value.selectedViewId == viewId) return
        _state.value = _state.value.copy(selectedViewId = viewId)
    }

    private fun load() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = "")
            when (val result = repository.getViews()) {
                is ApiResult.Success -> {
                    val views = result.value
                    val selected = views.firstOrNull { it.id == _state.value.selectedViewId }?.id
                        ?: LibraryInteractionRules.defaultLibraryViewId(views)
                    _state.value = LibrariesUiState(
                        loading = false,
                        views = views,
                        error = "",
                        selectedViewId = selected
                    )
                }
                is ApiResult.Error -> _state.value = _state.value.copy(
                    loading = false,
                    error = result.message
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Data-driven main navigation
// ---------------------------------------------------------------------------

data class NavigationUiState(
    val entries: List<NavDestinationPreference> = NavCustomizationRules.defaultEntries(),
    val visible: List<NavDestinationPreference> = NavCustomizationRules.defaultEntries(),
    val libraries: List<EmbyItem> = emptyList(),
    val librariesLoading: Boolean = false,
    val librariesError: String = "",
    val message: String = ""
)

/**
 * Backs the floating bottom navigation bar and Settings → Customize Navigation.
 * Ordering/visibility are persisted in [AppPreferences] and merged with the
 * user's real Emby libraries (GET Users/{id}/Views) for library shortcuts.
 */
class NavigationViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences
) : ViewModel() {
    private val _libraries = MutableStateFlow<List<EmbyItem>>(emptyList())
    private val _librariesLoading = MutableStateFlow(false)
    private val _librariesError = MutableStateFlow("")
    private val _message = MutableStateFlow("")
    private var loadJob: Job? = null
    private var started = false

    val state: StateFlow<NavigationUiState> = combine(
        preferences.navLayout,
        _libraries,
        _librariesLoading,
        _librariesError,
        _message
    ) { saved, libraries, loading, error, message ->
        val merged = NavCustomizationRules.mergeLibraryShortcuts(saved, libraries)
        NavigationUiState(
            entries = merged,
            visible = NavCustomizationRules.visible(merged),
            libraries = libraries,
            librariesLoading = loading,
            librariesError = error,
            message = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = NavigationUiState(
            entries = preferences.navLayout.value,
            visible = NavCustomizationRules.visible(preferences.navLayout.value)
        )
    )

    fun ensureLibrariesLoaded() {
        if (!started) {
            started = true
            loadLibraries()
        }
    }

    fun loadLibraries() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _librariesLoading.value = true
            _librariesError.value = ""
            // Keep the last known libraries visible while refreshing: clearing
            // them here made the bottom navigation bar drop shortcuts and jump
            // its layout on every reconnect/session emission.
            when (val result = repository.getViews()) {
                is ApiResult.Success -> _libraries.value = result.value
                is ApiResult.Error -> _librariesError.value = result.message
            }
            _librariesLoading.value = false
        }
    }

    fun retryLibraries() = loadLibraries()

    fun move(fromIndex: Int, toIndex: Int) {
        val current = state.value.entries
        val moved = NavCustomizationRules.move(current, fromIndex, toIndex)
        if (moved != current) preferences.setNavLayout(moved)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val current = state.value.entries
        val target = current.firstOrNull { it.id == id } ?: return
        if (NavCustomizationRules.isLocked(current, id)) {
            showMessage("Home always stays in the navigation.")
            return
        }
        if (enabled && !NavCustomizationRules.canEnable(current, id)) {
            showMessage(
                "You can show up to ${NavCustomizationRules.MAX_ENABLED} destinations. Hide one first."
            )
            return
        }
        if (target.enabled == enabled) return
        preferences.setNavLayout(NavCustomizationRules.setEnabled(current, id, enabled))
    }

    fun addLibraryShortcut(view: EmbyItem) {
        val current = state.value.entries
        val id = NavCustomizationRules.libraryId(view.id)
        val existing = current.firstOrNull { it.id == id }
        val updated = NavCustomizationRules.addLibraryShortcut(current, view)
        if (updated == current) {
            showMessage(
                if (existing != null && !existing.enabled) {
                    "You can show up to ${NavCustomizationRules.MAX_ENABLED} destinations. Hide one first."
                } else {
                    "This library is already in your navigation."
                }
            )
            return
        }
        preferences.setNavLayout(updated)
        val added = updated.firstOrNull { it.id == id }
        if (added != null && !added.enabled) {
            showMessage("Added ${view.name} (hidden). Hide another destination to make room for it.")
        } else {
            showMessage("${view.name} added to navigation.")
        }
    }

    fun removeShortcut(id: String) {
        val current = state.value.entries
        val updated = NavCustomizationRules.removeShortcut(current, id)
        if (updated == current) return
        preferences.setNavLayout(updated)
        showMessage("Shortcut removed.")
    }

    fun restoreDefaults() {
        preferences.resetNavLayout()
        showMessage("Navigation restored to defaults.")
    }

    fun showMessage(text: String) {
        _message.value = text
    }

    fun clearMessage() {
        _message.value = ""
    }
}

// ---------------------------------------------------------------------------
// Media details
// ---------------------------------------------------------------------------

data class DetailsUiState(
    val loading: Boolean = true,
    val item: EmbyItem? = null,
    val seasons: List<EmbyItem> = emptyList(),
    val selectedSeasonId: String = "",
    val episodes: List<EmbyItem> = emptyList(),
    val episodesLoading: Boolean = false,
    val albums: List<EmbyItem> = emptyList(),
    val tracks: List<EmbyItem> = emptyList(),
    val similar: List<EmbyItem> = emptyList(),
    val nextUp: EmbyItem? = null,
    val error: String = "",
    val actionBusy: Boolean = false,
    val message: String = ""
)

class DetailsViewModel(
    private val repository: EmbyRepository,
    private val itemId: String
) : ViewModel() {
    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = "")
            val result = repository.getItem(itemId)
            if (result is ApiResult.Error) {
                _state.value = _state.value.copy(loading = false, error = result.message)
                return@launch
            }
            val item = (result as ApiResult.Success).value
            _state.value = DetailsUiState(loading = false, item = item)
            when {
                item.isSeries -> loadSeries(item)
                item.isSeason -> loadSeason(item)
                item.isArtist -> loadArtist(item)
                item.isAlbum -> loadAlbum(item)
                else -> loadExtras(item)
            }
        }
    }

    private suspend fun loadSeries(item: EmbyItem) {
        val seasonsResult = repository.getSeasons(item.id)
        val seasons = seasonsResult.getOrNull().orEmpty().sortedBy { it.indexNumber ?: Int.MAX_VALUE }
        val selectedSeason = seasons.firstOrNull { s ->
            s.childCount == null || s.childCount > 0
        } ?: seasons.firstOrNull()
        val episodesResult = if (selectedSeason != null) {
            repository.getEpisodes(item.id, selectedSeason.id)
        } else {
            repository.getEpisodes(item.id)
        }
        val episodes = episodesResult.getOrNull()?.items.orEmpty()
        val nextUp = repository.getNextUpForSeries(item.id).getOrNull()
        _state.value = _state.value.copy(
            seasons = seasons,
            selectedSeasonId = selectedSeason?.id.orEmpty(),
            episodes = episodes,
            nextUp = nextUp
        )
    }

    private suspend fun loadSeason(item: EmbyItem) {
        val seriesId = item.seriesId.ifBlank { item.parentId }
        val episodes = if (seriesId.isNotBlank()) {
            repository.getEpisodes(seriesId, item.id).getOrNull()?.items.orEmpty()
        } else emptyList()
        _state.value = _state.value.copy(episodes = episodes, selectedSeasonId = item.id)
    }

    private suspend fun loadArtist(item: EmbyItem) {
        val albums = repository.getItems(
            ItemQuery(
                includeItemTypes = listOf("MusicAlbum"),
                artistIds = listOf(item.id),
                recursive = true,
                sortBy = listOf("SortName"),
                sortOrder = "Ascending",
                limit = 100,
                fields = EmbyRepository.CARD_DETAIL_FIELDS
            )
        ).getOrNull()?.items.orEmpty()
        _state.value = _state.value.copy(albums = albums)
    }

    private suspend fun loadAlbum(item: EmbyItem) {
        var tracks = repository.getItems(
            ItemQuery(
                parentId = item.id,
                includeItemTypes = listOf("Audio"),
                recursive = true,
                sortBy = listOf("IndexNumber"),
                sortOrder = "Ascending",
                limit = 200,
                fields = EmbyRepository.CARD_DETAIL_FIELDS
            )
        ).getOrNull()?.items.orEmpty()
        if (tracks.isEmpty()) {
            tracks = repository.getItems(
                ItemQuery(
                    includeItemTypes = listOf("Audio"),
                    albumIds = listOf(item.id),
                    recursive = true,
                    sortBy = listOf("IndexNumber"),
                    sortOrder = "Ascending",
                    limit = 200,
                    fields = EmbyRepository.CARD_DETAIL_FIELDS
                )
            ).getOrNull()?.items.orEmpty()
        }
        _state.value = _state.value.copy(tracks = tracks)
    }

    private suspend fun loadExtras(item: EmbyItem) {
        if (item.isPlayable || item.type.equals("Video", true)) {
            val similar = repository.getSimilar(item.id).getOrNull().orEmpty()
            _state.value = _state.value.copy(similar = similar)
        }
    }

    fun selectSeason(seasonId: String) {
        val state = _state.value
        val item = state.item ?: return
        if (seasonId == state.selectedSeasonId) return
        _state.value = state.copy(selectedSeasonId = seasonId, episodes = emptyList(), episodesLoading = true)
        viewModelScope.launch {
            val seriesId = item.seriesId.ifBlank { item.id }
            val episodes = repository.getEpisodes(seriesId, seasonId).getOrNull()?.items.orEmpty()
            _state.value = _state.value.copy(episodes = episodes, episodesLoading = false)
        }
    }

    fun toggleFavorite() {
        val item = _state.value.item ?: return
        val target = !item.userData.favorite
        viewModelScope.launch {
            _state.value = _state.value.copy(actionBusy = true, message = "")
            when (val result = repository.setFavorite(item.id, target)) {
                is ApiResult.Success -> {
                    val latest = _state.value.item
                    if (latest != null) {
                        val favorite = if (result.value.favorite || result.value.played || result.value.playCount > 0) {
                            target
                        } else target
                        _state.value = _state.value.copy(
                            actionBusy = false,
                            item = latest.copy(userData = latest.userData.copy(favorite = favorite)),
                            message = if (target) "Added to favorites" else "Removed from favorites"
                        )
                    } else {
                        _state.value = _state.value.copy(actionBusy = false)
                    }
                }
                is ApiResult.Error -> _state.value = _state.value.copy(actionBusy = false, message = result.message)
            }
        }
    }

    fun togglePlayed() {
        val item = _state.value.item ?: return
        val target = !item.userData.played
        viewModelScope.launch {
            _state.value = _state.value.copy(actionBusy = true, message = "")
            when (val result = repository.setPlayed(item.id, target)) {
                is ApiResult.Success -> {
                    val latest = _state.value.item
                    if (latest != null) {
                        _state.value = _state.value.copy(
                            actionBusy = false,
                            item = latest.copy(
                                userData = latest.userData.copy(
                                    played = target,
                                    playbackPositionTicks = if (target) 0L else latest.userData.playbackPositionTicks
                                )
                            ),
                            message = if (target) "Marked as watched" else "Marked as unwatched"
                        )
                    } else {
                        _state.value = _state.value.copy(actionBusy = false)
                    }
                }
                is ApiResult.Error -> _state.value = _state.value.copy(actionBusy = false, message = result.message)
            }
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = "")
    }

    /** Compute what the primary Play button should start and the queue to play. */
    fun playbackPlan(): Pair<String, List<String>>? {
        val state = _state.value
        val item = state.item ?: return null
        val episodes = state.episodes.map { it.id }
        val tracks = state.tracks.map { it.id }
        return when {
            item.isSeries -> {
                val target = state.nextUp?.id ?: episodes.firstOrNull() ?: return null
                val queue = if (episodes.isEmpty() || target in episodes) episodes else listOf(target) + episodes
                target to queue
            }
            item.isSeason -> {
                val target = state.episodes.firstOrNull { !it.userData.played }?.id
                    ?: episodes.firstOrNull() ?: return null
                target to episodes
            }
            item.isAlbum -> {
                val target = tracks.firstOrNull() ?: return null
                target to tracks
            }
            item.isPlayable -> {
                val queue = when {
                    item.isEpisode && episodes.isNotEmpty() -> {
                        if (item.id in episodes) episodes else listOf(item.id) + episodes
                    }
                    item.isAudio && tracks.isNotEmpty() -> {
                        if (item.id in tracks) tracks else listOf(item.id) + tracks
                    }
                    else -> listOf(item.id)
                }
                item.id to queue
            }
            else -> null
        }
    }
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val items: List<EmbyItem> = emptyList(),
    val error: String = ""
)

class SearchViewModel(private val repository: EmbyRepository) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var searchJob: Job? = null

    fun onQueryChanged(raw: String) {
        val query = raw.take(80)
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _state.value = SearchUiState(query = query)
            return
        }
        _state.value = _state.value.copy(query = query, searching = true, error = "")
        searchJob = viewModelScope.launch {
            delay(350)
            performSearch(trimmed)
        }
    }

    fun retry() {
        val query = _state.value.query.trim()
        if (query.length >= 2) onQueryChanged(_state.value.query)
    }

    private suspend fun performSearch(term: String) {
        val result = repository.getItems(
            ItemQuery(
                searchTerm = term,
                recursive = true,
                includeItemTypes = listOf(
                    "Movie", "Series", "Episode", "MusicAlbum", "MusicArtist",
                    "Audio", "Video", "BoxSet", "Playlist"
                ),
                sortBy = listOf("SortName"),
                sortOrder = "Ascending",
                limit = 60,
                fields = EmbyRepository.CARD_DETAIL_FIELDS
            )
        )
        if (_state.value.query.trim() != term) return
        when (result) {
            is ApiResult.Success -> _state.value = _state.value.copy(
                searching = false,
                hasSearched = true,
                items = result.value.items,
                error = ""
            )
            is ApiResult.Error -> _state.value = _state.value.copy(
                searching = false,
                hasSearched = true,
                items = emptyList(),
                error = result.message
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

data class SettingsUiState(
    val preferTranscode: Boolean = false,
    val autoPlayNext: Boolean = true,
    val gridView: Boolean = true,
    val skipIntro: SkipIntroSettings = SkipIntroSettings(),
    val smartChapters: SmartChaptersSettings = SmartChaptersSettings(),
    val smartChaptersClearedMessage: String = "",
    val artwork: ArtworkSettings = ArtworkSettings(),
    val appIconStyle: AppIconStyle = AppIconStyle.default,
    val refreshingLibrary: Boolean = false,
    val message: String = "",
    val shorts: ShortsSettings = ShortsSettings(),
    val shortsScanning: Boolean = false,
    val shortsScanStatus: ShortsScanStatus = ShortsScanStatus.NEVER,
    val shortsScanError: String = "",
    val shortsProgress: ShortsScanProgress = ShortsScanProgress(),
    val shortsLastSuccessfulScanAt: Long = 0L,
    val shortsLastAttemptAt: Long = 0L,
    val shortsDetectedCount: Int = 0,
    val shortsLastScannedLibraries: Int = 0,
    val shortsLastScannedTotalLibraries: Int = 0,
    val shortsLastScanItems: Int = 0
)

class SettingsViewModel(
    private val repository: EmbyRepository,
    private val preferences: AppPreferences,
    private val shortsRepository: ShortsRepository,
    private val appIconManager: AppIconManager,
    private val smartChaptersEngine: SmartChaptersEngine? = null
) : ViewModel() {
    private val _state = MutableStateFlow(
        SettingsUiState(
            preferTranscode = preferences.preferTranscode,
            autoPlayNext = preferences.autoPlayNext,
            gridView = preferences.gridView,
            skipIntro = preferences.skipIntro.value,
            smartChapters = preferences.smartChapters.value,
            artwork = preferences.artwork.value,
            appIconStyle = preferences.appIconStyle.value,
            shorts = preferences.shortsSettings.value
        )
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            shortsRepository.state.collect { repo ->
                _state.value = _state.value.copy(
                    shortsScanning = repo.scanning,
                    shortsScanStatus = repo.scanStatus,
                    shortsScanError = repo.scanError,
                    shortsProgress = repo.progress,
                    shortsLastSuccessfulScanAt = repo.lastSuccessfulScanAt,
                    shortsLastAttemptAt = repo.lastAttemptAt,
                    shortsDetectedCount = repo.detectedCount,
                    shortsLastScannedLibraries = repo.lastScannedLibraries,
                    shortsLastScannedTotalLibraries = repo.lastScannedTotalLibraries,
                    shortsLastScanItems = repo.lastScanItems
                )
            }
        }
        viewModelScope.launch {
            preferences.shortsSettings.collect { settings ->
                _state.value = _state.value.copy(shorts = settings)
            }
        }
        viewModelScope.launch {
            preferences.appIconStyle.collect { style ->
                _state.value = _state.value.copy(appIconStyle = style)
            }
        }
        viewModelScope.launch {
            preferences.skipIntro.collect { skipIntro ->
                _state.value = _state.value.copy(skipIntro = skipIntro)
            }
        }
        viewModelScope.launch {
            preferences.smartChapters.collect { smartChapters ->
                _state.value = _state.value.copy(smartChapters = smartChapters)
            }
        }
    }

    fun setPreferTranscode(value: Boolean) {
        preferences.preferTranscode = value
        _state.value = _state.value.copy(preferTranscode = value)
    }

    fun setAutoPlayNext(value: Boolean) {
        preferences.autoPlayNext = value
        _state.value = _state.value.copy(autoPlayNext = value)
    }

    fun setGridView(value: Boolean) {
        preferences.gridView = value
        _state.value = _state.value.copy(gridView = value)
    }

    fun setSkipIntroEnabled(value: Boolean) {
        preferences.skipIntroEnabled = value
        _state.value = _state.value.copy(skipIntro = preferences.skipIntro.value)
    }

    fun setSkipIntroSeconds(value: Int) {
        preferences.skipIntroSeconds = value
        _state.value = _state.value.copy(skipIntro = preferences.skipIntro.value)
    }

    fun setSmartChaptersSettings(value: SmartChaptersSettings) {
        preferences.setSmartChaptersSettings(value)
        _state.value = _state.value.copy(smartChapters = preferences.smartChapters.value)
    }

    fun clearSmartChaptersCache() {
        val count = smartChaptersEngine?.clearCache() ?: 0
        _state.value = _state.value.copy(
            smartChaptersClearedMessage = "Cleared $count cached analysis entries."
        )
    }

    fun setShowArtwork(value: Boolean) {
        preferences.setShowArtwork(value)
        _state.value = _state.value.copy(artwork = preferences.artwork.value)
    }

    fun setArtworkSize(size: ArtworkSize) {
        preferences.setArtworkSize(size)
        _state.value = _state.value.copy(artwork = preferences.artwork.value)
    }

    fun setAppIconStyle(style: AppIconStyle) {
        preferences.setAppIconStyle(style)
        _state.value = _state.value.copy(appIconStyle = style)
        if (appIconManager.apply(style)) {
            showMessage("${style.label} selected. The home screen icon will update shortly.")
        } else {
            showMessage("Could not update the launcher icon. Please try again.")
        }
    }

    fun refreshLibrary() {
        if (_state.value.refreshingLibrary) return
        viewModelScope.launch {
            _state.value = _state.value.copy(refreshingLibrary = true, message = "")
            when (val result = repository.refreshLibrary()) {
                is ApiResult.Success -> {
                    _state.value = _state.value.copy(
                        refreshingLibrary = false,
                        message = "Emby library scan requested."
                    )
                    // Keep Shorts in sync with a library refresh.
                    shortsRepository.onLibraryRefreshRequested()
                }
                is ApiResult.Error -> _state.value = _state.value.copy(
                    refreshingLibrary = false,
                    message = result.message
                )
            }
        }
    }

    fun setShortsAutoDetect(value: Boolean) {
        preferences.setShortsAutoDetect(value)
        _state.value = _state.value.copy(shorts = preferences.shortsSettings.value)
        if (value) shortsRepository.onAutoDetectEnabled()
    }

    fun setShortsMaxDurationSeconds(seconds: Int) {
        preferences.setShortsMaxDurationSeconds(seconds)
        _state.value = _state.value.copy(shorts = preferences.shortsSettings.value)
        shortsRepository.requestScan(force = false)
    }

    fun setShortsAspectRatioThreshold(threshold: Double) {
        preferences.setShortsAspectRatioThreshold(threshold)
        _state.value = _state.value.copy(shorts = preferences.shortsSettings.value)
        shortsRepository.requestScan(force = false)
    }

    private fun syncShortsState() {
        _state.value = _state.value.copy(shorts = preferences.shortsSettings.value)
    }

    fun setShortsHoldToSeek2x(enabled: Boolean) {
        preferences.setShortsHoldToSeek2x(enabled)
        syncShortsState()
    }

    fun setShortsHoldToSeekSpeed(speed: Float) {
        preferences.setShortsHoldToSeekSpeed(speed)
        syncShortsState()
    }

    fun setShortsBrightnessGestureEnabled(enabled: Boolean) {
        preferences.setShortsBrightnessGestureEnabled(enabled)
        syncShortsState()
    }

    fun setShortsVolumeGestureEnabled(enabled: Boolean) {
        preferences.setShortsVolumeGestureEnabled(enabled)
        syncShortsState()
    }

    fun setShortsBrightnessSensitivity(value: Float) {
        preferences.setShortsBrightnessSensitivity(value)
        syncShortsState()
    }

    fun setShortsVolumeSensitivity(value: Float) {
        preferences.setShortsVolumeSensitivity(value)
        syncShortsState()
    }

    fun setShortsHoldToSeekDelayMs(value: Int) {
        preferences.setShortsHoldToSeekDelayMs(value)
        syncShortsState()
    }

    fun setShortsShowPlaybackControls(show: Boolean) {
        preferences.setShortsShowPlaybackControls(show)
        syncShortsState()
    }

    fun setShortsAutoHideControls(enabled: Boolean) {
        preferences.setShortsAutoHideControls(enabled)
        syncShortsState()
    }

    fun setShortsControlsAutoHideMs(value: Int) {
        preferences.setShortsControlsAutoHideMs(value)
        syncShortsState()
    }

    fun setShortsShowGestureIndicators(show: Boolean) {
        preferences.setShortsShowGestureIndicators(show)
        syncShortsState()
    }

    fun setShortsLandscapeControlsPosition(position: ShortsLandscapeControlsPosition) {
        preferences.setShortsLandscapeControlsPosition(position)
        syncShortsState()
    }

    fun setShortsControlScale(scale: ShortsControlScale) {
        preferences.setShortsControlScale(scale)
        syncShortsState()
    }

    fun setShortsControlSpacing(spacing: ShortsControlSpacing) {
        preferences.setShortsControlSpacing(spacing)
        syncShortsState()
    }

    fun restoreShortsPlayerDefaults() {
        preferences.restoreShortsPlayerDefaults()
        syncShortsState()
        showMessage("Shorts player settings restored to defaults.")
    }

    /** Manual rescan: re-evaluate every indexed item and refresh the feed. */
    fun rescanShorts() {
        if (_state.value.shortsScanning) {
            showMessage("A Shorts scan is already running.")
            return
        }
        val started = shortsRepository.requestFullRescan()
        showMessage(
            if (started) "Shorts rescan started."
            else "A Shorts scan is already running."
        )
    }

    fun showMessage(text: String) {
        _state.value = _state.value.copy(message = text)
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = "")
    }
}

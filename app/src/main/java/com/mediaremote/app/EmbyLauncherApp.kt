package com.mediaremote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Application subclass owning the process-wide, dependency-injected services. */
class EmbyLauncherApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        container = AppContainer(this)
        // Restore the selected launcher icon style on every process start,
        // including after app updates that reset component state.
        container.appIconManager.apply(container.preferences.appIconStyle.value)
        OfflineEngineJobService.schedule(this)
    }

    companion object {
        @Volatile
        var instance: EmbyLauncherApp? = null
            private set
    }
}

/** Manual dependency graph for the standalone launcher (no DI framework needed). */
class AppContainer(context: Context) {
    val preferences = AppPreferences(context)
    val sessionStore = EmbySessionStore(context)
    val applicationContext: Context = context.applicationContext
    val appIconManager = AppIconManager(applicationContext)

    val deviceName: String = deviceDisplayName()
    val deviceId: String

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val authClient = EmbyAuthClient(applicationContext, deviceName)
    val httpClient: EmbyHttpClient

    // ---------------------------------------------------------- offline engine
    val launcherPreferences = LauncherPreferences(context)
    val artworkStore = ArtworkStore(context)
    val launcherRepository = LauncherRepository(context, artworkStore)
    val localServerDetector = LocalServerDetector(context)
    val localIndexer = LocalMediaIndexer(context, launcherRepository)
    val offlineCache = OfflineCacheProvider(launcherRepository)
    val offlineSyncEngine: OfflineSyncEngine

    val repository: EmbyRepository
    val shortsIndexStore: ShortsIndexStore
    val shortsRepository: ShortsRepository

    init {
        deviceId = authClient.deviceId
        httpClient = EmbyHttpClient(deviceName, deviceId)
        offlineSyncEngine = OfflineSyncEngine(
            context = applicationContext,
            repository = launcherRepository,
            sessionStore = sessionStore,
            preferences = launcherPreferences,
            httpClient = httpClient,
            localServerDetector = localServerDetector,
            localIndexer = localIndexer
        )
        repository = EmbyRepository(
            auth = AndroidEmbyAuthGateway(authClient),
            transport = HttpEmbyTransport(httpClient),
            storage = AndroidEmbySessionStorage(sessionStore),
            discovery = AndroidEmbyDiscovery(DiscoveryClient(), localServerDetector),
            isNetworkAvailable = { hasActiveNetwork(applicationContext) },
            offlineCache = offlineCache,
            onSessionConnected = { session -> offlineSyncEngine.onSessionConnected(session) },
            autoDiscoveryEnabled = { launcherPreferences.autoDiscoveryEnabled }
        )
        shortsIndexStore = SqliteShortsIndexStore(applicationContext)
        shortsRepository = ShortsRepository(
            embyRepository = repository,
            store = shortsIndexStore,
            preferences = preferences,
            ioDispatcher = Dispatchers.IO,
            scope = appScope
        )
        // Non-blocking startup indexing, mapping and lightweight loopback local-server detection.
        appScope.launch {
            try {
                localIndexer.indexAppAccessibleMediaFolders()
                sessionStore.activeSession()?.let { session ->
                    localIndexer.rebuildMappings(launcherRepository.accountKey(session.serverId, session.userId))
                }
                val local = localServerDetector.detectJson(sessionStore.activeSession()?.serverId.orEmpty())
                launcherPreferences.lastLocalServerJson = local.toString()
                launcherPreferences.lastLocalServerCheckAt = System.currentTimeMillis()
            } catch (_: Exception) { }
        }
    }

    companion object {
        /**
         * True when Android currently has an active network (Wi-Fi, Ethernet or
         * mobile). Used only to classify unreachable errors; a transient false
         * result never clears a saved session.
         */
        fun hasActiveNetwork(context: Context): Boolean = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.activeNetwork != null
        } catch (_: Exception) {
            true
        }

        fun deviceDisplayName(): String {
            val maker = Build.MANUFACTURER?.trim().orEmpty()
            val model = Build.MODEL?.trim().orEmpty()
            return when {
                model.isEmpty() -> "Android device"
                maker.isEmpty() || model.startsWith(maker, ignoreCase = true) -> model
                else -> "$maker $model"
            }
        }
    }
}

/**
 * Minimal persistent key/value store used by [AppPreferences]. Extracting this
 * interface keeps preference serialization and persistence logic unit-testable
 * without Android framework dependencies.
 */
interface PreferenceStore {
    fun getString(key: String, defaultValue: String? = null): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun remove(key: String)
}

private class SharedPreferencesStore(
    private val prefs: SharedPreferences
) : PreferenceStore {
    override fun getString(key: String, defaultValue: String?): String? =
        prefs.getString(key, defaultValue)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/** User-configurable Shorts detection and navigation preferences. */
data class ShortsSettings(
    val autoDetect: Boolean = true,
    val showInNavigation: Boolean = true,
    val maxDurationSeconds: Int = ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS,
    val aspectRatioThreshold: Double = ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD,
    /** Tap-and-hold in Shorts/Horizontal feeds fast-forwards at [holdToSeekSpeed]. */
    val holdToSeek2x: Boolean = true,
    val holdToSeekSpeed: Float = DEFAULT_HOLD_TO_SEEK_SPEED
) {
    companion object {
        const val DEFAULT_HOLD_TO_SEEK_SPEED = 2f
        val HOLD_TO_SEEK_SPEED_PRESETS = listOf(1.5f, 2f, 3f)

        fun normalizeHoldToSeekSpeed(value: Float): Float {
            if (value.isNaN() || value.isInfinite()) return DEFAULT_HOLD_TO_SEEK_SPEED
            return value.coerceIn(1.25f, 4f)
        }
    }
}

/**
 * Non-secret user preferences that actually drive playback, library and home
 * dashboard behavior. Home layout and artwork settings are exposed as
 * [StateFlow]s so changes apply to the dashboard immediately and persist
 * independently of Emby sessions, library refreshes and app restarts.
 */
class AppPreferences(
    private val store: PreferenceStore
) {
    constructor(context: Context) : this(
        SharedPreferencesStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        )
    )

    /** When true, stream via server transcode instead of direct play/direct stream. */
    var preferTranscode: Boolean
        get() = store.getBoolean(KEY_PREFER_TRANSCODE, false)
        set(value) = store.putBoolean(KEY_PREFER_TRANSCODE, value)

    /** Automatically continue to the next queued episode when playback ends. */
    var autoPlayNext: Boolean
        get() = store.getBoolean(KEY_AUTO_PLAY_NEXT, true)
        set(value) = store.putBoolean(KEY_AUTO_PLAY_NEXT, value)

    /** Default library layout preference (grid vs list). */
    var gridView: Boolean
        get() = store.getBoolean(KEY_GRID_VIEW, true)
        set(value) = store.putBoolean(KEY_GRID_VIEW, value)

    /** Remember the last selected sort mode per library type. */
    fun lastSortFor(collectionType: String): String? =
        store.getString("sort_${collectionType.lowercase()}", null)

    fun setLastSort(collectionType: String, sortKey: String) {
        store.putString("sort_${collectionType.lowercase()}", sortKey)
    }

    // ------------------------------------------------------- Library preferences

    /** Persisted sort key for a specific library, falling back to library type. */
    fun librarySortFor(viewId: String, collectionType: String): String? =
        store.getString("libsort_${viewId.lowercase()}", null) ?: lastSortFor(collectionType)

    fun setLibrarySort(viewId: String, collectionType: String, sortKey: String) {
        store.putString("libsort_${viewId.lowercase()}", sortKey)
        setLastSort(collectionType, sortKey)
    }

    fun librarySortAscendingFor(viewId: String, default: Boolean): Boolean =
        store.getBoolean("libsort_asc_${viewId.lowercase()}", default)

    fun setLibrarySortAscending(viewId: String, ascending: Boolean) {
        store.putBoolean("libsort_asc_${viewId.lowercase()}", ascending)
    }

    /** Persisted grid artwork size for a specific library (and its library type). */
    fun libraryArtworkSizeFor(viewId: String, collectionType: String): ArtworkSize {
        val byView = store.getString("libsize_${viewId.lowercase()}", null)
        if (!byView.isNullOrBlank()) return ArtworkSize.fromKey(byView)
        val byType = store.getString("libsize_type_${collectionType.lowercase()}", null)
        if (!byType.isNullOrBlank()) return ArtworkSize.fromKey(byType)
        return ArtworkSize.MEDIUM
    }

    fun setLibraryArtworkSize(viewId: String, collectionType: String, size: ArtworkSize) {
        store.putString("libsize_${viewId.lowercase()}", size.name)
        store.putString("libsize_type_${collectionType.lowercase()}", size.name)
    }

    // ------------------------------------------------------------------ Navigation layout

    private val _navLayout = MutableStateFlow(
        NavLayoutCodec.decode(store.getString(KEY_NAV_LAYOUT, null))
            ?: NavCustomizationRules.defaultEntries()
    )
    val navLayout: StateFlow<List<NavDestinationPreference>> = _navLayout.asStateFlow()

    fun setNavLayout(entries: List<NavDestinationPreference>) {
        val sanitized = NavCustomizationRules.sanitize(entries)
        store.putString(KEY_NAV_LAYOUT, NavLayoutCodec.encode(sanitized))
        _navLayout.value = sanitized
    }

    fun resetNavLayout() {
        store.remove(KEY_NAV_LAYOUT)
        _navLayout.value = NavCustomizationRules.defaultEntries()
    }

    // ------------------------------------------------------------------ Home layout

    private val _homeLayout = MutableStateFlow(
        HomeLayoutCodec.decode(store.getString(KEY_HOME_LAYOUT, null))
    )
    val homeLayout: StateFlow<List<HomeSectionPreference>> = _homeLayout.asStateFlow()

    /** Persist a customized section order/visibility and notify the home dashboard. */
    fun setHomeLayout(entries: List<HomeSectionPreference>) {
        val sanitized = HomeLayoutRules.sanitize(entries)
        store.putString(KEY_HOME_LAYOUT, HomeLayoutCodec.encode(sanitized))
        _homeLayout.value = sanitized
    }

    /** Clear custom ordering/visibility so the server/default order is used. */
    fun resetHomeLayout() {
        store.remove(KEY_HOME_LAYOUT)
        _homeLayout.value = emptyList()
    }

    // ------------------------------------------------------------------ Home artwork

    private val _artwork = MutableStateFlow(
        ArtworkSettings(
            showArtwork = store.getBoolean(KEY_SHOW_ARTWORK, true),
            size = ArtworkSize.fromKey(store.getString(KEY_ARTWORK_SIZE, null))
        )
    )
    val artwork: StateFlow<ArtworkSettings> = _artwork.asStateFlow()

    fun setShowArtwork(show: Boolean) {
        store.putBoolean(KEY_SHOW_ARTWORK, show)
        _artwork.value = _artwork.value.copy(showArtwork = show)
    }

    fun setArtworkSize(size: ArtworkSize) {
        store.putString(KEY_ARTWORK_SIZE, size.name)
        _artwork.value = _artwork.value.copy(size = size)
    }

    // ------------------------------------------------------------------ Shorts

    private val _shortsSettings = MutableStateFlow(
        ShortsSettings(
            autoDetect = store.getBoolean(KEY_SHORTS_AUTO_DETECT, true),
            showInNavigation = store.getBoolean(KEY_SHORTS_SHOW_IN_NAV, true),
            maxDurationSeconds = ShortsClassifier.normalizeMaxDurationSeconds(
                store.getString(KEY_SHORTS_MAX_DURATION, null)?.toIntOrNull()
                    ?: ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS
            ),
            aspectRatioThreshold = ShortsClassifier.normalizeAspectThreshold(
                store.getString(KEY_SHORTS_ASPECT_THRESHOLD, null)?.toDoubleOrNull()
                    ?: ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD
            ),
            holdToSeek2x = store.getBoolean(KEY_SHORTS_HOLD_TO_SEEK_2X, true),
            holdToSeekSpeed = ShortsSettings.normalizeHoldToSeekSpeed(
                store.getString(KEY_SHORTS_HOLD_TO_SEEK_SPEED, null)?.toFloatOrNull()
                    ?: ShortsSettings.DEFAULT_HOLD_TO_SEEK_SPEED
            )
        )
    )
    val shortsSettings: StateFlow<ShortsSettings> = _shortsSettings.asStateFlow()

    fun setShortsAutoDetect(value: Boolean) {
        store.putBoolean(KEY_SHORTS_AUTO_DETECT, value)
        _shortsSettings.value = _shortsSettings.value.copy(autoDetect = value)
    }

    fun setShortsShowInNavigation(value: Boolean) {
        store.putBoolean(KEY_SHORTS_SHOW_IN_NAV, value)
        _shortsSettings.value = _shortsSettings.value.copy(showInNavigation = value)
    }

    fun setShortsMaxDurationSeconds(value: Int) {
        val normalized = ShortsClassifier.normalizeMaxDurationSeconds(value)
        store.putString(KEY_SHORTS_MAX_DURATION, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(maxDurationSeconds = normalized)
    }

    fun setShortsAspectRatioThreshold(value: Double) {
        val normalized = ShortsClassifier.normalizeAspectThreshold(value)
        store.putString(KEY_SHORTS_ASPECT_THRESHOLD, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(aspectRatioThreshold = normalized)
    }

    fun setShortsHoldToSeek2x(enabled: Boolean) {
        store.putBoolean(KEY_SHORTS_HOLD_TO_SEEK_2X, enabled)
        _shortsSettings.value = _shortsSettings.value.copy(holdToSeek2x = enabled)
    }

    fun setShortsHoldToSeekSpeed(speed: Float) {
        val normalized = ShortsSettings.normalizeHoldToSeekSpeed(speed)
        store.putString(KEY_SHORTS_HOLD_TO_SEEK_SPEED, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(holdToSeekSpeed = normalized)
    }

    /** Last Short the user was watching, used to restore feed position. */
    var shortsLastItemId: String
        get() = store.getString(KEY_SHORTS_LAST_ITEM, null).orEmpty()
        set(value) = store.putString(KEY_SHORTS_LAST_ITEM, value)

    /** Last landscape Short the user was watching, used to restore feed position. */
    var shortsLastLandscapeItemId: String
        get() = store.getString(KEY_SHORTS_LAST_LANDSCAPE_ITEM, null).orEmpty()
        set(value) = store.putString(KEY_SHORTS_LAST_LANDSCAPE_ITEM, value)

    // ------------------------------------------------------------------ App icon

    private val _appIconStyle = MutableStateFlow(
        AppIconStyle.fromKey(store.getString(KEY_APP_ICON_STYLE, null))
    )
    val appIconStyle: StateFlow<AppIconStyle> = _appIconStyle.asStateFlow()

    fun setAppIconStyle(style: AppIconStyle) {
        store.putString(KEY_APP_ICON_STYLE, style.key)
        _appIconStyle.value = style
    }

    /** Maximum duration (seconds) for landscape Shorts candidates. */
    var landscapeMaxDurationSeconds: Int
        get() = ShortsClassifier.normalizeMaxDurationSeconds(
            store.getString(KEY_SHORTS_LANDSCAPE_MAX_DURATION, null)?.toIntOrNull()
                ?: ShortsClassifier.LANDSCAPE_DEFAULT_MAX_DURATION_SECONDS
        )
        set(value) {
            val normalized = ShortsClassifier.normalizeMaxDurationSeconds(value)
            store.putString(KEY_SHORTS_LANDSCAPE_MAX_DURATION, normalized.toString())
        }

    /** Minimum width/height ratio for landscape Shorts candidates. */
    var landscapeAspectRatioThreshold: Double
        get() = ShortsClassifier.normalizeAspectThreshold(
            store.getString(KEY_SHORTS_LANDSCAPE_ASPECT_THRESHOLD, null)?.toDoubleOrNull()
                ?: ShortsClassifier.LANDSCAPE_DEFAULT_ASPECT_RATIO_THRESHOLD
        )
        set(value) {
            val normalized = ShortsClassifier.normalizeAspectThreshold(value)
            store.putString(KEY_SHORTS_LANDSCAPE_ASPECT_THRESHOLD, normalized.toString())
        }

    companion object {
        private const val PREFS_NAME = "emby_launcher_prefs"
        private const val KEY_PREFER_TRANSCODE = "prefer_transcode"
        private const val KEY_AUTO_PLAY_NEXT = "auto_play_next"
        private const val KEY_GRID_VIEW = "grid_view"
        private const val KEY_NAV_LAYOUT = "nav_layout_v1"
        private const val KEY_HOME_LAYOUT = "home_section_layout_v1"
        private const val KEY_SHOW_ARTWORK = "home_show_artwork"
        private const val KEY_ARTWORK_SIZE = "home_artwork_size"
        private const val KEY_SHORTS_AUTO_DETECT = "shorts_auto_detect"
        private const val KEY_SHORTS_SHOW_IN_NAV = "shorts_show_in_navigation"
        private const val KEY_SHORTS_MAX_DURATION = "shorts_max_duration_seconds"
        private const val KEY_SHORTS_ASPECT_THRESHOLD = "shorts_aspect_ratio_threshold"
        private const val KEY_SHORTS_HOLD_TO_SEEK_2X = "shorts_hold_to_seek_2x"
        private const val KEY_SHORTS_HOLD_TO_SEEK_SPEED = "shorts_hold_to_seek_speed"
        private const val KEY_SHORTS_LAST_ITEM = "shorts_last_item_id"
        private const val KEY_SHORTS_LAST_LANDSCAPE_ITEM = "shorts_last_landscape_item_id"
        private const val KEY_SHORTS_LANDSCAPE_MAX_DURATION = "shorts_landscape_max_duration_seconds"
        private const val KEY_SHORTS_LANDSCAPE_ASPECT_THRESHOLD = "shorts_landscape_aspect_ratio_threshold"
        private const val KEY_APP_ICON_STYLE = "app_icon_style"
    }
}

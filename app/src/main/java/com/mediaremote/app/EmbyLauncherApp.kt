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
import com.mediaremote.app.remote.controller.RemoteSessionController
import com.mediaremote.app.remote.data.RemoteSecureStore
import com.mediaremote.app.remote.data.RemoteSettingsStore
import kotlin.math.roundToInt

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
        // Restore a previously created standalone media server in a foreground
        // service so hosted libraries stay available while the app is backgrounded.
        com.mediaremote.app.server.ServerForegroundService.start(this)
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

    // Remote controller graph: process-scoped so a rotation or temporary
    // backgrounding never drops an authenticated session or held-input state.
    val remoteSecureStore = RemoteSecureStore(applicationContext)
    val remoteSettingsStore = RemoteSettingsStore(applicationContext)
    val remoteController = RemoteSessionController(
        secureStore = remoteSecureStore,
        settingsStore = remoteSettingsStore,
        deviceName = deviceName,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    )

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
    val smartChapters: SmartChaptersEngine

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
        smartChapters = SmartChaptersEngine(
            context = applicationContext,
            repository = launcherRepository,
            embyRepository = repository,
            preferences = preferences,
            deviceId = deviceId,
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

/** Global Skip Intro preference shared by the normal player and both Shorts feeds. */
data class SkipIntroSettings(
    val enabled: Boolean = SkipIntroRules.DEFAULT_ENABLED,
    val seconds: Int = SkipIntroRules.DEFAULT_SECONDS
)

/** Where the compact landscape action column sits by default. */
enum class ShortsLandscapeControlsPosition(val key: String, val label: String) {
    RIGHT("right", "Right side (default)"),
    LEFT("left", "Left side");

    companion object {
        fun fromKey(value: String?): ShortsLandscapeControlsPosition =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) } ?: RIGHT
    }
}

/** Scale of the Shorts on-video action controls. Touch targets stay 48 dp. */
enum class ShortsControlScale(val key: String, val label: String, val scale: Float) {
    COMPACT("compact", "Compact", 0.88f),
    NORMAL("normal", "Normal", 1f),
    LARGE("large", "Large", 1.14f);

    companion object {
        fun fromKey(value: String?): ShortsControlScale =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) } ?: NORMAL
    }
}

/** Vertical gap between Shorts action buttons. */
enum class ShortsControlSpacing(val key: String, val label: String, val spacingDp: Int) {
    COMPACT("compact", "Compact", 4),
    NORMAL("normal", "Normal", 8),
    RELAXED("relaxed", "Relaxed", 12);

    companion object {
        fun fromKey(value: String?): ShortsControlSpacing =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) } ?: NORMAL
    }
}

/**
 * User-configurable Shorts detection, playback-gesture and player-appearance
 * preferences. Existing keys/fields are kept compatible; new fields default to
 * sensible values for existing installations.
 */
data class ShortsSettings(
    val autoDetect: Boolean = true,
    val maxDurationSeconds: Int = ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS,
    val aspectRatioThreshold: Double = ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD,
    /** Tap-and-hold in Shorts/Horizontal feeds temporarily plays at [holdToSeekSpeed]. */
    val holdToSeek2x: Boolean = true,
    val holdToSeekSpeed: Float = DEFAULT_HOLD_TO_SEEK_SPEED,
    /** Left-edge vertical swipe brightness gesture. */
    val brightnessGestureEnabled: Boolean = true,
    /** Right-edge vertical swipe media-volume gesture. */
    val volumeGestureEnabled: Boolean = true,
    val brightnessSensitivity: Float = DEFAULT_GESTURE_SENSITIVITY,
    val volumeSensitivity: Float = DEFAULT_GESTURE_SENSITIVITY,
    /** How long the user must hold before temporary speed activates. */
    val holdToSeekDelayMs: Int = DEFAULT_HOLD_TO_SEEK_DELAY_MS,
    /** Whether the on-video action column is shown (top bar/exit stays available). */
    val showPlaybackControls: Boolean = true,
    /** Auto-hide top bar/info/actions during uninterrupted playback. */
    val autoHideControls: Boolean = true,
    val controlsAutoHideMs: Int = DEFAULT_CONTROLS_AUTO_HIDE_MS,
    /** Show minimal on-screen brightness/volume/playback-speed feedback. */
    val showGestureIndicators: Boolean = true,
    val landscapeControlsPosition: ShortsLandscapeControlsPosition = ShortsLandscapeControlsPosition.RIGHT,
    val controlScale: ShortsControlScale = ShortsControlScale.NORMAL,
    val controlSpacing: ShortsControlSpacing = ShortsControlSpacing.NORMAL
) {
    companion object {
        const val DEFAULT_HOLD_TO_SEEK_SPEED = 2f
        val HOLD_TO_SEEK_SPEED_PRESETS = listOf(1.5f, 2f, 3f)

        const val DEFAULT_GESTURE_SENSITIVITY = ShortsGestureRules.DEFAULT_SENSITIVITY
        const val MIN_GESTURE_SENSITIVITY = ShortsGestureRules.MIN_SENSITIVITY
        const val MAX_GESTURE_SENSITIVITY = ShortsGestureRules.MAX_SENSITIVITY

        const val DEFAULT_HOLD_TO_SEEK_DELAY_MS = 300
        const val MIN_HOLD_TO_SEEK_DELAY_MS = 150
        const val MAX_HOLD_TO_SEEK_DELAY_MS = 1200
        val HOLD_TO_SEEK_DELAY_PRESETS = listOf(200, 300, 500, 800)

        const val DEFAULT_CONTROLS_AUTO_HIDE_MS = 3600
        const val MIN_CONTROLS_AUTO_HIDE_MS = 1500
        const val MAX_CONTROLS_AUTO_HIDE_MS = 10_000
        val CONTROLS_AUTO_HIDE_PRESETS = listOf(2000, 3600, 6000)

        fun normalizeHoldToSeekSpeed(value: Float): Float {
            if (value.isNaN() || value.isInfinite()) return DEFAULT_HOLD_TO_SEEK_SPEED
            return value.coerceIn(1.25f, 4f)
        }

        /** Round gesture sensitivity to clean 5% steps inside 0.5..2.0. */
        fun normalizeGestureSensitivity(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_GESTURE_SENSITIVITY
            val clamped = value.coerceIn(MIN_GESTURE_SENSITIVITY, MAX_GESTURE_SENSITIVITY)
            return (clamped * 20f).roundToInt() / 20f
        }

        fun normalizeHoldToSeekDelayMs(value: Int): Int =
            value.coerceIn(MIN_HOLD_TO_SEEK_DELAY_MS, MAX_HOLD_TO_SEEK_DELAY_MS)

        fun normalizeControlsAutoHideMs(value: Int): Int =
            value.coerceIn(MIN_CONTROLS_AUTO_HIDE_MS, MAX_CONTROLS_AUTO_HIDE_MS)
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

    /** Remember Me: securely store sign-in credentials for automatic re-authentication. */
    var rememberMeEnabled: Boolean
        get() = store.getBoolean(KEY_REMEMBER_ME, true)
        set(value) { store.putBoolean(KEY_REMEMBER_ME, value) }

    /**
     * Upgrades from builds where automatic audio analysis defaulted to true:
     * clear the persisted opt-in once so existing installs stop launching
     * background MediaCodec decoding during library playback.
     */
    init {
        if (!store.getBoolean(KEY_SMART_CHAPTERS_AUTO_ANALYZE_MIGRATED, false)) {
            store.putBoolean(KEY_SMART_CHAPTERS_AUTO_ANALYZE, SmartChaptersSettings.DEFAULT_AUTO_ANALYZE)
            store.putBoolean(KEY_SMART_CHAPTERS_AUTO_ANALYZE_MIGRATED, true)
        }
    }

    /** Application-owned Smart Chapters analysis preferences. */
    private val _smartChapters = MutableStateFlow(
        SmartChaptersSettings(
            enabled = store.getBoolean(KEY_SMART_CHAPTERS_ENABLED, SmartChaptersSettings.DEFAULT_ENABLED),
            autoAnalyze = store.getBoolean(KEY_SMART_CHAPTERS_AUTO_ANALYZE, SmartChaptersSettings.DEFAULT_AUTO_ANALYZE),
            sensitivity = SmartChaptersSettings.normalizeSensitivity(
                store.getString(KEY_SMART_CHAPTERS_SENSITIVITY, null)?.toFloatOrNull()
                    ?: SmartChaptersSettings.DEFAULT_SENSITIVITY
            ),
            minSpacingSeconds = SmartChaptersSettings.normalizeSpacing(
                store.getString(KEY_SMART_CHAPTERS_MIN_SPACING, null)?.toIntOrNull()
                    ?: SmartChaptersSettings.DEFAULT_MIN_SPACING_SECONDS
            )
        )
    )
    val smartChapters: StateFlow<SmartChaptersSettings> = _smartChapters.asStateFlow()

    fun setSmartChaptersSettings(settings: SmartChaptersSettings) {
        val normalized = settings.copy(
            sensitivity = SmartChaptersSettings.normalizeSensitivity(settings.sensitivity),
            minSpacingSeconds = SmartChaptersSettings.normalizeSpacing(settings.minSpacingSeconds)
        )
        store.putBoolean(KEY_SMART_CHAPTERS_ENABLED, normalized.enabled)
        store.putBoolean(KEY_SMART_CHAPTERS_AUTO_ANALYZE, normalized.autoAnalyze)
        store.putString(KEY_SMART_CHAPTERS_SENSITIVITY, normalized.sensitivity.toString())
        store.putString(KEY_SMART_CHAPTERS_MIN_SPACING, normalized.minSpacingSeconds.toString())
        _smartChapters.value = normalized
    }

    /** Global Skip Intro setting applied to movies, episodes, vertical and horizontal Shorts. */
    private val _skipIntro = MutableStateFlow(
        SkipIntroSettings(
            enabled = store.getBoolean(KEY_SKIP_INTRO_ENABLED, SkipIntroRules.DEFAULT_ENABLED),
            seconds = SkipIntroRules.normalizeSeconds(
                store.getString(KEY_SKIP_INTRO_SECONDS, null)?.toIntOrNull()
                    ?: SkipIntroRules.DEFAULT_SECONDS
            )
        )
    )
    val skipIntro: StateFlow<SkipIntroSettings> = _skipIntro.asStateFlow()

    var skipIntroEnabled: Boolean
        get() = _skipIntro.value.enabled
        set(value) {
            store.putBoolean(KEY_SKIP_INTRO_ENABLED, value)
            _skipIntro.value = _skipIntro.value.copy(enabled = value)
        }

    var skipIntroSeconds: Int
        get() = _skipIntro.value.seconds
        set(value) {
            val normalized = SkipIntroRules.normalizeSeconds(value)
            store.putString(KEY_SKIP_INTRO_SECONDS, normalized.toString())
            _skipIntro.value = _skipIntro.value.copy(seconds = normalized)
        }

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
            ),
            brightnessGestureEnabled = store.getBoolean(KEY_SHORTS_BRIGHTNESS_GESTURE, true),
            volumeGestureEnabled = store.getBoolean(KEY_SHORTS_VOLUME_GESTURE, true),
            brightnessSensitivity = ShortsSettings.normalizeGestureSensitivity(
                store.getString(KEY_SHORTS_BRIGHTNESS_SENSITIVITY, null)?.toFloatOrNull()
                    ?: ShortsSettings.DEFAULT_GESTURE_SENSITIVITY
            ),
            volumeSensitivity = ShortsSettings.normalizeGestureSensitivity(
                store.getString(KEY_SHORTS_VOLUME_SENSITIVITY, null)?.toFloatOrNull()
                    ?: ShortsSettings.DEFAULT_GESTURE_SENSITIVITY
            ),
            holdToSeekDelayMs = ShortsSettings.normalizeHoldToSeekDelayMs(
                store.getString(KEY_SHORTS_HOLD_DELAY_MS, null)?.toIntOrNull()
                    ?: ShortsSettings.DEFAULT_HOLD_TO_SEEK_DELAY_MS
            ),
            showPlaybackControls = store.getBoolean(KEY_SHORTS_SHOW_CONTROLS, true),
            autoHideControls = store.getBoolean(KEY_SHORTS_AUTO_HIDE_CONTROLS, true),
            controlsAutoHideMs = ShortsSettings.normalizeControlsAutoHideMs(
                store.getString(KEY_SHORTS_AUTO_HIDE_MS, null)?.toIntOrNull()
                    ?: ShortsSettings.DEFAULT_CONTROLS_AUTO_HIDE_MS
            ),
            showGestureIndicators = store.getBoolean(KEY_SHORTS_GESTURE_INDICATORS, true),
            landscapeControlsPosition = ShortsLandscapeControlsPosition.fromKey(
                store.getString(KEY_SHORTS_LANDSCAPE_CONTROLS_POSITION, null)
            ),
            controlScale = ShortsControlScale.fromKey(
                store.getString(KEY_SHORTS_CONTROL_SCALE, null)
            ),
            controlSpacing = ShortsControlSpacing.fromKey(
                store.getString(KEY_SHORTS_CONTROL_SPACING, null)
            )
        )
    )
    val shortsSettings: StateFlow<ShortsSettings> = _shortsSettings.asStateFlow()

    fun setShortsAutoDetect(value: Boolean) {
        store.putBoolean(KEY_SHORTS_AUTO_DETECT, value)
        _shortsSettings.value = _shortsSettings.value.copy(autoDetect = value)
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

    fun setShortsBrightnessGestureEnabled(enabled: Boolean) {
        store.putBoolean(KEY_SHORTS_BRIGHTNESS_GESTURE, enabled)
        _shortsSettings.value = _shortsSettings.value.copy(brightnessGestureEnabled = enabled)
    }

    fun setShortsVolumeGestureEnabled(enabled: Boolean) {
        store.putBoolean(KEY_SHORTS_VOLUME_GESTURE, enabled)
        _shortsSettings.value = _shortsSettings.value.copy(volumeGestureEnabled = enabled)
    }

    fun setShortsBrightnessSensitivity(value: Float) {
        val normalized = ShortsSettings.normalizeGestureSensitivity(value)
        store.putString(KEY_SHORTS_BRIGHTNESS_SENSITIVITY, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(brightnessSensitivity = normalized)
    }

    fun setShortsVolumeSensitivity(value: Float) {
        val normalized = ShortsSettings.normalizeGestureSensitivity(value)
        store.putString(KEY_SHORTS_VOLUME_SENSITIVITY, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(volumeSensitivity = normalized)
    }

    fun setShortsHoldToSeekDelayMs(value: Int) {
        val normalized = ShortsSettings.normalizeHoldToSeekDelayMs(value)
        store.putString(KEY_SHORTS_HOLD_DELAY_MS, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(holdToSeekDelayMs = normalized)
    }

    fun setShortsShowPlaybackControls(show: Boolean) {
        store.putBoolean(KEY_SHORTS_SHOW_CONTROLS, show)
        _shortsSettings.value = _shortsSettings.value.copy(showPlaybackControls = show)
    }

    fun setShortsAutoHideControls(enabled: Boolean) {
        store.putBoolean(KEY_SHORTS_AUTO_HIDE_CONTROLS, enabled)
        _shortsSettings.value = _shortsSettings.value.copy(autoHideControls = enabled)
    }

    fun setShortsControlsAutoHideMs(value: Int) {
        val normalized = ShortsSettings.normalizeControlsAutoHideMs(value)
        store.putString(KEY_SHORTS_AUTO_HIDE_MS, normalized.toString())
        _shortsSettings.value = _shortsSettings.value.copy(controlsAutoHideMs = normalized)
    }

    fun setShortsShowGestureIndicators(show: Boolean) {
        store.putBoolean(KEY_SHORTS_GESTURE_INDICATORS, show)
        _shortsSettings.value = _shortsSettings.value.copy(showGestureIndicators = show)
    }

    fun setShortsLandscapeControlsPosition(position: ShortsLandscapeControlsPosition) {
        store.putString(KEY_SHORTS_LANDSCAPE_CONTROLS_POSITION, position.key)
        _shortsSettings.value = _shortsSettings.value.copy(landscapeControlsPosition = position)
    }

    fun setShortsControlScale(scale: ShortsControlScale) {
        store.putString(KEY_SHORTS_CONTROL_SCALE, scale.key)
        _shortsSettings.value = _shortsSettings.value.copy(controlScale = scale)
    }

    fun setShortsControlSpacing(spacing: ShortsControlSpacing) {
        store.putString(KEY_SHORTS_CONTROL_SPACING, spacing.key)
        _shortsSettings.value = _shortsSettings.value.copy(controlSpacing = spacing)
    }

    /** Reset only Shorts player/gesture preferences; detection settings stay as chosen. */
    fun restoreShortsPlayerDefaults() {
        listOf(
            KEY_SHORTS_HOLD_TO_SEEK_2X,
            KEY_SHORTS_HOLD_TO_SEEK_SPEED,
            KEY_SHORTS_BRIGHTNESS_GESTURE,
            KEY_SHORTS_VOLUME_GESTURE,
            KEY_SHORTS_BRIGHTNESS_SENSITIVITY,
            KEY_SHORTS_VOLUME_SENSITIVITY,
            KEY_SHORTS_HOLD_DELAY_MS,
            KEY_SHORTS_SHOW_CONTROLS,
            KEY_SHORTS_AUTO_HIDE_CONTROLS,
            KEY_SHORTS_AUTO_HIDE_MS,
            KEY_SHORTS_GESTURE_INDICATORS,
            KEY_SHORTS_LANDSCAPE_CONTROLS_POSITION,
            KEY_SHORTS_CONTROL_SCALE,
            KEY_SHORTS_CONTROL_SPACING
        ).forEach { store.remove(it) }
        _shortsSettings.value = _shortsSettings.value.copy(
            holdToSeek2x = true,
            holdToSeekSpeed = ShortsSettings.DEFAULT_HOLD_TO_SEEK_SPEED,
            brightnessGestureEnabled = true,
            volumeGestureEnabled = true,
            brightnessSensitivity = ShortsSettings.DEFAULT_GESTURE_SENSITIVITY,
            volumeSensitivity = ShortsSettings.DEFAULT_GESTURE_SENSITIVITY,
            holdToSeekDelayMs = ShortsSettings.DEFAULT_HOLD_TO_SEEK_DELAY_MS,
            showPlaybackControls = true,
            autoHideControls = true,
            controlsAutoHideMs = ShortsSettings.DEFAULT_CONTROLS_AUTO_HIDE_MS,
            showGestureIndicators = true,
            landscapeControlsPosition = ShortsLandscapeControlsPosition.RIGHT,
            controlScale = ShortsControlScale.NORMAL,
            controlSpacing = ShortsControlSpacing.NORMAL
        )
    }

    /** Last Short the user was watching, used to restore feed position. */
    var shortsLastItemId: String
        get() = store.getString(KEY_SHORTS_LAST_ITEM, null).orEmpty()
        set(value) = store.putString(KEY_SHORTS_LAST_ITEM, value)

    /** Last landscape Short the user was watching, used to restore feed position. */
    var shortsLastLandscapeItemId: String
        get() = store.getString(KEY_SHORTS_LAST_LANDSCAPE_ITEM, null).orEmpty()
        set(value) = store.putString(KEY_SHORTS_LAST_LANDSCAPE_ITEM, value)

    /** Last vertical Shorts shuffled order, used to avoid repeating it on reopen. */
    var shortsLastVerticalShuffleOrder: List<String>
        get() = decodeShuffleOrder(store.getString(KEY_SHORTS_LAST_VERTICAL_SHUFFLE_ORDER, null))
        set(value) = store.putString(
            KEY_SHORTS_LAST_VERTICAL_SHUFFLE_ORDER,
            encodeShuffleOrder(value)
        )

    /** Last horizontal/landscape shuffled order, tracked independently. */
    var shortsLastLandscapeShuffleOrder: List<String>
        get() = decodeShuffleOrder(store.getString(KEY_SHORTS_LAST_LANDSCAPE_SHUFFLE_ORDER, null))
        set(value) = store.putString(
            KEY_SHORTS_LAST_LANDSCAPE_SHUFFLE_ORDER,
            encodeShuffleOrder(value)
        )

    private fun encodeShuffleOrder(ids: List<String>): String =
        ids.filter { it.isNotBlank() }.joinToString(SHUFFLE_ORDER_SEPARATOR)

    private fun decodeShuffleOrder(raw: String?): List<String> =
        raw?.split(SHUFFLE_ORDER_SEPARATOR)?.filter { it.isNotBlank() } ?: emptyList()

    /** Persisted sort order for the independent landscape video feed. */
    var shortsLandscapeFeedOrder: ShortsLandscapeFeedOrder
        get() = ShortsLandscapeFeedOrder.fromKey(
            store.getString(KEY_SHORTS_LANDSCAPE_FEED_ORDER, null)
        )
        set(value) = store.putString(KEY_SHORTS_LANDSCAPE_FEED_ORDER, value.key)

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
        private const val KEY_REMEMBER_ME = "remember_me_enabled"
        private const val KEY_SKIP_INTRO_ENABLED = "skip_intro_enabled"
        private const val KEY_SKIP_INTRO_SECONDS = "skip_intro_seconds"
        private const val KEY_SMART_CHAPTERS_ENABLED = "smart_chapters_enabled"
        private const val KEY_SMART_CHAPTERS_AUTO_ANALYZE = "smart_chapters_auto_analyze"
        private const val KEY_SMART_CHAPTERS_AUTO_ANALYZE_MIGRATED = "smart_chapters_auto_analyze_migrated_v204"
        private const val KEY_SMART_CHAPTERS_SENSITIVITY = "smart_chapters_sensitivity"
        private const val KEY_SMART_CHAPTERS_MIN_SPACING = "smart_chapters_min_spacing_seconds"
        private const val KEY_NAV_LAYOUT = "nav_layout_v1"
        private const val KEY_HOME_LAYOUT = "home_section_layout_v1"
        private const val KEY_SHOW_ARTWORK = "home_show_artwork"
        private const val KEY_ARTWORK_SIZE = "home_artwork_size"
        private const val KEY_SHORTS_AUTO_DETECT = "shorts_auto_detect"
        private const val KEY_SHORTS_MAX_DURATION = "shorts_max_duration_seconds"
        private const val KEY_SHORTS_ASPECT_THRESHOLD = "shorts_aspect_ratio_threshold"
        private const val KEY_SHORTS_HOLD_TO_SEEK_2X = "shorts_hold_to_seek_2x"
        private const val KEY_SHORTS_HOLD_TO_SEEK_SPEED = "shorts_hold_to_seek_speed"
        private const val KEY_SHORTS_BRIGHTNESS_GESTURE = "shorts_brightness_gesture_enabled"
        private const val KEY_SHORTS_VOLUME_GESTURE = "shorts_volume_gesture_enabled"
        private const val KEY_SHORTS_BRIGHTNESS_SENSITIVITY = "shorts_brightness_sensitivity"
        private const val KEY_SHORTS_VOLUME_SENSITIVITY = "shorts_volume_sensitivity"
        private const val KEY_SHORTS_HOLD_DELAY_MS = "shorts_hold_delay_ms"
        private const val KEY_SHORTS_SHOW_CONTROLS = "shorts_show_playback_controls"
        private const val KEY_SHORTS_AUTO_HIDE_CONTROLS = "shorts_auto_hide_controls"
        private const val KEY_SHORTS_AUTO_HIDE_MS = "shorts_controls_auto_hide_ms"
        private const val KEY_SHORTS_GESTURE_INDICATORS = "shorts_gesture_indicators"
        private const val KEY_SHORTS_LANDSCAPE_CONTROLS_POSITION = "shorts_landscape_controls_position"
        private const val KEY_SHORTS_CONTROL_SCALE = "shorts_control_scale"
        private const val KEY_SHORTS_CONTROL_SPACING = "shorts_control_spacing"
        private const val KEY_SHORTS_LAST_ITEM = "shorts_last_item_id"
        private const val KEY_SHORTS_LAST_LANDSCAPE_ITEM = "shorts_last_landscape_item_id"
        private const val KEY_SHORTS_LAST_VERTICAL_SHUFFLE_ORDER = "shorts_last_shuffle_order_vertical"
        private const val KEY_SHORTS_LAST_LANDSCAPE_SHUFFLE_ORDER = "shorts_last_shuffle_order_landscape"
        private const val SHUFFLE_ORDER_SEPARATOR = "\u001F"
        private const val KEY_SHORTS_LANDSCAPE_FEED_ORDER = "shorts_landscape_feed_order"
        private const val KEY_SHORTS_LANDSCAPE_MAX_DURATION = "shorts_landscape_max_duration_seconds"
        private const val KEY_SHORTS_LANDSCAPE_ASPECT_THRESHOLD = "shorts_landscape_aspect_ratio_threshold"
        private const val KEY_APP_ICON_STYLE = "app_icon_style"
    }
}

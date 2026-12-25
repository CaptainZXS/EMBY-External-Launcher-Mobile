package com.mediaremote.app

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mediaremote.app.ui.GeneralPlayerCallbacks
import com.mediaremote.app.ui.GeneralPlayerControls
import com.mediaremote.app.ui.GeneralPlayerUiState
import com.mediaremote.app.ui.ShortsBrightnessController
import com.mediaremote.app.ui.ShortsVolumeController
import com.mediaremote.app.ui.rememberGeneralPlayerGestures
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
@Suppress("UnsafeOptInUsageError")
class PlayerActivity : Activity(), Player.Listener {

    companion object {
        const val EXTRA_ITEM_ID = "itemId"
        const val EXTRA_QUEUE_IDS = "queueItemIds"
        const val EXTRA_TITLE = "title"
        const val EXTRA_LOCAL_URI = "localUri"
        const val EXTRA_START_POSITION_MS = "startPositionMs"
        private const val PROGRESS_INTERVAL_MS = 10_000L
        private const val CONTROLS_HIDE_DELAY_MS = 3_000L
        private const val PLAYER_CORNER_RADIUS_DP = 16
        const val CONTROLS_DOCK_DP = 112
        private const val VOLUME_REPORT_INTERVAL_MS = 500L
        private const val SEEK_REPORT_INTERVAL_MS = 750L
    }

    private data class EmbyMediaStream(
        val index: Int,
        val type: String,
        val codec: String,
        val language: String,
        val displayTitle: String,
        val isExternal: Boolean,
        val isDefault: Boolean,
        val width: Int?,
        val height: Int?,
        val deliveryUrl: String
    )

    private data class EmbyChapter(val startTicks: Long, val name: String)

    private data class EmbySource(
        val id: String,
        val container: String,
        val directStreamUrl: String,
        val transcodingUrl: String,
        val supportsDirectPlay: Boolean,
        val supportsDirectStream: Boolean,
        val supportsTranscoding: Boolean,
        val defaultAudioIndex: Int?,
        val defaultSubtitleIndex: Int?,
        val runTimeTicks: Long,
        val streams: List<EmbyMediaStream>,
        val chapters: List<EmbyChapter>
    )

    private data class EmbyItemDetails(
        val id: String,
        val name: String,
        val type: String,
        val seriesId: String,
        val seriesName: String,
        val seasonId: String,
        val parentIndexNumber: Int?,
        val indexNumber: Int?,
        val productionYear: Int?,
        val runTimeTicks: Long,
        val playbackPositionTicks: Long,
        val mediaSources: List<EmbySource>,
        val chapters: List<EmbyChapter>,
        val streams: List<EmbyMediaStream>
    )

    private data class ResolvedPlayback(
        val url: String,
        val mimeType: String?,
        val mediaSourceId: String,
        val playMethod: String,
        val isTranscode: Boolean,
        val source: EmbySource
    )

    private data class CueTransition(val positionMs: Long, val text: String, val bitmap: Bitmap?)

    /** Unified timeline entry: Emby original chapters and application Smart Chapters stay distinct. */
    private data class MergedChapter(
        val id: String,
        val startMs: Long,
        val title: String,
        val isSmart: Boolean,
        val category: String = "",
        val confidence: Float = 0f,
        val smartChapter: SmartChapter? = null
    )

    private lateinit var session: EmbySession
    private lateinit var embyStore: EmbySessionStore
    private var launcherApp: EmbyLauncherApp? = null
    private var localMode = false
    private var localUriText = ""
    private var pendingStartPositionMs: Long = -1L
    private var itemTitleFallback: String = ""
    private lateinit var authClient: EmbyAuthClient
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var player: ExoPlayer

    private lateinit var playerView: PlayerView
    private lateinit var videoStage: View
    private lateinit var playerContainer: View
    private lateinit var playerControls: ComposeView
    private lateinit var subtitleContainer: View
    private lateinit var subtitleText: TextView
    private lateinit var subtitleImage: ImageView
    private lateinit var bufferingSpinner: ProgressBar
    private lateinit var errorOverlay: View
    private lateinit var errorTitle: TextView
    private lateinit var errorText: TextView
    private lateinit var errorRetryBtn: View

    /** Compose-observable state bridge; playback state remains owned by PlayerActivity/ExoPlayer. */
    private val uiState: MutableState<GeneralPlayerUiState> = mutableStateOf(GeneralPlayerUiState())
    private lateinit var brightnessController: ShortsBrightnessController
    private lateinit var volumeController: ShortsVolumeController
    private lateinit var controlCallbacks: GeneralPlayerCallbacks

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val reportExecutor = Executors.newSingleThreadExecutor()

    private var itemId: String = ""
    private var queueItemIds = mutableListOf<String>()
    private var episodeQueue = mutableListOf<String>()
    private var currentItem: EmbyItemDetails? = null
    private var currentSource: EmbySource? = null
    private var currentPlayback: ResolvedPlayback? = null
    private var playSessionId = ""
    private var chapters: List<EmbyChapter> = emptyList()
    private var smartChapters: List<SmartChapter> = emptyList()
    private var smartChaptersEnabled = true
    private var analysisStatus = ""
    private var currentChapterLabel = ""
    private var chapterSourceLabel = ""
    private var currentChapterIndex = -1
    private var selectedAudioStreamIndex: Int? = null
    private var selectedSubtitleStreamIndex: Int? = null
    private var subtitleOffsetMs = 0L
    private var currentSpeed = 1f
    private var muted = false
    private var lastNonZeroVolume = 0.7f
    private var gestureSensitivity = GeneralPlayerGestureRules.DEFAULT_SENSITIVITY
    private var seekIncrementMs = GeneralPlayerGestureRules.DEFAULT_SEEK_INCREMENT_MS
    private var lastKnownPositionMs = 0L
    private var lastProgressReportAt = 0L
    private var lastReportedPositionMs = 0L
    private var lastSeekReportAt = 0L
    private var lastVolumeReportAt = 0L
    private var isPrepared = false
    private var isBuffering = false
    private var preferTranscode = false
    private var autoPlayNext = true
    private var skipIntroEnabled = SkipIntroRules.DEFAULT_ENABLED
    private var skipIntroSeconds = SkipIntroRules.DEFAULT_SECONDS
    private var pendingIntroSkip = false
    private var introSkipApplied = false
    private var isSeeking = false
    private var controlsVisible = true
    private var isImmersive = false
    private var isLocked = false
    private var videoWidthPx: Int? = null
    private var videoHeightPx: Int? = null
    private var originalRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var displayModeIndex = 0
    private var currentDialog: Dialog? = null
    private var subtitleOffsetValueView: TextView? = null
    private var suppressNextCueClear = false
    private val subtitleTransitions = mutableListOf<CueTransition>()
    private var currentSubtitleText = ""
    private var currentSubtitleBitmap: Bitmap? = null

    private var lastAnalysisState: String = ""

    private val progressTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val analysis = launcherApp?.container?.smartChapters?.analysisState?.value
                ?.takeIf { it.itemId == itemId }
            val status = analysis?.status.orEmpty()
            if (status != lastAnalysisState) {
                val completed = lastAnalysisState == "RUNNING" && status == "COMPLETE"
                lastAnalysisState = status
                analysisStatus = if (status == "RUNNING") "RUNNING" else ""
                if (completed) loadSmartChapters(itemId) else syncUiState()
            }
            updateProgressUi()
            mainHandler.postDelayed(this, 100)
        }
    }

    private val hideControlsRunnable = Runnable {
        if (player.isPlaying && !isSeeking && controlsVisible) hideControls()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        originalRequestedOrientation = requestedOrientation
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        embyStore = EmbySessionStore(applicationContext)
        launcherApp = application as? EmbyLauncherApp
        localUriText = intent.getStringExtra(EXTRA_LOCAL_URI).orEmpty()
        pendingStartPositionMs = intent.getLongExtra(EXTRA_START_POSITION_MS, -1L)
        itemTitleFallback = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val appPrefs = launcherApp?.container?.preferences
        preferTranscode = appPrefs?.preferTranscode ?: false
        autoPlayNext = appPrefs?.autoPlayNext ?: true
        skipIntroEnabled = appPrefs?.skipIntroEnabled ?: SkipIntroRules.DEFAULT_ENABLED
        skipIntroSeconds = appPrefs?.skipIntroSeconds ?: SkipIntroRules.DEFAULT_SECONDS
        smartChaptersEnabled = launcherApp?.container?.smartChapters?.settings?.value?.enabled ?: true
        val nativePrefs = LauncherPreferences(applicationContext)
        gestureSensitivity = nativePrefs.playerGestureSensitivity
        seekIncrementMs = nativePrefs.playerSeekIncrementMs
        val loaded = embyStore.load()
        val savedProfile = try {
            launcherApp?.container?.sessionStore?.activeProfile()
        } catch (_: Exception) { null }
        if (loaded != null) {
            session = loaded
        } else if (localUriText.isNotBlank() || savedProfile != null) {
            // Local/offline playback can proceed without an active token using the saved profile identity.
            session = EmbySession(
                profileKey = savedProfile?.optString("key").orEmpty(),
                serverUrl = savedProfile?.optString("serverUrl").orEmpty(),
                accessToken = "",
                userId = savedProfile?.optString("userId").orEmpty(),
                userName = savedProfile?.optString("userName").orEmpty(),
                serverId = savedProfile?.optString("serverId").orEmpty(),
                serverName = savedProfile?.optString("serverName").orEmpty(),
                serverVersion = savedProfile?.optString("serverVersion").orEmpty()
            )
        } else {
            Toast.makeText(this, "Sign in to your Emby account first.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        authClient = EmbyAuthClient(applicationContext, deviceName())
        setContentView(R.layout.activity_player)
        bindViews()
        itemId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        val titleExtra = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (itemId.isBlank() && localUriText.isNotBlank()) {
            itemId = "local:" + ArtworkStore.sha256(localUriText).take(24)
        }
        if (itemId.isBlank() && localUriText.isBlank()) {
            Toast.makeText(this, "No media item selected.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        brightnessController = ShortsBrightnessController(this)
        volumeController = ShortsVolumeController(applicationContext)
        lastNonZeroVolume = volumeController.currentFraction().takeIf { it > 0.01f } ?: 0.7f
        isImmersive = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        queueItemIds = parseQueueIds(intent.getStringExtra(EXTRA_QUEUE_IDS))
        setupPlayer()
        setupControls()
        setupPlayerStage()
        setupInsets()
        applyImmersive(isImmersive)
        if (localUriText.isNotBlank()) {
            loadLocalMedia(localUriText, itemId, itemTitleFallback.ifBlank { titleExtra })
        } else {
            loadItem(itemId, pendingStartPositionMs.takeIf { it >= 0 })
        }
        mainHandler.post(progressTicker)
    }

    private fun isLocalUriAccessible(uriText: String): Boolean {
        return try {
            val uri = Uri.parse(uriText)
            if (uri.scheme == "file") {
                val f = java.io.File(uri.path ?: return false)
                return f.exists() && f.canRead()
            }
            if (uri.scheme == "content") {
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { return true } ?: return false
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun loadLocalMedia(uriText: String, mediaItemId: String, title: String) {
        localMode = true
        itemId = mediaItemId
        val cachedTitle = title.ifBlank {
            try {
                val container = launcherApp?.container
                val offline = container?.offlineCache?.offlineLibrary(session)
                var found = ""
                val items = offline?.optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val it = items.optJSONObject(i) ?: continue
                        if (it.optString("_localUri") == uriText || it.optString("Id") == mediaItemId) {
                            found = it.optString("Name"); break
                        }
                    }
                }
                found
            } catch (_: Exception) { "" }
        }.ifBlank { "Local media" }
        val details = EmbyItemDetails(
            id = itemId,
            name = cachedTitle,
            type = "Video",
            seriesId = "",
            seriesName = "",
            seasonId = "",
            parentIndexNumber = null,
            indexNumber = null,
            productionYear = null,
            runTimeTicks = 0L,
            playbackPositionTicks = if (pendingStartPositionMs >= 0) pendingStartPositionMs * 10_000L else 0L,
            mediaSources = emptyList(),
            chapters = emptyList(),
            streams = emptyList()
        )
        val syntheticSource = EmbySource(
            id = "", container = "", directStreamUrl = "", transcodingUrl = "",
            supportsDirectPlay = true, supportsDirectStream = false, supportsTranscoding = false,
            defaultAudioIndex = null, defaultSubtitleIndex = null, runTimeTicks = 0L,
            streams = emptyList(), chapters = emptyList()
        )
        val resolved = ResolvedPlayback(
            url = uriText,
            mimeType = null,
            mediaSourceId = "",
            playMethod = "DirectPlay",
            isTranscode = false,
            source = syntheticSource
        )
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            preparePlayback(details, syntheticSource, resolved, "local-${System.currentTimeMillis()}", null, emptyList())
        }
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)
        videoStage = findViewById(R.id.videoStage)
        playerContainer = findViewById(R.id.playerContainer)
        playerControls = findViewById(R.id.playerControls)
        subtitleContainer = findViewById(R.id.subtitleContainer)
        subtitleText = findViewById(R.id.subtitleText)
        subtitleImage = findViewById(R.id.subtitleImage)
        bufferingSpinner = findViewById(R.id.bufferingSpinner)
        errorOverlay = findViewById(R.id.errorOverlay)
        errorTitle = findViewById(R.id.errorTitle)
        errorText = findViewById(R.id.errorText)
        errorRetryBtn = findViewById(R.id.errorRetryBtn)
    }

    private fun setupPlayer() {
        trackSelector = DefaultTrackSelector(this)
        val headers = mapOf(
            "X-Emby-Token" to session.accessToken,
            "X-Emby-Client" to "EMBY External Launcher Android",
            "X-Emby-Client-Version" to "2.0.4.1",
            "X-Emby-Device-Name" to deviceName(),
            "X-Emby-Device-Id" to authClient.deviceId,
            "Accept" to "*/*",
            "User-Agent" to "EMBY External Launcher Android/2.0.4.1 (Media3)"
        )
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setUserAgent("EMBY External Launcher Android/2.0.4.1 (Media3)")
            .setConnectTimeoutMs(9_000)
            .setReadTimeoutMs(18_000)
            .setAllowCrossProtocolRedirects(false)
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(6))
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(audioAttributes, true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(this)
        playerView.player = player
        playerView.setUseController(false)
        playerView.setKeepContentOnPlayerReset(true)
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        try { playerView.getSubtitleView()?.visibility = View.GONE } catch (_: Exception) { }
        // Volume is controlled through the real system media stream (slider + gesture).
        player.volume = 1f
    }

    private fun setupPlayerStage() {
        val start = EmbyDesign.colors.playerGradientStart.toArgb()
        val end = EmbyDesign.colors.playerGradientEnd.toArgb()
        val gradient = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end))
        gradient.cornerRadius = dp(PLAYER_CORNER_RADIUS_DP).toFloat()
        playerContainer.background = gradient
        playerContainer.outlineProvider = ViewOutlineProvider.BACKGROUND
        updatePlayerStage()
    }

    private fun updatePlayerStage() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val full = isImmersive || landscape
        val displayWidth = resources.displayMetrics.widthPixels
        val displayHeight = resources.displayMetrics.heightPixels
        val videoHeight = (displayWidth * 9f / 16f).toInt()
        val dockHeight = dp(CONTROLS_DOCK_DP)
        val params = playerContainer.layoutParams as FrameLayout.LayoutParams
        params.width = ViewGroup.LayoutParams.MATCH_PARENT
        val videoParams = videoStage.layoutParams as FrameLayout.LayoutParams
        if (full) {
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            videoParams.height = ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            params.height = (videoHeight + dockHeight).coerceIn(1, displayHeight)
            videoParams.height = videoHeight.coerceIn(1, (params.height - dockHeight).coerceAtLeast(1))
        }
        playerContainer.layoutParams = params
        videoStage.layoutParams = videoParams
        (playerContainer.background as? GradientDrawable)?.cornerRadius =
            if (full) 0f else dp(PLAYER_CORNER_RADIUS_DP).toFloat()
        playerContainer.clipToOutline = !full
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    private fun setupControls() {
        controlCallbacks = GeneralPlayerCallbacks(
            onTogglePlayPause = { userAction { togglePlayPause() } },
            onSeekTo = { target -> userAction { seekToPosition(target) } },
            onToggleMute = { userAction { toggleMute() } },
            onVolumeChange = { fraction -> userAction { setVolumeFraction(fraction) } },
            onPreviousVideo = { userAction { playAdjacent(-1) } },
            onNextVideo = { userAction { playAdjacent(1) } },
            onPreviousChapter = { userAction { seekChapter(-1) } },
            onNextChapter = { userAction { seekChapter(1) } },
            onSettings = { userAction { showPlaybackSettingsDialog() } },
            onSubtitles = { userAction { showSubtitleDialog() } },
            onFullscreen = { userAction { toggleFullscreen() } },
            onChapterPicker = { userAction { showChapterPickerDialog() } },
            onLock = { toggleLock() },
            onToggleControls = { toggleControls() }
        )
        errorRetryBtn.setOnClickListener { retryPlayback() }
        playerControls.setContent {
            EmbyLauncherTheme {
                GeneralPlayerControlsHost(
                    uiState = uiState,
                    callbacks = controlCallbacks,
                    brightnessController = brightnessController,
                    volumeController = volumeController
                )
            }
        }
    }

    private fun setupInsets() {
        val root = findViewById<View>(R.id.playerRoot)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                bottom = insets.getInsets(WindowInsets.Type.systemBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val separateDock = !landscape && !isImmersive
            val controlHeight = if (controlsVisible && !isLocked && uiState.value.hasNavigationActions) 156 else 108
            val subParams = subtitleContainer.layoutParams as FrameLayout.LayoutParams
            subParams.bottomMargin = if (separateDock) dp(24) else {
                dp(if (controlsVisible && !isLocked) controlHeight else 34) +
                    if (isImmersive) 0 else bottom
            }
            subtitleContainer.layoutParams = subParams
            insets
        }
    }

    // ------------------------------------------------------------------ loading

    private fun loadItem(id: String, startPositionMs: Long?) {
        itemId = id
        isPrepared = false
        showLoading(true)
        hideError()
        updateAdjacentButtons()
        ioExecutor.execute {
            try {
                // Prefer an accessible locally mapped file over network streaming.
                try {
                    val container = launcherApp?.container
                    if (container != null && !id.startsWith("local:")) {
                        val key = container.launcherRepository.accountKey(session.serverId, session.userId)
                        val localUri = container.launcherRepository.findLocalFileForItem(key, id)
                        if (!localUri.isNullOrBlank() && isLocalUriAccessible(localUri)) {
                            loadLocalMedia(localUri, id, itemTitleFallback)
                            return@execute
                        }
                    }
                } catch (_: Exception) { }
                if (launcherApp?.container?.sessionStore?.activeSession() == null && session.accessToken.isBlank()) {
                    throw IllegalStateException("OFFLINE_NO_LOCAL_FILE")
                }
                val details = fetchItemDetails(id)
                val playbackInfo = fetchPlaybackInfo(id, details)
                val source = playbackInfo.second.firstOrNull() ?: details.mediaSources.firstOrNull()
                    ?: throw IllegalStateException("No playable media source was found for this item.")
                val resolved = resolvePlayback(details, source) ?: throw IllegalStateException(
                    "This item has no supported direct stream or transcode source."
                )
                val sessionId = playbackInfo.first
                val episodes = loadEpisodeQueue(details)
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    preparePlayback(details, source, resolved, sessionId, startPositionMs, episodes)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    showLoading(false)
                    showError(friendlyLoadError(e), true)
                }
            }
        }
    }

    private fun preparePlayback(
        details: EmbyItemDetails,
        source: EmbySource,
        resolved: ResolvedPlayback,
        sessionId: String,
        startPositionMs: Long?,
        episodes: List<String>
    ) {
        currentItem = details
        currentSource = source
        currentPlayback = resolved
        playSessionId = sessionId
        episodeQueue = episodes.toMutableList()
        if (episodeQueue.isEmpty() && queueItemIds.isNotEmpty()) episodeQueue = queueItemIds.toMutableList()
        val resumeTicks = details.playbackPositionTicks
        val resumeMs = startPositionMs ?: (resumeTicks / 10_000L).coerceAtLeast(0L)
        lastKnownPositionMs = resumeMs
        lastReportedPositionMs = resumeMs
        chapters = if (details.chapters.isNotEmpty()) details.chapters else source.chapters
        smartChapters = emptyList()
        currentChapterIndex = -1
        loadSmartChapters(details.id)
        subtitleTransitions.clear()
        currentSubtitleText = ""
        currentSubtitleBitmap = null
        updateSubtitleOverlay()
        selectedAudioStreamIndex = source.defaultAudioIndex
        selectedSubtitleStreamIndex = source.defaultSubtitleIndex
        videoWidthPx = source.streams.firstOrNull { it.type.equals("Video", ignoreCase = true) }?.width
        videoHeightPx = source.streams.firstOrNull { it.type.equals("Video", ignoreCase = true) }?.height

        val subtitleConfigs = buildSubtitleConfigurations(details, source)
        val mediaItemBuilder = MediaItem.Builder()
            .setUri(Uri.parse(resolved.url))
            .setMediaId(details.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(details.name)
                    .setSubtitle(subtitleLine(details))
                    .build()
            )
            .setSubtitleConfigurations(subtitleConfigs)
        if (!resolved.mimeType.isNullOrBlank()) mediaItemBuilder.setMimeType(resolved.mimeType)
        val mediaItem = mediaItemBuilder.build()

        player.stop()
        player.clearMediaItems()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        player.setMediaItem(mediaItem, resumeMs)
        player.playWhenReady = true
        player.prepare()
        isPrepared = true
        // Apply the already-configured Skip Intro directly on playback start
        // from the beginning; resume positions are respected.
        introSkipApplied = false
        pendingIntroSkip = skipIntroEnabled && resumeMs <= 1_000L
        lastProgressReportAt = System.currentTimeMillis()
        reportPlaybackStart(resumeMs, paused = false)
        syncUiState()
        showControls()
    }

    private fun fetchItemDetails(id: String): EmbyItemDetails {
        val fields = "MediaSources,MediaStreams,Chapters,Overview,SeriesId,SeasonId,ParentIndexNumber,IndexNumber,UserData,RunTimeTicks,ProductionYear"
        val json = embyJson(
            "GET",
            "/Users/${encode(session.userId)}/Items/${encode(id)}?Fields=${encode(fields)}",
            null
        ) ?: throw IllegalStateException("The Emby server did not return item details.")
        val sources = parseSources(json.optJSONArray("MediaSources"))
        val streams = sources.firstOrNull()?.streams ?: parseStreams(json.optJSONArray("MediaStreams"))
        val chapters = parseChapters(json.optJSONArray("Chapters")).ifEmpty {
            sources.firstOrNull()?.chapters ?: emptyList()
        }
        val userData = json.optJSONObject("UserData")
        return EmbyItemDetails(
            id = json.optString("Id").ifBlank { id },
            name = json.optString("Name").ifBlank { "Video" },
            type = json.optString("Type"),
            seriesId = json.optString("SeriesId"),
            seriesName = json.optString("SeriesName"),
            seasonId = json.optString("SeasonId"),
            parentIndexNumber = json.optInt("ParentIndexNumber").takeIf { json.has("ParentIndexNumber") && it > 0 },
            indexNumber = json.optInt("IndexNumber").takeIf { json.has("IndexNumber") && it > 0 },
            productionYear = json.optInt("ProductionYear").takeIf { json.has("ProductionYear") && it > 0 },
            runTimeTicks = json.optLong("RunTimeTicks"),
            playbackPositionTicks = userData?.optLong("PlaybackPositionTicks") ?: 0L,
            mediaSources = sources,
            chapters = chapters,
            streams = streams
        )
    }

    private fun fetchPlaybackInfo(id: String, details: EmbyItemDetails): Pair<String, List<EmbySource>> {
        val body = buildPlaybackInfoBody()
        val path = "/Items/${encode(id)}/PlaybackInfo?UserId=${encode(session.userId)}"
        val json = try {
            embyJson("POST", path, body.toString())
        } catch (e: Exception) {
            null
        }
        if (json == null) {
            return Pair("", details.mediaSources)
        }
        val sources = parseSources(json.optJSONArray("MediaSources"))
        val sessionId = json.optString("PlaySessionId")
        return Pair(sessionId, sources.ifEmpty { details.mediaSources })
    }

    private fun buildPlaybackInfoBody(): JSONObject = PlaybackResolver.buildPlaybackInfoBody(
        userId = session.userId,
        maxStreamingBitrate = 120_000_000,
        preferTranscode = preferTranscode
    )

    /**
     * Rejects absolute media/subtitle URLs that point to a different origin than
     * the authenticated Emby server. ExoPlayer attaches X-Emby-Token to every
     * request, so an untrusted absolute URL would exfiltrate the session token.
     */
    private fun trustedMediaUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        val isAbsolute = trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
        if (!isAbsolute) return trimmed
        return try {
            val configured = java.net.URI(session.serverUrl)
            val candidate = java.net.URI(trimmed)
            val sameOrigin = candidate.scheme.equals(configured.scheme, true) &&
                candidate.host.equals(configured.host, true) &&
                candidate.port == configured.port &&
                candidate.userInfo == null
            if (sameOrigin) trimmed else null
        } catch (_: Exception) {
            null
        }
    }

    private fun resolvePlayback(details: EmbyItemDetails, source: EmbySource): ResolvedPlayback? {
        val base = session.serverUrl.trimEnd('/')
        val sourceId = source.id.ifBlank { details.mediaSources.firstOrNull()?.id.orEmpty() }
        val container = source.container.ifBlank { if (details.type.equals("Audio", true)) "mp3" else "mp4" }.trim('.')
        val isAudio = details.type.equals("Audio", true)
        val streamRoot = if (isAudio) "Audio" else "Videos"
        val direct = source.directStreamUrl.ifBlank {
            if (source.supportsDirectPlay || source.supportsDirectStream) {
                "/$streamRoot/${encode(details.id)}/stream.$container?Static=true&MediaSourceId=${encode(sourceId)}" +
                    "&DeviceId=${encode(authClient.deviceId)}"
            } else ""
        }
        val transcode = source.transcodingUrl
        val canDirect = direct.isNotBlank() && (source.supportsDirectPlay || source.supportsDirectStream)
        val canTranscode = transcode.isNotBlank() && source.supportsTranscoding
        val useTranscode = canTranscode && (preferTranscode || !canDirect)
        val useDirect = canDirect && !useTranscode
        if (!useDirect && !useTranscode) return null
        val rawUrl = if (useDirect) direct else transcode
        val absolute = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
            trustedMediaUrl(rawUrl) ?: return null
        } else {
            base + "/" + rawUrl.trimStart('/')
        }
        // The ExoPlayer HTTP data source attaches X-Emby-Token to every
        // request (including HLS segments and side-loaded subtitles), so no
        // token is ever placed in a URL and only same-origin URLs are loaded.
        val cleanUrl = PlaybackResolver.stripTokenQueryParams(absolute)
        val method = when {
            useTranscode -> "Transcode"
            source.supportsDirectPlay -> "DirectPlay"
            else -> "DirectStream"
        }
        return ResolvedPlayback(
            url = cleanUrl,
            mimeType = PlaybackResolver.mimeTypeForUrl(cleanUrl, isAudio),
            mediaSourceId = sourceId,
            playMethod = method,
            isTranscode = useTranscode,
            source = source
        )
    }

    private fun sanitizeMediaUrl(url: String): String = PlaybackResolver.stripTokenQueryParams(url)

    private fun buildSubtitleConfigurations(details: EmbyItemDetails, source: EmbySource): List<MediaItem.SubtitleConfiguration> {
        val result = mutableListOf<MediaItem.SubtitleConfiguration>()
        val sourceId = source.id.ifBlank { details.mediaSources.firstOrNull()?.id.orEmpty() }
        val base = session.serverUrl.trimEnd('/')
        for (stream in source.streams) {
            if (!stream.type.equals("Subtitle", ignoreCase = true)) continue
            if (stream.index < 0) continue
            val codec = stream.codec.lowercase(Locale.US)
            val (ext, mime) = when (codec) {
                "srt", "subrip" -> Pair("srt", MimeTypes.APPLICATION_SUBRIP)
                "vtt", "webvtt" -> Pair("vtt", MimeTypes.TEXT_VTT)
                "ass", "ssa" -> Pair("ass", MimeTypes.TEXT_SSA)
                "ttml" -> Pair("ttml", MimeTypes.APPLICATION_TTML)
                else -> continue // bitmap formats (pgs/dvdsub) are not side-loadable text tracks
            }
            var rawUrl = stream.deliveryUrl.ifBlank {
                "/Videos/${encode(details.id)}/${encode(sourceId)}/Subtitles/${stream.index}/Stream.$ext"
            }
            if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
                rawUrl = trustedMediaUrl(rawUrl) ?: continue
            } else {
                rawUrl = base + "/" + rawUrl.trimStart('/')
            }
            rawUrl = sanitizeMediaUrl(rawUrl)
            val builder = MediaItem.SubtitleConfiguration.Builder(Uri.parse(rawUrl))
                .setMimeType(mime)
                .setId("emby-sub-${stream.index}")
                .setLabel(stream.displayTitle.ifBlank { stream.language.ifBlank { "Subtitle ${stream.index}" } })
                .setLanguage(stream.language.ifBlank { null })
            if (stream.isDefault) builder.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            result.add(builder.build())
        }
        return result
    }

    private fun loadEpisodeQueue(details: EmbyItemDetails): List<String> {
        if (details.type.equals("Episode", ignoreCase = true) && details.seriesId.isNotBlank()) {
            try {
                val season = if (details.seasonId.isNotBlank()) "&SeasonId=${encode(details.seasonId)}" else ""
                val url = "/Shows/${encode(details.seriesId)}/Episodes?UserId=${encode(session.userId)}$season"
                val json = embyJson("GET", url, null)
                val items = json?.optJSONArray("Items")
                if (items != null) {
                    val ids = mutableListOf<String>()
                    for (i in 0 until items.length()) {
                        val id = items.optJSONObject(i)?.optString("Id").orEmpty()
                        if (id.isNotBlank()) ids.add(id)
                    }
                    if (ids.isNotEmpty()) return ids
                }
            } catch (_: Exception) { }
        }
        return if (queueItemIds.isNotEmpty()) queueItemIds.toList() else listOf(details.id)
    }

    // ------------------------------------------------------------------ emby REST + reporting

    private fun embyJson(method: String, path: String, body: String?): JSONObject? {
        val url = URL(session.serverUrl.trimEnd('/') + path)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 8_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("X-Emby-Token", session.accessToken)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "EMBY External Launcher Android/2.0.4.1 (Media3)")
            if (method == "POST") {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = (body ?: "{}").toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { readLimited(it, 4 * 1024 * 1024) } ?: ""
            if (status !in 200..299) {
                if (status == 401 || status == 403) {
                    throw IllegalStateException("Your Emby session expired or was rejected. Sign in again from the launcher, then retry playback.")
                }
                val message = try {
                    JSONObject(text).optString("Message").ifBlank { "HTTP $status" }
                } catch (_: Exception) { "HTTP $status" }
                throw IllegalStateException("Emby server error: $message")
            }
            if (text.isBlank()) return JSONObject()
            return JSONObject(text)
        } finally {
            try { connection.disconnect() } catch (_: Exception) { }
        }
    }

    private fun embyPostNoContent(path: String, body: JSONObject) {
        val url = URL(session.serverUrl.trimEnd('/') + path)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("X-Emby-Token", session.accessToken)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("User-Agent", "EMBY External Launcher Android/2.0.4.1 (Media3)")
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            try { (if (status in 200..299) connection.inputStream else connection.errorStream)?.use { it.readBytes() } } catch (_: Exception) { }
        } finally {
            try { connection.disconnect() } catch (_: Exception) { }
        }
    }

    private fun activeReportSession(): EmbySession? {
        return try {
            launcherApp?.container?.sessionStore?.activeSession()
                ?: session.takeIf { it.accessToken.isNotBlank() }
        } catch (_: Exception) { null }
    }

    private fun reportPlaybackStart(positionMs: Long, paused: Boolean) {
        val item = currentItem ?: return
        val playbackInfo = currentPlayback ?: return
        val payload = baseReportPayload(item, playbackInfo, positionMs, paused).apply {
            put("PlayMethod", playbackInfo.playMethod)
            put("CanSeek", true)
            put("PlaySessionId", playSessionId)
        }
        val runtimeTicks = if (item.runTimeTicks > 0) item.runTimeTicks
            else (player.duration.coerceAtLeast(0L) * 10_000L)
        reportExecutor.execute {
            try {
                val app = launcherApp
                if (app != null) {
                    OfflinePlaybackReporter.submit(
                        app, activeReportSession(), item.id, "started", "/Sessions/Playing",
                        payload, positionMs * 10_000L, runtimeTicks
                    )
                } else if (playSessionId.isNotBlank()) {
                    embyPostNoContent("/Sessions/Playing", payload)
                }
            } catch (_: Exception) { }
        }
    }

    private fun reportProgress(eventName: String, paused: Boolean) {
        val item = currentItem ?: return
        val playbackInfo = currentPlayback ?: return
        val position = if (paused) lastKnownPositionMs else player.currentPosition.coerceAtLeast(0L)
        val payload = baseReportPayload(item, playbackInfo, position, paused).apply {
            put("EventName", eventName)
            if (playSessionId.isNotBlank()) put("PlaySessionId", playSessionId)
        }
        lastReportedPositionMs = position
        lastProgressReportAt = System.currentTimeMillis()
        val action = when {
            paused -> "paused"
            eventName.equals("Unpause", true) || eventName.equals("Resume", true) -> "resumed"
            else -> "progress"
        }
        val runtimeTicks = if (item.runTimeTicks > 0) item.runTimeTicks
            else (player.duration.coerceAtLeast(0L) * 10_000L)
        reportExecutor.execute {
            try {
                val app = launcherApp
                if (app != null) {
                    OfflinePlaybackReporter.submit(
                        app, activeReportSession(), item.id, action, "/Sessions/Playing/Progress",
                        payload, position * 10_000L, runtimeTicks
                    )
                } else {
                    embyPostNoContent("/Sessions/Playing/Progress", payload)
                }
            } catch (_: Exception) { }
        }
    }

    private fun reportPlaybackStopped(positionMs: Long) {
        val item = currentItem ?: return
        val playbackInfo = currentPlayback ?: return
        val durationMs = try { player.duration.coerceAtLeast(0L) } catch (_: Exception) { 0L }
        val completed = durationMs > 0 && positionMs >= (durationMs * 9 / 10)
        val payload = JSONObject()
            .put("ItemId", item.id)
            .put("MediaSourceId", playbackInfo.mediaSourceId)
            .put("PlaySessionId", playSessionId)
            .put("PositionTicks", positionMs * 10_000L)
            .put("CanSeek", true)
            .put("IsPaused", false)
        val runtimeTicks = if (item.runTimeTicks > 0) item.runTimeTicks else durationMs * 10_000L
        reportExecutor.execute {
            try {
                val app = launcherApp
                if (app != null) {
                    OfflinePlaybackReporter.submit(
                        app, activeReportSession(), item.id,
                        if (completed) "completed" else "stopped", "/Sessions/Playing/Stopped",
                        payload, positionMs * 10_000L, runtimeTicks
                    )
                } else {
                    embyPostNoContent("/Sessions/Playing/Stopped", payload)
                }
            } catch (_: Exception) { }
        }
    }

    private fun baseReportPayload(
        item: EmbyItemDetails,
        playbackInfo: ResolvedPlayback,
        positionMs: Long,
        paused: Boolean
    ): JSONObject {
        val payload = JSONObject()
            .put("ItemId", item.id)
            .put("MediaSourceId", playbackInfo.mediaSourceId)
            .put("PositionTicks", (positionMs.coerceAtLeast(0L)) * 10_000L)
            .put("IsPaused", paused)
            .put("IsMuted", muted)
            .put("VolumeLevel", GeneralPlayerGestureRules.volumePercent(effectiveVolume()))
            .put("PlayMethod", playbackInfo.playMethod)
        selectedAudioStreamIndex?.let { payload.put("AudioStreamIndex", it) }
        selectedSubtitleStreamIndex?.let { payload.put("SubtitleStreamIndex", it) }
        return payload
    }

    // ------------------------------------------------------------------ player callbacks

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_BUFFERING -> {
                isBuffering = true
                showLoading(true)
            }
            Player.STATE_READY -> {
                isBuffering = false
                showLoading(false)
                hideError()
                applyConfiguredIntroSkip()
            }
            Player.STATE_ENDED -> {
                isBuffering = false
                showLoading(false)
                lastKnownPositionMs = player.duration.coerceAtLeast(0L)
                reportPlaybackStopped(lastKnownPositionMs)
                showControls()
                if (autoPlayNext && hasAdjacent(1)) {
                    playAdjacent(1)
                } else {
                    updatePlayPauseIcon()
                }
            }
            Player.STATE_IDLE -> {
                isBuffering = false
                showLoading(false)
            }
        }
        updatePlayPauseIcon()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        updatePlayPauseIcon()
        if (isPlaying) {
            scheduleHideControls()
        } else {
            mainHandler.removeCallbacks(hideControlsRunnable)
            if (!isBuffering && errorOverlay.visibility != View.VISIBLE) showControls()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        updatePlayPauseIcon()
        if (!playWhenReady) {
            lastKnownPositionMs = player.currentPosition.coerceAtLeast(0L)
            if (player.playbackState == Player.STATE_READY) reportProgress("Pause", true)
            mainHandler.removeCallbacks(hideControlsRunnable)
            showControls()
        } else if (player.playbackState == Player.STATE_READY) {
            reportProgress("Unpause", false)
            scheduleHideControls()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        isBuffering = false
        showLoading(false)
        lastKnownPositionMs = player.currentPosition.coerceAtLeast(0L)
        reportProgress("Pause", true)
        val message = when {
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
                "The connection to Emby was interrupted. Check your network and retry to resume from the saved position."
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                "The Emby stream was rejected (${error.errorCodeName}). The session may have expired or the source is unavailable."
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                "This device could not decode the video or audio stream."
            else -> "Playback could not continue (${error.errorCodeName})."
        }
        showError(message, true)
        showControls()
    }

    override fun onTracksChanged(tracks: Tracks) {
        // 4K badge is driven only by the real selected/available video format.
        var width: Int? = null
        var height: Int? = null
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || !group.isSupported) continue
            val format = group.getTrackFormat(0)
            if (format.width > 0 && format.height > 0) {
                width = format.width
                height = format.height
                if (group.isSelected) break
            }
        }
        if (width != null && height != null) {
            videoWidthPx = width
            videoHeightPx = height
        }
        syncUiState()
    }

    override fun onCues(cueGroup: CueGroup) {
        val text = cueGroup.cues.mapNotNull { cue -> cue.text?.toString() }.filter { it.isNotBlank() }
            .joinToString("\n")
        val bitmap = cueGroup.cues.firstNotNullOfOrNull { it.bitmap }
        if (suppressNextCueClear && text.isEmpty() && bitmap == null) {
            suppressNextCueClear = false
            return
        }
        val transition = CueTransition(player.currentPosition.coerceAtLeast(0L), text, bitmap)
        if (subtitleTransitions.isEmpty() ||
            subtitleTransitions.last().text != transition.text ||
            subtitleTransitions.last().text.isNotEmpty() ||
            text.isNotEmpty() || bitmap != null) {
            subtitleTransitions.add(transition)
        }
        val cutoff = player.currentPosition - 120_000L
        while (subtitleTransitions.size > 240 && subtitleTransitions.first().positionMs < cutoff) {
            subtitleTransitions.removeAt(0)
        }
        updateSubtitleOverlay()
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        // PlayerView preserves the source aspect ratio using the selected resize mode.
    }

    override fun onPositionDiscontinuity(reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            subtitleTransitions.clear()
            currentSubtitleText = ""
            currentSubtitleBitmap = null
            updateSubtitleOverlay()
        }
    }

    private fun updateSubtitleOverlay() {
        if (subtitleTransitions.isEmpty()) {
            currentSubtitleText = ""
            currentSubtitleBitmap = null
        } else {
            val rawPosition = (player.currentPosition - subtitleOffsetMs).coerceAtLeast(0L)
            var active: CueTransition? = null
            for (transition in subtitleTransitions) {
                if (transition.positionMs <= rawPosition) active = transition else break
            }
            currentSubtitleText = active?.text.orEmpty()
            currentSubtitleBitmap = active?.bitmap
        }
        val hasText = currentSubtitleText.isNotBlank()
        val hasBitmap = currentSubtitleBitmap != null
        if (!hasText && !hasBitmap) {
            subtitleContainer.visibility = View.GONE
            subtitleText.visibility = View.GONE
            subtitleImage.visibility = View.GONE
            return
        }
        subtitleContainer.visibility = View.VISIBLE
        if (hasBitmap) {
            subtitleImage.setImageBitmap(currentSubtitleBitmap)
            subtitleImage.visibility = View.VISIBLE
        } else {
            subtitleImage.visibility = View.GONE
        }
        if (hasText) {
            subtitleText.text = currentSubtitleText
            subtitleText.visibility = View.VISIBLE
        } else {
            subtitleText.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ controls

    private fun userAction(action: () -> Unit) {
        if (isLocked) return
        showControls()
        action()
        scheduleHideControls()
    }

    private fun effectiveVolume(): Float {
        return if (muted) 0f else volumeController.currentFraction()
    }

    private fun setVolumeFraction(fraction: Float) {
        val applied = volumeController.setFraction(fraction)
        muted = applied <= 0.001f
        if (!muted) lastNonZeroVolume = applied
        syncUiState()
        val now = System.currentTimeMillis()
        if (now - lastVolumeReportAt >= VOLUME_REPORT_INTERVAL_MS) {
            lastVolumeReportAt = now
            reportProgress("VolumeChange", !player.isPlaying)
        }
        scheduleHideControls()
    }

    private fun toggleMute() {
        if (muted || effectiveVolume() <= 0.001f) {
            setVolumeFraction(lastNonZeroVolume.coerceIn(0.05f, 1f))
        } else {
            lastNonZeroVolume = effectiveVolume()
            setVolumeFraction(0f)
        }
    }

    private fun togglePlayPause() {
        if (!isPrepared) return
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
        syncUiState()
        scheduleHideControls()
    }

    private fun updatePlayPauseIcon() = syncUiState()

    private fun seekToPosition(targetMs: Long) {
        val duration = player.duration
        val target = if (duration > 0L) targetMs.coerceIn(0L, duration) else targetMs.coerceAtLeast(0L)
        player.seekTo(target)
        lastKnownPositionMs = target
        subtitleTransitions.clear()
        updateSubtitleOverlay()
        updateProgressUi()
        val now = System.currentTimeMillis()
        if (now - lastSeekReportAt >= SEEK_REPORT_INTERVAL_MS) {
            lastSeekReportAt = now
            reportProgress("Seek", !player.isPlaying)
        }
    }

    private fun accountKey(): String {
        return try {
            launcherApp?.container?.launcherRepository?.accountKey(session.serverId, session.userId).orEmpty()
        } catch (_: Exception) { "" }
    }

    /** Loads cached application-owned chapters and schedules background audio analysis. */
    private fun loadSmartChapters(targetItemId: String) {
        val engine = launcherApp?.container?.smartChapters ?: return
        smartChaptersEnabled = engine.settings.value.enabled
        ioExecutor.execute {
            try {
                val cached = engine.chapters(accountKey(), targetItemId)
                mainHandler.post {
                    if (isFinishing || isDestroyed || itemId != targetItemId) return@post
                    smartChapters = cached
                    updateChapterUi()
                }
                // Never launch background MediaExtractor/MediaCodec audio decoding
                // while ExoPlayer is playing: it competes for codecs/memory and can
                // crash the process on library-initiated playback. Analysis only
                // runs from an explicit user action when playback is not active.
            } catch (_: Exception) { }
        }
    }

    private fun mergedChapters(): List<MergedChapter> {
        val fromEmby = chapters.map {
            MergedChapter(
                id = "emby-${it.startTicks}",
                startMs = (it.startTicks / 10_000L).coerceAtLeast(0L),
                title = it.name.ifBlank { "Chapter" },
                isSmart = false
            )
        }
        val fromSmart = if (smartChaptersEnabled) smartChapters.map {
            MergedChapter(
                id = it.chapterId,
                startMs = it.startMs,
                title = it.title,
                isSmart = true,
                category = it.categoryLabel,
                confidence = it.confidence,
                smartChapter = it
            )
        } else emptyList()
        return (fromEmby + fromSmart).sortedBy { it.startMs }
    }

    private fun updateChapterUi() {
        val merged = mergedChapters()
        if (merged.isEmpty()) {
            currentChapterIndex = -1
            currentChapterLabel = ""
            chapterSourceLabel = ""
            syncUiState()
            return
        }
        val position = player.currentPosition.coerceAtLeast(0L)
        var index = 0
        for (i in merged.indices) {
            if (merged[i].startMs <= position) index = i else break
        }
        currentChapterIndex = index
        val current = merged[index]
        currentChapterLabel = current.title
        chapterSourceLabel = if (current.isSmart) "Smart · ${current.category}" else "Emby"
        syncUiState()
    }

    private fun seekChapter(direction: Int) {
        val merged = mergedChapters()
        if (merged.isEmpty()) return
        updateChapterUi()
        val targetIndex = (currentChapterIndex + direction).coerceIn(0, merged.size - 1)
        if (targetIndex == currentChapterIndex) return
        seekToPosition(merged[targetIndex].startMs)
        updateChapterUi()
    }

    private fun updateProgressUi() {
        if (!isSeeking) {
            syncUiState()
        }
        updateChapterUi()
        updateSubtitleOverlay()
        val position = player.currentPosition.coerceAtLeast(0L)
        if (player.isPlaying && !isSeeking) {
            lastKnownPositionMs = position
            if (System.currentTimeMillis() - lastProgressReportAt >= PROGRESS_INTERVAL_MS &&
                kotlin.math.abs(position - lastReportedPositionMs) > 1_000L) {
                reportProgress("TimeUpdate", false)
            }
        }
    }

    private fun updateAdjacentButtons() = syncUiState()

    /** Applies the configured Skip Intro once when a video starts from the beginning. */
    private fun applyConfiguredIntroSkip() {
        if (!pendingIntroSkip || introSkipApplied || !isPrepared) return
        introSkipApplied = true
        pendingIntroSkip = false
        val target = SkipIntroRules.autoSkipTargetMs(
            enabled = skipIntroEnabled,
            skipSeconds = skipIntroSeconds,
            durationMs = player.duration,
            startPositionMs = player.currentPosition
        ) ?: return
        player.seekTo(target)
        lastKnownPositionMs = target
        lastReportedPositionMs = target
        reportProgress("Seek", false)
        syncUiState()
    }

    /** Single source of truth for Compose-rendered player controls. */
    private fun syncUiState() {
        if (!::player.isInitialized) return
        val position = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.coerceAtLeast(0L)
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val is4K = GeneralPlayerGestureRules.is4KVideo(videoWidthPx, videoHeightPx) ||
            currentSource?.streams?.any {
                it.type.equals("Video", ignoreCase = true) &&
                    GeneralPlayerGestureRules.is4KVideo(it.width, it.height)
            } == true
        val subtitleEnabled = try {
            player.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        } catch (_: Exception) { false }
        uiState.value = GeneralPlayerUiState(
            isPlaying = player.isPlaying,
            isBuffering = isBuffering,
            positionMs = position,
            durationMs = duration,
            volume = volumeController.currentFraction(),
            isMuted = muted,
            is4K = is4K,
            hasPreviousVideo = hasAdjacent(-1),
            hasNextVideo = hasAdjacent(1),
            hasPreviousChapter = currentChapterIndex > 0,
            hasNextChapter = mergedChapters().let { currentChapterIndex in it.indices && currentChapterIndex + 1 < it.size },
            controlsVisible = controlsVisible && errorOverlay.visibility != View.VISIBLE,
            isImmersive = isImmersive,
            isLocked = isLocked,
            isPortrait = portrait,
            subtitleEnabled = subtitleEnabled,
            smartChapters = smartChapters,
            smartChaptersEnabled = smartChaptersEnabled,
            analysisStatus = analysisStatus,
            currentChapterLabel = currentChapterLabel,
            chapterSourceLabel = chapterSourceLabel,
            gestureSensitivity = gestureSensitivity,
            seekIncrementMs = seekIncrementMs
        )
    }

    private fun hasAdjacent(direction: Int): Boolean {
        val queue = effectiveQueue()
        if (queue.size <= 1) return false
        val index = queue.indexOf(itemId)
        if (index < 0) return false
        val target = index + direction
        return target in queue.indices
    }

    private fun effectiveQueue(): List<String> {
        return if (episodeQueue.isNotEmpty()) episodeQueue else queueItemIds
    }

    private fun playAdjacent(direction: Int) {
        val queue = effectiveQueue()
        if (queue.size <= 1) {
            Toast.makeText(this, if (direction < 0) "No previous episode" else "No next episode", Toast.LENGTH_SHORT).show()
            return
        }
        val index = queue.indexOf(itemId)
        if (index < 0) return
        val target = index + direction
        if (target !in queue.indices) {
            Toast.makeText(this, if (direction < 0) "No previous episode" else "No next episode", Toast.LENGTH_SHORT).show()
            return
        }
        val position = player.currentPosition.coerceAtLeast(0L)
        lastKnownPositionMs = position
        reportPlaybackStopped(position)
        loadItem(queue[target], null)
    }

    private fun toggleRotation() {
        val currentlyLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (currentlyLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        val nowLandscape = requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        isImmersive = nowLandscape
        isLocked = false
        applyImmersive(isImmersive)
        updatePlayerStage()
        setupInsets()
        showControls()
        Toast.makeText(this, if (nowLandscape) "Landscape" else "Portrait", Toast.LENGTH_SHORT).show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updatePlayerStage()
        setupInsets()
        playerView.requestLayout()
        showControls()
        applyImmersive(isImmersive)
    }

    override fun onResume() {
        super.onResume()
        applyImmersive(isImmersive)
    }

    private fun toggleFullscreen() {
        isImmersive = !isImmersive
        if (!isImmersive) isLocked = false
        applyImmersive(isImmersive)
        updatePlayerStage()
        setupInsets()
        showControls()
        Toast.makeText(this, if (isImmersive) "Immersive fullscreen" else "Standard view", Toast.LENGTH_SHORT).show()
    }

    private fun toggleLock() {
        isLocked = !isLocked
        if (isLocked) {
            mainHandler.removeCallbacks(hideControlsRunnable)
            controlsVisible = false
            applyImmersive(true)
        } else {
            applyImmersive(isImmersive)
            showControls()
        }
        setupInsets()
        syncUiState()
    }

    private fun applyImmersive(enabled: Boolean) {
        isImmersive = enabled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window.insetsController
            if (enabled) {
                controller?.hide(WindowInsets.Type.systemBars())
                controller?.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller?.show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            val flags = if (enabled) {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else 0
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = flags
        }
    }

    private fun cycleDisplayMode() {
        val modes = listOf(
            Pair(AspectRatioFrameLayout.RESIZE_MODE_FIT, "Fit (original aspect)"),
            Pair(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Zoom (crop, aspect preserved)"),
            Pair(AspectRatioFrameLayout.RESIZE_MODE_FILL, "Stretch")
        )
        displayModeIndex = (displayModeIndex + 1) % modes.size
        playerView.resizeMode = modes[displayModeIndex].first
        playerView.requestLayout()
        Toast.makeText(this, modes[displayModeIndex].second, Toast.LENGTH_SHORT).show()
    }

    private fun showControls() {
        if (isLocked) return
        controlsVisible = true
        setupInsets()
        syncUiState()
        scheduleHideControls()
    }

    private fun hideControls() {
        if (errorOverlay.visibility == View.VISIBLE || isSeeking || isLocked) return
        controlsVisible = false
        setupInsets()
        syncUiState()
    }

    private fun toggleControls() {
        if (isLocked) return
        if (controlsVisible && player.isPlaying) hideControls() else showControls()
    }

    private fun scheduleHideControls() {
        mainHandler.removeCallbacks(hideControlsRunnable)
        if (player.isPlaying && controlsVisible && !isLocked &&
            !isSeeking && !isBuffering && errorOverlay.visibility != View.VISIBLE
        ) {
            mainHandler.postDelayed(hideControlsRunnable, CONTROLS_HIDE_DELAY_MS)
        }
    }

    private fun showLoading(show: Boolean) {
        bufferingSpinner.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun showError(message: String, retryable: Boolean) {
        errorOverlay.visibility = View.VISIBLE
        errorTitle.text = "Playback interrupted"
        errorText.text = message
        errorRetryBtn.visibility = if (retryable) View.VISIBLE else View.GONE
        controlsVisible = true
        mainHandler.removeCallbacks(hideControlsRunnable)
        syncUiState()
    }

    private fun hideError() {
        errorOverlay.visibility = View.GONE
    }

    private fun retryPlayback() {
        hideError()
        val resume = lastKnownPositionMs
        if (localMode && localUriText.isNotBlank()) {
            pendingStartPositionMs = resume
            loadLocalMedia(localUriText, itemId, itemTitleFallback)
            return
        }
        if (currentItem != null && currentPlayback != null) {
            // Refresh PlaybackInfo/stream URL so an expired transcode session or
            // interrupted network source recovers cleanly while keeping position.
            loadItem(itemId, resume)
        } else {
            loadItem(itemId, resume)
        }
    }

    private fun friendlyLoadError(error: Exception): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("OFFLINE_NO_LOCAL_FILE", ignoreCase = true) ->
                "Can't reach your Emby server and this item is not available locally. Start your server or connect the storage containing this media, then try again."
            message.contains("timed out", ignoreCase = true) || message.contains("timeout", ignoreCase = true) ->
                "The Emby server did not respond in time. Check the network and retry."
            message.contains("HTTP 401", ignoreCase = true) ->
                "Your Emby session expired. Go back and sign in again."
            message.contains("Failed to connect", ignoreCase = true) ||
                message.contains("Unable to resolve host", ignoreCase = true) ||
                message.contains("Network is unreachable", ignoreCase = true) ->
                "Could not reach the Emby server. Check your network connection and retry."
            message.isNotBlank() -> message
            else -> "Playback could not be loaded. Retry from this position."
        }
    }

    // ------------------------------------------------------------------ track/subtitle/speed dialogs

    private fun showAudioTracksDialog() {
        val tracks = collectTrackGroups(C.TRACK_TYPE_AUDIO)
        if (tracks.isEmpty()) {
            Toast.makeText(this, "No audio tracks available", Toast.LENGTH_SHORT).show()
            return
        }
        val entries = tracks.mapIndexed { index, group ->
            val format = group.getTrackFormat(0)
            val label = format.label?.takeIf { it.isNotBlank() }
                ?: format.language?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                ?: "Audio ${index + 1}"
            val extras = listOfNotNull(
                format.language?.takeIf { it.isNotBlank() && it != label }?.uppercase(Locale.US),
                format.codecs?.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            Pair(if (extras.isNotBlank()) "$label · $extras" else label, group.isSelected)
        }
        showGlassOptionsDialog("Audio tracks", entries) { selected ->
            val group = tracks[selected]
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                .build()
            selectedAudioStreamIndex = mapStreamIndex(group, C.TRACK_TYPE_AUDIO)
            reportProgress("AudioTrackChange", !player.isPlaying)
        }
    }

    private fun showSubtitleDialog() {
        val tracks = collectTrackGroups(C.TRACK_TYPE_TEXT)
        val entries = mutableListOf<Pair<String, Boolean>>()
        val currentSelected = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        entries.add(Pair("Off", !currentSelected))
        val optionGroups = mutableListOf<Tracks.Group?>()
        optionGroups.add(null)
        for ((index, group) in tracks.withIndex()) {
            val format = group.getTrackFormat(0)
            val label = format.label?.takeIf { it.isNotBlank() }
                ?: format.language?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                ?: "Subtitle ${index + 1}"
            val language = format.language?.takeIf { it.isNotBlank() && it != label }?.uppercase(Locale.US)
            entries.add(Pair(if (language != null) "$label · $language" else label, group.isSelected))
            optionGroups.add(group)
        }
        showGlassOptionsDialogWithFooter("Subtitles", entries, buildSubtitleOffsetFooter()) { selected ->
            val builder = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            val group = optionGroups.getOrNull(selected)
            if (group == null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                selectedSubtitleStreamIndex = null
            } else {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                selectedSubtitleStreamIndex = mapStreamIndex(group, C.TRACK_TYPE_TEXT)
            }
            player.trackSelectionParameters = builder.build()
            suppressNextCueClear = false
            subtitleTransitions.clear()
            updateSubtitleOverlay()
            reportProgress("SubtitleTrackChange", !player.isPlaying)
        }
    }

    private fun buildSubtitleOffsetFooter(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(4))
        }
        val label = TextView(this).apply {
            text = "Subtitle sync"
            setTextColor(Color.parseColor("#AFBAC5"))
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val minus = TextView(this).apply {
            text = "−100ms"
            setTextColor(Color.parseColor("#F2F5F7"))
            textSize = 11f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.bg_glass_button)
            setOnClickListener { changeSubtitleOffset(-100L) }
        }
        val value = TextView(this).apply {
            text = formatSubtitleOffset()
            setTextColor(Color.parseColor("#77D46F"))
            textSize = 11f
            gravity = Gravity.CENTER
            minWidth = dp(64)
        }
        subtitleOffsetValueView = value
        val plus = TextView(this).apply {
            text = "+100ms"
            setTextColor(Color.parseColor("#F2F5F7"))
            textSize = 11f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.bg_glass_button)
            setOnClickListener { changeSubtitleOffset(100L) }
        }
        container.addView(label)
        container.addView(minus)
        container.addView(value)
        container.addView(plus)
        return container
    }

    private fun changeSubtitleOffset(deltaMs: Long) {
        subtitleOffsetMs = (subtitleOffsetMs + deltaMs).coerceIn(-5_000L, 5_000L)
        updateSubtitleOverlay()
        Toast.makeText(this, "Subtitle offset ${formatSubtitleOffset()}", Toast.LENGTH_SHORT).show()
        subtitleOffsetValueView?.text = formatSubtitleOffset()
    }

    private fun formatSubtitleOffset(): String {
        val sign = if (subtitleOffsetMs > 0) "+" else ""
        return "$sign${subtitleOffsetMs}ms"
    }

    private fun showPlaybackSettingsDialog() {
        val entries = listOf(
            "Audio tracks",
            "Subtitles and sync",
            "Playback speed (${formatSpeed(currentSpeed)})",
            "Aspect ratio",
            "Orientation",
            "Gesture sensitivity (${GeneralPlayerGestureRules.normalizeSensitivity(gestureSensitivity)}x)",
            "Seek step (${seekIncrementMs / 1000}s)",
            "Regenerate Smart Chapters"
        ).map { Pair(it, false) }
        showGlassOptionsDialog("Playback settings", entries) { selected ->
            when (selected) {
                0 -> showAudioTracksDialog()
                1 -> showSubtitleDialog()
                2 -> showSpeedDialog()
                3 -> cycleDisplayMode()
                4 -> toggleRotation()
                5 -> showGestureSensitivityDialog()
                6 -> showSeekIncrementDialog()
                7 -> {
                    val engine = launcherApp?.container?.smartChapters
                    if (engine != null && engine.settings.value.enabled) {
                        engine.regenerate(session, itemId, localUriText.ifBlank { null })
                        Toast.makeText(this, "Regenerating Smart Chapters from audio…", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Smart Chapters are disabled in Settings → Media.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun showChapterPickerDialog() {
        val merged = mergedChapters()
        val entries = merged.map { chapter ->
            val time = GeneralPlayerGestureRules.formatTime(chapter.startMs)
            val source = if (chapter.isSmart) "Smart · ${chapter.category}" else "Emby"
            Pair("$time   ${chapter.title}   [$source]", false)
        }.toMutableList()
        entries.add("＋ Add Smart Chapter at ${GeneralPlayerGestureRules.formatTime(player.currentPosition.coerceAtLeast(0L))}" to false)
        showGlassOptionsDialog("Chapters", entries) { selected ->
            if (selected == merged.size) {
                showChapterEditorDialog(null, player.currentPosition.coerceAtLeast(0L))
                return@showGlassOptionsDialog
            }
            val chapter = merged.getOrNull(selected) ?: return@showGlassOptionsDialog
            seekToPosition(chapter.startMs)
            if (chapter.isSmart && chapter.smartChapter != null) {
                showSmartChapterActionsDialog(chapter.smartChapter)
            }
        }
    }

    private fun showSmartChapterActionsDialog(chapter: SmartChapter) {
        val time = GeneralPlayerGestureRules.formatTime(chapter.startMs)
        showGlassOptionsDialog(
            "Smart Chapter · $time",
            listOf("Jump to chapter", "Edit title", "Delete chapter").map { Pair(it, false) }
        ) { selected ->
            when (selected) {
                0 -> seekToPosition(chapter.startMs)
                1 -> showChapterEditorDialog(chapter, chapter.startMs)
                2 -> {
                    val engine = launcherApp?.container?.smartChapters
                    if (engine?.deleteChapter(accountKey(), itemId, chapter.chapterId) == true) {
                        reloadSmartChapters()
                        Toast.makeText(this, "Smart Chapter deleted.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun showChapterEditorDialog(chapter: SmartChapter?, startMs: Long) {
        val engine = launcherApp?.container?.smartChapters ?: return
        val input = android.widget.EditText(this).apply {
            setText(chapter?.title ?: engine.defaultManualTitle(startMs))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#AFBAC5"))
            hint = "Chapter title"
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val builder = android.app.AlertDialog.Builder(this)
            .setTitle(if (chapter == null) "Add Smart Chapter" else "Edit Smart Chapter")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val ok = if (chapter == null) {
                    engine.addManualChapter(accountKey(), itemId, input.text.toString(), startMs) != null
                } else {
                    engine.updateChapter(chapter.copy(title = input.text.toString().trim().ifBlank { chapter.title }))
                }
                if (ok) reloadSmartChapters()
            }
            .setNegativeButton("Cancel", null)
        if (chapter != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                if (engine.deleteChapter(accountKey(), itemId, chapter.chapterId)) reloadSmartChapters()
            }
        }
        try { currentDialog?.dismiss() } catch (_: Exception) { }
        currentDialog = builder.show()
    }

    private fun reloadSmartChapters() {
        val engine = launcherApp?.container?.smartChapters ?: return
        ioExecutor.execute {
            val list = engine.chapters(accountKey(), itemId)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                smartChapters = list
                updateChapterUi()
            }
        }
    }

    private fun showGestureSensitivityDialog() {
        val values = listOf(0.7f, 1.0f, 1.4f, 1.8f)
        val entries = values.map { value ->
            val label = "${GeneralPlayerGestureRules.normalizeSensitivity(value)}x"
            Pair(label, kotlin.math.abs(value - gestureSensitivity) < 0.05f)
        }
        showGlassOptionsDialog("Gesture sensitivity", entries) { selected ->
            gestureSensitivity = GeneralPlayerGestureRules.normalizeSensitivity(values[selected])
            LauncherPreferences(applicationContext).playerGestureSensitivity = gestureSensitivity
            syncUiState()
        }
    }

    private fun showSeekIncrementDialog() {
        val values = listOf(5_000L, 10_000L, 15_000L, 30_000L)
        val entries = values.map { Pair("${it / 1000}s", it == seekIncrementMs) }
        showGlassOptionsDialog("Seek step", entries) { selected ->
            seekIncrementMs = GeneralPlayerGestureRules.normalizeSeekIncrement(values[selected])
            LauncherPreferences(applicationContext).playerSeekIncrementMs = seekIncrementMs
            syncUiState()
        }
    }

    private fun showSpeedDialog() {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val entries = speeds.map { Pair(formatSpeed(it), kotlin.math.abs(it - currentSpeed) < 0.01f) }
        showGlassOptionsDialog("Playback speed", entries) { index ->
            currentSpeed = speeds[index]
            player.setPlaybackSpeed(currentSpeed)
            scheduleHideControls()
        }
    }

    private fun formatSpeed(speed: Float): String {
        if (kotlin.math.abs(speed - Math.round(speed)) < 0.01f) return "${speed.toInt()}x"
        return String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "x"
    }

    private fun collectTrackGroups(type: Int): List<Tracks.Group> {
        val result = mutableListOf<Tracks.Group>()
        for (group in player.currentTracks.groups) {
            if (group.type != type) continue
            if (!group.isSupported) continue
            result.add(group)
        }
        return result
    }

    private fun mapStreamIndex(group: Tracks.Group, type: Int): Int? {
        val format = group.getTrackFormat(0)
        if (type == C.TRACK_TYPE_TEXT) {
            val id = format.id.orEmpty()
            if (id.startsWith("emby-sub-")) {
                return id.removePrefix("emby-sub-").toIntOrNull()
            }
        }
        val streams = currentSource?.streams ?: return null
        val targetType = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitle"
        val candidates = streams.filter { it.type.equals(targetType, ignoreCase = true) }
        format.language?.let { language ->
            val match = candidates.firstOrNull { it.language.equals(language, ignoreCase = true) }
            if (match != null) return match.index
        }
        format.label?.let { label ->
            val match = candidates.firstOrNull { it.displayTitle.equals(label, ignoreCase = true) }
            if (match != null) return match.index
        }
        return candidates.firstOrNull()?.index
    }

    private fun showGlassOptionsDialog(title: String, entries: List<Pair<String, Boolean>>, onSelect: (Int) -> Unit) {
        showGlassOptionsDialogWithFooter(title, entries, null, onSelect)
    }

    private fun showGlassOptionsDialogWithFooter(
        title: String,
        entries: List<Pair<String, Boolean>>,
        footer: View?,
        onSelect: (Int) -> Unit
    ) {
        try { currentDialog?.dismiss() } catch (_: Exception) { }
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(10))
        }
        root.addView(titleView)
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((index, entry) in entries.withIndex()) {
            val item = TextView(this).apply {
                text = entry.first
                textSize = 13f
                setTextColor(if (entry.second) Color.parseColor("#77D46F") else Color.parseColor("#F2F5F7"))
                setPadding(dp(12), dp(11), dp(12), dp(11))
                setBackgroundResource(R.drawable.bg_glass_button)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    try { dialog.dismiss() } catch (_: Exception) { }
                    onSelect(index)
                }
            }
            if (entry.second) item.text = "✓  ${entry.first}"
            list.addView(item)
        }
        scroll.addView(list, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (entries.size > 7) dp(320) else ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        footer?.let { root.addView(it) }
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM)
        currentDialog = dialog
        dialog.setOnDismissListener { if (currentDialog === dialog) currentDialog = null }
        dialog.show()
    }

    // ------------------------------------------------------------------ helpers

    private fun parseSources(array: JSONArray?): List<EmbySource> {
        if (array == null) return emptyList()
        val sources = mutableListOf<EmbySource>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val streams = parseStreams(obj.optJSONArray("MediaStreams"))
            val chapters = parseChapters(obj.optJSONArray("Chapters"))
            sources.add(EmbySource(
                id = obj.optString("Id"),
                container = obj.optString("Container"),
                directStreamUrl = obj.optString("DirectStreamUrl"),
                transcodingUrl = obj.optString("TranscodingUrl"),
                supportsDirectPlay = obj.optBoolean("SupportsDirectPlay", false),
                supportsDirectStream = obj.optBoolean("SupportsDirectStream", false),
                supportsTranscoding = obj.optBoolean("SupportsTranscoding", false),
                defaultAudioIndex = if (obj.has("DefaultAudioStreamIndex")) obj.optInt("DefaultAudioStreamIndex") else null,
                defaultSubtitleIndex = if (obj.has("DefaultSubtitleStreamIndex")) obj.optInt("DefaultSubtitleStreamIndex") else null,
                runTimeTicks = obj.optLong("RunTimeTicks"),
                streams = streams,
                chapters = chapters
            ))
        }
        return sources
    }

    private fun parseStreams(array: JSONArray?): List<EmbyMediaStream> {
        if (array == null) return emptyList()
        val result = mutableListOf<EmbyMediaStream>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            result.add(EmbyMediaStream(
                index = obj.optInt("Index", -1),
                type = obj.optString("Type"),
                codec = obj.optString("Codec"),
                language = obj.optString("Language"),
                displayTitle = obj.optString("DisplayTitle"),
                isExternal = obj.optBoolean("IsExternal", false),
                isDefault = obj.optBoolean("IsDefault", false),
                width = if (obj.has("Width")) obj.optInt("Width") else null,
                height = if (obj.has("Height")) obj.optInt("Height") else null,
                deliveryUrl = obj.optString("DeliveryUrl")
            ))
        }
        return result
    }

    private fun parseChapters(array: JSONArray?): List<EmbyChapter> {
        if (array == null) return emptyList()
        val result = mutableListOf<EmbyChapter>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            result.add(EmbyChapter(
                startTicks = obj.optLong("StartPositionTicks"),
                name = obj.optString("Name")
            ))
        }
        return result
    }

    private fun parseQueueIds(raw: String?): MutableList<String> {
        if (raw.isNullOrBlank()) return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i).trim()
                if (id.isNotEmpty() && result.size < 100) result.add(id)
            }
            result
        } catch (_: Exception) { mutableListOf() }
    }

    private fun subtitleLine(details: EmbyItemDetails): String {
        val parts = mutableListOf<String>()
        if (details.type.equals("Episode", ignoreCase = true)) {
            val season = details.parentIndexNumber
            val episode = details.indexNumber
            if (season != null && episode != null) {
                parts.add(String.format(Locale.US, "S%02dE%02d", season, episode))
            }
            if (details.seriesName.isNotBlank()) parts.add(details.seriesName)
        } else {
            details.productionYear?.let { parts.add(it.toString()) }
            if (details.type.isNotBlank()) parts.add(details.type)
        }
        return parts.joinToString(" · ")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun readLimited(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) break
            out.write(buffer, 0, read)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun deviceName(): String {
        val maker = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.isEmpty() -> "Android device"
            maker.isEmpty() || model.startsWith(maker, ignoreCase = true) -> model
            else -> "$maker $model"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ lifecycle

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive(isImmersive)
    }

    override fun onStop() {
        super.onStop()
        if (::player.isInitialized) {
            val position = player.currentPosition.coerceAtLeast(0L)
            lastKnownPositionMs = position
            if (player.isPlaying) {
                player.pause()
                reportProgress("Pause", true)
            }
        }
    }

    override fun onBackPressed() {
        if (isLocked) {
            toggleLock()
            return
        }
        finish()
    }

    private fun restoreOrientation() {
        try { requestedOrientation = originalRequestedOrientation } catch (_: Exception) { }
    }

    override fun finish() {
        restoreOrientation()
        super.finish()
    }

    override fun onDestroy() {
        restoreOrientation()
        mainHandler.removeCallbacksAndMessages(null)
        if (::player.isInitialized) {
            val position = if (player.currentPosition > 0) player.currentPosition else lastKnownPositionMs
            reportPlaybackStopped(position)
            try { player.removeListener(this) } catch (_: Exception) { }
            try { playerView.player = null } catch (_: Exception) { }
            try { player.release() } catch (_: Exception) { }
        }
        try { currentDialog?.dismiss() } catch (_: Exception) { }
        if (::brightnessController.isInitialized) brightnessController.restore()
        ioExecutor.shutdownNow()
        reportExecutor.shutdown()
        super.onDestroy()
    }
}

/** Hosts the Compose control overlay and portrait gesture detector for PlayerActivity. */
@Composable
private fun GeneralPlayerControlsHost(
    uiState: MutableState<GeneralPlayerUiState>,
    callbacks: GeneralPlayerCallbacks,
    brightnessController: ShortsBrightnessController,
    volumeController: ShortsVolumeController
) {
    val state by uiState
    val gestureDisplay = rememberGeneralPlayerGestures(
        state = { uiState.value },
        callbacks = { callbacks },
        brightness = brightnessController,
        volume = volumeController
    )
    GeneralPlayerControls(
        state = state,
        callbacks = callbacks,
        gestureDisplay = gestureDisplay
    )
}

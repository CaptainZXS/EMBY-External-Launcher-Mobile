package com.mediaremote.app

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** UI-facing state of the Shorts player. */
data class ShortsPlayerState(
    val activeItemId: String? = null,
    val loading: Boolean = false,
    val playing: Boolean = false,
    val playWhenReady: Boolean = false,
    val buffering: Boolean = false,
    val muted: Boolean = false,
    val error: String? = null,
    val ended: Boolean = false,
    val durationMs: Long = 0L,
    /** True while tap-and-hold fast-forward at 2x is active. */
    val fastForwarding: Boolean = false,
    /** Active hold-to-seek playback speed while [fastForwarding] or [rewinding] is true. */
    val fastForwardSpeed: Float = 2f,
    /** True while press-and-hold rewind is active in Shorts fullscreen. */
    val rewinding: Boolean = false,
    val playerGeneration: Int = 0
) {
    val showPlayControl: Boolean
        get() = !loading && !buffering && error == null && !playing
}

/**
 * Dedicated Media3/ExoPlayer controller for the vertical Shorts feed.
 *
 * Design choices:
 *  - One ExoPlayer instance is reused for every Short, so switching pages
 *    pauses/stops the previous item and only one Emby playback session exists.
 *  - The next Short's PlaybackInfo is prefetched (metadata only, no stream
 *    connection) after a page settles; rapid swiping cancels pending loads.
 *  - Playback uses authenticated HTTP headers (`X-Emby-Token`); tokens are
 *    never placed in stream or subtitle URLs.
 *  - Playback start/progress/stop reports are enqueued through the repository's
 *    sequential reporting queue and use the real `PlaySessionId`, `PlayMethod`
 *    and selected track indices.
 *  - The normal movie/episode [PlayerActivity] is untouched and uses its own
 *    player instance.
 */
@OptIn(UnstableApi::class)
class ShortsPlaybackController(
    context: Context,
    private val repository: EmbyRepository,
    private val preferences: AppPreferences,
    private val session: EmbySession,
    private val deviceId: String,
    private val deviceName: String,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(ShortsPlayerState())
    val state: StateFlow<ShortsPlayerState> = _state.asStateFlow()

    private var player: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var loadJob: Job? = null
    private var progressJob: Job? = null
    private var audioOverrideApplied = false

    private var currentEntry: ShortsIndexEntry? = null
    private var currentSource: EmbyMediaSource? = null
    private var currentResolved: ResolvedPlayback? = null
    private var playSessionId: String = ""
    private var reportingSessionActive = false
    private var sessionStarted = false
    private var muted = false
    private var audioStreamIndex: Int? = null
    private var subtitleStreamIndex: Int? = null
    private var lastKnownPositionMs = 0L
    private var hostPaused = false
    private var resumeAfterHostPause = false
    private var fastForwarding = false
    private var rewinding = false
    private var rewindJob: Job? = null
    private var speedBeforeHold = 1f
    private var generation = 0

    private val infoCache = LinkedHashMap<String, PlaybackInfoResult>()
    private val prefetchJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /**
     * Invoked when the active Short reaches its end. Return true when the feed
     * advances to another Short (this stops/reports the playback session);
     * return false to loop the current Short inside the same session.
     */
    var onPlaybackEnded: ((String) -> Boolean)? = null

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _state.value = _state.value.copy(buffering = true)
                }
                Player.STATE_READY -> {
                    _state.value = _state.value.copy(
                        buffering = false,
                        loading = false,
                        error = null,
                        durationMs = effectiveDurationMs()
                    )
                    maybeStartSession()
                }
                Player.STATE_ENDED -> {
                    _state.value = _state.value.copy(
                        buffering = false,
                        playing = false,
                        ended = true
                    )
                    handleEnded()
                }
                Player.STATE_IDLE -> {
                    _state.value = _state.value.copy(buffering = false)
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(playing = isPlaying)
            if (isPlaying) {
                maybeStartSession()
                startProgressTicker()
            } else {
                stopProgressTicker()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _state.value = _state.value.copy(playWhenReady = playWhenReady)
            if (playWhenReady && player?.playbackState == Player.STATE_READY) {
                maybeStartSession()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopProgressTicker()
            lastKnownPositionMs = player?.currentPosition?.coerceAtLeast(0L) ?: lastKnownPositionMs
            finishSession(reportStop = true, positionMs = lastKnownPositionMs)
            _state.value = _state.value.copy(
                loading = false,
                buffering = false,
                playing = false,
                error = friendlyError(error)
            )
        }

        override fun onTracksChanged(tracks: Tracks) {
            applyDefaultAudioTrack(tracks)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            // PlayerView uses RESIZE_MODE_FIT and keeps the real aspect ratio.
        }
    }

    /** Create the reusable player before the feed composes, if it does not exist. */
    fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val headers = mapOf(
            "X-Emby-Token" to session.accessToken,
            "X-Emby-Client" to EmbyHttpClient.CLIENT_NAME,
            "X-Emby-Client-Version" to EmbyHttpClient.VERSION,
            "X-Emby-Device-Name" to deviceName.ifBlank { "Android device" },
            "X-Emby-Device-Id" to deviceId,
            "Accept" to "*/*",
            "User-Agent" to "EMBY External Launcher Android/${EmbyHttpClient.VERSION} (Media3)"
        )
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setUserAgent("EMBY External Launcher Android/${EmbyHttpClient.VERSION} (Media3)")
            .setConnectTimeoutMs(9_000)
            .setReadTimeoutMs(18_000)
            .setAllowCrossProtocolRedirects(true)
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
        val selector = DefaultTrackSelector(appContext)
        trackSelector = selector
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val exo = ExoPlayer.Builder(appContext)
            .setTrackSelector(selector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(audioAttributes, true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo.addListener(listener)
        exo.volume = if (muted) 0f else 1f
        player = exo
        _state.value = _state.value.copy(
            playerGeneration = _state.value.playerGeneration + 1,
            muted = muted
        )
        return exo
    }

    /** The live player for the active page's PlayerView (or null after release). */
    fun currentPlayer(): ExoPlayer? = player

    fun currentPositionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: lastKnownPositionMs

    fun durationMs(): Long = effectiveDurationMs()

    /**
     * Load and auto-play [entry]. Stops/reports any previous Short first.
     * [startPositionMs] is used for retries and host-resume; new pages start at 0.
     */
    fun load(entry: ShortsIndexEntry, startPositionMs: Long = 0L) {
        val exo = ensurePlayer()
        cancelLoad()
        finishSession(reportStop = true)
        endRewind()
        exo.stop()
        exo.setPlaybackSpeed(1f)
        fastForwarding = false
        speedBeforeHold = 1f
        generation++
        val requestGeneration = generation
        currentEntry = entry
        currentSource = null
        currentResolved = null
        playSessionId = ""
        reportingSessionActive = false
        sessionStarted = false
        audioOverrideApplied = false
        audioStreamIndex = null
        subtitleStreamIndex = null
        lastKnownPositionMs = startPositionMs.coerceAtLeast(0L)
        _state.value = _state.value.copy(
            activeItemId = entry.item.id,
            loading = true,
            buffering = true,
            playing = false,
            playWhenReady = false,
            error = null,
            ended = false,
            durationMs = entryDurationMs(entry),
            fastForwarding = false,
            rewinding = false,
            fastForwardSpeed = 1f
        )

        loadJob = scope.launch {
            try {
                val item = entry.item
                val info = resolvePlaybackInfo(item)
                if (requestGeneration != generation) return@launch
                if (info is ApiResult.Error) {
                    if (requestGeneration == generation) {
                        _state.value = _state.value.copy(
                            loading = false,
                            buffering = false,
                            playing = false,
                            error = info.message.ifBlank { "Playback could not be prepared." }
                        )
                    }
                    return@launch
                }
                val playbackInfo = (info as ApiResult.Success).value
                val mediaSources = playbackInfo.mediaSources.ifEmpty { item.mediaSources }
                val selected = selectPlayableSource(item, mediaSources)
                if (selected == null) {
                    if (requestGeneration == generation) {
                        _state.value = _state.value.copy(
                            loading = false,
                            buffering = false,
                            playing = false,
                            error = "This video cannot be played on this device right now."
                        )
                    }
                    return@launch
                }
                if (requestGeneration != generation) return@launch
                val (resolved, source) = selected
                playSessionId = playbackInfo.playSessionId
                reportingSessionActive = playSessionId.isNotBlank()
                currentSource = source
                currentResolved = resolved
                audioStreamIndex = PlaybackResolver.defaultAudioIndex(source, item)
                subtitleStreamIndex = PlaybackResolver.defaultSubtitleIndex(source, item)
                val (mediaItem, hasSubtitles) = buildMediaItem(item, source, resolved)
                applyTrackPreferences(item, source, hasSubtitles)
                exo.setMediaItem(mediaItem, lastKnownPositionMs)
                exo.prepare()
                exo.playWhenReady = !hostPaused
                if (!hostPaused) exo.play()
                // Keep loading=true until ExoPlayer reports STATE_READY so the
                // artwork stays visible while the stream buffers, then the
                // single PlayerView takes over once real video is ready.
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (requestGeneration == generation) {
                    _state.value = _state.value.copy(
                        loading = false,
                        buffering = false,
                        playing = false,
                        error = error.message?.takeIf { it.isNotBlank() }
                            ?: "Playback could not be prepared. Try again."
                    )
                }
            }
        }
    }

    /**
     * Pause/stop the current Short immediately when the pager is moving to a
     * different page. Called before the next page settles so rapid swiping
     * never starts extra playback sessions or leaves previous audio running.
     */
    fun stopForPageSwitch() {
        cancelLoad()
        stopProgressTicker()
        finishSession(reportStop = true)
        endRewind()
        fastForwarding = false
        speedBeforeHold = 1f
        generation++
        player?.let { exo ->
            try {
                exo.stop()
                exo.clearMediaItems()
            } catch (_: Exception) {
            }
        }
        currentEntry = null
        currentSource = null
        currentResolved = null
        playSessionId = ""
        reportingSessionActive = false
        sessionStarted = false
        audioOverrideApplied = false
        lastKnownPositionMs = 0L
        _state.value = _state.value.copy(
            activeItemId = null,
            loading = false,
            buffering = false,
            playing = false,
            playWhenReady = false,
            error = null,
            ended = false,
            durationMs = 0L,
            fastForwarding = false,
            rewinding = false,
            fastForwardSpeed = 1f
        )
    }

    /** Retry the active Short from the last known position. */
    fun retry() {
        val entry = currentEntry ?: return
        load(entry, lastKnownPositionMs.coerceAtLeast(0L))
    }

    /** Restart the active Short from the beginning (used after end-of-video loop). */
    fun restartCurrent() {
        val exo = player ?: return
        val entry = currentEntry ?: return
        if (_state.value.error != null || hostPaused) return
        sessionStarted = false
        reportingSessionActive = playSessionId.isNotBlank()
        _state.value = _state.value.copy(ended = false, playing = false, buffering = true)
        exo.seekTo(0L)
        exo.playWhenReady = true
        exo.play()
        lastKnownPositionMs = 0L
        _state.value = _state.value.copy(activeItemId = entry.item.id)
    }

    fun togglePlayPause() {
        if (_state.value.error != null) {
            retry()
            return
        }
        val exo = player ?: return
        if (exo.playbackState == Player.STATE_ENDED) {
            restartCurrent()
            return
        }
        if (exo.isPlaying) {
            exo.pause()
            reportProgress("Pause", paused = true)
        } else {
            exo.play()
            reportProgress("Unpause", paused = false)
        }
    }

    fun toggleMute() {
        muted = !muted
        player?.volume = if (muted) 0f else 1f
        _state.value = _state.value.copy(muted = muted)
        reportProgress("VolumeChange", paused = player?.isPlaying != true)
    }

    /**
     * Tap-and-hold temporary speed: play the active video at [speed] while the
     * gesture is held. Only applies to an active, non-ended playback; the
     * previous playback speed is captured once and restored by
     * [endFastForward2x]. Repeated calls while already held are ignored so
     * multiple gestures cannot stack speed changes.
     */
    fun beginFastForward2x(speed: Float = FAST_FORWARD_SPEED) {
        endRewind()
        val exo = player ?: return
        if (fastForwarding) return
        if (_state.value.activeItemId == null || _state.value.error != null) return
        if (exo.playbackState == Player.STATE_ENDED || exo.playbackState == Player.STATE_IDLE) return
        val applied = if (speed.isFinite() && speed > 1f) speed else FAST_FORWARD_SPEED
        val previous = exo.playbackParameters.speed
        speedBeforeHold = if (previous.isFinite() && previous > 0f) previous else 1f
        fastForwarding = true
        exo.setPlaybackSpeed(applied)
        _state.value = _state.value.copy(fastForwarding = true, fastForwardSpeed = applied)
    }

    /** Restore the pre-hold playback speed when the hold gesture ends or is cancelled. */
    fun endFastForward2x() {
        val wasForwarding = fastForwarding
        val restoreSpeed = if (speedBeforeHold.isFinite() && speedBeforeHold > 0f) speedBeforeHold else 1f
        fastForwarding = false
        speedBeforeHold = 1f
        val exo = player
        if (exo != null) {
            try {
                if (exo.playbackParameters.speed != restoreSpeed) {
                    exo.setPlaybackSpeed(restoreSpeed)
                }
            } catch (_: Exception) {
            }
        }
        if (wasForwarding || _state.value.fastForwarding) {
            _state.value = _state.value.copy(fastForwarding = false, fastForwardSpeed = restoreSpeed)
        }
    }

    /** Seek to an absolute timestamp, clamped to the actual media duration. */
    fun seekTo(targetMs: Long) {
        val exo = player ?: return
        if (_state.value.error != null) return
        val duration = effectiveDurationMs()
        val target = if (duration > 0L) targetMs.coerceIn(0L, duration) else targetMs.coerceAtLeast(0L)
        exo.seekTo(target)
        lastKnownPositionMs = target
        reportProgressAt(target, "Seek", paused = !exo.isPlaying)
    }

    /** Jump forward by [skipMs], clamped to the actual media duration. */
    fun skipForward(skipMs: Long) {
        val exo = player ?: return
        if (_state.value.error != null || skipMs <= 0L) return
        if (exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) return
        val duration = effectiveDurationMs()
        val target = if (duration > 0L) (exo.currentPosition + skipMs).coerceAtMost(duration)
        else exo.currentPosition + skipMs
        exo.seekTo(target)
        lastKnownPositionMs = target
        reportProgressAt(target, "Seek", paused = !exo.isPlaying)
    }

    /**
     * Fullscreen left-side press-and-hold rewind: repeatedly seeks backward at
     * [speed]× while held, then stops immediately on [endRewind].
     */
    fun beginRewind(speed: Float = FAST_FORWARD_SPEED) {
        endFastForward2x()
        if (rewinding) return
        val exo = player ?: return
        if (_state.value.activeItemId == null || _state.value.error != null) return
        if (exo.playbackState == Player.STATE_ENDED || exo.playbackState == Player.STATE_IDLE) return
        val applied = if (speed.isFinite() && speed > 1f) speed else FAST_FORWARD_SPEED
        rewinding = true
        _state.value = _state.value.copy(rewinding = true, fastForwardSpeed = applied)
        rewindJob?.cancel()
        rewindJob = scope.launch {
            while (isActive && rewinding) {
                val current = exo.currentPosition.coerceAtLeast(0L)
                val target = (current - (REWIND_TICK_MS * applied).toLong()).coerceAtLeast(0L)
                if (target != current) {
                    exo.seekTo(target)
                    lastKnownPositionMs = target
                }
                kotlinx.coroutines.delay(REWIND_TICK_MS)
            }
        }
    }

    /** End fullscreen rewind immediately. */
    fun endRewind() {
        val wasRewinding = rewinding
        rewindJob?.cancel()
        rewindJob = null
        rewinding = false
        if (wasRewinding) {
            reportProgressAt(lastKnownPositionMs, "Seek", paused = false)
            _state.value = _state.value.copy(rewinding = false, fastForwardSpeed = 1f)
        }
    }

    fun pauseForHost() {
        endRewind()
        endFastForward2x()
        // Interruptions must never leave temporary speed active.
        endFastForward2x()
        hostPaused = true
        val exo = player ?: return
        val wasActive = exo.playWhenReady || exo.isPlaying
        resumeAfterHostPause = resumeAfterHostPause || wasActive
        if (exo.isPlaying) {
            exo.pause()
            reportProgress("Pause", paused = true)
        }
    }

    fun resumeAfterHost() {
        if (!hostPaused) return
        hostPaused = false
        val exo = player ?: return
        val shouldResume = resumeAfterHostPause
        resumeAfterHostPause = false
        if (shouldResume && _state.value.error == null && currentEntry != null &&
            exo.playbackState != Player.STATE_ENDED && exo.playbackState != Player.STATE_IDLE
        ) {
            exo.play()
            reportProgress("Unpause", paused = false)
        }
    }

    /** Prefetch PlaybackInfo for the next Short (metadata only, no playback session). */
    fun prefetch(itemId: String) {
        if (itemId.isBlank() || itemId == currentEntry?.item?.id) return
        if (synchronized(infoCache) { infoCache.containsKey(itemId) } || prefetchJobs[itemId]?.isActive == true) return
        val job = scope.launch {
            try {
                val result = repository.getPlaybackInfo(
                    itemId,
                    PlaybackResolver.buildPlaybackInfoBody(
                        userId = session.userId,
                        preferTranscode = preferences.preferTranscode
                    )
                )
                if (result is ApiResult.Success) cacheInfo(itemId, result.value)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Prefetch failures are non-fatal; the real load will retry.
            } finally {
                prefetchJobs.remove(itemId)
            }
        }
        prefetchJobs[itemId] = job
    }

    /** Stop playback, send the final stop report and release all player resources. */
    fun release() {
        generation++
        cancelLoad()
        stopProgressTicker()
        finishSession(reportStop = true)
        endRewind()
        fastForwarding = false
        speedBeforeHold = 1f
        for (job in prefetchJobs.values) job.cancel()
        prefetchJobs.clear()
        infoCache.clear()
        player?.let { exo ->
            try {
                exo.removeListener(listener)
                exo.stop()
                exo.release()
            } catch (_: Exception) {
            }
        }
        player = null
        trackSelector = null
        currentEntry = null
        currentSource = null
        currentResolved = null
        playSessionId = ""
        reportingSessionActive = false
        sessionStarted = false
        _state.value = ShortsPlayerState(muted = muted)
    }

    // ------------------------------------------------------------------ internals

    private suspend fun resolvePlaybackInfo(item: EmbyItem): ApiResult<PlaybackInfoResult> {
        synchronized(infoCache) { infoCache[item.id] }?.let { return ApiResult.Success(it) }
        val body = PlaybackResolver.buildPlaybackInfoBody(
            userId = session.userId,
            preferTranscode = preferences.preferTranscode
        )
        val result = repository.getPlaybackInfo(item.id, body)
        return when (result) {
            is ApiResult.Success -> {
                cacheInfo(item.id, result.value)
                result
            }
            is ApiResult.Error -> {
                // A server that cannot answer PlaybackInfo may still expose direct
                // media sources on the item; play them without fabricating a session.
                if (!result.unauthorized && item.mediaSources.isNotEmpty()) {
                    ApiResult.Success(PlaybackInfoResult(playSessionId = "", mediaSources = item.mediaSources))
                } else {
                    result
                }
            }
        }
    }

    private fun cacheInfo(itemId: String, info: PlaybackInfoResult) {
        synchronized(infoCache) {
            infoCache.remove(itemId)
            infoCache[itemId] = info
            while (infoCache.size > MAX_PLAYBACK_INFO_CACHE) {
                val oldest = infoCache.keys.firstOrNull() ?: break
                infoCache.remove(oldest)
            }
        }
    }

    private fun selectPlayableSource(
        item: EmbyItem,
        mediaSources: List<EmbyMediaSource>
    ): Pair<ResolvedPlayback, EmbyMediaSource>? {
        for (source in mediaSources) {
            val resolved = PlaybackResolver.resolve(
                item = item,
                source = source,
                serverUrl = session.serverUrl,
                userId = session.userId,
                deviceId = deviceId,
                preferTranscode = preferences.preferTranscode
            )
            if (resolved != null) return resolved to source
        }
        return null
    }

    private fun buildMediaItem(
        item: EmbyItem,
        source: EmbyMediaSource,
        resolved: ResolvedPlayback
    ): Pair<MediaItem, Boolean> {
        val defaultSubtitle = PlaybackResolver.defaultSubtitleIndex(source, item)
        val subtitleConfigs = PlaybackResolver.subtitleTracks(item, source, session.serverUrl).map { track ->
            val isDefault = defaultSubtitle != null && track.streamIndex == defaultSubtitle
            val flags = (if (isDefault || (defaultSubtitle == null && track.isDefault)) C.SELECTION_FLAG_DEFAULT else 0) or
                (if (track.isForced) C.SELECTION_FLAG_FORCED else 0)
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                .setMimeType(track.mimeType)
                .setLanguage(track.language)
                .setLabel(track.label)
                .setId("emby-sub-${track.streamIndex}")
                .setSelectionFlags(flags)
                .build()
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setSubtitle(item.seriesName.ifBlank { item.libraryNameFallback() })
            .build()
        val mediaItem = MediaItem.Builder()
            .setUri(resolved.url)
            .setMimeType(resolved.mimeType)
            .setMediaId(item.id)
            .setMediaMetadata(metadata)
            .setSubtitleConfigurations(subtitleConfigs)
            .build()
        return mediaItem to subtitleConfigs.isNotEmpty()
    }

    private fun EmbyItem.libraryNameFallback(): String = if (isEpisode && seriesName.isNotBlank()) seriesName else ""

    private fun applyTrackPreferences(item: EmbyItem, source: EmbyMediaSource, hasSubtitles: Boolean) {
        val exo = player ?: return
        val defaultSubtitle = PlaybackResolver.defaultSubtitleIndex(source, item)
        val enableText = hasSubtitles && defaultSubtitle != null
        val builder = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enableText)
        exo.trackSelectionParameters = builder.build()
    }

    private fun applyDefaultAudioTrack(tracks: Tracks) {
        if (audioOverrideApplied) return
        val source = currentSource ?: return
        val entry = currentEntry ?: return
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.size <= 1) {
            audioOverrideApplied = true
            return
        }
        val defaultIndex = audioStreamIndex ?: return
        val streams = PlaybackResolver.audioStreams(entry.item, source)
        val targetPosition = streams.indexOfFirst { it.index == defaultIndex }
        if (targetPosition < 0) {
            audioOverrideApplied = true
            return
        }
        val group = audioGroups.getOrNull(targetPosition) ?: audioGroups.firstOrNull() ?: return
        if (group.mediaTrackGroup.length == 0) return
        val exo = player ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
        audioOverrideApplied = true
    }

    private fun maybeStartSession() {
        if (sessionStarted) return
        val exo = player ?: return
        val entry = currentEntry ?: return
        val resolved = currentResolved ?: return
        if (!reportingSessionActive || playSessionId.isBlank()) return
        if (!exo.playWhenReady) return
        if (!exo.isPlaying && exo.playbackState != Player.STATE_READY) return
        if (_state.value.loading || _state.value.error != null) return
        sessionStarted = true
        val position = exo.currentPosition.coerceAtLeast(0L)
        repository.enqueuePlaybackReport(
            PlaybackReport(
                event = PlaybackReportEvent.START,
                itemId = entry.item.id,
                mediaSourceId = resolved.mediaSourceId,
                playSessionId = playSessionId,
                positionMs = position,
                playMethod = resolved.playMethod,
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = subtitleStreamIndex,
                paused = false,
                muted = muted,
                volumeLevel = if (muted) 0 else 100
            )
        )
    }

    private fun startProgressTicker() {
        if (progressJob?.isActive == true) return
        progressJob = scope.launch {
            while (isActive && sessionStarted) {
                delay(PROGRESS_INTERVAL_MS)
                val exo = player ?: break
                if (!exo.isPlaying || sessionStarted.not()) break
                lastKnownPositionMs = exo.currentPosition.coerceAtLeast(0L)
                reportProgress("TimeUpdate", paused = false)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun reportProgress(eventName: String, paused: Boolean) {
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: lastKnownPositionMs
        reportProgressAt(position, eventName, paused)
    }

    private fun reportProgressAt(positionMs: Long, eventName: String, paused: Boolean) {
        if (!sessionStarted) return
        val entry = currentEntry ?: return
        val resolved = currentResolved ?: return
        val position = positionMs.coerceAtLeast(0L)
        lastKnownPositionMs = position
        repository.enqueuePlaybackReport(
            PlaybackReport(
                event = PlaybackReportEvent.PROGRESS,
                itemId = entry.item.id,
                mediaSourceId = resolved.mediaSourceId,
                playSessionId = playSessionId,
                positionMs = position,
                playMethod = resolved.playMethod,
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = subtitleStreamIndex,
                paused = paused,
                muted = muted,
                volumeLevel = if (muted) 0 else 100,
                eventName = eventName
            )
        )
    }

    private fun finishSession(reportStop: Boolean, positionMs: Long? = null) {
        stopProgressTicker()
        if (!sessionStarted) {
            reportingSessionActive = false
            return
        }
        if (reportStop && reportingSessionActive && playSessionId.isNotBlank()) {
            val entry = currentEntry
            val resolved = currentResolved
            if (entry != null && resolved != null) {
                val position = (positionMs ?: player?.currentPosition?.coerceAtLeast(0L)
                    ?: lastKnownPositionMs).coerceAtLeast(0L)
                repository.enqueuePlaybackReport(
                    PlaybackReport(
                        event = PlaybackReportEvent.STOP,
                        itemId = entry.item.id,
                        mediaSourceId = resolved.mediaSourceId,
                        playSessionId = playSessionId,
                        positionMs = position,
                        playMethod = resolved.playMethod,
                        audioStreamIndex = audioStreamIndex,
                        subtitleStreamIndex = subtitleStreamIndex,
                        paused = !reportStop,
                        muted = muted,
                        volumeLevel = if (muted) 0 else 100
                    )
                )
            }
        }
        sessionStarted = false
    }

    private fun handleEnded() {
        stopProgressTicker()
        val entry = currentEntry ?: return
        val duration = effectiveDurationMs()
        lastKnownPositionMs = duration
        // The feed callback decides whether a next Short exists. If it does,
        // stop and report this session; otherwise loop the Short seamlessly in
        // the existing playback session (no redundant start/stop reports).
        val advance = hostPaused || (onPlaybackEnded?.invoke(entry.item.id) ?: true)
        if (advance) {
            _state.value = _state.value.copy(ended = true)
            finishSession(reportStop = true, positionMs = duration)
            return
        }
        reportProgressAt(duration, "TimeUpdate", paused = false)
        _state.value = _state.value.copy(
            ended = false,
            playing = false,
            buffering = false,
            error = null
        )
        val exo = player ?: return
        exo.seekTo(0L)
        exo.playWhenReady = true
        exo.play()
        lastKnownPositionMs = 0L
    }

    private fun cancelLoad() {
        loadJob?.cancel()
        loadJob = null
    }

    private fun effectiveDurationMs(): Long {
        val fromPlayer = player?.duration
        if (fromPlayer != null && fromPlayer > 0L && fromPlayer != C.TIME_UNSET) return fromPlayer
        val entry = currentEntry ?: return _state.value.durationMs
        return entryDurationMs(entry)
    }

    private fun entryDurationMs(entry: ShortsIndexEntry): Long {
        val seconds = entry.durationSeconds ?: ShortsMetadataExtractor.durationSeconds(entry.item)
        return ((seconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
    }

    private fun friendlyError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
            "The connection to Emby was interrupted. Check your network and retry."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "The Emby stream was rejected. Your session may have expired or the source is unavailable."
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "This video could not be decoded on this device."
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: "Playback failed. Tap retry to continue."
    }

    companion object {
        private const val MAX_PLAYBACK_INFO_CACHE = 8
        private const val PROGRESS_INTERVAL_MS = 10_000L
        private const val FAST_FORWARD_SPEED = 2f
        private const val REWIND_TICK_MS = 200L
    }
}

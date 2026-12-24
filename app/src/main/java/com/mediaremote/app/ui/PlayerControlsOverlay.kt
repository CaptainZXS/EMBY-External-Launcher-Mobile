package com.mediaremote.app.ui

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaremote.app.PlayerActivity
import com.mediaremote.app.GeneralPlayerGestureAxis
import com.mediaremote.app.GeneralPlayerGestureRules
import com.mediaremote.app.R
import com.mediaremote.app.SmartChapter
import com.mediaremote.app.SmartChaptersSettings
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Immutable visual state for the general (movie/episode) video player controls. */
@Immutable
data class GeneralPlayerUiState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val isMuted: Boolean = false,
    val is4K: Boolean = false,
    val hasPreviousVideo: Boolean = false,
    val hasNextVideo: Boolean = false,
    val hasPreviousChapter: Boolean = false,
    val hasNextChapter: Boolean = false,
    val controlsVisible: Boolean = true,
    val isImmersive: Boolean = false,
    val isLocked: Boolean = false,
    val isPortrait: Boolean = true,
    val subtitleEnabled: Boolean = false,
    val showSkipIntro: Boolean = false,
    val skipIntroLabel: String = "Skip Intro",
    val smartChapters: List<SmartChapter> = emptyList(),
    val smartChaptersEnabled: Boolean = true,
    val analysisStatus: String = "",
    val currentChapterLabel: String = "",
    val chapterSourceLabel: String = "",
    val gestureSensitivity: Float = GeneralPlayerGestureRules.DEFAULT_SENSITIVITY,
    val seekIncrementMs: Long = GeneralPlayerGestureRules.DEFAULT_SEEK_INCREMENT_MS
) {
    val formattedPosition: String get() = GeneralPlayerGestureRules.formatTime(positionMs)
    val formattedDuration: String get() = if (durationMs > 0L) GeneralPlayerGestureRules.formatTime(durationMs) else "--:--"
    val progress: Float get() = GeneralPlayerGestureRules.progressFraction(positionMs, durationMs)
    val hasNavigationActions: Boolean
        get() = hasPreviousVideo || hasNextVideo || hasPreviousChapter || hasNextChapter
}

/** All player control actions; playback logic stays in PlayerActivity. */
@Immutable
data class GeneralPlayerCallbacks(
    val onTogglePlayPause: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onVolumeChange: (Float) -> Unit = {},
    val onPreviousVideo: () -> Unit = {},
    val onNextVideo: () -> Unit = {},
    val onPreviousChapter: () -> Unit = {},
    val onNextChapter: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onSubtitles: () -> Unit = {},
    val onChapterPicker: () -> Unit = {},
    val onFullscreen: () -> Unit = {},
    val onSkipIntro: () -> Unit = {},
    val onLock: () -> Unit = {},
    val onToggleControls: () -> Unit = {}
)

@Immutable
data class SeekGestureFeedback(val targetMs: Long, val deltaMs: Long, val durationMs: Long) {
    val targetLabel: String get() = GeneralPlayerGestureRules.formatTime(targetMs)
    val deltaLabel: String get() = GeneralPlayerGestureRules.formatSignedDelta(deltaMs)
}

/** Transient on-screen feedback produced by a portrait touch gesture. */
@Immutable
data class GeneralPlayerGestureDisplay(
    val modifier: Modifier = Modifier,
    val brightnessPercent: Int? = null,
    val volumePercent: Int? = null,
    val seek: SeekGestureFeedback? = null
)

private class GeneralGestureRuntime {
    var hideJob: Job? = null
}

/**
 * Portrait gesture controller: right-side vertical swipe = real system media
 * volume, left-side vertical swipe = window brightness, horizontal swipe =
 * relative seek with a temporary target/delta overlay. Locked or landscape
 * players disable all gestures. Control rows sit above this modifier and
 * consume their own touches so they never start a player gesture.
 */
@Composable
internal fun rememberGeneralPlayerGestures(
    state: () -> GeneralPlayerUiState,
    callbacks: () -> GeneralPlayerCallbacks,
    brightness: ShortsBrightnessController,
    volume: ShortsVolumeController
): GeneralPlayerGestureDisplay {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val currentState = rememberUpdatedState(state)
    val currentCallbacks = rememberUpdatedState(callbacks)
    val brightnessController = remember(activity) { brightness }
    val volumeController = remember(context.applicationContext) { volume }
    val runtime = remember { GeneralGestureRuntime() }
    var brightnessFeedback by remember { mutableStateOf<Int?>(null) }
    var volumeFeedback by remember { mutableStateOf<Int?>(null) }
    var seekFeedback by remember { mutableStateOf<SeekGestureFeedback?>(null) }

    DisposableEffect(runtime) {
        onDispose { runtime.hideJob?.cancel() }
    }

    fun publishHide() {
        runtime.hideJob?.cancel()
        runtime.hideJob = scope.launch {
            delay(GESTURE_HIDE_DELAY_MS)
            brightnessFeedback = null
            volumeFeedback = null
            seekFeedback = null
        }
    }

    val modifier = remember(runtime, brightnessController, volumeController, scope) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
                val pointerId = down.id
                val start = down.position
                val ui = currentState.value()
                if (ui.isLocked || !ui.isPortrait) return@awaitEachGesture
                val startZone = GeneralPlayerGestureRules.zoneForStart(start.x, size.width.toFloat())
                val startBrightness = brightnessController.fraction()
                val startVolume = volumeController.currentFraction()
                val startSeekPosition = ui.positionMs
                var axis = GeneralPlayerGestureAxis.NONE
                var lastSeekCommitAt = 0L
                var lastDx = 0f
                var released = false

                fun handleSeek(totalDx: Float, commit: Boolean) {
                    val s = currentState.value()
                    val delta = GeneralPlayerGestureRules.seekDeltaMs(
                        dragDx = totalDx,
                        viewportWidthPx = size.width.toFloat(),
                        durationMs = s.durationMs,
                        sensitivity = s.gestureSensitivity,
                        seekIncrementMs = s.seekIncrementMs
                    )
                    val target = GeneralPlayerGestureRules.clampSeekTarget(startSeekPosition, delta, s.durationMs)
                    val actualDelta = target - startSeekPosition
                    seekFeedback = SeekGestureFeedback(target, actualDelta, s.durationMs)
                    val now = SystemClock.uptimeMillis()
                    if (commit || now - lastSeekCommitAt >= SEEK_COMMIT_INTERVAL_MS) {
                        lastSeekCommitAt = now
                        currentCallbacks.value().onSeekTo(target)
                    }
                    publishHide()
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.changes.size > 1) break
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            released = true
                            break
                        }
                        val dx = change.position.x - start.x
                        val dy = change.position.y - start.y
                        lastDx = dx
                        if (axis == GeneralPlayerGestureAxis.NONE) {
                            axis = GeneralPlayerGestureRules.lockAxis(
                                startZone = startZone,
                                totalDx = dx,
                                totalDy = dy,
                                touchSlopPx = viewConfiguration.touchSlop.toFloat(),
                                gesturesEnabled = true,
                                portrait = currentState.value().isPortrait
                            )
                            if (axis != GeneralPlayerGestureAxis.NONE) change.consume()
                        } else {
                            change.consume()
                        }
                        when (axis) {
                            GeneralPlayerGestureAxis.SEEK -> handleSeek(dx, commit = false)
                            GeneralPlayerGestureAxis.VOLUME -> {
                                val delta = GeneralPlayerGestureRules.volumeDeltaFraction(
                                    dragDy = dy,
                                    viewportHeightPx = size.height.toFloat(),
                                    sensitivity = currentState.value().gestureSensitivity
                                )
                                val fraction = volumeController.setFraction(startVolume + delta)
                                currentCallbacks.value().onVolumeChange(fraction)
                                volumeFeedback = GeneralPlayerGestureRules.volumePercent(fraction)
                                publishHide()
                            }
                            GeneralPlayerGestureAxis.BRIGHTNESS -> {
                                val delta = GeneralPlayerGestureRules.brightnessDeltaFraction(
                                    dragDy = dy,
                                    viewportHeightPx = size.height.toFloat(),
                                    sensitivity = currentState.value().gestureSensitivity
                                )
                                val fraction = brightnessController.adjustBy(startBrightness + delta - brightnessController.fraction())
                                brightnessFeedback = GeneralPlayerGestureRules.volumePercent(fraction)
                                publishHide()
                            }
                            GeneralPlayerGestureAxis.NONE -> Unit
                        }
                    }
                } finally {
                    if (axis == GeneralPlayerGestureAxis.SEEK) handleSeek(lastDx, commit = true)
                    if (released && axis == GeneralPlayerGestureAxis.NONE && !currentState.value().isLocked) {
                        currentCallbacks.value().onToggleControls()
                    }
                    if (axis != GeneralPlayerGestureAxis.NONE) publishHide()
                }
            }
        }
    }

    return GeneralPlayerGestureDisplay(
        modifier = modifier,
        brightnessPercent = brightnessFeedback,
        volumePercent = volumeFeedback,
        seek = seekFeedback
    )
}

/**
 * Redesigned general video player controls.
 *
 * Renders over the actual ExoPlayer surface inside a rounded 16:9 teal
 * container. No title bar or watermark: the large translucent center play
 * button appears only while paused/idle; the progress bar, primary control
 * row and queue/chapter navigation row appear while controls are visible.
 */
@Composable
fun GeneralPlayerControls(
    state: GeneralPlayerUiState,
    callbacks: GeneralPlayerCallbacks,
    gestureDisplay: GeneralPlayerGestureDisplay = GeneralPlayerGestureDisplay(),
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compact = maxWidth < 520.dp
        val wide = maxWidth >= 720.dp
        val separateDock = state.isPortrait && !state.isImmersive
        val dockHeight = if (compact) PlayerActivity.CONTROLS_DOCK_DP.dp else 120.dp
        val videoAreaHeight = if (separateDock) (maxHeight - dockHeight).coerceAtLeast(120.dp) else maxHeight
        val stageWidth = maxWidth
        val white = EmbyDesign.colors.playerControl
        val dim = EmbyDesign.colors.playerControlDim

        // Subtle legibility scrims; keep the teal gradient dominant.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(72.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(EmbyDesign.colors.scrim.copy(alpha = 0.30f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(if (separateDock) dockHeight + 24.dp else if (compact) 180.dp else 168.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, EmbyDesign.colors.scrim.copy(alpha = 0.48f))
                    )
                )
        )

        // Touch surface for tap-to-reveal and portrait gestures; sits behind controls.
        if (!state.isLocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(gestureDisplay.modifier)
                    .semantics { contentDescription = "Video surface; tap to show controls" }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Player locked; tap unlock button to restore controls" }
            )
        }

        // Video area (16:9 stage in portrait, full screen in landscape): center button
        // and temporary gesture indicators live here, clear of the control dock.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(videoAreaHeight)
        ) {
            val centerSize = (stageWidth * 0.20f).coerceIn(70.dp, 132.dp)
            val centerIcon = (centerSize * 0.46f).coerceIn(28.dp, 56.dp)
            AnimatedVisibility(
                visible = !state.isPlaying && !state.isBuffering && !state.isLocked,
                enter = fadeIn(tween(EmbyDesign.motion.fastMs)) + scaleIn(
                    initialScale = 0.92f, animationSpec = tween(EmbyDesign.motion.fastMs)
                ),
                exit = fadeOut(tween(EmbyDesign.motion.fastMs)) + scaleOut(
                    targetScale = 0.92f, animationSpec = tween(EmbyDesign.motion.fastMs)
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = -(EmbyDesign.spacing.md))
            ) {
                PlayerControlIconButton(
                    painter = painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    onClick = callbacks.onTogglePlayPause,
                    iconSize = centerIcon,
                    background = white.copy(alpha = 0.22f),
                    borderColor = white.copy(alpha = 0.70f),
                    borderWidth = 1.5.dp,
                    tint = white,
                    modifier = Modifier.size(centerSize)
                )
            }
            GeneralPlayerGestureIndicators(
                display = gestureDisplay,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Bottom playback controls + dedicated navigation row.
        AnimatedVisibility(
            visible = state.controlsVisible && !state.isLocked,
            enter = fadeIn(tween(EmbyDesign.motion.standardMs)) +
                slideInVertically(
                    initialOffsetY = { it / 5 },
                    animationSpec = tween(EmbyDesign.motion.standardMs)
                ),
            exit = fadeOut(tween(EmbyDesign.motion.fastMs)) +
                slideOutVertically(
                    targetOffsetY = { it / 5 },
                    animationSpec = tween(EmbyDesign.motion.fastMs)
                ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (separateDock) Modifier.height(dockHeight) else Modifier)
                    .padding(
                        horizontal = if (compact) 16.dp else 20.dp,
                        vertical = if (separateDock) 6.dp else (if (compact) 12.dp else 16.dp)
                    )
            ) {
                GeneralPlayerSeekBar(
                    progress = state.progress,
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    smartMarkers = if (state.smartChaptersEnabled) state.smartChapters.map { it.startMs } else emptyList(),
                    onSeekTo = callbacks.onSeekTo,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerControlIconButton(
                        painter = painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        onClick = callbacks.onTogglePlayPause,
                        modifier = Modifier.size(44.dp)
                    )
                    if (!compact) {
                        PlayerControlIconButton(
                            painter = painterResource(R.drawable.ic_skip_previous),
                            contentDescription = "Previous video",
                            enabled = state.hasPreviousVideo,
                            onClick = callbacks.onPreviousVideo,
                            modifier = Modifier.size(44.dp)
                        )
                        PlayerControlIconButton(
                            painter = painterResource(R.drawable.ic_skip_next),
                            contentDescription = "Next video",
                            enabled = state.hasNextVideo,
                            onClick = callbacks.onNextVideo,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
                    Text(
                        text = state.formattedPosition,
                        color = white,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        maxLines = 1
                    )
                    Text(
                        text = " / ",
                        color = dim,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        maxLines = 1
                    )
                    Text(
                        text = state.formattedDuration,
                        color = dim,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        maxLines = 1
                    )

                    Spacer(Modifier.weight(1f))

                    // Right group: volume + slider, settings, 4K badge, subtitles, fullscreen.
                    PlayerControlIconButton(
                        painter = painterResource(
                            if (state.isMuted || state.volume <= 0.001f) R.drawable.ic_mute else R.drawable.ic_volume
                        ),
                        contentDescription = if (state.isMuted) "Unmute" else "Mute",
                        onClick = callbacks.onToggleMute,
                        modifier = Modifier.size(40.dp)
                    )
                    if (!compact) {
                        GeneralPlayerVolumeSlider(
                            volume = if (state.isMuted) 0f else state.volume,
                            onVolumeChange = callbacks.onVolumeChange,
                            modifier = Modifier
                                .width(if (wide) 88.dp else 68.dp)
                                .height(40.dp)
                        )
                    }
                    PlayerControlIconButton(
                        painter = painterResource(R.drawable.ic_settings),
                        contentDescription = "Playback settings",
                        onClick = callbacks.onSettings,
                        modifier = Modifier.size(40.dp)
                    )
                    if (state.is4K) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(22.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, white.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                                .background(white.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "4K",
                                color = white,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    PlayerControlIconButton(
                        painter = painterResource(R.drawable.ic_subtitles),
                        contentDescription = "Subtitles and audio",
                        onClick = callbacks.onSubtitles,
                        background = if (state.subtitleEnabled) white.copy(alpha = 0.22f) else Color.Transparent,
                        modifier = Modifier.size(40.dp)
                    )
                    PlayerControlIconButton(
                        painter = painterResource(R.drawable.ic_fullscreen),
                        contentDescription = if (state.isImmersive) "Exit fullscreen" else "Enter fullscreen",
                        onClick = callbacks.onFullscreen,
                        modifier = Modifier.size(40.dp)
                    )
                }

                // Dedicated navigation row directly underneath the timestamp/control bar.
                if (state.hasNavigationActions) {
                    Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                    GeneralPlayerNavigationRow(state = state, callbacks = callbacks)
                }
            }
        }

        // Persistent Skip Intro button while playback is active, visible even after
        // the main controls auto-hide.
        AnimatedVisibility(
            visible = state.showSkipIntro && !state.isLocked && !state.isBuffering,
            enter = fadeIn(tween(EmbyDesign.motion.fastMs)),
            exit = fadeOut(tween(EmbyDesign.motion.fastMs)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = if (compact) 16.dp else 20.dp,
                    bottom = (if (separateDock) dockHeight else 164.dp) + 12.dp
                )
        ) {
            GlassSurface(
                level = GlassLevel.FAB,
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                onClick = callbacks.onSkipIntro,
                onClickLabel = state.skipIntroLabel
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = state.skipIntroLabel,
                        color = white,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Image(
                        painter = painterResource(R.drawable.ic_forward),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        colorFilter = ColorFilter.tint(white)
                    )
                }
            }
        }

        if (state.analysisStatus == "RUNNING" && state.controlsVisible && !state.isLocked) {
            Text(
                text = "Smart Chapters · analyzing audio…",
                color = dim,
                fontSize = 10.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = if (compact) 16.dp else 20.dp,
                        bottom = (if (separateDock) dockHeight else 164.dp) + 22.dp
                    )
            )
        }

        // Floating lock button in immersive mode; remains the only interactive control when locked.
        if (state.isImmersive) {
            PlayerControlIconButton(
                painter = painterResource(if (state.isLocked) R.drawable.ic_lock else R.drawable.ic_lock_open),
                contentDescription = if (state.isLocked) "Unlock player" else "Lock player",
                onClick = callbacks.onLock,
                background = white.copy(alpha = 0.16f),
                borderColor = white.copy(alpha = 0.55f),
                borderWidth = 1.dp,
                iconSize = 20.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 14.dp)
                    .size(40.dp)
            )
        }

    }
}

@Composable
private fun GeneralPlayerSeekBar(
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    smartMarkers: List<Long>,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val white = EmbyDesign.colors.playerControl
    val remaining = EmbyDesign.colors.playerTrackRemaining
    var barWidthPx by remember { mutableStateOf(1f) }
    Box(
        modifier = modifier
            .height(28.dp)
            .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1).toFloat() }
            .semantics {
                contentDescription = "Seek bar, ${GeneralPlayerGestureRules.formatTime(positionMs)} of " +
                    (if (durationMs > 0) GeneralPlayerGestureRules.formatTime(durationMs) else "unknown")
            }
            .pointerInput(durationMs) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    if (durationMs <= 0L) return@awaitEachGesture
                    fun seekAt(x: Float) {
                        val fraction = (x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekTo((fraction * durationMs).toLong())
                    }
                    down.consume()
                    seekAt(down.position.x)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        change.consume()
                        seekAt(change.position.x)
                        if (!change.pressed) break
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(EmbyDesign.spacing.xs))
                .background(remaining)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(4.dp)
                    .background(white)
            )
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val thumbOffsetPx = (barWidthPx * progress.coerceIn(0f, 1f) - with(density) { 6.dp.toPx() }).coerceAtLeast(0f)
        Box(
            modifier = Modifier
                .offset(x = with(density) { thumbOffsetPx.toDp() })
                .size(12.dp)
                .clip(CircleShape)
                .background(white)
        )
        if (durationMs > 0L) {
            for (markerMs in smartMarkers.take(SmartChaptersSettings.MAX_CHAPTERS_PER_ITEM)) {
                if (markerMs !in 0L..durationMs) continue
                val markerOffset = with(density) {
                    (barWidthPx * (markerMs.toFloat() / durationMs.toFloat()) - 6.dp.toPx())
                        .coerceAtLeast(0f).toDp()
                }
                val label = "Smart Chapter at ${GeneralPlayerGestureRules.formatTime(markerMs)}"
                Box(
                    modifier = Modifier
                        .offset(x = markerOffset)
                        .width(12.dp)
                        .height(24.dp)
                        .clickable(onClickLabel = label) { onSeekTo(markerMs) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(10.dp)
                            .background(EmbyDesign.colors.accentBright)
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneralPlayerVolumeSlider(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val white = EmbyDesign.colors.playerControl
    var widthPx by remember { mutableStateOf(1f) }
    Box(
        modifier = modifier
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1).toFloat() }
            .semantics { contentDescription = "Volume ${GeneralPlayerGestureRules.volumePercent(volume)}%" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    down.consume()
                    fun setAt(x: Float) {
                        onVolumeChange((x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                    setAt(down.position.x)
                    var dragging = true
                    while (dragging) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        change.consume()
                        setAt(change.position.x)
                        if (!change.pressed) dragging = false
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(EmbyDesign.spacing.xs))
                .background(EmbyDesign.colors.playerTrackRemaining)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(volume.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(white)
            )
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val thumbOffsetPx = (widthPx * volume.coerceIn(0f, 1f) - with(density) { 5.dp.toPx() }).coerceAtLeast(0f)
        Box(
            modifier = Modifier
                .offset(x = with(density) { thumbOffsetPx.toDp() })
                .size(10.dp)
                .clip(CircleShape)
                .background(white)
        )
    }
}

@Composable
private fun GeneralPlayerNavigationRow(
    state: GeneralPlayerUiState,
    callbacks: GeneralPlayerCallbacks,
    modifier: Modifier = Modifier
) {
    val white = EmbyDesign.colors.playerControl
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavigationButton(
            painter = painterResource(R.drawable.ic_skip_previous),
            label = "Previous video",
            enabled = state.hasPreviousVideo,
            onClick = callbacks.onPreviousVideo,
            tint = white
        )
        Spacer(Modifier.width(8.dp))
        NavigationButton(
            painter = painterResource(R.drawable.ic_chapter_prev),
            label = "Previous chapter",
            enabled = state.hasPreviousChapter,
            onClick = callbacks.onPreviousChapter,
            tint = white
        )
        Spacer(Modifier.width(8.dp))
        NavigationButton(
            painter = painterResource(R.drawable.ic_chapter_next),
            label = "Next chapter",
            enabled = state.hasNextChapter,
            onClick = callbacks.onNextChapter,
            tint = white
        )
        Spacer(Modifier.width(8.dp))
        NavigationButton(
            painter = painterResource(R.drawable.ic_skip_next),
            label = "Next video",
            enabled = state.hasNextVideo,
            onClick = callbacks.onNextVideo,
            tint = white
        )
        Spacer(Modifier.width(8.dp))
        NavigationButton(
            painter = painterResource(R.drawable.ic_chapters),
            label = "Chapters and Smart Chapters",
            enabled = true,
            onClick = callbacks.onChapterPicker,
            tint = if (state.smartChaptersEnabled && state.smartChapters.isNotEmpty()) {
                EmbyDesign.colors.accentBright
            } else white
        )
    }
}

@Composable
private fun NavigationButton(
    painter: Painter,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color,
    modifier: Modifier = Modifier
) {
    PlayerControlIconButton(
        painter = painter,
        contentDescription = label,
        enabled = enabled,
        onClick = onClick,
        tint = tint,
        iconSize = 20.dp,
        modifier = modifier.size(44.dp)
    )
}

@Composable
private fun PlayerControlIconButton(
    painter: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 22.dp,
    background: Color = Color.Transparent,
    borderColor: Color? = null,
    borderWidth: Dp = 1.dp,
    tint: Color = EmbyDesign.colors.playerControl
) {
    val alpha = if (enabled) 1f else 0.32f
    Box(
        modifier = modifier
            .clip(CircleShape)
            .alpha(alpha)
            .then(if (borderColor != null) Modifier.border(borderWidth, borderColor, CircleShape) else Modifier)
            .background(background)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                if (!enabled) disabled()
            }
            .then(
                if (enabled) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = contentDescription,
                        onClick = onClick
                    )
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            colorFilter = ColorFilter.tint(tint)
        )
    }
}

@Composable
private fun GeneralPlayerGestureIndicators(
    display: GeneralPlayerGestureDisplay,
    modifier: Modifier = Modifier
) {
    val white = EmbyDesign.colors.playerControl
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = display.brightnessPercent != null,
            enter = fadeIn(tween(EmbyDesign.motion.fastMs)),
            exit = fadeOut(tween(EmbyDesign.motion.fastMs)),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 14.dp)
        ) {
            display.brightnessPercent?.let {
                GestureIndicatorCard(
                    icon = painterResource(R.drawable.ic_brightness),
                    title = "Brightness",
                    percent = it,
                    tint = white
                )
            }
        }
        AnimatedVisibility(
            visible = display.volumePercent != null,
            enter = fadeIn(tween(EmbyDesign.motion.fastMs)),
            exit = fadeOut(tween(EmbyDesign.motion.fastMs)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp)
        ) {
            display.volumePercent?.let {
                GestureIndicatorCard(
                    icon = painterResource(R.drawable.ic_volume),
                    title = "Volume",
                    percent = it,
                    tint = white
                )
            }
        }
        AnimatedVisibility(
            visible = display.seek != null,
            enter = fadeIn(tween(EmbyDesign.motion.fastMs)),
            exit = fadeOut(tween(EmbyDesign.motion.fastMs)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            display.seek?.let { seek ->
                GlassSurface(
                    level = GlassLevel.FAB,
                    shape = RoundedCornerShape(EmbyDesign.radius.lg)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = seek.targetLabel,
                            color = white,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = seek.deltaLabel,
                            color = EmbyDesign.colors.playerControlDim,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GestureIndicatorCard(
    icon: Painter,
    title: String,
    percent: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    GlassSurface(
        modifier = modifier,
        level = GlassLevel.FAB,
        shape = RoundedCornerShape(EmbyDesign.radius.lg)
    ) {
        Column(
            modifier = Modifier
                .width(108.dp)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                colorFilter = ColorFilter.tint(tint)
            )
            Spacer(Modifier.height(4.dp))
            Text(title, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text("$percent%", color = tint, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.pill))
                    .background(EmbyDesign.colors.playerTrackRemaining)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                        .height(4.dp)
                        .background(tint)
                )
            }
        }
    }
}

/** Rounded 16:9 teal-gradient container (plus optional control dock) for desktop previews. */
@Composable
internal fun GeneralPlayerPreviewContainer(
    modifier: Modifier = Modifier,
    controlsDock: Dp = PlayerActivity.CONTROLS_DOCK_DP.dp,
    content: @Composable BoxScope.() -> Unit
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(EmbyDesign.radius.lg))
            .background(
                Brush.linearGradient(
                    colors = listOf(EmbyDesign.colors.playerGradientStart, EmbyDesign.colors.playerGradientEnd),
                    start = Offset.Zero,
                    end = Offset.Infinite
                )
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(maxWidth * 9f / 16f + controlsDock)) {
            content()
        }
    }
}

private const val GESTURE_HIDE_DELAY_MS = 900L
private const val SEEK_COMMIT_INTERVAL_MS = 120L

// ------------------------------------------------------------------ previews

private val pausedState = GeneralPlayerUiState(
    isPlaying = false,
    positionMs = 1_245_000L,
    durationMs = 7_200_000L,
    volume = 0.72f,
    is4K = true,
    hasPreviousVideo = true,
    hasNextVideo = true,
    hasPreviousChapter = true,
    hasNextChapter = true
)

@Preview(name = "General player - paused portrait", widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerPausedPortraitPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(state = pausedState, callbacks = GeneralPlayerCallbacks())
            }
        }
    }
}

@Preview(name = "General player - playing landscape", widthDp = 800, heightDp = 450, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerPlayingLandscapePreview() {
    EmbyLauncherTheme {
        GeneralPlayerPreviewContainer(controlsDock = 0.dp) {
            GeneralPlayerControls(
                state = pausedState.copy(
                    isPlaying = true,
                    isPortrait = false,
                    isImmersive = true,
                    positionMs = 3_600_000L
                ),
                callbacks = GeneralPlayerCallbacks()
            )
        }
    }
}

@Preview(name = "General player - tablet 4K", widthDp = 640, heightDp = 900, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerTabletPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(state = pausedState, callbacks = GeneralPlayerCallbacks())
            }
        }
    }
}

@Preview(name = "General player - locked immersive", widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerLockedPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(
                    state = pausedState.copy(isImmersive = true, isLocked = true, isPlaying = true),
                    callbacks = GeneralPlayerCallbacks()
                )
            }
        }
    }
}

@Preview(name = "General player - gesture indicators", widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerGestureFeedbackPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(
                    state = pausedState.copy(isPlaying = true),
                    callbacks = GeneralPlayerCallbacks(),
                    gestureDisplay = GeneralPlayerGestureDisplay(
                        brightnessPercent = 64,
                        volumePercent = 78,
                        seek = SeekGestureFeedback(targetMs = 2_100_000L, deltaMs = 30_000L, durationMs = 7_200_000L)
                    )
                )
            }
        }
    }
}

@Preview(name = "General player - skip intro", widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerSkipIntroPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(
                    state = pausedState.copy(
                        isPlaying = true,
                        showSkipIntro = true,
                        skipIntroLabel = "Skip Intro · 30s"
                    ),
                    callbacks = GeneralPlayerCallbacks()
                )
            }
        }
    }
}

@Preview(name = "General player - no chapters or 4K", widthDp = 360, heightDp = 740, showBackground = true, backgroundColor = 0xFF090C0F)
@Composable
private fun GeneralPlayerMinimalPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(EmbyDesign.colors.background),
            contentAlignment = Alignment.Center
        ) {
            GeneralPlayerPreviewContainer {
                GeneralPlayerControls(
                    state = GeneralPlayerUiState(
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = 0L,
                        volume = 0.4f
                    ),
                    callbacks = GeneralPlayerCallbacks()
                )
            }
        }
    }
}

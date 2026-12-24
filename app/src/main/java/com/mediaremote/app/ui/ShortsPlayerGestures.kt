package com.mediaremote.app.ui

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mediaremote.app.ShortsGestureFeedback
import com.mediaremote.app.ShortsGestureFeedbackKind
import com.mediaremote.app.ShortsGestureRules
import com.mediaremote.app.ShortsGestureZone
import com.mediaremote.app.ShortsLandscapeControlsPosition
import com.mediaremote.app.ShortsSettings
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Window-level brightness adjustment for the Shorts player. Uses the activity
 * window's screenBrightness override (no WRITE_SETTINGS permission) and restores
 * the user's original override/system behaviour when the player leaves
 * composition.
 */
internal class ShortsBrightnessController(private val activity: Activity?) {
    private val originalOverride: Float = try {
        activity?.window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    } catch (_: Exception) {
        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }

    private var currentFraction: Float = readInitialFraction()
    private var overrideApplied: Boolean = false

    private fun readInitialFraction(): Float {
        if (originalOverride >= 0f) return originalOverride.coerceIn(MIN_BRIGHTNESS, 1f)
        val system = try {
            val resolver = activity?.contentResolver ?: return DEFAULT_BRIGHTNESS
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS).toFloat() / 255f
        } catch (_: Exception) {
            DEFAULT_BRIGHTNESS
        }
        return system.coerceIn(MIN_BRIGHTNESS, 1f)
    }

    /** Current brightness fraction (0.01..1); shared with the general player's brightness gesture. */
    fun fraction(): Float = currentFraction

    /** Apply a relative fraction delta (positive = brighter) and return the new fraction. */
    fun adjustBy(deltaFraction: Float): Float {
        if (!deltaFraction.isFinite()) return currentFraction
        val next = (currentFraction + deltaFraction).coerceIn(MIN_BRIGHTNESS, 1f)
        currentFraction = next
        applyOverride(next)
        return next
    }

    private fun applyOverride(value: Float) {
        val window = activity?.window ?: return
        try {
            val params = window.attributes
            params.screenBrightness = value.coerceIn(MIN_BRIGHTNESS, 1f)
            window.attributes = params
            overrideApplied = true
        } catch (_: Exception) {
            // Activity/window unavailable (e.g. previews): indicator still tracks the value.
        }
    }

    fun restore() {
        if (!overrideApplied) return
        overrideApplied = false
        try {
            val window = activity?.window ?: return
            val params = window.attributes
            params.screenBrightness = originalOverride
            window.attributes = params
        } catch (_: Exception) {
        }
        currentFraction = readInitialFraction()
    }

    companion object {
        const val MIN_BRIGHTNESS = 0.01f
        const val DEFAULT_BRIGHTNESS = 0.5f
    }
}

/**
 * Media-volume gesture target backed by AudioManager's STREAM_MUSIC. Volume
 * changes are the user's real system media volume (no app-only fake volume).
 */
internal class ShortsVolumeController(context: Context) {
    private val audioManager: AudioManager? = try {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    } catch (_: Exception) {
        null
    }
    private val stream = AudioManager.STREAM_MUSIC

    fun currentFraction(): Float {
        val manager = audioManager ?: return 0f
        return try {
            val max = manager.getStreamMaxVolume(stream).coerceAtLeast(1)
            manager.getStreamVolume(stream).coerceIn(0, max).toFloat() / max.toFloat()
        } catch (_: Exception) {
            0f
        }
    }

    /** Adjust media volume by [steps] hardware-style steps and return the new fraction. */
    fun adjustBySteps(steps: Int): Float {
        val manager = audioManager ?: return 0f
        if (steps != 0) {
            val direction = if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            val count = abs(steps).coerceAtMost(MAX_STEPS_PER_EVENT)
            repeat(count) {
                try {
                    manager.adjustStreamVolume(stream, direction, 0)
                } catch (_: Exception) {
                    return currentFraction()
                }
            }
        }
        return currentFraction()
    }

    /** Sets STREAM_MUSIC to a 0..1 fraction; shared with the general player's volume slider/gesture. */
    fun setFraction(fraction: Float): Float {
        val manager = audioManager ?: return 0f
        return try {
            val max = manager.getStreamMaxVolume(stream).coerceAtLeast(1)
            val index = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
            manager.setStreamVolume(stream, index, 0)
            currentFraction()
        } catch (_: Exception) {
            currentFraction()
        }
    }

    companion object {
        private const val MAX_STEPS_PER_EVENT = 20
    }
}

private class ShortsGestureRuntime {
    var holdJob: Job? = null
    var feedbackHideJob: Job? = null
    var activePress: Any? = null
    var holdActive: Boolean = false
}

/** Gesture modifier + transient HUD state returned by [rememberShortsGestures]. */
@Stable
class ShortsGestureState internal constructor(
    val modifier: Modifier,
    private val feedbackState: MutableState<ShortsGestureFeedback?>
) {
    val feedback: ShortsGestureFeedback? get() = feedbackState.value
}

/**
 * Player gesture detector shared by the vertical and landscape Shorts feeds.
 *
 * - Left edge (25% width): vertical drag adjusts window brightness.
 * - Right edge (25% width): vertical drag adjusts media volume in step units.
 * - Centre or horizontal drag: left to the pager for normal navigation.
 * - Press-and-hold anywhere on the video: after [ShortsSettings.holdToSeekDelayMs]
 *   calls [onHoldStart] for temporary speed; release/cancel/pointer loss calls
 *   [onHoldEnd] so the previous playback speed is restored.
 * - Tap without movement/drag: calls [onTap] to toggle controls.
 *
 * Edge drags are consumed in the Initial pointer pass before the pager sees
 * them, so brightness/volume swipes cannot accidentally change Shorts; all
 * other drags stay unconsumed for the pager. Buttons consume their own down
 * events, so tapping controls does not also toggle controls or start gestures.
 */
@Composable
fun rememberShortsGestures(
    settings: ShortsSettings,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    /** When false, edge brightness/volume drags are disabled while pager
     *  swipe navigation and taps remain handled by [onTap]. */
    edgeGesturesEnabled: Boolean = true,
    /** In fullscreen, press-and-hold on the right fast-forwards and on the left rewinds. */
    fullscreen: Boolean = false,
    onHoldSide: ((Boolean) -> Unit)? = null
): ShortsGestureState {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val latestSettings = rememberUpdatedState(settings)
    val latestOnTap = rememberUpdatedState(onTap)
    val latestOnHoldStart = rememberUpdatedState(onHoldStart)
    val latestOnHoldEnd = rememberUpdatedState(onHoldEnd)
    val latestFullscreen = rememberUpdatedState(fullscreen)
    val latestOnHoldSide = rememberUpdatedState(onHoldSide)
    val brightness = remember(activity) { ShortsBrightnessController(activity) }
    val volume = remember(context.applicationContext) { ShortsVolumeController(context.applicationContext) }
    val runtime = remember { ShortsGestureRuntime() }
    val feedbackState = remember { mutableStateOf<ShortsGestureFeedback?>(null) }

    DisposableEffect(runtime, brightness) {
        onDispose {
            runtime.holdJob?.cancel()
            runtime.holdJob = null
            runtime.feedbackHideJob?.cancel()
            runtime.feedbackHideJob = null
            runtime.activePress = null
            runtime.holdActive = false
            latestOnHoldEnd.value()
            brightness.restore()
        }
    }

    val modifier = remember(runtime, brightness, volume, scope, feedbackState, edgeGesturesEnabled) {
        Modifier.pointerInput(Unit) {
            fun publish(feedback: ShortsGestureFeedback) {
                val cfg = latestSettings.value
                if (!cfg.showGestureIndicators) return
                feedbackState.value = feedback
                runtime.feedbackHideJob?.cancel()
                runtime.feedbackHideJob = scope.launch {
                    delay(FEEDBACK_LINGER_MS)
                    if (feedbackState.value == feedback) feedbackState.value = null
                }
            }

            fun endHoldAndCancel() {
                runtime.holdJob?.cancel()
                runtime.holdJob = null
                runtime.activePress = null
                runtime.holdActive = false
                latestOnHoldEnd.value()
            }

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
                val cfg = latestSettings.value
                val pointerId = down.id
                val start = down.position
                val widthPx = size.width.toFloat()
                val heightPx = size.height.toFloat()
                val startedAt = SystemClock.uptimeMillis()
                val zone = ShortsGestureRules.zoneFor(
                    x = start.x,
                    width = widthPx,
                    brightnessEnabled = edgeGesturesEnabled && cfg.brightnessGestureEnabled,
                    volumeEnabled = edgeGesturesEnabled && cfg.volumeGestureEnabled
                )
                val token = Any()
                runtime.activePress = token
                runtime.holdActive = false
                runtime.holdJob?.cancel()
                val sideHold = latestFullscreen.value && latestOnHoldSide.value != null
                val holdRightSide = start.x >= widthPx * 0.5f
                if (cfg.holdToSeek2x) {
                    runtime.holdJob = scope.launch {
                        delay(cfg.holdToSeekDelayMs.coerceAtLeast(0).toLong())
                        if (runtime.activePress === token) {
                            runtime.holdActive = true
                            if (sideHold) {
                                latestOnHoldSide.value?.invoke(holdRightSide)
                            } else {
                                latestOnHoldStart.value()
                            }
                        }
                    }
                }

                var mode = ShortsGestureZone.NONE
                var released = false
                var lastY = start.y
                var volumeAccumulatorPx = 0f
                val slop = viewConfiguration.touchSlop

                fun applyDrag(dragZone: ShortsGestureZone, screenDy: Float) {
                    when (dragZone) {
                        ShortsGestureZone.BRIGHTNESS -> {
                            val delta = ShortsGestureRules.brightnessDeltaFraction(
                                dragDy = screenDy,
                                viewportPx = heightPx,
                                sensitivity = cfg.brightnessSensitivity
                            )
                            if (delta != 0f) {
                                val fraction = brightness.adjustBy(delta)
                                publish(
                                    ShortsGestureFeedback(
                                        kind = ShortsGestureFeedbackKind.BRIGHTNESS,
                                        fraction = fraction
                                    )
                                )
                            }
                        }
                        ShortsGestureZone.VOLUME -> {
                            volumeAccumulatorPx += -screenDy
                            val threshold = ShortsGestureRules.volumeStepThresholdPx(
                                viewportPx = heightPx,
                                sensitivity = cfg.volumeSensitivity
                            )
                            val steps = (volumeAccumulatorPx / threshold).toInt()
                            if (steps != 0) {
                                volumeAccumulatorPx -= steps * threshold
                                val fraction = volume.adjustBySteps(steps)
                                publish(
                                    ShortsGestureFeedback(
                                        kind = ShortsGestureFeedbackKind.VOLUME,
                                        fraction = fraction
                                    )
                                )
                            }
                        }
                        ShortsGestureZone.NONE -> Unit
                    }
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.size > 1) {
                            // A second finger cancels any in-progress gesture safely.
                            endHoldAndCancel()
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            released = true
                            break
                        }
                        val totalDx = change.position.x - start.x
                        val totalDy = change.position.y - start.y
                        if (mode == ShortsGestureZone.NONE) {
                            if (abs(totalDx) > slop || abs(totalDy) > slop) {
                                if (zone != ShortsGestureZone.NONE &&
                                    ShortsGestureRules.isMostlyVertical(totalDx, totalDy)
                                ) {
                                    mode = zone
                                    endHoldAndCancel()
                                    change.consume()
                                    lastY = change.position.y
                                    applyDrag(mode, change.position.y - start.y)
                                } else {
                                    // Not a player gesture: let the pager handle navigation.
                                    endHoldAndCancel()
                                    break
                                }
                            }
                        } else {
                            change.consume()
                            val dy = change.position.y - lastY
                            lastY = change.position.y
                            if (dy != 0f) applyDrag(mode, dy)
                        }
                    }
                } finally {
                    val wasHolding = runtime.holdActive
                    runtime.holdJob?.cancel()
                    runtime.holdJob = null
                    runtime.activePress = null
                    runtime.holdActive = false
                    latestOnHoldEnd.value()
                    if (released && mode == ShortsGestureZone.NONE && !wasHolding) {
                        val heldLongEnough = cfg.holdToSeek2x &&
                            (SystemClock.uptimeMillis() - startedAt) >= cfg.holdToSeekDelayMs
                        if (!heldLongEnough) latestOnTap.value()
                    }
                }
            }
        }
    }

    return remember(modifier, feedbackState) { ShortsGestureState(modifier, feedbackState) }
}

/**
 * Minimal on-screen brightness/volume indicator layer. Brightness appears at
 * the centre-start, volume at the centre-end; in landscape the indicator is
 * inset away from the side holding the action column.
 */
@Composable
fun ShortsGestureIndicatorLayer(
    feedback: ShortsGestureFeedback?,
    landscape: Boolean,
    controlsPosition: ShortsLandscapeControlsPosition,
    modifier: Modifier = Modifier
) {
    val brightnessFeedback = feedback?.takeIf { it.kind == ShortsGestureFeedbackKind.BRIGHTNESS }
    val volumeFeedback = feedback?.takeIf { it.kind == ShortsGestureFeedbackKind.VOLUME }
    var lastBrightness by remember { mutableStateOf<ShortsGestureFeedback?>(null) }
    var lastVolume by remember { mutableStateOf<ShortsGestureFeedback?>(null) }
    LaunchedEffect(brightnessFeedback) {
        if (brightnessFeedback != null) lastBrightness = brightnessFeedback
    }
    LaunchedEffect(volumeFeedback) {
        if (volumeFeedback != null) lastVolume = volumeFeedback
    }

    val sideInset = if (landscape) 84.dp else 20.dp
    val safeInset = 20.dp
    val brightnessStart = if (landscape && controlsPosition == ShortsLandscapeControlsPosition.LEFT) sideInset else safeInset
    val volumeEnd = if (landscape && controlsPosition == ShortsLandscapeControlsPosition.RIGHT) sideInset else safeInset

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = brightnessFeedback != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = brightnessStart)
        ) {
            (brightnessFeedback ?: lastBrightness)?.let { value ->
                GestureFeedbackChip(
                    icon = Icons.Rounded.BrightnessMedium,
                    label = "Brightness",
                    feedback = value
                )
            }
        }
        AnimatedVisibility(
            visible = volumeFeedback != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = volumeEnd)
        ) {
            (volumeFeedback ?: lastVolume)?.let { value ->
                GestureFeedbackChip(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    label = "Volume",
                    feedback = value
                )
            }
        }
    }
}

@Composable
private fun GestureFeedbackChip(
    icon: ImageVector,
    label: String,
    feedback: ShortsGestureFeedback,
    modifier: Modifier = Modifier
) {
    GlassSurface(
        modifier = modifier,
        level = GlassLevel.FAB,
        shape = RoundedCornerShape(EmbyDesign.radius.lg)
    ) {
        Column(
            modifier = Modifier
                .width(156.dp)
                .padding(horizontal = EmbyDesign.spacing.md, vertical = EmbyDesign.spacing.sm)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accentBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(EmbyDesign.spacing.xs))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = EmbyDesign.colors.textPrimary
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${feedback.percent}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = EmbyDesign.colors.accentBright
                )
            }
            Spacer(Modifier.height(EmbyDesign.spacing.sm))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.pill))
                    .background(EmbyDesign.colors.surfaceHigh)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(feedback.fraction.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(EmbyDesign.colors.accent)
                )
            }
        }
    }
}

/** Minimal temporary-speed indicator shown while press-and-hold speed is active. */
@Composable
fun ShortsSpeedIndicator(
    fastForwarding: Boolean,
    speed: Float,
    rewinding: Boolean = false,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = fastForwarding || rewinding,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(160)),
        modifier = modifier
    ) {
        GlassSurface(
            level = GlassLevel.FAB,
            shape = RoundedCornerShape(EmbyDesign.radius.pill)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (rewinding) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accentBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = formatShortsPlaybackSpeed(speed, rewinding),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            }
        }
    }
}

internal fun formatShortsPlaybackSpeed(speed: Float, rewinding: Boolean = false): String {
    val safe = if (speed.isFinite() && speed > 1f) speed else 2f
    val value = if (safe % 1f == 0f) "${safe.toInt()}×" else String.format(Locale.US, "%.1f×", safe)
    return if (rewinding) "$value rewind" else "$value speed"
}

private const val FEEDBACK_LINGER_MS = 900L

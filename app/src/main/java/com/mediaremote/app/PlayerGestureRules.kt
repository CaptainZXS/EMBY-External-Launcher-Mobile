package com.mediaremote.app

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Axis a portrait-mode general player touch gesture has committed to after
 * passing the touch slop. Vertical gestures are zone-based (left = brightness,
 * right = volume); horizontal anywhere is relative seek.
 */
enum class GeneralPlayerGestureAxis { NONE, SEEK, VOLUME, BRIGHTNESS }

/** Pure, deterministic rules for the general video player's gestures and indicators. */
object GeneralPlayerGestureRules {
    const val MIN_SENSITIVITY = 0.5f
    const val MAX_SENSITIVITY = 2.0f
    const val DEFAULT_SENSITIVITY = 1.0f

    const val DEFAULT_SEEK_INCREMENT_MS = 10_000L
    const val MIN_SEEK_INCREMENT_MS = 5_000L
    const val MAX_SEEK_INCREMENT_MS = 60_000L

    /** Left and right vertical gesture strips, as fractions of player width. */
    const val SIDE_ZONE_FRACTION = 0.32f

    /** Fraction of viewport height needed for a full 0..100% brightness/volume sweep at 1.0 sensitivity. */
    const val FULL_SWEEP_HEIGHT_FRACTION = 0.75f

    /** Upper bound on the span covered by a full-width horizontal seek swipe (5 minutes). */
    const val MAX_FULL_WIDTH_SEEK_MS = 300_000L

    /** Minimum 4K UHD raster (3840x2160); anything smaller is not reported as 4K. */
    const val MIN_4K_WIDTH = 3840
    const val MIN_4K_HEIGHT = 2160

    fun normalizeSensitivity(value: Float): Float {
        if (!value.isFinite()) return DEFAULT_SENSITIVITY
        return value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    }

    fun normalizeSeekIncrement(valueMs: Long): Long {
        if (valueMs <= 0L) return DEFAULT_SEEK_INCREMENT_MS
        return valueMs.coerceIn(MIN_SEEK_INCREMENT_MS, MAX_SEEK_INCREMENT_MS)
    }

    /** Zone determined by the initial touch position; null when touch is outside both side zones. */
    fun zoneForStart(x: Float, width: Float): GeneralPlayerGestureAxis {
        if (width <= 0f || !x.isFinite()) return GeneralPlayerGestureAxis.NONE
        val zoneWidth = width * SIDE_ZONE_FRACTION
        return when {
            x in 0f..zoneWidth -> GeneralPlayerGestureAxis.BRIGHTNESS
            x >= width - zoneWidth && x <= width -> GeneralPlayerGestureAxis.VOLUME
            else -> GeneralPlayerGestureAxis.NONE
        }
    }

    /**
     * Locks the gesture axis once motion exceeds [touchSlopPx]. Absolute
     * horizontal motion dominates -> seek; otherwise the start zone decides
     * brightness or volume. Returns NONE for ambiguous or disabled gestures.
     */
    fun lockAxis(
        startZone: GeneralPlayerGestureAxis,
        totalDx: Float,
        totalDy: Float,
        touchSlopPx: Float,
        gesturesEnabled: Boolean,
        portrait: Boolean
    ): GeneralPlayerGestureAxis {
        if (!gesturesEnabled || !portrait) return GeneralPlayerGestureAxis.NONE
        val slop = touchSlopPx.coerceAtLeast(1f)
        if (abs(totalDx) <= slop && abs(totalDy) <= slop) return GeneralPlayerGestureAxis.NONE
        return if (abs(totalDx) > abs(totalDy)) {
            GeneralPlayerGestureAxis.SEEK
        } else {
            if (startZone == GeneralPlayerGestureAxis.BRIGHTNESS || startZone == GeneralPlayerGestureAxis.VOLUME) {
                startZone
            } else {
                GeneralPlayerGestureAxis.NONE
            }
        }
    }

    /** Signed brightness delta for a vertical drag (negative dy = swipe up = brighter). */
    fun brightnessDeltaFraction(
        dragDy: Float,
        viewportHeightPx: Float,
        sensitivity: Float
    ): Float {
        if (!dragDy.isFinite() || !viewportHeightPx.isFinite() || viewportHeightPx <= 0f) return 0f
        val sweep = viewportHeightPx * FULL_SWEEP_HEIGHT_FRACTION
        return (-dragDy / sweep) * normalizeSensitivity(sensitivity)
    }

    /** Signed volume fraction delta for a vertical drag. */
    fun volumeDeltaFraction(
        dragDy: Float,
        viewportHeightPx: Float,
        sensitivity: Float
    ): Float = brightnessDeltaFraction(dragDy, viewportHeightPx, sensitivity)

    /** Signed seek delta in milliseconds for a horizontal drag. */
    fun seekDeltaMs(
        dragDx: Float,
        viewportWidthPx: Float,
        durationMs: Long,
        sensitivity: Float,
        seekIncrementMs: Long = DEFAULT_SEEK_INCREMENT_MS
    ): Long {
        if (!dragDx.isFinite() || !viewportWidthPx.isFinite() || viewportWidthPx <= 0f) return 0L
        val safeDuration = if (durationMs > 0L) durationMs else DEFAULT_SEEK_INCREMENT_MS * 6
        val stepScale = normalizeSeekIncrement(seekIncrementMs).toFloat() / DEFAULT_SEEK_INCREMENT_MS.toFloat()
        val fullWidthSpan = minOf(safeDuration, MAX_FULL_WIDTH_SEEK_MS) *
            normalizeSensitivity(sensitivity) * stepScale
        return ((dragDx / viewportWidthPx) * fullWidthSpan).roundToLong()
    }

    /** Clamps a seek target to [0, duration] (or >= 0 for unknown live duration). */
    fun clampSeekTarget(currentMs: Long, deltaMs: Long, durationMs: Long): Long {
        val base = currentMs.coerceAtLeast(0L) + deltaMs
        return if (durationMs > 0L) base.coerceIn(0L, durationMs) else base.coerceAtLeast(0L)
    }

    /** True only when the actual video stream meets the 3840x2160 UHD threshold. */
    fun is4KVideo(width: Int?, height: Int?): Boolean {
        if (width == null || height == null) return false
        return width >= MIN_4K_WIDTH && height >= MIN_4K_HEIGHT
    }

    fun formatTime(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }

    fun formatSignedDelta(ms: Long): String {
        val sign = if (ms > 0) "+" else if (ms < 0) "-" else ""
        return "$sign${formatTime(abs(ms))}"
    }

    fun progressFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.coerceIn(0L, durationMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun volumePercent(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
}

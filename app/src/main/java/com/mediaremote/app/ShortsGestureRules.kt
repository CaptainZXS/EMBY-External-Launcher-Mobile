package com.mediaremote.app

import kotlin.math.abs
import kotlin.math.roundToInt

/** Side zone a Shorts gesture started in. The centre zone stays reserved for feed navigation and taps. */
enum class ShortsGestureZone { NONE, BRIGHTNESS, VOLUME }

/** On-screen feedback kind for an active side-swipe gesture. */
enum class ShortsGestureFeedbackKind { BRIGHTNESS, VOLUME }

/** Value shown by the minimal on-screen gesture HUD (0..1 fraction). */
data class ShortsGestureFeedback(
    val kind: ShortsGestureFeedbackKind,
    val fraction: Float
) {
    val percent: Int get() = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
}

/**
 * Pure gesture-calculation rules for the vertical and landscape Shorts feeds.
 *
 * Gesture zones are narrow edge strips (25% of the width on each side) so the
 * centre keeps the pager's swipe navigation in both orientations, including
 * the vertical feed where vertical swipes normally change Shorts. Brightness
 * and volume amounts scale with the gesture sensitivity setting, and hold
 * duration/speed live in [ShortsSettings].
 */
object ShortsGestureRules {
    const val EDGE_ZONE_FRACTION = 0.25f
    const val MIN_EDGE_FRACTION = 0.12f
    const val MAX_EDGE_FRACTION = 0.40f

    /** Steps across the full viewport height at sensitivity 1.0. */
    const val BASE_VOLUME_STEPS_PER_FULL_SWIPE = 12f

    const val MIN_SENSITIVITY = 0.5f
    const val MAX_SENSITIVITY = 2.0f
    const val DEFAULT_SENSITIVITY = 1.0f

    fun zoneFor(
        x: Float,
        width: Float,
        brightnessEnabled: Boolean,
        volumeEnabled: Boolean,
        edgeFraction: Float = EDGE_ZONE_FRACTION
    ): ShortsGestureZone {
        if (width <= 0f || x.isNaN()) return ShortsGestureZone.NONE
        val edge = width * edgeFraction.coerceIn(MIN_EDGE_FRACTION, MAX_EDGE_FRACTION)
        return when {
            brightnessEnabled && x in 0f..edge -> ShortsGestureZone.BRIGHTNESS
            volumeEnabled && x >= width - edge && x <= width -> ShortsGestureZone.VOLUME
            else -> ShortsGestureZone.NONE
        }
    }

    /** True when movement is primarily vertical, used to decide edge swipe vs horizontal paging. */
    fun isMostlyVertical(dx: Float, dy: Float): Boolean = abs(dy) > abs(dx)

    /**
     * Brightness fraction change for a vertical drag. Upward drags (negative
     * screen dy) increase brightness; a full-height swipe changes it by
     * [sensitivity] (clamped to 0.5..2.0).
     */
    fun brightnessDeltaFraction(dragDy: Float, viewportPx: Float, sensitivity: Float): Float {
        if (!dragDy.isFinite() || !viewportPx.isFinite() || viewportPx <= 0f) return 0f
        val safeSensitivity = normalizeSensitivity(sensitivity)
        return (-dragDy / viewportPx) * safeSensitivity
    }

    /**
     * Pixels of upward drag needed for one media-volume step. Higher
     * sensitivity requires less movement per step (a full-height swipe performs
     * [BASE_VOLUME_STEPS_PER_FULL_SWIPE] * sensitivity steps).
     */
    fun volumeStepThresholdPx(viewportPx: Float, sensitivity: Float): Float {
        val safeSensitivity = normalizeSensitivity(sensitivity)
        val safeViewport = if (viewportPx.isFinite() && viewportPx > 0f) viewportPx else 1f
        return (safeViewport / (BASE_VOLUME_STEPS_PER_FULL_SWIPE * safeSensitivity)).coerceAtLeast(1f)
    }

    fun normalizeSensitivity(value: Float): Float {
        if (!value.isFinite()) return DEFAULT_SENSITIVITY
        return value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    }
}

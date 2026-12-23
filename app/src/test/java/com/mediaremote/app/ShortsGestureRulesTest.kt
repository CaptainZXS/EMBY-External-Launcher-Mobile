package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsGestureRulesTest {

    @Test
    fun edgeZonesReserveLeftForBrightnessRightForVolumeAndCentreForNavigation() {
        assertEquals(
            ShortsGestureZone.BRIGHTNESS,
            ShortsGestureRules.zoneFor(10f, 1000f, brightnessEnabled = true, volumeEnabled = true)
        )
        // Exactly 25% belongs to the left brightness zone.
        assertEquals(
            ShortsGestureZone.BRIGHTNESS,
            ShortsGestureRules.zoneFor(250f, 1000f, brightnessEnabled = true, volumeEnabled = true)
        )
        assertEquals(
            ShortsGestureZone.NONE,
            ShortsGestureRules.zoneFor(500f, 1000f, brightnessEnabled = true, volumeEnabled = true)
        )
        assertEquals(
            ShortsGestureZone.VOLUME,
            ShortsGestureRules.zoneFor(750f, 1000f, brightnessEnabled = true, volumeEnabled = true)
        )
        assertEquals(
            ShortsGestureZone.VOLUME,
            ShortsGestureRules.zoneFor(999f, 1000f, brightnessEnabled = true, volumeEnabled = true)
        )
    }

    @Test
    fun disabledGesturesLeaveThoseZonesForNavigation() {
        assertEquals(
            ShortsGestureZone.NONE,
            ShortsGestureRules.zoneFor(10f, 1000f, brightnessEnabled = false, volumeEnabled = true)
        )
        assertEquals(
            ShortsGestureZone.NONE,
            ShortsGestureRules.zoneFor(990f, 1000f, brightnessEnabled = true, volumeEnabled = false)
        )
        assertEquals(
            ShortsGestureZone.NONE,
            ShortsGestureRules.zoneFor(10f, 1000f, brightnessEnabled = false, volumeEnabled = false)
        )
        assertEquals(
            ShortsGestureZone.NONE,
            ShortsGestureRules.zoneFor(100f, 0f, brightnessEnabled = true, volumeEnabled = true)
        )
    }

    @Test
    fun mostlyVerticalDistinguishesEdgeAdjustmentFromPagerNavigation() {
        assertTrue(ShortsGestureRules.isMostlyVertical(dx = 4f, dy = 40f))
        assertTrue(ShortsGestureRules.isMostlyVertical(dx = -40f, dy = -60f))
        assertFalse(ShortsGestureRules.isMostlyVertical(dx = 80f, dy = 10f))
        assertFalse(ShortsGestureRules.isMostlyVertical(dx = 50f, dy = 50f))
    }

    @Test
    fun upwardDragIncreasesBrightnessAndDownwardDragDecreasesIt() {
        val up = ShortsGestureRules.brightnessDeltaFraction(dragDy = -200f, viewportPx = 1000f, sensitivity = 1f)
        assertEquals(0.2f, up, 1e-5f)
        val down = ShortsGestureRules.brightnessDeltaFraction(dragDy = 200f, viewportPx = 1000f, sensitivity = 1f)
        assertEquals(-0.2f, down, 1e-5f)
        // Sensitivity scales the change and is clamped to 0.5..2.0.
        assertEquals(0.4f, ShortsGestureRules.brightnessDeltaFraction(-200f, 1000f, 2f), 1e-5f)
        assertEquals(0.1f, ShortsGestureRules.brightnessDeltaFraction(-200f, 1000f, 0.5f), 1e-5f)
        assertEquals(0.4f, ShortsGestureRules.brightnessDeltaFraction(-200f, 1000f, 99f), 1e-5f)
    }

    @Test
    fun invalidBrightnessInputsAreSafe() {
        assertEquals(0f, ShortsGestureRules.brightnessDeltaFraction(Float.NaN, 1000f, 1f), 0f)
        assertEquals(0f, ShortsGestureRules.brightnessDeltaFraction(-100f, 0f, 1f), 0f)
        // Invalid sensitivity falls back to the default 1.0.
        assertEquals(0.1f, ShortsGestureRules.brightnessDeltaFraction(-100f, 1000f, Float.NaN), 1e-5f)
    }

    @Test
    fun volumeThresholdScalesWithSensitivity() {
        val normal = ShortsGestureRules.volumeStepThresholdPx(1000f, 1f)
        val high = ShortsGestureRules.volumeStepThresholdPx(1000f, 2f)
        val low = ShortsGestureRules.volumeStepThresholdPx(1000f, 0.5f)
        assertTrue("higher sensitivity needs less travel per step", high < normal)
        assertTrue("lower sensitivity needs more travel per step", low > normal)
        // A full-height swipe performs BASE steps * sensitivity.
        val normalSteps = (1000f / normal).toInt()
        val highSteps = (1000f / high).toInt()
        assertEquals(12, normalSteps)
        assertEquals(24, highSteps)
        assertTrue(ShortsGestureRules.volumeStepThresholdPx(1000f, 99f) > 0f)
        assertTrue(ShortsGestureRules.volumeStepThresholdPx(0f, 1f) >= 1f)
    }

    @Test
    fun gestureFeedbackPercentClampsAndRounds() {
        assertEquals(0, ShortsGestureFeedback(ShortsGestureFeedbackKind.BRIGHTNESS, -0.2f).percent)
        assertEquals(50, ShortsGestureFeedback(ShortsGestureFeedbackKind.VOLUME, 0.5f).percent)
        assertEquals(100, ShortsGestureFeedback(ShortsGestureFeedbackKind.BRIGHTNESS, 1.4f).percent)
        assertEquals(73, ShortsGestureFeedback(ShortsGestureFeedbackKind.VOLUME, 0.731f).percent)
    }

    @Test
    fun sensitivityNormalizationRoundsToFivePercentSteps() {
        assertEquals(1f, ShortsSettings.normalizeGestureSensitivity(Float.NaN), 0f)
        assertEquals(0.5f, ShortsSettings.normalizeGestureSensitivity(0.1f), 0f)
        assertEquals(2f, ShortsSettings.normalizeGestureSensitivity(5f), 0f)
        assertEquals(1.25f, ShortsSettings.normalizeGestureSensitivity(1.234f), 1e-6f)
        assertEquals(1.5f, ShortsSettings.normalizeGestureSensitivity(1.48f), 1e-6f)
    }

    @Test
    fun holdDelayAndAutoHideRangesAreClamped() {
        assertEquals(
            ShortsSettings.MIN_HOLD_TO_SEEK_DELAY_MS,
            ShortsSettings.normalizeHoldToSeekDelayMs(0)
        )
        assertEquals(
            ShortsSettings.MAX_HOLD_TO_SEEK_DELAY_MS,
            ShortsSettings.normalizeHoldToSeekDelayMs(99_999)
        )
        assertEquals(500, ShortsSettings.normalizeHoldToSeekDelayMs(500))
        assertEquals(
            ShortsSettings.MIN_CONTROLS_AUTO_HIDE_MS,
            ShortsSettings.normalizeControlsAutoHideMs(100)
        )
        assertEquals(
            ShortsSettings.MAX_CONTROLS_AUTO_HIDE_MS,
            ShortsSettings.normalizeControlsAutoHideMs(60_000)
        )
        assertEquals(3600, ShortsSettings.normalizeControlsAutoHideMs(3600))
    }

    @Test
    fun invalidControlEnumKeysFallBackToDefaults() {
        assertEquals(
            ShortsLandscapeControlsPosition.RIGHT,
            ShortsLandscapeControlsPosition.fromKey("unknown")
        )
        assertEquals(
            ShortsLandscapeControlsPosition.LEFT,
            ShortsLandscapeControlsPosition.fromKey("LEFT")
        )
        assertEquals(ShortsControlScale.NORMAL, ShortsControlScale.fromKey("huge"))
        assertEquals(ShortsControlScale.LARGE, ShortsControlScale.fromKey("large"))
        assertEquals(ShortsControlSpacing.NORMAL, ShortsControlSpacing.fromKey(null))
        assertEquals(ShortsControlSpacing.COMPACT, ShortsControlSpacing.fromKey("compact"))
    }
}

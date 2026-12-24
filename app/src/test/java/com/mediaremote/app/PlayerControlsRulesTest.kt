package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsRulesTest {

    @Test
    fun formatTimeUsesMmSsAndH_mm_Ss() {
        assertEquals("00:00", GeneralPlayerGestureRules.formatTime(0L))
        assertEquals("01:25", GeneralPlayerGestureRules.formatTime(85_000L))
        assertEquals("59:59", GeneralPlayerGestureRules.formatTime(3_599_000L))
        assertEquals("1:00:00", GeneralPlayerGestureRules.formatTime(3_600_000L))
        assertEquals("2:05:09", GeneralPlayerGestureRules.formatTime(7_509_000L))
        assertEquals("00:00", GeneralPlayerGestureRules.formatTime(-5_000L))
    }

    @Test
    fun formatSignedDeltaShowsDirection() {
        assertEquals("+00:30", GeneralPlayerGestureRules.formatSignedDelta(30_000L))
        assertEquals("-01:05", GeneralPlayerGestureRules.formatSignedDelta(-65_000L))
        assertEquals("00:00", GeneralPlayerGestureRules.formatSignedDelta(0L))
    }

    @Test
    fun fourKRequiresActualUhdDimensions() {
        assertTrue(GeneralPlayerGestureRules.is4KVideo(3840, 2160))
        assertTrue(GeneralPlayerGestureRules.is4KVideo(4096, 2160))
        assertFalse(GeneralPlayerGestureRules.is4KVideo(2560, 1440))
        assertFalse(GeneralPlayerGestureRules.is4KVideo(1920, 1080))
        assertFalse(GeneralPlayerGestureRules.is4KVideo(3840, null))
        assertFalse(GeneralPlayerGestureRules.is4KVideo(null, 2160))
        assertFalse(GeneralPlayerGestureRules.is4KVideo(0, 0))
    }

    @Test
    fun startZonesSplitLeftBrightnessRightVolumeAndCentreSeek() {
        assertEquals(
            GeneralPlayerGestureAxis.BRIGHTNESS,
            GeneralPlayerGestureRules.zoneForStart(20f, 1000f)
        )
        assertEquals(
            GeneralPlayerGestureAxis.VOLUME,
            GeneralPlayerGestureRules.zoneForStart(980f, 1000f)
        )
        assertEquals(
            GeneralPlayerGestureAxis.NONE,
            GeneralPlayerGestureRules.zoneForStart(500f, 1000f)
        )
        assertEquals(
            GeneralPlayerGestureAxis.NONE,
            GeneralPlayerGestureRules.zoneForStart(Float.NaN, 1000f)
        )
    }

    @Test
    fun axisLocksByDominantDirectionAndRespectsDisabledOrLandscape() {
        val slop = 12f
        assertEquals(
            GeneralPlayerGestureAxis.SEEK,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.BRIGHTNESS, 40f, 10f, slop, true, true
            )
        )
        assertEquals(
            GeneralPlayerGestureAxis.BRIGHTNESS,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.BRIGHTNESS, 5f, 60f, slop, true, true
            )
        )
        assertEquals(
            GeneralPlayerGestureAxis.VOLUME,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.VOLUME, 4f, 60f, slop, true, true
            )
        )
        assertEquals(
            GeneralPlayerGestureAxis.NONE,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.VOLUME, 4f, 60f, slop, false, true
            )
        )
        assertEquals(
            GeneralPlayerGestureAxis.NONE,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.VOLUME, 4f, 60f, slop, true, false
            )
        )
        assertEquals(
            GeneralPlayerGestureAxis.NONE,
            GeneralPlayerGestureRules.lockAxis(
                GeneralPlayerGestureAxis.NONE, 4f, 60f, slop, true, true
            )
        )
    }

    @Test
    fun verticalSwipeUpIncreasesBrightnessAndVolume() {
        assertTrue(
            GeneralPlayerGestureRules.brightnessDeltaFraction(-200f, 1000f, 1f) > 0f
        )
        assertTrue(
            GeneralPlayerGestureRules.volumeDeltaFraction(200f, 1000f, 1f) < 0f
        )
        assertEquals(
            0f,
            GeneralPlayerGestureRules.brightnessDeltaFraction(0f, 1000f, 1f),
            0.0001f
        )
        assertEquals(
            0.5f,
            GeneralPlayerGestureRules.brightnessDeltaFraction(-375f, 1000f, 1f),
            0.0001f
        )
        assertTrue(
            GeneralPlayerGestureRules.brightnessDeltaFraction(-200f, 1000f, 1.6f) >
                GeneralPlayerGestureRules.brightnessDeltaFraction(-200f, 1000f, 0.8f)
        )
    }

    @Test
    fun horizontalSwipeRightSeeksForwardAndLeftBackward() {
        val forward = GeneralPlayerGestureRules.seekDeltaMs(
            dragDx = 200f, viewportWidthPx = 1000f, durationMs = 600_000L, sensitivity = 1f
        )
        val backward = GeneralPlayerGestureRules.seekDeltaMs(
            dragDx = -200f, viewportWidthPx = 1000f, durationMs = 600_000L, sensitivity = 1f
        )
        assertEquals(60_000L, forward)
        assertEquals(-60_000L, backward)
        assertEquals(
            120_000L,
            GeneralPlayerGestureRules.seekDeltaMs(
                dragDx = 200f, viewportWidthPx = 1000f, durationMs = 600_000L,
                sensitivity = 2f, seekIncrementMs = 10_000L
            )
        )
        assertEquals(
            30_000L,
            GeneralPlayerGestureRules.seekDeltaMs(
                dragDx = 200f, viewportWidthPx = 1000f, durationMs = 600_000L,
                sensitivity = 1f, seekIncrementMs = 5_000L
            )
        )
    }

    @Test
    fun seekTargetNeverExceedsDurationOrGoesNegative() {
        assertEquals(0L, GeneralPlayerGestureRules.clampSeekTarget(10_000L, -30_000L, 120_000L))
        assertEquals(120_000L, GeneralPlayerGestureRules.clampSeekTarget(100_000L, 50_000L, 120_000L))
        assertEquals(60_000L, GeneralPlayerGestureRules.clampSeekTarget(30_000L, 30_000L, 0L))
        assertEquals(0L, GeneralPlayerGestureRules.clampSeekTarget(0L, -10_000L, 0L))
    }

    @Test
    fun sensitivityAndSeekIncrementAreBounded() {
        assertEquals(0.5f, GeneralPlayerGestureRules.normalizeSensitivity(0.1f))
        assertEquals(2.0f, GeneralPlayerGestureRules.normalizeSensitivity(9f))
        assertEquals(1.0f, GeneralPlayerGestureRules.normalizeSensitivity(Float.NaN))
        assertEquals(10_000L, GeneralPlayerGestureRules.normalizeSeekIncrement(0L))
        assertEquals(5_000L, GeneralPlayerGestureRules.normalizeSeekIncrement(5_000L))
        assertEquals(60_000L, GeneralPlayerGestureRules.normalizeSeekIncrement(120_000L))
    }

    @Test
    fun progressAndVolumePercentAreClamped() {
        assertEquals(0.25f, GeneralPlayerGestureRules.progressFraction(30_000L, 120_000L), 0.0001f)
        assertEquals(0f, GeneralPlayerGestureRules.progressFraction(10_000L, 0L), 0.0001f)
        assertEquals(1f, GeneralPlayerGestureRules.progressFraction(200_000L, 120_000L), 0.0001f)
        assertEquals(72, GeneralPlayerGestureRules.volumePercent(0.72f))
        assertEquals(0, GeneralPlayerGestureRules.volumePercent(-1f))
        assertEquals(100, GeneralPlayerGestureRules.volumePercent(2f))
    }
}

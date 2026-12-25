package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipIntroRulesTest {

    @Test
    fun defaultsAreEnabledWithThirtySecondSkip() {
        assertTrue(SkipIntroRules.DEFAULT_ENABLED)
        assertEquals(30, SkipIntroRules.DEFAULT_SECONDS)
    }

    @Test
    fun secondsAreNormalizedToAllowedRange() {
        assertEquals(5, SkipIntroRules.normalizeSeconds(-10))
        assertEquals(5, SkipIntroRules.normalizeSeconds(1))
        assertEquals(90, SkipIntroRules.normalizeSeconds(90))
        assertEquals(600, SkipIntroRules.normalizeSeconds(9_999))
    }

    @Test
    fun skipTargetNeverPassesDuration() {
        assertEquals(30_000L, SkipIntroRules.skipTargetMs(0L, 30, 120_000L))
        assertEquals(75_000L, SkipIntroRules.skipTargetMs(45_000L, 30, 120_000L))
        assertEquals(120_000L, SkipIntroRules.skipTargetMs(100_000L, 60, 120_000L))
        assertEquals(35_000L, SkipIntroRules.skipTargetMs(5_000L, 30, 0L))
        assertEquals(30_000L, SkipIntroRules.skipTargetMs(-1_000L, 30, 120_000L))
    }

    @Test
    fun visibilityRequiresEnabledAndRemainingPlayback() {
        assertTrue(SkipIntroRules.shouldShow(true, 120_000L, 0L))
        assertTrue(SkipIntroRules.shouldShow(true, 120_000L, 118_000L))
        assertFalse(SkipIntroRules.shouldShow(false, 120_000L, 0L))
        assertFalse(SkipIntroRules.shouldShow(true, 0L, 0L))
        assertFalse(SkipIntroRules.shouldShow(true, 120_000L, 119_500L))
    }

    @Test
    fun autoSkipUsesConfiguredDurationOnlyAtPlaybackStart() {
        assertEquals(90_000L, SkipIntroRules.autoSkipTargetMs(true, 90, 600_000L, 0L))
        assertEquals(30_000L, SkipIntroRules.autoSkipTargetMs(true, 30, 600_000L, 500L))
        assertNull(SkipIntroRules.autoSkipTargetMs(false, 30, 600_000L, 0L))
        assertNull(SkipIntroRules.autoSkipTargetMs(true, 30, 600_000L, 5_000L))
        assertNull(SkipIntroRules.autoSkipTargetMs(true, 30, 0L, 0L))
        assertNull(SkipIntroRules.autoSkipTargetMs(true, 60, 60_000L, 0L))
        assertNull(SkipIntroRules.autoSkipTargetMs(true, 60, 60_500L, 0L))
        assertEquals(60_000L, SkipIntroRules.autoSkipTargetMs(true, 60, 70_000L, 0L))
    }

    @Test
    fun durationFormatsSecondsAndMinutes() {
        assertEquals("30s", SkipIntroRules.formatDuration(30))
        assertEquals("1m", SkipIntroRules.formatDuration(60))
        assertEquals("2m", SkipIntroRules.formatDuration(120))
        assertEquals("3m 5s", SkipIntroRules.formatDuration(185))
        assertEquals("5s", SkipIntroRules.formatDuration(1))
    }
}

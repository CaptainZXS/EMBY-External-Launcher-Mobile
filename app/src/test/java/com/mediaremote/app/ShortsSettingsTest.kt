package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsSettingsTest {

    private class FakePreferenceStore : PreferenceStore {
        val values = mutableMapOf<String, Any>()

        override fun getString(key: String, defaultValue: String?): String? =
            values[key] as? String ?: defaultValue

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    @Test
    fun defaultsMatchSensibleDetectionBehavior() {
        val settings = AppPreferences(FakePreferenceStore()).shortsSettings.value
        assertTrue(settings.autoDetect)
        assertTrue(settings.holdToSeek2x)
        assertEquals(ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS, settings.maxDurationSeconds)
        assertEquals(ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS, 180)
        assertEquals(ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD, settings.aspectRatioThreshold, 1e-9)
        assertEquals(ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD, 1.5, 1e-9)
    }

    @Test
    fun allShortsPreferencesPersistAcrossNewInstances() {
        val store = FakePreferenceStore()
        val first = AppPreferences(store)

        first.setShortsAutoDetect(false)
        first.setShortsMaxDurationSeconds(75)
        first.setShortsAspectRatioThreshold(1.8)
        first.shortsLastItemId = "short-42"
        first.setShortsHoldToSeek2x(false)
        first.setShortsHoldToSeekSpeed(3f)

        // Simulates an application restart or device reboot with the same store.
        val restored = AppPreferences(store)
        val settings = restored.shortsSettings.value
        assertFalse(settings.autoDetect)
        assertFalse(settings.holdToSeek2x)
        assertEquals(3f, settings.holdToSeekSpeed)
        assertEquals(75, settings.maxDurationSeconds)
        assertEquals(1.8, settings.aspectRatioThreshold, 1e-9)
        assertEquals("short-42", restored.shortsLastItemId)
    }

    @Test
    fun settingsStateFlowUpdatesImmediatelyAndPersistsNormalizedValues() {
        val store = FakePreferenceStore()
        val preferences = AppPreferences(store)

        preferences.setShortsMaxDurationSeconds(999_999)
        preferences.setShortsAspectRatioThreshold(0.2)

        val current = preferences.shortsSettings.value
        assertEquals(ShortsClassifier.MAX_MAX_DURATION_SECONDS, current.maxDurationSeconds)
        assertEquals(ShortsClassifier.MIN_ASPECT_RATIO_THRESHOLD, current.aspectRatioThreshold, 1e-9)
        assertTrue(current.holdToSeek2x)

        val restored = AppPreferences(store)
        assertEquals(
            ShortsClassifier.MAX_MAX_DURATION_SECONDS,
            restored.shortsSettings.value.maxDurationSeconds
        )
        assertEquals(
            ShortsClassifier.MIN_ASPECT_RATIO_THRESHOLD,
            restored.shortsSettings.value.aspectRatioThreshold,
            1e-9
        )
    }

    @Test
    fun invalidStoredShortsValuesFallBackSafely() {
        val store = FakePreferenceStore()
        store.putString("shorts_max_duration_seconds", "not-a-number")
        store.putString("shorts_aspect_ratio_threshold", "NaN")
        val preferences = AppPreferences(store)

        assertEquals(
            ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS,
            preferences.shortsSettings.value.maxDurationSeconds
        )
        assertEquals(
            ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD,
            preferences.shortsSettings.value.aspectRatioThreshold,
            1e-9
        )

        store.putString("shorts_max_duration_seconds", "1")
        store.putString("shorts_aspect_ratio_threshold", "99")
        val clamped = AppPreferences(store)
        assertEquals(ShortsClassifier.MIN_MAX_DURATION_SECONDS, clamped.shortsSettings.value.maxDurationSeconds)
        assertEquals(ShortsClassifier.MAX_ASPECT_RATIO_THRESHOLD, clamped.shortsSettings.value.aspectRatioThreshold, 1e-9)
    }

    @Test
    fun unrelatedPreferenceChangesDoNotResetShortsSettings() {
        val store = FakePreferenceStore()
        val preferences = AppPreferences(store)
        preferences.setShortsAutoDetect(false)
        preferences.setShortsMaxDurationSeconds(60)
        preferences.setShortsAspectRatioThreshold(1.7)
        preferences.setShortsHoldToSeek2x(false)
        preferences.shortsLastItemId = "item-7"

        // Home/artwork/playback settings are separate preference groups.
        preferences.setShowArtwork(false)
        preferences.setArtworkSize(ArtworkSize.SMALL)
        preferences.resetHomeLayout()
        preferences.preferTranscode = true
        preferences.gridView = false
        preferences.setLastSort("movies", "date")

        val restored = AppPreferences(store).shortsSettings.value
        assertFalse(restored.autoDetect)
        assertEquals(60, restored.maxDurationSeconds)
        assertEquals(1.7, restored.aspectRatioThreshold, 1e-9)
        assertFalse(restored.holdToSeek2x)
        assertEquals("item-7", AppPreferences(store).shortsLastItemId)
    }

    @Test
    fun holdToSeek2xDefaultsOnAndPersistsSpeedWhenChanged() {
        val store = FakePreferenceStore()
        val first = AppPreferences(store)
        assertTrue(first.shortsSettings.value.holdToSeek2x)
        assertEquals(2f, first.shortsSettings.value.holdToSeekSpeed)

        first.setShortsHoldToSeek2x(false)
        first.setShortsHoldToSeekSpeed(1.5f)
        assertFalse(first.shortsSettings.value.holdToSeek2x)
        assertEquals(1.5f, first.shortsSettings.value.holdToSeekSpeed)
        val restored = AppPreferences(store).shortsSettings.value
        assertFalse(restored.holdToSeek2x)
        assertEquals(1.5f, restored.holdToSeekSpeed)

        first.setShortsHoldToSeek2x(true)
        first.setShortsHoldToSeekSpeed(99f)
        assertTrue(AppPreferences(store).shortsSettings.value.holdToSeek2x)
        assertEquals(4f, AppPreferences(store).shortsSettings.value.holdToSeekSpeed)
        first.setShortsHoldToSeekSpeed(Float.NaN)
        assertEquals(ShortsSettings.DEFAULT_HOLD_TO_SEEK_SPEED, AppPreferences(store).shortsSettings.value.holdToSeekSpeed)
    }

    @Test
    fun shortsPlayerGestureAndAppearanceDefaultsAreSensible() {
        val settings = AppPreferences(FakePreferenceStore()).shortsSettings.value
        assertTrue(settings.brightnessGestureEnabled)
        assertTrue(settings.volumeGestureEnabled)
        assertEquals(ShortsSettings.DEFAULT_GESTURE_SENSITIVITY, settings.brightnessSensitivity, 0f)
        assertEquals(ShortsSettings.DEFAULT_GESTURE_SENSITIVITY, settings.volumeSensitivity, 0f)
        assertEquals(ShortsSettings.DEFAULT_HOLD_TO_SEEK_DELAY_MS, settings.holdToSeekDelayMs)
        assertEquals(300, settings.holdToSeekDelayMs)
        assertTrue(settings.showPlaybackControls)
        assertTrue(settings.autoHideControls)
        assertEquals(ShortsSettings.DEFAULT_CONTROLS_AUTO_HIDE_MS, settings.controlsAutoHideMs)
        assertEquals(3600, settings.controlsAutoHideMs)
        assertTrue(settings.showGestureIndicators)
        assertEquals(ShortsLandscapeControlsPosition.RIGHT, settings.landscapeControlsPosition)
        assertEquals(ShortsControlScale.NORMAL, settings.controlScale)
        assertEquals(ShortsControlSpacing.NORMAL, settings.controlSpacing)
    }

    @Test
    fun allPlayerSettingsApplyImmediatelyAndPersistAcrossRestart() {
        val store = FakePreferenceStore()
        val prefs = AppPreferences(store)

        prefs.setShortsBrightnessGestureEnabled(false)
        prefs.setShortsVolumeGestureEnabled(false)
        prefs.setShortsBrightnessSensitivity(1.5f)
        prefs.setShortsVolumeSensitivity(0.75f)
        prefs.setShortsHoldToSeekDelayMs(500)
        prefs.setShortsHoldToSeek2x(true)
        prefs.setShortsHoldToSeekSpeed(3f)
        prefs.setShortsShowPlaybackControls(false)
        prefs.setShortsAutoHideControls(false)
        prefs.setShortsControlsAutoHideMs(6000)
        prefs.setShortsShowGestureIndicators(false)
        prefs.setShortsLandscapeControlsPosition(ShortsLandscapeControlsPosition.LEFT)
        prefs.setShortsControlScale(ShortsControlScale.LARGE)
        prefs.setShortsControlSpacing(ShortsControlSpacing.RELAXED)

        val immediate = prefs.shortsSettings.value
        assertFalse(immediate.brightnessGestureEnabled)
        assertFalse(immediate.volumeGestureEnabled)
        assertEquals(1.5f, immediate.brightnessSensitivity, 1e-6f)
        assertEquals(0.75f, immediate.volumeSensitivity, 1e-6f)
        assertEquals(500, immediate.holdToSeekDelayMs)
        assertEquals(3f, immediate.holdToSeekSpeed, 0f)
        assertFalse(immediate.showPlaybackControls)
        assertFalse(immediate.autoHideControls)
        assertEquals(6000, immediate.controlsAutoHideMs)
        assertFalse(immediate.showGestureIndicators)
        assertEquals(ShortsLandscapeControlsPosition.LEFT, immediate.landscapeControlsPosition)
        assertEquals(ShortsControlScale.LARGE, immediate.controlScale)
        assertEquals(ShortsControlSpacing.RELAXED, immediate.controlSpacing)

        // New AppPreferences simulates an app restart with the same persisted store.
        val restored = AppPreferences(store).shortsSettings.value
        assertEquals(immediate, restored)
        // Compatibility: existing detection settings keep their defaults.
        assertTrue(restored.autoDetect)
        assertEquals(180, restored.maxDurationSeconds)
    }

    @Test
    fun invalidStoredPlayerValuesFallBackToSafeDefaultsAndClamp() {
        val store = FakePreferenceStore()
        store.putString("shorts_brightness_sensitivity", "NaN")
        store.putString("shorts_volume_sensitivity", "99")
        store.putString("shorts_hold_delay_ms", "not-a-number")
        store.putString("shorts_controls_auto_hide_ms", "1")
        store.putString("shorts_landscape_controls_position", "sideways")
        store.putString("shorts_control_scale", "gigantic")
        store.putString("shorts_control_spacing", "")
        val settings = AppPreferences(store).shortsSettings.value
        assertEquals(ShortsSettings.DEFAULT_GESTURE_SENSITIVITY, settings.brightnessSensitivity, 0f)
        assertEquals(ShortsSettings.MAX_GESTURE_SENSITIVITY, settings.volumeSensitivity, 0f)
        assertEquals(ShortsSettings.DEFAULT_HOLD_TO_SEEK_DELAY_MS, settings.holdToSeekDelayMs)
        assertEquals(ShortsSettings.MIN_CONTROLS_AUTO_HIDE_MS, settings.controlsAutoHideMs)
        assertEquals(ShortsLandscapeControlsPosition.RIGHT, settings.landscapeControlsPosition)
        assertEquals(ShortsControlScale.NORMAL, settings.controlScale)
        assertEquals(ShortsControlSpacing.NORMAL, settings.controlSpacing)

        store.putString("shorts_hold_delay_ms", "99999")
        store.putString("shorts_controls_auto_hide_ms", "99999")
        val clamped = AppPreferences(store).shortsSettings.value
        assertEquals(ShortsSettings.MAX_HOLD_TO_SEEK_DELAY_MS, clamped.holdToSeekDelayMs)
        assertEquals(ShortsSettings.MAX_CONTROLS_AUTO_HIDE_MS, clamped.controlsAutoHideMs)
    }

    @Test
    fun restorePlayerDefaultsResetsOnlyPlayerSettings() {
        val store = FakePreferenceStore()
        val prefs = AppPreferences(store)
        prefs.setShortsAutoDetect(false)
        prefs.setShortsMaxDurationSeconds(60)
        prefs.setShortsAspectRatioThreshold(1.7)
        prefs.setShortsBrightnessGestureEnabled(false)
        prefs.setShortsVolumeGestureEnabled(false)
        prefs.setShortsBrightnessSensitivity(2f)
        prefs.setShortsVolumeSensitivity(0.5f)
        prefs.setShortsHoldToSeekDelayMs(800)
        prefs.setShortsHoldToSeek2x(false)
        prefs.setShortsHoldToSeekSpeed(3f)
        prefs.setShortsShowPlaybackControls(false)
        prefs.setShortsAutoHideControls(false)
        prefs.setShortsControlsAutoHideMs(6000)
        prefs.setShortsShowGestureIndicators(false)
        prefs.setShortsLandscapeControlsPosition(ShortsLandscapeControlsPosition.LEFT)
        prefs.setShortsControlScale(ShortsControlScale.LARGE)
        prefs.setShortsControlSpacing(ShortsControlSpacing.RELAXED)

        prefs.restoreShortsPlayerDefaults()
        val restored = prefs.shortsSettings.value
        // Detection settings stay as the user chose.
        assertFalse(restored.autoDetect)
        assertEquals(60, restored.maxDurationSeconds)
        assertEquals(1.7, restored.aspectRatioThreshold, 1e-9)
        // Every player setting returns to its default...
        assertTrue(restored.brightnessGestureEnabled)
        assertTrue(restored.volumeGestureEnabled)
        assertEquals(1f, restored.brightnessSensitivity, 0f)
        assertEquals(1f, restored.volumeSensitivity, 0f)
        assertEquals(300, restored.holdToSeekDelayMs)
        assertTrue(restored.holdToSeek2x)
        assertEquals(2f, restored.holdToSeekSpeed, 0f)
        assertTrue(restored.showPlaybackControls)
        assertTrue(restored.autoHideControls)
        assertEquals(3600, restored.controlsAutoHideMs)
        assertTrue(restored.showGestureIndicators)
        assertEquals(ShortsLandscapeControlsPosition.RIGHT, restored.landscapeControlsPosition)
        assertEquals(ShortsControlScale.NORMAL, restored.controlScale)
        assertEquals(ShortsControlSpacing.NORMAL, restored.controlSpacing)
        // ...and remain that way after a restart (player keys were removed).
        val afterRestart = AppPreferences(store).shortsSettings.value
        assertEquals(restored, afterRestart)
    }

}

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
        assertTrue(settings.showInNavigation)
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
        first.setShortsShowInNavigation(false)
        first.setShortsMaxDurationSeconds(75)
        first.setShortsAspectRatioThreshold(1.8)
        first.shortsLastItemId = "short-42"
        first.setShortsHoldToSeek2x(false)
        first.setShortsHoldToSeekSpeed(3f)

        // Simulates an application restart or device reboot with the same store.
        val restored = AppPreferences(store)
        val settings = restored.shortsSettings.value
        assertFalse(settings.autoDetect)
        assertFalse(settings.showInNavigation)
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
        preferences.setShortsShowInNavigation(false)

        val current = preferences.shortsSettings.value
        assertEquals(ShortsClassifier.MAX_MAX_DURATION_SECONDS, current.maxDurationSeconds)
        assertEquals(ShortsClassifier.MIN_ASPECT_RATIO_THRESHOLD, current.aspectRatioThreshold, 1e-9)
        assertFalse(current.showInNavigation)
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
        preferences.setShortsShowInNavigation(false)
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
        assertFalse(restored.showInNavigation)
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
    fun navigationVisibilityCanBeToggledBackOn() {
        val store = FakePreferenceStore()
        val preferences = AppPreferences(store)
        preferences.setShortsShowInNavigation(false)
        assertFalse(AppPreferences(store).shortsSettings.value.showInNavigation)
        preferences.setShortsShowInNavigation(true)
        assertTrue(AppPreferences(store).shortsSettings.value.showInNavigation)
        assertTrue(preferences.shortsSettings.value.showInNavigation)
    }
}

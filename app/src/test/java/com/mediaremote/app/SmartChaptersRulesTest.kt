package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SmartChaptersRulesTest {

    private fun tone(seconds: Int, amplitude: Float, sampleRate: Int = 8000, freq: Float = 220f): ShortArray {
        val samples = ShortArray(seconds * sampleRate)
        for (i in samples.indices) {
            samples[i] = (sin(2.0 * Math.PI * freq * i / sampleRate) * amplitude * 32767f).toInt().toShort()
        }
        return samples
    }

    private fun withBurst(
        baseSeconds: Int,
        burstAtSeconds: Int,
        burstSeconds: Int,
        amplitude: Float,
        sampleRate: Int = 8000,
        freq: Float = 220f
    ): ShortArray {
        val total = burstAtSeconds + burstSeconds + maxOf(0, baseSeconds - burstAtSeconds)
        val samples = tone(total, amplitude, sampleRate, freq)
        val quiet = tone(burstAtSeconds, 0.02f, sampleRate, freq)
        System.arraycopy(quiet, 0, samples, 0, quiet.size)
        if (total > burstAtSeconds + burstSeconds) {
            val tail = tone(total - burstAtSeconds - burstSeconds, 0.02f, sampleRate, freq)
            System.arraycopy(tail, 0, samples, (burstAtSeconds + burstSeconds) * sampleRate, tail.size)
        }
        return samples
    }

    @Test
    fun windowingComputesRmsAndPeak() {
        val silence = SmartChaptersRules.windowsFromPcm(ShortArray(8000), 8000)
        assertEquals(10, silence.size)
        assertEquals(0f, silence.first().rms, 0.0001f)
        assertEquals(0f, silence.first().peak, 0.0001f)

        val loud = SmartChaptersRules.windowsFromPcm(
            ShortArray(8000) { 16000.toShort() }, 8000, startMs = 5_000L
        )
        assertEquals(5_000L, loud.first().timeMs)
        assertEquals(0.488f, loud.first().rms, 0.01f)
        assertEquals(0.488f, loud.first().peak, 0.01f)
    }

    @Test
    fun silenceProducesNoEvents() {
        assertTrue(SmartChaptersRules.detectEvents(SmartChaptersRules.windowsFromPcm(ShortArray(80_000), 8000)).isEmpty())
    }

    @Test
    fun suddenLoudBurstIsDetected() {
        val pcm = withBurst(baseSeconds = 12, burstAtSeconds = 12, burstSeconds = 2, amplitude = 0.85f)
        val windows = SmartChaptersRules.windowsFromPcm(pcm, 8000)
        val events = SmartChaptersRules.detectEvents(windows)
        assertTrue("Expected detected event for loud burst", events.isNotEmpty())
        val grouped = SmartChaptersRules.groupEvents(events)
        assertEquals(1, grouped.size)
        val chapters = SmartChaptersRules.buildChapters(grouped, 45_000L, 14_000L, "item-1")
        assertEquals(1, chapters.size)
        assertTrue(chapters.first().startMs in 10_000L..13_000L)
        assertTrue(chapters.first().category.isNotBlank())
        assertTrue(chapters.first().confidence > 0.25f)
    }

    @Test
    fun groupingMergesNearbyPeaksAndMinSpacingFiltersChapters() {
        val events = listOf(
            DetectedAudioEvent(10_000L, 0.9f, 0.9f, SmartChapterCategory.IMPACT, "Explosion / impact"),
            DetectedAudioEvent(11_500L, 0.7f, 0.8f, SmartChapterCategory.LOUD_PEAK, "High-intensity moment"),
            DetectedAudioEvent(50_000L, 0.8f, 0.85f, SmartChapterCategory.SHOUT, "Shouting / loud vocal"),
            DetectedAudioEvent(52_000L, 0.6f, 0.7f, SmartChapterCategory.LOUD_PEAK, "High-intensity moment"),
            DetectedAudioEvent(58_000L, 0.7f, 0.75f, SmartChapterCategory.ACTIVITY_CHANGE, "Audio activity shift")
        )
        val grouped = SmartChaptersRules.groupEvents(events)
        assertEquals(3, grouped.size)
        val chapters = SmartChaptersRules.buildChapters(grouped, 45_000L, 120_000L, "item-2")
        assertEquals(2, chapters.size)
        assertTrue(chapters[1].startMs - chapters[0].startMs >= 45_000L)
        assertEquals("item-2", chapters.first().itemId)
        assertEquals(120_000L, chapters.last().endMs)
    }

    @Test
    fun chaptersNeverStartPastDurationAndIdsAreStable() {
        val events = listOf(
            DetectedAudioEvent(119_900L, 0.9f, 0.9f, SmartChapterCategory.LOUD_PEAK, "High-intensity moment")
        )
        assertTrue(SmartChaptersRules.buildChapters(events, 15_000L, 120_000L, "item-3").isEmpty())
        val valid = SmartChaptersRules.buildChapters(
            listOf(DetectedAudioEvent(40_000L, 0.9f, 0.9f, SmartChapterCategory.SHOUT, "Shouting / loud vocal")),
            15_000L, 120_000L, "item-3"
        )
        assertEquals(1, valid.size)
        assertEquals(
            valid.first().chapterId,
            SmartChaptersRules.stableChapterId("item-3", valid.first().startMs, SmartChapterCategory.SHOUT)
        )
    }

    @Test
    fun pcmAccumulatorDownmixesStereoAndAdvancesWindowTimestamps() {
        val accumulator = AudioPcmDecoder.WindowAccumulator(windowMs = 100L, baseTimeMs = 20_000L)
        accumulator.configure(sampleRate = 8000, channels = 2)
        // 800 stereo frames = 1 second of 8kHz PCM, both channels alternate +/-16000.
        val buffer = java.nio.ByteBuffer.allocate(800 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until 800) {
            buffer.putShort(16000.toShort())
            buffer.putShort((-16000).toShort())
        }
        buffer.flip()
        accumulator.consume(buffer, buffer.remaining(), 20_000L)
        val windows = accumulator.flush()
        assertTrue(windows.isNotEmpty())
        assertEquals(20_000L, windows.first().timeMs)
        assertTrue("Downmixed alternating stereo should be near silent", windows.first().rms < 0.01f)
    }

    @Test
    fun settingsNormalizeAndTriggerRegeneration() {
        val settings = SmartChaptersSettings(sensitivity = 9f, minSpacingSeconds = 1)
        assertEquals(2.0f, SmartChaptersSettings.normalizeSensitivity(settings.sensitivity))
        assertEquals(15, SmartChaptersSettings.normalizeSpacing(settings.minSpacingSeconds))
        assertTrue(SmartChaptersRules.shouldRegenerate(null, null, settings))
        assertFalse(SmartChaptersRules.shouldRegenerate(
            SmartChaptersSettings.ANALYSIS_VERSION,
            SmartChaptersSettings.settingsHash(settings),
            settings
        ))
        assertTrue(SmartChaptersRules.shouldRegenerate(
            SmartChaptersSettings.ANALYSIS_VERSION - 1,
            SmartChaptersSettings.settingsHash(settings),
            settings
        ))
    }
}

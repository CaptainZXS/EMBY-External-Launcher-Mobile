package com.mediaremote.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Persisted Smart Chapters settings shared by the engine and Settings UI. */
data class SmartChaptersSettings(
    val enabled: Boolean = true,
    val autoAnalyze: Boolean = true,
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    val minSpacingSeconds: Int = DEFAULT_MIN_SPACING_SECONDS
) {
    companion object {
        const val DEFAULT_ENABLED = true
        // Off by default so background audio decoding never competes with
        // ExoPlayer during library playback; users can enable it in Settings.
        const val DEFAULT_AUTO_ANALYZE = false
        const val DEFAULT_SENSITIVITY = 1.0f
        const val MIN_SENSITIVITY = 0.5f
        const val MAX_SENSITIVITY = 2.0f
        const val DEFAULT_MIN_SPACING_SECONDS = 45
        const val MIN_SPACING_SECONDS = 15
        const val MAX_SPACING_SECONDS = 180
        val SPACING_PRESETS = listOf(15, 30, 45, 60, 90, 120, 180)
        const val ANALYSIS_VERSION = 1
        const val MAX_CHAPTERS_PER_ITEM = 40

        fun normalizeSensitivity(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_SENSITIVITY
            return value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        }

        fun normalizeSpacing(value: Int): Int = value.coerceIn(MIN_SPACING_SECONDS, MAX_SPACING_SECONDS)

        fun settingsHash(settings: SmartChaptersSettings): String =
            "$ANALYSIS_VERSION|${normalizeSensitivity(settings.sensitivity)}|${normalizeSpacing(settings.minSpacingSeconds)}"
    }
}

/** RMS/peak feature window computed from decoded mono PCM audio. */
data class AudioWindow(val timeMs: Long, val rms: Float, val peak: Float)

enum class SmartChapterCategory(val key: String, val label: String) {
    IMPACT("impact", "Explosion / impact"),
    SHOUT("shout", "Shouting / loud vocal"),
    MUSIC_CHANGE("music_change", "Dramatic music change"),
    LOUD_PEAK("loud_peak", "High-intensity moment"),
    ACTIVITY_CHANGE("activity_change", "Audio activity shift");

    companion object {
        fun fromKey(key: String?): SmartChapterCategory =
            values().firstOrNull { it.key.equals(key, ignoreCase = true) } ?: LOUD_PEAK
    }
}

data class DetectedAudioEvent(
    val timeMs: Long,
    val score: Float,
    val confidence: Float,
    val category: SmartChapterCategory,
    val title: String
)

/** Application-owned Smart Chapter, independent of Emby-provided chapter metadata. */
data class SmartChapter(
    val chapterId: String,
    val accountKey: String,
    val itemId: String,
    val startMs: Long,
    val endMs: Long? = null,
    val title: String,
    val category: String = SmartChapterCategory.LOUD_PEAK.key,
    val confidence: Float = 0f,
    val source: String = "auto",
    val userEdited: Boolean = false,
    val analysisVersion: Int = SmartChaptersSettings.ANALYSIS_VERSION,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    val isManual: Boolean get() = source == "manual"
    val categoryLabel: String get() = SmartChapterCategory.fromKey(category).label
}

/** Pure, deterministic PCM + audio-event analysis rules. */
object SmartChaptersRules {
    const val WINDOW_MS = 100L
    const val GROUPING_WINDOW_MS = 4_000L
    const val LEAD_IN_MS = 750L
    const val MAX_ANALYSIS_DURATION_MS = 15L * 60L * 1_000L
    const val EVENT_THRESHOLD = 0.42f

    /** Convert normalized 16-bit mono PCM samples into fixed-size RMS/peak windows. */
    fun windowsFromPcm(
        samples: ShortArray,
        sampleRate: Int,
        windowMs: Long = WINDOW_MS,
        startMs: Long = 0L
    ): List<AudioWindow> {
        val rate = sampleRate.coerceAtLeast(1)
        val samplesPerWindow = max(1, (rate.toDouble() * windowMs / 1_000.0).roundToInt())
        val out = mutableListOf<AudioWindow>()
        var index = 0
        var windowIndex = 0
        while (index < samples.size) {
            val end = minOf(index + samplesPerWindow, samples.size)
            var sumSquares = 0.0
            var peak = 0f
            for (i in index until end) {
                val normalized = (samples[i].toInt().coerceIn(-32768, 32767)) / 32768f
                sumSquares += normalized.toDouble() * normalized.toDouble()
                val abs = abs(normalized)
                if (abs > peak) peak = abs
            }
            val count = max(1, end - index)
            val rms = sqrt(sumSquares / count).toFloat().coerceIn(0f, 1f)
            out.add(AudioWindow(startMs + windowIndex * windowMs, rms, peak))
            index = end
            windowIndex++
        }
        return out
    }

    /**
     * Detect significant audio events using an adaptive noise floor, rolling
     * energy baseline, attack slope, crest factor and sustained loudness.
     * Nearby/insignificant peaks are grouped later by [groupEvents].
     */
    fun detectEvents(
        windows: List<AudioWindow>,
        sensitivity: Float = SmartChaptersSettings.DEFAULT_SENSITIVITY
    ): List<DetectedAudioEvent> {
        if (windows.size < 8) return emptyList()
        val sens = SmartChaptersSettings.normalizeSensitivity(sensitivity)
        val threshold = EVENT_THRESHOLD / sens
        val sortedRms = windows.map { it.rms }.sorted()
        val noiseFloor = sortedRms[sortedRms.size / 4]
        val sortedPeaks = windows.map { it.peak }.sorted()
        val peakFloor = sortedPeaks[sortedPeaks.size / 4]
        val baselineSpan = 30 // 3 seconds at 100ms windows
        val events = mutableListOf<DetectedAudioEvent>()

        for (i in 4 until windows.size - 3) {
            val current = windows[i]
            val baselineStart = max(0, i - baselineSpan)
            var baselineSum = 0f
            for (j in baselineStart until i) baselineSum += windows[j].rms
            val baseline = baselineSum / max(1, i - baselineStart)
            val prevRms = windows[i - 1].rms
            val attack = max(0f, current.rms - prevRms)
            val crest = current.peak / max(0.015f, current.rms)
            val peakExcess = max(0f, current.peak - peakFloor)
            val energyExcess = max(0f, current.rms - baseline)

            // Sustained loud window (shouting, intense dialogue, action).
            var sustained = 0f
            for (k in 0..3) {
                sustained = max(sustained, windows[i + k].rms)
            }
            var preAvg = 0f
            var postAvg = 0f
            for (k in 1..5) {
                preAvg += windows[max(0, i - k)].rms
                postAvg += windows[minOf(windows.size - 1, i + k)].rms
            }
            preAvg /= 5f
            postAvg /= 5f
            val shift = max(0f, postAvg - preAvg)

            val impactScore = (attack * 2.6f + peakExcess * 0.9f + max(0f, crest - 2f) * 0.18f)
                .coerceIn(0f, 1.5f)
            val shoutScore = (sustained * 1.4f + energyExcess * 1.2f)
                .takeIf { sustained > 0.24f && peakExcess > 0.12f } ?: 0f
            val musicScore = (shift * 2.8f + energyExcess * 0.8f)
                .takeIf { shift > 0.09f && postAvg > 0.16f } ?: 0f
            val peakScore = (current.rms * 1.3f + energyExcess * 0.9f - noiseFloor * 0.5f)
                .takeIf { current.rms > noiseFloor + 0.10f } ?: 0f
            val activityScore = (abs(shift) * 1.6f + attack * 1.4f - 0.12f)
                .takeIf { abs(shift) > 0.11f || attack > 0.16f } ?: 0f

            val best = maxOf(impactScore, shoutScore, musicScore, peakScore, activityScore)
            if (best < threshold) continue
            val category = when (best) {
                impactScore -> SmartChapterCategory.IMPACT
                shoutScore -> SmartChapterCategory.SHOUT
                musicScore -> SmartChapterCategory.MUSIC_CHANGE
                peakScore -> SmartChapterCategory.LOUD_PEAK
                else -> SmartChapterCategory.ACTIVITY_CHANGE
            }
            val confidence = ((best - threshold) / (1.2f - threshold)).coerceIn(0.25f, 0.99f)
            events.add(
                DetectedAudioEvent(
                    timeMs = current.timeMs,
                    score = best,
                    confidence = confidence,
                    category = category,
                    title = category.label
                )
            )
        }
        return events
    }

    /** Keep the strongest event in each cluster so one explosion is not many chapters. */
    fun groupEvents(
        events: List<DetectedAudioEvent>,
        groupingWindowMs: Long = GROUPING_WINDOW_MS
    ): List<DetectedAudioEvent> {
        if (events.isEmpty()) return emptyList()
        val sorted = events.sortedBy { it.timeMs }
        val grouped = mutableListOf<DetectedAudioEvent>()
        var cluster = mutableListOf(sorted.first())
        for (event in sorted.drop(1)) {
            if (event.timeMs - cluster.first().timeMs <= groupingWindowMs) {
                cluster.add(event)
            } else {
                grouped.add(cluster.maxByOrNull { it.score } ?: cluster.first())
                cluster = mutableListOf(event)
            }
        }
        grouped.add(cluster.maxByOrNull { it.score } ?: cluster.first())
        return grouped
    }

    /** Turn grouped events into spaced, timeline-accurate chapter start points. */
    fun buildChapters(
        events: List<DetectedAudioEvent>,
        minSpacingMs: Long,
        durationMs: Long,
        itemId: String,
        leadInMs: Long = LEAD_IN_MS,
        maxChapters: Int = SmartChaptersSettings.MAX_CHAPTERS_PER_ITEM
    ): List<SmartChapter> {
        val safeDuration = durationMs.coerceAtLeast(0L)
        val spacing = minSpacingMs.coerceAtLeast(SmartChaptersSettings.MIN_SPACING_SECONDS * 1_000L)
        val sorted = groupEvents(events).sortedBy { it.timeMs }
        val out = mutableListOf<SmartChapter>()
        var lastStart = -spacing
        for (event in sorted) {
            if (out.size >= maxChapters) break
            val candidate = (event.timeMs - leadInMs).coerceAtLeast(0L)
            if (safeDuration > 0L && candidate >= safeDuration - 1_000L) continue
            if (candidate - lastStart < spacing) continue
            val chapterId = stableChapterId(itemId, candidate, event.category)
            out.add(
                SmartChapter(
                    chapterId = chapterId,
                    accountKey = "",
                    itemId = itemId,
                    startMs = candidate,
                    endMs = null,
                    title = event.title,
                    category = event.category.key,
                    confidence = event.confidence,
                    source = "auto",
                    analysisVersion = SmartChaptersSettings.ANALYSIS_VERSION
                )
            )
            lastStart = candidate
        }
        for (i in out.indices) {
            val next = out.getOrNull(i + 1)?.startMs
            out[i] = out[i].copy(endMs = next ?: (if (safeDuration > 0L) safeDuration else null))
        }
        return out
    }

    /** Deterministic chapter ID so regeneration updates rather than duplicates chapters. */
    fun stableChapterId(itemId: String, startMs: Long, category: SmartChapterCategory): String =
        "sc-${itemId.hashCode().toUInt().toString(16)}-${startMs}-${category.key}"

    fun shouldRegenerate(
        previousVersion: Int?,
        previousHash: String?,
        settings: SmartChaptersSettings
    ): Boolean = previousVersion != SmartChaptersSettings.ANALYSIS_VERSION ||
        previousHash != SmartChaptersSettings.settingsHash(settings)
}

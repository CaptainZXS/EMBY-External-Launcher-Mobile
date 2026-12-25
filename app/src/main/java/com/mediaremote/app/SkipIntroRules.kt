package com.mediaremote.app

/** Pure rules shared by the normal player, vertical Shorts and horizontal Shorts. */
object SkipIntroRules {
    const val DEFAULT_ENABLED = true
    const val DEFAULT_SECONDS = 30
    const val MIN_SECONDS = 5
    const val MAX_SECONDS = 600

    val DURATION_PRESETS_SECONDS = listOf(15, 30, 60, 90, 120, 180, 300)

    fun normalizeSeconds(value: Int): Int = value.coerceIn(MIN_SECONDS, MAX_SECONDS)

    /** Target position after skipping, never beyond the known media duration. */
    fun skipTargetMs(positionMs: Long, skipSeconds: Int, durationMs: Long): Long {
        val safePosition = positionMs.coerceAtLeast(0L)
        val delta = normalizeSeconds(skipSeconds).toLong() * 1_000L
        val target = safePosition + delta
        return if (durationMs > 0L) target.coerceAtMost(durationMs) else target
    }

    /**
     * Direct, automatic skip target applied from the already-configured Settings
     * value when playback starts from the beginning. Returns null when disabled,
     * resuming mid-stream, duration is unknown, or the jump would reach the end.
     */
    fun autoSkipTargetMs(
        enabled: Boolean,
        skipSeconds: Int,
        durationMs: Long,
        startPositionMs: Long
    ): Long? {
        if (!enabled || durationMs <= 1_000L || startPositionMs.coerceAtLeast(0L) > 1_000L) return null
        val target = skipTargetMs(0L, skipSeconds, durationMs)
        return if (target >= durationMs - 1_000L) null else target
    }

    /** True while Skip Intro should remain visible during active playback. */
    fun shouldShow(enabled: Boolean, durationMs: Long, positionMs: Long): Boolean {
        if (!enabled || durationMs <= 1_000L) return false
        return positionMs.coerceAtLeast(0L) < durationMs - 1_000L
    }

    fun formatDuration(seconds: Int): String {
        val safe = normalizeSeconds(seconds)
        return if (safe < 60) "${safe}s"
        else {
            val minutes = safe / 60
            val remainder = safe % 60
            if (remainder == 0) "${minutes}m" else "${minutes}m ${remainder}s"
        }
    }
}

package com.mediaremote.app

import org.json.JSONObject

/** Playback reporting event types accepted by the Emby Sessions endpoints. */
enum class PlaybackReportEvent(val endpoint: String) {
    START("/Sessions/Playing"),
    PROGRESS("/Sessions/Playing/Progress"),
    STOP("/Sessions/Playing/Stopped")
}

/**
 * One Emby playback-session report. The payload mirrors the documented web
 * client fields (`PlaybackStartInfo`, `PlaybackProgressInfo`, `PlaybackStopInfo`)
 * including `PlaySessionId` returned by PlaybackInfo, PlayMethod and track
 * indices so server progress/resume stays consistent with the native player.
 */
data class PlaybackReport(
    val event: PlaybackReportEvent,
    val itemId: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val positionMs: Long,
    val playMethod: String = PlaybackResolver.METHOD_DIRECT_PLAY,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val paused: Boolean = false,
    val muted: Boolean = false,
    val volumeLevel: Int = 100,
    val eventName: String = ""
) {
    fun toJson(): JSONObject {
        val positionTicks = positionMs.coerceAtLeast(0L) * 10_000L
        val payload = JSONObject()
            .put("ItemId", itemId)
            .put("MediaSourceId", mediaSourceId)
            .put("PositionTicks", positionTicks)
        if (playSessionId.isNotBlank()) payload.put("PlaySessionId", playSessionId)
        return when (event) {
            PlaybackReportEvent.START -> payload
                .put("PlayMethod", playMethod)
                .put("CanSeek", true)
                .put("IsPaused", paused)
                .put("IsMuted", muted)
                .put("VolumeLevel", volumeLevel.coerceIn(0, 100))
                .apply {
                    audioStreamIndex?.let { put("AudioStreamIndex", it) }
                    subtitleStreamIndex?.let { put("SubtitleStreamIndex", it) }
                }
            PlaybackReportEvent.PROGRESS -> payload
                .put("EventName", eventName.ifBlank { "TimeUpdate" })
                .put("PlayMethod", playMethod)
                .put("CanSeek", true)
                .put("IsPaused", paused)
                .put("IsMuted", muted)
                .put("VolumeLevel", volumeLevel.coerceIn(0, 100))
                .apply {
                    audioStreamIndex?.let { put("AudioStreamIndex", it) }
                    subtitleStreamIndex?.let { put("SubtitleStreamIndex", it) }
                }
            PlaybackReportEvent.STOP -> payload
                .put("CanSeek", true)
                .apply {
                    audioStreamIndex?.let { put("AudioStreamIndex", it) }
                    subtitleStreamIndex?.let { put("SubtitleStreamIndex", it) }
                }
        }
    }
}

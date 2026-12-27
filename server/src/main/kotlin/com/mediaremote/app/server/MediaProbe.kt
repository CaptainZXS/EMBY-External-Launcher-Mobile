package com.mediaremote.app.server

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.round

data class ProbeResult(
    var success: Boolean = false,
    var warning: String? = null,
    var title: String? = null,
    var artist: String? = null,
    var album: String? = null,
    var durationSeconds: Double? = null,
    var width: Int? = null,
    var height: Int? = null,
    var frameRate: Double? = null,
    var videoCodec: String? = null,
    var audioCodec: String? = null,
    var bitrate: Long? = null,
    var trackNumber: Int? = null,
    val audioTracks: MutableList<TrackDto> = mutableListOf(),
    val subtitleTracks: MutableList<TrackDto> = mutableListOf()
) {
    fun applyTo(item: MediaItemDto) {
        item.durationSeconds = durationSeconds
        item.width = width
        item.height = height
        item.frameRate = frameRate
        item.videoCodec = videoCodec
        item.audioCodec = audioCodec
        item.bitrate = bitrate
        item.trackNumber = trackNumber
        item.audioTracks = audioTracks.ifEmpty { null }
        item.subtitleTracks = subtitleTracks.ifEmpty { null }
        item.metadataProvider = if (success) "local" else "none"
        item.metadataUpdatedAt = if (success) ServerTime.utcNow() else null
    }
}

/** Real local technical metadata extraction via MediaMetadataRetriever + MediaExtractor. */
object MediaProbe {
    fun probe(context: Context, uri: Uri): ProbeResult {
        val result = ProbeResult()
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            result.success = true
            result.title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            result.artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            result.album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            result.durationSeconds = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.let { it / 1000.0 }
            result.bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toLongOrNull()
            result.frameRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toDoubleOrNull()?.let { round(it * 1000) / 1000.0 }
            result.trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                ?.substringBefore('/')?.toIntOrNull()
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            if (w != null && h != null && (rotation == 90 || rotation == 270)) {
                result.width = h
                result.height = w
            } else {
                result.width = w
                result.height = h
            }
        } catch (ex: Exception) {
            result.warning = "Media metadata unavailable: ${ex.message}"
        } finally {
            try { retriever?.release() } catch (_: Exception) { }
        }

        // MediaExtractor supplies precise track lists (audio/video/subtitle) and codecs.
        var extractor: MediaExtractor? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(context, uri, emptyMap())
            val count = extractor.trackCount
            for (i in 0 until count) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val codec = codecFromMime(mime)
                val lang = if (format.containsKey(MediaFormat.KEY_LANGUAGE)) format.getString(MediaFormat.KEY_LANGUAGE) else null
                val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else null
                when {
                    mime.startsWith("video/") -> {
                        if (result.videoCodec == null) result.videoCodec = codec
                        if (result.width == null && format.containsKey(MediaFormat.KEY_WIDTH))
                            result.width = format.getInteger(MediaFormat.KEY_WIDTH)
                        if (result.height == null && format.containsKey(MediaFormat.KEY_HEIGHT))
                            result.height = format.getInteger(MediaFormat.KEY_HEIGHT)
                        if (result.frameRate == null && format.containsKey(MediaFormat.KEY_FRAME_RATE))
                            result.frameRate = format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                        if (result.bitrate == null && format.containsKey(MediaFormat.KEY_BIT_RATE))
                            result.bitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                    }
                    mime.startsWith("audio/") -> {
                        result.audioCodec = result.audioCodec ?: codec
                        result.audioTracks.add(TrackDto(codec = codec, language = lang, channels = channels))
                    }
                    mime.startsWith("text/") || mime.startsWith("application/") -> {
                        result.subtitleTracks.add(TrackDto(codec = codec, language = lang))
                    }
                }
            }
        } catch (ex: Exception) {
            result.warning = (result.warning?.let { "$it; " } ?: "") + "Track enumeration unavailable: ${ex.message}"
        } finally {
            try { extractor?.release() } catch (_: Exception) { }
        }
        return result
    }

    private fun codecFromMime(mime: String): String = when (mime.lowercase()) {
        "video/avc" -> "h264"
        "video/hevc" -> "hevc"
        "video/x-vnd.on2.vp8" -> "vp8"
        "video/x-vnd.on2.vp9" -> "vp9"
        "video/mp4v-es" -> "mpeg4"
        "video/mpeg" -> "mpeg2video"
        "video/3gpp" -> "h263"
        "video/av1" -> "av1"
        "audio/mpeg" -> "mp3"
        "audio/mp4a-latm" -> "aac"
        "audio/flac" -> "flac"
        "audio/opus" -> "opus"
        "audio/vorbis" -> "vorbis"
        "audio/amr-nb", "audio/amr-wb" -> "amr"
        "application/x-subrip", "application/x-srt", "application/srt", "text/vtt" -> "srt"
        else -> mime.substringAfter('/')
    }

    fun frameAt(context: Context, uri: Uri, positionUs: Long): android.graphics.Bitmap? {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(positionUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever?.release() } catch (_: Exception) { }
        }
    }
}

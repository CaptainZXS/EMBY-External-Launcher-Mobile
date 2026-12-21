package com.mediaremote.app

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

data class ResolvedPlayback(
    val url: String,
    val mimeType: String?,
    val mediaSourceId: String,
    val playMethod: String,
    val isTranscode: Boolean
)

data class SubtitleTrack(
    val streamIndex: Int,
    val url: String,
    val mimeType: String,
    val label: String,
    val language: String?,
    val isDefault: Boolean,
    val isForced: Boolean
)

/**
 * Pure playback negotiation helpers following the Emby playback data flow:
 * POST Items/{id}/PlaybackInfo with a device profile, then choose the first
 * playable MediaSource (DirectPlay > DirectStream > Transcode; server-provided
 * URLs first). Tokens are never placed in stream or subtitle URLs — Media3
 * attaches X-Emby-Token headers to every media request.
 */
object PlaybackResolver {
    const val METHOD_DIRECT_PLAY = "DirectPlay"
    const val METHOD_DIRECT_STREAM = "DirectStream"
    const val METHOD_TRANSCODE = "Transcode"

    private val TEXT_SUBTITLE_FORMATS = mapOf(
        "srt" to ("srt" to MimeTypes.APPLICATION_SUBRIP),
        "subrip" to ("srt" to MimeTypes.APPLICATION_SUBRIP),
        "vtt" to ("vtt" to MimeTypes.TEXT_VTT),
        "webvtt" to ("vtt" to MimeTypes.TEXT_VTT),
        "ass" to ("ass" to MimeTypes.TEXT_SSA),
        "ssa" to ("ass" to MimeTypes.TEXT_SSA),
        "ttml" to ("ttml" to MimeTypes.APPLICATION_TTML)
    )

    /**
     * Choose a playable source from PlaybackInfo results. Server-provided URLs
     * win; documented fallback URLs are built only when the server omitted them.
     */
    fun resolve(
        item: EmbyItem,
        source: EmbyMediaSource,
        serverUrl: String,
        userId: String,
        deviceId: String,
        preferTranscode: Boolean = false
    ): ResolvedPlayback? {
        val sourceId = source.id.ifBlank { item.mediaSources.firstOrNull()?.id.orEmpty() }
        val container = source.container.trim().trimStart('.').ifBlank { "mp4" }
        val isAudio = item.isAudio
        val directSupported = source.supportsDirectPlay || source.supportsDirectStream
        var directUrl = source.directStreamUrl.trim()
        if (directUrl.isEmpty() && directSupported) {
            directUrl = if (isAudio) {
                buildString {
                    append("/Audio/${EmbyFormat.encode(item.id)}/universal?UserId=${EmbyFormat.encode(userId)}")
                    append("&DeviceId=${EmbyFormat.encode(deviceId)}")
                    if (sourceId.isNotBlank()) append("&MediaSourceId=${EmbyFormat.encode(sourceId)}")
                }
            } else {
                buildString {
                    append("/Videos/${EmbyFormat.encode(item.id)}/stream.$container?Static=true")
                    if (sourceId.isNotBlank()) append("&MediaSourceId=${EmbyFormat.encode(sourceId)}")
                    append("&DeviceId=${EmbyFormat.encode(deviceId)}")
                }
            }
        }
        var transcodeUrl = source.transcodingUrl.trim()
        if (transcodeUrl.isEmpty() && source.supportsTranscoding) {
            transcodeUrl = if (isAudio) {
                buildString {
                    append("/Audio/${EmbyFormat.encode(item.id)}/universal?UserId=${EmbyFormat.encode(userId)}")
                    append("&DeviceId=${EmbyFormat.encode(deviceId)}")
                    if (sourceId.isNotBlank()) append("&MediaSourceId=${EmbyFormat.encode(sourceId)}")
                    append("&AudioCodec=mp3&AudioBitrate=192000&TranscodingContainer=mp3")
                }
            } else {
                buildString {
                    append("/Videos/${EmbyFormat.encode(item.id)}/master.m3u8?MediaSourceId=${EmbyFormat.encode(sourceId)}")
                    append("&DeviceId=${EmbyFormat.encode(deviceId)}")
                    append("&VideoCodec=h264&AudioCodec=aac&VideoBitrate=6000000&AudioBitrate=128000")
                    append("&MaxAudioChannels=2&TranscodingContainer=ts&TranscodingProtocol=hls")
                }
            }
        }
        val directAvailable = directUrl.isNotBlank() && directSupported
        val transcodeAvailable = transcodeUrl.isNotBlank()
        val useDirect = !preferTranscode && directAvailable
        val useTranscode = !useDirect && transcodeAvailable
        if (!useDirect && !useTranscode) return null

        val raw = if (useDirect) directUrl else transcodeUrl
        val absolute = EmbyFormat.jointServerUrl(serverUrl, raw)
        val cleanUrl = stripTokenQueryParams(absolute)
        val playMethod = when {
            useDirect && source.supportsDirectPlay -> METHOD_DIRECT_PLAY
            useDirect -> METHOD_DIRECT_STREAM
            else -> METHOD_TRANSCODE
        }
        return ResolvedPlayback(
            url = cleanUrl,
            mimeType = mimeTypeForUrl(cleanUrl, isAudio),
            mediaSourceId = sourceId,
            playMethod = playMethod,
            isTranscode = useTranscode
        )
    }

    /** Build the external text subtitle tracks for a chosen media source. */
    fun subtitleTracks(
        item: EmbyItem,
        source: EmbyMediaSource,
        serverUrl: String
    ): List<SubtitleTrack> {
        val sourceId = source.id.ifBlank { item.mediaSources.firstOrNull()?.id.orEmpty() }
        val base = serverUrl.trimEnd('/')
        val result = mutableListOf<SubtitleTrack>()
        for (stream in source.streams) {
            if (!stream.type.equals("Subtitle", ignoreCase = true)) continue
            if (stream.index < 0) continue
            val codec = stream.codec.lowercase(Locale.US)
            val format = TEXT_SUBTITLE_FORMATS[codec] ?: continue
            val ext = format.first
            val mime = format.second
            // Bitmap-only delivery methods cannot be decoded as text side-load tracks.
            if (stream.deliveryMethod.equals("Embed", true) && stream.isText.not()) continue
            var rawUrl = stream.deliveryUrl.trim()
            if (rawUrl.isEmpty()) {
                rawUrl = "/Videos/${EmbyFormat.encode(item.id)}/${EmbyFormat.encode(sourceId)}" +
                    "/Subtitles/${stream.index}/Stream.$ext"
            }
            val absolute = stripTokenQueryParams(EmbyFormat.jointServerUrl(base, rawUrl))
            val label = stream.displayTitle.ifBlank {
                stream.language.ifBlank { "Subtitle ${stream.index + 1}" }
            }
            result.add(
                SubtitleTrack(
                    streamIndex = stream.index,
                    url = absolute,
                    mimeType = mime,
                    label = label,
                    language = stream.language.ifBlank { null },
                    isDefault = stream.isDefault,
                    isForced = stream.isForced
                )
            )
        }
        return result
    }

    /** Remove token query parameters so secrets never appear in URLs or logs. */
    fun stripTokenQueryParams(url: String): String {
        return try {
            val hashIndex = url.indexOf('#')
            val main = if (hashIndex >= 0) url.substring(0, hashIndex) else url
            val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""
            val queryIndex = main.indexOf('?')
            if (queryIndex < 0) return url
            val base = main.substring(0, queryIndex)
            val query = main.substring(queryIndex + 1)
            val parts = query.split('&')
            val kept = parts.filter { part ->
                if (part.isBlank()) return@filter false
                val name = part.substringBefore('=').lowercase(Locale.US)
                name != "api_key" && name != "x-emby-token" && name != "x-emby-authorization"
            }
            if (kept.size == parts.size) return url
            if (kept.isEmpty()) return base + fragment
            base + "?" + kept.joinToString("&") + fragment
        } catch (_: Exception) {
            url
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun mimeTypeForUrl(url: String, isAudio: Boolean): String? {
        val path = try {
            URI(url).path?.lowercase(Locale.US).orEmpty()
        } catch (_: Exception) {
            url.substringBefore('?').lowercase(Locale.US)
        }
        val extension = path.substringAfterLast('.', "")
        return when (extension) {
            "m3u8" -> MimeTypes.APPLICATION_M3U8
            "mp4", "m4v" -> if (isAudio) MimeTypes.AUDIO_MP4 else MimeTypes.VIDEO_MP4
            "m4a" -> MimeTypes.AUDIO_MP4
            "webm" -> if (isAudio) MimeTypes.AUDIO_WEBM else MimeTypes.VIDEO_WEBM
            "mkv" -> MimeTypes.VIDEO_MATROSKA
            "ts", "m2ts" -> MimeTypes.VIDEO_MP2T
            "mp3" -> MimeTypes.AUDIO_MPEG
            "aac" -> MimeTypes.AUDIO_AAC
            "flac" -> MimeTypes.AUDIO_FLAC
            "ogg", "oga" -> MimeTypes.AUDIO_OGG
            "opus" -> MimeTypes.AUDIO_OPUS
            "wav" -> MimeTypes.AUDIO_WAV
            else -> null
        }
    }

    /**
     * DeviceProfile for POST Items/{id}/PlaybackInfo. Reflects what Android
     * Media3 can decode with credible fallbacks: HLS/H.264/AAC transcoding and
     * text subtitle side-loading. It does not advertise bitmap subtitles.
     */
    fun buildPlaybackInfoBody(
        userId: String,
        maxStreamingBitrate: Int = 120_000_000,
        preferTranscode: Boolean = false
    ): JSONObject {
        val directProfiles = JSONArray()
        // Video direct-play profile: containers and codecs ExoPlayer handles.
        directProfiles.put(
            JSONObject()
                .put("Container", "mp4,m4v,mov,mkv,webm,ts,m2ts,3gp,mpg,mpeg")
                .put("Type", "Video")
                .put("VideoCodec", "h264,hevc,vp8,vp9,av1,mpeg4")
                .put("AudioCodec", "aac,mp3,ac3,eac3,flac,opus,vorbis")
        )
        // Audio direct-play profile.
        directProfiles.put(
            JSONObject()
                .put("Container", "mp3,aac,m4a,flac,ogg,oga,opus,wav,mka,webm")
                .put("Type", "Audio")
                .put("AudioCodec", "mp3,aac,flac,opus,vorbis,ac3,eac3,pcm_s16le")
        )
        val transcodeProfiles = JSONArray()
        transcodeProfiles.put(
            JSONObject()
                .put("Container", "ts")
                .put("Type", "Video")
                .put("VideoCodec", "h264")
                .put("AudioCodec", "aac")
                .put("Protocol", "hls")
                .put("Context", "Streaming")
                .put("MaxAudioChannels", "2")
                .put("MinSegments", "1")
                .put("BreakOnNonKeyFrames", true)
                .put("ManifestSubtitles", "vtt")
                .put("SegmentLength", "3")
        )
        transcodeProfiles.put(
            JSONObject()
                .put("Container", "mp3")
                .put("Type", "Audio")
                .put("AudioCodec", "mp3")
                .put("Protocol", "http")
                .put("Context", "Streaming")
                .put("MaxAudioChannels", "2")
        )
        val subtitleProfiles = JSONArray()
        for (format in listOf("srt", "subrip", "vtt", "webvtt", "ass", "ssa", "ttml")) {
            subtitleProfiles.put(JSONObject().put("Format", format).put("Method", "External"))
            subtitleProfiles.put(JSONObject().put("Format", format).put("Method", "Embed"))
        }
        return JSONObject()
            .put("UserId", userId)
            .put("MaxStreamingBitrate", maxStreamingBitrate)
            .put("EnableDirectPlay", !preferTranscode)
            .put("EnableDirectStream", !preferTranscode)
            .put("EnableTranscoding", true)
            .put("AllowVideoStreamCopy", true)
            .put("AllowAudioStreamCopy", true)
            .put("AutoOpenLiveStream", true)
            .put(
                "DeviceProfile",
                JSONObject()
                    .put("Name", "EMBY External Launcher Android")
                    .put("MaxStreamingBitrate", maxStreamingBitrate)
                    .put("DirectPlayProfiles", directProfiles)
                    .put("TranscodingProfiles", transcodeProfiles)
                    .put("SubtitleProfiles", subtitleProfiles)
                    .put("CodecProfiles", JSONArray())
                    .put("ContainerProfiles", JSONArray())
                    .put("ResponseProfiles", JSONArray())
            )
    }

    /** Pick the default audio stream index (server default, else first audio stream). */
    fun defaultAudioIndex(source: EmbyMediaSource, item: EmbyItem): Int? {
        source.defaultAudioIndex?.let { return it }
        return audioStreams(item, source).firstOrNull { it.isDefault }?.index
            ?: audioStreams(item, source).firstOrNull()?.index
    }

    /** Pick the default subtitle stream index (server default, else none). */
    fun defaultSubtitleIndex(source: EmbyMediaSource, item: EmbyItem): Int? = source.defaultSubtitleIndex

    fun audioStreams(item: EmbyItem, source: EmbyMediaSource): List<EmbyMediaStream> {
        val streams = source.streams.ifEmpty { item.mediaStreams }
        return streams.filter { it.type.equals("Audio", ignoreCase = true) }
    }

    fun subtitleStreams(item: EmbyItem, source: EmbyMediaSource): List<EmbyMediaStream> {
        val streams = source.streams.ifEmpty { item.mediaStreams }
        return streams.filter { it.type.equals("Subtitle", ignoreCase = true) }
    }
}

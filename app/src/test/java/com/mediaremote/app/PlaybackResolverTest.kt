package com.mediaremote.app

import androidx.media3.common.MimeTypes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackResolverTest {

    private fun item(
        type: String = "Movie",
        mediaType: String = "Video",
        streams: List<EmbyMediaStream> = emptyList()
    ): EmbyItem = EmbyItem.fromJson(
        JSONObject()
            .put("Id", "item-1")
            .put("Name", "Test")
            .put("Type", type)
            .put("MediaType", mediaType)
            .put("RunTimeTicks", 60_000_000_000L)
            .put("MediaStreams", JSONArray())
    )!!.copy(mediaStreams = streams)

    private fun source(
        id: String = "src-1",
        container: String = "mkv",
        directUrl: String = "",
        transcodeUrl: String = "",
        directPlay: Boolean = false,
        directStream: Boolean = false,
        transcode: Boolean = false,
        streams: List<EmbyMediaStream> = emptyList()
    ) = EmbyMediaSource(
        id = id,
        name = "",
        container = container,
        path = "",
        directStreamUrl = directUrl,
        transcodingUrl = transcodeUrl,
        supportsDirectPlay = directPlay,
        supportsDirectStream = directStream,
        supportsTranscoding = transcode,
        defaultAudioIndex = null,
        defaultSubtitleIndex = null,
        runTimeTicks = 0L,
        bitrate = null,
        streams = streams,
        chapters = emptyList()
    )

    private fun stream(
        index: Int,
        type: String,
        codec: String,
        language: String = "",
        displayTitle: String = "",
        deliveryUrl: String = "",
        isText: Boolean = true,
        isDefault: Boolean = false,
        isForced: Boolean = false,
        deliveryMethod: String = ""
    ) = EmbyMediaStream(
        index = index,
        type = type,
        codec = codec.spacedCodec(),
        language = language,
        displayTitle = displayTitle,
        title = displayTitle,
        isExternal = false,
        isDefault = isDefault,
        isForced = isForced,
        isText = isText,
        deliveryMethod = deliveryMethod,
        deliveryUrl = deliveryUrl,
        width = null,
        height = null,
        channels = null,
        bitRate = null,
        videoRange = ""
    )

    private fun String.spacedCodec(): String = this

    @Test
    fun resolvesDirectPlayFromDocumentedFallbackUrl() {
        val resolved = PlaybackResolver.resolve(
            item = item(),
            source = source(directPlay = true),
            serverUrl = "http://192.168.1.2:8096",
            userId = "user-1",
            deviceId = "device-1"
        )
        assertNotNull(resolved)
        resolved!!
        assertEquals(
            "http://192.168.1.2:8096/Videos/item-1/stream.mkv?Static=true&MediaSourceId=src-1&DeviceId=device-1",
            resolved.url
        )
        assertEquals(PlaybackResolver.METHOD_DIRECT_PLAY, resolved.playMethod)
        assertFalse(resolved.isTranscode)
        assertEquals(MimeTypes.VIDEO_MATROSKA, resolved.mimeType)
        assertEquals("src-1", resolved.mediaSourceId)
        assertFalse(resolved.url.contains("api_key"))
    }

    @Test
    fun resolvesDirectStreamWhenOnlyDirectStreamSupported() {
        val resolved = PlaybackResolver.resolve(
            item = item(),
            source = source(container = "mp4", directStream = true),
            serverUrl = "http://h:8096/",
            userId = "u",
            deviceId = "d"
        )!!
        assertEquals("http://h:8096/Videos/item-1/stream.mp4?Static=true&MediaSourceId=src-1&DeviceId=d", resolved.url)
        assertEquals(PlaybackResolver.METHOD_DIRECT_STREAM, resolved.playMethod)
        assertEquals(MimeTypes.VIDEO_MP4, resolved.mimeType)
    }

    @Test
    fun prefersTranscodeWhenRequestedAndStripsTokensFromServerUrls() {
        val source = source(
            directPlay = true,
            directStream = true,
            transcode = true,
            directUrl = "/Videos/item-1/stream.mkv?api_key=secret&Static=true",
            transcodeUrl = "/videos/item-1/master.m3u8?api_key=secret&MediaSourceId=src-1&PlaySessionId=abc"
        )
        val direct = PlaybackResolver.resolve(item(), source, "http://h:8096", "u", "d", preferTranscode = false)!!
        assertEquals("http://h:8096/Videos/item-1/stream.mkv?Static=true", direct.url)
        assertEquals(PlaybackResolver.METHOD_DIRECT_PLAY, direct.playMethod)
        assertFalse(direct.url.contains("secret"))

        val transcode = PlaybackResolver.resolve(item(), source, "http://h:8096", "u", "d", preferTranscode = true)!!
        assertEquals("http://h:8096/videos/item-1/master.m3u8?MediaSourceId=src-1&PlaySessionId=abc", transcode.url)
        assertEquals(PlaybackResolver.METHOD_TRANSCODE, transcode.playMethod)
        assertTrue(transcode.isTranscode)
        assertEquals(MimeTypes.APPLICATION_M3U8, transcode.mimeType)
        assertFalse(transcode.url.contains("secret"))
    }

    @Test
    fun fallsBackToTranscodeWhenDirectIsUnsupported() {
        val resolved = PlaybackResolver.resolve(
            item = item(),
            source = source(transcode = true, transcodeUrl = "https://cdn.example/v/master.m3u8?X-Emby-Token=leak"),
            serverUrl = "http://h:8096",
            userId = "u",
            deviceId = "d"
        )!!
        assertEquals("https://cdn.example/v/master.m3u8", resolved.url)
        assertEquals(PlaybackResolver.METHOD_TRANSCODE, resolved.playMethod)
        assertTrue(resolved.isTranscode)
        assertFalse(resolved.url.contains("leak"))
    }

    @Test
    fun returnsNullWhenNothingIsPlayable() {
        assertNull(
            PlaybackResolver.resolve(
                item = item(),
                source = source(directPlay = false, directStream = false, transcode = false),
                serverUrl = "http://h:8096",
                userId = "u",
                deviceId = "d"
            )
        )
    }

    @Test
    fun buildsAudioDirectUrlAndMimeType() {
        val audioItem = item(type = "Audio", mediaType = "Audio")
        val resolved = PlaybackResolver.resolve(
            item = audioItem,
            source = source(
                container = "mp3",
                directPlay = true,
                directUrl = "/Audio/item-1/stream.mp3?api_key=secret&Static=true"
            ),
            serverUrl = "http://h:8096",
            userId = "u",
            deviceId = "d"
        )!!
        assertEquals("http://h:8096/Audio/item-1/stream.mp3?Static=true", resolved.url)
        assertEquals(MimeTypes.AUDIO_MPEG, resolved.mimeType)

        val fallback = PlaybackResolver.resolve(
            item = audioItem,
            source = source(container = "flac", directStream = true),
            serverUrl = "http://h:8096",
            userId = "u",
            deviceId = "d"
        )!!
        assertTrue(fallback.url.startsWith("http://h:8096/Audio/item-1/universal?"))
        assertTrue(fallback.url.contains("UserId=u"))
        assertEquals(PlaybackResolver.METHOD_DIRECT_STREAM, fallback.playMethod)
    }

    @Test
    fun buildsTextSubtitleTracksAndStripsSecrets() {
        val subtitleStreams = listOf(
            stream(
                index = 2, type = "Subtitle", codec = "subrip", language = "eng",
                displayTitle = "English", isDefault = true,
                deliveryUrl = "/Videos/item-1/src-1/Subtitles/2/Stream.srt?api_key=secret"
            ),
            stream(
                index = 3, type = "Subtitle", codec = "vtt", language = "fre",
                isForced = true
            ),
            stream(index = 4, type = "Subtitle", codec = "pgs", isText = false, language = "ger"),
            stream(index = 5, type = "Audio", codec = "aac", language = "eng")
        )
        val tracks = PlaybackResolver.subtitleTracks(
            item = item(streams = subtitleStreams),
            source = source(id = "src-1", directPlay = true, streams = subtitleStreams),
            serverUrl = "http://h:8096/"
        )
        assertEquals(2, tracks.size)
        val english = tracks[0]
        assertEquals(2, english.streamIndex)
        assertEquals("http://h:8096/Videos/item-1/src-1/Subtitles/2/Stream.srt", english.url)
        assertEquals(MimeTypes.APPLICATION_SUBRIP, english.mimeType)
        assertEquals("English", english.label)
        assertEquals("eng", english.language)
        assertTrue(english.isDefault)
        assertFalse(english.url.contains("secret"))

        val french = tracks[1]
        assertEquals(3, french.streamIndex)
        assertEquals("http://h:8096/Videos/item-1/src-1/Subtitles/3/Stream.vtt", french.url)
        assertEquals(MimeTypes.TEXT_VTT, french.mimeType)
        assertEquals("fre", french.label)
        assertTrue(french.isForced)
    }

    @Test
    fun stripsTokenParametersCaseInsensitivelyAndKeepsFragment() {
        assertEquals(
            "http://h/path?MediaSourceId=1#frag",
            PlaybackResolver.stripTokenQueryParams("http://h/path?api_key=x&MediaSourceId=1&x-emby-token=y#frag")
        )
        assertEquals(
            "http://h/path",
            PlaybackResolver.stripTokenQueryParams("http://h/path?API_KEY=x")
        )
        assertEquals(
            "http://h/path",
            PlaybackResolver.stripTokenQueryParams("http://h/path")
        )
    }

    @Test
    fun recognizesMimeTypesFromUrls() {
        assertNull(PlaybackResolver.mimeTypeForUrl("http://h/unknown", isAudio = false))
        assertEquals(MimeTypes.AUDIO_MP4, PlaybackResolver.mimeTypeForUrl("http://h/a.m4a?x=1", isAudio = true))
        assertEquals(MimeTypes.AUDIO_MP4, PlaybackResolver.mimeTypeForUrl("http://h/a.mp4", isAudio = true))
        assertEquals(MimeTypes.VIDEO_MP4, PlaybackResolver.mimeTypeForUrl("http://h/v.mp4", isAudio = false))
        assertEquals(MimeTypes.VIDEO_MP2T, PlaybackResolver.mimeTypeForUrl("http://h/v.ts", isAudio = false))
        assertEquals(MimeTypes.APPLICATION_M3U8, PlaybackResolver.mimeTypeForUrl("http://h/master.m3u8?x=1", isAudio = false))
        assertEquals(MimeTypes.AUDIO_FLAC, PlaybackResolver.mimeTypeForUrl("http://h/a.flac", isAudio = true))
    }

    @Test
    fun deviceProfileReflectsTranscodePreference() {
        val directBody = PlaybackResolver.buildPlaybackInfoBody("user-1", preferTranscode = false)
        assertEquals("user-1", directBody.getString("UserId"))
        assertTrue(directBody.getBoolean("EnableDirectPlay"))
        assertTrue(directBody.getBoolean("EnableDirectStream"))
        assertTrue(directBody.getBoolean("EnableTranscoding"))
        val profile = directBody.getJSONObject("DeviceProfile")
        assertEquals("EMBY External Launcher Android", profile.getString("Name"))
        assertTrue(profile.getJSONArray("DirectPlayProfiles").length() > 0)
        assertTrue(profile.getJSONArray("TranscodingProfiles").length() > 0)
        assertTrue(profile.getJSONArray("SubtitleProfiles").length() > 0)

        val transcodeBody = PlaybackResolver.buildPlaybackInfoBody("user-1", preferTranscode = true)
        assertFalse(transcodeBody.getBoolean("EnableDirectPlay"))
        assertFalse(transcodeBody.getBoolean("EnableDirectStream"))
        assertTrue(transcodeBody.getBoolean("EnableTranscoding"))
    }
}

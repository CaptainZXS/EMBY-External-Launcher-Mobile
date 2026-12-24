package com.mediaremote.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** Source of audio for offline Smart Chapters analysis. */
sealed interface SmartAudioSource {
    data class LocalUri(val uri: Uri) : SmartAudioSource
    data class Http(val url: String, val headers: Map<String, String>) : SmartAudioSource
}

class UnsupportedAudioException(message: String) : Exception(message)

/**
 * Local audio decoder for Smart Chapters. Uses Android's [MediaExtractor] and
 * [MediaCodec] to decode only the audio track into small mono PCM windows; it
 * never writes extracted audio to disk and never modifies the original media.
 *
 * For HTTP sources, MediaExtractor performs range-based reads through the
 * system media stack (authenticated via X-Emby-Token headers), so a video is
 * not downloaded in full. Analysis is bounded by [maxDurationMs] and supports
 * checkpoint/resume via [startMs].
 */
object AudioPcmDecoder {

    data class DecodeResult(
        val windows: List<AudioWindow>,
        val durationMs: Long,
        val processedMs: Long,
        val cancelled: Boolean
    )

    /** Codecs safe to decode with a software MediaCodec while video playback is active. */
    private const val MAX_PCM_BUFFER_BYTES = 256 * 1024

    private val SUPPORTED_AUDIO_MIMES = setOf(
        "audio/aac", "audio/mp4a-latm", "audio/mpeg", "audio/mpeg3", "audio/mp3",
        "audio/ogg", "audio/vorbis", "audio/opus", "audio/raw", "audio/flac"
    )

    fun decode(
        context: Context,
        source: SmartAudioSource,
        startMs: Long = 0L,
        maxDurationMs: Long = SmartChaptersRules.MAX_ANALYSIS_DURATION_MS,
        windowMs: Long = SmartChaptersRules.WINDOW_MS,
        onProgress: ((Long) -> Unit)? = null,
        isCancelled: () -> Boolean = { false }
    ): DecodeResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            when (source) {
                is SmartAudioSource.LocalUri -> extractor.setDataSource(context, source.uri, emptyMap())
                is SmartAudioSource.Http -> extractor.setDataSource(source.url, source.headers)
            }
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/", true) == true
            } ?: throw UnsupportedAudioException("No audio track found in this media source.")
            val format = extractor.getTrackFormat(audioTrack)
            extractor.selectTrack(audioTrack)

            val sourceDurationMs = run {
                val durationUs = format.getLong(MediaFormat.KEY_DURATION)
                if (durationUs > 0L) durationUs / 1_000L else 0L
            }.coerceAtLeast(0L)
            val safeStartMs = startMs.coerceAtLeast(0L)
            val stopAtMs = if (sourceDurationMs > 0L) {
                minOf(sourceDurationMs, safeStartMs + maxDurationMs)
            } else safeStartMs + maxDurationMs
            extractor.seekTo(safeStartMs * 1_000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase(java.util.Locale.US)
            if (mime !in SUPPORTED_AUDIO_MIMES) {
                throw UnsupportedAudioException("Audio codec $mime is not analyzed on this device.")
            }
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val accumulator = WindowAccumulator(windowMs = windowMs, baseTimeMs = maxOf(safeStartMs, 0L))
            var inputEof = false
            val timeoutUs = 50_000L
            var lastProcessedMs = safeStartMs

            while (!isCancelled()) {
                if (!inputEof) {
                    val inputIndex = decoder.dequeueInputBuffer(timeoutUs)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex) ?: break
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0 || extractor.sampleTime > stopAtMs * 1_000L) {
                            inputEof = true
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            val presentationUs = extractor.sampleTime
                            decoder.queueInputBuffer(inputIndex, 0, size, presentationUs, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        accumulator.configure(decoder.outputFormat)
                    }
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputEof && accumulator.isEmpty) break
                    }
                    outputIndex >= 0 -> {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0 && bufferInfo.size <= MAX_PCM_BUFFER_BYTES) {
                            val timeMs = if (bufferInfo.presentationTimeUs >= 0L) {
                                bufferInfo.presentationTimeUs / 1_000L
                            } else {
                                accumulator.nextExpectedTimeMs()
                            }
                            if (timeMs in safeStartMs..stopAtMs) {
                                accumulator.consume(outputBuffer, bufferInfo.size, timeMs)
                                lastProcessedMs = maxOf(lastProcessedMs, timeMs)
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                if (inputEof && accumulator.isEmpty && outputIndex < 0) break
            }
            val cancelled = isCancelled()
            val windows = accumulator.flush()
            onProgress?.invoke(lastProcessedMs)
            return DecodeResult(
                windows = windows,
                durationMs = sourceDurationMs,
                processedMs = lastProcessedMs,
                cancelled = cancelled
            )
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { extractor.release() } catch (_: Exception) { }
        }
    }

    /** Accumulates interleaved little-endian PCM16 bytes into mono RMS/peak windows. */
    internal class WindowAccumulator(private val windowMs: Long, private val baseTimeMs: Long) {
        private var sampleRate = 44_100
        private var channels = 1
        private var currentTimeMs = baseTimeMs
        private var sumSquares = 0.0
        private var peak = 0f
        private var samples = 0
        val isEmpty: Boolean get() = samples == 0

        fun configure(format: MediaFormat) {
            configure(
                sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else sampleRate,
                channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else channels
            )
        }

        internal fun configure(sampleRate: Int, channels: Int) {
            this.sampleRate = sampleRate.coerceAtLeast(1)
            this.channels = channels.coerceIn(1, 8)
        }

        fun nextExpectedTimeMs(): Long = currentTimeMs

        fun consume(buffer: ByteBuffer, size: Int, presentationTimeMs: Long) {
            val bytesPerSample = 2 * channels
            val count = size / bytesPerSample
            if (count <= 0) return
            val ordered = buffer.order(ByteOrder.LITTLE_ENDIAN)
            val basePosition = buffer.position()
            for (frame in 0 until count) {
                val frameTime = presentationTimeMs + (frame * 1_000L / sampleRate)
                if (frameTime >= currentTimeMs + windowMs) {
                    emit()
                    currentTimeMs = frameTime
                }
                var mono = 0
                for (channel in 0 until channels) {
                    val offset = basePosition + frame * bytesPerSample + channel * 2
                    mono += ordered.getShort(offset).toInt().coerceIn(-32768, 32767)
                }
                val normalized = (mono / channels.toFloat()) / 32768f
                sumSquares += normalized.toDouble() * normalized.toDouble()
                val abs = abs(normalized)
                if (abs > peak) peak = abs
                samples++
            }
            buffer.position(basePosition + count * bytesPerSample)
        }

        private fun emit(): AudioWindow? {
            if (samples == 0) return null
            val rms = sqrt(sumSquares / samples).toFloat().coerceIn(0f, 1f)
            val window = AudioWindow(currentTimeMs, rms, peak)
            sumSquares = 0.0
            peak = 0f
            samples = 0
            return window
        }

        fun flush(): List<AudioWindow> {
            val out = mutableListOf<AudioWindow>()
            emit()?.let { out.add(it) }
            return out
        }
    }
}

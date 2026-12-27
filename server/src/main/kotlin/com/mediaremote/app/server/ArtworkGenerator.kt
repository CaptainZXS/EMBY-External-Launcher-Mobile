package com.mediaremote.app.server

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/** Manual artwork generation at 65% of the video timeline (60–70% window), <=50 KB JPEG. */
class ArtworkGenerator(
    private val context: Context,
    private val db: ServerDatabase,
    private val artworkDir: File
) {
    companion object {
        const val TIMELINE_FRACTION = 0.65
        const val MAX_ARTWORK_BYTES = 50 * 1024
    }

    init { artworkDir.mkdirs() }

    fun startItemJob(itemId: String, variant: String?): ArtworkJobDto {
        val item = db.getMediaItem(itemId) ?: throw ServerException(404, "NOT_FOUND", "Media item not found.")
        db.getLibrary(item.libraryId)?.let { ensureAllowed(it) }
        return startJob("item", itemId, listOf(item), variant)
    }

    fun startLibraryJob(libraryId: String, variant: String?): ArtworkJobDto {
        val library = db.getLibrary(libraryId) ?: throw ServerException(404, "NOT_FOUND", "Library not found.")
        ensureAllowed(library)
        val items = db.getMediaItems(libraryId = libraryId, limit = 5000)
        return startJob("library", libraryId, items, variant)
    }

    private fun ensureAllowed(library: LibraryDto) {
        if (!library.artworkEnabled || !library.artworkStorage.equals("server", ignoreCase = true)) {
            throw ServerException(400, "ARTWORK_DISABLED",
                "Artwork generation or server artwork storage is disabled for this library.")
        }
    }

    private fun startJob(scope: String, targetId: String, items: List<MediaItemDto>, variant: String?): ArtworkJobDto {
        val variants = if (variant.isNullOrBlank()) listOf("landscape", "portrait") else listOf(variant)
        if (variants.any { it !in listOf("landscape", "portrait") })
            throw ServerException(400, "BAD_REQUEST", "variant must be landscape or portrait.")
        val job = ArtworkJobDto(
            jobId = ServerCrypto.newId(), scope = scope, targetId = targetId,
            status = "running", total = items.size
        )
        db.upsertArtworkJob(job)
        Thread {
            for (item in items) {
                try {
                    if (item.mediaType != "video") {
                        job.failed++
                        job.errors.add("Artwork extraction supports video items only: ${item.originalFileName}")
                        continue
                    }
                    variants.forEach { generate(item, it) }
                    job.succeeded++
                } catch (ex: Exception) {
                    job.failed++
                    job.errors.add("${item.id}: ${ex.message}")
                } finally {
                    job.processed++
                    db.upsertArtworkJob(job)
                }
            }
            job.status = when {
                job.failed == 0 -> "completed"
                job.succeeded > 0 -> "completed_with_errors"
                else -> "failed"
            }
            job.completed = true
            db.upsertArtworkJob(job)
        }.apply { name = "standalone-artwork-job"; isDaemon = true }.start()
        return job
    }

    fun generate(item: MediaItemDto, variant: String): ArtworkRecordDto {
        val uri = Uri.parse(item.fileReference)
        val duration = item.durationSeconds
            ?: throw IllegalStateException("Video duration is unknown; cannot select a 60–70% frame.")
        if (duration <= 0.2) throw IllegalStateException("Video duration is too short for artwork extraction.")
        val positionSeconds = (duration * TIMELINE_FRACTION).coerceIn(0.0, (duration - 0.1).coerceAtLeast(0.0))
        val frame = MediaProbe.frameAt(context, uri, (positionSeconds * 1_000_000).toLong())
            ?: throw IllegalStateException("Could not extract a video frame at ${positionSeconds.format(1)}s.")

        var targetW = if (variant == "landscape") 640 else 360
        var targetH = if (variant == "landscape") 360 else 540
        var bytes: ByteArray? = null
        for (scale in 0 until 3) {
            val scaled = centerCrop(frame, targetW, targetH)
            for (quality in intArrayOf(88, 78, 68, 58, 48, 38, 28, 20)) {
                val stream = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                val candidate = stream.toByteArray()
                if (candidate.isNotEmpty()) {
                    bytes = candidate
                    if (candidate.size <= MAX_ARTWORK_BYTES) break
                }
            }
            if (bytes != null && bytes.size <= MAX_ARTWORK_BYTES) break
            targetW = (targetW * 0.75).toInt().coerceAtLeast(64)
            targetH = (targetH * 0.75).toInt().coerceAtLeast(64)
        }
        frame.recycle()
        val data = bytes ?: throw IllegalStateException("Could not encode artwork JPEG.")
        if (data.size > MAX_ARTWORK_BYTES)
            throw IllegalStateException("Artwork could not be compressed below 50 KB (${data.size} bytes).")

        val fileName = "${item.id}_$variant.jpg"
        val target = File(artworkDir, fileName)
        target.writeBytes(data)
        val record = ArtworkRecordDto(
            id = ServerCrypto.newId(),
            itemId = item.id,
            variant = variant,
            filePath = fileName,
            width = targetW,
            height = targetH,
            bytes = data.size.toLong(),
            sourcePositionSeconds = Math.round(positionSeconds * 1000) / 1000.0,
            generatedAt = ServerTime.utcNow()
        )
        db.upsertArtwork(record)
        return record
    }

    private fun centerCrop(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val srcRatio = source.width.toFloat() / source.height.coerceAtLeast(1)
        val dstRatio = targetW.toFloat() / targetH
        val cropW: Int
        val cropH: Int
        if (srcRatio > dstRatio) {
            cropH = source.height
            cropW = (source.height * dstRatio).toInt().coerceAtLeast(1)
        } else {
            cropW = source.width
            cropH = (source.width / dstRatio).toInt().coerceAtLeast(1)
        }
        val left = (source.width - cropW) / 2
        val top = (source.height - cropH) / 2
        val cropped = Bitmap.createBitmap(source, left, top, cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
        if (cropped !== source) cropped.recycle()
        return scaled
    }

    private fun Double.format(digits: Int) = String.format(java.util.Locale.US, "%.${digits}f", this)
}

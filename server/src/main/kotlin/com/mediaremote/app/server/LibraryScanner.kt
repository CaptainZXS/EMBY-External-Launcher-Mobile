package com.mediaremote.app.server

import android.content.Context
import android.net.Uri
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Incremental SAF library scanner with progress, error tolerance and change detection. */
class LibraryScanner(
    private val context: Context,
    private val db: ServerDatabase
) {
    private val active = AtomicBoolean(false)

    fun startScan(libraryId: String): ScanProgressDto {
        val library = db.getLibrary(libraryId)
            ?: throw ServerException(404, "NOT_FOUND", "Library not found.")
        if (!library.scanEnabled)
            throw ServerException(400, "SCAN_DISABLED", "Media scanning is disabled for this library.")
        if (!active.compareAndSet(false, true))
            throw ServerException(409, "SCAN_IN_PROGRESS", "A scan is already running.")
        val progress = ScanProgressDto(
            scanId = ServerCrypto.newId(),
            libraryId = libraryId,
            status = "running",
            currentLibrary = library.name,
            startedAt = ServerTime.utcNow()
        )
        db.upsertScan(progress)
        Thread {
            try {
                runScan(library, progress)
            } catch (ex: Exception) {
                progress.errorDetails.add("Scan aborted: ${ex.message}")
                progress.errors++
                progress.status = "failed"
            } finally {
                progress.completed = true
                progress.finishedAt = ServerTime.utcNow()
                progress.filesRemaining = 0
                db.upsertScan(progress)
                active.set(false)
            }
        }.apply { name = "standalone-library-scan"; isDaemon = true }.start()
        return progress
    }

    private fun runScan(library: LibraryDto, progress: ScanProgressDto) {
        val folders = library.folderIds.mapNotNull { db.getFolder(it) }
        val discovered = mutableListOf<Triple<RegisteredFolderDto, SafDocument, String>>()
        for (folder in folders) {
            val uri = try { Uri.parse(folder.reference) } catch (_: Exception) { null }
            if (uri == null || !SafFolderStore.hasPermission(context, uri) || !SafFolderStore.isTreeAvailable(context, uri)) {
                db.setFolderAvailability(folder.id, false)
                db.markFolderItemsUnavailable(folder.id, true)
                progress.errorDetails.add("Registered folder '${folder.name}' is unavailable: ${folder.reference}")
                progress.errors++
                continue
            }
            db.setFolderAvailability(folder.id, true)
            db.markFolderItemsUnavailable(folder.id, false)
            SafFolderStore.walk(context, uri,
                onError = { msg ->
                    progress.errorDetails.add(msg)
                    progress.errors++
                },
                onDocument = { doc ->
                    discovered.add(Triple(folder, doc, buildSignature(doc)))
                }
            )
        }

        progress.filesDiscovered = discovered.size
        progress.filesRemaining = discovered.size
        db.upsertScan(progress)

        val seen = HashSet<String>()
        for ((folder, doc, signature) in discovered) {
            try {
                seen.add(signature)
                val id = stableId(library.id, folder.id, doc.relativePath)
                val existing = db.getMediaItem(id)
                if (existing == null || existing.scanSignature != signature) {
                    if (existing == null) progress.newItems++
                    val ext = doc.displayName.substringAfterLast('.', "")
                    val item = MediaItemDto(
                        id = id,
                        libraryId = library.id,
                        folderId = folder.id,
                        title = MediaNames.titleFromFileName(doc.displayName),
                        originalFileName = doc.displayName,
                        filePath = doc.relativePath,
                        fileReference = doc.uri.toString(),
                        fileSize = doc.size,
                        mediaType = MediaNames.mediaTypeFor(ext),
                        container = ext.lowercase(),
                        dateModified = ServerTime.isoFromEpochMs(doc.lastModified),
                        scanSignature = signature
                    )
                    if (library.metadataEnabled) {
                        progress.metadataTotal++
                        val probe = MediaProbe.probe(context, doc.uri)
                        probe.applyTo(item)
                        val tagTitle = probe.title?.takeIf { it.isNotBlank() }
                        if (tagTitle != null && library.type == "music") item.title = tagTitle
                        MediaNames.applyHierarchy(item, doc.relativePath, library.type, tagTitle, probe.artist, probe.album)
                        progress.metadataProcessed++
                        if (!probe.success && !probe.warning.isNullOrBlank()) {
                            progress.errorDetails.add("Metadata unavailable for '${doc.displayName}': ${probe.warning}")
                            progress.errors++
                        }
                    } else {
                        item.metadataProvider = "none"
                        MediaNames.applyHierarchy(item, doc.relativePath, library.type, null, null, null)
                    }
                    db.upsertMediaItem(item)
                }
            } catch (ex: Exception) {
                progress.errorDetails.add("Failed to index '${doc.displayName}': ${ex.message}")
                progress.errors++
            } finally {
                progress.filesProcessed++
                progress.filesRemaining = (progress.filesDiscovered - progress.filesProcessed).coerceAtLeast(0)
                db.upsertScan(progress)
            }
        }
        try {
            db.markLibraryItemsMissing(library.id, seen)
        } catch (ex: Exception) {
            progress.errorDetails.add("Could not prune removed files: ${ex.message}")
            progress.errors++
        }
        progress.status = if (progress.errors > 0) "completed_with_errors" else "completed"
    }

    companion object {
        fun buildSignature(doc: SafDocument): String = "${doc.uri}|${doc.size}|${doc.lastModified}"
        fun stableId(libraryId: String, folderId: String, relativePath: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$libraryId|$folderId|$relativePath".toByteArray(StandardCharsets.UTF_8))
            return UUID(digest.copyOfRange(0, 8).let { java.nio.ByteBuffer.wrap(it).long },
                digest.copyOfRange(8, 16).let { java.nio.ByteBuffer.wrap(it).long }).toString().replace("-", "")
        }
    }
}

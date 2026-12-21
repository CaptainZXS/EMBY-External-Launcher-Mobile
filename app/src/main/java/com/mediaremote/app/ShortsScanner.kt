package com.mediaremote.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Persistent metadata keys for the Shorts index. */
object ShortsMetaKeys {
    const val OWNER_KEY = "owner_key"
    const val LAST_SUCCESSFUL_SCAN_AT = "last_successful_scan_at"
    const val LAST_ATTEMPT_AT = "last_attempt_at"
    const val LAST_SCAN_STATUS = "last_scan_status"
    const val LAST_SCAN_ERROR = "last_scan_error"
    const val LAST_SCAN_LIBRARIES = "last_scan_libraries"
    const val LAST_SCAN_TOTAL_LIBRARIES = "last_scan_total_libraries"
    const val LAST_SCAN_ITEMS = "last_scan_items"
    const val LAST_DETECTED_SHORTS = "last_detected_shorts"
}

enum class ShortsScanStatus(val storageValue: String, val label: String) {
    NEVER("never", "Not scanned yet"),
    SCANNING("scanning", "Scanning"),
    COMPLETE("complete", "Up to date"),
    PARTIAL("partial", "Partially scanned"),
    FAILED("failed", "Scan failed"),
    CANCELLED("cancelled", "Scan cancelled"),
    INTERRUPTED("interrupted", "Scan interrupted");

    companion object {
        fun fromStorage(value: String?): ShortsScanStatus =
            values().firstOrNull { it.storageValue == value } ?: NEVER
    }
}

/** Media-source boundary that makes the scanner independent from HTTP/UI. */
interface ShortsMediaSource {
    suspend fun libraries(): ApiResult<List<EmbyItem>>
    suspend fun videoPage(libraryId: String, startIndex: Int, limit: Int): ApiResult<EmbyPagedResult>
    suspend fun itemDetails(itemId: String): ApiResult<EmbyItem>
}

data class ShortsScanConfig(
    val aspectRatioThreshold: Double = ShortsClassifier.DEFAULT_ASPECT_RATIO_THRESHOLD,
    val maxDurationSeconds: Int = ShortsClassifier.DEFAULT_MAX_DURATION_SECONDS,
    /** Re-evaluate every item even if the cached metadata fingerprint matches. */
    val forceReclassification: Boolean = false,
    val pageSize: Int = 200,
    val detailConcurrency: Int = 4
) {
    val normalizedAspectThreshold: Double
        get() = ShortsClassifier.normalizeAspectThreshold(aspectRatioThreshold)
    val normalizedMaxDuration: Int
        get() = ShortsClassifier.normalizeMaxDurationSeconds(maxDurationSeconds)
    val normalizedPageSize: Int
        get() = pageSize.coerceIn(20, 500)
    val normalizedConcurrency: Int
        get() = detailConcurrency.coerceIn(1, 8)
}

data class ShortsScanProgress(
    val totalLibraries: Int = 0,
    val librariesCompleted: Int = 0,
    val currentLibraryName: String = "",
    val pagesScanned: Int = 0,
    val itemsProcessed: Int = 0,
    val shortsDetected: Int = 0,
    val detailRequests: Int = 0
)

data class ShortsScanReport(
    val ownerKey: String,
    val status: ShortsScanStatus,
    val completed: Boolean,
    val partial: Boolean,
    val cancelled: Boolean,
    val totalLibraries: Int,
    val librariesCompleted: Int,
    val processedItems: Int,
    val detectedShorts: Int,
    val detailRequests: Int,
    val errors: List<String>,
    val lastSuccessfulScanAt: Long,
    val message: String
)

/**
 * Shorts detection pipeline:
 *  1. List all accessible Emby libraries (user views).
 *  2. Paginate every library for video items, using real server metadata.
 *  3. Fetch item details only when list metadata lacks stream dimensions or
 *     duration; reuse cached classifications when the classification
 *     fingerprint is unchanged.
 *  4. Classify with [ShortsClassifier] and atomically persist each page.
 *  5. Remove deleted items only for libraries whose listing completed, and
 *     never report a scan as fully successful if any library/page/detail failed.
 *
 * Pages are committed independently so an interrupted scan leaves the previous
 * index consistent and the next scan can safely resume/skip unchanged items.
 */
class ShortsScanner(
    private val source: ShortsMediaSource,
    private val store: ShortsIndexStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private class AbortScan(val reason: String, val unauthorized: Boolean) : Exception(reason)

    suspend fun scan(
        ownerKey: String,
        config: ShortsScanConfig = ShortsScanConfig(),
        onProgress: (ShortsScanProgress) -> Unit = {}
    ): ShortsScanReport {
        val startedAt = clock()
        val errors = mutableListOf<String>()
        var pagesScanned = 0
        var itemsProcessed = 0
        var detailRequests = 0
        var librariesCompleted = 0
        var totalLibraries = 0
        var hadItemErrors = false
        var aborted: AbortScan? = null
        var cancelled = false

        store.putMeta(
            mapOf(
                ShortsMetaKeys.OWNER_KEY to ownerKey,
                ShortsMetaKeys.LAST_ATTEMPT_AT to startedAt.toString(),
                ShortsMetaKeys.LAST_SCAN_STATUS to ShortsScanStatus.SCANNING.storageValue,
                ShortsMetaKeys.LAST_SCAN_ERROR to ""
            )
        )

        val cache = store.classificationCache().toMutableMap()
        var shortCountEstimate = cache.values.count { it.isShort }
        fun recordError(message: String) {
            val clean = message.trim()
            if (clean.isEmpty()) return
            if (errors.size < MAX_RECORDED_ERRORS && clean !in errors) errors.add(clean)
        }

        try {
            val librariesResult = source.libraries()
            if (librariesResult is ApiResult.Error) {
                recordError(librariesResult.message.ifBlank { "Could not load Emby libraries." })
                aborted = AbortScan(librariesResult.message, librariesResult.unauthorized)
                return finishScan(
                    ownerKey = ownerKey,
                    config = config,
                    cancelled = false,
                    totalLibraries = 0,
                    librariesCompleted = 0,
                    processedItems = 0,
                    detailRequests = 0,
                    pagesScanned = 0,
                    errors = errors,
                    aborted = aborted,
                    shortCountEstimate = shortCountEstimate,
                    startedAt = startedAt,
                    onProgress = onProgress
                )
            }
            val libraries = (librariesResult as ApiResult.Success).value
                .filter { it.id.isNotBlank() }
                .distinctBy { it.id }
            totalLibraries = libraries.size
            onProgress(
                ShortsScanProgress(
                    totalLibraries = totalLibraries,
                    shortsDetected = shortCountEstimate
                )
            )

            for ((libraryIndex, library) in libraries.withIndex()) {
                currentCoroutineContext().ensureActive()
                val libraryId = library.id
                val libraryName = library.name.ifBlank { "Library" }
                val seenIds = mutableSetOf<String>()
                val seenPageIds = mutableSetOf<String>()
                val pageSize = config.normalizedPageSize
                var startIndex = 0
                var libraryPages = 0
                var libraryFailed = false

                while (true) {
                    currentCoroutineContext().ensureActive()
                    val pageResult = source.videoPage(libraryId, startIndex, pageSize)
                    if (pageResult is ApiResult.Error) {
                        recordError("$libraryName: ${pageResult.message}")
                        if (pageResult.unauthorized) {
                            aborted = AbortScan(pageResult.message, unauthorized = true)
                        }
                        libraryFailed = true
                        break
                    }
                    val page = (pageResult as ApiResult.Success).value
                    val pageItems = page.items.filter { it.id.isNotBlank() }
                    if (pageItems.isEmpty()) {
                        if (page.totalRecordCount > startIndex) {
                            recordError("$libraryName: server returned an empty page before the end of the library.")
                            libraryFailed = true
                        }
                        break
                    }
                    val newIds = pageItems.count { seenPageIds.add(it.id) }
                    if (newIds == 0) {
                        recordError("$libraryName: server pagination did not advance.")
                        libraryFailed = true
                        break
                    }
                    val rawItems = pageItems.distinctBy { it.id }
                    val videoItems = rawItems.filter { ShortsMetadataExtractor.isVideoItem(it) }
                    for (item in videoItems) seenIds.add(item.id)

                    val entries = mutableListOf<ShortsIndexEntry>()
                    val pendingDetails = mutableListOf<Pair<EmbyItem, String>>()
                    for (item in videoItems) {
                        val fingerprint = ShortsMetadataExtractor.classificationFingerprint(item)
                        val cached = cache[item.id]
                        if (ShortsMetadataExtractor.hasCompleteStreamMetadata(item)) {
                            val entry = buildEntry(
                                sourceItem = item,
                                storedItem = item,
                                libraryId = libraryId,
                                libraryName = libraryName,
                                fingerprint = fingerprint,
                                metadataResolved = true,
                                width = ShortsMetadataExtractor.streamDimensions(item).first,
                                height = ShortsMetadataExtractor.streamDimensions(item).second,
                                durationSeconds = ShortsMetadataExtractor.durationSeconds(item),
                                config = config,
                                now = clock()
                            )
                            entries.add(entry)
                            adjustShortEstimate(cache, entry, shortCountEstimate)?.let { shortCountEstimate = it }
                            cache[item.id] = entry.toCached()
                        } else if (!config.forceReclassification &&
                            cached != null &&
                            cached.sourceFingerprint == fingerprint &&
                            cached.metadataResolved
                        ) {
                            val entry = buildEntry(
                                sourceItem = item,
                                storedItem = item,
                                libraryId = libraryId,
                                libraryName = libraryName,
                                fingerprint = fingerprint,
                                metadataResolved = true,
                                width = cached.width,
                                height = cached.height,
                                durationSeconds = cached.durationSeconds,
                                config = config,
                                now = clock()
                            )
                            entries.add(entry)
                            cache[item.id] = entry.toCached()
                        } else {
                            pendingDetails.add(item to fingerprint)
                        }
                    }

                    if (pendingDetails.isNotEmpty()) {
                        val semaphore = Semaphore(config.normalizedConcurrency)
                        val detailResults = coroutineScope {
                            pendingDetails.map { (item, fingerprint) ->
                                async {
                                    semaphore.withPermit {
                                        currentCoroutineContext().ensureActive()
                                        Triple(item, fingerprint, source.itemDetails(item.id))
                                    }
                                }
                            }.awaitAll()
                        }
                        for ((listItem, fingerprint, detailResult) in detailResults) {
                            currentCoroutineContext().ensureActive()
                            when (detailResult) {
                                is ApiResult.Error -> {
                                    hadItemErrors = true
                                    recordError("${listItem.name}: ${detailResult.message}")
                                    if (detailResult.unauthorized) {
                                        aborted = AbortScan(detailResult.message, unauthorized = true)
                                    }
                                    // Leave any previously indexed entry untouched so a
                                    // transient failure never removes a valid Short.
                                }
                                is ApiResult.Success -> {
                                    detailRequests++
                                    val detail = detailResult.value
                                    val streamDims = ShortsMetadataExtractor.resolvedDimensions(detail)
                                    val listDims = ShortsMetadataExtractor.resolvedDimensions(listItem)
                                    val width = streamDims.first ?: listDims.first
                                    val height = streamDims.second ?: listDims.second
                                    val duration = ShortsMetadataExtractor.durationSeconds(detail)
                                        ?: ShortsMetadataExtractor.durationSeconds(listItem)
                                    val entry = buildEntry(
                                        sourceItem = listItem,
                                        storedItem = detail,
                                        libraryId = libraryId,
                                        libraryName = libraryName,
                                        fingerprint = fingerprint,
                                        metadataResolved = true,
                                        width = width,
                                        height = height,
                                        durationSeconds = duration,
                                        config = config,
                                        now = clock()
                                    )
                                    entries.add(entry)
                                    adjustShortEstimate(cache, entry, shortCountEstimate)?.let { shortCountEstimate = it }
                                    cache[listItem.id] = entry.toCached()
                                }
                            }
                        }
                    }

                    if (entries.isNotEmpty()) {
                        store.upsertPage(entries, libraryId, libraryName)
                    }
                    pagesScanned++
                    libraryPages++
                    itemsProcessed += videoItems.size
                    onProgress(
                        ShortsScanProgress(
                            totalLibraries = totalLibraries,
                            librariesCompleted = librariesCompleted,
                            currentLibraryName = libraryName,
                            pagesScanned = pagesScanned,
                            itemsProcessed = itemsProcessed,
                            shortsDetected = shortCountEstimate,
                            detailRequests = detailRequests
                        )
                    )

                    if (aborted?.unauthorized == true) {
                        libraryFailed = true
                        break
                    }
                    val nextStart = startIndex + pageItems.size
                    val total = page.totalRecordCount
                    val more = if (total > 0) nextStart < total else pageItems.size >= pageSize
                    if (!more) break
                    if (libraryPages >= MAX_PAGES_PER_LIBRARY) {
                        recordError("$libraryName: exceeded the page limit while scanning.")
                        libraryFailed = true
                        break
                    }
                    startIndex = nextStart
                }

                if (libraryFailed) {
                    if (aborted?.unauthorized == true) break
                    continue
                }
                // Every page of this library was listed successfully: deleted
                // items can be removed safely for this library only.
                store.completeLibrary(libraryId, seenIds)
                librariesCompleted++
                onProgress(
                    ShortsScanProgress(
                        totalLibraries = totalLibraries,
                        librariesCompleted = librariesCompleted,
                        currentLibraryName = libraryName,
                        pagesScanned = pagesScanned,
                        itemsProcessed = itemsProcessed,
                        shortsDetected = shortCountEstimate,
                        detailRequests = detailRequests
                    )
                )
            }
        } catch (cancel: CancellationException) {
            cancelled = true
            writeInterruptedOrCancelled(
                ownerKey = ownerKey,
                status = ShortsScanStatus.CANCELLED,
                errors = errors,
                totalLibraries = totalLibraries,
                librariesCompleted = librariesCompleted,
                processedItems = itemsProcessed,
                detailRequests = detailRequests,
                pagesScanned = pagesScanned,
                shortCountEstimate = shortCountEstimate,
                startedAt = startedAt
            )
            onProgress(
                ShortsScanProgress(
                    totalLibraries = totalLibraries,
                    librariesCompleted = librariesCompleted,
                    pagesScanned = pagesScanned,
                    itemsProcessed = itemsProcessed,
                    shortsDetected = shortCountEstimate,
                    detailRequests = detailRequests
                )
            )
            throw cancel
        } catch (abort: AbortScan) {
            aborted = abort
        } catch (error: Exception) {
            recordError(error.message ?: "Unexpected Shorts scan error.")
        }

        return finishScan(
            ownerKey = ownerKey,
            config = config,
            cancelled = cancelled,
            totalLibraries = totalLibraries,
            librariesCompleted = librariesCompleted,
            processedItems = itemsProcessed,
            detailRequests = detailRequests,
            pagesScanned = pagesScanned,
            errors = errors,
            aborted = aborted,
            hadItemErrors = hadItemErrors,
            shortCountEstimate = shortCountEstimate,
            startedAt = startedAt,
            onProgress = onProgress
        )
    }

    private fun adjustShortEstimate(
        cache: MutableMap<String, ShortsCachedClassification>,
        entry: ShortsIndexEntry,
        currentEstimate: Int
    ): Int? {
        val existed = cache.containsKey(entry.item.id)
        val previous = cache[entry.item.id]?.isShort == true
        if (!existed) {
            return if (entry.isShort) currentEstimate + 1 else currentEstimate
        }
        return when {
            previous == entry.isShort -> currentEstimate
            entry.isShort -> currentEstimate + 1
            else -> (currentEstimate - 1).coerceAtLeast(0)
        }
    }

    private fun finishScan(
        ownerKey: String,
        config: ShortsScanConfig,
        cancelled: Boolean,
        totalLibraries: Int,
        librariesCompleted: Int,
        processedItems: Int,
        detailRequests: Int,
        pagesScanned: Int,
        errors: List<String>,
        aborted: AbortScan?,
        hadItemErrors: Boolean = false,
        shortCountEstimate: Int,
        startedAt: Long,
        onProgress: (ShortsScanProgress) -> Unit
    ): ShortsScanReport {
        val completed = !cancelled &&
            aborted == null &&
            librariesCompleted == totalLibraries &&
            !hadItemErrors &&
            errors.isEmpty()
        val failedWithoutProgress = librariesCompleted == 0 && processedItems == 0
        val status = when {
            cancelled -> ShortsScanStatus.CANCELLED
            completed -> ShortsScanStatus.COMPLETE
            aborted != null || failedWithoutProgress -> ShortsScanStatus.FAILED
            else -> ShortsScanStatus.PARTIAL
        }
        val detected = try {
            store.entries().count { it.isShort }
        } catch (_: Exception) {
            shortCountEstimate
        }
        val finishedAt = clock()
        val existingSuccess = try {
            store.readMeta()[ShortsMetaKeys.LAST_SUCCESSFUL_SCAN_AT]?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        }
        val lastSuccessful = if (completed) finishedAt else existingSuccess
        val errorText = errors.joinToString(" · ").take(MAX_ERROR_LENGTH)
        val meta = mutableMapOf(
            ShortsMetaKeys.OWNER_KEY to ownerKey,
            ShortsMetaKeys.LAST_ATTEMPT_AT to finishedAt.toString(),
            ShortsMetaKeys.LAST_SCAN_STATUS to status.storageValue,
            ShortsMetaKeys.LAST_SCAN_ERROR to errorText,
            ShortsMetaKeys.LAST_SCAN_LIBRARIES to librariesCompleted.toString(),
            ShortsMetaKeys.LAST_SCAN_TOTAL_LIBRARIES to totalLibraries.toString(),
            ShortsMetaKeys.LAST_SCAN_ITEMS to processedItems.toString(),
            ShortsMetaKeys.LAST_DETECTED_SHORTS to detected.toString()
        )
        if (completed) meta[ShortsMetaKeys.LAST_SUCCESSFUL_SCAN_AT] = finishedAt.toString()
        store.putMeta(meta)
        onProgress(
            ShortsScanProgress(
                totalLibraries = totalLibraries,
                librariesCompleted = librariesCompleted,
                pagesScanned = pagesScanned,
                itemsProcessed = processedItems,
                shortsDetected = detected,
                detailRequests = detailRequests
            )
        )
        val message = when {
            completed -> if (totalLibraries == 0) "No Emby libraries are available for Shorts detection." else ""
            aborted != null -> aborted.reason.ifBlank { "The scan could not finish." }
            errors.isNotEmpty() -> "Some libraries or items could not be scanned, so the Shorts index may be incomplete."
            else -> "The scan did not finish."
        }
        return ShortsScanReport(
            ownerKey = ownerKey,
            status = status,
            completed = completed,
            partial = status == ShortsScanStatus.PARTIAL,
            cancelled = cancelled,
            totalLibraries = totalLibraries,
            librariesCompleted = librariesCompleted,
            processedItems = processedItems,
            detectedShorts = detected,
            detailRequests = detailRequests,
            errors = errors.toList(),
            lastSuccessfulScanAt = lastSuccessful,
            message = message
        )
    }

    private fun writeInterruptedOrCancelled(
        ownerKey: String,
        status: ShortsScanStatus,
        errors: List<String>,
        totalLibraries: Int,
        librariesCompleted: Int,
        processedItems: Int,
        detailRequests: Int,
        pagesScanned: Int,
        shortCountEstimate: Int,
        startedAt: Long
    ) {
        val detected = try {
            store.entries().count { it.isShort }
        } catch (_: Exception) {
            shortCountEstimate
        }
        store.putMeta(
            mapOf(
                ShortsMetaKeys.OWNER_KEY to ownerKey,
                ShortsMetaKeys.LAST_ATTEMPT_AT to clock().toString(),
                ShortsMetaKeys.LAST_SCAN_STATUS to status.storageValue,
                ShortsMetaKeys.LAST_SCAN_ERROR to if (status == ShortsScanStatus.CANCELLED) {
                    "The Shorts scan was cancelled before it finished."
                } else {
                    errors.joinToString(" · ").take(MAX_ERROR_LENGTH)
                },
                ShortsMetaKeys.LAST_SCAN_LIBRARIES to librariesCompleted.toString(),
                ShortsMetaKeys.LAST_SCAN_TOTAL_LIBRARIES to totalLibraries.toString(),
                ShortsMetaKeys.LAST_SCAN_ITEMS to processedItems.toString(),
                ShortsMetaKeys.LAST_DETECTED_SHORTS to detected.toString()
            )
        )
    }

    private fun buildEntry(
        sourceItem: EmbyItem,
        storedItem: EmbyItem,
        libraryId: String,
        libraryName: String,
        fingerprint: String,
        metadataResolved: Boolean,
        width: Int?,
        height: Int?,
        durationSeconds: Double?,
        config: ShortsScanConfig,
        now: Long
    ): ShortsIndexEntry {
        val classification = ShortsClassifier.classify(
            width = width,
            height = height,
            durationSeconds = durationSeconds,
            aspectRatioThreshold = config.normalizedAspectThreshold,
            maxDurationSeconds = config.normalizedMaxDuration
        )
        return ShortsIndexEntry(
            item = storedItem,
            libraryId = libraryId,
            libraryName = libraryName,
            sourceFingerprint = fingerprint,
            metadataResolved = metadataResolved,
            width = classification.width,
            height = classification.height,
            aspectRatio = classification.aspectRatio,
            durationSeconds = classification.durationSeconds,
            isShort = classification.isShort,
            reason = classification.reason,
            indexedAt = now
        )
    }

    private fun ShortsIndexEntry.toCached(): ShortsCachedClassification = ShortsCachedClassification(
        itemId = item.id,
        sourceFingerprint = sourceFingerprint,
        metadataResolved = metadataResolved,
        width = width,
        height = height,
        aspectRatio = aspectRatio,
        durationSeconds = durationSeconds,
        isShort = isShort,
        reason = reason
    )

    companion object {
        private const val MAX_RECORDED_ERRORS = 20
        private const val MAX_ERROR_LENGTH = 600
        private const val MAX_PAGES_PER_LIBRARY = 10_000
    }
}

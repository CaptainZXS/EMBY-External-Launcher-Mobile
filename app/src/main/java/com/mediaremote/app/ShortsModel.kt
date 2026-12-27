package com.mediaremote.app

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import kotlin.random.Random

/**
 * Shorts detection pipeline models and pure rules.
 *
 * Emby has no dedicated Shorts category; a Short is discovered from the real
 * media metadata returned by the server:
 *  - the primary video stream's width/height define the aspect ratio
 *    (height / width). Portrait videos (height > width) whose ratio reaches the
 *    configured threshold are candidates.
 *  - the video duration is a secondary signal: portrait full-length movies are
 *    excluded by the configurable maximum duration.
 *  - missing/invalid dimensions never classify an item as a Short.
 *
 * Nothing here depends on Android framework classes, so the pipeline can be
 * unit-tested without a device or server.
 */
object ShortsReasons {
    const val PORTRAIT_SHORT = "portrait_short"
    const val PORTRAIT_OR_NARROW = "portrait_or_narrow"
    const val LANDSCAPE_OR_WIDE = "landscape_or_wide"
    const val LANDSCAPE_VIDEO = "landscape_video"
    const val MISSING_DIMENSIONS = "missing_dimensions"
    const val UNKNOWN_DURATION = "unknown_duration"
    const val TOO_LONG = "too_long"
    const val NOT_VIDEO = "not_video"
}

data class ShortsClassification(
    val isShort: Boolean,
    val width: Int?,
    val height: Int?,
    val aspectRatio: Double?,
    val durationSeconds: Double?,
    val reason: String
)

object ShortsClassifier {
    const val DEFAULT_MAX_DURATION_SECONDS = 180
    const val DEFAULT_ASPECT_RATIO_THRESHOLD = 1.5
    /** Landscape videos use a more generous duration limit: they are watched as
     * landscape shorts, not full-length movies. */
    const val LANDSCAPE_DEFAULT_MAX_DURATION_SECONDS = 1800
    const val LANDSCAPE_DEFAULT_ASPECT_RATIO_THRESHOLD = 1.0
    const val MIN_ASPECT_RATIO_THRESHOLD = 1.0
    const val MAX_ASPECT_RATIO_THRESHOLD = 4.0
    const val MIN_MAX_DURATION_SECONDS = 5
    const val MAX_MAX_DURATION_SECONDS = 3600

    /** Clamp a configured portrait threshold (height / width) to a safe range. */
    fun normalizeAspectThreshold(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return DEFAULT_ASPECT_RATIO_THRESHOLD
        return value.coerceIn(MIN_ASPECT_RATIO_THRESHOLD, MAX_ASPECT_RATIO_THRESHOLD)
    }

    /** Clamp a configured maximum duration to a safe range. */
    fun normalizeMaxDurationSeconds(value: Int): Int =
        value.coerceIn(MIN_MAX_DURATION_SECONDS, MAX_MAX_DURATION_SECONDS)

    /**
     * Classify a video from its real stream dimensions and duration.
     *
     * A Short requires all of:
     *  - valid width/height,
     *  - height > width and height / width >= threshold,
     *  - a known duration (seconds > 0),
     *  - duration <= maxDurationSeconds.
     */
    fun classify(
        width: Int?,
        height: Int?,
        durationSeconds: Double?,
        aspectRatioThreshold: Double = DEFAULT_ASPECT_RATIO_THRESHOLD,
        maxDurationSeconds: Int = DEFAULT_MAX_DURATION_SECONDS
    ): ShortsClassification {
        if (width == null || height == null || width <= 0 || height <= 0) {
            return ShortsClassification(
                isShort = false,
                width = width?.takeIf { it > 0 },
                height = height?.takeIf { it > 0 },
                aspectRatio = null,
                durationSeconds = durationSeconds?.takeIf { it > 0.0 && !it.isNaN() },
                reason = ShortsReasons.MISSING_DIMENSIONS
            )
        }
        val threshold = normalizeAspectThreshold(aspectRatioThreshold)
        val maxDuration = normalizeMaxDurationSeconds(maxDurationSeconds)
        val ratio = height.toDouble() / width.toDouble()
        val validDuration = durationSeconds?.takeIf { it > 0.0 && !it.isNaN() && !it.isInfinite() }
        if (height <= width || ratio + 1e-9 < threshold) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = validDuration,
                reason = ShortsReasons.LANDSCAPE_OR_WIDE
            )
        }
        if (validDuration == null) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = null,
                reason = ShortsReasons.UNKNOWN_DURATION
            )
        }
        if (validDuration > maxDuration) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = validDuration,
                reason = ShortsReasons.TOO_LONG
            )
        }
        return ShortsClassification(
            isShort = true,
            width = width,
            height = height,
            aspectRatio = ratio,
            durationSeconds = validDuration,
            reason = ShortsReasons.PORTRAIT_SHORT
        )
    }

    /**
     * Classifies a video as a landscape video from its real stream dimensions
     * and duration. Mirrors [classify] but for landscape orientation:
     *
     *  - valid width/height with width > height,
     *  - width / height >= aspectRatioThreshold (captures 3:2, 16:9 and wider),
     *  - a known duration,
     *  - duration within the landscape limit.
     *
     * Resolution labels are never trusted: classification uses the actual
     * stream dimensions reported by the Emby server.
     */
    fun classifyLandscape(
        width: Int?,
        height: Int?,
        durationSeconds: Double?,
        aspectRatioThreshold: Double = LANDSCAPE_DEFAULT_ASPECT_RATIO_THRESHOLD,
        maxDurationSeconds: Int = LANDSCAPE_DEFAULT_MAX_DURATION_SECONDS
    ): ShortsClassification {
        if (width == null || height == null || width <= 0 || height <= 0) {
            return ShortsClassification(
                isShort = false,
                width = width?.takeIf { it > 0 },
                height = height?.takeIf { it > 0 },
                aspectRatio = null,
                durationSeconds = durationSeconds?.takeIf { it > 0.0 && !it.isNaN() },
                reason = ShortsReasons.MISSING_DIMENSIONS
            )
        }
        val threshold = normalizeAspectThreshold(aspectRatioThreshold)
        val maxDuration = normalizeMaxDurationSeconds(maxDurationSeconds)
        val ratio = width.toDouble() / height.toDouble()
        val validDuration = durationSeconds?.takeIf { it > 0.0 && !it.isNaN() && !it.isInfinite() }
        if (width <= height || ratio + 1e-9 < threshold) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = validDuration,
                reason = ShortsReasons.PORTRAIT_OR_NARROW
            )
        }
        if (validDuration == null) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = null,
                reason = ShortsReasons.UNKNOWN_DURATION
            )
        }
        if (validDuration > maxDuration) {
            return ShortsClassification(
                isShort = false,
                width = width,
                height = height,
                aspectRatio = ratio,
                durationSeconds = validDuration,
                reason = ShortsReasons.TOO_LONG
            )
        }
        return ShortsClassification(
            isShort = true,
            width = width,
            height = height,
            aspectRatio = ratio,
            durationSeconds = validDuration,
            reason = ShortsReasons.LANDSCAPE_VIDEO
        )
    }
}

/** Supported video item types for library scanning. */
object ShortsVideoTypes {
    val ITEM_TYPES = listOf("Movie", "Episode", "Video", "MusicVideo", "Trailer")
    val QUERY_TYPES = ITEM_TYPES.joinToString(",")
}

/**
 * Extracts classification metadata from real Emby DTOs. Prefers the primary
 * video stream's dimensions; item-level Width/Height is used only as a
 * documented fallback when a detail response has no stream dimensions.
 */
object ShortsMetadataExtractor {
    const val TICKS_PER_SECOND = 10_000_000.0

    fun isVideoItem(item: EmbyItem): Boolean {
        val type = item.type.trim()
        val mediaType = item.mediaType.trim()
        if (mediaType.isNotEmpty()) return mediaType.equals("Video", ignoreCase = true)
        return ShortsVideoTypes.ITEM_TYPES.any { it.equals(type, ignoreCase = true) }
    }

    fun primaryVideoStream(item: EmbyItem): EmbyMediaStream? {
        val videos = mutableListOf<EmbyMediaStream>()
        videos.addAll(item.mediaStreams.filter { it.type.equals("Video", ignoreCase = true) })
        for (source in item.mediaSources) {
            for (stream in source.streams) {
                if (stream.type.equals("Video", ignoreCase = true)) videos.add(stream)
            }
        }
        if (videos.isEmpty()) return null
        return videos.firstOrNull { validDimensions(it.width, it.height) } ?: videos.first()
    }

    fun validDimensions(width: Int?, height: Int?): Boolean =
        width != null && height != null && width > 0 && height > 0

    /** Dimensions from the primary video stream only. Null when unavailable. */
    fun streamDimensions(item: EmbyItem): Pair<Int?, Int?> {
        val stream = primaryVideoStream(item) ?: return Pair(null, null)
        return if (validDimensions(stream.width, stream.height)) {
            Pair(stream.width, stream.height)
        } else {
            Pair(null, null)
        }
    }

    /**
     * Dimensions used for classification: primary video stream first, then
     * item-level Width/Height from a detail response when the stream omitted
     * them. Returns (null, null) when the dimensions are unknown.
     */
    fun resolvedDimensions(item: EmbyItem): Pair<Int?, Int?> {
        val fromStream = streamDimensions(item)
        if (validDimensions(fromStream.first, fromStream.second)) return fromStream
        if (validDimensions(item.width, item.height)) return Pair(item.width, item.height)
        return Pair(null, null)
    }

    fun durationSeconds(item: EmbyItem): Double? {
        val ticks = when {
            item.runTimeTicks > 0L -> item.runTimeTicks
            else -> item.mediaSources.firstOrNull { it.runTimeTicks > 0L }?.runTimeTicks ?: 0L
        }
        if (ticks <= 0L) return null
        return ticks / TICKS_PER_SECOND
    }

    /**
     * True when a list/detail response already carries the real video-stream
     * dimensions and duration needed to classify the item without another
     * request.
     */
    fun hasCompleteStreamMetadata(item: EmbyItem): Boolean {
        val (width, height) = streamDimensions(item)
        return validDimensions(width, height) && durationSeconds(item) != null
    }

    /**
     * Stable fingerprint of the metadata that affects Shorts classification.
     * Presentation fields (title, overview, artwork, user progress) are
     * intentionally excluded so normal UI metadata updates do not force a
     * detail re-fetch or reclassification.
     */
    fun classificationFingerprint(item: EmbyItem): String {
        val builder = StringBuilder(512)
        builder.append("id=").append(item.id).append('|')
        builder.append("type=").append(item.type).append('|')
        builder.append("media=").append(item.mediaType).append('|')
        builder.append("created=").append(item.dateCreated).append('|')
        builder.append("runtime=").append(item.runTimeTicks).append('|')
        builder.append("w=").append(item.width ?: "").append('|')
        builder.append("h=").append(item.height ?: "").append('|')
        builder.append("streams=")
        appendStreams(builder, item.mediaStreams)
        builder.append("|sources=")
        for (source in item.mediaSources.sortedBy { it.id }) {
            builder.append(source.id).append(':')
            builder.append(source.container).append(':')
            builder.append(source.runTimeTicks).append(':')
            builder.append(source.bitrate ?: "").append(':')
            appendStreams(builder, source.streams)
            builder.append(';')
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(builder.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun appendStreams(builder: StringBuilder, streams: List<EmbyMediaStream>) {
        for (stream in streams) {
            builder.append(stream.index).append(',')
            builder.append(stream.type).append(',')
            builder.append(stream.codec).append(',')
            builder.append(stream.width ?: "").append('x')
            builder.append(stream.height ?: "").append(';')
        }
    }
}

/** One indexed Emby video and its latest classified state. */
data class ShortsIndexEntry(
    val item: EmbyItem,
    val libraryId: String,
    val libraryName: String,
    val sourceFingerprint: String,
    val metadataResolved: Boolean,
    val width: Int?,
    val height: Int?,
    val aspectRatio: Double?,
    val durationSeconds: Double?,
    val isShort: Boolean,
    val reason: String,
    val indexedAt: Long
) {
    /** Serialize the full entry for persistent index storage. */
    fun toStorageJson(): JSONObject = JSONObject()
        .put("item", embyItemToJson(item))
        .put("libraryId", libraryId)
        .put("libraryName", libraryName)
        .put("sourceFingerprint", sourceFingerprint)
        .put("metadataResolved", metadataResolved)
        .put("width", width ?: JSONObject.NULL)
        .put("height", height ?: JSONObject.NULL)
        .put("aspectRatio", aspectRatio ?: JSONObject.NULL)
        .put("durationSeconds", durationSeconds ?: JSONObject.NULL)
        .put("isShort", isShort)
        .put("reason", reason)
        .put("indexedAt", indexedAt)

    companion object {
        fun fromStorageJson(obj: JSONObject?): ShortsIndexEntry? {
            obj ?: return null
            val item = EmbyItem.fromJson(obj.optJSONObject("item")) ?: return null
            return ShortsIndexEntry(
                item = item,
                libraryId = obj.str("libraryId"),
                libraryName = obj.str("libraryName"),
                sourceFingerprint = obj.str("sourceFingerprint"),
                metadataResolved = obj.optBoolean("metadataResolved", false),
                width = optIntOrNull(obj, "width"),
                height = optIntOrNull(obj, "height"),
                aspectRatio = optDoubleOrNull(obj, "aspectRatio"),
                durationSeconds = optDoubleOrNull(obj, "durationSeconds"),
                isShort = obj.optBoolean("isShort", false),
                reason = obj.str("reason"),
                indexedAt = obj.optLong("indexedAt", 0L)
            )
        }
    }
}

/** Lightweight cache projection used to avoid detail requests and reclassification. */
data class ShortsCachedClassification(
    val itemId: String,
    val sourceFingerprint: String,
    val metadataResolved: Boolean,
    val width: Int?,
    val height: Int?,
    val aspectRatio: Double?,
    val durationSeconds: Double?,
    val isShort: Boolean,
    val reason: String
)

/** Minimal serialization of an EmbyItem so the index keeps real server data. */
fun embyItemToJson(item: EmbyItem): JSONObject {
    val obj = JSONObject()
        .put("Id", item.id)
        .put("Name", item.name)
        .put("Type", item.type)
        .put("MediaType", item.mediaType)
        .put("CollectionType", item.collectionType)
        .put("Overview", item.overview)
        .put("PremiereDate", item.premiereDate)
        .put("RunTimeTicks", item.runTimeTicks)
        .put("OfficialRating", item.officialRating)
        .put("ParentId", item.parentId)
        .put("SeriesId", item.seriesId)
        .put("SeriesName", item.seriesName)
        .put("SeasonId", item.seasonId)
        .put("SeasonName", item.seasonName)
        .put("AlbumId", item.albumId)
        .put("Album", item.albumName)
        .put("AlbumArtist", item.albumArtist)
        .put("IsFolder", item.isFolder)
        .put("ParentBackdropItemId", item.parentBackdropItemId)
        .put("SeriesPrimaryImageTag", item.seriesPrimaryImageTag)
        .put("ParentThumbItemId", item.parentThumbItemId)
        .put("ParentThumbImageTag", item.parentThumbImageTag)
        .put("Container", item.container)
        .put("VideoCodec", item.videoCodec)
        .put("AudioCodec", item.audioCodec)
        .put("Status", item.status)
        .put("EndDate", item.endDate)
        .put("DateCreated", item.dateCreated)
    item.productionYear?.let { obj.put("ProductionYear", it) }
    item.communityRating?.let { obj.put("CommunityRating", it.toDouble()) }
    item.criticRating?.let { obj.put("CriticRating", it.toDouble()) }
    item.indexNumber?.let { obj.put("IndexNumber", it) }
    item.parentIndexNumber?.let { obj.put("ParentIndexNumber", it) }
    item.width?.let { obj.put("Width", it) }
    item.height?.let { obj.put("Height", it) }
    item.primaryImageAspectRatio?.let { obj.put("PrimaryImageAspectRatio", it) }
    item.childCount?.let { obj.put("ChildCount", it) }

    obj.put("Genres", org.json.JSONArray().apply { item.genres.forEach { put(it) } })
    obj.put("Taglines", org.json.JSONArray().apply { item.taglines.forEach { put(it) } })
    obj.put("BackdropImageTags", org.json.JSONArray().apply { item.backdropTags.forEach { put(it) } })
    obj.put("ParentBackdropImageTags", org.json.JSONArray().apply { item.parentBackdropTags.forEach { put(it) } })
    obj.put("Studios", org.json.JSONArray().apply { item.studios.forEach { put(JSONObject().put("Name", it)) } })
    obj.put("ArtistItems", org.json.JSONArray().apply {
        item.artists.forEach { put(JSONObject().put("Id", it.id).put("Name", it.name)) }
    })
    obj.put("ImageTags", JSONObject().apply {
        for ((key, value) in item.imageTags) put(key, value)
    })

    val userData = JSONObject()
        .put("PlaybackPositionTicks", item.userData.playbackPositionTicks)
        .put("Played", item.userData.played)
        .put("IsFavorite", item.userData.favorite)
        .put("PlayCount", item.userData.playCount)
        .put("LastPlayedDate", item.userData.lastPlayedDate)
    item.userData.unplayedItemCount?.let { userData.put("UnplayedItemCount", it) }
    item.userData.playedPercentage?.let { userData.put("PlayedPercentage", it) }
    obj.put("UserData", userData)

    val streams = org.json.JSONArray()
    for (stream in item.mediaStreams) {
        streams.put(embyMediaStreamToJson(stream))
    }
    obj.put("MediaStreams", streams)

    val sources = org.json.JSONArray()
    for (source in item.mediaSources) {
        val sourceObj = JSONObject()
            .put("Id", source.id)
            .put("Name", source.name)
            .put("Container", source.container)
            .put("Path", source.path)
            .put("DirectStreamUrl", source.directStreamUrl)
            .put("TranscodingUrl", source.transcodingUrl)
            .put("SupportsDirectPlay", source.supportsDirectPlay)
            .put("SupportsDirectStream", source.supportsDirectStream)
            .put("SupportsTranscoding", source.supportsTranscoding)
            .put("RunTimeTicks", source.runTimeTicks)
        source.defaultAudioIndex?.let { sourceObj.put("DefaultAudioStreamIndex", it) }
        source.defaultSubtitleIndex?.let { sourceObj.put("DefaultSubtitleStreamIndex", it) }
        source.bitrate?.let { sourceObj.put("Bitrate", it) }
        sourceObj.put("MediaStreams", org.json.JSONArray().apply {
            source.streams.forEach { put(embyMediaStreamToJson(it)) }
        })
        sourceObj.put("Chapters", org.json.JSONArray().apply {
            source.chapters.forEach {
                put(JSONObject().put("StartPositionTicks", it.startTicks).put("Name", it.name))
            }
        })
        sources.put(sourceObj)
    }
    obj.put("MediaSources", sources)
    obj.put("Chapters", org.json.JSONArray().apply {
        item.chapters.forEach {
            put(JSONObject().put("StartPositionTicks", it.startTicks).put("Name", it.name))
        }
    })
    return obj
}

private fun embyMediaStreamToJson(stream: EmbyMediaStream): JSONObject {
    val obj = JSONObject()
        .put("Index", stream.index)
        .put("Type", stream.type)
        .put("Codec", stream.codec)
        .put("Language", stream.language)
        .put("DisplayTitle", stream.displayTitle)
        .put("Title", stream.title)
        .put("IsExternal", stream.isExternal)
        .put("IsDefault", stream.isDefault)
        .put("IsForced", stream.isForced)
        .put("IsTextSubtitleStream", stream.isText)
        .put("DeliveryMethod", stream.deliveryMethod)
        .put("DeliveryUrl", stream.deliveryUrl)
        .put("VideoRange", stream.videoRange)
    stream.width?.let { obj.put("Width", it) }
    stream.height?.let { obj.put("Height", it) }
    stream.channels?.let { obj.put("Channels", it) }
    stream.bitRate?.let { obj.put("BitRate", it) }
    return obj
}

/** Feed ordering modes for the portrait Shorts feed. */
enum class ShortsFeedOrder(val label: String) {
    RECENTLY_ADDED("Recently added")
}

/** Sort modes available in the independent landscape video feed's sorting tab. */
enum class ShortsLandscapeFeedOrder(val key: String, val label: String, val shortLabel: String) {
    DATE_ADDED_NEWEST("date_added_newest", "Date added (newest)", "Newest"),
    DATE_ADDED_OLDEST("date_added_oldest", "Date added (oldest)", "Oldest"),
    RANDOM("random", "Random", "Random");

    companion object {
        fun fromKey(value: String?): ShortsLandscapeFeedOrder =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) }
                ?: DATE_ADDED_NEWEST
    }
}

/**
 * Pure feed ordering. Recently added Shorts come first, watched Shorts stay in
 * the feed so they can be watched again, and duplicate ids are never emitted
 * next to each other.
 */
object ShortsFeedSorter {
    fun sort(
        entries: List<ShortsIndexEntry>,
        order: ShortsFeedOrder = ShortsFeedOrder.RECENTLY_ADDED
    ): List<ShortsIndexEntry> {
        val unique = entries
            .filter { it.isShort && it.item.id.isNotBlank() }
            .distinctBy { it.item.id }
        return when (order) {
            ShortsFeedOrder.RECENTLY_ADDED -> unique.sortedWith(
                compareByDescending<ShortsIndexEntry> { recentKey(it) }
                    .thenByDescending { it.durationSeconds ?: 0.0 }
                    .thenBy { it.item.id }
            )
        }
    }

    private fun recentKey(entry: ShortsIndexEntry): String =
        entry.item.dateCreated.ifBlank { entry.item.premiereDate }.ifBlank { entry.item.endDate }

    /**
     * Sorts indexed entries as horizontal video candidates: every entry with
     * real width/height metadata where width > height (landscape orientation),
     * ordered by the landscape feed's active sort tab. Videos are identified
     * from the actual Emby stream dimensions, so 1080p, 720p, 480p and other
     * landscape resolutions are all included. Portrait Shorts are never
     * returned here, keeping the horizontal feed separate from the vertical
     * Shorts feed.
     *
     * Date added uses the Emby `DateCreated` value (falling back to
     * `PremiereDate`, `EndDate` and finally the local index timestamp). Random
     * is deterministic for a given [randomSeed] so repository updates never
     * reshuffle the feed under the user; requesting RANDOM again generates a
     * fresh seed.
     */
    fun sortLandscape(
        entries: List<ShortsIndexEntry>,
        aspectRatioThreshold: Double = ShortsClassifier.LANDSCAPE_DEFAULT_ASPECT_RATIO_THRESHOLD,
        order: ShortsLandscapeFeedOrder = ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST,
        randomSeed: Int = 0
    ): List<ShortsIndexEntry> {
        val threshold = ShortsClassifier.normalizeAspectThreshold(aspectRatioThreshold)
        val unique = entries
            .filter { entry ->
                val width = entry.width ?: return@filter false
                val height = entry.height ?: return@filter false
                width > height &&
                    width.toDouble() / height + 1e-9 >= threshold
            }
            .distinctBy { it.item.id }
        return when (order) {
            ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST -> unique.sortedWith(
                compareByDescending<ShortsIndexEntry> { landscapeDateKey(it).isNotBlank() }
                    .thenByDescending { landscapeDateKey(it) }
                    .thenByDescending { it.indexedAt }
                    .thenBy { it.item.id }
            )
            ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST -> unique.sortedWith(
                compareByDescending<ShortsIndexEntry> { landscapeDateKey(it).isNotBlank() }
                    .thenBy { landscapeDateKey(it) }
                    .thenByDescending { it.indexedAt }
                    .thenBy { it.item.id }
            )
            ShortsLandscapeFeedOrder.RANDOM -> unique.shuffled(Random(randomSeed))
        }
    }

    /** Normalized Emby date-added key (second precision) for deterministic sorting. */
    private fun landscapeDateKey(entry: ShortsIndexEntry): String =
        recentKey(entry).take(19)

    /**
     * Keep the current feed position across index updates or interruptions.
     * Returns the index of [currentItemId] when it still exists; otherwise the
     * clamped previous index, or 0.
     */
    fun resolvePosition(
        entries: List<ShortsIndexEntry>,
        currentItemId: String?,
        previousIndex: Int
    ): Int {
        if (entries.isEmpty()) return 0
        if (!currentItemId.isNullOrBlank()) {
            val index = entries.indexOfFirst { it.item.id == currentItemId }
            if (index >= 0) return index
        }
        return previousIndex.coerceIn(0, entries.lastIndex)
    }
}

/**
 * Randomizes a complete Shorts candidate collection for one feed session.
 *
 * The shuffle always operates on the full available collection (never on a
 * single page), removes duplicate item ids first, and guarantees that a new
 * order never exactly repeats the immediately previous order when at least
 * two videos are available.
 */
object ShortsFeedShuffler {
    private const val MAX_SHUFFLE_ATTEMPTS = 16

    fun uniqueCandidates(entries: List<ShortsIndexEntry>): List<ShortsIndexEntry> =
        entries
            .filter { it.item.id.isNotBlank() }
            .distinctBy { it.item.id }

    /**
     * Returns a fresh random order of [entries]. When [previousOrderIds]
     * equals the generated order and there are at least two unique entries,
     * another shuffle is attempted; a deterministic swap is used as a final
     * guarantee so the previous session order is never repeated.
     */
    fun shuffle(
        entries: List<ShortsIndexEntry>,
        previousOrderIds: List<String> = emptyList(),
        random: Random = Random.Default
    ): List<ShortsIndexEntry> {
        val unique = uniqueCandidates(entries)
        if (unique.size <= 1) return unique
        var ordered = unique.shuffled(random)
        var attempts = 0
        while (ordered.map { it.item.id } == previousOrderIds && attempts < MAX_SHUFFLE_ATTEMPTS) {
            ordered = unique.shuffled(random)
            attempts++
        }
        if (ordered.map { it.item.id } == previousOrderIds) {
            val swapped = ordered.toMutableList()
            val swapIndex = swapped.indexOfFirst { it.item.id != swapped[0].item.id }
            if (swapIndex > 0) {
                val first = swapped[0]
                swapped[0] = swapped[swapIndex]
                swapped[swapIndex] = first
            }
            ordered = swapped
        }
        return ordered
    }

    /**
     * Reconciles [orderIds] with the latest [candidates] without reshuffling:
     * known items keep their relative session order, removed items are
     * dropped, and newly indexed items are appended in candidate order.
     */
    fun applyOrder(
        candidates: List<ShortsIndexEntry>,
        orderIds: List<String>
    ): List<ShortsIndexEntry> {
        val unique = uniqueCandidates(candidates)
        if (unique.isEmpty()) return emptyList()
        val byId = unique.associateBy { it.item.id }
        val ordered = ArrayList<ShortsIndexEntry>(unique.size)
        val seen = HashSet<String>(unique.size)
        for (id in orderIds) {
            if (!seen.add(id)) continue
            val entry = byId[id] ?: continue
            ordered.add(entry)
        }
        for (entry in unique) {
            if (seen.add(entry.item.id)) ordered.add(entry)
        }
        return ordered
    }
}

/**
 * Holds the randomized order of one Shorts feed (vertical or horizontal) for
 * the active viewing session. Both feeds own separate instances, so one feed
 * can never overwrite the other's session state.
 *
 * - [beginSession] marks the next [refresh] as a fresh session shuffle.
 * - While the session is active, [refresh] keeps the established order stable
 *   across repository updates and only appends newly discovered items.
 * - [applyOrder] lets an explicit sort action replace the session order
 *   without disturbing playback in the other feed.
 */
class ShortsFeedShuffleSession(
    private val random: Random = Random.Default
) {
    var orderIds: List<String> = emptyList()
        private set
    var active: Boolean = false
        private set
    var pendingFreshShuffle: Boolean = false
        private set
    private var previousOrderIds: List<String> = emptyList()

    fun beginSession(
        candidates: List<ShortsIndexEntry>,
        previousOrderIds: List<String>
    ): List<ShortsIndexEntry> {
        active = true
        pendingFreshShuffle = true
        this.previousOrderIds = previousOrderIds
        return refresh(candidates)
    }

    /** Cancels a pending fresh shuffle when leaving before the feed loaded. */
    fun cancelPendingShuffle() {
        pendingFreshShuffle = false
        // A session that never produced an order must not keep persisting
        // default repository order while the screen is closed.
        if (orderIds.isEmpty()) active = false
    }

    /** Returns a freshly shuffled complete order, avoiding the previous one. */
    fun reshuffle(
        candidates: List<ShortsIndexEntry>,
        avoidOrderIds: List<String> = orderIds
    ): List<ShortsIndexEntry> {
        val unique = ShortsFeedShuffler.uniqueCandidates(candidates)
        if (unique.isEmpty()) {
            // An empty feed never discards the active session order; it is
            // restored when indexed videos become available again.
            pendingFreshShuffle = false
            return emptyList()
        }
        val shuffled = ShortsFeedShuffler.shuffle(unique, avoidOrderIds, random)
        orderIds = shuffled.map { it.item.id }
        active = true
        pendingFreshShuffle = false
        return shuffled
    }

    /** Replaces the active session order with an explicit sorted order. */
    fun applyOrder(candidates: List<ShortsIndexEntry>, entries: List<ShortsIndexEntry>): List<ShortsIndexEntry> {
        val unique = ShortsFeedShuffler.uniqueCandidates(candidates)
        if (unique.isEmpty()) {
            pendingFreshShuffle = false
            return emptyList()
        }
        val allowed = unique.map { it.item.id }.toSet()
        val order = ArrayList<String>(entries.size)
        val seen = HashSet<String>()
        for (entry in entries) {
            val id = entry.item.id
            if (id in allowed && seen.add(id)) order.add(id)
        }
        for (entry in unique) {
            if (seen.add(entry.item.id)) order.add(entry.item.id)
        }
        orderIds = order
        active = true
        pendingFreshShuffle = false
        return ShortsFeedShuffler.applyOrder(unique, order)
    }

    /**
     * Resolves the feed entries against the latest repository candidates.
     * Generates the fresh shuffle when it is still pending and candidates are
     * available; otherwise preserves the session order.
     */
    fun refresh(candidates: List<ShortsIndexEntry>): List<ShortsIndexEntry> {
        val unique = ShortsFeedShuffler.uniqueCandidates(candidates)
        if (!active) return unique
        if (pendingFreshShuffle) {
            if (unique.isEmpty()) return emptyList()
            return reshuffle(unique, previousOrderIds)
        }
        if (unique.isEmpty()) {
            // Keep orderIds intact across an empty repository snapshot so the
            // same session resumes in the same order when videos return.
            return emptyList()
        }
        val ordered = ShortsFeedShuffler.applyOrder(unique, orderIds)
        orderIds = ordered.map { it.item.id }
        return ordered
    }
}

/** Normalize an Emby date-ish string for deterministic display/sorting. */
fun String.shortDateLabel(): String {
    val value = trim()
    if (value.length < 10) return value
    return try {
        val year = value.substring(0, 4)
        val month = value.substring(5, 7)
        val day = value.substring(8, 10)
        "$year-$month-$day"
    } catch (_: Exception) {
        value
    }
}

/** Human-readable duration for Shorts metadata (e.g. "0:42"). */
fun formatShortDuration(seconds: Double?): String {
    val total = (seconds ?: return "").toLong().coerceAtLeast(0L)
    val minutes = total / 60L
    val secs = total % 60L
    return String.format(Locale.US, "%d:%02d", minutes, secs)
}

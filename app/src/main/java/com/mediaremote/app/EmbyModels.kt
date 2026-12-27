package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/** Result wrapper used by the repository and view models. */
sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class Error(
        val code: String,
        val message: String,
        val status: Int = 0,
        val unauthorized: Boolean = status == 401
    ) : ApiResult<Nothing>

    val isSuccess: Boolean get() = this is Success

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): Error? = this as? Error
}

/** Emby server identity returned by GET /System/Info/Public. */
data class EmbyServerInfo(
    val id: String,
    val name: String,
    val url: String,
    val version: String = "",
    val isStandalone: Boolean = false,
    val platform: String = ""
) {
    val serverTypeLabel: String
        get() = if (isStandalone) {
            if (platform.equals("android", true)) "Standalone Server (Android)" else "Standalone Server"
        } else "Emby Server"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("url", url)
        .put("version", version)
        .put("isStandalone", isStandalone)
        .put("platform", platform)

    companion object {
        fun fromJson(obj: JSONObject?): EmbyServerInfo? {
            obj ?: return null
            val id = obj.str("Id").ifBlank { obj.str("id") }
            val name = obj.str("ServerName").ifBlank { obj.str("Name") }.ifBlank { obj.str("name") }
            val url = obj.str("url").ifBlank { obj.str("Url") }
            if (id.isBlank() || name.isBlank()) return null
            val product = obj.str("ProductName").ifBlank { obj.str("productName") }
            val type = obj.str("ServerType").ifBlank { obj.str("serverType") }
            val standalone = obj.optBoolean("isStandalone", false) ||
                product.contains("Standalone", ignoreCase = true) ||
                type.equals("standalone", ignoreCase = true)
            return EmbyServerInfo(
                id, name, url, obj.str("Version").ifBlank { obj.str("version") },
                standalone, obj.str("Platform").ifBlank { obj.str("platform") }
            )
        }
    }
}

/** Non-secret metadata for a saved Emby profile (server + last user). */
data class EmbyProfile(
    val key: String,
    val serverUrl: String,
    val serverName: String,
    val serverId: String,
    val serverVersion: String,
    val userId: String,
    val userName: String,
    val hasSession: Boolean,
    val lastUsedAt: Long,
    val lastConnectedAt: Long = 0L,
    val isLocalServer: Boolean = false,
    val isStandalone: Boolean = false
) {
    val serverTypeLabel: String
        get() = if (isStandalone || isLocalServer) "Standalone Server" else "Emby Server"
    val serverDisplayName: String get() = serverName.ifBlank { hostOf(serverUrl) }

    companion object {
        fun fromJson(obj: JSONObject): EmbyProfile = EmbyProfile(
            key = obj.str("key"),
            serverUrl = obj.str("serverUrl"),
            serverName = obj.str("serverName"),
            serverId = obj.str("serverId"),
            serverVersion = obj.str("serverVersion"),
            userId = obj.str("userId"),
            userName = obj.str("userName"),
            hasSession = obj.optBoolean("hasSession", false),
            lastUsedAt = obj.optLong("lastUsedAt"),
            lastConnectedAt = obj.optLong("lastConnectedAt"),
            isLocalServer = obj.optBoolean("isLocalServer", false),
            isStandalone = obj.optBoolean("isStandalone", false)
        )

        fun hostOf(url: String): String = try {
            URI(url).host ?: url
        } catch (_: Exception) {
            url
        }
    }
}

data class EmbyUser(
    val id: String,
    val name: String,
    val primaryImageTag: String = ""
) {
    companion object {
        fun fromJson(obj: JSONObject?): EmbyUser? {
            obj ?: return null
            val id = obj.str("Id")
            if (id.isBlank()) return null
            return EmbyUser(id, obj.str("Name"), obj.str("PrimaryImageTag"))
        }
    }
}

data class NameId(val id: String, val name: String) {
    companion object {
        fun listFromJson(array: JSONArray?): List<NameId> {
            if (array == null) return emptyList()
            val result = mutableListOf<NameId>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.str("Id")
                val name = obj.str("Name")
                if (id.isNotBlank() || name.isNotBlank()) result.add(NameId(id, name))
            }
            return result
        }
    }
}

/** Progress / watched / favorite state for the current user. */
data class EmbyUserData(
    val playbackPositionTicks: Long = 0L,
    val played: Boolean = false,
    val favorite: Boolean = false,
    val unplayedItemCount: Int? = null,
    val playedPercentage: Double? = null,
    val playCount: Int = 0,
    val lastPlayedDate: String = ""
) {
    val hasProgress: Boolean get() = playbackPositionTicks > 0L && !played

    companion object {
        fun fromJson(obj: JSONObject?): EmbyUserData {
            obj ?: return EmbyUserData()
            return EmbyUserData(
                playbackPositionTicks = obj.optLong("PlaybackPositionTicks", 0L),
                played = obj.optBoolean("Played", false),
                favorite = obj.optBoolean("IsFavorite", false),
                unplayedItemCount = if (obj.has("UnplayedItemCount") && !obj.isNull("UnplayedItemCount")) {
                    obj.optInt("UnplayedItemCount")
                } else null,
                playedPercentage = if (obj.has("PlayedPercentage") && !obj.isNull("PlayedPercentage")) {
                    obj.optDouble("PlayedPercentage")
                } else null,
                playCount = obj.optInt("PlayCount", 0),
                lastPlayedDate = obj.str("LastPlayedDate")
            )
        }
    }
}

data class EmbyMediaStream(
    val index: Int,
    val type: String,
    val codec: String,
    val language: String,
    val displayTitle: String,
    val title: String,
    val isExternal: Boolean,
    val isDefault: Boolean,
    val isForced: Boolean,
    val isText: Boolean,
    val deliveryMethod: String,
    val deliveryUrl: String,
    val width: Int?,
    val height: Int?,
    val channels: Int?,
    val bitRate: Int?,
    val videoRange: String
) {
    companion object {
        fun fromJson(obj: JSONObject): EmbyMediaStream = EmbyMediaStream(
            index = obj.optInt("Index", -1),
            type = obj.str("Type"),
            codec = obj.str("Codec"),
            language = obj.str("Language"),
            displayTitle = obj.str("DisplayTitle"),
            title = obj.str("Title"),
            isExternal = obj.optBoolean("IsExternal", false),
            isDefault = obj.optBoolean("IsDefault", false),
            isForced = obj.optBoolean("IsForced", false),
            isText = obj.optBoolean("IsTextSubtitleStream", false),
            deliveryMethod = obj.str("DeliveryMethod"),
            deliveryUrl = obj.str("DeliveryUrl"),
            width = optIntOrNull(obj, "Width"),
            height = optIntOrNull(obj, "Height"),
            channels = optIntOrNull(obj, "Channels"),
            bitRate = optIntOrNull(obj, "BitRate"),
            videoRange = obj.str("VideoRange")
        )

        fun listFromJson(array: JSONArray?): List<EmbyMediaStream> {
            if (array == null) return emptyList()
            val list = mutableListOf<EmbyMediaStream>()
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { list.add(fromJson(it)) }
            }
            return list
        }
    }
}

data class EmbyChapter(val startTicks: Long, val name: String) {
    val startMs: Long get() = startTicks / 10_000L

    companion object {
        fun listFromJson(array: JSONArray?): List<EmbyChapter> {
            if (array == null) return emptyList()
            val list = mutableListOf<EmbyChapter>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                list.add(EmbyChapter(obj.optLong("StartPositionTicks", 0L), obj.str("Name")))
            }
            return list
        }
    }
}

data class EmbyMediaSource(
    val id: String,
    val name: String,
    val container: String,
    val path: String,
    val directStreamUrl: String,
    val transcodingUrl: String,
    val supportsDirectPlay: Boolean,
    val supportsDirectStream: Boolean,
    val supportsTranscoding: Boolean,
    val defaultAudioIndex: Int?,
    val defaultSubtitleIndex: Int?,
    val runTimeTicks: Long,
    val bitrate: Int?,
    val streams: List<EmbyMediaStream>,
    val chapters: List<EmbyChapter>
) {
    companion object {
        fun fromJson(obj: JSONObject): EmbyMediaSource = EmbyMediaSource(
            id = obj.str("Id"),
            name = obj.str("Name"),
            container = obj.str("Container"),
            path = obj.str("Path"),
            directStreamUrl = obj.str("DirectStreamUrl"),
            transcodingUrl = obj.str("TranscodingUrl"),
            supportsDirectPlay = obj.optBoolean("SupportsDirectPlay", false),
            supportsDirectStream = obj.optBoolean("SupportsDirectStream", false),
            supportsTranscoding = obj.optBoolean("SupportsTranscoding", false),
            defaultAudioIndex = if (obj.has("DefaultAudioStreamIndex") && !obj.isNull("DefaultAudioStreamIndex")) {
                obj.optInt("DefaultAudioStreamIndex")
            } else null,
            defaultSubtitleIndex = if (obj.has("DefaultSubtitleStreamIndex") && !obj.isNull("DefaultSubtitleStreamIndex")) {
                obj.optInt("DefaultSubtitleStreamIndex")
            } else null,
            runTimeTicks = obj.optLong("RunTimeTicks", 0L),
            bitrate = optIntOrNull(obj, "Bitrate"),
            streams = EmbyMediaStream.listFromJson(obj.optJSONArray("MediaStreams")),
            chapters = EmbyChapter.listFromJson(obj.optJSONArray("Chapters"))
        )

        fun listFromJson(array: JSONArray?): List<EmbyMediaSource> {
            if (array == null) return emptyList()
            val list = mutableListOf<EmbyMediaSource>()
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { list.add(fromJson(it)) }
            }
            return list
        }
    }
}

/** A BaseItemDto from Emby (movie, series, season, episode, album, artist, audio...). */
data class EmbyItem(
    val id: String,
    val name: String,
    val type: String,
    val mediaType: String,
    val collectionType: String,
    val overview: String,
    val productionYear: Int?,
    val premiereDate: String,
    val runTimeTicks: Long,
    val communityRating: Float?,
    val criticRating: Float?,
    val officialRating: String,
    val genres: List<String>,
    val taglines: List<String>,
    val indexNumber: Int?,
    val parentIndexNumber: Int?,
    val parentId: String,
    val seriesId: String,
    val seriesName: String,
    val seasonId: String,
    val seasonName: String,
    val albumId: String,
    val albumName: String,
    val albumArtist: String,
    val artists: List<NameId>,
    val studios: List<String>,
    val isFolder: Boolean,
    val childCount: Int?,
    val userData: EmbyUserData,
    val imageTags: Map<String, String>,
    val backdropTags: List<String>,
    val parentBackdropItemId: String,
    val parentBackdropTags: List<String>,
    val primaryImageAspectRatio: Double?,
    val width: Int?,
    val height: Int?,
    val container: String,
    val videoCodec: String,
    val audioCodec: String,
    val status: String,
    val endDate: String,
    val seriesPrimaryImageTag: String,
    val parentThumbItemId: String,
    val parentThumbImageTag: String,
    val dateCreated: String,
    val mediaSources: List<EmbyMediaSource>,
    val mediaStreams: List<EmbyMediaStream>,
    val chapters: List<EmbyChapter>
) {
    val progressFraction: Float
        get() {
            val total = runTimeTicks
            val pos = userData.playbackPositionTicks
            if (total <= 0L || pos <= 0L) return 0f
            return (pos.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    val isPlayable: Boolean
        get() = type.equals("Movie", true) || type.equals("Episode", true) ||
            type.equals("Audio", true) || type.equals("Video", true) ||
            type.equals("MusicVideo", true) || type.equals("Trailer", true) ||
            mediaType.equals("Video", true) || mediaType.equals("Audio", true)

    val isSeries: Boolean get() = type.equals("Series", true)
    val isSeason: Boolean get() = type.equals("Season", true)
    val isEpisode: Boolean get() = type.equals("Episode", true)
    val isAudio: Boolean get() = type.equals("Audio", true) || mediaType.equals("Audio", true)
    val isAlbum: Boolean get() = type.equals("MusicAlbum", true)
    val isArtist: Boolean get() = type.equals("MusicArtist", true)

    val releaseYear: String get() = productionYear?.toString().orEmpty()

    val runtimeText: String get() = EmbyFormat.formatTicks(runTimeTicks)

    /** Episode label such as "S01E02", or null for non-episodes. */
    val episodeLabel: String?
        get() {
            if (!isEpisode) return null
            val season = parentIndexNumber
            val episode = indexNumber
            return when {
                season != null && episode != null -> String.format(Locale.US, "S%02dE%02d", season, episode)
                episode != null -> "Episode $episode"
                else -> null
            }
        }

    /** Short metadata subtitle used on cards/details. */
    val subtitleText: String
        get() {
            val parts = mutableListOf<String>()
            episodeLabel?.let { parts.add(it) }
            if (productionYear != null && productionYear > 0) parts.add(productionYear.toString())
            if (!isAudio && runTimeTicks > 0) {
                val formatted = EmbyFormat.formatTicks(runTimeTicks)
                if (formatted.isNotBlank()) parts.add(formatted)
            }
            if (officialRating.isNotBlank()) parts.add(officialRating)
            if (communityRating != null && communityRating > 0f) {
                parts.add(String.format(Locale.US, "%.1f", communityRating))
            }
            return parts.joinToString(" · ")
        }

    companion object {
        fun fromJson(obj: JSONObject?): EmbyItem? {
            obj ?: return null
            val id = obj.str("Id")
            if (id.isBlank()) return null
            val imageTags = mutableMapOf<String, String>()
            obj.optJSONObject("ImageTags")?.let { tags ->
                val keys = tags.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = tags.str(key)
                    if (value.isNotBlank()) imageTags[key] = value
                }
            }
            val backdropTags = mutableListOf<String>()
            obj.optJSONArray("BackdropImageTags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "")
                    if (value.isNotBlank()) backdropTags.add(value)
                }
            }
            val parentBackdropTags = mutableListOf<String>()
            obj.optJSONArray("ParentBackdropImageTags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "")
                    if (value.isNotBlank()) parentBackdropTags.add(value)
                }
            }
            val genres = mutableListOf<String>()
            obj.optJSONArray("Genres")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "")
                    if (value.isNotBlank()) genres.add(value)
                }
            }
            val taglines = mutableListOf<String>()
            obj.optJSONArray("Taglines")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "")
                    if (value.isNotBlank()) taglines.add(value)
                }
            }
            val studios = mutableListOf<String>()
            obj.optJSONArray("Studios")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optJSONObject(i)?.str("Name").orEmpty()
                    if (value.isNotBlank()) studios.add(value)
                }
            }
            val type = obj.str("Type")
            val mediaType = obj.str("MediaType")
            val sources = EmbyMediaSource.listFromJson(obj.optJSONArray("MediaSources"))
            val streams = EmbyMediaStream.listFromJson(obj.optJSONArray("MediaStreams"))
            val chapters = EmbyChapter.listFromJson(obj.optJSONArray("Chapters"))
            return EmbyItem(
                id = id,
                name = obj.str("Name").ifBlank { "Untitled" },
                type = type,
                mediaType = mediaType,
                collectionType = obj.str("CollectionType"),
                overview = obj.str("Overview"),
                productionYear = optIntOrNull(obj, "ProductionYear")?.takeIf { it > 0 },
                premiereDate = obj.str("PremiereDate"),
                runTimeTicks = obj.optLong("RunTimeTicks", 0L),
                communityRating = optFloatOrNull(obj, "CommunityRating"),
                criticRating = optFloatOrNull(obj, "CriticRating"),
                officialRating = obj.str("OfficialRating"),
                genres = genres,
                taglines = taglines,
                indexNumber = optIntOrNull(obj, "IndexNumber")?.takeIf { it > 0 },
                parentIndexNumber = optIntOrNull(obj, "ParentIndexNumber")?.takeIf { it >= 0 },
                parentId = obj.str("ParentId"),
                seriesId = obj.str("SeriesId"),
                seriesName = obj.str("SeriesName"),
                seasonId = obj.str("SeasonId"),
                seasonName = obj.str("SeasonName"),
                albumId = obj.str("AlbumId"),
                albumName = obj.str("Album"),
                albumArtist = obj.str("AlbumArtist"),
                artists = NameId.listFromJson(obj.optJSONArray("ArtistItems")),
                studios = studios,
                isFolder = obj.optBoolean("IsFolder", false),
                childCount = optIntOrNull(obj, "ChildCount") ?: optIntOrNull(obj, "RecursiveItemCount"),
                userData = EmbyUserData.fromJson(obj.optJSONObject("UserData")),
                imageTags = imageTags,
                backdropTags = backdropTags,
                parentBackdropItemId = obj.str("ParentBackdropItemId"),
                parentBackdropTags = parentBackdropTags,
                primaryImageAspectRatio = optDoubleOrNull(obj, "PrimaryImageAspectRatio"),
                width = optIntOrNull(obj, "Width"),
                height = optIntOrNull(obj, "Height"),
                container = obj.str("Container"),
                videoCodec = obj.str("VideoCodec"),
                audioCodec = obj.str("AudioCodec"),
                status = obj.str("Status"),
                endDate = obj.str("EndDate"),
                seriesPrimaryImageTag = obj.str("SeriesPrimaryImageTag"),
                parentThumbItemId = obj.str("ParentThumbItemId"),
                parentThumbImageTag = obj.str("ParentThumbImageTag"),
                dateCreated = obj.str("DateCreated"),
                mediaSources = sources,
                mediaStreams = streams,
                chapters = chapters
            )
        }

        fun listFromJson(array: JSONArray?): List<EmbyItem> {
            if (array == null) return emptyList()
            val list = mutableListOf<EmbyItem>()
            for (i in 0 until array.length()) {
                fromJson(array.optJSONObject(i))?.let { list.add(it) }
            }
            return list
        }
    }
}

data class EmbyPagedResult(
    val items: List<EmbyItem>,
    val totalRecordCount: Int,
    val startIndex: Int
) {
    val hasMore: Boolean
        get() = totalRecordCount > 0 && (startIndex + items.size) < totalRecordCount

    companion object {
        fun fromQueryResult(obj: JSONObject?): EmbyPagedResult {
            obj ?: return EmbyPagedResult(emptyList(), 0, 0)
            val items = EmbyItem.listFromJson(obj.optJSONArray("Items"))
            val total = obj.optInt("TotalRecordCount", items.size)
            return EmbyPagedResult(items, total, obj.optInt("StartIndex", 0))
        }

        fun fromItemsArray(array: JSONArray?): EmbyPagedResult {
            val items = EmbyItem.listFromJson(array)
            return EmbyPagedResult(items, items.size, 0)
        }
    }
}

/** Server-provided Home screen section descriptor (GET Users/{id}/HomeSections). */
data class EmbyHomeSectionDescriptor(
    val id: String,
    val name: String,
    val sectionType: String,
    val collectionType: String,
    val viewType: String,
    val scrollDirection: String,
    val randomSeed: Long?
) {
    companion object {
        fun listFromJson(array: JSONArray?): List<EmbyHomeSectionDescriptor> {
            if (array == null) return emptyList()
            val list = mutableListOf<EmbyHomeSectionDescriptor>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.str("Id")
                val name = obj.str("Name")
                if (id.isBlank() || name.isBlank()) continue
                list.add(
                    EmbyHomeSectionDescriptor(
                        id = id,
                        name = name,
                        sectionType = obj.str("SectionType"),
                        collectionType = obj.str("CollectionType"),
                        viewType = obj.str("ViewType"),
                        scrollDirection = obj.str("ScrollDirection"),
                        randomSeed = if (obj.has("RandomSeed") && !obj.isNull("RandomSeed")) {
                            obj.optLong("RandomSeed")
                        } else null
                    )
                )
            }
            return list
        }
    }
}

data class EmbyHomeSection(
    val id: String,
    val title: String,
    val type: String,
    val viewType: String,
    val items: List<EmbyItem>,
    val fromServer: Boolean
)

/** A media item plus optional parent context used for stable UI keys. */
data class EmbyRelated(val label: String, val items: List<EmbyItem>)

/** Filter choices available for a library (real server metadata or derived from loaded items). */
data class EmbyLibraryFilters(
    val genres: List<String> = emptyList(),
    val years: List<Int> = emptyList()
)

/**
 * Query parameters for GET /Users/{userId}/Items. Field names mirror the
 * generated ItemsServiceApi query parameters documented in the REA research.
 */
data class ItemQuery(
    val parentId: String? = null,
    val includeItemTypes: List<String> = emptyList(),
    val excludeItemTypes: List<String> = emptyList(),
    val recursive: Boolean? = null,
    val sortBy: List<String> = emptyList(),
    val sortOrder: String? = null,
    val startIndex: Int? = null,
    val limit: Int? = null,
    val searchTerm: String? = null,
    val fields: List<String> = DEFAULT_FIELDS,
    val filters: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val years: List<Int> = emptyList(),
    val artistIds: List<String> = emptyList(),
    val albumIds: List<String> = emptyList(),
    val isPlayed: Boolean? = null,
    val isFavorite: Boolean? = null,
    val enableImages: Boolean = true,
    val enableUserData: Boolean = true,
    val imageTypeLimit: Int = 1,
    val enableImageTypes: List<String> = listOf("Primary", "Backdrop", "Thumb", "Logo"),
    val enableTotalRecordCount: Boolean = true,
    val collapseBoxSetItems: Boolean? = null
) {
    fun toParams(): List<Pair<String, String>> {
        val params = mutableListOf<Pair<String, String>>()
        fun add(key: String, value: String) {
            if (value.isNotBlank()) params.add(key to value)
        }
        params.add("Fields" to fields.joinToString(","))
        params.add("EnableImages" to enableImages.toString())
        params.add("EnableUserData" to enableUserData.toString())
        params.add("ImageTypeLimit" to imageTypeLimit.toString())
        add("EnableImageTypes", enableImageTypes.joinToString(","))
        params.add("EnableTotalRecordCount" to enableTotalRecordCount.toString())
        parentId?.takeIf { it.isNotBlank() }?.let { add("ParentId", it) }
        add("IncludeItemTypes", includeItemTypes.joinToString(","))
        add("ExcludeItemTypes", excludeItemTypes.joinToString(","))
        recursive?.let { params.add("Recursive" to it.toString()) }
        add("SortBy", sortBy.joinToString(","))
        add("SortOrder", sortOrder ?: "")
        startIndex?.let { params.add("StartIndex" to it.toString()) }
        limit?.let { params.add("Limit" to it.toString()) }
        searchTerm?.takeIf { it.isNotBlank() }?.let { add("SearchTerm", it) }
        add("Filters", filters.joinToString(","))
        add("Genres", genres.joinToString(","))
        add("Years", years.joinToString(","))
        add("ArtistIds", artistIds.joinToString(","))
        add("AlbumIds", albumIds.joinToString(","))
        isPlayed?.let { params.add("IsPlayed" to it.toString()) }
        isFavorite?.let { params.add("IsFavorite" to it.toString()) }
        collapseBoxSetItems?.let { params.add("CollapseBoxSetItems" to it.toString()) }
        return params
    }

    companion object {
        val DEFAULT_FIELDS = listOf(
            "Overview", "ProductionYear", "PremiereDate", "RunTimeTicks",
            "CommunityRating", "CriticRating", "OfficialRating", "Genres", "Taglines",
            "SeriesId", "SeriesName", "SeasonId", "SeasonName", "SeriesPrimaryImageTag",
            "ParentThumbItemId", "ParentThumbImageTag", "ParentBackdropItemId",
            "ParentBackdropImageTags", "PrimaryImageAspectRatio", "Status", "EndDate",
            "MediaSources", "MediaStreams", "Chapters", "IndexNumber", "ParentIndexNumber",
            "Album", "AlbumId", "AlbumArtist", "ArtistItems", "ChildCount",
            "RecursiveItemCount", "Width", "Height", "Container", "VideoCodec",
            "AudioCodec", "DateCreated", "IsFolder", "Path"
        )

        /** Minimal fields for lightweight rows such as continue watching. */
        val CARD_FIELDS = listOf(
            "Overview", "ProductionYear", "PremiereDate", "RunTimeTicks",
            "CommunityRating", "OfficialRating", "Genres", "SeriesId", "SeriesName",
            "SeasonId", "SeasonName", "SeriesPrimaryImageTag", "ParentThumbItemId",
            "ParentThumbImageTag", "ParentBackdropItemId", "ParentBackdropImageTags",
            "PrimaryImageAspectRatio", "Status", "EndDate", "IndexNumber",
            "ParentIndexNumber", "Album", "AlbumId", "AlbumArtist", "ArtistItems",
            "ChildCount", "Width", "Height", "Container", "IsFolder"
        )
    }
}

/** URL and text helpers shared across UI, repository and unit tests. */
object EmbyFormat {
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun buildUrl(serverUrl: String, path: String, params: List<Pair<String, String>> = emptyList()): String {
        val base = serverUrl.trimEnd('/')
        val suffix = if (params.isEmpty()) "" else "?" + params.joinToString("&") { (k, v) ->
            "${encode(k)}=${encode(v)}"
        }
        return base + path + suffix
    }

    fun jointServerUrl(baseUrl: String, path: String): String {
        if (path.startsWith("http://", true) || path.startsWith("https://", true)) return path
        return baseUrl.trimEnd('/') + "/" + path.trimStart('/')
    }

    fun itemImageUrl(
        serverUrl: String,
        itemId: String,
        type: String = "Primary",
        tag: String? = null,
        index: Int = 0,
        maxWidth: Int = 320,
        quality: Int = 90
    ): String? {
        val id = itemId.trim()
        if (id.isBlank()) return null
        val safeType = type.trim().ifBlank { "Primary" }
        val path = if (index > 0 || safeType.equals("Backdrop", true)) {
            "/Items/${encode(id)}/Images/${encode(safeType)}/${index.coerceAtLeast(0)}"
        } else {
            "/Items/${encode(id)}/Images/${encode(safeType)}"
        }
        val params = mutableListOf<Pair<String, String>>()
        if (!tag.isNullOrBlank()) params.add("tag" to tag.trim())
        params.add("maxWidth" to maxWidth.coerceIn(32, 2000).toString())
        params.add("quality" to quality.coerceIn(50, 100).toString())
        return buildUrl(serverUrl, path, params)
    }

    fun userImageUrl(serverUrl: String, userId: String, tag: String?, maxWidth: Int = 160): String? {
        if (userId.isBlank()) return null
        val params = mutableListOf<Pair<String, String>>()
        if (!tag.isNullOrBlank()) params.add("tag" to tag)
        params.add("maxWidth" to maxWidth.coerceIn(32, 1000).toString())
        return buildUrl(serverUrl, "/Users/${encode(userId)}/Images/Primary", params)
    }

    fun formatTicks(ticks: Long): String {
        if (ticks <= 0L) return ""
        val totalMinutes = ticks / 600_000_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            else -> "${minutes}m"
        }
    }

    fun formatPlaybackTime(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    fun formatResolution(width: Int?, height: Int?): String {
        if (width == null || height == null || width <= 0 || height <= 0) return ""
        return when {
            width >= 3800 || height >= 2100 -> "4K"
            width >= 1900 || height >= 1000 -> "1080p"
            width >= 1260 || height >= 700 -> "720p"
            width >= 840 || height >= 460 -> "480p"
            else -> "${width}×${height}"
        }
    }

    fun displayCodec(codec: String): String = when (codec.lowercase(Locale.US)) {
        "h264", "avc", "avc1" -> "H.264"
        "hevc", "h265", "hev1", "hvc1" -> "HEVC"
        "vp9" -> "VP9"
        "av1" -> "AV1"
        "aac" -> "AAC"
        "ac3" -> "AC3"
        "eac3" -> "EAC3"
        "truehd" -> "TrueHD"
        "dts" -> "DTS"
        "flac" -> "FLAC"
        "mp3" -> "MP3"
        "opus" -> "Opus"
        "srt", "subrip" -> "SRT"
        "vtt", "webvtt" -> "VTT"
        "ass", "ssa" -> "ASS"
        "pgs" -> "PGS"
        else -> codec.uppercase(Locale.US)
    }
}

// ---------------------------------------------------------------------------
// org.json helpers (defensive against JSONObject.NULL and malformed values)
// ---------------------------------------------------------------------------

fun JSONObject.str(key: String): String {
    if (!has(key) || isNull(key)) return ""
    val value = opt(key) ?: return ""
    return if (value is String) value else value.toString()
}

fun optIntOrNull(obj: JSONObject, key: String): Int? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return when (val value = obj.opt(key)) {
        is Int -> value
        is Long -> value.toInt()
        is Double -> value.toInt()
        is Number -> value.toInt()
        else -> obj.optString(key, "").toIntOrNull()
    }
}

fun optFloatOrNull(obj: JSONObject, key: String): Float? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return when (val value = obj.opt(key)) {
        is Number -> value.toFloat()
        else -> obj.optString(key, "").toFloatOrNull()
    }
}

fun optDoubleOrNull(obj: JSONObject, key: String): Double? {
    if (!obj.has(key) || obj.isNull(key)) return null
    return when (val value = obj.opt(key)) {
        is Number -> value.toDouble()
        else -> obj.optString(key, "").toDoubleOrNull()
    }
}

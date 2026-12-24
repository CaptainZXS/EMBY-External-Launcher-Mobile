package com.mediaremote.app.ui

import com.mediaremote.app.EmbyItem
import com.mediaremote.app.EmbyProfile
import com.mediaremote.app.EmbySession
import com.mediaremote.app.EmbyUser
import com.mediaremote.app.EmbyUserData
import com.mediaremote.app.NavCustomizationRules
import com.mediaremote.app.NavigationUiState
import com.mediaremote.app.SessionState
import com.mediaremote.app.ShortsIndexEntry
import org.json.JSONObject

/** Deterministic fake data for Compose previews; never used by production flows. */
internal fun previewEmbyItem(
    id: String,
    name: String,
    type: String = "Video",
    collectionType: String = "",
    overview: String = "",
    productionYear: Int? = 2024,
    runtimeSeconds: Int = 180,
    seriesName: String = "",
    season: Int? = null,
    episode: Int? = null,
    userData: EmbyUserData = EmbyUserData()
): EmbyItem {
    val json = JSONObject()
        .put("Id", id)
        .put("Name", name)
        .put("Type", type)
        .put("MediaType", if (type.equals("Audio", true)) "Audio" else "Video")
        .put("CollectionType", collectionType)
        .put("Overview", overview)
        .put("RunTimeTicks", runtimeSeconds.coerceAtLeast(0) * 10_000_000L)
    if (productionYear != null) json.put("ProductionYear", productionYear)
    if (seriesName.isNotBlank()) json.put("SeriesName", seriesName)
    if (season != null) json.put("ParentIndexNumber", season)
    if (episode != null) json.put("IndexNumber", episode)
    if (userData != EmbyUserData()) {
        json.put(
            "UserData",
            JSONObject()
                .put("PlaybackPositionTicks", userData.playbackPositionTicks)
                .put("Played", userData.played)
                .put("IsFavorite", userData.favorite)
                .put("PlayCount", userData.playCount)
        )
    }
    return requireNotNull(EmbyItem.fromJson(json))
}

internal fun previewShortsEntry(
    id: String,
    name: String,
    overview: String = "A quick vertical video from the sample Emby library.",
    durationSeconds: Double = 42.0,
    libraryName: String = "Home Videos"
): ShortsIndexEntry = ShortsIndexEntry(
    item = previewEmbyItem(
        id = id,
        name = name,
        type = "Video",
        overview = overview,
        runtimeSeconds = durationSeconds.toInt(),
        userData = EmbyUserData(favorite = false)
    ),
    libraryId = "lib-home-videos",
    libraryName = libraryName,
    sourceFingerprint = "preview-$id",
    metadataResolved = true,
    width = 1080,
    height = 1920,
    aspectRatio = 1920.0 / 1080.0,
    durationSeconds = durationSeconds,
    isShort = true,
    reason = "portrait_short",
    indexedAt = 1_700_000_000_000L
)

internal fun previewLibraryViews(): List<EmbyItem> = listOf(
    previewEmbyItem("lib-movies", "Movies", type = "CollectionFolder", collectionType = "movies"),
    previewEmbyItem("lib-tv", "TV Shows", type = "CollectionFolder", collectionType = "tvshows"),
    previewEmbyItem("lib-home-videos", "Home Videos", type = "CollectionFolder", collectionType = "homevideos")
)

internal fun previewNavigationState(): NavigationUiState {
    val entries = NavCustomizationRules.defaultEntries()
    return NavigationUiState(
        entries = entries,
        visible = NavCustomizationRules.visible(entries),
        libraries = previewLibraryViews(),
        librariesLoading = false
    )
}

internal fun previewActiveSession(): SessionState.Active {
    val session = EmbySession(
        profileKey = "server-demo|user-alex",
        serverUrl = "http://192.168.0.20:8096",
        accessToken = "preview-token",
        userId = "user-alex",
        userName = "Alex Morgan",
        serverId = "server-demo",
        serverName = "Home Emby Server",
        serverVersion = "4.8.10.0"
    )
    val profile = EmbyProfile(
        key = session.profileKey,
        serverUrl = session.serverUrl,
        serverName = session.serverName,
        serverId = session.serverId,
        serverVersion = session.serverVersion,
        userId = session.userId,
        userName = session.userName,
        hasSession = true,
        lastUsedAt = 1_700_000_000_000L
    )
    return SessionState.Active(
        session = session,
        user = EmbyUser(id = session.userId, name = session.userName),
        profiles = listOf(profile),
        serverName = session.serverName,
        serverVersion = session.serverVersion
    )
}

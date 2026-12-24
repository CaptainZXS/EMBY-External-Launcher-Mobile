package com.mediaremote.app

/**
 * Pure library interaction rules shared by the Compose library grid/list,
 * Home rows, Search, and the JVM unit tests.
 *
 * Behaviour:
 * - Folders / collection folders are browsed.
 * - Playable media (video or audio) starts playback immediately.
 * - Everything else (series, seasons, albums, artists, ...) opens its details.
 */
enum class LibraryItemAction {
    OPEN_FOLDER,
    PLAY,
    OPEN_DETAILS
}

fun isBrowsableFolder(item: EmbyItem): Boolean =
    item.isFolder && item.type !in setOf("Series", "Season", "MusicAlbum", "MusicArtist")

/** True for Emby user views / collection folders (the entries shown in My Media). */
fun isLibraryEntry(item: EmbyItem): Boolean =
    item.type.equals("CollectionFolder", true) ||
        item.type.equals("UserView", true) ||
        (item.isFolder && item.collectionType.isNotBlank())

object LibraryInteractionRules {
    private val videoFirstCollectionOrder = listOf(
        "movies",
        "tvshows",
        "homevideos",
        "musicvideos",
        "mixed",
        "folders",
        "boxsets"
    )

    fun actionFor(item: EmbyItem): LibraryItemAction = when {
        isBrowsableFolder(item) && !isLibraryEntry(item) -> LibraryItemAction.OPEN_FOLDER
        item.isPlayable -> LibraryItemAction.PLAY
        else -> LibraryItemAction.OPEN_DETAILS
    }

    /**
     * Build a playback queue from the currently visible media list so next /
     * previous controls keep working for episodes and album tracks without
     * opening the details page first.
     */
    fun playbackQueueFor(item: EmbyItem, visibleItems: List<EmbyItem>): List<String> {
        if (!item.isPlayable) return emptyList()
        val siblings = when {
            item.isEpisode && item.seriesId.isNotBlank() -> visibleItems.filter { candidate ->
                candidate.isEpisode &&
                    candidate.seriesId == item.seriesId &&
                    (item.seasonId.isBlank() || candidate.seasonId.isBlank() || candidate.seasonId == item.seasonId)
            }
            item.isAudio && item.albumId.isNotBlank() -> visibleItems.filter { candidate ->
                candidate.isAudio && candidate.albumId == item.albumId
            }
            else -> listOf(item)
        }
        val ordered = buildList {
            if (siblings.none { it.id == item.id }) add(item.id)
            siblings.forEach { add(it.id) }
        }.distinct()
        return if (item.id in ordered) ordered else listOf(item.id) + ordered
    }

    /**
     * Pick the library whose contents are shown first when the Library tab
     * opens. Video libraries win over music/books so users see media
     * immediately instead of a folder-only landing page.
     */
    fun defaultLibraryViewId(views: List<EmbyItem>): String {
        if (views.isEmpty()) return ""
        for (collectionType in videoFirstCollectionOrder) {
            views.firstOrNull { it.collectionType.equals(collectionType, ignoreCase = true) }
                ?.let { return it.id }
        }
        return views.first().id
    }
}

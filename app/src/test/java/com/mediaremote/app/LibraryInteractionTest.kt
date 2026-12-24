package com.mediaremote.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryInteractionTest {

    private fun item(
        id: String,
        type: String,
        mediaType: String = "",
        isFolder: Boolean = false,
        collectionType: String = "",
        seriesId: String = "",
        seasonId: String = "",
        albumId: String = ""
    ): EmbyItem = EmbyItem.fromJson(
        JSONObject()
            .put("Id", id)
            .put("Name", id)
            .put("Type", type)
            .put("MediaType", mediaType)
            .put("IsFolder", isFolder)
            .put("CollectionType", collectionType)
            .put("SeriesId", seriesId)
            .put("SeasonId", seasonId)
            .put("AlbumId", albumId)
    )!!

    @Test
    fun playableMediaPlaysDirectlyWhileFoldersAndContainersKeepNavigation() {
        assertEquals(LibraryItemAction.PLAY, LibraryInteractionRules.actionFor(item("m1", "Movie", "Video")))
        assertEquals(LibraryItemAction.PLAY, LibraryInteractionRules.actionFor(item("e1", "Episode", "Video")))
        assertEquals(LibraryItemAction.PLAY, LibraryInteractionRules.actionFor(item("a1", "Audio", "Audio")))
        assertEquals(
            LibraryItemAction.OPEN_FOLDER,
            LibraryInteractionRules.actionFor(item("f1", "Folder", isFolder = true))
        )
        assertEquals(
            LibraryItemAction.OPEN_DETAILS,
            LibraryInteractionRules.actionFor(item("s1", "Series", isFolder = true))
        )
        assertEquals(
            LibraryItemAction.OPEN_DETAILS,
            LibraryInteractionRules.actionFor(item("album1", "MusicAlbum", isFolder = true))
        )
        // Emby user views / library roots are not browsed as ordinary folders.
        assertEquals(
            LibraryItemAction.OPEN_DETAILS,
            LibraryInteractionRules.actionFor(
                item("lib1", "CollectionFolder", isFolder = true, collectionType = "movies")
            )
        )
    }

    @Test
    fun playbackQueueKeepsVisibleEpisodeOrderAndFallsBackToSingleItem() {
        val ep1 = item("ep1", "Episode", "Video", seriesId = "show1", seasonId = "s1")
        val ep2 = item("ep2", "Episode", "Video", seriesId = "show1", seasonId = "s1")
        val other = item("ep3", "Episode", "Video", seriesId = "show2", seasonId = "s2")
        val selected = item("ep2", "Episode", "Video", seriesId = "show1", seasonId = "s1")
        val queue = LibraryInteractionRules.playbackQueueFor(selected, listOf(ep1, ep2, other))
        assertEquals(listOf("ep1", "ep2"), queue)

        val movie = item("m1", "Movie", "Video")
        assertEquals(listOf("m1"), LibraryInteractionRules.playbackQueueFor(movie, listOf(movie)))
        assertEquals(listOf("m1"), LibraryInteractionRules.playbackQueueFor(movie, emptyList()))
    }

    @Test
    fun defaultLibraryPrefersVideoContentOverFolderOnlyOrMusicLibraries() {
        val music = item("music", "CollectionFolder", isFolder = true, collectionType = "music")
        val books = item("books", "CollectionFolder", isFolder = true, collectionType = "books")
        val movies = item("movies", "CollectionFolder", isFolder = true, collectionType = "movies")
        val tv = item("tv", "CollectionFolder", isFolder = true, collectionType = "tvshows")
        assertEquals("movies", LibraryInteractionRules.defaultLibraryViewId(listOf(music, books, movies, tv)))
        assertEquals("tv", LibraryInteractionRules.defaultLibraryViewId(listOf(music, tv)))
        assertEquals("books", LibraryInteractionRules.defaultLibraryViewId(listOf(books)))
        assertEquals("", LibraryInteractionRules.defaultLibraryViewId(emptyList()))
    }
}

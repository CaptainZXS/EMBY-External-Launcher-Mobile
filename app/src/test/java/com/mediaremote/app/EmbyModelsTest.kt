package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyModelsTest {

    private fun episodeJson(): JSONObject = JSONObject()
        .put("Id", "ep-1")
        .put("Name", "Pilot")
        .put("Type", "Episode")
        .put("MediaType", "Video")
        .put("RunTimeTicks", 18_000_000_000L) // 30 minutes
        .put("ProductionYear", 2020)
        .put("ParentIndexNumber", 1)
        .put("IndexNumber", 2)
        .put("SeriesName", "Test Show")
        .put("SeriesId", "series-1")
        .put("CommunityRating", 8.5)
        .put("OfficialRating", "TV-14")
        .put("Overview", "A pilot episode.")
        .put("Genres", JSONArray().put("Drama").put("Sci-Fi"))
        .put("ImageTags", JSONObject().put("Primary", "tag-primary"))
        .put("BackdropImageTags", JSONArray().put("tag-backdrop"))
        .put("UserData", JSONObject()
            .put("PlaybackPositionTicks", 9_000_000_000L)
            .put("Played", false)
            .put("IsFavorite", true))

    @Test
    fun parsesEpisodeAndComputesDerivedFields() {
        val item = EmbyItem.fromJson(episodeJson())
        assertNotNull(item)
        item!!
        assertEquals("ep-1", item.id)
        assertEquals("Pilot", item.name)
        assertTrue(item.isEpisode)
        assertTrue(item.isPlayable)
        assertFalse(item.isSeries)
        assertFalse(item.isAudio)
        assertEquals("S01E02", item.episodeLabel)
        assertEquals(0.5f, item.progressFraction, 0.0001f)
        assertTrue(item.userData.hasProgress)
        assertTrue(item.userData.favorite)
        assertEquals("30m", item.runtimeText)
        assertEquals(listOf("Drama", "Sci-Fi"), item.genres)
        assertEquals("tag-primary", item.imageTags["Primary"])
        assertEquals(listOf("tag-backdrop"), item.backdropTags)
        assertEquals("pilot episode.", item.overview.lowercase().removePrefix("a "))
        assertTrue(item.subtitleText.contains("S01E02"))
        assertTrue(item.subtitleText.contains("2020"))
        assertTrue(item.subtitleText.contains("30m"))
        assertTrue(item.subtitleText.contains("TV-14"))
        assertTrue(item.subtitleText.contains("8.5"))
    }

    @Test
    fun invalidItemsAreRejectedDefensively() {
        assertNull(EmbyItem.fromJson(null))
        assertNull(EmbyItem.fromJson(JSONObject()))
        assertNull(EmbyItem.fromJson(JSONObject().put("Name", "No id")))
        val paged = EmbyPagedResult.fromQueryResult(
            JSONObject()
                .put("Items", JSONArray().put(episodeJson()).put(JSONObject().put("Name", "bad")))
                .put("TotalRecordCount", 10)
                .put("StartIndex", 4)
        )
        assertEquals(1, paged.items.size)
        assertEquals(10, paged.totalRecordCount)
        assertTrue(paged.hasMore)
        assertFalse(EmbyPagedResult.fromQueryResult(JSONObject().put("TotalRecordCount", 0)).hasMore)
    }

    @Test
    fun buildsAuthenticatedArtworkUrlsWithoutSecrets() {
        val primary = EmbyFormat.itemImageUrl("http://h:8096/", "item 1", "Primary", tag = "tag 1", maxWidth = 400)
        assertEquals(
            "http://h:8096/Items/item%201/Images/Primary?tag=tag%201&maxWidth=400&quality=90",
            primary
        )
        val backdrop = EmbyFormat.itemImageUrl("http://h:8096", "item1", "Backdrop", index = 2, maxWidth = 1200)
        assertEquals(
            "http://h:8096/Items/item1/Images/Backdrop/2?maxWidth=1200&quality=90",
            backdrop
        )
        assertFalse(primary!!.contains("api_key"))
        assertFalse(backdrop!!.contains("token"))
        assertNull(EmbyFormat.itemImageUrl("http://h:8096", "   "))
        assertEquals(
            "http://h:8096/Users/u%201/Images/Primary?tag=t&maxWidth=160",
            EmbyFormat.userImageUrl("http://h:8096", "u 1", "t")
        )
    }

    @Test
    fun formatsRuntimePlaybackTimeResolutionAndCodecs() {
        assertEquals("", EmbyFormat.formatTicks(0L))
        assertEquals("45m", EmbyFormat.formatTicks(27_000_000_000L))
        assertEquals("1h", EmbyFormat.formatTicks(36_000_000_000L))
        assertEquals("2h 5m", EmbyFormat.formatTicks(75_000_000_000L))
        assertEquals("01:02", EmbyFormat.formatPlaybackTime(62_000L))
        assertEquals("1:02:03", EmbyFormat.formatPlaybackTime(3_723_000L))
        assertEquals("4K", EmbyFormat.formatResolution(3840, 2160))
        assertEquals("1080p", EmbyFormat.formatResolution(1920, 1080))
        assertEquals("720p", EmbyFormat.formatResolution(1280, 720))
        assertEquals("640×360", EmbyFormat.formatResolution(640, 360))
        assertEquals("", EmbyFormat.formatResolution(null, 1080))
        assertEquals("H.264", EmbyFormat.displayCodec("h264"))
        assertEquals("HEVC", EmbyFormat.displayCodec("hevc"))
        assertEquals("AAC", EmbyFormat.displayCodec("AAC"))
        assertEquals("PGS", EmbyFormat.displayCodec("pgs"))
    }

    @Test
    fun buildsItemQueryParametersForPaginationSortingAndFilters() {
        val params = ItemQuery(
            parentId = "lib-1",
            includeItemTypes = listOf("Movie"),
            recursive = true,
            sortBy = listOf("SortName", "ProductionYear"),
            sortOrder = "Ascending",
            startIndex = 24,
            limit = 24,
            searchTerm = "star wars",
            filters = listOf("IsFavorite"),
            isPlayed = false,
            isFavorite = true
        ).toParams().toMap()
        assertEquals("lib-1", params["ParentId"])
        assertEquals("Movie", params["IncludeItemTypes"])
        assertEquals("true", params["Recursive"])
        assertEquals("SortName,ProductionYear", params["SortBy"])
        assertEquals("Ascending", params["SortOrder"])
        assertEquals("24", params["StartIndex"])
        assertEquals("24", params["Limit"])
        assertEquals("star wars", params["SearchTerm"])
        assertEquals("IsFavorite", params["Filters"])
        assertEquals("false", params["IsPlayed"])
        assertEquals("true", params["IsFavorite"])
        assertTrue(params["Fields"]!!.contains("Overview"))
    }

    @Test
    fun parsesUserDataPlayedAndUnplayedCounts() {
        val data = EmbyUserData.fromJson(
            JSONObject()
                .put("PlaybackPositionTicks", 10L)
                .put("Played", true)
                .put("IsFavorite", true)
                .put("UnplayedItemCount", 3)
                .put("PlayedPercentage", 42.5)
        )
        assertTrue(data.played)
        assertTrue(data.favorite)
        assertEquals(3, data.unplayedItemCount)
        assertEquals(42.5, data.playedPercentage!!, 0.001)
        assertFalse(data.hasProgress)
        assertEquals(EmbyUserData(), EmbyUserData.fromJson(null))
    }
}

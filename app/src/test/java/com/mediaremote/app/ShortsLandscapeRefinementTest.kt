package com.mediaremote.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests the independent landscape feed's sorting rules and its Emby-backed
 * favorite/playlist mutations without needing a device or server.
 */
class ShortsLandscapeRefinementTest {

    private class FakePreferenceStore : PreferenceStore {
        val values = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String?): String? =
            values[key] as? String ?: defaultValue
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private data class Request(val method: String, val path: String, val body: String?)

    private class FakeTransport(
        private val handler: (String, String, String?) -> EmbyApiResponse
    ) : EmbyTransport {
        val requests = mutableListOf<Request>()
        override fun request(
            session: EmbySession,
            method: String,
            path: String,
            body: String?,
            job: EmbyApiJob
        ): EmbyApiResponse {
            requests.add(Request(method, path, body))
            return handler(method, path, body)
        }
    }

    private class FakeAuth : EmbyAuthGateway {
        override fun preflight(rawUrl: String, job: EmbyAuthJob): EmbyProbeOutcome =
            EmbyProbeOutcome(true, null, 200, "", "")
        override fun authenticate(
            rawUrl: String,
            username: String,
            password: String,
            job: EmbyAuthJob
        ): EmbyLoginOutcome = throw UnsupportedOperationException()
    }

    private class FakeDiscovery : EmbyDiscovery {
        override fun discoverServers(): List<JSONObject> = emptyList()
    }

    private class FakeStorage(
        private val session: EmbySession
    ) : EmbySessionStorage {
        override fun activeSession(): EmbySession = session
        override fun profiles(): List<EmbyProfile> = emptyList()
        override fun saveSession(
            session: EmbySession,
            serverNameHint: String,
            serverVersionHint: String
        ): Boolean = true
        override fun logoutActive() = Unit
        override fun expireActive() = Unit
        override fun switchProfile(key: String): Boolean = true
        override fun removeProfile(key: String): Boolean = true
        override fun updateServerMetadata(
            profileKey: String,
            serverName: String,
            serverVersion: String,
            serverId: String
        ): Boolean = true
        override fun updateServerEndpoint(
            serverId: String,
            profileKey: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean = true
        override fun markConnected(
            profileKey: String,
            serverId: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean = true
        override fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean = true
        override fun clearRememberedCredentials() = Unit
    }

    private class FakeShortsIndexStore(
        private var entries: List<ShortsIndexEntry> = emptyList()
    ) : ShortsIndexStore {
        override fun classificationCache(): Map<String, ShortsCachedClassification> = emptyMap()
        override fun entries(): List<ShortsIndexEntry> = entries
        override fun readMeta(): Map<String, String> = emptyMap()
        override fun putMeta(values: Map<String, String>) = Unit
        override fun upsertPage(
            entries: List<ShortsIndexEntry>,
            libraryId: String,
            libraryName: String
        ) = Unit
        override fun completeLibrary(libraryId: String, seenItemIds: Set<String>) = Unit
        override fun deleteAll() = Unit
        override fun close() = Unit
    }

    private val activeSession = EmbySession(
        profileKey = "profile-1",
        serverUrl = "http://10.0.0.5:8096",
        accessToken = "token-1",
        userId = "u1",
        userName = "Alex",
        serverId = "srv-1"
    )

    private fun landscapeEntry(
        id: String,
        dateCreated: String,
        favorite: Boolean = false,
        indexedAt: Long = 1L
    ): ShortsIndexEntry {
        val item = EmbyItem.fromJson(
            JSONObject()
                .put("Id", id)
                .put("Name", "Video $id")
                .put("Type", "Movie")
                .put("MediaType", "Video")
                .put("DateCreated", dateCreated)
                .put("UserData", JSONObject().put("IsFavorite", favorite))
        )!!
        return ShortsIndexEntry(
            item = item,
            libraryId = "lib",
            libraryName = "Movies",
            sourceFingerprint = "fp-$id",
            metadataResolved = true,
            width = 1920,
            height = 1080,
            aspectRatio = 1920.0 / 1080.0,
            durationSeconds = 120.0,
            isShort = false,
            reason = ShortsReasons.LANDSCAPE_VIDEO,
            indexedAt = indexedAt
        )
    }

    private fun portraitEntry(id: String, dateCreated: String): ShortsIndexEntry =
        landscapeEntry(id, dateCreated).copy(
            width = 1080,
            height = 1920,
            aspectRatio = 1920.0 / 1080.0,
            reason = ShortsReasons.PORTRAIT_SHORT
        )

    private fun repository(
        handler: (String, String, String?) -> EmbyApiResponse
    ): Pair<EmbyRepository, FakeTransport> {
        val transport = FakeTransport(handler)
        val repository = EmbyRepository(
            auth = FakeAuth(),
            transport = transport,
            storage = FakeStorage(activeSession),
            discovery = FakeDiscovery(),
            ioDispatcher = Dispatchers.Unconfined
        )
        return repository to transport
    }

    @Test
    fun landscapeSortSupportsNewestOldestAndDeterministicRandom() {
        val entries = listOf(
            landscapeEntry("mid", "2025-06-15T12:00:00.0000000Z", indexedAt = 3L),
            landscapeEntry("old", "2023-02-01T08:30:00.0000000Z", indexedAt = 1L),
            landscapeEntry("new", "2026-01-20T18:45:00.0000000Z", indexedAt = 2L),
            landscapeEntry("mid", "2025-06-15T12:00:00.0000000Z", indexedAt = 3L), // duplicate
            portraitEntry("portrait", "2026-03-01T00:00:00.0000000Z")
        )

        val newest = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST
        )
        assertEquals(listOf("new", "mid", "old"), newest.map { it.item.id })

        val oldest = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST
        )
        assertEquals(listOf("old", "mid", "new"), oldest.map { it.item.id })

        val randomA = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.RANDOM,
            randomSeed = 42
        )
        val randomB = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.RANDOM,
            randomSeed = 42
        )
        assertEquals(randomA.map { it.item.id }, randomB.map { it.item.id })
        assertEquals(setOf("new", "mid", "old"), randomA.map { it.item.id }.toSet())
        // A different seed actually changes the ordering.
        val randomC = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.RANDOM,
            randomSeed = 99
        )
        assertNotEquals(
            randomA.map { it.item.id },
            randomC.map { it.item.id }
        )
    }

    @Test
    fun landscapeFeedOrderKeyPersistsInPreferences() {
        val store = FakePreferenceStore()
        val preferences = AppPreferences(store)
        assertEquals(ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST, preferences.shortsLandscapeFeedOrder)

        preferences.shortsLandscapeFeedOrder = ShortsLandscapeFeedOrder.RANDOM
        assertEquals(
            ShortsLandscapeFeedOrder.RANDOM,
            AppPreferences(store).shortsLandscapeFeedOrder
        )

        preferences.shortsLandscapeFeedOrder = ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST
        assertEquals(
            ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST,
            AppPreferences(store).shortsLandscapeFeedOrder
        )
    }

    @Test
    fun shortsRepositoryUpdatesFavoriteInBothFeedsInMemory() = runTest {
        val landscape = landscapeEntry("v1", "2025-01-01T00:00:00.0000000Z")
        val portrait = portraitEntry("s1", "2025-01-02T00:00:00.0000000Z").copy(isShort = true)
        val store = FakeShortsIndexStore(listOf(landscape, portrait))
        val repository = EmbyRepository(FakeAuth(), FakeTransport { _, _, _ -> EmbyApiResponse(500, "{}") },
            FakeStorage(activeSession), FakeDiscovery(), Dispatchers.Unconfined)
        val shortsRepository = ShortsRepository(
            embyRepository = repository,
            store = store,
            preferences = AppPreferences(FakePreferenceStore()),
            ioDispatcher = Dispatchers.Unconfined
        )

        shortsRepository.updateUserFavorite("v1", true)
        shortsRepository.updateUserFavorite("s1", true)
        val updated = shortsRepository.state.value
        assertTrue(updated.allVideos.all { it.item.userData.favorite })
        assertEquals(1, updated.shorts.size)
        assertTrue(updated.shorts.single().item.userData.favorite)

        shortsRepository.updateUserFavorite("v1", false)
        assertFalse(shortsRepository.state.value.allVideos.first { it.item.id == "v1" }.item.userData.favorite)
        assertTrue(shortsRepository.state.value.allVideos.first { it.item.id == "s1" }.item.userData.favorite)
    }

    @Test
    fun playlistEndpointsUseRealEmbyApisAndPersist() = runTest {
        val playlistsJson = JSONObject().put(
            "Items",
            JSONArray().put(JSONObject().put("Id", "pl-1").put("Name", "Watch later"))
        ).toString()
        val playlistItemsJson = JSONObject().put(
            "Items",
            JSONArray().put(JSONObject().put("Id", "item-1"))
        ).toString()
        val (repository, transport) = repository { method, path, _ ->
            when {
                method == "GET" && path.startsWith("/Users/u1/Items") ->
                    EmbyApiResponse(200, playlistsJson)
                method == "GET" && path.startsWith("/Playlists/pl-1/Items") ->
                    EmbyApiResponse(200, playlistItemsJson)
                method == "POST" && path.startsWith("/Playlists/pl-1/Items") ->
                    EmbyApiResponse(204, "")
                method == "POST" && path.startsWith("/Playlists") ->
                    EmbyApiResponse(200, JSONObject().put("Id", "pl-new").put("Name", "Shorts").toString())
                method == "POST" && path.startsWith("/Users/u1/FavoriteItems/item-1") ->
                    EmbyApiResponse(200, JSONObject().put("IsFavorite", true).toString())
                method == "DELETE" && path.startsWith("/Users/u1/FavoriteItems/item-1") ->
                    EmbyApiResponse(200, JSONObject().put("IsFavorite", false).toString())
                else -> EmbyApiResponse(404, "{}")
            }
        }

        val playlists = repository.getPlaylists()
        assertTrue(playlists is ApiResult.Success)
        assertEquals(listOf("pl-1"), (playlists as ApiResult.Success).value.map { it.id })
        assertTrue(transport.requests.last().path.contains("IncludeItemTypes=Playlist"))
        assertTrue(transport.requests.last().path.contains("Recursive=true"))

        val ids = repository.getPlaylistItemIds("pl-1")
        assertEquals(setOf("item-1"), (ids as ApiResult.Success).value)
        assertTrue(transport.requests.last().path.startsWith("/Playlists/pl-1/Items?UserId=u1"))

        val added = repository.addToPlaylist("pl-1", "item-2")
        assertTrue(added is ApiResult.Success)
        assertEquals("POST", transport.requests.last().method)
        assertEquals("/Playlists/pl-1/Items?UserId=u1&Ids=item-2", transport.requests.last().path)

        val created = repository.createPlaylist("Shorts", "item-2")
        assertTrue(created is ApiResult.Success)
        assertEquals("pl-new", (created as ApiResult.Success).value.id)
        val createRequest = transport.requests.last()
        assertEquals("POST", createRequest.method)
        assertTrue(createRequest.path.startsWith("/Playlists?"))
        assertTrue(createRequest.path.contains("Name=Shorts"))
        assertTrue(createRequest.path.contains("Ids=item-2"))
        assertTrue(createRequest.path.contains("MediaType=Video"))

        assertTrue(repository.setFavorite("item-1", true) is ApiResult.Success)
        assertEquals("POST", transport.requests.last().method)
        assertEquals("/Users/u1/FavoriteItems/item-1", transport.requests.last().path)
        assertTrue(repository.setFavorite("item-1", false) is ApiResult.Success)
        assertEquals("DELETE", transport.requests.last().method)
        assertEquals("/Users/u1/FavoriteItems/item-1", transport.requests.last().path)
    }
}

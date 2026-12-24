package com.mediaremote.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyRepositoryTest {

    // ------------------------------------------------------------------ fakes

    private data class RecordedRequest(
        val token: String,
        val method: String,
        val path: String,
        val body: String?
    )

    private class FakeTransport(
        private val handler: (String, String, String?) -> EmbyApiResponse
    ) : EmbyTransport {
        val requests = mutableListOf<RecordedRequest>()
        override fun request(
            session: EmbySession,
            method: String,
            path: String,
            body: String?,
            job: EmbyApiJob
        ): EmbyApiResponse {
            requests.add(RecordedRequest(session.accessToken, method, path, body))
            return handler(method, path, body)
        }
    }

    private class FakeAuth : EmbyAuthGateway {
        var preflightHandler: (String) -> EmbyProbeOutcome = { url ->
            EmbyProbeOutcome(
                ok = true,
                server = JSONObject()
                    .put("id", "srv-1")
                    .put("name", "Home Emby")
                    .put("url", "http://10.0.0.5:8096/")
                    .put("version", "4.8.1"),
                status = 200,
                code = "",
                message = ""
            )
        }
        var authenticateHandler: (String, String, String) -> EmbyLoginOutcome = { _, _, _ ->
            EmbyLoginOutcome(
                ok = true,
                status = 200,
                code = "",
                message = "",
                server = JSONObject().put("name", "Home Emby").put("version", "4.8.0.0"),
                session = EmbySession(
                    profileKey = "profile-1",
                    serverUrl = "http://10.0.0.5:8096",
                    accessToken = "token-1",
                    userId = "u1",
                    userName = "Alex",
                    serverId = "srv-1"
                )
            )
        }
        var authenticateCalls = 0
        var preflightCalls = 0

        override fun preflight(rawUrl: String, job: EmbyAuthJob): EmbyProbeOutcome {
            preflightCalls++
            return preflightHandler(rawUrl)
        }

        override fun authenticate(rawUrl: String, username: String, password: String, job: EmbyAuthJob): EmbyLoginOutcome {
            authenticateCalls++
            return authenticateHandler(rawUrl, username, password)
        }
    }

    private class FakeDiscovery(var items: List<JSONObject> = emptyList()) : EmbyDiscovery {
        override fun discoverServers(): List<JSONObject> = items
    }

    private class FakeStorage(
        initialSessions: List<EmbySession> = emptyList(),
        initialActiveKey: String? = initialSessions.firstOrNull()?.profileKey
    ) : EmbySessionStorage {
        val sessions = LinkedHashMap<String, EmbySession>()
        val profileList = mutableListOf<EmbyProfile>()
        var activeKey: String? = initialActiveKey
        var expiredCalls = 0
        var logoutCalls = 0
        var saveCalls = 0
        var removedProfiles = mutableListOf<String>()
        var metadataUpdate: Triple<String, String, String>? = null
        var endpointUpdates = mutableListOf<Triple<String, String, String>>()
        var connectedMarks = mutableListOf<Triple<String, String, String>>()

        init {
            for (session in initialSessions) {
                sessions[session.profileKey] = session
                upsertProfile(session)
            }
        }

        private fun upsertProfile(session: EmbySession) {
            val profile = EmbyProfile(
                key = session.profileKey,
                serverUrl = session.serverUrl,
                serverName = session.serverName.ifBlank { EmbyProfile.hostOf(session.serverUrl) },
                serverId = session.serverId,
                serverVersion = session.serverVersion,
                userId = session.userId,
                userName = session.userName,
                hasSession = true,
                lastUsedAt = 1000L
            )
            profileList.removeAll { it.key == profile.key }
            profileList.add(profile)
        }

        override fun activeSession(): EmbySession? = activeKey?.let { sessions[it] }
        override fun profiles(): List<EmbyProfile> = profileList.toList()

        override fun saveSession(session: EmbySession, serverNameHint: String, serverVersionHint: String): Boolean {
            saveCalls++
            val key = session.profileKey.ifBlank { "key-" + session.serverUrl + "-" + session.userId }
            val saved = session.copy(
                profileKey = key,
                serverName = session.serverName.ifBlank { serverNameHint }.ifBlank { EmbyProfile.hostOf(session.serverUrl) },
                serverVersion = session.serverVersion.ifBlank { serverVersionHint }
            )
            sessions[key] = saved
            activeKey = key
            upsertProfile(saved)
            return true
        }

        override fun logoutActive() {
            logoutCalls++
            val key = activeKey
            if (key != null) {
                sessions.remove(key)
                profileList.replaceAll { if (it.key == key) it.copy(hasSession = false, userId = "") else it }
            }
        }

        override fun expireActive() {
            expiredCalls++
            val key = activeKey
            if (key != null) {
                sessions.remove(key)
                profileList.replaceAll { if (it.key == key) it.copy(hasSession = false, userId = "") else it }
            }
        }

        override fun switchProfile(key: String): Boolean {
            if (profileList.none { it.key == key }) return false
            activeKey = key
            return true
        }

        override fun removeProfile(key: String): Boolean {
            removedProfiles.add(key)
            val removed = profileList.removeAll { it.key == key }
            sessions.remove(key)
            if (activeKey == key) activeKey = profileList.firstOrNull()?.key
            return removed
        }

        override fun updateServerMetadata(
            profileKey: String,
            serverName: String,
            serverVersion: String,
            serverId: String
        ): Boolean {
            metadataUpdate = Triple(profileKey, serverName, serverVersion)
            profileList.replaceAll {
                if (it.key == profileKey) {
                    it.copy(serverName = serverName, serverVersion = serverVersion, serverId = serverId)
                } else it
            }
            sessions[profileKey]?.let {
                sessions[profileKey] = it.copy(serverName = serverName, serverVersion = serverVersion, serverId = serverId)
            }
            return true
        }

        override fun updateServerEndpoint(
            serverId: String,
            profileKey: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean {
            endpointUpdates.add(Triple(serverId, serverUrl, serverName))
            var changed = false
            profileList.replaceAll { profile ->
                val matches = (serverId.isNotBlank() && profile.serverId.equals(serverId, ignoreCase = true)) ||
                    profile.key == profileKey
                if (matches) {
                    changed = true
                    profile.copy(
                        serverUrl = serverUrl,
                        serverName = serverName.ifBlank { profile.serverName },
                        serverVersion = serverVersion.ifBlank { profile.serverVersion }
                    )
                } else profile
            }
            for (key in sessions.keys.toList()) {
                val existing = sessions[key] ?: continue
                val matches = (serverId.isNotBlank() && existing.serverId.equals(serverId, ignoreCase = true)) ||
                    key == profileKey
                if (matches) {
                    sessions[key] = existing.copy(
                        serverUrl = serverUrl,
                        serverName = serverName.ifBlank { existing.serverName },
                        serverVersion = serverVersion.ifBlank { existing.serverVersion }
                    )
                }
            }
            return changed
        }

        override fun markConnected(
            profileKey: String,
            serverId: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean {
            connectedMarks.add(Triple(profileKey, serverId, serverUrl))
            profileList.replaceAll { profile ->
                val matches = profile.key == profileKey ||
                    (serverId.isNotBlank() && profile.serverId.equals(serverId, ignoreCase = true))
                if (matches) {
                    profile.copy(
                        serverUrl = serverUrl,
                        serverId = serverId.ifBlank { profile.serverId },
                        serverName = serverName.ifBlank { profile.serverName },
                        serverVersion = serverVersion.ifBlank { profile.serverVersion }
                    )
                } else profile
            }
            for (key in sessions.keys.toList()) {
                val existing = sessions[key] ?: continue
                if (key == profileKey) {
                    sessions[key] = existing.copy(
                        serverUrl = serverUrl,
                        serverId = serverId.ifBlank { existing.serverId },
                        serverName = serverName.ifBlank { existing.serverName },
                        serverVersion = serverVersion.ifBlank { existing.serverVersion }
                    )
                }
            }
            return true
        }

        override fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean = true
        override fun clearRememberedCredentials() = Unit
    }

    // ------------------------------------------------------------------ fixtures

    private fun session(
        key: String = "profile-1",
        token: String = "token-1",
        userId: String = "u1",
        userName: String = "Alex"
    ) = EmbySession(
        profileKey = key,
        serverUrl = "http://10.0.0.5:8096",
        accessToken = token,
        userId = userId,
        userName = userName,
        serverId = "srv-1",
        serverName = "Home Emby",
        serverVersion = "4.7.0"
    )

    private fun itemJson(id: String, name: String, type: String = "Movie"): JSONObject = JSONObject()
        .put("Id", id)
        .put("Name", name)
        .put("Type", type)
        .put("MediaType", if (type == "Audio") "Audio" else "Video")
        .put("RunTimeTicks", 72_000_000_000L)
        .put("ProductionYear", 2021)
        .put("CollectionType", "movies")
        .put("IsFolder", false)

    private fun itemsResponse(vararg items: JSONObject, total: Int = items.size, start: Int = 0): String =
        JSONObject()
            .put("Items", JSONArray().apply { items.forEach { put(it) } })
            .put("TotalRecordCount", total)
            .put("StartIndex", start)
            .toString()

    private fun restoredRepository(
        auth: FakeAuth = FakeAuth(),
        storage: FakeStorage,
        handler: (String, String, String?) -> EmbyApiResponse
    ): Triple<EmbyRepository, FakeTransport, FakeDiscovery> {
        val transport = FakeTransport(handler)
        val discovery = FakeDiscovery()
        val dispatcher = Dispatchers.Unconfined
        val repository = EmbyRepository(auth, transport, storage, discovery, dispatcher)
        return Triple(repository, transport, discovery)
    }

    private fun activeHandler(
        extra: (String, String, String?) -> EmbyApiResponse? = { _, _, _ -> null }
    ): (String, String, String?) -> EmbyApiResponse = { method, path, body ->
        extra(method, path, body) ?: when {
            method == "GET" && path == "/Users/u1" ->
                EmbyApiResponse(200, JSONObject().put("Id", "u1").put("Name", "Alex").toString())
            method == "GET" && path == "/System/Info/Public" ->
                EmbyApiResponse(200, JSONObject().put("Id", "srv-1").put("ServerName", "Home Emby")
                    .put("Version", "4.8.1").toString())
            else -> EmbyApiResponse(404, "{}")
        }
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun restoreSessionActivatesSavedSessionAndRefreshesServerInfo() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(storage = storage, handler = activeHandler())

        val state = repository.restoreSession()

        assertTrue(state is SessionState.Active)
        state as SessionState.Active
        assertEquals("Alex", state.user.name)
        assertEquals("u1", state.user.id)
        assertEquals("Home Emby", state.serverName)
        assertEquals("4.8.1", state.serverVersion)
        assertEquals("srv-1", state.session.serverId)
        assertEquals("token-1", transport.requests.first().token)
        // Public identity probe runs through the auth gateway (no token sent);
        // the authenticated transport only validates /Users/{userId}.
        assertEquals(1, transport.requests.size)
        assertEquals("/Users/u1", transport.requests.first().path)
        assertTrue(storage.connectedMarks.isNotEmpty())
        assertEquals(1, repository.profiles().size)
        assertEquals("4.8.1", repository.profiles().first().serverVersion)
    }

    @Test
    fun restoreSessionMarksExpiredOnlyOnUnauthorizedAndRetainsProfile() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, _, _) = restoredRepository(storage = storage) { _, _, _ ->
            EmbyApiResponse(401, JSONObject().put("Message", "Invalid token").toString())
        }

        val state = repository.restoreSession()

        assertTrue(state is SessionState.Expired)
        state as SessionState.Expired
        assertEquals(1, state.profiles.size)
        assertEquals("profile-1", state.profile?.key)
        assertEquals("Your Emby session expired or was revoked. Sign in again to continue.", state.message)
        assertEquals(1, storage.expiredCalls)
        assertNull(storage.activeSession())
        assertFalse(storage.profiles().single().hasSession)
    }

    @Test
    fun restoreSessionKeepsTokenWhenServerIsUnreachable() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, _, _) = restoredRepository(storage = storage) { _, _, _ ->
            EmbyApiResponse(0, "", "EMBY_TIMEOUT")
        }

        val state = repository.restoreSession()

        assertTrue(state is SessionState.Offline)
        state as SessionState.Offline
        assertEquals("token-1", state.session.accessToken)
        assertEquals(0, storage.expiredCalls)
        assertEquals("The Emby server did not respond in time. Check the address and network.", state.message)
        assertNotNull(storage.activeSession())

        val serverErrorStorage = FakeStorage(listOf(session()))
        val (serverErrorRepo, _, _) = restoredRepository(storage = serverErrorStorage) { _, _, _ ->
            EmbyApiResponse(503, "{}")
        }
        val serverError = serverErrorRepo.restoreSession()
        assertTrue(serverError is SessionState.Offline)
        assertEquals(0, serverErrorStorage.expiredCalls)
        assertNotNull(serverErrorStorage.activeSession())
    }

    @Test
    fun restoreSessionReportsErrorForClientErrorsWithoutExpiring() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, _, _) = restoredRepository(storage = storage) { _, _, _ ->
            EmbyApiResponse(404, JSONObject().put("Message", "User not found").toString())
        }

        val state = repository.restoreSession()

        assertTrue(state is SessionState.Error)
        assertEquals("User not found", (state as SessionState.Error).message)
        assertEquals(0, storage.expiredCalls)
        assertNotNull(storage.activeSession())
    }

    @Test
    fun restoreWithoutSavedSessionReturnsNoSession() = runTest {
        val storage = FakeStorage()
        val (repository, transport, _) = restoredRepository(storage = storage) { _, _, _ ->
            EmbyApiResponse(500, "{}")
        }
        val state = repository.restoreSession()
        assertTrue(state is SessionState.NoSession)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun probeServerValidatesAndNormalizesAddress() = runTest {
        val auth = FakeAuth()
        val (repository, _, _) = restoredRepository(auth = auth, storage = FakeStorage(),
            handler = { _, _, _ -> EmbyApiResponse(500, "{}") })

        val result = repository.probeServer("10.0.0.5:8096")

        assertTrue(result is ApiResult.Success)
        val server = (result as ApiResult.Success).value
        assertEquals("Home Emby", server.name)
        assertEquals("http://10.0.0.5:8096", server.url)
        assertEquals("4.8.1", server.version)
        assertEquals(1, auth.preflightCalls)

        auth.preflightHandler = {
            EmbyProbeOutcome(true, JSONObject().put("name", "No id"), 200, "", "")
        }
        val invalid = repository.probeServer("10.0.0.9:8096")
        assertTrue(invalid is ApiResult.Error)
        assertEquals("NOT_EMBY", (invalid as ApiResult.Error).code)
    }

    @Test
    fun loginSuccessSavesEncryptedSessionAndActivates() = runTest {
        val auth = FakeAuth()
        val storage = FakeStorage()
        val (repository, _, _) = restoredRepository(auth = auth, storage = storage) { _, _, _ ->
            EmbyApiResponse(500, "{}")
        }

        val result = repository.login("10.0.0.5:8096", " Alex ", "secret-pass")

        assertTrue(result is ApiResult.Success)
        assertEquals("token-1", (result as ApiResult.Success).value.accessToken)
        assertEquals(1, auth.authenticateCalls)
        assertEquals(1, storage.saveCalls)
        val state = repository.sessionState.value
        assertTrue(state is SessionState.Active)
        state as SessionState.Active
        assertEquals("Alex", state.user.name)
        assertEquals("Home Emby", state.serverName)
        assertEquals("4.8.0.0", state.serverVersion)
        assertEquals("Home Emby", state.profiles.single().serverName)
    }

    @Test
    fun loginFailureAndValidationDoNotSaveSession() = runTest {
        val auth = FakeAuth()
        val storage = FakeStorage()
        val (repository, _, _) = restoredRepository(auth = auth, storage = storage) { _, _, _ ->
            EmbyApiResponse(500, "{}")
        }

        val validation = repository.login("10.0.0.5:8096", " ", "pass")
        assertTrue(validation is ApiResult.Error)
        assertEquals("AUTH_FAILED", (validation as ApiResult.Error).code)
        assertEquals(0, auth.authenticateCalls)

        auth.authenticateHandler = { _, _, _ ->
            EmbyLoginOutcome(false, 401, "AUTH_FAILED", "Invalid username or password.")
        }
        val failed = repository.login("10.0.0.5:8096", "alex", "wrong")
        assertTrue(failed is ApiResult.Error)
        assertEquals("AUTH_FAILED", (failed as ApiResult.Error).code)
        assertEquals("Invalid username or password.", failed.message)
        assertEquals(0, storage.saveCalls)
        assertEquals(SessionState.Loading, repository.sessionState.value)
    }

    @Test
    fun unauthorizedApiRequestExpiresSessionAndPreservesProfile() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, _, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                if (path.startsWith("/Users/u1/Views")) {
                    EmbyApiResponse(401, JSONObject().put("Message", "Token expired").toString())
                } else null
            }
        )
        repository.restoreSession()

        val result = repository.getViews()

        assertTrue(result is ApiResult.Error)
        assertEquals("UNAUTHORIZED", (result as ApiResult.Error).code)
        assertTrue(repository.sessionState.value is SessionState.Expired)
        assertEquals(1, storage.expiredCalls)
        assertNull(storage.activeSession())
        assertEquals(1, repository.profiles().size)
    }

    @Test
    fun getViewsAndPagedItemsParseResponsesAndSendQuery() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                when {
                    path.startsWith("/Users/u1/Views") -> EmbyApiResponse(
                        200,
                        itemsResponse(itemJson("lib-movies", "Movies"))
                    )
                    path.startsWith("/Users/u1/Items") -> EmbyApiResponse(
                        200,
                        itemsResponse(itemJson("m1", "First"), itemJson("m2", "Second"), total = 50, start = 24)
                    )
                    else -> null
                }
            }
        )
        repository.restoreSession()

        val views = repository.getViews()
        assertTrue(views is ApiResult.Success)
        assertEquals("Movies", (views as ApiResult.Success).value.single().name)
        val viewsRequest = transport.requests.first { it.path.startsWith("/Users/u1/Views") }
        assertTrue(viewsRequest.path.contains("Fields="))

        val pageResult = repository.getItems(
            ItemQuery(
                parentId = "lib-movies",
                includeItemTypes = listOf("Movie"),
                recursive = true,
                sortBy = listOf("SortName"),
                sortOrder = "Ascending",
                startIndex = 24,
                limit = 24
            )
        )
        assertTrue(pageResult is ApiResult.Success)
        val page = (pageResult as ApiResult.Success).value
        assertEquals(2, page.items.size)
        assertEquals(50, page.totalRecordCount)
        assertTrue(page.hasMore)
        val itemsRequest = transport.requests.first { it.path.startsWith("/Users/u1/Items") }
        assertTrue(itemsRequest.path.contains("ParentId=lib-movies"))
        assertTrue(itemsRequest.path.contains("IncludeItemTypes=Movie"))
        assertTrue(itemsRequest.path.contains("Recursive=true"))
        assertTrue(itemsRequest.path.contains("StartIndex=24"))
        assertTrue(itemsRequest.path.contains("Limit=24"))
        assertTrue(itemsRequest.path.contains("SortBy=SortName"))
        assertTrue(itemsRequest.path.contains("SortOrder=Ascending"))
        assertTrue(itemsRequest.path.startsWith("/Users/u1/Items?"))
    }

    @Test
    fun librarySearchFiltersAndFilterOptionsUseEmbyMetadata() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                when {
                    path.startsWith("/Items/Filters") -> EmbyApiResponse(500, "{}")
                    path.startsWith("/Genres") -> EmbyApiResponse(
                        200,
                        JSONObject()
                            .put(
                                "Items",
                                JSONArray()
                                    .put(JSONObject().put("Name", "Drama"))
                                    .put(JSONObject().put("Name", "Action"))
                                    .put(JSONObject().put("Name", "Drama"))
                            )
                            .toString()
                    )
                    path.startsWith("/Users/u1/Items?") -> EmbyApiResponse(
                        200,
                        itemsResponse(itemJson("m1", "Filtered Movie"), total = 1)
                    )
                    else -> null
                }
            }
        )
        repository.restoreSession()

        val options = repository.getLibraryFilterOptions("lib-movies", listOf("Movie"))
        assertTrue(options is ApiResult.Success)
        val filters = (options as ApiResult.Success).value
        assertEquals(listOf("Action", "Drama"), filters.genres)
        assertTrue("Genres fallback request must include ParentId", transport.requests.any {
            it.path.startsWith("/Genres?") && it.path.contains("ParentId=lib-movies")
        })

        val result = repository.getItems(
            ItemQuery(
                parentId = "lib-movies",
                includeItemTypes = listOf("Movie"),
                recursive = true,
                sortBy = listOf("ProductionYear"),
                sortOrder = "Descending",
                limit = 24,
                searchTerm = "matrix",
                filters = listOf("IsFavorite"),
                genres = listOf("Action"),
                years = listOf(1999),
                isPlayed = false,
                isFavorite = true
            )
        )
        assertTrue(result is ApiResult.Success)
        val request = transport.requests.last { it.path.startsWith("/Users/u1/Items?") }
        assertTrue(request.path.contains("SearchTerm=matrix"))
        assertTrue(request.path.contains("Filters=IsFavorite"))
        assertTrue(request.path.contains("Genres=Action"))
        assertTrue(request.path.contains("Years=1999"))
        assertTrue(request.path.contains("IsPlayed=false"))
        assertTrue(request.path.contains("IsFavorite=true"))
        assertTrue(request.path.contains("SortBy=ProductionYear"))
        assertTrue(request.path.contains("SortOrder=Descending"))
    }

    @Test
    fun getItemEncodesIdAndRejectsBlank() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                if (path.startsWith("/Users/u1/Items/")) {
                    EmbyApiResponse(200, itemJson("m 1", "Encoded").put("Id", "m 1").toString())
                } else null
            }
        )
        repository.restoreSession()

        val blank = repository.getItem(" ")
        assertTrue(blank is ApiResult.Error)
        assertEquals("BAD_REQUEST", (blank as ApiResult.Error).code)
        assertNull(transport.requests.firstOrNull { it.path.contains("Items/") })

        val found = repository.getItem("m 1")
        assertTrue(found is ApiResult.Success)
        assertEquals("Encoded", (found as ApiResult.Success).value.name)
        assertTrue(transport.requests.any { it.path.startsWith("/Users/u1/Items/m%201?") })
    }

    @Test
    fun loadHomeUsesServerDrivenSectionsWhenAvailable() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, _, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                when {
                    path.startsWith("/Users/u1/HomeSections") -> EmbyApiResponse(
                        200,
                        JSONObject().put("Sections", JSONArray().put(
                            JSONObject()
                                .put("Id", "sec-1")
                                .put("Name", "My Media")
                                .put("SectionType", "library")
                                .put("ViewType", "horizontal")
                        )).toString()
                    )
                    path.startsWith("/Users/u1/Sections/sec-1/Items") -> EmbyApiResponse(
                        200,
                        itemsResponse(itemJson("m1", "Server Movie"))
                    )
                    else -> null
                }
            }
        )
        repository.restoreSession()

        val result = repository.loadHome()

        assertTrue(result is ApiResult.Success)
        val home = (result as ApiResult.Success).value
        assertTrue(home.serverDriven)
        assertEquals(1, home.sections.size)
        assertEquals("My Media", home.sections.single().title)
        assertEquals("m1", home.sections.single().items.single().id)
    }

    @Test
    fun loadHomeFallsBackToDocumentedQueriesWhenSectionsUnsupported() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { _, path, _ ->
                when {
                    path.startsWith("/Users/u1/HomeSections") -> EmbyApiResponse(404, "{}")
                    path.startsWith("/Users/u1/Views") -> EmbyApiResponse(
                        200,
                        itemsResponse(
                            itemJson("lib-movies", "Movies", "CollectionFolder").put("CollectionType", "movies"),
                            itemJson("lib-music", "Music", "CollectionFolder").put("CollectionType", "music")
                        )
                    )
                    path.startsWith("/Users/u1/Items/Resume") && path.contains("MediaTypes=Audio") ->
                        EmbyApiResponse(200, itemsResponse())
                    path.startsWith("/Users/u1/Items/Resume") ->
                        EmbyApiResponse(200, itemsResponse(itemJson("ep1", "Pilot", "Episode"), total = 1))
                    path.startsWith("/Shows/NextUp") -> EmbyApiResponse(200, itemsResponse())
                    path.startsWith("/Users/u1/Items/Latest") && path.contains("IncludeItemTypes=Movie") ->
                        EmbyApiResponse(200, itemsResponse(itemJson("m1", "Latest Movie")))
                    path.startsWith("/Users/u1/Items/Latest") -> EmbyApiResponse(200, itemsResponse())
                    path.startsWith("/Users/u1/Items") -> EmbyApiResponse(200, itemsResponse())
                    else -> null
                }
            }
        )
        repository.restoreSession()

        val result = repository.loadHome()

        assertTrue(result is ApiResult.Success)
        val home = (result as ApiResult.Success).value
        assertFalse(home.serverDriven)
        assertEquals(listOf("My Media", "Continue Watching", "Latest Movies"), home.sections.map { it.title })
        assertEquals(listOf("lib-movies", "lib-music"), home.sections.first().items.map { it.id })
        assertEquals("ep1", home.sections[1].items.single().id)
        assertTrue(transport.requests.any { it.path.startsWith("/Users/u1/Items/Resume?") })
        assertTrue(transport.requests.any { it.path.startsWith("/Shows/NextUp?") })
        assertTrue(transport.requests.any { it.path.startsWith("/Users/u1/Items/Latest?") })
    }

    @Test
    fun favoriteAndPlayedMutationsUseCorrectVerbs() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { method, path, _ ->
                when {
                    path.startsWith("/Users/u1/FavoriteItems/m1") && method == "POST" ->
                        EmbyApiResponse(200, JSONObject().put("IsFavorite", true).toString())
                    path.startsWith("/Users/u1/FavoriteItems/m1") && method == "DELETE" ->
                        EmbyApiResponse(200, JSONObject().put("IsFavorite", false).toString())
                    path.startsWith("/Users/u1/PlayedItems/m1") && method == "DELETE" ->
                        EmbyApiResponse(200, JSONObject().put("Played", false).toString())
                    else -> null
                }
            }
        )
        repository.restoreSession()

        val favorite = repository.setFavorite("m1", true)
        assertTrue(favorite is ApiResult.Success)
        assertTrue((favorite as ApiResult.Success).value.favorite)
        val favRequest = transport.requests.last()
        assertEquals("POST", favRequest.method)
        assertEquals("/Users/u1/FavoriteItems/m1", favRequest.path)
        assertEquals("{}", favRequest.body)

        val unfavorite = repository.setFavorite("m1", false)
        assertTrue(unfavorite is ApiResult.Success)
        assertFalse((unfavorite as ApiResult.Success).value.favorite)
        assertEquals("DELETE", transport.requests.last().method)

        val unplayed = repository.setPlayed("m1", false)
        assertTrue(unplayed is ApiResult.Success)
        assertFalse((unplayed as ApiResult.Success).value.played)
        assertEquals("DELETE", transport.requests.last().method)
        assertEquals("/Users/u1/PlayedItems/m1", transport.requests.last().path)
    }

    @Test
    fun switchProfileRestoresNewlySelectedSessionAndTokenlessProfileNeedsLogin() = runTest {
        val p1 = session(key = "p1", token = "token-1", userId = "u1", userName = "Alex")
        val p2 = session(key = "p2", token = "token-2", userId = "u2", userName = "Blair")
        val p3 = EmbyProfile("p3", "http://10.0.0.8:8096", "Other", "srv-3", "4.8", "", "Casey", false, 0L)
        val storage = FakeStorage(listOf(p1, p2))
        storage.profileList.add(p3)
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = { method, path, _ ->
                when {
                    method == "GET" && path == "/Users/u2" ->
                        EmbyApiResponse(200, JSONObject().put("Id", "u2").put("Name", "Blair").toString())
                    method == "GET" && path == "/System/Info/Public" ->
                        EmbyApiResponse(200, JSONObject().put("Id", "srv-1").put("ServerName", "Home Emby")
                            .put("Version", "4.8.1").toString())
                    else -> EmbyApiResponse(404, "{}")
                }
            }
        )

        val active = repository.switchProfile("p2")
        assertTrue(active is SessionState.Active)
        assertEquals("Blair", (active as SessionState.Active).user.name)
        assertEquals("token-2", transport.requests.first().token)

        val tokenless = repository.switchProfile("p3")
        assertTrue(tokenless is SessionState.NoSession)
        assertEquals(3, (tokenless as SessionState.NoSession).profiles.size)
        assertNull(storage.activeSession())
    }

    @Test
    fun logoutClearsActiveTokenEvenWhenServerLogoutFails() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { method, path, _ ->
                if (method == "POST" && path == "/Sessions/Logout") EmbyApiResponse(500, "{}") else null
            }
        )
        repository.restoreSession()

        repository.logout()

        assertTrue(transport.requests.any { it.method == "POST" && it.path == "/Sessions/Logout" })
        assertEquals(1, storage.logoutCalls)
        assertNull(storage.activeSession())
        val state = repository.sessionState.value
        assertTrue(state is SessionState.NoSession)
        assertEquals(1, (state as SessionState.NoSession).profiles.size)
        assertFalse(state.profiles.single().hasSession)
    }

    @Test
    fun removeProfileRestoresOrUpdatesState() = runTest {
        val p1 = session(key = "p1", token = "token-1", userId = "u1", userName = "Alex")
        val p2 = session(key = "p2", token = "token-2", userId = "u2", userName = "Blair")
        val storage = FakeStorage(listOf(p1, p2), initialActiveKey = "p1")
        val (repository, _, _) = restoredRepository(storage = storage, handler = activeHandler())
        repository.restoreSession()

        val state = repository.removeProfile("p2")

        assertTrue(state is SessionState.Active)
        assertEquals(listOf("p1"), (state as SessionState.Active).profiles.map { it.key })
        assertTrue(storage.removedProfiles.contains("p2"))

        val removedActive = repository.removeProfile("p1")
        assertTrue(removedActive is SessionState.NoSession)
        assertTrue((removedActive as SessionState.NoSession).profiles.isEmpty())
    }

    @Test
    fun refreshLibraryPostsToLibraryRefresh() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { method, path, _ ->
                if (method == "POST" && path == "/Library/Refresh") EmbyApiResponse(204, "") else null
            }
        )
        repository.restoreSession()

        val result = repository.refreshLibrary()

        assertTrue(result is ApiResult.Success)
        val request = transport.requests.last()
        assertEquals("POST", request.method)
        assertEquals("/Library/Refresh", request.path)
    }

    @Test
    fun discoveryNormalizesDeduplicatesAndFiltersServers() = runTest {
        val discovery = FakeDiscovery()
        val transport = FakeTransport { _, _, _ -> EmbyApiResponse(404, "{}") }
        val repository = EmbyRepository(FakeAuth(), transport, FakeStorage(), discovery, Dispatchers.Unconfined)

        discovery.items = listOf(
            JSONObject().put("id", "a").put("name", "Server A").put("url", "http://h1:8096/").put("version", "4.8"),
            JSONObject().put("id", "b").put("name", "Server A duplicate").put("url", "HTTP://H1:8096").put("version", "4.8"),
            JSONObject().put("id", "c").put("host", "192.168.1.9").put("url", "192.168.1.9:8096"),
            JSONObject().put("id", "bad").put("name", "Bad").put("url", "ftp://nope")
        )

        val servers = repository.discoverServers()

        assertEquals(2, servers.size)
        assertEquals("http://h1:8096", servers[0].url)
        assertEquals("http://192.168.1.9:8096", servers[1].url)
        assertEquals("192.168.1.9", servers[1].name)
        assertEquals(servers, repository.discoveredServers.value)
    }

    @Test
    fun getPlaybackInfoReturnsSourcesAndSessionId() = runTest {
        val storage = FakeStorage(listOf(session()))
        val (repository, transport, _) = restoredRepository(
            storage = storage,
            handler = activeHandler { method, path, _ ->
                if (method == "POST" && path.startsWith("/Items/m1/PlaybackInfo")) {
                    EmbyApiResponse(
                        200,
                        JSONObject()
                            .put("PlaySessionId", "ps-1")
                            .put("MediaSources", JSONArray().put(
                                JSONObject()
                                    .put("Id", "src-1")
                                    .put("Container", "mkv")
                                    .put("SupportsDirectPlay", true)
                                    .put("SupportsTranscoding", true)
                            ))
                            .toString()
                    )
                } else null
            }
        )
        repository.restoreSession()

        val result = repository.getPlaybackInfo("m1", PlaybackResolver.buildPlaybackInfoBody("u1"))

        assertTrue(result is ApiResult.Success)
        val info = (result as ApiResult.Success).value
        assertEquals("ps-1", info.playSessionId)
        assertEquals("src-1", info.mediaSources.single().id)
        val request = transport.requests.last()
        assertEquals("POST", request.method)
        assertTrue(request.path.startsWith("/Items/m1/PlaybackInfo"))
        assertNotNull(request.body)
        assertTrue(request.body!!.contains("DeviceProfile"))
    }
}

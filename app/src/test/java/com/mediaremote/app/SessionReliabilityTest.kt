package com.mediaremote.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reliability tests for persistent Emby sessions, server identity, automatic
 * rediscovery/reconnection, races between connection operations and logout.
 *
 * All tests use deterministic fakes for network/auth storage. They do NOT
 * claim real Emby server verification.
 */
class SessionReliabilityTest {

    // ------------------------------------------------------------------ fakes

    private data class Req(
        val token: String,
        val serverUrl: String,
        val method: String,
        val path: String,
        val body: String?
    )

    private class FakeTransport(
        @Volatile var handler: (Req) -> EmbyApiResponse = { okUser() }
    ) : EmbyTransport {
        val requests: MutableList<Req> =
            Collections.synchronizedList(mutableListOf<Req>())

        override fun request(
            session: EmbySession,
            method: String,
            path: String,
            body: String?,
            job: EmbyApiJob
        ): EmbyApiResponse {
            val req = Req(session.accessToken, session.serverUrl, method, path, body)
            requests.add(req)
            return handler(req)
        }
    }

    private class FakeAuth : EmbyAuthGateway {
        @Volatile
        var preflightHandler: (String) -> EmbyProbeOutcome = { url -> okProbe(url) }

        @Volatile
        var authenticateHandler: (String, String, String) -> EmbyLoginOutcome = { url, user, _ ->
            okLogin(url, user)
        }

        val preflightCalls: MutableList<String> =
            Collections.synchronizedList(mutableListOf<String>())
        val authenticateCalls = AtomicInteger()

        override fun preflight(rawUrl: String, job: EmbyAuthJob): EmbyProbeOutcome {
            preflightCalls.add(rawUrl)
            return preflightHandler(rawUrl)
        }

        override fun authenticate(
            rawUrl: String,
            username: String,
            password: String,
            job: EmbyAuthJob
        ): EmbyLoginOutcome {
            authenticateCalls.incrementAndGet()
            return authenticateHandler(rawUrl, username, password)
        }
    }

    private class FakeDiscovery(
        @Volatile var handler: () -> List<JSONObject> = { emptyList() }
    ) : EmbyDiscovery {
        val calls = AtomicInteger()
        override fun discoverServers(): List<JSONObject> {
            calls.incrementAndGet()
            return handler()
        }
    }

    private class FakeStorage : EmbySessionStorage {
        private val lock = Any()
        val sessions = LinkedHashMap<String, EmbySession>()
        val profileList = mutableListOf<EmbyProfile>()
        var activeKey: String? = null
        var saveCalls = 0
        var logoutCalls = 0
        var expiredCalls = 0
        var endpointUpdateCalls = 0
        var connectedCalls = 0
        val endpointUpdates = mutableListOf<String>()

        fun seed(session: EmbySession, active: Boolean = true) {
            synchronized(lock) {
                val key = session.profileKey.ifBlank { keyFor(session) }
                val saved = session.copy(
                    profileKey = key,
                    serverName = session.serverName.ifBlank { EmbyProfile.hostOf(session.serverUrl) }
                )
                sessions[key] = saved
                upsertProfile(saved, hasSession = true)
                if (active) activeKey = key
            }
        }

        private fun keyFor(session: EmbySession): String =
            if (session.serverId.isNotBlank()) {
                "sid:${session.serverId.lowercase()}:${session.userId.lowercase()}"
            } else {
                "url:${session.serverUrl.lowercase()}:${session.userId.lowercase()}"
            }

        private fun upsertProfile(session: EmbySession, hasSession: Boolean) {
            profileList.removeAll { it.key == session.profileKey }
            profileList.add(
                EmbyProfile(
                    key = session.profileKey,
                    serverUrl = session.serverUrl,
                    serverName = session.serverName,
                    serverId = session.serverId,
                    serverVersion = session.serverVersion,
                    userId = if (hasSession) session.userId else "",
                    userName = session.userName,
                    hasSession = hasSession,
                    lastUsedAt = 1000L,
                    lastConnectedAt = 1000L
                )
            )
        }

        @Synchronized
        override fun activeSession(): EmbySession? = activeKey?.let { sessions[it] }

        @Synchronized
        override fun profiles(): List<EmbyProfile> = profileList.toList()

        @Synchronized
        override fun saveSession(
            session: EmbySession,
            serverNameHint: String,
            serverVersionHint: String
        ): Boolean {
            saveCalls++
            val existing = if (session.profileKey.isNotBlank()) {
                sessions[session.profileKey]
            } else {
                sessions.values.firstOrNull {
                    session.serverId.isNotBlank() &&
                        it.serverId.equals(session.serverId, ignoreCase = true) &&
                        it.userId.equals(session.userId, ignoreCase = true)
                }
            }
            val key = existing?.profileKey?.takeIf { it.isNotBlank() }
                ?: session.profileKey.ifBlank { keyFor(session) }
            val saved = session.copy(
                profileKey = key,
                serverName = session.serverName.ifBlank { serverNameHint }
                    .ifBlank { EmbyProfile.hostOf(session.serverUrl) },
                serverVersion = session.serverVersion.ifBlank { serverVersionHint }
            )
            sessions[key] = saved
            activeKey = key
            upsertProfile(saved, hasSession = true)
            // Mirror the real store: other users of the same stable server ID
            // follow the new endpoint without changing their own tokens.
            if (saved.serverId.isNotBlank()) {
                for (otherKey in sessions.keys.toList()) {
                    if (otherKey == key) continue
                    val other = sessions[otherKey] ?: continue
                    if (!other.serverId.equals(saved.serverId, ignoreCase = true)) continue
                    sessions[otherKey] = other.copy(serverUrl = saved.serverUrl)
                }
            }
            return true
        }

        @Synchronized
        override fun logoutActive() {
            logoutCalls++
            val key = activeKey ?: return
            val session = sessions.remove(key) ?: return
            upsertProfile(session, hasSession = false)
        }

        @Synchronized
        override fun expireActive() {
            expiredCalls++
            val key = activeKey ?: return
            val session = sessions.remove(key) ?: return
            upsertProfile(session, hasSession = false)
        }

        @Synchronized
        override fun switchProfile(key: String): Boolean {
            if (profileList.none { it.key == key }) return false
            activeKey = key
            return true
        }

        @Synchronized
        override fun removeProfile(key: String): Boolean {
            val removed = profileList.removeAll { it.key == key }
            sessions.remove(key)
            if (activeKey == key) activeKey = profileList.firstOrNull()?.key
            return removed
        }

        @Synchronized
        override fun updateServerMetadata(
            profileKey: String,
            serverName: String,
            serverVersion: String,
            serverId: String
        ): Boolean {
            sessions[profileKey]?.let {
                sessions[profileKey] = it.copy(
                    serverName = serverName,
                    serverVersion = serverVersion,
                    serverId = serverId
                )
            }
            return true
        }

        @Synchronized
        override fun updateServerEndpoint(
            serverId: String,
            profileKey: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean {
            endpointUpdateCalls++
            endpointUpdates.add(serverUrl)
            var changed = false
            for (i in profileList.indices) {
                val p = profileList[i]
                val matches = (serverId.isNotBlank() && p.serverId.equals(serverId, true)) ||
                    (serverId.isBlank() && p.key == profileKey)
                if (!matches) continue
                profileList[i] = p.copy(
                    serverUrl = serverUrl,
                    serverName = serverName.ifBlank { p.serverName },
                    serverVersion = serverVersion.ifBlank { p.serverVersion }
                )
                changed = true
            }
            for (key in sessions.keys.toList()) {
                val existing = sessions[key] ?: continue
                val matches = (serverId.isNotBlank() && existing.serverId.equals(serverId, true)) ||
                    (serverId.isBlank() && key == profileKey)
                if (!matches) continue
                sessions[key] = existing.copy(
                    serverUrl = serverUrl,
                    serverName = serverName.ifBlank { existing.serverName },
                    serverVersion = serverVersion.ifBlank { existing.serverVersion }
                )
            }
            return changed
        }

        @Synchronized
        override fun markConnected(
            profileKey: String,
            serverId: String,
            serverUrl: String,
            serverName: String,
            serverVersion: String
        ): Boolean {
            connectedCalls++
            for (i in profileList.indices) {
                val p = profileList[i]
                val matches = p.key == profileKey ||
                    (serverId.isNotBlank() && p.serverId.equals(serverId, true))
                if (!matches) continue
                profileList[i] = p.copy(
                    serverUrl = serverUrl,
                    serverId = serverId.ifBlank { p.serverId },
                    serverName = serverName.ifBlank { p.serverName },
                    serverVersion = serverVersion.ifBlank { p.serverVersion }
                )
            }
            for (key in sessions.keys.toList()) {
                val existing = sessions[key] ?: continue
                val matches = key == profileKey ||
                    (serverId.isNotBlank() && existing.serverId.equals(serverId, true))
                if (!matches) continue
                sessions[key] = existing.copy(
                    serverUrl = serverUrl,
                    serverId = serverId.ifBlank { existing.serverId },
                    serverName = serverName.ifBlank { existing.serverName },
                    serverVersion = serverVersion.ifBlank { existing.serverVersion }
                )
            }
            return true
        }

        override fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean = true
        override fun clearRememberedCredentials() = Unit
    }

    private class FakePreferenceStore : PreferenceStore {
        val strings = mutableMapOf<String, String>()
        val booleans = mutableMapOf<String, Boolean>()
        override fun getString(key: String, defaultValue: String?): String? =
            strings[key] ?: defaultValue
        override fun putString(key: String, value: String) { strings[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            booleans[key] ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { booleans[key] = value }
        override fun remove(key: String) {
            strings.remove(key)
            booleans.remove(key)
        }
    }

    // -------------------------------------------------------------- fixtures

    companion object {
        private const val OLD_URL = "http://192.168.0.104:8096"
        private const val NEW_URL = "http://192.168.0.120:8096"
        private const val SERVER_ID = "srv-1"

        private fun okUser(id: String = "u1", name: String = "Alex"): EmbyApiResponse =
            EmbyApiResponse(200, JSONObject().put("Id", id).put("Name", name).toString())

        private fun okProbe(
            url: String,
            id: String = SERVER_ID,
            name: String = "Home Emby",
            version: String = "4.8.1"
        ): EmbyProbeOutcome = EmbyProbeOutcome(
            ok = true,
            server = JSONObject()
                .put("id", id)
                .put("name", name)
                .put("url", EmbyUrlUtils.normalizeServerUrl(url) ?: url)
                .put("version", version),
            status = 200,
            code = "",
            message = ""
        )

        private fun okLogin(
            url: String,
            user: String,
            token: String = "token-1",
            serverId: String = SERVER_ID
        ): EmbyLoginOutcome = EmbyLoginOutcome(
            ok = true,
            status = 200,
            code = "",
            message = "",
            server = JSONObject()
                .put("id", serverId)
                .put("name", "Home Emby")
                .put("version", "4.8.1"),
            session = EmbySession(
                serverUrl = EmbyUrlUtils.normalizeServerUrl(url) ?: url,
                accessToken = token,
                userId = "u1",
                userName = user,
                serverId = serverId
            )
        )

        private fun savedSession(
            key: String = "profile-1",
            url: String = OLD_URL,
            token: String = "token-1",
            userId: String = "u1",
            userName: String = "Alex",
            serverId: String = SERVER_ID
        ): EmbySession = EmbySession(
            profileKey = key,
            serverUrl = url,
            accessToken = token,
            userId = userId,
            userName = userName,
            serverId = serverId,
            serverName = "Home Emby",
            serverVersion = "4.8.0"
        )

        private fun serverJson(
            id: String = SERVER_ID,
            url: String,
            name: String = "Home Emby"
        ): JSONObject = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("url", url)
            .put("host", EmbyProfile.hostOf(url))
            .put("port", 8096)
            .put("version", "4.8.1")
    }

    private fun repository(
        storage: FakeStorage,
        auth: FakeAuth = FakeAuth(),
        transport: EmbyTransport = FakeTransport(),
        discovery: EmbyDiscovery = FakeDiscovery(),
        network: () -> Boolean = { true },
        retryDelayMs: Long = 0L,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    ): EmbyRepository = EmbyRepository(
        auth = auth,
        transport = transport,
        storage = storage,
        discovery = discovery,
        ioDispatcher = dispatcher,
        isNetworkAvailable = network,
        discoveryRetryDelayMs = retryDelayMs
    )

    // ---------------------------------------------------- login persistence

    @Test
    fun loginPersistsEncryptedSessionAndRestoresAfterAppRestart() = runTest {
        val storage = FakeStorage()
        val auth = FakeAuth()
        val transport = FakeTransport()
        val first = repository(storage, auth, transport)

        val login = first.login(OLD_URL, "Alex", "secret")
        assertTrue(login is ApiResult.Success)
        val active = storage.activeSession()
        assertNotNull(active)
        assertEquals("token-1", active!!.accessToken)
        assertEquals(SERVER_ID, active.serverId)
        assertEquals(ConnectionPhase.CONNECTED, first.sessionState.value.phase)

        // New process / repository instance sharing the persistent store.
        val auth2 = FakeAuth()
        val second = repository(storage, auth2, FakeTransport())
        val restored = second.restoreSession()

        assertTrue(restored is SessionState.Active)
        restored as SessionState.Active
        assertEquals("Alex", restored.user.name)
        assertEquals("token-1", restored.session.accessToken)
        assertEquals(oldUrl(), restored.session.serverUrl)
        assertEquals(0, auth2.authenticateCalls.get())
        assertEquals(1, auth2.preflightCalls.size)
        assertEquals("token-1", (second.sessionState.value as SessionState.Active).session.accessToken)
    }

    @Test
    fun validSavedSessionSurvivesDeviceRestartWithoutCredentials() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        val repo = repository(storage, auth, FakeTransport())

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Active)
        assertEquals(0, auth.authenticateCalls.get())
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)
        assertNotNull(storage.activeSession())
        // A second restore call for the already-active exact session is a
        // no-op and must not issue another request.
        val transport = FakeTransport()
        val repo2 = repository(storage, auth, transport)
        assertTrue(repo2.restoreSession() is SessionState.Active)
        val countAfterFirst = transport.requests.size
        assertTrue(repo2.restoreSession() is SessionState.Active)
        assertEquals(countAfterFirst, transport.requests.size)
    }

    @Test
    fun savedSessionIsNotRestoredTwiceWhenAlreadyActive() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val transport = FakeTransport()
        val repo = repository(storage, transport = transport)
        assertTrue(repo.restoreSession() is SessionState.Active)
        assertEquals(1, transport.requests.size)
        assertTrue(repo.restoreSession() is SessionState.Active)
        assertEquals(1, transport.requests.size)
    }

    // ------------------------------------------------------- reconnection

    @Test
    fun serverOfflineThenBackOnlineRestoresSavedSession() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        var online = false
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            if (online) okProbe(url) else EmbyProbeOutcome(
                false, null, 0, "EMBY_UNAVAILABLE", "Could not reach the Emby server."
            )
        }
        val transport = FakeTransport()
        val discovery = FakeDiscovery()
        val repo = repository(storage, auth, transport, discovery)

        val offline = repo.restoreSession()
        assertTrue(offline is SessionState.Offline)
        offline as SessionState.Offline
        assertEquals(ConnectionFailure.SERVER_UNREACHABLE, offline.failure)
        assertNotNull(storage.activeSession())
        assertEquals("token-1", storage.activeSession()!!.accessToken)
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)
        assertTrue(transport.requests.isEmpty())

        online = true
        val reconnected = repo.retryConnection()
        assertTrue(reconnected is SessionState.Active)
        assertEquals("Alex", (reconnected as SessionState.Active).user.name)
        assertEquals(0, auth.authenticateCalls.get())
        assertEquals(0, storage.expiredCalls)
    }

    @Test
    fun timeoutDuringValidationNeverLogsOutOrExpiresSession() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val transport = FakeTransport {
            EmbyApiResponse(0, "", "EMBY_TIMEOUT")
        }
        val repo = repository(storage, transport = transport)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Offline)
        state as SessionState.Offline
        assertEquals(ConnectionFailure.CONNECTION_TIMEOUT, state.failure)
        assertEquals(
            "The Emby server did not respond in time. Check the address and network.",
            state.message
        )
        assertNotNull(storage.activeSession())
        assertEquals("token-1", storage.activeSession()!!.accessToken)
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)

        // The server comes back: retry validates the same token.
        transport.handler = { okUser() }
        val back = repo.retryConnection()
        assertTrue(back is SessionState.Active)
        assertEquals("token-1", (back as SessionState.Active).session.accessToken)
    }

    @Test
    fun networkSwitchOfflineThenOnlineReconnectsWithoutLogout() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        var networkUp = false
        val auth = FakeAuth()
        val transport = FakeTransport()
        val repo = repository(storage, auth, transport, network = { networkUp })

        val offline = repo.restoreSession()
        assertTrue(offline is SessionState.Offline)
        offline as SessionState.Offline
        assertEquals(ConnectionFailure.NETWORK_UNAVAILABLE, offline.failure)
        assertTrue(offline.message.contains("saved Emby session is intact"))
        assertTrue(transport.requests.isEmpty())
        assertEquals(0, auth.preflightCalls.size)
        assertNotNull(storage.activeSession())
        assertEquals(0, storage.logoutCalls)
        assertEquals(0, storage.expiredCalls)

        networkUp = true
        val reconnected = repo.retryConnection()
        assertTrue(reconnected is SessionState.Active)
        assertEquals(0, auth.authenticateCalls.get())
        assertEquals(1, auth.preflightCalls.size)
        assertEquals(1, transport.requests.size)
    }

    // -------------------------------------------------- server identity/IP

    @Test
    fun ipChangeWithSameServerIdRediscoversAndReusesSavedSession() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            when {
                url.contains("192.168.0.104") -> EmbyProbeOutcome(
                    false, null, 0, "EMBY_UNAVAILABLE", "Could not reach the Emby server."
                )
                url.contains("192.168.0.120") -> okProbe(url)
                else -> EmbyProbeOutcome(false, null, 0, "EMBY_UNAVAILABLE", "Unreachable")
            }
        }
        val discovery = FakeDiscovery {
            listOf(serverJson(url = NEW_URL))
        }
        val transport = FakeTransport { req ->
            if (req.serverUrl == NEW_URL && req.token == "token-1" && req.path == "/Users/u1") {
                okUser()
            } else {
                EmbyApiResponse(500, "{}")
            }
        }
        val repo = repository(storage, auth, transport, discovery)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Active)
        state as SessionState.Active
        // Same authenticated user and token; only the endpoint changed.
        assertEquals("token-1", state.session.accessToken)
        assertEquals("u1", state.session.userId)
        assertEquals("Alex", state.user.name)
        assertEquals(NEW_URL, state.session.serverUrl)
        assertTrue(state.connectionNotice.contains("Server IP address changed"))
        assertTrue(state.connectionNotice.contains("192.168.0.120:8096"))
        assertEquals(0, auth.authenticateCalls.get())
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)

        // Saved storage was updated and no token went to the old address.
        assertEquals(NEW_URL, storage.activeSession()!!.serverUrl)
        assertEquals("token-1", storage.activeSession()!!.accessToken)
        assertTrue(storage.endpointUpdates.contains(NEW_URL))
        assertTrue(transport.requests.any {
            it.serverUrl == NEW_URL && it.path == "/Users/u1" && it.token == "token-1"
        })
        assertFalse(transport.requests.any { it.serverUrl == OLD_URL })
        assertEquals(1, discovery.calls.get())

        // Next restart uses the updated endpoint directly, without a scan.
        val nextDiscovery = FakeDiscovery()
        val nextAuth = FakeAuth()
        val restarted = repository(storage, nextAuth, FakeTransport(), nextDiscovery)
        val nextState = restarted.restoreSession()
        assertTrue(nextState is SessionState.Active)
        assertEquals(NEW_URL, (nextState as SessionState.Active).session.serverUrl)
        assertEquals("token-1", nextState.session.accessToken)
        assertEquals(0, nextDiscovery.calls.get())
        assertEquals(0, nextAuth.authenticateCalls.get())
    }

    @Test
    fun ipChangeUpdatesOtherSavedUsersOfSameServerWithoutTouchingTokens() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession(key = "p1", userId = "u1", userName = "Alex"))
        storage.seed(savedSession(key = "p2", userId = "u2", userName = "Blair", token = "token-2"), active = false)
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            if (url.contains("192.168.0.104")) {
                EmbyProbeOutcome(false, null, 0, "EMBY_UNAVAILABLE", "Unreachable")
            } else okProbe(url)
        }
        val discovery = FakeDiscovery { listOf(serverJson(url = NEW_URL)) }
        val transport = FakeTransport()
        val repo = repository(storage, auth, transport, discovery)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Active)
        assertEquals(NEW_URL, storage.sessions["p1"]!!.serverUrl)
        assertEquals(NEW_URL, storage.sessions["p2"]!!.serverUrl)
        assertEquals("token-1", storage.sessions["p1"]!!.accessToken)
        assertEquals("token-2", storage.sessions["p2"]!!.accessToken)
        assertEquals("u2", storage.sessions["p2"]!!.userId)
    }

    @Test
    fun identityMismatchNeverSendsTokenToDifferentServerAndKeepsSession() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            okProbe(url, id = "srv-other", name = "Someone Else's Server")
        }
        val discovery = FakeDiscovery { emptyList() }
        val transport = FakeTransport()
        val repo = repository(storage, auth, transport, discovery)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Offline)
        state as SessionState.Offline
        assertEquals(ConnectionFailure.IDENTITY_MISMATCH, state.failure)
        // The saved token was never transmitted to the mismatched server.
        assertTrue(transport.requests.isEmpty())
        assertNotNull(storage.activeSession())
        assertEquals("token-1", storage.activeSession()!!.accessToken)
        assertEquals(OLD_URL, storage.activeSession()!!.serverUrl)
        assertEquals(SERVER_ID, storage.activeSession()!!.serverId)
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)
    }

    @Test
    fun identityMismatchStillRediscoveriesSameServerAtNewAddress() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            if (url.contains("192.168.0.104")) {
                // Old IP now belongs to a different Emby server.
                okProbe(url, id = "srv-other", name = "Other Server")
            } else {
                okProbe(url)
            }
        }
        val discovery = FakeDiscovery { listOf(serverJson(id = "srv-other", url = "http://192.168.0.130:8096"), serverJson(url = NEW_URL)) }
        val transport = FakeTransport()
        val repo = repository(storage, auth, transport, discovery)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Active)
        state as SessionState.Active
        assertEquals(NEW_URL, state.session.serverUrl)
        assertEquals("token-1", state.session.accessToken)
        assertTrue(transport.requests.all { it.serverUrl == NEW_URL })
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun invalidTokenExpiresOnlyTokenAndRetainsProfile() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        val transport = FakeTransport {
            EmbyApiResponse(401, JSONObject().put("Message", "Invalid token").toString())
        }
        val repo = repository(storage, auth, transport)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Expired)
        state as SessionState.Expired
        assertEquals(ConnectionPhase.AUTHENTICATION_REQUIRED, state.phase)
        assertEquals("Alex", state.profile?.userName)
        assertNull(storage.activeSession())
        assertEquals(1, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)
        assertTrue(storage.profiles().isNotEmpty())
        assertEquals(0, auth.authenticateCalls.get())
    }

    // -------------------------------------------------------------- logout

    @Test
    fun explicitLogoutClearsOnlyAuthenticatedSessionAndKeepsPreferences() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession(key = "p1"))
        storage.seed(savedSession(key = "p2", userId = "u2", userName = "Blair", token = "token-2"), active = false)
        val prefStore = FakePreferenceStore()
        val preferences = AppPreferences(prefStore)
        preferences.preferTranscode = true
        preferences.gridView = false
        preferences.autoPlayNext = false
        preferences.setShortsAutoDetect(false)
        preferences.setShortsMaxDurationSeconds(90)
        preferences.setShortsAspectRatioThreshold(1.8)
        preferences.shortsLastItemId = "item-7"

        val transport = FakeTransport()
        val repo = repository(storage, transport = transport)

        repo.logout()
        // Best-effort server revocation is fired asynchronously.
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline &&
            transport.requests.none { it.path == "/Sessions/Logout" }
        ) {
            Thread.sleep(10)
        }

        assertTrue(repo.sessionState.value is SessionState.NoSession)
        assertNull(storage.activeSession())
        assertEquals(1, storage.logoutCalls)
        assertTrue(transport.requests.any { it.method == "POST" && it.path == "/Sessions/Logout" })
        // Other saved profiles are untouched; the active profile remains saved
        // without a token so the user can sign in again.
        assertEquals(2, storage.profiles().size)
        assertEquals("token-2", storage.sessions["p2"]?.accessToken)
        assertFalse(storage.profiles().first { it.key == "p1" }.hasSession)

        // Unrelated user preferences are untouched.
        val restored = AppPreferences(prefStore)
        assertTrue(restored.preferTranscode)
        assertFalse(restored.gridView)
        assertFalse(restored.autoPlayNext)
        assertFalse(restored.shortsSettings.value.autoDetect)
        assertEquals(90, restored.shortsSettings.value.maxDurationSeconds)
        assertEquals(1.8, restored.shortsSettings.value.aspectRatioThreshold, 0.0001)
        assertEquals("item-7", restored.shortsLastItemId)

        // Next launch does not silently restore the logged-out session.
        val auth = FakeAuth()
        val next = repository(storage, auth, FakeTransport())
        val launch = next.restoreSession()
        assertTrue(launch is SessionState.NoSession)
        assertEquals(0, auth.preflightCalls.size)
        assertEquals(0, auth.authenticateCalls.get())
    }

    @Test
    fun logoutWorksWhileServerOfflineAndNeverShowsActiveAgain() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val transport = FakeTransport { EmbyApiResponse(0, "", "EMBY_UNAVAILABLE") }
        val repo = repository(storage, transport = transport)

        val offline = repo.restoreSession()
        assertTrue(offline is SessionState.Offline)
        assertNotNull(storage.activeSession())

        repo.logout()
        assertTrue(repo.sessionState.value is SessionState.NoSession)
        assertNull(storage.activeSession())
        assertEquals(1, storage.logoutCalls)
    }

    // -------------------------------------------------- races / stale work

    @Test
    fun logoutDuringBlockedRestoreCannotResurrectSession() = runBlocking {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = object : EmbyTransport {
            override fun request(
                session: EmbySession,
                method: String,
                path: String,
                body: String?,
                job: EmbyApiJob
            ): EmbyApiResponse {
                if (path == "/Users/u1" && method == "GET") {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    return EmbyApiResponse(401, JSONObject().put("Message", "Invalid token").toString())
                }
                return EmbyApiResponse(200, "{}")
            }
        }
        val repo = repository(
            storage = storage,
            auth = FakeAuth(),
            transport = blocking,
            dispatcher = Dispatchers.Default
        )

        val restore = async(Dispatchers.Default) { repo.restoreSession() }
        assertTrue("restore did not reach token validation", started.await(5, TimeUnit.SECONDS))

        repo.logout()
        assertTrue(repo.sessionState.value is SessionState.NoSession)
        assertNull(storage.activeSession())

        release.countDown()
        restore.await()

        assertTrue(repo.sessionState.value is SessionState.NoSession)
        assertNull(storage.activeSession())
        assertEquals(0, storage.expiredCalls)
        assertEquals(1, storage.logoutCalls)
    }

    @Test
    fun staleFailedRestoreCannotOverwriteNewerSuccessfulLogin() = runBlocking {
        val storage = FakeStorage()
        storage.seed(savedSession(token = "token-old"))
        val oldProbeStarted = CountDownLatch(1)
        val releaseOldProbe = CountDownLatch(1)
        val auth = FakeAuth()
        auth.preflightHandler = { url ->
            if (url.contains("192.168.0.104")) {
                oldProbeStarted.countDown()
                releaseOldProbe.await(5, TimeUnit.SECONDS)
                EmbyProbeOutcome(false, null, 0, "EMBY_TIMEOUT", "Timed out")
            } else {
                okProbe(url)
            }
        }
        auth.authenticateHandler = { url, user, _ -> okLogin(url, user, token = "token-new") }
        val transport = FakeTransport()
        val repo = repository(
            storage = storage,
            auth = auth,
            transport = transport,
            dispatcher = Dispatchers.Default
        )

        val staleRestore = async(Dispatchers.Default) { repo.restoreSession() }
        assertTrue("stale restore did not start preflight", oldProbeStarted.await(5, TimeUnit.SECONDS))

        // A fresh interactive sign-in succeeds while the old restore is blocked.
        val login = repo.login(OLD_URL, "Alex", "secret")
        assertTrue(login is ApiResult.Success)
        val afterLogin = repo.sessionState.value
        assertTrue(afterLogin is SessionState.Active)
        assertEquals("token-new", (afterLogin as SessionState.Active).session.accessToken)
        assertEquals("token-new", storage.activeSession()!!.accessToken)

        releaseOldProbe.countDown()
        staleRestore.await()

        val final = repo.sessionState.value
        assertTrue(final is SessionState.Active)
        final as SessionState.Active
        assertEquals("token-new", final.session.accessToken)
        assertEquals("token-new", storage.activeSession()!!.accessToken)
        assertEquals(0, storage.expiredCalls)
        assertEquals(0, storage.logoutCalls)
        // No request was ever validated with the stale token after login.
        assertFalse(transport.requests.any { it.token == "token-old" })
    }

    @Test
    fun concurrentRestoreCallsDoNotValidateTwice() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val transport = FakeTransport()
        val repo = repository(storage, transport = transport)

        val a = repo.restoreSession()
        val b = repo.restoreSession()

        assertTrue(a is SessionState.Active)
        assertTrue(b is SessionState.Active)
        assertEquals(1, transport.requests.size)
    }

    // ----------------------------------------------------------- discovery

    @Test
    fun discoveryRetriesAfterEmptyFirstAttemptAndSucceeds() = runTest {
        val storage = FakeStorage()
        val discovery = FakeDiscovery()
        var call = 0
        discovery.handler = {
            call++
            if (call == 1) emptyList() else listOf(serverJson(url = OLD_URL))
        }
        val repo = repository(storage, discovery = discovery, retryDelayMs = 0L)

        val servers = repo.discoverServers(force = true)

        assertEquals(1, servers.size)
        assertEquals(OLD_URL, servers.first().url)
        assertEquals(SERVER_ID, servers.first().id)
        assertEquals(2, discovery.calls.get())
    }

    @Test
    fun emptyDiscoveryAfterRetriesDoesNotClearSavedSession() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val auth = FakeAuth()
        auth.preflightHandler = {
            EmbyProbeOutcome(false, null, 0, "EMBY_UNAVAILABLE", "Could not reach the Emby server.")
        }
        val discovery = FakeDiscovery { emptyList() }
        val repo = repository(storage, auth, FakeTransport(), discovery, retryDelayMs = 0L)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Offline)
        assertEquals(2, discovery.calls.get())
        assertNotNull(storage.activeSession())
        assertEquals("token-1", storage.activeSession()!!.accessToken)
        assertEquals(0, storage.expiredCalls)
    }

    @Test
    fun concurrentDiscoveryRequestsShareOneScan() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val discovery = FakeDiscovery()
        discovery.handler = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            listOf(serverJson(url = OLD_URL))
        }
        val repo = repository(
            storage = FakeStorage(),
            discovery = discovery,
            dispatcher = Dispatchers.Default
        )

        val first = async(Dispatchers.Default) { repo.discoverServers(force = true) }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = async(Dispatchers.Default) { repo.discoverServers(force = true) }
        // Let the second caller start and queue behind the in-flight scan.
        delay(250)
        release.countDown()
        val a = first.await()
        val b = second.await()

        assertEquals(1, a.size)
        assertEquals(a, b)
        assertEquals(1, discovery.calls.get())
    }

    @Test
    fun discoveryDeduplicatesServersByUrlAndStableId() = runTest {
        val storage = FakeStorage()
        val raw = listOf(
            serverJson(id = "srv-a", url = "http://192.168.0.10:8096"),
            serverJson(id = "srv-b", url = "http://192.168.0.10:8096"),
            serverJson(id = "srv-c", url = "http://192.168.0.11:8096"),
            serverJson(id = "srv-a", url = "http://192.168.0.12:8096")
        )
        val discovery = FakeDiscovery { raw }
        val repo = repository(storage, discovery = discovery)

        val servers = repo.discoverServers(force = true)

        assertEquals(2, servers.size)
        assertEquals(
            listOf("http://192.168.0.10:8096", "http://192.168.0.11:8096"),
            servers.map { it.url }
        )
    }

    @Test
    fun discoveryEndpointBuilderHandlesSchemePortAndFallbacks() {
        val client = DiscoveryClient()
        assertEquals(
            "http://192.168.0.9:8096",
            client.buildEmbyEndpointUrl("http://192.168.0.5:8096", "192.168.0.9")
        )
        assertEquals(
            "http://192.168.0.9:8096",
            client.buildEmbyEndpointUrl("192.168.0.5", "192.168.0.9")
        )
        assertEquals(
            "https://192.168.0.9:8920",
            client.buildEmbyEndpointUrl("https://192.168.0.5:8920/emby", "192.168.0.9")
        )
        assertEquals(
            "http://192.168.0.9:8097",
            client.buildEmbyEndpointUrl("http://192.168.0.5:8097", "192.168.0.9")
        )
        assertEquals(
            "http://192.168.0.9:8096",
            client.buildEmbyEndpointUrl("", "192.168.0.9")
        )
    }

    // ------------------------------------------------------- profile keys

    @Test
    fun profileKeyIsStableAcrossServerIpChangesWhenServerIdKnown() {
        val a = EmbySessionStore.profileKey("http://192.168.0.104:8096", "u1", "srv-1")
        val b = EmbySessionStore.profileKey("http://192.168.0.120:8096", "u1", "srv-1")
        val c = EmbySessionStore.profileKey("https://emby.example.com:8920/", "u1", "SRV-1")
        assertEquals(a, b)
        assertEquals(a, c)

        val otherUser = EmbySessionStore.profileKey("http://192.168.0.120:8096", "u2", "srv-1")
        val otherServer = EmbySessionStore.profileKey("http://192.168.0.120:8096", "u1", "srv-2")
        assertFalse(a == otherUser)
        assertFalse(a == otherServer)
    }

    @Test
    fun legacyProfileKeyStillUsesUrlWhenServerIdUnknown() {
        val a = EmbySessionStore.profileKey("http://192.168.0.104:8096", "u1")
        val b = EmbySessionStore.profileKey("http://192.168.0.120:8096", "u1")
        val same = EmbySessionStore.profileKey("http://192.168.0.104:8096/", "u1")
        assertFalse(a == b)
        assertEquals(a, same)
    }

    @Test
    fun profileKeySanitizesUserSpecificSuffix() {
        val key = EmbySessionStore.profileKey("http://10.0.0.5:8096", "user/with spaces&chars", "srv-1")
        assertTrue(key.contains("_"))
        assertFalse(key.contains("/"))
        assertFalse(key.contains(" "))
        assertFalse(key.contains("&"))
    }

    // -------------------------------------------------------- small helpers

    private fun oldUrl(): String = OLD_URL

    @Test
    fun serverNameIsShownWhenOffline() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession().copy(serverName = "Living Room Emby"))
        val auth = FakeAuth()
        auth.preflightHandler = {
            EmbyProbeOutcome(false, null, 0, "EMBY_UNAVAILABLE", "Could not reach the Emby server.")
        }
        val repo = repository(storage, auth, FakeTransport(), FakeDiscovery(), retryDelayMs = 0L)

        val state = repo.restoreSession()

        assertTrue(state is SessionState.Offline)
        state as SessionState.Offline
        assertEquals("Living Room Emby", state.serverName)
        assertEquals(OLD_URL, state.session.serverUrl)
        assertEquals("token-1", state.session.accessToken)
    }

    @Test
    fun discoveryResultsDoNotContainSecrets() = runTest {
        val storage = FakeStorage()
        storage.seed(savedSession())
        val discovery = FakeDiscovery { listOf(serverJson(url = OLD_URL)) }
        val repo = repository(storage, discovery = discovery)

        val servers = repo.discoverServers(force = true)
        val json = JSONArray()
        servers.forEach { json.put(it.toJson()) }
        val text = json.toString()

        assertFalse(text.contains("token-1"))
        assertFalse(text.contains("accessToken"))
    }
}

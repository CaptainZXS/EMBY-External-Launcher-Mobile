package com.mediaremote.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Transport abstraction over the authenticated Emby HTTP client. */
interface EmbyTransport {
    fun request(
        session: EmbySession,
        method: String,
        path: String,
        body: String? = null,
        job: EmbyApiJob = EmbyApiJob()
    ): EmbyApiResponse
}

class HttpEmbyTransport(private val client: EmbyHttpClient) : EmbyTransport {
    override fun request(
        session: EmbySession,
        method: String,
        path: String,
        body: String?,
        job: EmbyApiJob
    ): EmbyApiResponse = client.request(session, method, path, body, job)
}

/** Authentication abstraction (public probe + username/password login). */
interface EmbyAuthGateway {
    fun preflight(rawUrl: String, job: EmbyAuthJob): EmbyProbeOutcome
    fun authenticate(rawUrl: String, username: String, password: String, job: EmbyAuthJob): EmbyLoginOutcome
}

class AndroidEmbyAuthGateway(private val client: EmbyAuthClient) : EmbyAuthGateway {
    override fun preflight(rawUrl: String, job: EmbyAuthJob) = client.preflight(rawUrl, job)
    override fun authenticate(rawUrl: String, username: String, password: String, job: EmbyAuthJob) =
        client.authenticate(rawUrl, username, password, job)
}

/** Persistence abstraction for saved profiles and encrypted sessions. */
interface EmbySessionStorage {
    fun activeSession(): EmbySession?
    fun profiles(): List<EmbyProfile>
    fun saveSession(session: EmbySession, serverNameHint: String = "", serverVersionHint: String = ""): Boolean
    fun logoutActive()
    fun expireActive()
    fun switchProfile(key: String): Boolean
    fun removeProfile(key: String): Boolean
    fun updateServerMetadata(profileKey: String, serverName: String, serverVersion: String, serverId: String): Boolean
    fun updateServerEndpoint(
        serverId: String,
        profileKey: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean
    fun markConnected(
        profileKey: String,
        serverId: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean
    fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean
    fun clearRememberedCredentials()
}

class AndroidEmbySessionStorage(private val store: EmbySessionStore) : EmbySessionStorage {
    override fun activeSession(): EmbySession? = store.activeSession()
    override fun profiles(): List<EmbyProfile> = store.profileList()
    override fun saveSession(session: EmbySession, serverNameHint: String, serverVersionHint: String): Boolean =
        store.saveSession(session, serverNameHint, serverVersionHint)
    override fun logoutActive() = store.logoutActive()
    override fun expireActive() = store.expireActive()
    override fun switchProfile(key: String): Boolean = store.switchProfile(key)
    override fun removeProfile(key: String): Boolean = store.removeProfile(key)
    override fun updateServerMetadata(profileKey: String, serverName: String, serverVersion: String, serverId: String): Boolean =
        store.updateServerMetadata(profileKey, serverName, serverVersion, serverId)
    override fun updateServerEndpoint(
        serverId: String,
        profileKey: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean = store.updateServerEndpoint(serverId, profileKey, serverUrl, serverName, serverVersion)
    override fun markConnected(
        profileKey: String,
        serverId: String,
        serverUrl: String,
        serverName: String,
        serverVersion: String
    ): Boolean = store.markConnected(profileKey, serverId, serverUrl, serverName, serverVersion)
    override fun saveRememberedCredentials(serverUrl: String, username: String, password: String): Boolean =
        store.saveRememberedCredentials(serverUrl, username, password)
    override fun clearRememberedCredentials() = store.clearRememberedCredentials()
}

/** LAN discovery abstraction (UDP 7359 Emby server discovery). */
interface EmbyDiscovery {
    fun discoverServers(): List<JSONObject>
}

class AndroidEmbyDiscovery(
    private val client: DiscoveryClient,
    private val localServerDetector: LocalServerDetector? = null
) : EmbyDiscovery {
    override fun discoverServers(): List<JSONObject> {
        val results = mutableListOf<JSONObject>()
        // Loopback-only local Emby server on this device (never LAN/remote hosts).
        try {
            val local = localServerDetector?.detect()
            if (local != null) {
                results.add(JSONObject()
                    .put("id", local.serverId)
                    .put("name", local.serverName)
                    .put("url", local.url)
                    .put("version", local.version)
                    .put("local", true))
            }
        } catch (_: Exception) { }
        try {
            results.addAll(client.discoverEmbyServers())
        } catch (_: Exception) { }
        return results
    }
}

/** Explicit connection lifecycle phases (kept separate from authentication). */
enum class ConnectionPhase {
    RESTORING_SESSION,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    SERVER_UNAVAILABLE,
    AUTHENTICATION_REQUIRED,
    LOGGED_OUT
}

/** Classified reason a saved session could not be connected right now. */
enum class ConnectionFailure {
    NETWORK_UNAVAILABLE,
    SERVER_UNREACHABLE,
    CONNECTION_TIMEOUT,
    DNS_FAILURE,
    TLS_ERROR,
    CLEARTEXT_BLOCKED,
    SERVER_ERROR,
    IDENTITY_MISMATCH,
    TOKEN_REJECTED,
    UNKNOWN
}

/** High-level session state consumed by the launcher UI. */
sealed interface SessionState {
    val phase: ConnectionPhase

    /** Startup state before persistent storage has been inspected. */
    data object Loading : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.RESTORING_SESSION
    }

    /** A saved session exists and is being restored/reconnected. */
    data class Restoring(
        val session: EmbySession,
        val profiles: List<EmbyProfile> = emptyList(),
        val serverName: String = "",
        val message: String = "Restoring your Emby session…"
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.RESTORING_SESSION
    }

    /** No saved authenticated session; the sign-in screen is shown. */
    data class NoSession(val profiles: List<EmbyProfile> = emptyList()) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.LOGGED_OUT
    }

    data class Active(
        val session: EmbySession,
        val user: EmbyUser,
        val profiles: List<EmbyProfile>,
        val serverName: String = "",
        val serverVersion: String = "",
        /** One-off notice, e.g. the saved server was found at a new IP address. */
        val connectionNotice: String = ""
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.CONNECTED
    }

    /** Saved session is intact; the saved endpoint is being re-discovered. */
    data class Reconnecting(
        val session: EmbySession,
        val profiles: List<EmbyProfile> = emptyList(),
        val serverName: String = "",
        val previousUrl: String = "",
        val newUrl: String = "",
        val message: String = "Reconnecting to your saved Emby server…",
        val failure: ConnectionFailure? = null
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.RECONNECTING
    }

    /**
     * The saved endpoint/server cannot be reached right now. The encrypted
     * access token and user profile are preserved; this is NOT a logout.
     */
    data class Offline(
        val session: EmbySession,
        val profiles: List<EmbyProfile>,
        val message: String,
        val failure: ConnectionFailure = ConnectionFailure.SERVER_UNREACHABLE,
        val serverName: String = ""
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.SERVER_UNAVAILABLE
    }

    /** The server explicitly rejected the saved token (HTTP 401/403). */
    data class Expired(
        val profile: EmbyProfile?,
        val profiles: List<EmbyProfile>,
        val message: String
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.AUTHENTICATION_REQUIRED
    }

    data class Error(
        val message: String,
        val profiles: List<EmbyProfile> = emptyList(),
        val failure: ConnectionFailure = ConnectionFailure.UNKNOWN
    ) : SessionState {
        override val phase: ConnectionPhase get() = ConnectionPhase.SERVER_UNAVAILABLE
    }
}

data class HomeLoadResult(
    val sections: List<EmbyHomeSection>,
    val serverDriven: Boolean,
    val warning: String = ""
)

data class PlaybackInfoResult(
    val playSessionId: String,
    val mediaSources: List<EmbyMediaSource>
)

/**
 * Emby server repository.
 *
 * - Owns session lifecycle (restore/validate, login, logout, profile switch).
 * - Restores sessions automatically and never discards a saved session for a
 *   transient network failure; only a server 401 marks the token expired.
 * - All network calls run on [ioDispatcher]; UI code observes [sessionState]
 *   and receives [ApiResult] values.
 * - Uses documented Emby endpoints from the REA research (see comments).
 */
class EmbyRepository(
    private val auth: EmbyAuthGateway,
    private val transport: EmbyTransport,
    private val storage: EmbySessionStorage,
    private val discovery: EmbyDiscovery,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isNetworkAvailable: () -> Boolean = { true },
    private val discoveryRetryDelayMs: Long = 350L,
    private val offlineCache: OfflineCacheProvider? = null,
    private val onSessionConnected: ((EmbySession) -> Unit)? = null,
    private val autoDiscoveryEnabled: () -> Boolean = { true }
) {
    private val _sessionState = MutableStateFlow<SessionState>(SessionState.Loading)
    val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    private val _discoveredServers = MutableStateFlow<List<EmbyServerInfo>>(emptyList())
    val discoveredServers: StateFlow<List<EmbyServerInfo>> = _discoveredServers.asStateFlow()

    private val reportChannel = Channel<PlaybackReport>(Channel.UNLIMITED)
    private val reportPumpStarted = AtomicBoolean(false)
    private val reportScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** Serializes restore/reconnect pipelines so two scans never race. */
    private val restoreMutex = Mutex()
    private val discoveryMutex = Mutex()
    /** Serializes credential mutations (login save/logout/expire). */
    private val sessionMutex = Mutex()

    /**
     * Incremented by every operation that supersedes in-flight connection work
     * (login success, logout, profile switch). Stale network results are
     * discarded instead of overwriting a newer connection or logout.
     */
    private val connectionEpoch = AtomicLong(0)

    @Volatile
    private var lastDiscoveredServers: List<EmbyServerInfo> = emptyList()

    @Volatile
    private var lastDiscoveryFinishedNanos: Long = 0L

    @Volatile
    private var cachedHomeProfileKey: String? = null

    @Volatile
    private var cachedHomeResult: HomeLoadResult? = null

    fun profiles(): List<EmbyProfile> = storage.profiles()

    fun activeSessionOrNull(): EmbySession? = storage.activeSession()

    fun cachedSession(): EmbySession? = storage.activeSession()

    /**
     * Last successfully loaded home feed for the currently active profile.
     * Used to populate Customize Home immediately without a duplicate request.
     */
    fun cachedHome(): HomeLoadResult? {
        val activeKey = storage.activeSession()?.profileKey ?: return null
        return if (activeKey == cachedHomeProfileKey) cachedHomeResult else null
    }

    private fun clearHomeCache() {
        cachedHomeProfileKey = null
        cachedHomeResult = null
    }

    /** Dismiss the one-off "server address changed" notice on the dashboard. */
    fun clearConnectionNotice() {
        val current = _sessionState.value
        if (current is SessionState.Active && current.connectionNotice.isNotBlank()) {
            _sessionState.value = current.copy(connectionNotice = "")
        }
    }

    // ------------------------------------------------------------------ session lifecycle

    /**
     * Restore the saved authenticated session.
     *
     * Order:
     *  1. Load the saved profile + Keystore-encrypted token.
     *  2. Verify the saved endpoint's stable Emby server identity (without
     *     sending the token to an unknown server).
     *  3. Validate the token (`GET /Users/{userId}`).
     *  4. If the endpoint is unreachable, run LAN discovery, find the server
     *     with the same stable server ID, update its saved URL and retry with
     *     the existing token (no username/password required).
     *
     * Only an explicit 401/403 from the saved server expires the token; all
     * transport/timeout failures preserve the saved session and report a
     * classified [ConnectionFailure].
     */
    suspend fun restoreSession(force: Boolean = false): SessionState = withContext(ioDispatcher) {
        restoreMutex.withLock {
            val session = storage.activeSession()
            val profiles = storage.profiles()
            if (session == null) {
                val epoch = connectionEpoch.incrementAndGet()
                return@withLock commit(epoch, SessionState.NoSession(profiles))
            }
            if (!force) {
                val current = _sessionState.value
                if (current is SessionState.Active &&
                    current.session.profileKey == session.profileKey &&
                    current.session.accessToken == session.accessToken &&
                    current.session.serverUrl == session.serverUrl &&
                    current.session.userId == session.userId
                ) {
                    // Already validated this exact session; do not send another
                    // request or disturb a newer operation's epoch.
                    return@withLock current
                }
            }
            val epoch = connectionEpoch.incrementAndGet()
            val serverName = displayName(session)
            if (!isNetworkAvailable()) {
                val failure = ConnectionFailure.NETWORK_UNAVAILABLE
                val state = SessionState.Offline(
                    session = session,
                    profiles = profiles,
                    message = failureMessage(failure),
                    failure = failure,
                    serverName = serverName
                )
                return@withLock commit(epoch, state)
            }
            commit(epoch, SessionState.Restoring(session, profiles, serverName, "Restoring your Emby session…"))
            validateAndRestore(session, epoch, allowDiscovery = true, endpointNotice = "")
        }
    }

    /** Explicit user retry (Try Again): always revalidate/rediscover. */
    suspend fun retryConnection(): SessionState = restoreSession(force = true)

    private suspend fun validateAndRestore(
        session: EmbySession,
        epoch: Long,
        allowDiscovery: Boolean,
        endpointNotice: String
    ): SessionState {
        val probe = auth.preflight(session.serverUrl, EmbyAuthJob("restore-probe"))
        val probeServer = probe.server
        if (probe.ok && probeServer != null) {
            val probeId = probeServer.str("id").trim()
            if (session.serverId.isNotBlank() && probeId.isNotBlank() &&
                !probeId.equals(session.serverId, ignoreCase = true)
            ) {
                val failure = ConnectionFailure.IDENTITY_MISMATCH
                if (allowDiscovery && autoDiscoveryEnabled()) {
                    return rediscoverAndRestore(session, epoch, failure)
                }
                val state = SessionState.Error(
                    message = "The server at ${session.serverUrl} is not the saved Emby server " +
                        "(${displayName(session)}). Your saved session was kept.",
                    profiles = storage.profiles(),
                    failure = failure
                )
                return commit(epoch, state)
            }
            return validateTokenAt(session, epoch, probeServer, probeId, endpointNotice)
        }
        val failure = classifyProbeFailure(probe)
        if (allowDiscovery && autoDiscoveryEnabled() && session.serverId.isNotBlank()) {
            return rediscoverAndRestore(session, epoch, failure)
        }
        val state = SessionState.Offline(
            session = session,
            profiles = storage.profiles(),
            message = probe.message.ifBlank { failureMessage(failure) },
            failure = failure,
            serverName = displayName(session)
        )
        return commit(epoch, state)
    }

    private suspend fun validateTokenAt(
        session: EmbySession,
        epoch: Long,
        probeServer: JSONObject,
        probeId: String,
        endpointNotice: String
    ): SessionState {
        val serverName = probeServer.str("name").ifBlank { session.serverName }.ifBlank { displayName(session) }
        val serverVersion = probeServer.str("version").ifBlank { session.serverVersion }
        val serverId = probeId.ifBlank { session.serverId }
        val serverUrl = EmbyUrlUtils.normalizeServerUrl(probeServer.str("url")) ?: session.serverUrl
        val effective = session.copy(
            serverUrl = serverUrl,
            serverName = serverName,
            serverVersion = serverVersion,
            serverId = serverId
        )
        val validation = transport.request(
            effective,
            "GET",
            "/Users/${EmbyFormat.encode(effective.userId)}",
            null
        )
        val state: SessionState = when {
            validation.status in 200..299 -> {
                // A newer login/logout superseded this validation: never let a
                // stale success rewrite the current endpoint/profile metadata.
                sessionMutex.withLock {
                    if (!isCurrentEpoch(epoch)) return _sessionState.value
                    val userObj = parseJsonObject(validation.body)
                    val user = EmbyUser.fromJson(userObj) ?: EmbyUser(effective.userId, effective.userName)
                    storage.markConnected(
                        effective.profileKey,
                        serverId,
                        serverUrl,
                        serverName,
                        serverVersion
                    )
                    if (!sameServerUrl(session.serverUrl, serverUrl)) clearHomeCache()
                    SessionState.Active(
                        session = effective,
                        user = user,
                        profiles = storage.profiles(),
                        serverName = serverName,
                        serverVersion = serverVersion,
                        connectionNotice = endpointNotice
                    ).also { active ->
                        try { onSessionConnected?.invoke(active.session) } catch (_: Exception) { }
                    }
                }
            }
            validation.status == 401 || validation.status == 403 -> {
                val profiles = sessionMutex.withLock {
                    if (isStillActiveToken(effective, epoch)) {
                        storage.expireActive()
                        clearHomeCache()
                    }
                    storage.profiles()
                }
                SessionState.Expired(
                    profile = profiles.firstOrNull { it.key == session.profileKey },
                    profiles = profiles,
                    message = "Your Emby session expired or was revoked. Sign in again to continue."
                )
            }
            validation.status == 0 || validation.status >= 500 -> {
                val failure = classifyTransportFailure(validation)
                SessionState.Offline(
                    session = effective,
                    profiles = storage.profiles(),
                    message = failureMessage(failure),
                    failure = failure,
                    serverName = serverName
                )
            }
            else -> {
                val error = transportError(validation)
                SessionState.Error(
                    message = error.message,
                    profiles = storage.profiles(),
                    failure = if (validation.status == 404) ConnectionFailure.TOKEN_REJECTED
                    else ConnectionFailure.SERVER_ERROR
                )
            }
        }
        return commit(epoch, state)
    }

    /**
     * The saved endpoint failed. Search the LAN, match the discovered server by
     * its stable Emby ID, persist the new address and validate the existing
     * token there. Never sends the token to a server with a different ID.
     */
    private suspend fun rediscoverAndRestore(
        session: EmbySession,
        epoch: Long,
        originalFailure: ConnectionFailure
    ): SessionState {
        val serverName = displayName(session)
        val initialMessage = when (originalFailure) {
            ConnectionFailure.IDENTITY_MISMATCH ->
                "The saved address no longer hosts $serverName. Searching your local network for the same Emby server…"
            ConnectionFailure.NETWORK_UNAVAILABLE -> failureMessage(ConnectionFailure.NETWORK_UNAVAILABLE)
            else -> "Can't reach $serverName at ${session.serverUrl}. " +
                "Searching your local network for the same Emby server…"
        }
        commit(
            epoch,
            SessionState.Reconnecting(
                session = session,
                profiles = storage.profiles(),
                serverName = serverName,
                previousUrl = session.serverUrl,
                message = initialMessage,
                failure = originalFailure
            )
        )
        if (!isNetworkAvailable()) {
            val failure = ConnectionFailure.NETWORK_UNAVAILABLE
            return commit(
                epoch,
                SessionState.Offline(
                    session, storage.profiles(), failureMessage(failure), failure, serverName
                )
            )
        }
        val discovered = try {
            discoverServers(force = true)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
        if (!isCurrentEpoch(epoch)) return _sessionState.value
        val matches = discovered.filter {
            it.id.isNotBlank() && it.id.equals(session.serverId, ignoreCase = true)
        }
        if (matches.isEmpty()) {
            val message = if (originalFailure == ConnectionFailure.IDENTITY_MISMATCH) {
                "The saved address (${session.serverUrl}) now belongs to a different Emby server, " +
                    "and $serverName was not found on this network. Your saved session was kept."
            } else {
                "Could not reach $serverName. It was not found at a new address on this network. " +
                    "Your saved Emby session is intact — try again when the server is running."
            }
            return commit(
                epoch,
                SessionState.Offline(
                    session = session,
                    profiles = storage.profiles(),
                    message = message,
                    failure = originalFailure,
                    serverName = serverName
                )
            )
        }
        var lastFailure: ConnectionFailure = originalFailure
        var lastDetail = ""
        for (candidate in matches) {
            if (!isCurrentEpoch(epoch)) return _sessionState.value
            val probe = auth.preflight(candidate.url, EmbyAuthJob("rediscover-probe"))
            val probeServer = probe.server
            if (!probe.ok || probeServer == null) {
                lastFailure = classifyProbeFailure(probe)
                lastDetail = probe.message
                continue
            }
            val probeId = probeServer.str("id").trim()
            if (!probeId.equals(session.serverId, ignoreCase = true)) {
                lastFailure = ConnectionFailure.IDENTITY_MISMATCH
                lastDetail = "The discovered server did not match the saved Emby server identity."
                continue
            }
            val newUrl = EmbyUrlUtils.normalizeServerUrl(probeServer.str("url")) ?: candidate.url
            val newName = probeServer.str("name").ifBlank { candidate.name }.ifBlank { serverName }
            val newVersion = probeServer.str("version").ifBlank { candidate.version }.ifBlank { session.serverVersion }
            val changed = !sameServerUrl(session.serverUrl, newUrl)
            val updated = session.copy(
                serverUrl = newUrl,
                serverName = newName,
                serverVersion = newVersion
            )
            // Identity confirmed: persist the updated endpoint without touching
            // the encrypted access token or the authenticated user. Abort if a
            // newer login/logout superseded this rediscovery while probing.
            sessionMutex.withLock {
                if (!isCurrentEpoch(epoch)) return _sessionState.value
                storage.updateServerEndpoint(session.serverId, session.profileKey, newUrl, newName, newVersion)
                if (changed) clearHomeCache()
            }
            commit(
                epoch,
                SessionState.Reconnecting(
                    session = updated,
                    profiles = storage.profiles(),
                    serverName = serverName,
                    previousUrl = session.serverUrl,
                    newUrl = newUrl,
                    message = if (changed) {
                        "Server IP address changed. New address: ${hostPort(newUrl)}. " +
                            "Reconnecting to your saved Emby server…"
                    } else {
                        "Found $serverName at ${hostPort(newUrl)}. Reconnecting…"
                    },
                    failure = originalFailure
                )
            )
            val notice = if (changed) {
                "Server IP address changed. Reconnected at ${hostPort(newUrl)}."
            } else {
                "Reconnected to $serverName."
            }
            return validateTokenAt(updated, epoch, probeServer, probeId, notice)
        }
        if (!isCurrentEpoch(epoch)) return _sessionState.value
        return commit(
            epoch,
            SessionState.Offline(
                session = session,
                profiles = storage.profiles(),
                message = lastDetail.ifBlank { failureMessage(lastFailure) },
                failure = lastFailure,
                serverName = serverName
            )
        )
    }

    suspend fun discoverServers(force: Boolean = false): List<EmbyServerInfo> = withContext(ioDispatcher) {
        val requestedAt = System.nanoTime()
        discoveryMutex.withLock {
            // A scan completed while this caller waited on the mutex: share
            // its result instead of running a duplicate concurrent scan.
            if (lastDiscoveryFinishedNanos >= requestedAt) {
                _discoveredServers.value = lastDiscoveredServers
                return@withLock lastDiscoveredServers
            }
            val now = System.nanoTime()
            if (!force && lastDiscoveryFinishedNanos > 0L &&
                now - lastDiscoveryFinishedNanos in 0..DISCOVERY_CACHE_REUSE_NANOS
            ) {
                _discoveredServers.value = lastDiscoveredServers
                return@withLock lastDiscoveredServers
            }
            discoverServersInternal()
        }
    }

    /**
     * Discovery with controlled retries: one scan can miss delayed UDP
     * responses on busy Wi-Fi networks, so an empty result is retried once
     * before reporting failure. Successful results are reused briefly so
     * repeated taps never run duplicate concurrent scans.
     */
    private suspend fun discoverServersInternal(): List<EmbyServerInfo> {
        val byUrl = LinkedHashMap<String, EmbyServerInfo>()
        val byId = LinkedHashMap<String, EmbyServerInfo>()
        for (attempt in 0 until DISCOVERY_ATTEMPTS) {
            if (!isNetworkAvailable()) break
            val raw = try {
                discovery.discoverServers()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            for (obj in raw) {
                val url = EmbyUrlUtils.normalizeServerUrl(obj.str("url")) ?: continue
                val urlKey = url.lowercase()
                if (urlKey in byUrl) continue
                val id = obj.str("id").ifBlank { url }
                val idKey = id.lowercase()
                // Same stable server seen at a second address: keep the first.
                if (idKey in byId) continue
                val name = obj.str("name").ifBlank { obj.str("host") }.ifBlank { EmbyProfile.hostOf(url) }
                val server = EmbyServerInfo(
                    id = id, name = name, url = url, version = obj.str("version"),
                    isStandalone = obj.optBoolean("isStandalone", false),
                    platform = obj.str("platform")
                )
                byUrl[urlKey] = server
                byId[idKey] = server
            }
            if (byUrl.isNotEmpty()) break
            if (attempt < DISCOVERY_ATTEMPTS - 1 && discoveryRetryDelayMs > 0) {
                delay(discoveryRetryDelayMs)
            }
        }
        val servers = byUrl.values.toList()
        lastDiscoveredServers = servers
        lastDiscoveryFinishedNanos = System.nanoTime()
        _discoveredServers.value = servers
        return servers
    }

    /** Probe GET /System/Info/Public before sending credentials. */
    suspend fun probeServer(rawUrl: String): ApiResult<EmbyServerInfo> = withContext(ioDispatcher) {
        val outcome = auth.preflight(rawUrl, EmbyAuthJob("probe"))
        if (!outcome.ok || outcome.server == null) {
            return@withContext ApiResult.Error(outcome.code.ifBlank { "NETWORK_ERROR" }, outcome.message, outcome.status)
        }
        val server = EmbyServerInfo(
            id = outcome.server.str("id"),
            name = outcome.server.str("name"),
            url = EmbyUrlUtils.normalizeServerUrl(outcome.server.str("url")) ?: rawUrl.trim(),
            version = outcome.server.str("version"),
            isStandalone = outcome.server.optBoolean("isStandalone", false),
            platform = outcome.server.str("platform")
        )
        if (server.id.isBlank() || server.name.isBlank()) {
            return@withContext ApiResult.Error(
                "NOT_EMBY",
                "That address is not an Emby server.",
                outcome.status
            )
        }
        ApiResult.Success(server)
    }

    /** Authenticate with username/password and persist the session securely. */
    suspend fun login(
        rawUrl: String,
        username: String,
        password: String,
        remember: Boolean = false
    ): ApiResult<EmbySession> = withContext(ioDispatcher) {
        val user = username.trim()
        if (user.isEmpty() || password.isEmpty()) {
            return@withContext ApiResult.Error("AUTH_FAILED", "Enter your Emby username and password.")
        }
        val startEpoch = connectionEpoch.get()
        val job = EmbyAuthJob("login")
        val outcome = auth.authenticate(rawUrl, user, password, job)
        if (!outcome.ok || outcome.session == null) {
            return@withContext ApiResult.Error(
                outcome.code.ifBlank { "AUTH_FAILED" },
                outcome.message.ifBlank { "Sign-in failed." },
                outcome.status
            )
        }
        // An explicit logout (or another connection operation) that happened
        // while credentials were in flight wins over this stale sign-in.
        // Saving and publishing under [sessionMutex] keeps a concurrent logout
        // from clearing the new token or overwriting the new Active state.
        return@withContext sessionMutex.withLock {
            if (connectionEpoch.get() != startEpoch) {
                return@withLock ApiResult.Error("CANCELLED", "Sign-in was cancelled.")
            }
            val session = outcome.session.copy(
                serverName = outcome.server?.str("name").orEmpty().ifBlank { outcome.session.serverName },
                serverVersion = outcome.server?.str("version").orEmpty().ifBlank { outcome.session.serverVersion }
            )
            val saved = storage.saveSession(session, session.serverName, session.serverVersion)
            if (!saved) {
                return@withLock ApiResult.Error(
                    "SESSION_SAVE_FAILED",
                    "The Emby session could not be stored securely on this device."
                )
            }
            if (remember) {
                storage.saveRememberedCredentials(session.serverUrl, user, password)
            } else {
                storage.clearRememberedCredentials()
            }
            // Invalidate any in-flight restore/rediscovery from the previous state.
            connectionEpoch.incrementAndGet()
            clearHomeCache()
            val active = storage.activeSession() ?: session
            val profiles = storage.profiles()
            val activeProfile = profiles.firstOrNull { it.key == active.profileKey }
            val server = EmbyServerInfo(
                id = active.serverId,
                name = active.serverName.ifBlank { EmbyProfile.hostOf(active.serverUrl) },
                url = active.serverUrl,
                version = active.serverVersion,
                isStandalone = activeProfile?.isStandalone == true ||
                    outcome.server?.optBoolean("isStandalone", false) == true,
                platform = outcome.server?.str("platform").orEmpty()
            )
            _sessionState.value = SessionState.Active(
                session = active,
                user = EmbyUser(active.userId, active.userName),
                profiles = profiles,
                serverName = server.name,
                serverVersion = server.version
            )
            try { onSessionConnected?.invoke(active) } catch (_: Exception) { }
            ApiResult.Success(active)
        }
    }

    /**
     * Explicit sign-out. Local credentials are cleared first so logout always
     * succeeds offline, then server-side session revocation is attempted as a
     * best-effort. Unrelated preferences and other saved profiles are untouched.
     */
    suspend fun logout() = withContext(ioDispatcher) {
        val session = sessionMutex.withLock {
            connectionEpoch.incrementAndGet()
            val active = storage.activeSession()
            storage.logoutActive()
            storage.clearRememberedCredentials()
            clearHomeCache()
            _sessionState.value = SessionState.NoSession(storage.profiles())
            active
        }
        if (session != null) {
            // Server-side revocation is best effort and must never delay or
            // block local sign-out (or reappear as a stale session later).
            reportScope.launch {
                try {
                    transport.request(session, "POST", "/Sessions/Logout", "{}")
                } catch (_: Exception) {
                    // Local sign-out already succeeded.
                }
            }
        }
    }

    suspend fun switchProfile(key: String): SessionState = withContext(ioDispatcher) {
        if (!storage.switchProfile(key)) {
            return@withContext _sessionState.value
        }
        clearHomeCache()
        restoreSession(force = true)
    }

    suspend fun removeProfile(key: String): SessionState = withContext(ioDispatcher) {
        val activeKey = storage.activeSession()?.profileKey
        storage.removeProfile(key)
        if (activeKey == key) clearHomeCache()
        if (activeKey == key) {
            restoreSession(force = true)
        } else {
            val updatedProfiles = storage.profiles()
            val newState = when (val current = _sessionState.value) {
                is SessionState.NoSession -> current.copy(profiles = updatedProfiles)
                is SessionState.Active -> current.copy(profiles = updatedProfiles)
                is SessionState.Offline -> current.copy(profiles = updatedProfiles)
                is SessionState.Expired -> current.copy(profiles = updatedProfiles)
                is SessionState.Error -> current.copy(profiles = updatedProfiles)
                is SessionState.Restoring -> current.copy(profiles = updatedProfiles)
                is SessionState.Reconnecting -> current.copy(profiles = updatedProfiles)
                SessionState.Loading -> SessionState.NoSession(updatedProfiles)
            }
            _sessionState.value = newState
            newState
        }
    }

    /** Refresh user details for the active session. */
    suspend fun getCurrentUser(): ApiResult<EmbyUser> {
        val session = currentSession() ?: return noSessionError()
        val result = requestJson("GET", "/Users/${EmbyFormat.encode(session.userId)}")
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> {
                val user = EmbyUser.fromJson(result.value)
                    ?: EmbyUser(session.userId, session.userName)
                ApiResult.Success(user)
            }
        }
    }

    // ------------------------------------------------------------------ libraries

    suspend fun getViews(): ApiResult<List<EmbyItem>> {
        val result = requestJson(
            "GET",
            "/Users/${userIdPath()}/Views",
            params = listOf(
                "EnableUserData" to "true",
                "Fields" to ItemQuery.CARD_FIELDS.joinToString(",")
            )
        )
        return when (result) {
            is ApiResult.Error -> {
                if (!result.unauthorized) {
                    val cached = offlineCache?.let { cache ->
                        currentSession()?.let { session -> cache.cachedLibraries(session) }
                    }.orEmpty()
                    if (cached.isNotEmpty()) return ApiResult.Success(cached)
                }
                result
            }
            is ApiResult.Success -> {
                val items = EmbyItem.listFromJson(result.value.optJSONArray("Items"))
                // Views are persisted by OfflineSyncEngine.fetchLibraries; no duplicate
                // cache write here.
                ApiResult.Success(items)
            }
        }
    }

    /**
     * Load filter choices for a library. Emby exposes a `Genres` endpoint and a
     * general `Items/Filters` query; `Genres` is the documented primary fallback
     * (REA Backend/API-Endpoint-Inventory, GenresServiceApi). Missing years are
     * never invented here — the UI derives them from loaded items when the
     * server does not provide a filter list.
     */
    suspend fun getLibraryFilterOptions(
        parentId: String?,
        includeItemTypes: List<String> = emptyList()
    ): ApiResult<EmbyLibraryFilters> {
        val baseParams = buildList {
            add("UserId" to userIdPath())
            if (!parentId.isNullOrBlank()) add("ParentId" to parentId)
            if (includeItemTypes.isNotEmpty()) add("IncludeItemTypes" to includeItemTypes.joinToString(","))
        }
        val filterResult = requestJson("GET", "/Items/Filters", params = baseParams)
        var genres = emptyList<String>()
        var years = emptyList<Int>()
        var unauthorized: ApiResult.Error? = null
        if (filterResult is ApiResult.Success) {
            genres = parseStringArray(filterResult.value.optJSONArray("Genres"))
            years = parseIntArray(filterResult.value.optJSONArray("Years"))
        } else if (filterResult is ApiResult.Error && filterResult.unauthorized) {
            unauthorized = filterResult
        }
        if (genres.isEmpty()) {
            val genresResult = requestJson(
                "GET",
                "/Genres",
                params = buildList {
                    add("userId" to userIdPath())
                    if (!parentId.isNullOrBlank()) add("ParentId" to parentId)
                    if (includeItemTypes.isNotEmpty()) {
                        add("IncludeItemTypes" to includeItemTypes.joinToString(","))
                    }
                    add("Recursive" to "true")
                    add("Limit" to "500")
                }
            )
            when (genresResult) {
                is ApiResult.Success -> {
                    val items = genresResult.value.optJSONArray("Items")
                    genres = buildList {
                        if (items != null) {
                            for (i in 0 until items.length()) {
                                val obj = items.optJSONObject(i) ?: continue
                                val name = obj.str("Name").ifBlank { obj.str("Id") }
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
                }
                is ApiResult.Error -> {
                    if (genresResult.unauthorized) unauthorized = genresResult
                }
            }
        }
        if (filterResult is ApiResult.Error && genres.isEmpty()) {
            return unauthorized ?: filterResult
        }
        return ApiResult.Success(
            EmbyLibraryFilters(
                genres = genres.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
                years = years.distinct().sortedDescending()
            )
        )
    }

    private fun parseStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val value = when (val raw = array.opt(i)) {
                is String -> raw
                is JSONObject -> raw.str("Name").ifBlank { raw.str("Id") }
                else -> ""
            }
            if (value.isNotBlank()) list.add(value)
        }
        return list
    }

    private fun parseIntArray(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        val list = mutableListOf<Int>()
        for (i in 0 until array.length()) {
            val raw = array.opt(i)
            val value = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull()
                is JSONObject -> raw.str("Name").toIntOrNull() ?: raw.str("Id").toIntOrNull()
                else -> null
            }
            if (value != null && value > 0) list.add(value)
        }
        return list
    }

    suspend fun getItems(query: ItemQuery): ApiResult<EmbyPagedResult> {
        val result = requestJson(
            "GET",
            "/Users/${userIdPath()}/Items",
            params = query.toParams()
        )
        return when (result) {
            is ApiResult.Error -> {
                if (!result.unauthorized && (query.searchTerm.isNullOrBlank() && query.genres.isEmpty() && query.years.isEmpty() && query.isFavorite == null && query.isPlayed == null && query.filters.isEmpty())) {
                    val cached = offlineCache?.let { cache ->
                        currentSession()?.let { session ->
                            cache.cachedPaged(
                                session,
                                query.parentId,
                                query.startIndex ?: 0,
                                query.limit ?: 60
                            )
                        }
                    }
                    if (cached != null && cached.items.isNotEmpty()) return ApiResult.Success(cached)
                }
                result
            }
            is ApiResult.Success -> ApiResult.Success(EmbyPagedResult.fromQueryResult(result.value))
        }
    }

    suspend fun getItem(itemId: String): ApiResult<EmbyItem> {
        if (itemId.isBlank()) return ApiResult.Error("BAD_REQUEST", "No item was selected.")
        val result = requestJson(
            "GET",
            "/Users/${userIdPath()}/Items/${EmbyFormat.encode(itemId)}",
            params = listOf(
                "Fields" to DETAIL_FIELDS.joinToString(","),
                "EnableUserData" to "true",
                "EnableImages" to "true"
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> EmbyItem.fromJson(result.value)
                ?.let { ApiResult.Success(it) }
                ?: ApiResult.Error("BAD_RESPONSE", "The Emby server returned an invalid item.")
        }
    }

    suspend fun getSeasons(seriesId: String): ApiResult<List<EmbyItem>> {
        val result = requestJson(
            "GET",
            "/Shows/${EmbyFormat.encode(seriesId)}/Seasons",
            params = listOf(
                "UserId" to userIdPath(),
                "Fields" to DETAIL_FIELDS.joinToString(","),
                "EnableUserData" to "true",
                "EnableImages" to "true",
                "ImageTypeLimit" to "1",
                "EnableImageTypes" to "Primary,Backdrop,Thumb"
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> {
                val arr = result.value.optJSONArray("Items") ?: result.value.optJSONArray("Seasons")
                ApiResult.Success(EmbyItem.listFromJson(arr))
            }
        }
    }

    suspend fun getEpisodes(
        seriesId: String,
        seasonId: String? = null,
        startIndex: Int = 0,
        limit: Int = 100
    ): ApiResult<EmbyPagedResult> {
        val params = mutableListOf(
            "UserId" to userIdPath(),
            "Fields" to DETAIL_FIELDS.joinToString(","),
            "EnableUserData" to "true",
            "EnableImages" to "true",
            "ImageTypeLimit" to "1",
            "EnableImageTypes" to "Primary,Backdrop,Thumb",
            "StartIndex" to startIndex.toString(),
            "Limit" to limit.toString()
        )
        if (!seasonId.isNullOrBlank()) params.add("SeasonId" to seasonId)
        val result = requestJson(
            "GET",
            "/Shows/${EmbyFormat.encode(seriesId)}/Episodes",
            params = params
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyPagedResult.fromQueryResult(result.value))
        }
    }

    suspend fun getSimilar(itemId: String, limit: Int = 12): ApiResult<List<EmbyItem>> {
        val result = requestJson(
            "GET",
            "/Items/${EmbyFormat.encode(itemId)}/Similar",
            params = listOf(
                "UserId" to userIdPath(),
                "Limit" to limit.toString(),
                "Fields" to ItemQuery.CARD_FIELDS.joinToString(","),
                "EnableUserData" to "true",
                "EnableImages" to "true",
                "ImageTypeLimit" to "1",
                "EnableImageTypes" to "Primary,Backdrop,Thumb"
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyItem.listFromJson(result.value.optJSONArray("Items")))
        }
    }

    suspend fun getNextUpForSeries(seriesId: String): ApiResult<EmbyItem?> {
        val result = requestJson(
            "GET",
            "/Shows/NextUp",
            params = listOf(
                "UserId" to userIdPath(),
                "SeriesId" to seriesId,
                "Limit" to "1",
                "Fields" to DETAIL_FIELDS.joinToString(","),
                "EnableUserData" to "true",
                "EnableImages" to "true",
                "ImageTypeLimit" to "1",
                "EnableImageTypes" to "Primary,Backdrop,Thumb"
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(
                EmbyItem.listFromJson(result.value.optJSONArray("Items")).firstOrNull()
            )
        }
    }

    // ------------------------------------------------------------------ home

    suspend fun getResume(limit: Int, mediaTypes: List<String>): ApiResult<EmbyPagedResult> {
        val params = mutableListOf(
            "Limit" to limit.toString(),
            "Fields" to CARD_DETAIL_FIELDS.joinToString(","),
            "EnableUserData" to "true",
            "EnableImages" to "true",
            "ImageTypeLimit" to "1",
            "EnableImageTypes" to "Primary,Backdrop,Thumb",
            "Recursive" to "true",
            "EnableTotalRecordCount" to "true"
        )
        if (mediaTypes.isNotEmpty()) params.add("MediaTypes" to mediaTypes.joinToString(","))
        val result = requestJson("GET", "/Users/${userIdPath()}/Items/Resume", params = params)
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyPagedResult.fromQueryResult(result.value))
        }
    }

    suspend fun getNextUp(limit: Int): ApiResult<EmbyPagedResult> {
        val result = requestJson(
            "GET",
            "/Shows/NextUp",
            params = listOf(
                "UserId" to userIdPath(),
                "Limit" to limit.toString(),
                "Fields" to CARD_DETAIL_FIELDS.joinToString(","),
                "EnableUserData" to "true",
                "EnableImages" to "true",
                "ImageTypeLimit" to "1",
                "EnableImageTypes" to "Primary,Backdrop,Thumb",
                "EnableTotalRecordCount" to "true"
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyPagedResult.fromQueryResult(result.value))
        }
    }

    suspend fun getLatest(
        limit: Int,
        parentId: String? = null,
        includeItemTypes: List<String> = emptyList()
    ): ApiResult<List<EmbyItem>> {
        val params = mutableListOf(
            "Limit" to limit.toString(),
            "Fields" to CARD_DETAIL_FIELDS.joinToString(","),
            "EnableUserData" to "true",
            "EnableImages" to "true",
            "ImageTypeLimit" to "1",
            "EnableImageTypes" to "Primary,Backdrop,Thumb"
        )
        if (!parentId.isNullOrBlank()) params.add("ParentId" to parentId)
        if (includeItemTypes.isNotEmpty()) params.add("IncludeItemTypes" to includeItemTypes.joinToString(","))
        val result = requestJson("GET", "/Users/${userIdPath()}/Items/Latest", params = params)
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyItem.listFromJson(extractItemsArray(result.value)))
        }
    }

    /**
     * Server-driven Home sections (GET Users/{id}/HomeSections + Sections/{id}/Items),
     * with fallback to the documented local queries when unsupported or unavailable.
     */
    suspend fun loadHome(): ApiResult<HomeLoadResult> = withContext(ioDispatcher) {
        val result = loadHomeUncached()
        if (result is ApiResult.Success) {
            val activeKey = storage.activeSession()?.profileKey
            if (activeKey != null) {
                cachedHomeProfileKey = activeKey
                cachedHomeResult = result.value
            }
            return@withContext result
        }
        // Offline-first fallback: show cached Continue Watching / libraries /
        // cached library items when the server is temporarily unavailable.
        if (result is ApiResult.Error && !result.unauthorized) {
            val session = storage.activeSession()
            val cached = if (session != null) offlineCache?.cachedHome(session) else null
            if (cached != null) {
                val merged = cached.copy(
                    warning = result.message.ifBlank { cached.warning }
                )
                val activeKey = session?.profileKey
                if (activeKey != null) {
                    cachedHomeProfileKey = activeKey
                    cachedHomeResult = merged
                }
                return@withContext ApiResult.Success(merged)
            }
        }
        result
    }

    private suspend fun loadHomeUncached(): ApiResult<HomeLoadResult> {
        val serverResult = loadServerHome()
        if (serverResult is ApiResult.Error && serverResult.unauthorized) return serverResult
        val viewsResult = getViews()
        if (viewsResult is ApiResult.Error && viewsResult.unauthorized) return viewsResult
        val views = viewsResult.getOrNull().orEmpty()
        if (serverResult is ApiResult.Success) {
            val existing = serverResult.value.sections
            val hasMyMedia = existing.any { section ->
                section.type.equals("mymedia", true) ||
                    section.id.contains("mymedia", true) ||
                    section.title.equals("My Media", true)
            }
            if (views.isNotEmpty() && !hasMyMedia) {
                return ApiResult.Success(
                    serverResult.value.copy(
                        sections = listOf(myMediaSection(views)) + existing
                    )
                )
            }
            return serverResult
        }
        return loadFallbackHome()
    }

    /** Real Emby user views rendered as a "My Media" dashboard row. */
    private fun myMediaSection(views: List<EmbyItem>): EmbyHomeSection =
        EmbyHomeSection(
            id = "my-media",
            title = "My Media",
            type = "mymedia",
            viewType = "horizontal",
            items = views,
            fromServer = false
        )

    private suspend fun loadServerHome(): ApiResult<HomeLoadResult>? {
        val sectionsResult = requestBody("GET", "/Users/${userIdPath()}/HomeSections", listOf("displayMode" to "mobile"))
        if (sectionsResult is ApiResult.Error) {
            if (sectionsResult.unauthorized) return sectionsResult
            return null
        }
        val body = (sectionsResult as ApiResult.Success).value
        val descriptors = parseHomeSections(body)
        if (descriptors.isEmpty()) return null
        val rows = coroutineScope {
            descriptors.take(20).map { descriptor ->
                async {
                    fetchHomeSection(descriptor)
                }
            }.awaitAll()
        }
        for (row in rows) {
            val error = row as? SectionFetchError
            if (error != null && error.unauthorized) {
                return ApiResult.Error(error.code, error.message, error.status)
            }
        }
        val sections = rows.filterIsInstance<SectionFetchSuccess>().mapNotNull { it.section }.filter { it.items.isNotEmpty() }
        if (sections.isEmpty()) return null
        return ApiResult.Success(HomeLoadResult(sections, serverDriven = true))
    }

    private sealed interface SectionFetchResult
    private data class SectionFetchSuccess(val section: EmbyHomeSection?) : SectionFetchResult
    private data class SectionFetchError(
        val code: String,
        val message: String,
        val status: Int,
        val unauthorized: Boolean
    ) : SectionFetchResult

    private suspend fun fetchHomeSection(descriptor: EmbyHomeSectionDescriptor): SectionFetchResult {
        val limit = 16
        val params = mutableListOf(
            "Fields" to (CARD_DETAIL_FIELDS + listOf("CommunityRating", "CriticRating", "Genres", "OfficialRating", "Taglines")).joinToString(","),
            "ImageTypeLimit" to "1",
            "EnableImageTypes" to "Primary,Backdrop,Thumb,Logo",
            "Limit" to limit.toString(),
            "RandomSeed" to (descriptor.randomSeed ?: Random.nextLong(1, 10_000_000)).toString(),
            "EnableUserData" to "true",
            "EnableTotalRecordCount" to "true"
        )
        val path = "/Users/${userIdPath()}/Sections/${EmbyFormat.encode(descriptor.id)}/Items"
        var response = requestBody("GET", path, params + ("Recursive" to "true"))
        if (response is ApiResult.Error && response.status == 400) {
            // Some server home sections (e.g. virtual views) reject Recursive.
            response = requestBody("GET", path, params)
        }
        return when (response) {
            is ApiResult.Error -> SectionFetchError(response.code, response.message, response.status, response.unauthorized)
            is ApiResult.Success -> {
                val result = parseQueryResultBody(response.value)
                val items = result?.optJSONArray("Items")?.let { EmbyItem.listFromJson(it) }.orEmpty()
                if (items.isEmpty()) {
                    SectionFetchSuccess(null)
                } else {
                    SectionFetchSuccess(
                        EmbyHomeSection(
                            id = descriptor.id,
                            title = descriptor.name,
                            type = descriptor.sectionType,
                            viewType = descriptor.viewType,
                            items = items,
                            fromServer = true
                        )
                    )
                }
            }
        }
    }

    private suspend fun loadFallbackHome(): ApiResult<HomeLoadResult> {
        val views = getViews().getOrNull().orEmpty()
        val moviesView = views.firstOrNull { it.collectionType.equals("movies", true) }
        val tvView = views.firstOrNull { it.collectionType.equals("tvshows", true) }
        val musicView = views.firstOrNull { it.collectionType.equals("music", true) }

        data class NamedResult(val name: String, val result: ApiResult<EmbyPagedResult>)

        val results: List<NamedResult> = coroutineScope {
            val resumeDeferred = async { NamedResult("resume", getResume(12, listOf("Video"))) }
            val nextUpDeferred = async { NamedResult("nextup", getNextUp(12)) }
            val latestMoviesDeferred = async {
                val r = getLatest(12, moviesView?.id, listOf("Movie"))
                NamedResult("latest-movies", when (r) {
                    is ApiResult.Error -> r
                    is ApiResult.Success -> ApiResult.Success(EmbyPagedResult(r.value, r.value.size, 0))
                })
            }
            val latestTvDeferred = async {
                val r = getLatest(12, tvView?.id, listOf("Series"))
                NamedResult("latest-tv", when (r) {
                    is ApiResult.Error -> r
                    is ApiResult.Success -> ApiResult.Success(EmbyPagedResult(r.value, r.value.size, 0))
                })
            }
            val latestAllDeferred = async {
                val r = getLatest(12, null, emptyList())
                NamedResult("recent", when (r) {
                    is ApiResult.Error -> r
                    is ApiResult.Success -> ApiResult.Success(EmbyPagedResult(r.value, r.value.size, 0))
                })
            }
            val resumeAudioDeferred = async {
                NamedResult("resume-audio", getResume(12, listOf("Audio")))
            }
            val favoritesDeferred = async {
                NamedResult(
                    "favorites",
                    getItems(
                        ItemQuery(
                            recursive = true,
                            filters = listOf("IsFavorite"),
                            limit = 12,
                            sortBy = listOf("DateCreated"),
                            sortOrder = "Descending",
                            fields = CARD_DETAIL_FIELDS,
                            isFavorite = true
                        )
                    )
                )
            }
            awaitAll(
                resumeDeferred,
                nextUpDeferred,
                latestMoviesDeferred,
                latestTvDeferred,
                latestAllDeferred,
                resumeAudioDeferred,
                favoritesDeferred
            )
        }

        for (entry in results) {
            val error = entry.result as? ApiResult.Error ?: continue
            if (error.unauthorized) return ApiResult.Error(error.code, error.message, error.status)
        }

        val map = results.associate { it.name to it.result }
        val sections = mutableListOf<EmbyHomeSection>()
        fun add(id: String, title: String, type: String, items: List<EmbyItem>, viewType: String = "horizontal") {
            if (items.isNotEmpty()) sections.add(EmbyHomeSection(id, title, type, viewType, items, fromServer = false))
        }
        if (views.isNotEmpty()) {
            sections.add(myMediaSection(views))
        }
        add("fallback-resume", "Continue Watching", "resume", map["resume"]?.getOrNull()?.items.orEmpty(), "vertical")
        add("fallback-nextup", "Next Up", "nextup", map["nextup"]?.getOrNull()?.items.orEmpty())
        add("fallback-latest-movies", "Latest Movies", "latest", map["latest-movies"]?.getOrNull()?.items.orEmpty())
        add("fallback-latest-tv", "Latest TV Shows", "latest", map["latest-tv"]?.getOrNull()?.items.orEmpty())
        add("fallback-recent", "Recently Added", "latest", map["recent"]?.getOrNull()?.items.orEmpty())
        if (musicView != null) {
            add("fallback-resume-audio", "Continue Listening", "resume", map["resume-audio"]?.getOrNull()?.items.orEmpty())
        }
        add("fallback-favorites", "Favorites", "favorites", map["favorites"]?.getOrNull()?.items.orEmpty())

        if (sections.isEmpty()) {
            val firstError = results.firstNotNullOfOrNull { it.result as? ApiResult.Error }
            return if (firstError != null) {
                ApiResult.Error(firstError.code, firstError.message, firstError.status)
            } else {
                ApiResult.Success(HomeLoadResult(emptyList(), serverDriven = false))
            }
        }
        return ApiResult.Success(HomeLoadResult(sections, serverDriven = false))
    }

    // ------------------------------------------------------------------ user data mutations

    suspend fun setFavorite(itemId: String, favorite: Boolean): ApiResult<EmbyUserData> {
        val method = if (favorite) "POST" else "DELETE"
        val result = requestJson(
            method,
            "/Users/${userIdPath()}/FavoriteItems/${EmbyFormat.encode(itemId)}",
            body = if (favorite) "{}" else null
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyUserData.fromJson(result.value))
        }
    }

    suspend fun setPlayed(itemId: String, played: Boolean): ApiResult<EmbyUserData> {
        val method = if (played) "POST" else "DELETE"
        val result = requestJson(
            method,
            "/Users/${userIdPath()}/PlayedItems/${EmbyFormat.encode(itemId)}",
            body = if (played) "{}" else null
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(EmbyUserData.fromJson(result.value))
        }
    }

    // ------------------------------------------------------------------ playlists

    /** Playlists visible to the active Emby user (verified PlaylistServiceApi endpoints). */
    suspend fun getPlaylists(): ApiResult<List<EmbyItem>> {
        val result = getItems(
            ItemQuery(
                includeItemTypes = listOf("Playlist"),
                recursive = true,
                sortBy = listOf("SortName"),
                sortOrder = "Ascending",
                limit = 200,
                fields = CARD_DETAIL_FIELDS
            )
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(result.value.items)
        }
    }

    /** Ids already present in [playlistId], used to show membership in the picker. */
    suspend fun getPlaylistItemIds(playlistId: String): ApiResult<Set<String>> {
        if (playlistId.isBlank()) return ApiResult.Error("BAD_REQUEST", "No playlist was selected.")
        return when (val result = requestJson(
            "GET",
            "/Playlists/${EmbyFormat.encode(playlistId)}/Items",
            params = listOf("UserId" to userIdPath(), "Limit" to "500")
        )) {
            is ApiResult.Error -> result
            is ApiResult.Success -> {
                val ids = mutableSetOf<String>()
                result.value.optJSONArray("Items")?.let { array ->
                    for (i in 0 until array.length()) {
                        val id = array.optJSONObject(i)?.str("Id").orEmpty()
                        if (id.isNotBlank()) ids.add(id)
                    }
                }
                ApiResult.Success(ids)
            }
        }
    }

    /** Add [itemId] to an existing Emby playlist. */
    suspend fun addToPlaylist(playlistId: String, itemId: String): ApiResult<Unit> {
        if (playlistId.isBlank() || itemId.isBlank()) {
            return ApiResult.Error("BAD_REQUEST", "No playlist or item was selected.")
        }
        return when (val result = requestJson(
            "POST",
            "/Playlists/${EmbyFormat.encode(playlistId)}/Items",
            params = listOf("UserId" to userIdPath(), "Ids" to itemId)
        )) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(Unit)
        }
    }

    /** Create a new Emby playlist initialized with [itemId]. */
    suspend fun createPlaylist(name: String, itemId: String): ApiResult<EmbyItem> {
        val trimmed = name.trim()
        if (trimmed.isBlank() || itemId.isBlank()) {
            return ApiResult.Error("BAD_REQUEST", "Enter a playlist name.")
        }
        return when (val result = requestJson(
            "POST",
            "/Playlists",
            params = listOf("Name" to trimmed, "Ids" to itemId, "MediaType" to "Video")
        )) {
            is ApiResult.Error -> result
            is ApiResult.Success -> {
                val id = result.value.str("Id")
                if (id.isBlank()) {
                    ApiResult.Error("BAD_RESPONSE", "The Emby server did not return the new playlist.")
                } else {
                    val created = EmbyItem.fromJson(
                        JSONObject()
                            .put("Id", id)
                            .put("Name", result.value.str("Name").ifBlank { trimmed })
                            .put("Type", "Playlist")
                    )
                    if (created != null) ApiResult.Success(created)
                    else ApiResult.Error("BAD_RESPONSE", "The Emby server returned an invalid playlist.")
                }
            }
        }
    }

    // ------------------------------------------------------------------ Shorts source

    /**
     * Paginated video listing for the Shorts detection pipeline. Queries the
     * authenticated user's items inside one library (recursive) for every video
     * item type and requests the stream metadata needed for classification.
     */
    suspend fun getShortsVideoPage(
        libraryId: String,
        startIndex: Int,
        limit: Int
    ): ApiResult<EmbyPagedResult> {
        if (libraryId.isBlank()) {
            return ApiResult.Error("BAD_REQUEST", "No Emby library was selected.")
        }
        return getItems(
            ItemQuery(
                parentId = libraryId,
                includeItemTypes = ShortsVideoTypes.ITEM_TYPES,
                recursive = true,
                sortBy = listOf("SortName"),
                sortOrder = "Ascending",
                startIndex = startIndex.coerceAtLeast(0),
                limit = limit.coerceIn(1, 500),
                fields = SHORTS_FIELDS,
                enableUserData = true,
                enableImages = true
            )
        )
    }

    // ------------------------------------------------------------------ playback support

    suspend fun getPlaybackInfo(itemId: String, requestBody: JSONObject? = null): ApiResult<PlaybackInfoResult> {
        val result = requestJson(
            "POST",
            "/Items/${EmbyFormat.encode(itemId)}/PlaybackInfo",
            params = listOf("UserId" to userIdPath()),
            body = (requestBody ?: JSONObject()).toString()
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> {
                val sources = EmbyMediaSource.listFromJson(result.value.optJSONArray("MediaSources"))
                ApiResult.Success(
                    PlaybackInfoResult(
                        playSessionId = result.value.str("PlaySessionId"),
                        mediaSources = sources
                    )
                )
            }
        }
    }

    /** Ask the Emby server to rescan its libraries (POST /Library/Refresh). */
    suspend fun refreshLibrary(): ApiResult<Unit> {
        val result = requestJson("POST", "/Library/Refresh", body = "{}")
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(Unit)
        }
    }

    // ------------------------------------------------------------------ playback reporting

    /** Send one playback report and return the structured result (used by tests). */
    suspend fun sendPlaybackReport(report: PlaybackReport): ApiResult<Unit> {
        val result = requestBody(
            "POST",
            report.event.endpoint,
            body = report.toJson().toString()
        )
        return when (result) {
            is ApiResult.Error -> result
            is ApiResult.Success -> ApiResult.Success(Unit)
        }
    }

    /**
     * Queue a playback report processed sequentially on an application-lifetime
     * scope. This keeps start/progress/stop ordering intact and lets the final
     * stop report complete even when the UI screen is being destroyed.
     */
    fun enqueuePlaybackReport(report: PlaybackReport) {
        startReportPump()
        reportChannel.trySend(report)
    }

    private fun startReportPump() {
        if (!reportPumpStarted.compareAndSet(false, true)) return
        reportScope.launch {
            for (report in reportChannel) {
                try {
                    sendPlaybackReport(report)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Reporting failures must never interrupt playback.
                }
            }
        }
    }

    // ------------------------------------------------------------------ internals

    private fun currentSession(): EmbySession? = storage.activeSession()

    private fun isCurrentEpoch(epoch: Long): Boolean = connectionEpoch.get() == epoch

    private fun activeTokenMatches(session: EmbySession): Boolean {
        val active = storage.activeSession() ?: return false
        return active.profileKey == session.profileKey && active.accessToken == session.accessToken
    }

    private fun isStillActiveToken(session: EmbySession, epoch: Long): Boolean =
        isCurrentEpoch(epoch) && activeTokenMatches(session)

    /**
     * Publish a state unless a newer connection operation/logout superseded
     * this one. Active states additionally require the exact saved token to
     * still be current, so a stale successful request can never resurrect a
     * logged-out or re-authenticated session.
     */
    private fun commit(epoch: Long, state: SessionState): SessionState {
        if (!isCurrentEpoch(epoch)) return _sessionState.value
        if (state is SessionState.Active && !activeTokenMatches(state.session)) return _sessionState.value
        _sessionState.value = state
        return state
    }

    private fun displayName(session: EmbySession): String =
        session.serverName.ifBlank { EmbyProfile.hostOf(session.serverUrl) }

    private fun sameServerUrl(a: String, b: String): Boolean {
        val left = EmbyUrlUtils.normalizeServerUrl(a) ?: a.trim()
        val right = EmbyUrlUtils.normalizeServerUrl(b) ?: b.trim()
        return left.equals(right, ignoreCase = true)
    }

    private fun hostPort(url: String): String {
        val normalized = EmbyUrlUtils.normalizeServerUrl(url) ?: url
        return try {
            val uri = java.net.URI(normalized)
            val scheme = uri.scheme?.lowercase() ?: "http"
            val host = uri.host ?: return normalized
            val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
            val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
            if (defaultPort) host else "$host:$port"
        } catch (_: Exception) {
            normalized
        }
    }

    private fun classifyProbeFailure(probe: EmbyProbeOutcome): ConnectionFailure {
        if (!isNetworkAvailable()) return ConnectionFailure.NETWORK_UNAVAILABLE
        return when (probe.code.uppercase()) {
            "EMBY_TIMEOUT" -> ConnectionFailure.CONNECTION_TIMEOUT
            "EMBY_TLS_ERROR" -> ConnectionFailure.TLS_ERROR
            "EMBY_CLEARTEXT_BLOCKED" -> ConnectionFailure.CLEARTEXT_BLOCKED
            "EMBY_DNS_ERROR" -> ConnectionFailure.DNS_FAILURE
            "NOT_EMBY" -> ConnectionFailure.IDENTITY_MISMATCH
            "EMBY_UNAVAILABLE" -> ConnectionFailure.SERVER_UNREACHABLE
            "INVALID_SERVER" -> ConnectionFailure.UNKNOWN
            else -> when {
                probe.status >= 500 -> ConnectionFailure.SERVER_ERROR
                probe.status == 0 -> ConnectionFailure.SERVER_UNREACHABLE
                else -> ConnectionFailure.SERVER_ERROR
            }
        }
    }

    private fun classifyTransportFailure(response: EmbyApiResponse): ConnectionFailure {
        if (!isNetworkAvailable()) return ConnectionFailure.NETWORK_UNAVAILABLE
        if (response.error.isNotBlank()) {
            return when (response.error.uppercase()) {
                "EMBY_TIMEOUT" -> ConnectionFailure.CONNECTION_TIMEOUT
                "EMBY_TLS_ERROR" -> ConnectionFailure.TLS_ERROR
                "EMBY_CLEARTEXT_BLOCKED" -> ConnectionFailure.CLEARTEXT_BLOCKED
                "EMBY_DNS_ERROR" -> ConnectionFailure.DNS_FAILURE
                "EMBY_UNAVAILABLE" -> ConnectionFailure.SERVER_UNREACHABLE
                "INVALID_SERVER" -> ConnectionFailure.UNKNOWN
                else -> if (response.status >= 500) ConnectionFailure.SERVER_ERROR
                else ConnectionFailure.SERVER_UNREACHABLE
            }
        }
        return if (response.status >= 500) ConnectionFailure.SERVER_ERROR
        else ConnectionFailure.SERVER_UNREACHABLE
    }

    private fun failureMessage(failure: ConnectionFailure): String = when (failure) {
        ConnectionFailure.NETWORK_UNAVAILABLE ->
            "No network connection. Your saved Emby session is intact and will reconnect when the network returns."
        ConnectionFailure.CONNECTION_TIMEOUT ->
            "The Emby server did not respond in time. Check the address and network."
        ConnectionFailure.DNS_FAILURE ->
            "The Emby server address could not be resolved. Check the address and network."
        ConnectionFailure.TLS_ERROR ->
            "The secure HTTPS connection to the Emby server failed."
        ConnectionFailure.CLEARTEXT_BLOCKED ->
            "Android blocked the unencrypted connection to this Emby server."
        ConnectionFailure.SERVER_ERROR ->
            "The Emby server reported an error while reconnecting. Your saved session is intact."
        ConnectionFailure.IDENTITY_MISMATCH ->
            "The saved server address responded as a different Emby server. Your saved session was kept."
        ConnectionFailure.TOKEN_REJECTED ->
            "The Emby server rejected the saved session. Sign in again to continue."
        ConnectionFailure.SERVER_UNREACHABLE ->
            "Could not reach the Emby server. Check the address and network connection."
        ConnectionFailure.UNKNOWN ->
            "Could not connect to the Emby server right now. Your saved session is intact."
    }

    private fun noSessionError(): ApiResult.Error =
        ApiResult.Error("NO_SESSION", "Sign in to your Emby server first.", 401, unauthorized = true)

    private fun userIdPath(): String {
        val userId = currentSession()?.userId.orEmpty()
        return EmbyFormat.encode(userId)
    }

    private suspend fun requestJson(
        method: String,
        path: String,
        params: List<Pair<String, String>> = emptyList(),
        body: String? = null
    ): ApiResult<JSONObject> {
        return when (val response = requestBody(method, path, params, body)) {
            is ApiResult.Error -> response
            is ApiResult.Success -> {
                val text = response.value.trim()
                if (text.isEmpty()) {
                    ApiResult.Success(JSONObject())
                } else {
                    try {
                        if (text.startsWith("[")) {
                            ApiResult.Success(JSONObject().put("Items", JSONArray(text)))
                        } else {
                            val obj = JSONObject(text)
                            ApiResult.Success(obj)
                        }
                    } catch (_: Exception) {
                        ApiResult.Error("BAD_RESPONSE", "The Emby server returned an unreadable response.")
                    }
                }
            }
        }
    }

    private suspend fun requestBody(
        method: String,
        path: String,
        params: List<Pair<String, String>> = emptyList(),
        body: String? = null
    ): ApiResult<String> {
        val session = currentSession() ?: return noSessionError()
        val fullPath = if (params.isEmpty()) path else {
            path + "?" + params.joinToString("&") { (k, v) ->
                "${EmbyFormat.encode(k)}=${EmbyFormat.encode(v)}"
            }
        }
        val response = withContext(ioDispatcher) {
            transport.request(session, method, fullPath, body)
        }
        if (response.status !in 200..299) {
            if (response.status == 401) {
                markExpired(session)
            }
            return transportError(response)
        }
        return ApiResult.Success(response.body)
    }

    private fun markExpired(session: EmbySession) {
        val active = storage.activeSession()
        // Only the exact token currently saved may be expired. A stale 401 from
        // an older token or after logout must never clear a newer session.
        if (active == null ||
            active.profileKey != session.profileKey ||
            active.accessToken != session.accessToken
        ) return
        storage.expireActive()
        clearHomeCache()
        val profiles = storage.profiles()
        _sessionState.value = SessionState.Expired(
            profile = profiles.firstOrNull { it.key == session.profileKey },
            profiles = profiles,
            message = "Your Emby session expired or was revoked. Sign in again to continue."
        )
    }

    private fun transportError(response: EmbyApiResponse): ApiResult.Error {
        val code = when {
            response.status == 401 -> "UNAUTHORIZED"
            response.status == 403 -> "FORBIDDEN"
            response.status == 404 -> "NOT_FOUND"
            response.status == 429 -> "RATE_LIMITED"
            response.status >= 500 -> "EMBY_SERVER_ERROR"
            response.error.isNotBlank() -> response.error
            else -> "EMBY_SERVER_ERROR"
        }
        val serverMessage = serverErrorMessage(response.body)
        val message = when {
            serverMessage.isNotBlank() && response.status in 400..499 -> serverMessage
            response.status == 401 -> "Your Emby session expired or was revoked. Sign in again to continue."
            response.status == 403 -> "Your Emby account does not have permission for this action."
            response.status == 404 -> "This Emby server does not provide that resource (HTTP 404)."
            response.status == 429 -> "Too many requests. Wait a moment and try again."
            response.status >= 500 -> if (serverMessage.isNotBlank()) {
                "Emby server error: $serverMessage"
            } else {
                "The Emby server reported an internal error (HTTP ${response.status})."
            }
            response.status == 0 -> transportMessage(response)
            else -> "The Emby request failed (HTTP ${response.status})."
        }
        return ApiResult.Error(code, message, response.status, unauthorized = response.status == 401)
    }

    private fun transportMessage(response: EmbyApiResponse): String = when (response.error) {
        "EMBY_TIMEOUT" -> "The Emby server did not respond in time. Check the address and network."
        "EMBY_TLS_ERROR" -> "The secure HTTPS connection to the Emby server failed."
        "EMBY_UNAVAILABLE" -> "Could not reach the Emby server. Check the address and network connection."
        "EMBY_DNS_ERROR" -> "The Emby server hostname could not be resolved. Check the address and network."
        "EMBY_CLEARTEXT_BLOCKED" -> "Android blocked the unencrypted connection to this Emby server."
        "CANCELLED" -> "The Emby request was cancelled."
        "NO_SESSION" -> "Sign in to your Emby server first."
        "INVALID_SERVER" -> EmbyAuthClient.invalidServerMessage()
        "" -> "Could not reach the Emby server."
        else -> "The Emby request failed (${response.error})."
    }

    private fun serverErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val obj = JSONObject(body)
            obj.str("Message").ifBlank { obj.str("error") }.ifBlank { obj.str("Error") }.trim().take(240)
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseJsonObject(text: String): JSONObject? = try {
        if (text.isBlank()) null else JSONObject(text)
    } catch (_: Exception) {
        null
    }

    private fun parseQueryResultBody(text: String): JSONObject? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return try {
            if (trimmed.startsWith("[")) {
                JSONObject().put("Items", JSONArray(trimmed))
            } else {
                JSONObject(trimmed)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractItemsArray(obj: JSONObject): JSONArray? {
        obj.optJSONArray("Items")?.let { return it }
        // Some servers return a bare JSON array wrapped by requestJson as Items.
        if (obj.length() == 1 && obj.has("Items")) return obj.optJSONArray("Items")
        return null
    }

    private fun parseHomeSections(text: String): List<EmbyHomeSectionDescriptor> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        return try {
            when {
                trimmed.startsWith("[") -> EmbyHomeSectionDescriptor.listFromJson(JSONArray(trimmed))
                else -> {
                    val obj = JSONObject(trimmed)
                    val arr = obj.optJSONArray("Sections")
                        ?: obj.optJSONArray("HomeSections")
                        ?: obj.optJSONArray("Items")
                    EmbyHomeSectionDescriptor.listFromJson(arr)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        val DETAIL_FIELDS = (ItemQuery.DEFAULT_FIELDS + listOf(
            "Studios", "Taglines", "ProviderIds", "OriginalTitle", "AirDays", "AirTime",
            "ProductionLocations", "RemoteTrailers", "SpecialFeatureCount",
            "RecursiveItemCount", "ChildCount", "LocalTrailerCount",
            "MediaSources", "MediaStreams", "Chapters", "Path", "PrimaryImageAspectRatio"
        )).distinct()

        val CARD_DETAIL_FIELDS = (ItemQuery.CARD_FIELDS + listOf(
            "MediaSources", "MediaStreams", "Chapters", "Path", "Album", "AlbumId",
            "AlbumArtist", "ArtistItems", "CriticRating", "Taglines", "OfficialRating"
        )).distinct()

        /** Fields needed to classify Shorts and render the feed without follow-up reads. */
        val SHORTS_FIELDS = (CARD_DETAIL_FIELDS + listOf(
            "DateCreated", "MediaType", "CollectionType", "Width", "Height",
            "RunTimeTicks", "MediaSources", "MediaStreams", "Path", "PremiereDate"
        )).distinct()

        private const val DISCOVERY_ATTEMPTS = 2
        private const val DISCOVERY_CACHE_REUSE_NANOS = 1_500_000_000L
    }
}

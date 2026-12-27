package com.mediaremote.app.server

import android.content.Context
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** Process-wide owner of the Android standalone server lifecycle and creation API client. */
class ServerManager private constructor(private val appContext: Context) {
    companion object {
        @Volatile
        private var instance: ServerManager? = null

        fun get(context: Context): ServerManager = instance ?: synchronized(this) {
            instance ?: ServerManager(context.applicationContext).also { instance = it }
        }
    }

    val serverDir: File = File(appContext.filesDir, "server").apply { mkdirs() }
    val artworkDir: File = File(serverDir, "artwork").apply { mkdirs() }
    private val configFile: File = File(serverDir, "server.json")
    val config: ServerConfig = ServerConfigStore.load(configFile)
    val database: ServerDatabase = ServerDatabase(appContext, File(serverDir, "server.db").absolutePath)
    private val scanner = LibraryScanner(appContext, database)
    private val artwork = ArtworkGenerator(appContext, database, artworkDir)
    val host = StandaloneServerHost(appContext, config, database, scanner, artwork)

    init {
        recoverConfigurationIfNeeded()
    }

    /**
     * Recovery for installations created by older builds or interrupted
     * initialization:
     * 1) server.json may have been written one directory too deep
     *    (<files>/server/server/server.json) by the old host path helper;
     * 2) or an administrator exists in SQLite while server.json was never
     *    persisted. In both cases reconnect to the existing server instead
     *    of offering to create a duplicate one.
     */
    @Synchronized
    private fun recoverConfigurationIfNeeded() {
        if (config.initialized) return
        val legacyConfigFile = File(serverDir, "server/server.json")
        if (legacyConfigFile.exists()) {
            val legacy = ServerConfigStore.load(legacyConfigFile)
            if (legacy.initialized) {
                config.serverId = legacy.serverId
                config.serverName = legacy.serverName
                config.port = legacy.port
                config.localNetworkOnly = legacy.localNetworkOnly
                config.apiVersion = legacy.apiVersion
                config.version = legacy.version
                config.platform = legacy.platform
                config.initialized = true
                ServerConfigStore.save(configFile, config)
                return
            }
        }
        if (database.countUsers() > 0) {
            config.serverId = config.serverId.ifBlank {
                database.getState("serverId")?.takeIf { it.isNotBlank() } ?: ServerCrypto.newId()
            }
            config.serverName = config.serverName.ifBlank {
                database.getState("serverName")?.takeIf { it.isNotBlank() } ?: "My Media Server"
            }
            config.initialized = true
            ServerConfigStore.save(configFile, config)
        }
    }

    val baseUrl: String get() = host.baseUrl
    val isRunning: Boolean get() = host.isRunning
    val info: ServerInfoDto get() = config.toDto().apply { lanAddresses = NetworkGuard.lanAddresses(host.port) }
    /** In-memory-only admin token for the integrated management UI. */
    var localAdminToken: String = ""
        private set

    /**
     * Creates/verifies the server data directory and ensures the SQLite schema
     * is complete before the administrator account is created.
     */
    fun prepareStorage(): String {
        if (!serverDir.exists() && !serverDir.mkdirs())
            throw IllegalStateException("Could not create server data directory: ${serverDir.absolutePath}")
        if (!serverDir.canWrite())
            throw IllegalStateException("Server data directory is not writable: ${serverDir.absolutePath}")
        if (!artworkDir.exists() && !artworkDir.mkdirs())
            throw IllegalStateException("Could not create artwork directory: ${artworkDir.absolutePath}")
        database.verifySchema()
        recoverConfigurationIfNeeded()
        return serverDir.absolutePath
    }

    @Synchronized fun start() {
        if (!host.isRunning) host.start()
        if (config.initialized) ensureLocalAdminToken()
    }

    @Synchronized fun ensureLocalAdminToken(): String {
        if (localAdminToken.isNotBlank() &&
            database.validateToken(ServerCrypto.sha256Base64Url(localAdminToken)) != null
        ) return localAdminToken
        val token = ServerCrypto.newToken()
        database.issueLocalAdminToken(
            ServerCrypto.sha256Base64Url(token),
            System.currentTimeMillis() + 24L * 3600 * 1000
        )
        localAdminToken = token
        return token
    }

    fun stop() = host.stop()

    @Synchronized fun createServer(
        serverName: String,
        username: String,
        password: String,
        port: Int = config.port
    ): AuthResponseDto {
        prepareStorage()
        if (database.countUsers() > 0 || config.initialized)
            throw ServerException(409, "SERVER_ALREADY_INITIALIZED", "A server already exists in this app storage.")
        if (port !in 1..65535) throw IllegalArgumentException("Server port must be between 1 and 65535.")
        config.port = port
        start()
        val auth = post(
            "/api/v1/setup/initialize",
            InitializeRequest(serverName, username, password, password, port),
            AuthResponseDto::class.java
        )
        if (!host.isRunning) throw IllegalStateException("Server initialization completed but the server is not running.")
        val info = get("/api/v1/system/info/public", "", ServerInfoDto::class.java)
        if (!info.initialized || info.serverId.isBlank())
            throw IllegalStateException("Server initialization could not be verified.")
        // Host writes server.json during /setup/initialize; save here as well so
        // persistence is guaranteed before the foreground service starts.
        ServerConfigStore.save(configFile, config)
        if (!configFile.exists()) throw IllegalStateException("Server configuration was not persisted.")
        localAdminToken = auth.token
        return auth
    }

    fun <T : Any> request(method: String, path: String, body: Any? = null, token: String? = null, type: Class<T>): T {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = 120_000
        if (!token.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(ServerJson.toJson(body).toByteArray(StandardCharsets.UTF_8)) }
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        if (status !in 200..299) {
            val err = ServerJson.fromJson(text, ErrorDto::class.java)
            throw ServerException(status, err?.code ?: "HTTP_ERROR", err?.message ?: "HTTP $status")
        }
        if (text.isBlank()) return type.getDeclaredConstructor().newInstance()
        return ServerJson.fromJson(text, type) ?: throw IOException("Invalid server JSON response")
    }

    fun <T : Any> get(path: String, token: String, type: Class<T>): T = request("GET", path, null, token, type)
    fun <T : Any> post(path: String, body: Any?, type: Class<T>, token: String? = null): T =
        request("POST", path, body, token, type)
}

inline fun <reified T : Any> ServerManager.getTyped(path: String, token: String): T = get(path, token, T::class.java)
inline fun <reified T : Any> ServerManager.postTyped(path: String, body: Any?, token: String? = null): T =
    post(path, body, T::class.java, token)

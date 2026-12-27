package com.mediaremote.app.server

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * HTTP/1.1 host for the Android standalone media server. Serves the identical
 * /api/v1 contract, browser UI, authenticated byte-range streaming and
 * Emby-compatible client adapter as the Windows server.
 */
class StandaloneServerHost(
    private val context: Context,
    private val config: ServerConfig,
    private val db: ServerDatabase,
    private val scanner: LibraryScanner,
    private val artwork: ArtworkGenerator
) {
    companion object {
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024
        private val EMBY_JSON: Gson = GsonBuilder().disableHtmlEscaping().create()

        internal fun extractToken(request: HttpRequest, allowQuery: Boolean = false): String {
            val auth = request.header("Authorization")
            if (auth.startsWith("Bearer ", true)) return auth.substring(7).trim()
            if (auth.startsWith("Token ", true)) return auth.substring(6).trim('"', ' ')
            request.header("X-Emby-Token").takeIf { it.isNotBlank() }?.let { return it.trim() }
            for (headerValue in listOf(request.header("X-Emby-Authorization"), auth)) {
                val marker = headerValue.indexOf("Token=\"", ignoreCase = true)
                if (marker < 0) continue
                val rest = headerValue.substring(marker + 7)
                val end = rest.indexOf('"')
                if (end >= 0) return rest.substring(0, end).trim()
            }
            if (!allowQuery) return ""
            return request.queryValue("token").ifBlank { request.queryValue("api_key") }
        }

        /**
         * Query-string credentials are only accepted for media/artwork elements
         * that browsers and external players cannot attach headers to. All API
         * and server-management endpoints require an Authorization/X-Emby-Token
         * header so tokens do not leak through URLs/logs.
         */
        internal fun allowsQueryToken(path: String): Boolean {
            if (path.startsWith("/Videos/") || path.startsWith("/Audio/")) return true
            if (path.startsWith("/api/v1/items/")) {
                val parts = path.split('/').filter { it.isNotEmpty() }
                return parts.size >= 5 && parts[2] == "items" && parts[4] in setOf("stream", "artwork")
            }
            if (path.startsWith("/Items/")) {
                return path.contains("/Images/") || path.endsWith("/Download") ||
                    path.endsWith("/File") || path.contains("/stream")
            }
            return false
        }
    }

    private val running = AtomicBoolean(false)
    private val portNumber = AtomicInteger(config.port)
    private var serverSocket: ServerSocket? = null

    val isRunning: Boolean get() = running.get()
    val port: Int get() = portNumber.get()
    val baseUrl: String get() = "http://127.0.0.1:$port"

    internal data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: ByteArray
    ) {
        fun header(name: String): String = headers.entries.firstOrNull { it.key.equals(name, true) }?.value ?: ""
        fun queryValue(name: String): String = query.entries.firstOrNull { it.key.equals(name, true) }?.value ?: ""
        fun token(allowQuery: Boolean = false): String =
            StandaloneServerHost.extractToken(this, allowQuery)
    }

    @Synchronized fun start() {
        if (running.get()) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress("0.0.0.0", config.port.coerceIn(1, 65535)))
        serverSocket = socket
        portNumber.set(socket.localPort)
        config.port = socket.localPort
        running.set(true)
        Thread {
            while (running.get()) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                Thread { handleClient(client) }.apply { isDaemon = true; name = "standalone-http-client" }.start()
            }
        }.apply { isDaemon = true; name = "standalone-http-accept" }.start()
        startDiscoveryResponder()
    }

    private var discoverySocket: java.net.DatagramSocket? = null

    private fun startDiscoveryResponder() {
        try {
            val udp = java.net.DatagramSocket(7359)
            discoverySocket = udp
            Thread {
                val buffer = ByteArray(1024)
                while (running.get() && !udp.isClosed) {
                    try {
                        val packet = java.net.DatagramPacket(buffer, buffer.size)
                        udp.receive(packet)
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        if (!text.contains("EmbyServer", ignoreCase = true)) continue
                        val address = NetworkGuard.lanAddresses(port)
                            .firstOrNull { !it.contains("127.0.0.1") } ?: baseUrl
                        val json = ServerJson.toJson(mapOf(
                            "Address" to address,
                            "Id" to config.serverId,
                            "Name" to config.serverName,
                            "Version" to config.version,
                            "ProductName" to "Standalone Media Server",
                            "ServerType" to "standalone"
                        ))
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        udp.send(java.net.DatagramPacket(bytes, bytes.size, packet.address, packet.port))
                    } catch (_: Exception) {
                        if (udp.isClosed) break
                    }
                }
            }.apply { isDaemon = true; name = "standalone-udp-discovery" }.start()
        } catch (_: Exception) {
            // Port 7359 may already be owned by another Emby-compatible responder.
            discoverySocket = null
        }
    }

    @Synchronized fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) { }
        try { discoverySocket?.close() } catch (_: Exception) { }
        discoverySocket = null
        serverSocket = null
    }

    private fun serverInfo(): ServerInfoDto {
        val info = config.toDto()
        info.lanAddresses = NetworkGuard.lanAddresses(port)
        return info
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = 20000
            client.tcpNoDelay = true
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val request = readRequest(input) ?: return
            val remote = (client.remoteSocketAddress as? InetSocketAddress)?.address
            if (config.localNetworkOnly && (remote == null || !NetworkGuard.isLocalNetwork(remote))) {
                writeError(output, request.method, 403, "NETWORK_RESTRICTED",
                    "This server is restricted to the local network.")
                return
            }
            route(output, request)
        } catch (_: IOException) { }
        catch (_: Exception) { }
        finally {
            try { client.close() } catch (_: Exception) { }
        }
    }

    private fun readRequest(input: InputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var end = -1
        while (end < 0) {
            val n = input.read(buf)
            if (n <= 0) return null
            headerBytes.write(buf, 0, n)
            end = findHeaderEnd(headerBytes.toByteArray())
            if (headerBytes.size() > MAX_HEADER_BYTES) return null
        }
        val raw = headerBytes.toByteArray()
        val head = String(raw, 0, end, Charsets.US_ASCII)
        val lines = head.split("\r\n")
        if (lines.isEmpty()) return null
        val first = lines[0].split(' ')
        if (first.size < 2) return null
        val method = first[0].uppercase(Locale.US)
        val target = first[1]
        val q = target.indexOf('?')
        val rawPath = if (q >= 0) target.substring(0, q) else target
        val rawQuery = if (q >= 0) target.substring(q + 1) else ""
        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0) headers[lines[i].substring(0, colon).trim()] = lines[i].substring(colon + 1).trim()
        }
        var bodyLen = headers["Content-Length"]?.toIntOrNull() ?: 0
        if (bodyLen < 0 || bodyLen > MAX_BODY_BYTES) return null
        val body = ByteArray(bodyLen)
        val bodyStart = end + 4
        var offset = 0
        if (bodyStart < raw.size) {
            offset = minOf(bodyLen, raw.size - bodyStart)
            System.arraycopy(raw, bodyStart, body, 0, offset)
        }
        while (offset < bodyLen) {
            val n = input.read(body, offset, bodyLen - offset)
            if (n <= 0) break
            offset += n
        }
        val query = LinkedHashMap<String, String>()
        if (rawQuery.isNotEmpty()) {
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val key = decode(if (eq >= 0) pair.substring(0, eq) else pair)
                val value = decode(if (eq >= 0) pair.substring(eq + 1) else "")
                query[key] = value
            }
        }
        return HttpRequest(method, decode(rawPath).trimEnd('/').ifEmpty { "/" }, query, headers, body)
    }

    private fun findHeaderEnd(data: ByteArray): Int {
        for (i in 0 until data.size - 3) {
            if (data[i] == 13.toByte() && data[i + 1] == 10.toByte() &&
                data[i + 2] == 13.toByte() && data[i + 3] == 10.toByte()) return i
        }
        return -1
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value.replace('+', ' '), "UTF-8")
    } catch (_: Exception) {
        value
    }

    private val loginFailures = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val initLock = Any()

    @Synchronized
    private fun isLoginRateLimited(key: String): Boolean {
        val now = System.currentTimeMillis()
        val attempts = loginFailures[key] ?: return false
        while (attempts.isNotEmpty() && now - attempts.first() > 60_000L) attempts.removeFirst()
        return attempts.size >= 10
    }

    @Synchronized
    private fun recordLoginFailure(key: String) {
        val now = System.currentTimeMillis()
        val attempts = loginFailures.getOrPut(key) { ArrayDeque() }
        while (attempts.isNotEmpty() && now - attempts.first() > 60_000L) attempts.removeFirst()
        attempts.addLast(now)
        if (loginFailures.size > 512) loginFailures.clear()
    }

    @Synchronized
    private fun clearLoginFailures(key: String) {
        loginFailures.remove(key)
    }

    private fun authorize(request: HttpRequest, path: String): UserDto? {
        val token = request.token(allowQuery = allowsQueryToken(path))
        if (token.isBlank()) return null
        return db.validateToken(ServerCrypto.sha256Base64Url(token))
    }

    private fun <T : Any> readBody(request: HttpRequest, fallback: T, type: Class<T>): T {
        if (request.body.isEmpty()) return fallback
        return try {
            ServerJson.fromJson(String(request.body, Charsets.UTF_8), type)
                ?: throw ServerException(400, "BAD_REQUEST", "Invalid JSON")
        } catch (ex: ServerException) {
            throw ex
        } catch (ex: Exception) {
            throw ServerException(400, "BAD_REQUEST", "Invalid JSON: ${ex.message}")
        }
    }

    private fun issueToken(userId: String): String {
        val token = ServerCrypto.newToken()
        db.addToken(ServerCrypto.sha256Base64Url(token), userId, System.currentTimeMillis() + 90L * 24 * 3600 * 1000)
        return token
    }

    private fun route(output: OutputStream, request: HttpRequest) {
        val path = request.path
        val method = request.method
        try {
            when {
                path == "/" || path == "/web" || path == "/web/index.html" ->
                    writeBytes(output, method, 200, "text/html; charset=utf-8", BrowserWebUi.Html.toByteArray(Charsets.UTF_8))
                path == "/web/app.js" ->
                    writeBytes(output, method, 200, "application/javascript; charset=utf-8", BrowserWebUi.Js.toByteArray(Charsets.UTF_8))
                path == "/web/app.css" ->
                    writeBytes(output, method, 200, "text/css; charset=utf-8", BrowserWebUi.Css.toByteArray(Charsets.UTF_8))

                path == "/embywebsocket" -> writeError(output, method, 404, "NOT_IMPLEMENTED",
                    "WebSocket is not supported by the standalone media server in v1.")
                method == "GET" && path == "/api/v1/system/info/public" ->
                    writeJson(output, method, 200, serverInfo())
                method == "GET" && path == "/System/Info/Public" ->
                    writeEmbyPublicInfo(output, method)

                method == "POST" && path == "/api/v1/setup/initialize" -> handleInitialize(output, request)
                method == "POST" && path == "/api/v1/auth/login" -> handleApiLogin(output, request)
                method == "POST" && path == "/Users/AuthenticateByName" -> handleEmbyLogin(output, request)
                method == "POST" && path == "/api/v1/auth/logout" -> {
                    request.token().takeIf { it.isNotBlank() }?.let { db.revokeToken(ServerCrypto.sha256Base64Url(it)) }
                    writeHeaders(output, 204, emptyMap())
                }
                else -> {
                    val user = authorize(request, path)
                        ?: return writeError(output, method, 401, "UNAUTHORIZED", "A valid bearer token is required.")
                    if (path.startsWith("/System/") || path.startsWith("/Users/") ||
                        path.startsWith("/Items/") || path.startsWith("/Videos/") ||
                        path.startsWith("/Sessions/") || path.startsWith("/Library/") ||
                        path.startsWith("/Shows/") || path == "/Genres"
                    ) {
                        handleEmbyCompat(output, request, user)
                    } else if (path.startsWith("/api/v1/")) {
                        handleApiV1(output, request, user, path.removePrefix("/api/v1/").split('/').filter { it.isNotEmpty() })
                    } else {
                        writeError(output, method, 404, "NOT_FOUND", "Endpoint not found.")
                    }
                }
            }
        } catch (ex: ServerException) {
            writeError(output, method, ex.status, ex.code, ex.message ?: "Server error")
        } catch (ex: Exception) {
            writeError(output, method, 500, "INTERNAL_ERROR", ex.message ?: "Internal error")
        }
    }

    private fun handleInitialize(output: OutputStream, request: HttpRequest) = synchronized(initLock) {
        if (db.countUsers() > 0 || config.initialized)
            return writeError(output, request.method, 409, "SERVER_ALREADY_INITIALIZED",
                "This server has already been initialized.")
        val body = readBody(request, InitializeRequest(), InitializeRequest::class.java)
        val error = validateInitialization(body)
        if (error != null) return writeError(output, request.method, 400, "BAD_REQUEST", error)
        val serverId = config.serverId.ifBlank { ServerCrypto.newId() }
        val user = db.createAdmin(body.username.trim(), ServerCrypto.hashPassword(body.password))
        config.serverId = serverId
        config.serverName = body.serverName.trim()
        config.initialized = true
        if (body.port in 1..65535) config.port = body.port!!
        db.setState("serverId", serverId)
        db.setState("serverName", config.serverName)
        db.setState("initializedAt", ServerTime.utcNow())
        db.setState("apiVersion", config.apiVersion)
        ServerConfigStore.save(configFile(), config)
        writeJson(output, request.method, 201,
            AuthResponseDto(issueToken(user.id), user, serverInfo()))
    }

    private fun validateInitialization(body: InitializeRequest): String? {
        if (body.serverName.isBlank() || body.serverName.trim().length > 100)
            return "Server name is required (1–100 characters)."
        val username = body.username.trim()
        if (username.length !in 3..64 || !Regex("^[A-Za-z0-9._-]+$").matches(username))
            return "Username must be 3–64 characters using letters, digits, '.', '_' or '-'."
        if (body.password.length !in 8..256) return "Password must be at least 8 characters."
        if (body.password != body.confirmPassword) return "Passwords do not match."
        if (body.port != null && body.port !in 1..65535) return "Server port must be between 1 and 65535."
        return null
    }

    private fun handleApiLogin(output: OutputStream, request: HttpRequest) {
        val body = readBody(request, LoginRequest(), LoginRequest::class.java)
        val key = body.username.trim().lowercase()
        if (isLoginRateLimited(key))
            return writeError(output, request.method, 429, "TOO_MANY_REQUESTS",
                "Too many failed sign-in attempts. Try again later.")
        val user = db.findUser(body.username.trim())
        val hash = user?.let { db.getPasswordHash(it.username) }
        if (user == null || hash == null || !ServerCrypto.verifyPassword(body.password, hash)) {
            recordLoginFailure(key)
            return writeError(output, request.method, 401, "INVALID_CREDENTIALS", "Invalid username or password.")
        }
        clearLoginFailures(key)
        writeJson(output, request.method, 200, AuthResponseDto(issueToken(user.id), user, serverInfo()))
    }

    private fun handleEmbyLogin(output: OutputStream, request: HttpRequest) {
        val body = readBody(request, EmbyLoginRequest(), EmbyLoginRequest::class.java)
        val key = body.Username.trim().lowercase()
        if (isLoginRateLimited(key))
            return writeError(output, request.method, 429, "TOO_MANY_REQUESTS",
                "Too many failed sign-in attempts. Try again later.")
        val user = db.findUser(body.Username.trim())
        val hash = user?.let { db.getPasswordHash(it.username) }
        if (user == null || hash == null || !ServerCrypto.verifyPassword(body.Pw, hash)) {
            recordLoginFailure(key)
            return writeError(output, request.method, 401, "INVALID_CREDENTIALS", "Invalid username or password.")
        }
        clearLoginFailures(key)
        val obj = linkedMapOf<String, Any?>(
            "User" to embyUser(user),
            "AccessToken" to issueToken(user.id),
            "ServerId" to config.serverId,
            "SessionInfo" to mapOf("Id" to ServerCrypto.newId())
        )
        writeEmbyJson(output, request.method, 200, obj)
    }

    private fun handleApiV1(output: OutputStream, request: HttpRequest, user: UserDto, s: List<String>) {
        val method = request.method
        when {
            s.isEmpty() -> throw ServerException(404, "NOT_FOUND", "Endpoint not found.")
            s[0] == "system" && s.size == 2 && s[1] == "info" && method == "GET" ->
                writeJson(output, method, 200, serverInfo())
            s[0] == "auth" && s.size == 2 && s[1] == "me" && method == "GET" ->
                writeJson(output, method, 200, user)
            s[0] == "folders" -> handleFolders(output, request, s)
            s[0] == "libraries" -> handleLibraries(output, request, s)
            s[0] == "scans" && method == "GET" && s.size == 1 ->
                writeJson(output, method, 200, ScansResponseDto(db.getScans()))
            s[0] == "scans" && method == "GET" && s.size == 2 -> {
                val scan = db.getScan(s[1]) ?: throw ServerException(404, "NOT_FOUND", "Scan not found.")
                writeJson(output, method, 200, scan)
            }
            s[0] == "items" -> handleItems(output, request, s)
            s[0] == "artwork" && s.size == 2 && s[1] == "jobs" && method == "GET" ->
                writeJson(output, method, 200, ArtworkJobListDto(db.getArtworkJobs()))
            s[0] == "artwork" && s.size == 2 && s[1] == "summary" && method == "GET" ->
                writeJson(output, method, 200, db.countArtwork())
            s[0] == "artwork" && s.size == 3 && s[1] == "jobs" && method == "GET" -> {
                val job = db.getArtworkJob(s[2]) ?: throw ServerException(404, "NOT_FOUND", "Artwork job not found.")
                writeJson(output, method, 200, job)
            }
            else -> throw ServerException(404, "NOT_FOUND", "Endpoint not found.")
        }
    }

    private fun handleFolders(output: OutputStream, request: HttpRequest, s: List<String>) {
        val method = request.method
        when {
            s.size == 1 && method == "GET" -> writeJson(output, method, 200, FoldersResponseDto(db.getFolders()))
            s.size == 1 && method == "POST" -> {
                val body = readBody(request, FolderRequest(), FolderRequest::class.java)
                if (body.reference.isBlank())
                    throw ServerException(400, "BAD_REQUEST", "Folder reference is required.")
                if (body.kind != "saf")
                    throw ServerException(400, "BAD_REQUEST", "Android folders require kind 'saf'.")
                val uri = try { Uri.parse(body.reference) } catch (_: Exception) {
                    throw ServerException(400, "BAD_REQUEST", "Invalid SAF tree URI.")
                }
                if (uri.scheme != "content" || !SafFolderStore.hasPermission(context, uri))
                    throw ServerException(400, "BAD_REQUEST", "Persistent SAF read permission is required for this folder.")
                val requestedName = body.name.trim()
                val derivedName = SafFolderStore.displayName(context, uri)
                val name = requestedName.ifBlank { derivedName }.ifBlank {
                    Uri.decode(uri.lastPathSegment ?: "").ifBlank { "Media folder" }
                }
                writeJson(output, method, 201, db.addFolder(name, uri.toString(), "saf"))
            }
            s.size == 2 && method == "PUT" -> {
                if (db.getFolder(s[1]) == null) throw ServerException(404, "NOT_FOUND", "Folder not found.")
                val body = readBody(request, FolderRequest(), FolderRequest::class.java)
                val name = body.name.trim()
                if (name.isEmpty() || name.length > 100)
                    throw ServerException(400, "BAD_REQUEST", "Folder display name is required (1–100 characters).")
                val updated = db.updateFolderName(s[1], name)
                    ?: throw ServerException(404, "NOT_FOUND", "Folder not found.")
                writeJson(output, method, 200, updated)
            }
            s.size == 2 && method == "DELETE" -> {
                if (db.getFolder(s[1]) == null) throw ServerException(404, "NOT_FOUND", "Folder not found.")
                db.deleteFolder(s[1])
                writeHeaders(output, 204, emptyMap())
            }
            s.size == 3 && s[2] == "availability" && method == "GET" -> {
                val folder = db.getFolder(s[1]) ?: throw ServerException(404, "NOT_FOUND", "Folder not found.")
                val uri = Uri.parse(folder.reference)
                val available = SafFolderStore.hasPermission(context, uri) && SafFolderStore.isTreeAvailable(context, uri)
                db.setFolderAvailability(folder.id, available)
                writeJson(output, method, 200, mapOf("id" to folder.id, "available" to available))
            }
            else -> throw ServerException(404, "NOT_FOUND", "Folder endpoint not found.")
        }
    }

    private fun handleLibraries(output: OutputStream, request: HttpRequest, s: List<String>) {
        val method = request.method
        when {
            s.size == 2 && s[1] == "scan-all" && method == "POST" -> {
                val scanIds = mutableListOf<String>()
                for (library in db.getLibraries()) {
                    if (!library.scanEnabled) continue
                    try {
                        scanIds.add(scanner.startScan(library.id).scanId)
                    } catch (_: Exception) { /* skip libraries that cannot be scanned now */ }
                }
                writeJson(output, method, 202, ScanIdsDto(scanIds))
            }
            s.size == 1 && method == "GET" -> writeJson(output, method, 200, LibrariesResponseDto(db.getLibraries()))
            s.size == 1 && method == "POST" -> {
                val body = readBody(request, LibraryRequest(), LibraryRequest::class.java)
                validateLibrary(body)
                writeJson(output, method, 201, db.addLibrary(
                    body.name, body.type, body.folderIds, body.metadataEnabled,
                    body.scanEnabled, body.artworkEnabled, body.artworkStorage
                ))
            }
            s.size == 2 && method == "GET" -> {
                val lib = db.getLibrary(s[1]) ?: throw ServerException(404, "NOT_FOUND", "Library not found.")
                writeJson(output, method, 200, lib)
            }
            s.size == 2 && method == "PUT" -> {
                val body = readBody(request, LibraryRequest(), LibraryRequest::class.java)
                validateLibrary(body)
                val updated = db.updateLibrary(
                    s[1], body.name, body.type, body.folderIds, body.metadataEnabled,
                    body.scanEnabled, body.artworkEnabled, body.artworkStorage
                ) ?: throw ServerException(404, "NOT_FOUND", "Library not found.")
                writeJson(output, method, 200, updated)
            }
            s.size == 2 && method == "DELETE" -> {
                if (!db.deleteLibrary(s[1])) throw ServerException(404, "NOT_FOUND", "Library not found.")
                writeHeaders(output, 204, emptyMap())
            }
            s.size == 3 && s[2] == "scan" && method == "POST" ->
                writeJson(output, method, 202, scanner.startScan(s[1]))
            s.size == 3 && s[2] == "items" && method == "GET" ->
                writeJson(output, method, 200, queryItems(request, s[1]))
            s.size == 3 && s[2] == "artwork" && method == "POST" -> {
                val body = readBody(request, ArtworkRequest(), ArtworkRequest::class.java)
                writeJson(output, method, 202, artwork.startLibraryJob(s[1], body.variant))
            }
            else -> throw ServerException(404, "NOT_FOUND", "Library endpoint not found.")
        }
    }

    private fun validateLibrary(body: LibraryRequest) {
        if (body.name.isBlank() || body.name.trim().length > 100)
            throw ServerException(400, "BAD_REQUEST", "Library name is required (1–100 characters).")
        if (body.type !in setOf("movies", "tvshows", "music", "othervideos"))
            throw ServerException(400, "BAD_REQUEST", "Library type must be movies, tvshows, music or othervideos.")
        if (body.folderIds.isEmpty())
            throw ServerException(400, "BAD_REQUEST", "At least one registered folder is required.")
        if (body.artworkStorage !in setOf("server", "none"))
            throw ServerException(400, "BAD_REQUEST", "Artwork storage must be 'server' or 'none'.")
    }

    private fun queryItems(request: HttpRequest, libraryId: String? = null): ItemsResponseDto {
        val limit = request.queryValue("limit").toIntOrNull() ?: 500
        val offset = request.queryValue("offset").toIntOrNull() ?: 0
        val lib = libraryId ?: request.queryValue("libraryId").takeIf { it.isNotBlank() }
        val type = request.queryValue("type").takeIf { it.isNotBlank() }
        val search = request.queryValue("search").takeIf { it.isNotBlank() }
        return ItemsResponseDto(db.getMediaItems(lib, type, search, limit, offset), db.countMediaItems(lib))
    }

    private fun handleItems(output: OutputStream, request: HttpRequest, s: List<String>) {
        val method = request.method
        when {
            s.size == 1 && method == "GET" -> writeJson(output, method, 200, queryItems(request))
            s.size >= 2 -> {
                val item = db.getMediaItem(s[1]) ?: throw ServerException(404, "NOT_FOUND", "Media item not found.")
                when {
                    s.size == 2 && method == "GET" -> writeJson(output, method, 200, item)
                    s.size == 3 && s[2] == "stream" && (method == "GET" || method == "HEAD") ->
                        streamMedia(output, request, item)
                    s.size == 3 && s[2] == "artwork" && method == "GET" -> {
                        val variant = request.queryValue("variant").takeIf { it in setOf("landscape", "portrait") }
                            ?: "landscape"
                        serveArtwork(output, method, item.id, variant)
                    }
                    s.size == 3 && s[2] == "artwork" && method == "POST" -> {
                        val body = readBody(request, ArtworkRequest(), ArtworkRequest::class.java)
                        writeJson(output, method, 202, artwork.startItemJob(item.id, body.variant))
                    }
                    else -> throw ServerException(404, "NOT_FOUND", "Item endpoint not found.")
                }
            }
            else -> throw ServerException(404, "NOT_FOUND", "Item endpoint not found.")
        }
    }

    private fun serveArtwork(output: OutputStream, method: String, itemId: String, variant: String) {
        val record = db.getArtwork(itemId, variant)
            ?: throw ServerException(404, "ARTWORK_NOT_FOUND", "Artwork has not been generated for this variant.")
        val file = java.io.File(artworkDir(), java.io.File(record.filePath).name)
        if (!file.exists() || !file.path.startsWith(artworkDir().absolutePath))
            throw ServerException(404, "ARTWORK_NOT_FOUND", "Artwork file is missing.")
        writeBytes(output, method, 200, "image/jpeg", file.readBytes())
    }

    private fun streamMedia(output: OutputStream, request: HttpRequest, item: MediaItemDto) {
        val folder = db.getFolder(item.folderId)
            ?: throw ServerException(410, "MEDIA_UNAVAILABLE", "Registered folder is unavailable.")
        val uri = Uri.parse(item.fileReference)
        if (!item.fileReference.startsWith(folder.reference) ||
            !SafFolderStore.hasPermission(context, uri) || !SafFolderStore.isTreeAvailable(context, uri)) {
            db.setFolderAvailability(folder.id, false)
            db.markFolderItemsUnavailable(folder.id, true)
            throw ServerException(410, "MEDIA_UNAVAILABLE", "The registered folder or media file is inaccessible.")
        }
        val length = MediaStreamer.length(context, uri)
        if (length < 0)
            throw ServerException(410, "MEDIA_UNAVAILABLE", "The media file cannot be opened.")

        var start = 0L
        var end = length - 1
        var status = 200
        var contentRange: String? = null
        val range = request.header("Range")
        if (range.startsWith("bytes=", true)) {
            val spec = range.substring(6).trim()
            val dash = spec.indexOf('-')
            if (dash < 0 || length == 0L) throw ServerException(416, "RANGE_NOT_SATISFIABLE", "Invalid Range header.")
            if (dash == 0) {
                val suffix = spec.substring(1).toLongOrNull()
                    ?: throw ServerException(416, "RANGE_NOT_SATISFIABLE", "Invalid suffix range.")
                start = (length - suffix).coerceAtLeast(0)
                end = length - 1
            } else {
                start = spec.substring(0, dash).toLongOrNull()
                    ?: throw ServerException(416, "RANGE_NOT_SATISFIABLE", "Invalid Range header.")
                end = if (dash < spec.length - 1) (spec.substring(dash + 1).toLongOrNull()
                    ?: throw ServerException(416, "RANGE_NOT_SATISFIABLE", "Invalid Range header.")) else length - 1
            }
            if (start < 0 || start >= length || end < start)
                throw ServerException(416, "RANGE_NOT_SATISFIABLE", "Requested range is not satisfiable.")
            end = minOf(end, length - 1)
            status = 206
            contentRange = "bytes $start-$end/$length"
        } else if (length == 0L) {
            writeHeaders(output, 204, emptyMap())
            return
        }
        val toSend = end - start + 1
        val headers = linkedMapOf(
            "Content-Type" to contentTypeFor(item.container),
            "Accept-Ranges" to "bytes",
            "Content-Length" to toSend.toString(),
            "Content-Disposition" to "inline",
            "X-Content-Type-Options" to "nosniff",
            "Cache-Control" to "private, no-store"
        )
        contentRange?.let { headers["Content-Range"] = it }
        writeHeaders(output, status, headers)
        if (request.method == "HEAD") return
        val input = MediaStreamer.openAt(context, uri, start)
            ?: throw ServerException(410, "MEDIA_UNAVAILABLE", "The media file cannot be read.")
        try {
            input.use { MediaStreamer.copyRange(it, output, toSend) }
        } catch (_: IOException) { /* client stopped playback */ }
    }

    private fun contentTypeFor(container: String?): String = when (container?.lowercase(Locale.US)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts", "m2ts" -> "video/mp2t"
        "mpg", "mpeg" -> "video/mpeg"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "wma" -> "audio/x-ms-wma"
        else -> "application/octet-stream"
    }

    // --------------------------------------------------- Emby-compatible adapter

    private fun embyCollectionType(type: String): String = when (type) {
        "movies" -> "movies"
        "tvshows" -> "tvshows"
        "music" -> "music"
        else -> "other"
    }

    private fun embyItemType(item: MediaItemDto, libraryType: String): String = when (libraryType) {
        "tvshows" -> "Episode"
        "music" -> "Audio"
        "movies" -> "Movie"
        else -> if (item.mediaType == "audio") "Audio" else "Video"
    }

    private fun embyUser(user: UserDto): Map<String, Any?> = mapOf(
        "Id" to user.id, "Name" to user.username, "ServerId" to config.serverId,
        "ServerName" to config.serverName, "HasPassword" to true,
        "HasConfiguredPassword" to true, "IsAdmin" to user.isAdmin
    )

    private fun embyUserData(data: UserItemDataDto): Map<String, Any?> = mapOf(
        "Played" to data.played, "IsFavorite" to data.favorite,
        "PlaybackPositionTicks" to Math.round(data.positionSeconds * 10_000_000)
    )

    private fun embyItem(item: MediaItemDto, data: UserItemDataDto): Map<String, Any?> {
        val libType = db.getLibrary(item.libraryId)?.type ?: "othervideos"
        val streamUrl = "/api/v1/items/${item.id}/stream"
        val streams = mutableListOf<Map<String, Any?>>()
        if (item.videoCodec != null) streams.add(mapOf(
            "Codec" to item.videoCodec, "CodecType" to "Video", "Type" to "Video", "Width" to item.width,
            "Height" to item.height, "AverageFrameRate" to item.frameRate
        ))
        item.audioTracks?.forEach { track ->
            streams.add(mapOf(
                "Codec" to track.codec, "CodecType" to "Audio", "Type" to "Audio",
                "Language" to track.language, "Channels" to track.channels, "DisplayTitle" to track.title
            ))
        }
        item.subtitleTracks?.forEach { track ->
            streams.add(mapOf(
                "Codec" to track.codec, "CodecType" to "Subtitle", "Type" to "Subtitle",
                "Language" to track.language, "DisplayTitle" to track.title
            ))
        }
        val obj = linkedMapOf<String, Any?>(
            "Id" to item.id, "Name" to item.title, "Type" to embyItemType(item, libType),
            "MediaType" to if (item.mediaType == "audio") "Audio" else "Video",
            "CollectionType" to embyCollectionType(libType),
            "ParentId" to item.libraryId, "Container" to item.container, "DateCreated" to item.dateModified,
            "RunTimeTicks" to (item.durationSeconds?.let { (it * 10_000_000).toLong() } ?: 0L),
            "Width" to item.width, "Height" to item.height,
            "VideoCodec" to item.videoCodec, "AudioCodec" to item.audioCodec,
            "SeriesName" to item.seriesName, "IndexNumber" to item.episodeNumber,
            "ParentIndexNumber" to item.seasonNumber, "Album" to item.album,
            "Artists" to item.artist?.let { listOf(it) },
            "UserData" to embyUserData(data),
            "MediaSources" to listOf(mapOf(
                "Id" to item.id, "Name" to item.originalFileName,
                "Path" to streamUrl, "DirectStreamUrl" to streamUrl, "Protocol" to "Http",
                "Container" to item.container, "Size" to item.fileSize,
                "SupportsDirectPlay" to true, "SupportsDirectStream" to true,
                "SupportsTranscoding" to false, "Bitrate" to item.bitrate
            ))
        )
        if (item.artworkLandscape || item.artworkPortrait)
            obj["ImageTags"] = mapOf("Primary" to item.id, "Thumb" to item.id)
        if (streams.isNotEmpty()) obj["MediaStreams"] = streams
        return obj
    }

    private fun embyItem(item: MediaItemDto, userId: String): Map<String, Any?> =
        embyItem(item, db.getUserItemData(userId, item.id))

    private fun writeEmbyPublicInfo(output: OutputStream, method: String) {
        val info = serverInfo()
        writeEmbyJson(output, method, 200, mapOf(
            "Id" to info.serverId, "ServerName" to info.serverName, "Version" to info.version,
            "ProductName" to "Standalone Media Server", "ServerType" to "standalone",
            "Platform" to info.platform,
            "LocalAddress" to (info.lanAddresses.firstOrNull() ?: baseUrl),
            "LocalAddresses" to info.lanAddresses, "RemoteAddresses" to emptyList<String>()
        ))
    }

    private fun handlePlaybackReport(path: String, request: HttpRequest, user: UserDto) {
        if (request.body.isEmpty()) return
        try {
            val obj = org.json.JSONObject(String(request.body, Charsets.UTF_8))
            val itemId = obj.optString("ItemId").takeIf { it.isNotBlank() } ?: return
            val item = db.getMediaItem(itemId) ?: return
            val position = obj.optLong("PositionTicks", 0L) / 10_000_000.0
            if (path.endsWith("/Stopped")) {
                val duration = item.durationSeconds ?: 0.0
                val completed = duration > 0.0 && position >= duration * 0.9
                if (completed) db.upsertUserItemData(user.id, itemId, played = true)
                else db.upsertUserItemData(user.id, itemId, positionSeconds = position)
            } else {
                db.upsertUserItemData(user.id, itemId, positionSeconds = position, played = false)
            }
        } catch (_: Exception) { /* malformed playback report must not break the response */ }
    }

    private fun handleEmbyCompat(output: OutputStream, request: HttpRequest, user: UserDto) {
        val method = request.method
        val path = request.path
        val parts = path.split('/').filter { it.isNotEmpty() }
        when {
            path == "/System/Info" && method == "GET" -> writeEmbyPublicInfo(output, method)
            path == "/System/Users" && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf("Items" to listOf(embyUser(user))))
            path == "/Library/Refresh" && method == "POST" -> {
                db.getLibraries().forEach { lib -> try { scanner.startScan(lib.id) } catch (_: Exception) { } }
                writeHeaders(output, 204, emptyMap())
            }
            path == "/Sessions/Logout" && method == "POST" -> writeHeaders(output, 204, emptyMap())
            method == "POST" && path.startsWith("/Sessions/Playing") -> {
                handlePlaybackReport(path, request, user)
                writeHeaders(output, 204, emptyMap())
            }
            (path == "/Items/Filters" || (parts.size >= 2 && parts[0] == "Items" && parts[1] == "Filters")) && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf(
                    "Genres" to emptyList<String>(), "OfficialRatings" to emptyList<String>(),
                    "Tags" to emptyList<String>(), "Years" to emptyList<Int>()
                ))
            path == "/Genres" && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf("Items" to emptyList<Any>(), "TotalRecordCount" to 0))
            path == "/Shows/NextUp" && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf("Items" to emptyList<Any>(), "TotalRecordCount" to 0))
            (parts.size == 2 || parts.size == 3) && parts[0] == "Shows" && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf("Items" to emptyList<Any>(), "TotalRecordCount" to 0))
            parts.size == 2 && parts[0] == "Users" && method == "GET" ->
                writeEmbyJson(output, method, 200, embyUser(user))
            parts.size == 3 && parts[0] == "Users" && parts[2] == "Views" && method == "GET" -> {
                val items = db.getLibraries().map { lib ->
                    mapOf("Id" to lib.id, "Name" to lib.name, "Type" to "CollectionFolder",
                        "CollectionType" to embyCollectionType(lib.type), "IsFolder" to true)
                }
                writeEmbyJson(output, method, 200, mapOf("Items" to items, "TotalRecordCount" to items.size))
            }
            parts.size == 4 && parts[0] == "Users" && parts[2] == "Items" && parts[3] == "Resume" && method == "GET" -> {
                val mediaType = request.queryValue("MediaTypes").lowercase().let {
                    if (it.contains("video")) "video" else if (it.contains("audio")) "audio" else ""
                }
                val limit = request.queryValue("Limit").toIntOrNull() ?: 24
                val resume = db.getResumeItems(user.id, mediaType.ifBlank { null }, limit)
                writeEmbyJson(output, method, 200, mapOf(
                    "Items" to resume.map { embyItem(it.first, it.second) },
                    "TotalRecordCount" to resume.size
                ))
            }
            parts.size == 4 && parts[0] == "Users" && parts[2] == "Items" && parts[3] == "Latest" && method == "GET" -> {
                val parentId = request.queryValue("ParentId").ifBlank { null }
                val limit = request.queryValue("Limit").toIntOrNull() ?: 16
                val latest = db.getLatestMediaItems(parentId, limit)
                writeEmbyJson(output, method, 200, mapOf(
                    "Items" to latest.map { embyItem(it, user.id) },
                    "TotalRecordCount" to latest.size
                ))
            }
            parts.size == 4 && parts[0] == "Users" && parts[2] == "Items" && method == "GET" -> {
                val item = db.getMediaItem(parts[3]) ?: throw ServerException(404, "NOT_FOUND", "Item not found.")
                writeEmbyJson(output, method, 200, embyItem(item, user.id))
            }
            parts.size == 3 && parts[0] == "Users" && parts[2] == "Items" && method == "GET" -> {
                val libraryId = request.queryValue("ParentId").ifBlank { request.queryValue("libraryId") }
                val all = db.getMediaItems(libraryId.ifBlank { null }, search = request.queryValue("SearchTerm").ifBlank { null }, limit = 5000)
                val dataMap = db.getUserItemDataMap(user.id)
                val onlyFavorites = request.queryValue("Filters").contains("IsFavorite", ignoreCase = true) ||
                    request.queryValue("IsFavorite").equals("true", ignoreCase = true)
                var rows = all.map { it to (dataMap[it.id] ?: UserItemDataDto(itemId = it.id)) }
                if (onlyFavorites) rows = rows.filter { it.second.favorite }
                var dtos = rows.map { embyItem(it.first, it.second) }.toMutableList()
                val includeTypes = request.queryValue("IncludeItemTypes")
                if (includeTypes.isNotBlank()) {
                    val allowed = includeTypes.split(',').map { it.trim() }.toSet()
                    dtos = dtos.filter { (it["Type"] as? String) in allowed }.toMutableList()
                }
                val sortBy = request.queryValue("SortBy").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val descending = !request.queryValue("SortOrder").equals("Ascending", ignoreCase = true)
                if (sortBy.any { it.contains("DateCreated", ignoreCase = true) }) {
                    val sorted = dtos.sortedBy { it["DateCreated"] as? String ?: "" }
                    dtos = (if (descending) sorted.reversed() else sorted).toMutableList()
                }
                val total = dtos.size
                val start = request.queryValue("StartIndex").toIntOrNull() ?: 0
                val limit = request.queryValue("Limit").toIntOrNull() ?: 0
                if (limit > 0) dtos = dtos.drop(start.coerceAtLeast(0)).take(limit).toMutableList()
                writeEmbyJson(output, method, 200, mapOf("Items" to dtos, "TotalRecordCount" to total))
            }
            parts.size == 4 && parts[0] == "Users" && (parts[2] == "FavoriteItems" || parts[2] == "PlayedItems") &&
                (method == "POST" || method == "DELETE") -> {
                val itemId = parts[3]
                if (db.getMediaItem(itemId) == null) throw ServerException(404, "NOT_FOUND", "Item not found.")
                val value = method == "POST"
                val data = if (parts[2] == "FavoriteItems") db.upsertUserItemData(user.id, itemId, favorite = value)
                else db.upsertUserItemData(user.id, itemId, played = value)
                writeEmbyJson(output, method, 200, embyUserData(data))
            }
            parts.size >= 3 && parts[0] == "Items" && parts[2] == "Similar" && method == "GET" ->
                writeEmbyJson(output, method, 200, mapOf("Items" to emptyList<Any>(), "TotalRecordCount" to 0))
            parts.size >= 3 && parts[0] == "Items" && parts[2] == "PlaybackInfo" && method == "POST" -> {
                val item = db.getMediaItem(parts[1]) ?: throw ServerException(404, "NOT_FOUND", "Item not found.")
                writeEmbyJson(output, method, 200, mapOf(
                    "PlaySessionId" to ServerCrypto.newId(),
                    "MediaSources" to (embyItem(item, user.id)["MediaSources"] ?: emptyList<Any>())
                ))
            }
            parts.size >= 4 && parts[0] == "Items" && parts[2] == "Images" && method == "GET" ->
                serveArtwork(output, method, parts[1], "landscape")
            (parts.size >= 3 && parts[0] == "Videos" && parts[2].startsWith("stream", ignoreCase = true) ||
                parts.size >= 3 && parts[0] == "Audio" && parts[2].equals("universal", ignoreCase = true) ||
                parts.size >= 3 && parts[0] == "Items" && (parts[2] == "Download" || parts[2] == "File")) &&
                (method == "GET" || method == "HEAD") -> {
                val item = db.getMediaItem(parts[1]) ?: throw ServerException(404, "NOT_FOUND", "Item not found.")
                streamMedia(output, request, item)
            }
            else -> throw ServerException(404, "NOT_FOUND", "Emby-compatible endpoint not found.")
        }
    }

    // ---------------------------------------------------------- HTTP primitives

    fun configFile(): java.io.File = java.io.File(serverDir(), "server.json")
    fun serverDir(): java.io.File = java.io.File(context.filesDir, "server").apply { mkdirs() }
    fun artworkDir(): java.io.File = java.io.File(serverDir(), "artwork").apply { mkdirs() }

    private fun statusReason(status: Int): String = when (status) {
        200 -> "OK"; 201 -> "Created"; 202 -> "Accepted"; 204 -> "No Content"
        206 -> "Partial Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"
        403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"
        410 -> "Gone"; 413 -> "Payload Too Large"; 416 -> "Range Not Satisfiable"
        429 -> "Too Many Requests"
        else -> "Internal Server Error"
    }

    private fun writeHeaders(output: OutputStream, status: Int, extra: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $status ${statusReason(status)}\r\n")
        extra.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeBytes(output: OutputStream, method: String, status: Int, contentType: String, body: ByteArray) {
        writeHeaders(output, status, mapOf(
            "Content-Type" to contentType,
            "Content-Length" to body.size.toString(),
            "X-Content-Type-Options" to "nosniff"
        ))
        if (method != "HEAD" && body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun writeJson(output: OutputStream, method: String, status: Int, value: Any) =
        writeBytes(output, method, status, "application/json; charset=utf-8", ServerJson.toJson(value).toByteArray(Charsets.UTF_8))

    private fun writeEmbyJson(output: OutputStream, method: String, status: Int, value: Any) =
        writeBytes(output, method, status, "application/json; charset=utf-8", EMBY_JSON.toJson(value).toByteArray(Charsets.UTF_8))

    private fun writeError(output: OutputStream, method: String, status: Int, code: String, message: String) =
        writeJson(output, method, status, ErrorDto(code, message))
}

package com.mediaremote.app.server.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mediaremote.app.server.ArtworkJobIdDto
import com.mediaremote.app.server.AuthResponseDto
import com.mediaremote.app.server.FolderRequest
import com.mediaremote.app.server.FoldersResponseDto
import com.mediaremote.app.server.InitializeRequest
import com.mediaremote.app.server.ItemsResponseDto
import com.mediaremote.app.server.LibraryDto
import com.mediaremote.app.server.LibraryListDto
import com.mediaremote.app.server.LibraryRequest
import com.mediaremote.app.server.RegisteredFolderDto
import com.mediaremote.app.server.ScanIdDto
import com.mediaremote.app.server.ScanProgressDto
import com.mediaremote.app.server.ScanListDto
import com.mediaremote.app.server.ServerForegroundService
import com.mediaremote.app.server.ServerManager
import com.mediaremote.app.server.getTyped
import com.mediaremote.app.server.postTyped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** UI state for the integrated Android server creation & management flow. */
class ServerFlowState(val manager: ServerManager) {
    var serverName by mutableStateOf(if (manager.config.initialized) manager.config.serverName else "My Media Server")
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var confirmPassword by mutableStateOf("")
    var portText by mutableStateOf(manager.config.port.toString())
    var localNetworkOnly by mutableStateOf(manager.config.localNetworkOnly)
    var createInitialLibrary by mutableStateOf(true)
    var initialLibraryName by mutableStateOf("Movies")
    var initialLibraryType by mutableStateOf("movies")

    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var status by mutableStateOf("")
    var token by mutableStateOf("")
    var folderIds by mutableStateOf<List<String>>(emptyList())

    var folders by mutableStateOf<List<RegisteredFolderDto>>(emptyList())
    var libraries by mutableStateOf<List<LibraryDto>>(emptyList())
    var scans by mutableStateOf<List<ScanProgressDto>>(emptyList())
    var itemCounts by mutableStateOf<Map<String, Int>>(emptyMap())
    var isRunning by mutableStateOf(manager.isRunning)
    var initialized by mutableStateOf(manager.config.initialized)

    val localAddress: String get() = manager.baseUrl
    val lanAddresses: String get() = manager.info.lanAddresses.joinToString(" · ")
    val dataDirectory: String get() = manager.serverDir.absolutePath

    suspend fun registerFolder(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        error = ""
        try {
            // Persist SAF read permission so the background server still sees
            // this folder after app/device restarts.
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val created = manager.postTyped<RegisteredFolderDto>(
                "/api/v1/folders", FolderRequest("", uri.toString(), "saf"), token
            )
            folderIds = folderIds + created.id
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not register that folder."
        }
    }

    suspend fun initialize(context: Context): Boolean = withContext(Dispatchers.IO) {
        error = ""
        busy = true
        try {
            val port = portText.toIntOrNull() ?: throw IllegalArgumentException("Enter a valid port (1–65535).")
            manager.config.port = port
            manager.config.localNetworkOnly = localNetworkOnly
            val auth = if (initialized) {
                manager.start()
                manager.post("/api/v1/auth/login",
                    com.mediaremote.app.server.LoginRequest(username.trim(), password),
                    AuthResponseDto::class.java)
            } else {
                manager.createServer(serverName.trim(), username.trim(), password)
            }
            token = auth.token
            if (initialLibraryName.isNotBlank() && folderIds.isNotEmpty() && createInitialLibrary) {
                val lib = manager.postTyped<LibraryDto>("/api/v1/libraries",
                    LibraryRequest(initialLibraryName.trim(), initialLibraryType, folderIds), token)
                manager.postTyped<ScanIdDto>("/api/v1/libraries/${lib.id}/scan", null, token)
            }
            password = ""
            confirmPassword = ""
            refresh()
            // Start the independent foreground server service.
            ServerForegroundService.start(context)
            isRunning = manager.isRunning
            initialized = true
            status = "Server '${auth.server.serverName}' is running at ${manager.baseUrl}"
            true
        } catch (ex: Exception) {
            error = ex.message ?: "Server initialization failed."
            false
        } finally {
            busy = false
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (!manager.config.initialized || !manager.isRunning) {
            isRunning = false
            initialized = manager.config.initialized
            return@withContext
        }
        try {
            if (token.isBlank()) token = manager.ensureLocalAdminToken()
            val f = manager.getTyped<FoldersResponseDto>("/api/v1/folders", token)
            val l = manager.getTyped<LibraryListDto>("/api/v1/libraries", token)
            val s = manager.getTyped<ScanListDto>("/api/v1/scans", token)
            val counts = l.libraries.associate { lib ->
                lib.id to (manager.getTyped<ItemsResponseDto>(
                    "/api/v1/items?libraryId=${Uri.encode(lib.id)}&limit=1", token
                ).totalCount)
            }
            folders = f.folders
            libraries = l.libraries
            scans = s.scans
            itemCounts = counts
            folderIds = if (folderIds.isEmpty()) f.folders.map { it.id } else folderIds
            error = ""
        } catch (ex: Exception) {
            error = ex.message ?: "Could not refresh server status."
        }
    }

    suspend fun setRunning(context: Context, start: Boolean) = withContext(Dispatchers.IO) {
        error = ""
        busy = true
        try {
            if (start) ServerForegroundService.start(context) else ServerForegroundService.stop(context)
            kotlinx.coroutines.delay(400)
            isRunning = manager.isRunning
            if (isRunning) refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not change server state."
        } finally {
            busy = false
        }
    }

    suspend fun restart(context: Context) = withContext(Dispatchers.IO) {
        error = ""
        busy = true
        try {
            ServerForegroundService.stop(context)
            kotlinx.coroutines.delay(300)
            ServerForegroundService.start(context)
            kotlinx.coroutines.delay(400)
            isRunning = manager.isRunning
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not restart server."
        } finally {
            busy = false
        }
    }

    suspend fun removeFolder(id: String) = withContext(Dispatchers.IO) {
        try {
            manager.request("DELETE", "/api/v1/folders/$id", null, token, Any::class.java)
            folderIds = folderIds.filter { it != id }
            refresh()
        } catch (ex: Exception) { error = ex.message ?: "Could not remove folder." }
    }

    suspend fun createLibrary(name: String, type: String, ids: List<String>) = withContext(Dispatchers.IO) {
        error = ""
        try {
            manager.postTyped<LibraryDto>("/api/v1/libraries", LibraryRequest(name.trim(), type, ids), token)
            refresh()
        } catch (ex: Exception) { error = ex.message ?: "Could not create library." }
    }

    suspend fun deleteLibrary(id: String) = withContext(Dispatchers.IO) {
        try {
            manager.request("DELETE", "/api/v1/libraries/$id", null, token, Any::class.java)
            refresh()
        } catch (ex: Exception) { error = ex.message ?: "Could not delete library." }
    }

    suspend fun scanLibrary(id: String) = withContext(Dispatchers.IO) {
        try {
            manager.postTyped<ScanIdDto>("/api/v1/libraries/$id/scan", null, token)
            refresh()
        } catch (ex: Exception) { error = ex.message ?: "Could not start scan." }
    }

    suspend fun generateArtwork(id: String) = withContext(Dispatchers.IO) {
        try {
            manager.postTyped<ArtworkJobIdDto>("/api/v1/libraries/$id/artwork", mapOf<String, String>(), token)
            status = "Manual artwork generation started."
        } catch (ex: Exception) { error = ex.message ?: "Could not start artwork generation." }
    }
}

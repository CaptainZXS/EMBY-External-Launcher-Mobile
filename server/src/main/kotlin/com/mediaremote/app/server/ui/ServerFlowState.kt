package com.mediaremote.app.server.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mediaremote.app.server.ArtworkJobDto
import com.mediaremote.app.server.ArtworkJobIdDto
import com.mediaremote.app.server.ArtworkJobListDto
import com.mediaremote.app.server.ArtworkSummaryDto
import com.mediaremote.app.server.AuthResponseDto
import com.mediaremote.app.server.FolderRequest
import com.mediaremote.app.server.FoldersResponseDto
import com.mediaremote.app.server.InitializeRequest
import com.mediaremote.app.server.ItemsResponseDto
import com.mediaremote.app.server.LibraryDto
import com.mediaremote.app.server.LibraryListDto
import com.mediaremote.app.server.LibraryRequest
import com.mediaremote.app.server.RegisteredFolderDto
import com.mediaremote.app.server.SafFolderStore
import com.mediaremote.app.server.ScanIdDto
import com.mediaremote.app.server.ScanIdsDto
import com.mediaremote.app.server.ScanListDto
import com.mediaremote.app.server.ScanProgressDto
import com.mediaremote.app.server.ServerForegroundService
import com.mediaremote.app.server.ServerManager
import com.mediaremote.app.server.UserDto
import com.mediaremote.app.server.getTyped
import com.mediaremote.app.server.postTyped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class SetupStepState { PENDING, ACTIVE, DONE, FAILED }

data class SetupProgressStep(
    val title: String,
    val state: SetupStepState = SetupStepState.PENDING,
    val detail: String = ""
)

/**
 * UI state for the two-stage Android standalone server workflow:
 *   Stage One  — create/initialize the server (credentials, port, network,
 *                data directory, database, admin account, engine startup).
 *   Stage Two  — integrated server dashboard (folders, libraries, settings,
 *                scanning, artwork).
 *
 * The server engine itself lives in [ServerManager] and runs in
 * [ServerForegroundService], completely independent of these composables.
 */
class ServerFlowState(val manager: ServerManager) {
    // ------------------------------------------------------------ Stage One
    private val serverName: String
        get() = if (manager.config.initialized && manager.config.serverName.isNotBlank())
            manager.config.serverName else "My Media Server"
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var confirmPassword by mutableStateOf("")
    var portText by mutableStateOf(manager.config.port.toString())
    var localNetworkOnly by mutableStateOf(manager.config.localNetworkOnly)

    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var status by mutableStateOf("")
    var progressSteps by mutableStateOf(emptyList<SetupProgressStep>())
    var initialized by mutableStateOf(manager.config.initialized)
    var isRunning by mutableStateOf(manager.isRunning)

    // ------------------------------------------------------------ Stage Two
    var token by mutableStateOf("")
    var folders by mutableStateOf<List<RegisteredFolderDto>>(emptyList())
    var libraries by mutableStateOf<List<LibraryDto>>(emptyList())
    var scans by mutableStateOf<List<ScanProgressDto>>(emptyList())
    var itemCounts by mutableStateOf<Map<String, Int>>(emptyMap())
    var artworkSummary by mutableStateOf(ArtworkSummaryDto())
    var artworkJobs by mutableStateOf<List<ArtworkJobDto>>(emptyList())

    // Pending folder selection (review + optional rename before registration)
    var pendingFolderUri by mutableStateOf<String?>(null)
    var pendingFolderName by mutableStateOf("")
    var pendingFolderError by mutableStateOf("")
    val hasPendingFolder: Boolean get() = !pendingFolderUri.isNullOrBlank()

    // Existing folder rename
    var renamingFolderId by mutableStateOf<String?>(null)
    var renamingFolderName by mutableStateOf("")
    var renameFolderError by mutableStateOf("")

    // Library editor (create or edit)
    var editingLibraryId by mutableStateOf<String?>(null)
    var editorName by mutableStateOf("Movies")
    var editorType by mutableStateOf("movies")
    var editorFolderIds by mutableStateOf<Set<String>>(emptySet())
    var editorMetadataEnabled by mutableStateOf(true)
    var editorScanEnabled by mutableStateOf(true)
    var editorArtworkEnabled by mutableStateOf(true)
    var editorArtworkStorage by mutableStateOf("server")

    val isEditingLibrary: Boolean get() = editingLibraryId != null
    val editorFolderCount: Int get() = editorFolderIds.size
    val canSaveLibrary: Boolean
        get() = !busy && editorName.trim().isNotEmpty() && editorFolderIds.isNotEmpty()

    val localAddress: String get() = manager.baseUrl
    val lanAddresses: String get() = manager.info.lanAddresses.joinToString(" · ")
    val dataDirectory: String get() = manager.serverDir.absolutePath
    val hasActiveWork: Boolean
        get() = scans.any { !it.completed } || artworkJobs.any { !it.completed }

    private fun resetSteps() {
        progressSteps = listOf(
            SetupProgressStep("Validate administrator credentials and port"),
            SetupProgressStep("Prepare server data directory"),
            SetupProgressStep("Initialize SQLite database and required tables"),
            SetupProgressStep("Create administrator account and server configuration"),
            SetupProgressStep("Start independent server engine"),
            SetupProgressStep("Verify server startup"),
            SetupProgressStep("Register server connection and activate it in the app")
        )
    }

    private fun stepActive(index: Int, detail: String = "") =
        updateStep(index, SetupStepState.ACTIVE, detail)

    private fun stepDone(index: Int, detail: String = "") =
        updateStep(index, SetupStepState.DONE, detail)

    private fun stepFailed(index: Int, detail: String) =
        updateStep(index, SetupStepState.FAILED, detail)

    private fun updateStep(index: Int, state: SetupStepState, detail: String = "") {
        progressSteps = progressSteps.mapIndexed { i, step ->
            if (i == index) step.copy(state = state, detail = detail) else step
        }
    }

    /**
     * Stage One: create and initialize a brand-new standalone server, verify it
     * is listening, then register/sign in to it as the active application server.
     * [connectClient] returns null on success or a user-facing error message.
     */
    suspend fun initialize(
        context: Context,
        connectClient: suspend (baseUrl: String, username: String, password: String) -> String? =
            { _, _, _ -> null }
    ): Boolean = withContext(Dispatchers.IO) {
        if (busy) return@withContext false
        error = ""
        status = ""
        busy = true
        resetSteps()
        var step = 0
        try {
            // 1. Validate credentials & port before touching the server storage.
            step = 0
            stepActive(step, "Checking username, password and port…")
            val name = serverName.trim().ifBlank { "My Media Server" }
            if (name.length > 100) throw IllegalArgumentException("Server name must be at most 100 characters.")
            val user = username.trim()
            if (user.length !in 3..64 || !Regex("^[A-Za-z0-9._-]+$").matches(user))
                throw IllegalArgumentException("Username must be 3–64 characters using letters, digits, '.', '_' or '-'.")
            if (password.length !in 8..256) throw IllegalArgumentException("Password must be at least 8 characters.")
            if (password != confirmPassword) throw IllegalArgumentException("Passwords do not match.")
            val port = portText.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw IllegalArgumentException("Enter a valid port (1–65535).")
            manager.config.localNetworkOnly = localNetworkOnly
            stepDone(step, "Ready · port $port")

            // 2. Create/verify the server data directory.
            step = 1
            stepActive(step, manager.serverDir.absolutePath)
            val dataDir = manager.prepareStorage()
            stepDone(step, dataDir)

            // 3. Ensure database and all required tables exist before any query.
            step = 2
            stepActive(step, "Checking schema v${com.mediaremote.app.server.ServerDatabase.SCHEMA_VERSION}…")
            manager.database.verifySchema()
            stepDone(step, "Schema v${com.mediaremote.app.server.ServerDatabase.SCHEMA_VERSION} ready")

            // 4. Create admin account + server config through the shared API.
            step = 3
            stepActive(step, "Hashing password and writing server configuration…")
            val auth = manager.createServer(name, user, password, port)
            token = auth.token
            stepDone(step, "Administrator '${auth.user.username}' created")

            // 5. Start the independent foreground server service.
            step = 4
            stepActive(step, "Starting background server engine…")
            ServerForegroundService.start(context)
            delay(250)
            manager.start()
            if (!manager.isRunning) throw IllegalStateException("Server engine did not start.")
            stepDone(step, manager.baseUrl)

            // 6. Verify over HTTP that the running server is initialized & authorized.
            step = 5
            stepActive(step, "Verifying API and administrator session…")
            val me = manager.getTyped<UserDto>("/api/v1/auth/me", token)
            if (me.username.isBlank()) throw IllegalStateException("Server did not return the administrator identity.")
            refresh()
            stepDone(step, "Verified as ${me.username}")

            // 7. Register the new server in the app's saved-server list, set it
            // active and sign in through the existing Emby-compatible client.
            step = 6
            stepActive(step, "Signing in and activating the new server in the app…")
            val connectError = connectClient(manager.baseUrl, user, password)
            if (!connectError.isNullOrBlank()) {
                throw IllegalStateException("Server is running, but app sign-in failed: $connectError")
            }
            stepDone(step, "Active server: ${manager.baseUrl}")

            initialized = true
            isRunning = manager.isRunning
            password = ""
            confirmPassword = ""
            status = "Server '${auth.server.serverName}' is running at ${manager.baseUrl}"
            true
        } catch (ex: Exception) {
            val detail = ex.message ?: "Server initialization failed."
            if (progressSteps.indices.contains(step)) stepFailed(step, detail)
            error = detail
            status = ""
            initialized = manager.config.initialized && manager.database.countUsers() > 0
            isRunning = manager.isRunning
            false
        } finally {
            busy = false
        }
    }

    /** Reconnect to an existing server after an app restart. */
    suspend fun ensureConnected(context: Context) = withContext(Dispatchers.IO) {
        try {
            if (manager.config.initialized) {
                ServerForegroundService.start(context)
                if (!manager.isRunning) manager.start()
                if (manager.isRunning) {
                    refresh()
                }
            }
            initialized = manager.config.initialized
            isRunning = manager.isRunning
        } catch (ex: Exception) {
            error = ex.message ?: "Could not reconnect to the existing server."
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
            try {
                artworkSummary = manager.getTyped<ArtworkSummaryDto>("/api/v1/artwork/summary", token)
                artworkJobs = manager.getTyped<ArtworkJobListDto>("/api/v1/artwork/jobs", token).jobs
            } catch (_: Exception) {
                // Keep previous artwork status if the optional endpoint is unavailable.
            }
            // Drop stale editor selections if a folder no longer exists.
            val validIds = f.folders.map { it.id }.toSet()
            editorFolderIds = editorFolderIds.intersect(validIds)
            isRunning = manager.isRunning
            initialized = manager.config.initialized
        } catch (ex: Exception) {
            error = ex.message ?: "Could not refresh server status."
        }
    }

    // --------------------------------------------------------- folder actions

    /** Step 1 after SAF picker: persist permission and resolve a display name. */
    suspend fun prepareFolderSelection(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        error = ""
        pendingFolderError = ""
        try {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            if (!SafFolderStore.hasPermission(context, uri)) {
                throw SecurityException("Persistent access to the selected folder was not granted.")
            }
            val resolved = SafFolderStore.displayName(context, uri).trim()
            val fallback = Uri.decode(uri.lastPathSegment ?: "").substringAfter(':')
                .trim('/').trim().ifBlank { "Media folder" }
            pendingFolderUri = uri.toString()
            pendingFolderName = resolved.ifBlank { fallback }
            true
        } catch (ex: Exception) {
            pendingFolderUri = null
            pendingFolderName = ""
            error = "Could not access the selected folder: ${ex.message ?: "permission was not granted."}"
            false
        }
    }

    fun updatePendingFolderName(value: String) {
        pendingFolderName = value.take(100)
        pendingFolderError = ""
    }

    fun cancelPendingFolder() {
        pendingFolderUri = null
        pendingFolderName = ""
        pendingFolderError = ""
    }

    /** Step 2: register the reviewed folder with its display name. */
    suspend fun confirmRegisterPendingFolder() = withContext(Dispatchers.IO) {
        val uri = pendingFolderUri ?: return@withContext
        val name = pendingFolderName.trim()
        if (name.isEmpty()) {
            pendingFolderError = "Enter a folder display name."
            return@withContext
        }
        error = ""
        pendingFolderError = ""
        busy = true
        try {
            val created = manager.postTyped<RegisteredFolderDto>(
                "/api/v1/folders", FolderRequest(name, uri, "saf"), token
            )
            editorFolderIds = editorFolderIds + created.id
            pendingFolderUri = null
            pendingFolderName = ""
            status = "Registered folder '${created.name}'."
            refresh()
        } catch (ex: Exception) {
            pendingFolderError = ex.message ?: "Could not register that folder."
            error = pendingFolderError
        } finally {
            busy = false
        }
    }

    fun beginRenameFolder(folder: RegisteredFolderDto) {
        renamingFolderId = folder.id
        renamingFolderName = folder.name
        renameFolderError = ""
    }

    fun updateRenameFolderName(value: String) {
        renamingFolderName = value.take(100)
        renameFolderError = ""
    }

    fun cancelRenameFolder() {
        renamingFolderId = null
        renamingFolderName = ""
        renameFolderError = ""
    }

    suspend fun confirmRenameFolder() = withContext(Dispatchers.IO) {
        val id = renamingFolderId ?: return@withContext
        val name = renamingFolderName.trim()
        if (name.isEmpty()) {
            renameFolderError = "Enter a folder display name."
            return@withContext
        }
        busy = true
        try {
            val updated = manager.request(
                "PUT", "/api/v1/folders/$id",
                FolderRequest(name = name, reference = "", kind = ""),
                token, RegisteredFolderDto::class.java
            )
            cancelRenameFolder()
            status = "Folder renamed to '${updated.name}'."
            refresh()
        } catch (ex: Exception) {
            renameFolderError = ex.message ?: "Could not rename folder."
        } finally {
            busy = false
        }
    }

    suspend fun removeFolder(id: String) = withContext(Dispatchers.IO) {
        error = ""
        try {
            manager.request("DELETE", "/api/v1/folders/$id", null, token, Any::class.java)
            editorFolderIds = editorFolderIds - id
            status = "Folder removed."
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not remove folder."
        }
    }

    // -------------------------------------------------------- library actions

    fun beginCreateLibrary() {
        editingLibraryId = null
        editorName = "Movies"
        editorType = "movies"
        editorFolderIds = emptySet()
        editorMetadataEnabled = true
        editorScanEnabled = true
        editorArtworkEnabled = true
        editorArtworkStorage = "server"
        error = ""
    }

    fun beginEditLibrary(library: LibraryDto) {
        editingLibraryId = library.id
        editorName = library.name
        editorType = library.type
        editorFolderIds = library.folderIds.toSet()
        editorMetadataEnabled = library.metadataEnabled
        editorScanEnabled = library.scanEnabled
        editorArtworkEnabled = library.artworkEnabled
        editorArtworkStorage = library.artworkStorage
        error = ""
    }

    fun toggleEditorFolder(id: String) {
        editorFolderIds = if (id in editorFolderIds) editorFolderIds - id else editorFolderIds + id
    }

    suspend fun saveLibrary() = withContext(Dispatchers.IO) {
        error = ""
        val name = editorName.trim()
        if (name.isEmpty()) { error = "Enter a library name."; return@withContext }
        if (editorFolderIds.isEmpty()) { error = "Select at least one folder for this library."; return@withContext }
        busy = true
        try {
            val request = LibraryRequest(
                name = name, type = editorType, folderIds = editorFolderIds.toList(),
                metadataEnabled = editorMetadataEnabled, scanEnabled = editorScanEnabled,
                artworkEnabled = editorArtworkEnabled, artworkStorage = editorArtworkStorage
            )
            val editing = editingLibraryId
            if (editing == null) {
                manager.postTyped<LibraryDto>("/api/v1/libraries", request, token)
                status = "Library '$name' created."
            } else {
                manager.request("PUT", "/api/v1/libraries/$editing", request, token, LibraryDto::class.java)
                status = "Library '$name' updated."
            }
            beginCreateLibrary()
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not save library."
        } finally {
            busy = false
        }
    }

    suspend fun deleteLibrary(id: String) = withContext(Dispatchers.IO) {
        error = ""
        try {
            manager.request("DELETE", "/api/v1/libraries/$id", null, token, Any::class.java)
            if (editingLibraryId == id) beginCreateLibrary()
            status = "Library deleted."
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not delete library."
        }
    }

    // ---------------------------------------------------------- media actions

    suspend fun scanLibrary(id: String) = withContext(Dispatchers.IO) {
        error = ""
        try {
            manager.postTyped<ScanIdDto>("/api/v1/libraries/$id/scan", null, token)
            status = "Media scan started."
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not start scan."
        }
    }

    suspend fun scanAll() = withContext(Dispatchers.IO) {
        error = ""
        try {
            val result = manager.postTyped<ScanIdsDto>("/api/v1/libraries/scan-all", null, token)
            status = if (result.scanIds.isEmpty()) "No libraries are eligible to scan."
            else "Started ${result.scanIds.size} library scan(s)."
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not start scanning all libraries."
        }
    }

    suspend fun generateArtwork(id: String) = withContext(Dispatchers.IO) {
        error = ""
        try {
            manager.postTyped<ArtworkJobIdDto>("/api/v1/libraries/$id/artwork", mapOf<String, String>(), token)
            status = "Server-side artwork generation started."
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not start artwork generation."
        }
    }

    suspend fun setRunning(context: Context, start: Boolean) = withContext(Dispatchers.IO) {
        error = ""
        busy = true
        try {
            if (start) {
                ServerForegroundService.start(context)
                manager.start()
            } else {
                manager.stop()
                ServerForegroundService.stop(context)
            }
            delay(250)
            isRunning = manager.isRunning
            if (isRunning) refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not change server state."
            isRunning = manager.isRunning
        } finally {
            busy = false
        }
    }

    suspend fun restart(context: Context) = withContext(Dispatchers.IO) {
        error = ""
        busy = true
        try {
            manager.stop()
            ServerForegroundService.stop(context)
            delay(300)
            ServerForegroundService.start(context)
            manager.start()
            isRunning = manager.isRunning
            refresh()
        } catch (ex: Exception) {
            error = ex.message ?: "Could not restart server."
            isRunning = manager.isRunning
        } finally {
            busy = false
        }
    }
}

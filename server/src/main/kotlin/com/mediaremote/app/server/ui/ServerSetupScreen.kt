package com.mediaremote.app.server.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mediaremote.app.server.FolderRequest
import com.mediaremote.app.server.FoldersResponseDto
import com.mediaremote.app.server.LibraryRequest
import com.mediaremote.app.server.MediaItemDto
import com.mediaremote.app.server.RegisteredFolderDto
import com.mediaremote.app.server.ScanProgressDto
import com.mediaremote.app.server.ScanIdDto
import com.mediaremote.app.server.ServerManager
import com.mediaremote.app.server.ArtworkJobIdDto
import com.mediaremote.app.server.getTyped
import com.mediaremote.app.server.postTyped
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

private enum class Step { Account, Initializing, Folders, Library, Scanning, Done }

/**
 * Five-step server creation flow: account → initialize → SAF folders →
 * library → scan. Invokes [onCreated] with connection details so the existing
 * launcher client can save the profile and sign in.
 */
@Composable
fun ServerSetupScreen(
    onCreated: (baseUrl: String, username: String, password: String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember { ServerManager.get(context) }
    val scope = rememberCoroutineScope()
    val existing = manager.config.initialized
    var step by remember { mutableStateOf(Step.Account) }
    var serverName by rememberSaveable { mutableStateOf(if (existing) manager.config.serverName else "My Media Server") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<RegisteredFolderDto>>(emptyList()) }
    var selectedFolders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var libraryName by rememberSaveable { mutableStateOf("Movies") }
    var libraryType by rememberSaveable { mutableStateOf("movies") }
    var scan by remember { mutableStateOf<ScanProgressDto?>(null) }
    var token by remember { mutableStateOf("") }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            error = ""
            try {
                // Persist SAF permission and register the folder reference via the server API.
                val created = manager.postTyped<RegisteredFolderDto>(
                    "/api/v1/folders", FolderRequest("", uri.toString(), "saf"), token
                )
                folders = folders + created
                selectedFolders = selectedFolders + created.id
            } catch (ex: Exception) {
                error = ex.message ?: "Could not register that folder."
            }
        }
    }

    fun refreshFolders(accessToken: String) {
        scope.launch {
            try {
                val data = manager.getTyped<FoldersResponseDto>("/api/v1/folders", accessToken)
                folders = data.folders
                selectedFolders = data.folders.map { it.id }.toSet()
            } catch (ex: Exception) { error = ex.message ?: "Could not load folders." }
        }
    }

    fun submitAccount() {
        error = ""
        val user = username.trim()
        if (user.length !in 3..64) { error = "Username must be 3–64 characters."; return }
        if (existing) {
            if (password.isEmpty()) { error = "Enter the administrator password."; return }
        } else {
            if (serverName.isBlank()) { error = "Enter a server name."; return }
            if (password.length < 8) { error = "Password must be at least 8 characters."; return }
            if (password != confirm) { error = "Passwords do not match."; return }
        }
        step = Step.Initializing
        scope.launch {
            try {
                val auth = if (existing) {
                    manager.start()
                    manager.post("/api/v1/auth/login",
                        com.mediaremote.app.server.LoginRequest(user, password),
                        com.mediaremote.app.server.AuthResponseDto::class.java)
                } else {
                    manager.createServer(serverName.trim(), user, password)
                }
                token = auth.token
                status = "Server '${auth.server.serverName}' is running at ${manager.baseUrl} (ID ${auth.server.serverId})"
                refreshFolders(auth.token)
                step = Step.Folders
            } catch (ex: Exception) {
                error = ex.message ?: "Could not initialize the server."
                step = Step.Account
            }
        }
    }

    fun startScan(libraryId: String) {
        scope.launch {
            try {
                val started = manager.postTyped<ScanIdDto>("/api/v1/libraries/$libraryId/scan", null, token)
                step = Step.Scanning
                while (true) {
                    val progress = manager.getTyped<ScanProgressDto>("/api/v1/scans/${started.scanId}", token)
                    scan = progress
                    if (progress.completed) break
                    delay(600)
                }
                step = Step.Done
            } catch (ex: Exception) {
                error = ex.message ?: "Library scan failed."
                step = Step.Library
            }
        }
    }

    fun createLibrary() {
        error = ""
        val ids = selectedFolders.toList()
        if (libraryName.isBlank() || ids.isEmpty()) {
            error = "Enter a library name and select at least one folder."
            return
        }
        scope.launch {
            try {
                val lib = manager.postTyped<com.mediaremote.app.server.LibraryDto>(
                    "/api/v1/libraries", LibraryRequest(libraryName.trim(), libraryType, ids), token
                )
                startScan(lib.id)
            } catch (ex: Exception) {
                error = ex.message ?: "Could not create the library."
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(EmbyDesign.colors.backgroundElevated, EmbyDesign.colors.background, EmbyDesign.colors.backgroundDeep)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp)
        ) {
            Text("STANDALONE SERVER", color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.labelSmall)
            Text("Create New Server", color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.headlineSmall)
            Text("Host a standalone media server from this device. Folders are registered, never copied.",
                color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(20.dp))

            when (step) {
                Step.Account -> {
                    Text("Step 1 — Server account", style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.textPrimary)
                    OutlinedTextField(serverName, { serverName = it.take(100) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Server name") }, enabled = !existing)
                    OutlinedTextField(username, { username = it.take(64) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Username (3–64 characters)") })
                    OutlinedTextField(password, { password = it.take(256) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Password (at least 8 characters)") },
                        visualTransformation = PasswordVisualTransformation())
                    if (!existing) {
                        OutlinedTextField(confirm, { confirm = it.take(256) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Confirm password") },
                            visualTransformation = PasswordVisualTransformation())
                    }
                    Spacer(Modifier.height(14.dp))
                    EmbyPrimaryButton(
                        text = if (existing) "Sign in and manage server" else "Create and initialize server",
                        onClick = { submitAccount() }, modifier = Modifier.fillMaxWidth()
                    )
                }
                Step.Initializing -> {
                    CircularProgressIndicator(color = EmbyDesign.colors.accent)
                    Spacer(Modifier.height(12.dp))
                    Text("Generating server identity, initializing database, administrator account and API…",
                        color = EmbyDesign.colors.textSecondary)
                }
                Step.Folders -> {
                    Text("Step 3 — Register media folders", style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.textPrimary)
                    Text(status, color = EmbyDesign.colors.accent, style = MaterialTheme.typography.bodySmall)
                    Text(manager.info.lanAddresses.joinToString(" · "),
                        color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    EmbyPrimaryButton(text = "Add folder (SAF)", onClick = { treePicker.launch(null) },
                        modifier = Modifier.fillMaxWidth())
                    folders.forEach { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(EmbyDesign.colors.surface)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = folder.id in selectedFolders, onCheckedChange = { checked ->
                                selectedFolders = if (checked) selectedFolders + folder.id else selectedFolders - folder.id
                            })
                            Column(modifier = Modifier.weight(1f)) {
                                Text(folder.name, color = EmbyDesign.colors.textPrimary)
                                Text(folder.reference, color = EmbyDesign.colors.textMuted,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    try {
                                        manager.request("DELETE", "/api/v1/folders/${folder.id}", null, token, Any::class.java)
                                        folders = folders.filter { it.id != folder.id }
                                        selectedFolders = selectedFolders - folder.id
                                    } catch (ex: Exception) { error = ex.message ?: "Could not remove folder." }
                                }
                            }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove folder",
                                    tint = EmbyDesign.colors.error)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EmbySecondaryButton(text = "Next: create library", onClick = { step = Step.Library },
                            enabled = folders.isNotEmpty(), modifier = Modifier.weight(1f))
                        EmbySecondaryButton(text = "Finish", onClick = {
                            onCreated(manager.baseUrl, username.trim(), password)
                        }, modifier = Modifier.weight(1f))
                    }
                }
                Step.Library -> {
                    Text("Step 4 — Create a library", style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.textPrimary)
                    OutlinedTextField(libraryName, { libraryName = it.take(100) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Library name") })
                    Spacer(Modifier.height(8.dp))
                    listOf("movies", "tvshows", "music", "othervideos").forEach { type ->
                        Row(modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (libraryType == type) EmbyDesign.colors.accentSoft else EmbyDesign.colors.surface)
                            .clickable { libraryType = type }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(type, color = EmbyDesign.colors.textPrimary,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Text("Selected folders: ${selectedFolders.size} of ${folders.size}",
                        color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    EmbyPrimaryButton(text = "Create library and scan", onClick = { createLibrary() },
                        modifier = Modifier.fillMaxWidth())
                }
                Step.Scanning -> {
                    val s = scan
                    Text("Step 5 — Scanning library", style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.textPrimary)
                    Spacer(Modifier.height(10.dp))
                    if (s != null) {
                        LinearProgressIndicator(
                            progress = { if (s.filesDiscovered > 0) s.filesProcessed.toFloat() / s.filesDiscovered else 0f },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = EmbyDesign.colors.accent
                        )
                        Spacer(Modifier.height(12.dp))
                        listOf(
                            "Current library" to s.currentLibrary,
                            "Files discovered" to s.filesDiscovered.toString(),
                            "Files processed" to s.filesProcessed.toString(),
                            "Files remaining" to s.filesRemaining.toString(),
                            "Errors" to s.errors.toString(),
                            "Status" to s.status
                        ).forEach { (label, value) ->
                            Text("$label: $value", color = EmbyDesign.colors.textSecondary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (s.errorDetails.isNotEmpty()) {
                            Text("Errors: ${s.errorDetails.joinToString("; ")}",
                                color = EmbyDesign.colors.error, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        CircularProgressIndicator(color = EmbyDesign.colors.accent)
                    }
                }
                Step.Done -> {
                    Text("Your server is ready", style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.accent)
                    Text(scan?.status ?: "Ready", color = EmbyDesign.colors.textSecondary)
                    Text("The server keeps its identity, database, folders, libraries and artwork after restarting the app or device.",
                        color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(14.dp))
                    EmbyPrimaryButton(text = "Connect to this server", onClick = {
                        onCreated(manager.baseUrl, username.trim(), password)
                    }, modifier = Modifier.fillMaxWidth())
                }
            }

            if (error.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(error, color = EmbyDesign.colors.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
            EmbySecondaryButton(text = "Back", onClick = onCancel, modifier = Modifier.fillMaxWidth())
        }
    }
}

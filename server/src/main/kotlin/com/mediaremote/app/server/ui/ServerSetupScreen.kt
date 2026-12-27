package com.mediaremote.app.server.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mediaremote.app.server.LibraryDto
import com.mediaremote.app.server.RegisteredFolderDto
import com.mediaremote.app.server.ScanProgressDto
import com.mediaremote.app.server.ServerManager
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private object ServerRoutes {
    const val CREATE = "standalone-server/create"
    const val DASHBOARD = "standalone-server/dashboard"
}

/**
 * Integrated in-app server setup and management flow.
 *
 * Stage One creates and starts the server only. Stage Two is the complete
 * server dashboard (folders, libraries, settings, scanning, artwork). The
 * engine runs in [com.mediaremote.app.server.ServerForegroundService] and is
 * never tied to these composables.
 */
@Composable
fun ServerSetupFlow(
    onClose: () -> Unit,
    onConnectLocalClient: (suspend (baseUrl: String, username: String, password: String) -> String?)? = null
) {
    val context = LocalContext.current
    val manager = remember { ServerManager.get(context) }
    val state = remember { ServerFlowState(manager) }
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val startRoute = remember { if (state.initialized) ServerRoutes.DASHBOARD else ServerRoutes.CREATE }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .statusBarsPadding()
    ) {
        ServerTopBar(
            title = when (navController.currentBackStackEntry?.destination?.route) {
                ServerRoutes.DASHBOARD -> "Server Dashboard"
                else -> "Create New Server"
            },
            onBack = { if (!navController.popBackStack()) onClose() }
        )
        NavHost(navController = navController, startDestination = startRoute) {
            composable(ServerRoutes.CREATE) {
                ServerCreationPage(
                    state = state,
                    onOpenDashboard = {
                        navController.navigate(ServerRoutes.DASHBOARD) {
                            popUpTo(ServerRoutes.CREATE) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onInitialize = {
                        scope.launch {
                            val ok = state.initialize(context) { baseUrl, username, password ->
                                onConnectLocalClient?.invoke(baseUrl, username, password)
                            }
                            if (ok && onConnectLocalClient == null) {
                                // Standalone usage without an app login callback:
                                // keep management accessible through the dashboard.
                                navController.navigate(ServerRoutes.DASHBOARD) {
                                    popUpTo(ServerRoutes.CREATE) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        }
                    }
                )
            }
            composable(ServerRoutes.DASHBOARD) {
                LaunchedEffect(Unit) { state.ensureConnected(context) }
                DashboardPolling(state)
                ServerDashboardContent(
                    state = state,
                    onAddFolder = { uri -> scope.launch { state.prepareFolderSelection(context, uri) } }
                )
            }
        }
    }
}

/** Standalone dashboard composable reusable from the main authenticated NavHost. */
@Composable
fun ServerDashboardRoute(onClose: () -> Unit) {
    val context = LocalContext.current
    val state = remember { ServerFlowState(ServerManager.get(context)) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state.ensureConnected(context) }
    DashboardPolling(state)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .statusBarsPadding()
    ) {
        ServerTopBar(title = "Server Dashboard", onBack = onClose)
        ServerDashboardContent(
            state = state,
            onAddFolder = { uri -> scope.launch { state.prepareFolderSelection(context, uri) } }
        )
    }
}

@Composable
private fun DashboardPolling(state: ServerFlowState) {
    LaunchedEffect(Unit) {
        while (true) {
            delay(1800)
            if (state.initialized && state.isRunning && !state.busy) {
                state.refresh()
            }
        }
    }
}

@Composable
private fun ServerTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EmbySecondaryButton(text = "← Back", onClick = onBack, compact = true)
        Spacer(Modifier.weight(1f))
        Text(title, style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
        Spacer(Modifier.weight(1f))
    }
}

// ============================================================================
// STAGE ONE — CREATE SERVER (no library or media-folder options)
// ============================================================================

@Composable
private fun ServerCreationPage(
    state: ServerFlowState,
    onOpenDashboard: () -> Unit,
    onInitialize: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 16.dp)
    ) {
        Text("STAGE 1 — CREATE SERVER", color = EmbyDesign.colors.accent,
            style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Text("Initialize your media server", style = MaterialTheme.typography.headlineSmall,
            color = EmbyDesign.colors.textPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            "Only the information required to create and start the server is collected here. After verification " +
                "the new server is registered as your active server and the app opens Home. Media folders, libraries, " +
                "scanning and artwork are managed later from Settings → Media Server.",
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textSecondary
        )
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = state.username,
            onValueChange = { state.username = it.take(64) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Administrator username (3–64 characters)") },
            enabled = !state.busy,
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.password,
            onValueChange = { state.password = it.take(256) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Administrator password (8+ characters)") },
            enabled = !state.busy,
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.confirmPassword,
            onValueChange = { state.confirmPassword = it.take(256) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Confirm password") },
            enabled = !state.busy,
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.portText,
            onValueChange = { value ->
                state.portText = value.filter { it.isDigit() }.take(5)
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Server port (1–65535)") },
            enabled = !state.busy,
            singleLine = true
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Checkbox(
                checked = state.localNetworkOnly,
                onCheckedChange = { state.localNetworkOnly = it },
                enabled = !state.busy
            )
            Column {
                Text("Local network only", color = EmbyDesign.colors.textPrimary,
                    style = MaterialTheme.typography.bodyMedium)
                Text("Recommended: reject clients outside private/LAN addresses.",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionCard {
            Text("SERVER DATA DIRECTORY", color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(4.dp))
            Text(state.dataDirectory, color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall)
            Text(
                "The database, server configuration and generated artwork are stored here. " +
                    "Media files stay in their original folders and are never copied.",
                color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(Modifier.height(16.dp))

        EmbyPrimaryButton(
            text = if (state.busy) "Initializing server…" else "Initialize Server",
            onClick = onInitialize,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.busy &&
                state.username.trim().length >= 3 &&
                state.password.length >= 8 &&
                state.password == state.confirmPassword &&
                state.portText.toIntOrNull() in 1..65535,
            loading = state.busy
        )

        if (state.progressSteps.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionCard {
                Text("INITIALIZATION PROGRESS", color = EmbyDesign.colors.accent,
                    style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                state.progressSteps.forEachIndexed { index, step ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        val (symbol, color) = when (step.state) {
                            SetupStepState.DONE -> "✓" to EmbyDesign.colors.accent
                            SetupStepState.ACTIVE -> "●" to EmbyDesign.colors.info
                            SetupStepState.FAILED -> "✕" to EmbyDesign.colors.error
                            SetupStepState.PENDING -> "○" to EmbyDesign.colors.textMuted
                        }
                        Text("$symbol  ${index + 1}.", color = color,
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.padding(horizontal = 3.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(step.title, color = EmbyDesign.colors.textPrimary,
                                style = MaterialTheme.typography.bodySmall)
                            if (step.detail.isNotBlank()) {
                                Text(step.detail, color = if (step.state == SetupStepState.FAILED)
                                    EmbyDesign.colors.error else EmbyDesign.colors.textMuted,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        if (state.error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            SectionCard(borderColor = EmbyDesign.colors.error) {
                Text("Server initialization failed", color = EmbyDesign.colors.error,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(state.error, color = EmbyDesign.colors.error,
                    style = MaterialTheme.typography.bodySmall)
                if (state.initialized) {
                    Spacer(Modifier.height(8.dp))
                    EmbySecondaryButton(
                        text = "Server exists · open dashboard",
                        onClick = onOpenDashboard,
                        compact = true
                    )
                }
            }
        }
        if (state.status.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(state.status, color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ============================================================================
// STAGE TWO — INTEGRATED SERVER DASHBOARD
// ============================================================================

@Composable
private fun ServerDashboardContent(
    state: ServerFlowState,
    onAddFolder: (android.net.Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onAddFolder(uri)
    }

    if (state.renamingFolderId != null) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) state.cancelRenameFolder() },
            title = { Text("Rename folder") },
            text = {
                Column {
                    OutlinedTextField(
                        value = state.renamingFolderName,
                        onValueChange = { state.updateRenameFolderName(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Folder display name") },
                        enabled = !state.busy,
                        singleLine = true
                    )
                    if (state.renameFolderError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(state.renameFolderError, color = EmbyDesign.colors.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && state.renamingFolderName.trim().isNotEmpty(),
                    onClick = { scope.launch { state.confirmRenameFolder() } }
                ) { Text("Save name") }
            },
            dismissButton = {
                TextButton(enabled = !state.busy, onClick = { state.cancelRenameFolder() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (state.pendingFolderUri != null) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) state.cancelPendingFolder() },
            title = { Text("Register media folder") },
            text = {
                Column {
                    Text("Selected folder", color = EmbyDesign.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text(state.pendingFolderUri.orEmpty(), color = EmbyDesign.colors.textPrimary,
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = state.pendingFolderName,
                        onValueChange = { state.updatePendingFolderName(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Folder display name") },
                        enabled = !state.busy,
                        singleLine = true
                    )
                    if (state.pendingFolderError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(state.pendingFolderError, color = EmbyDesign.colors.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && state.pendingFolderName.trim().isNotEmpty(),
                    onClick = { scope.launch { state.confirmRegisterPendingFolder() } }
                ) { Text("Register folder") }
            },
            dismissButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = { state.cancelPendingFolder() }
                ) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        // ------------------------------------------------------ connection
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("STAGE 2 — SERVER DASHBOARD", color = EmbyDesign.colors.accent,
                        style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (state.isRunning) "Server running" else "Server stopped",
                        style = MaterialTheme.typography.titleLarge,
                        color = if (state.isRunning) EmbyDesign.colors.accent else EmbyDesign.colors.textMuted
                    )
                }
                Text("v${ServerManager.get(context).config.version}",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(6.dp))
            Text(state.localAddress, color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.titleMedium)
            if (state.lanAddresses.isNotBlank()) {
                Text(state.lanAddresses, color = EmbyDesign.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmbySecondaryButton(
                    text = "Copy address",
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Server address", state.localAddress))
                    },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
                EmbyPrimaryButton(
                    text = if (state.isRunning) "Stop" else "Start",
                    onClick = { scope.launch { state.setRunning(context, !state.isRunning) } },
                    compact = true,
                    modifier = Modifier.weight(1f),
                    enabled = !state.busy
                )
                EmbySecondaryButton(
                    text = "Restart",
                    onClick = { scope.launch { state.restart(context) } },
                    compact = true,
                    modifier = Modifier.weight(1f),
                    enabled = !state.busy
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Refresh, contentDescription = null,
                    tint = EmbyDesign.colors.accent)
                Spacer(Modifier.padding(horizontal = 3.dp))
                EmbySecondaryButton(
                    text = "Refresh status",
                    onClick = { scope.launch { state.refresh() } },
                    compact = true
                )
            }
            Text("Storage: ${state.dataDirectory}", color = EmbyDesign.colors.textMuted,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Text("Server ID: ${ServerManager.get(context).info.serverId}",
                color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))

        if (!state.isRunning) {
            SectionCard {
                Text("Server is stopped", color = EmbyDesign.colors.warning,
                    style = MaterialTheme.typography.titleSmall)
                Text("Start the server engine to manage folders, libraries and scans.",
                    color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
        }

        // ------------------------------------------------------- folders
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("MEDIA FOLDERS", color = EmbyDesign.colors.accent,
                        style = MaterialTheme.typography.labelSmall)
                    Text("Storage Access Framework folders · permissions persist across restarts",
                        color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
                }
                EmbySecondaryButton(
                    text = "Add folder(s)",
                    onClick = { treePicker.launch(null) },
                    compact = true,
                    enabled = state.isRunning && !state.busy
                )
            }
            Spacer(Modifier.height(8.dp))
            if (state.folders.isEmpty()) {
                Text("No folders registered yet. Add one or more folders from device storage.",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
            state.folders.forEach { folder ->
                FolderRow(
                    folder = folder,
                    onRename = { state.beginRenameFolder(folder) },
                    onRemove = { scope.launch { state.removeFolder(folder.id) } }
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // ------------------------------------------------------ libraries
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LIBRARIES", color = EmbyDesign.colors.accent,
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                EmbySecondaryButton(
                    text = "Scan all",
                    onClick = { scope.launch { state.scanAll() } },
                    compact = true,
                    enabled = state.isRunning && !state.busy && state.libraries.isNotEmpty()
                )
                Spacer(Modifier.padding(horizontal = 3.dp))
                EmbySecondaryButton(
                    text = "New library",
                    onClick = { state.beginCreateLibrary() },
                    compact = true,
                    enabled = state.folders.isNotEmpty() && !state.busy
                )
            }
            Spacer(Modifier.height(10.dp))

            // Create / edit library editor
            if (state.folders.isNotEmpty()) {
                Text(
                    if (state.isEditingLibrary) "Edit library" else "Create library",
                    color = EmbyDesign.colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.editorName,
                    onValueChange = { state.editorName = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Library name") },
                    enabled = !state.busy,
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Text("Library type", color = EmbyDesign.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("movies" to "Movies", "tvshows" to "TV Shows", "music" to "Music",
                        "othervideos" to "Other").forEach { (value, label) ->
                        SelectableChip(
                            label = label,
                            selected = state.editorType == value,
                            onClick = { state.editorType = value },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Folder locations (${state.editorFolderCount} selected)",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
                state.folders.forEach { folder ->
                    val checked = folder.id in state.editorFolderIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !state.busy) { state.toggleEditorFolder(folder.id) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { state.toggleEditorFolder(folder.id) },
                            enabled = !state.busy
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folder.name, color = EmbyDesign.colors.textPrimary,
                                style = MaterialTheme.typography.bodySmall)
                            Text(
                                if (folder.available) folder.reference else "${folder.reference} · unavailable",
                                color = if (folder.available) EmbyDesign.colors.textMuted
                                else EmbyDesign.colors.warning,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                ToggleRow("Metadata extraction", "Extract duration, resolution, codecs and tags during scan.",
                    state.editorMetadataEnabled) { state.editorMetadataEnabled = it }
                ToggleRow("Media scanning", "Allow this library to be scanned individually or via Scan all.",
                    state.editorScanEnabled) { state.editorScanEnabled = it }
                ToggleRow("Artwork generation", "Allow the host server to generate artwork for this library.",
                    state.editorArtworkEnabled) { state.editorArtworkEnabled = it }
                Text("Artwork storage", color = EmbyDesign.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectableChip(
                        label = "Server storage",
                        selected = state.editorArtworkStorage == "server",
                        onClick = { state.editorArtworkStorage = "server" },
                        modifier = Modifier.weight(1f)
                    )
                    SelectableChip(
                        label = "Disabled",
                        selected = state.editorArtworkStorage == "none",
                        onClick = { state.editorArtworkStorage = "none" },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmbyPrimaryButton(
                        text = if (state.isEditingLibrary) "Save changes" else "Create library",
                        onClick = { scope.launch { state.saveLibrary() } },
                        enabled = state.canSaveLibrary,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.isEditingLibrary) {
                        EmbySecondaryButton(
                            text = "Cancel",
                            onClick = { state.beginCreateLibrary() },
                            modifier = Modifier.weight(1f),
                            enabled = !state.busy
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            if (state.libraries.isEmpty()) {
                Text("No libraries yet. Register folders, then create a library above.",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
            state.libraries.forEach { lib ->
                LibraryCard(
                    state = state,
                    library = lib,
                    onEdit = { state.beginEditLibrary(lib) },
                    onScan = { scope.launch { state.scanLibrary(lib.id) } },
                    onArtwork = { scope.launch { state.generateArtwork(lib.id) } },
                    onDelete = { scope.launch { state.deleteLibrary(lib.id) } }
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // -------------------------------------------------------- artwork
        SectionCard {
            Text("SERVER ARTWORK", color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "Generated artwork: ${state.artworkSummary.total} image(s) " +
                    "(landscape ${state.artworkSummary.landscape} · portrait ${state.artworkSummary.portrait})",
                color = EmbyDesign.colors.textPrimary, style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Artwork is generated and stored by the hosting server and reused by all clients; " +
                    "this app never generates duplicate local copies.",
                color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall
            )
            if (state.artworkJobs.isEmpty()) {
                Text("No artwork jobs yet.", color = EmbyDesign.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            state.artworkJobs.take(6).forEach { job ->
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    val target = state.libraries.firstOrNull { it.id == job.targetId }?.name ?: job.targetId
                    Text(
                        "${job.status.replace('_', ' ')} · ${job.scope} '$target' · " +
                            "${job.processed}/${job.total} processed · ${job.succeeded} ok · ${job.failed} failed",
                        color = EmbyDesign.colors.textPrimary, style = MaterialTheme.typography.bodySmall
                    )
                    if (!job.completed && job.total > 0) {
                        LinearProgressIndicator(
                            progress = { job.processed.toFloat() / job.total.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            color = EmbyDesign.colors.accent
                        )
                    }
                    job.errors.take(2).forEach { errorText ->
                        Text(errorText, color = EmbyDesign.colors.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // --------------------------------------------------- recent scans
        SectionCard {
            Text("RECENT SCAN ACTIVITY", color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.labelSmall)
            if (state.scans.isEmpty()) {
                Text("No scans yet. Create a library and start a scan.",
                    color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp))
            }
            state.scans.take(6).forEach { scan ->
                val libName = state.libraries.firstOrNull { it.id == scan.libraryId }?.name ?: "Library"
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        "$libName · ${scan.status.replace('_', ' ')} · discovered ${scan.filesDiscovered}, " +
                            "processed ${scan.filesProcessed}, new ${scan.newItems}, errors ${scan.errors}",
                        color = EmbyDesign.colors.textPrimary, style = MaterialTheme.typography.bodySmall
                    )
                    if (scan.metadataTotal > 0 || scan.metadataProcessed > 0) {
                        Text(
                            "Metadata extraction: ${scan.metadataProcessed}/${scan.metadataTotal}",
                            color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (!scan.completed && scan.filesDiscovered > 0) {
                        LinearProgressIndicator(
                            progress = { scan.filesProcessed.toFloat() / scan.filesDiscovered.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            color = EmbyDesign.colors.accent
                        )
                    }
                    scan.errorDetails.take(3).forEach { errorText ->
                        Text(errorText, color = EmbyDesign.colors.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (state.status.isNotBlank()) {
            Text(state.status, color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
        }
        if (state.error.isNotBlank()) {
            SectionCard(borderColor = EmbyDesign.colors.error, modifier = Modifier.padding(top = 10.dp)) {
                Text(state.error, color = EmbyDesign.colors.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun FolderRow(folder: RegisteredFolderDto, onRename: () -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(EmbyDesign.colors.surfaceElevated)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(folder.name, color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(
                if (folder.available) folder.reference else "${folder.reference} · unavailable",
                color = if (folder.available) EmbyDesign.colors.textMuted else EmbyDesign.colors.warning,
                style = MaterialTheme.typography.bodySmall, maxLines = 1
            )
        }
        IconButton(onClick = onRename) {
            Icon(Icons.Rounded.Edit, contentDescription = "Rename folder", tint = EmbyDesign.colors.accent)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Rounded.Delete, contentDescription = "Remove folder", tint = EmbyDesign.colors.error)
        }
    }
}

@Composable
private fun LibraryCard(
    state: ServerFlowState,
    library: LibraryDto,
    onEdit: () -> Unit,
    onScan: () -> Unit,
    onArtwork: () -> Unit,
    onDelete: () -> Unit
) {
    val latestScan = state.scans.firstOrNull { it.libraryId == library.id }
    val folderNames = library.folderIds.mapNotNull { id ->
        state.folders.firstOrNull { it.id == id }?.name
    }.joinToString(", ").ifBlank { "No folders" }
    val artworkEnabled = library.artworkEnabled && library.artworkStorage == "server"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(EmbyDesign.colors.surfaceElevated)
            .border(1.dp, EmbyDesign.colors.borderSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(library.name, color = EmbyDesign.colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(libraryTypeLabel(library.type), color = EmbyDesign.colors.accent,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("${state.itemCounts[library.id] ?: 0} item(s)",
                color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(4.dp))
        Text("Folders: $folderNames", color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall)
        Text(scanSummary(latestScan), color = EmbyDesign.colors.textSecondary,
            style = MaterialTheme.typography.bodySmall)
        Text(settingsSummary(library), color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall)
        if (latestScan != null && !latestScan.completed) {
            LinearProgressIndicator(
                progress = {
                    if (latestScan.filesDiscovered > 0)
                        latestScan.filesProcessed.toFloat() / latestScan.filesDiscovered
                    else 0f
                },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                color = EmbyDesign.colors.accent
            )
        }
        if (latestScan != null && latestScan.errorDetails.isNotEmpty()) {
            latestScan.errorDetails.take(2).forEach { errorText ->
                Text(errorText, color = EmbyDesign.colors.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EmbySecondaryButton(text = "Edit", onClick = onEdit, compact = true,
                modifier = Modifier.weight(1f), enabled = !state.busy)
            EmbySecondaryButton(text = "Scan", onClick = onScan, compact = true,
                modifier = Modifier.weight(1f), enabled = !state.busy && library.scanEnabled && state.isRunning)
            EmbySecondaryButton(text = "Artwork", onClick = onArtwork, compact = true,
                modifier = Modifier.weight(1f), enabled = !state.busy && artworkEnabled && state.isRunning)
            IconButton(onClick = onDelete, enabled = !state.busy) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete library",
                    tint = EmbyDesign.colors.error)
            }
        }
    }
}

private fun scanSummary(scan: ScanProgressDto?): String {
    if (scan == null) return "Scan: not scanned yet"
    val base = if (scan.completed) {
        "Scan: ${scan.status.replace('_', ' ')} · discovered ${scan.filesDiscovered} · " +
            "processed ${scan.filesProcessed} · new ${scan.newItems} · errors ${scan.errors}"
    } else {
        "Scan: ${scan.status} · ${scan.filesProcessed}/${scan.filesDiscovered} files · " +
            "new ${scan.newItems} · errors ${scan.errors}"
    }
    return if (scan.metadataTotal > 0 || scan.metadataProcessed > 0) {
        "$base · metadata ${scan.metadataProcessed}/${scan.metadataTotal}"
    } else base
}

private fun settingsSummary(library: LibraryDto): String {
    val metadata = if (library.metadataEnabled) "Metadata on" else "Metadata off"
    val scanning = if (library.scanEnabled) "Scanning on" else "Scanning off"
    val artwork = if (library.artworkEnabled && library.artworkStorage == "server") "Artwork on (server storage)"
    else "Artwork off"
    return "$metadata · $scanning · $artwork"
}

private fun libraryTypeLabel(type: String): String = when (type) {
    "movies" -> "Movies"
    "tvshows" -> "TV Shows"
    "music" -> "Music"
    else -> "Other Videos"
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Text(
        text = label,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) EmbyDesign.colors.accentSoft else EmbyDesign.colors.surface)
            .border(
                1.dp,
                if (selected) EmbyDesign.colors.accent else EmbyDesign.colors.borderSubtle,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        color = if (selected) EmbyDesign.colors.accent else EmbyDesign.colors.textPrimary,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
    )
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall)
            Text(description, color = EmbyDesign.colors.textMuted,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SectionCard(
    modifier: Modifier = Modifier,
    borderColor: androidx.compose.ui.graphics.Color = EmbyDesign.colors.borderSubtle,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(EmbyDesign.radius.lg))
            .background(EmbyDesign.colors.surface)
            .border(1.dp, borderColor, RoundedCornerShape(EmbyDesign.radius.lg))
            .padding(14.dp)
    ) {
        content()
    }
}

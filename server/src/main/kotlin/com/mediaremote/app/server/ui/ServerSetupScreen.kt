package com.mediaremote.app.server.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mediaremote.app.server.ServerForegroundService
import com.mediaremote.app.server.ServerManager
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlinx.coroutines.launch

private object ServerRoutes {
    const val INTRO = "standalone-server/intro"
    const val CONFIG = "standalone-server/config"
    const val INIT = "standalone-server/init"
    const val DASHBOARD = "standalone-server/dashboard"
}

/**
 * Integrated in-app server setup and management flow. Uses the app's own
 * Navigation Compose back stack, top bar and EmbyDesign tokens — never a
 * separate window, browser or dashboard app. The server engine runs in
 * [ServerForegroundService] independently of these composables.
 */
@Composable
fun ServerSetupFlow(onClose: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { ServerManager.get(context) }
    val state = remember { ServerFlowState(manager) }
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (state.initialized && state.isRunning) state.refresh()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .statusBarsPadding()
    ) {
        NavigationBarHeader(
            title = when (navController.currentBackStackEntry?.destination?.route) {
                ServerRoutes.CONFIG -> "Configure Server"
                ServerRoutes.INIT -> "Initialize Server"
                ServerRoutes.DASHBOARD -> "Media Server"
                else -> "Standalone Media Server"
            },
            onBack = {
                if (!navController.popBackStack()) onClose()
            }
        )
        NavHost(navController = navController, startDestination = ServerRoutes.INTRO) {
            composable(ServerRoutes.INTRO) {
                ServerIntroductionPage(
                    initialized = state.initialized,
                    onGetStarted = {
                        navController.navigate(
                            if (state.initialized) ServerRoutes.DASHBOARD else ServerRoutes.CONFIG
                        )
                    }
                )
            }
            composable(ServerRoutes.CONFIG) {
                ServerConfigurationPage(
                    state = state,
                    onAddFolder = { uri -> scope.launch { state.registerFolder(context, uri) } },
                    onInitialize = {
                        navController.navigate(ServerRoutes.INIT)
                        scope.launch {
                            val ok = state.initialize(context)
                            if (ok) {
                                navController.popBackStack(ServerRoutes.INTRO, true)
                                navController.navigate(ServerRoutes.DASHBOARD)
                            } else {
                                navController.popBackStack()
                            }
                        }
                    }
                )
            }
            composable(ServerRoutes.INIT) {
                ServerInitializationPage(state = state)
            }
            composable(ServerRoutes.DASHBOARD) {
                ServerDashboardContent(
                    state = state,
                    onAddFolder = { uri -> scope.launch { state.registerFolder(context, uri) } }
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
    LaunchedEffect(Unit) { state.refresh() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .statusBarsPadding()
    ) {
        NavigationBarHeader(title = "Media Server", onBack = onClose)
        ServerDashboardContent(
            state = state,
            onAddFolder = { uri -> scope.launch { state.registerFolder(context, uri) } }
        )
    }
}

@Composable
private fun NavigationBarHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EmbySecondaryButton(text = "Back", onClick = onBack, compact = true)
        Spacer(Modifier.weight(1f))
        Text(title, style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.padding(end = 56.dp))
    }
}

@Composable
private fun ServerIntroductionPage(initialized: Boolean, onGetStarted: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp)
    ) {
        Text("STANDALONE MEDIA SERVER", color = EmbyDesign.colors.accent,
            style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            if (initialized) "Manage your media server" else "Host your own media server",
            style = MaterialTheme.typography.headlineSmall,
            color = EmbyDesign.colors.textPrimary
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "The server runs independently in the background as an Android foreground service, " +
                "even while you use other pages or the app is backgrounded. Register existing folders, " +
                "create libraries and access your media from the other device or a browser on your local network. " +
                "Media files are indexed, never copied.",
            style = MaterialTheme.typography.bodyMedium,
            color = EmbyDesign.colors.textSecondary
        )
        Spacer(Modifier.height(20.dp))
        listOf("Runs in the background", "Local network only", "Original folders, never copied").forEach {
            Text("•  $it", color = EmbyDesign.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(26.dp))
        EmbyPrimaryButton(
            text = if (initialized) "Open server dashboard →" else "Create Server / Get Started →",
            onClick = onGetStarted,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ServerConfigurationPage(
    state: ServerFlowState,
    onAddFolder: (android.net.Uri) -> Unit,
    onInitialize: () -> Unit
) {
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onAddFolder(uri)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 16.dp)
    ) {
        Text("SERVER CONFIGURATION", color = EmbyDesign.colors.accent,
            style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Text("Configure your standalone server", style = MaterialTheme.typography.titleLarge,
            color = EmbyDesign.colors.textPrimary)
        Spacer(Modifier.height(14.dp))

        OutlinedTextField(state.serverName, { state.serverName = it.take(100) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Server name") },
            enabled = !state.initialized)
        OutlinedTextField(state.username, { state.username = it.take(64) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Administrator username") })
        OutlinedTextField(state.password, { state.password = it.take(256) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Password (8+ characters)") },
            visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(state.confirmPassword, { state.confirmPassword = it.take(256) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Confirm password") },
            visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(state.portText, { state.portText = it.take(5) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Port (1–65535)") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = state.localNetworkOnly, onCheckedChange = { state.localNetworkOnly = it })
            Text("Local network only", color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall)
        }
        Text("Data directory: ${state.dataDirectory}", color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))

        Text("Media folders (SAF)", style = MaterialTheme.typography.titleSmall,
            color = EmbyDesign.colors.textPrimary)
        EmbySecondaryButton(text = "Add folder(s)", onClick = { treePicker.launch(null) },
            modifier = Modifier.fillMaxWidth())
        state.folders.forEach { folder ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmbyDesign.colors.surface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(folder.name, modifier = Modifier.weight(1f),
                    color = EmbyDesign.colors.textPrimary, maxLines = 1)
                androidx.compose.material3.IconButton(onClick = {
                    state.folderIds = state.folderIds.filter { it != folder.id }
                }) {
                    Text("✓", color = EmbyDesign.colors.accent)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = state.createInitialLibrary, onCheckedChange = { state.createInitialLibrary = it })
            Text("Create an initial library and scan", color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.bodySmall)
        }
        if (state.createInitialLibrary) {
            OutlinedTextField(state.initialLibraryName, { state.initialLibraryName = it.take(100) },
                modifier = Modifier.fillMaxWidth(), label = { Text("Initial library name") })
            listOf("movies", "tvshows", "music", "othervideos").forEach { type ->
                Row(modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.initialLibraryType == type) EmbyDesign.colors.accentSoft else EmbyDesign.colors.surface)
                    .clickable { state.initialLibraryType = type }
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(type, color = EmbyDesign.colors.textPrimary,
                        style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        EmbyPrimaryButton(
            text = if (state.initialized) "Sign in and manage server" else "Initialize server →",
            onClick = onInitialize, modifier = Modifier.fillMaxWidth(),
            enabled = state.username.trim().length >= 3 &&
                (state.initialized || state.password.length >= 8 && state.password == state.confirmPassword) &&
                (state.portText.toIntOrNull() in 1..65535)
        )
        if (state.error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(state.error, color = EmbyDesign.colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ServerInitializationPage(state: ServerFlowState) {
    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        CircularProgressIndicator(color = EmbyDesign.colors.accent)
        Spacer(Modifier.height(16.dp))
        Text("Initializing server engine…", style = MaterialTheme.typography.titleMedium,
            color = EmbyDesign.colors.textPrimary)
        Text(state.status.ifBlank { "Creating identity, database, administrator account and API." },
            style = MaterialTheme.typography.bodySmall, color = EmbyDesign.colors.textSecondary)
        if (state.error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(state.error, color = EmbyDesign.colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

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
    var libraryName by remember { mutableStateOf("Movies") }
    var libraryType by remember { mutableStateOf("movies") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 14.dp)
    ) {
        Text("CONNECTION INFORMATION", color = EmbyDesign.colors.accent,
            style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Text(
            if (state.isRunning) "Running" else "Stopped",
            style = MaterialTheme.typography.headlineSmall,
            color = if (state.isRunning) EmbyDesign.colors.accent else EmbyDesign.colors.textMuted
        )
        Text(state.localAddress, color = EmbyDesign.colors.textPrimary,
            style = MaterialTheme.typography.titleMedium)
        Text(state.lanAddresses, color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmbySecondaryButton(text = "Copy address", onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Server address", state.localAddress))
            }, modifier = Modifier.weight(1f))
            EmbyPrimaryButton(
                text = if (state.isRunning) "Stop" else "Start",
                onClick = { scope.launch { state.setRunning(context, !state.isRunning) } },
                modifier = Modifier.weight(1f), enabled = !state.busy
            )
            EmbySecondaryButton(text = "Restart", onClick = { scope.launch { state.restart(context) } },
                modifier = Modifier.weight(1f), enabled = !state.busy)
        }
        Spacer(Modifier.height(18.dp))

        Text("MEDIA FOLDERS", color = EmbyDesign.colors.accent, style = MaterialTheme.typography.labelSmall)
        EmbySecondaryButton(text = "Add folder (SAF)", onClick = { treePicker.launch(null) },
            modifier = Modifier.fillMaxWidth())
        state.folders.forEach { folder ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmbyDesign.colors.surface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(folder.name, color = EmbyDesign.colors.textPrimary)
                    Text(folder.reference, color = EmbyDesign.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                androidx.compose.material3.IconButton(onClick = { scope.launch { state.removeFolder(folder.id) } }) {
                    androidx.compose.material3.Icon(Icons.Rounded.Delete, contentDescription = "Remove",
                        tint = EmbyDesign.colors.error)
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        Text("LIBRARIES", color = EmbyDesign.colors.accent, style = MaterialTheme.typography.labelSmall)
        OutlinedTextField(libraryName, { libraryName = it.take(100) },
            modifier = Modifier.fillMaxWidth(), label = { Text("Library name") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            listOf("movies", "tvshows", "music", "othervideos").forEach { type ->
                Text(type, modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (libraryType == type) EmbyDesign.colors.accentSoft else EmbyDesign.colors.surface)
                    .clickable { libraryType = type }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                    color = EmbyDesign.colors.textPrimary, style = MaterialTheme.typography.bodySmall)
            }
        }
        EmbyPrimaryButton(text = "Create library", onClick = {
            scope.launch { state.createLibrary(libraryName, libraryType, state.folders.map { it.id }) }
        }, modifier = Modifier.fillMaxWidth(), enabled = state.folders.isNotEmpty())
        state.libraries.forEach { lib ->
            val scan = state.scans.firstOrNull { it.libraryId == lib.id }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmbyDesign.colors.surface)
                    .padding(12.dp)
            ) {
                Text(lib.name, color = EmbyDesign.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                Text("${lib.type} · ${state.itemCounts[lib.id] ?: 0} item(s) · ${scan?.status ?: "Not scanned"}",
                    color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                if (scan != null && !scan.completed) {
                    LinearProgressIndicator(
                        progress = { if (scan.filesDiscovered > 0) scan.filesProcessed.toFloat() / scan.filesDiscovered else 0f },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        color = EmbyDesign.colors.accent
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    EmbySecondaryButton(text = "Scan", onClick = { scope.launch { state.scanLibrary(lib.id) } },
                        compact = true, modifier = Modifier.weight(1f))
                    EmbySecondaryButton(text = "Artwork", onClick = { scope.launch { state.generateArtwork(lib.id) } },
                        compact = true, modifier = Modifier.weight(1f))
                    androidx.compose.material3.IconButton(onClick = { scope.launch { state.deleteLibrary(lib.id) } }) {
                        androidx.compose.material3.Icon(Icons.Rounded.Delete, contentDescription = "Delete",
                            tint = EmbyDesign.colors.error)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(Icons.Rounded.Refresh, contentDescription = null,
                tint = EmbyDesign.colors.accent)
            EmbySecondaryButton(text = "Refresh status", onClick = { scope.launch { state.refresh() } },
                compact = true)
        }
        Text("Storage: ${state.dataDirectory}", color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        Text(ServerManager.get(context).info.serverId, color = EmbyDesign.colors.textMuted,
            style = MaterialTheme.typography.bodySmall)
        if (state.status.isNotBlank()) {
            Text(state.status, color = EmbyDesign.colors.accent,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
        if (state.error.isNotBlank()) {
            Text(state.error, color = EmbyDesign.colors.error,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

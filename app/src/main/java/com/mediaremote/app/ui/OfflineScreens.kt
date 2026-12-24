package com.mediaremote.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.AppContainer
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.EmbyLauncherApp
import com.mediaremote.app.OfflineDirectoryUi
import com.mediaremote.app.OfflineGroupUi
import com.mediaremote.app.OfflineLibraryUiState
import com.mediaremote.app.OfflineLibraryViewModel
import com.mediaremote.app.OfflineLocalItemUi
import com.mediaremote.app.OfflineStorageUiState
import com.mediaremote.app.OfflineStorageViewModel
import com.mediaremote.app.SessionState
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OfflineLibraryScreen(
    viewModel: OfflineLibraryViewModel,
    onPlayLocal: (uri: String, itemId: String, title: String, resumeTicks: Long) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<OfflineLocalItemUi?>(null) }
    val bottomInset = com.mediaremote.app.ui.design.LocalEmbyContentBottomInset.current

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EmbyChip("${state.localFileCount} local files", selected = false)
            EmbyChip("${state.matchedCount} matched", selected = false)
            if (state.unmatchedCount > 0) EmbyChip("${state.unmatchedCount} unmatched", selected = false)
            Spacer(Modifier.weight(1f))
            EmbyGlassPillButton(
                text = if (state.loading) "Scanning…" else "Rescan",
                onClick = { viewModel.refresh() },
                enabled = !state.loading,
                icon = Icons.Rounded.Refresh
            )
        }
        if (state.accessError.isNotBlank()) {
            Text(
                text = state.accessError,
                color = EmbyDesign.colors.warning,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (state.message.isNotBlank()) {
            Text(
                text = state.message,
                color = EmbyDesign.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (!state.loading && state.groups.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = EmbyDesign.colors.textMuted, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(10.dp))
                Text("No local media yet", style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Add a media folder in Settings → Offline Storage, or connect a local Emby server, to browse and play media stored on this device without a network connection.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = EmbyDesign.colors.textSecondary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomInset + 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.groups, key = { it.key.ifBlank { it.name } }) { group ->
                    OfflineGroupSection(group = group, onPlay = { item ->
                        if (item.localUri.isNotBlank()) {
                            onPlayLocal(item.localUri, item.itemId, item.name, item.resumeTicks)
                        } else {
                            Toast.makeText(context, "This item is not stored on this device.", Toast.LENGTH_SHORT).show()
                        }
                    }, onDetails = { selected = it })
                }
            }
        }
    }

    selected?.let { item ->
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = EmbyDesign.colors.surfaceElevated,
            title = { Text(item.name, color = EmbyDesign.colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val match = when {
                        !item.matched -> "Unmatched local file — cached Emby metadata unavailable"
                        item.verified -> "Verified Emby match (${item.matchMethod.ifBlank { "verified" }})"
                        else -> "Unverified Emby match (${item.matchMethod.ifBlank { "metadata fallback" }})"
                    }
                    Text(match, color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    if (item.seriesName.isNotBlank()) {
                        Text("${item.seriesName} ${if (item.episode > 0) "S${item.season}E${item.episode}" else ""}", color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    if (item.overview.isNotBlank()) {
                        Text(item.overview, color = EmbyDesign.colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 5, overflow = TextOverflow.Ellipsis)
                    }
                    if (item.relativePath.isNotBlank()) {
                        Text("Folder: ${item.relativePath}", color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (item.resumeTicks > 0) {
                        Text("Local resume position saved (${item.resumeTicks / 10_000_000}s)", color = EmbyDesign.colors.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    onPlayLocal(item.localUri, item.itemId, item.name, item.resumeTicks)
                }) { Text("Play local file", color = EmbyDesign.colors.accentBright) }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun OfflineGroupSection(
    group: OfflineGroupUi,
    onPlay: (OfflineLocalItemUi) -> Unit,
    onDetails: (OfflineLocalItemUi) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(group.name, style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary, modifier = Modifier.weight(1f))
            Text("${group.items.size} items", style = MaterialTheme.typography.bodySmall, color = EmbyDesign.colors.textMuted)
        }
        group.items.forEach { item ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onPlay(item) },
                color = EmbyDesign.colors.surface,
                shape = RoundedCornerShape(EmbyDesign.radius.md),
                border = BorderStroke(1.dp, EmbyDesign.colors.borderSubtle)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall, color = EmbyDesign.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val meta = buildList {
                                if (item.seriesName.isNotBlank()) add(item.seriesName)
                                if (item.episode > 0) add("S${item.season}E${item.episode}")
                                if (item.productionYear > 0) add(item.productionYear.toString())
                                if (item.relativePath.isNotBlank()) add(item.relativePath)
                            }.joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(meta, style = MaterialTheme.typography.bodySmall, color = EmbyDesign.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        EmbyChip(
                            label = when {
                                !item.matched -> "Local · unmatched"
                                item.verified -> "Verified match"
                                else -> "Unverified match"
                            },
                            selected = item.matched && item.verified,
                            onClick = { onDetails(item) }
                        )
                    }
                    if (item.resumeTicks > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text("Resume saved locally", style = MaterialTheme.typography.labelSmall, color = EmbyDesign.colors.accentBright)
                    }
                }
            }
        }
    }
}

@Composable
fun OfflineStorageSettingsSection(
    viewModel: OfflineStorageViewModel,
    onOpenOfflineLibrary: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var replaceUri by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val name = try {
                android.provider.DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').ifBlank { "Selected folder" }
            } catch (_: Exception) { "Selected folder" }
            viewModel.addDirectory(context, uri, name, replaceUri)
        }
        replaceUri = null
    }

    OfflineStorageSettingsContent(
        state = state,
        onAutoDiscoveryChange = viewModel::setAutoDiscovery,
        onAddMediaFolder = { replaceUri = null; try { picker.launch(null) } catch (_: Exception) { } },
        onChangeMediaFolder = { dir -> replaceUri = dir.treeUri; try { picker.launch(null) } catch (_: Exception) { } },
        onRescan = viewModel::rescan,
        onRemoveDirectory = { dir -> viewModel.removeDirectory(context, dir.treeUri) },
        onOpenOfflineLibrary = onOpenOfflineLibrary
    )
}

/** Stateless content so previews can render the production Offline Storage card. */
@Composable
internal fun OfflineStorageSettingsContent(
    state: OfflineStorageUiState,
    onAutoDiscoveryChange: (Boolean) -> Unit,
    onAddMediaFolder: () -> Unit,
    onChangeMediaFolder: (OfflineDirectoryUi) -> Unit,
    onRescan: () -> Unit,
    onRemoveDirectory: (OfflineDirectoryUi) -> Unit,
    onOpenOfflineLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
    Text(
        "Offline Storage",
        style = MaterialTheme.typography.titleMedium,
        color = EmbyDesign.colors.textPrimary,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = EmbyDesign.colors.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, EmbyDesign.colors.borderSubtle)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Automatically Detect Server", style = MaterialTheme.typography.titleSmall, color = EmbyDesign.colors.textPrimary)
                    Text(
                        "Look for your saved Emby server on the local network and on this device when the saved address stops responding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = state.autoDiscoveryEnabled, onCheckedChange = onAutoDiscoveryChange)
            }
            Text(state.localServerLabel, style = MaterialTheme.typography.bodySmall, color = if (state.localServerMatches) EmbyDesign.colors.accentBright else EmbyDesign.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmbySecondaryButton(
                    text = "Add Media Folder",
                    onClick = onAddMediaFolder,
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.FolderOpen
                )
                EmbySecondaryButton(
                    text = if (state.busy) "Working…" else "Rescan Folders",
                    onClick = onRescan,
                    enabled = !state.busy,
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Refresh
                )
            }
            if (state.directories.isEmpty()) {
                Text("No media folders added yet. Use Add Media Folder to choose a folder with Android's file picker.", style = MaterialTheme.typography.bodySmall, color = EmbyDesign.colors.textMuted)
            }
            state.directories.forEach { dir ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(dir.displayName, style = MaterialTheme.typography.titleSmall, color = EmbyDesign.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (dir.accessible) "${dir.fileCount} media files indexed" else "Access revoked · ${dir.lastError.ifBlank { "select the folder again" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (dir.accessible) EmbyDesign.colors.textMuted else EmbyDesign.colors.warning
                        )
                    }
                    TextButton(onClick = { onChangeMediaFolder(dir) }) { Text("Change") }
                    TextButton(onClick = { onRemoveDirectory(dir) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Remove folder", tint = EmbyDesign.colors.error, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Text(
                buildString {
                    append("Indexed folders: ${state.directories.size} · Accessible: ${state.directories.count { it.accessible }}\n")
                    append("Media files: ${state.localFileCount} · Matched: ${state.matchedCount} · Unmatched: ${state.unmatchedCount}\n")
                    append("Cached Emby items: ${state.cachedItemCount} · Pending playback reports: ${state.pendingPlaybackCount}\n")
                    append("Artwork cache: ${formatBytes(state.artworkCacheBytes)} · Database: ${formatBytes(state.databaseBytes)}")
                    if (state.accessError.isNotBlank()) append("\nAccess error: ${state.accessError}")
                    if (state.databaseError.isNotBlank()) append("\nDatabase: ${state.databaseError}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textMuted
            )
            if (state.message.isNotBlank()) {
                Text(state.message, style = MaterialTheme.typography.bodySmall, color = EmbyDesign.colors.accentBright)
            }
            EmbyGlassPillButton(text = "Open Offline Library", onClick = onOpenOfflineLibrary, modifier = Modifier.fillMaxWidth().height(42.dp), icon = Icons.Rounded.Storage)
        }
    }
    }
}

@Preview(
    name = "Settings - Offline Storage",
    widthDp = 360,
    heightDp = 700,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun OfflineStorageSettingsPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            OfflineStorageSettingsContent(
                state = OfflineStorageUiState(
                    loading = false,
                    autoDiscoveryEnabled = true,
                    localServerLabel = "Local Emby server: Home Emby at http://127.0.0.1:8096 (same server as your saved account)",
                    localServerMatches = true,
                    directories = listOf(
                        OfflineDirectoryUi("content://media/home-videos", "Home Videos", true, 128, ""),
                        OfflineDirectoryUi("content://media/movies", "Movies", true, 342, ""),
                        OfflineDirectoryUi("content://media/removed", "Old Phone Media", false, 0, "Permission revoked")
                    ),
                    localFileCount = 470,
                    matchedCount = 454,
                    unmatchedCount = 16,
                    cachedItemCount = 812,
                    pendingPlaybackCount = 0,
                    artworkCacheBytes = 48_234_496L,
                    databaseBytes = 12_582_912L,
                    message = "Folder added and indexed."
                ),
                onAutoDiscoveryChange = {},
                onAddMediaFolder = {},
                onChangeMediaFolder = {},
                onRescan = {},
                onRemoveDirectory = {},
                onOpenOfflineLibrary = {}
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
fun OfflineCachedHomeContent(
    session: com.mediaremote.app.EmbySession,
    container: AppContainer,
    onPlayLocal: (uri: String, itemId: String, title: String, resumeTicks: Long) -> Unit
) {
    val context = LocalContext.current
    val cached by produceState<com.mediaremote.app.HomeLoadResult?>(initialValue = null, session.profileKey, session.accessToken) {
        value = withContext(Dispatchers.IO) {
            try { container.offlineCache.cachedHome(session) } catch (_: Exception) { null }
        }
    }
    val sections = cached?.sections.orEmpty()
    if (sections.isNotEmpty()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cached content", style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
            sections.forEach { section ->
                Text(section.title, style = MaterialTheme.typography.titleSmall, color = EmbyDesign.colors.accentBright)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(section.items, key = { it.id }) { item ->
                        MediaCard(
                            item = item,
                            serverUrl = session.serverUrl,
                            accessToken = session.accessToken,
                            onClick = {
                                val key = container.launcherRepository.accountKey(session.serverId, session.userId)
                                val localUri = container.launcherRepository.findLocalFileForItem(key, item.id)
                                if (!localUri.isNullOrBlank()) {
                                    onPlayLocal(localUri, item.id, item.name, item.userData.playbackPositionTicks)
                                } else {
                                    Toast.makeText(context, "Network connection to your Emby server is required for this item.", Toast.LENGTH_SHORT).show()
                                }
                            },
                            width = 160.dp
                        )
                    }
                }
            }
        }
    }
}

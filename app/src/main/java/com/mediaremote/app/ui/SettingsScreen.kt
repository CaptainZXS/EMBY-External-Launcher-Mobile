package com.mediaremote.app.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import com.mediaremote.app.AppIconStyle
import com.mediaremote.app.ArtworkSize
import com.mediaremote.app.EmbyProfile
import com.mediaremote.app.LauncherViewModel
import com.mediaremote.app.SessionState
import com.mediaremote.app.SettingsViewModel
import com.mediaremote.app.SkipIntroRules
import com.mediaremote.app.SmartChaptersSettings
import com.mediaremote.app.ShortsControlScale
import com.mediaremote.app.ShortsControlSpacing
import com.mediaremote.app.ShortsLandscapeControlsPosition
import com.mediaremote.app.ShortsSettings
import com.mediaremote.app.ShortsScanStatus
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyOverline
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.EmbyTopBar
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.LauncherColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
fun SettingsScreen(
    session: SessionState.Active,
    launcher: LauncherViewModel,
    navigationViewModel: com.mediaremote.app.NavigationViewModel,
    onOpenRemote: () -> Unit,
    onOpenShorts: () -> Unit,
    onOpenCustomizeHome: () -> Unit,
    onOpenOffline: () -> Unit = {},
    onOpenStandaloneServer: () -> Unit = {},
    onSwitchToLocalServer: () -> Unit = {},
    onSwitchToEmbyServer: () -> Unit = {}
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    val viewModel = appViewModel { SettingsViewModel(it.repository, it.preferences, it.shortsRepository, it.appIconManager, it.smartChapters) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSignOutDialog by remember { mutableStateOf(false) }
    var clearingCache by remember { mutableStateOf(false) }

    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            "2.0.5"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = bottomInset + 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Spacer(Modifier.height(2.dp))

        // ------------------------------------------------------------ Account
        SettingsSectionTitle("Account")
        SettingsAccountCard(
            session = session,
            refreshingLibrary = state.refreshingLibrary,
            onLogout = { showSignOutDialog = true },
            onScanLibrary = { viewModel.refreshLibrary() }
        )

        // ------------------------------------------------------------ Saved servers
        if (session.profiles.isNotEmpty()) {
            SettingsSectionTitle("Saved servers")
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LauncherColors.Surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, LauncherColors.Border)
            ) {
                Column {
                    session.profiles.forEachIndexed { index, profile ->
                        if (index > 0) {
                            HorizontalDivider(color = LauncherColors.Border)
                        }
                        SavedProfileRow(
                            profile = profile,
                            isActive = profile.key == session.session.profileKey,
                            onAction = {
                                if (profile.key == session.session.profileKey) {
                                    showSignOutDialog = true
                                } else {
                                    launcher.switchProfile(profile.key)
                                }
                            },
                            onRemove = if (profile.key != session.session.profileKey) {
                                { launcher.removeProfile(profile.key) }
                            } else null
                        )
                    }
                }
            }
            Text(
                text = "Sessions are stored securely on this device. Switching servers keeps your other saved sessions.",
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextMuted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        // ------------------------------------------------------------ Navigation Bar
        SettingsSectionTitle("Navigation Bar")
        NavigationBarSettingsContent(viewModel = navigationViewModel)

        // ------------------------------------------------------------ Home
        SettingsSectionTitle("Home")
        SettingsCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenCustomizeHome)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = LauncherColors.Accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Customize Home",
                        style = MaterialTheme.typography.titleSmall,
                        color = LauncherColors.TextPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Reorder, show or hide home sections. Changes apply immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LauncherColors.TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "Open Customize Home",
                    tint = LauncherColors.TextMuted,
                    modifier = Modifier.size(22.dp)
                )
            }
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            ToggleRow(
                title = "Show artwork",
                subtitle = "Display posters, thumbnails and backdrops on the home dashboard.",
                checked = state.artwork.showArtwork,
                onCheckedChange = { viewModel.setShowArtwork(it) }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = "Artwork size",
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Applies consistently to all home sections while keeping each image's aspect ratio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ArtworkSize.values().forEach { size ->
                        EmbyChip(
                            label = size.label,
                            selected = state.artwork.size == size,
                            onClick = { viewModel.setArtworkSize(size) }
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------------ App icon
        SettingsSectionTitle("App Icon Style")
        SettingsCard {
            Text(
                text = "Choose the launcher icon shown on your home screen. Changes apply without reinstalling and are kept across restarts and updates.",
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppIconStyle.values().forEach { style ->
                    val selected = state.appIconStyle == style
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { viewModel.setAppIconStyle(style) }
                            .padding(2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(108.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(LauncherColors.SurfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(style.previewRes),
                                contentDescription = "${style.label} preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(88.dp).clip(RoundedCornerShape(20.dp))
                            )
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(LauncherColors.Accent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = style.label + if (style.isDefault) " (Default)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) LauncherColors.Accent else LauncherColors.TextPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = style.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = LauncherColors.TextSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------------ Shorts
        val shorts = state.shorts
        SettingsSectionTitle("Shorts")
        SettingsCard {
            ToggleRow(
                title = "Automatic detection",
                subtitle = "Scan your Emby libraries for portrait videos using real video-stream dimensions and duration. Detection runs on the device; existing Shorts stay available when this is off.",
                checked = shorts.autoDetect,
                onCheckedChange = { viewModel.setShortsAutoDetect(it) }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = "Maximum duration",
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Videos longer than ${formatDurationLabel(shorts.maxDurationSeconds)} are excluded from Shorts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(30, 60, 120, 180, 300).forEach { seconds ->
                        ShortsPresetChip(
                            label = formatDurationLabel(seconds),
                            selected = shorts.maxDurationSeconds == seconds,
                            onClick = { viewModel.setShortsMaxDurationSeconds(seconds) }
                        )
                    }
                }
            }
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = "Portrait aspect threshold",
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Minimum height ÷ width required to count as portrait. Standard 9:16 vertical video is 1.78; the default 3:2 (1.5) also accepts mildly tall videos. Square videos are never Shorts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        1.2 to "1.2×",
                        4.0 / 3.0 to "4:3 (1.33)",
                        1.5 to "3:2 (1.5)",
                        16.0 / 9.0 to "16:9 (1.78)"
                    ).forEach { (threshold, label) ->
                        ShortsPresetChip(
                            label = label,
                            selected = kotlin.math.abs(shorts.aspectRatioThreshold - threshold) < 0.005,
                            onClick = { viewModel.setShortsAspectRatioThreshold(threshold) }
                        )
                    }
                }
            }
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = "Library scan",
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary
                )
                Spacer(Modifier.height(6.dp))
                ShortsInfoRow("Status", shortsStatusLabel(state))
                ShortsInfoRow("Detected Shorts", state.shortsDetectedCount.toString())
                ShortsInfoRow("Last successful scan", formatScanTime(state.shortsLastSuccessfulScanAt, context))
                if (state.shortsScanning) {
                    val progress = state.shortsProgress
                    if (progress.totalLibraries > 0 || progress.itemsProcessed > 0) {
                        ShortsInfoRow(
                            "Progress",
                            buildString {
                                if (progress.totalLibraries > 0) {
                                    append("${progress.librariesCompleted}/${progress.totalLibraries} libraries")
                                }
                                if (progress.itemsProcessed > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${progress.itemsProcessed} items")
                                }
                                if (progress.currentLibraryName.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(progress.currentLibraryName)
                                }
                            }
                        )
                    }
                }
                if (state.shortsScanError.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = state.shortsScanError,
                        style = MaterialTheme.typography.bodySmall,
                        color = LauncherColors.Warning
                    )
                }
                Spacer(Modifier.height(10.dp))
                EmbySecondaryButton(
                    text = "Open Shorts feed",
                    onClick = onOpenShorts,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.SmartDisplay
                )
                Spacer(Modifier.height(8.dp))
                EmbySecondaryButton(
                    text = if (state.shortsScanning) "Scanning…" else "Rescan Shorts",
                    onClick = { viewModel.rescanShorts() },
                    enabled = !state.shortsScanning,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Refresh
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "The index is stored on this device per Emby account and survives app restarts. Manual rescans re-evaluate every item; changing duration or aspect limits reclassifies cached items without refetching unchanged details.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextMuted
                )
            }
        }

        // ------------------------------------------------------------ Shorts Player
        ShortsPlayerSettingsSection(
            shorts = shorts,
            viewModel = viewModel
        )

        // ------------------------------------------------------------ Remote
        SettingsSectionTitle("Remote Control")
        SettingsCard {
            Text(
                text = "Control the Windows EMBY External Launcher",
                style = MaterialTheme.typography.titleSmall,
                color = LauncherColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Remote Control uses the desktop launcher's own PIN and works independently of your Emby account — you can use it even when signed out.",
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            RemoteConnectButton(onClick = onOpenRemote, modifier = Modifier.fillMaxWidth())
        }

        // --------------------------------------------------- Standalone Server
        SettingsSectionTitle("Standalone Media Server")
        SettingsCard {
            Text(
                text = "Manage your hosted media server",
                style = MaterialTheme.typography.titleSmall,
                color = LauncherColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Run a standalone media server in the background on this device, register SAF folders, create libraries and scan media.",
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            com.mediaremote.app.ui.design.EmbyPrimaryButton(
                text = "Open Media Server",
                onClick = onOpenStandaloneServer,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (launcher.hasLocalServerSession) {
                    com.mediaremote.app.ui.design.EmbySecondaryButton(
                        text = "Switch to Local Server",
                        onClick = onSwitchToLocalServer,
                        modifier = Modifier.weight(1f), compact = true
                    )
                }
                if (launcher.hasEmbyServerSession) {
                    com.mediaremote.app.ui.design.EmbySecondaryButton(
                        text = "Switch to Emby Server",
                        onClick = onSwitchToEmbyServer,
                        modifier = Modifier.weight(1f), compact = true
                    )
                }
            }
        }

        // ------------------------------------------------------------ Media
        SettingsSectionTitle("Media")
        SettingsCard {
            ToggleRow(
                title = "Skip Intro",
                subtitle = "Automatically jumps forward by the configured duration when playback starts from the beginning. Never skips past the end or a resumed position.",
                checked = state.skipIntro.enabled,
                onCheckedChange = { viewModel.setSkipIntroEnabled(it) }
            )
            if (state.skipIntro.enabled) {
                Spacer(Modifier.height(10.dp))
                SkipIntroDurationSetting(
                    seconds = state.skipIntro.seconds,
                    onSecondsChange = { viewModel.setSkipIntroSeconds(it) }
                )
            }
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
            SmartChaptersSettingsSection(
                settings = state.smartChapters,
                clearedMessage = state.smartChaptersClearedMessage,
                onSettingsChange = { viewModel.setSmartChaptersSettings(it) },
                onClearCache = { viewModel.clearSmartChaptersCache() },
                onRegenerate = {
                    viewModel.setSmartChaptersSettings(state.smartChapters)
                    Toast.makeText(
                        context,
                        "Smart Chapters will regenerate the next time a video is analyzed.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 4.dp))
            ToggleRow(
                title = "Always transcode",
                subtitle = "Ask the Emby server to transcode instead of direct playing. Useful when a device cannot decode the original stream.",
                checked = state.preferTranscode,
                onCheckedChange = { viewModel.setPreferTranscode(it) }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 4.dp))
            ToggleRow(
                title = "Auto-play next episode",
                subtitle = "Continue to the next queued episode automatically when one finishes.",
                checked = state.autoPlayNext,
                onCheckedChange = { viewModel.setAutoPlayNext(it) }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 4.dp))
            ToggleRow(
                title = "Grid library layout",
                subtitle = "Show libraries as poster grids. Turn off to use compact list rows.",
                checked = state.gridView,
                onCheckedChange = { viewModel.setGridView(it) }
            )
        }

        // ------------------------------------------------------------ Offline Storage
        val offlineViewModel: com.mediaremote.app.OfflineStorageViewModel =
            appViewModel { com.mediaremote.app.OfflineStorageViewModel(it) }
        OfflineStorageSettingsSection(
            viewModel = offlineViewModel,
            onOpenOfflineLibrary = onOpenOffline
        )

        // ------------------------------------------------------------ Storage
        SettingsSectionTitle("Storage")
        SettingsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Artwork cache",
                        style = MaterialTheme.typography.titleSmall,
                        color = LauncherColors.TextPrimary
                    )
                    Text(
                        text = "Posters and backdrops are cached on this device. Clear if artwork looks stale.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LauncherColors.TextSecondary
                    )
                }
                Spacer(Modifier.width(10.dp))
                EmbyGlassPillButton(
                    text = if (clearingCache) "Clearing…" else "Clear",
                    onClick = {
                        if (!clearingCache) {
                            clearingCache = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        context.imageLoader.memoryCache?.clear()
                                        context.imageLoader.diskCache?.clear()
                                    }
                                    Toast.makeText(context, "Artwork cache cleared", Toast.LENGTH_SHORT).show()
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Could not clear artwork cache", Toast.LENGTH_SHORT).show()
                                } finally {
                                    clearingCache = false
                                }
                            }
                        }
                    },
                    enabled = !clearingCache
                )
            }
        }

        // ------------------------------------------------------------ About
        SettingsSectionTitle("About")
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Storage,
                    contentDescription = null,
                    tint = LauncherColors.TextMuted,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "EMBY External Launcher for Android",
                        style = MaterialTheme.typography.titleSmall,
                        color = LauncherColors.TextPrimary
                    )
                    Text(
                        text = "Standalone launcher with Emby authentication, libraries, playback and independent remote control.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LauncherColors.TextSecondary
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = LauncherColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Version $versionName · Emby tokens and remote PINs are encrypted with Android Keystore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextMuted
                )
            }
        }
        Spacer(Modifier.height(26.dp))
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            containerColor = EmbyDesign.colors.surfaceElevated,
            titleContentColor = EmbyDesign.colors.textPrimary,
            textContentColor = EmbyDesign.colors.textSecondary,
            title = { Text("Log out of Emby?") },
            text = {
                Text("This clears the saved session for ${session.user.name.ifBlank { "this account" }} on ${session.serverName.ifBlank { "this server" }} and revokes it on the server. Your server list stays saved so you can sign in again without retyping the address.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showSignOutDialog = false
                    launcher.signOut()
                }) {
                    Text("Log out", color = LauncherColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) {
                    Text("Cancel", color = LauncherColors.TextPrimary)
                }
            }
        )
    }
}

@Composable
private fun SettingsAccountCard(
    session: SessionState.Active,
    refreshingLibrary: Boolean,
    onLogout: () -> Unit,
    onScanLibrary: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LauncherColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, LauncherColors.Border)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(LauncherColors.SurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Person,
                        contentDescription = null,
                        tint = LauncherColors.Accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = session.user.name.ifBlank { "Emby user" },
                        style = MaterialTheme.typography.titleMedium,
                        color = LauncherColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = session.serverName.ifBlank { "Emby server" },
                        style = MaterialTheme.typography.bodySmall,
                        color = LauncherColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = LauncherColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = session.session.serverUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (session.serverVersion.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Emby Server ${session.serverVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = LauncherColors.TextMuted
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onLogout,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, EmbyDesign.colors.error.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = LauncherColors.Error)
                ) {
                    Text("Log out")
                }
                OutlinedButton(
                    onClick = onScanLibrary,
                    enabled = !refreshingLibrary,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, LauncherColors.Border)
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = LauncherColors.TextPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (refreshingLibrary) "Scanning…" else "Scan library",
                        color = LauncherColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun formatDurationLabel(seconds: Int): String = when {
    seconds % 60 == 0 && seconds >= 60 -> "${seconds / 60} min"
    seconds >= 60 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "$seconds s"
}

private fun formatScanTime(timestamp: Long, context: android.content.Context): String {
    if (timestamp <= 0L) return "Never"
    val date = Date(timestamp)
    val dateText = DateFormat.getMediumDateFormat(context).format(date)
    val timeText = DateFormat.getTimeFormat(context).format(date)
    return "$dateText · $timeText"
}

private fun shortsStatusLabel(state: com.mediaremote.app.SettingsUiState): String = when {
    state.shortsScanning -> "Scanning…"
    state.shortsScanStatus == ShortsScanStatus.COMPLETE -> "Complete"
    state.shortsScanStatus == ShortsScanStatus.PARTIAL -> "Partially completed"
    state.shortsScanStatus == ShortsScanStatus.FAILED -> "Failed"
    state.shortsScanStatus == ShortsScanStatus.CANCELLED -> "Cancelled"
    state.shortsScanStatus == ShortsScanStatus.INTERRUPTED -> "Interrupted"
    state.shortsScanStatus == ShortsScanStatus.NEVER -> "Not scanned yet"
    else -> state.shortsScanStatus.name
}

@Composable
private fun ShortsPlayerSettingsSection(
    shorts: ShortsSettings,
    viewModel: SettingsViewModel
) {
    SettingsSectionTitle("Shorts Player")
    SettingsCard {
        Text(
            text = "Gesture controls",
            style = MaterialTheme.typography.titleSmall,
            color = LauncherColors.TextPrimary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Left edge: swipe up or down for screen brightness. Right edge: swipe up or down for media volume. Press and hold anywhere on the video for temporary speed; releasing restores the previous speed immediately. The centre of the screen and horizontal swipes keep their feed navigation.",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        ToggleRow(
            title = "Brightness gestures",
            subtitle = "Swipe up/down along the left edge of the video.",
            checked = shorts.brightnessGestureEnabled,
            onCheckedChange = { viewModel.setShortsBrightnessGestureEnabled(it) }
        )
        if (shorts.brightnessGestureEnabled) {
            GestureSensitivitySlider(
                title = "Brightness gesture sensitivity",
                value = shorts.brightnessSensitivity,
                onValueChange = { viewModel.setShortsBrightnessSensitivity(it) }
            )
        }
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            title = "Volume gestures",
            subtitle = "Swipe up/down along the right edge of the video to adjust media volume.",
            checked = shorts.volumeGestureEnabled,
            onCheckedChange = { viewModel.setShortsVolumeGestureEnabled(it) }
        )
        if (shorts.volumeGestureEnabled) {
            GestureSensitivitySlider(
                title = "Volume gesture sensitivity",
                value = shorts.volumeSensitivity,
                onValueChange = { viewModel.setShortsVolumeSensitivity(it) }
            )
        }
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            title = "Press and hold for temporary speed",
            subtitle = "Hold anywhere on the video to activate the selected speed; release restores normal playback immediately.",
            checked = shorts.holdToSeek2x,
            onCheckedChange = { viewModel.setShortsHoldToSeek2x(it) }
        )
        if (shorts.holdToSeek2x) {
            ShortsPresetGroup(title = "Temporary speed") {
                ShortsSettings.HOLD_TO_SEEK_SPEED_PRESETS.forEach { speed ->
                    ShortsPresetChip(
                        label = shortsSpeedChipLabel(speed),
                        selected = kotlin.math.abs(shorts.holdToSeekSpeed - speed) < 0.01f,
                        onClick = { viewModel.setShortsHoldToSeekSpeed(speed) }
                    )
                }
            }
            ShortsPresetGroup(title = "Hold duration before speed activates") {
                ShortsSettings.HOLD_TO_SEEK_DELAY_PRESETS.forEach { delayMs ->
                    ShortsPresetChip(
                        label = "$delayMs ms",
                        selected = shorts.holdToSeekDelayMs == delayMs,
                        onClick = { viewModel.setShortsHoldToSeekDelayMs(delayMs) }
                    )
                }
            }
        }
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        Text(
            text = "Appearance & controls",
            style = MaterialTheme.typography.titleSmall,
            color = LauncherColors.TextPrimary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Control the on-video action buttons, auto-hide timing, gesture feedback and landscape layout.",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary
        )
        Spacer(Modifier.height(8.dp))
        ToggleRow(
            title = "Show playback controls",
            subtitle = "Show the on-video action buttons (play/pause, mute, details, libraries). The top bar and Back remain available.",
            checked = shorts.showPlaybackControls,
            onCheckedChange = { viewModel.setShortsShowPlaybackControls(it) }
        )
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            title = "Auto-hide controls",
            subtitle = "Fade the top bar and controls during uninterrupted playback. Tap the video to show them again.",
            checked = shorts.autoHideControls,
            onCheckedChange = { viewModel.setShortsAutoHideControls(it) }
        )
        if (shorts.autoHideControls) {
            ShortsPresetGroup(title = "Auto-hide after") {
                ShortsSettings.CONTROLS_AUTO_HIDE_PRESETS.forEach { ms ->
                    ShortsPresetChip(
                        label = formatAutoHideDelay(ms),
                        selected = kotlin.math.abs(shorts.controlsAutoHideMs - ms) < 50,
                        onClick = { viewModel.setShortsControlsAutoHideMs(ms) }
                    )
                }
            }
        }
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            title = "On-screen gesture indicators",
            subtitle = "Show minimal brightness, volume and temporary playback speed indicators during gestures.",
            checked = shorts.showGestureIndicators,
            onCheckedChange = { viewModel.setShortsShowGestureIndicators(it) }
        )
        HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        ShortsPresetGroup(
            title = "Landscape control position",
            subtitle = "Right side keeps the compact vertical control column on the right edge by default."
        ) {
            ShortsLandscapeControlsPosition.values().forEach { pos ->
                ShortsPresetChip(
                    label = pos.label,
                    selected = shorts.landscapeControlsPosition == pos,
                    onClick = { viewModel.setShortsLandscapeControlsPosition(pos) }
                )
            }
        }
        ShortsPresetGroup(title = "Control size") {
            ShortsControlScale.values().forEach { scale ->
                ShortsPresetChip(
                    label = scale.label,
                    selected = shorts.controlScale == scale,
                    onClick = { viewModel.setShortsControlScale(scale) }
                )
            }
        }
        ShortsPresetGroup(title = "Control spacing") {
            ShortsControlSpacing.values().forEach { spacing ->
                ShortsPresetChip(
                    label = spacing.label,
                    selected = shorts.controlSpacing == spacing,
                    onClick = { viewModel.setShortsControlSpacing(spacing) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        EmbySecondaryButton(
            text = "Restore default player settings",
            onClick = { viewModel.restoreShortsPlayerDefaults() },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.Restore
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Player settings save immediately and survive app restarts. Detection and library scan settings above are kept.",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextMuted
        )
    }
}

@Composable
private fun GestureSensitivitySlider(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = LauncherColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(value * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = LauncherColors.Accent
            )
        }
        Text(
            text = "Lower needs a longer swipe; higher reaches full range with less finger travel.",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary
        )
        Spacer(Modifier.height(4.dp))
        Slider(
            value = value.coerceIn(ShortsSettings.MIN_GESTURE_SENSITIVITY, ShortsSettings.MAX_GESTURE_SENSITIVITY),
            onValueChange = onValueChange,
            valueRange = ShortsSettings.MIN_GESTURE_SENSITIVITY..ShortsSettings.MAX_GESTURE_SENSITIVITY,
            steps = 29,
            colors = SliderDefaults.colors(
                thumbColor = LauncherColors.Accent,
                activeTrackColor = LauncherColors.Accent,
                inactiveTrackColor = LauncherColors.Border,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun ShortsPresetGroup(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = LauncherColors.TextPrimary
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextSecondary
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

private fun shortsSpeedChipLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}×" else String.format(Locale.US, "%.1f×", speed)

private fun formatAutoHideDelay(ms: Int): String =
    if (ms % 1000 == 0) "${ms / 1000} s" else String.format(Locale.US, "%.1f s", ms / 1000f)

@Composable
private fun ShortsInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = LauncherColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShortsPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    EmbyChip(label = label, selected = selected, onClick = onClick)
}

@Composable
private fun SettingsSectionTitle(title: String) {
    EmbyOverline(
        text = title,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 0.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** Application-owned audio-based Smart Chapters settings under Settings → Media. */
@Composable
private fun SmartChaptersSettingsSection(
    settings: SmartChaptersSettings,
    clearedMessage: String,
    onSettingsChange: (SmartChaptersSettings) -> Unit,
    onClearCache: () -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Smart Chapters",
            style = MaterialTheme.typography.titleSmall,
            color = LauncherColors.TextPrimary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Generated on this device by analyzing audio energy, peaks and sudden changes. Independent of Emby chapters; your edited chapters are preserved.",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary
        )
        ToggleRow(
            title = "Enable Smart Chapters",
            subtitle = "Show generated chapter markers and navigation alongside Emby chapters.",
            checked = settings.enabled,
            onCheckedChange = { onSettingsChange(settings.copy(enabled = it)) }
        )
        if (settings.enabled) {
            ToggleRow(
                title = "Automatic analysis",
                subtitle = "Off by default to protect library playback. Background audio decoding never runs during normal playback; re-enable only for Shorts or explicit regeneration.",
                checked = settings.autoAnalyze,
                onCheckedChange = { onSettingsChange(settings.copy(autoAnalyze = it)) }
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Detection sensitivity",
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (kotlin.math.abs(settings.sensitivity - 1f) < 0.05f) "Normal"
                    else "%.1f×".format(settings.sensitivity),
                    style = MaterialTheme.typography.labelMedium,
                    color = LauncherColors.Accent
                )
            }
            Slider(
                value = SmartChaptersSettings.normalizeSensitivity(settings.sensitivity),
                onValueChange = { onSettingsChange(settings.copy(sensitivity = it)) },
                valueRange = SmartChaptersSettings.MIN_SENSITIVITY..SmartChaptersSettings.MAX_SENSITIVITY,
                steps = 5,
                colors = SliderDefaults.colors(
                    thumbColor = EmbyDesign.colors.accentBright,
                    activeTrackColor = EmbyDesign.colors.accent,
                    inactiveTrackColor = LauncherColors.Border
                )
            )
            ShortsPresetGroup(title = "Minimum spacing between chapters") {
                SmartChaptersSettings.SPACING_PRESETS.forEach { seconds ->
                    ShortsPresetChip(
                        label = SkipIntroRules.formatDuration(seconds),
                        selected = settings.minSpacingSeconds == seconds,
                        onClick = { onSettingsChange(settings.copy(minSpacingSeconds = seconds)) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRegenerate) {
                    Text("Regenerate chapters")
                }
                OutlinedButton(onClick = onClearCache) {
                    Text("Clear cached analysis")
                }
            }
            if (clearedMessage.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(clearedMessage, style = MaterialTheme.typography.bodySmall, color = LauncherColors.Accent)
            }
        }
    }
}

/** Custom Skip Intro duration in seconds or minutes, applied to all players. */
@Composable
private fun SkipIntroDurationSetting(
    seconds: Int,
    onSecondsChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var useMinutes by remember { mutableStateOf(seconds >= 60 && seconds % 60 == 0) }
    val displayedValue = if (useMinutes) {
        (seconds / 60f).let { value -> if (value % 1f == 0f) value.toInt().toString() else "%.1f".format(value) }
    } else {
        seconds.toString()
    }
    var inputText by remember(useMinutes) { mutableStateOf(displayedValue) }
    LaunchedEffect(seconds, useMinutes) {
        val expected = if (useMinutes) {
            (seconds / 60f).let { if (it % 1f == 0f) it.toInt().toString() else "%.1f".format(it) }
        } else seconds.toString()
        val currentFromInput = inputText.toFloatOrNull()?.let {
            SkipIntroRules.normalizeSeconds((it * if (useMinutes) 60f else 1f).toInt())
        }
        if (currentFromInput != seconds) inputText = expected
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Skip duration",
            style = MaterialTheme.typography.titleSmall,
            color = LauncherColors.TextPrimary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Custom amount (${SkipIntroRules.MIN_SECONDS}s–${SkipIntroRules.MAX_SECONDS / 60}m)",
            style = MaterialTheme.typography.bodySmall,
            color = LauncherColors.TextSecondary
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { raw ->
                    inputText = raw
                    val parsed = raw.toFloatOrNull()
                    if (parsed != null && parsed > 0f) {
                        val totalSeconds = (parsed * if (useMinutes) 60f else 1f).toInt()
                        onSecondsChange(SkipIntroRules.normalizeSeconds(totalSeconds))
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                singleLine = true,
                label = { Text("Amount", style = MaterialTheme.typography.labelSmall) },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedTextColor = LauncherColors.TextPrimary,
                    unfocusedTextColor = LauncherColors.TextPrimary,
                    focusedLabelColor = EmbyDesign.colors.accentBright,
                    unfocusedLabelColor = LauncherColors.TextSecondary,
                    focusedIndicatorColor = EmbyDesign.colors.accent,
                    unfocusedIndicatorColor = LauncherColors.Border,
                    cursorColor = EmbyDesign.colors.accentBright
                )
            )
            Spacer(Modifier.width(8.dp))
            ShortsPresetChip(
                label = "Seconds",
                selected = !useMinutes,
                onClick = { useMinutes = false }
            )
            Spacer(Modifier.width(4.dp))
            ShortsPresetChip(
                label = "Minutes",
                selected = useMinutes,
                onClick = { useMinutes = true }
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Presets",
            style = MaterialTheme.typography.labelMedium,
            color = LauncherColors.TextSecondary
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SkipIntroRules.DURATION_PRESETS_SECONDS.forEach { preset ->
                ShortsPresetChip(
                    label = SkipIntroRules.formatDuration(preset),
                    selected = seconds == preset,
                    onClick = {
                        useMinutes = preset >= 60 && preset % 60 == 0
                        onSecondsChange(preset)
                    }
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = LauncherColors.TextPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextSecondary
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = EmbyDesign.colors.onAccent,
                checkedTrackColor = EmbyDesign.colors.accent,
                checkedBorderColor = EmbyDesign.colors.accent,
                uncheckedThumbColor = EmbyDesign.colors.textSecondary,
                uncheckedTrackColor = EmbyDesign.colors.surfaceElevated,
                uncheckedBorderColor = EmbyDesign.colors.border,
                disabledUncheckedThumbColor = EmbyDesign.states.disabledContent,
                disabledUncheckedTrackColor = EmbyDesign.colors.surfaceElevated,
                disabledUncheckedBorderColor = EmbyDesign.colors.borderSubtle
            )
        )
    }
}

@Composable
private fun SavedProfileRow(
    profile: EmbyProfile,
    isActive: Boolean,
    onAction: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAction)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.serverName.ifBlank { EmbyProfile.hostOf(profile.serverUrl) },
                    style = MaterialTheme.typography.titleSmall,
                    color = LauncherColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isActive) {
                    Spacer(Modifier.width(8.dp))
                    MetaPill(text = "Active", tint = LauncherColors.Accent)
                }
            }
            Text(
                text = buildString {
                    if (profile.userName.isNotBlank()) append(profile.userName).append(" · ")
                    append(profile.serverUrl)
                },
                style = MaterialTheme.typography.bodySmall,
                color = LauncherColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isActive) {
            TextButton(onClick = onAction) {
                Text("Log out", color = LauncherColors.Error)
            }
        } else {
            TextButton(onClick = onAction) {
                Text(if (profile.hasSession) "Switch" else "Sign in", color = LauncherColors.Accent)
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "Remove saved server",
                        tint = LauncherColors.TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Preview(
    name = "Settings - Skip Intro (seconds)",
    widthDp = 360,
    heightDp = 420,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun SkipIntroSettingsPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .padding(16.dp)
        ) {
            SettingsSectionTitle("Media")
            SettingsCard {
                ToggleRow(
                    title = "Skip Intro",
                    subtitle = "Show a Skip Intro button in movies, episodes, vertical Shorts and horizontal Shorts.",
                    checked = true,
                    onCheckedChange = {}
                )
                Spacer(Modifier.height(10.dp))
                SkipIntroDurationSetting(seconds = 30, onSecondsChange = {})
            }
        }
    }
}

@Preview(
    name = "Settings - overview",
    widthDp = 360,
    heightDp = 1120,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun SettingsOverviewPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
        ) {
            EmbyTopBar(
                title = "Settings",
                onMenu = {},
                userInitial = "A",
                actions = {
                    EmbyIconButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "Search library",
                        onClick = {}
                    )
                }
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(Modifier.height(2.dp))
                SettingsSectionTitle("Account")
                SettingsAccountCard(
                    session = previewActiveSession(),
                    refreshingLibrary = false,
                    onLogout = {},
                    onScanLibrary = {}
                )
                SettingsSectionTitle("Navigation Bar")
                NavigationBarSettingsContent(
                    state = previewNavigationState(),
                    onEnabledChange = { _, _ -> },
                    onRemoveShortcut = {},
                    onMove = { _, _ -> },
                    onAddLibrary = {},
                    onRetryLibraries = {},
                    onRestoreDefaults = {}
                )
            }
        }
    }
}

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
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.mediaremote.app.ShortsSettings
import com.mediaremote.app.ShortsScanStatus
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyOverline
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.LauncherColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
fun SettingsScreen(
    session: SessionState.Active,
    launcher: LauncherViewModel,
    onOpenRemote: () -> Unit,
    onOpenShorts: () -> Unit,
    onOpenCustomizeHome: () -> Unit,
    onOpenCustomizeNavigation: () -> Unit,
    onOpenOffline: () -> Unit = {}
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    val viewModel = appViewModel { SettingsViewModel(it.repository, it.preferences, it.shortsRepository, it.appIconManager) }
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
            "2.0.0"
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
                        onClick = { showSignOutDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF4A2A2E)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = LauncherColors.Error)
                    ) {
                        Text("Log out")
                    }
                    OutlinedButton(
                        onClick = { viewModel.refreshLibrary() },
                        enabled = !state.refreshingLibrary,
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
                            text = if (state.refreshingLibrary) "Scanning…" else "Scan library",
                            color = LauncherColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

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

        // ------------------------------------------------------------ Navigation
        SettingsSectionTitle("Navigation")
        SettingsCard {
            SettingsNavRow(
                icon = Icons.Rounded.Menu,
                title = "Customize Navigation",
                subtitle = "Reorder the floating bar, show or hide destinations, and add shortcuts to your Emby libraries.",
                onClick = onOpenCustomizeNavigation
            )
        }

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
                title = "Show Shorts button",
                subtitle = "Show the floating Shorts and Horizontal Video buttons above the navigation bar. Neither is a permanent bottom-bar item.",
                checked = shorts.showInNavigation,
                onCheckedChange = { viewModel.setShortsShowInNavigation(it) }
            )
            HorizontalDivider(color = LauncherColors.Border, modifier = Modifier.padding(vertical = 6.dp))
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
            ToggleRow(
                title = "Hold to seek at 2x",
                subtitle = "Press and hold on the Shorts or Horizontal video feed to fast-forward at the selected speed. Release to resume normal speed.",
                checked = shorts.holdToSeek2x,
                onCheckedChange = { viewModel.setShortsHoldToSeek2x(it) }
            )
            if (shorts.holdToSeek2x) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShortsSettings.HOLD_TO_SEEK_SPEED_PRESETS.forEach { speed ->
                        val label = if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×"
                        ShortsPresetChip(
                            label = label,
                            selected = kotlin.math.abs(shorts.holdToSeekSpeed - speed) < 0.01f,
                            onClick = { viewModel.setShortsHoldToSeekSpeed(speed) }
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

        // ------------------------------------------------------------ Playback
        SettingsSectionTitle("Playback")
        SettingsCard {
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

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(EmbyDesign.radius.sm))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = EmbyDesign.colors.accentBright,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.textPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = "Open $title",
            tint = EmbyDesign.colors.textMuted,
            modifier = Modifier.size(22.dp)
        )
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

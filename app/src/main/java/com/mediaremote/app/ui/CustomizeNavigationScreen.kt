package com.mediaremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.NavCustomizationRules
import com.mediaremote.app.NavDestinationKind
import com.mediaremote.app.NavDestinationPreference
import com.mediaremote.app.NavigationViewModel
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyOverline
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlinx.coroutines.delay

/**
 * Settings → Customize Navigation. Reorder destinations by long-pressing the
 * drag handle, toggle visibility, add shortcuts to real Emby libraries (from
 * GET /Users/{id}/Views) and restore the defaults. Everything persists via
 * [NavigationViewModel] / AppPreferences.
 */
@Composable
fun CustomizeNavigationScreen(
    viewModel: NavigationViewModel
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bottomInset = LocalEmbyContentBottomInset.current
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 66.dp.toPx() }

    LaunchedEffect(Unit) { viewModel.ensureLibrariesLoaded() }
    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            delay(2800)
            viewModel.clearMessage()
        }
    }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragAccumulator by remember { mutableStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = EmbyDesign.spacing.screenHorizontal,
                end = EmbyDesign.spacing.screenHorizontal,
                top = 12.dp,
                bottom = bottomInset + 14.dp
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Floating navigation bar",
                style = MaterialTheme.typography.titleLarge,
                color = EmbyDesign.colors.textPrimary
            )
            Text(
                text = "Drag to reorder, switch destinations on or off, and add shortcuts to your Emby libraries. Home always stays available; up to ${NavCustomizationRules.MAX_ENABLED} destinations are shown.",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary
            )
        }

        if (state.message.isNotBlank()) {
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                level = GlassLevel.CONTROL,
                shape = RoundedCornerShape(EmbyDesign.radius.md),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = EmbyDesign.colors.accentBright,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EmbyOverline("Destinations")
            Spacer(Modifier.weight(1f))
            EmbyChip(
                label = "${NavCustomizationRules.enabledCount(state.entries)} / ${NavCustomizationRules.MAX_ENABLED} shown",
                selected = false,
                onClick = {},
                enabled = false
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.entries.forEach { entry ->
                key(entry.id) {
                    NavigationEntryRow(
                        entry = entry,
                        canEnable = NavCustomizationRules.canEnable(state.entries, entry.id),
                        locked = NavCustomizationRules.isLocked(state.entries, entry.id),
                        dragging = draggingId == entry.id,
                        onEnabledChange = { enabled -> viewModel.setEnabled(entry.id, enabled) },
                        onRemove = { viewModel.removeShortcut(entry.id) },
                        dragHandleModifier = Modifier
                            .pointerInput(entry.id, state.entries.map { it.id }) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingId = entry.id
                                        dragAccumulator = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumulator += dragAmount.y
                                        val entries = state.entries
                                        val currentIndex = entries.indexOfFirst { it.id == entry.id }
                                        if (currentIndex < 0) return@detectDragGesturesAfterLongPress
                                        val threshold = rowHeightPx * 0.55f
                                        if (dragAccumulator > threshold && currentIndex < entries.lastIndex) {
                                            viewModel.move(currentIndex, currentIndex + 1)
                                            dragAccumulator -= rowHeightPx
                                        } else if (dragAccumulator < -threshold && currentIndex > 0) {
                                            viewModel.move(currentIndex, currentIndex - 1)
                                            dragAccumulator += rowHeightPx
                                        }
                                    },
                                    onDragEnd = {
                                        draggingId = null
                                        dragAccumulator = 0f
                                    },
                                    onDragCancel = {
                                        draggingId = null
                                        dragAccumulator = 0f
                                    }
                                )
                            }
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction("Move up") {
                                        val entries = state.entries
                                        val index = entries.indexOfFirst { it.id == entry.id }
                                        if (index > 0) viewModel.move(index, index - 1)
                                        true
                                    },
                                    CustomAccessibilityAction("Move down") {
                                        val entries = state.entries
                                        val index = entries.indexOfFirst { it.id == entry.id }
                                        if (index in 0 until entries.lastIndex) viewModel.move(index, index + 1)
                                        true
                                    }
                                )
                            },
                    )
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        EmbyOverline("Add library shortcut")
        Spacer(Modifier.height(2.dp))
        when {
            state.librariesLoading && state.libraries.isEmpty() -> {
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Loading your Emby libraries…",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary
                    )
                }
            }
            state.librariesError.isNotBlank() && state.libraries.isEmpty() -> {
                InlineErrorBanner(
                    message = state.librariesError,
                    onRetry = { viewModel.retryLibraries() }
                )
            }
            state.libraries.isEmpty() -> {
                Text(
                    text = "Your Emby server did not report any libraries for this account.",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted
                )
            }
            else -> {
                val available = NavCustomizationRules.availableLibraries(state.entries, state.libraries)
                if (available.isEmpty()) {
                    Text(
                        text = "All of your Emby libraries are already in the navigation list above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textMuted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        available.forEach { view ->
                            AvailableLibraryRow(
                                view = view,
                                onAdd = { viewModel.addLibraryShortcut(view) }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        EmbySecondaryButton(
            text = "Restore default navigation",
            onClick = { viewModel.restoreDefaults() },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.Restore
        )
    }
}

private fun navEntryIcon(entry: NavDestinationPreference): ImageVector = when (entry.kind) {
    NavDestinationKind.HOME -> Icons.Rounded.Home
    NavDestinationKind.LIBRARIES -> Icons.Rounded.VideoLibrary
    NavDestinationKind.SETTINGS -> Icons.Rounded.Settings
    NavDestinationKind.LIBRARY -> when (entry.collectionType.lowercase()) {
        "movies" -> Icons.Rounded.Movie
        "tvshows" -> Icons.Rounded.Tv
        "music" -> Icons.Rounded.MusicNote
        else -> Icons.Rounded.VideoLibrary
    }
}

@Composable
private fun NavigationEntryRow(
    entry: NavDestinationPreference,
    canEnable: Boolean,
    locked: Boolean,
    dragging: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    dragHandleModifier: Modifier
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = dragHandleModifier
                    .size(38.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DragHandle,
                    contentDescription = "Drag ${entry.label} to reorder",
                    tint = if (dragging) EmbyDesign.colors.accentBright else EmbyDesign.colors.textMuted,
                    modifier = Modifier.size(21.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .padding(2.dp)
                    .then(
                        Modifier.background(
                            color = EmbyDesign.colors.accentSoft,
                            shape = RoundedCornerShape(EmbyDesign.radius.sm)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = navEntryIcon(entry),
                    contentDescription = null,
                    tint = if (entry.enabled) EmbyDesign.colors.accentBright else EmbyDesign.colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (entry.enabled) EmbyDesign.colors.textPrimary else EmbyDesign.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when (entry.kind) {
                        NavDestinationKind.HOME -> "Main dashboard"
                        NavDestinationKind.LIBRARIES -> "All Emby libraries"
                        NavDestinationKind.SETTINGS -> "App and server settings"
                        NavDestinationKind.LIBRARY -> libraryTypeLabel(entry.collectionType)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (locked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = EmbyDesign.colors.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Always on",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmbyDesign.colors.textMuted
                    )
                }
            } else {
                if (entry.kind == NavDestinationKind.LIBRARY) {
                    EmbyIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Remove ${entry.label} shortcut",
                        onClick = onRemove,
                        glass = false,
                        size = 36.dp,
                        iconSize = 18.dp,
                        tint = EmbyDesign.colors.textMuted
                    )
                }
                Switch(
                    checked = entry.enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = entry.enabled || canEnable,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = EmbyDesign.colors.onAccent,
                        checkedTrackColor = EmbyDesign.colors.accent,
                        checkedBorderColor = EmbyDesign.colors.accent,
                        uncheckedThumbColor = EmbyDesign.colors.textSecondary,
                        uncheckedTrackColor = EmbyDesign.colors.surfaceHigh,
                        uncheckedBorderColor = EmbyDesign.colors.border,
                        disabledUncheckedThumbColor = EmbyDesign.states.disabledContent,
                        disabledUncheckedTrackColor = EmbyDesign.colors.surfaceElevated,
                        disabledUncheckedBorderColor = EmbyDesign.colors.borderSubtle,
                        disabledCheckedThumbColor = EmbyDesign.states.disabledContent,
                        disabledCheckedTrackColor = EmbyDesign.states.disabledContainer
                    )
                )
            }
        }
    }
}

@Composable
private fun AvailableLibraryRow(
    view: EmbyItem,
    onAdd: () -> Unit
) {
    MatteCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        onClick = onAdd
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(
                        color = EmbyDesign.colors.accentSoft,
                        shape = RoundedCornerShape(EmbyDesign.radius.sm)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = libraryIcon(view.collectionType),
                    contentDescription = null,
                    tint = EmbyDesign.colors.accentBright,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = view.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = libraryTypeLabel(view.collectionType),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Add ${view.name} to navigation",
                tint = EmbyDesign.colors.accentBright,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

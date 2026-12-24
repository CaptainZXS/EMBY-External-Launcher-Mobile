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
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.NavCustomizationRules
import com.mediaremote.app.NavDestinationKind
import com.mediaremote.app.NavDestinationPreference
import com.mediaremote.app.NavigationUiState
import com.mediaremote.app.NavigationViewModel
import com.mediaremote.app.R
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyOverline
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.delay

/**
 * Icon for a bottom-navigation destination. Shared by the navigation bar and
 * Settings → Navigation Bar so both always show the same glyphs (including the
 * custom Shorts vertical / Horizontal landscape artwork).
 */
@Composable
fun navDestinationIcon(kind: NavDestinationKind, collectionType: String = ""): ImageVector =
    when (kind) {
        NavDestinationKind.HOME -> Icons.Rounded.Home
        NavDestinationKind.LIBRARIES -> Icons.Rounded.VideoLibrary
        NavDestinationKind.SHORTS -> ImageVector.vectorResource(R.drawable.ic_shorts_vertical)
        NavDestinationKind.HORIZONTAL -> ImageVector.vectorResource(R.drawable.ic_horizontal_video)
        NavDestinationKind.SETTINGS -> Icons.Rounded.Settings
        NavDestinationKind.LIBRARY -> when (collectionType.lowercase()) {
            "movies" -> Icons.Rounded.Movie
            "tvshows" -> Icons.Rounded.Tv
            "music" -> Icons.Rounded.MusicNote
            else -> Icons.Rounded.VideoLibrary
        }
    }

/**
 * Settings → Navigation Bar section. Enables/disables every destination
 * (including the Shorts and Horizontal video feeds), reorders entries by
 * long-press drag (with accessibility move actions), adds real Emby library
 * shortcuts from GET /Users/{id}/Views, restores defaults, and persists every
 * change immediately through [NavigationViewModel] / AppPreferences.
 */
@Composable
fun NavigationBarSettingsContent(
    viewModel: NavigationViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            delay(2800)
            viewModel.clearMessage()
        }
    }

    NavigationBarSettingsContent(
        state = state,
        onEnabledChange = { id, enabled -> viewModel.setEnabled(id, enabled) },
        onRemoveShortcut = { id -> viewModel.removeShortcut(id) },
        onMove = { from, to -> viewModel.move(from, to) },
        onAddLibrary = { view -> viewModel.addLibraryShortcut(view) },
        onRetryLibraries = { viewModel.retryLibraries() },
        onRestoreDefaults = { viewModel.restoreDefaults() },
        modifier = modifier
    )
}

/** Stateless content so previews can render production UI with fake navigation state. */
@Composable
internal fun NavigationBarSettingsContent(
    state: NavigationUiState,
    onEnabledChange: (String, Boolean) -> Unit,
    onRemoveShortcut: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onAddLibrary: (EmbyItem) -> Unit,
    onRetryLibraries: () -> Unit,
    onRestoreDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 66.dp.toPx() }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragAccumulator by remember { mutableStateOf(0f) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.md)
    ) {
        Text(
            text = "Choose which destinations appear in the bottom navigation bar and drag to change their order. Changes apply immediately and are saved on this device. Home always stays available; up to ${NavCustomizationRules.MAX_ENABLED} destinations are shown.",
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textSecondary
        )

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
                    Spacer(Modifier.width(EmbyDesign.spacing.sm))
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
                enabled = false
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm)) {
            state.entries.forEach { entry ->
                key(entry.id) {
                    NavigationEntryRow(
                        entry = entry,
                        canEnable = NavCustomizationRules.canEnable(state.entries, entry.id),
                        locked = NavCustomizationRules.isLocked(state.entries, entry.id),
                        dragging = draggingId == entry.id,
                        onEnabledChange = { enabled -> onEnabledChange(entry.id, enabled) },
                        onRemove = { onRemoveShortcut(entry.id) },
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
                                            onMove(currentIndex, currentIndex + 1)
                                            dragAccumulator -= rowHeightPx
                                        } else if (dragAccumulator < -threshold && currentIndex > 0) {
                                            onMove(currentIndex, currentIndex - 1)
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
                                        if (index > 0) onMove(index, index - 1)
                                        true
                                    },
                                    CustomAccessibilityAction("Move down") {
                                        val entries = state.entries
                                        val index = entries.indexOfFirst { it.id == entry.id }
                                        if (index in 0 until entries.lastIndex) onMove(index, index + 1)
                                        true
                                    }
                                )
                            },
                    )
                }
            }
        }

        Spacer(Modifier.height(EmbyDesign.spacing.xxs))
        EmbyOverline("Add library shortcut")
        when {
            state.librariesLoading && state.libraries.isEmpty() -> {
                Row(
                    modifier = Modifier.padding(vertical = EmbyDesign.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(EmbyDesign.spacing.sm))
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
                    onRetry = onRetryLibraries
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
                    Column(verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm)) {
                        available.forEach { view ->
                            AvailableLibraryRow(
                                view = view,
                                onAdd = { onAddLibrary(view) }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(EmbyDesign.spacing.xxs))
        EmbySecondaryButton(
            text = "Restore default navigation",
            onClick = onRestoreDefaults,
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.Restore
        )
    }
}

private fun entrySubtitle(entry: NavDestinationPreference): String = when (entry.kind) {
    NavDestinationKind.HOME -> "Main dashboard"
    NavDestinationKind.LIBRARIES -> "All Emby libraries"
    NavDestinationKind.SHORTS -> "Vertical videos feed"
    NavDestinationKind.HORIZONTAL -> "Landscape videos feed"
    NavDestinationKind.SETTINGS -> "App and server settings"
    NavDestinationKind.LIBRARY -> libraryTypeLabel(entry.collectionType)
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
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = dragHandleModifier.size(38.dp),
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
                    .background(
                        color = EmbyDesign.colors.accentSoft,
                        shape = RoundedCornerShape(EmbyDesign.radius.sm)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = navDestinationIcon(entry.kind, entry.collectionType),
                    contentDescription = null,
                    tint = if (entry.enabled) EmbyDesign.colors.accentBright else EmbyDesign.colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(EmbyDesign.spacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (entry.enabled) EmbyDesign.colors.textPrimary else EmbyDesign.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entrySubtitle(entry),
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
                    Spacer(Modifier.width(EmbyDesign.spacing.xs))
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
                    modifier = Modifier.semantics {
                        contentDescription = "Show ${entry.label} in navigation bar"
                    },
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
            Spacer(Modifier.width(EmbyDesign.spacing.sm))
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

@Preview(
    name = "Settings - Navigation bar",
    widthDp = 360,
    heightDp = 980,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun NavigationBarSettingsPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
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

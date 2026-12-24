package com.mediaremote.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.HomeLayoutViewModel
import com.mediaremote.app.HomeSectionPreference
import com.mediaremote.app.ui.design.EmbyGhostButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlin.math.roundToInt

private val ROW_HEIGHT = 72.dp
private val ROW_SPACING = 8.dp

@Composable
fun CustomizeHomeScreen(viewModel: HomeLayoutViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val bottomInset = LocalEmbyContentBottomInset.current

    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    when {
        state.loading && state.entries.isEmpty() -> {
            LauncherLoading("Loading home sections…")
        }
        state.error.isNotBlank() && state.entries.isEmpty() -> {
            LauncherErrorState(
                message = state.error,
                onRetry = { viewModel.reload() },
                title = "Could not load home sections"
            )
        }
        else -> {
            val itemPitchPx = with(LocalDensity.current) { (ROW_HEIGHT + ROW_SPACING).toPx() }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = bottomInset + 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Arrange your dashboard the way you want. Drag the handle to reorder sections, or switch a section off to hide it. Changes are saved automatically and apply to Home immediately.",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (state.error.isNotBlank()) {
                    InlineErrorBanner(message = state.error, onRetry = { viewModel.reload() })
                }
                if (state.entries.isEmpty()) {
                    EmptyCustomizeHome(onReload = { viewModel.reload() })
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val shown = state.entries.count { it.enabled }
                        Text(
                            text = "${state.entries.size} sections · $shown shown",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textMuted,
                            modifier = Modifier.weight(1f)
                        )
                        EmbyGhostButton(
                            text = "Restore default layout",
                            onClick = { viewModel.restoreDefaultLayout() }
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(ROW_SPACING)) {
                        state.entries.forEach { entry ->
                            key(entry.id) {
                                ReorderableSectionRow(
                                    entry = entry,
                                    entries = state.entries,
                                    itemPitchPx = itemPitchPx,
                                    onMove = { from, to -> viewModel.move(from, to) },
                                    onEnabledChange = { enabled -> viewModel.setEnabled(entry.id, enabled) }
                                )
                            }
                        }
                    }
                    Text(
                        text = "The hero banner stays available on Home and uses the first playable item from your section order. Artwork size and visibility are managed in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textMuted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun EmptyCustomizeHome(onReload: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Tune,
            contentDescription = null,
            tint = EmbyDesign.colors.textMuted,
            modifier = Modifier.size(44.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "No home sections available",
            style = MaterialTheme.typography.titleMedium,
            color = EmbyDesign.colors.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "This Emby server did not return any home sections yet. Add media or refresh your library, then try again.",
            style = MaterialTheme.typography.bodyMedium,
            color = EmbyDesign.colors.textSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onReload, shape = RoundedCornerShape(12.dp)) {
            Text("Reload", color = EmbyDesign.colors.textPrimary)
        }
    }
}

@Composable
private fun ReorderableSectionRow(
    entry: HomeSectionPreference,
    entries: List<HomeSectionPreference>,
    itemPitchPx: Float,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onEnabledChange: (Boolean) -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableStateOf(0f) }
    val currentEntries by rememberUpdatedState(entries)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentEntryId by rememberUpdatedState(entry.id)

    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationY = if (dragging) dragOffset else 0f
            },
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val index = entries.indexOfFirst { it.id == entry.id }
            Box(
                modifier = Modifier
                    .size(EmbyDesign.sizes.minTouchTarget)
                    .clip(RoundedCornerShape(10.dp))
                    .semantics {
                        if (index >= 0) {
                            customActions = listOfNotNull(
                                if (index > 0) CustomAccessibilityAction("Move ${entry.title} up") {
                                    currentOnMove(index, index - 1); true
                                } else null,
                                if (index < entries.lastIndex) CustomAccessibilityAction("Move ${entry.title} down") {
                                    currentOnMove(index, index + 1); true
                                } else null
                            )
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                dragging = true
                                dragOffset = 0f
                            },
                            onDragEnd = {
                                dragging = false
                                dragOffset = 0f
                            },
                            onDragCancel = {
                                dragging = false
                                dragOffset = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffset += dragAmount.y
                                val list = currentEntries
                                val from = list.indexOfFirst { it.id == currentEntryId }
                                if (from < 0) {
                                    dragOffset = 0f
                                    return@detectDragGestures
                                }
                                val delta = (dragOffset / itemPitchPx).roundToInt()
                                if (delta != 0) {
                                    val to = (from + delta).coerceIn(0, list.lastIndex)
                                    if (to != from) {
                                        currentOnMove(from, to)
                                        dragOffset -= (to - from) * itemPitchPx
                                    } else {
                                        dragOffset = (to - from) * itemPitchPx
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DragHandle,
                    contentDescription = "Drag to reorder ${entry.title}",
                    tint = if (dragging) EmbyDesign.colors.accent else EmbyDesign.colors.textMuted,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (entry.enabled) EmbyDesign.colors.textPrimary else EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (entry.enabled) "Shown on Home" else "Hidden from Home",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.enabled) EmbyDesign.colors.textSecondary else EmbyDesign.colors.textMuted
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = entry.enabled,
                onCheckedChange = onEnabledChange,
                colors = switchColors()
            )
        }
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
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

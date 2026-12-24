package com.mediaremote.app.remote.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.data.RemoteKeyCombo
import com.mediaremote.app.remote.domain.RemoteButtonSlot
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemoteUserSettings
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.flow.collect

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

/**
 * Remote Settings → Key Bindings.
 *
 * Android-side mappings assign a whitelisted logical command ID to each remote
 * button and optionally capture a physical key combination that triggers it.
 * Desktop shortcut information is displayed from the receiver's "bindings"
 * response. Modifying Windows shortcuts is not part of the current protocol.
 */
@Composable
internal fun RemoteKeyBindingsScreen(
    vm: RemoteControllerViewModel = viewModel(),
    state: RemoteControllerState,
    settings: RemoteUserSettings,
    onBack: () -> Unit
) {
    var capturingSlot by remember { mutableStateOf<RemoteButtonSlot?>(null) }
    var pickerSlot by remember { mutableStateOf<RemoteButtonSlot?>(null) }
    val keyEvents = LocalRemoteKeyEvents.current
    val captureActive = LocalRemoteKeyCapture.current

    DisposableEffect(capturingSlot, captureActive) {
        val active = capturingSlot != null
        captureActive.set(active)
        onDispose { captureActive.set(false) }
    }

    LaunchedEffect(capturingSlot, keyEvents) {
        val slot = capturingSlot ?: return@LaunchedEffect
        keyEvents.collect { event ->
            if (capturingSlot != slot) return@collect
            val combo = RemoteKeyCombo.format(event)
            if (combo.isNotBlank()) {
                vm.updateSettings { current ->
                    current.copy(keyBindings = current.keyBindings.withKeyCombo(slot, combo))
                }
                capturingSlot = null
            }
        }
    }

    LaunchedEffect(Unit) { vm.requestBindings() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(C.background)
            .statusBarsPadding()
            .padding(horizontal = S.screenHorizontal),
        contentPadding = PaddingValues(bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(S.lg)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth().padding(top = S.md), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Key Bindings", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                    Text("Android button assignments and physical key capture",
                        style = MaterialTheme.typography.bodySmall, color = C.textMuted)
                }
                IconButton(onClick = { vm.requestBindings() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh PC bindings", tint = C.accentBright)
                }
            }
        }

        item {
            RemoteInfoBanner(
                "Only whitelisted logical command IDs are ever sent. Desktop Windows shortcuts are read-only " +
                    "in this protocol; changing them on the PC requires a desktop-side protocol extension."
            )
        }

        item {
            RemoteSectionCard(
                title = "Desktop shortcut catalog",
                subtitle = if (state.commands.isEmpty()) {
                    "Connect to the PC to load its current shortcut bindings."
                } else "${state.commands.size} commands reported by the receiver"
            ) {
                if (state.commands.isNotEmpty()) {
                    RemoteCommandCatalog.GROUPS.forEach { group ->
                        val available = group.commandIds.filter { state.commands.containsKey(it) }
                        if (available.isEmpty()) return@forEach
                        Text(group.title, style = MaterialTheme.typography.labelMedium, color = C.accentBright)
                        available.forEach { id ->
                            val info = state.commands[id]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${info?.label?.ifBlank { RemoteCommandCatalog.labelFor(id) } ?: RemoteCommandCatalog.labelFor(id)} ($id)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = C.textSecondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    info?.shortcut?.ifBlank { "Not set" } ?: "Not set",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = C.textPrimary
                                )
                            }
                        }
                        Spacer(Modifier.height(S.xs))
                    }
                }
            }
        }

        item {
            RemoteSectionCard(
                title = "Remote buttons",
                subtitle = "Choose a whitelisted command and optionally capture a physical key"
            ) {
                Text(
                    "Captured keys are stored on Android and trigger the assigned logical command. " +
                        "Raw key codes are never transmitted to Windows.",
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textMuted
                )
                RemoteActionButton(
                    label = "Restore default mappings",
                    onClick = { vm.updateSettings { it.copy(keyBindings = com.mediaremote.app.remote.domain.RemoteKeyBindingsConfig.defaults()) } }
                )
            }
        }

        items(RemoteButtonSlot.entries.toList(), key = { it.name }) { slot ->
            RemoteBindingRow(
                slot = slot,
                command = settings.keyBindings.commandFor(slot),
                shortcut = state.commands[settings.keyBindings.commandFor(slot)]?.shortcut,
                capturedKey = settings.keyBindings.keyComboFor(slot),
                isCapturing = capturingSlot == slot,
                enabled = state.isConnected && state.commands.containsKey(settings.keyBindings.commandFor(slot)),
                onPickCommand = { pickerSlot = slot },
                onCapture = { capturingSlot = if (capturingSlot == slot) null else slot },
                onClearCapture = {
                    vm.updateSettings { it.copy(keyBindings = it.keyBindings.withKeyCombo(slot, null)) }
                },
                onTest = { vm.sendCommand(settings.keyBindings.commandFor(slot)) }
            )
        }
    }

    pickerSlot?.let { slot ->
        val candidates = state.commands.keys.toList().ifEmpty { RemoteCommandCatalog.ALL }
        AlertDialog(
            onDismissRequest = { pickerSlot = null },
            title = { Text("Assign command to ${slot.displayName}") },
            text = {
                LazyColumn {
                    items(candidates) { id ->
                        val info = state.commands[id]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = S.sm)
                                .padding(horizontal = S.xs),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    info?.label?.ifBlank { RemoteCommandCatalog.labelFor(id) }
                                        ?: RemoteCommandCatalog.labelFor(id),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = C.textPrimary
                                )
                                Text(id, style = MaterialTheme.typography.labelSmall, color = C.textMuted)
                            }
                            TextButton(onClick = {
                                vm.updateSettings { current ->
                                    current.copy(keyBindings = current.keyBindings.withCommand(slot, id))
                                }
                                pickerSlot = null
                            }) {
                                Text(if (settings.keyBindings.commandFor(slot) == id) "Selected" else "Select")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickerSlot = null }) { Text("Done") } },
            containerColor = C.surfaceElevated,
            titleContentColor = C.textPrimary,
            textContentColor = C.textSecondary
        )
    }
}

@Composable
private fun RemoteBindingRow(
    slot: RemoteButtonSlot,
    command: String,
    shortcut: String?,
    capturedKey: String,
    isCapturing: Boolean,
    enabled: Boolean,
    onPickCommand: () -> Unit,
    onCapture: () -> Unit,
    onClearCapture: () -> Unit,
    onTest: () -> Unit
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.CONTROL,
        contentPadding = PaddingValues(S.md)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(S.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(slot.displayName, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                    Text(slot.category, style = MaterialTheme.typography.labelSmall, color = C.textMuted)
                }
                RemoteActionButton(
                    label = "Test",
                    enabled = enabled,
                    minHeight = 40.dp,
                    onClick = onTest
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(S.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RemoteActionButton(
                    label = "$command${if (!shortcut.isNullOrBlank()) " · $shortcut" else ""}",
                    minHeight = 42.dp,
                    modifier = Modifier.weight(1.4f),
                    onClick = onPickCommand
                )
                RemoteActionButton(
                    label = when {
                        isCapturing -> "Press key…"
                        capturedKey.isNotBlank() -> capturedKey
                        else -> "Capture key"
                    },
                    emphasized = isCapturing,
                    minHeight = 42.dp,
                    modifier = Modifier.weight(1f),
                    onClick = onCapture
                )
                if (capturedKey.isNotBlank() && !isCapturing) {
                    RemoteActionButton(
                        label = "Clear",
                        minHeight = 42.dp,
                        onClick = onClearCapture
                    )
                }
            }
        }
    }
}

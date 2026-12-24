package com.mediaremote.app.remote.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.controller.RemoteNotice
import com.mediaremote.app.remote.controller.RemoteStatus
import com.mediaremote.app.remote.data.RemoteKeyCombo
import com.mediaremote.app.remote.domain.RemoteButtonLayout
import com.mediaremote.app.remote.domain.RemoteButtonSlot
import com.mediaremote.app.remote.domain.RemoteCommandCatalog
import com.mediaremote.app.remote.domain.RemotePlayback
import com.mediaremote.app.remote.domain.RemotePreferredLayout
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

private sealed interface RemoteRoute {
    data object Home : RemoteRoute
    data object Touchpad : RemoteRoute
    data object Settings : RemoteRoute
    data object KeyBindings : RemoteRoute
    data object Pairing : RemoteRoute
    data object QrScanner : RemoteRoute
}

@Composable
fun RemoteControllerRoot(
    onExit: () -> Unit,
    startWithQrScanner: Boolean = false
) {
    val vm: RemoteControllerViewModel = viewModel()
    val state by vm.state.collectAsState()
    val settings by vm.settings.collectAsState()
    var backStack by remember {
        mutableStateOf(
            if (startWithQrScanner) {
                listOf<RemoteRoute>(RemoteRoute.Home, RemoteRoute.Pairing, RemoteRoute.QrScanner)
            } else {
                listOf<RemoteRoute>(RemoteRoute.Home)
            }
        )
    }
    val route = backStack.last()
    fun push(next: RemoteRoute) { backStack = backStack + next }
    fun pop() { if (backStack.size > 1) backStack = backStack.dropLast(1) }
    var toast by remember { mutableStateOf<RemoteNotice?>(null) }

    BackHandler(enabled = backStack.size > 1) { pop() }

    LaunchedEffect(vm.notices) {
        vm.notices.collectLatest { notice ->
            toast = notice
            delay(2400)
            if (toast?.id == notice.id) toast = null
        }
    }

    // TOFU dialog is mandatory for TLS receivers before any auth is sent.
    state.pendingTofu?.let { tofu ->
        RemoteTofuDialog(
            serverName = tofu.serverName,
            fingerprint = tofu.fingerprint,
            onAccept = { vm.acceptTofu(tofu.fingerprint) },
            onReject = { vm.disconnect() }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(C.background)
            .navigationBarsPadding()
    ) {
        when (route) {
            RemoteRoute.Home -> RemoteHomeScreen(
                vm = vm,
                state = state,
                settings = settings,
                onExit = onExit,
                onOpenTouchpad = { push(RemoteRoute.Touchpad) },
                onOpenSettings = { push(RemoteRoute.Settings) },
                onOpenPairing = { push(RemoteRoute.Pairing) }
            )
            RemoteRoute.Touchpad -> RemoteTouchpadScreen(
                vm = vm,
                state = state,
                settings = settings,
                onExit = { pop() }
            )
            RemoteRoute.Settings -> RemoteSettingsScreen(
                vm = vm,
                state = state,
                settings = settings,
                onBack = { pop() },
                onOpenKeyBindings = { push(RemoteRoute.KeyBindings) }
            )
            RemoteRoute.KeyBindings -> RemoteKeyBindingsScreen(
                vm = vm,
                state = state,
                settings = settings,
                onBack = { pop() }
            )
            RemoteRoute.Pairing -> RemotePairingScreen(
                vm = vm,
                state = state,
                onBack = { pop() },
                onOpenQrScanner = { push(RemoteRoute.QrScanner) }
            )
            RemoteRoute.QrScanner -> RemoteQrScannerScreen(
                onBack = { pop() },
                onConnect = { info ->
                    vm.connect(com.mediaremote.app.remote.controller.RemoteConnectionTarget.fromPairingInfo(info))
                    // Keep the pairing screen visible so the user sees real
                    // connecting/authenticating progress and the final result.
                    backStack = listOf(RemoteRoute.Home, RemoteRoute.Pairing)
                }
            )
        }

        toast?.let { notice ->
            RemoteToast(
                notice = notice,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = S.lg, vertical = 72.dp)
            )
        }
    }
}

@Composable
private fun RemoteHomeScreen(
    vm: RemoteControllerViewModel,
    state: RemoteControllerState,
    settings: com.mediaremote.app.remote.domain.RemoteUserSettings,
    onExit: () -> Unit,
    onOpenTouchpad: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPairing: () -> Unit
) {
    // Hardware keyboard shortcuts mapped to Android-side key bindings.
    val keyEvents = LocalRemoteKeyEvents.current
    LaunchedEffect(keyEvents, settings.keyBindings, state.isConnected) {
        keyEvents.collect { event ->
            if (event.repeatCount > 0 || event.keyCode == KeyEvent.KEYCODE_UNKNOWN) return@collect
            val combo = RemoteKeyCombo.format(event)
            if (combo.isBlank()) return@collect
            val slot = settings.keyBindings.keyCombos.entries.firstOrNull { it.value.equals(combo, true) }?.key
            if (slot != null && vm.sendCommand(settings.keyBindings.commandFor(slot))) {
                if (settings.hapticFeedback) {
                    // Haptic feedback is triggered through the controller button when tapped;
                    // physical shortcut feedback is handled by the system key event.
                }
            }
        }
    }

    val shortcutColumns = when (settings.preferredLayout) {
        RemotePreferredLayout.GRID -> 3
        RemotePreferredLayout.COMFORT -> 2
        RemotePreferredLayout.LIST -> 1
    }
    val buttonHeight = when (settings.buttonLayout) {
        RemoteButtonLayout.COMPACT -> 48.dp
        RemoteButtonLayout.BALANCED -> 56.dp
        RemoteButtonLayout.SPACIOUS -> 64.dp
    }
    val sectionGap = when (settings.buttonLayout) {
        RemoteButtonLayout.COMPACT -> S.md
        RemoteButtonLayout.BALANCED -> S.lg
        RemoteButtonLayout.SPACIOUS -> S.xxl
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = S.screenHorizontal),
        contentPadding = PaddingValues(bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(sectionGap)
    ) {
        item(key = "top") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = S.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to launcher", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "EMBY External Launcher",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = C.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        state.desktopName.ifBlank { "PC Remote Control" },
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                RemoteStatusBadge(state.status, onOpenPairing)
            }
        }

        item(key = "status") {
            RemoteStatusCard(state, onOpenPairing)
        }

        if (state.playback?.hasMedia == true || state.target != null) {
            item(key = "playback") {
                RemotePlaybackCard(state.playback, state.target)
            }
        }

        // Build the control surface from receiver-supplied command IDs only.
        val catalog = state.commands
        val categories = listOf("Navigation", "Playback", "Chapters", "Audio", "Display")
        val assigned = settings.keyBindings
        for (category in categories) {
            val slots = RemoteButtonSlot.entries.filter { it.category == category }
                .map { slot -> slot to assigned.commandFor(slot) }
                .filter { (_, command) ->
                    RemoteCommandCatalog.isWhitelisted(command) &&
                        (catalog.isEmpty() || catalog.containsKey(command))
                }
            if (slots.isEmpty()) continue
            item(key = "section-$category") {
                RemoteSectionCard(title = category) {
                    slots.chunked(shortcutColumns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                            row.forEach { (slot, command) ->
                                val info = catalog[command]
                                val isRepeat = slot.supportsRepeat
                                Box(modifier = Modifier.weight(1f)) {
                                    if (isRepeat) {
                                        RemoteHoldButton(
                                            label = slot.displayName,
                                            shortcut = info?.shortcut,
                                            enabled = state.isConnected,
                                            minHeight = buttonHeight,
                                            haptics = settings.hapticFeedback,
                                            onSend = { vm.sendCommand(command) }
                                        )
                                    } else {
                                        RemoteActionButton(
                                            label = slot.displayName,
                                            shortcut = info?.shortcut,
                                            enabled = state.isConnected,
                                            minHeight = buttonHeight,
                                            hapticFeedback = settings.hapticFeedback,
                                            onClick = { vm.sendCommand(command) }
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(S.sm))
                    }
                }
            }
        }

        item(key = "footer") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(S.sm)
            ) {
                RemoteActionButton(
                    label = "Mouse / trackpad",
                    icon = Icons.Rounded.TouchApp,
                    minHeight = 48.dp,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenTouchpad
                )
                RemoteActionButton(
                    label = "Settings",
                    icon = Icons.Rounded.Settings,
                    minHeight = 48.dp,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSettings
                )
            }
            Spacer(Modifier.height(S.md))
            Text(
                "Android sends only whitelisted logical command IDs. Desktop shortcuts are shown from the receiver.",
                style = MaterialTheme.typography.bodySmall,
                color = C.textMuted
            )
        }
    }
}

@Composable
private fun RemoteHoldButton(
    label: String,
    shortcut: String?,
    enabled: Boolean,
    minHeight: androidx.compose.ui.unit.Dp,
    haptics: Boolean,
    onSend: () -> Boolean
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    RemoteActionButton(
        label = label,
        shortcut = shortcut,
        enabled = enabled,
        minHeight = minHeight,
        onClick = { /* handled by pointerInput below */ },
        modifier = Modifier.pointerInput(enabled, onSend) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                if (!enabled) return@awaitEachGesture
                if (onSend() && haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val repeatJob = scope.launch {
                    delay(420)
                    while (isActive) {
                        onSend()
                        delay(150)
                    }
                }
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                repeatJob.cancel()
            }
        }
    )
}

@Composable
private fun RemoteStatusCard(state: RemoteControllerState, onOpenPairing: () -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        contentPadding = PaddingValues(S.lg)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(S.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                Text(
                    when (state.status) {
                        RemoteStatus.CONNECTED -> "Connected to ${state.desktopName}"
                        RemoteStatus.CONNECTING, RemoteStatus.AUTHENTICATING -> "Connecting to ${state.serverAddress}"
                        RemoteStatus.RECONNECTING -> "Reconnecting to ${state.serverAddress}"
                        RemoteStatus.DISCOVERING -> "Searching for receivers"
                        RemoteStatus.ERROR -> "Connection needs attention"
                        RemoteStatus.OFFLINE -> "Not connected"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = C.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.tls) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(R.xs))
                            .background(C.accentSoft)
                            .border(1.dp, C.accent.copy(alpha = 0.4f), RoundedCornerShape(R.xs))
                            .padding(horizontal = S.sm, vertical = S.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(S.xxs)
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = C.accentBright, modifier = Modifier.size(12.dp))
                        Text("TLS", style = MaterialTheme.typography.labelSmall, color = C.accentBright)
                    }
                }
            }
            Text(
                buildString {
                    append(state.serverAddress.ifBlank { "No receiver paired" })
                    if (state.serverVersion.isNotBlank()) append(" · v").append(state.serverVersion)
                    if (state.authMode.isNotBlank()) append(" · ").append(state.authMode.uppercase())
                },
                style = MaterialTheme.typography.bodySmall,
                color = C.textMuted
            )
            state.target?.let { target ->
                HorizontalDivider(color = C.divider)
                Text(
                    if (target.detected) {
                        "Foreground: ${target.title.ifBlank { target.process.ifBlank { "Desktop" } }}" +
                            if (target.minimized) " (minimized)" else ""
                    } else "Foreground target: not detected",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (target.detected) C.textSecondary else C.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (target.process.isNotBlank()) {
                    Text(target.process, style = MaterialTheme.typography.labelSmall, color = C.textMuted)
                }
            }
            if (!state.isConnected) {
                Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                    RemoteActionButton(
                        label = if (state.lastErrorCode != null) "Fix connection" else "Pair / connect",
                        emphasized = true,
                        minHeight = 44.dp,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenPairing
                    )
                    if (state.status == RemoteStatus.RECONNECTING || state.status == RemoteStatus.ERROR) {
                        RemoteActionButton(
                            label = "Retry",
                            minHeight = 44.dp,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenPairing
                        )
                    }
                }
            }
            state.lastError?.let { error ->
                RemoteInfoBanner(error, isError = true)
            }
        }
    }
}

@Composable
private fun RemotePlaybackCard(playback: RemotePlayback?, target: com.mediaremote.app.remote.domain.RemoteTarget?) {
    val p = playback
    RemoteSectionCard(title = "Now playing") {
        if (p == null || !p.hasMedia) {
            Text(
                "No media reported by ${target?.title ?: "the PC"}.",
                style = MaterialTheme.typography.bodySmall,
                color = C.textMuted
            )
        } else {
            Text(
                p.title.ifBlank { "Untitled media" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = C.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (p.subtitle.isNotBlank() || p.chapterTitle.isNotBlank()) {
                Text(
                    listOf(p.subtitle, p.chapterTitle).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val duration = if (p.durationTicks > 0) p.durationTicks / 10_000_000.0 else p.durationSeconds
            val position = if (p.durationTicks > 0) p.positionTicks / 10_000_000.0 else p.positionSeconds
            if (duration > 0) {
                LinearProgressIndicator(
                    progress = { (position / duration).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = C.accent,
                    trackColor = C.surfaceHigh
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatSeconds(position), style = MaterialTheme.typography.labelSmall, color = C.textMuted)
                    Text(formatSeconds(duration), style = MaterialTheme.typography.labelSmall, color = C.textMuted)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(S.md)
            ) {
                Text(
                    when {
                        p.isPlaying -> "Playing"
                        p.isPaused -> "Paused"
                        else -> p.playbackState.replaceFirstChar { it.uppercase() }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = C.accentBright
                )
                Spacer(Modifier.width(S.xs))
                Text(
                    if (p.isMuted) "Muted" else "Vol ${p.volume}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = C.textSecondary
                )
            }
        }
    }
}

private fun formatSeconds(value: Double): String {
    val total = value.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

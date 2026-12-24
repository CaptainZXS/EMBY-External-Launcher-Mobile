package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.controller.RemoteStatus
import com.mediaremote.app.remote.domain.RemoteAddressParseResult
import com.mediaremote.app.remote.domain.RemoteAddressParser
import com.mediaremote.app.remote.domain.RemoteDiscovery
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

@Composable
internal fun RemotePairingScreen(
    vm: RemoteControllerViewModel = viewModel(),
    state: RemoteControllerState,
    onBack: () -> Unit,
    onOpenQrScanner: () -> Unit
) {
    val discovered by vm.discovered.collectAsStateWithLifecycle()
    val discovering by vm.discovering.collectAsStateWithLifecycle()

    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(RemoteProtocol.DEFAULT_PORT.toString()) }
    var pin by remember { mutableStateOf("") }
    var useTls by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var embyUsername by remember { mutableStateOf("") }
    var embyPassword by remember { mutableStateOf("") }
    var embyServerUrl by remember { mutableStateOf("") }
    var embyError by remember { mutableStateOf<String?>(null) }
    var selectedReceiver by remember { mutableStateOf<RemoteDiscovery?>(null) }
    val pinFocus = remember { FocusRequester() }

    val connected = state.status == RemoteStatus.CONNECTED
    val busy = state.status == RemoteStatus.CONNECTING || state.status == RemoteStatus.AUTHENTICATING
    val reconnecting = state.status == RemoteStatus.RECONNECTING
    val errored = state.status == RemoteStatus.ERROR
    val showPairingOptions = !connected && !busy

    LaunchedEffect(state.serverAddress, state.tls) {
        if (host.isNotBlank() || state.serverAddress.isBlank()) return@LaunchedEffect
        when (val parsed = RemoteAddressParser.parse(state.serverAddress, "", state.tls)) {
            is RemoteAddressParseResult.Valid -> {
                host = parsed.address.host
                port = parsed.address.port.toString()
                useTls = parsed.address.tls
            }
            is RemoteAddressParseResult.Invalid -> Unit
        }
    }

    LaunchedEffect(connected, busy) {
        if (connected) {
            vm.stopDiscovery()
        } else if (!busy) {
            vm.startDiscovery()
        }
    }
    DisposableEffect(vm) {
        onDispose { vm.stopDiscovery() }
    }

    LaunchedEffect(selectedReceiver?.id) {
        if (selectedReceiver != null) {
            try { pinFocus.requestFocus() } catch (_: Exception) { }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(C.background)
            .statusBarsPadding()
            .padding(horizontal = S.screenHorizontal),
        contentPadding = PaddingValues(bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(S.lg)
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = S.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Connect to your PC",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = C.textPrimary
                    )
                    Text(
                        "Discover a PC on your network, scan its desktop QR code, or enter its address and 8-digit PIN.",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted
                    )
                }
            }
        }

        if (connected) {
            item(key = "connected") {
                ConnectedPcCard(
                    state = state,
                    onReconnect = { vm.reconnectNow() },
                    onDisconnect = { vm.disconnect() },
                    onLogout = { vm.logout() }
                )
            }
        } else if (busy) {
            item(key = "pairing-progress") {
                PairingProgressCard(
                    state = state,
                    onCancel = { vm.disconnect() }
                )
            }
        } else {
            if (reconnecting) {
                item(key = "connection-lost") {
                    ConnectionLostCard(
                        state = state,
                        onReconnect = { vm.reconnectNow() },
                        onDisconnect = { vm.disconnect() }
                    )
                }
            }
            if (errored && state.pendingTofu == null) {
                item(key = "connection-error") {
                    ConnectionErrorCard(
                        state = state,
                        onRetry = { vm.reconnectNow() },
                        onDisconnect = { vm.disconnect() }
                    )
                }
            } else if (state.lastError != null && state.pendingTofu == null && !reconnecting && !errored) {
                item(key = "error-banner") {
                    RemoteInfoBanner(
                        RemoteErrorMessages.text(state.lastErrorCode, state.lastError),
                        isError = true
                    )
                }
            }

            if (showPairingOptions && state.pendingTofu == null) {
                item(key = "discovery") {
                    ScanForPcsCard(
                        discovered = discovered,
                        discovering = discovering,
                        selectedId = selectedReceiver?.id,
                        onSelect = { receiver ->
                            selectedReceiver = receiver
                            host = receiver.host
                            port = receiver.port.toString()
                            useTls = receiver.tls
                            formError = null
                        },
                        onScan = { vm.startDiscovery() },
                        onCancel = { vm.stopDiscovery() }
                    )
                }

                item(key = "qr") {
                    RemoteSectionCard(
                        title = "Scan QR Code",
                        subtitle = "Uses the actual Windows desktop pairing QR (address, port, scheme, TLS fingerprint and PIN)."
                    ) {
                        RemoteActionButton(
                            label = "Scan QR Code",
                            icon = Icons.Rounded.QrCodeScanner,
                            emphasized = true,
                            onClick = onOpenQrScanner
                        )
                        Text(
                            "Camera permission is requested when the scanner opens. The QR must contain EMBY receiver pairing JSON, not a plain URL.",
                            style = MaterialTheme.typography.bodySmall,
                            color = C.textMuted
                        )
                    }
                }

                item(key = "manual") {
                    val selected = selectedReceiver
                    RemoteSectionCard(
                        title = "Enter PIN Manually",
                        subtitle = "Enter the PC address, port and the 8-digit PIN shown in desktop Settings → Remote Controls."
                    ) {
                        if (selected != null) {
                            Text(
                                "Selected PC: ${selected.name.ifBlank { selected.host }} · ${selected.host}:${selected.port}" +
                                    if (selected.tls) " · TLS" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = C.accentBright
                            )
                        }
                        OutlinedTextField(
                            value = host,
                            onValueChange = { value ->
                                host = value
                                formError = null
                                if (selectedReceiver != null && value.trim() != selectedReceiver?.host) {
                                    selectedReceiver = null
                                }
                            },
                            label = { Text("PC address") },
                            placeholder = { Text("192.168.1.42 or https://192.168.1.42:8765") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = remoteTextFieldColors()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                            OutlinedTextField(
                                value = port,
                                onValueChange = { value ->
                                    port = value.filter(Char::isDigit).take(5)
                                    formError = null
                                    if (selectedReceiver != null &&
                                        port.toIntOrNull() != selectedReceiver?.port
                                    ) {
                                        selectedReceiver = null
                                    }
                                },
                                label = { Text("Port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = remoteTextFieldColors()
                            )
                            OutlinedTextField(
                                value = pin,
                                onValueChange = { value ->
                                    pin = value.filter(Char::isDigit).take(8)
                                    formError = null
                                },
                                label = { Text("8-digit PIN") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.weight(1.4f).focusRequester(pinFocus),
                                colors = remoteTextFieldColors()
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(S.sm)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Use TLS (wss)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = C.textPrimary
                                )
                                Text(
                                    "Required for desktop LAN access; the self-signed certificate fingerprint is verified with TOFU.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = C.textMuted
                                )
                            }
                            Switch(
                                checked = useTls,
                                onCheckedChange = { useTls = it; formError = null }
                            )
                        }
                        formError?.let { RemoteInfoBanner(it, isError = true) }
                        RemoteActionButton(
                            label = if (selected != null) {
                                "Pair with ${selected.name.ifBlank { selected.host }}"
                            } else {
                                "Connect with PIN"
                            },
                            emphasized = true,
                            onClick = {
                                when (val parsed = RemoteAddressParser.parse(host, port, useTls)) {
                                    is RemoteAddressParseResult.Invalid -> formError = parsed.message
                                    is RemoteAddressParseResult.Valid -> {
                                        val pinError = RemoteAddressParser.validatePin(pin)
                                        if (pinError != null) {
                                            formError = pinError
                                        } else {
                                            formError = null
                                            vm.stopDiscovery()
                                            vm.connect(
                                                RemoteConnectionTarget(
                                                    host = parsed.address.host,
                                                    port = parsed.address.port,
                                                    tls = parsed.address.tls,
                                                    pin = pin.trim(),
                                                    displayName = selected?.name.orEmpty(),
                                                    authModes = selected?.auth.orEmpty()
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        )
                    }
                }

                item(key = "emby") {
                    RemoteSectionCard(
                        title = "Sign in with Emby",
                        subtitle = "Authenticate with your Emby account when PIN pairing is disabled on the PC. Your password is never stored."
                    ) {
                        OutlinedTextField(
                            value = embyUsername,
                            onValueChange = { embyUsername = it; embyError = null },
                            label = { Text("Emby username") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = remoteTextFieldColors()
                        )
                        OutlinedTextField(
                            value = embyPassword,
                            onValueChange = { embyPassword = it; embyError = null },
                            label = { Text("Emby password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = remoteTextFieldColors()
                        )
                        OutlinedTextField(
                            value = embyServerUrl,
                            onValueChange = { embyServerUrl = it; embyError = null },
                            label = { Text("Emby server URL (optional)") },
                            placeholder = { Text("http://192.168.1.10:8096") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = remoteTextFieldColors()
                        )
                        embyError?.let { RemoteInfoBanner(it, isError = true) }
                        RemoteActionButton(
                            label = "Sign in with Emby",
                            onClick = {
                                when (val parsed = RemoteAddressParser.parse(host, port, useTls)) {
                                    is RemoteAddressParseResult.Invalid -> embyError = parsed.message
                                    is RemoteAddressParseResult.Valid -> {
                                        if (embyUsername.isBlank() || embyPassword.isEmpty()) {
                                            embyError = "Enter your Emby username and password."
                                        } else {
                                            embyError = null
                                            vm.stopDiscovery()
                                            vm.connect(
                                                RemoteConnectionTarget(
                                                    host = parsed.address.host,
                                                    port = parsed.address.port,
                                                    tls = parsed.address.tls,
                                                    displayName = selectedReceiver?.name.orEmpty(),
                                                    authModes = selectedReceiver?.auth.orEmpty(),
                                                    embyServerUrl = embyServerUrl.trim(),
                                                    username = embyUsername.trim(),
                                                    password = embyPassword
                                                )
                                            )
                                            embyPassword = ""
                                        }
                                    }
                                }
                            }
                        )
                    }
                }

                if (state.hasSavedPin || state.hasSavedToken) {
                    item(key = "saved-session") {
                        SavedPcCard(
                            state = state,
                            onReconnect = { vm.reconnectNow() },
                            onForget = { vm.logout() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedPcCard(
    state: RemoteControllerState,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onLogout: () -> Unit
) {
    RemoteSectionCard(title = "Connected") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.md)) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(C.accentSoft, RoundedCornerShape(R.md)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = C.accentBright, modifier = Modifier.size(24.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    state.desktopName.ifBlank { "Connected PC" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = C.textPrimary,
                    maxLines = 1
                )
                Text(
                    buildString {
                        append(state.serverAddress.ifBlank { "Remote receiver" })
                        if (state.serverVersion.isNotBlank()) append(" · v").append(state.serverVersion)
                        if (state.authMode.isNotBlank()) append(" · ").append(state.authMode.uppercase())
                        if (state.tls) append(" · TLS")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textMuted
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            RemoteActionButton(
                label = "Reconnect",
                icon = Icons.Rounded.Refresh,
                modifier = Modifier.weight(1f),
                onClick = onReconnect
            )
            RemoteActionButton(
                label = "Disconnect",
                modifier = Modifier.weight(1f),
                onClick = onDisconnect
            )
        }
        RemoteActionButton(label = "Log out on PC", onClick = onLogout)
        Text(
            "Remote controls stay enabled after authentication. Disconnect stops this session without deleting the saved PC.",
            style = MaterialTheme.typography.bodySmall,
            color = C.textMuted
        )
    }
}

@Composable
private fun PairingProgressCard(
    state: RemoteControllerState,
    onCancel: () -> Unit
) {
    val authenticating = state.status == RemoteStatus.AUTHENTICATING
    RemoteSectionCard(
        title = if (authenticating) "Pairing with PC" else "Connecting to PC",
        subtitle = state.serverAddress.ifBlank { state.serverName }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.md)) {
            CircularProgressIndicator(
                color = C.accent,
                strokeWidth = 3.dp,
                modifier = Modifier.size(28.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (authenticating) "Authenticating pairing PIN…" else "Opening WebSocket and waiting for hello…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = C.textPrimary
                )
                Text(
                    "The remote becomes connected only after the receiver returns ready.",
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textMuted
                )
            }
        }
        RemoteActionButton(label = "Cancel", onClick = onCancel)
    }
}

@Composable
private fun ConnectionLostCard(
    state: RemoteControllerState,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    RemoteSectionCard(
        title = "Connection lost",
        subtitle = state.serverAddress.ifBlank { "The PC receiver is unavailable." }
    ) {
        RemoteInfoBanner(
            RemoteErrorMessages.text(state.lastErrorCode, state.lastError)
                .ifBlank { "Connection to the PC was lost." },
            isError = true
        )
        Text(
            "Reconnecting automatically (attempt ${state.reconnectAttempt.coerceAtLeast(1)}). You can retry now or choose another pairing method below.",
            style = MaterialTheme.typography.bodySmall,
            color = C.textSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            RemoteActionButton(
                label = "Reconnect now",
                icon = Icons.Rounded.Refresh,
                emphasized = true,
                modifier = Modifier.weight(1f),
                onClick = onReconnect
            )
            RemoteActionButton(
                label = "Disconnect",
                modifier = Modifier.weight(1f),
                onClick = onDisconnect
            )
        }
    }
}

@Composable
private fun ConnectionErrorCard(
    state: RemoteControllerState,
    onRetry: () -> Unit,
    onDisconnect: () -> Unit
) {
    RemoteSectionCard(
        title = "Connection needs attention",
        subtitle = state.serverAddress.ifBlank { "No active connection" }
    ) {
        RemoteInfoBanner(
            RemoteErrorMessages.text(state.lastErrorCode, state.lastError),
            isError = true
        )
        if (state.serverAddress.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                RemoteActionButton(
                    label = "Try again",
                    icon = Icons.Rounded.Refresh,
                    emphasized = true,
                    modifier = Modifier.weight(1f),
                    onClick = onRetry
                )
                RemoteActionButton(
                    label = "Disconnect",
                    modifier = Modifier.weight(1f),
                    onClick = onDisconnect
                )
            }
        }
        Text(
            "Pairing options are available below — scan for PCs, scan the desktop QR code, or enter the address and PIN manually.",
            style = MaterialTheme.typography.bodySmall,
            color = C.textMuted
        )
    }
}

@Composable
private fun ScanForPcsCard(
    discovered: List<RemoteDiscovery>,
    discovering: Boolean,
    selectedId: String?,
    onSelect: (RemoteDiscovery) -> Unit,
    onScan: () -> Unit,
    onCancel: () -> Unit
) {
    RemoteSectionCard(
        title = "Scan for PCs",
        subtitle = "Real UDP discovery: \"${RemoteProtocol.DISCOVERY_PROBE}\" on port ${RemoteProtocol.DEFAULT_PORT}."
    ) {
        if (discovering) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(S.md)
            ) {
                CircularProgressIndicator(
                    color = C.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Searching for PCs on your network…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = C.textPrimary
                    )
                    Text(
                        "Make sure Remote Control is running on the Windows PC and both devices are on the same network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted
                    )
                }
            }
            RemoteActionButton(label = "Cancel scan", onClick = onCancel)
        } else if (discovered.isEmpty()) {
            Text(
                "No PCs found yet. Check that the desktop launcher is open with Remote Control enabled, then scan again.",
                style = MaterialTheme.typography.bodySmall,
                color = C.textSecondary
            )
            RemoteActionButton(
                label = "Scan for PCs",
                icon = Icons.Rounded.Refresh,
                onClick = onScan
            )
        } else {
            Text(
                if (discovered.size == 1) "1 PC found — tap it, then enter its pairing PIN."
                else "${discovered.size} PCs found — tap one, then enter its pairing PIN.",
                style = MaterialTheme.typography.bodySmall,
                color = C.accentBright
            )
            discovered.forEach { receiver ->
                DiscoveredPcCard(
                    receiver = receiver,
                    selected = receiver.id == selectedId,
                    onSelect = { onSelect(receiver) }
                )
            }
            RemoteActionButton(
                label = "Scan again",
                icon = Icons.Rounded.Refresh,
                onClick = onScan
            )
        }
    }
}

@Composable
private fun DiscoveredPcCard(
    receiver: RemoteDiscovery,
    selected: Boolean,
    onSelect: () -> Unit
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(R.lg),
        onClick = onSelect,
        onClickLabel = "Select ${receiver.name}",
        borderColor = if (selected) C.accent else null,
        contentPadding = PaddingValues(S.md)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(S.md)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(C.accentSoft, RoundedCornerShape(R.sm)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.Tv,
                    contentDescription = null,
                    tint = C.accentBright,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    receiver.name.ifBlank { "Windows PC" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = C.textPrimary,
                    maxLines = 1
                )
                Text(
                    buildString {
                        append(RemoteProtocol.formatHost(receiver.host)).append(':').append(receiver.port)
                        if (receiver.version.isNotBlank()) append(" · v").append(receiver.version)
                        if (receiver.auth.isNotEmpty()) append(" · ").append(receiver.auth.joinToString("/"))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textMuted,
                    maxLines = 2
                )
            }
            if (receiver.tls) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = "TLS",
                        tint = C.accentBright,
                        modifier = Modifier.size(14.dp)
                    )
                    Text("TLS", style = MaterialTheme.typography.labelSmall, color = C.accentBright)
                }
            }
            Text(
                if (selected) "Selected" else "Online",
                style = MaterialTheme.typography.labelSmall,
                color = C.accentBright
            )
        }
    }
}

@Composable
private fun SavedPcCard(
    state: RemoteControllerState,
    onReconnect: () -> Unit,
    onForget: () -> Unit
) {
    RemoteSectionCard(title = "Saved PC") {
        Text(
            "Receiver: ${state.savedServerName.ifBlank { "Saved receiver" }}\n" +
                "Saved PIN: ${if (state.hasSavedPin) "yes" else "no"} · " +
                "Session token: ${if (state.hasSavedToken) "yes" else "no"}",
            style = MaterialTheme.typography.bodySmall,
            color = C.textSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            RemoteActionButton(
                label = "Reconnect saved PC",
                icon = Icons.Rounded.Refresh,
                modifier = Modifier.weight(1f),
                onClick = onReconnect
            )
            RemoteActionButton(
                label = "Forget saved PC",
                modifier = Modifier.weight(1f),
                onClick = onForget
            )
        }
    }
}

@Composable
internal fun RemoteTofuDialog(
    serverName: String,
    fingerprint: String,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onReject,
        title = { Text("Verify TLS certificate") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(S.sm)) {
                Text(
                    "Connection to $serverName uses a self-signed certificate. " +
                        "Confirm this SHA-256 fingerprint matches the one shown on the PC before trusting it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textSecondary
                )
                Text(
                    fingerprint,
                    style = MaterialTheme.typography.labelSmall,
                    color = C.accentBright,
                    textAlign = TextAlign.Start
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onAccept) { Text("Trust and connect") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onReject) { Text("Cancel") }
        },
        containerColor = C.surfaceElevated,
        titleContentColor = C.textPrimary,
        textContentColor = C.textSecondary
    )
}

@Composable
internal fun remoteTextFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = C.surfaceElevated,
    unfocusedContainerColor = C.surface,
    focusedTextColor = C.textPrimary,
    unfocusedTextColor = C.textPrimary,
    focusedLabelColor = C.accentBright,
    unfocusedLabelColor = C.textMuted,
    cursorColor = C.accentBright,
    focusedIndicatorColor = C.accent,
    unfocusedIndicatorColor = C.border
)

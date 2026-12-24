package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteControllerState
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
    val discovered by vm.discovered.collectAsState()
    val discovering by vm.discovering.collectAsState()

    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(RemoteProtocol.DEFAULT_PORT.toString()) }
    var pin by remember { mutableStateOf("") }
    var embyExpanded by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var serverUrl by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }
    var embyFormError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(vm) {
        vm.startDiscovery()
        onDispose { vm.stopDiscovery() }
    }

    LaunchedEffect(state.serverAddress) {
        val parts = state.serverAddress.split(':')
        if (parts.size == 2 && host.isBlank()) {
            host = parts[0]
            port = parts[1].toIntOrNull()?.toString() ?: RemoteProtocol.DEFAULT_PORT.toString()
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
        item {
            Row(modifier = Modifier.fillMaxWidth().padding(top = S.md), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Connect to PC", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                    Text("Android discovers and pairs; the Windows receiver only listens.",
                        style = MaterialTheme.typography.bodySmall, color = C.textMuted)
                }
            }
        }

        item {
            RemoteSectionCard(title = "Scan QR code", subtitle = "Encodes /api/pairing-info with address, PIN and TLS fingerprint") {
                RemoteActionButton(
                    label = "Scan receiver QR",
                    icon = Icons.Rounded.QrCodeScanner,
                    emphasized = true,
                    onClick = onOpenQrScanner
                )
            }
        }

        item {
            RemoteSectionCard(
                title = "Automatic LAN discovery",
                subtitle = "UDP probe: \"${RemoteProtocol.DISCOVERY_PROBE}\" on port ${RemoteProtocol.DEFAULT_PORT}"
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                    RemoteActionButton(
                        label = if (discovering) "Searching…" else "Scan again",
                        icon = Icons.Rounded.Refresh,
                        enabled = !discovering,
                        modifier = Modifier.weight(1f),
                        onClick = { vm.startDiscovery() }
                    )
                }
                if (discovered.isEmpty()) {
                    Text(
                        if (discovering) "Listening for receivers on your network…"
                        else "No receivers found. Check that the desktop launcher is running and LAN access is enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted
                    )
                }
            }
        }
        items(discovered, key = { it.id }) { receiver ->
            DiscoveredReceiverCard(
                receiver = receiver,
                pin = pin,
                onConnect = {
                    formError = null
                    vm.connect(RemoteConnectionTarget.fromDiscovery(receiver, pin = pin.trim()))
                }
            )
        }

        item {
            RemoteSectionCard(title = "Manual address & PIN", subtitle = "Use the address and 8-digit PIN shown in desktop Settings → Remote Controls") {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; formError = null },
                    label = { Text("PC address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = remoteTextFieldColors()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it; formError = null },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        colors = remoteTextFieldColors()
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it; formError = null },
                        label = { Text("PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.weight(1.4f),
                        colors = remoteTextFieldColors()
                    )
                }
                formError?.let { RemoteInfoBanner(it, isError = true) }
                RemoteActionButton(
                    label = "Connect with PIN",
                    emphasized = true,
                    onClick = {
                        val parsedPort = port.toIntOrNull()
                        val explicitTls = host.startsWith("https://", true) || host.startsWith("wss://", true)
                        val cleanHost = host.trim()
                            .removePrefix("https://").removePrefix("http://")
                            .removePrefix("wss://").removePrefix("ws://")
                            .trimEnd('/')
                        when {
                            cleanHost.isBlank() -> formError = "Enter the PC address."
                            parsedPort == null || parsedPort !in 1..65535 -> formError = "Enter a port between 1 and 65535."
                            pin.isBlank() -> formError = "Enter the pairing PIN shown by the desktop."
                            else -> {
                                formError = null
                                vm.connect(RemoteConnectionTarget(cleanHost, parsedPort, tls = explicitTls, pin = pin.trim()))
                            }
                        }
                    }
                )
            }
        }

        item {
            RemoteSectionCard(
                title = "Emby account sign-in",
                subtitle = "Validated by the desktop against your configured Emby server. Password is never stored."
            ) {
                RemoteActionButton(
                    label = if (embyExpanded) "Hide Emby sign-in" else "Sign in with Emby",
                    onClick = { embyExpanded = !embyExpanded }
                )
                if (embyExpanded) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Emby username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = remoteTextFieldColors()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = remoteTextFieldColors()
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("Emby server URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = remoteTextFieldColors()
                    )
                    embyFormError?.let { RemoteInfoBanner(it, isError = true) }
                    RemoteActionButton(
                        label = "Authenticate with Emby",
                        emphasized = true,
                        onClick = {
                            if (username.isBlank() || password.isBlank()) {
                                embyFormError = "Enter your Emby username and password."
                            } else {
                                embyFormError = null
                                val parsedPort = port.toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
                                if (host.isNotBlank()) {
                                    vm.connect(
                                        RemoteConnectionTarget(
                                            host = host.trim(),
                                            port = parsedPort,
                                            username = username.trim(),
                                            password = password,
                                            embyServerUrl = serverUrl.trim()
                                        )
                                    )
                                } else {
                                    vm.authenticateWithEmby(username.trim(), password, serverUrl.trim())
                                }
                                password = ""
                            }
                        }
                    )
                }
            }
        }

        if (state.hasSavedPin || state.hasSavedToken) {
            item {
                RemoteSectionCard(title = "Saved session") {
                    Text(
                        "Receiver: ${state.savedServerName}\n" +
                            "Saved PIN: ${if (state.hasSavedPin) "yes" else "no"} · " +
                            "Session token: ${if (state.hasSavedToken) "yes" else "no"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                        RemoteActionButton(
                            label = "Reconnect",
                            modifier = Modifier.weight(1f),
                            onClick = { vm.reconnectNow() }
                        )
                        RemoteActionButton(
                            label = "Disconnect",
                            modifier = Modifier.weight(1f),
                            onClick = { vm.disconnect() }
                        )
                    }
                    RemoteActionButton(label = "Log out on PC", onClick = { vm.logout() })
                }
            }
        }

        if (state.lastError != null && state.pendingTofu == null) {
            item {
                RemoteInfoBanner(
                    RemoteErrorMessages.text(state.lastErrorCode, state.lastError),
                    isError = true
                )
            }
        }
    }
}

@Composable
private fun DiscoveredReceiverCard(
    receiver: RemoteDiscovery,
    pin: String,
    onConnect: () -> Unit
) {
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onConnect),
        level = GlassLevel.CONTROL,
        contentPadding = PaddingValues(S.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.md)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(receiver.name, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = C.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append(receiver.host).append(':').append(receiver.port)
                        if (receiver.version.isNotBlank()) append(" · v").append(receiver.version)
                        if (receiver.auth.isNotEmpty()) append(" · ").append(receiver.auth.joinToString("/"))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textMuted
                )
            }
            if (receiver.tls) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Lock, contentDescription = "TLS", tint = C.accentBright, modifier = Modifier.size(14.dp))
                    Text("TLS", style = MaterialTheme.typography.labelSmall, color = C.accentBright)
                }
            }
            Text(
                if (pin.isBlank()) "Connect" else "Pair",
                style = MaterialTheme.typography.labelMedium,
                color = C.accentBright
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
                    "First connection to $serverName uses a self-signed certificate. " +
                        "Confirm this SHA-256 fingerprint matches the one shown on the PC before trusting it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = C.textSecondary
                )
                Text(
                    fingerprint,
                    style = MaterialTheme.typography.labelSmall,
                    color = C.accentBright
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

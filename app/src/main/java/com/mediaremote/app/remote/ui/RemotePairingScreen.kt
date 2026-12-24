package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteConnectionTarget
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.domain.RemoteAddressParseResult
import com.mediaremote.app.remote.domain.RemoteAddressParser
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemoteProtocol
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.theme.EmbyDesign

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing

@Composable
internal fun RemotePairingScreen(
    vm: RemoteControllerViewModel = viewModel(),
    state: RemoteControllerState,
    onBack: () -> Unit,
    onOpenQrScanner: () -> Unit
) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(RemoteProtocol.DEFAULT_PORT.toString()) }
    var pin by remember { mutableStateOf("") }
    var useTls by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }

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
                    Text("Scan the desktop QR code, or enter the PC address and pairing PIN.",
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
                title = "Manual address & PIN",
                subtitle = "Use the address and 8-digit PIN shown in desktop Settings → Remote Controls"
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; formError = null },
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
                        modifier = Modifier.weight(1.4f),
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
                            "Required for LAN access on the PC (self-signed certificate is verified with TOFU).",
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
                    label = "Connect with PIN",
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
                                    vm.connect(
                                        RemoteConnectionTarget(
                                            host = parsed.address.host,
                                            port = parsed.address.port,
                                            tls = parsed.address.tls,
                                            pin = pin.trim()
                                        )
                                    )
                                }
                            }
                        }
                    }
                )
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

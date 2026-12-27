package com.mediaremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.EmbyServerInfo
import com.mediaremote.app.LauncherViewModel
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.EmbyDesign

/**
 * In-app "Connect to Existing Standalone Server" flow: address entry,
 * automatic local discovery, connection testing + server identification,
 * then the existing sign-in step handles authentication.
 */
@Composable
fun StandaloneConnectScreen(
    viewModel: LauncherViewModel,
    onBack: () -> Unit,
    onServerSelected: () -> Unit
) {
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf("http://127.0.0.1:8098") }

    LaunchedEffect(Unit) { viewModel.discoverStandaloneServers() }
    LaunchedEffect(auth.selectedServer) {
        if (auth.selectedServer != null) onServerSelected()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(EmbyDesign.colors.backgroundElevated, EmbyDesign.colors.background, EmbyDesign.colors.backgroundDeep)
                )
            )
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EmbySecondaryButton(text = "← Back", onClick = onBack, compact = true)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Standalone Server",
                    style = MaterialTheme.typography.titleMedium,
                    color = EmbyDesign.colors.textPrimary
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Connect to an existing standalone media server",
                style = MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Enter the address of a server running on this device or another device on your local network. " +
                    "The connection is tested and identified before you sign in.",
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary
            )
            Spacer(Modifier.height(16.dp))

            Text(
                text = "SERVER ADDRESS",
                style = MaterialTheme.typography.labelSmall,
                color = EmbyDesign.colors.textMuted
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { address = it.take(300) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("http://192.168.0.104:8098", color = EmbyDesign.colors.textMuted) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                    autoCorrect = false
                ),
                keyboardActions = KeyboardActions(onDone = {
                    if (!auth.busy && address.isNotBlank()) viewModel.selectServer(address)
                }),
                colors = fieldColors()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EmbyPrimaryButton(
                    text = if (auth.busy) "Testing connection…" else "Test & Continue",
                    onClick = { viewModel.selectServer(address) },
                    enabled = !auth.busy && address.isNotBlank(),
                    loading = auth.busy,
                    modifier = Modifier.weight(1f)
                )
                EmbySecondaryButton(
                    text = if (auth.standaloneScanning) "Searching…" else "Find local servers",
                    onClick = { viewModel.discoverStandaloneServers() },
                    enabled = !auth.standaloneScanning && !auth.busy,
                    modifier = Modifier.weight(1f)
                )
            }
            if (auth.standaloneScanning) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(4.dp)),
                    color = EmbyDesign.colors.accent,
                    trackColor = EmbyDesign.colors.surfaceElevated
                )
            }

            if (auth.error.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = EmbyDesign.colors.error.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, EmbyDesign.colors.error)
                ) {
                    Text(
                        text = auth.error,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.error
                    )
                }
            }

            if (auth.standaloneServers.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = "DISCOVERED STANDALONE SERVERS",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmbyDesign.colors.textMuted
                )
                Spacer(Modifier.height(8.dp))
                auth.standaloneServers.forEach { server ->
                    StandaloneServerCard(server, enabled = !auth.busy) {
                        viewModel.selectServer(server.url)
                    }
                }
            } else if (!auth.standaloneScanning && auth.standaloneMessage.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = auth.standaloneMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted
                )
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun StandaloneServerCard(server: EmbyServerInfo, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clickable(enabled = enabled, onClick = onClick),
        color = EmbyDesign.colors.surface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, EmbyDesign.colors.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1
                )
                Text(
                    text = server.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1
                )
                Text(
                    text = server.serverTypeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = EmbyDesign.colors.accent
                )
            }
            if (enabled) {
                Text(
                    text = "Connect →",
                    style = MaterialTheme.typography.labelMedium,
                    color = EmbyDesign.colors.accent
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp,
                    color = EmbyDesign.colors.accent)
            }
        }
    }
}

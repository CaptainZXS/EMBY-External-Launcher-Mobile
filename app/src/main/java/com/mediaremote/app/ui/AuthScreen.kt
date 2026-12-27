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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.AuthUiState
import com.mediaremote.app.EmbyProfile
import com.mediaremote.app.EmbyServerInfo
import com.mediaremote.app.LauncherViewModel
import com.mediaremote.app.SessionState
import com.mediaremote.app.ui.design.BrandMark
import com.mediaremote.app.ui.design.EmbyGhostButton
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign

@Composable
fun AuthScreen(
    viewModel: LauncherViewModel,
    onOpenRemote: () -> Unit,
    onCreateServer: () -> Unit,
    onExportCredentials: () -> Unit = {},
    onImportCredentials: () -> Unit = {}
) {
    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    val profiles = when (val state = sessionState) {
        is SessionState.NoSession -> state.profiles
        is SessionState.Expired -> state.profiles
        else -> emptyList()
    }
    val expired = sessionState as? SessionState.Expired
    var showStandaloneConnect by remember { mutableStateOf(false) }

    if (showStandaloneConnect && auth.selectedServer == null) {
        StandaloneConnectScreen(
            viewModel = viewModel,
            onBack = { showStandaloneConnect = false },
            onServerSelected = { showStandaloneConnect = false }
        )
        return
    }

    LaunchedEffect(Unit) { viewModel.startDiscovery() }
    LaunchedEffect(expired?.profile?.key) {
        expired?.profile?.let { profile ->
            if (auth.selectedServer == null) viewModel.prepareReauth(profile)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        EmbyDesign.colors.backgroundElevated,
                        EmbyDesign.colors.background,
                        EmbyDesign.colors.backgroundDeep
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp)
        ) {
            BrandHeader()
            Spacer(Modifier.height(26.dp))
            if (expired != null && auth.error.isBlank()) {
                InlineMessage(
                    text = expired.message.ifBlank {
                        "Your Emby session expired. Sign in again to continue."
                    },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
            val selected = auth.selectedServer
            if (selected == null) {
                ServerSelectionContent(
                    auth = auth,
                    profiles = profiles,
                    expiredProfile = expired?.profile,
                    onSelectServer = { viewModel.selectServer(it) },
                    onRetryDiscovery = { viewModel.startDiscovery(force = true) },
                    onChooseProfile = { viewModel.chooseProfile(it) },
                    onCreateServer = onCreateServer,
                    onConnectStandalone = { showStandaloneConnect = true }
                )
            } else {
                SignInContent(
                    server = selected,
                    auth = auth,
                    onChangeServer = { viewModel.clearSelectedServer() },
                    rememberMe = auth.rememberMe,
                    onRememberMeChange = { viewModel.setRememberMe(it) },
                    onSubmit = { username, password -> viewModel.login(username, password) }
                )
            }
            Spacer(Modifier.height(18.dp))
            CredentialTransferActions(
                onExport = onExportCredentials,
                onImport = onImportCredentials,
                enabled = !auth.busy
            )
            Spacer(Modifier.height(26.dp))
            HorizontalDivider(color = EmbyDesign.colors.border)
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Remote control is separate",
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.textPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Control your Windows EMBY External Launcher with its PIN — no Emby account needed.",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary
            )
            Spacer(Modifier.height(12.dp))
            RemoteConnectButton(onClick = onOpenRemote, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BrandMark(size = 46.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "EMBY EXTERNAL LAUNCHER",
                style = MaterialTheme.typography.titleLarge,
                letterSpacing = 1.4.sp,
                color = EmbyDesign.colors.textPrimary
            )
            Text(
                text = "Your media, cinematically on Android",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary
            )
        }
    }
}

@Composable
private fun InlineMessage(text: String, modifier: Modifier = Modifier) {
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.warning
        )
    }
}

@Composable
private fun ErrorCard(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.error
        )
    }
}

@Composable
private fun ServerSelectionContent(
    auth: AuthUiState,
    profiles: List<EmbyProfile>,
    expiredProfile: EmbyProfile?,
    onSelectServer: (String) -> Unit,
    onRetryDiscovery: () -> Unit,
    onChooseProfile: (EmbyProfile) -> Unit,
    onCreateServer: () -> Unit,
    onConnectStandalone: () -> Unit = {}
) {
    var manualUrl by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current

    Text(
        text = "Connect to your Emby server",
        style = MaterialTheme.typography.headlineSmall,
        color = EmbyDesign.colors.textPrimary
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = "Pick a server on your network or enter its address. You stay signed in until you choose to log out.",
        style = MaterialTheme.typography.bodyMedium,
        color = EmbyDesign.colors.textSecondary
    )
    Spacer(Modifier.height(18.dp))

    SectionLabelRow(
        title = "Discovered servers",
        actionLabel = if (auth.discovering) null else "Scan again",
        onAction = onRetryDiscovery,
        actionEnabled = !auth.busy
    )
    Spacer(Modifier.height(8.dp))
    if (auth.discovering) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = EmbyDesign.colors.accent,
            trackColor = EmbyDesign.colors.surfaceElevated
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Searching your local network for Emby servers…",
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textSecondary
        )
    } else if (auth.discoveredServers.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            auth.discoveredServers.forEach { server ->
                ServerCard(server = server, enabled = !auth.busy) {
                    onSelectServer(server.url)
                }
            }
        }
    } else if (auth.discoveryMessage.isNotBlank()) {
        Text(
            text = auth.discoveryMessage,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textMuted
        )
    }
    Spacer(Modifier.height(18.dp))

    Text(
        text = "OR ENTER THE ADDRESS",
        style = MaterialTheme.typography.labelSmall,
        letterSpacing = 1.sp,
        color = EmbyDesign.colors.textMuted
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = manualUrl,
        onValueChange = { manualUrl = it.take(300) },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("http://192.168.0.104:8096", color = EmbyDesign.colors.textMuted) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
            autoCorrect = false
        ),
        keyboardActions = KeyboardActions(onDone = {
            focus.clearFocus()
            onSelectServer(manualUrl)
        }),
        colors = fieldColors()
    )
    Spacer(Modifier.height(10.dp))
    EmbyPrimaryButton(
        text = if (auth.busy) "Checking server…" else "Continue",
        onClick = {
            focus.clearFocus()
            onSelectServer(manualUrl)
        },
        enabled = !auth.busy && manualUrl.isNotBlank(),
        loading = auth.busy,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        EmbyPrimaryButton(
            text = "Create New Server",
            onClick = onCreateServer,
            enabled = !auth.busy,
            modifier = Modifier.weight(1f)
        )
        EmbySecondaryButton(
            text = "Connect Standalone Server",
            onClick = onConnectStandalone,
            enabled = !auth.busy,
            modifier = Modifier.weight(1f)
        )
    }
    Text(
        text = "Create a server on this device, or connect to an existing standalone media server on your network. " +
            "Manual Emby server connection remains available above.",
        style = MaterialTheme.typography.bodySmall,
        color = EmbyDesign.colors.textMuted
    )

    if (profiles.isNotEmpty()) {
        Spacer(Modifier.height(22.dp))
        Text(
            text = "SAVED SERVERS",
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 1.sp,
            color = EmbyDesign.colors.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            profiles.forEach { profile ->
                ProfileCard(
                    profile = profile,
                    isExpired = expiredProfile?.key == profile.key,
                    enabled = !auth.busy,
                    onClick = { onChooseProfile(profile) }
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    ErrorCard(auth.error)
}

@Composable
private fun SignInContent(
    server: EmbyServerInfo,
    auth: AuthUiState,
    onChangeServer: () -> Unit,
    rememberMe: Boolean,
    onRememberMeChange: (Boolean) -> Unit,
    onSubmit: (String, String) -> Unit
) {
    var username by rememberSaveable(server.url) { mutableStateOf(auth.prefillUsername) }
    var password by rememberSaveable(server.url) { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    LaunchedEffect(auth.prefillUsername) {
        if (username.isBlank() && auth.prefillUsername.isNotBlank()) {
            username = auth.prefillUsername
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Sign in to ${server.serverTypeLabel}",
            style = MaterialTheme.typography.headlineSmall,
            color = EmbyDesign.colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onChangeServer, enabled = !auth.busy) {
            Text("Change server", color = EmbyDesign.colors.accent)
        }
    }
    Spacer(Modifier.height(10.dp))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = EmbyDesign.colors.surface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, EmbyDesign.colors.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmbyDesign.colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name.ifBlank { "Emby server" },
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = server.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    Spacer(Modifier.height(18.dp))
    OutlinedTextField(
        value = username,
        onValueChange = { username = it.take(128) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Emby username") },
        leadingIcon = {
            Icon(Icons.Rounded.Person, contentDescription = null, tint = EmbyDesign.colors.textMuted)
        },
        singleLine = true,
        enabled = !auth.busy,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Next,
            autoCorrect = false
        ),
        colors = fieldColors()
    )
    Spacer(Modifier.height(10.dp))
    OutlinedTextField(
        value = password,
        onValueChange = { password = it.take(256) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Password") },
        leadingIcon = {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = EmbyDesign.colors.textMuted)
        },
        trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (showPassword) "Hide password" else "Show password",
                    tint = EmbyDesign.colors.textSecondary
                )
            }
        },
        singleLine = true,
        enabled = !auth.busy,
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = {
            focus.clearFocus()
            if (!auth.busy) onSubmit(username, password)
        }),
        colors = fieldColors()
    )
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !auth.busy) { onRememberMeChange(!rememberMe) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = rememberMe,
            onCheckedChange = onRememberMeChange,
            enabled = !auth.busy,
            colors = CheckboxDefaults.colors(
                checkedColor = EmbyDesign.colors.accent,
                uncheckedColor = EmbyDesign.colors.textSecondary,
                checkmarkColor = EmbyDesign.colors.onAccent
            )
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = "Remember me",
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.textPrimary
            )
            Text(
                text = "Securely save your username and password so the account can be restored automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary
            )
        }
    }
    ErrorCard(auth.error)
    Spacer(Modifier.height(10.dp))
    EmbyPrimaryButton(
        text = if (auth.busy) "Signing in…" else "Sign in",
        onClick = {
            focus.clearFocus()
            onSubmit(username, password)
        },
        enabled = !auth.busy,
        loading = auth.busy,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = "Your session is stored with Android Keystore encryption and restored automatically when you reopen the app. You stay signed in until you choose Log out.",
        style = MaterialTheme.typography.bodySmall,
        color = EmbyDesign.colors.textMuted
    )
}

@Composable
private fun CredentialTransferActions(
    onExport: () -> Unit,
    onImport: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "TRANSFER ACCOUNTS",
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 1.sp,
            color = EmbyDesign.colors.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onExport, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("Export Credentials", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = onImport, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("Import Credentials", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Encrypted with a passphrase you choose. Never exports plaintext passwords or tokens.",
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textMuted
        )
    }
}

@Composable
private fun SectionLabelRow(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
    actionEnabled: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = EmbyDesign.colors.textPrimary
        )
        if (actionLabel != null) {
            EmbyGhostButton(
                text = actionLabel,
                onClick = onAction,
                enabled = actionEnabled
            )
        }
    }
}

@Composable
private fun ServerCard(server: EmbyServerInfo, enabled: Boolean, onClick: () -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        onClick = if (enabled) onClick else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(EmbyDesign.colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = server.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "Connect",
                style = MaterialTheme.typography.labelLarge,
                color = EmbyDesign.colors.accent
            )
        }
    }
}

@Composable
private fun ProfileCard(
    profile: EmbyProfile,
    isExpired: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        onClick = if (enabled) onClick else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.serverName.ifBlank { EmbyProfile.hostOf(profile.serverUrl) },
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        if (profile.userName.isNotBlank()) append(profile.userName).append(" · ")
                        append(profile.serverUrl)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (isExpired) "Sign in again" else if (profile.hasSession) "Switch" else "Sign in",
                style = MaterialTheme.typography.labelLarge,
                color = if (isExpired) EmbyDesign.colors.warning else EmbyDesign.colors.accent
            )
        }
    }
}

@Composable
fun fieldColors(): androidx.compose.material3.TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = EmbyDesign.colors.textPrimary,
    unfocusedTextColor = EmbyDesign.colors.textPrimary,
    focusedContainerColor = EmbyDesign.colors.surface,
    unfocusedContainerColor = EmbyDesign.colors.surface,
    disabledContainerColor = EmbyDesign.colors.surface,
    cursorColor = EmbyDesign.colors.accent,
    focusedBorderColor = EmbyDesign.colors.accent,
    unfocusedBorderColor = EmbyDesign.colors.border,
    focusedLabelColor = EmbyDesign.colors.accentBright,
    unfocusedLabelColor = EmbyDesign.colors.textSecondary,
    focusedPlaceholderColor = EmbyDesign.colors.textMuted,
    unfocusedPlaceholderColor = EmbyDesign.colors.textMuted
)

@Composable
fun primaryButtonColors() = ButtonDefaults.buttonColors(
    containerColor = EmbyDesign.colors.accent,
    contentColor = Color(0xFF04140A),
    disabledContainerColor = EmbyDesign.colors.accentDeep,
    disabledContentColor = Color(0x9904140A)
)

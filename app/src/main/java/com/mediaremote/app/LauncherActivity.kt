package com.mediaremote.app

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mediaremote.app.remote.ui.RemoteControllerActivity
import com.mediaremote.app.ui.AuthScreen
import com.mediaremote.app.ui.CustomizeHomeScreen
import com.mediaremote.app.ui.DetailsScreen
import com.mediaremote.app.ui.HomeScreen
import com.mediaremote.app.ui.LauncherEmptyState
import com.mediaremote.app.ui.LauncherErrorState
import com.mediaremote.app.ui.LauncherLoading
import com.mediaremote.app.ui.LibrariesScreen
import com.mediaremote.app.ui.LibraryRouteScreen
import com.mediaremote.app.ui.OfflineCachedHomeContent
import com.mediaremote.app.ui.OfflineLibraryScreen
import com.mediaremote.app.ui.SearchScreen
import com.mediaremote.app.ui.SettingsScreen
import com.mediaremote.app.ui.ShortsScreen
import com.mediaremote.app.ui.appViewModel
import com.mediaremote.app.ui.findActivity
import com.mediaremote.app.ui.design.EmbyFloatingNavBar
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyNavItem
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbyProfileDialog
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.EmbySidebarContent
import com.mediaremote.app.ui.design.EmbyTopBar
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyInsets
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import kotlinx.coroutines.launch
import org.json.JSONArray

class LauncherActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep the edge-to-edge content clean instead of drawing an
            // enforced system contrast scrim over the launcher/player.
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContent {
            EmbyLauncherTheme {
                LauncherRoot()
            }
        }
    }
}

private object Routes {
    const val HOME = NavCustomizationRules.ROUTE_HOME
    const val LIBRARIES = NavCustomizationRules.ROUTE_LIBRARIES
    const val SETTINGS = NavCustomizationRules.ROUTE_SETTINGS
    const val SHORTS = NavCustomizationRules.ROUTE_SHORTS
    const val HORIZONTAL = NavCustomizationRules.ROUTE_HORIZONTAL
    const val CUSTOMIZE_HOME = "customize-home"
    const val SEARCH = "search"
    const val SERVER_DASHBOARD = "standalone-server-dashboard"
    const val OFFLINE = "offline"
    const val DETAILS_PATTERN = "details/{itemId}"
    const val LIBRARY_PATTERN = NavCustomizationRules.ROUTE_LIBRARY_PATTERN

    fun details(itemId: String): String = "details/${android.net.Uri.encode(itemId)}"

    fun library(view: EmbyItem): String =
        NavCustomizationRules.libraryRoute(view.id, view.name, view.collectionType)

    fun libraryFolder(viewId: String, parentId: String, title: String, collectionType: String): String =
        NavCustomizationRules.libraryRoute(viewId, title, collectionType, parentId)
}

private fun startRemote(context: Context) {
    try {
        context.startActivity(
            Intent(context, RemoteControllerActivity::class.java)
        )
    } catch (e: Exception) {
        Toast.makeText(context, "Could not open Remote Control: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

private fun startPlayback(context: Context, itemId: String, queue: List<String>, title: String) {
    try {
        val ids = JSONArray().apply { queue.forEach { put(it) } }
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_ITEM_ID, itemId)
            putExtra(PlayerActivity.EXTRA_QUEUE_IDS, ids.toString())
            putExtra(PlayerActivity.EXTRA_TITLE, title)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "Could not start playback: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

private fun startLocalPlayback(context: Context, uri: String, itemId: String, title: String, resumeTicks: Long) {
    try {
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_LOCAL_URI, uri)
            putExtra(PlayerActivity.EXTRA_ITEM_ID, itemId)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, resumeTicks.coerceAtLeast(0L) / 10_000L)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "Could not play this local file: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun LauncherRoot(launcher: LauncherViewModel = viewModel()) {
    val sessionState by launcher.sessionState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openRemote = remember(context) { { startRemote(context) } }
    val lifecycleOwner = LocalLifecycleOwner.current

    // Passphrase-protected credential transfer (SAF file picker + encrypted payload).
    var pendingExport by remember { mutableStateOf<CredentialSnapshot?>(null) }
    var pendingImportText by remember { mutableStateOf<String?>(null) }
    var transferPassphrase by remember { mutableStateOf("") }
    var transferPassphraseForExport by remember { mutableStateOf("") }
    var transferError by remember { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val snapshot = pendingExport
        val passphrase = transferPassphraseForExport
        pendingExport = null
        transferPassphraseForExport = ""
        transferPassphrase = ""
        transferError = ""
        if (uri == null || snapshot == null) return@rememberLauncherForActivityResult
        try {
            val encrypted = CredentialTransfer.export(snapshot, passphrase)
            context.contentResolver.openOutputStream(uri)?.use {
                it.write(encrypted.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Could not open the selected file.")
            Toast.makeText(context, "Credentials exported with passphrase protection.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: "Credential export failed.", Toast.LENGTH_LONG).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read the selected file.")
            if (bytes.size > CredentialTransfer.MAX_FILE_BYTES) {
                throw IllegalStateException("This credentials file is too large.")
            }
            pendingImportText = String(bytes, Charsets.UTF_8)
            transferPassphrase = ""
            transferError = ""
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: "Credential import failed.", Toast.LENGTH_LONG).show()
        }
    }
    val requestExport = {
        val snapshot = (context.applicationContext as? EmbyLauncherApp)?.container?.sessionStore?.exportSnapshot()
        if (snapshot == null || (snapshot.profiles.isEmpty() && snapshot.remembered == null)) {
            Toast.makeText(context, "No saved accounts to export.", Toast.LENGTH_SHORT).show()
        } else {
            pendingExport = snapshot
            pendingImportText = null
            transferPassphrase = ""
            transferError = ""
        }
    }
    val requestImport = {
        pendingExport = null
        pendingImportText = null
        transferPassphrase = ""
        transferError = ""
        importLauncher.launch(arrayOf("application/json", "*/*"))
    }

    // Reconnect automatically when the app returns to the foreground while a
    // saved session is offline (common after changing networks or server IPs).
    DisposableEffect(lifecycleOwner, launcher) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) launcher.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep the navigation scaffold (NavController, back stack, destination
    // ViewModels and scroll state) mounted while a validated session is
    // revalidating/reconnecting or briefly offline. Those states render as
    // full-screen overlays above the preserved scaffold, so a network switch
    // or server-IP rediscovery returns the user to the exact page they were on
    // instead of recreating the app at Home.
    val activeNow = sessionState as? SessionState.Active
    var showServerSetup by remember { mutableStateOf(false) }
    var preservedSession by remember { mutableStateOf<SessionState.Active?>(null) }
    LaunchedEffect(sessionState) {
        when (val state = sessionState) {
            is SessionState.Active -> { preservedSession = state; showServerSetup = false }
            is SessionState.NoSession, is SessionState.Expired -> preservedSession = null
            else -> Unit
        }
    }
    val scaffoldSession = activeNow ?: preservedSession

    Surface(modifier = Modifier.fillMaxSize(), color = EmbyDesign.colors.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            EmbyDesign.colors.backgroundElevated,
                            EmbyDesign.colors.background,
                            EmbyDesign.colors.backgroundDeep
                        )
                    )
                )
        ) {
            if (scaffoldSession != null) {
                key(scaffoldSession.session.profileKey, scaffoldSession.session.userId) {
                    LauncherScaffold(
                        session = scaffoldSession,
                        launcher = launcher,
                        openRemote = openRemote,
                        onDismissNotice = { launcher.dismissConnectionNotice() }
                    )
                }
            }
            val state = sessionState
            if (state !is SessionState.Active) {
                // The overlay blocks pointer input so the preserved scaffold
                // underneath cannot be tapped while connection screens show.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    if (pendingExport != null || pendingImportText != null) {
                        AlertDialog(
                            onDismissRequest = {
                                pendingExport = null
                                pendingImportText = null
                                transferPassphrase = ""
                                transferError = ""
                            },
                            title = {
                                Text(if (pendingExport != null) "Export Credentials" else "Import Credentials")
                            },
                            text = {
                                Column {
                                    Text(
                                        text = "Choose a passphrase of at least ${CredentialTransfer.MIN_PASSPHRASE_LENGTH} characters to " +
                                            (if (pendingExport != null) "encrypt your saved accounts." else "decrypt the credentials file."),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EmbyDesign.colors.textSecondary
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = transferPassphrase,
                                        onValueChange = {
                                            transferPassphrase = it
                                            transferError = ""
                                        },
                                        label = { Text("Export passphrase") },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    if (transferError.isNotBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = transferError,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = EmbyDesign.colors.error
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    enabled = transferPassphrase.length >= CredentialTransfer.MIN_PASSPHRASE_LENGTH,
                                    onClick = {
                                        val passphrase = transferPassphrase
                                        val exportSnapshot = pendingExport
                                        val importText = pendingImportText
                                        if (exportSnapshot != null) {
                                            transferPassphraseForExport = passphrase
                                            transferPassphrase = ""
                                            exportLauncher.launch(CredentialTransfer.suggestedFileName())
                                        } else if (importText != null) {
                                            try {
                                                val restored = CredentialTransfer.import(importText, passphrase)
                                                val count = (context.applicationContext as? EmbyLauncherApp)
                                                    ?.container?.sessionStore?.restoreSnapshot(restored) ?: 0
                                                pendingImportText = null
                                                transferPassphrase = ""
                                                transferError = ""
                                                launcher.restore()
                                                Toast.makeText(
                                                    context,
                                                    "Imported $count saved account(s) without removing existing data.",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } catch (e: Exception) {
                                                transferError = e.message ?: "Incorrect passphrase or invalid file."
                                            }
                                        }
                                    }
                                ) {
                                    Text(if (pendingExport != null) "Continue" else "Import")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    pendingExport = null
                                    pendingImportText = null
                                    transferPassphrase = ""
                                    transferError = ""
                                }) { Text("Cancel") }
                            }
                        )
                    }
                    when (state) {
                        SessionState.Loading -> Box(
                            Modifier
                                .fillMaxSize()
                                .background(EmbyDesign.colors.background)
                                .statusBarsPadding()
                        ) {
                            LauncherLoading("Restoring your Emby session…")
                        }
                        is SessionState.Restoring -> ConnectionProgressScreen(
                            title = "Restoring your saved session",
                            serverName = state.serverName.ifBlank { EmbyProfile.hostOf(state.session.serverUrl) },
                            address = state.session.serverUrl,
                            newAddress = "",
                            message = state.message,
                            onSignOut = { launcher.signOut() },
                            openRemote = openRemote
                        )
                        is SessionState.Reconnecting -> ConnectionProgressScreen(
                            title = if (state.newUrl.isNotBlank()) "Server address changed" else "Reconnecting to your Emby server",
                            serverName = state.serverName.ifBlank { EmbyProfile.hostOf(state.session.serverUrl) },
                            address = state.previousUrl.ifBlank { state.session.serverUrl },
                            newAddress = state.newUrl,
                            message = state.message,
                            onSignOut = { launcher.signOut() },
                            openRemote = openRemote
                        )
                        is SessionState.NoSession, is SessionState.Expired -> {
                            if (showServerSetup) {
                                com.mediaremote.app.server.ui.ServerSetupFlow(
                                    onClose = { showServerSetup = false },
                                    onConnectLocalClient = { baseUrl, username, password ->
                                        launcher.connectLocalStandaloneServerForSetup(
                                            baseUrl, username, password
                                        )
                                    }
                                )
                            } else {
                                AuthScreen(
                                    viewModel = launcher,
                                    onOpenRemote = openRemote,
                                    onCreateServer = { showServerSetup = true },
                                    onExportCredentials = requestExport,
                                    onImportCredentials = requestImport
                                )
                            }
                        }
                        is SessionState.Offline -> OfflineScreen(state, launcher, openRemote)
                        is SessionState.Error -> ErrorScreen(state, launcher, openRemote)
                        is SessionState.Active -> Unit
                    }
                }
            }
        }
    }
}

private fun failureHeadline(failure: ConnectionFailure): String = when (failure) {
    ConnectionFailure.NETWORK_UNAVAILABLE -> "No network connection"
    ConnectionFailure.CONNECTION_TIMEOUT -> "Emby server timed out"
    ConnectionFailure.DNS_FAILURE -> "Server address not found"
    ConnectionFailure.TLS_ERROR -> "Secure connection failed"
    ConnectionFailure.CLEARTEXT_BLOCKED -> "Unencrypted connection blocked"
    ConnectionFailure.IDENTITY_MISMATCH -> "Different Emby server at the saved address"
    ConnectionFailure.SERVER_ERROR -> "Emby server error"
    ConnectionFailure.TOKEN_REJECTED -> "Sign-in needs attention"
    ConnectionFailure.SERVER_UNREACHABLE, ConnectionFailure.UNKNOWN -> "Can't reach your Emby server"
}

private fun hostPortLabel(url: String): String {
    val normalized = EmbyUrlUtils.normalizeServerUrl(url) ?: url
    return try {
        val uri = java.net.URI(normalized)
        val scheme = uri.scheme?.lowercase() ?: "http"
        val host = uri.host ?: return normalized
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        if (defaultPort) host else "$host:$port"
    } catch (_: Exception) {
        normalized
    }
}

/** Dark, content-first frame shared by connection/restore/offline states. */
@Composable
private fun ConnectionStateLayout(
    title: String,
    serverName: String,
    message: String,
    icon: ImageVector?,
    iconTint: Color,
    showProgress: Boolean,
    onSignOut: () -> Unit,
    openRemote: () -> Unit,
    signOutLabel: String = "Log out",
    detailCard: (@Composable () -> Unit)? = null,
    retryAction: (@Composable () -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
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
                .padding(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (showProgress) {
                CircularProgressIndicator(
                    color = EmbyDesign.colors.accent,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(44.dp)
                )
            } else if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .background(
                            color = EmbyDesign.colors.surfaceElevated,
                            shape = RoundedCornerShape(EmbyDesign.radius.xl)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = serverName,
                style = MaterialTheme.typography.titleMedium,
                color = EmbyDesign.colors.accentBright,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                textAlign = TextAlign.Center
            )
            if (detailCard != null) {
                Spacer(Modifier.height(16.dp))
                detailCard()
            }
            if (retryAction != null) {
                Spacer(Modifier.height(20.dp))
                retryAction()
            }
            Spacer(Modifier.height(14.dp))
            EmbyGlassPillButton(
                text = "Connect as Remote",
                onClick = openRemote,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                icon = Icons.Rounded.SettingsRemote
            )
            Spacer(Modifier.height(8.dp))
            EmbySecondaryButton(
                text = signOutLabel,
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SessionDetailCard(lines: List<Pair<String, String>>) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            lines.forEachIndexed { index, (label, value) ->
                if (index > 0) Spacer(Modifier.height(5.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = EmbyDesign.colors.textMuted
                )
                if (value.isNotBlank()) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (index == 0) EmbyDesign.colors.textPrimary else EmbyDesign.colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionProgressScreen(
    title: String,
    serverName: String,
    address: String,
    newAddress: String,
    message: String,
    onSignOut: () -> Unit,
    openRemote: () -> Unit
) {
    ConnectionStateLayout(
        title = title,
        serverName = serverName,
        message = message,
        icon = null,
        iconTint = EmbyDesign.colors.accent,
        showProgress = true,
        onSignOut = onSignOut,
        openRemote = openRemote,
        detailCard = if (address.isNotBlank()) {
            {
                SessionDetailCard(
                    listOf(
                        "Saved address" to hostPortLabel(address),
                        if (newAddress.isNotBlank()) "New address" to hostPortLabel(newAddress) else "" to "",
                        "Session" to "Your saved sign-in is safe. Connecting with your existing session…"
                    ).filter { it.first.isNotBlank() }
                )
            }
        } else null
    )
}

@Composable
private fun OfflineScreen(
    state: SessionState.Offline,
    launcher: LauncherViewModel,
    openRemote: () -> Unit
) {
    val serverName = state.serverName.ifBlank {
        state.session.serverName.ifBlank { EmbyProfile.hostOf(state.session.serverUrl) }
    }
    val context = LocalContext.current
    val container = (context.applicationContext as? EmbyLauncherApp)?.container
    ConnectionStateLayout(
        title = failureHeadline(state.failure),
        serverName = serverName,
        message = state.message.ifBlank {
            "Check that your server is running and this device is on the same network."
        },
        icon = Icons.Rounded.WifiOff,
        iconTint = EmbyDesign.colors.textSecondary,
        showProgress = false,
        onSignOut = { launcher.signOut() },
        openRemote = openRemote,
        detailCard = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SessionDetailCard(
                    listOf(
                        "Saved address" to hostPortLabel(state.session.serverUrl),
                        "Still signed in" to "Your encrypted session was kept. Try again reconnects, including at a new server IP."
                    )
                )
                if (container != null) {
                    OfflineCachedHomeContent(
                        session = state.session,
                        container = container,
                        onPlayLocal = { uri, itemId, title, ticks ->
                            startLocalPlayback(context, uri, itemId, title, ticks)
                        }
                    )
                }
            }
        },
        retryAction = {
            EmbyPrimaryButton(
                text = "Try again",
                onClick = { launcher.retrySession() },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Refresh
            )
        }
    )
}

@Composable
private fun ErrorScreen(
    state: SessionState.Error,
    launcher: LauncherViewModel,
    openRemote: () -> Unit
) {
    ConnectionStateLayout(
        title = failureHeadline(state.failure),
        serverName = state.message.ifBlank { "Your saved session could not be restored." },
        message = "You are still signed in — your saved session was kept.",
        icon = Icons.Rounded.Warning,
        iconTint = EmbyDesign.colors.warning,
        showProgress = false,
        onSignOut = { launcher.signOut() },
        openRemote = openRemote,
        signOutLabel = "Sign out & choose server",
        retryAction = {
            EmbyPrimaryButton(
                text = "Try again",
                onClick = { launcher.retrySession() },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Refresh
            )
        }
    )
}

private fun isTopLevelRoute(route: String?): Boolean =
    route == Routes.HOME ||
        route == Routes.LIBRARIES ||
        route == Routes.SETTINGS ||
        route == Routes.SHORTS ||
        route == Routes.HORIZONTAL ||
        route == Routes.LIBRARY_PATTERN

private fun navSlotIcon(
    slot: NavBarSlot,
    shortsIcon: ImageVector,
    horizontalIcon: ImageVector
): ImageVector = when {
    slot.isBack -> Icons.Rounded.ArrowBack
    slot.kind == NavDestinationKind.SHORTS -> shortsIcon
    slot.kind == NavDestinationKind.HORIZONTAL -> horizontalIcon
    slot.kind == NavDestinationKind.HOME -> Icons.Rounded.Home
    slot.kind == NavDestinationKind.LIBRARIES -> Icons.Rounded.VideoLibrary
    slot.kind == NavDestinationKind.SETTINGS -> Icons.Rounded.Settings
    slot.kind == NavDestinationKind.LIBRARY -> when (slot.collectionType.lowercase()) {
        "movies" -> Icons.Rounded.Movie
        "tvshows" -> Icons.Rounded.Tv
        "music" -> Icons.Rounded.MusicNote
        else -> Icons.Rounded.VideoLibrary
    }
    else -> Icons.Rounded.Home
}

/**
 * Owns system-bar immersive state for the whole player-route lifetime.
 *
 * Player routes are rendered inside the launcher activity rather than a
 * separate Activity, so hiding the bars once from the player's first
 * composition is not enough: orientation/config changes, returning from a
 * dialog or the background, and window focus changes can all bring the system
 * navigation bar back. Re-apply on every resume/focus/config change and keep
 * it centralized so switching between Shorts and Horizontal never flashes the
 * bars, while leaving either route restores them exactly once.
 */
@Composable
private fun PlayerImmersiveSystemBarsEffect(immersive: Boolean) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val latestImmersive by rememberUpdatedState(immersive)
    val window = remember(view) { view.context.findActivity()?.window }
    val controller = remember(window) {
        window?.let { WindowCompat.getInsetsController(it, it.decorView) }
    }

    DisposableEffect(view, lifecycleOwner, window, controller) {
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && controller != null) {
                applyImmersiveSystemBars(controller, latestImmersive)
            }
        }
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus && controller != null) {
                applyImmersiveSystemBars(controller, latestImmersive)
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            }
            if (controller != null) {
                applyImmersiveSystemBars(controller, false)
            }
        }
    }

    LaunchedEffect(immersive, configuration, controller) {
        if (controller != null) {
            applyImmersiveSystemBars(controller, immersive)
        }
    }
}

private fun applyImmersiveSystemBars(
    controller: WindowInsetsControllerCompat,
    immersive: Boolean
) {
    if (immersive) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun LauncherScaffold(
    session: SessionState.Active,
    launcher: LauncherViewModel,
    openRemote: () -> Unit,
    onDismissNotice: () -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val previousEntry = navController.previousBackStackEntry
    val previousRoute = previousEntry?.destination?.route
    val navViewModel: NavigationViewModel = appViewModel { NavigationViewModel(it.repository, it.preferences) }
    val navState by navViewModel.state.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showProfileDialog by remember { mutableStateOf(false) }

    LaunchedEffect(session.session.profileKey, session.session.userId) {
        navViewModel.loadLibraries()
    }

    // Player routes (vertical Shorts and horizontal/landscape video) are
    // immersive: no top bar, no floating bottom navigation and no reserved
    // bottom-navigation space while any player is active.
    val isPlayerRoute = currentRoute == Routes.SHORTS || currentRoute == Routes.HORIZONTAL
    PlayerImmersiveSystemBarsEffect(isPlayerRoute)
    val currentLibraryViewId = if (currentRoute == Routes.LIBRARY_PATTERN) {
        backStackEntry?.arguments?.getString("viewId")
    } else null
    val previousLibraryViewId = if (previousRoute == Routes.LIBRARY_PATTERN) {
        previousEntry?.arguments?.getString("viewId")
    } else null
    val canGoBack = previousEntry != null
    val activeDestinationId = remember(
        navState.visible,
        currentRoute,
        currentLibraryViewId,
        previousRoute,
        previousLibraryViewId
    ) {
        NavCustomizationRules.activeDestinationId(
            visible = navState.visible,
            currentRoute = currentRoute,
            currentLibraryViewId = currentLibraryViewId,
            previousRoute = previousRoute,
            previousLibraryViewId = previousLibraryViewId
        )
    }
    val barSlots = remember(navState.entries, activeDestinationId, canGoBack) {
        NavCustomizationRules.barSlots(
            entries = navState.entries,
            activeDestinationId = activeDestinationId,
            canGoBack = canGoBack
        )
    }
    val shortsIcon = ImageVector.vectorResource(R.drawable.ic_shorts_vertical)
    val horizontalIcon = ImageVector.vectorResource(R.drawable.ic_horizontal_video)
    val navItems = remember(barSlots, shortsIcon, horizontalIcon) {
        barSlots.map { slot ->
            EmbyNavItem(
                id = slot.id,
                label = slot.label,
                icon = navSlotIcon(slot, shortsIcon, horizontalIcon),
                route = slot.route,
                selected = slot.selected,
                isBack = slot.isBack
            )
        }
    }
    // Non-player routes keep the stable bottom reserve of the floating bar.
    // Player routes remove the bar and its reserve completely so media uses
    // the full available screen area without any placeholder or jump.
    val systemBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentBottomInset = if (isPlayerRoute) 0.dp else systemBottomInset + EmbyInsets.bottomContentReserve

    val navigateTop: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val openDetails: (String) -> Unit = { id -> navController.navigate(Routes.details(id)) }
    val openLibrary: (EmbyItem) -> Unit = { view -> navController.navigate(Routes.library(view)) }
    val openLibraries: () -> Unit = { navigateTop(Routes.LIBRARIES) }
    val openSettings: () -> Unit = { navigateTop(Routes.SETTINGS) }
    val openOffline: () -> Unit = { navController.navigate(Routes.OFFLINE) { launchSingleTop = true } }
    val playLocal: (String, String, String, Long) -> Unit = { uri, itemId, title, ticks ->
        startLocalPlayback(context, uri, itemId, title, ticks)
    }
    val openCustomizeHome: () -> Unit = { navController.navigate(Routes.CUSTOMIZE_HOME) { launchSingleTop = true } }
    val openShorts: () -> Unit = { navigateTop(Routes.SHORTS) }
    val openLibraryFolder: (String, String, String, String) -> Unit = { viewId, parentId, title, collectionType ->
        navController.navigate(Routes.libraryFolder(viewId, parentId, title, collectionType))
    }
    val play: (String, List<String>, String) -> Unit = { itemId, queue, title ->
        startPlayback(context, itemId, queue, title)
    }
    val onBack: () -> Unit = {
        if (!navController.popBackStack()) {
            if (currentRoute != Routes.HOME) navigateTop(Routes.HOME)
        }
    }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isPlayerRoute,
        scrimColor = EmbyDesign.colors.scrim.copy(alpha = 0.55f),
        drawerContent = {
            EmbySidebarContent(
                userName = session.user.name.ifBlank { session.session.userName },
                serverName = session.serverName.ifBlank { session.session.serverName },
                serverUrl = session.session.serverUrl,
                onOpenProfile = {
                    closeDrawer()
                    showProfileDialog = true
                },
                onOpenRemote = {
                    closeDrawer()
                    openRemote()
                }
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
        ) {
            Column(Modifier.fillMaxSize()) {
                if (!isPlayerRoute) {
                    EmbyTopBar(
                        title = topBarTitle(currentRoute, backStackEntry),
                        showBack = !isTopLevelRoute(currentRoute),
                        onBack = onBack,
                        onMenu = openDrawer,
                        userInitial = session.user.name.ifBlank { session.session.userName },
                        isHome = currentRoute == Routes.HOME,
                        actions = {
                            if (currentRoute != Routes.SEARCH) {
                                EmbyIconButton(
                                    icon = Icons.Rounded.Search,
                                    contentDescription = "Search library",
                                    onClick = { navController.navigate(Routes.SEARCH) { launchSingleTop = true } }
                                )
                            }
                        }
                    )
                    if (session.connectionNotice.isNotBlank()) {
                        GlassSurface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            level = GlassLevel.CONTROL,
                            shape = RoundedCornerShape(EmbyDesign.radius.md),
                            contentPadding = PaddingValues(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = session.connectionNotice,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmbyDesign.colors.accentBright
                                )
                                TextButton(onClick = onDismissNotice) {
                                    Text("OK", color = EmbyDesign.colors.accentBright)
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    CompositionLocalProvider(LocalEmbyContentBottomInset provides contentBottomInset) {
                        NavHost(
                            navController = navController,
                            startDestination = Routes.HOME,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable(Routes.HOME) {
                                val homeViewModel: HomeViewModel =
                                    appViewModel { HomeViewModel(it.repository, it.preferences) }
                                HomeScreen(
                                    session = session,
                                    viewModel = homeViewModel,
                                    onOpenDetails = openDetails,
                                    onPlayItem = play,
                                    onOpenLibrary = openLibrary,
                                    onOpenLibraries = openLibraries,
                                    onOpenCustomizeHome = openCustomizeHome
                                )
                            }
                            composable(Routes.LIBRARIES) {
                                LibrariesScreen(
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onPlay = play,
                                    onOpenFolder = openLibraryFolder
                                )
                            }
                            composable(Routes.SETTINGS) {
                                SettingsScreen(
                                    session = session,
                                    launcher = launcher,
                                    navigationViewModel = navViewModel,
                                    onOpenRemote = openRemote,
                                    onOpenShorts = openShorts,
                                    onOpenCustomizeHome = openCustomizeHome,
                                    onOpenOffline = openOffline,
                                    onOpenStandaloneServer = {
                                        navController.navigate(Routes.SERVER_DASHBOARD) { launchSingleTop = true }
                                    },
                                    onSwitchToLocalServer = { launcher.switchToLocalServer() },
                                    onSwitchToEmbyServer = { launcher.switchToEmbyServer() }
                                )
                            }
                            composable(Routes.SERVER_DASHBOARD) {
                                com.mediaremote.app.server.ui.ServerDashboardRoute(onClose = onBack)
                            }
                            composable(Routes.OFFLINE) {
                                val offlineViewModel: OfflineLibraryViewModel =
                                    appViewModel { OfflineLibraryViewModel(it) }
                                OfflineLibraryScreen(
                                    viewModel = offlineViewModel,
                                    onPlayLocal = playLocal
                                )
                            }
                            composable(Routes.CUSTOMIZE_HOME) {
                                val customizeViewModel: HomeLayoutViewModel =
                                    appViewModel { HomeLayoutViewModel(it.repository, it.preferences) }
                                CustomizeHomeScreen(viewModel = customizeViewModel)
                            }
                            composable(Routes.SEARCH) {
                                SearchScreen(
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onPlay = play
                                )
                            }
                            composable(Routes.SHORTS) {
                                val shortsViewModel: ShortsViewModel = appViewModel { ShortsViewModel(it) }
                                ShortsScreen(
                                    viewModel = shortsViewModel,
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onOpenLibraries = openLibraries,
                                    onExit = onBack
                                )
                            }
                            composable(Routes.HORIZONTAL) {
                                val landscapeViewModel: ShortsViewModel =
                                    appViewModel(key = "shorts-horizontal") { ShortsViewModel(it, initialLandscape = true) }
                                ShortsScreen(
                                    viewModel = landscapeViewModel,
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onOpenLibraries = openLibraries,
                                    onExit = onBack
                                )
                            }
                            composable(
                                route = Routes.DETAILS_PATTERN,
                                arguments = listOf(navArgument("itemId") { type = NavType.StringType })
                            ) { entry ->
                                val itemId = entry.arguments?.getString("itemId").orEmpty()
                                DetailsScreen(
                                    itemId = itemId,
                                    session = session,
                                    onOpenItem = openDetails,
                                    onPlay = play
                                )
                            }
                            composable(
                                route = Routes.LIBRARY_PATTERN,
                                arguments = listOf(
                                    navArgument("viewId") { type = NavType.StringType },
                                    navArgument("title") {
                                        type = NavType.StringType
                                        defaultValue = "Library"
                                    },
                                    navArgument("collectionType") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    },
                                    navArgument("parentId") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    }
                                )
                            ) { entry ->
                                val args = entry.arguments
                                LibraryRouteScreen(
                                    viewId = args?.getString("viewId").orEmpty(),
                                    viewTitle = args?.getString("title").orEmpty().ifBlank { "Library" },
                                    collectionType = args?.getString("collectionType").orEmpty(),
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onPlay = play,
                                    parentId = args?.getString("parentId").orEmpty(),
                                    onOpenFolder = openLibraryFolder,
                                    onNavigateBack = onBack,
                                    canNavigateBack = args?.getString("parentId").orEmpty().isNotBlank()
                                )
                            }
                        }
                    }
                }
            }

            if (!isPlayerRoute && navItems.isNotEmpty()) {
                EmbyFloatingNavBar(
                    items = navItems,
                    onSelect = { item ->
                        if (item.isBack) onBack() else navigateTop(item.route)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = EmbyDesign.sizes.bottomNavBottomGap)
                )
            }
        }
    }

    if (showProfileDialog) {
        EmbyProfileDialog(
            userName = session.user.name.ifBlank { session.session.userName },
            serverName = session.serverName.ifBlank { session.session.serverName },
            serverVersion = session.serverVersion.ifBlank { session.session.serverVersion },
            serverUrl = session.session.serverUrl,
            onDismiss = { showProfileDialog = false },
            onManageAccount = {
                showProfileDialog = false
                openSettings()
            },
            onSignOut = {
                showProfileDialog = false
                launcher.signOut()
            }
        )
    }
}

private fun topBarTitle(route: String?, entry: NavBackStackEntry?): String = when (route) {
    Routes.HOME -> "EMBY External Launcher"
    Routes.LIBRARIES -> "Libraries"
    Routes.SETTINGS -> "Settings"
    Routes.CUSTOMIZE_HOME -> "Customize Home"
    Routes.SEARCH -> "Search"
    Routes.SHORTS -> "Shorts"
    Routes.HORIZONTAL -> "Horizontal Videos"
    Routes.OFFLINE -> "Offline"
    Routes.SERVER_DASHBOARD -> "Media Server"
    Routes.DETAILS_PATTERN -> "Details"
    Routes.LIBRARY_PATTERN -> entry?.arguments?.getString("title").orEmpty().ifBlank { "Library" }
    else -> "EMBY External Launcher"
}

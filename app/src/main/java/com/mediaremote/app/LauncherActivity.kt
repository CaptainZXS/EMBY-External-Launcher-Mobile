package com.mediaremote.app

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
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
import com.mediaremote.app.ui.AuthScreen
import com.mediaremote.app.ui.CategoryScreen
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
import com.mediaremote.app.ui.design.EmbyFloatingNavBar
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyNavItem
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbyProfileDialog
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.EmbySidebarContent
import com.mediaremote.app.ui.design.EmbyTopBar
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.design.FloatingShortsButton
import com.mediaremote.app.ui.theme.EmbyDesign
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
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContent {
            EmbyLauncherTheme {
                LauncherRoot()
            }
        }
    }
}

private object Routes {
    const val HOME = "home"
    const val MOVIES = "movies"
    const val TV = "tv"
    const val MUSIC = "music"
    const val LIBRARIES = "libraries"
    const val SETTINGS = "settings"
    const val CUSTOMIZE_HOME = "customize-home"
    const val CUSTOMIZE_NAVIGATION = "customize-navigation"
    const val SEARCH = "search"
    const val SHORTS = "shorts"
    const val HORIZONTAL = "horizontal"
    const val OFFLINE = "offline"
    const val DETAILS_PATTERN = "details/{itemId}"
    const val LIBRARY_PATTERN = "library/{viewId}?title={title}&collectionType={collectionType}"

    fun details(itemId: String): String = "details/${android.net.Uri.encode(itemId)}"

    fun library(view: EmbyItem): String = NavCustomizationRules.libraryRoute(
        viewId = view.id,
        title = view.name,
        collectionType = view.collectionType
    )

    fun library(viewId: String, title: String, collectionType: String): String =
        NavCustomizationRules.libraryRoute(viewId, title, collectionType)
}

private fun startRemote(context: Context) {
    try {
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_REMOTE_ONLY, true)
            }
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

    // Reconnect automatically when the app returns to the foreground while a
    // saved session is offline (common after changing networks or server IPs).
    DisposableEffect(lifecycleOwner, launcher) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) launcher.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
            when (val state = sessionState) {
                SessionState.Loading -> Box(
                    Modifier
                        .fillMaxSize()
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
                is SessionState.NoSession, is SessionState.Expired -> AuthScreen(
                    viewModel = launcher,
                    onOpenRemote = openRemote
                )
                is SessionState.Active -> key(state.session.profileKey, state.session.userId) {
                    LauncherScaffold(
                        session = state,
                        launcher = launcher,
                        openRemote = openRemote,
                        onDismissNotice = { launcher.dismissConnectionNotice() }
                    )
                }
                is SessionState.Offline -> OfflineScreen(state, launcher, openRemote)
                is SessionState.Error -> ErrorScreen(state, launcher, openRemote)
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

private fun navEntryIcon(entry: NavDestinationPreference): ImageVector = when (entry.kind) {
    NavDestinationKind.HOME -> Icons.Rounded.Home
    NavDestinationKind.LIBRARIES -> Icons.Rounded.VideoLibrary
    NavDestinationKind.SETTINGS -> Icons.Rounded.Settings
    NavDestinationKind.LIBRARY -> when (entry.collectionType.lowercase()) {
        "movies" -> Icons.Rounded.Movie
        "tvshows" -> Icons.Rounded.Tv
        "music" -> Icons.Rounded.MusicNote
        else -> Icons.Rounded.VideoLibrary
    }
}

private fun entryIsSelected(
    entry: NavDestinationPreference,
    currentRoute: String?,
    backStackEntry: NavBackStackEntry?
): Boolean {
    if (entry.kind == NavDestinationKind.LIBRARY) {
        if (currentRoute != Routes.LIBRARY_PATTERN) return false
        return backStackEntry?.arguments?.getString("viewId") == entry.libraryViewId
    }
    return currentRoute == entry.route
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
    val shortIndexState by launcher.shortsRepositoryState.collectAsStateWithLifecycle()
    val navViewModel: NavigationViewModel = appViewModel { NavigationViewModel(it.repository, it.preferences) }
    val navState by navViewModel.state.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showProfileDialog by remember { mutableStateOf(false) }

    LaunchedEffect(session.session.profileKey, session.session.userId) {
        navViewModel.loadLibraries(force = true)
    }

    val isShorts = currentRoute == Routes.SHORTS || currentRoute == Routes.HORIZONTAL
    val navItems = remember(navState.visible, currentRoute, backStackEntry) {
        navState.visible.map { entry ->
            EmbyNavItem(
                id = entry.id,
                label = entry.label,
                icon = navEntryIcon(entry),
                route = entry.route,
                selected = entryIsSelected(entry, currentRoute, backStackEntry)
            )
        }
    }
    val isTopLevel = remember(currentRoute, backStackEntry, navState.visible) {
        when (currentRoute) {
            Routes.HOME, Routes.LIBRARIES, Routes.SETTINGS -> true
            Routes.LIBRARY_PATTERN -> {
                val viewId = backStackEntry?.arguments?.getString("viewId")
                navState.visible.any { it.kind == NavDestinationKind.LIBRARY && it.libraryViewId == viewId }
            }
            else -> false
        }
    }
    val showNavBar = !isShorts && isTopLevel && navItems.isNotEmpty()
    // Floating Shorts HUD is present on every route except Settings.
    val showFloatingShortsHud = currentRoute != Routes.SETTINGS
    val systemBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentBottomInset = if (isShorts) {
        0.dp
    } else {
        systemBottomInset + if (showNavBar) 86.dp else 16.dp
    }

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
    val openCustomizeNavigation: () -> Unit = {
        navController.navigate(Routes.CUSTOMIZE_NAVIGATION) { launchSingleTop = true }
    }
    val openShorts: () -> Unit = { navController.navigate(Routes.SHORTS) { launchSingleTop = true } }
    val openHorizontal: () -> Unit = { navController.navigate(Routes.HORIZONTAL) { launchSingleTop = true } }
    val play: (String, List<String>, String) -> Unit = { itemId, queue, title ->
        startPlayback(context, itemId, queue, title)
    }
    val onBack: () -> Unit = {
        if (!navController.popBackStack()) {
            navController.navigate(Routes.HOME) { launchSingleTop = true }
        }
    }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isShorts,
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
                if (!isShorts) {
                    EmbyTopBar(
                        title = topBarTitle(currentRoute, backStackEntry),
                        showBack = currentRoute != Routes.HOME &&
                            currentRoute != Routes.LIBRARIES &&
                            currentRoute != Routes.SETTINGS,
                        onBack = onBack,
                        onMenu = openDrawer,
                        userInitial = session.user.name.ifBlank { session.session.userName },
                        isHome = currentRoute == Routes.HOME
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
                            composable(Routes.MOVIES) {
                                CategoryScreen(
                                    collectionType = "movies",
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onOpenLibraries = openLibraries
                                )
                            }
                            composable(Routes.TV) {
                                CategoryScreen(
                                    collectionType = "tvshows",
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onOpenLibraries = openLibraries
                                )
                            }
                            composable(Routes.MUSIC) {
                                CategoryScreen(
                                    collectionType = "music",
                                    session = session,
                                    onOpenDetails = openDetails,
                                    onOpenLibraries = openLibraries
                                )
                            }
                            composable(Routes.LIBRARIES) {
                                LibrariesScreen(
                                    session = session,
                                    onOpenLibrary = { view ->
                                        navController.navigate(Routes.library(view))
                                    }
                                )
                            }
                            composable(Routes.SETTINGS) {
                                SettingsScreen(
                                    session = session,
                                    launcher = launcher,
                                    onOpenRemote = openRemote,
                                    onOpenShorts = openShorts,
                                    onOpenCustomizeHome = openCustomizeHome,
                                    onOpenCustomizeNavigation = openCustomizeNavigation,
                                    onOpenOffline = openOffline
                                )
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
                            composable(Routes.CUSTOMIZE_NAVIGATION) {
                                val navigationViewModel: NavigationViewModel =
                                    appViewModel { NavigationViewModel(it.repository, it.preferences) }
                                com.mediaremote.app.ui.CustomizeNavigationScreen(viewModel = navigationViewModel)
                            }
                            composable(Routes.SEARCH) {
                                SearchScreen(
                                    session = session,
                                    onOpenDetails = openDetails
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
                                    onExit = onBack,
                                    landscapeOnly = true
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
                                    }
                                )
                            ) { entry ->
                                val args = entry.arguments
                                LibraryRouteScreen(
                                    viewId = args?.getString("viewId").orEmpty(),
                                    viewTitle = args?.getString("title").orEmpty().ifBlank { "Library" },
                                    collectionType = args?.getString("collectionType").orEmpty(),
                                    session = session,
                                    onOpenDetails = openDetails
                                )
                            }
                        }
                    }
                }
            }

            if (showNavBar) {
                EmbyFloatingNavBar(
                    items = navItems,
                    onSelect = { item -> navigateTop(item.route) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 10.dp)
                )
            }
            if (showFloatingShortsHud) {
                Column(
                    modifier = (if (isShorts) {
                        Modifier
                            .align(Alignment.CenterStart)
                            .windowInsetsPadding(WindowInsets.displayCutout)
                            .padding(start = 10.dp)
                    } else {
                        Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(
                                end = 16.dp,
                                bottom = if (showNavBar) 82.dp else 18.dp
                            )
                    }),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    FloatingShortsButton(
                        iconRes = R.drawable.ic_horizontal_video,
                        label = "Landscape",
                        contentDescription = "Open Landscape Shorts",
                        active = currentRoute == Routes.HORIZONTAL,
                        indicatorActive = shortIndexState.landscapeCount > 0,
                        onClick = openHorizontal
                    )
                    FloatingShortsButton(
                        iconRes = R.drawable.ic_shorts_vertical,
                        label = "Vertical",
                        contentDescription = "Open Vertical Shorts",
                        active = currentRoute == Routes.SHORTS,
                        indicatorActive = shortIndexState.detectedCount > 0,
                        onClick = openShorts
                    )
                }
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
    Routes.MOVIES -> "Movies"
    Routes.TV -> "TV Shows"
    Routes.MUSIC -> "Music"
    Routes.LIBRARIES -> "Libraries"
    Routes.SETTINGS -> "Settings"
    Routes.CUSTOMIZE_HOME -> "Customize Home"
    Routes.CUSTOMIZE_NAVIGATION -> "Customize Navigation"
    Routes.SEARCH -> "Search"
    Routes.SHORTS -> "Shorts"
    Routes.HORIZONTAL -> "Horizontal Videos"
    Routes.OFFLINE -> "Offline"
    Routes.DETAILS_PATTERN -> "Details"
    Routes.LIBRARY_PATTERN -> entry?.arguments?.getString("title").orEmpty().ifBlank { "Library" }
    else -> "EMBY External Launcher"
}

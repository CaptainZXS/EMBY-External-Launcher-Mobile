@file:kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mediaremote.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mediaremote.app.SessionState
import com.mediaremote.app.ShortsIndexEntry
import com.mediaremote.app.ShortsLandscapeControlsPosition
import com.mediaremote.app.ShortsScanProgress
import com.mediaremote.app.ShortsScanStatus
import com.mediaremote.app.ShortsUiEvent
import com.mediaremote.app.ShortsLandscapeUiEvent
import com.mediaremote.app.ShortsUiState
import com.mediaremote.app.ShortsViewModel
import com.mediaremote.app.formatShortDuration
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Full-screen vertical EMBY Shorts feed.
 *
 * Detection/indexing/playback live outside this screen (ShortsScanner,
 * ShortsRepository, ShortsViewModel, ShortsPlaybackController). This composable
 * only presents the indexed Shorts, observes the current pager page, and binds
 * the single shared Media3 PlayerView to the controller's ExoPlayer.
 */
@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    viewModel: ShortsViewModel,
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onOpenLibraries: () -> Unit,
    onExit: () -> Unit,
    landscapeOnly: Boolean = false
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerView = remember {
        PlayerView(context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(AndroidColor.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            setKeepContentOnPlayerReset(false)
        }
    }

    DisposableEffect(viewModel, playerView) {
        viewModel.onScreenEntered()
        onDispose {
            playerView.player = null
            viewModel.onScreenLeft()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onHostPaused()
                Lifecycle.Event.ON_RESUME -> viewModel.onHostResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Immersive full-screen: hide system bars while the Shorts feed is active.
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            try {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            } catch (_: Exception) {
            }
        }
    }

    // Landscape video mode locks the device to landscape so the video fills
    // the screen regardless of the system auto-rotate setting. The previous
    // orientation is restored when leaving landscape mode.
    var originalOrientation by remember {
        mutableStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }
    DisposableEffect(state.landscapeMode) {
        val activity = context.findActivity()
        if (state.landscapeMode) {
            originalOrientation =
                activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            activity?.requestedOrientation = originalOrientation
        }
        onDispose {
            activity?.requestedOrientation = originalOrientation
        }
    }

    BackHandler(onBack = {
        if (state.landscapeMode && !landscapeOnly) viewModel.setLandscapeMode(false) else onExit()
    })

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val wide = maxWidth >= 600.dp
        if (state.landscapeMode) {
            if (state.landscapeItems.isEmpty()) {
                ShortsEmptyOrScanningState(
                    state = state,
                    onExit = onExit,
                    onRescan = { viewModel.rescan() },
                    onOpenLibraries = onOpenLibraries,
                    landscape = true
                )
            } else {
                ShortsLandscapeFeed(
                    state = state,
                    viewModel = viewModel,
                    session = session,
                    playerView = playerView,
                    onBack = if (landscapeOnly) onExit else { { viewModel.setLandscapeMode(false) } },
                    backLabel = if (landscapeOnly) "Back" else "Back to portraits",
                    backContentDescription = if (landscapeOnly) "Close horizontal videos" else "Back to portraits",
                    onOpenDetails = onOpenDetails,
                    onOpenLibraries = onOpenLibraries
                )
            }
        } else if (state.items.isEmpty()) {
            ShortsEmptyOrScanningState(
                state = state,
                onExit = onExit,
                onRescan = { viewModel.rescan() },
                onOpenLibraries = onOpenLibraries
            )
        } else {
            ShortsFeed(
                state = state,
                viewModel = viewModel,
                session = session,
                playerView = playerView,
                wide = wide,
                onOpenDetails = onOpenDetails,
                onOpenLibraries = onOpenLibraries,
                onExit = onExit
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortsFeed(
    state: ShortsUiState,
    viewModel: ShortsViewModel,
    session: SessionState.Active,
    playerView: PlayerView,
    wide: Boolean,
    onOpenDetails: (String) -> Unit,
    onOpenLibraries: () -> Unit,
    onExit: () -> Unit
) {
    val items = state.items
    val serverUrl = session.session.serverUrl
    val accessToken = session.session.accessToken
    val scope = rememberCoroutineScope()
    val player = state.player
    val bottomInset = LocalEmbyContentBottomInset.current

    val latestItems by rememberUpdatedState(items)
    val initialPage = remember {
        val anchor = state.anchorItemId
        if (anchor == null) items.size
        else items.indexOfFirst { it.item.id == anchor }.takeIf { it >= 0 } ?: 0
    }
    // Index == items.size is the end page, so the feed always has a valid
    // page even while the repository swaps items during a rescan.
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, items.size),
        pageCount = { latestItems.size + 1 }
    )
    val currentEntry = latestItems.getOrNull(pagerState.currentPage)
    val currentPage = pagerState.currentPage
    val showingEnd = currentPage >= latestItems.size
    val anchorIndex = state.anchorItemId
        ?.let { anchor -> latestItems.indexOfFirst { it.item.id == anchor } }
        ?: latestItems.size

    var controlsVisible by remember { mutableStateOf(true) }
    val playerSettings = state.settings
    val gestures = rememberShortsGestures(
        settings = playerSettings,
        onTap = { if (!showingEnd) controlsVisible = !controlsVisible },
        onHoldStart = { viewModel.beginHoldToSeek2x() },
        onHoldEnd = { viewModel.endHoldToSeek2x() }
    )

    // Restore the ViewModel's feed position when items are reordered/removed.
    LaunchedEffect(anchorIndex, latestItems.size) {
        if (anchorIndex < 0 || anchorIndex > latestItems.size) return@LaunchedEffect
        if (anchorIndex != pagerState.currentPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(anchorIndex)
        }
    }

    // Report page changes immediately so the previous Short is stopped before
    // the swipe settles, and report settled pages to debounce loading.
    LaunchedEffect(viewModel, pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { index ->
                val list = latestItems
                viewModel.onPageChanged(index, list.getOrNull(index)?.item?.id)
            }
    }
    LaunchedEffect(viewModel, pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { index ->
                val list = latestItems
                viewModel.onPageSettled(index, list.getOrNull(index)?.item?.id)
            }
    }

    // Advance to the next Short (or end page) when the active video ends.
    LaunchedEffect(viewModel, pagerState) {
        viewModel.events.collect { event ->
            when (event) {
                ShortsUiEvent.AdvanceToNext -> {
                    val list = latestItems
                    if (list.size > 1) {
                        val anchor = viewModel.state.value.anchorItemId
                        val index = list.indexOfFirst { it.item.id == anchor }
                        val target = if (index >= 0 && index + 1 < list.size) index + 1 else list.size
                        if (target in 0..list.size && target != pagerState.currentPage) {
                            pagerState.animateScrollToPage(target)
                        }
                    }
                }
            }
        }
    }

    // Controls fade away during uninterrupted playback and return on tap or
    // whenever the page, error or ended state changes.
    LaunchedEffect(state.anchorItemId) { controlsVisible = true }
    LaunchedEffect(player.error, player.ended) {
        if (player.error != null || player.ended) controlsVisible = true
    }
    LaunchedEffect(
        controlsVisible,
        player.activeItemId,
        player.playing,
        player.loading,
        player.error,
        player.ended,
        playerSettings.autoHideControls,
        playerSettings.controlsAutoHideMs
    ) {
        if (playerSettings.autoHideControls && controlsVisible && player.playing && !player.loading &&
            player.error == null && !player.ended
        ) {
            delay(playerSettings.controlsAutoHideMs.coerceAtLeast(0).toLong())
            val latest = viewModel.state.value.player
            if (latest.playing && latest.error == null && !latest.ended) {
                controlsVisible = false
            }
        }
    }

    val exoPlayer = if (player.playerGeneration > 0) viewModel.playerForView() else null
    val showPlayer = player.activeItemId != null && player.error == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(gestures.modifier)
    ) {
        // Single shared player surface behind the pager. Page backdrops are
        // transparent while the active Short's video is ready, so the video
        // fills the feed without stretching (PlayerView uses RESIZE_MODE_FIT).
        AndroidView(
            factory = { playerView },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                view.visibility = if (showPlayer) View.VISIBLE else View.INVISIBLE
            }
        )

        VerticalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondBoundsPageCount = 1,
            key = { page ->
                if (page < latestItems.size) "short-${latestItems[page].item.id}" else "shorts-end"
            }
        ) { page ->
            val entry = latestItems.getOrNull(page)
            if (entry != null) {
                val videoReady = player.activeItemId == entry.item.id &&
                    player.error == null &&
                    !player.loading &&
                    player.playerGeneration > 0
                ShortsPageBackdrop(
                    entry = entry,
                    serverUrl = serverUrl,
                    accessToken = accessToken,
                    hideForVideo = videoReady
                )
            } else {
                ShortsEndPage(
                    state = state,
                    onReplay = { scope.launch { pagerState.scrollToPage(0) } },
                    onRescan = { viewModel.rescan() },
                    onOpenLibraries = onOpenLibraries
                )
            }
        }

        ShortsSpeedIndicator(
            fastForwarding = player.fastForwarding && playerSettings.showGestureIndicators,
            speed = player.fastForwardSpeed,
            modifier = Modifier.align(Alignment.Center)
        )

        ShortsGestureIndicatorLayer(
            feedback = gestures.feedback,
            landscape = false,
            controlsPosition = playerSettings.landscapeControlsPosition,
            modifier = Modifier.fillMaxSize()
        )

        AnimatedVisibility(
            visible = controlsVisible || showingEnd,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(260)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            ShortsTopBar(
                state = state,
                currentIndex = currentPage,
                showingEnd = showingEnd,
                onExit = onExit,
                onRescan = { viewModel.rescan() }
            )
        }

        if (!showingEnd && currentEntry != null) {
            if (player.error != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ShortsErrorCard(
                        message = player.error,
                        onRetry = { viewModel.retry() },
                        onDetails = { onOpenDetails(currentEntry.item.id) }
                    )
                }
            } else if (player.loading || player.buffering) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = controlsVisible && playerSettings.showPlaybackControls,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.BottomEnd)
            ) {
                Column(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(
                            end = EmbyDesign.spacing.sm,
                            bottom = bottomInset + EmbyDesign.spacing.md
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(playerSettings.controlSpacing.spacingDp.dp)
                ) {
                    ShortsActionButton(
                        icon = if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        label = if (player.playing) "Pause" else "Play",
                        scale = playerSettings.controlScale.scale,
                        onClick = {
                            viewModel.togglePlayPause()
                            controlsVisible = true
                        }
                    )
                    ShortsActionButton(
                        icon = if (player.muted) Icons.AutoMirrored.Rounded.VolumeOff
                        else Icons.AutoMirrored.Rounded.VolumeUp,
                        label = if (player.muted) "Unmute" else "Mute",
                        scale = playerSettings.controlScale.scale,
                        onClick = {
                            viewModel.toggleMute()
                            controlsVisible = true
                        }
                    )
                    ShortsActionButton(
                        icon = Icons.Rounded.Info,
                        label = "Details",
                        scale = playerSettings.controlScale.scale,
                        onClick = {
                            controlsVisible = true
                            onOpenDetails(currentEntry.item.id)
                        }
                    )
                    ShortsActionButton(
                        icon = Icons.Rounded.VideoLibrary,
                        label = "Libraries",
                        scale = playerSettings.controlScale.scale,
                        onClick = onOpenLibraries
                    )
                }
            }

            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.BottomStart)
            ) {
                ShortsBottomInfo(
                    state = state,
                    entry = currentEntry,
                    viewModel = viewModel,
                    wide = wide
                )
            }
        }
    }
}

@Composable
private fun ShortsPageBackdrop(
    entry: ShortsIndexEntry,
    serverUrl: String,
    accessToken: String,
    hideForVideo: Boolean
) {
    if (hideForVideo) {
        // Transparent so the shared PlayerView behind the pager is visible.
        Box(Modifier.fillMaxSize())
        return
    }
    val context = LocalContext.current
    val item = entry.item
    val primaryUrl = remember(
        serverUrl,
        item.id,
        item.imageTags,
        item.seriesId,
        item.seriesPrimaryImageTag,
        item.parentThumbItemId,
        item.parentThumbImageTag
    ) { resolveArtworkUrl(serverUrl, item, ArtworkKind.PRIMARY, 900) }
    val backdropUrl = remember(
        serverUrl,
        item.id,
        item.backdropTags,
        item.parentBackdropItemId,
        item.parentBackdropTags
    ) { resolveArtworkUrl(serverUrl, item, ArtworkKind.BACKDROP, 1400) }
    val artworkUrl = primaryUrl ?: backdropUrl

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (artworkUrl != null && accessToken.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(artworkUrl)
                    .addHeader("X-Emby-Token", accessToken)
                    .crossfade(false)
                    .build(),
                contentDescription = item.name,
                contentScale = if (primaryUrl != null) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = itemIcon(item),
                contentDescription = null,
                tint = EmbyDesign.colors.textMuted.copy(alpha = 0.5f),
                modifier = Modifier.size(64.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.40f),
                        0.35f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.78f)
                    )
                )
        )
    }
}

@Composable
private fun ShortsTopBar(
    state: ShortsUiState,
    currentIndex: Int,
    showingEnd: Boolean,
    onExit: () -> Unit,
    onRescan: () -> Unit,
    title: String = "Shorts"
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.75f),
                    1f to Color.Transparent
                )
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onExit) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close Shorts",
                tint = Color.White
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SmartDisplay,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accent,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
            if (state.scanning) {
                val progressText = scanProgressText(state.scanProgress) ?: "Updating Shorts…"
                Text(
                    text = "Updating · $progressText",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!showingEnd && state.items.isNotEmpty()) {
            Surface(
                color = Color(0x66000000),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Text(
                    text = "${currentIndex + 1} / ${state.items.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = onRescan, enabled = !state.scanning) {
            if (state.scanning) {
                CircularProgressIndicator(
                    color = EmbyDesign.colors.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Rescan Shorts",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun ShortsActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    showLabel: Boolean = true
) {
    val safeScale = if (scale.isFinite()) scale.coerceIn(0.8f, 1.25f) else 1f
    val visualDiameter = (40.dp * safeScale).coerceIn(32.dp, 46.dp)
    val iconSize = (22.dp * safeScale).coerceIn(18.dp, 27.dp)
    val columnWidth = if (showLabel) (64.dp * safeScale).coerceIn(52.dp, 76.dp) else 48.dp
    Column(
        modifier = modifier.width(columnWidth),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(visualDiameter)
                    .clip(CircleShape)
                    .background(Color(0x8C000000))
                    .border(1.dp, Color(0x33FFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.9f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ShortsBottomInfo(
    state: ShortsUiState,
    entry: ShortsIndexEntry,
    viewModel: ShortsViewModel,
    wide: Boolean
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    val item = entry.item
    val widthModifier = if (wide) {
        Modifier.widthIn(max = 560.dp).fillMaxWidth()
    } else {
        Modifier.fillMaxWidth()
    }
    Column(
        modifier = widthModifier
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.30f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Black.copy(alpha = 0.90f)
                )
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = EmbyDesign.spacing.lg,
                end = 80.dp,
                top = 42.dp,
                bottom = bottomInset + EmbyDesign.spacing.lg
            )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val libraryLabel = entry.libraryName.ifBlank { "Shorts" }
            Surface(
                color = Color(0x73000000),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = EmbyDesign.colors.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = libraryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val metaLine = shortMetadataLine(entry)
            if (metaLine.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = item.name.ifBlank { "Emby Short" },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (item.overview.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = item.overview,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.82f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(12.dp))
        ShortsProgressBar(
            viewModel = viewModel,
            activeItemId = state.player.activeItemId,
            durationHintMs = state.player.durationMs.takeIf { it > 0L }
                ?: ((entry.durationSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        )
    }
}

@Composable
private fun ShortsProgressBar(
    viewModel: ShortsViewModel,
    activeItemId: String?,
    durationHintMs: Long
) {
    var positionMs by remember(activeItemId) {
        mutableStateOf(viewModel.currentPositionMs().coerceAtLeast(0L))
    }
    var durationMs by remember(activeItemId) {
        mutableStateOf(viewModel.durationMs().takeIf { it > 0L } ?: durationHintMs)
    }
    LaunchedEffect(activeItemId) {
        while (isActive) {
            positionMs = viewModel.currentPositionMs().coerceAtLeast(0L)
            val duration = viewModel.durationMs()
            if (duration > 0L) durationMs = duration
            else if (durationMs <= 0L && durationHintMs > 0L) durationMs = durationHintMs
            delay(PROGRESS_UPDATE_MS)
        }
    }
    val total = durationMs.takeIf { it > 0L } ?: durationHintMs
    val fraction = if (total > 0L) {
        (positionMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x55FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .background(EmbyDesign.colors.accent)
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "${formatPlaybackMillis(positionMs)} / ${formatPlaybackMillis(total)}",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 1
        )
    }
}

@Composable
private fun ShortsErrorCard(
    message: String,
    onRetry: () -> Unit,
    onDetails: () -> Unit
) {
    GlassSurface(
        modifier = Modifier.widthIn(max = 360.dp),
        level = GlassLevel.DIALOG,
        shape = RoundedCornerShape(EmbyDesign.radius.xl),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = "Playback interrupted",
                style = MaterialTheme.typography.titleMedium,
                color = EmbyDesign.colors.textPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EmbyPrimaryButton(
                    text = "Retry",
                    onClick = onRetry,
                    icon = Icons.Rounded.Replay,
                    compact = true
                )
                EmbySecondaryButton(
                    text = "Details",
                    onClick = onDetails,
                    compact = true
                )
            }
        }
    }
}

@Composable
private fun ShortsEmptyOrScanningState(
    state: ShortsUiState,
    onExit: () -> Unit,
    onRescan: () -> Unit,
    onOpenLibraries: () -> Unit,
    landscape: Boolean = false
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(bottom = bottomInset)
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(start = 4.dp, top = 8.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onExit) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = if (landscape) "Close horizontal videos" else "Close Shorts",
                    tint = EmbyDesign.colors.textPrimary
                )
            }
            Text(
                text = if (landscape) "Horizontal Videos" else "Shorts",
                style = MaterialTheme.typography.titleMedium,
                color = EmbyDesign.colors.textPrimary
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp)
                .padding(top = 64.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!state.loaded || state.scanning) {
                CircularProgressIndicator(
                    color = EmbyDesign.colors.accent,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(42.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = if (!state.loaded) {
                        if (landscape) "Loading your video index…" else "Loading your Shorts index…"
                    } else {
                        if (landscape) "Scanning Emby libraries for landscape videos…"
                        else "Scanning Emby libraries for portrait videos…"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = EmbyDesign.colors.textPrimary,
                    textAlign = TextAlign.Center
                )
                val progressText = scanProgressText(state.scanProgress)
                if (progressText != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (landscape) {
                        "Horizontal videos are detected from real video-stream dimensions — portrait and square videos are excluded."
                    } else {
                        "Shorts are detected from real video-stream dimensions — landscape videos and videos longer than the configured limit are excluded."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    textAlign = TextAlign.Center
                )
                if (state.loaded && state.scanning) {
                    Spacer(Modifier.height(18.dp))
                    EmbySecondaryButton(
                        text = "Browse libraries while scanning",
                        onClick = onOpenLibraries
                    )
                }
            } else {
                Icon(
                    imageVector = if (landscape) Icons.Rounded.VideoLibrary else Icons.Rounded.SmartDisplay,
                    contentDescription = null,
                    tint = EmbyDesign.colors.textMuted,
                    modifier = Modifier.size(52.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = if (landscape) "No horizontal videos detected yet" else "No Shorts detected yet",
                    style = MaterialTheme.typography.headlineSmall,
                    color = EmbyDesign.colors.textPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                val message = when (state.scanStatus) {
                    ShortsScanStatus.COMPLETE ->
                        if (landscape) "The last library scan found no landscape videos."
                        else "The last library scan found no portrait videos within the Shorts limits."
                    ShortsScanStatus.PARTIAL,
                    ShortsScanStatus.FAILED,
                    ShortsScanStatus.INTERRUPTED ->
                        state.scanError.ifBlank {
                            if (landscape) "The last scan did not finish. Rescan to update the video index."
                            else "The last scan did not finish. Rescan to update the Shorts index."
                        }
                    ShortsScanStatus.CANCELLED ->
                        if (landscape) "The last scan was cancelled. Rescan to look for horizontal videos."
                        else "The last scan was cancelled. Rescan to look for Shorts."
                    ShortsScanStatus.NEVER,
                    ShortsScanStatus.SCANNING ->
                        if (landscape) "Run a scan to find landscape-oriented videos in your Emby libraries."
                        else "Run a scan to find portrait-oriented videos in your Emby libraries."
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = EmbyDesign.colors.textSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (landscape) {
                        "Videos are classified from their real stream dimensions. Landscape videos (width > height), including 1080p, 720p and 480p, are included."
                    } else {
                        "Videos are classified from their real stream dimensions. Landscape videos and videos longer than ${formatShortDuration(state.maxDurationSeconds.toDouble())} are excluded."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    textAlign = TextAlign.Center
                )
                if (!state.autoDetect) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Automatic detection is off in Settings. You can still rescan manually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.warning,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(20.dp))
                EmbyPrimaryButton(
                    text = "Rescan libraries",
                    onClick = onRescan,
                    icon = Icons.Rounded.Refresh
                )
                Spacer(Modifier.height(10.dp))
                EmbySecondaryButton(
                    text = "Browse libraries",
                    onClick = onOpenLibraries
                )
            }
        }
    }
}

@Composable
private fun ShortsEndPage(
    state: ShortsUiState,
    onReplay: () -> Unit,
    onRescan: () -> Unit,
    onOpenLibraries: () -> Unit
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = EmbyDesign.spacing.xxl)
            .padding(bottom = bottomInset),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = EmbyDesign.colors.accent,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "You've reached the end",
                style = MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${state.items.size} detected Short${if (state.items.size == 1) "" else "s"} in this feed. Watched Shorts stay in the feed so you can watch them again.",
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                textAlign = TextAlign.Center
            )
            if (state.scanning) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Updating Shorts…",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary
                    )
                }
            } else if (state.scanError.isNotBlank() &&
                state.scanStatus != ShortsScanStatus.COMPLETE
            ) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = state.scanError,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.warning,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(20.dp))
            EmbyPrimaryButton(
                text = "Replay from the start",
                onClick = onReplay,
                icon = Icons.Rounded.Replay,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            EmbySecondaryButton(
                text = if (state.scanning) "Scanning…" else "Rescan libraries",
                onClick = onRescan,
                enabled = !state.scanning,
                icon = Icons.Rounded.Refresh,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            EmbySecondaryButton(
                text = "Back to libraries",
                onClick = onOpenLibraries,
                icon = Icons.Rounded.VideoLibrary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Horizontal landscape Shorts feed. Shares the single playback controller and
 * PlayerView with the vertical feed, so only one Emby playback session exists
 * at a time.
 */
@OptIn(UnstableApi::class)
@Composable
private fun ShortsLandscapeFeed(
    state: ShortsUiState,
    viewModel: ShortsViewModel,
    session: SessionState.Active,
    playerView: PlayerView,
    onBack: () -> Unit,
    backLabel: String,
    backContentDescription: String,
    onOpenDetails: (String) -> Unit,
    onOpenLibraries: () -> Unit
) {
    val items = state.landscapeItems
    val serverUrl = session.session.serverUrl
    val accessToken = session.session.accessToken
    val scope = rememberCoroutineScope()
    val player = state.player
    val bottomInset = LocalEmbyContentBottomInset.current

    val latestItems by rememberUpdatedState(items)
    val initialPage = remember {
        val anchor = state.landscapeAnchorItemId
        if (anchor == null) items.size
        else items.indexOfFirst { it.item.id == anchor }.takeIf { it >= 0 } ?: 0
    }
    // Index == items.size is the end page, so the feed always has a valid
    // page even while the repository swaps items during a rescan.
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, items.size),
        pageCount = { latestItems.size + 1 }
    )
    val currentEntry = latestItems.getOrNull(pagerState.currentPage)
    val currentPage = pagerState.currentPage
    val showingEnd = currentPage >= latestItems.size
    val anchorIndex = state.landscapeAnchorItemId
        ?.let { anchor -> latestItems.indexOfFirst { it.item.id == anchor } }
        ?: latestItems.size

    var controlsVisible by remember { mutableStateOf(true) }
    val playerSettings = state.settings
    val gestures = rememberShortsGestures(
        settings = playerSettings,
        onTap = { if (!showingEnd) controlsVisible = !controlsVisible },
        onHoldStart = { viewModel.beginHoldToSeek2x() },
        onHoldEnd = { viewModel.endHoldToSeek2x() }
    )

    // Restore the ViewModel's feed position when items are reordered/removed.
    LaunchedEffect(anchorIndex, latestItems.size) {
        if (anchorIndex < 0 || anchorIndex > latestItems.size) return@LaunchedEffect
        if (anchorIndex != pagerState.currentPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(anchorIndex)
        }
    }

    // Report page changes immediately so the previous Short is stopped before
    // the swipe settles, and report settled pages to debounce loading.
    LaunchedEffect(viewModel, pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { index ->
                val list = latestItems
                viewModel.onLandscapePageChanged(index, list.getOrNull(index)?.item?.id)
            }
    }
    LaunchedEffect(viewModel, pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { index ->
                val list = latestItems
                viewModel.onLandscapePageSettled(index, list.getOrNull(index)?.item?.id)
            }
    }

    // Advance to the next landscape Short when the active video ends.
    LaunchedEffect(viewModel, pagerState) {
        viewModel.landscapeEvents.collect { event ->
            when (event) {
                ShortsLandscapeUiEvent.AdvanceToNext -> {
                    val list = latestItems
                    if (list.size > 1) {
                        val anchor = viewModel.state.value.landscapeAnchorItemId
                        val index = list.indexOfFirst { it.item.id == anchor }
                        val target = if (index >= 0 && index + 1 < list.size) index + 1 else list.size
                        if (target in 0..list.size && target != pagerState.currentPage) {
                            pagerState.animateScrollToPage(target)
                        }
                    }
                }
            }
        }
    }

    // Controls fade away during uninterrupted playback and return on tap or
    // whenever the page, error or ended state changes.
    LaunchedEffect(state.landscapeAnchorItemId) { controlsVisible = true }
    LaunchedEffect(player.error, player.ended) {
        if (player.error != null || player.ended) controlsVisible = true
    }
    LaunchedEffect(
        controlsVisible,
        player.activeItemId,
        player.playing,
        player.loading,
        player.error,
        player.ended,
        playerSettings.autoHideControls,
        playerSettings.controlsAutoHideMs
    ) {
        if (playerSettings.autoHideControls && controlsVisible && player.playing && !player.loading &&
            player.error == null && !player.ended
        ) {
            delay(playerSettings.controlsAutoHideMs.coerceAtLeast(0).toLong())
            val latest = viewModel.state.value.player
            if (latest.playing && latest.error == null && !latest.ended) {
                controlsVisible = false
            }
        }
    }

    val exoPlayer = if (player.playerGeneration > 0) viewModel.playerForView() else null
    val showPlayer = player.activeItemId != null && player.error == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(gestures.modifier)
    ) {
        // Single shared player surface behind the horizontal pager. Page
        // backdrops are transparent while the active Short's video is ready,
        // so the video fills the feed (PlayerView uses RESIZE_MODE_FIT).
        AndroidView(
            factory = { playerView },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                view.visibility = if (showPlayer) View.VISIBLE else View.INVISIBLE
            }
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondBoundsPageCount = 1,
            key = { page ->
                if (page < latestItems.size) "landscape-${latestItems[page].item.id}" else "landscape-end"
            }
        ) { page ->
            val entry = latestItems.getOrNull(page)
            if (entry != null) {
                val videoReady = player.activeItemId == entry.item.id &&
                    player.error == null &&
                    !player.loading &&
                    player.playerGeneration > 0
                ShortsLandscapePageBackdrop(
                    entry = entry,
                    serverUrl = serverUrl,
                    accessToken = accessToken,
                    hideForVideo = videoReady
                )
            } else {
                ShortsLandscapeEndPage(
                    state = state,
                    onReplay = { scope.launch { pagerState.scrollToPage(0) } },
                    onRescan = { viewModel.rescan() },
                    onBack = onBack,
                    backLabel = backLabel
                )
            }
        }

        ShortsSpeedIndicator(
            fastForwarding = player.fastForwarding && playerSettings.showGestureIndicators,
            speed = player.fastForwardSpeed,
            modifier = Modifier.align(Alignment.Center)
        )

        ShortsGestureIndicatorLayer(
            feedback = gestures.feedback,
            landscape = true,
            controlsPosition = playerSettings.landscapeControlsPosition,
            modifier = Modifier.fillMaxSize()
        )

        AnimatedVisibility(
            visible = controlsVisible || showingEnd,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(260)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            ShortsLandscapeTopBar(
                state = state,
                currentIndex = currentPage,
                showingEnd = showingEnd,
                onBack = onBack,
                backContentDescription = backContentDescription,
                onRescan = { viewModel.rescan() }
            )
        }

        if (!showingEnd && currentEntry != null) {
            if (player.error != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ShortsErrorCard(
                        message = player.error,
                        onRetry = { viewModel.retry() },
                        onDetails = { onOpenDetails(currentEntry.item.id) }
                    )
                }
            } else if (player.loading || player.buffering) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = controlsVisible && playerSettings.showPlaybackControls,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.fillMaxSize()
            ) {
                val onRight = playerSettings.landscapeControlsPosition == ShortsLandscapeControlsPosition.RIGHT
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(top = 56.dp, bottom = EmbyDesign.spacing.md)
                ) {
                    // Landscape action column: vertically centered on the right
                    // edge by default, compact icon-only buttons with 48 dp
                    // touch targets, kept clear of the top bar and bottom bar.
                    Column(
                        modifier = Modifier
                            .align(if (onRight) Alignment.CenterEnd else Alignment.CenterStart)
                            .padding(
                                start = if (onRight) 0.dp else EmbyDesign.spacing.md,
                                end = if (onRight) EmbyDesign.spacing.md else 0.dp
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(playerSettings.controlSpacing.spacingDp.dp)
                    ) {
                        ShortsActionButton(
                            icon = if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            label = if (player.playing) "Pause" else "Play",
                            scale = playerSettings.controlScale.scale,
                            showLabel = false,
                            onClick = {
                                viewModel.togglePlayPause()
                                controlsVisible = true
                            }
                        )
                        ShortsActionButton(
                            icon = if (player.muted) Icons.AutoMirrored.Rounded.VolumeOff
                            else Icons.AutoMirrored.Rounded.VolumeUp,
                            label = if (player.muted) "Unmute" else "Mute",
                            scale = playerSettings.controlScale.scale,
                            showLabel = false,
                            onClick = {
                                viewModel.toggleMute()
                                controlsVisible = true
                            }
                        )
                        ShortsActionButton(
                            icon = Icons.Rounded.Info,
                            label = "Details",
                            scale = playerSettings.controlScale.scale,
                            showLabel = false,
                            onClick = {
                                controlsVisible = true
                                onOpenDetails(currentEntry.item.id)
                            }
                        )
                        ShortsActionButton(
                            icon = Icons.Rounded.VideoLibrary,
                            label = "Libraries",
                            scale = playerSettings.controlScale.scale,
                            showLabel = false,
                            onClick = onOpenLibraries
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.BottomStart)
            ) {
                ShortsBottomInfo(
                    state = state,
                    entry = currentEntry,
                    viewModel = viewModel,
                    wide = true
                )
            }
        }
    }
}

/**
 * Landscape page backdrop: backdrop artwork first (wide artwork suits the
 * landscape format), with portrait artwork and the item glyph as fallback.
 */
@Composable
private fun ShortsLandscapePageBackdrop(
    entry: ShortsIndexEntry,
    serverUrl: String,
    accessToken: String,
    hideForVideo: Boolean
) {
    if (hideForVideo) {
        // Transparent so the shared PlayerView behind the pager is visible.
        Box(Modifier.fillMaxSize())
        return
    }
    val context = LocalContext.current
    val item = entry.item
    val backdropUrl = remember(
        serverUrl,
        item.id,
        item.backdropTags,
        item.parentBackdropItemId,
        item.parentBackdropTags
    ) {
        resolveArtworkUrl(serverUrl, item, ArtworkKind.BACKDROP, 1600) ?: resolveArtworkUrl(
            serverUrl,
            item,
            ArtworkKind.PRIMARY,
            900
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (backdropUrl != null && accessToken.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(backdropUrl)
                    .addHeader("X-Emby-Token", accessToken)
                    .crossfade(false)
                    .build(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val primaryUrl = resolveArtworkUrl(serverUrl, item, ArtworkKind.PRIMARY, 900)
            if (primaryUrl != null && accessToken.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(primaryUrl)
                        .addHeader("X-Emby-Token", accessToken)
                        .crossfade(false)
                        .build(),
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = itemIcon(item),
                    contentDescription = null,
                    tint = EmbyDesign.colors.textMuted.copy(alpha = 0.5f),
                    modifier = Modifier.size(64.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.40f),
                        0.35f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.78f)
                    )
                )
        )
    }
}

/**
 * Top bar for the landscape feed: back to the portrait Shorts feed, title and
 * progress counter.
 */
@Composable
private fun ShortsLandscapeTopBar(
    state: ShortsUiState,
    currentIndex: Int,
    showingEnd: Boolean,
    onBack: () -> Unit,
    backContentDescription: String,
    onRescan: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.75f),
                    1f to Color.Transparent
                )
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.Rounded.ArrowBack,
                contentDescription = backContentDescription,
                tint = Color.White
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Tv,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accent,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Horizontal Videos",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
            if (state.scanning) {
                val progressText = scanProgressText(state.scanProgress) ?: "Updating Shorts…"
                Text(
                    text = "Updating · $progressText",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!showingEnd && state.landscapeItems.isNotEmpty()) {
            Surface(
                color = Color(0x66000000),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Text(
                    text = "${currentIndex + 1} / ${state.landscapeItems.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = onRescan, enabled = !state.scanning) {
            if (state.scanning) {
                CircularProgressIndicator(
                    color = EmbyDesign.colors.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Rescan Shorts",
                    tint = Color.White
                )
            }
        }
    }
}

/**
 * End-of-feed page for the landscape feed.
 */
@Composable
private fun ShortsLandscapeEndPage(
    state: ShortsUiState,
    onReplay: () -> Unit,
    onRescan: () -> Unit,
    onBack: () -> Unit,
    backLabel: String
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(EmbyDesign.colors.background)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = EmbyDesign.spacing.xxl)
            .padding(bottom = bottomInset),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = EmbyDesign.colors.accent,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "You've reached the end",
                style = MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${state.landscapeItems.size} landscape video${if (state.landscapeItems.size == 1) "" else "s"} in this feed.",
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                textAlign = TextAlign.Center
            )
            if (state.scanning) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Updating Shorts…",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary
                    )
                }
            } else if (state.scanError.isNotBlank() && state.scanStatus != ShortsScanStatus.COMPLETE) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = state.scanError,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.warning,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(20.dp))
            EmbyPrimaryButton(
                text = "Replay from the start",
                onClick = onReplay,
                icon = Icons.Rounded.Replay,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            EmbySecondaryButton(
                text = if (state.scanning) "Scanning…" else "Rescan libraries",
                onClick = onRescan,
                enabled = !state.scanning,
                icon = Icons.Rounded.Refresh,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            EmbySecondaryButton(
                text = backLabel,
                onClick = onBack,
                icon = Icons.Rounded.ArrowBack,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun scanProgressText(progress: ShortsScanProgress): String? {
    val parts = mutableListOf<String>()
    if (progress.totalLibraries > 0) {
        parts.add("${progress.librariesCompleted}/${progress.totalLibraries} libraries")
    }
    if (progress.itemsProcessed > 0) parts.add("${progress.itemsProcessed} items")
    if (parts.isEmpty()) return null
    return parts.joinToString(" · ")
}

private fun shortMetadataLine(entry: ShortsIndexEntry): String {
    val item = entry.item
    val parts = mutableListOf<String>()
    if (item.isEpisode && item.seriesName.isNotBlank()) parts.add(item.seriesName)
    val duration = entry.durationSeconds ?: (item.runTimeTicks / 10_000_000.0).takeIf { it > 0.0 }
    if (duration != null) parts.add(formatShortDuration(duration))
    if (duration == null) parts.add("Emby video")
    item.productionYear?.takeIf { it > 0 }?.let { parts.add(it.toString()) }
    item.communityRating?.takeIf { it > 0f }?.let {
        parts.add(String.format(Locale.US, "★ %.1f", it))
    }
    return parts.joinToString(" · ")
}

private fun formatPlaybackMillis(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private const val PROGRESS_UPDATE_MS = 250L

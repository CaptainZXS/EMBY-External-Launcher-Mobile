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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import com.mediaremote.app.ShortsLandscapeFeedOrder
import com.mediaremote.app.ShortsPlaylistPickerState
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
import com.mediaremote.app.SkipIntroRules
import com.mediaremote.app.SmartChapter
import com.mediaremote.app.SmartChaptersSettings
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.fieldColors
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
    onExit: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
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

    // System back / swipe-back always exits the player to the previous screen,
    // in both portrait and landscape. There is no dedicated in-app back button.
    BackHandler(onBack = { onExit() })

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
                    onOpenDetails = onOpenDetails
                )
            }
        } else if (state.items.isEmpty()) {
            ShortsEmptyOrScanningState(
                state = state,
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
                onOpenLibraries = onOpenLibraries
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
    onOpenLibraries: () -> Unit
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
    var fullscreen by remember { mutableStateOf(false) }
    var chaptersDialog by remember { mutableStateOf(false) }
    var smartChapters by remember { mutableStateOf<List<SmartChapter>>(emptyList()) }
    val playerSettings = state.settings
    val gestures = rememberShortsGestures(
        settings = playerSettings,
        onTap = { if (!showingEnd && !fullscreen) controlsVisible = !controlsVisible },
        onHoldStart = { viewModel.beginHoldToSeek2x() },
        onHoldEnd = { viewModel.endHoldToSeek2x() },
        fullscreen = fullscreen,
        onHoldSide = { isRight -> viewModel.beginHoldToSeek2x(isRight) }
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

    // Background Smart Chapters analysis + cached chapter refresh for the active Short.
    LaunchedEffect(player.activeItemId) {
        val activeId = player.activeItemId
        if (activeId != null) viewModel.ensureSmartChapters(activeId)
        while (isActive) {
            smartChapters = viewModel.smartChaptersFor(activeId)
            delay(PROGRESS_UPDATE_MS)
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
                    onRescan = { viewModel.rescan() }
                )
            }
        }

        ShortsSpeedIndicator(
            fastForwarding = player.fastForwarding && playerSettings.showGestureIndicators,
            rewinding = player.rewinding && playerSettings.showGestureIndicators,
            speed = player.fastForwardSpeed,
            modifier = Modifier.align(Alignment.Center)
        )

        ShortsGestureIndicatorLayer(
            feedback = gestures.feedback,
            landscape = false,
            controlsPosition = playerSettings.landscapeControlsPosition,
            modifier = Modifier.fillMaxSize()
        )

        if (fullscreen && !showingEnd) {
            ShortsCinemaIconButton(
                icon = Icons.Rounded.FullscreenExit,
                label = "Exit fullscreen",
                size = 48.dp,
                onClick = { fullscreen = false },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(end = EmbyDesign.spacing.md, top = EmbyDesign.spacing.md)
            )
        }

        AnimatedVisibility(
            visible = !fullscreen && (controlsVisible || showingEnd),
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
                onRescan = { viewModel.rescan() },
                onToggleFullscreen = { fullscreen = true }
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
                visible = !fullscreen && controlsVisible && playerSettings.showPlaybackControls,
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
                    if (smartChapters.isNotEmpty()) {
                        ShortsActionButton(
                            icon = Icons.AutoMirrored.Rounded.List,
                            label = "Smart Chapters",
                            scale = playerSettings.controlScale.scale,
                            onClick = {
                                controlsVisible = true
                                chaptersDialog = true
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !fullscreen && controlsVisible,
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

            if (state.skipIntro.enabled && player.activeItemId == currentEntry.item.id &&
                player.error == null && !player.ended && player.durationMs > 1_000L
            ) {
                ShortsSkipIntroButton(
                    label = "Skip Intro · ${SkipIntroRules.formatDuration(state.skipIntro.seconds)}",
                    onClick = { viewModel.skipIntro() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(bottom = if (fullscreen) EmbyDesign.spacing.lg else bottomInset + 96.dp)
                )
            }
        }
    }
    if (chaptersDialog && currentEntry != null) {
        val activeId = currentEntry.item.id
        ShortsSmartChaptersDialog(
            chapters = smartChapters,
            currentPositionMs = viewModel.currentPositionMs(),
            onSeek = { viewModel.seekToChapter(it); chaptersDialog = false },
            onAdd = { title -> viewModel.addManualSmartChapter(activeId, title, viewModel.currentPositionMs()) },
            onDelete = { id -> viewModel.deleteSmartChapter(activeId, id) },
            onDismiss = { chaptersDialog = false }
        )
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

/**
 * Compact glass control used by both feeds' top bar. Own touch target consumes
 * its own pointer input so taps on controls never toggle the player overlays.
 */
@Composable
private fun ShortsCinemaIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0x99000000))
            .border(1.dp, Color(0x33FFFFFF), CircleShape)
            .clickable(role = Role.Button, enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = label
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = EmbyDesign.colors.accentBright,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp)
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) tint else tint.copy(alpha = 0.45f),
                modifier = Modifier.size((size * 0.5f).coerceIn(18.dp, 22.dp))
            )
        }
    }
}

/** Persistent Skip Intro pill shared by vertical and horizontal Shorts feeds. */
@Composable
private fun ShortsSkipIntroButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassSurface(
        modifier = modifier,
        level = GlassLevel.FAB,
        shape = RoundedCornerShape(EmbyDesign.radius.pill),
        onClick = onClick,
        onClickLabel = label
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Rounded.FastForward,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Application-owned Smart Chapters list for Shorts, with tap-to-seek and manual CRUD. */
@Composable
private fun ShortsSmartChaptersDialog(
    chapters: List<SmartChapter>,
    currentPositionMs: Long,
    onSeek: (Long) -> Unit,
    onAdd: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newTitle by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = EmbyDesign.colors.surfaceElevated,
        title = {
            Text(
                text = "Smart Chapters",
                color = EmbyDesign.colors.textPrimary,
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    text = "Generated on this device from audio. Emby chapters are unaffected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textSecondary
                )
                Spacer(Modifier.height(8.dp))
                if (chapters.isEmpty()) {
                    Text(
                        text = "No Smart Chapters yet for this video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = EmbyDesign.colors.textSecondary
                    )
                }
                chapters.forEach { chapter ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeek(chapter.startMs) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${formatPlaybackMillis(chapter.startMs)}  ${chapter.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = EmbyDesign.colors.textPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = if (chapter.isManual) "Manual chapter" else "Smart · ${chapter.categoryLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmbyDesign.colors.accentBright
                            )
                        }
                        TextButton(onClick = { onDelete(chapter.chapterId) }) {
                            Text("Delete", color = EmbyDesign.colors.error)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("Add chapter at ${formatPlaybackMillis(currentPositionMs)}") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        onAdd(newTitle.ifBlank { "Chapter ${formatPlaybackMillis(currentPositionMs)}" })
                        newTitle = ""
                    }
                ) {
                    Text("Add Smart Chapter", color = EmbyDesign.colors.accentBright)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun ShortsTopBar(
    state: ShortsUiState,
    currentIndex: Int,
    showingEnd: Boolean,
    onRescan: () -> Unit,
    onToggleFullscreen: () -> Unit,
    title: String = "Shorts"
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = EmbyDesign.spacing.sm,
                end = EmbyDesign.spacing.md,
                top = EmbyDesign.spacing.sm,
                bottom = EmbyDesign.spacing.sm
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(EmbyDesign.radius.pill))
                .background(Color(0x99000000))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(EmbyDesign.radius.pill))
                .padding(horizontal = EmbyDesign.spacing.md, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.SmartDisplay,
                contentDescription = null,
                tint = EmbyDesign.colors.accentBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1
                )
                if (state.scanning) {
                    val progressText = scanProgressText(state.scanProgress) ?: "Updating Shorts…"
                    Text(
                        text = "Updating · $progressText",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (!showingEnd && state.items.isNotEmpty()) {
            Surface(
                color = Color(0x99000000),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Text(
                    text = "${currentIndex + 1} / ${state.items.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        ShortsCinemaIconButton(
            icon = Icons.Rounded.Refresh,
            label = "Rescan Shorts",
            onClick = onRescan,
            enabled = !state.scanning,
            loading = state.scanning,
            size = 38.dp
        )
        if (!showingEnd && state.items.isNotEmpty()) {
            ShortsCinemaIconButton(
                icon = Icons.Rounded.Fullscreen,
                label = "Enter fullscreen",
                onClick = onToggleFullscreen,
                size = 44.dp
            )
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
    showLabel: Boolean = true,
    tint: Color = Color.White,
    highlighted: Boolean = false
) {
    val safeScale = if (scale.isFinite()) scale.coerceIn(0.8f, 1.25f) else 1f
    val visualDiameter = (40.dp * safeScale).coerceIn(32.dp, 46.dp)
    val iconSize = (21.dp * safeScale).coerceIn(18.dp, 26.dp)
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
                    .background(if (highlighted) Color(0xB3092E16) else Color(0x99000000))
                    .border(
                        1.dp,
                        if (highlighted) EmbyDesign.colors.accent.copy(alpha = 0.75f)
                        else Color(0x38FFFFFF),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (highlighted) EmbyDesign.colors.accentBright else tint,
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
                    0.38f to Color.Black.copy(alpha = 0.44f),
                    1f to Color.Black.copy(alpha = 0.84f)
                )
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = EmbyDesign.spacing.lg,
                end = 80.dp,
                top = EmbyDesign.spacing.xxxl,
                bottom = bottomInset + EmbyDesign.spacing.lg
            )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val libraryLabel = entry.libraryName.ifBlank { "Shorts" }
            Surface(
                color = Color(0x80000000),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = EmbyDesign.colors.accentBright,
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
                Spacer(Modifier.width(EmbyDesign.spacing.sm))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(EmbyDesign.spacing.sm))
        Text(
            text = item.name.ifBlank { "Emby Short" },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (item.overview.isNotBlank()) {
            Spacer(Modifier.height(EmbyDesign.spacing.xs))
            Text(
                text = item.overview,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.82f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(EmbyDesign.spacing.md))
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
    var smartMarkers by remember(activeItemId) {
        mutableStateOf(viewModel.smartChaptersFor(activeItemId).map { it.startMs })
    }
    LaunchedEffect(activeItemId) {
        while (isActive) {
            positionMs = viewModel.currentPositionMs().coerceAtLeast(0L)
            smartMarkers = viewModel.smartChaptersFor(activeItemId).map { it.startMs }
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
                .clip(RoundedCornerShape(EmbyDesign.radius.pill))
                .background(Color(0x4DFFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .background(EmbyDesign.colors.accentBright)
            )
            if (total > 0L) {
                for (markerMs in smartMarkers.take(SmartChaptersSettings.MAX_CHAPTERS_PER_ITEM)) {
                    if (markerMs !in 0L..total) continue
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(markerMs.toFloat() / total.toFloat())
                            .align(Alignment.CenterStart)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(2.dp)
                                .height(9.dp)
                                .background(Color.White)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(EmbyDesign.spacing.md))
        Text(
            text = "${formatPlaybackMillis(positionMs)} / ${formatPlaybackMillis(total)}",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.9f),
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
                .padding(start = 16.dp, top = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
    onRescan: () -> Unit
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
        }
    }
}

/**
 * Independent horizontal landscape video feed. Uses this route's own
 * ShortsViewModel, pager, event flow and playback controller, so vertical
 * Shorts playback is never affected by landscape UI or sorting changes.
 */
@OptIn(UnstableApi::class)
@Composable
private fun ShortsLandscapeFeed(
    state: ShortsUiState,
    viewModel: ShortsViewModel,
    session: SessionState.Active,
    playerView: PlayerView,
    onOpenDetails: (String) -> Unit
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
    // Fullscreen (cinema) hides every overlay and reveals on a screen tap.
    // Lock hides every overlay except the unlock button; swipes still navigate.
    var cinemaMode by remember { mutableStateOf(false) }
    var controlsLocked by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var chaptersDialog by remember { mutableStateOf(false) }
    var smartChapters by remember { mutableStateOf<List<SmartChapter>>(emptyList()) }
    val chromeVisible = !cinemaMode && !controlsLocked
    val effectiveControlsVisible = chromeVisible && controlsVisible
    val playerSettings = state.settings

    BackHandler(enabled = state.playlistPicker.open) {
        viewModel.closePlaylistPicker()
    }

    val gestures = rememberShortsGestures(
        settings = playerSettings,
        onTap = {
            if (showingEnd || state.playlistPicker.open) return@rememberShortsGestures
            when {
                controlsLocked -> Unit // Unlock only through the lock button.
                cinemaMode -> {
                    cinemaMode = false
                    controlsVisible = true
                }
                else -> controlsVisible = !controlsVisible
            }
        },
        onHoldStart = { viewModel.beginHoldToSeek2x() },
        onHoldEnd = { viewModel.endHoldToSeek2x() },
        edgeGesturesEnabled = !controlsLocked,
        fullscreen = cinemaMode,
        onHoldSide = { isRight -> viewModel.beginHoldToSeek2x(isRight) }
    )

    // Restore the ViewModel's feed position when items are reordered/removed.
    // During a sort change the ViewModel suppresses intermediate page callbacks
    // so the active playback session is never stopped.
    LaunchedEffect(anchorIndex, latestItems.size) {
        if (viewModel.isLandscapeFeedSyncing) return@LaunchedEffect
        if (anchorIndex < 0 || anchorIndex > latestItems.size) return@LaunchedEffect
        if (anchorIndex != pagerState.currentPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(anchorIndex)
        }
    }

    LaunchedEffect(state.landscapeFeedOrder, state.landscapeRandomSeed) {
        if (!viewModel.isLandscapeFeedSyncing) return@LaunchedEffect
        val target = state.landscapeAnchorItemId?.let { anchor ->
            latestItems.indexOfFirst { it.item.id == anchor }
        } ?: -1
        try {
            if (target in 0..latestItems.size && target != pagerState.currentPage) {
                pagerState.scrollToPage(target)
            }
        } finally {
            viewModel.endLandscapeFeedSync()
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

    // Background Smart Chapters analysis + cached chapter refresh for the active video.
    LaunchedEffect(player.activeItemId) {
        val activeId = player.activeItemId
        if (activeId != null) viewModel.ensureSmartChapters(activeId)
        while (isActive) {
            smartChapters = viewModel.smartChaptersFor(activeId)
            delay(PROGRESS_UPDATE_MS)
        }
    }

    // Controls fade away during uninterrupted playback and return on tap or
    // whenever the page, error or ended state changes. Cinema/lock modes stay
    // hidden until explicitly revealed.
    LaunchedEffect(state.landscapeAnchorItemId) {
        if (chromeVisible) {
            controlsVisible = true
            sortMenuExpanded = false
        }
    }
    LaunchedEffect(player.error, player.ended) {
        if (player.error != null || player.ended) {
            cinemaMode = false
            controlsLocked = false
            controlsVisible = true
        }
    }
    LaunchedEffect(state.playlistPicker.open) {
        if (state.playlistPicker.open) {
            sortMenuExpanded = false
            cinemaMode = false
            controlsLocked = false
            controlsVisible = true
        }
    }
    LaunchedEffect(
        effectiveControlsVisible,
        cinemaMode,
        controlsLocked,
        state.playlistPicker.open,
        player.activeItemId,
        player.playing,
        player.loading,
        player.error,
        player.ended,
        playerSettings.autoHideControls,
        playerSettings.controlsAutoHideMs
    ) {
        if (playerSettings.autoHideControls && effectiveControlsVisible && player.playing &&
            !player.loading && player.error == null && !player.ended && !state.playlistPicker.open
        ) {
            delay(playerSettings.controlsAutoHideMs.coerceAtLeast(0).toLong())
            val latest = viewModel.state.value.player
            if (latest.playing && latest.error == null && !latest.ended) {
                controlsVisible = false
                sortMenuExpanded = false
            }
        }
    }

    val exoPlayer = if (player.playerGeneration > 0) viewModel.playerForView() else null
    val showPlayer = player.activeItemId != null && player.error == null
    val showIndicators = playerSettings.showGestureIndicators && chromeVisible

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
                    onRescan = { viewModel.rescan() }
                )
            }
        }

        ShortsSpeedIndicator(
            fastForwarding = player.fastForwarding && showIndicators,
            rewinding = player.rewinding && showIndicators,
            speed = player.fastForwardSpeed,
            modifier = Modifier.align(Alignment.Center)
        )

        if (showIndicators) {
            ShortsGestureIndicatorLayer(
                feedback = gestures.feedback,
                landscape = true,
                controlsPosition = playerSettings.landscapeControlsPosition,
                modifier = Modifier.fillMaxSize()
            )
        }

        // In fullscreen (cinema) mode, keep an accessible exit control on screen.
        if (cinemaMode && !controlsLocked && !showingEnd) {
            ShortsCinemaIconButton(
                icon = Icons.Rounded.FullscreenExit,
                label = "Exit fullscreen",
                size = 48.dp,
                onClick = { cinemaMode = false },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(end = EmbyDesign.spacing.md, top = EmbyDesign.spacing.md)
            )
        }

        // Only the lock button remains when the interface is locked. Everything
        // else (including timestamps and scrims) is removed for a clean frame.
        AnimatedVisibility(
            visible = controlsLocked && !showingEnd,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(
                    end = EmbyDesign.spacing.md,
                    top = EmbyDesign.spacing.sm
                )
        ) {
            ShortsCinemaIconButton(
                icon = Icons.Rounded.LockOpen,
                label = "Unlock controls",
                tint = EmbyDesign.colors.accentBright,
                onClick = {
                    controlsLocked = false
                    controlsVisible = true
                }
            )
        }

        AnimatedVisibility(
            visible = showingEnd || effectiveControlsVisible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            ShortsLandscapeTopBar(
                state = state,
                currentIndex = currentPage,
                showingEnd = showingEnd,
                cinemaMode = cinemaMode,
                sortMenuExpanded = sortMenuExpanded,
                onToggleSortMenu = { sortMenuExpanded = !sortMenuExpanded },
                onSelectOrder = { order ->
                    viewModel.setLandscapeOrder(order)
                    sortMenuExpanded = false
                },
                onRescan = { viewModel.rescan() },
                onToggleFullscreen = {
                    cinemaMode = !cinemaMode
                    controlsVisible = true
                    sortMenuExpanded = false
                },
                onLock = {
                    controlsLocked = true
                    cinemaMode = false
                    controlsVisible = false
                    sortMenuExpanded = false
                }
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

            // Aligned directly to the side so no full-screen hit box ever
            // intercepts horizontal pager swipes.
            AnimatedVisibility(
                visible = effectiveControlsVisible && playerSettings.showPlaybackControls,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier
                    .align(
                        if (playerSettings.landscapeControlsPosition == ShortsLandscapeControlsPosition.RIGHT) {
                            Alignment.CenterEnd
                        } else {
                            Alignment.CenterStart
                        }
                    )
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(
                        start = if (playerSettings.landscapeControlsPosition == ShortsLandscapeControlsPosition.RIGHT) {
                            0.dp
                        } else {
                            EmbyDesign.spacing.md
                        },
                        end = if (playerSettings.landscapeControlsPosition == ShortsLandscapeControlsPosition.RIGHT) {
                            EmbyDesign.spacing.md
                        } else {
                            0.dp
                        }
                    )
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(
                        playerSettings.controlSpacing.spacingDp.dp.coerceIn(4.dp, 10.dp)
                    )
                ) {
                    val isFavorite = currentEntry.item.userData.favorite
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
                        icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        label = if (isFavorite) "Remove from favorites" else "Add to favorites",
                        scale = playerSettings.controlScale.scale,
                        showLabel = false,
                        highlighted = isFavorite,
                        onClick = {
                            viewModel.toggleLandscapeFavorite(currentEntry.item.id)
                            controlsVisible = true
                        }
                    )
                    ShortsActionButton(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "Add to playlist",
                        scale = playerSettings.controlScale.scale,
                        showLabel = false,
                        onClick = {
                            controlsVisible = true
                            viewModel.openPlaylistPicker(currentEntry.item.id)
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
                    if (smartChapters.isNotEmpty()) {
                        ShortsActionButton(
                            icon = Icons.AutoMirrored.Rounded.List,
                            label = "Smart Chapters",
                            scale = playerSettings.controlScale.scale,
                            showLabel = false,
                            onClick = {
                                controlsVisible = true
                                chaptersDialog = true
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = effectiveControlsVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.BottomStart)
            ) {
                ShortsLandscapeBottomInfo(entry = currentEntry)
            }

            // All time information (elapsed, total, remaining) lives on the
            // right-hand side, paired with a thin cinematic bottom progress line.
            AnimatedVisibility(
                visible = effectiveControlsVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(240)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                ShortsLandscapeTimeline(
                    viewModel = viewModel,
                    activeItemId = player.activeItemId,
                    durationHintMs = player.durationMs.takeIf { it > 0L }
                        ?: ((currentEntry.durationSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L),
                    bottomInset = bottomInset,
                    smartMarkers = smartChapters.map { it.startMs }
                )
            }

            if (state.skipIntro.enabled && !controlsLocked && player.activeItemId == currentEntry.item.id &&
                player.error == null && !player.ended && player.durationMs > 1_000L
            ) {
                ShortsSkipIntroButton(
                    label = "Skip Intro · ${SkipIntroRules.formatDuration(state.skipIntro.seconds)}",
                    onClick = { viewModel.skipIntro() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(end = EmbyDesign.spacing.lg, bottom = bottomInset + 64.dp)
                )
            }
        }

        // Transient confirmation for favorite and playlist actions.
        AnimatedVisibility(
            visible = state.landscapeActionMessage.isNotBlank() && chromeVisible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomInset + 64.dp)
        ) {
            Surface(
                color = Color(0xE6141414),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x3AFFFFFF))
            ) {
                Text(
                    text = state.landscapeActionMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        if (state.playlistPicker.open) {
            ShortsPlaylistDialog(
                picker = state.playlistPicker,
                onDismiss = { viewModel.closePlaylistPicker() },
                onAdd = { playlistId -> viewModel.addItemToPlaylist(playlistId) },
                onCreate = { name -> viewModel.createPlaylistAndAdd(name) },
                onRetry = { viewModel.openPlaylistPicker(state.playlistPicker.itemId.orEmpty()) }
            )
        }

        if (chaptersDialog && currentEntry != null) {
            val activeId = currentEntry.item.id
            ShortsSmartChaptersDialog(
                chapters = smartChapters,
                currentPositionMs = viewModel.currentPositionMs(),
                onSeek = { viewModel.seekToChapter(it); chaptersDialog = false },
                onAdd = { title -> viewModel.addManualSmartChapter(activeId, title, viewModel.currentPositionMs()) },
                onDelete = { id -> viewModel.deleteSmartChapter(activeId, id) },
                onDismiss = { chaptersDialog = false }
            )
        }
    }
}

/** Compact landscape metadata: title and library context only, no time info. */
@Composable
private fun ShortsLandscapeBottomInfo(entry: ShortsIndexEntry) {
    val item = entry.item
    val bottomInset = LocalEmbyContentBottomInset.current
    Column(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.66f)
                )
            )
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = EmbyDesign.spacing.lg,
                end = EmbyDesign.spacing.md,
                top = EmbyDesign.spacing.xxxl,
                bottom = bottomInset + EmbyDesign.spacing.xl
            )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = Color(0x80000000),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = EmbyDesign.colors.accentBright,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = entry.libraryName.ifBlank { "Videos" },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            val meta = landscapeMetadataLine(entry)
            if (meta.isNotBlank()) {
                Spacer(Modifier.width(EmbyDesign.spacing.sm))
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.name.ifBlank { "Emby video" },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Right-aligned playback timestamp (elapsed / total plus remaining) with a
 * slim full-width progress line at the bottom edge.
 */
@Composable
private fun ShortsLandscapeTimeline(
    viewModel: ShortsViewModel,
    activeItemId: String?,
    durationHintMs: Long,
    bottomInset: Dp,
    smartMarkers: List<Long> = emptyList()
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
    } else 0f
    val remaining = (total - positionMs).coerceAtLeast(0L)

    Column(Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(
                    end = EmbyDesign.spacing.md,
                    bottom = bottomInset + EmbyDesign.spacing.sm
                ),
            contentAlignment = Alignment.BottomEnd
        ) {
            Surface(
                color = Color(0xA6000000),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatPlaybackMillis(positionMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1
                    )
                    Text(
                        text = " / ${formatPlaybackMillis(total)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1
                    )
                    Spacer(Modifier.width(EmbyDesign.spacing.sm))
                    Text(
                        text = "-${formatPlaybackMillis(remaining)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmbyDesign.colors.accentBright,
                        maxLines = 1
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(Color(0x44FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .background(EmbyDesign.colors.accentBright)
            )
            if (total > 0L) {
                for (markerMs in smartMarkers.take(SmartChaptersSettings.MAX_CHAPTERS_PER_ITEM)) {
                    if (markerMs !in 0L..total) continue
                    val label = "Smart Chapter at ${formatPlaybackMillis(markerMs)}"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(markerMs.toFloat() / total.toFloat())
                            .align(Alignment.CenterStart)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(14.dp)
                                .height(18.dp)
                                .clickable(onClickLabel = label) { viewModel.seekToChapter(markerMs) }
                                .semantics { contentDescription = label },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .height(9.dp)
                                    .background(Color.White)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Minimal glass top bar with the landscape sorting tab and fullscreen/lock controls. */
@Composable
private fun ShortsLandscapeTopBar(
    state: ShortsUiState,
    currentIndex: Int,
    showingEnd: Boolean,
    cinemaMode: Boolean,
    sortMenuExpanded: Boolean,
    onToggleSortMenu: () -> Unit,
    onSelectOrder: (ShortsLandscapeFeedOrder) -> Unit,
    onRescan: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onLock: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = EmbyDesign.spacing.sm,
                end = EmbyDesign.spacing.md,
                top = EmbyDesign.spacing.sm,
                bottom = EmbyDesign.spacing.sm
            ),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.xs)
    ) {
        ShortsLandscapeSortTab(
            order = state.landscapeFeedOrder,
            expanded = sortMenuExpanded,
            onToggle = onToggleSortMenu,
            onSelect = onSelectOrder
        )
        Spacer(Modifier.weight(1f))
        if (!showingEnd && state.landscapeItems.isNotEmpty()) {
            Surface(
                color = Color(0x99000000),
                shape = RoundedCornerShape(EmbyDesign.radius.pill),
                border = BorderStroke(1.dp, Color(0x33FFFFFF))
            ) {
                Text(
                    text = "${currentIndex + 1} / ${state.landscapeItems.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
        ShortsCinemaIconButton(
            icon = Icons.Rounded.Refresh,
            label = "Rescan Shorts",
            onClick = onRescan,
            enabled = !state.scanning,
            loading = state.scanning,
            size = 36.dp
        )
        ShortsCinemaIconButton(
            icon = if (cinemaMode) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
            label = if (cinemaMode) "Exit fullscreen" else "Enter fullscreen",
            onClick = onToggleFullscreen,
            size = 36.dp
        )
        ShortsCinemaIconButton(
            icon = Icons.Rounded.Lock,
            label = "Lock controls",
            onClick = onLock,
            size = 36.dp
        )
    }
}

/** Sorting tab for the landscape feed: Date Added (newest/oldest) and Random. */
@Composable
private fun ShortsLandscapeSortTab(
    order: ShortsLandscapeFeedOrder,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (ShortsLandscapeFeedOrder) -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(EmbyDesign.radius.pill))
                .background(Color(0x99000000))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(EmbyDesign.radius.pill))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics {
                    contentDescription = "Sort landscape videos"
                    role = Role.Button
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = null,
                tint = EmbyDesign.colors.accentBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = order.shortLabel,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Rounded.ArrowDropDown,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.75f),
                modifier = Modifier.size(16.dp)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(160))
        ) {
            Column(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .widthIn(min = 210.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.lg))
                    .background(Color(0xF0141414))
                    .border(1.dp, Color(0x3AFFFFFF), RoundedCornerShape(EmbyDesign.radius.lg))
                    .padding(vertical = 4.dp)
            ) {
                ShortsLandscapeFeedOrder.values().forEach { option ->
                    val selected = option == order
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                onSelect(option)
                                onToggle()
                            }
                            .semantics {
                                contentDescription = option.label
                                role = Role.Button
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (selected) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = null,
                            tint = if (selected) EmbyDesign.colors.accentBright
                            else Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.78f),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** Emby-backed Add to Playlist dialog for the landscape player. */
@Composable
private fun ShortsPlaylistDialog(
    picker: ShortsPlaylistPickerState,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onCreate: (String) -> Unit,
    onRetry: () -> Unit
) {
    var newName by remember(picker.itemId) { mutableStateOf("") }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // Scrim is a separate sibling so its semantics never merge with the
        // dialog controls inside TalkBack traversal.
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color(0xB3000000))
                .clickable(role = Role.Button, onClick = onDismiss)
                .semantics {
                    contentDescription = "Dismiss playlist picker"
                    role = Role.Button
                }
        )
        GlassSurface(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .padding(horizontal = EmbyDesign.spacing.lg),
            level = GlassLevel.DIALOG,
            shape = RoundedCornerShape(EmbyDesign.radius.xl),
            contentPadding = PaddingValues(EmbyDesign.spacing.lg)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = EmbyDesign.colors.accentBright,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(EmbyDesign.spacing.sm))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Add to Playlist",
                            style = MaterialTheme.typography.titleMedium,
                            color = EmbyDesign.colors.textPrimary,
                            maxLines = 1
                        )
                        if (picker.itemName.isNotBlank()) {
                            Text(
                                text = picker.itemName,
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    ShortsCinemaIconButton(
                        icon = Icons.Rounded.Close,
                        label = "Close playlist picker",
                        onClick = onDismiss,
                        size = 34.dp
                    )
                }
                Spacer(Modifier.height(EmbyDesign.spacing.md))
                when {
                    picker.loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = EmbyDesign.spacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                color = EmbyDesign.colors.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(EmbyDesign.spacing.sm))
                            Text(
                                text = "Loading playlists…",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textSecondary
                            )
                        }
                    }
                    picker.error.isNotBlank() -> {
                        Text(
                            text = picker.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.error
                        )
                        Spacer(Modifier.height(EmbyDesign.spacing.sm))
                        EmbySecondaryButton(
                            text = "Try again",
                            onClick = onRetry,
                            compact = true
                        )
                    }
                    else -> {
                        if (picker.playlists.isEmpty()) {
                            Text(
                                text = "No playlists yet. Create one below to add this video.",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textSecondary
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.xs)
                            ) {
                                picker.playlists.forEach { playlist ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(EmbyDesign.radius.sm))
                                            .background(
                                                if (playlist.containsItem) EmbyDesign.colors.accentSoft
                                                else EmbyDesign.colors.surface
                                            )
                                            .clickable(
                                                enabled = !picker.busy && !playlist.containsItem
                                            ) { onAdd(playlist.id) }
                                            .padding(
                                                horizontal = EmbyDesign.spacing.md,
                                                vertical = EmbyDesign.spacing.sm
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (playlist.containsItem) Icons.Rounded.CheckCircle
                                            else Icons.AutoMirrored.Rounded.PlaylistAdd,
                                            contentDescription = null,
                                            tint = if (playlist.containsItem) EmbyDesign.colors.accentBright
                                            else EmbyDesign.colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(EmbyDesign.spacing.sm))
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = EmbyDesign.colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = if (playlist.containsItem) "Added" else "Add",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (playlist.containsItem) EmbyDesign.colors.accentBright
                                            else EmbyDesign.colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(EmbyDesign.spacing.md))
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("New playlist name") },
                            singleLine = true,
                            enabled = !picker.busy,
                            colors = fieldColors(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(EmbyDesign.spacing.sm))
                        EmbyPrimaryButton(
                            text = if (picker.busy) "Saving…" else "Create and add",
                            onClick = {
                                val name = newName.trim()
                                if (name.isNotBlank() && !picker.busy) {
                                    newName = ""
                                    onCreate(name)
                                }
                            },
                            enabled = newName.isNotBlank() && !picker.busy,
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (picker.message.isNotBlank()) {
                            Spacer(Modifier.height(EmbyDesign.spacing.sm))
                            Text(
                                text = picker.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.accentBright
                            )
                        }
                    }
                }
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
 * End-of-feed page for the landscape feed.
 */
@Composable
private fun ShortsLandscapeEndPage(
    state: ShortsUiState,
    onReplay: () -> Unit,
    onRescan: () -> Unit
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

/** Landscape metadata excludes duration so all time info stays on the right. */
private fun landscapeMetadataLine(entry: ShortsIndexEntry): String {
    val item = entry.item
    val parts = mutableListOf<String>()
    if (item.isEpisode && item.seriesName.isNotBlank()) parts.add(item.seriesName)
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

private fun previewShortsState(
    items: List<ShortsIndexEntry> = listOf(
        previewShortsEntry("short-1", "Rooftop sunset timelapse"),
        previewShortsEntry("short-2", "Coffee shop morning routine")
    )
): ShortsUiState = ShortsUiState(
    loaded = true,
    items = items,
    landscapeItems = items,
    detectedCount = items.size,
    scanStatus = ShortsScanStatus.COMPLETE
)

@Preview(
    name = "Shorts - scanning",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun ShortsScanningPreview() {
    EmbyLauncherTheme {
        ShortsEmptyOrScanningState(
            state = previewShortsState(items = emptyList()).copy(
                loaded = true,
                scanning = true,
                scanStatus = ShortsScanStatus.SCANNING,
                scanProgress = ShortsScanProgress(
                    totalLibraries = 3,
                    librariesCompleted = 1,
                    currentLibraryName = "Home Videos",
                    pagesScanned = 2,
                    itemsProcessed = 42,
                    shortsDetected = 8
                )
            ),
            onRescan = {},
            onOpenLibraries = {}
        )
    }
}

@Preview(
    name = "Shorts - empty",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun ShortsEmptyPreview() {
    EmbyLauncherTheme {
        ShortsEmptyOrScanningState(
            state = previewShortsState(items = emptyList()),
            onRescan = {},
            onOpenLibraries = {}
        )
    }
}

@Preview(
    name = "Shorts - error card",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF000000
)
@Composable
private fun ShortsErrorPreview() {
    EmbyLauncherTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            ShortsErrorCard(
                message = "The media source could not be reached. Check your Emby connection and try again.",
                onRetry = {},
                onDetails = {}
            )
        }
    }
}

@Preview(
    name = "Shorts - end page",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun ShortsEndPreview() {
    EmbyLauncherTheme {
        ShortsEndPage(
            state = previewShortsState(),
            onReplay = {},
            onRescan = {}
        )
    }
}

@Preview(
    name = "Shorts - playback controls",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF101820
)
@Composable
private fun ShortsPlaybackControlsPreview() {
    EmbyLauncherTheme {
        val state = previewShortsState()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1B3B52), Color(0xFF0B131A), Color.Black)
                    )
                )
        ) {
            ShortsTopBar(
                state = state,
                currentIndex = 0,
                showingEnd = false,
                onRescan = {},
                onToggleFullscreen = {}
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = EmbyDesign.spacing.sm, bottom = 120.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ShortsActionButton(
                    icon = Icons.Rounded.Pause,
                    label = "Pause",
                    onClick = {}
                )
                ShortsActionButton(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    label = "Mute",
                    onClick = {}
                )
                ShortsActionButton(
                    icon = Icons.Rounded.Info,
                    label = "Details",
                    onClick = {}
                )
                ShortsActionButton(
                    icon = Icons.Rounded.VideoLibrary,
                    label = "Libraries",
                    onClick = {}
                )
            }
        }
    }
}

@Preview(
    name = "Shorts - landscape top bar",
    widthDp = 800,
    heightDp = 420,
    showBackground = true,
    backgroundColor = 0xFF101820
)
@Composable
private fun ShortsLandscapeTopBarPreview() {
    EmbyLauncherTheme {
        val state = previewShortsState()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF183548), Color(0xFF070B10))
                    )
                )
        ) {
            ShortsLandscapeTopBar(
                state = state,
                currentIndex = 0,
                showingEnd = false,
                cinemaMode = false,
                sortMenuExpanded = false,
                onToggleSortMenu = {},
                onSelectOrder = {},
                onRescan = {},
                onToggleFullscreen = {},
                onLock = {}
            )
        }
    }
}

@Preview(
    name = "Shorts - landscape end page",
    widthDp = 800,
    heightDp = 420,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun ShortsLandscapeEndPreview() {
    EmbyLauncherTheme {
        ShortsLandscapeEndPage(
            state = previewShortsState(),
            onReplay = {},
            onRescan = {}
        )
    }
}

private const val PROGRESS_UPDATE_MS = 250L

package com.mediaremote.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.ArtworkSettings
import com.mediaremote.app.ArtworkSize
import com.mediaremote.app.EmbyHomeSection
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.HomeViewModel
import com.mediaremote.app.LibraryInteractionRules
import com.mediaremote.app.SessionState
import com.mediaremote.app.isLibraryEntry
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySectionHeader
import com.mediaremote.app.ui.design.EmbySecondaryButton
import com.mediaremote.app.ui.design.EmbyTextAction
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.design.MediaPill
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import com.mediaremote.app.ui.theme.GlassLevel

private enum class HomePhase { LOADING, ERROR, CONTENT }

@Composable
fun HomeScreen(
    session: SessionState.Active,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onPlayItem: (itemId: String, queueIds: List<String>, title: String) -> Unit,
    onOpenLibrary: (EmbyItem) -> Unit,
    onOpenLibraries: () -> Unit,
    onOpenCustomizeHome: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadIfNeeded() }
    OnLifecycleResume { viewModel.onResume() }

    val serverUrl = session.session.serverUrl
    val token = session.session.accessToken
    val bottomInset = LocalEmbyContentBottomInset.current

    val phase = when {
        state.loading && state.sections.isEmpty() && !state.hasLoadedSections -> HomePhase.LOADING
        state.error.isNotBlank() && state.sections.isEmpty() && !state.hasLoadedSections -> HomePhase.ERROR
        else -> HomePhase.CONTENT
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Crossfade(
            targetState = phase,
            modifier = Modifier.fillMaxSize(),
            animationSpec = tween(
                durationMillis = EmbyDesign.motion.slowMs,
                easing = EmbyDesign.motion.standardEasing
            ),
            label = "homePhase"
        ) { current ->
            when (current) {
                HomePhase.LOADING -> HomeLoadingSkeleton(artwork = state.artwork, bottomInset = bottomInset, wide = wide)
                HomePhase.ERROR -> LauncherErrorState(
                    message = state.error,
                    onRetry = { viewModel.retry() },
                    title = "Dashboard unavailable"
                )
                HomePhase.CONTENT -> HomeFeed(
                    state = state,
                    serverUrl = serverUrl,
                    token = token,
                    userName = session.user.name,
                    serverName = session.serverName.ifBlank { session.session.serverName },
                    wide = wide,
                    bottomInset = bottomInset,
                    viewModel = viewModel,
                    onOpenDetails = onOpenDetails,
                    onPlayItem = onPlayItem,
                    onOpenLibrary = onOpenLibrary,
                    onOpenLibraries = onOpenLibraries,
                    onOpenCustomizeHome = onOpenCustomizeHome
                )
            }
        }
    }
}

private fun isMyMediaSection(section: EmbyHomeSection): Boolean =
    section.type.equals("mymedia", true) ||
        section.id.contains("mymedia", true) ||
        section.id == "my-media" ||
        section.title.equals("My Media", true)

private fun sectionKey(section: EmbyHomeSection): String =
    "section-${section.id.ifBlank { section.title }}"

private data class HomeHeroSelection(val sectionId: String, val item: EmbyItem)

/**
 * Pick the hero from the first displayed section that actually has a playable
 * item. Respects the user's Customize Home ordering and never promotes a
 * non-playable library folder into the hero slot.
 */
private fun heroSelectionFor(sections: List<EmbyHomeSection>): HomeHeroSelection? {
    for (section in sections) {
        val playable = section.items.firstOrNull { it.isPlayable } ?: continue
        return HomeHeroSelection(section.id, playable)
    }
    return null
}

@Composable
private fun HomeFeed(
    state: com.mediaremote.app.HomeUiState,
    serverUrl: String,
    token: String,
    userName: String,
    serverName: String,
    wide: Boolean,
    bottomInset: Dp,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onPlayItem: (itemId: String, queueIds: List<String>, title: String) -> Unit,
    onOpenLibrary: (EmbyItem) -> Unit,
    onOpenLibraries: () -> Unit,
    onOpenCustomizeHome: () -> Unit
) {
    val sections = state.sections
    val hero = heroSelectionFor(sections)
    val itemKeys = buildList {
        add("home-top")
        if (state.error.isNotBlank()) add("inline-error")
        if (state.warning.isNotBlank()) add("inline-warning")
        if (sections.isEmpty()) {
            add("home-empty")
        } else {
            if (hero != null) add("hero")
            sections.forEach { add(sectionKey(it)) }
        }
    }

    val restoredIndex = remember(viewModel) {
        val anchor = viewModel.savedScrollKey?.let { key -> itemKeys.indexOf(key) } ?: -1
        if (anchor >= 0) {
            anchor
        } else {
            viewModel.savedScrollIndex.coerceIn(0, (itemKeys.lastIndex).coerceAtLeast(0))
        }
    }
    val restoredOffset = remember(viewModel) {
        val anchor = viewModel.savedScrollKey?.let { key -> itemKeys.indexOf(key) } ?: -1
        if (anchor >= 0) viewModel.savedScrollOffset else 0
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = restoredIndex,
        initialFirstVisibleItemScrollOffset = restoredOffset
    )

    DisposableEffect(viewModel, listState) {
        onDispose {
            val info = listState.layoutInfo
            val firstIndex = listState.firstVisibleItemIndex
            val firstKey = info.visibleItemsInfo
                .firstOrNull { it.index == firstIndex }
                ?.key as? String
            viewModel.saveScrollPosition(
                firstIndex,
                listState.firstVisibleItemScrollOffset,
                firstKey
            )
        }
    }

    // Keep the saved position valid if the feed shrinks (hidden sections,
    // banner removal) while this screen is already composed.
    LaunchedEffect(itemKeys.size) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0 && listState.firstVisibleItemIndex >= total) {
            listState.scrollToItem(total - 1)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomInset + EmbyDesign.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.xxs)
    ) {
        item(key = "home-top") {
            HomeHeader(
                userName = userName,
                serverName = serverName,
                refreshing = state.refreshing,
                onRefresh = { viewModel.refresh() },
                onCustomizeHome = onOpenCustomizeHome
            )
        }
        if (state.error.isNotBlank()) {
            item(key = "inline-error") {
                InlineErrorBanner(
                    message = state.error,
                    onRetry = { viewModel.retry() }
                )
            }
        }
        if (state.warning.isNotBlank()) {
            item(key = "inline-warning") {
                InlineErrorBanner(message = state.warning)
            }
        }
        if (sections.isEmpty()) {
            item(key = "home-empty") {
                val allHidden = state.hasLoadedSections && !state.loading
                HomeEmptyState(
                    allHidden = allHidden,
                    onOpenCustomizeHome = onOpenCustomizeHome,
                    onRefresh = { viewModel.refresh() }
                )
            }
        } else {
            if (hero != null) {
                item(key = "hero") {
                    HomeHeroCard(
                        item = hero.item,
                        serverUrl = serverUrl,
                        token = token,
                        artwork = state.artwork,
                        wide = wide,
                        onPlay = { onPlayItem(hero.item.id, listOf(hero.item.id), hero.item.name) },
                        onDetails = { onOpenDetails(hero.item.id) }
                    )
                }
            }
            items(
                items = sections,
                key = { section -> sectionKey(section) }
            ) { section ->
                HomeSectionRow(
                    section = section,
                    serverUrl = serverUrl,
                    token = token,
                    artwork = state.artwork,
                    excludedId = if (hero != null && hero.sectionId == section.id) hero.item.id else null,
                    onItemClick = { item ->
                        when {
                            isLibraryEntry(item) -> onOpenLibrary(item)
                            item.isPlayable -> onPlayItem(
                                item.id,
                                LibraryInteractionRules.playbackQueueFor(item, section.items),
                                item.name
                            )
                            else -> onOpenDetails(item.id)
                        }
                    },
                    onItemLongClick = { item -> onOpenDetails(item.id) },
                    onTrailingClick = if (isMyMediaSection(section)) onOpenLibraries else null
                )
            }
        }
    }
}

/** The greeting is intentionally calm: user identity first, server context as a subtle hint. */
@Composable
private fun HomeHeader(
    userName: String,
    serverName: String,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onCustomizeHome: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = EmbyDesign.spacing.screenHorizontal,
                end = EmbyDesign.spacing.sm,
                top = EmbyDesign.spacing.md,
                bottom = EmbyDesign.spacing.xs
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "WELCOME BACK",
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = EmbyDesign.editorial.overlineTracking
                ),
                color = EmbyDesign.colors.accentBright
            )
            Spacer(Modifier.height(EmbyDesign.spacing.xxs))
            Text(
                text = userName.ifBlank { "Your Emby library" },
                style = MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(EmbyDesign.spacing.xxs))
            Text(
                text = if (serverName.isNotBlank()) "Continue watching on $serverName" else "Continue watching and pick up where you left off",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        EmbyIconButton(
            icon = Icons.Rounded.Tune,
            contentDescription = "Customize Home",
            onClick = onCustomizeHome,
            glass = true,
            size = 48.dp,
            iconSize = 21.dp,
            tint = EmbyDesign.colors.textSecondary
        )
        Spacer(Modifier.width(EmbyDesign.spacing.xs))
        EmbyIconButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = "Refresh dashboard",
            onClick = onRefresh,
            enabled = !refreshing,
            glass = true,
            size = 48.dp,
            iconSize = 21.dp,
            tint = if (refreshing) EmbyDesign.colors.accentBright else EmbyDesign.colors.textSecondary
        )
    }
}

@Composable
private fun HomeLoadingSkeleton(
    artwork: ArtworkSettings,
    bottomInset: Dp,
    wide: Boolean
) {
    val animatedPulse by rememberInfiniteTransition(label = "homeSkeleton").animateFloat(
        initialValue = 0.40f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = EmbyDesign.motion.standardEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "homeSkeletonPulse"
    )
    val context = LocalContext.current
    val reduceMotion = remember(context) {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) { false }
    }
    val placeholder = EmbyDesign.colors.surfaceElevated.copy(
        alpha = if (reduceMotion) 0.55f else animatedPulse
    )
    val posterWidth = artwork.size.posterWidthDp.dp

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomInset + EmbyDesign.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.lg)
    ) {
        item(key = "skeleton-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = EmbyDesign.spacing.screenHorizontal,
                        end = EmbyDesign.spacing.sm,
                        top = EmbyDesign.spacing.md
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.xs)
                ) {
                    Box(
                        Modifier
                            .width(88.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                            .background(placeholder)
                    )
                    Box(
                        Modifier
                            .width(156.dp)
                            .height(24.dp)
                            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                            .background(placeholder)
                    )
                    Box(
                        Modifier
                            .width(196.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                            .background(placeholder)
                    )
                }
            }
        }
        item(key = "skeleton-hero") {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EmbyDesign.spacing.screenHorizontal)
                    .height(if (wide) EmbyDesign.sizes.heroHeightTablet else EmbyDesign.sizes.heroHeightPhone)
                    .clip(RoundedCornerShape(EmbyDesign.radius.xl))
                    .background(placeholder)
            )
        }
        items(3, key = { "skeleton-row-$it" }) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm)) {
                Box(
                    Modifier
                        .padding(horizontal = EmbyDesign.spacing.screenHorizontal)
                        .width(124.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                        .background(placeholder)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = EmbyDesign.spacing.screenHorizontal),
                    horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.cardGap),
                    userScrollEnabled = false
                ) {
                    items(4) {
                        Column(Modifier.width(posterWidth)) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(posterWidth * 1.5f)
                                    .clip(RoundedCornerShape(EmbyDesign.radius.poster))
                                    .background(placeholder)
                            )
                            Spacer(Modifier.height(EmbyDesign.spacing.sm))
                            Box(
                                Modifier
                                    .fillMaxWidth(0.78f)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                                    .background(placeholder)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeEmptyState(
    allHidden: Boolean,
    onOpenCustomizeHome: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EmbyDesign.spacing.xxl, vertical = EmbyDesign.spacing.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlassSurface(
            level = GlassLevel.PANEL,
            shape = RoundedCornerShape(EmbyDesign.radius.xl)
        ) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (allHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Movie,
                    contentDescription = null,
                    tint = EmbyDesign.colors.accentBright,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
        Spacer(Modifier.height(EmbyDesign.spacing.xl))
        Text(
            text = if (allHidden) "All home sections are hidden" else "Nothing to watch yet",
            style = MaterialTheme.typography.titleLarge,
            color = EmbyDesign.colors.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(EmbyDesign.spacing.sm))
        Text(
            text = if (allHidden) {
                "Turn sections back on in Customize Home to see your dashboard."
            } else {
                "Add movies, shows or music to your Emby server, then refresh."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = EmbyDesign.colors.textSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(EmbyDesign.spacing.xl))
        Row(
            horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (allHidden) {
                EmbyPrimaryButton(
                    text = "Customize Home",
                    onClick = onOpenCustomizeHome,
                    icon = Icons.Rounded.Tune
                )
            } else {
                EmbySecondaryButton(
                    text = "Customize Home",
                    onClick = onOpenCustomizeHome,
                    icon = Icons.Rounded.Tune
                )
                EmbyPrimaryButton(
                    text = "Refresh",
                    onClick = onRefresh,
                    icon = Icons.Rounded.Refresh
                )
            }
        }
    }
}

private fun sectionAspect(section: EmbyHomeSection): CardAspect? = when {
    isMyMediaSection(section) -> CardAspect.LANDSCAPE
    section.type.equals("resume", true) || section.type.equals("nextup", true) -> CardAspect.LANDSCAPE
    section.id.contains("audio", true) || section.title.contains("Listening", true) -> CardAspect.SQUARE
    section.viewType.equals("spotlight", true) -> CardAspect.LANDSCAPE
    else -> null
}

private fun cardWidthDp(aspect: CardAspect, size: ArtworkSize): Dp = when (aspect) {
    CardAspect.POSTER -> size.posterWidthDp.dp
    CardAspect.LANDSCAPE -> size.landscapeWidthDp.dp
    CardAspect.SQUARE -> size.squareWidthDp.dp
}

private fun imageMaxWidthFor(aspect: CardAspect, size: ArtworkSize): Int = when (aspect) {
    CardAspect.LANDSCAPE -> size.landscapeImageMaxWidth
    CardAspect.POSTER, CardAspect.SQUARE -> size.posterImageMaxWidth
}

@Composable
private fun HomeHeroCard(
    item: EmbyItem,
    serverUrl: String,
    token: String,
    artwork: ArtworkSettings,
    wide: Boolean,
    onPlay: () -> Unit,
    onDetails: () -> Unit
) {
    val shape = RoundedCornerShape(EmbyDesign.radius.xl)
    val minHeight = if (wide) EmbyDesign.sizes.heroHeightTablet else EmbyDesign.sizes.heroHeightPhone
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = EmbyDesign.spacing.screenHorizontal,
                vertical = EmbyDesign.spacing.xs
            )
            .heightIn(min = minHeight)
            .clip(shape)
            .background(EmbyDesign.colors.surface)
    ) {
        if (artwork.showArtwork) {
            EmbyArtwork(
                serverUrl = serverUrl,
                accessToken = token,
                item = item,
                kind = ArtworkKind.BACKDROP,
                modifier = Modifier.matchParentSize(),
                maxWidth = artwork.size.landscapeImageMaxWidth.coerceAtLeast(900),
                shape = shape
            )
        } else {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                EmbyDesign.colors.surfaceElevated,
                                EmbyDesign.colors.surface
                            )
                        )
                    )
            )
        }
        // Scrim derived from the design engine background token so the text and
        // buttons stay legible over any backdrop.
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to EmbyDesign.colors.background.copy(alpha = 0.10f),
                            0.42f to EmbyDesign.colors.background.copy(alpha = 0.58f),
                            1.0f to EmbyDesign.colors.background.copy(alpha = 0.94f)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(
                    horizontal = EmbyDesign.spacing.lg,
                    vertical = EmbyDesign.spacing.lg
                )
        ) {
            val meta = buildList {
                item.episodeLabel?.takeIf { it.isNotBlank() }?.let(::add)
                if (item.seriesName.isNotBlank() && item.isEpisode) add(item.seriesName)
                item.productionYear?.takeIf { it > 0 }?.let { add(it.toString()) }
                if (item.runTimeTicks > 0) add(item.runtimeText)
                item.officialRating.takeIf { it.isNotBlank() }?.let(::add)
                if (item.communityRating != null && item.communityRating > 0f) {
                    add(String.format(java.util.Locale.US, "★ %.1f", item.communityRating))
                }
            }
            if (meta.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.xs)) {
                    meta.take(if (wide) 5 else 3).forEach { MediaPill(text = it) }
                }
                Spacer(Modifier.height(EmbyDesign.spacing.sm))
            }
            Text(
                text = item.name,
                style = if (wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textOnMedia,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (item.overview.isNotBlank()) {
                Spacer(Modifier.height(EmbyDesign.spacing.xs))
                Text(
                    text = item.overview,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textOnMedia.copy(alpha = 0.86f),
                    maxLines = if (wide) 3 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(EmbyDesign.spacing.md))
            Row(
                horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (item.isPlayable) {
                    EmbyPrimaryButton(
                        text = if (item.userData.hasProgress) "Resume" else "Play",
                        onClick = onPlay,
                        icon = Icons.Rounded.PlayArrow,
                        compact = true,
                        modifier = Modifier.heightIn(min = 44.dp)
                    )
                }
                EmbyGlassPillButton(
                    text = "Details",
                    onClick = onDetails,
                    icon = Icons.Rounded.Info,
                    modifier = Modifier.heightIn(min = 44.dp)
                )
            }
        }
    }
}

@Composable
private fun HomeSectionRow(
    section: EmbyHomeSection,
    serverUrl: String,
    token: String,
    artwork: ArtworkSettings,
    excludedId: String?,
    onItemClick: (EmbyItem) -> Unit,
    onItemLongClick: ((EmbyItem) -> Unit)? = null,
    onTrailingClick: (() -> Unit)?
) {
    val items = if (excludedId != null) {
        section.items.filterNot { it.id == excludedId }
    } else {
        section.items
    }
    if (items.isEmpty()) return
    Column(
        modifier = Modifier.padding(
            top = EmbyDesign.spacing.xs,
            bottom = EmbyDesign.spacing.md
        )
    ) {
        EmbySectionHeader(
            title = section.title.ifBlank { "Recommended" },
            modifier = Modifier.padding(bottom = EmbyDesign.spacing.xs),
            subtitle = if (isMyMediaSection(section)) "Your Emby libraries" else null,
            trailing = if (onTrailingClick != null) {
                { EmbyTextAction(text = "See all", onClick = onTrailingClick) }
            } else null
        )
        val preferred = sectionAspect(section)
        LazyRow(
            contentPadding = PaddingValues(horizontal = EmbyDesign.spacing.screenHorizontal),
            horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.cardGap)
        ) {
            items(items, key = { it.id }) { item ->
                val aspect = preferred ?: defaultAspect(item)
                MediaCard(
                    item = item,
                    serverUrl = serverUrl,
                    accessToken = token,
                    onClick = { onItemClick(item) },
                    aspect = aspect,
                    width = cardWidthDp(aspect, artwork.size),
                    showArtwork = artwork.showArtwork,
                    artworkMaxWidth = imageMaxWidthFor(aspect, artwork.size),
                    onLongClick = if (onItemLongClick != null && item.isPlayable && !isLibraryEntry(item)) {
                        { onItemLongClick(item) }
                    } else null,
                    onLongClickLabel = "Details"
                )
            }
        }
    }
}

@Preview(
    name = "Home - loading",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun HomeLoadingPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
        ) {
            HomeHeader(
                userName = "Alex Morgan",
                serverName = "Home Emby Server",
                refreshing = false,
                onRefresh = {},
                onCustomizeHome = {}
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                HomeLoadingSkeleton(
                    artwork = ArtworkSettings(),
                    bottomInset = 0.dp,
                    wide = false
                )
            }
        }
    }
}

@Preview(
    name = "Home - empty",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF090C0F
)
@Composable
private fun HomeEmptyPreview() {
    EmbyLauncherTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EmbyDesign.colors.background)
        ) {
            HomeHeader(
                userName = "Alex Morgan",
                serverName = "Home Emby Server",
                refreshing = false,
                onRefresh = {},
                onCustomizeHome = {}
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                HomeEmptyState(
                    allHidden = false,
                    onOpenCustomizeHome = {},
                    onRefresh = {}
                )
            }
        }
    }
}

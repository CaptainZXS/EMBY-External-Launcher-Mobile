package com.mediaremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.ArtworkSettings
import com.mediaremote.app.ArtworkSize
import com.mediaremote.app.EmbyHomeSection
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.HomeViewModel
import com.mediaremote.app.SessionState
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySectionHeader
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign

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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        when {
            state.loading && state.sections.isEmpty() && !state.hasLoadedSections -> {
                HomeLoadingSkeleton(state.artwork)
            }
            state.error.isNotBlank() && state.sections.isEmpty() && !state.hasLoadedSections -> {
                LauncherErrorState(
                    message = state.error,
                    onRetry = { viewModel.retry() },
                    title = "Dashboard unavailable"
                )
            }
            else -> {
                val listState = rememberLazyListState(
                    initialFirstVisibleItemIndex = viewModel.savedScrollIndex,
                    initialFirstVisibleItemScrollOffset = viewModel.savedScrollOffset
                )
                DisposableEffect(viewModel) {
                    onDispose {
                        viewModel.saveScrollPosition(
                            listState.firstVisibleItemIndex,
                            listState.firstVisibleItemScrollOffset
                        )
                    }
                }

                val sections = state.sections
                val heroItem = heroItemFor(sections)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomInset + 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    item(key = "home-top") {
                        HomeTopRow(
                            userName = session.user.name,
                            refreshing = state.refreshing,
                            onRefresh = { viewModel.refresh() }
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
                        if (heroItem != null) {
                            item(key = "hero") {
                                HomeHeroCard(
                                    item = heroItem,
                                    serverUrl = serverUrl,
                                    token = token,
                                    artwork = state.artwork,
                                    wide = wide,
                                    onPlay = {
                                        onPlayItem(heroItem.id, listOf(heroItem.id), heroItem.name)
                                    },
                                    onDetails = { onOpenDetails(heroItem.id) }
                                )
                            }
                        }
                        items(
                            items = sections,
                            key = { section -> "section-${section.id.ifBlank { section.title }}" }
                        ) { section ->
                            HomeSectionRow(
                                section = section,
                                serverUrl = serverUrl,
                                token = token,
                                artwork = state.artwork,
                                onItemClick = { item ->
                                    if (isLibraryEntry(item)) onOpenLibrary(item) else onOpenDetails(item.id)
                                },
                                onTrailingClick = if (isMyMediaSection(section)) onOpenLibraries else null
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun isMyMediaSection(section: EmbyHomeSection): Boolean =
    section.type.equals("mymedia", true) ||
        section.id.contains("mymedia", true) ||
        section.id == "my-media" ||
        section.title.equals("My Media", true)

@Composable
private fun HomeTopRow(
    userName: String,
    refreshing: Boolean,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Welcome back, ${userName.ifBlank { "there" }}",
            style = MaterialTheme.typography.bodyMedium,
            color = EmbyDesign.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        EmbyIconButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = "Refresh dashboard",
            onClick = onRefresh,
            enabled = !refreshing,
            glass = false,
            tint = EmbyDesign.colors.textSecondary,
            size = 40.dp,
            iconSize = 19.dp
        )
    }
}

@Composable
private fun HomeLoadingSkeleton(artwork: ArtworkSettings) {
    val posterWidth = artwork.size.posterWidthDp.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EmbyDesign.spacing.screenHorizontal),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .width(148.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                    .background(EmbyDesign.colors.surfaceElevated)
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.xl))
                    .background(EmbyDesign.colors.surfaceElevated)
            )
        }
        repeat(3) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .width(120.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                        .background(EmbyDesign.colors.surfaceElevated)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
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
                                    .background(EmbyDesign.colors.surfaceElevated)
                            )
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth(0.8f)
                                    .height(11.dp)
                                    .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                                    .background(EmbyDesign.colors.surfaceElevated)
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
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(EmbyDesign.radius.xl))
                .background(EmbyDesign.colors.surfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (allHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Movie,
                contentDescription = null,
                tint = EmbyDesign.colors.textSecondary,
                modifier = Modifier.size(34.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (allHidden) "All home sections are hidden" else "Nothing to watch yet",
            style = MaterialTheme.typography.titleMedium,
            color = EmbyDesign.colors.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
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
        Spacer(Modifier.height(16.dp))
        if (allHidden) {
            EmbyPrimaryButton(
                text = "Customize Home",
                onClick = onOpenCustomizeHome,
                icon = Icons.Rounded.PlayArrow
            )
        } else {
            EmbyPrimaryButton(
                text = "Refresh",
                onClick = onRefresh,
                icon = Icons.Rounded.Refresh
            )
        }
    }
}

private fun heroItemFor(sections: List<EmbyHomeSection>): EmbyItem? {
    val resume = sections.firstOrNull {
        it.id.contains("resume", true) || it.type.equals("resume", true)
    }
    return resume?.items?.firstOrNull { it.isPlayable }
        ?: sections.firstOrNull { it.type.equals("resume", true) }?.items?.firstOrNull()
        ?: sections.firstOrNull()?.items?.firstOrNull { it.isPlayable }
        ?: sections.firstOrNull()?.items?.firstOrNull()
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 6.dp)
            .height(if (wide) EmbyDesign.sizes.heroHeightTablet else EmbyDesign.sizes.heroHeightPhone)
            .clip(shape)
            .background(EmbyDesign.colors.surface)
    ) {
        if (artwork.showArtwork) {
            EmbyArtwork(
                serverUrl = serverUrl,
                accessToken = token,
                item = item,
                kind = ArtworkKind.BACKDROP,
                modifier = Modifier.fillMaxSize(),
                maxWidth = artwork.size.landscapeImageMaxWidth.coerceAtLeast(900),
                shape = shape
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(EmbyDesign.colors.surfaceElevated, EmbyDesign.colors.surface)
                        )
                    )
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0x22090C0F),
                            0.42f to Color(0x99090C0F),
                            1.0f to Color(0xF2090C0F)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            val meta = buildList {
                item.episodeLabel?.let(::add)
                if (item.seriesName.isNotBlank() && item.isEpisode) add(item.seriesName)
                item.productionYear?.takeIf { it > 0 }?.let { add(it.toString()) }
                if (item.runTimeTicks > 0) add(item.runtimeText)
                item.officialRating.takeIf { it.isNotBlank() }?.let(::add)
                if (item.communityRating != null && item.communityRating > 0f) {
                    add(String.format(java.util.Locale.US, "★ %.1f", item.communityRating))
                }
            }
            if (meta.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.take(if (wide) 5 else 3).forEach { MetaPill(text = it) }
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = item.name,
                style = if (wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = EmbyDesign.colors.textOnMedia,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (item.overview.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = item.overview,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textOnMediaMuted,
                    maxLines = if (wide) 3 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.isPlayable) {
                    EmbyPrimaryButton(
                        text = if (item.userData.hasProgress) "Resume" else "Play",
                        onClick = onPlay,
                        icon = Icons.Rounded.PlayArrow,
                        compact = true
                    )
                }
                com.mediaremote.app.ui.design.EmbyGlassPillButton(
                    text = "Details",
                    onClick = onDetails,
                    modifier = Modifier.height(38.dp)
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
    onItemClick: (EmbyItem) -> Unit,
    onTrailingClick: (() -> Unit)?
) {
    if (section.items.isEmpty()) return
    Column(modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)) {
        EmbySectionHeader(
            title = section.title.ifBlank { "Recommended" },
            modifier = Modifier.padding(bottom = 8.dp),
            subtitle = if (isMyMediaSection(section)) {
                "Your Emby libraries"
            } else null,
            trailing = if (onTrailingClick != null) {
                {
                    Text(
                        text = "See all",
                        style = MaterialTheme.typography.labelLarge,
                        color = EmbyDesign.colors.accentBright,
                        modifier = Modifier
                            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                            .clickable(onClick = onTrailingClick)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            } else null
        )
        val preferred = sectionAspect(section)
        LazyRow(
            contentPadding = PaddingValues(horizontal = EmbyDesign.spacing.screenHorizontal),
            horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.cardGap)
        ) {
            items(section.items, key = { it.id }) { item ->
                val aspect = preferred ?: defaultAspect(item)
                MediaCard(
                    item = item,
                    serverUrl = serverUrl,
                    accessToken = token,
                    onClick = { onItemClick(item) },
                    aspect = aspect,
                    width = cardWidthDp(aspect, artwork.size),
                    showArtwork = artwork.showArtwork,
                    artworkMaxWidth = imageMaxWidthFor(aspect, artwork.size)
                )
            }
        }
    }
}

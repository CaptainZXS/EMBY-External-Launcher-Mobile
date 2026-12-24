package com.mediaremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.ArtworkSize
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.LibrariesViewModel
import com.mediaremote.app.LibraryInteractionRules
import com.mediaremote.app.LibraryItemAction
import com.mediaremote.app.LibraryUiState
import com.mediaremote.app.LibraryViewModel
import com.mediaremote.app.MusicSort
import com.mediaremote.app.MusicTab
import com.mediaremote.app.MusicTabState
import com.mediaremote.app.MusicUiState
import com.mediaremote.app.MusicViewModel
import com.mediaremote.app.PlayedFilter
import com.mediaremote.app.SessionState
import com.mediaremote.app.SortOption
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyGhostButton
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbySectionHeader
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign

fun libraryIcon(collectionType: String): ImageVector = when (collectionType.lowercase()) {
    "movies" -> Icons.Rounded.Movie
    "tvshows" -> Icons.Rounded.Tv
    "music" -> Icons.Rounded.MusicNote
    "boxsets" -> Icons.Rounded.Collections
    "musicvideos" -> Icons.Rounded.Album
    else -> Icons.Rounded.VideoLibrary
}

fun libraryTypeLabel(collectionType: String): String = when (collectionType.lowercase()) {
    "movies" -> "Movie library"
    "tvshows" -> "TV show library"
    "music" -> "Music library"
    "boxsets" -> "Box sets"
    "playlists" -> "Playlists"
    "musicvideos" -> "Music videos"
    "homevideos" -> "Home videos"
    "books" -> "Books"
    "photos" -> "Photos"
    "mixed" -> "Mixed content"
    "folders" -> "Folders"
    else -> if (collectionType.isBlank()) "Emby library" else collectionType
}

fun libraryItemAspect(item: EmbyItem, collectionType: String): CardAspect = when {
    collectionType.equals("movies", true) || collectionType.equals("tvshows", true) -> CardAspect.POSTER
    collectionType.equals("musicvideos", true) -> CardAspect.LANDSCAPE
    item.isAudio -> CardAspect.SQUARE
    item.isEpisode -> CardAspect.LANDSCAPE
    else -> defaultAspect(item)
}

private fun gridMinSizeFor(size: ArtworkSize) = when (size) {
    ArtworkSize.SMALL -> EmbyDesign.sizes.posterGridSmall
    ArtworkSize.MEDIUM -> EmbyDesign.sizes.posterGridMin
    ArtworkSize.LARGE -> EmbyDesign.sizes.posterGridLarge
    ArtworkSize.EXTRA_LARGE -> EmbyDesign.sizes.posterGridExtraLarge
}

private fun musicGridMinSizeFor(size: ArtworkSize) = when (size) {
    ArtworkSize.SMALL -> 92.dp
    ArtworkSize.MEDIUM -> 116.dp
    ArtworkSize.LARGE -> 140.dp
    ArtworkSize.EXTRA_LARGE -> 166.dp
}

// ---------------------------------------------------------------------------
// Libraries root
// ---------------------------------------------------------------------------

/**
 * Content-first Library tab. Displays the selected library's media grid/list
 * immediately (preferring a video library) rather than a folder-only landing
 * page. Library/folder chips switch between the user's Emby views; folders
 * inside a library still open on the real navigation back stack.
 */
@Composable
fun LibrariesScreen(
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit,
    onOpenFolder: (String, String, String, String) -> Unit
) {
    val viewModel = appViewModel { LibrariesViewModel(it.repository) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadIfNeeded() }

    when {
        state.loading && state.views.isEmpty() -> LauncherLoading("Loading libraries…")
        state.error.isNotBlank() && state.views.isEmpty() -> LauncherErrorState(
            message = state.error,
            onRetry = { viewModel.retry() },
            title = "Libraries unavailable"
        )
        state.views.isEmpty() -> LauncherEmptyState(
            title = "No libraries",
            message = "This Emby account cannot see any libraries on ${session.serverName.ifBlank { "the server" }}.",
            icon = Icons.Rounded.VideoLibrary,
            actionLabel = "Refresh",
            onAction = { viewModel.retry() }
        )
        else -> {
            val selected = state.views.firstOrNull { it.id == state.selectedViewId }
                ?: state.views.first()
            Column(Modifier.fillMaxSize()) {
                if (state.views.size > 1) {
                    LibrarySwitcherRow(
                        views = state.views,
                        selectedId = selected.id,
                        onSelect = { viewModel.selectView(it) }
                    )
                }
                if (state.error.isNotBlank()) {
                    InlineErrorBanner(state.error, onRetry = { viewModel.retry() })
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    key(selected.id) {
                        if (selected.collectionType.equals("music", true)) {
                            MusicBrowserScreen(
                                viewId = selected.id,
                                viewTitle = selected.name,
                                session = session,
                                onOpenDetails = onOpenDetails,
                                onPlay = onPlay
                            )
                        } else {
                            LibraryBrowserScreen(
                                viewId = selected.id,
                                initialTitle = selected.name,
                                collectionType = selected.collectionType,
                                session = session,
                                onOpenDetails = onOpenDetails,
                                onPlay = onPlay,
                                onOpenFolder = onOpenFolder
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrarySwitcherRow(
    views: List<EmbyItem>,
    selectedId: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(
                start = EmbyDesign.spacing.screenHorizontal,
                end = EmbyDesign.spacing.screenHorizontal,
                top = 8.dp,
                bottom = 4.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        views.forEach { view ->
            EmbyChip(
                label = view.name.ifBlank { libraryTypeLabel(view.collectionType) },
                selected = view.id == selectedId,
                onClick = { onSelect(view.id) }
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Movies / TV / Music primary tabs
// ---------------------------------------------------------------------------

@Composable
fun CategoryScreen(
    collectionType: String,
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit,
    onOpenLibraries: () -> Unit
) {
    val viewModel = appViewModel(key = "category-$collectionType") { LibrariesViewModel(it.repository) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadIfNeeded() }

    val view = state.views.firstOrNull { it.collectionType.equals(collectionType, ignoreCase = true) }
    when {
        state.loading && state.views.isEmpty() -> LauncherLoading("Loading libraries…")
        state.error.isNotBlank() && state.views.isEmpty() -> LauncherErrorState(
            message = state.error,
            onRetry = { viewModel.retry() },
            title = "Library unavailable"
        )
        view == null -> LauncherEmptyState(
            title = "No ${when (collectionType) {
                "movies" -> "Movies"
                "tvshows" -> "TV Shows"
                "music" -> "Music"
                else -> "media"
            }} library",
            message = "This Emby server does not have a matching library for this account.",
            icon = libraryIcon(collectionType),
            actionLabel = "Browse libraries",
            onAction = onOpenLibraries
        )
        collectionType.equals("music", true) -> MusicBrowserScreen(
            viewId = view.id,
            viewTitle = view.name,
            session = session,
            onOpenDetails = onOpenDetails,
            onPlay = onPlay
        )
        else -> LibraryBrowserScreen(
            viewId = view.id,
            initialTitle = view.name,
            collectionType = view.collectionType.ifBlank { collectionType },
            session = session,
            onOpenDetails = onOpenDetails,
            onPlay = onPlay
        )
    }
}

/** Route target for an arbitrary library chosen from the Libraries screen. */
@Composable
fun LibraryRouteScreen(
    viewId: String,
    viewTitle: String,
    collectionType: String,
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit,
    parentId: String = "",
    onOpenFolder: (String, String, String, String) -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    canNavigateBack: Boolean = false
) {
    if (collectionType.equals("music", true)) {
        MusicBrowserScreen(
            viewId = viewId,
            viewTitle = viewTitle,
            session = session,
            onOpenDetails = onOpenDetails,
            onPlay = onPlay
        )
    } else {
        LibraryBrowserScreen(
            viewId = viewId,
            initialTitle = viewTitle,
            collectionType = collectionType,
            session = session,
            onOpenDetails = onOpenDetails,
            onPlay = onPlay,
            initialParentId = parentId,
            onOpenFolder = onOpenFolder,
            onNavigateBack = onNavigateBack,
            canNavigateBack = canNavigateBack
        )
    }
}

// ---------------------------------------------------------------------------
// Generic library / folder browser
// ---------------------------------------------------------------------------

@Composable
fun LibraryBrowserScreen(
    viewId: String,
    initialTitle: String,
    collectionType: String,
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit,
    initialParentId: String = "",
    onOpenFolder: ((String, String, String, String) -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
    canNavigateBack: Boolean = false
) {
    val viewModel = appViewModel(key = "library-$viewId-$collectionType-$initialParentId") {
        LibraryViewModel(
            it.repository,
            it.preferences,
            viewId,
            initialTitle,
            collectionType,
            initialParentId
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val serverUrl = session.session.serverUrl
    val token = session.session.accessToken
    val bottomInset = LocalEmbyContentBottomInset.current

    // Nested folders are real NavController destinations when the host wires
    // onOpenFolder; the ViewModel stack remains only as a legacy fallback.
    val hostCanGoBack = onNavigateBack != null && canNavigateBack
    val legacyCanGoBack = onNavigateBack == null && state.stack.size > 1
    BackHandler(enabled = hostCanGoBack || legacyCanGoBack) {
        if (hostCanGoBack) onNavigateBack!!() else viewModel.navigateBack()
    }
    OnLifecycleResume { viewModel.refresh() }

    val openFolder: (EmbyItem) -> Unit = { item ->
        if (onOpenFolder != null) {
            onOpenFolder(viewId, item.id, item.name, collectionType)
        } else {
            viewModel.enterFolder(item)
        }
    }

    val openItem: (EmbyItem) -> Unit = { item ->
        when (LibraryInteractionRules.actionFor(item)) {
            LibraryItemAction.OPEN_FOLDER -> openFolder(item)
            LibraryItemAction.PLAY -> onPlay(
                item.id,
                LibraryInteractionRules.playbackQueueFor(item, state.items),
                item.name
            )
            LibraryItemAction.OPEN_DETAILS -> onOpenDetails(item.id)
        }
    }

    Column(Modifier.fillMaxSize()) {
        LibraryContextToolbar(
            state = state,
            sortOptions = viewModel.sorts,
            showBack = hostCanGoBack || legacyCanGoBack,
            onBack = {
                if (hostCanGoBack) onNavigateBack!!()
                else viewModel.navigateBack()
            },
            onSearchToggle = { viewModel.setSearchActive(!state.searchActive) },
            onSearchQuery = { viewModel.onSearchQueryChanged(it) },
            onSearchSubmit = { viewModel.submitSearch() },
            onClearSearch = { viewModel.clearSearch() },
            onSortSelected = { viewModel.setSort(it) },
            onToggleDirection = { viewModel.toggleSortDirection() },
            onArtworkSize = { viewModel.setArtworkSize(it) },
            onPlayedFilter = { viewModel.setPlayedFilter(it) },
            onToggleFavorites = { viewModel.toggleFavorites() },
            onGenre = { viewModel.setGenre(it) },
            onYear = { viewModel.setYear(it) },
            onClearFilters = { viewModel.clearFilters() },
            onOpenFilters = { viewModel.ensureFilterOptionsLoaded() }
        )
        if (state.error.isNotBlank() && state.items.isNotEmpty()) {
            InlineErrorBanner(state.error, onRetry = { viewModel.retry() })
        }
        when {
            state.loading && state.items.isEmpty() -> LauncherLoading("Loading ${state.stack.lastOrNull()?.title ?: "library"}…")
            state.error.isNotBlank() && state.items.isEmpty() -> LauncherErrorState(
                message = state.error,
                onRetry = { viewModel.retry() },
                title = "Could not load this library"
            )
            state.items.isEmpty() -> {
                val filtered = state.searchQuery.isNotBlank() || state.hasActiveFilters
                LauncherEmptyState(
                    title = if (filtered) "No matches" else "Nothing here yet",
                    message = if (filtered) {
                        "No items match your search or filters in this library."
                    } else {
                        "This library or folder has no items for your account."
                    },
                    icon = if (filtered) Icons.Rounded.Search else Icons.Rounded.Folder,
                    actionLabel = if (filtered) "Clear search & filters" else "Refresh",
                    onAction = {
                        if (filtered) {
                            viewModel.clearSearch()
                            viewModel.clearFilters()
                        } else {
                            viewModel.retry()
                        }
                    }
                )
            }
            else -> {
                val gridState = rememberLazyGridState()
                val listState = rememberLazyListState()
                val reachGridEnd by remember {
                    derivedStateOf {
                        val info = gridState.layoutInfo
                        val total = info.totalItemsCount
                        total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 10
                    }
                }
                val reachListEnd by remember {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val total = info.totalItemsCount
                        total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 8
                    }
                }
                val canLoadMore = !state.loading && !state.loadingMore && !state.endReached
                LaunchedEffect(state.gridView, reachGridEnd, reachListEnd, canLoadMore) {
                    if (canLoadMore && ((state.gridView && reachGridEnd) || (!state.gridView && reachListEnd))) {
                        viewModel.loadMore()
                    }
                }
                if (state.gridView) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = gridMinSizeFor(state.artworkSize)),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = EmbyDesign.spacing.screenHorizontal,
                            end = EmbyDesign.spacing.screenHorizontal,
                            top = 6.dp,
                            bottom = bottomInset + 10.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.cardGap),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(state.items, key = { it.id }) { item ->
                            val aspect = libraryItemAspect(item, collectionType)
                            val action = LibraryInteractionRules.actionFor(item)
                            MediaCard(
                                item = item,
                                serverUrl = serverUrl,
                                accessToken = token,
                                onClick = { openItem(item) },
                                modifier = Modifier.fillMaxWidth(),
                                aspect = aspect,
                                artworkMaxWidth = when (aspect) {
                                    CardAspect.LANDSCAPE -> state.artworkSize.landscapeImageMaxWidth
                                    CardAspect.POSTER, CardAspect.SQUARE -> state.artworkSize.posterImageMaxWidth
                                },
                                onLongClick = if (action == LibraryItemAction.PLAY) {
                                    { onOpenDetails(item.id) }
                                } else null,
                                onLongClickLabel = "Details"
                            )
                        }
                        if (state.loadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "loading-more") {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        color = EmbyDesign.colors.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = EmbyDesign.spacing.screenHorizontal,
                            end = EmbyDesign.spacing.screenHorizontal,
                            top = 6.dp,
                            bottom = bottomInset + 10.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(state.items, key = { it.id }) { item ->
                            val action = LibraryInteractionRules.actionFor(item)
                            MediaListRow(
                                item = item,
                                serverUrl = serverUrl,
                                accessToken = token,
                                artworkSize = state.artworkSize,
                                onClick = { openItem(item) },
                                onLongClick = if (action == LibraryItemAction.PLAY) {
                                    { onOpenDetails(item.id) }
                                } else null,
                                onLongClickLabel = "Details"
                            )
                        }
                        if (state.loadingMore) {
                            item(key = "loading-more") {
                                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        color = EmbyDesign.colors.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact contextual toolbar for a library: search-in-library, sort, artwork
 * size, view mode and real Emby filters (watched status, favorites, genre, year).
 * Menus are popovers so the toolbar stays unobtrusive.
 */
@Composable
private fun LibraryContextToolbar(
    state: LibraryUiState,
    sortOptions: List<SortOption>,
    showBack: Boolean,
    onBack: () -> Unit,
    onSearchToggle: () -> Unit,
    onSearchQuery: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onClearSearch: () -> Unit,
    onSortSelected: (String) -> Unit,
    onToggleDirection: () -> Unit,
    onArtworkSize: (ArtworkSize) -> Unit,
    onPlayedFilter: (PlayedFilter) -> Unit,
    onToggleFavorites: () -> Unit,
    onGenre: (String?) -> Unit,
    onYear: (Int?) -> Unit,
    onClearFilters: () -> Unit,
    onOpenFilters: () -> Unit
) {
    var sortMenu by remember { mutableStateOf(false) }
    var sizeMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    val current = state.stack.lastOrNull()
    val currentSort = sortOptions.firstOrNull { it.key == state.sortKey }
    val sortIsRandom = currentSort?.sortBy == listOf("Random")
    val focusManager = LocalFocusManager.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBack) {
                EmbyIconButton(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Back to parent folder",
                    onClick = onBack,
                    glass = false,
                    size = 40.dp,
                    tint = EmbyDesign.colors.textPrimary
                )
            } else {
                Spacer(Modifier.width(10.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 2.dp)
            ) {
                Text(
                    text = current?.title ?: "",
                    style = MaterialTheme.typography.titleMedium,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!state.loading || state.items.isNotEmpty()) {
                    Text(
                        text = buildString {
                            if (state.searchQuery.isNotBlank()) append("“${state.searchQuery}” · ")
                            if (state.totalCount > 0) {
                                append("${state.items.size} of ${state.totalCount} items")
                            } else {
                                append("${state.items.size} items")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            EmbyIconButton(
                icon = Icons.Rounded.Search,
                contentDescription = if (state.searchActive) "Close search" else "Search this library",
                onClick = onSearchToggle,
                tint = if (state.searchActive) EmbyDesign.colors.accentBright else EmbyDesign.colors.textSecondary,
                size = 40.dp,
                iconSize = 20.dp
            )

            // Sort popover.
            Box {
                EmbyIconButton(
                    icon = Icons.Rounded.Sort,
                    contentDescription = "Sort by ${currentSort?.label ?: "Name"}",
                    onClick = { sortMenu = true },
                    tint = EmbyDesign.colors.textSecondary,
                    size = 40.dp,
                    iconSize = 20.dp
                )
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    sortOptions.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (option.key == state.sortKey) {
                                        EmbyDesign.colors.accentBright
                                    } else {
                                        EmbyDesign.colors.textPrimary
                                    }
                                )
                            },
                            trailingIcon = if (option.key == state.sortKey) {
                                {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = EmbyDesign.colors.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                sortMenu = false
                                onSortSelected(option.key)
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (state.ascending) "Descending order" else "Ascending order",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (sortIsRandom) EmbyDesign.states.disabledContent else EmbyDesign.colors.textPrimary
                            )
                        },
                        enabled = !sortIsRandom,
                        leadingIcon = {
                            Icon(
                                imageVector = if (state.ascending) {
                                    Icons.Rounded.ArrowDownward
                                } else {
                                    Icons.Rounded.ArrowUpward
                                },
                                contentDescription = null,
                                tint = if (sortIsRandom) EmbyDesign.states.disabledContent else EmbyDesign.colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = {
                            sortMenu = false
                            onToggleDirection()
                        }
                    )
                }
            }

            // Artwork size popover.
            Box {
                EmbyIconButton(
                    icon = Icons.Rounded.AspectRatio,
                    contentDescription = "Artwork size: ${state.artworkSize.label}",
                    onClick = { sizeMenu = true },
                    tint = if (state.artworkSize != ArtworkSize.MEDIUM) {
                        EmbyDesign.colors.accentBright
                    } else {
                        EmbyDesign.colors.textSecondary
                    },
                    size = 40.dp,
                    iconSize = 20.dp
                )
                DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
                    ArtworkSize.values().forEach { size ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = size.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (size == state.artworkSize) {
                                        EmbyDesign.colors.accentBright
                                    } else {
                                        EmbyDesign.colors.textPrimary
                                    }
                                )
                            },
                            trailingIcon = if (size == state.artworkSize) {
                                {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = EmbyDesign.colors.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                sizeMenu = false
                                onArtworkSize(size)
                            }
                        )
                    }
                }
            }

            // Filters popover.
            Box {
                EmbyIconButton(
                    icon = Icons.Rounded.FilterList,
                    contentDescription = "Filters" + if (state.activeFilterCount > 0) " (${state.activeFilterCount})" else "",
                    onClick = {
                        onOpenFilters()
                        filterMenu = true
                    },
                    tint = if (state.activeFilterCount > 0) {
                        EmbyDesign.colors.accentBright
                    } else {
                        EmbyDesign.colors.textSecondary
                    },
                    size = 40.dp,
                    iconSize = 20.dp
                )
                DropdownMenu(
                    expanded = filterMenu,
                    onDismissRequest = { filterMenu = false },
                    modifier = Modifier
                        .width(286.dp)
                        .heightIn(max = 430.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "Watched status",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmbyDesign.colors.textMuted
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PlayedFilter.values().forEach { filter ->
                                EmbyChip(
                                    label = filter.label,
                                    selected = state.playedFilter == filter,
                                    onClick = { onPlayedFilter(filter) }
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EmbyChip(
                                label = "Favorites",
                                selected = state.favoritesOnly,
                                onClick = onToggleFavorites
                            )
                            if (state.hasActiveFilters) {
                                EmbyChip(
                                    label = "Clear all",
                                    selected = false,
                                    onClick = { onClearFilters() }
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Genre",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmbyDesign.colors.textMuted
                        )
                        Spacer(Modifier.height(6.dp))
                        if (state.filterOptionsLoading && state.filterOptions.genres.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    color = EmbyDesign.colors.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Loading filters…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmbyDesign.colors.textMuted
                                )
                            }
                        } else if (state.filterOptions.genres.isEmpty()) {
                            Text(
                                text = "No genres reported for this library.",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textMuted
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 132.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                state.filterOptions.genres.forEach { genre ->
                                    FilterMenuRow(
                                        label = genre,
                                        selected = state.genre == genre,
                                        onClick = { onGenre(if (state.genre == genre) null else genre) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Release year",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmbyDesign.colors.textMuted
                        )
                        Spacer(Modifier.height(6.dp))
                        if (state.filterOptions.years.isEmpty()) {
                            Text(
                                text = "No years reported for this library.",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textMuted
                            )
                        } else {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                state.filterOptions.years.forEach { year ->
                                    EmbyChip(
                                        label = year.toString(),
                                        selected = state.year == year,
                                        onClick = { onYear(if (state.year == year) null else year) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.searchActive) {
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 4.dp),
                level = GlassLevel.CONTROL,
                shape = RoundedCornerShape(EmbyDesign.radius.md),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = EmbyDesign.colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                text = "Search in ${current?.title ?: "this library"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = EmbyDesign.colors.textMuted
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchQuery,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = EmbyDesign.colors.textPrimary,
                                fontSize = MaterialTheme.typography.bodyMedium.fontSize
                            ),
                            cursorBrush = SolidColor(EmbyDesign.colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    focusManager.clearFocus()
                                    onSearchSubmit()
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (state.searchQuery.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = EmbyDesign.colors.textSecondary,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                                .clickable(onClick = onClearSearch)
                                .padding(6.dp)
                        )
                    }
                }
            }
        }

        if (state.hasActiveFilters) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                state.playedFilter.takeIf { it != PlayedFilter.ALL }?.let { filter ->
                    EmbyChip(label = filter.label, selected = true, onClick = { onPlayedFilter(PlayedFilter.ALL) })
                }
                if (state.favoritesOnly) {
                    EmbyChip(label = "Favorites", selected = true, onClick = onToggleFavorites)
                }
                state.genre?.let { genre ->
                    EmbyChip(label = genre, selected = true, onClick = { onGenre(null) })
                }
                state.year?.let { year ->
                    EmbyChip(label = year.toString(), selected = true, onClick = { onYear(null) })
                }
                EmbyGhostButton(text = "Clear", onClick = onClearFilters)
            }
        }
    }
}

@Composable
private fun FilterMenuRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) EmbyDesign.colors.accentBright else EmbyDesign.colors.textPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = EmbyDesign.colors.accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** List-row variant of a media item used in list mode and search. */
@Composable
fun MediaListRow(
    item: EmbyItem,
    serverUrl: String?,
    accessToken: String,
    onClick: () -> Unit,
    subtitleOverride: String? = null,
    artworkSize: ArtworkSize = ArtworkSize.MEDIUM,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null
) {
    val aspect = defaultAspect(item)
    val scale = when (artworkSize) {
        ArtworkSize.SMALL -> 0.86f
        ArtworkSize.MEDIUM -> 1f
        ArtworkSize.LARGE -> 1.16f
        ArtworkSize.EXTRA_LARGE -> 1.32f
    }
    val thumbModifier = when (aspect) {
        CardAspect.POSTER -> Modifier.width((56 * scale).dp).height((84 * scale).dp)
        CardAspect.LANDSCAPE -> Modifier.width((124 * scale).dp).height((70 * scale).dp)
        CardAspect.SQUARE -> Modifier.size((72 * scale).dp)
    }
    MatteCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = thumbModifier.clip(RoundedCornerShape(EmbyDesign.radius.sm))) {
                EmbyArtwork(
                    serverUrl = serverUrl,
                    accessToken = accessToken,
                    item = item,
                    kind = artworkKind(aspect),
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = when (aspect) {
                        CardAspect.POSTER -> 240
                        CardAspect.LANDSCAPE -> 480
                        CardAspect.SQUARE -> 320
                    }
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitleOverride ?: cardSubtitle(item),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.overview.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.overview,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val progress = if (item.userData.played) 0f else item.progressFraction
                if (progress > 0.005f) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(EmbyDesign.colors.borderSubtle)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .height(3.dp)
                                .background(EmbyDesign.colors.accent)
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Music browser
// ---------------------------------------------------------------------------

@Composable
fun MusicBrowserScreen(
    viewId: String,
    viewTitle: String,
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit
) {
    val viewModel = appViewModel(key = "music-$viewId") {
        MusicViewModel(it.repository, it.preferences, viewId, viewTitle)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.ensureLoaded() }
    val bottomInset = LocalEmbyContentBottomInset.current

    val serverUrl = session.session.serverUrl
    val token = session.session.accessToken

    Column(Modifier.fillMaxSize()) {
        MusicToolbar(
            state = state,
            viewTitle = viewTitle,
            sorts = viewModel.sorts,
            onTabSelected = { viewModel.selectTab(it) },
            onSearchToggle = { viewModel.setSearchActive(!state.searchActive) },
            onSearchQuery = { viewModel.onSearchQueryChanged(it) },
            onClearSearch = { viewModel.clearSearch() },
            onSortSelected = { viewModel.setSort(it) },
            onArtworkSize = { viewModel.setArtworkSize(it) }
        )
        val tabState = state.tabs[state.selectedTab] ?: MusicTabState()
        if (tabState.error.isNotBlank() && tabState.items.isNotEmpty()) {
            InlineErrorBanner(tabState.error, onRetry = { viewModel.retry() })
        }
        when {
            tabState.loading && tabState.items.isEmpty() -> LauncherLoading("Loading ${state.selectedTab.label.lowercase()}…")
            tabState.error.isNotBlank() && tabState.items.isEmpty() -> LauncherErrorState(
                message = tabState.error,
                onRetry = { viewModel.retry() },
                title = "Music unavailable"
            )
            tabState.items.isEmpty() -> LauncherEmptyState(
                title = if (state.searchQuery.isNotBlank()) "No matches" else "No ${state.selectedTab.label.lowercase()}",
                message = if (state.searchQuery.isNotBlank()) {
                    "No ${state.selectedTab.label.lowercase()} match “${state.searchQuery}”."
                } else {
                    "No ${state.selectedTab.label.lowercase()} were found in $viewTitle."
                },
                icon = if (state.selectedTab == MusicTab.ARTISTS) Icons.Rounded.MusicNote else Icons.Rounded.Album,
                actionLabel = if (state.searchQuery.isNotBlank()) "Clear search" else "Refresh",
                onAction = {
                    if (state.searchQuery.isNotBlank()) viewModel.clearSearch() else viewModel.retry()
                }
            )
            else -> {
                androidx.compose.runtime.key(state.selectedTab) {
                    MusicGrid(
                        tab = state.selectedTab,
                        tabState = tabState,
                        serverUrl = serverUrl,
                        token = token,
                        artworkSize = state.artworkSize,
                        bottomInset = bottomInset,
                        onLoadMore = { viewModel.loadMore() },
                        onOpenDetails = onOpenDetails,
                        onPlay = onPlay
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicToolbar(
    state: MusicUiState,
    viewTitle: String,
    sorts: List<MusicSort>,
    onTabSelected: (MusicTab) -> Unit,
    onSearchToggle: () -> Unit,
    onSearchQuery: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSortSelected: (String) -> Unit,
    onArtworkSize: (ArtworkSize) -> Unit
) {
    var sortMenu by remember { mutableStateOf(false) }
    var sizeMenu by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = viewTitle,
                style = MaterialTheme.typography.titleMedium,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            EmbyIconButton(
                icon = Icons.Rounded.Search,
                contentDescription = if (state.searchActive) "Close search" else "Search music",
                onClick = onSearchToggle,
                tint = if (state.searchActive) EmbyDesign.colors.accentBright else EmbyDesign.colors.textSecondary,
                size = 40.dp,
                iconSize = 20.dp
            )
            Box {
                EmbyIconButton(
                    icon = Icons.Rounded.Sort,
                    contentDescription = "Sort music",
                    onClick = { sortMenu = true },
                    tint = if (state.sortKey != MusicSort.NAME.key) {
                        EmbyDesign.colors.accentBright
                    } else {
                        EmbyDesign.colors.textSecondary
                    },
                    size = 40.dp,
                    iconSize = 20.dp
                )
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    sorts.forEach { sort ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = sort.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (sort.key == state.sortKey) {
                                        EmbyDesign.colors.accentBright
                                    } else {
                                        EmbyDesign.colors.textPrimary
                                    }
                                )
                            },
                            trailingIcon = if (sort.key == state.sortKey) {
                                {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = EmbyDesign.colors.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                sortMenu = false
                                onSortSelected(sort.key)
                            }
                        )
                    }
                }
            }
            Box {
                EmbyIconButton(
                    icon = Icons.Rounded.AspectRatio,
                    contentDescription = "Artwork size: ${state.artworkSize.label}",
                    onClick = { sizeMenu = true },
                    tint = if (state.artworkSize != ArtworkSize.MEDIUM) {
                        EmbyDesign.colors.accentBright
                    } else {
                        EmbyDesign.colors.textSecondary
                    },
                    size = 40.dp,
                    iconSize = 20.dp
                )
                DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
                    ArtworkSize.values().forEach { size ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = size.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (size == state.artworkSize) {
                                        EmbyDesign.colors.accentBright
                                    } else {
                                        EmbyDesign.colors.textPrimary
                                    }
                                )
                            },
                            trailingIcon = if (size == state.artworkSize) {
                                {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = EmbyDesign.colors.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                sizeMenu = false
                                onArtworkSize(size)
                            }
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MusicTab.values().forEach { tab ->
                EmbyChip(
                    label = tab.label,
                    selected = state.selectedTab == tab,
                    onClick = { onTabSelected(tab) }
                )
            }
        }
        if (state.searchActive) {
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 4.dp),
                level = GlassLevel.CONTROL,
                shape = RoundedCornerShape(EmbyDesign.radius.md),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = EmbyDesign.colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                text = "Search in $viewTitle",
                                style = MaterialTheme.typography.bodyMedium,
                                color = EmbyDesign.colors.textMuted
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchQuery,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = EmbyDesign.colors.textPrimary,
                                fontSize = MaterialTheme.typography.bodyMedium.fontSize
                            ),
                            cursorBrush = SolidColor(EmbyDesign.colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { focusManager.clearFocus() }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (state.searchQuery.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = EmbyDesign.colors.textSecondary,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(EmbyDesign.radius.xs))
                                .clickable(onClick = onClearSearch)
                                .padding(6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicGrid(
    tab: MusicTab,
    tabState: MusicTabState,
    serverUrl: String,
    token: String,
    artworkSize: ArtworkSize,
    bottomInset: androidx.compose.ui.unit.Dp,
    onLoadMore: () -> Unit,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val reachEnd by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 8
        }
    }
    val canLoadMore = !tabState.loading && !tabState.loadingMore && !tabState.endReached
    LaunchedEffect(reachEnd, canLoadMore) {
        if (reachEnd && canLoadMore) onLoadMore()
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = musicGridMinSizeFor(artworkSize)),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = EmbyDesign.spacing.screenHorizontal,
            end = EmbyDesign.spacing.screenHorizontal,
            top = 8.dp,
            bottom = bottomInset + 10.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(EmbyDesign.spacing.cardGap),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(tabState.items, key = { it.id }) { item ->
            val action = LibraryInteractionRules.actionFor(item)
            MediaCard(
                item = item,
                serverUrl = serverUrl,
                accessToken = token,
                onClick = {
                    when (action) {
                        LibraryItemAction.PLAY -> onPlay(
                            item.id,
                            LibraryInteractionRules.playbackQueueFor(item, tabState.items),
                            item.name
                        )
                        else -> onOpenDetails(item.id)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                aspect = if (tab == MusicTab.SONGS) CardAspect.SQUARE else CardAspect.SQUARE,
                artworkMaxWidth = artworkSize.squareImageMaxWidth,
                onLongClick = if (action == LibraryItemAction.PLAY) {
                    { onOpenDetails(item.id) }
                } else null,
                onLongClickLabel = "Details"
            )
        }
        if (tabState.loadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "loading-more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

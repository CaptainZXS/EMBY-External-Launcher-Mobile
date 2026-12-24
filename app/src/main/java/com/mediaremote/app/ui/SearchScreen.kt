package com.mediaremote.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.LibraryInteractionRules
import com.mediaremote.app.LibraryItemAction
import com.mediaremote.app.SearchViewModel
import com.mediaremote.app.SessionState
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.EmbyDesign

@Composable
fun SearchScreen(
    session: SessionState.Active,
    onOpenDetails: (String) -> Unit,
    onPlay: (String, List<String>, String) -> Unit
) {
    val viewModel = appViewModel { SearchViewModel(it.repository) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val bottomInset = LocalEmbyContentBottomInset.current

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: Exception) { }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { viewModel.onQueryChanged(it) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester),
            placeholder = { Text("Search movies, shows, episodes, music…", color = EmbyDesign.colors.textMuted) },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = EmbyDesign.colors.textSecondary)
            },
            trailingIcon = if (state.query.isNotBlank()) {
                {
                    IconButton(onClick = { viewModel.onQueryChanged("") }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = EmbyDesign.colors.textSecondary
                        )
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            colors = fieldColors()
        )

        val query = state.query.trim()
        when {
            query.length < 2 -> LauncherEmptyState(
                title = "Search your Emby library",
                message = "Type at least two characters to search across movies, shows, episodes and music.",
                icon = Icons.Rounded.Search
            )
            state.searching && state.items.isEmpty() -> LauncherLoading("Searching ${session.serverName.ifBlank { "your server" }}…")
            state.error.isNotBlank() && state.items.isEmpty() -> LauncherErrorState(
                message = state.error,
                onRetry = { viewModel.retry() },
                title = "Search failed"
            )
            state.hasSearched && state.items.isEmpty() -> LauncherEmptyState(
                title = "No results",
                message = "Nothing matched “$query” on this Emby server. Try a different title or spelling.",
                icon = Icons.Rounded.Search
            )
            else -> {
                val groups = remember(state.items) { groupResults(state.items) }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomInset + 12.dp)
                ) {
                    if (state.searching) {
                        item(key = "searching") {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                color = EmbyDesign.colors.accent,
                                trackColor = EmbyDesign.colors.surfaceElevated
                            )
                        }
                    }
                    if (state.error.isNotBlank()) {
                        item(key = "search-error") {
                            InlineErrorBanner(state.error, onRetry = { viewModel.retry() })
                        }
                    }
                    groups.forEach { (title, items) ->
                        item(key = "header-$title") {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = EmbyDesign.colors.textSecondary,
                                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)
                            )
                        }
                        items(items, key = { "${title}-${it.id}" }) { item ->
                            val action = LibraryInteractionRules.actionFor(item)
                            MediaListRow(
                                item = item,
                                serverUrl = session.session.serverUrl,
                                accessToken = session.session.accessToken,
                                onClick = {
                                    if (action == LibraryItemAction.PLAY) {
                                        onPlay(
                                            item.id,
                                            LibraryInteractionRules.playbackQueueFor(item, state.items),
                                            item.name
                                        )
                                    } else {
                                        onOpenDetails(item.id)
                                    }
                                },
                                subtitleOverride = searchSubtitle(item),
                                onLongClick = if (action == LibraryItemAction.PLAY) {
                                    { onOpenDetails(item.id) }
                                } else null,
                                onLongClickLabel = "Details"
                            )
                            androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun searchSubtitle(item: EmbyItem): String = when {
    item.isEpisode -> buildString {
        item.episodeLabel?.let { append(it) }
        if (item.seriesName.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(item.seriesName)
        }
        if (isEmpty()) append(cardSubtitle(item))
    }
    item.isAlbum || item.isArtist || item.isAudio -> cardSubtitle(item)
    else -> cardSubtitle(item)
}

private fun groupResults(items: List<EmbyItem>): List<Pair<String, List<EmbyItem>>> {
    val moviesAndShows = items.filter { it.type == "Movie" || it.isSeries || it.type == "BoxSet" }
    val episodes = items.filter { it.isEpisode }
    val music = items.filter { it.isAlbum || it.isArtist || it.isAudio }
    val other = items.filter {
        it.type != "Movie" && !it.isSeries && it.type != "BoxSet" && !it.isEpisode &&
            !it.isAlbum && !it.isArtist && !it.isAudio
    }
    return listOf(
        "Movies & Shows" to moviesAndShows,
        "Episodes" to episodes,
        "Music" to music,
        "Other" to other
    ).filter { it.second.isNotEmpty() }
}

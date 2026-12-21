package com.mediaremote.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediaremote.app.DetailsUiState
import com.mediaremote.app.DetailsViewModel
import com.mediaremote.app.EmbyFormat
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.SessionState
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyIconButton
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySectionHeader
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign

@Composable
fun DetailsScreen(
    itemId: String,
    session: SessionState.Active,
    onOpenItem: (String) -> Unit,
    onPlay: (itemId: String, queueIds: List<String>, title: String) -> Unit
) {
    val viewModel = appViewModel(key = "details-$itemId") { DetailsViewModel(it.repository, itemId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val serverUrl = session.session.serverUrl
    val token = session.session.accessToken
    val bottomInset = LocalEmbyContentBottomInset.current

    OnLifecycleResume { viewModel.load() }
    LaunchedEffect(state.message) {
        if (state.message.isNotBlank()) {
            Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    val item = state.item
    when {
        state.loading && item == null -> LauncherLoading("Loading details…")
        state.error.isNotBlank() && item == null -> LauncherErrorState(
            message = state.error,
            onRetry = { viewModel.load() },
            title = "Details unavailable"
        )
        item == null -> LauncherErrorState(
            message = "This item could not be loaded.",
            onRetry = { viewModel.load() },
            title = "Details unavailable"
        )
        else -> {
            val plan = viewModel.playbackPlan()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomInset + 14.dp)
            ) {
                item(key = "hero") {
                    DetailsHero(item = item, serverUrl = serverUrl, token = token)
                }
                item(key = "actions") {
                    DetailsActionArea(
                        item = item,
                        state = state,
                        plan = plan,
                        onPlay = {
                            plan?.let { (target, queue) -> onPlay(target, queue, item.name) }
                        },
                        onToggleFavorite = { viewModel.toggleFavorite() },
                        onTogglePlayed = { viewModel.togglePlayed() }
                    )
                }
                if (item.overview.isNotBlank()) {
                    item(key = "overview") {
                        Text(
                            text = item.overview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = EmbyDesign.colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
                val infoRows = mediaInfoRows(item)
                if (infoRows.isNotEmpty()) {
                    item(key = "info") {
                        DetailsInfoSection(item = item, infoRows = infoRows)
                    }
                }
                if (item.isSeries || item.isSeason) {
                    item(key = "series-content") {
                        SeriesContent(
                            state = state,
                            serverUrl = serverUrl,
                            token = token,
                            onOpenItem = onOpenItem,
                            onPlayEpisode = { episode, queue ->
                                onPlay(episode.id, queue, episode.name)
                            },
                            onSelectSeason = { viewModel.selectSeason(it) }
                        )
                    }
                }
                if (item.isArtist) {
                    if (state.albums.isNotEmpty()) {
                        item(key = "artist-albums") {
                            Column(Modifier.padding(top = 10.dp)) {
                                EmbySectionHeader(
                                    title = "Albums",
                                    modifier = Modifier.padding(bottom = 10.dp)
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(state.albums, key = { it.id }) { album ->
                                        MediaCard(
                                            item = album,
                                            serverUrl = serverUrl,
                                            accessToken = token,
                                            onClick = { onOpenItem(album.id) },
                                            width = 140.dp,
                                            aspect = CardAspect.SQUARE
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (item.isAlbum) {
                    if (state.tracks.isNotEmpty()) {
                        item(key = "album-tracks") {
                            TrackList(
                                tracks = state.tracks,
                                serverUrl = serverUrl,
                                token = token,
                                onOpenItem = onOpenItem,
                                onPlayTrack = { track ->
                                    onPlay(track.id, state.tracks.map { it.id }, track.name)
                                }
                            )
                        }
                    }
                }
                if (state.similar.isNotEmpty()) {
                    item(key = "similar") {
                        Column(Modifier.padding(top = 10.dp)) {
                            EmbySectionHeader(
                                title = "More Like This",
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(state.similar, key = { it.id }) { related ->
                                    MediaCard(
                                        item = related,
                                        serverUrl = serverUrl,
                                        accessToken = token,
                                        onClick = { onOpenItem(related.id) },
                                        width = 132.dp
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

@Composable
private fun DetailsHero(item: EmbyItem, serverUrl: String, token: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
    ) {
        EmbyArtwork(
            serverUrl = serverUrl,
            accessToken = token,
            item = item,
            kind = ArtworkKind.BACKDROP,
            modifier = Modifier.fillMaxSize(),
            maxWidth = 1200
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0x33090C0F),
                            0.5f to Color(0xB3090C0F),
                            1.0f to EmbyDesign.colors.background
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
            val pills = buildList {
                item.episodeLabel?.let(::add)
                if (item.isEpisode && item.seriesName.isNotBlank()) add(item.seriesName)
                item.productionYear?.takeIf { it > 0 }?.let { add(it.toString()) }
                if (item.runTimeTicks > 0 && !item.isAudio) add(item.runtimeText)
                item.officialRating.takeIf { it.isNotBlank() }?.let(::add)
                if (item.communityRating != null && item.communityRating > 0f) {
                    add(String.format(java.util.Locale.US, "★ %.1f", item.communityRating))
                }
            }
            if (pills.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    pills.take(5).forEach { MetaPill(text = it) }
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = item.name,
                style = MaterialTheme.typography.headlineMedium,
                color = EmbyDesign.colors.textOnMedia,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (item.isEpisode && item.seriesName.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.seriesName,
                    style = MaterialTheme.typography.titleSmall,
                    color = EmbyDesign.colors.textOnMediaMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DetailsActionArea(
    item: EmbyItem,
    state: DetailsUiState,
    plan: Pair<String, List<String>>?,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePlayed: () -> Unit
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (plan != null) {
                EmbyPrimaryButton(
                    text = primaryPlayLabel(item, state),
                    onClick = onPlay,
                    enabled = !state.actionBusy,
                    loading = state.actionBusy,
                    icon = Icons.Rounded.PlayArrow,
                    modifier = Modifier.weight(1f)
                )
            }
            EmbyIconButton(
                icon = if (item.userData.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (item.userData.favorite) "Remove from favorites" else "Add to favorites",
                onClick = onToggleFavorite,
                enabled = !state.actionBusy,
                tint = if (item.userData.favorite) EmbyDesign.colors.error else EmbyDesign.colors.textPrimary,
                size = 44.dp,
                iconSize = 21.dp
            )
            if (item.isPlayable || item.isSeries || item.isSeason) {
                EmbyIconButton(
                    icon = if (item.userData.played) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = if (item.userData.played) "Mark as unwatched" else "Mark as watched",
                    onClick = onTogglePlayed,
                    enabled = !state.actionBusy,
                    tint = if (item.userData.played) EmbyDesign.colors.accentBright else EmbyDesign.colors.textPrimary,
                    size = 44.dp,
                    iconSize = 21.dp
                )
            }
        }
        if (item.userData.playbackPositionTicks > 0L && !item.userData.played) {
            Spacer(Modifier.height(10.dp))
            val total = item.runTimeTicks
            if (total > 0L) {
                LinearProgressIndicator(
                    progress = { item.progressFraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                    color = EmbyDesign.colors.accent,
                    trackColor = EmbyDesign.colors.surfaceElevated
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "Resume from ${EmbyFormat.formatPlaybackTime(item.userData.playbackPositionTicks / 10_000L)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted
                )
            }
        }
    }
}

private fun primaryPlayLabel(item: EmbyItem, state: DetailsUiState): String = when {
    item.isSeries -> {
        val next = state.nextUp
        val first = state.episodes.firstOrNull { !it.userData.played } ?: state.episodes.firstOrNull()
        val episode = next ?: first
        when {
            episode?.episodeLabel != null -> "Play ${episode.episodeLabel}"
            else -> "Play"
        }
    }
    item.isSeason -> {
        val episode = state.episodes.firstOrNull { !it.userData.played } ?: state.episodes.firstOrNull()
        if (episode?.episodeLabel != null) "Play ${episode.episodeLabel}" else "Play"
    }
    item.isAlbum -> "Play album"
    item.userData.hasProgress -> "Resume"
    else -> "Play"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsInfoSection(item: EmbyItem, infoRows: List<Pair<String, String>>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (item.genres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                item.genres.take(8).forEach { GenreChip(it) }
            }
        }
        if (item.taglines.isNotEmpty()) {
            Text(
                text = "“${item.taglines.first()}”",
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        GlassSurface(
            modifier = Modifier.fillMaxWidth(),
            level = GlassLevel.PANEL,
            shape = RoundedCornerShape(EmbyDesign.radius.lg),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (item.studios.isNotEmpty()) {
                    MetadataRow("Studio", item.studios.joinToString(", "))
                }
                if (item.isSeries && item.status.isNotBlank()) {
                    MetadataRow(
                        "Status",
                        if (item.status.equals("Continuing", true)) "Continuing" else item.status
                    )
                }
                if (item.endDate.isNotBlank() && item.isSeries && item.endDate.length >= 4) {
                    MetadataRow("Ended", item.endDate.take(4))
                }
                infoRows.forEach { (label, value) -> MetadataRow(label, value) }
                if (item.isSeries && item.childCount != null && item.childCount > 0) {
                    MetadataRow("Seasons", item.childCount.toString())
                }
                if (item.isAlbum && item.productionYear != null && item.productionYear > 0) {
                    MetadataRow("Release year", item.productionYear.toString())
                }
            }
        }
    }
}

fun mediaInfoRows(item: EmbyItem): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    val streams = item.mediaStreams
    val source = item.mediaSources.firstOrNull()
    val sourceStreams = source?.streams?.ifEmpty { streams } ?: streams
    val video = sourceStreams.firstOrNull { it.type.equals("Video", true) }
    val audio = sourceStreams.filter { it.type.equals("Audio", true) }
    val subtitles = sourceStreams.filter { it.type.equals("Subtitle", true) }

    val width = video?.width ?: item.width
    val height = video?.height ?: item.height
    val resolution = EmbyFormat.formatResolution(width, height)
    if (resolution.isNotBlank()) {
        val dynamicRange = video?.videoRange?.takeIf { it.isNotBlank() && !it.equals("SDR", true) }
        rows.add("Resolution" to if (dynamicRange != null) "$resolution · $dynamicRange" else resolution)
    }
    val videoCodec = (video?.codec ?: item.videoCodec).let { EmbyFormat.displayCodec(it) }
    if (videoCodec.isNotBlank()) rows.add("Video" to videoCodec)
    if (audio.isNotEmpty()) {
        val audioSummary = audio.joinToString(" · ") { stream ->
            buildString {
                append(EmbyFormat.displayCodec(stream.codec))
                stream.channels?.let { if (it > 0) append(" ${it}ch") }
                stream.language.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            }
        }
        rows.add("Audio" to audioSummary)
    } else if (item.audioCodec.isNotBlank()) {
        rows.add("Audio" to EmbyFormat.displayCodec(item.audioCodec))
    }
    val container = source?.container?.ifBlank { item.container }.orEmpty()
    if (container.isNotBlank()) rows.add("Container" to container.uppercase(java.util.Locale.US))
    if (subtitles.isNotEmpty()) {
        val subtitleSummary = subtitles.joinToString(" · ") { stream ->
            val language = stream.language.ifBlank { stream.displayTitle.ifBlank { "Subtitle" } }
            val kind = when {
                stream.isForced -> "forced"
                stream.isExternal || stream.deliveryMethod.equals("External", true) -> "external"
                else -> ""
            }
            if (kind.isNotBlank()) "$language ($kind)" else language
        }
        rows.add("Subtitles" to subtitleSummary)
    }
    val sourceBitrate = source?.bitrate
    if (sourceBitrate != null && sourceBitrate > 0) {
        rows.add("Bitrate" to String.format(java.util.Locale.US, "%.1f Mbps", sourceBitrate / 1_000_000.0))
    }
    if (item.isAudio && item.runTimeTicks > 0) {
        rows.add("Duration" to EmbyFormat.formatTicks(item.runTimeTicks))
    }
    return rows
}

@Composable
private fun SeriesContent(
    state: DetailsUiState,
    serverUrl: String,
    token: String,
    onOpenItem: (String) -> Unit,
    onPlayEpisode: (EmbyItem, List<String>) -> Unit,
    onSelectSeason: (String) -> Unit
) {
    Column(Modifier.padding(top = 8.dp)) {
        if (state.seasons.isNotEmpty()) {
            EmbySectionHeader(
                title = "Seasons",
                modifier = Modifier.padding(bottom = 8.dp)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.seasons, key = { it.id }) { season ->
                    val selected = season.id == state.selectedSeasonId
                    EmbyChip(
                        label = seatCount(season)?.let { "${season.name} · $it" } ?: season.name,
                        selected = selected,
                        onClick = { onSelectSeason(season.id) }
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        EmbySectionHeader(
            title = when {
                state.seasons.isNotEmpty() -> {
                    state.seasons.firstOrNull { it.id == state.selectedSeasonId }?.name ?: "Episodes"
                }
                else -> "Episodes"
            },
            modifier = Modifier.padding(bottom = 8.dp)
        )
        when {
            state.episodesLoading -> {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = EmbyDesign.colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
            state.episodes.isEmpty() -> {
                Text(
                    text = "No episodes are available for this selection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
            else -> {
                val queue = state.episodes.map { it.id }
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    state.episodes.forEach { episode ->
                        EpisodeRow(
                            episode = episode,
                            serverUrl = serverUrl,
                            token = token,
                            onOpen = { onOpenItem(episode.id) },
                            onPlay = { onPlayEpisode(episode, queue) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun seatCount(season: EmbyItem): Int? = season.childCount

@Composable
private fun EpisodeRow(
    episode: EmbyItem,
    serverUrl: String,
    token: String,
    onOpen: () -> Unit,
    onPlay: () -> Unit
) {
    MatteCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(EmbyDesign.radius.lg),
        onClick = onOpen
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            modifier = Modifier
                .width(132.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(9.dp))
        ) {
            EmbyArtwork(
                serverUrl = serverUrl,
                accessToken = token,
                item = episode,
                kind = ArtworkKind.THUMB,
                modifier = Modifier.fillMaxSize(),
                maxWidth = 480
            )
            if (episode.userData.played) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC071018)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "Watched",
                        tint = EmbyDesign.colors.accent,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            val progress = if (episode.userData.played) 0f else episode.progressFraction
            if (progress > 0.005f) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    color = EmbyDesign.colors.accent,
                    trackColor = Color(0x66000000)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = listOfNotNull(episode.episodeLabel, episode.name).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildList {
                if (episode.runTimeTicks > 0) add(episode.runtimeText)
                if (episode.overview.isNotBlank()) add(episode.overview)
            }
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        EmbyIconButton(
            icon = Icons.Rounded.PlayArrow,
            contentDescription = "Play ${episode.name}",
            onClick = onPlay,
            tint = EmbyDesign.colors.accentBright,
            size = 40.dp,
            iconSize = 22.dp
        )
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<EmbyItem>,
    serverUrl: String,
    token: String,
    onOpenItem: (String) -> Unit,
    onPlayTrack: (EmbyItem) -> Unit
) {
    Column(Modifier.padding(top = 8.dp)) {
        EmbySectionHeader(
            title = "Tracks",
            modifier = Modifier.padding(bottom = 8.dp)
        )
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            level = GlassLevel.PANEL,
            shape = RoundedCornerShape(EmbyDesign.radius.lg),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
            tracks.forEachIndexed { index, track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(EmbyDesign.radius.sm))
                        .clickable { onOpenItem(track.id) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = (track.indexNumber ?: (index + 1)).toString().padStart(2, '0'),
                        style = MaterialTheme.typography.labelMedium,
                        color = EmbyDesign.colors.textMuted,
                        modifier = Modifier.width(30.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = EmbyDesign.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val artists = track.artists.joinToString(", ") { it.name }
                            .ifBlank { track.albumArtist }
                        if (artists.isNotBlank()) {
                            Text(
                                text = artists,
                                style = MaterialTheme.typography.bodySmall,
                                color = EmbyDesign.colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (track.runTimeTicks > 0) {
                        Text(
                            text = EmbyFormat.formatTicks(track.runTimeTicks),
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textMuted
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    EmbyIconButton(
                        icon = Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${track.name}",
                        onClick = { onPlayTrack(track) },
                        glass = false,
                        tint = EmbyDesign.colors.accentBright,
                        size = 40.dp,
                        iconSize = 22.dp
                    )
                }
            }
            }
        }
    }
}

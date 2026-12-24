@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mediaremote.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mediaremote.app.EmbyFormat
import com.mediaremote.app.EmbyItem
import com.mediaremote.app.isLibraryEntry
import com.mediaremote.app.ui.design.EmbyChip
import com.mediaremote.app.ui.design.EmbyGlassPillButton
import com.mediaremote.app.ui.design.EmbyPrimaryButton
import com.mediaremote.app.ui.design.EmbySectionHeader
import com.mediaremote.app.ui.design.EmbyTextAction
import com.mediaremote.app.ui.design.LocalEmbyContentBottomInset
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.MediaPill
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.LauncherColors

enum class ArtworkKind { PRIMARY, BACKDROP, THUMB }

enum class CardAspect {
    POSTER, LANDSCAPE, SQUARE
}

/** Resolve authenticated Emby artwork URLs with documented fallbacks. */
fun resolveArtworkUrl(
    serverUrl: String?,
    item: EmbyItem?,
    kind: ArtworkKind,
    maxWidth: Int = EmbyDesign.artwork.imageMaxWidthMedium
): String? {
    if (serverUrl.isNullOrBlank() || item == null) return null
    fun img(id: String, type: String, tag: String?, index: Int = 0, width: Int = maxWidth): String? {
        if (id.isBlank()) return null
        if (tag.isNullOrBlank() && type.equals("Primary", true)) return null
        return EmbyFormat.itemImageUrl(serverUrl, id, type, tag, index, width)
    }
    fun primary(): String? {
        item.imageTags["Primary"]?.takeIf { it.isNotBlank() }?.let { tag ->
            return img(item.id, "Primary", tag)
        }
        if (item.seriesPrimaryImageTag.isNotBlank() && item.seriesId.isNotBlank()) {
            return img(item.seriesId, "Primary", item.seriesPrimaryImageTag)
        }
        if (item.parentThumbImageTag.isNotBlank() && item.parentThumbItemId.isNotBlank()) {
            return img(item.parentThumbItemId, "Primary", item.parentThumbImageTag)
        }
        return null
    }
    fun backdrop(): String? {
        item.backdropTags.firstOrNull()?.takeIf { it.isNotBlank() }?.let { tag ->
            return img(item.id, "Backdrop", tag, 0, maxWidth.coerceAtLeast(900))
        }
        if (item.parentBackdropTags.isNotEmpty() && item.parentBackdropItemId.isNotBlank()) {
            return img(
                item.parentBackdropItemId,
                "Backdrop",
                item.parentBackdropTags.first(),
                0,
                maxWidth.coerceAtLeast(900)
            )
        }
        return null
    }
    fun thumb(): String? {
        item.imageTags["Thumb"]?.takeIf { it.isNotBlank() }?.let { tag ->
            return img(item.id, "Thumb", tag, 0, maxWidth.coerceAtLeast(480))
        }
        return backdrop()
    }
    return when (kind) {
        ArtworkKind.PRIMARY -> primary()
        ArtworkKind.THUMB -> thumb() ?: primary()
        ArtworkKind.BACKDROP -> backdrop() ?: thumb() ?: primary()
    }
}

/** Authenticated, cached Emby artwork. The access token is sent as a header, never in the URL. */
@Composable
fun EmbyArtwork(
    serverUrl: String?,
    accessToken: String,
    item: EmbyItem?,
    kind: ArtworkKind,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxWidth: Int = EmbyDesign.artwork.imageMaxWidthMedium,
    shape: Shape = RoundedCornerShape(EmbyDesign.radius.poster)
) {
    val url = remember(
        serverUrl,
        item?.id,
        item?.imageTags,
        item?.backdropTags,
        item?.parentBackdropItemId,
        item?.parentBackdropTags,
        item?.seriesId,
        item?.seriesPrimaryImageTag,
        item?.parentThumbItemId,
        item?.parentThumbImageTag,
        kind,
        maxWidth
    ) { resolveArtworkUrl(serverUrl, item, kind, maxWidth) }
    val context = LocalContext.current
    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    listOf(
                        EmbyDesign.colors.surfaceElevated,
                        EmbyDesign.colors.surfaceSunken
                    )
                )
            )
            .clip(shape),
        contentAlignment = Alignment.Center
    ) {
        if (url != null && accessToken.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .addHeader("X-Emby-Token", accessToken)
                    .crossfade(false)
                    .build(),
                contentDescription = item?.name,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = itemIcon(item),
                contentDescription = null,
                tint = EmbyDesign.colors.textMuted.copy(alpha = 0.7f),
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

fun itemIcon(item: EmbyItem?): ImageVector = when {
    item == null -> Icons.Rounded.Movie
    item.isAudio || item.isAlbum || item.isArtist -> Icons.Rounded.MusicNote
    item.isEpisode || item.isSeason || item.isSeries -> Icons.Rounded.Tv
    item.collectionType.equals("music", true) -> Icons.Rounded.MusicNote
    item.collectionType.equals("boxsets", true) -> Icons.Rounded.Album
    else -> Icons.Rounded.Movie
}

fun defaultAspect(item: EmbyItem): CardAspect = when {
    item.isAudio -> CardAspect.SQUARE
    item.isAlbum || item.isArtist -> CardAspect.SQUARE
    item.isEpisode -> CardAspect.LANDSCAPE
    else -> CardAspect.POSTER
}

fun aspectRatio(aspect: CardAspect): Float = when (aspect) {
    CardAspect.POSTER -> EmbyDesign.artwork.posterAspect
    CardAspect.LANDSCAPE -> EmbyDesign.artwork.landscapeAspect
    CardAspect.SQUARE -> EmbyDesign.artwork.squareAspect
}

fun artworkKind(aspect: CardAspect): ArtworkKind = when (aspect) {
    CardAspect.LANDSCAPE -> ArtworkKind.THUMB
    CardAspect.POSTER, CardAspect.SQUARE -> ArtworkKind.PRIMARY
}

/** Secondary text shown under a media card. */
fun cardSubtitle(item: EmbyItem): String {
    val parts = mutableListOf<String>()
    if (isLibraryEntry(item)) {
        val type = libraryTypeLabel(item.collectionType)
        if (type.isNotBlank()) parts.add(type)
        item.childCount?.takeIf { it > 0 }?.let { parts.add("$it items") }
        return parts.joinToString(" · ").ifBlank { "Emby library" }
    }
    if (item.isEpisode) {
        item.episodeLabel?.let { parts.add(it) }
        if (item.seriesName.isNotBlank()) parts.add(item.seriesName)
    } else if (item.isAudio) {
        val artist = item.albumArtist.ifBlank { item.artists.joinToString(", ") { it.name } }
        if (artist.isNotBlank()) parts.add(artist)
        if (item.albumName.isNotBlank()) parts.add(item.albumName)
    } else if (item.isAlbum) {
        if (item.albumArtist.isNotBlank()) parts.add(item.albumArtist)
        item.productionYear?.takeIf { it > 0 }?.let { parts.add(it.toString()) }
    } else {
        item.productionYear?.takeIf { it > 0 }?.let { parts.add(it.toString()) }
        item.officialRating.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        if (item.communityRating != null && item.communityRating > 0f) {
            parts.add(String.format(java.util.Locale.US, "★ %.1f", item.communityRating))
        }
    }
    if (parts.isEmpty()) parts.add(item.type)
    return parts.joinToString(" · ")
}

@Composable
fun MediaCard(
    item: EmbyItem,
    serverUrl: String?,
    accessToken: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    aspect: CardAspect? = null,
    width: Dp? = null,
    showProgress: Boolean = true,
    titleOverride: String? = null,
    showArtwork: Boolean = true,
    artworkMaxWidth: Int = EmbyDesign.artwork.imageMaxWidthMedium,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null
) {
    val resolvedAspect = aspect ?: defaultAspect(item)
    val base = if (width != null) modifier.width(width) else modifier
    val displayTitle = titleOverride ?: item.name
    val subtitle = cardSubtitle(item)
    if (!showArtwork) {
        CompactMediaCard(
            item = item,
            title = displayTitle,
            subtitle = subtitle,
            showProgress = showProgress,
            onClick = onClick,
            modifier = base,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel
        )
        return
    }
    val shape = RoundedCornerShape(EmbyDesign.radius.poster)
    Column(modifier = base) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio(resolvedAspect))
                .clip(shape)
                .background(EmbyDesign.colors.surfaceElevated)
                .border(1.dp, EmbyDesign.colors.borderSubtle.copy(alpha = 0.7f), shape)
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            role = Role.Button,
                            onClick = onClick,
                            onLongClick = onLongClick,
                            onLongClickLabel = onLongClickLabel
                        )
                    } else {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    }
                )
        ) {
            EmbyArtwork(
                serverUrl = serverUrl,
                accessToken = accessToken,
                item = item,
                kind = artworkKind(resolvedAspect),
                modifier = Modifier.fillMaxSize(),
                maxWidth = artworkMaxWidth
            )
            if (item.userData.played && !item.isSeries && !item.isFolder) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(EmbyDesign.spacing.xs)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(EmbyDesign.colors.overlay),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Watched",
                        tint = EmbyDesign.colors.accentBright,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            val progress = if (showProgress && !item.userData.played) item.progressFraction else 0f
            if (progress > 0.005f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(EmbyDesign.artwork.progressHeight)
                        .background(EmbyDesign.colors.borderSubtle)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(EmbyDesign.artwork.progressHeight)
                            .background(EmbyDesign.colors.accent)
                    )
                }
            }
            if (item.isEpisode && resolvedAspect != CardAspect.LANDSCAPE) {
                MediaPill(
                    text = item.episodeLabel.orEmpty(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(EmbyDesign.spacing.xs)
                )
            }
        }
        Spacer(Modifier.height(EmbyDesign.spacing.sm))
        Text(
            text = displayTitle,
            style = MaterialTheme.typography.titleSmall,
            color = EmbyDesign.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = EmbyDesign.spacing.xxs)
            )
        }
    }
}

/**
 * Text-only card used when artwork is disabled in Home artwork settings. Keeps
 * the feed readable and fast while preserving titles, metadata and progress.
 */
@Composable
private fun CompactMediaCard(
    item: EmbyItem,
    title: String,
    subtitle: String,
    showProgress: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null
) {
    val progress = if (showProgress && !item.userData.played) item.progressFraction else 0f
    MatteCard(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 88.dp),
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = EmbyDesign.spacing.md,
                    vertical = EmbyDesign.spacing.sm
                )
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(EmbyDesign.spacing.xxs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (progress > 0.005f) {
                Spacer(Modifier.height(EmbyDesign.spacing.sm))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EmbyDesign.artwork.progressHeight)
                        .clip(RoundedCornerShape(EmbyDesign.artwork.progressHeight))
                        .background(EmbyDesign.colors.borderSubtle)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(EmbyDesign.artwork.progressHeight)
                            .background(EmbyDesign.colors.accent)
                    )
                }
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    EmbySectionHeader(title = title, modifier = modifier, trailing = trailing)
}

@Composable
fun RemoteConnectButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    EmbyGlassPillButton(
        text = "Connect as Remote",
        onClick = onClick,
        modifier = modifier.heightIn(min = if (compact) 36.dp else 44.dp),
        icon = Icons.Rounded.SettingsRemote
    )
}

@Composable
fun LauncherLoading(message: String = "Loading…", modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = EmbyDesign.colors.accent,
                strokeWidth = 3.dp,
                modifier = Modifier.size(38.dp)
            )
            Spacer(Modifier.height(14.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary
            )
        }
    }
}

@Composable
fun LauncherErrorState(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String = "Something went wrong",
    icon: ImageVector = Icons.Rounded.Warning
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = EmbyDesign.spacing.xxl, vertical = EmbyDesign.spacing.xxl)
            .padding(bottom = bottomInset + EmbyDesign.spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.xl))
                    .background(EmbyDesign.colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = EmbyDesign.colors.textSecondary,
                    modifier = Modifier.size(34.dp)
                )
            }
            Spacer(Modifier.height(EmbyDesign.spacing.lg))
            Text(title, style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
            Spacer(Modifier.height(EmbyDesign.spacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            if (onRetry != null) {
                Spacer(Modifier.height(EmbyDesign.spacing.lg))
                EmbyPrimaryButton(text = "Try again", onClick = onRetry, icon = Icons.Rounded.Refresh)
            }
        }
    }
}

@Composable
fun LauncherEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.SearchOff,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val bottomInset = LocalEmbyContentBottomInset.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = EmbyDesign.spacing.xxl, vertical = EmbyDesign.spacing.xxl)
            .padding(bottom = bottomInset + EmbyDesign.spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(EmbyDesign.radius.xl))
                    .background(EmbyDesign.colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = EmbyDesign.colors.textSecondary,
                    modifier = Modifier.size(34.dp)
                )
            }
            Spacer(Modifier.height(EmbyDesign.spacing.lg))
            Text(title, style = MaterialTheme.typography.titleMedium, color = EmbyDesign.colors.textPrimary)
            Spacer(Modifier.height(EmbyDesign.spacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = EmbyDesign.colors.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(EmbyDesign.spacing.lg))
                EmbyGlassPillButton(text = actionLabel, onClick = onAction)
            }
        }
    }
}

@Composable
fun InlineErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 6.dp),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = EmbyDesign.colors.error,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                EmbyTextAction(text = "Retry", onClick = onRetry, icon = null)
            }
        }
    }
}

@Composable
fun OfflineBanner(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = EmbyDesign.spacing.screenHorizontal, vertical = 6.dp),
        level = GlassLevel.CONTROL,
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = EmbyDesign.colors.warning,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                EmbyTextAction(text = "Retry", onClick = onRetry, icon = null)
            }
        }
    }
}

@Composable
fun MetaPill(text: String, modifier: Modifier = Modifier, tint: Color = EmbyDesign.colors.accentBright) {
    GlassSurface(
        modifier = modifier,
        level = GlassLevel.PILL,
        shape = RoundedCornerShape(EmbyDesign.radius.xs)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** Gradient used behind bottom navigation / top bars over artwork. */
fun bottomScrimBrush(): Brush = Brush.verticalGradient(
    colors = listOf(
        Color.Transparent,
        Color(0xCC090C0F),
        EmbyDesign.colors.background
    )
)

/** Standard horizontal metadata row used by details pages. */
@Composable
fun MetadataRow(label: String, value: String, modifier: Modifier = Modifier) {
    if (value.isBlank()) return
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textMuted,
            modifier = Modifier.width(112.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Small translucent tag used for genres and metadata chips. */
@Composable
fun GenreChip(text: String, modifier: Modifier = Modifier) {
    EmbyChip(
        label = text,
        selected = false,
        modifier = modifier
    )
}

@Composable
fun RemotePill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    EmbyGlassPillButton(
        text = "Connect as Remote",
        onClick = onClick,
        modifier = modifier,
        icon = Icons.Rounded.SettingsRemote
    )
}

/**
 * Runs [onResume] whenever the host lifecycle resumes after the first resume.
 * Used to refresh home/details data after returning from the player or another activity.
 */
@Composable
fun OnLifecycleResume(onResume: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(onResume)
    DisposableEffect(owner) {
        var seenFirst = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (seenFirst) current() else seenFirst = true
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

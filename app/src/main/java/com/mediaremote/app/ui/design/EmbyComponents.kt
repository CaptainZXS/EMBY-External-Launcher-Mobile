package com.mediaremote.app.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.mediaremote.app.R
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel

/**
 * Bottom inset reserved by the scaffold so floating navigation and the Shorts
 * FAB never cover scrollable content. Screens read this for their list
 * `contentPadding` instead of hard-coding arbitrary bottom padding.
 */
val LocalEmbyContentBottomInset = staticCompositionLocalOf { 0.dp }

/** Horizontal screen padding token as a convenience. */
@Composable
fun screenHorizontalPadding(): Dp = EmbyDesign.spacing.screenHorizontal

// ---------------------------------------------------------------------------
// Glass-matte + matte surfaces
// ---------------------------------------------------------------------------

/**
 * Glass-matte surface used for navigation bars, floating actions, toolbars,
 * dialogs and selected controls. Renders layered translucent dark tint, a soft
 * top highlight, hairline edge and gentle shadow. Backdrop blur is not exposed
 * by Compose 1.6, so this translucent layered treatment is the graceful
 * fallback defined by the design engine's glass tokens.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    level: GlassLevel = GlassLevel.PANEL,
    shape: Shape = RoundedCornerShape(EmbyDesign.radius.lg),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    borderColor: Color? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val spec = EmbyDesign.glass(level)
    val highlight = Brush.horizontalGradient(
        listOf(Color.Transparent, spec.highlight, Color.Transparent)
    )
    val shapeModifier = Modifier
        .then(modifier)
        .shadow(
            elevation = spec.elevationDp.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black,
            spotColor = Color.Black
        )
        .clip(shape)
        .background(Brush.verticalGradient(listOf(spec.topTint, spec.bottomTint)))
        .border(
            width = if (borderColor != null) 1.5.dp else 1.dp,
            color = borderColor ?: spec.border,
            shape = shape
        )
        .then(
            if (onClick != null) {
                if (interactionSource != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClickLabel = onClickLabel,
                        role = Role.Button,
                        onClick = onClick
                    )
                } else {
                    Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                }
            } else {
                Modifier
            }
        )
        .drawWithContent {
            drawContent()
            // Soft top highlight drawn without affecting measurement, so a
            // surface without an explicit width stays wrap-content instead of
            // expanding to the full available width.
            drawRect(
                brush = highlight,
                topLeft = Offset.Zero,
                size = Size(size.width, 1.dp.toPx())
            )
        }
    Box(modifier = shapeModifier) {
        Box(
            modifier = Modifier.padding(contentPadding),
            content = { content() }
        )
    }
}

/** Opaque matte surface used for content cards and grouped settings rows. */
@Composable
fun MatteCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(EmbyDesign.radius.lg),
    color: Color = EmbyDesign.colors.surface,
    borderColor: Color = EmbyDesign.colors.borderSubtle,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
    ) {
        Box(
            modifier = Modifier.padding(contentPadding),
            content = { content() }
        )
    }
}

// ---------------------------------------------------------------------------
// Buttons, chips and compact controls
// ---------------------------------------------------------------------------

@Composable
fun EmbyPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.heightIn(min = if (compact) 38.dp else 44.dp),
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = EmbyDesign.colors.accent,
            contentColor = EmbyDesign.colors.onAccent,
            disabledContainerColor = EmbyDesign.states.disabledContainer,
            disabledContentColor = EmbyDesign.states.disabledContent
        ),
        contentPadding = PaddingValues(
            horizontal = if (compact) 12.dp else 16.dp,
            vertical = 0.dp
        )
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = EmbyDesign.colors.onAccent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EmbySecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = if (compact) 38.dp else 44.dp),
        shape = RoundedCornerShape(EmbyDesign.radius.md),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = EmbyDesign.colors.textPrimary,
            disabledContentColor = EmbyDesign.states.disabledContent
        ),
        border = BorderStroke(
            1.dp,
            if (enabled) EmbyDesign.colors.border else EmbyDesign.colors.borderSubtle
        ),
        contentPadding = PaddingValues(
            horizontal = if (compact) 12.dp else 16.dp,
            vertical = 0.dp
        )
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp),
                tint = if (enabled) EmbyDesign.colors.textSecondary else EmbyDesign.states.disabledContent
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EmbyGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = EmbyDesign.colors.accentBright
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 40.dp),
        shape = RoundedCornerShape(EmbyDesign.radius.sm),
        colors = ButtonDefaults.textButtonColors(
            contentColor = color,
            disabledContentColor = EmbyDesign.states.disabledContent
        ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Icon-only control. Uses a glass-matte circular container by default and
 * always keeps a comfortable touch target with a themed disabled/pressed look.
 */
@Composable
fun EmbyIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = EmbyDesign.colors.textPrimary,
    enabled: Boolean = true,
    glass: Boolean = true,
    size: Dp = 42.dp,
    iconSize: Dp = 21.dp
) {
    val alpha = if (enabled) 1f else 0.45f
    val spec = EmbyDesign.glass(GlassLevel.CONTROL)
    val base = modifier
        .size(size)
        .clip(CircleShape)
        .then(
            if (glass) {
                Modifier
                    .background(Brush.verticalGradient(listOf(spec.topTint, spec.bottomTint)))
                    .border(1.dp, EmbyDesign.colors.borderSubtle.copy(alpha = 0.7f), CircleShape)
            } else {
                Modifier
            }
        )
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { this.contentDescription = contentDescription; role = Role.Button }
    Box(modifier = base, contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = alpha),
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Rounded glass-matte pill button (used for contextual/segmented actions). */
@Composable
fun EmbyGlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    tint: Color = if (selected) EmbyDesign.colors.accentBright else EmbyDesign.colors.textPrimary
) {
    val spec = EmbyDesign.glass(GlassLevel.PILL)
    val background = if (selected) {
        Brush.verticalGradient(
            listOf(
                EmbyDesign.colors.accent.copy(alpha = 0.24f),
                EmbyDesign.colors.accent.copy(alpha = 0.12f)
            )
        )
    } else {
        Brush.verticalGradient(listOf(spec.topTint, spec.bottomTint))
    }
    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(EmbyDesign.radius.pill))
            .background(background)
            .border(
                1.dp,
                if (selected) EmbyDesign.colors.accent.copy(alpha = 0.55f) else spec.border,
                RoundedCornerShape(EmbyDesign.radius.pill)
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint.copy(alpha = if (enabled) 1f else 0.4f),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = tint.copy(alpha = if (enabled) 1f else 0.4f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Selectable pill chip used for sizes, presets, filters and segmented choices. */
@Composable
fun EmbyChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val background by animateColorAsState(
        targetValue = if (selected) EmbyDesign.colors.accent else EmbyDesign.colors.surfaceElevated,
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "embyChipBackground"
    )
    val content by animateColorAsState(
        targetValue = when {
            !enabled -> EmbyDesign.states.disabledContent
            selected -> EmbyDesign.colors.onAccent
            else -> EmbyDesign.colors.textSecondary
        },
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "embyChipContent"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(EmbyDesign.radius.pill))
            .background(background)
            .border(
                1.dp,
                if (selected) EmbyDesign.colors.accent else EmbyDesign.colors.borderSubtle,
                RoundedCornerShape(EmbyDesign.radius.pill)
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Compact translucent metadata pill used over artwork/media. */
@Composable
fun MediaPill(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = EmbyDesign.colors.textOnMedia,
    background: Color = Color(0x99000000)
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(EmbyDesign.radius.xs))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Section heading with optional supporting line and trailing action. */
@Composable
fun EmbySectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = EmbyDesign.spacing.screenHorizontal),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** Subtle uppercase overline used for settings groups and sidebar sections. */
@Composable
fun EmbyOverline(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = EmbyDesign.editorial.overlineTracking),
        color = EmbyDesign.colors.textMuted,
        modifier = modifier
    )
}

// ---------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------

/**
 * Compact top bar. Deliberately carries no global search icon: search lives in
 * the contextual library toolbar and the sidebar holds profile + Remote.
 */
@Composable
fun EmbyTopBar(
    title: String,
    modifier: Modifier = Modifier,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
    userInitial: String = "",
    isHome: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val spec = EmbyDesign.glass(GlassLevel.HEADER)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(spec.topTint, spec.bottomTint)))
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(EmbyDesign.sizes.topBarHeight)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when {
                showBack && onBack != null -> {
                    EmbyIconButton(
                        icon = Icons.Rounded.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                        glass = false,
                        size = 44.dp
                    )
                    Spacer(Modifier.width(2.dp))
                }
                onMenu != null -> {
                    MenuAvatarButton(initial = userInitial, onClick = onMenu)
                    Spacer(Modifier.width(2.dp))
                }
                else -> Spacer(Modifier.width(10.dp))
            }
            if (isHome && !showBack) {
                BrandMark(size = 26.dp)
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = if (isHome) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = EmbyDesign.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            actions()
            Spacer(Modifier.width(4.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            EmbyDesign.colors.borderSubtle,
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
fun MenuAvatarButton(initial: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val spec = EmbyDesign.glass(GlassLevel.CONTROL)
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(spec.topTint, spec.bottomTint)))
            .border(1.dp, EmbyDesign.colors.accent.copy(alpha = 0.42f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Open menu and profile"; role = Role.Button },
        contentAlignment = Alignment.Center
    ) {
        val letter = initial.trim().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        if (letter.isNotEmpty()) {
            Text(
                text = letter,
                style = MaterialTheme.typography.titleSmall,
                color = EmbyDesign.colors.accentBright,
                fontWeight = FontWeight.Bold
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = EmbyDesign.colors.accentBright,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(EmbyDesign.colors.accent),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = EmbyDesign.colors.onAccent,
            modifier = Modifier.size(size * 0.68f)
        )
    }
}

// ---------------------------------------------------------------------------
// Floating navigation bar + Shorts FAB
// ---------------------------------------------------------------------------

data class EmbyNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val route: String,
    val selected: Boolean
)

/**
 * Compact floating bottom navigation bar. Glass-matte, rounded, data-driven;
 * Emby green marks the selected destination. Home → Libraries → Settings by
 * default, with user-added library shortcuts.
 */
@Composable
fun EmbyFloatingNavBar(
    items: List<EmbyNavItem>,
    onSelect: (EmbyNavItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    GlassSurface(
        modifier = modifier
            .widthIn(max = EmbyDesign.sizes.bottomNavMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        level = GlassLevel.NAVIGATION,
        shape = RoundedCornerShape(EmbyDesign.radius.xl)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 5.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items.forEach { item ->
                NavBarItem(item = item, onClick = { onSelect(item) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun NavBarItem(
    item: EmbyNavItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (item.selected) EmbyDesign.colors.accentBright else EmbyDesign.colors.textSecondary,
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "navItemColor"
    )
    val containerColor by animateColorAsState(
        targetValue = if (item.selected) EmbyDesign.colors.accent.copy(alpha = 0.15f) else Color.Transparent,
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "navItemContainer"
    )
    Column(
        modifier = modifier
            .heightIn(min = EmbyDesign.sizes.bottomNavItemHeight)
            .clip(RoundedCornerShape(EmbyDesign.radius.lg))
            .background(containerColor)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                selected = item.selected
                role = Role.Tab
                contentDescription = item.label
            }
            .padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact floating HUD button for a Shorts mode. Each button is its own
 * glass-matte pill with an icon, short label and small status dot; there is no
 * shared full-width bar or background container.
 */
@Composable
fun FloatingShortsButton(
    iconRes: Int,
    label: String,
    contentDescription: String,
    active: Boolean,
    indicatorActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.95f
            hovered -> 1.02f
            else -> 1f
        },
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "shortsHudScale"
    )
    val activeBorder by animateColorAsState(
        targetValue = when {
            active -> EmbyDesign.colors.accent.copy(alpha = 0.80f)
            hovered -> EmbyDesign.colors.accent.copy(alpha = 0.45f)
            else -> Color.Transparent
        },
        animationSpec = tween(EmbyDesign.motion.fastMs),
        label = "shortsHudBorder"
    )
    GlassSurface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                selected = active
            },
        level = GlassLevel.FAB,
        shape = RoundedCornerShape(EmbyDesign.radius.pill),
        onClick = onClick,
        onClickLabel = contentDescription,
        borderColor = if (active || hovered) activeBorder else null,
        interactionSource = interactionSource
    ) {
        Row(
            modifier = Modifier
                .height(40.dp)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (active) EmbyDesign.colors.accentBright else EmbyDesign.colors.accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) EmbyDesign.colors.accentBright else EmbyDesign.colors.textPrimary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(7.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            active -> EmbyDesign.colors.accentBright
                            indicatorActive -> EmbyDesign.colors.accent
                            else -> EmbyDesign.colors.textMuted.copy(alpha = 0.55f)
                        }
                    )
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Sidebar (profile + Remote)
// ---------------------------------------------------------------------------

/**
 * Minimal sidebar content: brand header, authenticated user profile entry and
 * the independent Remote Control entry. No global search, no clutter.
 */
@Composable
fun EmbySidebarContent(
    userName: String,
    serverName: String,
    serverUrl: String,
    onOpenProfile: () -> Unit,
    onOpenRemote: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(304.dp)
            .background(
                Brush.verticalGradient(
                    listOf(
                        EmbyDesign.colors.surface,
                        EmbyDesign.colors.backgroundDeep
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandMark(size = 34.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "EMBY",
                        style = MaterialTheme.typography.titleMedium,
                        color = EmbyDesign.colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "External Launcher",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmbyDesign.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            EmbyOverline("Account")
            Spacer(Modifier.height(8.dp))
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                level = GlassLevel.PANEL,
                shape = RoundedCornerShape(EmbyDesign.radius.lg),
                onClick = onOpenProfile,
                onClickLabel = "View profile"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProfileAvatar(name = userName, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = userName.ifBlank { "Emby user" },
                            style = MaterialTheme.typography.titleSmall,
                            color = EmbyDesign.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = serverName.ifBlank { serverUrl },
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = EmbyDesign.colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            EmbyOverline("Tools")
            Spacer(Modifier.height(8.dp))
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                level = GlassLevel.PANEL,
                shape = RoundedCornerShape(EmbyDesign.radius.lg),
                onClick = onOpenRemote,
                onClickLabel = "Connect as Remote"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(EmbyDesign.radius.md))
                            .background(EmbyDesign.colors.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsRemote,
                            contentDescription = null,
                            tint = EmbyDesign.colors.accentBright,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Remote Control",
                            style = MaterialTheme.typography.titleSmall,
                            color = EmbyDesign.colors.textPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Pair with your Windows launcher PIN",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = EmbyDesign.colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "Remote Control works independently of your Emby account.",
                style = MaterialTheme.typography.bodySmall,
                color = EmbyDesign.colors.textMuted,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .align(Alignment.CenterEnd)
                .background(EmbyDesign.colors.borderSubtle)
        )
    }
}

@Composable
fun ProfileAvatar(name: String, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(EmbyDesign.colors.accentSoft)
            .border(1.dp, EmbyDesign.colors.accent.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val letter = name.trim().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        if (letter.isEmpty()) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = EmbyDesign.colors.accentBright,
                modifier = Modifier.size(size * 0.5f)
            )
        } else {
            Text(
                text = letter,
                style = MaterialTheme.typography.titleMedium,
                color = EmbyDesign.colors.accentBright,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Profile dialog
// ---------------------------------------------------------------------------

@Composable
fun EmbyProfileDialog(
    userName: String,
    serverName: String,
    serverVersion: String,
    serverUrl: String,
    onDismiss: () -> Unit,
    onManageAccount: () -> Unit,
    onSignOut: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            level = GlassLevel.DIALOG,
            shape = RoundedCornerShape(EmbyDesign.radius.xxl)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(name = userName, size = 52.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = userName.ifBlank { "Emby user" },
                            style = MaterialTheme.typography.titleLarge,
                            color = EmbyDesign.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Emby account",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmbyDesign.colors.textMuted
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    level = GlassLevel.CONTROL,
                    shape = RoundedCornerShape(EmbyDesign.radius.md),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Column {
                        ProfileInfoLine("Server", serverName.ifBlank { serverUrl })
                        if (serverVersion.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            ProfileInfoLine("Version", serverVersion)
                        }
                        Spacer(Modifier.height(6.dp))
                        ProfileInfoLine("Address", serverUrl)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EmbySecondaryButton(
                        text = "Manage account",
                        onClick = onManageAccount,
                        modifier = Modifier.weight(1f),
                        compact = true
                    )
                    EmbyPrimaryButton(
                        text = "Log out",
                        onClick = onSignOut,
                        modifier = Modifier.weight(1f),
                        compact = true
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Logging out clears this device's saved Emby session. Your layout and remote settings stay saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = EmbyDesign.colors.textMuted,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ProfileInfoLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textMuted,
            modifier = Modifier.width(64.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = EmbyDesign.colors.textPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

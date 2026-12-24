package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mediaremote.app.remote.controller.RemoteNotice
import com.mediaremote.app.remote.controller.RemoteStatus
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.design.MatteCard
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

@Composable
internal fun RemoteStatusBadge(status: RemoteStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (label, color) = when (status) {
        RemoteStatus.CONNECTED -> "Connected" to C.accentBright
        RemoteStatus.CONNECTING, RemoteStatus.AUTHENTICATING -> "Connecting" to C.warning
        RemoteStatus.RECONNECTING, RemoteStatus.DISCOVERING -> "Searching" to C.info
        RemoteStatus.ERROR -> "Needs attention" to C.error
        RemoteStatus.OFFLINE -> "Offline" to C.textMuted
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(R.pill))
            .background(C.surfaceElevated)
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(R.pill))
            .clickable(onClick = onClick)
            .padding(horizontal = S.md, vertical = S.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.sm)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(color)
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
internal fun RemoteSectionCard(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        level = GlassLevel.PANEL,
        shape = RoundedCornerShape(R.lg),
        contentPadding = PaddingValues(S.lg)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(S.md)) {
            Column {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = C.textPrimary
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = C.textMuted)
                }
            }
            content()
        }
    }
}

@Composable
internal fun RemoteActionButton(
    label: String,
    shortcut: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    minHeight: Dp = 52.dp,
    hapticFeedback: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(R.md)
    val background = when {
        !enabled -> EmbyDesign.states.disabledContainer
        emphasized -> C.accent
        else -> C.surfaceElevated
    }
    val foreground = when {
        !enabled -> C.textMuted
        emphasized -> C.onAccent
        else -> C.textPrimary
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (emphasized) C.accentBright.copy(alpha = 0.5f) else C.borderSubtle, shape)
            .clickable(enabled = enabled) {
                if (hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .height(minHeight)
            .padding(horizontal = S.sm, vertical = S.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(S.xxs))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!shortcut.isNullOrBlank()) {
            Text(
                shortcut,
                style = MaterialTheme.typography.labelSmall,
                color = if (emphasized) C.onAccent.copy(alpha = 0.8f) else C.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RemoteSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    displayValue: String,
    onValueChange: (Float) -> Unit,
    hint: String? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(S.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = C.textPrimary, modifier = Modifier.weight(1f))
            Text(displayValue, style = MaterialTheme.typography.labelLarge, color = C.accentBright)
        }
        Slider(
            value = value,
            valueRange = valueRange,
            onValueChange = onValueChange,
            colors = SliderDefaults.colors(
                thumbColor = C.accentBright,
                activeTrackColor = C.accent,
                inactiveTrackColor = C.border
            )
        )
        if (!hint.isNullOrBlank()) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = C.textMuted)
        }
    }
}

@Composable
internal fun RemoteToggleRow(
    title: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.md)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = C.textPrimary)
            if (!description.isNullOrBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = C.textMuted)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = C.onAccent,
                checkedTrackColor = C.accent,
                uncheckedThumbColor = C.textMuted,
                uncheckedTrackColor = C.surfaceHigh
            )
        )
    }
}

@Composable
internal fun RemoteChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(R.sm)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) C.accentSoft else C.surfaceElevated)
            .border(1.dp, if (selected) C.accent else C.borderSubtle, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = S.md, vertical = S.sm),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) C.accentBright else C.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
internal fun RemoteInfoBanner(
    text: String,
    isError: Boolean = false,
    modifier: Modifier = Modifier
) {
    val tint = if (isError) C.error else C.info
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(R.md))
            .background(if (isError) C.error.copy(alpha = 0.10f) else C.info.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(R.md))
            .padding(S.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.sm)
    ) {
        Icon(
            if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = C.textPrimary)
    }
}

@Composable
internal fun RemoteToast(
    notice: RemoteNotice,
    modifier: Modifier = Modifier
) {
    val tint = if (notice.isError) C.error else C.accentBright
    MatteCard(
        modifier = modifier,
        shape = RoundedCornerShape(R.md),
        color = C.surfaceHigh,
        borderColor = tint.copy(alpha = 0.5f),
        contentPadding = PaddingValues(S.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            Icon(
                if (notice.isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                notice.message,
                style = MaterialTheme.typography.bodySmall,
                color = C.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

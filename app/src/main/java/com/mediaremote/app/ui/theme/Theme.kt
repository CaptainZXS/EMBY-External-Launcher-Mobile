package com.mediaremote.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Backwards-compatible colour aliases pointing at [EmbyDesign.colors].
 *
 * Existing screens reference `LauncherColors.*`; keeping these aliases means
 * every one of them is driven by the same centralized design engine instead of
 * maintaining a second palette. New code should prefer [EmbyDesign] directly or
 * the shared components in `com.mediaremote.app.ui.design`.
 */
object LauncherColors {
    val Background: Color get() = EmbyDesign.colors.background
    val BackgroundElevated: Color get() = EmbyDesign.colors.backgroundElevated
    val Surface: Color get() = EmbyDesign.colors.surface
    val SurfaceElevated: Color get() = EmbyDesign.colors.surfaceElevated
    val Border: Color get() = EmbyDesign.colors.border
    val Accent: Color get() = EmbyDesign.colors.accent
    val AccentBright: Color get() = EmbyDesign.colors.accentBright
    val AccentDim: Color get() = EmbyDesign.colors.accentDeep
    val AccentBlue: Color get() = EmbyDesign.colors.info
    val TextPrimary: Color get() = EmbyDesign.colors.textPrimary
    val TextSecondary: Color get() = EmbyDesign.colors.textSecondary
    val TextMuted: Color get() = EmbyDesign.colors.textMuted
    val Error: Color get() = EmbyDesign.colors.error
    val Warning: Color get() = EmbyDesign.colors.warning
    val Scrim: Color get() = EmbyDesign.colors.scrim
    val OnAccent: Color get() = EmbyDesign.colors.onAccent
}

@Composable
fun EmbyLauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EmbyDesign.colorScheme,
        typography = EmbyDesign.typography,
        shapes = EmbyDesign.shapes,
        content = content
    )
}

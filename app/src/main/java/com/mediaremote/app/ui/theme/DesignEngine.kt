package com.mediaremote.app.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * EMBY External Launcher — Premium Design Engine.
 *
 * Single source of truth for the application's visual identity: Emby-inspired
 * palette, dark surfaces, typography hierarchy, spacing, radii, glass-matte
 * tokens, motion, artwork presentation and component states. Every screen and
 * shared component consumes these tokens (or the wrappers built on them), so a
 * change here reflects consistently across the whole application.
 *
 * The engine is pure Kotlin/Compose (no Android framework types), which keeps
 * token rules unit-testable on the JVM.
 */
@Immutable
data class EmbyColors(
    // Deep charcoal / near-black backgrounds.
    val background: Color,
    val backgroundDeep: Color,
    val backgroundElevated: Color,
    // Matte surfaces.
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHigh: Color,
    val surfaceSunken: Color,
    // Lines.
    val border: Color,
    val borderSubtle: Color,
    val divider: Color,
    // Authentic Emby green accent family.
    val accent: Color,
    val accentBright: Color,
    val accentDeep: Color,
    val accentSoft: Color,
    val onAccent: Color,
    // Typography.
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textOnMedia: Color,
    val textOnMediaMuted: Color,
    // Semantic.
    val error: Color,
    val warning: Color,
    val info: Color,
    // Overlays.
    val scrim: Color,
    val overlay: Color,
    val glassHighlight: Color,
    // General video player surface and monochrome control tokens (reference design).
    val playerGradientStart: Color,
    val playerGradientEnd: Color,
    val playerControl: Color,
    val playerControlDim: Color,
    val playerTrackRemaining: Color
)

/** Glass-matte intensity presets. Stronger separation only where readability needs it. */
enum class GlassLevel {
    NAVIGATION,
    FAB,
    PANEL,
    DIALOG,
    CONTROL,
    HEADER,
    PILL
}

/**
 * Glass-matte surface specification. Compose (1.6) exposes no backdrop-blur
 * modifier, so the engine renders a layered translucent dark surface with a
 * soft top highlight, hairline edge and shadow — the documented graceful
 * fallback. [blurRadiusDp] is retained so a platform backdrop-blur pass (or a
 * future library) can consume the same tokens without touching screens.
 */
@Immutable
data class GlassSpec(
    val level: GlassLevel,
    val topTint: Color,
    val bottomTint: Color,
    val border: Color,
    val highlight: Color,
    val blurRadiusDp: Int,
    val elevationDp: Int
)

@Immutable
data class EmbySpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,
    val xxl: Dp = 24.dp,
    val xxxl: Dp = 32.dp,
    val screenHorizontal: Dp = 16.dp,
    val sectionGap: Dp = 18.dp,
    val cardGap: Dp = 12.dp,
    val captionGap: Dp = 6.dp
)

@Immutable
data class EmbyRadius(
    val xs: Dp = 8.dp,
    val sm: Dp = 10.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,
    val xxl: Dp = 26.dp,
    val poster: Dp = 12.dp,
    val pill: Dp = 100.dp
)

@Immutable
data class EmbySizes(
    val topBarHeight: Dp = 52.dp,
    val bottomNavHeight: Dp = 58.dp,
    val bottomNavItemHeight: Dp = 48.dp,
    val bottomNavPadding: Dp = 5.dp,
    val bottomNavBottomGap: Dp = 10.dp,
    val bottomNavMaxWidth: Dp = 352.dp,
    val fabSize: Dp = 52.dp,
    val minTouchTarget: Dp = 48.dp,
    val iconSmall: Dp = 18.dp,
    val iconMedium: Dp = 22.dp,
    val iconLarge: Dp = 26.dp,
    val avatar: Dp = 34.dp,
    val buttonHeight: Dp = 44.dp,
    val compactButtonHeight: Dp = 40.dp,
    val heroHeightPhone: Dp = 236.dp,
    val heroHeightTablet: Dp = 320.dp,
    val posterGridMin: Dp = 104.dp,
    val posterGridSmall: Dp = 86.dp,
    val posterGridLarge: Dp = 128.dp,
    val posterGridExtraLarge: Dp = 152.dp
)

@Immutable
data class EmbyElevation(
    val none: Dp = 0.dp,
    val low: Dp = 2.dp,
    val medium: Dp = 6.dp,
    val high: Dp = 12.dp,
    val overlay: Dp = 18.dp
)

@Immutable
data class EmbyStateTokens(
    val selectedContainer: Color,
    val selectedContent: Color,
    val pressedOverlay: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
    val focusRing: Color,
    val loadingTrack: Color
)

@Immutable
data class EmbyMotion(
    val fastMs: Int = 120,
    val standardMs: Int = 200,
    val slowMs: Int = 300,
    val standardEasing: androidx.compose.animation.core.Easing = FastOutSlowInEasing,
    val linearEasing: androidx.compose.animation.core.Easing = LinearEasing
)

/** Artwork presentation tokens shared by cards, carousels and detail heroes. */
@Immutable
data class EmbyArtworkTokens(
    val posterAspect: Float = 2f / 3f,
    val landscapeAspect: Float = 16f / 9f,
    val squareAspect: Float = 1f,
    val heroAspect: Float = 16f / 9f,
    val cardShape: Dp = 12.dp,
    val imageMaxWidthSmall: Int = 320,
    val imageMaxWidthMedium: Int = 480,
    val imageMaxWidthLarge: Int = 720,
    val imageMaxWidthExtraLarge: Int = 1080,
    val progressHeight: Dp = 4.dp
)

@Immutable
data class EmbyEditorial(
    val headlineTracking: TextUnit = (-0.4).sp,
    val titleTracking: TextUnit = (-0.2).sp,
    val overlineTracking: TextUnit = 1.2.sp
)

/** Central design token object. */
object EmbyDesign {
    val colors: EmbyColors = EmbyColors(
        background = Color(0xFF090C0F),
        backgroundDeep = Color(0xFF05070A),
        backgroundElevated = Color(0xFF0D1217),
        surface = Color(0xFF10161C),
        surfaceElevated = Color(0xFF161E26),
        surfaceHigh = Color(0xFF1C2631),
        surfaceSunken = Color(0xFF0A0F14),
        border = Color(0xFF26323E),
        borderSubtle = Color(0xFF1A232C),
        divider = Color(0xFF1E2832),
        // Authentic Emby green (#52B54B) with restrained supporting shades.
        accent = Color(0xFF52B54B),
        accentBright = Color(0xFF77D46F),
        accentDeep = Color(0xFF358A33),
        accentSoft = Color(0x1F52B54B),
        onAccent = Color(0xFF05130A),
        textPrimary = Color(0xFFF2F5F7),
        textSecondary = Color(0xFFAFBAC5),
        textMuted = Color(0xFF8A97A4),
        textOnMedia = Color(0xFFFFFFFF),
        textOnMediaMuted = Color(0xFFD6DEE6),
        error = Color(0xFFFF6B6B),
        warning = Color(0xFFF2B45C),
        info = Color(0xFF7FB6E8),
        scrim = Color(0xFF000000),
        overlay = Color(0x99000000),
        glassHighlight = Color(0x1FFFFFFF),
        playerGradientStart = Color(0xFF5E8A85),
        playerGradientEnd = Color(0xFF3A6E80),
        playerControl = Color(0xFFFFFFFF),
        playerControlDim = Color(0x99FFFFFF),
        playerTrackRemaining = Color(0x4DFFFFFF)
    )

    val spacing: EmbySpacing = EmbySpacing()
    val radius: EmbyRadius = EmbyRadius()
    val sizes: EmbySizes = EmbySizes()
    val elevation: EmbyElevation = EmbyElevation()
    val motion: EmbyMotion = EmbyMotion()
    val artwork: EmbyArtworkTokens = EmbyArtworkTokens()
    val editorial: EmbyEditorial = EmbyEditorial()

    val states: EmbyStateTokens = EmbyStateTokens(
        selectedContainer = colors.accentSoft,
        selectedContent = colors.accentBright,
        pressedOverlay = Color(0x1FFFFFFF),
        disabledContainer = Color(0xFF141B22),
        disabledContent = Color(0xFF56626E),
        focusRing = colors.accentBright,
        loadingTrack = Color(0xFF1E2832)
    )

    /** Glass-matte surface specs (translucent fallback + reserved blur radius). */
    private val glassSpecs: Map<GlassLevel, GlassSpec> = mapOf(
        GlassLevel.NAVIGATION to GlassSpec(
            level = GlassLevel.NAVIGATION,
            topTint = Color(0xE0141B22),
            bottomTint = Color(0xE80B1015),
            border = Color(0x26FFFFFF),
            highlight = Color(0x24FFFFFF),
            blurRadiusDp = 24,
            elevationDp = 10
        ),
        GlassLevel.FAB to GlassSpec(
            level = GlassLevel.FAB,
            topTint = Color(0xE61A232C),
            bottomTint = Color(0xE610161D),
            border = Color(0x2BFFFFFF),
            highlight = Color(0x2AFFFFFF),
            blurRadiusDp = 20,
            elevationDp = 8
        ),
        GlassLevel.PANEL to GlassSpec(
            level = GlassLevel.PANEL,
            topTint = Color(0xCC131A21),
            bottomTint = Color(0xD90C1218),
            border = Color(0x1FFFFFFF),
            highlight = Color(0x1AFFFFFF),
            blurRadiusDp = 18,
            elevationDp = 6
        ),
        GlassLevel.DIALOG to GlassSpec(
            level = GlassLevel.DIALOG,
            topTint = Color(0xF2141B22),
            bottomTint = Color(0xF20B1016),
            border = Color(0x26FFFFFF),
            highlight = Color(0x22FFFFFF),
            blurRadiusDp = 22,
            elevationDp = 16
        ),
        GlassLevel.CONTROL to GlassSpec(
            level = GlassLevel.CONTROL,
            topTint = Color(0xB3131A21),
            bottomTint = Color(0xB30A1016),
            border = Color(0x1FFFFFFF),
            highlight = Color(0x18FFFFFF),
            blurRadiusDp = 12,
            elevationDp = 2
        ),
        GlassLevel.HEADER to GlassSpec(
            level = GlassLevel.HEADER,
            topTint = Color(0xCC0C1117),
            bottomTint = Color(0x80090C0F),
            border = Color(0x14000000),
            highlight = Color(0x14FFFFFF),
            blurRadiusDp = 16,
            elevationDp = 0
        ),
        GlassLevel.PILL to GlassSpec(
            level = GlassLevel.PILL,
            topTint = Color(0xB8141B22),
            bottomTint = Color(0xB80B1015),
            border = Color(0x24FFFFFF),
            highlight = Color(0x20FFFFFF),
            blurRadiusDp = 14,
            elevationDp = 3
        )
    )

    fun glass(level: GlassLevel): GlassSpec = glassSpecs[level] ?: glassSpecs.getValue(GlassLevel.PANEL)

    val glassLevels: List<GlassLevel> get() = GlassLevel.values().toList()

    /** Runtime fallback flag: backdrop blur is not available in Compose 1.6. */
    val supportsBackdropBlur: Boolean = false

    val shapes: Shapes = Shapes(
        extraSmall = RoundedCornerShape(radius.xs),
        small = RoundedCornerShape(radius.sm),
        medium = RoundedCornerShape(radius.md),
        large = RoundedCornerShape(radius.lg),
        extraLarge = RoundedCornerShape(radius.xl)
    )

    val typography: Typography = Typography(
        displayLarge = TextStyle(
            fontWeight = FontWeight.Bold,
            fontSize = 36.sp,
            lineHeight = 42.sp,
            letterSpacing = editorial.headlineTracking,
            color = colors.textPrimary
        ),
        displayMedium = TextStyle(
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            letterSpacing = editorial.headlineTracking,
            color = colors.textPrimary
        ),
        displaySmall = TextStyle(
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = editorial.headlineTracking,
            color = colors.textPrimary
        ),
        headlineLarge = TextStyle(
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            letterSpacing = editorial.titleTracking,
            color = colors.textPrimary
        ),
        headlineMedium = TextStyle(
            fontWeight = FontWeight.Bold,
            fontSize = 23.sp,
            lineHeight = 29.sp,
            letterSpacing = editorial.titleTracking,
            color = colors.textPrimary
        ),
        headlineSmall = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            letterSpacing = editorial.titleTracking,
            color = colors.textPrimary
        ),
        titleLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            lineHeight = 25.sp,
            color = colors.textPrimary
        ),
        titleMedium = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            color = colors.textPrimary
        ),
        titleSmall = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            color = colors.textPrimary
        ),
        bodyLarge = TextStyle(
            fontSize = 15.sp,
            lineHeight = 22.sp,
            color = colors.textPrimary
        ),
        bodyMedium = TextStyle(
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = colors.textSecondary
        ),
        bodySmall = TextStyle(
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = colors.textSecondary
        ),
        labelLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            letterSpacing = 0.2.sp
        ),
        labelMedium = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.3.sp
        ),
        labelSmall = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.4.sp
        )
    )

    val colorScheme: ColorScheme = darkColorScheme(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.accentDeep,
        onPrimaryContainer = colors.textPrimary,
        secondary = colors.info,
        onSecondary = Color(0xFF04101F),
        tertiary = colors.warning,
        onTertiary = Color(0xFF2A1A05),
        background = colors.background,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.surfaceElevated,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.border,
        outlineVariant = colors.borderSubtle,
        error = colors.error,
        onError = Color(0xFF2B0505),
        scrim = colors.scrim,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surfaceElevated,
        surfaceContainerHighest = colors.surfaceHigh
    )

    /** Compose accent line used by surfaces and dividers. */
    val hairlineHighlight: Color get() = colors.glassHighlight
}

/**
 * Convenience accessors for spacing Dp values that are derived from the
 * navigation bar geometry so floating controls never cover content.
 */
object EmbyInsets {
    /** Bar height plus the gap below it; content reserves this above the navigation-bar inset. */
    val bottomNavReserve: Dp =
        EmbyDesign.sizes.bottomNavHeight + EmbyDesign.sizes.bottomNavBottomGap

    /** Total space to keep clear at the bottom of scrollable content while the bar is shown. */
    val bottomContentReserve: Dp get() = bottomNavReserve
}

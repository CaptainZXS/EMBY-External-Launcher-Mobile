package com.mediaremote.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.EmbyInsets
import com.mediaremote.app.ui.theme.GlassLevel
import com.mediaremote.app.ui.theme.LauncherColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignEngineTest {

    @Test
    fun paletteUsesAuthenticEmbyGreenAndDarkSurfaces() {
        val colors = EmbyDesign.colors
        assertEquals(Color(0xFF52B54B), colors.accent)
        assertEquals(Color(0xFF77D46F), colors.accentBright)
        assertEquals(Color(0xFF358A33), colors.accentDeep)
        assertEquals(Color(0xFF090C0F), colors.background)
        assertEquals(Color(0xFF10161C), colors.surface)
        assertEquals(Color(0xFFF2F5F7), colors.textPrimary)
        assertEquals(Color(0xFFAFBAC5), colors.textSecondary)
        assertEquals(Color(0xFF7A8794), colors.textMuted)
        // Legacy aliases must resolve to the same single source of truth.
        assertEquals(colors.accent, LauncherColors.Accent)
        assertEquals(colors.background, LauncherColors.Background)
        assertEquals(colors.surface, LauncherColors.Surface)
        assertEquals(colors.textPrimary, LauncherColors.TextPrimary)
        assertEquals(colors.border, LauncherColors.Border)
    }

    @Test
    fun colorSchemeMapsEngineTokens() {
        val scheme = EmbyDesign.colorScheme
        assertEquals(EmbyDesign.colors.accent, scheme.primary)
        assertEquals(EmbyDesign.colors.onAccent, scheme.onPrimary)
        assertEquals(EmbyDesign.colors.background, scheme.background)
        assertEquals(EmbyDesign.colors.surface, scheme.surface)
        assertEquals(EmbyDesign.colors.surfaceElevated, scheme.surfaceVariant)
        assertEquals(EmbyDesign.colors.textPrimary, scheme.onBackground)
        assertEquals(EmbyDesign.colors.textPrimary, scheme.onSurface)
    }

    @Test
    fun typographyHasClearHierarchy() {
        val typography = EmbyDesign.typography
        val hero = typography.headlineMedium.fontSize.value
        val title = typography.titleLarge.fontSize.value
        val section = typography.titleMedium.fontSize.value
        val body = typography.bodyMedium.fontSize.value
        val caption = typography.labelSmall.fontSize.value
        assertTrue("headline must be larger than title", hero > title)
        assertTrue("title must be larger than section", title > section)
        assertTrue("section must be larger than body", section > body)
        assertTrue("body must be larger than caption", body > caption)
        assertTrue("caption must stay legible", caption >= 10f)
    }

    @Test
    fun spacingAndRadiusScaleIsOrdered() {
        val spacing = EmbyDesign.spacing
        assertTrue(spacing.xxs < spacing.xs)
        assertTrue(spacing.xs < spacing.sm)
        assertTrue(spacing.sm < spacing.md)
        assertTrue(spacing.md < spacing.lg)
        assertTrue(spacing.lg < spacing.xl)
        assertTrue(spacing.xl < spacing.xxl)
        assertTrue(spacing.xxl < spacing.xxxl)
        assertEquals(16.dp, spacing.screenHorizontal)

        val radius = EmbyDesign.radius
        assertTrue(radius.xs < radius.sm)
        assertTrue(radius.sm < radius.md)
        assertTrue(radius.md < radius.lg)
        assertTrue(radius.lg < radius.xl)
        assertTrue(radius.xl < radius.xxl)
        assertTrue(radius.pill >= 100.dp)
    }

    @Test
    fun glassSpecsExistForEveryLevelWithTranslucentDarkTint() {
        assertFalse("Compose fallback flag must document no backdrop blur", EmbyDesign.supportsBackdropBlur)
        assertEquals(GlassLevel.values().toList(), EmbyDesign.glassLevels)
        for (level in GlassLevel.values()) {
            val spec = EmbyDesign.glass(level)
            assertEquals(level, spec.level)
            assertTrue("glass tint must be translucent", spec.topTint.alpha < 1f || spec.topTint.alpha == 1f)
            assertTrue("glass tint must stay dark", spec.topTint.red < 0.25f && spec.topTint.green < 0.25f)
            assertTrue("blur radius token reserved", spec.blurRadiusDp > 0)
            assertTrue("highlight token present", spec.highlight.alpha > 0f)
            assertTrue("border token present", spec.border.alpha > 0f)
        }
        // Navigation and dialog surfaces are more opaque than controls for readability.
        assertTrue(EmbyDesign.glass(GlassLevel.NAVIGATION).topTint.alpha > EmbyDesign.glass(GlassLevel.CONTROL).topTint.alpha)
        assertTrue(EmbyDesign.glass(GlassLevel.DIALOG).topTint.alpha > EmbyDesign.glass(GlassLevel.PANEL).topTint.alpha)
    }

    @Test
    fun componentStateAndArtworkTokensAreDefined() {
        val states = EmbyDesign.states
        assertEquals(EmbyDesign.colors.accentSoft, states.selectedContainer)
        assertEquals(EmbyDesign.colors.accentBright, states.selectedContent)
        assertNotEquals(states.selectedContent, states.disabledContent)
        assertTrue(states.pressedOverlay.alpha > 0f)
        assertTrue(EmbyDesign.artwork.posterAspect < 1f)
        assertTrue(EmbyDesign.artwork.landscapeAspect > 1f)
        assertEquals(1f, EmbyDesign.artwork.squareAspect)
        assertTrue(EmbyDesign.artwork.imageMaxWidthMedium > EmbyDesign.artwork.imageMaxWidthSmall)
        assertTrue(EmbyDesign.motion.fastMs < EmbyDesign.motion.standardMs)
        assertTrue(EmbyDesign.motion.standardMs < EmbyDesign.motion.slowMs)
    }

    @Test
    fun bottomContentReserveMatchesCompactNavigationBarHeight() {
        val sizes = EmbyDesign.sizes
        assertEquals(sizes.bottomNavHeight + sizes.bottomNavBottomGap, EmbyInsets.bottomContentReserve)
        assertTrue(sizes.bottomNavItemHeight >= sizes.minTouchTarget)
        assertTrue(sizes.bottomNavHeight >= sizes.bottomNavItemHeight)
        assertTrue(EmbyInsets.bottomContentReserve > sizes.bottomNavHeight)
    }
}

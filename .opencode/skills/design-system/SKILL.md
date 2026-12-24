---
name: EMBY Android Design System
description: >-
  Project design system contract — EmbyDesign tokens, glass-matte surfaces, Material 3 theming,
  reusable Compose components, Figma variable mapping, and the single-source-of-truth rules that
  keep every screen visually consistent. Use when adding tokens, shared components, themes,
  button/chip/nav styles, or aligning UI with Figma variables.
license: MIT
metadata:
  author: project-local
  source: custom
---

# EMBY Android Design System

The design system is centralized, not duplicated. **Single source of truth:**
`app/src/main/java/com/mediaremote/app/ui/theme/DesignEngine.kt`. **Shared component library:**
`app/src/main/java/com/mediaremote/app/ui/design/EmbyComponents.kt`.

## Architecture of the system

| Layer | File | Responsibility |
| --- | --- | --- |
| Tokens | `ui/theme/DesignEngine.kt` (`EmbyDesign`) | Colors, spacing, radii, sizes, elevation, states, motion, artwork, editorial tracking, glass specs, Material 3 `Typography`/`Shapes` |
| Theme | `EmbyLauncherTheme`, Material 3 `ColorScheme`, legacy `LauncherColors` aliases | Every theme surface delegates to `EmbyDesign`; no competing palettes |
| Primitives | `ui/design/EmbyComponents.kt` | `GlassSurface`, `MatteCard`, `EmbyPrimaryButton`, `EmbySecondaryButton`, `EmbyGhostButton`, `EmbyIconButton`, `EmbyGlassPillButton`, `EmbyChip`, `MediaPill`, `EmbySectionHeader`, `EmbyTextAction`, `EmbyTopBar`, `EmbyFloatingNavBar`, `EmbySidebarContent`, `EmbyProfileDialog` |
| Insets / navigation | `EmbyInsets`, `LocalEmbyContentBottomInset`, `NavCustomization.kt` | Bottom bar height/reserve, dynamic Back slot, saved user ordering and shortcuts (`nav_layout_v1`) |
| Native player / WebView Remote | `PlayerActivity` drawables/colors, `assets/www/` CSS | Mirror the same glass levels and Emby green tokens |

## Token reference (read actual file for current values)

- **Brand accent:** `accent = #52B54B`, `accentBright = #77D46F`, `accentDeep = #358A33`,
  `accentSoft` for selected containers, `onAccent = #05130A`.
- **Surfaces:** `background #090C0F`, `backgroundDeep #05070A`, `surface #10161C`,
  `surfaceElevated #161E26`, `surfaceHigh #1C2631`, `border`, `borderSubtle`, `divider`.
- **Text:** `textPrimary #F2F5F7`, `textSecondary #AFBAC5`, `textMuted #7A8794`,
  `textOnMedia`, `textOnMediaMuted`; semantic `error`, `warning`, `info`.
- **States (`EmbyStateTokens`):** `selectedContainer`, `selectedContent`, `pressedOverlay`,
  `disabledContainer`, `disabledContent`, `focusRing`, `loadingTrack`.
- **Glass levels (`GlassLevel`):** `NAVIGATION`, `FAB`, `PANEL`, `DIALOG`, `CONTROL`, `HEADER`,
  `PILL` → `EmbyDesign.glass(level)` returns `GlassSpec` (top/bottom tint, border, highlight,
  reserved blur radius, elevation). `supportsBackdropBlur = false` on Compose 1.6: layered
  translucent glass is the intended rendering, not a temporary hack.
- **Motion (`EmbyMotion`), spacing (`EmbySpacing`), radius (`EmbyRadius`), sizes (`EmbySizes`),
  elevation (`EmbyElevation`), artwork (`EmbyArtworkTokens`), editorial (`EmbyEditorial`)** —
  always read the current definitions rather than copying numbers from documentation.

## Rules for adding or changing components

1. **Investigate first:** search for an existing component or token before adding one. Prefer
   extending `EmbyComponents.kt` over creating a one-off style in a screen file.
2. **@Composable signatures:** `modifier: Modifier = Modifier` as the last optional parameter;
   hoist state; no ViewModel/Repository/IO inside composition; stable `@Immutable`/`@Stable`
   data params; `LazyColumn`/`LazyRow` with `key` and `contentType`.
3. **Theme access:** read colors via `MaterialTheme.colorScheme` (delegating to `EmbyDesign`) or
   `EmbyDesign.colors` directly; never `Color(0xFF...)` in feature screens.
4. **State completeness:** implement default / pressed / selected / disabled / focused / loading
   using `EmbyDesign.states`; keep focus rings visible for keyboard and TV/D-pad navigation.
5. **Accessibility built in:** minimum 48dp touch targets (`EmbyDesign.sizes`), semantics and
   content descriptions on icon buttons, readable text contrast, reduce-motion support.
6. **Backwards compatibility:** keep `LauncherColors` aliases and `EmbyLauncherTheme` working
   for legacy callers; update native player and WebView Remote tokens when changing glass levels.

## Figma variable mapping

| Figma concept | Project mapping |
| --- | --- |
| Color variables (brand/surface/text/semantic) | `EmbyDesign.colors` + `EmbyStateTokens` |
| Effect styles (glass/blur/elevation) | `GlassLevel` → `EmbyDesign.glass(level)`, `EmbyDesign.elevation` |
| Space / layout grid | `EmbyDesign.spacing`, `EmbyInsets.bottomContentReserve` |
| Corner radius | `EmbyDesign.radius`, `EmbyDesign.shapes` |
| Type styles | `EmbyDesign.typography`, `EmbyDesign.editorial` |
| Component variants (default/hover/pressed/disabled/selected/loading) | `EmbyDesign.states` + component implementation |

When Figma introduces a value that conflicts with an existing token, resolve it in
`DesignEngine.kt` (or raise the inconsistency with the user) — do not fork a parallel palette in
a screen. Use the `figma` MCP server for variable and design context; use `visual-qa` to compare
the rendered device screen with the Figma reference.

## Related skills

`ui-ux-design` (composition and visual standards), `jetpack-compose` (Compose engineering and
REVIEW MODE), `landing-page-design` (hierarchy/motion principles), `visual-qa` (verification).

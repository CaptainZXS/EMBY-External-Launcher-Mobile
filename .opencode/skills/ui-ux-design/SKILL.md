---
name: Premium Mobile UI/UX Design
description: >-
  Premium native Android/Jetpack Compose interface design — visual hierarchy, typography,
  spacing, motion, interaction states, accessibility, responsive layouts, and Figma-to-Compose
  translation. Use when designing or refining any screen, navigation, media card, dialog,
  transition, or Figma specification in this project.
license: MIT
metadata:
  author: project-local
  source: custom
---

# Premium Mobile UI/UX Design (Android / Jetpack Compose)

This skill defines how to design and refine **native Android** interfaces in this project. It
adapts conversion-grade visual principles to Compose and defers to the project's single source
of visual truth: `app/src/main/java/com/mediaremote/app/ui/theme/DesignEngine.kt` (`EmbyDesign`).

## Read before designing

1. `AGENTS.md` and `README.md` — project conventions and implemented feature baseline.
2. `UI_ARCHITECTURE_AUDIT.md` — known UI defects and the implemented fixes (do not regress them).
3. `app/src/main/java/com/mediaremote/app/ui/theme/DesignEngine.kt` — all color, spacing, radius,
   size, elevation, state, motion, artwork and glass tokens.
4. `app/src/main/java/com/mediaremote/app/ui/design/EmbyComponents.kt` — shared composables.
5. `landing-page-design` skill — hierarchy, copy clarity, spacing rhythm and interaction rules,
   adapted to native Compose rather than copied as web patterns.
6. `design-system` and `visual-qa` skills — component contracts and verification workflow.

## Non-negotiable visual rules

- **One palette:** never introduce a competing color scheme or hardcoded hex/sRGB values in UI
  code. Use `EmbyDesign.colors`, `MaterialTheme.colorScheme` (derived from `EmbyDesign`), or
  `EmbyDesign.glass(level)`.
- **Tokenized geometry:** use `EmbyDesign.spacing`, `radius`, `sizes`, `elevation`, `motion` and
  `states`. Do not sprinkle magic `dp` values; if a token is missing, extend `DesignEngine.kt`
  first with a named token and a clear purpose.
- **Content first:** compact top bars, restrained padding, edge-to-edge artwork, unobtrusive
  overlays, no decorative clutter that competes with poster/backdrop imagery.
- **Glass-matte surfaces:** Compose 1.6 has no backdrop blur (`EmbyDesign.supportsBackdropBlur ==
  false`), so use the layered translucent gradients, hairline border and soft highlight from
  `EmbyDesign.glass(GlassLevel.*)` via `GlassSurface`. Do not fake blur with heavy full-screen
  compositing.
- **Respect insets:** always reserve `LocalEmbyContentBottomInset` (bottom nav bar + system
  navigation) and window insets. The bottom nav bar stays mounted on every route; never hide it
  conditionally in a way that shifts content or drops the bottom reserve.

## Visual hierarchy

1. **One primary focus per screen** — hero/backdrop on Home, active library grid on Libraries,
   player controls on PlayerActivity. Secondary actions are quieter (ghost/secondary button or
   icon button).
2. **Typography scale:** use `EmbyDesign.typography` / `EmbyDesign.editorial` tracking.
   Display sizes for hero titles, titleMedium/large for section headers, bodyMedium for metadata,
   labelSmall for overlines. Avoid more than 3 text weights on a single screen.
3. **Spacing rhythm:** follow the 4dp-based `EmbyDesign.spacing` scale. Group related items
   tightly, separate unrelated groups generously; align to a consistent horizontal gutter.
4. **Contrast:** primary text `textPrimary` on dark surfaces, secondary `textSecondary`, muted
   `textMuted` only for non-essential labels. On artwork use `textOnMedia` with a gradient scrim
   so legibility never depends on the image.
5. **Emby green discipline:** accent (`#52B54B` / `accentBright` for selected states) marks the
   active destination, primary CTA, progress and focus — not every card or chip.

## Layout & responsiveness

- Design for compact phones first, then verify tablet/foldable and landscape (especially the
  horizontal/Shorts video surfaces and player).
- Use `BoxWithConstraints`, `WindowSizeClass`, or `EmbyDesign.artwork` sizing rules to vary
  columns/artwork size instead of clipping or stretching posters.
- Content must survive rotation, folding and IME appearance without losing scroll position,
  playback state, or navigation state (see `adaptive`, `edge-to-edge`, `navigation-3` skills).
- Keep minimum touch targets >= 48dp (`EmbyDesign.sizes.minTouchTarget`); preserve safe areas for
  system bars, cutouts, and the floating bottom bar.

## Motion & interaction states

- Use `EmbyDesign.motion` durations/easing. Prefer `animateFloatAsState`, `AnimatedVisibility`,
  `Crossfade`, `sharedElement`/`AnimatedContent` where they clarify hierarchy.
- Every interactive element must define **default, pressed, selected, disabled, focused and
  loading** states using `EmbyDesign.states` — never only a color swap on click.
- Respect system animations/`reduce motion` settings; keep transitions short, purposeful and
  non-blocking. Never animate the entire `NavHost` on session restore/reconnect.
- Provide immediate feedback (ripple/scale/pressed overlay) and preserve user scroll position on
  back navigation.

## Accessibility

- Set `contentDescription` on all icon-only controls and media artwork; mark decorative
  graphics as `clearAndSetSemantics {}` or `contentDescription = null`.
- Use `Modifier.semantics { ... }` / `testTag` for key controls so UI automation can locate them.
- Maintain WCAG AA contrast for text and controls; do not rely on color alone to communicate
  state (pair selected color with an icon, shape, or label).
- Support TalkBack traversal order matching visual order, hardware back, and keyboard/D-pad focus
  on TV/large-screen layouts. See `../android-kotlin/references/17-accessibility.md`.

## Figma-to-Compose translation

1. When a Figma link or selection is provided, use the `figma` MCP server to fetch design
   context (`get_design_context`, `get_variable_defs`, `get_screenshot`, `get_metadata` as
   available) before writing code.
2. Map Figma variables to `EmbyDesign` tokens — colors → `EmbyDesign.colors`, spacing →
   `spacing`, corner radii → `radius`, typography → `typography`, effects → `elevation`/`glass`.
   If a Figma value has no token, check whether it is an intentional new token or drift; add to
   `DesignEngine.kt` or flag the discrepancy instead of hardcoding.
3. Convert frames into `@Composable` functions following the project's `container/content`
   pattern: stateless composables with `modifier: Modifier = Modifier` last, hoisted state,
   stable data parameters, preview/dark-theme support.
4. Verify against Figma screenshot and then against a real device screenshot using `visual-qa`.
   Figma code output is often React/web — translate semantics to Compose, never paste web code.

## Definition of done for UI work

- Uses only `EmbyDesign` tokens and shared components.
- Handles loading, empty, error, offline and offline-cache states gracefully.
- Meets inset, touch-target, contrast, TalkBack and reduce-motion requirements.
- Passes Compose review checks (`jetpack-compose` REVIEW MODE) and `visual-qa` checklist.
- Build/debug APK and unit/lint checks pass; no auto-launch of the app (user tests manually).

# 04 — UI/UX Audit

Design system baseline: `ui/theme/DesignEngine.kt` (`EmbyDesign` — authentic Emby green `#52B54B`, charcoal surfaces, glass-matte levels, typography, spacing, radii, motion, states) and `ui/design/EmbyComponents.kt`. `AGENTS.md` requires `EmbyDesign` as the single source of truth.

## Confirmed findings

### UI-06 · High · Touch targets below 48dp throughout
`DesignEngine.kt:134` defines `minTouchTarget = 48.dp`, but interactive bounds are smaller in `EmbyComponents.kt:204,253,297,322,375,440` (primary/secondary 44dp, ghost 40dp, icon 42dp, glass pill 38dp, chip ~32dp), `LibraryScreens.kt` toolbar icons 40dp / clear-search 30dp, `DetailsScreen.kt:329,339,659,740` 44dp/40dp, `ShortsScreen.kt:677,745,796,2026,2055,2061,2067,2226` 34–40dp, `NavigationBarSettings.kt:326,392` 38dp/36dp, `OfflineScreens.kt:336` 42dp, `res/layout/activity_player.xml` 34–46dp, remote screens 32–44dp. **Correction:** enlarge interactive bounds to 48dp while keeping visual circles/pills smaller via inner decoration, or explicitly use `minimumInteractiveComponentSize()` where appropriate.

### UI-08 · High · Remote UI ignores navigation-bar insets under edge-to-edge
`RemoteControllerActivity.kt:30-33` sets `setDecorFitsSystemWindows(window, false)` + transparent nav bar, but all remote roots apply only `statusBarsPadding()` (`RemoteControllerScreen.kt:218-223`, `RemoteTouchpadScreen.kt:106-112,392-412`, `RemoteSettingsScreen.kt:66-72`, `RemotePairingScreen.kt:95-101`, `RemoteKeyBindingsScreen.kt:89-95`, `RemoteQrScannerScreen.kt:98-153`) with fixed 48dp/16dp bottom padding. On 3-button navigation, bottom status row and last settings/key-binding rows overlap the system nav bar. **Correction:** apply `.navigationBarsPadding()` (and `displayCutout` padding where needed) to all remote roots and toast.

### UI-11 · Medium · System reduce-motion ignored
Zero references to `isReduceMotionEnabled`/`LocalReduceMotion` in `ui/`. Infinite pulsing skeleton (`HomeScreen.kt:376-384`), `Crossfade` (`HomeScreen.kt:100-108`), `AnimatedVisibility` fades (`ShortsScreen.kt:470-473,525-528,578-581,1580-1583`, `ShortsPlayerGestures.kt:430-433,528-531`) continue regardless of system preference. **Correction:** honor `LocalReduceMotion.current` (or `Settings.Global.ANIMATOR_DURATION_SCALE`) to disable pulses and replace fades/slides with instant transitions.

### UI-12 · Medium · DesignEngine token violations
- `ShortsScreen.kt` (~40 inline `Color(0x...)`/white/black literals at `:513,685-686,736-737,778-780,835-839,901-903,1806-1808,1947-1949,2084-2085,2125-2126,2179`); `DetailsScreen.kt:248-249,609,626`; `AuthScreen.kt:634-639` unused `primaryButtonColors()`.
- `SettingsScreen.kt:144-243,248-275`, `OfflineScreens.kt:201-206,267-272`: raw `Surface` + literal `RoundedCornerShape(16/14/12/10.dp)` + `Color(0xFF4A2A2E)` instead of `GlassSurface`/`MatteCard`/`EmbyDesign.radius`.
- `res/layout/activity_player.xml` uses hardcoded hex colors instead of `@color/emby_*` defined in `res/values/colors.xml:8-15`.
**Correction:** move cinema scrims into named `EmbyDesign` tokens, replace literal radii/colors with tokens, remove unused helpers.

### UI-13 · Medium · Contrast failures
`ShortsScreen.kt:2149` unselected sort icon `Color.White.copy(alpha=0.35f)` on `#141414` ≈ 2.63:1 (<3:1 non-text AA); `SettingsScreen.kt:215` Logout border `#4A2A2E` on `#10161C` ≈ 1.44:1; `DesignEngine.kt:221` `textMuted #7A8794` on `surfaceHigh #1C2631` ≈ 4.17:1 (<4.5:1 normal text). **Correction:** raise alpha/border contrast, lighten `textMuted` or avoid `surfaceHigh` behind muted text. Verify in `DesignEngineTest`.

### UI-14 · Medium · Overflow / truncation risks on narrow & landscape/cutout
`DetailsScreen.kt:232,271-275` fixed 300dp hero and non-wrapping `MetaPill` Row; `HomeScreen.kt:526-548,652-655` non-wrapping rows; `LibraryScreens.kt:612-927,801-806` 5×40dp toolbar icons + 286dp filter menu; `OfflineScreens.kt:84-99` 3 chips + Rescan in non-scrolling Row; `LauncherActivity.kt:903-914` & `EmbyComponents.kt:596,723-731,830` missing `displayCutout` insets; `activity_player.xml:390-466` third control row ≈334dp > 320dp portrait width. **Correction:** `FlowRow`/scrollable rows, wide-screen hero variant, cutout insets, responsive player panel.

### UI-15 · Medium · Shorts "immersive full-screen" retains floating bottom nav
`ShortsScreen.kt:198-211` hides `systemBars()`, but `LauncherActivity.kt:903-914` always renders `EmbyFloatingNavBar` (Home always enabled, `NavCustomization.kt:163,168-170`). No overlap, but persistent bar contradicts full-screen immersion. **Correction:** hide bottom bar on Shorts/Horizontal routes or add explicit user setting.

### UI-16 · Medium · Customize Home reordering has no accessibility alternative
`CustomizeHomeScreen.kt:221-269` uses `detectDragGestures` on a 44dp handle with no `CustomAccessibilityAction`, unlike `NavigationBarSettings.kt:210-225`. **Correction:** add Move up/down `CustomAccessibilityAction` and 48dp bounds.

### UI-17 / UI-18 / UI-19 / UI-20 · Low · Minor UI quality
- `SettingsScreen.kt:129` hardcoded `"2.0.0"` fallback; `LibraryScreens.kt:1460` tautology `if (SONGS) SQUARE else SQUARE`; `DetailsScreen.kt:569` `@Composable` on trivial `seatCount()`; `HomeScreen.kt:254-258` warning uses `InlineErrorBanner` instead of `OfflineBanner`.
- `activity_player.xml:107-132,444-455`, `PlayerActivity.kt:390-393,447,461`: `errorRetryBtn`, `errorCloseBtn` are `TextView`s with click listeners but no `contentDescription` or button role; `setupInsets():521-545` ignores `displayCutout`.
- `OfflineScreens.kt:200-231`: nested clickable row with `EmbyChip` labeled only "Verified match" opens details; unclear semantics.
- `SettingsScreen.kt:133-719`: single 1100+ line scroll column with 12+ sections, no section index/two-pane layout on wide screens.

## Verified strengths

- `EmbyDesign` is a genuine single source of truth where adopted; `EmbyLauncherTheme`/`ColorScheme`/`LauncherColors` all delegate to it.
- Consistent always-mounted bottom nav + `LocalEmbyContentBottomInset` reserve (`LauncherActivity.kt:680-681`, `EmbyComponents.kt:77`), avoiding the historical overlay regression documented in `UI_ARCHITECTURE_AUDIT.md`.
- `NavigationBarSettings.kt:210-225` provides TalkBack custom reorder actions.
- No device screenshot was captured (0 connected devices), so visual polish is assessed statically only.

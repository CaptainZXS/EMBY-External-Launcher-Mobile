# UI Architecture & Design Audit — EMBY External Launcher Android

**Project root:** `D:\Project\EMBY External Launcher Android`  
**Audited version:** 2.0.0 (`versionCode = 2`), git `8179ac9`  
**Date:** 2026-12-23  
**Mode:** Read-only investigation baseline, followed by the implemented modernization recorded in "Implementation status" below. The sections after that update preserve the original pre-change audit baseline; no application code was modified during the audit itself.
**Skills applied:** `.opencode/skills/android-clean-architecture/SKILL.md` (UI/state/navigation architecture, dependency direction, layering) and `.opencode/skills/landing-page-design/SKILL.md` (visual hierarchy, typography, spacing, motion, states), adapted to native Android/Jetpack Compose and to the existing `DesignEngine.kt` as the single source of truth, per `AGENTS.md`.

All file references below are **project-relative** with 1-based line numbers, e.g. `app/src/main/java/com/mediaremote/app/LauncherActivity.kt:588`.

---

## Executive summary

The launcher uses a **modern Jetpack Compose UI** (`LauncherActivity` + Navigation Compose) alongside a **legacy WebView Remote shell** (`MainActivity` + `assets/www/`) and an **XML/View-based player** (`PlayerActivity` + `res/layout/activity_player.xml`). Visually it is centralized through `ui/theme/DesignEngine.kt` (`EmbyDesign`) and `ui/design/EmbyComponents.kt`, with a second legacy wrapper layer in `ui/Components.kt`.

**Buttons and UI elements become incorrectly positioned or disappear after multi-page navigation because of four interacting, confirmed causes:**

1. **The entire `NavHost` is destroyed on any session restore/reconnect** (`LauncherActivity.kt:235-275`, `:588`, `:733-740`). A network change triggers `restoreSession(force = true)` even while `SessionState.Active` (`LauncherViewModels.kt:291-295`, `EmbyRepository.kt:396`), which publishes `Restoring`/`Reconnecting` and swaps out `LauncherScaffold`. The `rememberNavController()` back stack and every destination ViewModel are discarded and navigation snaps back to `Routes.HOME`.
2. **Bottom navigation visibility and bottom content padding are derived from an asynchronous backend/whitelist coupling** (`LauncherActivity.kt:603-633`, `LauncherViewModels.kt:1220-1267`). `showNavBar` depends on `navState.visible`, which is rebuilt from `getViews()`; routes outside a hardcoded whitelist lose the nav bar and drop `contentBottomInset` by **70 dp**. `LocalEmbyContentBottomInset` is `staticCompositionLocalOf`, so every change recomposes the whole `NavHost` subtree (`ui/design/EmbyComponents.kt:84`).
3. **Two floating overlays are persistent siblings drawn above all content, with an insufficient bottom reserve** (`LauncherActivity.kt:880-926`). The two-button Shorts HUD occupies ~88 dp at `82..170 dp` above the system nav bar on Home, while Home's bottom reserve is only `systemBottomInset + 96 dp` — leaving ~74 dp of overlap. On non-top-level routes the reserve is just `systemBottomInset + 26 dp`, while the HUD sits at `18..106 dp`.
4. **Top-bar navigation affordances and back handling are split across three mechanisms** (`EmbyComponents.kt:568-582`, `LauncherActivity.kt:659-663`, `ui/ShortsScreen.kt:211-213`, `ui/LibraryScreens.kt:382`). Tapping a library shortcut in the bottom nav replaces the menu/profile avatar with a back arrow, and nested library folders keep a private ViewModel back stack invisible to `NavController`.

Architecturally, the project is a **single `:app` Gradle module** with manual DI (`AppContainer`), no domain layer or UseCases, and very large ViewModels/Repositories. This entangles session-lifecycle policy, navigation state, and Compose lifecycles — the structural reason the defects above are hard to fix in isolation.

## Implementation status (2026-12-23)

The modernization requested after this audit has been implemented. The sections below remain
as the **pre-change baseline** and evidence index; this section records the actual architecture
and the status of each finding.

### Implemented architecture

- **Single always-mounted bottom navigation bar** (`LauncherActivity.kt`, `EmbyComponents.kt`):
  Home → Libraries → Shorts → Horizontal → Settings by default, plus user-added Emby library
  shortcuts. The width/height tokens are `bottomNavHeight = 58 dp`, `bottomNavItemHeight = 48 dp`
  (meets `minTouchTarget`), `bottomNavBottomGap = 10 dp`; `EmbyInsets.bottomContentReserve`
  derives `68 dp` from them. The floating Shorts HUD/FAB and its `shortsRepositoryState`
  collection were removed. The bar remains mounted on every route (including Shorts/Horizontal
  feeds) and content reserves `systemBottomInset + EmbyInsets.bottomContentReserve`.
- **Dynamic Back slot** (`NavCustomization.kt: NavBarSlot`, `barSlots`,
  `destinationIdForRoute`, `activeDestinationId`): when
  `navController.previousBackStackEntry != null`, the active destination slot — or the
  destination identified from the previous back-stack entry on nested pages — is replaced in
  place by a single **Back** button (`isBack = true`). At the Home root the Home item is shown
  selected. Tapping Back calls `navController.popBackStack()`; system back uses the same
  NavController stack.
- **Nested library folders on the real NavController back stack**
  (`LibraryScreens.kt`, `LauncherActivity.kt`, `LauncherViewModels.kt`,
  `NavCustomization.kt`): library routes are
  `library/{viewId}?title=…&collectionType=…&parentId=…`; opening a folder pushes a new
  destination whose `LibraryViewModel` starts with the folder entry (`initialParentId`). The
  toolbar back arrow, bottom-bar Back slot and hardware back pop the NavController stack; the
  in-ViewModel stack remains only as a fallback for direct `LibraryBrowserScreen` use.
- **Settings → Navigation Bar** (`ui/NavigationBarSettings.kt`, `SettingsScreen.kt`,
  `LauncherActivity.kt`): inline `NavigationBarSettingsContent` backed by the single
  Activity-scoped `NavigationViewModel` supports enable/disable for every destination
  (including **Shorts** and **Horizontal**), drag reorder with accessibility actions, adding
  and removing real Emby library shortcuts from `GET /Users/{id}/Views`, and Restore default
  navigation. Changes persist immediately in `nav_layout_v1` via `AppPreferences` and update
  the bar through the shared `StateFlow`. Legacy layouts migrate automatically by appending
  missing core destinations; saved routes are canonicalized; Home is locked enabled; max 5
  shown / 12 stored. The separate `CustomizeNavigationScreen.kt`/`CUSTOMIZE_NAVIGATION` route
  was removed.
- **Session reconnects preserve navigation state** (`LauncherActivity.kt: LauncherRoot`):
  `LauncherScaffold` (NavController, back stack, destination ViewModels, scroll state) stays
  mounted while `sessionState` is `Restoring`, `Reconnecting`, `Offline` or `Error`.
  Connection/offline/error screens render as opaque, pointer-blocking overlays above it; a
  successful revalidation reveals the exact previous page. Only `NoSession`/`Expired` clears
  the preserved session.
- **`LocalEmbyContentBottomInset` is now `compositionLocalOf`** (`EmbyComponents.kt`), so
  inset changes invalidate readers instead of recomposing the whole `NavHost` subtree; the
  inset is computed once from the single bar geometry (no route-dependent 86/16 dp flip).
- **Modernized Home** (`ui/HomeScreen.kt`, `ui/Components.kt`):
  - Greeting header (user name, server context, 48 dp Customize Home and Refresh icon buttons).
  - Hero selected from the first displayed section with a playable item (respects Customize
    Home order, never promotes a non-playable library folder), excluded from its row so it is
    not duplicated; minimum height via `heightIn` (236/320 dp) so content grows instead of
    clipping; token-derived scrim, `MediaPill` metadata, single primary Play/Resume CTA +
    Details, 44 dp minimum button height.
  - Cards use `EmbyDesign` spacing/radii, tokenized progress height (including compact
    no-artwork cards) and border; section "See all" uses `EmbyTextAction` (48 dp target,
    `Role.Button`, content description).
  - Loading skeleton is a scrollable `LazyColumn` respecting the bottom inset with a subtle
    pulsing placeholder; `Crossfade` handles loading/error/content transitions; error/empty
    states (`LauncherErrorState`, `LauncherEmptyState`) are scrollable and inset-aware.
  - Scroll position is restored by stable item key (`section-<id>`) with a clamped index
    fallback and saved in `HomeViewModel.savedScrollKey` alongside index/offset.
  - Shorts/Horizontal controls and end/empty states add `LocalEmbyContentBottomInset` so the
    bottom bar never overlaps feed actions.
- **Cleanup:** removed dead `Routes.MOVIES/TV/MUSIC` and `CUSTOMIZE_NAVIGATION` destinations;
  fixed stale Customize Home copy ("Connect as Remote") and the manifest exported comment.
  `NavigationViewModel.loadLibraries()` no longer clears the libraries list while refreshing,
  preventing shortcut disappearance/jumps; its unused `force` parameter was removed.
  `NavCustomizationRules.sanitize` regenerates canonical routes so arbitrary/corrupt stored
  routes are ignored.

### Finding status

| Finding | Status | Evidence / notes |
|---|---|---|
| P0-1 reconnect destroys NavHost/back stack | **Resolved** | `LauncherRoot` preserves `LauncherScaffold` under pointer-blocking overlays; only logout/expiry clears it (`LauncherActivity.kt`) |
| P0-2 nav visibility/inset jumps from async `navState`/whitelist | **Resolved** | bar always rendered from `barSlots`; top-level set is route-based; `loadLibraries()` keeps last list (`LauncherActivity.kt`, `LauncherViewModels.kt`) |
| P0-3 `staticCompositionLocalOf` full-subtree invalidation | **Resolved** | `LocalEmbyContentBottomInset = compositionLocalOf { 0.dp }` (`EmbyComponents.kt`) |
| P0-4 Shorts HUD/nav bar overlap content | **Resolved** | HUD removed; single bar reserve token (`EmbyInsets.bottomContentReserve = 68 dp`), Shorts overlays consume inset (`ShortsScreen.kt`) |
| P1-5 top-bar back vs menu avatar / library shortcuts | **Resolved** | `showBack = !isTopLevelRoute(currentRoute)`; library routes keep avatar/drawer |
| P1-6 Home scroll restore unkeyed/wholesale replacement | **Resolved** | keyed (`section-<id>`) restoration with clamped fallback; refresh still runs but position survives (`HomeScreen.kt`, `LauncherViewModels.kt`) |
| P1-7 split back handling / duplicate NavigationViewModel | **Resolved** | single Activity-scoped VM; folder navigation uses NavController routes/back stack; one Back slot |
| P1-8 dead routes, stale copy/docs, arbitrary routes | **Resolved** | dead routes removed; canonical routes in `sanitize`; copy/manifest/docs updated |
| P2-9 visual-system gaps/touch targets/states/semantics | **Partially addressed** | Home fully tokenized with pulse/Crossfade/48 dp controls/min-height hero/full-inset empty+error; shared `MediaPill`/progress tokens/`EmbyTextAction`; legacy `MetaPill`/`LauncherColors` and other screens remain for incremental cleanup; no on-device visual automation |
| P2-10 module/domain/UseCase/DI architecture | **Not started (planned Phase 3)** | Still the single `:app` module with manual `AppContainer`; new behavior was added as pure rules (`NavCustomizationRules`) and existing ViewModels/repositories to avoid a risky rewrite |

### Verification and remaining work

- **Executed here:** `testDebugUnitTest` — **156 tests passed, 0 failed** (including 22
  `NavCustomizationTest` cases for defaults, migration, canonical routes, bar Back-slot rules,
  active-destination resolution, folder `parentId` routes, Shorts/Horizontal visibility
  persistence and `AppPreferences` restart persistence; `ShortsPipelineTest` 31;
  `SessionReliabilityTest` 26; `EmbyRepositoryTest` 21; existing auth/playback/customization
  suites); `lintDebug` — **0 errors, 167 warnings, 5 hints**; `assembleDebug` and
  `assembleRelease` (offline, `lintVitalRelease` passed) — both APKs rebuilt
  (`EMBY-External-Launcher-debug.apk` 23,488,741 bytes, `EMBY-External-Launcher-release.apk`
  15,547,744 bytes).
- **Not executed (environment):** no Android device/emulator was attached (`adb devices`
  empty) and no live Emby server was available. Interactive checks of gesture navigation,
  both feeds, drag reorder, playback continuity and multiple physical screen sizes were
  verified through code paths and JVM rules only; on-device/instrumented UI verification and
  the Phase 3 Clean Architecture refactor remain recommended follow-ups.

---

## 1. UI framework and application hierarchy

### 1.1 Three coexisting UI stacks

| Stack | Entry point | UI technology | Role |
|---|---|---|---|
| Primary launcher | `app/src/main/java/com/mediaremote/app/LauncherActivity.kt:120` | Jetpack Compose (`ComponentActivity.setContent`, Navigation Compose 2.7.7, Material 3) | Auth, Home, libraries, details, Shorts/horizontal feeds, Settings, Customize screens, Offline |
| Independent Remote Control | `app/src/main/java/com/mediaremote/app/MainActivity.kt:44,846-921` | Android `WebView` + `app/src/main/assets/www/` (`index.html`, `app.js`, `library.js`, `styles.css`, ~440 KB) | WebView shell served at virtual origin `http://appassets.local`, JS bridge `AndroidRemote` (`MainActivity.kt:164-525`) |
| Media playback | `app/src/main/java/com/mediaremote/app/PlayerActivity.kt:231` | XML views (`app/src/main/res/layout/activity_player.xml`) + Media3/ExoPlayer + custom glass drawables | Native/HTTP playback for both Compose and WebView launchers |

Build configuration: `app/build.gradle.kts:34-41` (`compileSdk 36`, `minSdk 24`, `targetSdk 34`), `:84-90` (`compose = true`, compiler extension `1.5.8`), `:114-127` (`activity-compose 1.8.2`, `compose-bom 2024.02.02`, `navigation-compose 2.7.7`, `material-icons-extended`, `coil-compose 2.6.0`), `:128-130` (`media3 1.7.1`).

`settings.gradle.kts:17-18` includes only `:app`; there are no `core`, `domain`, `data`, `presentation`, or `design-system` Gradle modules.

### 1.2 Activity setup and window insets

- `app/src/main/AndroidManifest.xml:26-32`: `LauncherActivity` declares `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode"` and `windowSoftInputMode="adjustResize"`; two `activity-alias` entries (`:35-62`) own `MAIN`/`LAUNCHER` for selectable app icons. Note: comment at `:21-25` claims the activity "stays unexported", but `:29` sets `android:exported="true"`.
- `app/src/main/AndroidManifest.xml:64-78`: `PlayerActivity` and `MainActivity` declare the same `configChanges`; `MainActivity` is `exported="false"`.
- `LauncherActivity.kt:122-133`: `WindowCompat.setDecorFitsSystemWindows(window, false)`, transparent status/navigation bar colors, `isAppearanceLightStatusBars = false`, then `setContent { EmbyLauncherTheme { LauncherRoot() } }`. There is **no `enableEdgeToEdge()` and no `onSaveInstanceState`/`onRestoreInstanceState` override**.
- `app/src/main/res/values/themes.xml:3-12`: `Theme.MediaRemote` extends `android:Theme.Material.NoActionBar`.
- Compose screens mutate window state directly: `ui/ShortsScreen.kt:177-189` hides/shows system bars in `DisposableEffect`, and `:194-209` locks/restores `activity.requestedOrientation` in `DisposableEffect`. `PlayerActivity.kt:231-233,523-527,1292,1322-1326,1835` does the same in the View world.

### 1.3 Root hierarchy: session state gates the entire UI

`LauncherActivity.kt:205-278` — `LauncherRoot(launcher: LauncherViewModel = viewModel())` (Activity-scoped `AndroidViewModel`, `:205`) collects `repository.sessionState` (`:206`; `LauncherViewModels.kt:41`) and registers an `ON_RESUME` observer calling `launcher.onAppResumed()` (`:213-219`):

```
Surface → Box(verticalGradient background)
  when (sessionState)                              // LauncherActivity.kt:235-275
    Loading        → LauncherLoading                // :236-242
    Restoring      → ConnectionProgressScreen       // :243-251
    Reconnecting   → ConnectionProgressScreen       // :252-260
    NoSession/Expired → AuthScreen                  // :261-264
    Active         → key(profileKey, userId) { LauncherScaffold(...) }  // :265-272
    Offline        → OfflineScreen                  // :273, :476-528
    Error          → ErrorScreen                    // :274, :531-555
```

`LauncherScaffold` (`LauncherActivity.kt:582-947`) owns `rememberNavController()` (`:588`), Activity-scoped `NavigationViewModel` (`:592`), `rememberDrawerState` (`:594`), `showProfileDialog` (`:597`), `ModalNavigationDrawer` (`:667-686`), the main `Box` (`:687-691`), a `Column` with `EmbyTopBar` + optional connection notice (`:692-726`), a weighted `Box` containing `CompositionLocalProvider(LocalEmbyContentBottomInset provides contentBottomInset) { NavHost(...) }` (`:727-877`), and two overlay siblings plus profile dialog (`:880-946`).

### 1.4 Navigation graph

`LauncherActivity.kt:136-162` defines `Routes`; `NavHost` is at `:733-876` with `startDestination = Routes.HOME` (`:735`).

| Route | Composable | Top-level per `isTopLevel` (`:615-624`) | Bottom nav (`:625`) | Shorts HUD (`:627`) | Notes |
|---|---|---|---|---|---|
| `home` | `HomeScreen` (`:738-750`) | Yes | Yes | Yes | Always enabled (`NavCustomization.kt:112,117-119`) |
| `libraries` | `LibrariesScreen` (`:775-782`) | Yes | Yes | Yes | Opens `Routes.library(view)` at `:778-780` |
| `settings` | `SettingsScreen` (`:783-793`) | Yes | Yes | **No** | Only route without floating HUD |
| `library/{viewId}?title=...&collectionType=...` | `LibraryRouteScreen` (`:852-874`) | Only if `viewId` is in `navState.visible` shortcuts | Conditional | Yes | Dual folder stack inside `LibraryViewModel` |
| `details/{itemId}` | `DetailsScreen` (`:840-851`) | No | No | Yes | `Uri.encode(itemId)` (`:152`) |
| `offline` | `OfflineLibraryScreen` (`:794-801`) | No | No | Yes | Local/offline library |
| `customize-home`, `customize-navigation`, `search` | Customize/Search screens (`:802-817`) | No | No | Yes | Reached from Home/Settings/library |
| `shorts`, `horizontal` | `ShortsScreen` (`:818-839`) | No (`isShorts = true`, `:603`) | No | Yes (moves to `CenterStart`) | `ShortsViewModel` with key `"shorts-horizontal"` for horizontal |
| `movies`, `tv`, `music` | `CategoryScreen` (`:751-774`) | No | No | Yes | **Dead destinations**: no `navigate(...)` call to these routes anywhere in source |

Navigation actions are delegated via lambdas created in `LauncherScaffold` (`:635-665`): `navigateTop` (`:635-641`) uses `popUpTo(startDestination.id) { saveState = true }; launchSingleTop = true; restoreState = true`; plain `navigate` for `openDetails`/`openLibrary` (`:642-643`); `launchSingleTop = true` for offline/customize/Shorts (`:646-655`); `onBack` (`:659-663`) calls `navController.popBackStack()` or navigates `HOME`, never `finish()`.

### 1.5 Back-stack management and state restoration

- `rememberNavController()` (`:588`) uses `rememberSaveable`, and `NavHost` uses `rememberSaveableStateHolder`; `navigateTop` saves/restores destination state (`:637-639`). Navigation customization persists as JSON `nav_layout_v1` (`NavCustomization.kt:239-285`; `EmbyLauncherApp.kt:262-277,418`); Home layout/artwork persist via `HomeLayoutCodec`/`AppPreferences` (`HomeCustomization.kt:161-198`; `EmbyLauncherApp.kt:281-317`).
- `rememberSaveable` is used in application code **only** in `ui/AuthScreen.kt:232,355-357` (manual server URL, username, password, show-password). Neither `LauncherActivity` nor `MainActivity` overrides `onSaveInstanceState`.
- Back handling is split:
  - Navigation Compose's internal `BackHandler` drives `NavController.popBackStack()` (the `BackHandler` import at `LauncherActivity.kt:9` is unused).
  - `ui/ShortsScreen.kt:211-213`: always-enabled `BackHandler` exits landscape mode or calls `onExit` (`onBack` at `LauncherActivity.kt:659`).
  - `ui/LibraryScreens.kt:382`: `BackHandler(enabled = state.stack.size > 1) { viewModel.navigateBack() }` pops a **private** `LibraryViewModel.stack` (`LauncherViewModels.kt:598,901-925`) without touching `NavController`.
  - `MainActivity.kt:1226-1235`: legacy `onBackPressed()` closes overlays via JS or finishes.
  - `ui/AppViewModel.kt:15-24`: `appViewModel` calls `viewModel<T>(...)` with the default owner → Activity-scoped when called in `LauncherScaffold`, `NavBackStackEntry`-scoped inside `NavHost` destinations.

### 1.6 Backend connections behind navigation actions

| Navigation / UI event | Backend / data chain |
|---|---|
| `ON_RESUME`, network `onAvailable` | `LauncherActivity.kt:213-219` → `LauncherViewModels.kt:80-86,269-304` → `EmbyRepository.restoreSession(force = true)` (`EmbyRepository.kt:362-399`), `GET /System/Info/Public` + `GET /Users/{id}` (`EmbyRepository.kt:410-467`) |
| Scaffold session/profile change | `LauncherActivity.kt:599-601` → `NavigationViewModel.loadLibraries(force = true)` (`LauncherViewModels.kt:1252-1267`) → `EmbyRepository.getViews()` (`GET /Users/{id}/Views`) → `NavCustomizationRules.mergeLibraryShortcuts` (`NavCustomization.kt:204-221`) → nav bar items |
| Home load / resume / refresh | `ui/HomeScreen.kt:68-69` → `HomeViewModel.loadIfNeeded`/`onResume`/`refresh` (`LauncherViewModels.kt:377-444`) → `EmbyRepository.loadHome()` (`:1231-1259` → `GET /Users/{id}/HomeSections`, up to 20 section item requests `:1297-1340`, `my-media` from `getViews()` `:1267-1281`, fallback home `:1373-1467`, offline cache `OfflineCacheProvider.cachedHome()` `:1245`) |
| Library / details / search / offline | `LauncherViewModels.kt:627-665` `LibraryViewModel` (`getItems`, `getLibraryFilterOptions`), `:994-999` `MusicViewModel`, `:1360-1382` `DetailsViewModel` (`getItem`), `:1590` `SearchViewModel`; `OfflineViewModels.kt:64,233` backed by `LauncherRepository`, `OfflineSyncEngine`, `LocalMediaIndexer` |
| Shorts HUD indicators | `LauncherActivity.kt:591` collects `shortsRepository.state`; `:914,922` use `landscapeCount`/`detectedCount` from `ShortsIndexStore` / `ShortsRepository` |
| External Activities | `startRemote` (`LauncherActivity.kt:164-174`) → `MainActivity` with `EXTRA_REMOTE_ONLY = true`; `startPlayback`/`startLocalPlayback` (`:176-202`) → `PlayerActivity`. WebView JS bridge `AndroidRemote.openPlayer` (`MainActivity.kt:305-322`) targets the same `PlayerActivity`. |

There is **no shared navigation state or back stack** between Compose `LauncherActivity` and WebView `MainActivity`; they are independent Activities with independent back handling. `MainActivity` has exactly one caller (`startRemote`), and its Emby bridges are gated off in `remoteOnly` mode (`MainActivity.kt:838-844,136,198,220,247,306,336,428`).

---

## 2. Home page anatomy

### 2.1 Layout tree and z-order

`ui/HomeScreen.kt:57-175` **does not use `Scaffold` or a `FAB`**. It is a `BoxWithConstraints(Modifier.fillMaxSize())` (`:75`) with `wide = maxWidth >= 840.dp` (`:76`) and three branches: `HomeLoadingSkeleton` (`:78-80`), `LauncherErrorState` (`:81-87`), or a `LazyColumn` (`:88-172`).

Within the host `Box` (`LauncherActivity.kt:687-927`), declaration order determines z-order (no explicit `zIndex`):

1. `Column` (`:692-878`): `EmbyTopBar` (`:694-703`, skipped on Shorts routes), optional `connectionNotice` `GlassSurface` (`:704-725`), then weighted `Box` (`:727-731`) → `NavHost` (`:733-876`) containing `HomeScreen`.
2. `EmbyFloatingNavBar` (`:880-889`): `Alignment.BottomCenter`, `.navigationBarsPadding().padding(bottom = 10.dp)`.
3. Floating Shorts HUD `Column` (`:890-926`): `Alignment.BottomEnd` (or `CenterStart` on Shorts routes), two `FloatingShortsButton` pills.
4. `EmbyProfileDialog` (`:930-946`) when opened from the drawer.

### 2.2 Buttons and actions on Home

| Control | Location | Behavior / scroll | Source |
|---|---|---|---|
| Menu/avatar, brand + title, back arrow | Fixed `EmbyTopBar` | Menu avatar only when `showBack == false`; on Home shows `BrandMark` + `"EMBY External Launcher"` | `LauncherActivity.kt:694-703,949-950`; `EmbyComponents.kt:544-616` |
| Refresh icon (`40.dp`, `glass = false`) | `HomeTopRow`, first `LazyColumn` item `"home-top"` | Scrolls away with feed | `HomeScreen.kt:110-116,184-214` |
| Hero Play/Resume (`EmbyPrimaryButton(compact = true)`) + Details (`EmbyGlassPillButton`, `38.dp`) | `HomeHeroCard` `Alignment.BottomStart`, item `"hero"` | Scrolls away; clipped by hero `.clip(shape)`/fixed height | `HomeScreen.kt:140-154,377-486` |
| "See all" (`Text` + `.clickable`, no semantics role) | `HomeSectionRow` header for `isMyMediaSection` → `onOpenLibraries` | Scrolls away | `HomeScreen.kt:164-168,177-181,489-518` |
| Media cards (`LazyRow` items keyed by `it.id`) | One `HomeSectionRow` per section | Horizontal scroll; click routes library entry → `onOpenLibrary`, else `onOpenDetails` | `HomeScreen.kt:155-169,520-537`; `Components.kt:252-360,367-424` |
| Empty-state "Customize Home" / "Refresh" | `HomeEmptyState`, item `"home-empty"` | Scrolls with feed | `HomeScreen.kt:130-138,287-345` |
| Retry button | `InlineErrorBanner` item `"inline-error"` / `LauncherErrorState` | Inline banner pushes hero and all sections down | `HomeScreen.kt:117-129`; `Components.kt:469-507,552-592` |
| Floating nav bar (Home/Libraries/Settings + shortcuts) | Host `Box`, `BottomCenter` | Fixed overlay; `NavBarItem` min height `46.dp`, 5 dp vertical padding, max width `352.dp` | `LauncherActivity.kt:880-889`; `EmbyComponents.kt:686-760`; `DesignEngine.kt:128-130` |
| Landscape / Vertical Shorts pills | Host `Box`, `BottomEnd` | Fixed overlay on every route except Settings; each `40.dp` tall, 8 dp gap → ~88 dp column | `LauncherActivity.kt:627,890-926`; `EmbyComponents.kt:768-849` |
| Drawer profile / Remote links | `ModalNavigationDrawer` → `EmbySidebarContent` | Hidden unless avatar tapped; avatar disappears when `showBack = true` | `LauncherActivity.kt:667-686`; `EmbyComponents.kt:860-1020` |

### 2.3 Media sections and rendering pipeline

- `EmbyRepository.loadHome()` (`EmbyRepository.kt:1231-1259`) calls `loadHomeUncached()` (`:1261-1284`): `loadServerHome()` (`:1297-1322`, `descriptors.take(20)` at `:1307`, `limit = 16` at `:1334`, `RandomSeed` at `:1340`), injects synthetic `my-media` from `getViews()` (`:1267-1281`), else `loadFallbackHome()` (`:1373-1467`, 7 queries). On non-401 error it falls back to SQLite `offlineCache?.cachedHome(session)` (`:1243-1256`).
- `HomeViewModel.state` = `combine(_data, preferences.homeLayout, preferences.artwork)` (`LauncherViewModels.kt:351-361`), applying `HomeLayoutRules.applyLayout` (`HomeCustomization.kt:109-135`).
- `heroItemFor` (`HomeScreen.kt:347-355`) always promotes a playable item from a `resume` section first, ignoring user section order; that item is also rendered again in its section row (`:155-169`). If no playable item exists, it falls back to `sections.first().items.first()` (`:354`), which can be a non-playable `CollectionFolder`/`UserView` from My Media.
- Section aspect (`HomeScreen.kt:357-363`) uses substring checks on server strings (`"resume"`, `"nextup"`, `"audio"`, `"Listening"`, `"spotlight"`); widths come from `ArtworkSize` (`HomeCustomization.kt:10-29`) via `cardWidthDp`/`imageMaxWidthFor` (`HomeScreen.kt:365-374`).
- `EmbyArtwork` (`Components.kt:134-192`) uses Coil `AsyncImage` with `X-Emby-Token`, `crossfade(false)` (`:177`), and URL fallback chain `resolveArtworkUrl` (`:80-130`).

### 2.4 Scrolling and state restoration

`HomeScreen.kt:89-100`:
```kotlin
val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = viewModel.savedScrollIndex,
    initialFirstVisibleItemScrollOffset = viewModel.savedScrollOffset
)
DisposableEffect(viewModel) {
    onDispose { viewModel.saveScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
}
```
`savedScrollIndex`/`savedScrollOffset` are plain `Int` fields on `HomeViewModel` (`LauncherViewModels.kt:366-375`), initialized to `0` and never clamped when sections or banners change. `OnLifecycleResume` (`Components.kt:705-718`) observes `LocalLifecycleOwner.current` and skips the first `ON_RESUME`; `HomeViewModel.onResume()` (`LauncherViewModels.kt:392-404`) refreshes when ≥ `15_000L` ms elapsed (`:461`), replacing `sections` wholesale (`:424-432`).

### 2.5 Bottom reserve math (confirmed overlap)

On Home (`showNavBar = true`, `isShorts = false`):

- `contentBottomInset = systemBottomInset + 86.dp` (`LauncherActivity.kt:632`), `LazyColumn.contentPadding(bottom = bottomInset + 10.dp)` (`HomeScreen.kt:107`) ⇒ content clears `systemBottomInset + 96.dp`.
- Floating Shorts HUD: `navigationBarsPadding() + bottom = 82.dp` (`LauncherActivity.kt:900-904`) and height `2 × 40.dp + 8.dp = 88.dp` (`EmbyComponents.kt:816`; `LauncherActivity.kt:906`) ⇒ occupies `systemBottomInset + 82..170.dp`.
- **Overlap ≈ 74 dp** of the bottom-right content area. `EmbyInsets.bottomContentReserve = 112.dp` and `bottomContentReserveNoNav = 84.dp` (`DesignEngine.kt:456-459`) are defined specifically to reserve this space but are **never referenced anywhere**.

On a non-top-level route (`showNavBar = false`, `showFloatingShortsHud = true`):

- `contentBottomInset = systemBottomInset + 16.dp` (`LauncherActivity.kt:632`), so content clears `systemBottomInset + ~26..40.dp` depending on the screen's `+10..+22.dp`.
- HUD occupies `systemBottomInset + 18..106.dp` (`LauncherActivity.kt:903`).
- **Overlap ≈ 66..80 dp** on Details, Search, Offline, Customize Home/Navigation, etc.

---

## 3. Design system and reusable components

### 3.1 Single source of truth (positive)

`ui/theme/DesignEngine.kt:19-30` documents `EmbyDesign` as the single visual identity; `ui/theme/Theme.kt:34-42` wires `EmbyDesign.colorScheme/typography/shapes` into Material 3; `LauncherColors` (`Theme.kt:15-32`) are compatibility aliases. Tokens include:

- Colors (`DesignEngine.kt:32-66,200-228`): authentic Emby green `#52B54B` / bright `#77D46F`, charcoal surfaces `#090C0F` → `#1C2631`, text hierarchy and semantic states.
- Typography (`:330-424`): complete M3 scale 36 sp `displayLarge` → 11 sp `labelSmall`, editorial tracking (`:192-196`).
- Spacing (`:98-111`), radii (`:113-123`), sizes (`:125-145`), elevation (`:147-154`), states (`:156-165`), motion (`:167-174`, `fastMs 120 / standardMs 200 / slowMs 300`), artwork aspects (`:177-189`), 7 glass levels (`:68-95,248-320`, `supportsBackdropBlur = false` at `:320`).

### 3.2 Component layers

- **Design-system layer** (`ui/design/EmbyComponents.kt`): `GlassSurface` (`:102-167`), `MatteCard` (`:171-192`), `EmbyPrimaryButton`/`SecondaryButton`/`GhostButton`/`IconButton`/`GlassPillButton` (`:199-412`), `EmbyChip`/`MediaPill` (`:416-482`), `EmbySectionHeader` (`:486-522`), `EmbyOverline` (`:526-533`), `EmbyTopBar` (`:544-616`), `MenuAvatarButton`/`BrandMark` (`:619-666`), `EmbyFloatingNavBar`/`NavBarItem` (`:686-760`), `FloatingShortsButton` (`:768-849`), `EmbySidebarContent`/`EmbyProfileDialog` (`:860-1142`).
- **Legacy wrapper layer** (`ui/Components.kt`): `MediaCard` (`:252-360`), `CompactMediaCard` (`:367-424`), `SectionHeader` (`:427-433`, delegates to `EmbySectionHeader`, unused), `LauncherLoading`/`ErrorState`/`EmptyState`/`InlineErrorBanner` (`:450-592`), `MetaPill` (`:634-648`), `bottomScrimBrush()` (`:651-657`), `OnLifecycleResume` (`:705-718`).
- **Icons:** Material Icons `rounded.*` throughout (`HomeScreen.kt:23-27`, `EmbyComponents.kt:34-38`, `LauncherActivity.kt:33-44`) plus two custom vector drawables (`app/src/main/res/drawable/ic_horizontal_video.xml`, `ic_shorts_vertical.xml`) and XML glass/scrim drawables duplicating Compose treatments.

### 3.3 Evaluation against `landing-page-design` (adapted to native Compose)

The skill is web-oriented; per `AGENTS.md` its principles are applied to native Android UI rather than copied verbatim. Web-only rules (Tailwind classes, `IntersectionObserver`, `text-wrap: balance`, `noindex`/SEO, Phosphor/Solar/Iconamoon icons, strictly flat backgrounds) are **adapted or consciously deferred** where they conflict with Material 3, Coil, Compose, and the established Emby glass-matte identity.

| Principle (adapted) | Current state | Assessment / gap |
|---|---|---|
| Clear visual hierarchy, one primary action per view | Home has both a fixed global title + welcome row + hero (Play + Details) + per-section "See all" + floating nav + two Shorts pills | **Weak**: four competing control clusters; no single dominant above-the-fold action; two stacked headers (`LauncherActivity.kt:694-703`, `HomeScreen.kt:110-116`) |
| Named type styles on a disciplined scale | `EmbyDesign.typography` defines all M3 styles; screens use them consistently | **Good**, but `EmbyDesign.typography` uses `FontWeight.Bold` on display/headline (skill caps at semibold/bold — acceptable at "bold", no 900); many `maxLines = 1/2` truncations (`HomeScreen.kt:196-201,452-466`; `EmbyComponents.kt:499-515,752-758`) |
| Tokenized spacing & nested radius discipline | `EmbySpacing`/`EmbyRadius` exist, but only `screenHorizontal` (16 dp) and `cardGap` (12 dp) are broadly used; `HomeScreen.kt` has dozens of ad-hoc values (`:192,222-223,250,257,295,390,433,498`) and hardcoded scrim colors (`:409-413,420-427`); `MediaPill` `Color(0x99000000)` (`EmbyComponents.kt:466`), `bottomScrimBrush()` (`Components.kt:651-657`) | **Gap**: token drift; `EmbyDesign.elevation`, `motion.standardMs/slowMs`, most spacing tokens, `EmbyInsets` unused |
| Full interactive state set (hover/active/focus/loading/empty/error) | `EmbyStateTokens` (`DesignEngine.kt:157-165`), `GlassSurface` pressed/hover scale (`EmbyComponents.kt:777-788`), loading skeleton, error/empty states exist | **Partial**: Home skeleton is non-scrollable and ignores `bottomInset` (`HomeScreen.kt:217-283`); error state ignores inset (`Components.kt:476`); "See all" has no semantics role (`HomeScreen.kt:507-515`); `minTouchTarget = 48.dp` (`DesignEngine.kt:132`) violated by refresh `40.dp`, hero buttons `38.dp`/`34.dp`, nav item `46.dp`, Shorts pills `40.dp` |
| Weighted, decelerating motion; respect reduced motion | `FastOutSlowInEasing` / 120 ms color/scale animations on nav and HUD (`EmbyComponents.kt:720-729,780-797`); `HomeScreen.kt` has **zero** transitions; `crossfade(false)` on artwork (`Components.kt:177`) | **Partial**: abrupt state swaps; no reduced-motion check; unused `standardMs/slowMs` |
| Content realism and calm, specific system messages | Real product copy; system messages are generally specific ("Your saved sign-in is safe…", `LauncherActivity.kt:467`) | **Good**, except stale copy in `ui/CustomizeHomeScreen.kt:143` referencing a "Connect as Remote" button absent from Home, and stale doc setting `shorts_show_in_navigation` (see P8) |
| Responsive layout checked at ~390 dp | `BoxWithConstraints` `wide = maxWidth >= 840.dp` (`HomeScreen.kt:76`) is the only adaptive breakpoint; fixed hero height `230.dp` (`DesignEngine.kt:139`) and fixed card widths (`HomeCustomization.kt:18-21`) | **Gap**: no small-phone or landscape/tablet grid adaptation; hero content can overflow/clip under large font scale (`HomeScreen.kt:386-394,429-484`) |

---

## 4. Confirmed problems (exact source references)

### P0-1 — Critical: any forced reconnect destroys `NavHost`, its back stack, and all destination ViewModels
- **Evidence:** `LauncherActivity.kt:235-275` (`when (sessionState)`), `:265-272` (`key(state.session.profileKey, state.session.userId) { LauncherScaffold(...) }`), `:588` (`rememberNavController()`), `:733-740` (`NavHost(..., startDestination = Routes.HOME)`).
- **Trigger:** `LauncherViewModels.kt:80-86` (`onAppResumed`), `:269-304` (`observeNetwork()`; `state is SessionState.Active && hasSaved -> launchRestore(force = true)` at `:291-295`), `:218` (`retrySession`). `EmbyRepository.kt:362-399` unconditionally commits `SessionState.Restoring` at `:396` (and `Reconnecting` at `:553,637`) whenever `force = true`.
- **Impact:** A Wi-Fi/mobile handoff, returning from Remote Control (`MainActivity` → `finish()` → `ON_RESUME`), or any transient reconnect unmounts `LauncherScaffold`, discards `rememberNavController()` and every `appViewModel` (including `HomeViewModel.savedScrollIndex/Offset = 0`, `started = false`), and returns the user to `Routes.HOME` with the loading skeleton (`HomeScreen.kt:78-80`). **Directly explains lost pages, buttons, and scroll after multi-page navigation.**

### P0-2 — Critical: bottom nav visibility and content insets jump on route and async `navState.visible` changes
- **Evidence:** `LauncherActivity.kt:603-633`:
  ```kotlin
  val isTopLevel = remember(currentRoute, backStackEntry, navState.visible) { ... } // :615-624
  val showNavBar = !isShorts && isTopLevel && navItems.isNotEmpty()                 // :625
  val showFloatingShortsHud = currentRoute != Routes.SETTINGS                       // :627
  val contentBottomInset = if (isShorts) 0.dp
      else systemBottomInset + if (showNavBar) 86.dp else 16.dp                     // :629-633
  ```
- **Backend coupling:** `LauncherActivity.kt:599-601` calls `navViewModel.loadLibraries(force = true)` on session/profile change; `LauncherViewModels.kt:1257` clears `_libraries.value = emptyList()` before `repository.getViews()` (`:1258`); `NavigationViewModel.state` (`combine` of `preferences.navLayout`, `_libraries`, `_librariesLoading`, `_librariesError`, `_message` at `:1220-1243`) recomputes `visible` on every emission; `mergeLibraryShortcuts` (`NavCustomization.kt:204-221`) reverts shortcut labels/routes to saved values while `views.isEmpty()` (`:209`).
- **Impact:** Navigating to a library that is not a customized shortcut, or navigating while `getViews()` is loading/failing, removes the bottom nav bar and drops `contentBottomInset` by **70 dp**; when the response arrives, the bar reappears. `LocalEmbyContentBottomInset` is consumed by `HomeScreen.kt:107`, `SettingsScreen.kt:130`, `LibraryScreens.kt:195,468,511,1415`, `DetailsScreen.kt:109`, `SearchScreen.kt:107`, `OfflineScreens.kt:135`, `CustomizeHomeScreen.kt:95`, `CustomizeNavigationScreen.kt:108`.

### P0-3 — Critical: `staticCompositionLocalOf` forces whole-`NavHost` recomposition on every inset change
- **Evidence:** `ui/design/EmbyComponents.kt:84` `val LocalEmbyContentBottomInset = staticCompositionLocalOf { 0.dp }`, provided at `LauncherActivity.kt:732` with the dynamic `contentBottomInset` (`:628-633`).
- **Impact:** Unlike `compositionLocalOf`, `staticCompositionLocalOf` does not track individual reads; changing the value recomposes the **entire provider subtree** (all `NavHost` destinations) on every route/inset/navState change. Screens holding `remember`ed scroll/pager state (`HomeScreen.kt:89-100`, `ui/ShortsScreen.kt:291-294`) and `DisposableEffect` window/orientation side effects (`ShortsScreen.kt:177-189,197-209`) can be disposed and re-run during these transitions, producing visual jumps and system-bar/orientation flicker.

### P0-4 — High: floating Shorts HUD and nav bar overlap bottom content (reserve math wrong)
- **Evidence:** `LauncherActivity.kt:628-633,880-926`; `EmbyComponents.kt:686-712,768-849`; `HomeScreen.kt:107`; unused `EmbyInsets` at `DesignEngine.kt:456-459`.
- **Impact:** ~74 dp overlap on Home and ~66..80 dp on non-top-level routes, as computed in §2.5. HUD is shown on every route except Settings (`:627`), including Details/Search/Offline. On Shorts routes the HUD uses only `.windowInsetsPadding(WindowInsets.displayCutout)` (`:892-896`), with no status/navigation bar padding while `EmbyTopBar` is hidden (`:693`).

### P1-5 — High: top-bar back button vs menu avatar inconsistency; library shortcuts lose profile/drawer entry
- **Evidence:** `LauncherActivity.kt:696-698` `showBack = currentRoute != HOME && != LIBRARIES && != SETTINGS`; `EmbyComponents.kt:568-582` `when { showBack && onBack != null -> back button; onMenu != null -> MenuAvatarButton }`.
- **Impact:** On a top-level library shortcut route (`isTopLevel = true`, `showNavBar = true`), the top bar still shows the back arrow and **removes the menu/profile avatar**. The user sees a selected bottom-nav tab plus a back button, and loses access to drawer/profile/Remote from that page.

### P1-6 — High: Home scroll restoration uses unclamped index + pixel offset while content is replaced wholesale
- **Evidence:** `HomeScreen.kt:89-100`; `LauncherViewModels.kt:366-375,392-404,421-432,461`; `HomeScreen.kt:103,117-129,347-355`; `EmbyRepository.kt:1307-1312,1340`.
- **Impact:** `Load(refresh = true)` replaces `sections` and randomized item order; conditional `"hero"`, `"inline-error"`, `"inline-warning"`, or `"home-empty"` items are inserted/removed above the rows; `HomeLayoutRules.applyLayout` (`HomeCustomization.kt:109-135`) and artwork size toggles (`HomeScreen.kt:365-374`, `Components.kt:269-279`) change row heights. A fixed `firstVisibleItemIndex + offset` therefore lands on a different section, jumps, or points past the new list. `savedScrollIndex` is only written in `onDispose` (not saved via `rememberSaveable`), so process death loses it. `load()` also drops concurrent `refresh()`/`retry()` calls while a job is active (`LauncherViewModels.kt:407`).

### P1-7 — High: distributed back handling and duplicated ViewModel instances
- **Evidence:** `LauncherActivity.kt:9` (unused `BackHandler` import), `:659-663` (`onBack` never finishes), `ui/ShortsScreen.kt:211-213`, `ui/LibraryScreens.kt:382`, `LauncherViewModels.kt:598,901-925` (private folder stack), `LauncherActivity.kt:592` vs `:808-810` (two `NavigationViewModel` instances with different scopes), `:639` (`restoreState = true`), `LibraryScreens.kt:374` (`key = "library-$viewId-$collectionType"`).
- **Impact:** Back behavior depends on hidden ViewModel state (`LibraryViewModel.stack`) rather than the visible route; returning to a library can restore a deep folder stack; the Activity-scoped bar VM and destination-scoped customization VM independently call `getViews()` (`LauncherViewModels.kt:1252-1267`, `ui/CustomizeNavigationScreen.kt:89`) and can temporarily disagree.

### P1-8 — Medium: dead routes and stale documentation/settings drift
- **Evidence:** `LauncherActivity.kt:137-140,751-774,951-953`, `ui/LibraryScreens.kt:289` — `MOVIES`/`TV`/`MUSIC` destinations and `CategoryScreen` have **no navigation callers**. `NavCustomization.kt:98-106,258-284` accepts arbitrary saved routes, so a legacy persisted entry (`"movies"`, `"search"`, etc.) renders a nav-bar item whose destination has `showNavBar = false` (`:615-625`). `ui/CustomizeHomeScreen.kt:143` mentions a "Connect as Remote" button on Home that does not exist (`HomeScreen.kt`); `EMBY_Launcher_Android_Implementation.md:198` documents a `shorts_show_in_navigation` setting that is absent from source (`ShortsSettings` at `EmbyLauncherApp.kt:171-188` has no such field; `LauncherActivity.kt:627` hardcodes HUD visibility).

### P2-9 — Medium: visual-system gaps and missing states
- Unused tokens: `EmbyInsets` (`DesignEngine.kt:456-459`), most `EmbySpacing` values (`:98-111`), `EmbyDesign.elevation` (`:148-154`), `motion.standardMs/slowMs` (`:170-171`).
- Hardcoded offsets/colors in Home (`HomeScreen.kt:192,222-223,250,257,295,390,409-413,420-427,433,498`), `EmbyComponents.kt:466`, `Components.kt:651-657`; inconsistent `CompactMediaCard` progress `3.dp`/radius `2.dp` (`Components.kt:410-418`) vs `EmbyDesign.artwork.progressHeight = 4.dp` (`DesignEngine.kt:188`, `Components.kt:321,327`).
- Touch targets below `EmbyDesign.sizes.minTouchTarget = 48.dp` (`DesignEngine.kt:132`): Home refresh `40.dp` (`HomeScreen.kt:210`), hero buttons `38.dp`/`34.dp` (`:475,481`), "See all" clickable `Text` (`:507-515`, no semantics), `NavBarItem` `46.dp` (`EmbyComponents.kt:732`), `FloatingShortsButton` `40.dp` (`:816`), `EmbyIconButton` default `42.dp` (`:329`).
- `HomeLoadingSkeleton` (`HomeScreen.kt:217-283`) is a non-scrollable `Column` ignoring `bottomInset`; `LauncherErrorState` (`Components.kt:469-507`) ignores `bottomInset`; `HomeScreen.kt:77-88` hard-swaps states with no transition; no pull-to-refresh; no reduced-motion handling.
- Two stacked headers on Home (`LauncherActivity.kt:694-703` + `HomeScreen.kt:110-116`).
- `HomeHeroCard` (`HomeScreen.kt:386-394,429-484`) uses a fixed height and `.clip(shape)` with bottom-aligned unbounded `Column`, so large font scale/long text can clip upward; meta pills truncated with `take(3/5)` (`:447`).
- Hero selection ignores user section order (`HomeScreen.kt:347-355`) and duplicates the chosen item in its section row; `heroItemFor` can pick a non-playable library folder (`:354`), yielding a hero without Play.

### P2-10 — Medium: Clean Architecture deviations (per `android-clean-architecture` skill)
- **Single module, no domain/use-case layer:** `settings.gradle.kts:18`, `app/build.gradle.kts:4-7,111-137`; no `*UseCase` classes. Pure rules (`HomeLayoutRules`, `NavCustomizationRules`, `PlaybackResolver`, `ShortsClassifier`) exist as objects but are not orchestrated through UseCases.
- **Dependency direction inverted:** ViewModels depend on concrete `EmbyRepository`, `AppPreferences`, `AppContainer` (`LauncherViewModels.kt:335-338,627-633,994-999,1360-1363,1590`; `ShortsViewModel.kt:68-71`; `OfflineViewModels.kt:64,233`); `ui/AppViewModel.kt:16` downcasts `applicationContext as EmbyLauncherApp`. Manual service locator `AppContainer` (`EmbyLauncherApp.kt:38-133`) + static `EmbyLauncherApp.instance` (`:31-35`); no Hilt/Koin.
- **Positive partial inversion:** `EmbyRepository.kt` defines `EmbyTransport` (`:27`), `EmbyAuthGateway` (`:48`), `EmbySessionStorage` (`:60`), `EmbyDiscovery` (`:113`) with Android adapters in the same file; `ShortsIndexStore` (`ShortsIndexStore.kt:17`), `PreferenceStore` (`EmbyLauncherApp.kt:140-146`); `EmbyRepository.kt` and `ShortsRepository.kt` contain no `android.*` imports.
- **Fat ViewModels/Repositories:** `LauncherViewModels.kt` (1,650 lines, 10 ViewModels; server query/filter/playback-queue business rules at `:670-745,1541-1575,1720-1800`), `EmbyRepository.kt` (~1,788 lines, 40+ public suspend functions; auth, discovery, Home, items, reports, error classification), `LauncherRepository.kt` (1,107 lines combining SQLite schema/queries, JSON, indexing, backup), `OfflineViewModels.kt:86-134,247-312` parses raw JSON inside the ViewModel and accepts `android.content.Context` (`:141-186`).
- **Process-lifetime coroutine scopes:** `EmbyLauncherApp.kt:48` `appScope`, `EmbyRepository.kt:289` `reportScope`, `ShortsRepository.kt:84` `scope` (SupervisorJob, never cancelled; no `GlobalScope`).
- **Two disconnected Home caches:** `EmbyRepository.cachedHome()` (`:311-334`) is used only by `HomeLayoutViewModel` (`LauncherViewModels.kt:500-511`), while `HomeViewModel` always calls `repository.loadHome()` (`:421`).
- **No UI lifecycle tests:** `app/src/test/java/com/mediaremote/app/` has 12 test files covering pure rules/repositories, but no references to `HomeViewModel`, `NavigationViewModel`, `onResume`, or `savedScroll`.

---

## 5. Root-cause chain: why buttons/UI become misplaced or disappear after multi-page navigation

1. **User navigates Home → Details → Library → Settings → Customize Navigation → Shorts.** `navigateTop` saves/restores destination state (`LauncherActivity.kt:635-641`), while `showNavBar`, `isTopLevel`, and `contentBottomInset` are recomputed on every route change (`:603-633`) and provided via `staticCompositionLocalOf` (`EmbyComponents.kt:84`) → whole `NavHost` subtree recomposes, bottom padding flips between `+86.dp` and `+16.dp`, and the Shorts HUD jumps between `bottom = 82.dp` / `18.dp` / `CenterStart` (`:892-905`).
2. **While `getViews()` is reloading on session/profile change** (`LauncherActivity.kt:599-601` → `LauncherViewModels.kt:1257`), `navState.visible` briefly loses library shortcuts (`NavCustomization.kt:209`), so a library route is no longer `isTopLevel` (`:618-621`), the bottom nav bar disappears, and `contentBottomInset` drops another 70 dp. Any library route opened from `LibrariesScreen` (`:778-780`) that was never added as a shortcut has `showNavBar = false` permanently, even though it is a primary destination.
3. **On any network change or app resume**, `LauncherViewModels.kt:291-295` triggers `restoreSession(force = true)`, `EmbyRepository.kt:396` publishes `Restoring`, `LauncherRoot` swaps out `key(profileKey, userId) { LauncherScaffold }` (`LauncherActivity.kt:265-272`), and `rememberNavController()` (`:588`) dies with the entire back stack and all destination ViewModels. The app reappears at `Routes.HOME` (`:735`) with the skeleton; bottom nav and Shorts HUD reappear in their Home positions while the previously open page and its buttons are gone.
4. **Returning to Home after the back stack survives** (short round-trip without reconnect): `savedScrollIndex/Offset` (`HomeScreen.kt:89-100`) are restored against a `sections` list that may have been replaced by `onResume()` refresh (≥ 15 s; `LauncherViewModels.kt:392-404`), reordered by `HomeLayoutRules.applyLayout`, or prefixed by an inline error/warning banner (`HomeScreen.kt:117-129`), so rows and hero appear shifted or replaced; the Shorts HUD (~88 dp tall) continues to cover the bottom-right ~74 dp of feed content (`§2.5`).
5. **Tapping a library shortcut in the bottom nav** sets `showBack = true` (`LauncherActivity.kt:696-698`), and `EmbyTopBar` (`EmbyComponents.kt:568-582`) replaces the menu/profile avatar with a back arrow — a button visibly disappears even on a top-level destination.
6. **Nested library folders** push onto `LibraryViewModel.stack` with a private `BackHandler` (`ui/LibraryScreens.kt:382`), so system back changes the toolbar/screen contents without changing `currentRoute`, `showNavBar`, or `contentBottomInset` — controls appear to change position relative to the page without any navigation event.

All six steps are backed by the exact lines cited; none require speculation about runtime state to explain the reported symptoms.

---

## 6. Prioritized modernization plan

> **Status (2026-12-23):** Phases 0, 1 and the Home/navigation parts of Phase 2 were implemented
> as recorded in "Implementation status" above; the Phase 3 Clean Architecture extraction
> remains the next planned refactor. The table below preserves the original plan wording.

The plan is **incremental and preservation-first**: no module rewrite, no WebView removal, keep `DesignEngine.kt` as the single visual source of truth, and keep the existing Emby green / glass-matte identity.

### Phase 0 — Stop losing navigation state and overlapping controls (P0)

| # | Change | Files | Validation |
|---|---|---|---|
| 0.1 | Hoist `rememberNavController()` and the `NavHost` scaffold **above** the `when (sessionState)` / `key(profileKey, userId)` boundary, or preserve the nav controller's `NavHostController` + `ViewModelStore` across `Restoring`/`Reconnecting` by keeping `LauncherScaffold` mounted behind a non-destructive connection overlay. Suppress `observeNetwork()` forced `restoreSession` while already `Active` unless validation actually fails (keep silent background revalidation). | `LauncherActivity.kt:205-278,588,733-740`; `LauncherViewModels.kt:80-86,269-304`; `EmbyRepository.kt:362-399` | New JVM/Robolectric or Compose navigation test: navigate 3 routes → trigger `onAvailable` → assert route and back stack unchanged. |
| 0.2 | Replace `staticCompositionLocalOf` with `compositionLocalOf` for `LocalEmbyContentBottomInset`; derive it from **actual overlay heights** (nav bar + HUD) instead of hardcoded `86/16/82/18 dp`. Use `EmbyInsets` tokens or delete them so there is one source of truth. | `ui/design/EmbyComponents.kt:84`; `LauncherActivity.kt:628-633,880-926`; `ui/theme/DesignEngine.kt:456-459` | Assert computed reserve ≥ nav bar height + HUD height for both `showNavBar` states; verify no full-subtree invalidation on inset change. |
| 0.3 | Define an explicit **top-level destination set** from the navigation graph/preferences persisted independently of `getViews()` results; never clear `_libraries` with `force = true` on every session emission (keep last known libraries while refreshing). Scope HUD visibility to routes where it is intended (e.g. Home/Libraries/Shorts), not `currentRoute != SETTINGS`. | `LauncherActivity.kt:599-601,615-627`; `LauncherViewModels.kt:1220-1267`; `NavCustomization.kt:204-221` | Navigate to a library with `getViews()` in flight/error → nav bar stays visible and `contentBottomInset` stable. |
| 0.4 | Give every screen's scrollable content `contentPadding` from the single inset and make `HomeLoadingSkeleton` / `LauncherErrorState` respect it and be scrollable if taller than viewport. | `HomeScreen.kt:107,217-283`; `Components.kt:469-507`; all `LocalEmbyContentBottomInset` consumers listed in P0-2 | 390 dp viewport check: no bottom control covered at end of list/loading/error states. |

### Phase 1 — Unify back stack, Home scroll, and top-bar affordances (P1)

| # | Change | Files | Rationale |
|---|---|---|---|
| 1.1 | Use `isTopLevel` (not the hardcoded three-route check) to choose between back arrow and menu avatar in `EmbyTopBar`; keep profile/drawer reachable from every top-level route. | `LauncherActivity.kt:696-703`; `EmbyComponents.kt:568-582` | Fixes P1-5. |
| 1.2 | Replace `LibraryViewModel.stack` private back stack with NavController destinations (or expose stack depth to the scaffold so `showNavBar`/insets and back handling stay consistent). | `ui/LibraryScreens.kt:382`; `LauncherViewModels.kt:598,901-925` | Fixes P1-7. |
| 1.3 | Anchor Home scroll restoration to a **stable section/item key** (e.g. `firstVisibleSectionId` + offset), clamp saved index after `HomeLayoutRules.applyLayout`, and persist via `rememberSaveable` or a saved-state handle; avoid wholesale `sections` replacement on `onResume()` when no newer server revision exists. | `HomeScreen.kt:89-100`; `LauncherViewModels.kt:366-375,392-404,421-432` | Fixes P1-6. |
| 1.4 | Share a single `NavigationViewModel` (Activity-scoped) or move library list into `AppContainer` flow; remove legacy `MOVIES`/`TV`/`MUSIC` destinations and reject non-graph routes in `NavCustomizationRules.sanitize`. | `LauncherActivity.kt:592,751-774,808-810`; `NavCustomization.kt:98-106`; `ui/CustomizeNavigationScreen.kt:89` | Fixes P1-7, P1-8. |
| 1.5 | Fix Home hero rule (respect user order, avoid non-playable hero, avoid duplicate hero item) and centralize `isMyMediaSection`/`sectionAspect` with the repository's classification. | `HomeScreen.kt:177-181,347-363`; `EmbyRepository.kt:1267-1273` | Fixes P2-9. |
| 1.6 | Correct stale copy/docs (`CustomizeHomeScreen.kt:143`, `EMBY_Launcher_Android_Implementation.md:198`) and manifest comment (`AndroidManifest.xml:21-29`). | As listed | Removes misleading guidance. |

### Phase 2 — Premium UI/UX convergence (adapted `landing-page-design`, P2-9)

1. **Hierarchy:** collapse the double Home header into one fixed brand/title bar plus a single contextual welcome/actions row with **one primary above-the-fold CTA** (hero Play/Resume); move refresh into an overflow or pull-to-refresh; keep floating nav and Shorts HUD as a single, reserved bottom "control zone" with independent zones for nav bar and feed pills.
2. **Token discipline:** migrate remaining hardcoded paddings/spacers/colors in `HomeScreen.kt`, `EmbyComponents.kt`, and `Components.kt` to `EmbySpacing`, `EmbyRadius`, `EmbyColors`, and `EmbyDesign.artwork` (including `progressHeight`), then delete duplicate pill/scrim helpers (`SectionHeader`, `MetaPill` vs `MediaPill`, `bottomScrimBrush`, `LauncherColors` once call sites are migrated).
3. **Named type styles:** define semantic text styles mapped 1:1 to `EmbyDesign.typography` (`heading-*`, `title-*`, `body-*`, `button-*`, `caption-*`) and replace scattered style overrides; verify legibility at 1.0×/1.3× font scale and 390 dp width, with no clipped hero content.
4. **Motion and states:** add subtle, decelerating `FastOutSlowInEasing` transitions for loading→content, banner insert/remove, and destination changes; honor `Settings.System` font/animation scale (reduced motion) by substituting opacity-only fades; complete hover/active/focus/loading/empty/error states on every control, with `minTouchTarget = 48.dp` and explicit semantics/`Role` on "See all" and nav items.
5. **Native adaptation notes (intentional departures from web-only rules):** keep Material 3 `rounded.*` icons (native platform consistency, no Phosphor/Solar web icon dependency); keep layered glass-matte gradients where they encode Emby's established visual identity, while eliminating accidental ad-hoc gradients; no SEO/`noindex`, `IntersectionObserver`, or Tailwind scale in Compose.

### Phase 3 — Incremental Clean Architecture refactor (per `android-clean-architecture`)

Preserve behavior while introducing boundaries over time (no big-bang rewrite):

1. **Extract pure domain rules and UseCases** from ViewModels into a `core`/`domain` layer (pure Kotlin, no `android.*`): e.g. `LoadHomeUseCase`, `ResolveNavigationTopLevelUseCase`, `RestoreSessionPolicy`, `BuildLibraryQueryUseCase`, `PlanPlaybackQueueUseCase`; reuse existing pure objects (`HomeLayoutRules`, `NavCustomizationRules`, `PlaybackResolver`, `ShortsClassifier`).
2. **Introduce repository interfaces in the domain layer** (`EmbyRepositoryContract`, `LauncherRepositoryContract`, `NavigationPreferencesContract`) and have ViewModels depend on interfaces rather than concrete `EmbyRepository`/`AppContainer`; move JSON mapping out of `OfflineViewModels.kt` into the data layer (`SKILL.md:138-161`); keep `EmbyRepository`/`ShortsRepository` free of Android imports.
3. **Split fat repositories into focused DataSources** (auth/session, discovery, home, items/library, playback reports, offline cache, local media index) and introduce DAO-style separation for `LauncherRepository.kt`; keep `AppContainer` as the composition root during transition, considering Hilt/Koin only if testability requires it.
4. **Add UI-state lifecycle tests** first (Phase 0/1 regressions), then ViewModel tests with fake repositories: session-reconnect preserving back stack, navState loading preserving bottom bar, keyed Home scroll restoration, top-level back/menu affordance.

---

## Appendix: evidence index

- **Navigation & scaffold:** `app/src/main/java/com/mediaremote/app/LauncherActivity.kt:120-278,557-579,581-965`
- **Home & design system:** `app/src/main/java/com/mediaremote/app/ui/HomeScreen.kt`, `ui/HomeCustomization.kt`, `ui/design/EmbyComponents.kt`, `ui/theme/DesignEngine.kt`, `ui/theme/Theme.kt`, `ui/Components.kt`
- **Other screens:** `ui/LibraryScreens.kt`, `ui/DetailsScreen.kt`, `ui/SettingsScreen.kt`, `ui/SearchScreen.kt`, `ui/OfflineScreens.kt`, `ui/ShortsScreen.kt`, `ui/AuthScreen.kt`, `ui/CustomizeHomeScreen.kt`, `ui/CustomizeNavigationScreen.kt`
- **State & data:** `LauncherViewModels.kt`, `OfflineViewModels.kt`, `ShortsViewModel.kt`, `ui/AppViewModel.kt`, `NavCustomization.kt`, `EmbyRepository.kt`, `LauncherRepository.kt`, `EmbyLauncherApp.kt`, `OfflineCacheProvider.kt`, `ShortsRepository.kt`
- **Legacy & player:** `MainActivity.kt`, `PlayerActivity.kt`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/themes.xml`, `app/src/main/res/layout/activity_player.xml`, `app/src/main/assets/www/`
- **Build & tests:** `app/build.gradle.kts`, `settings.gradle.kts`, `app/src/test/java/com/mediaremote/app/` (12 files), `EMBY_Launcher_Android_Implementation.md`, `README.md`

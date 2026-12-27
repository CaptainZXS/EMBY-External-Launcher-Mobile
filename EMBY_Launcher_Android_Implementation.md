# EMBY External Launcher for Android — Implementation Notes (v2.0.0)

This document describes the standalone **EMBY External Launcher** implementation built from the
`EMBY Theater APP REA Invastigation Docs` reference and layered on top of the existing
Android remote-control shell (`com.mediaremote.app`). The existing WebView remote remains
available and is kept isolated from the new Compose launcher UI.

- Application ID / namespace: `com.mediaremote.app`
- App label: `EMBY External Launcher`
- Version: `2.0.0` (versionCode `2`)
- Minimum Android: API 24; target: API 34; compile: API 36
- Stack: Kotlin 1.9.22, Jetpack Compose (Material3, Navigation Compose, Coil 2.6),
  AndroidX Media3/ExoPlayer 1.7.1, Android Keystore (AES-256-GCM), native `HttpURLConnection`
  clients, and the original WebView remote shell — all styled by the centralized
  `EmbyDesign` Premium Design Engine (`ui/theme/DesignEngine.kt`).

## Implemented features

### 1. Emby authentication and secure sessions
- Automatic LAN server discovery (Emby UDP 7359, `DiscoveryClient`) with normalized results.
- Manual server URL/port entry, validated with `GET /System/Info/Public` before credentials
  are sent (`EmbyAuthClient.preflight`).
- Username/password sign-in directly against Emby (`POST /Users/AuthenticateByName`), with
  explicit `X-Emby-Authorization` client/device metadata and token validation.
- Multi-profile session storage (`EmbySessionStore`) in Android Keystore AES-256-GCM.
  Only non-secret profile metadata lives in SharedPreferences. The token is never written to
  JavaScript, localStorage, or URLs.
- Automatic session restore on launch, including server metadata refresh. Temporary network
  failures (`HTTP 0`, `5xx`, timeouts) produce an `Offline` state while retaining the saved
  token; only `401`/`403` marks the session `Expired` and preserves the profile for re-login.
- Explicit sign-out revokes on the server when reachable (`POST /Sessions/Logout`) and always
  clears the local token. Saved servers can be switched or removed in Settings.

### 2. Home dashboard (configurable premium feed)
- Server-driven home sections via `GET /Users/{id}/HomeSections` and
  `GET /Users/{id}/Sections/{sectionId}/Items`, with loading and partial-section handling.
- **My Media row**: the user's real Emby libraries (`GET /Users/{id}/Views`) are always shown
  as a **My Media** section — used directly when the server HomeSections already include it,
  otherwise injected at the top of the server/fallback feed. Tapping a library card or
  **See all** navigates to the real library route (`library/{viewId}?title=…&collectionType=…`)
  so Movies/TV/Music/box-sets open their actual Emby folders/items/details/playback; no
  hardcoded view IDs or mock content.
- Automatic fallback when the server does not expose home sections: My Media, Continue
  Watching, Next Up, Latest Movies, Latest TV Shows, Recently Added, Continue Listening (when
  a music library exists), and Favorites, using the documented Emby item queries.
- Real server artwork and metadata (title, year, episode label, runtime, rating, genres),
  compact cinematic hero with design-engine glass actions, horizontal artwork carousels and
  progress indicators; the dashboard Remote shortcut moved to the sidebar.
- Modernized Home dashboard: a calm greeting header (user name, server context, 48 dp
  Customize Home and Refresh icon buttons) above a responsive hero for the first playable item
  in the user's section order (the hero is never duplicated in its row), with one primary
  Play/Resume CTA + Details over a token-derived scrim, `MediaPill` metadata, tokenized cards
  and section "See all" (`EmbyTextAction`, 48 dp target with semantics). Hero uses a minimum
  height instead of a fixed clipped height.
- Clean, responsive `LazyColumn`/`LazyRow` feed. The floating Shorts HUD was removed; the
  single bottom navigation bar is always mounted and content reserves
  `LocalEmbyContentBottomInset` (system inset + `EmbyInsets.bottomContentReserve`, 68 dp).
  Loading uses a pulsing token-based skeleton (scrollable, inset-aware) with `Crossfade`
  state transitions, inline error/warning banners, a redesigned empty state and an
  all-sections-hidden state linking to Customize Home; `LauncherErrorState`/`LauncherEmptyState`
  are scrollable and respect the bottom reserve.
- **Customize Home** (Settings → Home → Customize Home): drag-and-drop section reordering via
  a drag handle, per-section show/hide switches, restore-default-layout, and immediate
  application to the dashboard. Section identity is the actual Emby server section id (or the
  fallback section id); saved order and visibility are merged with whatever sections the
  server returns, new sections appear appended and enabled, and stale ids are dropped.
- **Artwork settings** (Settings → Home): global show/hide artwork toggle and four card sizes
  (Small, Medium, Large, Extra Large) that scale poster, landscape and square card widths and
  authenticated image decode widths together while preserving aspect ratios. Hiding artwork
  renders compact text-only cards and a gradient hero.
- **Persistence**: layout and artwork preferences are stored locally in the existing
  `AppPreferences` (`SharedPreferences`) under `home_section_layout_v1`, `home_show_artwork`
  and `home_artwork_size`, exposed as `StateFlow`s. They survive app/device restarts, Emby
  server reconnections/switching, navigation, and library refreshes (library refresh never
  touches preferences).
- **Performance**: lazy feed/carousels, asynchronous authenticated Coil artwork with the
  default memory/disk cache and no crossfade, an in-memory last-home cache per active profile
  for instant Customize Home entry, resume refreshes throttled to 15 seconds, and preserved
  Home scroll position is preserved by stable item key (`section-<id>`) with a clamped index
  fallback.
- Native Compose screens: `Home`, `Libraries`, library browsers (with folder routes on the
  real back stack), `Search`, `Media Details`, `Settings` (including the inline
  **Navigation Bar** section), `Customize Home`, `Shorts`, `Horizontal Videos`, `Offline`,
  and `Remote` (standalone WebView shell). The legacy dead `Movies`/`TV`/`Music` category
  routes and the separate Customize Navigation route were removed.

### 3. Libraries and browsing
- Movies and TV Shows category screens with server-sorted, paginated lazy grids.
- Full Library browser (`library/{viewId}`): grid/list toggle, paging, breadcrumb back
  navigation, and nested folder/collection browsing, with artwork-size-aware grid columns
  (Small/Medium/Large/Extra Large) and list-row thumbnail scaling.
- **Contextual library toolbar** (compact glass controls, no permanent chrome):
  - Search within the current library (debounced 300 ms `SearchTerm` query; clear/close).
  - Sort popover using real Emby metadata sort fields for the library type, plus
    ascending/descending direction (disabled for Random; random seed handled by Emby).
  - Artwork size popover (Small/Medium/Large/Extra Large) that scales grid min column width,
    list thumbnails and requested image decode widths.
  - Filters popover backed by real Emby metadata: watched status (`IsPlayed=true/false`),
    favorites (`IsFavorite=true`), genre (`Genres`) and release year (`Years`). Filter options
    come from `GET /Items/Filters` with the documented `GET /Genres` fallback, and any genres/
    years seen in loaded items are merged in. Active filters render as removable chips with a
    Clear action; empty results distinguish search/filter misses from empty folders.
  - Sort, direction and artwork size persist per library (`libsort_<viewId>`,
    `libsort_asc_<viewId>`, `libsize_<viewId>`), with per-type defaults (`sort_<type>`,
    `libsize_type_<type>`) so other libraries of the same type inherit the last choice.
- Music browser with Albums, Artists and Songs tabs, album/artist navigation, and track lists;
  the same compact search/sort/artwork-size controls apply across tabs with persisted prefs.
- Libraries screen listing all server views/collections as glass cards with real icons/types.
- Search screen (reachable as a route; no global top-bar search icon) with grouped results.
- Loading, empty, error, offline and retry states throughout; pagination avoids re-fetching
  already loaded pages.

### 4. Artwork and metadata
- Authenticated artwork loaded with Coil using per-request `X-Emby-Token` headers (and the
  existing authenticated native image proxy for legacy WebView usage). Item IDs, tags, image
  types, max width and quality are URL-encoded; server tokens are stripped from media URLs
  (`PlaybackResolver.stripTokenQueryParams`).
- Details pages show hero backdrop, primary/parent artwork, overview, genres, official and
  community ratings, runtime, production year, play/resume, favorite/watched mutations,
  and metadata rows for video/audio streams.
- Related content: seasons and episodes for series, album tracks for music albums, artist
  albums, and similar items for movies/series.

### 5. Media playback (Media3 / ExoPlayer)
- Native `PlayerActivity` (not exported) launched from Compose with a JSON queue.
- Playback resolution (`PlaybackResolver` + `POST /Items/{id}/PlaybackInfo`):
  Direct Play, Direct Stream, and HLS transcode fallback, including a DeviceProfile that
  advertises Android-decoded containers/codecs and text subtitle support.
- Audio items resolve through the `/Audio/...` endpoints; video through `/Videos/...`.
- External text subtitle tracks (SRT, WebVTT, ASS/SSA) are side-loaded; bitmap subtitle
  formats are intentionally not advertised.
- Seeking, playback speed, audio/subtitle track selection, resume position, next-episode
  auto-advance (controlled by the auto-play setting), queue navigation, and Emby playback
  reporting (`/Sessions/Playing`, `/Sessions/Playing/Progress`, `/Sessions/Playing/Stopped`).
- Playback request headers include client, version, device name/ID and `X-Emby-Token`; a
  `401`/`403` surfaces an explicit expired-session error. Tokens are removed from media URLs.

### 6. Remote Control (independent of Emby)
- The existing full WebView remote (touchpad, keyboard, media controls, live background,
  playback overlay) is preserved when launched normally.
- The launcher exposes **Remote** from the sidebar (separate minimal entry beside the profile
  card), connection/offline/error screens, and Settings. This starts `MainActivity` with
  `EXTRA_REMOTE_ONLY=true` and URL `index.html?remoteOnly=1`. The global top-bar Remote
  shortcut and old tablet rail were removed in the navigation redesign.
- In remote-only mode:
  - Emby storage and auth clients are **never initialized** (`MainActivity`); every Emby JS
    bridge method returns early.
  - JavaScript does not load or initialize the Emby library/session and does not read or
    write receiver secrets in localStorage. Receiver host/port live in non-secret
    SharedPreferences; PIN/token live in the Keystore-backed `RemoteSecretStore`, keyed by
    receiver address. Both PIN and token are kept so re-pairing is possible after token
    expiry.
  - Receiver discovery uses the existing Windows receiver UDP 8765 probe, with a receiver
    list, manual host/port entry (default port 8765), PIN entry, reconnect on
    `AUTH_REQUIRED`, and token expiry fallback to PIN + error reporting.
  - Remote connection errors never affect the Emby session; Emby logout/login never affects
    the receiver connection. The remote can be used without any Emby login at all.
  - An exit action returns to the launcher (`exitRemote()`), and the remote-only page hides
    library/player-settings UI and updates its labels to EMBY External Launcher.

### 7. Premium Design Engine and design system
- **`ui/theme/DesignEngine.kt` is the single source of truth** for the entire app:
  - Palette: authentic Emby green family (`accent #52B54B`, `accentBright #77D46F`,
    `accentDeep #358A33`, `accentSoft`) on deep charcoal surfaces (`background #090C0F`,
    `backgroundDeep #05070A`, `surface #10161C`, `surfaceElevated #161E26`,
    `surfaceHigh #1C2631`), borders/dividers, primary/secondary/muted text, on-media text,
    error/warning/info and overlay/scrim tokens. All old accent colors (`#63D67F`) were
    replaced across Compose, native XML drawables/layouts, launcher icon and Remote WebView.
  - Typography hierarchy (`EmbyDesign.typography`: display/headline/title/body/label scales),
    spacing scale (`xxs`…`xxxl`, screen horizontal 16dp, card gap 12dp, section gap 18dp),
    radius scale (`xs` 8dp … `xxl` 26dp, poster 12dp, pill), icon/size tokens
    (`EmbySizes`: top bar 52dp, bottom nav 58dp, nav item 48dp, nav padding 5dp, bottom gap
    10dp, touch target 48dp, hero heights 236/320dp, grid minimums), elevation tokens, motion
    durations/easings (`EmbyMotion`), artwork tokens
    (aspects, image decode widths, progress height), editorial tokens, and component-state
    tokens (`EmbyStateTokens`: selected/pressed/disabled/focus/loading).
  - Glass-matte levels (`GlassLevel.NAVIGATION`, `FAB`, `PANEL`, `DIALOG`, `CONTROL`,
    `HEADER`, `PILL`) with translucent dark top/bottom tints, hairline border, highlight,
    elevation and reserved blur radius. Compose 1.6 has no backdrop-blur modifier, so
    `EmbyDesign.supportsBackdropBlur == false` and `GlassSurface` renders the documented
    graceful fallback: layered translucent dark gradient + soft top highlight + hairline
    border + shadow. Native player glass drawables and the Remote WebView glass CSS mirror
    the same levels.
  - Material 3 `ColorScheme`, `Typography` and `Shapes` are derived from the engine;
    `LauncherColors` remains only as a thin alias object delegating to `EmbyDesign.colors`,
    so no duplicate palette exists. `EmbyInsets.bottomContentReserve` derives the bottom reserve
    from the bar height plus the bottom gap (68 dp); `LocalEmbyContentBottomInset` is a
    `compositionLocalOf` so inset changes only invalidate readers.
- **Shared component library** `ui/design/EmbyComponents.kt`: `GlassSurface`, `MatteCard`,
  `EmbyPrimaryButton` (loading/disabled/compact), `EmbySecondaryButton`, `EmbyGhostButton`,
  `EmbyIconButton`, `EmbyGlassPillButton`, `EmbyChip`, `MediaPill`, `EmbySectionHeader`,
  `EmbyOverline`, `EmbyTextAction` (48 dp text action with semantics), `EmbyTopBar`
  (back/menu/avatar, brand mark, **no global search icon**), `MenuAvatarButton`, `BrandMark`,
  `EmbyFloatingNavBar` (data-driven destinations with an in-place Back slot),
  `EmbySidebarContent` (profile + Remote), `ProfileAvatar`, `EmbyProfileDialog`.
- **Screens/components migrated** to the engine/shared components: Home (modern header, hero,
  sections, pulsing skeleton, empty state, `Crossfade`), Libraries/library browsers, Media
  Details, Shorts overlays and states, Settings cards/switches/chips/rows, Auth/connection/
  restore/offline/error states, Customize Home, Search, `Components.kt` shared cards/banners,
  PlayerActivity/native player resources, launcher icon and Remote WebView CSS/HTML.
  Content-first layout: compact top bar, minimal padding, responsive artwork, fading player
  controls and system-inset-aware padding.

### 8. Dynamic bottom navigation, settings and UI
- **Compact glass-matte bottom navigation bar** (not a full-width bar or tablet rail):
  rounded glass surface centred above the system navigation-bar inset with 10 dp bottom gap.
  Default destinations are **Home → Libraries → Shorts → Horizontal → Settings**; Emby-green
  selected state, 120 ms color easing, 48 dp minimum item height and 58 dp bar height.
  `EmbyNavItem` supports an in-place `isBack` slot.
- **Always mounted, with a single reserve:** the bar renders on every route inside
  `LauncherScaffold`, so `contentBottomInset = systemBottomInset + EmbyInsets.bottomContentReserve`
  (68 dp) never jumps. `LocalEmbyContentBottomInset` is now `compositionLocalOf` (only readers
  are invalidated). The old floating **Shorts** HUD/FAB pills are removed.
- **Dynamic active-slot Back navigation:** `NavCustomizationRules.barSlots` replaces the
  currently active destination slot with a single **Back** button in the same position
  whenever `NavController.previousBackStackEntry != null`; at the Home root the Home item is
  selected instead. On nested pages (Details, Offline, Search, Customize Home) the active
  slot is resolved from the current/previous route (`activeDestinationId`), or the Home slot
  is used as a safe fallback. Tapping Back or system back calls `navController.popBackStack()`.
- **Nested library folders on the real back stack:** `LibraryBrowserScreen` navigates folders
  through `onOpenFolder` → route `library/{viewId}?title=…&collectionType=…&parentId=…`.
  Each folder has its own NavBackStackEntry/ViewModel (keyed by viewId/collectionType/parentId)
  whose initial stack contains the root entry plus the folder entry, so the library toolbar
  back arrow, bottom-bar Back slot and hardware/system back all pop the NavController stack
  and restore the previous folder or page. The in-ViewModel stack remains only as a fallback
  for direct composable use.
- **Session reconnects preserve navigation state:** `LauncherRoot` keeps the mounted
  `LauncherScaffold` (NavController, back stack, destination ViewModels, scroll position)
  alive while a validated session is `Restoring`, `Reconnecting`, `Offline` or `Error`, and
  renders those full-screen connection/offline/error screens as pointer-blocking overlays on
  top. A matching Emby server reveals the exact previous page; only `NoSession`/`Expired`
  clears the preserved scaffold.
- **Sidebar** (`ModalNavigationDrawer`, separate drawer state): minimal brand header,
  authenticated **user/profile card** (name, server name/address; opens the glass profile
  dialog with manage-account/log-out) and an independent **Remote** entry. No global search.
- **Compact top bar**: brand mark/title, menu/avatar on every top-level destination
  (Home, Libraries, Shorts, Horizontal, Settings and library routes — library shortcuts keep
  the drawer/profile entry), and a back arrow only on nested sub-screens.
- **Settings → Navigation Bar** (`NavigationBarSettingsContent` in
  `ui/NavigationBarSettings.kt`, embedded directly in `SettingsScreen` and backed by the single
  Activity-scoped `NavigationViewModel`; the old separate `CustomizeNavigationScreen` route
  was removed):
  - Shows every destination with its shared icon (`navDestinationIcon`), including **Shorts**
    (vertical videos feed) and **Horizontal** (landscape videos feed), plus real Emby library
    shortcuts from `GET /Users/{id}/Views`.
  - Enable/disable switches for each destination (Home locked always-on; at most 5 shown and
    at most 12 entries), long-press drag reorder on the handle with accessibility
    "Move up"/"Move down" custom actions, remove library shortcut, add available library
    shortcut, and **Restore default navigation**. Feedback messages render inline.
  - Pure, unit-tested rules in `NavCustomization.kt`: sanitization/dedupe, automatic migration
    of legacy layouts by appending missing core destinations, canonical route regeneration,
    max-5 clamping that never disables Home, visibility/order helpers, and bar-slot/active
    destination resolution. Preferences persist immediately as JSON under `nav_layout_v1` in
    `AppPreferences` (`StateFlow`) and survive restarts, reconnects and profile switches.
    `NavigationViewModel.loadLibraries()` keeps the last library list visible while refreshing
    so shortcuts do not disappear or move mid-navigation.
- **My Media navigation fix** as described in section 2; Home library cards and "See all"
  open the actual library route; bottom navigation library shortcuts reuse the same route.
- **Settings**: signed-in account and server info, Log out confirmation, saved server
  switch/remove, **Navigation Bar** section (inline destinations/reorder/shortcuts/restore),
  **Home** section (Customize Home, Show artwork, artwork size chips), **Shorts** section
  (see section 9), Remote Control, prefer-transcode and auto-play-next toggles, grid/list
  preference, library scan (`POST /Library/Refresh`), Coil disk/memory cache clear, app
  version/about — all in glass cards with design-engine switches/chips/buttons.
- Responsive loading skeletons, inline error banners, empty states, offline/restore screens,
  dialogs and popovers use the shared glass components and design tokens.

### 9. EMBY Shorts (automatic detection and vertical feed)
- **Independent detection/index pipeline:**
  - `ShortsClassifier` (pure rules) classifies from the real primary video-stream width and
    height: portrait means `height > width` and `height / width >= aspectRatioThreshold`.
    Default threshold **1.5**, configurable 1.0–4.0; default maximum duration **180 s**,
    configurable 5–3600 s. Missing/invalid dimensions, unknown duration, landscape and
    square videos are never classified as Shorts; there is no hardcoded resolution list.
  - `ShortsMetadataExtractor` prefers primary video stream dimensions with item-level
    dimensions only as a documented fallback when a detail response lacks stream dimensions,
    reads `RunTimeTicks`/`MediaSources`, and fingerprints classification-relevant metadata
    (streams, sources, runtime, dimensions, dates) while ignoring presentation fields.
  - `ShortsScanner` enumerates every accessible user view (`GET /Users/{id}/Views`), pages
    `GET /Users/{id}/Items` per library with `Recursive=true` and video item types
    (`Movie`, `Episode`, `Video`, `MusicVideo`, `Trailer`) in 200-item pages, commits each
    page atomically, fetches item details only when list metadata is incomplete (bounded
    concurrency), reuses cached classifications for unchanged metadata, updates changed
    metadata, removes deleted items only after that library's listing completes without
    error, and reports `COMPLETE` / `PARTIAL` / `FAILED` / `CANCELLED` / `INTERRUPTED`.
    A process killed mid-scan leaves persisted `SCANNING` metadata that is converted to
    `INTERRUPTED`; partial scans never update `last_successful_scan_at`.
  - `ShortsIndexStore` / `SqliteShortsIndexStore` persist classified items, multi-library
    memberships and scan metadata in local SQLite. The index is scoped by an owner key
    (profile/server/user); foreign indexes are cleared when switching account/server.
  - `ShortsRepository` coordinates session lifecycle, one-scan-at-a-time duplicate
    prevention, automatic scans (once per owner/process when enabled, on session restore /
    login / profile switch, when automatic detection is re-enabled, and when duration or
    threshold settings change), full rescans, library-refresh synchronization
    (`SettingsViewModel.refreshLibrary` calls `onLibraryRefreshRequested`), logged-out
    cleanup, and interrupted-scan recovery.
- **Feed UI (`ui/ShortsScreen.kt` + `ShortsViewModel`):**
  - First-class **Shorts** and **Horizontal** destinations in the bottom navigation bar
    (enabled by default, show/hide in Settings → Navigation Bar). While a feed is active its
    slot becomes the bottom-bar **Back** button; the feed hides the top bar and system bars
    for immersion while the bottom bar remains mounted. Shorts controls are padded by
    `LocalEmbyContentBottomInset` so nothing overlaps the bar. Settings also has **Open Shorts
    feed**.
  - Full-screen `VerticalPager` feed with the last page as an end page, anchored to the
    ViewModel's current item so rescans/reorders preserve feed position. Single shared
    Media3 `PlayerView` (`RESIZE_MODE_FIT`, no built-in controller, black shutter) sits
    behind transparent page content; while loading/error, authenticated Emby primary/backdrop
    artwork is shown as a placeholder rather than fake media.
  - Swipe/page changes stop the previous Short immediately; loads are debounced after the
    page settles to avoid extra sessions during fast swipes; the next Short's
    `PlaybackInfo` is prefetched. The controller reuses one `ExoPlayer` with authenticated
    `X-Emby-Token`/client headers, `PlaybackResolver` Direct Play/Direct Stream/HLS transcode
    resolution, external text subtitle side-loading, default audio-track selection, retry
    from last position, and Emby playback start/progress/pause/seek/stop reporting through
    the sequential repository report queue.
  - Single-Short feeds loop in the same playback session; multi-Short feeds advance
    automatically to the next Short or the end page. Watched Shorts remain in the feed.
    Each screen entry for either the vertical feed or the horizontal landscape feed
    shuffles the complete available candidate collection into a fresh session order
    (deduplicated; never repeating the immediately previous persisted order when two or
    more videos exist). The established order stays stable across repository updates,
    rescans and paging, appending only newly indexed videos; vertical and landscape
    feeds keep separate candidate pools, session state and persisted last-order keys.
  - Controls (auto-hide after the configured delay, default 3.6 s while playing; tap to
    reveal/hide): play/pause, mute/unmute, open item details, return to libraries, close/exit,
    title, optional overview, source library chip, duration/year/rating metadata, and a
    250 ms-ticking progress bar with elapsed/total time. Controls can be hidden in
    **Settings → Shorts Player** while the top bar/Back stays accessible. Error overlay offers
    Retry and Details. Empty/scanning state exposes Rescan and Browse libraries; the end page
    offers Replay from the start, Rescan, and Back to libraries. Lifecycle pause/resume
    stops/starts playback and handles a video that ended while backgrounded.
  - **Gesture controls (both feeds; `ShortsGestureRules.kt`, `ui/ShortsPlayerGestures.kt`):**
    left-edge (outer 25% width) vertical drag adjusts the activity window's brightness
    (up brighter, down dimmer) via `WindowManager.LayoutParams.screenBrightness` and restores
    the original override/system behaviour when leaving the player; right-edge vertical drag
    adjusts real media volume via `AudioManager .adjustStreamVolume(STREAM_MUSIC, …)` in
    sensitivity-scaled steps. Press-and-hold anywhere on the video for the configured hold
    delay activates temporary playback speed (1.5×, 2× default, 3×) through the existing
    `ShortsPlaybackController` (`ExoPlayer.setPlaybackSpeed`), and release/cancel/pointer loss/
    second finger/page switch/host pause restores the previously captured speed immediately.
    Edge drags are consumed in the Compose Initial pointer pass before the pager; centre/
    horizontal drags are left unconsumed for `VerticalPager`/`HorizontalPager`, and button
    touches consume their own down events so they never trigger gestures. Minimal glass HUDs
    show brightness/volume icons, percent and progress bar (light linger via 900 ms fade) and
    a speed pill while holding.
  - **Landscape layout:** the compact icon-only playback control column (play/pause, mute,
    details, libraries; 48 dp touch targets) is vertically centred at the **right edge** by
    default, inside an inset box that clears the top bar; position can be switched to the left
    in Settings. Portrait keeps the labelled bottom-right action column above the bottom
    navigation reserve. Control size/spacing presets apply to both feeds and the bottom bar
    inset remains respected.
  - Last watched Short id (`shorts_last_item_id`) restores feed position across restarts;
    index/last position are scoped to the active account.
- **Settings (persistent via `SharedPreferences`):** Shorts/Horizontal visibility is toggled
  in **Settings → Navigation Bar** (`nav_layout_v1`); the Shorts section retains automatic
  detection toggle, maximum duration presets (30/60/90/180/300/600 s), aspect-ratio threshold
  presets (1.3/1.5/1.78/2.0), scan status, detected count, last successful scan time,
  progress during scans, Rescan Shorts and Open Shorts feed. Turning automatic detection off
  stops automatic scans without deleting the index; rescan remains available manually.
  **Settings → Shorts Player** adds: brightness gestures on/off + sensitivity slider (0.5×–2×,
  5% steps), volume gestures on/off + sensitivity slider, press-and-hold temporary speed
  on/off, speed presets (1.5×/2×/3×), hold-delay presets (200/300/500/800 ms), show playback
  controls, auto-hide controls on/off + delay presets (2 s/3.6 s/6 s), on-screen gesture
  indicators on/off, landscape control position (Right default/Left), control size
  (Compact/Normal/Large), control spacing (Compact/Normal/Relaxed), and Restore default player
  settings (resets player keys only; detection settings are preserved). Changes update
  `shortsSettings` StateFlow immediately and persist under new `shorts_*` keys with validation/
  clamping for corrupt or missing values.
- **Tests:** `ShortsPipelineTest` (31 tests), `ShortsSettingsTest` (10 tests) and
  `ShortsGestureRulesTest` (10 tests) cover the rules, extraction, fingerprinting, feed
  ordering/position, pagination, duplicates, multi-library membership, metadata changes,
  forced rescans, deletion safety, partial/interrupted scans, detail failures, cache reuse,
  gesture zones/vertical-intent, brightness/volume sensitivity math, hold-delay/auto-hide
  normalization, player/gesture preference persistence, restore defaults and backward
  compatibility.

### 10. Reliable session restoration, server reconnection and automatic discovery
- **Root causes addressed:** before this fix, session restore validated only the previously
  saved URL. If the Emby server's LAN IP changed (`192.168.0.104` → `192.168.0.120`) the app
  reported “Can't reach your Emby server” even though the server and saved token were still
  valid. Profile identity was URL-derived rather than anchored to the stable Emby server ID,
  discovery listened for only one short burst/probe (so delayed UDP replies were missed and
  repeated taps could start duplicate scans), retry/sign-out did not serialize in-flight
  connection work, and auth failures were not separated cleanly from network failures.
- **Persistent session:** login saves the Android Keystore AES-256-GCM token plus non-secret
  profile metadata (`serverId`, `serverName`, URL, version, user) synchronously. On every
  launch the repository restores from disk — never memory-only auth — so reopening the app,
  process death, force-stop and phone restart go straight to the dashboard after validation
  when the saved token is still valid. No login screen is flashed during restoration.
- **Stable server identity:** `EmbySessionStore` keys profiles by the stable Emby `ServerId`
  plus user ID (legacy URL-based keys are retained/migrated in place). Changing the server IP
  reuses the encrypted token reference instead of creating a new profile or asking the user
  to sign in again. Endpoint updates apply to all saved users of that same server ID without
  touching any tokens. Any identity that cannot be confirmed is never overwritten.
- **Restore/reconnect order:** load profile/token → publish `Restoring` phase → check saved
  endpoint with `GET /System/Info/Public` (public identity only, never sends a token to an
  unknown server) → if unreachable or identity mismatched, rediscover servers → match the
  stable server ID (never the IP) → persist the new endpoint (notice “Server IP address
  changed…”) → validate the saved token with `GET /Users/{userId}` → restore the same user →
  Home dashboard. If validation fails from network/timeout/DNS/TLS/server errors, the saved
  session stays in `Offline`; only a real `401`/`403` for the still-current token transitions
  to `Expired` / `AUTHENTICATION_REQUIRED`, keeping the profile for re-login.
- **Discovery:** `DiscoveryClient` sends repeated Emby UDP 7359 probes across the scan window
  (with per-interface broadcast targets and emulator host targets), listens through delayed
  replies with a socket timeout that does not abort the scan, deduplicates servers by stable
  ID/URL and always closes sockets. The repository retries an empty scan once with a small
  delay, coalesces concurrent scans (single-flight), reuses fresh results only for
  non-forced calls, and prevents repeated button taps from running duplicate discovery.
- **Retry and errors:** **Try Again** (and foreground resume while offline, plus
  network-available callbacks) runs the real restore/reconnect pipeline with visible
  `Restoring`/`Reconnecting` progress, never just a probe. A network transition while
  already active (e.g. Wi-Fi↔mobile) also triggers revalidation/rediscovery, ignoring the
  callback's initial registration event. Duplicate requests are coalesced
  or serialized with a mutex + connection epoch. Errors are classified for the UI as
  `NETWORK_UNAVAILABLE`, `SERVER_UNREACHABLE`, `CONNECTION_TIMEOUT`, `DNS_FAILURE`,
  `TLS_ERROR`, `CLEARTEXT_BLOCKED`, `IDENTITY_MISMATCH`, `SERVER_ERROR`, `TOKEN_REJECTED` and
  `UNKNOWN`; connection phases are `RESTORING_SESSION`, `CONNECTING`, `CONNECTED`,
  `RECONNECTING`, `SERVER_UNAVAILABLE`, `AUTHENTICATION_REQUIRED` and `LOGGED_OUT`.
- **Logout and preferences:** sign-out increments the connection epoch first, clears only the
  active encrypted token and user context under the session mutex, publishes `NoSession`
  immediately so it works offline, then attempts `POST /Sessions/Logout` best-effort in an
  application scope. Unrelated preferences (Home layout/artwork, Shorts settings, playback,
  library/sort prefs) and other saved profiles/tokens are untouched, and the logged-out
  session can never be restored on the next launch. Temporary disconnects/timeouts never
  clear credentials.
- **Race safety:** connection epoch + exact active-token checks prevent stale restores,
  late `401` responses or late successes from expiring, resurrecting or rewriting a newer
  login/logout. Failed or mismatched preflights never transmit a token to a different server.
- **UI:** dark/Emby-green restoring/reconnecting screens show the server name, saved address,
  new address (when changed), the “Your saved sign-in is safe” reassurance and **Connect as
  Remote** / **Log out** actions. Offline/error screens show failure-specific headings, saved
  server/address, “You are still signed in…” status, **Try Again**, **Connect as Remote** and
  **Log out**; a dismissible notice on Home confirms IP-change reconnection. Remote Control
  remains usable independently of Emby connectivity.
- **Tests:** `SessionReliabilityTest` (26 tests) covers login persistence/restart, valid
  session restore without re-auth, offline/timeout recovery, IP-change rediscovery with
  stable ID (and multi-user endpoint update), identity mismatch no-token-leak, invalid token
  expiry, logout offline + preference preservation, blocked restore vs logout/login races,
  retry coalescing, discovery retry/dedupe/endpoint building and stable profile keys. See
  `Unit test coverage` and `Limitations` for scope.

## Architecture

- `EmbyModels.kt` — immutable models, defensive JSON parsing, URL/format helpers.
- `EmbyUrlUtils.kt` — pure URL/host normalization and authorization-header escaping.
- `HomeCustomization.kt` — artwork size/visibility models, home section preference models,
  pure layout rules (server merge, ordering, visibility, move, default restore), and JSON
  codec for persisted home customization.
- `NavCustomization.kt` — pure data-driven bottom-navigation rules: destination kinds
  (Home/Libraries/Shorts/Horizontal/Settings/library shortcut), defaults, sanitization/dedupe
  with legacy-layout migration and canonical route regeneration/clamping (max 5 shown / 12
  entries), move/setEnabled/add/remove/merge/available/restore rules, route builders with
  optional `parentId` for nested library folders, `NavBarSlot`/`barSlots`/
  `destinationIdForRoute`/`activeDestinationId` Back-slot rules, and `NavLayoutCodec` JSON
  encode/decode.
- `ui/theme/DesignEngine.kt` — centralized Premium Design Engine (`EmbyDesign`, `EmbyColors`,
  `GlassLevel`/`GlassSpec`, spacing/radius/size/elevation/state/motion/artwork/editorial
  tokens, Material 3 scheme/typography/shapes, `EmbyInsets`). `ui/theme/Theme.kt` delegates
  `EmbyLauncherTheme` and `LauncherColors` to it.
- `ui/design/EmbyComponents.kt` — shared glass-matte/material components, buttons, chips, text
  action, top bar, dynamic bottom nav (`EmbyNavItem`/`EmbyFloatingNavBar`), sidebar, profile
  dialog, `LocalEmbyContentBottomInset` (`compositionLocalOf`).
- `EmbyLauncherApp.kt` — manual DI container, `PreferenceStore` abstraction and extended
  `AppPreferences` (`StateFlow` home layout/artwork, Shorts settings, navigation layout;
  per-library sort/direction/artwork-size keys and per-type defaults; playback/library prefs).
- `EmbyHttpClient.kt` — authenticated HTTP transport (headers, timeouts, cancellation,
  cleartext/TLS/DNS error mapping, active-network precheck).
- `EmbyAuthClient.kt` — public probe and username/password authentication, with a distinct
  `EMBY_DNS_ERROR` classification.
- `DiscoveryClient.kt` — UDP 7359 Emby discovery with repeated probes, delayed-response
  listening, interface broadcast targets, dedupe by stable ID/URL and socket cleanup (and
  existing remote discovery in the remote shell).
- `EmbySessionStore.kt` — Keystore AES-256-GCM multi-profile session store with stable
  server-ID/user profile identity, endpoint updates across users of the same server,
  connected metadata, and `RemoteSecretStore` for receiver secrets.
- `EmbyRepository.kt` — session lifecycle phases (`Restoring`/`Reconnecting`/`Active`/
  `Offline`/`Expired`/`Error`), server-ID rediscovery and reconnect, connection epoch +
  session mutex guards, single-flight discovery/retry, home/library/playback APIs, My Media
  section injection (real `/Views`), and `getLibraryFilterOptions` using `/Items/Filters`
  with `/Genres` fallback.
- `PlaybackResolver.kt` — stream selection, DeviceProfile, MIME detection, subtitle tracks,
  token stripping.
- `ShortsModel.kt` — pure Shorts classification/metadata extraction/fingerprinting, feed
  ordering and position rules, index entry serialization.
- `ShortsGestureRules.kt` — pure Shorts gesture rules: edge-zone selection (brightness left /
  volume right / centre navigation), vertical-intent detection, brightness delta fraction,
  volume step threshold, sensitivity normalization and gesture-feedback percent formatting.
- `ShortsIndexStore.kt` — SQLite Shorts index (items, library memberships, metadata).
- `ShortsScanner.kt` — paginated multi-library detection scanner with detail fallback,
  cache reuse, atomic page commits, deletion cleanup and scan status reporting.
- `ShortsRepository.kt` — owner-scoped index coordination, automatic/manual scan
  scheduling, duplicate prevention, library-refresh and logout integration.
- `ShortsPlaybackController.kt` — single reusable ExoPlayer for the Shorts feed,
  authenticated playback resolution, prefetch cache, progress ticker and Emby reporting.
- `ShortsViewModel.kt` — feed screen state, pager load/debounce/prefetch orchestration,
  lifecycle pause/resume, auto-advance and settings-driven rescans.
- `LauncherViewModels.kt` — `LauncherViewModel` (startup restore, foreground/network
  revalidation, serialized Try Again/sign-out, discovery), `HomeViewModel` (feed +
  layout/artwork preference combination, keyed scroll preservation,
  throttled resume refresh), `HomeLayoutViewModel` (Customize Home), `LibraryViewModel`
  (search debounce, sort/direction, artwork size, played/favorites/genre/year filters,
  filter-option loading, per-library persistence, optional `initialParentId` for folder
  destinations), `MusicViewModel` (tabs + search/sort/artwork persistence),
  `LibrariesViewModel`, `NavigationViewModel` (single Activity-scoped instance for bar +
  Settings Navigation Bar; navigation layout + real views merge without clearing cached
  libraries on refresh; add/remove/move/visibility/restore + max-5 messages),
  `DetailsViewModel`, `SearchViewModel`, `SettingsViewModel` (including Shorts
  settings/scan state).
- `ui/ShortsPlayerGestures.kt` — shared Compose gesture host for both Shorts feeds
  (`rememberShortsGestures` with Initial-pass edge drag consumption, configurable hold timer,
  multi-touch/cancel handling, tap toggling), window brightness controller, AudioManager media
  volume controller, minimal brightness/volume indicator layer, and temporary speed pill.
- `ui/` — Compose theme/design engine, shared design components, shared media components
  (authenticated Coil artwork, tokenized `MediaCard` with compact no-artwork mode), Auth,
  modernized Home, Customize Home, `NavigationBarSettings.kt` (Settings → Navigation Bar
  customizer), Library screens with contextual toolbar and folder routes, Details, Search,
  Settings, `ShortsScreen`, `AppViewModel` and the redesigned `LauncherActivity` scaffold
  (dynamic bottom nav with Back slot, preserved scaffold behind connection overlays, sidebar,
  profile dialog).
- `PlayerActivity.kt` — Media3 ExoPlayer implementation and playback reporting.
- `MainActivity.kt` — original WebView remote shell with remote-only mode and native
  Keystore bridge.
- `app/src/main/assets/www/` — original WebView remote HTML/CSS/JS, extended with remote-only
  pairing UI and native secure-connection bridge; CSS theme tokens aligned to the Emby
  palette (`#52B54B` accent, `#090C0F` background).

## Build, lint and test results

Commands were run in this environment with JDK 21 (Temurin 21.0.13) and Android SDK at
`C:\Users\DELL\Tools\android-sdk`, Gradle 8.14.4 offline.

| Check | Command | Result |
|---|---|---|
| Unit tests | `gradle --offline --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m" testDebugUnitTest` | **170 tests passed, 0 failed** (DesignEngineTest 7, NavCustomizationTest 22, EmbyRepositoryTest 21, SessionReliabilityTest 26, ShortsPipelineTest 31, ShortsSettingsTest 10, ShortsGestureRulesTest 10, HomeCustomizationTest 14, PlaybackResolverTest 10, EmbyUrlUtilsTest 6, EmbyModelsTest 6, AppIconStyleTest 3, OfflineEngineTest 4) |
| Android lint | `gradle --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m" lintDebug` | **BUILD SUCCESSFUL - 0 errors, 167 warnings, 5 hints** |
| Debug + release APKs | `gradle --offline --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m" assembleDebug assembleRelease` | **BUILD SUCCESSFUL**; release `lintVitalRelease` passed; both APKs rebuilt |
| APK label/version | build outputs / manifest | **`EMBY External Launcher`**, `com.mediaremote.app`, versionName `2.0.0`, versionCode `2`, minSdk 24 / targetSdk 34 |
| Release DEX / assets | source tree and packaged Remote assets | `NavigationBarSettingsKt`, `EmbyDesign`, `EmbyComponentsKt`, `NavCustomizationRules`, `LauncherActivity` present; Remote CSS keeps Emby palette (`#52B54B`, `#090C0F`) |

The 167 lint warnings and 5 hints are non-blocking style/dependency/icon/string warnings (for
example `UseKtx`, `HardcodedText`, `GradleDependency`, launcher icon warnings, and deprecated
platform color setters / deprecated `Icons.Rounded.ArrowBack` usages), with **0 errors**.

> Testing limitation: no Android device or emulator was attached (`adb devices` returned an
> empty list) and no live Emby server was available. The interactive behaviors below were
> verified by code review plus deterministic JVM tests/builds, not by on-device UI automation:
> navigation and Back-slot rules, nested folder route building, legacy layout migration and
> persistence, Shorts pipeline/settings, session reconnection, authentication and playback
> resolution, plus compile/lint/APK builds for the UI. Device/emulator UI testing (gestures,
> font scale, rotation, multiple screen sizes) remains recommended before release sign-off.

### Debug APK
- Path: `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk`
- Size: 24,577,455 bytes (~24.6 MB)
- App label: `EMBY External Launcher`
- Version: `2.0.0` (versionCode 2), `com.mediaremote.app`
- SHA-256: `13eccf563b8f5c5a78a02368acf885c4a14bb4490ba4d431453082aa8812e020`
- Signing: debug signing config with v1 + v2 + v3 enabled by `app/build.gradle.kts`.
- Includes `assets/www/app.js`, `index.html`, `styles.css` with the remote-only pairing UI,
  the Emby palette/glass CSS and the configurable Home/Customize Home/Navigation Bar/library
  toolbar UI.

### Release APK
- Signed path: `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk`
- Size: 15,575,078 bytes (~15.6 MB), SHA-256
  `f74a59384d56a16d7f7bf5036f2ad04b74ed6db036ce488d1703539a91dea911`
- App label: `EMBY External Launcher`
- Version: `2.0.0` (versionCode 2), `com.mediaremote.app`
- Signing: existing release key from `keystore/emby-release.jks` (PKCS12, RSA 2048, alias
  `emby-release`, `CN=EMBY External Launcher, OU=Mobile, O=EMBY External Launcher, C=US`;
  certificate SHA-256
  `65aced22a3a8a60e2539a57e29494f5a1d6730ccad69b921773893b4cd17ed69`, unchanged),
  APK Signature Scheme **v2 + v3** verified by `apksigner` plus v1 JAR signature
  (`META-INF/CERT.SF` + `CERT.RSA`, `jarsigner -verify` passed); `zipalign -c` passed.
  Passwords and keystore path live in the gitignored `keystore.properties`; the signing
  identity was not replaced or exposed. The app ID, version and debug key are unchanged, so
  existing debug installs remain upgrade-compatible and the signed release installs over
  previous release builds made with this key.
- Without signing credentials (for example in CI without secrets), `assembleRelease`
  falls back to an unsigned `EMBY-External-Launcher-release-unsigned.apk`, which Android
  rejects with `INSTALL_PARSE_FAILED_NO_CERTIFICATES`.

> Shorts playback crash fix: `ShortsPlaybackController` and `PlayerActivity` configure
> Media3 ExoPlayer with `.setWakeMode(C.WAKE_MODE_NETWORK)`. Android requires
> `android.permission.WAKE_LOCK` for ExoPlayer's CPU and Wi-Fi wake locks, but the imported
> manifest only declared `INTERNET`, `ACCESS_NETWORK_STATE` and `VIBRATE`. Opening Shorts
> immediately creates ExoPlayer and auto-plays the active Short, so Media3 attempted to
> acquire the wake lock and threw `SecurityException` on a real device. `AndroidManifest.xml`
> now declares `android.permission.WAKE_LOCK`; both rebuilt APKs were verified to contain it.
> This also fixes the same latent crash in normal movie/episode playback.

> Signing fix: the debug APK previously contained only a v2 signature block
> (`enableV1Signing` defaulted to false because `minSdk` is 24), so verifiers and
> installers that only check the v1 JAR signature reported it as unsigned/invalid.
> `app/build.gradle.kts` explicitly enables v1, v2 and v3 signing for both the
> debug signing config and the release signing config. The debug key/certificate
> and application ID are unchanged, so existing debug installs remain
> upgrade-compatible. The release build is signed whenever `keystore.properties`
> (or the `EMBY_RELEASE_*` environment variables) is present; without
> credentials it still emits the unsigned fallback for build checks only.

### Unit test coverage
- `EmbyUrlUtilsTest` — server URL normalization/unsafe-input rejection, receiver host
  normalization, authorization header escaping.
- `EmbyModelsTest` — item parsing/derived labels/progress, paged results, artwork URLs,
  formatting helpers, query parameter generation, user data.
- `PlaybackResolverTest` — Direct Play/Direct Stream/transcode selection, token stripping,
  audio endpoints, subtitle tracks and filtering, MIME detection, DeviceProfile transcode
  preference.
- `EmbyRepositoryTest` (fakes for transport, auth, discovery, storage) — session restore
  (Active/Expired/Offline/Error), probe, login success/failure/validation, unauthorized API
  request expiry, views/paged items/item IDs, server-driven home and fallback queries,
  favorite/played verbs, profile switching/removal, logout, library refresh, discovery, and
  playback info.
- `HomeCustomizationTest` (14 tests) — section ordering, show/hide visibility, appending new
  server sections, dropping stale ids, move/clamping, restore default layout, JSON codec
  round-trips and sanitization, preference persistence across new `AppPreferences` instances /
  server reconnection / unrelated settings changes, artwork size ordering and scaling, and
  invalid stored artwork size fallback.
- `ShortsPipelineTest` (31 tests) - landscape/portrait/unusual resolution rules, square
  exclusion, missing/invalid dimensions, configurable/clamped aspect and duration thresholds,
  metadata extraction fallback, fingerprint behavior, recently-added ordering with watched
  items retained, position preservation across updates, scanner classification from list
  metadata and detail fallback, metadata change updates, forced rescans, deletion removal
  only after complete library listing, duplicates across pages/libraries, multi-library
  membership, interrupted-scan partial progress and safe resume, detail-failure partial
  status, large pagination, empty libraries, failed libraries preserving last-successful
  time/items, duration/threshold rescan behavior, cache reuse, storage JSON round-trip,
  duration formatting and authenticated repository source wiring.
- `ShortsSettingsTest` (10 tests) — defaults for detection and player/gesture/appearance
  settings, persistence of all Shorts settings and last item across new `AppPreferences`
  instances, immediate `StateFlow` updates, clamping of aspect/duration/sensitivity/hold
  delay/auto-hide, invalid stored values and enum keys falling back safely, unrelated
  preference changes not resetting Shorts settings, and restore player defaults keeping
  detection settings.
- `ShortsGestureRulesTest` (10 tests) — edge-zone selection for brightness/volume/centre with
  disabled toggles and zero width, vertical-intent disambiguation, brightness direction and
  sensitivity scaling with invalid-input safety, volume step threshold scaling, feedback
  percent clamping, sensitivity normalization to 5% steps, hold-delay/auto-hide clamping, and
  invalid control enum key fallbacks.
- `SessionReliabilityTest` (26 tests) — login persistence across repository restart,
  valid saved-session restore/device restart without re-auth, offline/temporary failures and
  timeout retention, network off→on reconnection, IP change with matching stable server ID
  (token reused, endpoint persisted, identical user, Home notice, restart uses new URL),
  multi-user endpoint updates without touching tokens, identity mismatch (never sends token,
  retains session), invalid token expiry retaining profile, explicit logout clearing only the
  active token and preserving unrelated preferences/other profiles, logout while offline,
  blocked restore vs logout race, stale failed restore vs newer login race, concurrent
  restore dedupe, discovery retry/dedupe/concurrent coalescing, endpoint builder, stable
  profile keys and no secrets in discovery output.
- `DesignEngineTest` (7 tests) — authentic Emby palette and legacy alias identity, Material
  3 color-scheme mapping, typography hierarchy, spacing/radius ordering, glass specs for every
  level (translucent dark tints, reserved blur radius, highlight/border, relative opacity),
  component-state/artwork/motion tokens, and the compact bottom content reserve derived from
  `bottomNavHeight + bottomNavBottomGap` with 48 dp items.
- `NavCustomizationTest` (22 tests) — default Home/Libraries/Shorts/Horizontal/Settings
  navigation, Home lock, sanitization/dedupe including automatic migration of legacy layouts
  and regeneration of canonical routes (including a route pointing at a dead `movies` route),
  max-5 visible clamping and hidden extras retained, Home staying enabled when reordered last,
  move clamping, enable/disable max enforcement, adding real library shortcuts
  (labels/route/viewId/type, idempotence, hidden-when-full then enabling), removing shortcuts
  only, merging live view labels/routes and available libraries, restore defaults, JSON codec
  round-trip/invalid rejection, `AppPreferences` nav layout persistence across instances/reset,
  Shorts/Horizontal visibility persistence, dynamic bottom-bar slot rules (selected Home
  without history, active destination replaced in place by Back, nested pages showing Back in
  the Home slot), active-destination resolution for library routes/nested origins, nested
  folder route building with `parentId`, per-library sort/direction/artwork-size persistence
  with per-type defaults, and active-filter counting.
- `EmbyRepositoryTest` (21 tests) — added `librarySearchFiltersAndFilterOptionsUseEmbyMetadata`
  covering `/Items/Filters` → `/Genres` fallback and `SearchTerm`, `Filters`, `Genres`,
  `Years`, `IsPlayed`, `IsFavorite` plus sort query parameters.
- Existing suites: `EmbyUrlUtilsTest` (6), `PlaybackResolverTest` (10), `EmbyRepositoryTest`
  (21), `EmbyModelsTest` (6), `HomeCustomizationTest` (14), `ShortsPipelineTest` (31),
  `ShortsSettingsTest` (10), `ShortsGestureRulesTest` (10), `SessionReliabilityTest` (26),
  `DesignEngineTest` (7), `NavCustomizationTest` (22), `AppIconStyleTest` (3),
  `OfflineEngineTest` (4) — **170 tests total, 0 failed**.

## Changed and added files

### Branding and APK naming update
- App label, home/top-bar titles, auth brand header, Settings About/Remote text, WebView
  remote title/brand/discovery text, Emby client/User-Agent/DeviceProfile names, and the
  Gradle root project name now use **EMBY External Launcher**.
- `app/build.gradle.kts` sets variant output filenames:
  `EMBY-External-Launcher-debug.apk`, `EMBY-External-Launcher-release.apk` (signed), and
  `EMBY-External-Launcher-release-unsigned.apk` (no author signing credentials).
- Application ID (`com.mediaremote.app`) and the remote discovery protocol strings
  (`who is EmbyLauncherRemote?`, `emby-launcher-remote`) are unchanged for compatibility.

### Modified
- `settings.gradle.kts` — root project name.
- `app/build.gradle.kts` — APK output filenames and branding build metadata.
- `app/src/main/AndroidManifest.xml` — branding plus `android.permission.WAKE_LOCK` for Media3 wake locks.
- `app/src/main/assets/www/app.js`
- `app/src/main/assets/www/index.html`
- `app/src/main/assets/www/styles.css`
- `app/src/main/java/com/mediaremote/app/EmbyAuthClient.kt`
- `app/src/main/java/com/mediaremote/app/EmbySessionStore.kt`
- `app/src/main/java/com/mediaremote/app/MainActivity.kt`
- `app/src/main/java/com/mediaremote/app/PlayerActivity.kt`
- `app/src/main/res/values/strings.xml`

### Modified (configurable home feature)
- `app/src/main/java/com/mediaremote/app/EmbyLauncherApp.kt` — `PreferenceStore`,
  extended `AppPreferences` home layout/artwork flows.
- `app/src/main/java/com/mediaremote/app/EmbyRepository.kt` — per-profile last-home cache.
- `app/src/main/java/com/mediaremote/app/LauncherViewModels.kt` — `HomeViewModel` preference
  combination/scroll/throttled refresh, `HomeLayoutViewModel`, `SettingsViewModel` artwork.
- `app/src/main/java/com/mediaremote/app/LauncherActivity.kt` — Customize Home route,
  preference wiring.
- `app/src/main/java/com/mediaremote/app/ui/HomeScreen.kt` — redesigned lazy feed, hero,
  skeleton, hidden/empty states, artwork sizing, scroll preservation.
- `app/src/main/java/com/mediaremote/app/ui/SettingsScreen.kt` — Home settings section.
- `app/src/main/java/com/mediaremote/app/ui/Components.kt` — artwork shape/no-crossfade,
  artwork-size-aware cards and compact no-artwork card mode.
- `EMBY_Launcher_Android_Implementation.md`, `README.md`

### Added (configurable home feature)
- `app/src/main/java/com/mediaremote/app/HomeCustomization.kt`
- `app/src/main/java/com/mediaremote/app/ui/CustomizeHomeScreen.kt`
- `app/src/test/java/com/mediaremote/app/HomeCustomizationTest.kt`

### Added (Shorts automatic detection and vertical feed)
- `app/src/main/java/com/mediaremote/app/ShortsModel.kt` — classifier, metadata extractor,
  fingerprinting, index/feed models, sorter/position rules, storage JSON.
- `app/src/main/java/com/mediaremote/app/ShortsIndexStore.kt` — SQLite Shorts index and
  metadata store.
- `app/src/main/java/com/mediaremote/app/ShortsScanner.kt` — independent multi-library
  detection scanner and progress/status reporting.
- `app/src/main/java/com/mediaremote/app/ShortsRepository.kt` — owner-scoped repository,
  auto/manual scan orchestration, duplicate prevention, library-refresh/logout integration.
- `app/src/main/java/com/mediaremote/app/ShortsPlaybackController.kt` — single reusable
  Media3/ExoPlayer controller for the Shorts feed with reporting and prefetch.
- `app/src/main/java/com/mediaremote/app/ShortsViewModel.kt` — feed state/events, load
  debounce, prefetch, lifecycle and resume/advance orchestration.
- `app/src/main/java/com/mediaremote/app/ui/ShortsScreen.kt` — full-screen vertical feed,
  controls, progress, error/end/empty states and lifecycle/immersive handling.
- `app/src/test/java/com/mediaremote/app/ShortsPipelineTest.kt` (31 tests)
- `app/src/test/java/com/mediaremote/app/ShortsSettingsTest.kt` (10 tests)
- `app/src/test/java/com/mediaremote/app/ShortsGestureRulesTest.kt` (10 tests)

### Modified (Shorts automatic detection and vertical feed)
- `app/src/main/java/com/mediaremote/app/EmbyModels.kt` — Shorts item query types/fields and
  model support.
- `app/src/main/java/com/mediaremote/app/EmbyRepository.kt` — `getShortsVideoPage`,
  `refreshLibrary`, PlaybackInfo, playback report queue integration.
- `app/src/main/java/com/mediaremote/app/EmbyLauncherApp.kt` — `ShortsSettings` and
  `AppPreferences` Shorts persistence, `SqliteShortsIndexStore` / `ShortsRepository`
  container wiring.
- `app/src/main/java/com/mediaremote/app/LauncherViewModels.kt` — Shorts settings flow on
  the launcher, session/login/logout hooks, `SettingsViewModel` Shorts settings/status/
  rescan/library-refresh integration.
- `app/src/main/java/com/mediaremote/app/LauncherActivity.kt` — Shorts route, dynamic
  navigation destination/bars/rail visibility, Settings/Shorts screen wiring.
- `app/src/main/java/com/mediaremote/app/ui/SettingsScreen.kt` — Shorts settings section
  (toggles, presets, status/count/last scan, Rescan, Open Shorts feed).
- `README.md`, `EMBY_Launcher_Android_Implementation.md`

### Reliability fix (session persistence, reconnection, discovery)
- Modified:
  - `app/src/main/java/com/mediaremote/app/EmbySessionStore.kt` — stable server-ID/user
    profile keys, legacy key reuse, cross-profile endpoint updates, connected metadata.
  - `app/src/main/java/com/mediaremote/app/EmbyModels.kt` — `lastConnectedAt` profile field.
  - `app/src/main/java/com/mediaremote/app/EmbyRepository.kt` — explicit phases/failures,
    preflight-before-token restore order, stable-ID rediscovery/IP update, mutex + epoch +
    active-token race guards, coalesced discovery with retry, best-effort async logout.
  - `app/src/main/java/com/mediaremote/app/EmbyAuthClient.kt`,
    `app/src/main/java/com/mediaremote/app/EmbyHttpClient.kt` — distinct DNS error.
  - `app/src/main/java/com/mediaremote/app/DiscoveryClient.kt` — repeated probes, delayed
    response window, interface broadcasts, dedupe and socket cleanup.
  - `app/src/main/java/com/mediaremote/app/EmbyLauncherApp.kt` — active-network check wiring.
  - `app/src/main/java/com/mediaremote/app/LauncherViewModels.kt` — foreground/network
    revalidation, serialized reconnect/sign-out, synchronous discovery state.
  - `app/src/main/java/com/mediaremote/app/ui/AuthScreen.kt` — forced manual retry discovery.
  - `app/src/main/java/com/mediaremote/app/LauncherActivity.kt` — restoring/reconnecting,
    offline/error enhancements, connection notice, remote/logout availability.
  - `app/src/test/java/com/mediaremote/app/EmbyRepositoryTest.kt` — updated restore pipeline
    expectations and storage fakes.
  - `README.md`, `EMBY_Launcher_Android_Implementation.md`.
- Added:
  - `app/src/test/java/com/mediaremote/app/SessionReliabilityTest.kt` (26 tests).

### Added (Premium Design Engine, navigation redesign, library toolbar)
- `app/src/main/java/com/mediaremote/app/ui/theme/DesignEngine.kt`
- `app/src/main/java/com/mediaremote/app/ui/design/EmbyComponents.kt`
- `app/src/main/java/com/mediaremote/app/NavCustomization.kt`
- `app/src/main/java/com/mediaremote/app/ui/CustomizeNavigationScreen.kt`
- `app/src/test/java/com/mediaremote/app/DesignEngineTest.kt`
- `app/src/test/java/com/mediaremote/app/NavCustomizationTest.kt`

### Modified (Premium Design Engine, navigation redesign, library toolbar)
- `app/src/main/java/com/mediaremote/app/LauncherActivity.kt` — full scaffold rewrite:
  floating glass bottom navigation, Shorts FAB, sidebar/profile dialog, compact top bar
  without global search, content bottom inset provider, data-driven routes, customize
  navigation route, engine-styled connection/restore/offline/error screens.
- `app/src/main/java/com/mediaremote/app/LauncherViewModels.kt` — `LibraryViewModel`
  search/sort/artwork-size/filter state and persistence, `MusicViewModel` search/sort/artwork
  persistence, `NavigationViewModel`, nav layout state.
- `app/src/main/java/com/mediaremote/app/EmbyLauncherApp.kt` — navigation layout flow and
  per-library sort/direction/artwork-size preferences.
- `app/src/main/java/com/mediaremote/app/EmbyRepository.kt` — My Media injection from real
  views in server/fallback home, `getLibraryFilterOptions` (`/Items/Filters` + `/Genres`
  fallback).
- `app/src/main/java/com/mediaremote/app/EmbyModels.kt` — `EmbyLibraryFilters`.
- `app/src/main/java/com/mediaremote/app/ui/Components.kt` — shared media/state components
  re-based on the design engine; library-card subtitles.
- `app/src/main/java/com/mediaremote/app/ui/HomeScreen.kt` — engine hero/carousels/skeleton/
  empty state; My Media library navigation; removed dashboard Remote shortcut.
- `app/src/main/java/com/mediaremote/app/ui/LibraryScreens.kt` — engine restyle, contextual
  library toolbar (search, sort, artwork size, grid/list, played/favorites/genre/year
  filters), artwork-size-aware grids/list rows, music search/sort/artwork controls.
- `app/src/main/java/com/mediaremote/app/ui/DetailsScreen.kt` — engine hero/action buttons/
  glass info card/chips/episode and track rows, bottom inset padding.
- `app/src/main/java/com/mediaremote/app/ui/ShortsScreen.kt` — engine overlays, error/empty/
  scanning/end states and bottom reserve.
- `app/src/main/java/com/mediaremote/app/ui/SettingsScreen.kt` — engine glass cards, switches,
  chips, buttons, Navigation section with Customize Navigation entry, Shorts button wording,
  bottom inset padding.
- `app/src/main/java/com/mediaremote/app/ui/AuthScreen.kt` — engine brand mark, glass
  cards/messages, primary buttons, fields and semantics.
- `app/src/main/java/com/mediaremote/app/ui/CustomizeHomeScreen.kt` — engine glass rows/
  switches/buttons and bottom inset.
- `app/src/main/java/com/mediaremote/app/ui/SearchScreen.kt` — engine tokens and bottom inset.
- `app/src/main/java/com/mediaremote/app/ui/theme/Theme.kt` — delegating aliases/theme.
- `app/src/main/java/com/mediaremote/app/PlayerActivity.kt`, `res/layout/activity_player.xml`,
  `res/drawable/bg_glass_*.xml`, `res/drawable/bg_play_glass.xml`, `res/values/colors.xml`,
  `res/drawable/ic_launcher_foreground.xml` — native player/icon palette and glass drawables
  aligned to `EmbyDesign`.
- `app/src/main/assets/www/styles.css`, `app/src/main/assets/www/index.html` — Remote palette
  and glass/theme-color alignment (`#52B54B`, `#090C0F`).
- `app/src/test/java/com/mediaremote/app/EmbyRepositoryTest.kt` — fallback My Media
  expectations and new library metadata query test.
- `README.md`, `EMBY_Launcher_Android_Implementation.md` — documentation updated.

### Shorts player gestures, landscape controls & Shorts Player settings
- **Added** `app/src/main/java/com/mediaremote/app/ShortsGestureRules.kt` — pure edge-zone/
  vertical-intent/brightness/volume/sensitivity rules.
- **Added** `app/src/main/java/com/mediaremote/app/ui/ShortsPlayerGestures.kt` — shared
  Compose gesture host (`rememberShortsGestures`), window brightness controller, AudioManager
  STREAM_MUSIC volume controller, minimal brightness/volume indicator layer and temporary
  speed pill.
- **Modified** `ui/ShortsScreen.kt` — replaced `detectTapGestures` on both feeds with the new
  shared gesture host; portrait and landscape now show brightness/volume/speed HUDs; portrait
  action column honours control visibility/size/spacing; landscape action column moved to a
  vertically centred compact icon-only column on the **right edge** (customizable to left,
  clear of top bar); auto-hide now uses configurable enable/delay; `ShortsActionButton` has
  a 48 dp touch target and scale/label options.
- **Modified** `EmbyLauncherApp.kt`, `ShortsViewModel.kt`, `LauncherViewModels.kt` —
  extended `ShortsSettings` with gesture toggles, brightness/volume sensitivities, hold delay,
  temporary speed, control visibility, auto-hide delay, indicator visibility, landscape
  position, control scale/spacing; `AppPreferences` persistence/clamping/reset-player-defaults;
  SettingsViewModel setters; `ShortsUiState.settings` sync; page-switch/host-pause/screen-leave
  release temporary speed.
- **Modified** `ShortsPlaybackController.kt` — captures the previous playback speed once on
  hold start, ignores duplicate hold starts, restores the captured speed on release/cancel/
  pause, and resets hold state on load/stop/release.
- **Modified** `ui/SettingsScreen.kt` — added dedicated **Shorts Player** section (gesture
  controls, sensitivity sliders, speed/hold-delay chips, appearance/control toggles, auto-hide
  delay, indicator toggle, landscape position, control size/spacing, restore defaults); moved
  hold-to-seek controls out of the Shorts detection section.
- **Tests** — added `ShortsGestureRulesTest` (10) and extended `ShortsSettingsTest` (10);
  **170 unit tests passed, 0 failed**, lint 0 errors, debug + release APKs rebuilt; see
  `README.md` for sizes/hashes.

### Home modernization & dynamic bottom navigation (2026-12-23)
- **Added** `app/src/main/java/com/mediaremote/app/ui/NavigationBarSettings.kt` — shared
  `NavigationBarSettingsContent` customizer (enable/disable all destinations including Shorts
  and Horizontal, drag reorder + accessibility move actions, add/remove Emby library
  shortcuts, restore defaults) and `navDestinationIcon`.
- **Removed** `app/src/main/java/com/mediaremote/app/ui/CustomizeNavigationScreen.kt` — the
  separate Customize Navigation screen/route was folded into **Settings → Navigation Bar** so
  there is a single Activity-scoped `NavigationViewModel` and immediate persistence.
- **Modified** `LauncherActivity.kt` — dynamic bottom navigation with in-place Back slot
  from `NavCustomizationRules.barSlots`/`activeDestinationId`, floating Shorts HUD removed,
  single always-mounted bar with `EmbyInsets.bottomContentReserve`, Settings wired to the
  shared navigation ViewModel, nested library folders routed via
  `library/{viewId}?title=…&collectionType=…&parentId=…`, top-bar back only on nested routes,
  dead Movies/TV/Music/Customize Navigation routes removed, and the preserved scaffold behind
  connection overlays so reconnects no longer recreate Home.
- **Modified** `HomeScreen.kt` — modernized header (greeting + 48 dp Customize/Refresh),
  responsive non-clipping hero for the first playable item in user section order (not
  duplicated in its row), `MediaPill` metadata and token-derived scrim, pulsing scrollable
  skeleton with `Crossfade`, tokenized spacing/typography, redesigned empty state, and keyed
  scroll restoration (`section-<id>` anchor with clamped fallback).
- **Modified** `NavCustomization.kt` — new `SHORTS`/`HORIZONTAL` kinds in defaults,
  migration/canonical-route/12-entry sanitization, `NavBarSlot`/`barSlots`/
  `destinationIdForRoute`/`activeDestinationId`, `parentId` folder route support.
- **Modified** `LibraryScreens.kt`, `LauncherViewModels.kt`, `ShortsScreen.kt`,
  `SettingsScreen.kt`, `CustomizeHomeScreen.kt`, `ui/Components.kt`,
  `ui/design/EmbyComponents.kt`, `ui/theme/DesignEngine.kt`, `AndroidManifest.xml` comment —
  folder routes on the real back stack, keyed scroll fields, non-clearing library refresh,
  Shorts controls padded above the bottom bar, inline Navigation Bar settings, stale copy
  fixes, tokenized cards/empty/error states, `EmbyTextAction`, `compositionLocalOf` inset,
  compact bar tokens/reserve, and accurate manifest comment.
- **Tests** updated in `NavCustomizationTest.kt` (22 tests) and `DesignEngineTest.kt`;
  **170 unit tests passed, 0 failed**, lint **0 errors**, debug + release APKs rebuilt.
  See `UI_ARCHITECTURE_AUDIT.md` for the resolved findings and the verification limitation
  (no device/emulator/live server attached).

### Earlier 2.0.0 implementation (already present before this feature)
- `app/src/main/java/com/mediaremote/app/DiscoveryClient.kt`
- `app/src/main/java/com/mediaremote/app/EmbyHttpClient.kt`
- `app/src/main/java/com/mediaremote/app/EmbyLauncherApp.kt`
- `app/src/main/java/com/mediaremote/app/EmbyModels.kt`
- `app/src/main/java/com/mediaremote/app/EmbyRepository.kt`
- `app/src/main/java/com/mediaremote/app/EmbyUrlUtils.kt`
- `app/src/main/java/com/mediaremote/app/LauncherActivity.kt`
- `app/src/main/java/com/mediaremote/app/LauncherViewModels.kt`
- `app/src/main/java/com/mediaremote/app/PlaybackResolver.kt`
- `app/src/main/java/com/mediaremote/app/ui/AppViewModel.kt`
- `app/src/main/java/com/mediaremote/app/ui/AuthScreen.kt`
- `app/src/main/java/com/mediaremote/app/ui/Components.kt`
- `app/src/main/java/com/mediaremote/app/ui/DetailsScreen.kt`
- `app/src/main/java/com/mediaremote/app/ui/HomeScreen.kt`
- `app/src/main/java/com/mediaremote/app/ui/LibraryScreens.kt`
- `app/src/main/java/com/mediaremote/app/ui/SearchScreen.kt`
- `app/src/main/java/com/mediaremote/app/ui/SettingsScreen.kt`
- `app/src/main/java/com/mediaremote/app/ui/theme/Theme.kt`
- `app/src/test/java/com/mediaremote/app/EmbyModelsTest.kt`
- `app/src/test/java/com/mediaremote/app/EmbyRepositoryTest.kt`
- `app/src/test/java/com/mediaremote/app/EmbyUrlUtilsTest.kt`
- `app/src/test/java/com/mediaremote/app/PlaybackResolverTest.kt`
- `EMBY_Launcher_Android_Implementation.md` (this file)

## Limitations and verification status

- **No live Emby server was available in this environment.** All repository/auth flows are
  verified with deterministic fake gateways/storage/transport only; end-to-end behavior
  against a real Emby server (including server-specific HomeSections and transcode manifests)
  has not been runtime-verified.
- **No live Windows receiver was available.** Remote-only pairing, UDP 8765 discovery, WebSocket
  auth/token exchange require the desktop launcher receiver running; the WebView code was
  syntax-checked and statically reviewed, not exercised on a device/emulator against a receiver.
- **No Android device/emulator UI run was performed.** Compose screens, Media3 playback,
  Keystore operations, restore/reconnect screens and native bridge behavior compiled and
  passed lint/unit tests, but device-level playback, hardware decoding, real Android Keystore
  persistence across force-stop/reboot, and Compose screen behavior remain unverified.
  The new Home dashboard, drag-and-drop reordering, artwork size rendering and scroll
  restoration are verified at code/unit-test level and compile cleanly; gesture/drag behavior
  and visual sizing still need on-device verification.
- **Session reliability tests are deterministic JVM tests.** Restore/rediscovery, IP-change
  matching, token reuse, identity mismatch, logout/preferences, race protection and
  discovery retry/coalescing were exercised with fake auth/transport/storage/discovery.
  Real UDP 7359 LAN discovery with delayed responses/network switching, real Android
  ConnectivityManager callbacks, real Keystore encrypt/decrypt across process death and a
  live Emby server at a changed IP were not available in this environment. The release and
  debug APKs were verified statically (`apksigner` v1/v2/v3, `jarsigner`, `zipalign`,
  `aapt2`, DEX string presence); real-device install/relaunch behavior remains to be tested
  on hardware.
- **Shorts crash fix verification is static.** The missing `WAKE_LOCK` permission was
  confirmed by `aapt2 dump permissions` in both rebuilt APKs and the Media3 wake-mode call
  path was verified in the compiled dependency bytecode; no device was available to reproduce
  the original crash or confirm post-fix on-device playback.
- **Configurable Home tests are pure JVM tests.** Ordering, visibility, restore-default,
  artwork size mapping and persistence are covered with fake preference storage and JSON
  round-trips; actual SharedPreferences disk persistence and Compose rendering were not
  exercised on an Android device.
- **Shorts detection/feed is verified at code, compile, lint and JVM unit-test level only.**
  No live Emby server was available to validate real `/Users/{id}/Views` and paginated
  `/Items` responses, real `PlaybackInfo` direct/transcode URLs or live playback reporting;
  no Android device/emulator was available to exercise `SqliteShortsIndexStore` on-device,
  vertical swipe gestures, PlayerView rendering/audio, authenticated Coil placeholders,
  lifecycle pause/resume, HLS transcoding, subtitle rendering, or real background scans.
  `ShortsPipelineTest` covers scanner logic with an in-memory fake store/source, and
  `ShortsSettingsTest` covers preference persistence with fake preference storage; the
  actual SQLite implementation and UI are compiled and lint-checked but not instrumented.
- Shorts classification relies on metadata returned by the Emby server. Items whose list
  response omits stream dimensions require one detail request per item (cached across scans
  until metadata changes); very large libraries may take time on the first scan, though
  scanning runs asynchronously on an application-owned IO scope. Automatic scan completion
  after an Emby library refresh is triggered immediately; because Emby's library refresh is
  asynchronous, very slow server-side scans may finish after the triggered index scan, and
  another refresh/rescan can be used to pick up later changes.
- Subtitle support covers external text formats (SRT/VTT/ASS); bitmap subtitle formats such as
  PGS are intentionally not advertised or rendered as side-loaded text tracks.
- Remote Control requires the PC receiver from Emby External Launcher; without it the launcher
  can still sign in and browse/play media.
- **Design engine and navigation redesign are verified statically/unit-test level.** Palette,
  typography/spacing/glass tokens, navigation rules/codec/preferences, bar Back-slot logic,
  nested folder routes and library query parameters are covered by JVM tests; the Compose
  rendering, drag-reorder gestures on Settings → Navigation Bar / Customize Home, drawer
  gestures, fade/Crossfade animations, glass fallback appearance, responsive grid column
  changes, on-device font scaling/screen sizes and player overlay controls were compiled,
  linted and APK-built but not exercised on an Android device/emulator.
- **Backdrop blur fallback:** Compose 1.6 exposes no backdrop-blur modifier, so glass-matte
  surfaces intentionally use layered translucent dark gradients, top highlight, hairline
  border and shadow (`EmbyDesign.supportsBackdropBlur = false`); blur radius tokens are
  reserved for a future platform blur pass or library. This is a visual design fallback, not
  a functional limitation.
- **Library filters rely on Emby metadata.** `/Items/Filters` may be unavailable on older
  servers (falls back to `/Genres` for genres; years then come from loaded items merged in the
  toolbar). Watched/favorites/genre/year queries use documented Emby `IsPlayed`,
  `IsFavorite`, `Genres` and `Years` parameters; real-server response behavior was not
  runtime-verified in this environment.
- Existing legacy WebView remote-mode paths were preserved; remote-only is an additional mode.
- Lint reports 167 warnings and 5 hints (non-blocking style/dependency/icon/string warnings),
  0 errors; the debug build uses the debug signing key and the release build uses the existing
  keystore when `keystore.properties` is available, with v1/v2/v3 signing enabled in Gradle.
- No Android device/emulator was attached in this environment (`adb devices` was empty), so
  runtime installation and interactive UI behavior (navigation taps, nested folders, gesture
  drag-reorder, both video feeds, playback continuity and multiple physical screen sizes) were
  not exercised on-device; verification is limited to JVM unit tests, lint, APK builds and
  source-level review.
- **Shorts gesture controls are verified at rules/settings/compile level only.** Window
  brightness override behaviour, real AudioManager media-volume changes, ExoPlayer hold-speed
  capture/restore during an active playback session, simultaneous touch/pointer cancellation,
  pager-vs-edge-drag arbitration, rotation/fullscreen transitions and on-screen indicator
  rendering were compiled, linted and checked in source, with pure gesture math and preference
  persistence covered by `ShortsGestureRulesTest`/`ShortsSettingsTest`; on-device
  instrumentation was not possible without an emulator/device.

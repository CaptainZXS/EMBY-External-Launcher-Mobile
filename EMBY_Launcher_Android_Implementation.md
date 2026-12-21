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
- Clean, responsive `LazyColumn`/`LazyRow` feed with the floating bottom navigation and Shorts
  button overlaid (content reserves bottom inset), static loading skeleton, inline
  error/warning banners, retry, an empty state, and an all-sections-hidden state linking to
  Customize Home.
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
  Home scroll position while navigating away and back.
- Native Compose screens: `Home`, `Movies`, `TV Shows`, `Music`, `Libraries`, `Search`,
  `Media Details`, `Settings`, `Customize Home`, `Customize Navigation`, and `Remote`
  (standalone WebView shell).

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
    (`EmbySizes`: top bar 52dp, floating nav 58dp, FAB 52dp, touch target 48dp, hero heights,
    grid minimums), elevation tokens, motion durations/easings (`EmbyMotion`), artwork tokens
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
    so no duplicate palette exists. `EmbyInsets` reserves bottom content space for floating
    controls.
- **Shared component library** `ui/design/EmbyComponents.kt`: `GlassSurface`, `MatteCard`,
  `EmbyPrimaryButton` (loading/disabled/compact), `EmbySecondaryButton`, `EmbyGhostButton`,
  `EmbyIconButton`, `EmbyGlassPillButton`, `EmbyChip`, `MediaPill`, `EmbySectionHeader`,
  `EmbyOverline`, `EmbyTopBar` (back/menu/avatar, brand mark, **no global search icon**),
  `MenuAvatarButton`, `BrandMark`, `EmbyFloatingNavBar`, `ShortsFab`, `EmbySidebarContent`
  (profile + Remote), `ProfileAvatar`, `EmbyProfileDialog`.
- **Screens/components migrated** to the engine/shared components: Home (hero, sections,
  skeletons, empty state), Libraries/Movies/TV/Music browsers, Media Details, Shorts overlays
  and states, Settings cards/switches/chips/rows, Auth/connection/restore/offline/error
  states, Customize Home, Customize Navigation, Search, `Components.kt` shared cards/banners,
  PlayerActivity/native player resources, launcher icon and Remote WebView CSS/HTML.
  Content-first layout: compact top bar, minimal padding, responsive artwork, fading player
  controls and system-inset-aware padding.

### 8. Navigation redesign, settings and UI
- **Floating glass-matte bottom navigation** (not a full-width bar or tablet rail):
  compact rounded bar centred above the system navigation inset with Home → Libraries →
  Settings by default, Emby-green selected pill/icon/label, minimal 120 ms color animation,
  and a content bottom inset provided via `LocalEmbyContentBottomInset` so floating controls
  never cover content. Bottom bar shows only on top-level destinations (Home, Libraries,
  Settings, and enabled library shortcuts).
- **Shorts is removed from the permanent bottom bar** and appears as a compact glass
  **Shorts** FAB (icon + label, 52dp) above the bottom bar at the bottom-right on main
  screens; Settings → Shorts → **Show Shorts button** (`shorts_show_in_navigation`) controls
  visibility. It is hidden inside the immersive Shorts feed and never blocks content.
- **Sidebar** (`ModalNavigationDrawer`, separate drawer state): minimal brand header,
  authenticated **user/profile card** (name, server name/address; opens the glass profile
  dialog with manage-account/log-out) and an independent **Remote** entry. No global search.
- **Compact top bar**: brand mark/title, menu/avatar button on top-level screens, back on
  sub-screens, no search icon.
- **Data-driven navigation customization** (`NavCustomization.kt`, `NavigationViewModel`,
  `ui/CustomizeNavigationScreen.kt`; Settings → Navigation → Customize Navigation):
  - Defaults Home/Libraries/Settings; Home is locked always-on; at most 5 destinations shown
    and at most 8 total entries.
  - Long-press drag reorder (plus accessibility "Move up"/"Move down" custom actions),
    show/hide switches with max-5 enforcement, add shortcuts to real Emby libraries from
    `GET /Users/{id}/Views`, remove library shortcuts, and restore defaults.
  - Pure, unit-tested rules handle sanitization, dedupe, clamping, label/route refresh from
    live views, and available libraries. Persisted as JSON under `nav_layout_v1` in
    `AppPreferences` (`StateFlow`) and survives restarts/reconnects/profile switches.
- **My Media navigation fix** as described in section 2; Home library cards and "See all"
  open the actual library route; bottom navigation library shortcuts reuse the same route.
- **Settings**: signed-in account and server info, Log out confirmation, saved server
  switch/remove, **Navigation** section (Customize Navigation entry), **Home** section
  (Customize Home, Show artwork, artwork size chips), **Shorts** section (see section 9),
  Remote Control, prefer-transcode and auto-play-next toggles, grid/list preference, library
  scan (`POST /Library/Refresh`), Coil disk/memory cache clear, app version/about — all in
  glass cards with design-engine switches/chips/buttons.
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
  - Dedicated **Shorts** destination in the bottom bar/navigation rail, toggleable with
    **Show Shorts in navigation**; Settings also has **Open Shorts feed**. The Shorts route
    hides launcher chrome and uses immersive system-bar hiding with restoration on exit.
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
    automatically to the next Short or the end page. Watched Shorts remain in the feed;
    ordering prioritizes recently added items from the index.
  - Controls (auto-hide after 3.6 s while playing, tap to reveal/hide): play/pause,
    mute/unmute, open item details, return to libraries, close/exit, title, optional
    overview, source library chip, duration/year/rating metadata, and a 250 ms-ticking
    progress bar with elapsed/total time. Error overlay offers Retry and Details. Empty/
    scanning state exposes Rescan and Browse libraries; the end page offers Replay from the
    start, Rescan, and Back to libraries. Lifecycle pause/resume stops/starts playback and
    handles a video that ended while backgrounded.
  - Last watched Short id (`shorts_last_item_id`) restores feed position across restarts;
    index/last position are scoped to the active account.
- **Settings (persistent via `SharedPreferences`):** Show Shorts in navigation, automatic
  detection toggle, maximum duration presets (30/60/90/180/300/600 s), aspect-ratio threshold
  presets (1.3/1.5/1.78/2.0), scan status, detected count, last successful scan time,
  progress during scans, Rescan Shorts and Open Shorts feed. Turning automatic detection off
  stops automatic scans without deleting the index; rescan remains available manually.
- **Tests:** `ShortsPipelineTest` (28 tests) and `ShortsSettingsTest` (6 tests) cover the
  rules, extraction, fingerprinting, feed ordering/position, pagination, duplicates,
  multi-library membership, metadata changes, forced rescans, deletion safety, partial/
  interrupted scans, detail failures, cache reuse and preference persistence.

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
- `NavCustomization.kt` — pure data-driven navigation rules: destination kinds
  (Home/Libraries/Settings/library shortcut), defaults, sanitization/dedupe/clamping
  (max 5 shown / 8 entries), move/setEnabled/add/remove/merge/available/restore rules, route
  builders using real Emby view IDs, and `NavLayoutCodec` JSON encode/decode.
- `ui/theme/DesignEngine.kt` — centralized Premium Design Engine (`EmbyDesign`, `EmbyColors`,
  `GlassLevel`/`GlassSpec`, spacing/radius/size/elevation/state/motion/artwork/editorial
  tokens, Material 3 scheme/typography/shapes, `EmbyInsets`). `ui/theme/Theme.kt` delegates
  `EmbyLauncherTheme` and `LauncherColors` to it.
- `ui/design/EmbyComponents.kt` — shared glass-matte/material components, buttons, chips,
  top bar, floating bottom nav, Shorts FAB, sidebar, profile dialog and insets provider.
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
  layout/artwork preference combination, scroll preservation, throttled resume refresh),
  `HomeLayoutViewModel` (Customize Home), `LibraryViewModel` (search debounce, sort/direction,
  artwork size, played/favorites/genre/year filters, filter-option loading, per-library
  persistence), `MusicViewModel` (tabs + search/sort/artwork persistence), `LibrariesViewModel`,
  `NavigationViewModel` (navigation layout + real views merge + add/remove/move/visibility/
  restore + max-5 messages), `DetailsViewModel`, `SearchViewModel`, `SettingsViewModel`
  (including Shorts settings/scan state).
- `ui/` — Compose theme/design engine, shared design components, shared media components
  (authenticated Coil artwork, artwork-size-aware `MediaCard` with compact no-artwork mode),
  Auth, Home, Customize Home, `CustomizeNavigationScreen`, Library screens with contextual
  toolbar, Details, Search, Settings, `ShortsScreen`, `AppViewModel` and the redesigned
  `LauncherActivity` scaffold (floating nav, sidebar, profile dialog, Shorts FAB).
- `PlayerActivity.kt` — Media3 ExoPlayer implementation and playback reporting.
- `MainActivity.kt` — original WebView remote shell with remote-only mode and native
  Keystore bridge.
- `app/src/main/assets/www/` — original WebView remote HTML/CSS/JS, extended with remote-only
  pairing UI and native secure-connection bridge; CSS theme tokens aligned to the Emby
  palette (`#52B54B` accent, `#090C0F` background).

## Build, lint and test results

Commands were run in this environment with JDK 17 and Android SDK at `/root/android-sdk`.

| Check | Command | Result |
|---|---|---|
| Unit tests | `gradle --offline --no-daemon testDebugUnitTest` | **138 tests passed, 0 failed** (DesignEngineTest 7, NavCustomizationTest 14, EmbyRepositoryTest 21, SessionReliabilityTest 26, ShortsPipelineTest 28, ShortsSettingsTest 6, HomeCustomizationTest 14, PlaybackResolverTest 10, EmbyUrlUtilsTest 6, EmbyModelsTest 6) |
| Android lint | `gradle --offline --no-daemon lintDebug` | **BUILD SUCCESSFUL — 0 errors, 128 warnings, 4 hints** |
| Debug + release APKs | `gradle --offline --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m" testDebugUnitTest lintDebug assembleDebug assembleRelease` | **BUILD SUCCESSFUL**; both signed with configured keys; `lintVitalRelease` passed |
| Debug APK signing | `apksigner verify --verbose --print-certs app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` | **Verified — v2 + v3** (debug cert SHA-256 `de80d32c…b0664`); v1 JAR signature present (jarsigner verified) |
| Release APK signing | `apksigner verify --verbose --print-certs app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` | **Verified — v2 + v3** (release cert SHA-256 `65aced22…ed69`, unchanged); v1 JAR signature present (jarsigner verified) |
| JAR signature | `jarsigner -verify app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` | **jar verified** (exit 0; `META-INF/CERT.SF` + `CERT.RSA` present) |
| APK alignment | `zipalign -c -v 4 <debug/release APK>` | **Verification successful** (both) |
| APK label/version | `aapt2 dump badging <release APK>` | **`EMBY External Launcher`**, `com.mediaremote.app`, versionName `2.0.0`, versionCode `2`, minSdk 24 / targetSdk 34 |
| Playback permission | `aapt2 dump permissions <debug/release APK>` | **`android.permission.WAKE_LOCK` present** in both APKs |
| Design engine in DEX | strings check across `classes*.dex` in release APK | **`EmbyDesign`, `EmbyComponentsKt`, `NavCustomizationRules`, `CustomizeNavigationScreenKt`, `LibraryScreensKt`, `LauncherActivity` present** |
| Remote asset theme | `unzip -p <release APK> assets/www/styles.css` | **`--bg: #090c0f`, `--accent: #52b54b` confirmed** |

The 128 lint warnings and 4 hints are non-blocking style/dependency/icon/string warnings (for
example `UseKtx`, `HardcodedText`, `GradleDependency`, launcher icon warnings, and deprecated
platform color setters), with **0 errors**. The only earlier lint error (Media3 unstable
`MimeTypes` usage) remains fixed with an explicit opt-in.

> Build note: running the heavy release pipeline with the default Gradle heap once failed
> with `OutOfMemoryError: Java heap space` in `mergeDexRelease` because release lint analysis
> and dex merging ran concurrently. Re-running `assembleRelease` with `--max-workers=2` and
> `-Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m"` completed successfully; the
> debug build and tests also complete with the repository's defaults.

### Debug APK
- Path: `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk`
- Size: 22,315,518 bytes (~22.3 MB)
- App label: `EMBY External Launcher`
- Version: `2.0.0` (versionCode 2), `com.mediaremote.app`
- SHA-256: `9ab02d8f07e3d82f7b5a4a73182ae48467c092ce8fd7b4aabc5ac35a5affeecd`
- Signing: debug key (`CN=Android Debug`), APK Signature Scheme **v2 + v3** verified by
  `apksigner` with v1 JAR signature present (certificate SHA-256
  `de80d32c3ba8619ceef7d98ffd80dc0faa5e332d69b949448b5ac02bcc3b0664`, unchanged);
  `zipalign -c` passed.
- Includes `assets/www/app.js`, `index.html`, `styles.css` with the remote-only pairing UI,
  the Emby palette/glass CSS and the configurable Home/Customize Home/Customize Navigation/
  library toolbar UI.

### Release APK
- Signed path: `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk`
- Size: 14,398,796 bytes (~14.4 MB), SHA-256
  `4fd47aa901b92505e1f8d3d8d7a5cb184047d6424bfc1ee795e48823b7dd3b94`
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
- `ShortsPipelineTest` (28 tests) — landscape/portrait/unusual resolution rules, square
  exclusion, missing/invalid dimensions, configurable/clamped aspect and duration thresholds,
  metadata extraction fallback, fingerprint behavior, recently-added ordering with watched
  items retained, position preservation across updates, scanner classification from list
  metadata and detail fallback, metadata change updates, forced rescans, deletion removal
  only after complete library listing, duplicates across pages/libraries, multi-library
  membership, interrupted-scan partial progress and safe resume, detail-failure partial
  status, large pagination, empty libraries, failed libraries preserving last-successful
  time/items, duration/threshold rescan behavior, cache reuse, storage JSON round-trip,
  duration formatting and authenticated repository source wiring.
- `ShortsSettingsTest` (6 tests) — defaults (auto-detect on, show in navigation on, 180 s,
  aspect 1.5), persistence of all Shorts settings and last item across new
  `AppPreferences` instances, immediate `StateFlow` updates with clamping, invalid stored
  values falling back safely, unrelated preference changes not resetting Shorts settings,
  and navigation visibility toggling back on.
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
  component-state/artwork/motion tokens, and bottom content reserve constants.
- `NavCustomizationTest` (14 tests) — default Home/Libraries/Settings navigation, Home lock,
  sanitization/dedupe, max-5 visible clamping and hidden extras retained, move clamping,
  enable/disable max enforcement, adding real library shortcuts (labels/route/viewId/type,
  idempotence, hidden-when-full then enabling), removing shortcuts only, merging live view
  labels/routes and available libraries, restore defaults, JSON codec round-trip/invalid
  rejection, `AppPreferences` nav layout persistence across instances/reset, per-library
  sort/direction/artwork-size persistence with per-type defaults, and active-filter counting.
- `EmbyRepositoryTest` (21 tests) — added `librarySearchFiltersAndFilterOptionsUseEmbyMetadata`
  covering `/Items/Filters` → `/Genres` fallback and `SearchTerm`, `Filters`, `Genres`,
  `Years`, `IsPlayed`, `IsFavorite` plus sort query parameters.
- Existing suites: `EmbyUrlUtilsTest` (6), `PlaybackResolverTest` (10), `EmbyRepositoryTest`
  (21), `EmbyModelsTest` (6), `HomeCustomizationTest` (14), `ShortsPipelineTest` (28),
  `ShortsSettingsTest` (6), `SessionReliabilityTest` (26), `DesignEngineTest` (7),
  `NavCustomizationTest` (14) — **138 tests total, 0 failed**.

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
- `app/src/test/java/com/mediaremote/app/ShortsPipelineTest.kt` (28 tests)
- `app/src/test/java/com/mediaremote/app/ShortsSettingsTest.kt` (6 tests)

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
  typography/spacing/glass tokens, navigation rules/codec/preferences and library query
  parameters are covered by JVM tests; the Compose rendering, drag-reorder gestures on
  Customize Navigation/Customize Home, drawer gestures, fade animations, glass fallback
  appearance, responsive grid column changes and player overlay controls were compiled,
  linted and DEX-checked but not exercised on an Android device/emulator.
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
- Lint reports 128 warnings and 4 hints (non-blocking style/dependency/icon warnings); the
  debug build uses the debug signing key (APK Signature Scheme v2 + v3 verified, v1 JAR
  signature present). The release build requires the existing author keystore for signing;
  without it, the release APK is unsigned.
- No Android device/emulator was available, so installation was verified statically via
  `apksigner verify`, `jarsigner -verify`, `zipalign -c`, `aapt2 dump badging`, APK asset
  inspection and DEX class-string checks rather than `adb install`.

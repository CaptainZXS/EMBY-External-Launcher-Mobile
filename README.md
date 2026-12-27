# EMBY External Launcher for Android

## Updates — Latest Version: 2.0.5 (2026-12-27)

- **GitHub Release:** [EMBY External Launcher Android 2.0.5](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/tag/v2.0.5)
- **Download:** [Emby.External.Laucher.v2.0.5.apk](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/download/v2.0.5/Emby.External.Laucher.v2.0.5.apk)
- **Full changelog:** [CHANGELOG.md](CHANGELOG.md)
- Companion desktop app: [EMBY External Launcher Desktop 2.0.5](https://github.com/CaptainZXS/EMBY-External-Launcher/releases/tag/v2.0.5)

Highlights: three connection paths (Create New Server, Connect Standalone Server, Emby Server);
standalone server discovery on loopback port 8098 and UDP 7359; server type identification
and per-profile labels; unified server switching across Home, Libraries, Landscape/Portrait
Shorts, Details, Search, playback and artwork; persisted playback progress/favorites/
Continue Watching via server schema v2; DirectStreamUrl and range streaming; native
integrated server setup/management UI using existing `EmbyDesign` theme.

## Releases

| Version | Date | Status | Release | APK |
| --- | --- | --- | --- | --- |
| **2.0.5** (versionCode 9) | 2026-12-27 | **Latest** | [v2.0.5](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/tag/v2.0.5) | [Emby.External.Laucher.v2.0.5.apk](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/download/v2.0.5/Emby.External.Laucher.v2.0.5.apk) |
| 2.0.4.1 (versionCode 7) | 2026-12-24 | Historical | [v2.0.0-audit-hardening](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/tag/v2.0.0-audit-hardening) | [Emby.External.Laucher.v2.0.4.1.apk](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/download/v2.0.0-audit-hardening/Emby.External.Laucher.v2.0.4.1.apk) |
| 2.0.0 | 2026-12-22 | Historical | [v2.0.0](https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/tag/v2.0.0) | — |

See [CHANGELOG.md](CHANGELOG.md) for the complete 2.0.5 changes and
[Release signing](#release-signing) for installation notes regarding the signing certificate.

## Standalone media server (host from Android)

The Android application can host its own standalone media server, implemented
entirely in `server/` (Kotlin). It implements the same `/api/v1` contract,
portable SQLite schema, browser interface and Emby-compatible client adapter as
the Windows server, so a server created on Android is accessible from the
Windows app, this Android app and a normal web browser on the LAN.

Choose **Create New Server** on the login screen to create the administrator
account, generate the persistent server identity/database, register multiple
SAF folders with persisted URI permissions, create libraries and scan real
media. The server runs in `ServerForegroundService` (`dataSync`) so it stays
available when the app is backgrounded, binds to LAN with a private-IP guard,
streams original SAF documents with HTTP Range/seek support, and generates
landscape/portrait artwork manually from a frame at 65% of the video duration
(<= 50 KB JPEG). Data lives in `<app.filesDir>/server/` (`server.json`,
`server.db`, `artwork/`). See `server/SERVER_ARCHITECTURE.md`,
`server/API_CONTRACT.md` and `server/DATABASE_SCHEMA.md`.

Android launcher for EMBY External Launcher with native Emby authentication, libraries,
playback and an independent WebView remote control.

> **EMBY External Launcher 2.0.0 for Android:** This repository contains a standalone Jetpack
> Compose EMBY External Launcher (native Emby authentication and secure sessions, server-driven
> Home, Movies/TV/Music/Libraries, details, Media3/ExoPlayer playback, an automatic
> TikTok-style vertical Shorts feed, Settings, and an independent Remote Control mode), now
> driven by a centralized **Premium Design Engine** and a redesigned, data-driven floating
> navigation system. See
> [`EMBY_Launcher_Android_Implementation.md`](EMBY_Launcher_Android_Implementation.md)
> for implemented features, architecture, changed files, unit tests, build results and current
> limitations. The debug APK is built at
> `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` with
> `gradle --no-daemon assembleDebug` from the repository root; the release build outputs
> `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` when release signing
> credentials are configured (otherwise `EMBY-External-Launcher-release-unsigned.apk`).

## Persistent storage, offline fallback & local Emby/Offline library engine

- **Central persistence (`LauncherDatabase.kt`, `LauncherRepository.kt`):** single private `databases/launcher.db` SQLite database caching libraries, items/metadata, Continue Watching, playback state, pending playback reports, SAF local directories/files/mappings and sync metadata, all isolated by `serverId|userId`. Transactions, WAL, pre-upgrade/corruption backups and non-destructive error handling are included.
- **Encrypted credentials & metadata:** existing `EmbySessionStore`/`SecretStore` Android Keystore AES-GCM token/PIN encryption is preserved. User-specific metadata fields (raw item JSON, overviews, original filenames/paths, local relative paths) are additionally encrypted field-level with Android Keystore AES-GCM (`LocalCipher.kt`). Corrupted/undecryptable secret entries never crash; undecryptable encrypted blobs are backed up before reset.
- **Persistent artwork cache (`ArtworkStore.kt`):** account-isolated private `filesDir/cache/artwork`, integrity-validated, atomic writes, bounded LRU cleanup, shared by cached Home/Continue Watching/Offline views and available when Emby is offline.
- **Offline-first Home / Continue Watching / playback queue:** successful session activation triggers background `OfflineSyncEngine` synchronization of Views, Resume/Continue Watching and library items. `EmbyRepository.loadHome/getViews/getItems` fall back to the account-scoped cache when Emby is unreachable; `PlayerActivity` persists start/progress/pause/resume/stop/completion through `OfflinePlaybackReporter` and only removes pending reports after a 2xx Emby response; `OfflineSyncEngine` flushes queued reports after reconnection. The Offline screen also lists cached Continue Watching/libraries/artwork while the server is down.
- **Local media & Offline section:** `LocalMediaIndexer.kt` indexes user-granted SAF folders (`ACTION_OPEN_DOCUMENT_TREE`, persisted URI permissions, add/change/remove/rescan, revoked permissions handled) and app-accessible media folders directly by URI (no copying/duplication). Matching pipeline: exact filename/path → normalized filename → series/season/episode → unverified title+year; ambiguous files stay unmatched. The dedicated **Offline** route (`OfflineLibraryScreen`) and Settings → **Offline Storage** (`OfflineStorageSettingsSection`) show local media grouped by library with verified/unverified/unmatched badges, details dialog (overview, series/episode, folder path, local resume) and direct local playback via Media3.
- **Local server detection & reconnection:** `LocalServerDetector.kt` performs loopback-only (`127.0.0.1:8096/8097`, short timeouts) Emby public-info detection, never confusing remote/LAN servers with local ones. Loopback candidates are included in `AndroidEmbyDiscovery`, so existing stable-server-ID rediscovery/IP-change recovery can reconnect automatically to a same-device server. **Automatically Detect Server** preference gates automatic rediscovery while saved-endpoint checks/manual discovery remain. Existing connectivity-triggered reconnect/retry/resume handling is preserved; deferred background work uses persisted network-constrained Android `JobScheduler` (`OfflineEngineJobService`, ~15 min) for pending playback retry, indexing/mapping and local-server detection.
- **Tests:** `OfflineEngineTest` (4 pure unit checks) added to the existing 2.0.0 suite; `PERSISTENT_STORAGE_AND_OFFLINE_ENGINE.md` documents architecture, reconciliation rules, limitations and verification status.

## Premium Design Engine, navigation & library experience

- **Single source of truth:** `ui/theme/DesignEngine.kt` defines the entire visual identity —
  authentic Emby green (`#52B54B`, bright `#77D46F`, deep `#358A33`), dark charcoal surfaces
  (`#090C0F` background, `#10161C`/`#161E26`/`#1C2631` surfaces), text hierarchy, spacing,
  radii, icon sizing, button/component states (selected/disabled/pressed/loading), motion,
  artwork tokens and glass-matte levels. `EmbyLauncherTheme`, Material 3 `ColorScheme`, and
  the legacy `LauncherColors` aliases all delegate to `EmbyDesign`, so there are no competing
  palettes or duplicated tokens. Shared components live in `ui/design/EmbyComponents.kt`
  (`GlassSurface`, `MatteCard`, `EmbyPrimaryButton`, `EmbySecondaryButton`, `EmbyGhostButton`,
  `EmbyIconButton`, `EmbyGlassPillButton`, `EmbyChip`, `MediaPill`, `EmbySectionHeader`,
  `EmbyTextAction`, `EmbyTopBar`, `EmbyFloatingNavBar`, `EmbySidebarContent`,
  `EmbyProfileDialog`).
- **Glass-matte surfaces:** bottom navigation bar, toolbars, popovers,
  dialogs, selected controls, sidebar cards and toasts use layered translucent dark
  gradients + soft top highlight + hairline border + shadow. Compose 1.6 exposes no
  backdrop-blur modifier, so the token-reserved blur radius falls back gracefully to these
  translucent dark glass surfaces; native player drawables mirror the same glass levels.
- **Dynamic bottom navigation redesign:** compact glass-matte bottom bar with **Home →
  Libraries → Shorts → Horizontal → Settings** by default, Emby-green selected state,
  minimal motion and bar-aware content reserves from `EmbyInsets.bottomContentReserve`
  (68 dp + system navigation-bar inset). The bar is mounted on every route so the content
  inset never jumps. When back navigation is available, the active destination slot (or
  the originating destination for nested pages) is replaced in place by a **Back** button;
  Home stays selected at the root. **The floating Shorts pills were removed** — Shorts
  (vertical) and Horizontal Videos (landscape) are first-class bottom-bar destinations
  backed by the existing `ShortsViewModel`/Shorts index pipelines. A minimal sidebar
  (opened from the top-bar profile avatar) contains the authenticated Emby user + server
  info and the independent **Remote** entry; the top-bar back arrow only appears on nested
  pages, so library shortcuts keep the profile/drawer entry.
- **Nested library navigation on the real back stack:** opening a folder from a library
  navigates to `library/{viewId}?title=…&collectionType=…&parentId=…`; the library toolbar
  back button and the bottom-bar Back slot pop the Navigation Compose back stack, restoring
  the previous folder/page state and scroll position. Legacy in-ViewModel folder stack remains
  only as a fallback for the old Movies/TV/Music category composable.
- **Data-driven customization (Settings → Navigation Bar):** an inline section in Settings
  and a shared `NavigationBarSettingsContent` composable support enable/disable for every
  destination (including showing/hiding Shorts and Horizontal Videos), long-press drag
  reorder (with accessibility move actions), add shortcuts to real Emby libraries from
  `GET /Users/{id}/Views`, remove library shortcuts, and Restore default navigation.
  Ordering, visibility and shortcuts persist immediately in `SharedPreferences`
  (`nav_layout_v1`) across restarts, reconnects and profile switches; legacy three-entry
  layouts are migrated automatically by appending the new core destinations and canonical
  routes are regenerated for every saved entry.
- **My Media fix + real library navigation:** Home always includes a **My Media** row built
  from the user's real `/Users/{id}/Views` (server section when available, otherwise injected
  into the fallback feed). Tapping a library card or **See all** opens the actual Emby
  library route (`library/{viewId}?title=…&collectionType=…&parentId=…`); Movies/TV/Music/box-sets and
  nested folders load real Emby items, details and playback — no hardcoded IDs or mock data.
- **Contextual library toolbar:** library screens have compact search-in-library, sort by
  Emby metadata (with direction), artwork size Small/Medium/Large/Extra Large, grid/list
  toggle and popover filters for watched status (`IsPlayed`), favorites (`IsFavorite`),
  genre and release year using Emby metadata (`/Items/Filters` with `/Genres` fallback).
  Sort, direction and artwork size persist per library (with per-type defaults), and
  selected filters are shown as removable chips. Music has the same search/sort/artwork
  controls across Albums/Artists/Songs.
- **All screens restyled through the engine:** Home hero/carousels/skeletons, Libraries,
  Movies/TV/Music, Media Details (hero, action buttons, info glass card, seasons/episodes,
  tracks), Shorts overlays/empty/error states, Settings (glass cards, design switches,
  chips, Customize Navigation section), Login/connection/server-selection, loading/empty/
  error/offline states, dialogs/profile sheet, native PlayerActivity drawables/colors and
  the WebView Remote CSS/theme color. Content stays first: compact bars, minimal padding,
  responsive artwork and fading/unobtrusive player controls.
- **Tests:** 198 unit tests passed, 0 failed across 17 suites; Android lint **0 errors**. Latest APKs
  (v1/v2/v3 signature verified by the build pipeline): debug
  `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (24,694,260 bytes, SHA-256
  `3DBE67787D6409A85047A9556CE7341884A014BD8A869503660C47A90C322C8A`) and signed release
  `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` (16,098,175 bytes,
  SHA-256 `9C46097D4F35BCCD91821F26833336C8F1AFECF96C9632757E08344F3B15790B`), both
  `com.mediaremote.app` version 2.0.0 (versionCode 2), label `EMBY External Launcher`. The full
  audit, fixes and verification are documented in `PROJECT_AUDIT/` (see `09_FINAL_VERIFICATION.md`).

## Reliable session persistence, server reconnection & discovery

- **Login once, stay signed in:** the encrypted Emby token (Android Keystore AES-256-GCM)
  and non-secret profile metadata are persisted synchronously. Reopening the app after
  process death/force-stop/restart restores the saved session and validates it before Home;
  the login screen is not flashed while a saved token exists. Temporary network failures,
  timeouts, DNS/TLS/server errors and server downtime keep the token and show an Offline
  screen with failure-specific guidance, app/server name, saved address, **Try Again**,
  **Connect as Remote** and **Log out**.
- **Server identity is the stable Emby server ID, not the IP:** profiles are keyed by
  server ID + user (legacy URL-based keys are preserved). If `192.168.0.104:8096` becomes
  `192.168.0.120:8096`, the app verifies the same public server ID, updates the saved
  endpoint for all users of that server, reuses the existing token without re-authentication
  and shows “Server IP address changed…”. Tokens are never sent to a different/unknown
  server; identity mismatch keeps the saved session.
- **Real restore order & phases:** load token → preflight public info → if unreachable
  rediscover → match stable server ID → persist new endpoint → validate token →
  restore user → Home. Explicit phases: `RESTORING_SESSION`, `CONNECTING`, `CONNECTED`,
  `RECONNECTING`, `SERVER_UNAVAILABLE`, `AUTHENTICATION_REQUIRED`, `LOGGED_OUT`.
  Only a real `401`/`403` for the still-current token marks the session expired; network
  failures never act as logout.
- **Reliable discovery and retry:** UDP 7359 discovery sends repeated probes and listens
  through delayed responses, deduplicates by server ID/URL and closes its socket. Empty
  results retry once; concurrent/repeated scans are coalesced so they cannot duplicate work.
  **Try Again**, returning to the foreground while offline, network changes (including
  Wi-Fi↔mobile transitions while active) and network reconnection run the full
  reconnect/rediscovery pipeline with loading states and serialized/race-guarded operations.
- **Safe logout:** clears the active token/user locally first (works offline), then attempts
  `POST /Sessions/Logout` best-effort; unrelated preferences (Home layout/artwork, Shorts,
  playback, sort/library) and other saved profiles are untouched, and the logged-out session
  is not restored on the next launch.
- **Tests:** `SessionReliabilityTest` adds 26 tests alongside the existing suites. The full
  suite now has **170 unit tests passed, 0 failed**; lint 0 errors. During reconnects the
  host now keeps the `LauncherScaffold` (NavController, back stack, destination ViewModels)
  mounted behind the connection overlay, so a network switch or server-IP rediscovery returns
  the user to the same page instead of recreating Home. Latest APKs are listed in the
  Premium Design Engine section above (debug 24,694,260 bytes, signed release 16,098,175
  bytes).
  See `EMBY_Launcher_Android_Implementation.md` for limitations (no live Emby server or
  Android device/emulator was available; tests use deterministic fakes).

## Configurable Home Dashboard

- **Home page modernization:** the dashboard now opens with a calm greeting header (user
  name, server context, 48 dp Customize Home and Refresh icon buttons), followed by a
  responsive hero (minimum height, never clipped) built from the first playable item in the
  user's section order — the hero item is not duplicated in its row. One primary
  Play/Resume CTA plus Details sit over a token-derived scrim; metadata uses the shared
  `MediaPill`; section "See all" uses `EmbyTextAction` with a full 48 dp target and
  semantics. Cards, skeletons (subtle pulse), empty/error states and `Crossfade` transitions
  all consume `EmbyDesign` tokens and `LocalEmbyContentBottomInset`; the scroll position is
  restored by stable item key (`section-<id>`), with a clamped index fallback.
- The Home feed is a fast, vertically scrollable Compose dashboard with horizontal artwork
  carousels for Continue Watching, Next Up, Latest Movies, Latest TV Shows, Recently Added,
  Continue Listening, Favorites and real server-provided `HomeSections` (with automatic
  fallback queries when the server does not expose home sections).
- **Settings → Home → Customize Home** lists the actual loaded server sections. Drag the
  handle to reorder, toggle sections to show/hide, or **Restore default layout**. Changes are
  saved immediately and apply to Home without a reload.
- **Settings → Home** also has **Show artwork** (compact text-only cards and gradient hero
  when off) and **Artwork size** (Small, Medium, Large, Extra Large) applied consistently to
  every home section while preserving each image's aspect ratio and using authenticated Emby
  artwork requests.
- Home layout and artwork preferences persist in `SharedPreferences` across app/device
  restarts, Emby server reconnections/switching and navigation; refreshing the Emby library
  never resets them. Home scroll position is preserved when navigating away and back, resume
  refreshes are throttled, and artwork uses Coil's memory/disk cache.
- Unit tests: `gradle --offline --no-daemon testDebugUnitTest` (170 tests total, including 14
  `HomeCustomizationTest`, 31 `ShortsPipelineTest`, 10 `ShortsSettingsTest`, 10
  `ShortsGestureRulesTest`, 26 `SessionReliabilityTest`, 7 `DesignEngineTest`, 22
  `NavCustomizationTest`, 21 `EmbyRepositoryTest`, 10 `PlaybackResolverTest` cases). Lint: 0
  errors (167 warnings, 5 hints). Latest debug/release APK sizes and SHA-256 hashes are listed
  in the Premium Design Engine section above; app label `EMBY External Launcher`.

## EMBY Shorts (automatic detection and vertical feed)

- **Independent detection pipeline:** `ShortsScanner` lists every accessible Emby library
  (`GET /Users/{userId}/Views`), paginates video items (`Movie`, `Episode`, `Video`,
  `MusicVideo`, `Trailer`) per library with `Recursive=true`, and classifies from the real
  primary video stream width/height (item-level dimensions are only a fallback when a fetched
  detail response omits stream dimensions). Nothing is hardcoded to a resolution list:
  portrait means `height > width` and `height / width >= threshold`. Default threshold is
  **1.5** (configurable 1.0–4.0); default maximum duration is **180 s** (configurable
  5–3600 s). Missing/invalid dimensions or unknown duration, landscape and square videos are
  never classified as Shorts.
- **Incremental, persistent index:** classifications and metadata live in a local SQLite
  database (`SqliteShortsIndexStore`, items + library memberships + meta) scoped to the active
  profile/server/user owner. The scanner reuses cached classifications when item metadata is
  unchanged, fetches item details only when list metadata lacks stream dimensions/duration,
  updates changed metadata on the next scan, removes deleted items only after their library
  listing completed without errors, and marks scans `COMPLETE`, `PARTIAL`, `FAILED`,
  `CANCELLED` or `INTERRUPTED` (a process killed mid-scan is reported as interrupted, never
  complete). A single scan can run at a time; duplicate requests are rejected.
- **Automatic triggers:** scans run on the application scope when an active session is
  restored/signed in (once per owner/process when automatic detection is enabled), after an
  Emby library refresh from Settings, when the duration threshold changes, and immediately
  when detection is enabled again. **Settings → Shorts → Rescan Shorts** performs a forced
  full reclassification; automatic detection can be disabled without deleting the index.
- **Bottom navigation destinations:** Shorts (vertical feed) and Horizontal Videos
  (landscape feed) are first-class bottom-navigation destinations (enabled by default,
  show/hide in **Settings → Navigation Bar**), plus Settings → Shorts → Open Shorts feed.
  Selecting a feed uses the existing `ShortsViewModel` pipeline: the portrait route uses
  `ShortsViewModel(initialLandscape = false)` and the landscape route uses
  `ShortsViewModel(initialLandscape = true)` with the shared Emby Shorts index, playback
  controller and backend. While inside a feed, the active Shorts/Horizontal slot becomes the
  bottom-bar **Back** button; leaving restores the previous page. The feed hides the top bar
  and system bars for immersion, while the bottom bar stays available and Shorts controls
  are padded above it so nothing overlaps.
- **TikTok-style feed UI:** vertical swiping (`VerticalPager`) moves to the next/previous
  Short. A single Media3 `ExoPlayer`/`PlayerView` (fit/aspect-preserving, no player controller
  overlay) is shared behind transparent pages. Page changes stop the previous Short
  immediately and settle loading with a short debounce so rapid swipes cannot start extra
  playback sessions. Playback uses authenticated `X-Emby-Token` headers, the existing
  `PlaybackResolver` (`POST /Items/{id}/PlaybackInfo`, Direct Play / Direct Stream / HLS
  transcode), text subtitle side-loading and default audio-track selection, with next-Short
  `PlaybackInfo` prefetching. Emby playback start/progress/stop reports are sent through the
  existing repository queue.
- **Playback wake-lock permission:** Media3 runs with `C.WAKE_MODE_NETWORK`, which acquires
  CPU and Wi-Fi wake locks when playback starts. `AndroidManifest.xml` declares
  `android.permission.WAKE_LOCK`; without it ExoPlayer throws `SecurityException` as soon as
  Shorts auto-play (or the normal player starts), crashing the app. The same permission also
  covers `PlayerActivity`.
- **Controls:** tap to reveal/fade controls (auto-hide after the configured delay, 3.6 s by
  default, or disable auto-hide): play/pause, mute/unmute, open item details, return to
  libraries, close/exit, title, optional overview, source library chip, duration/year/rating
  metadata, and a live progress bar (250 ms updates) with elapsed/total time. Controls can be
  hidden entirely in **Settings → Shorts Player**, while the top bar/Back stays available.
  Buffering shows artwork from authenticated Emby images as a placeholder until the video is
  ready. Errors show Retry and Details. The last page offers Replay from the start, Rescan,
  and Back to libraries; a single-Short feed loops in the same playback session, while
  multi-Short feeds advance automatically and never permanently exclude watched Shorts. The
  landscape feed places its compact icon-only action column vertically on the right edge by
  default (customizable to the left), clear of the top bar and bottom navigation. Every
  entry into Vertical Shorts or Horizontal Shorts shuffles the complete available collection
  into a fresh random order for that session (never repeating the immediately previous order
  when two or more videos exist), keeps the order stable while the feed stays open, and
  restores the last watched Short position across app restarts. Horizontal Shorts retains
  its Date added (newest/oldest) and Random sort tabs, and both modes track their previous
  shuffle order separately.
- **Player gestures (vertical and landscape):** left-edge vertical drag adjusts this window's
  brightness (up brighter), right-edge vertical drag adjusts real media volume
  (`AudioManager.STREAM_MUSIC`, up louder), and press-and-hold anywhere on the video activates
  the selected temporary playback speed (1.5×, 2× default, 3×) then restores the previous
  playback speed immediately on release/cancel/interruption. Edge zones are the outer 25% on
  each side so the centre keeps `VerticalPager`/`HorizontalPager` swipe navigation without
  accidental brightness/volume triggers; buttons consume their own touches. Minimal glass HUDs
  show brightness/volume percentage and an animated speed pill. The window brightness override
  is restored when leaving the player; multi-touch, pointer cancellation, page switches,
  host pause and lifecycle changes end temporary speed safely. **Settings → Shorts Player**
  controls gesture enables, brightness/volume sensitivity sliders, hold delay (200/300/500/800
  ms), temporary speed, control visibility, auto-hide toggle/delay, indicator visibility,
  landscape control position, control size, control spacing, and Restore default player
  settings; all settings save immediately and survive restarts.
- **Settings:** automatic detection toggle, maximum duration
  presets, aspect-ratio threshold presets, scan status/progress, detected count, last
  successful scan time, Rescan Shorts, and Open Shorts feed; appearance in the bottom bar is
  controlled by the Shorts switch in **Settings → Navigation Bar**. All settings persist in
  `SharedPreferences` (`shorts_auto_detect`, `shorts_max_duration_seconds`,
  `shorts_aspect_ratio_threshold`, `shorts_last_item_id`, player/gesture keys
  `shorts_hold_to_seek_2x`, `shorts_hold_to_seek_speed`, `shorts_brightness_gesture_enabled`,
  `shorts_volume_gesture_enabled`, `shorts_brightness_sensitivity`,
  `shorts_volume_sensitivity`, `shorts_hold_delay_ms`, `shorts_show_playback_controls`,
  `shorts_auto_hide_controls`, `shorts_controls_auto_hide_ms`, `shorts_gesture_indicators`,
  `shorts_landscape_controls_position`, `shorts_control_scale`, `shorts_control_spacing`,
  `shorts_last_shuffle_order_vertical`, `shorts_last_shuffle_order_landscape`, plus
  `nav_layout_v1` for navigation visibility/order).
- **Tests:** 51 automated Shorts tests (`ShortsPipelineTest` 31 + `ShortsSettingsTest` 10 +
  `ShortsGestureRulesTest` 10) cover classification thresholds/ratios/durations, missing
  dimensions, extraction and fingerprints, ordering and position preservation, pagination,
  duplicates, multi-library membership, metadata changes, forced rescans, deletion safety,
  partial/interrupted scans, detail failures, cache reuse, gesture zone/vertical-intent
  rules, brightness delta/sensitivity math, volume step thresholds, normalized hold
  delay/auto-hide/sensitivity ranges and player preference persistence/restore defaults. See
  `EMBY_Launcher_Android_Implementation.md` for architecture, file list and verification
  limitations (no live Emby server or Android device was available in this environment).

## Connection wizard

1. **Find your Emby server** — automatically broadcasts the real Emby LAN
   discovery probe (`"who is EmbyServer?"`, UDP 7359) and lists discovered
   servers. Previous / Skip are centered; tapping a server validates it with
   `GET /System/Info/Public` and continues to login.
2. **Manual address** — opened with Skip; enter `http://192.168.0.104:8096`
   (host:port also accepted). The address is validated via the real Emby public
   info endpoint before continuing.
3. **Sign in** — username/password are authenticated against the selected Emby
   server through the existing Windows receiver backend (`RemoteAuthService` +
   official `EmbyApiClient`, now accepting the selected `serverUrl` over HTTP/WS
   auth). The Windows Emby Remote receiver is discovered automatically in the
   background (UDP 8765) to preserve remote-control features.
4. **Persistent session** — selected server config and receiver token are saved
   in localStorage; the Emby access token is stored only in Android Keystore
   (`EmbySessionStore`). Restart reconnects with the saved token and validates
   the Emby session without asking credentials; expired sessions open the login
   step with a clear error; offline sessions retry on reconnect.

## Emby login (native Android authentication)

- The login wizard authenticates **directly against the selected Emby server**
  through the native `EmbyAuthClient` (Android bridge
  `authenticateEmby(serverUrl, username, password, callbackId)`):
  1. validates/normalizes the URL and probes `GET /System/Info/Public`
     (reachability + Emby identification before any password is sent);
  2. posts `POST /Users/AuthenticateByName` with JSON
     `{"Username": "...", "Pw": "..."}` and the required
     `X-Emby-Authorization` client/device headers;
  3. validates the returned access token with `GET /Users/{userId}`;
  4. stores the session in Android Keystore (`EmbySessionStore`, AES-GCM); the
     token never enters JavaScript.
- Login failures are mapped distinctly: `AUTH_FAILED` (invalid credentials),
  `FORBIDDEN_USER`, `EMBY_TIMEOUT`, `EMBY_UNAVAILABLE` (network/DNS/refused),
  `EMBY_TLS_ERROR`, `EMBY_SERVER_ERROR`, `NOT_EMBY`, `RATE_LIMITED`,
  `EMBY_CLEARTEXT_BLOCKED`, `INVALID_SERVER`, `CANCELLED`.
- Native requests use 8s connect / 12s read timeouts; JS cancels the native job
  on timeout (`cancelEmbyAuth` disconnects the active connection) instead of
  waiting on an unbounded request.
- The Windows receiver link is established separately after Emby login succeeds
  (`RemoteAuthService` / `EmbyApiClient` now omit a redundant third
  `/System/Info` request, honor cancellation promptly and map timeout/TLS/server
  errors accurately). A PC receiver timeout/auth error never clears a valid
  direct Emby session or reopens the login wizard. Secure sessions restore on
  app restart without asking credentials.

## Refresh Emby Library (Settings)

- **Settings → Emby Library → Refresh Emby Library** triggers the official
  server library scan (`POST /Library/Refresh`, same action as Emby Dashboard →
  Library → Scan Libraries) through the existing authenticated native Emby
  bridge.
- Before triggering, the app checks `GET /ScheduledTasks`; if the
  `RefreshLibrary` / "Scan media library" task is already running it attaches
  to that task instead of sending a duplicate scan. Rapid duplicate clicks are
  also rejected and the button is disabled while active.
- **Live progress:** the app polls `GET /ScheduledTasks` and reads the real
  task state and `CurrentProgressPercentage`. The progress bar is determinate
  only when the server supplies a percentage; otherwise it is indeterminate and
  percentage/ETA remain unavailable. Estimated remaining time is derived only
  from the server-reported percentage and measured elapsed time and is labelled
  as an estimate. Stages shown: Scanning library, Refreshing metadata,
  Updating artwork & caches, and Synchronizing app library (only when app sync
  actually runs after server completion).
- **Completion sync:** clears the native 24 MB artwork LRU cache
  (`AndroidRemote.clearEmbyImageCache()`), increments the artwork cache-busting
  revision, reloads the current library view/metadata via `forceRefresh()`,
  rerenders the grid, and displays a clear success or failure message.
- **Failures:** distinguishes Emby administrator permission required (403),
  expired session (401), server task failure/cancel with server error message,
  and network interruptions (retries poll with backoff without re-POSTing the
  scan; persistent loss reports a clear failure and stops).
- **Tests:** `node tests/RemoteLibraryTests/library_refresh.test.js` (9 checks)
  and UI integration in `native_auth_player.test.js`; verified live against
  Emby 4.11.0.3 `POST /Library/Refresh` (204) with real scheduled task progress
  percentages observed during a running scan.

## Premium in-app video player

- Tapping a playable video item in **Select from Library** launches the native
  Android **Media3/ExoPlayer 1.7.1** full-screen player (`PlayerActivity`).
  Audio items keep the existing PC playback handoff; remote controls and the
  library WebView state remain intact when the player closes.
- **Streaming:** resolves the item via Emby
  `GET /Users/{userId}/Items/{id}` and `POST /Items/{id}/PlaybackInfo`; uses
  DirectPlay/DirectStream URLs or transcoded HLS (`master.m3u8`) with
  `X-Emby-Token` headers, emitting playback start/progress/pause/seek/stop to
  `/Sessions/Playing`, `/Sessions/Playing/Progress` and
  `/Sessions/Playing/Stopped`. Resume position uses
  `UserData.PlaybackPositionTicks`; network interruption shows a retry overlay
  and resumes from the last known position.
- **Controls:** play/pause, timeline with current/total time, ±10s seek, volume
  slider + mute, audio track selection, subtitle selection/Off and ±100ms
  subtitle sync offset, playback speed 0.5x–2x, previous/next episode, chapter
  navigation, fullscreen/immersive toggle, buffering spinner and display aspect
  modes (Fit default / Zoom / Stretch).
- **Dedicated rotation button:** sets explicit portrait/landscape orientation
  regardless of sensor/auto-rotate; activity handles configuration changes
  without recreating playback and restores the original requested orientation
  when exiting.
- **Glass controls:** translucent dark glass buttons/panels with gradient
  scrims, auto-hide after 3.5s during playback, tap to reveal.

## Launcher icon

Debug and Release APKs use the root `Assets/Icon.png` artwork. `mipmap-*`
`ic_launcher.png`, `ic_launcher_round.png` and adaptive `ic_launcher_foreground.png`
are generated from that source file (unmodified); adaptive XML uses
`@mipmap/ic_launcher_foreground` with a white background.

## Live video background and glass appearance

- The Android remote can show the video currently playing on the Windows PC
  as a full-screen background behind translucent glass controls (remote
  buttons, navigation, volume/media panels, touchpad/input surfaces and
  actions). A dark scrim and text shadows keep labels/icons readable at every
  supported opacity.
- **Settings → Appearance → Background Appearance** provides a **Live video
  background** enable/disable toggle and a **Glass opacity** slider (25%–95%).
  Changes apply immediately via the `--glass-opacity` CSS variable and persist
  in localStorage (`mediaRemote.background.enabled`,
  `mediaRemote.glass.opacity`) across restarts. The legacy connection wizard
  remains available from the Appearance sheet's Connection section and the
  status pill.
- The Windows receiver exposes authenticated low-resolution preview endpoints:
  `GET /api/live/info` (capability metadata included as `playback.livePreview`
  in status/ready/command payloads) and `GET /api/live/frame` (480px-wide JPEG
  snapshot at 2 fps with `X-Preview-Item-Id`, `X-Preview-Position-Ticks`,
  `X-Preview-Frame-Id`, `X-Preview-Width/Height`, `X-Preview-Source` headers and
  CORS expose headers). Internal LibVLC playback snapshots the actual desktop
  video renderer; external player playback uses a muted hidden LibVLC preview
  renderer synchronized to the external player's reported media, position,
  play/pause and seek state. Preview never reports Emby progress or creates a
  second playback session, and releases external preview resources after 4
  seconds without requests.
- The Android app polls frames only while foregrounded (including the native
  `MainActivity.onPause/onResume` lifecycle bridge), connected/authenticated,
  feature enabled, outside the Library view, and video playback is active. It
  follows play, pause (holds the paused frame and stops polling), seek, resume,
  media changes (clears old frame, ignores late frames for previous media),
  stop, and connection loss; network failures back off exponentially, clear
  the stale frame after repeated failures and recover automatically. Unsupported
  preview responses (audio-only, stopped, unavailable, unauthorized) are
  handled gracefully.
- **Library artwork, posters and thumbnails are unaffected:** opening the
  library clears and stops the live background, and library tiles/artwork are
  explicitly excluded from glass/transparency changes.

## Select from Library

- The remote interface exposes **Select from Library** (kept separate from the
  keyboard/touchpad remote; Android back returns through library selection).
- Libraries come from `GET /Users/{userId}/Views`; collections use
  `GET /Users/{userId}/Items` with polished hierarchy rules (Movies, TV Shows →
  Seasons → Episodes, Music artists → albums → tracks, folders), 60-item
  pagination and nested breadcrumb navigation.
- Artwork uses real Emby image tags through the native `/emby-image` proxy
  (`X-Emby-Token` added natively, 24 MB LRU cache). Grid sizes Medium / Large /
  Extra Large keep artwork aspect ratio and cap the visible grid at 2×2 with
  scrolling for the rest.
- The authenticated Emby access token returned by the receiver after the
  existing username/password sign-in is stored only in native
  `EmbySessionStore` (Android Keystore AES-GCM) and reused through the native
  `embyRequest` bridge; it is never written to localStorage or logged.
- **Sort / Shuffle:** the library toolbar has Name (default) and Shuffle sort
  options. Selecting Shuffle fetches the entire current library/folder (all
  pages), shuffles every item, pages the shuffled result in 60-item slices, and
  displays a Shuffle button that generates a fresh random order of the complete
  collection on every press. Works for Movies, TV Shows/Seasons/Episodes,
  Music artists/albums/tracks and folders.
- Tapping a playable video/audio item sends `playItem` to the Windows receiver,
  which launches the configured external player (PotPlayer recommended) or the
  in-app player. External Player settings (`playerSettings`/`setPlayerSettings`)
  show PotPlayer as recommended with the official https://potplayer.tv/ link,
  detection, manual path and enable toggle.
- Logic tests (run from the repo root):
  - `node tests/RemoteLibraryTests/remote_library.test.js` (20 checks)
  - `node tests/RemoteLibraryTests/connection_wizard.test.js` (5 behavioural checks of the real WebView scripts)
  - `node tests/RemoteLibraryTests/live_background.test.js` (9 checks for sync, pause/resume/seek/media changes, failures, opacity persistence)
  - `node tests/RemoteLibraryTests/live_background_ui.test.js` (3 UI-level checks of the real WebView scripts)
  - `node tests/RemoteLibraryTests/native_auth_player.test.js` (8 checks for native Emby sign-in, error classification, secure restore, settings refresh UI, and Media3 player wiring)
  - `node tests/RemoteLibraryTests/library_refresh.test.js` (9 checks for Emby library scan trigger, real task progress, no invented ETA/percentage, duplicate prevention, network failure handling and app sync)
- APK outputs: `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` and
  `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` (signed release when
  signing credentials are configured, otherwise
  `EMBY-External-Launcher-release-unsigned.apk`).

## Release signing

- A release keystore is configured in this workspace at `keystore/emby-release.jks`
  (PKCS12, RSA 2048, alias `emby-release`, validity 10000 days,
  `CN=EMBY External Launcher, OU=Mobile, O=EMBY External Launcher, C=US`).
  The store/key passwords are stored in the gitignored `keystore.properties`;
  both files are ignored by git and must be backed up securely — losing them
  prevents future releases from updating installed copies.
- **2.0.5 signing note:** the original `65aced22…` workspace keystore was not present in
  the build environment, so 2.0.5 was signed with a newly generated release keystore using
  the same alias/DN and conventions. Certificate SHA-256 for 2.0.5:
  `b55d3ba8be4984fa151bae4353733263d2116cf9ec68623b42e67c0ae61c454b`. Because the signing
  certificate differs from 2.0.4.1, uninstall the previous installed build before installing
  2.0.5 (Android does not allow in-place updates across different signing keys). Back up
  `keystore/` and `keystore.properties` so future 2.0.5+ updates remain compatible.
- Release APKs carry v1 JAR signature files (`jarsigner -verify` passed) plus verified
  APK Signature Scheme v2 and v3 (`apksigner verify --verbose --print-certs`, `zipalign -c`
  passed).
- Signing configuration (`app/build.gradle.kts`) reads `keystore.properties` (gitignored) or
  environment variables `EMBY_RELEASE_KEYSTORE`, `EMBY_RELEASE_STORE_PASSWORD`,
  `EMBY_RELEASE_KEY_ALIAS`, `EMBY_RELEASE_KEY_PASSWORD`. Copy
  `keystore.properties.example` to `keystore.properties` and point `storeFile` at the release
  keystore. The keystore and passwords are never committed to git. For public
  distribution, replace the workspace-generated key with your own author key and
  keep it stable across releases.
- Without signing credentials a release build still produces an unsigned APK
  (`EMBY-External-Launcher-release-unsigned.apk`, for build checks only); attach only the
  signed `EMBY-External-Launcher-release.apk` to users/installers.

## Integration

- The app sends **logical action IDs** with `{"type":"command","command":"play.toggle"}`.
  Windows looks up the user's saved key binding in **Settings → Remote Controls**
  and injects that key combination into the currently focused application.
- The Windows server pushes `{"type":"bindings","commands":{...}}` whenever bindings are
  saved, so the Android UI updates its shortcut hints without rebuilding the APK.
- The **Mouse** button opens a full-screen touchpad over the entire screen:
  - move finger = relative Windows cursor movement (batched with `requestAnimationFrame`)
  - tap = left click, double tap = double click
  - hold = press-and-hold drag (`leftDown`, move, `leftUp`)
  - two-finger vertical drag = mouse wheel scroll
  - dedicated **Right click** control and **Exit** button
- Mouse messages use the separate protocol `{"type":"mouse","action":"...", ...}`.
  Supported actions: `move` (`dx`,`dy`), `leftClick`, `rightClick`, `doubleClick`,
  `middleClick`, `leftDown`, `leftUp`, `rightDown`, `rightUp`, `wheel` (`delta`).
- Discovery uses UDP 8765 (`who is EmbyLauncherRemote?`) through a native Kotlin
  bridge, and sign-in uses the Emby account form against the in-process Windows server.

## Build

Requirements: JDK 17–21, Android SDK platform 36, build-tools 35+, Gradle 8.14+.

Run from the Android project root (this workspace):

```bash
gradle --offline --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx2560m -XX:MaxMetaspaceSize=768m" testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (debug-signed with v2 + v3
  plus a v1 JAR signature)
- `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` (signed release with the
  configured release keystore; without credentials it builds as
  `EMBY-External-Launcher-release-unsigned.apk`)

> `app/build.gradle.kts` enables v1, v2 and v3 signing for both debug and release configs.
> The current APKs pass `apksigner verify` for v2 + v3 (minSdk 24 reports v1 as not required),
> carry v1 JAR signature files verified by `jarsigner -verify`, and pass `zipalign -c`.

Latest verified APKs (full application audit, security/navigation/UI fixes and toolkit setup):

- `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` — 24,694,260 bytes, SHA-256
  `3DBE67787D6409A85047A9556CE7341884A014BD8A869503660C47A90C322C8A` (debug-signed, v1/v2/v3
  signing enabled by the build)
- `app/build/outputs/apk/release/EMBY-External-Launcher-release.apk` — 16,098,175 bytes,
  SHA-256 `9C46097D4F35BCCD91821F26833336C8F1AFECF96C9632757E08344F3B15790B` (signed with the
  configured release keystore, v1 JAR + v2/v3 verified; certificate
  `CN=CaptainZXS, OU=Emby External Launcher, O=CaptainZXS, C=US`, SHA-256
  `32961903217e8ba209d3a20028e879bc878ee5199637fa33185e34468c6bf792`)
- Tests: `gradle --offline --no-daemon testDebugUnitTest` — **198 passed, 0 failed** (17 suites)
- Lint: `gradle --no-daemon lintDebug` — **0 errors**
- Release build: `gradle --offline --no-daemon assembleRelease` passed `lintVitalRelease`
- APKs report application label `EMBY External Launcher`, application ID
  `com.mediaremote.app`, version `2.0.0` (versionCode `2`).
- Release DEX contains `EmbyDesign`, `EmbyComponentsKt`, `NavCustomizationRules`,
  `NavigationBarSettingsKt`, `LibraryScreensKt` and `LauncherActivity`; the packaged
  Remote assets contain the Emby palette (`--accent: #52b54b`, `--bg: #090c0f`).
- **Testing limitation:** no live Emby server, Android device or emulator was attached in
  this environment (`adb devices` returned no devices), so interactive UI navigation,
  gestures, playback and different physical screen sizes were reasoned through code paths
  and covered indirectly by the JVM navigation/persistence/backend tests and builds, not by
  on-device UI automation.

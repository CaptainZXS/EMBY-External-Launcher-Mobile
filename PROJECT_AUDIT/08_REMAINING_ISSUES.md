# 08 — Remaining Issues, Limitations & Risks

Every item below was investigated against source code and **not** silently skipped or marked fixed.
Automatic correction was omitted where it would require live backend/protocol changes, user-facing
product decisions, breaking LAN workflows, device verification, or a large architectural rewrite
outside the scope of safe evidence-based fixes.

## Critical / High

### REM-01 · Critical · Token bound only to unauthenticated server ID string (API-01 / SEC-01)
- **Problem:** `EmbyRepository.kt:410-430,445-467,538-658`, `EmbyAuthClient.kt:96-110` bind sessions
  to `Id` from unauthenticated `GET /System/Info/Public`. `restoreSession` sends `X-Emby-Token` to
  any rediscovered URL advertising the saved `Id`; on an untrusted LAN, an attacker can spoof UDP
  7359 or MITM plain HTTP and harvest the long-lived token.
- **Investigation:** traced restore → `validateTokenAt` → `EmbyHttpClient.request`; no certificate
  pinning or TLS requirement for token-bearing calls.
- **Why unfixed:** requires a product/security decision (HTTPS-only + user-accepted certificate
  fingerprint bound to `serverId`, or an explicit LAN HTTP opt-in) and compatible receiver/server
  configuration. Naively enforcing TLS would break existing HTTP-only LAN Emby installations.
- **Next step:** implement TOFU certificate binding for Emby HTTPS endpoints; surface an explicit
  "unencrypted LAN" consent warning for HTTP and block token transmission to unverified endpoints.

### REM-02 · High · Global cleartext traffic + `http://` default (API-02 / SEC-02)
- **Problem:** `AndroidManifest.xml:20` sets `usesCleartextTraffic="true"` with no
  `networkSecurityConfig`; `EmbyUrlUtils.kt:15-20` and `EmbyAuthClient.kt:374-392` default scheme-less
  addresses to `http://`, so passwords and tokens traverse LAN unencrypted.
- **Investigation:** checked manifest and both URL normalizers. Android `networkSecurityConfig`
  domain rules cannot whitelist arbitrary private IP ranges, so XML-only restriction would break
  LAN HTTP discovery.
- **Why unfixed:** requires choosing HTTPS-preferred defaults plus a user-facing HTTP warning or
  per-server consent flow; potentially disruptive to existing setups.
- **Next step:** prefer `https://` (8920) when probing, add an HTTP security notice on Login/Settings,
  and evaluate `networkSecurityConfig` blocking cleartext to public IP ranges via runtime checks.

### REM-03 · High · Remote pairing PIN exposed during first TLS TOFU fetch (API-05 / SEC-05)
- **Problem:** `RemoteHttpClient.kt:53-55,61,73-92,232-241` uses an accept-all-certificate
  `inspectionClient` to fetch `/api/pairing-info`, but `remote-protocol.json:17,47,56` puts
  `pairing.pin` in that payload. An active MITM can read the PIN and pair with the real receiver.
- **Investigation:** confirmed `RemoteJson.parsePairingInfo` reads `pairing.pin` from the
  unauthenticated response; client-side TOFU runs after parsing.
- **Why unfixed:** requires a **receiver-side protocol change** (keep PIN out of unauthenticated
  pairing-info, or deliver fingerprint out-of-band via QR only). Client cannot protect a secret the
  server sends before trust is established.
- **Next step:** update `remote-protocol.json` and Windows receiver to return fingerprint-only
  metadata over untrusted TLS; require out-of-band QR fingerprint verification before sending PIN.

### REM-04 · High · Cleartext LAN PIN / Emby password / remote token (API-06 / SEC-06)
- **Problem:** `RemoteSessionController.kt:99-115,213-232,380-398`,
  `RemoteDiscoveryDataSource.kt:39`. Unauthenticated UDP discovery replies control `tls=false`;
  non-loopback LAN connections accept `ws://` and transmit `RemoteAuthRequest(pin|username,password)`.
- **What was fixed:** `RemoteSessionController.connect` now rejects malformed and public/non-private
  hosts (`RemotePairingInfo.isLocalNetworkHost`).
- **Why remaining:** blocking `ws://` on private LAN would break existing non-TLS desktop receivers;
  secure auth requires the receiver to always offer TLS (or QR-verified TLS) and the UI to guide
  users through TOFU.
- **Next step:** require `wss://` for non-loopback credential auth once receiver TLS is mandatory;
  show an explicit insecure-connection warning for cleartext LAN pairing.

### REM-05 · High · Same-origin redirect token leakage via Media3 `HttpDataSource` (API-04 partial / SEC-04)
- **Problem:** `PlayerActivity.kt:404-419` still attaches `X-Emby-Token` to all ExoPlayer HTTP
  requests. Absolute media/subtitle URLs are now origin-enforced and cross-protocol redirects
  disabled, but a same-protocol redirect from the trusted Emby origin to a different host/port can
  still carry default request headers inside `DefaultHttpDataSource`.
- **Investigation:** Media3 `DefaultHttpDataSource` copies request properties on same-protocol
  redirects; a custom `HttpDataSource` with strict `instanceFollowRedirects=false` and exact-origin
  redirect validation is required to fully close this.
- **Why unfixed:** replacing the ExoPlayer data source is a higher-risk playback rewrite without a
  live Emby server or HLS/transcode stream to validate against.
- **Next step:** implement an origin-scoped `HttpDataSource` and verify against direct play, HLS,
  transcoding, and side-loaded subtitles on a real server.

### REM-06 · High · Shorts playback reports bypass offline queue and capture no session identity (A-02)
- **Problem:** `ShortsPlaybackController.kt:678-692,713-740,742-772`,
  `EmbyRepository.kt:287-289,1650-1685,1832-1846`. Reports go through an unlimited in-memory
  `Channel<PlaybackReport>` → `currentSession()` at send time; they are dropped offline and can be
  attributed to the wrong account after profile switch.
- **Investigation:** compared with `OfflinePlaybackReporter.kt:23-63` (persists with explicit
  session/accountKey). `PlaybackReport` carries no session identity.
- **Why unfixed:** requires changing Shorts report dispatch to capture `EmbySession` and route via
  `OfflinePlaybackReporter.submit()` (or adding session fields + validation to `PlaybackReport`),
  touching playback resume semantics without device verification.
- **Next step:** add session/account identity to `PlaybackReport` and persist via
  `OfflinePlaybackReporter`; add unit tests for offline/account-switch scenarios.

### REM-07 · High · `PlayerActivity` blocking HTTP and duplicated resolver logic (A-06)
- **Problem:** `PlayerActivity.kt:123-130,686-749,808-867,1818-1857` uses non-daemon
  `SingleThreadExecutor`s and raw `HttpURLConnection` with 8–15 s timeouts that `shutdownNow()`
  cannot interrupt; `resolvePlayback` duplicates `PlaybackResolver` with divergent transcoding
  rules (`supportsTranscoding` vs non-blank URL), unbounded `readBytes()`.
- **Investigation:** traced `onDestroy` teardown and compared both resolvers.
- **Why unfixed:** consolidating onto `EmbyHttpClient.request()` + `EmbyApiJob` cancellation and
  `PlaybackResolver` is a substantial playback refactor requiring real-server regression testing.
- **Next step:** replace raw HTTP with cancellable `EmbyApiJob`, bound response reads, and a single
  resolver used by both normal player and Shorts.

## Medium

### REM-08 · Medium · Long-lived pairing PIN persisted and auto-used on startup (API-13 / SEC-13)
- **Problem:** `RemoteSecureStore.kt:18-34`, `RemoteSessionController.kt:196-210,562-575` store the
  static PIN and auto-connect with it even without a saved opaque token (`remote-protocol.json:169`
  expects token auth).
- **Why unfixed:** removing auto-PIN reconnect changes pairing UX for current users; needs decision
  whether to prompt or require re-pairing.
- **Next step:** persist PIN only for an explicit re-pair flow; auto-connect with token only.

### REM-09 · Medium · Inconsistent 403 expiry semantics (API-15 / BUG-09)
- **Problem:** `EmbyRepository.kt:496-508` deletes the token on 403 during restore, while
  `requestBody:1847-1851` / `EmbyModels.kt:16` treat only 401 as unauthorized;
  `EmbyAuthClient.kt:158-161` maps 403 to `FORBIDDEN_USER`.
- **Why unfixed:** correct policy depends on server behavior (some Emby versions return 403 for
  missing/invalid token, others for permission denial). Needs live-server verification before
  unifying.
- **Next step:** unify 401/403 handling across restore and API calls after checking target server
  version semantics.

### REM-10 · Medium · URL normalizer divergence (API-17) & HTTP robustness gaps (API-18 / BUG-12)
- **Problem:** `EmbyAuthClient.kt:374-396`, `EmbyUrlUtils.kt:11-36`, `MainActivity.kt:731-749` use
  different rules; `EmbyHttpClient.isSafePath` rejects `..` in search terms and allows `#`;
  `LocalServerDetector.kt:48` uses unbounded `readBytes()`; `MainActivity.performEmbyRequest`
  returns 3xx bodies raw; no transient retry.
- **Why unfixed:** unifying every HTTP path touches login, discovery, legacy WebView and player;
  high regression surface without live-server tests.
- **Next step:** migrate all callers to `EmbyUrlUtils.normalizeServerUrl` and `EmbyHttpClient`.

### REM-11 · Medium · WebView hardening (API-19)
- **Problem:** `MainActivity.kt:863-929,1161-1209` has no CSP, allows external subresources, sets
  `safeBrowsingEnabled=false`, and exposes JS bridges on `appassets.local`. (Dead shell today — not
  started by `LauncherActivity`.) API-11's session injection was fixed, but CSP remains.
- **Why unfixed:** CSP must be validated against `assets/www/app.js` and `library.js` before
  enabling; risk of breaking the legacy WebView if ever re-enabled.
- **Next step:** add a restrictive CSP allowing only `appassets.local` and configured Emby server
  origins, then verify with WebView logs.

### REM-12 · Medium · Remote protocol incomplete integrations (API-20)
- **Problem:** `remote-protocol.json` endpoints `/api/status`, `/api/command`, `/api/player`,
  `/api/play`, `/api/live/*` and WS `playerSettings`, `setPlayerSettings`, `playItem`, `logout`
  have decoders/methods but no callers; `RESPONSE_TIMEOUT_MS` unused; delegated
  `ready.emby.accessToken` stored (`RemoteSessionController.kt:477-481`) but never populates native
  `EmbySessionStore`; `RemoteProtocol.kt:167-168` omits `formatHost` for IPv6.
- **Why unfixed:** these are feature completions requiring receiver-side protocol verification, not
  defect fixes.
- **Next step:** prioritize `emby.accessToken` integration and WS ack timeout; verify endpoint
  compatibility with the Windows receiver.

### REM-13 · Medium · Offline library sync truncation & non-unique mapping join (A-05 partial / A-11)
- **What was fixed:** `OfflineSyncEngine.fetchLibraryItems` now sets `library_sync_complete` only on
  full pagination and calls `pruneStaleLibraryItems` to delete removed server items.
- **Remaining:** `MAX_PAGES_PER_LIBRARY = 3` × `PAGE_SIZE = 200` still caps a single sync at 600
  items/library; `LauncherRepository.getOfflineLibrary:986-997` joins `local_mappings` on
  `local_file_uri` without `GROUP BY`/`DISTINCT`, so a file matched to N items emits N rows and
  inflates counts.
- **Why unfixed:** increasing pagination depth needs real large-library performance testing; the
  mapping join needs a deterministic preferred-match rule (product decision).
- **Next step:** paginate until `StartIndex >= TotalRecordCount` with an explicit partial flag; add
  `UNIQUE(account_key, local_file_uri)` or aggregate mappings deterministically.

### REM-14 · Medium · Database corruption recovery & ShortsIndexStore upgrade (A-04 partial / A-13)
- **What was fixed:** `LauncherDatabase.handleCorruption` closes the cached helper and backs up /
  renames `.db`, `-wal`, `-shm` together.
- **Remaining:** `SafeErrorHandler.onCorruption()` is still a no-op; `ShortsIndexStore.kt:250-299`
  uses a global `item_id` PK without `owner_key` (isolation depends on meta + `deleteAll()`) and
  `onUpgrade()` drops all tables without backup.
- **Why unfixed:** schema changes require careful migration/backup design and device testing with
  real cached data; not safe to rewrite blindly.
- **Next step:** add additive migrations + backups for `ShortsIndexStore`; include `owner_key` in
  PK/queries; coordinate `SafeErrorHandler` with corruption recovery.

### REM-15 · Medium · `LocalServerDetector`, `PlayerActivity` subtitle cache, `JobScheduler` verification
- **Problem:** `LocalServerDetector.kt:48` unbounded `readBytes()`; `PlayerActivity.kt:215,1063-1083`
  caches up to 240 `CueTransition` objects with `Bitmap` references; `onStop()` reports Pause but
  never `/Sessions/Playing/Stopped`; `OfflineEngineJobService` rescheduling fix (A-03) not verified
  on a real device.
- **Why unfixed:** require device/profiler or live-server verification.
- **Next step:** bound detector reads and subtitle bitmap bytes; add a device test for periodic job
  execution and background playback stop reporting.

### REM-16 · Medium · Touch targets below 48dp outside shared `EmbyIconButton` (UI-06 partial)
- **Problem:** `EmbyComponents.kt` buttons 44/40/38/~32dp; `LibraryScreens.kt` toolbar 40dp /
  clear-search 30dp; `DetailsScreen.kt` 44/40dp; `ShortsScreen.kt` 34–40dp; `NavigationBarSettings`
  38/36dp; `activity_player.xml` 34–46dp; remote screens 32–44dp. Only the shared
  `EmbyIconButton` default was raised to 48.dp in this audit.
- **Why unfixed:** changing every explicit size risks layout collisions in dense toolbars and the XML
  player without visual QA on a device.
- **Next step:** apply `minimumInteractiveComponentSize()` or 48dp hit boxes with smaller visual
  decorations per screen, then visually verify on compact phones.

### REM-17 · Medium · Reduce-motion coverage partial (UI-11 partial)
- **Problem:** only `HomeLoadingSkeleton` pulse now checks `ANIMATOR_DURATION_SCALE`; `Crossfade`
  (`HomeScreen.kt:100-108`) and `AnimatedVisibility` fades in `ShortsScreen.kt`,
  `ShortsPlayerGestures.kt` still run regardless of system preference.
- **Why unfixed:** broad animation audit across ~2500-line `ShortsScreen.kt` needs device visual
  verification to avoid broken transitions.
- **Next step:** centralize a `rememberReduceMotionEnabled()` helper and gate all fades/slides.

### REM-18 · Medium · Responsive overflow & cutout insets (UI-14)
- **Problem:** `DetailsScreen.kt:232,271-275` fixed 300dp hero + non-wrapping pill Row;
  `HomeScreen.kt:526-548,652-655`; `LibraryScreens.kt:612-927,801-806`; `OfflineScreens.kt:84-99`;
  `LauncherActivity.kt:903-914` / `EmbyComponents.kt:596,723-731,830` missing `displayCutout`;
  `activity_player.xml:390-466` third control row ≈334dp > 320dp portrait.
- **Investigation:** layout definitions confirmed; actual clipping is calculable but **unverified on
  a device** (0 connected devices).
- **Why unfixed:** responsive layout redesign requires device/foldable/cutout visual QA.
- **Next step:** `FlowRow`/scrollable rows, wide-screen hero variant, cutout insets, landscape player
  panel, then verify with screenshots at 320dp/landscape/foldable.

### REM-19 · Medium · DesignEngine token violations in feature screens (UI-12)
- **Problem:** ~40 inline `Color(0x...)` literals in `ShortsScreen.kt`, raw `Surface` +
  literal radii in `SettingsScreen.kt`/`OfflineScreens.kt`, hardcoded hex colors in
  `activity_player.xml` despite `@color/emby_*` resources, unused `primaryButtonColors()` in
  `AuthScreen.kt:634-639`.
- **Why unfixed:** large mechanical restyling without device screenshot comparison risks visual
  regressions; only contrast-critical values were corrected in Batch 2.
- **Next step:** introduce named cinema scrim tokens in `EmbyDesign`, migrate screens to
  `GlassSurface`/`MatteCard`/`@color/emby_*`, verify visually.

### REM-20 · Medium · Other UI/UX issues (UI-15, UI-18, UI-19, UI-20)
- **Batch 4 update:** the Shorts/Horizontal routes now hide the floating bottom navigation and
  its bottom content reserve, and their in-app back/close buttons were removed in favour of
  system back (see `07_FIX_IMPLEMENTATION_LOG.md` Batch 4). The `errorCloseBtn` was also removed
  from `activity_player.xml`; `errorRetryBtn` still lacks explicit button semantics
  (`activity_player.xml`). Remaining: Offline nested clickable row/misleading "Verified match"
  details chip (`OfflineScreens.kt:200-231`); Settings is a single 1100+ line scroll column with
  no section navigation.
- **Why unfixed:** remaining items are usability/product decisions requiring device visual and
  TalkBack QA.

### REM-25 · Verification · Batch 4 player/library/direct-playback manual QA
- **Problem:** No Android device/emulator was attached (`androidbuild.doctor`: 0 devices), so the
  following Batch 4 behaviour was built and statically/JVM verified but not exercised on device:
  all player entry points (PlayerActivity portrait/landscape, Shorts portrait/landscape,
  Horizontal route), bottom-nav hide/restore during navigation, orientation changes and
  fullscreen toggles, swipe-back in portrait and landscape versus Shorts edge gestures,
  content-first Library loading/chip switching/folder back-stack return, removal of the toolbar
  View toggle, direct playback from Library/Home/Search including episode/album queues and
  long-press Details, and absence of navigation-bar flicker during transitions.
- **Why unresolved:** interactive device QA was intentionally deferred to the user's manual APK
  test; the app was not launched automatically per project instructions.
- **Next step:** install
  `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` on a device, exercise the
  checklist above in portrait and landscape, and confirm no regressions in playback controls,
  Shorts gestures, or library sorting/filtering/paging. If any player back button remains in a
  sub-state (e.g. dialogs), keep dialog dismissal on system back and report it for a follow-up.

### REM-26 · Verification / desktop dependency · Remote QR camera & PIN persistence nuance
- **Verified vs real receiver:** actual `/api/pairing-info` + PascalCase QR payload parsing,
  actual QRCoder-generated desktop QR PNG decoding, UDP/handshake/auth/command/mouse/TLS
  TOFU/offline/unreachable paths against the real `EmbyRemoteServer` harness; logs inspected.
- **Android limitation:** no Android device/emulator attached (`androidbuild.doctor`: 0 devices),
  so Camera2 hardware preview, autofocus, permission flows, QR camera scanning and the native
  Compose pairing/tofu screens were not exercised on hardware.
- **Desktop dependency (not modified):** `EmbyRemoteServer.SendReadyAsync` issues no opaque
  token for PIN auth (contrary to the doc table wording "token issued after a successful
  emby/pin auth"); Android now persists the encrypted PIN + TLS metadata for PIN saved-session
  reconnect instead. Also `BuildPairingInfo()` prefers a non-loopback LAN address even when the
  receiver is bound loopback-only, so a QR from a loopback-only receiver points at an
  unreachable LAN IP until desktop "LAN access" (TLS) is enabled; Android surfaces a clear
  "Could not reach the PC… enable LAN access" error. PIN-disabled receivers still include
  `Pairing.Pin` in pairing-info while omitting `pin` from `authModes`; Android disables QR PIN
  connect and rejects manual PIN with a clear unsupported-PIN error based on `authModes`.

## Low / maintenance

- **REM-21 · Low:** `A-10` failed playback reports capped at 10 attempts in `pendingPlayback` query,
  but rows with `attempts >= 10` remain in SQLite indefinitely (dead-letter cleanup not yet added);
  `LauncherRepository.markPendingFailed` still allows attempts to exceed 10.
- **REM-22 · Low:** `A-14` subtitle bitmap byte budget, `A-15` dead code (`artwork_entries` table,
  unused `landscapeMaxDurationSeconds` preference and `ShortsFeedSorter.sortLandscape` ignoring
  duration), `API-22` duplicate `handleReady` event and 64-slot eventChannel drop under flood,
  `UI-17` tautology and hardcoded version fallback.
- **REM-23 · Low:** `API-16` `preflight` accepts any JSON with `Id`+`ServerName` and normalization
  allows arbitrary public/link-local hosts; mitigated by redirect/TOFU fixes but full LAN host
  restriction depends on REM-01/02 decisions.
- **REM-24 · Unverified:** no live Emby server, Windows receiver, or connected Android device was
  available. All runtime UI, playback, discovery, TOFU handshake, JobScheduler and TalkBack
  behaviors require manual device QA before release. `androidbuild.doctor` reported 0 devices.

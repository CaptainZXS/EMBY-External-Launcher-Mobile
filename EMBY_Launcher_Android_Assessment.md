# Android EMBY Launcher — Project Assessment and Implementation Plan

> **Status:** assessment and design only. No application source, resources, assets, or imported research documentation were changed. This report is a new project-root document.
>
> **Scope:** assess the existing Android project, evaluate the imported EMBY Theater APP REA research documentation, and define a target architecture, remote/PIN design, Emby API/playback plan, dependency considerations, phased roadmap, and recommended first implementation phase.

---

## Verification snapshot

| Check | Result |
| --- | --- |
| Repository | `/workspace/emby-launcher-mobile`, branch `main`, existing local commit `188a6ad` ("Import Android project from EMBY-External-Launcher") |
| Gradle build | `gradle --offline --no-daemon clean assembleDebug` — **BUILD SUCCESSFUL** (~1m16s), 35 tasks, debug APK produced at `app/build/outputs/apk/debug/app-debug.apk` (about 5.0 MB) |
| Android lint | `gradle --offline --no-daemon lintDebug` — **BUILD SUCCESSFUL**; report shows **63 warnings, 0 errors** (21 `HardcodedText`, 10 `IconLauncherShape`, 6 `SetTextI18n`, 5 `IconDuplicates`, 5 `SmallSp`, plus `ApplySharedPref`, `DiscouragedApi`, `MonochromeLauncherIcon`, `RedundantLabel`, `UnusedResources`, `ContentDescription`, `DataExtractionRules`, `GradleDependency`, `ObsoleteSdkInt`, `OldTargetApi`, `Overdraw`) |
| Compiler warnings | Two Kotlin deprecation warnings: `MainActivity.kt:707` `window.statusBarColor` and `:708` `window.navigationBarColor` |
| Gradle warnings | Environment/config warnings: experimental `android.aapt2FromMavenOverride` setting; deprecated Gradle features incompatible with Gradle 9.0; AAPT2 linker-config stderr warning (environment, not project code) |
| Automated tests | No `app/src/test` or `app/src/androidTest` directories exist in this workspace. README references Node tests and native integration tests from the upstream repository that are **not present** here. |
| Existing project files | 4 Kotlin files (3,345 lines), 6 WebView assets (11,017 lines), 46 resource XML/files; all preserved unchanged. |

---

## 1. Current Project Architecture Assessment

### 1.1 Build and platform baseline

| Item | Current state |
| --- | --- |
| Project shape | Single Gradle module `:app`; root project name `MediaRemote`; no Gradle wrapper checked in |
| Application ID / namespace | `com.mediaremote.app` |
| Version | `versionCode 1`, `versionName 1.0.0`; user-facing label `Media Remote` (`app/src/main/res/values/strings.xml`) |
| Toolchain | AGP `8.11.0`, Kotlin `1.9.22`, Gradle `8.14.3` available on the host, Java 17 |
| Android SDK | `compileSdk 36`, `minSdk 24`, `targetSdk 34` |
| UI technology | Native single `MainActivity` hosting a WebView SPA (HTML/CSS/vanilla JS); native `PlayerActivity` with XML UI; no AppCompat, Fragment, Compose, Navigation, Lifecycle/ViewModel |
| Networking/storage libraries | Raw `HttpURLConnection`, `org.json`, `SharedPreferences`, Android Keystore AES-GCM, UDP `DatagramSocket`; Media3/ExoPlayer `1.7.1` (`media3-exoplayer`, `media3-exoplayer-hls`, `media3-ui`); `kotlin-stdlib:1.9.22` |
| AndroidX | `android.useAndroidX=true` is set, but no AndroidX UI/lifecycle/navigation/data libraries are declared |
| Permissions | `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`; `usesCleartextTraffic="true"`; `allowBackup="false"` |
| Activities | `MainActivity` exported launcher, `singleTask`; `PlayerActivity` not exported; both handle orientation/screen-size/uiMode config changes |
| Release build | Optional signer via `keystore.properties` or `EMBY_RELEASE_*` environment variables; `isMinifyEnabled = false` for release |
| Tests/CI | None present in the imported Android tree; no wrapper, no test dependencies, no CI configuration |

### 1.2 Runtime structure

```text
MainActivity (singleTask, native entry point, ~1,121 lines)
 ├── WebView loading local assets from virtual origin http://appassets.local
 │    ├── index.html
 │    ├── app.js (~4,195 lines)          remote control, connection wizard, library UI glue
 │    ├── library.js (~1,512 lines)      Emby session manager, library controller, helpers
 │    ├── library-refresh.js (~537 lines)  library scan state machine + polling
 │    ├── live-background.js (~809 lines) 2 fps desktop live-preview polling
 │    └── styles.css (~3,360 lines)
 ├── JavaScript bridge "AndroidRemote" (MainActivity.BackBridge)
 │    ├── UDP Emby discovery (port 7359, probe "who is EmbyServer?")
 │    ├── UDP Windows-receiver discovery (port 8765, probe "who is EmbyLauncherRemote?")
 │    ├── Emby public probe / direct authentication / generic authenticated request proxy
 │    ├── Emby session load/save/clear (Keystore-backed)
 │    ├── Artwork proxy + 24 MB in-memory LRU cache
 │    └── openPlayer() launch of PlayerActivity; external URL helper
 ├── EmbyAuthClient (~403 lines)         URL probe, direct sign-in, error classification, device ID
 ├── EmbySessionStore (~114 lines)       encrypted single Emby session blob
 └── UDP discovery and HTTP helpers
PlayerActivity (not exported, ~1,707 lines)
 ├── Direct HttpURLConnection calls to Emby (item details, PlaybackInfo, session reporting)
 ├── Media3/ExoPlayer 1.7.1 playback pipeline (direct/HLS/transcode URL resolution)
 └── Full-screen player UI (seek, volume, tracks, subtitles, speed, chapters, aspect, orientation)
```

### 1.3 State, configuration, and authentication paths

- **WebView configuration:** `localStorage` key `mediaRemote.connection.v2` (with a legacy `v1` fallback) stores one combined configuration object: receiver `host`, `port`, `pin`, `token`, `username`, `authMode`, Emby `embyServerUrl`, `embyServerName`, `embyServerId`, external-player settings, and related non-secret UI state. Appearance preferences use separate keys (`mediaRemote.background.enabled`, `mediaRemote.glass.opacity`).
- **Emby access token:** stored only in native `EmbySessionStore`, encrypted with an Android Keystore AES-GCM key (prefs `media_remote_secure`, key blob `emby_session_v1`, alias `media_remote_emby_session_key`). JavaScript receives only non-secret session metadata through `getEmbySessionInfo()` / `getEmbySessionSnapshot`.
- **Receiver token and PIN:** stored in plaintext `localStorage` as part of `mediaRemote.connection.v2`, not in the Keystore store.
- **Remote authentication modes currently in `app.js`:**
  - `emby` (default): sends the Emby username, password, and selected `serverUrl` over `ws://host:port/ws` to the Windows receiver. The receiver authenticates against Emby and returns an Emby login payload/token; the phone then stores that token natively. This is the primary remote-connection flow of the current UI.
  - `pin`: sends `{type:"auth", pin, client, version, deviceName}`. The protocol already exists in `app.js`, and `ready` can return `token`/`authMode`, but there is no user-visible PIN pairing flow in the current wizard. `parseConnectionInput`, `#pinInput` styles, and related helpers are effectively dormant leftovers.
  - `token`: reconnects with the receiver-issued token. On successful `ready` with `token`, `app.js` automatically switches to this mode.
- **Remote coupling points (important):**
  - First-run and connection UI is an Emby account wizard; there is no standalone remote setup route. A user with only a Windows launcher and PIN has no supported path through the wizard.
  - The remote receiver is auto-discovered in the background and linked as a side effect of Emby sign-in; when direct native Emby authentication succeeds, the app may still call `connect({forceEmby:true, password})` against the receiver.
  - Receiver-generated `AUTH_EXPIRED` and some authentication failures call `state.emby.signOut()`, clear configuration, and reopen the Emby login wizard (`app.js` around lines 1067–1145).
  - On `ready`, a receiver `user.name` different from the stored Emby user name can call `state.emby.signOut()` (`app.js` `handleEmbyReadyPayload`, lines 2358–2381).
  - `mediaRemote.connection.v2` mixes receiver credentials/addresses and Emby metadata in one object; the receiver auto-selection logic (`resolveReceiverForDirectAuth`, `pickReceiverForServer`) ties desktop receiver choice to the Emby server.
  - There is no multi-server abstraction: one Emby server/user session and one desktop receiver at most.
- **Remote transport:** WebSocket at `ws://host:port/ws` (default port `8765`) is opened and handled entirely in `app.js`. Native code provides UDP discovery and health/opening helpers; live preview and protocol message handling remain in JS.
- **Current playback boundary:** `PlayerActivity` is launched only for playable video items (`isNativePlayableVideo` in `app.js`). Audio items and some playback actions are still sent to the Windows receiver via the remote `playItem` request, so the current app does not yet provide standalone audio playback.

### 1.4 Architectural assessment

The imported app is a compact, intentionally small WebView-first implementation of a **remote control plus an embedded library browser and native video player**. It is working and buildable, but its current shape is not yet a standalone launcher foundation:

1. **Monolithic presentation/application layer.** Most remote control, connection, library, settings, and state logic lives in a single 4,195-line `app.js` plus sibling global scripts; the native entry point is a 1,121-line Activity that combines WebView hosting, bridge security surface, discovery, HTTP proxying, image caching, and session management.
2. **No separated domain/data layers.** Emby HTTP paths are repeated in `EmbyAuthClient`, `MainActivity`, `PlayerActivity`, and JavaScript. There is no typed API client, repository layer, DTO model module, dependency injection, or single state owner.
3. **Remote and Emby account are coupled.** The remote feature currently depends on Emby sign-in and can sign out the phone's Emby session. This directly conflicts with the requirement that remote control be optional and work without any Emby account.
4. **The UI shell is not the target launcher shell.** There is no dashboard/home, search, detail pages, multi-server management, audio playback, background playback, or settings structure beyond a small WebView sheet. The current wizard/home composition would not scale cleanly to the full launcher vision.
5. **Buildable but under-instrumented.** The project has no Gradle wrapper, tests, lint baseline, CI, or modular boundaries. Build health is good today; regression protection is missing for a project that will grow substantially.

### 1.5 Preserve / avoid traps

- Do not discard the working remote control protocol, touchpad gestures, live background, external-player sheet, or native Media3 player pipeline while establishing the new architecture.
- Keep `applicationId` and release signing continuity for existing installs unless an explicit migration/distribution decision is made; changing the package name would silently orphan saved sessions and settings.
- Do not introduce an Emby-account prerequisite into any remote-control route.
- Do not copy Emby reference source, proprietary artwork/branding, or the research clones referenced by the REA docs. The imported documentation is reference-only.

---

## 2. Existing Functionality Inventory

### 2.1 Working functionality present today

| Area | Implemented behavior | Location |
| --- | --- | --- |
| Windows launcher discovery | UDP broadcast on port `8765` with exact probe `"who is EmbyLauncherRemote?"`; native bridge exposes discovered receiver candidates; JS picks a candidate based on health and server matching | `MainActivity.kt`, `app.js`, `library.js` |
| Emby server discovery | UDP broadcast on port `7359` with exact probe `"who is EmbyServer?"`; lists discovered servers in wizard step 1 | `MainActivity.kt`, `app.js` |
| Emby manual address | Wizard accepts `http://host:port` and host:port; validates before login; supports skipping server discovery | `app.js`, `EmbyAuthClient.kt` |
| Emby public probe | `GET /System/Info/Public`; classifies reachability, non-Emby server, TLS, timeout, server error, cleartext blocked, invalid URL | `EmbyAuthClient.kt` |
| Emby direct login | Native `POST /Users/AuthenticateByName` with `{"Username","Pw"}`, `X-Emby-Authorization` and client/device headers; validates token with `GET /Users/{userId}`; persistent device ID | `EmbyAuthClient.kt` |
| Emby encrypted session | Single access token encrypted with Android Keystore AES-GCM; save/load/clear; non-secret snapshot to JS; restore/validate on launch; offline retry; expiry handling | `EmbySessionStore.kt`, `MainActivity.kt`, `library.js` |
| Receiver login path | Username/password or receiver token over WebSocket; PIN auth support in JS; token auto-upgrade; reconnect with exponential backoff (max attempts/cap in JS); auth error display | `app.js` |
| Remote control UI | Status pill, target bar refresh, navigation commands (`nav.back`, `nav.home`, etc.), playback/volume/chapter controls using whitelisted receiver commands, receiver command hints/bindings updates, toast feedback | `index.html`, `app.js` |
| Touchpad/mouse overlay | Full-screen touchpad: tap left click, double tap double-click, hold/drag `leftDown`/`leftUp`, two-finger wheel, right-click button; batched `mouse` messages via rAF; disconnect handling | `app.js` |
| Live desktop preview | Polls `GET /api/live/frame` at 2 fps while connected/authenticated/foregrounded/live video active; `Authorization: Bearer <receiver token>` or `X-Pairing-Pin` header; backoff, frame timestamps/id metadata, pause/seek/stop handling, clears stale frames | `live-background.js`, README |
| Live preview appearance | Live background enable/disable and glass opacity (25–95%) persisted in localStorage; dark scrim / shadow handling | `styles.css`, `app.js`, README |
| External player settings | Receiver-side PotPlayer/external player configuration sheet with status; disabled when unsupported | `app.js`, `index.html` |
| Library browser | Views → items browse hierarchy; movies, TV shows → seasons → episodes, music artists → albums → tracks; breadcrumbs; 60-item pagination; name sort and shuffle; size options; lazy-ish artwork via native proxy | `library.js`, `app.js`, README |
| Artwork proxy | Native `shouldInterceptRequest` `/emby-image...` route; validates item/image parameters, adds `X-Emby-Token` natively, follows same-host redirects, in-flight dedupe, transient retry, 24 MB LRU memory cache; avoids token in DOM image URLs | `MainActivity.kt`, `app.js` |
| Library refresh | Settings → Refresh Emby Library; `POST /Library/Refresh`; checks `GET /ScheduledTasks` to attach to `RefreshLibrary`/scan task instead of duplicate; polls progress; clears image cache; reloads library; maps 401/403/network/task errors | `library-refresh.js`, `MainActivity.kt`, README |
| Native video player | Media3/ExoPlayer 1.7.1 full-screen player for video items; direct playback / direct stream / HLS transcode resolution via `POST /Items/{id}/PlaybackInfo`; `X-Emby-Token` HTTP data source header; resume from `UserData.PlaybackPositionTicks`; start/progress/stop reporting to `/Sessions/Playing*`; reconnect/retry overlay from last position | `PlayerActivity.kt`, README |
| Player controls | Play/pause, timeline, ±10s seek, volume/mute, audio track dialog, subtitles (side-loaded text formats) and subtitle offset, speed 0.5–2x, previous/next episode, chapters, fullscreen/immersive, aspect modes, rotation button, auto-hide controls | `PlayerActivity.kt`, `activity_player.xml`, README |
| Settings sheet | Connection/Emby account entry, appearance/background controls, library refresh; status/discovery text | `index.html`, `app.js` |

### 2.2 Existing limitations and unfinished paths

- **No standalone remote onboarding:** receiver auto-discovery exists, and PIN auth exists in the transport code, but there is no visible "Scan for PCs" result list, no manual host/port/PIN form, and no way to pair a receiver without entering the Emby wizard.
- **No remote-only persistence:** PIN and receiver token are stored in plaintext localStorage; no multi-receiver list, no forget/rename, no token-only recovery path, no separate error state for invalid PIN vs. invalid Emby login.
- **Emby account paths are coupled to remote:** receiver login can send raw Emby credentials to the PC; receiver `AUTH_EXPIRED` or user mismatch can clear the phone's Emby session and reopen the Emby wizard.
- **Single server/user only:** no server profile list, no server switch, no user switching UI, no per-server cache invalidation.
- **Library browsing is basic:** no search, no dedicated item details page, no favorite/watched/played toggles, no similar/collections/special features, no playlists/Live TV, limited sort/filtering, and no dedicated handling for missing/failed artwork beyond placeholder behavior.
- **Video player restrictions:** native audio playback is absent (audio items are delegated to the PC receiver), no background playback/MediaSession/notification service, no queue management beyond episode previous/next, limited audio/subtitle preference persistence, bitmap subtitle formats skipped, no MediaSession/audio focus robust lifecycle. PlaybackInfo failure silently falls back to item media sources without a visible error, and the blank `PlaySessionId` can suppress progress reporting.
- **Security rough edges:** global cleartext traffic; receiver PIN/token in localStorage; Emby token appended to media/subtitle URLs in `PlayerActivity` (`ensureApiKey`), which can leak into logs/caches despite native header use; generic JS bridge callable from the WebView; no certificate pinning/trust flow for self-signed LAN Emby servers.
- **No launcher home or server management:** no continue-watching/next-up/latest rows, no server administration (library refresh is the only admin-like action), no app-wide settings for playback/appearance beyond background controls, no sync/events/WebSocket with Emby server.
- **QA gaps:** no tests, wrapper, baseline, or test fixtures in this workspace.

---

## 3. Documentation Import Status and Relevant Research References

### 3.1 What was imported

- Imported read-only research folder: **`/workspace/emby-launcher-mobile/EMBY Theater APP REA Invastigation Docs/`**
  - The folder name preserves the upstream spelling **`Invastigation`** (not "Investigation"); this is the actual folder name in the source repository and was kept unchanged.
  - Source: `https://github.com/CaptainZXS/EMBY-External-Launcher`, branch `main`, upstream commit `4d518aa2e946a7dbc7da70180e1bc290cfdc346f` (same upstream commit used for the Android import).
  - 92 files, 862,262 bytes; original directory structure and original `.gitignore` preserved; currently present as an untracked workspace import.
  - `README.md` was read first; its documentation index was followed.
  - No Emby reference source repositories/clones, GPL/proprietary source, `live-evidence/` downloads, or Windows application source were copied. The docs folder includes research descriptions and one genuine runtime screenshot under `UI-Reference/Screenshots/`; it is retained only as read-only research evidence and must not be shipped in the Android app or treated as a product asset/logo.
  - Docs reference research paths such as `EMBY Theater GIT Clonned/` and `live-evidence/local-emby-web-4.10.3.0/` that were **not** part of the docs folder and are not present in this workspace. Treat those as unavailable evidence references, not as import gaps to fill by copying third-party code.

### 3.2 Most relevant documents reviewed for this assessment

| Topic | Documents reviewed / most relevant |
| --- | --- |
| Overview, architecture, navigation, feature inventory | `README.md`, `00-Research-Overview.md`, `01-Application-Architecture.md`, `02-Technology-Stack.md`, `03-Application-Navigation.md`, `09-Feature-Inventory.md`, `10-Current-App-Migration-Strategy.md` |
| Emby API and data model | `05-API-and-Data-Architecture.md`, `Backend/API-Endpoint-Inventory.md`, `Backend/Data-Models.md`, `Backend/Library-Data-Flow.md`, `Backend/Metadata-and-Artwork.md`, `Backend/Caching-and-Storage.md` |
| Authentication and connection behavior | `06-Authentication-and-Connections.md`, `Backend/Authentication-Flow.md`, `Pages/Connections/README.md`, `Pages/Connections/Server-Discovery.md`, `Pages/Connections/Server-Connection.md`, `Pages/Connections/Connection-Persistence.md`, `Pages/Connections/User-Authentication.md`, `Pages/Connections/API-Key-Authentication.md` |
| Playback and reporting | `07-Media-Playback-Architecture.md`, `Backend/Playback-Data-Flow.md`, `Backend/WebSocket-and-Events.md`, `Pages/Playback/README.md`, `Pages/Playback/Playback-Session.md`, `Pages/Playback/Emby-Progress-Synchronization.md`, `Pages/Playback/Video-Player.md`, `Pages/Playback/Audio-Player.md`, `Pages/Playback/Subtitles-and-Audio-Tracks.md` |
| Pages and UX behavior | `UI-Reference/Page-Inventory.md`, `Pages/Startup/README.md`, `Pages/Home/README.md`, `Pages/Home/Data-and-API.md`, `Pages/Libraries/README.md`, `Pages/Libraries/Data-and-API.md`, `Pages/Media-Details/README.md`, `Pages/Search/README.md`, `Pages/Settings/README.md` |
| Migration guidance and verification patterns | `Migration/Feature-Comparison.md`, `Migration/Existing-App-Audit.md`, `Migration/Dependency-Mapping.md`, `Migration/Implementation-Roadmap.md`, `Migration/Acceptance-Tests.md` |

### 3.3 How to use the research docs correctly

1. **They are reference research, not Android implementation instructions.** Most findings describe Emby's hosted web client, Emby Theater Electron shell, the official C# API client (`4.10.2.0`), or the Windows WPF launcher. Use them for verified API contracts, state/error behavior, UX parity ideas, and test cases — not for directly copying code, styles, or assets.
2. **Protocol distinction is essential:**
   - **Windows Launcher remote protocol** (the current Android app): UDP probe on 8765, HTTP health `/api/health`, WebSocket `/ws`, mouse/command/request messages, `/api/live/frame` preview. This protocol is **not** documented in the REA folder; the existing Android JS/native code is currently the only local source of truth. Capture and verify the receiver contract before changing it.
   - **Emby Server client websocket** (reference web app): `ws(s)://<server>/embywebsocket?api_key=...&deviceId=...` for Emby session/commands. Do not conflate it with the desktop remote WebSocket. It is an optional later feature for Emby server events/remote control.
3. **Observed versions vary:** REA evidence spans server/client versions around `4.10.3.0`, `4.10.2.0`, and web `26.0.58`; the current project README claims live testing against Emby `4.11.0.3`. Plan capability/version checks and verify endpoints against the actual target servers rather than relying on one version.
4. **Useful parity clues from the docs:** the REA materials describe the Windows launcher's external-player/server-management direction and explicitly warn not to copy Electron/web/GPL/proprietary assets. For Android, they are strongest on Emby auth/error states, server endpoints, home/libraries/details/search data flow, playback reports, and acceptance-test matrices.

---

## 4. Reusable Components and Identified Technical Problems

### 4.1 Reusable assets

| Existing component | Reuse plan | Notes / required cleanup |
| --- | --- | --- |
| Emby direct auth engine (`EmbyAuthClient.kt`) | Extract logic into a native Emby auth/network layer; retain server probe, URL validation, error code mapping, device ID, and request timeouts | Remove dependence on WebView bridge callbacks; emit coroutine/suspend results; add per-call cancellation; keep token storage separate |
| Encrypted session store (`EmbySessionStore.kt`) | Generalize into a multi-entry Android Keystore secret store; migrate existing `emby_session_v1` blob | Reuse AES-GCM/AES-256 key approach; add per-profile/receiver entries and AAD binding; do not silently wipe all data on one corrupt entry |
| Native Emby request proxy (`MainActivity.kt` `performEmbyRequest`) | Replace with typed native API client/repository; keep validated-path/method policy as guidance | Move endpoint construction out of JS; fix `ensureApiKey` URL token exposure; add result types |
| UDP Emby discovery (`7359`) and receiver discovery (`8765`) | Extract into a shared discovery component with injectable network/clock; preserve exact probe strings | Cancel on lifecycle/foreground changes, dedupe results, bind to active network where possible, always offer manual fallback |
| Artwork URL/proxy and 24 MB LRU cache | Preserve as fallback or replace with an authenticated image loader (Coil/OkHttp) sharing memory/disk caching | Keep tokens in headers, never DOM/query URLs; add lazy loading and cache eviction tests; consider disk cache TTL |
| Media3 video pipeline (`PlayerActivity.kt`) | Extract `PlaybackSourceResolver`, `PlaybackSessionReporter`, and `PlaybackEngine`; keep UI/engine behavior through migration | Reuse existing controls, resume position, reporting, and HLS/direct resolution; fix DeviceProfile over-advertising, error visibility, URL token, and lifecycle; add MediaSession for audio/background |
| WebView remote UI (`index.html`, `app.js`, `styles.css`) | Keep as the isolated remote-control screen while decoupling it from Emby and adding a remote-only entry/pairing UI | Remote assets must not depend on Emby session state; preserve commands, touchpad, live background, external-player settings. Native Compose rewrite is optional later |
| `library.js` session manager + library controller | Use as behavior reference/transitional logic for native repositories/viewmodels | Replace global JS state with Kotlin state; retain session state meanings (`signed-out`, `checking`, `active`, `expired`, `offline`, `invalid`) and query/pagination rules |
| `library-refresh.js` | Reuse workflow into a native library administration repository/UI | Keep task discovery (`RefreshLibrary`/scan name), polling/progress semantics, 401/403/error mapping, cache clear + reload. No duplicate scan |
| `live-background.js` | Use as reference for remote live-preview polling if remote UI moves native; otherwise keep inside isolated remote feature | Preserve lifecycle/foreground gating, auth header, backoff, frame validation, and video-only visibility rules |
| UI styling/assets/icons/player layout | Potentially reuse visual patterns or port into a design system; keep existing assets unchanged for now | Audit brand/naming and lint warnings later; do not copy Emby proprietary branding/assets |

### 4.2 Technical problems and risks

Severity reflects the impact on the launcher vision and security; fixes are proposed in later sections and are **not implemented in this assessment**.

| # | Severity | Problem | Evidence / impact |
| --- | --- | --- | --- |
| 1 | High | **Remote control depends on Emby account login and shares its credentials/session** | Default `authMode:'emby'` sends Emby username/password/serverUrl to Windows receiver; `AUTH_EXPIRED` signs out Emby and reopens login wizard; `ready` user mismatch signs out Emby. Violates explicit requirement that remote work without an Emby account |
| 2 | High | **No remote-only UI path** | Wizard has only Emby discovery/manual/login; PIN parser and styles are unused; receiver discovery is background-only. New user with just a desktop launcher has no supported setup flow |
| 3 | High | **Insecure secret storage for remote credentials** | Receiver PIN and token are stored plaintext in WebView localStorage while only Emby tokens use Keystore; combined config mixes secrets and non-secrets |
| 4 | High | **Emby token exposure through media/subtitle URLs** | `PlayerActivity.ensureApiKey()` appends `api_key=<token>` to stream/subtitle URLs; tokens can leak through logs, player error reports, caches, or crash dumps. Image proxy is safer (native header) |
| 5 | High | **Monolithic, untestable application logic** | One 4,195-line JS global application, 1,121-line Activity, and 1,707-line player Activity with no modules, DI, ViewModels, or tests; high regression risk as features are added |
| 6 | High | **No test harness or reproducible build wrapper** | No `test`/`androidTest` sources, no Gradle wrapper, no CI; README references missing upstream Node/native tests; regression safety is inadequate |
| 7 | Medium | **Duplicated and inconsistent Emby API/state logic** | Endpoints and session validation exist in Kotlin auth, Activity proxies, PlayerActivity, and multiple JS files; no typed DTOs/query builder; errors and cancellation behavior vary |
| 8 | Medium | **Playback robustness and capability gaps** | Generic DeviceProfile advertises many codecs/120 Mbps regardless of device; PlaybackInfo errors fall back silently and can leave `playSessionId` blank; progress may be skipped; no background/audio playback, MediaSession, or audio focus service; bitmap/PGS external subtitles unsupported; no queue/profile quality controls |
| 9 | Medium | **Single-server/single-user architecture** | Only one stored session and one receiver config; no server profiles, active server state, per-server cache invalidation, or user switching |
| 10 | Medium | **Incomplete launcher surface** | No dashboard/home, dedicated search/details, audio library playback, settings hierarchy, server management, or multi-server library refresh beyond current script |
| 11 | Medium | **Security and network policy gaps** | Global cleartext allowed; HTTP/WS LAN traffic unprotected (PIN/token/Emby auth usable over plaintext); no wss or certificate handling for self-signed Emby LAN servers; WebView JS bridge broad; default PIN `1234` trivial |
| 12 | Medium | **Error/lifecycle coupling and UX edge cases** | Remote auth errors use Emby wizard; background/foreground lifecycle handled ad hoc; Activity `configChanges` broad; deprecated system bar APIs; no unified offline/expired/reconnecting state model |
| 13 | Medium | **Server compatibility uncertainty** | Endpoint availability differs by Emby version; `/Users/{id}/HomeSections` is not in the generated client snapshot; server base paths (`/emby`), `http/https`, self-signed TLS, and older servers need explicit handling |
| 14 | Low/Medium | **Build/release hygiene** | 63 lint warnings (hardcoded strings, adaptive icon shape/duplicate resources, `apply` vs `commit`, obsolete SDK check, overdraw, old targetSdk warning), no wrapper, release minification disabled, signing only via environment/keystore file; `applicationId` and label (`Media Remote`) will need a deliberate product identity decision |
| 15 | Low | **Network discovery fragility** | UDP broadcast can fail across subnets/AP isolation, VPNs, or restrictive Wi-Fi; no explicit error/retry or guaranteed manual fallback UI; no network binding strategy |
| 16 | Medium | **Research evidence/documentation gap** | Desktop receiver protocol is undocumented in the workspace; REA research evidence references external clones not imported; implementation must document receiver contract and avoid guessing |

---

## 5. Proposed Android EMBY Launcher Architecture

### 5.1 Guiding principles

1. **Server-backed launcher, not an iframe/web wrapper:** Emby remains the authority for libraries, metadata, user data, and playback progress; Android owns UI state, profiles, and secure credential storage.
2. **Remote control is a bounded, independent feature:** it must compile and function without an Emby session, server profile, or Emby network access. Emby auth must never be a prerequisite or side effect.
3. **Staged modernization without unnecessary rewrites:** retain working remote protocol/UI, current auth endpoints, Keystore approach, and Media3 core while moving logic behind clear boundaries. Do not perform a big-bang rewrite of all functionality.
4. **Unidirectional data flow:** Compose/View → ViewModel (`StateFlow`) → repository/use case → typed network/storage data source. No networking or token handling in UI.
5. **Explicit contracts and testability:** domain models, error types, protocol serializers, and repositories have fake/in-memory implementations; every endpoint/protocol parser has unit tests.
6. **Defense in depth:** secrets in Android Keystore; no tokens in URLs/logs/WebView storage; separate Emby and remote credentials; safe error messages.

### 5.2 Proposed target module/layer structure

Target dependency direction (Gradle modules recommended once boundaries are proven; early phases may realize these as packages inside `:app` to avoid a disruptive multi-module migration):

```text
:app                              App shell: single Activity, Navigation host, AppContainer (manual DI)
  ├── :feature:connections        Emby server discovery/manual URL, sign-in, server/user profiles
  ├── :feature:dashboard          Launcher home/dashboard (Continue Watching, Next Up, Latest, Libraries)
  ├── :feature:libraries          Movies/TV/Music/folders, filtering, sorting, search, paging
  ├── :feature:details            Item details, seasons/episodes, album tracks, people/artwork, actions
  ├── :feature:player             Video/audio playback UI, queue, track/subtitle controls, MediaSession host
  ├── :feature:remote             Windows desktop remote control UI (WebView adapter initially, optional native later)
  ├── :feature:settings           App preferences, account/session management, server management, remote devices
  └── :feature:serveradmin        Optional later: library refresh progress, scheduled tasks, related admin tools
  ├── :core:designsystem          Material 3 theme, tokens, reusable UI components
  ├── :core:model                 Pure Kotlin domain models (no Android dependencies)
  ├── :core:common                Result/AppError types, dispatchers abstraction, redaction logger, formatters
  ├── :core:storage               Room database, DataStore prefs, Keystore-backed SecretStore
  ├── :core:emby                  Emby typed API, auth/session, repositories (depends on storage/network; no remote deps)
  ├── :core:remote                Remote protocol models, discovery, WebSocket client, pairing repository
  └── :core:network               Shared OkHttp client handling, timeouts, TLS/cleartext policy, error mapping
```

**Hard dependency rules**

- `:core:emby` and `:core:remote` have no compile-time dependency on each other. `:feature:remote` must not reference `EmbySession`, `EmbyRepository`, or active Emby profile.
- No feature reads local storage or constructs URLs directly; features depend on core repository interfaces.
- `:app` coordinates navigation and feature composition only; it does not contain business logic.
- `:core:model` is platform-independent so it can be unit-tested without Robolectric.
- The remote feature may reuse generic network/security/design-system modules, but **never Emby credentials or session state**.
- Avoid introducing a DI framework until module count justifies it. A manual `AppContainer`/factory approach is lower-risk for the pinned Kotlin version; Hilt can be added later if approved.

**Migration feasibility note:** converting immediately to ~15 Gradle modules adds build complexity and signing/configuration overhead. The recommended first step is to create these package boundaries inside `:app` (or split only `:core:remote`/`:core:emby` first), prove dependency rules in tests, then promote Gradle modules incrementally.

### 5.3 UI stack recommendation

- **Target:** native Kotlin + Jetpack Compose (Material 3) for new launcher screens (connections, dashboard, libraries, details, search, settings, player controls).
- **Reuse now:** keep the existing WebView remote experience inside an isolated `:feature:remote` host for the first implementation phase, and keep the existing `PlayerActivity`/Media3 implementation behind a domain interface until playback extraction is ready. This preserves working behavior while eliminating Emby coupling.
- **Later decision:** migrate the remote UI to native Compose only after the remote protocol engine and test suite are stable. A native remote UI is desirable for a unified launcher but is not necessary to satisfy remote independence and carries gesture/behavior regression risk if done too early.
- **Alternative:** if the team wants to minimize new UI dependencies, Android Views + Material Components can implement the same architecture; Compose is recommended for long-term feature velocity and state handling, subject to the Kotlin/compiler compatibility constraints in section 9.
- **WebView policy if retained:** separate WebView instance/assets for remote only; no Emby bridge on that WebView; strict asset origin/CSP; no tokens in DOM/localStorage; use a native bridge or native transport for all network calls. Compose screens must not use WebView for Emby content.

### 5.4 State and data architecture

**State owners**

- `ServerProfileRepository` — multi-server list, active server/user, connection metadata; backed by Room + SecretStore.
- `EmbySessionRepository` / `SessionCoordinator` — `StateFlow<EmbySessionState>`:
  `NoServer`, `SignedOut`, `Authenticating`, `Active(profile,user)`, `Expired`, `Offline`, `Error(AppError)`.
  On app foreground/restore, validate session with a lightweight authenticated `GET /Users/{userId}`; keep cached profile metadata; do not drop server profile on transient offline/expired states.
- `HomeRepository` — dashboard rows with TTL, in-flight dedupe, cancellation, per-server/user invalidation.
- `LibraryRepository` — views, item query builder, paged results, search, metadata/details, user actions.
- `ArtworkRepository` — authenticated image URLs/bytes, Coil fetcher, memory/disk LRU cache; no token in URL.
- `PlaybackRepository` — PlaybackInfo, source resolution, session reporting; `PlaybackService`/Media3 owns actual player state.
- `RemoteRepository` — independent `StateFlow<RemoteState>`: `NoReceiver`, `Scanning`, `Discovered`, `Pairing`, `Connecting`, `Connected(receiver, capabilities)`, `AuthFailed`, `Reconnecting`, `Offline`; has no Emby state inputs.
- `SettingsRepository` — DataStore-backed preferences; no secrets.

**Persistence design**

| Store | Contents | Rules |
| --- | --- | --- |
| Android Keystore + encrypted private storage (`SecretStore`) | Per-profile Emby access tokens; paired remote receiver tokens (and PIN only if receiver cannot issue reusable token); API keys if later supported | AES-GCM; per-entry encryption key/AAD; never log or put in Room/DataStore; migrate existing `EmbySessionStore` blob and receiver credentials from legacy config |
| Room | Server profile metadata (id, name, normalized URL, serverId/version, active flag, last user), user metadata, paired receiver metadata (id/name/address/version/lastUsed), optional read-through cache for libraries/home, local recent history/queue if product wants | No secrets; schema migration tests; cache invalidation on server/user switch |
| DataStore Preferences | Theme, player preferences, startup route, default server, remote live-background/glass settings, feature flags | Simple non-secret app settings; migrate legacy appearance keys |
| In-memory state | Active player/session, short-lived request dedupe/in-flight maps, discovery scan results | Cleared/reconciled on process death; do not treat as durable source of truth |

**Migration from current app storage**

- Preserve package/application ID and existing app data path. On first launch after the new code:
  - Read the existing native encrypted Emby session (`emby_session_v1`) and create the first Emby profile/session.
  - One-time import of legacy `localStorage` (`mediaRemote.connection.v2` and appearance keys) via a temporary migration bridge/WebView pass or equivalent safe extraction; split Emby fields from receiver fields, store remote token/PIN in the new secret store, and persist non-secrets in Room/DataStore.
  - Never keep a dual-write mechanism permanently; migrate once, mark complete, and clear legacy secrets after successful storage.
- If the product later changes application ID, provide an explicit export/import or accept a clean install; do not silently change IDs in an update.

### 5.5 Launcher navigation and feature flow

- Single Activity with Compose Navigation (or equivalent) and top-level destinations: **Home**, **Libraries**, **Search**, **Remote**, **Settings** (Remote optional but always reachable).
- **First-run/home behavior:** do not force the Emby wizard before showing the app. If no Emby profile exists, show a launcher welcome/home with:
  - "Connect to Emby Server" (discovery/manual/login flow),
  - "Remote Control" (discover/manual PC + PIN pairing — works with no Emby account),
  - Settings.
  Once an Emby profile/session is active, Home shows the dashboard; Remote remains a separate destination.
- **Remote** entry must also be reachable from Home/settings even when Emby is expired/offline.
- **Player:** shared playback service/engine launched from library/detail/home actions; video can use a full-screen player route; audio supports background/MediaSession and mini-player if implemented.
- **Settings:** client app preferences; Emby account/server profiles (switch, sign out, remove server, library refresh); PC remote devices (paired receiver list, reconnect, unpair); appearance/remote live background; about/version. Keep server administration (admin APIs) optional and clearly separated from client settings, following the REA settings grouping concept.
- **Deep links/intents:** optionally support Android TV/launcher intents later; design player with `MediaSession` so external media controls/notifications work. Do not add unsupported TV claims in early phases.

### 5.6 Concurrency, lifecycle, and error handling

- Use Kotlin coroutines with injected dispatchers; all network/disk/Keystore work off the main thread.
- ViewModels expose immutable `StateFlow<UiState>`; screens collect with lifecycle awareness.
- Cancel in-flight home/library/search/scan/auth requests on navigation, user/server switch, and ViewModel clear.
- Define a single `AppError` hierarchy mapped from HTTP status, network exceptions, TLS/cleartext issues, JSON parsing, and protocol errors; UI renders localized user messages and never raw exception text/secrets.
- Keep token/credential redaction centralized in the logger and HTTP interceptor/debug instrumentation.
- Foreground-only remote control and live preview (no foreground service required for remote); playback uses Media3 foreground service only for legitimate background/audio playback.

---

## 6. Remote Integration and PIN Authentication Design

### 6.1 Scope and independence contract

The remote feature controls the **Windows EMBY Launcher desktop application** over the existing LAN protocol. It is separate from Emby server authentication:

- It can be set up and used when no Emby server is configured on the Android device.
- It must not display Emby login prompts, require an Emby username/password, or send Emby credentials/tokens to the desktop receiver.
- Emby sign-out, expiry, server switch, or offline state must not clear or block the remote connection.
- Remote auth errors must never call `EmbySessionRepository.signOut()`.
- Paired desktop receivers are stored separately from Emby server profiles and have separate credentials, settings, and UI state.

### 6.2 Existing protocol constraints to preserve

Because the Windows receiver implementation and its protocol documentation are not in this workspace, the current Android code should be treated as the compatibility contract until verified against the desktop launcher:

- UDP discovery on port **8765** with exact probe **`"who is EmbyLauncherRemote?"`**; keep discovery payload parsing defensive and compatible with the receiver's response fields.
- Receiver health check: `GET /api/health` on the receiver HTTP port (default `8765`).
- WebSocket endpoint: `ws://host:port/ws` (play contract with existing receiver; add wss only if receiver supports it).
- Authentication handshake messages:
  - PIN: `{"type":"auth","pin":"...","client":"android-webview","version":"...","deviceName":"..."}`
  - Receiver token: `{"type":"auth","token":"...","client":"...","version":"...","deviceName":"..."}`
- Successful `ready` message: receiver version, `token` (when issued), `authMode`, `commands`, `target`, `playback`, optional `emby` payload. **The new design ignores `message.emby` for Emby session management and never uses receiver-side Emby login as a dependency.**
- Remote command envelope: `{"type":"command","id":"...","command":"<whitelisted id>"}`; mouse messages: `{"type":"mouse","action":"...","..."}` with existing actions (`move`, `leftClick`, `rightClick`, `doubleClick`, `middleClick`, `leftDown`, `leftUp`, `rightDown`, `rightUp`, `wheel`).
- Request/response envelope with `id`, `type`, `ok`, `code`, `message` (e.g., `playItem`, `playerSettings`, `playerConfiguration`), dynamic command hints/bindings from receiver, and receiver error codes.
- Live desktop preview: `GET /api/live/info` and `GET /api/live/frame`; `Authorization: Bearer <receiver token>` (or `X-Pairing-Pin` header when no token); preserve frame headers and 2 fps/foreground gating.
- Do not change existing message names, command IDs, mouse actions, or probe strings in the mobile client without an explicit, backward-compatible receiver contract change. Before implementing extensions, add a documented protocol contract (fields, versions, error codes, discovery response schema, token lifetime) derived from the Windows receiver source/owner.

### 6.3 Target remote component design

```text
:feature:remote (UI)
   └── RemoteViewModel / RemoteController        (state machine, user actions)
         └── RemoteRepository                   (paired receivers, connect lifecycle)
               ├── RemoteDiscoveryClient        (UDP 8765, health probe, active network)
               ├── RemoteSocketClient           (WebSocket auth, messages, request map, reconnect)
               ├── RemoteProtocolModels         (serializable message types, errors, capabilities)
               ├── RemoteLivePreviewClient      (GET /api/live/frame, headers, backoff, foreground gating)
               └── SecretStore                  (remote token/PIN, receiver-scoped)
```

- **Short-term UI reuse:** the existing WebView remote UI/JS can remain the presentation adapter for Phase 1, but all Emby-facing code and state must be removed from that remote path; receiver config/credentials must live in the native remote repository/SecretStore, and remote connection errors/state must be independent of Emby.
- **Preferred long-term transport:** move UDP discovery, WebSocket transport, request/response correlation, and live-preview polling into Kotlin `:core:remote`/`:core:network` so protocol logic is unit-testable and UI-independent. The WebView can call a thin remote bridge initially; a native Compose remote UI can follow after protocol extractions are proven. Do not leave remote credentials in localStorage.

### 6.4 Remote setup and pairing UX

**Remote entry screen states**

1. **No paired receiver**
   - Primary action: **Scan for PCs** (automatic LAN discovery via UDP 8765).
   - Always visible fallback: **Enter PC address manually** (host/IP, optional port default 8765, then PIN).
   - Explain prerequisites: Windows EMBY Launcher running, phone/PC on the same Wi-Fi, PIN shown in desktop launcher settings/status.
   - Do not prefill a default PIN as the active secret; if legacy default `1234` is supported by old receivers, display a hint only, not a prefilled accepted credential.
2. **Scanning**
   - Foreground-only scan (approximately 1.5–2 s timeout), cancellable; show indeterminate progress.
   - Bind probes to the active Wi-Fi/Ethernet network where possible; dedupe by host/port; display receiver name/address/version if provided.
   - Show clear result: receiver list or "No PC found" with manual entry and retry instructions. Do not silently fail into Emby login.
3. **Select receiver / enter PIN**
   - After selecting a discovered receiver or entering a manual host/port, run a short `/api/health` check and show friendly validation errors (unreachable, wrong port, not an EMBY Launcher receiver, timeout).
   - PIN form: numeric-friendly keyboard but validates according to receiver contract (current parser allows 1–64 characters; avoid inventing a too-narrow digit-only rule if receiver supports other PINs). Never include PIN in URL query strings or logs.
   - Submit pairs over WebSocket: connect `/ws`, send PIN auth message, wait for `ready` or error with bounded timeout; handle:
     - invalid PIN / rate limited / temporarily locked (backoff, no auto-retry loop),
     - incompatible receiver/protocol/version,
     - network drop/timeout,
     - receiver missing/stopped.
4. **Pairing success**
   - If `ready.token` is provided: persist **receiver token** (not PIN) in Keystore encrypted storage; store receiver metadata (name/version/address/host/port, maybe stable receiver id if protocol provides one) in Room. This mirrors the existing auto-upgrade to token mode.
   - If receiver only issues no token: persist PIN only with encrypted storage and clearly tell the user it is stored on device; support forgetting it.
   - Save active/recent receiver; optionally attempt auto-connect next time Remote opens.
5. **Connected**
   - Show receiver name/version/host, connection status, and preserve all current remote controls: navigation commands, playback/media commands, target status refresh, touchpad, right-click, two-finger scroll, command hints from `commands`, external-player settings, live video background toggles.
   - Reconnect automatically with capped exponential backoff while foregrounded/screen active unless the user explicitly disconnects. Do not reconnect forever after auth rejection; require re-pair for token/PIN rejection.
6. **Disconnected/Reconnecting/Error**
   - Distinguish offline receiver, invalid/expired receiver token, invalid PIN/rate-limited, and protocol incompatibility.
   - Offer Reconnect and Pair/Enter PIN again; never route to Emby login.
   - A "Forget PC" action removes pairing metadata + encrypted token/PIN.

### 6.5 Multiple receivers and persistence

- Data model supports multiple paired receivers even if Phase 1 only surfaces one active receiver:
  - `PairedReceiver(id/hostPortKey, displayName, host, port, protocolVersion, capabilities, lastConnectedAt, secretRef)`.
  - Only one active WebSocket connection at a time initially; scanning can mark known receivers.
- Stable identity: prefer receiver-provided id if protocol adds one; otherwise directory key `normalizedHost:port` (handle IPv6 normalization carefully; avoid treating renamed DHCP addresses as duplicates when a stable id exists).
- On app upgrade/device migration: Keystore secrets are not backed up (`allowBackup=false`), so pairing is expected to be redone after restore; this is correct security behavior.

### 6.6 Security design for remote auth

- **Separate credentials:** receiver token/PIN never shares storage keys, UI forms, or network paths with Emby access tokens. Never send Emby token to the receiver; never use receiver token against Emby APIs.
- **At-rest protection:** encrypt receiver tokens/PINs in Keystore AES-GCM storage (reuse the proven approach in `EmbySessionStore` but support multiple entries). Remove all secrets from localStorage/DataStore/WebViews.
- **Transport limitations:** current protocol is `ws://` on LAN (cleartext) and PIN/token travel inside the socket; anyone on the same network path could observe or replay them. Recommendations:
  - Keep PIN exposure minimal: user-initiated pairing only; never auto-pair; don't log or display full tokens; mask token fields.
  - Use the receiver-issued token instead of PIN after pairing; request rotation/short-lived token support in the Windows receiver when practical.
  - Add `wss://` support only with a backward-compatible fallback once the receiver supports TLS; if implemented, validate certificates deliberately (self-signed LAN trust flow) rather than disabling verification.
  - On `RATE_LIMITED`/locked responses, apply UI backoff and do not hammer pairing. Do not store a failed PIN.
  - Treat default PIN `1234` as a legacy compatibility concern; document/warn if receiver is still factory-default and do not ship a hardcoded secret as the new default.
- **Live preview security:** use existing `Authorization: Bearer`/`X-Pairing-Pin` header approach; never put receiver token in image URL query strings; only poll while foregrounded and connected; clear frames on disconnect/background/unpair.

### 6.7 Emby/auth boundary migration rules

- Remove the `emby` remote-auth mode from the new user flow. If legacy receiver compatibility absolutely requires it for an old desktop build, keep it isolated behind an explicit compatibility flag only; the default and documented flow must be PIN → receiver token.
- Delete/neutralize `handleEmbyReadyPayload` side effects in the new remote path: ignore `message.emby` on `ready`; do not sign out or mutate Emby sessions based on receiver state.
- Keep the remote UI settings (`live background`, glass opacity, external-player preferences) separate from Emby server settings; external-player preferences are desktop-side settings and should be stored/sent as remote configuration, not as Emby profile data.

---

## 7. Emby API and Playback Integration Plan

### 7.1 Typed Emby boundary

Create a native Kotlin Emby client/repository layer with:

- One OkHttp-based HTTP layer (connection/read timeouts matching current sensible values: 8 s connect / 12–15 s reads; per-request overrides for long operations), typed request/response DTOs with lenient unknown-field handling, and a structured `EmbyError`.
- Central auth interceptor: adds `X-Emby-Token`, `X-Emby-Client`, `X-Emby-Device-Name`, `X-Emby-Device-Id`, `X-Emby-Client-Version` (where needed) and never logs secrets. Same interceptor/header policy drives artwork and playback requests.
- Reuse the direct-auth logic already verified in `EmbyAuthClient` (preflight, auth request body/headers, 401/403/429/timeout/TLS/distinct error mapping, persistent device ID). Do not keep the receiver-mediated Emby login as the standard path; Android talks to the Emby server directly.
- Base URL normalization must support root deployments (`http://host:8096`) and subpath deployments (`http://host:8096/emby`), trailing slashes, IPv6, HTTP/HTTPS; validate before sending credentials.
- DTOs are project-owned minimal models, not copied Emby source. Important fields: `BaseItemDto` essentials, `UserItemDataDto`, `MediaSourceInfo`, `MediaStream`, `PlaybackStartInfo/ProgressInfo/StopInfo`, `PlaybackInfoResponse`, `SystemInfo/PublicSystemInfo`, `QueryResult`.

### 7.2 Server discovery, connection, and accounts

| Step | Implementation plan | Evidence / source |
| --- | --- | --- |
| LAN discovery | Reuse UDP port 7359 with exact `"who is EmbyServer?"` probe; parse replies defensively; dedupe; show discovered servers and allow manual URL entry; verify server via public info | Native current implementation; REA `Pages/Connections/Server-Discovery.md`, `User-Authentication.md` |
| Server profile creation | `GET System/Info/Public` to verify Emby identity, server Id/name/version; normalize URL; default port 8096 guidance; store profile (no secrets) | REA endpoint inventory; `EmbyAuthClient` |
| Sign-in | `POST Users/AuthenticateByName` with `{Username, Pw}` + `X-Emby-Authorization` header and client/device headers; validate returned token with `GET Users/{userId}`; map 401/403/429/network/TLS errors; never store password | REA `Backend/Authentication-Flow.md`, current `EmbyAuthClient` |
| Public user picker (optional) | `GET /Users/Public` to offer known usernames on trusted LAN servers; do not assume passwordless; always require credentials when server requires them | REA auth flow; optional UX |
| Session persistence | Store token encrypted per profile/user; Room stores server/user/device metadata; on startup restore and validate with `GET /Users/{userId}`; expired -> re-auth prompt; offline -> cached metadata + retry without destroying profile | Current `EmbySessionStore`; REA connection persistence docs |
| Switch/remove server | Update active profile, clear per-server caches/artwork references, preserve other profiles; optional `POST /Sessions/Logout` best effort when signing out | REA `API-Endpoint-Inventory.md` |
| API-key option (deferred) | If later required, send server-issued key as `X-Emby-Token`; resolve user explicitly (`Users/Query`/`Users/Public`) without silently assuming first user; never log; keep separate secret entry | REA `Pages/Connections/API-Key-Authentication.md`; not required for initial Android launcher |
| Emby Connect/password reset | Defer; not needed for core launcher and introduces server-connect/account flows; evaluate separately | REA startup docs mark options; keep out of initial phases |

### 7.3 Home/dashboard, libraries, details, search

- **Home dashboard (client-owned by default):** show Continue Watching / Resume (`GET /Users/{userId}/Items/Resume`), Next Up (`GET /Shows/NextUp?userId=...`), Recently Added per selected library (`GET /Users/{userId}/Items/Latest?parentId=...&limit=...`), Favorites (`GET /Users/{userId}/Items?...IsFavorite=true`), and My Libraries (`GET /Users/{userId}/Views`). Load sections in parallel with bounded requests, TTL/in-flight dedupe, cancellation, and per-server/user invalidation (following existing launcher behavior in REA docs).
- **Optional server home sections:** if product wants server-customized Home, detect `/Users/{userId}/HomeSections?displayMode=mobile` and `/Users/{userId}/Sections/{sectionId}/Items`; treat 404/unsupported as fallback to client dashboard. These are raw extensions not present in the REA generated client snapshot; verify live against target versions.
- **Library browsing:** typed query builder for `GET /Users/{userId}/Items` with `ParentId`, `Recursive`, `IncludeItemTypes`, `SortBy`, `SortOrder`, `StartIndex`, `Limit`, `Fields`, `EnableUserData`, `ImageTypeLimit`, `EnableImageTypes`, and filter parameters (genres, years, played/favorite, search). Preserve server-driven `TotalRecordCount` handling (infinite/paged loading). Collection types from `Views` drive templates: movies, TV shows, music albums/artists/audio, folders, boxsets/playlists later.
- **Type-specific flows:**
  - Series details: `GET /Shows/{seriesId}/Seasons?userId=...` and `GET /Shows/{seriesId}/Episodes?seasonId=...`.
  - Item details: `GET /Users/{userId}/Items/{itemId}` (or `GET /Items/{id}` with `userId`) with expanded fields; fallback/details for episodes use own and parent artwork.
  - Audio details/album tracks: query items by `ParentId`/`IncludeItemTypes=Audio`, artists (`Artists`/`Artists/AlbumArtists`), instant mix later (`Items/{id}/InstantMix`).
  - User actions: favorite/played/rating via `Users/{userId}/FavoriteItems/{id}`, `PlayedItems/{id}`, `Items/{id}/Rating`; update local cached `UserData`.
  - Optional rows: `Items/{id}/Similar`, trailers/special features/theme media only when product needs them and endpoint is verified.
- **Search:** debounce input (e.g., 300–400 ms), cancel previous requests, enforce two-character minimum message, query `GET /Users/{userId}/Items?SearchTerm=...&Recursive=true&EnableTotalRecordCount=false&Limit=16&ImageTypeLimit=1&Fields=...` (and item-type sections per REA search behavior), show "No items matching" for empty results, and use server-side section grouping only if available. Do not over-fetch whole libraries.

### 7.4 Artwork, metadata, and caching

- **Authenticated artwork loading:** URLs contain only item/user id, image type/index, `tag`, and display width/quality; tokens go in headers through OkHttp/Coil fetcher. Preserve current aspect-ratio/fallback logic (episode thumb → series primary; backdrop fallback to parent/series).
- **Cache:** memory LRU + disk cache keyed by item/image type/tag/width bucket; concurrent request dedupe; lazy load only visible items; size/TTL eviction and cleanup on server/user switch or app refresh. Existing native 24 MB proxy is useful baseline/reference; native loader should avoid token leakage.
- **Metadata display:** use item fields for overview, ratings, genres, studios, people, provider links, technical stream info, and children. Only render fields actually returned; never invent metadata. External links (if added later) must validate https/known providers and contain no tokens.
- **Performance:** home section count bounds requests; no unfiltered all-library `Users/{id}/Items` query on Home; avoid blocking main thread during JSON/image decoding.

### 7.5 Playback integration plan

**Target flow**

1. User selects play/resume on an item. Resolve user, item/media source, and playback intent.
2. Call `POST Items/{itemId}/PlaybackInfo?UserId={userId}` with a project-built `DeviceProfile` reflecting actual device decoder capabilities and playback preferences (avoid advertising unsupported codecs/120 Mbps blindly). Parse `MediaSources`, `MediaStreams` (audio/video/subtitle), defaults, and `PlaySessionId`; surface errors/retry instead of silently ignoring PlaybackInfo.
3. Choose playback method using server-provided fields and verification:
   - DirectPlay when `SupportsDirectPlay` and a valid direct URL/headers exist;
   - DirectStream when supported/required;
   - Transcode/HLS using `TranscodingUrl` (`master.m3u8`) when direct playback is not viable.
   Prefer server-supplied URLs; only construct server URLs for verified fallbacks. Use authenticated header-based requests through Media3/OkHttp where supported; if a server/version requires `api_key` in a media URL, scope it to playback requests and redact it everywhere else (never log/copy to remote/receiver).
4. Configure ExoPlayer/Media3 with authenticated HTTP data source, appropriate HLS/DASH module (HLS is required; DASH only if target servers use it and after verification), audio attributes/focus/noisy handling, and a `MediaSession`/service for audio/background playback.
5. Start playback at server resume position (`UserData.PlaybackPositionTicks` or start ticks) when above a small threshold and before completion; keep queue/episode next-up ordering.
6. Report:
   - start: `POST /Sessions/Playing` (item id, media source id, PlaySessionId, PlayMethod, position, audio/subtitle indices, device info),
   - progress: `POST /Sessions/Playing/Progress` throttled (e.g., every 5–10 s; immediately on pause/unpause/seek and significant track changes, avoiding excessive calls),
   - stop: `POST /Sessions/Playing/Stopped` once on completion, user exit, error stop, or app/service teardown, with final position.
   Keep `PlaySessionId` when returned; if absent, retry/repair rather than silently losing progress. Persist best-effort final position/progress for retry when network is unavailable, without blocking UI exit.
7. On completion/EOF, report stop once and offer Next Up/episode continuation according to queue; on network interruption show retry overlay and resume from last known position; on 401 mark Emby session expired while preserving remote control.

**Tracks, subtitles, audio, and UI**

- Reuse current OSD capabilities: play/pause, seek, ±10 s, volume/mute, audio and subtitle selection, subtitle offset, speed, chapters, previous/next, aspect modes, fullscreen/orientation/immersive controls.
- Support embedded text subtitles and external text subtitles via `MediaStream.DeliveryUrl`/subtitle endpoints (`Videos/{itemId}/{mediaSourceId}/Subtitles/{index}/Stream.{format}` where required), with authenticated headers; persistence of preferred languages/track selection. Bitmap subtitles (PGS/VobSub) require dedicated decoder/server burn-in/transcode strategy — document support honestly rather than advertising unsupported formats.
- **Audio playback:** implement native audio path with Media3 (PlaybackInfo/MediaSources, `Audio/{itemId}/universal` only if verified needed), queue, shuffle/repeat, album/artist play-all, background/MediaSession notification, and mini-player where product wants it. This closes the current gap where audio is delegated to the PC receiver.
- **Remote-control separation:** Emby server session WebSocket (`/embywebsocket?api_key=...&deviceId=...`) and Emby server remote commands are a separate future integration from the Windows desktop remote protocol. Keep them isolated if added later.

### 7.6 Error/capability matrix

| Condition | Android behavior |
| --- | --- |
| `401 Unauthorized` | Mark session expired; preserve server profile; prompt re-sign-in; do not destroy remote pairing or other server profiles |
| `403 Forbidden` | Show permission error (e.g., not administrator for refresh/admin); do not treat as wrong password |
| `404 Not Found` / unsupported endpoint | Fallback where documented (e.g., Home sections) or show item/endpoint unavailable without crashing |
| `429 Too Many Requests` | Backoff and show retry; no tight retry loops |
| Timeout / network unreachable | Keep cached metadata if available; retry action; distinguish from invalid credentials |
| TLS error (including self-signed) | Show TLS-specific message; offer explicit safe certificate trust flow per server in future, never global trust-all |
| Cleartext blocked | Show server-address/network policy guidance consistent with HTTP LAN configuration |
| Non-Emby server | Reject before login; tell user address is not an Emby server |
| Playback failure | Show error with Retry/Stop; retry from last position; allow server transcode fallback if selected; report stop |

---

## 8. Phased Implementation Roadmap

Phases are ordered to de-risk the hard architectural constraints, preserve existing capability, and keep each increment independently verifiable. Time estimates are intentionally avoided; effort depends on team size and device/server access.

### Phase 0 — Baseline and contracts (small, prerequisite)

- Freeze current behavior; add reproducible Gradle wrapper (or confirm environment-owned build procedure), unit-test dependencies, lint baseline, and a few characterization tests around current remote/library helpers.
- Document the Windows receiver protocol contract from the desktop source/owner: discovery response schema, health/preview headers, auth/ready messages, error codes, token lifetime, command/mouse/request payloads, versioning/capability flags.
- Capture existing Emby/remote behavior with fixtures so refactoring can be verified; do not copy secrets into fixtures.
- Exit criteria: clean build and lint baseline established; tests for current pure helpers/protocol pass; desktop receiver contract reviewed; no behavior change.

### Phase 1 — Independent Remote Control (recommended first implementation phase; see section 10)

- Split remote configuration/storage/state from Emby; add standalone Remote entry and PIN/discovery/manual pairing flow; move remote secrets to Keystore; ensure no Emby credential flow or session side effects; preserve all current remote controls and live preview.
- Extract remote state/transport boundaries enough to test (remote Kotlin models/protocol first where practical; WebView UI may remain as adapter).
- Exit criteria: fresh install with no Emby profile can scan/manual-select receiver, enter PIN, connect, control desktop, reconnect after restart, and survive Emby sign-in/out/expiry without impact; existing Emby direct login/library/player remain functional.

### Phase 2 — Native shell, Emby server profiles, and direct authentication

- Introduce native Compose (or agreed native UI stack) shell and navigation; retain current remote screen.
- Add server profile management, LAN/manual discovery, public-info verification, direct native Emby login/session restore (reuse `EmbyAuthClient`/Keystore concepts), multi-server/user selection, legacy data migration, typed network layer, main-thread-safe coroutines.
- Exit criteria: multiple servers can be added/switched/removed; sessions persist and restore; 401/expired/offline states behave correctly; Remote remains reachable regardless of Emby state.

### Phase 3 — Launcher dashboard, libraries, search, and artwork

- Build dashboard sections + library browsing + paging/sorting/filtering + basic search + artwork loading/cache; optional server `HomeSections` with fallback.
- Reuse/port `library.js` behavior and REA data-flow guidance; add cancellation, TTL/dedupe, pagination and lazy artwork.
- Exit criteria: browse Movies/TV/Music/folders from connected Emby; dashboard loads bounded queries; images authenticated/cached; search debounced/cancellable; no token in URLs/logs.

### Phase 4 — Details and user actions

- Dedicated item details for movie/series/season/episode/album/artist; seasons/episodes and album tracks; metadata/people/artwork fallbacks; favorite/played toggles; related rows only if verified.
- Exit criteria: details pages load real metadata and children, reflect session/server errors, and play/resume correctly; all endpoint contract tests pass.

### Phase 5 — Standalone playback (video + audio) and playback state

- Extract playback domain from current `PlayerActivity`: typed PlaybackInfo resolver, Media3 engine wrapper, session reporter, queue; fix DeviceProfile/error/session-ID/URL-token issues; preserve current controls.
- Add audio playback, MediaSession/foreground service/notification permissions, background/mini-player behavior as product requires; subtitle/track preferences; network-resume/retry.
- Exit criteria: video and audio play/resume/report start/progress/stop correctly; direct/HLS fallback verified on device; background audio works only with proper service/lifecycle; controls and resume positions verified; secrets never leak.

### Phase 6 — Settings, server management, and existing feature parity

- App preferences, appearance/remote live-background settings, playback preferences, server management (refresh library migration, cache clear, switch/sign-out/remove, optional admin tasks), paired receiver management/unpair, about/version.
- Reuse `library-refresh.js` state machine semantics in native code; show progress and errors; keep admin capabilities gated/optional.
- Exit criteria: settings/persistence round-trip; library refresh behaves as before; no lost legacy remote/library functionality; UI strings/localization/lint cleanup.

### Phase 7 — Optional hardening/extensions

- Evaluate native Compose remote UI (replace WebView) only after protocol layer stable; optional Emby server WebSocket events/remote commands, DASH, Emby Connect, API-key mode, offline metadata caching, TV-specific UX, CI/release hardening.
- Exit criteria: each extension independently specified, tested, and approved; no regression in remote independence.

---

## 9. Required Dependencies and Compatibility Issues

### 9.1 Recommended dependency set

Versions below are compatible candidates for the current pinned Kotlin/AGP baseline; verify availability in the build environment/offline repository before adding. Keep Gradle/Kotlin upgrades separate from feature work.

| Area | Dependency / version family | Purpose | Notes |
| --- | --- | --- | --- |
| Language/build | Kotlin `1.9.22` (keep initially), AGP `8.11.0`, Gradle wrapper `8.14.3` (optional add), JDK 17 | Current known-good baseline | Kotlin 2.x migration is a separate task; libraries compiled with Kotlin 2.x may not resolve/compile cleanly under Kotlin 1.9.22 |
| Async | `org.jetbrains.kotlinx:kotlinx-coroutines-android` (e.g., 1.7.3/1.8.x compatible with Kotlin 1.9) | Suspend IO, Flow, cancellation | Add `kotlinx-coroutines-test` for tests |
| AndroidX UI/lifecycle | `androidx.core:core-ktx` (1.13.x), `androidx.activity:activity-compose` (1.9.x), `androidx.lifecycle:lifecycle-runtime-ktx` / `lifecycle-viewmodel-compose` (2.8.x compatible), `androidx.navigation:navigation-compose` (2.7.x/2.8.x compatible) | Native app shell, lifecycle-aware state, navigation | Verify metadata compatibility; do not jump to libraries requiring Kotlin 2.x |
| Compose | Compose BOM (e.g., `2024.02.02`, Compose UI/Foundation/Material3 ~1.6.x/1.2.x) with Compose compiler extension `1.5.8` for Kotlin 1.9.22 | New launcher UI | With Kotlin 1.9.22 use `composeOptions.kotlinCompilerExtensionVersion = "1.5.8"`; the Kotlin 2 compose compiler plugin requires upgrading Kotlin |
| Networking | OkHttp `4.12.0`; optional Retrofit `2.11.0` with kotlinx.serialization converter or direct OkHttp API classes; `kotlinx-serialization-json` `1.6.x` + Kotlin serialization plugin `1.9.22` | Typed Emby HTTP, WebSocket/discovery support, safe headers/timeouts | OkHttp for all HTTP/media/WS where useful; configure `ignoreUnknownKeys = true`; Retrofit optional if direct OkHttp wrappers are simpler |
| DI | Manual `AppContainer`/factories initially; Hilt (e.g., 2.51.x) + KSP (e.g., `1.9.22-1.0.17`) only if module count justifies | Dependency wiring | KSP/KAPT versions must match Kotlin; manual DI reduces early build risk |
| Persistence | Room `2.6.1` + matching KSP; DataStore Preferences `1.1.x`; existing Android Keystore AES-GCM code (no EncryptedSharedPreferences dependency required) | Structured profiles/cache, settings, encrypted secrets | Room schema migrations; secrets never in Room/DataStore; Keystore tests important |
| Images | Coil `2.6.0` (`coil-compose`) with custom OkHttp fetcher/interceptor for Emby headers, or custom native loader reusing existing cache logic | Lazy artwork, memory/disk cache | Coil 3 requires newer Kotlin; stay on Coil 2.6.x for Kotlin 1.9.22 unless upgrading Kotlin/Compose together |
| Media | Existing Media3 `1.7.1`: keep `media3-exoplayer`, `media3-exoplayer-hls`, `media3-ui`; add `media3-session`, `media3-datasource-okhttp`; optionally `media3-exoplayer-dash` only if DASH is verified/needed | Playback, HLS/direct, MediaSession, authenticated HTTP data source | Keep all Media3 artifacts on the same 1.7.1 version; Media3 UI Compose artifacts have additional compatibility considerations |
| Testing | JUnit `4.13.2`, coroutines-test, OkHttp MockWebServer `4.12.0`, Turbine (optional), Compose UI test (BOM-aligned), Media3 `media3-test-utils` `1.7.1`, optional Robolectric/AndroidX test runner | Unit/protocol/UI/media tests | No test harness exists today; add at Phase 0/1 |
| Existing tools | No new dependency for UDP discovery (`DatagramSocket`/`DatagramChannel` + coroutines) | Emby/receiver LAN discovery | Avoid adding heavy discovery libraries unless existing protocols evolve |

### 9.2 Permissions/manifest changes to plan (only when corresponding phases start)

- Background audio/MediaSession: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, Android 13+ `POST_NOTIFICATIONS`; optionally `WAKE_LOCK` if using ExoPlayer wake mode; foreground service type/notification channel declarations as required by target SDK.
- Keep existing `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`. Do not add location/Wi-Fi permissions unless a concrete feature requires SSID/scan APIs; UDP sockets do not require them.
- `allowBackup=false` remains; if adding `dataExtractionRules` later, explicitly exclude all secrets and backup-unsafe state.
- Do not add `usesCleartextTraffic`-relaxing/removing changes casually; decide network policy with LAN HTTP support in mind (see below).

### 9.3 Compatibility and platform issues

| Issue | Impact / mitigation |
| --- | --- |
| **Kotlin 1.9.22 vs modern AndroidX/Compose** | Newer Compose/Lifecycle/Coil 3/other artifacts may require Kotlin 2.x metadata or Compose compiler plugin. Pin compatible versions; upgrading Kotlin/AGP/Compose compiler should be its own verified baseline change, not mixed with feature phases |
| **Offline build environment** | Current module resolves only Kotlin stdlib + Media3 1.7.1 offline. New dependencies may need a network/cache sync before offline builds succeed; verify repository availability early and pin versions consistently |
| **compileSdk 36 vs targetSdk 34** | Lint warns `OldTargetApi`. Raising target to 35/36 introduces edge-to-edge enforcement, foreground-service/media restrictions, notification permission behavior, and possibly newer local-network protections. Test each behavior; do not raise targetSdk without validations, especially UDP discovery/cleartext LAN access |
| **minSdk 24** | Chosen libraries should support 24 (Compose/Media3/Room/DataStore generally do); Android Keystore AES-GCM API is available at 24. Any newer APIs need `Build.VERSION.SDK_INT` guards |
| **Cleartext LAN Emby/receiver** | Current `usesCleartextTraffic=true` is needed for self-hosted `http://` Emby servers and `ws://` receiver. Network Security Config cannot cleanly restrict arbitrary private IP ranges; enforce per-request/user opt-in policy in code and warn on plaintext, default to HTTPS/wss when available. Do not break LAN HTTP support before a product decision |
| **Self-signed HTTPS Emby servers** | Android trust manager rejects self-signed certs by default. Plan a per-server explicit certificate trust/fingerprint flow (or user-installed CA); never imply global `trustAllCerts` |
| **Emby version differences** | Tested docs around 4.10.x; current README mentions 4.11.0.3. Endpoints such as server `HomeSections`, `usersettings`, scheduled tasks, PlaybackInfo profiles vary. Feature-detect, handle 404/unsupported with fallbacks, and record supported server minimum |
| **Media codecs/device capability** | ExoPlayer hardware/software support varies by Android device (HEVC/AV1/AC3/EAC3/DTS, HLS embedded subtitles, bitmap subtitles). Build DeviceProfile from actual capabilities, prefer server transcode fallback; test on real devices; do not trust generic 120 Mbps profile |
| **HLS/transcode and token in URLs** | Server-generated URLs may contain or require tokens. Use authenticated headers first, verify segment/playlist/subtitle behavior across Emby versions; if query tokens are unavoidable, restrict to player request path and redact logs. Remove token from DOM/localStorage/remote messages |
| **MediaSession/background restrictions** | Android 13+ notifications and Android 14+ foreground-service rules require correct permissions/service types for background audio. Video foreground playback can stay Activity-bound until background behavior is deliberately implemented |
| **WebView remote retention** | WebView assets/CSP must continue allowing LAN `ws:`/HTTP image/media endpoints while local remote page runs on its virtual HTTP origin; if moving page to HTTPS origin, mixed-content policy would block `ws://`. Keep retained WebView remote isolated and test on supported WebView versions (minSdk 24) |
| **Package/branding continuity** | Keeping `com.mediaremote.app` and signing continuity avoids losing users' encrypted data/sessions; changing to a new launcher package/app name requires an explicit migration/distribution plan and cannot read old Keystore entries across packages |
| **Release build** | Release currently unminified with optional signing; if enabling R8, add keep rules for kotlinx.serialization/Media3/Compose and verify release behavior/signing; do not leave signing to unverified env vars in CI |
| **Lint/UI debt** | Existing 63 lint warnings include hardcoded strings and icon/resource issues; address opportunistically in the relevant feature phase (especially new Compose UI string resources/localization and accessibility) rather than unrelated mass changes |
| **Gradle/AGP tooling** | No wrapper; AGP 8.11/Gradle 8.14 deprecation warnings; environment uses aapt2 override notes. Add wrapper/config only as a deliberate build change and keep AndroidX/interoperability stable |

---

## 10. Recommended First Implementation Phase

### Recommendation: Phase 1 — Independent Remote Control with separated state/storage (plus a small Phase 0 safety net)

Implement the **smallest set of architectural seams that guarantees remote control works without an Emby account**, while preserving every existing remote and Emby behavior until replacements are verified. Do not begin with a full Compose launcher rewrite, a new home/dashboard, or audio/media-session work.

### Why this should be first

1. **It addresses the explicit hard requirement and the largest current violation.** The current app cannot pair/use a desktop receiver without entering the Emby wizard; receiver errors can sign out Emby. This is a fundamental product/security gap.
2. **It reduces coupling before the launcher grows.** Splitting remote credentials/state/protocol from Emby makes later Emby/auth/library/playback work safer and prevents repeating the same coupling in new modules.
3. **It preserves current functionality and limits rewrite risk.** Current remote UI controls, touchpad gestures, live preview, and external-player settings can be retained while the surrounding state/storage/onboarding is changed.
4. **It is testable without a new Emby/Native stack.** PIN pairing/discovery/reconnect can be tested with a protocol fixture/fake receiver while the desktop receiver contract is documented; no need to finish the full launcher before delivering a correct independent remote.
5. **It creates the extraction pattern** for later `:core:remote`, `:core:storage`/SecretStore, and remote error handling that the rest of the architecture depends on.

### Scope to implement in Phase 1

**In scope**

- Establish a safe build/test baseline (wrapper if approved; unit tests for protocol/config parsing; preserve build health and lint baseline).
- Add a **Remote** entry route/screen accessible with no Emby profile configured: it must open without invoking the Emby wizard.
- Add remote-only onboarding UI:
  - auto-scan with UDP 8765 and visible results/cancellation/manual retry;
  - manual host/port entry (reuse/adapt existing `parseConnectionInput` rules, remove dead PIN handling);
  - PIN entry and pairing state machine using existing `/ws` auth protocol;
  - `/api/health` preflight and clear errors.
- Separate remote configuration/state/storage from Emby:
  - native secret store for receiver token (and PIN only if no token is issued), leveraging/generalizing the Keystore AES-GCM implementation;
  - remove PIN/token from localStorage; separate keys/records from Emby server profile;
  - generalize single Emby session store into a multi-entry secret store with migration from `emby_session_v1`;
  - persist paired receiver metadata only in new native storage/DB.
- Ensure complete behavioral isolation:
  - receiver errors/auth expiry never call Emby sign-out or reopen Emby login;
  - `ready.emby` payload ignored for remote flows;
  - no Emby username/password/token sent to receiver in the new PIN flow;
  - Emby sign-out/session expiry/server switch does not disconnect or degrade remote operations.
- Preserve existing remote functionality exactly: navigation/playback/volume/chapter commands + whitelist/hints, mouse/touchpad gestures, live video background with appearance settings, external-player settings sheet, reconnect/backoff behavior; remote settings remain reachable independently.
- Keep existing Emby direct authentication, library browsing, refresh, and native video player working through a separate Emby entry path while Phase 1 runs; fix only coupling/security regressions directly involved in the split if required.
- Add protocol/state tests using fake receiver/HTTP fixtures:
  - discovery response parsing/timeout/dedupe/cancel,
  - PIN auth success → token upgrade → reconnect,
  - invalid PIN/rate-limit/timeout/offline errors,
  - manual host/port validation,
  - request/response correlation and timeout,
  - live preview gating and auth headers,
  - receiver errors not touching Emby state,
  - secret storage round-trip/migration and redaction of logs.
- Document the desktop receiver contract (including current protocol/version behavior and any changes needed for wss/token rotation as future items).

**Explicitly out of scope for Phase 1**

- Full launcher dashboard/home, search, details, multi-server UI, audio/background playback, server administration, Compose remote rewrite, native WebView elimination, Emby Connect, Android TV redesign, dependency/targetSdk/Kotlin upgrades, or changes to desktop receiver protocol.
- Do not remove existing Emby capabilities or legacy data until migration is verified.

### Phase 1 acceptance criteria

1. Fresh install with **no Emby server or account configured**: user can open Remote, scan (or enter PC address manually), enter the receiver PIN, connect, send existing keyboard/media commands and touchpad/mouse actions, and see live preview if enabled.
2. Wrong PIN, unreachable receiver, stopped receiver, timeout, and rate-limited responses produce clear remote-specific errors; invalid credentials never trigger an Emby login prompt.
3. After successful pairing, receiver token (or PIN when no token exists) is encrypted in Keystore storage; no receiver secret exists in `localStorage`, Room, DataStore, logs, or URLs.
4. After app restart, the paired receiver reconnects using its stored token; re-pairing is required after token invalidation; "forget receiver" removes both metadata and secret.
5. Emby flows remain separate and working: direct sign-in, saved session restore, library browse, refresh, and video playback still function; receiver auth errors/expiry do not sign out or redirect Emby; Emby sign-out/expiry does not disconnect Remote.
6. The current remote feature set is preserved: command hints/whitelist, all existing control buttons, touchpad gestures, live background toggle/opacity, external-player settings, reconnect behavior, and foreground preview gating.
7. Automated tests for the new remote/discovery/pairing/storage/state boundaries pass; the debug build succeeds; lint has no new errors and no new security-sensitive warnings from this work.
8. Legacy Android data migrates once: existing encrypted Emby session still restores; legacy receiver address/token/PIN is moved out of localStorage into native secure storage (or the user is cleanly prompted to re-pair if a legacy credential cannot be safely migrated).

### Key risks/decisions for Phase 1

- **Desktop receiver protocol mismatch:** verify PIN/token/ready field names, error codes, token lifetime, discovery response schema, and whether health/live-preview endpoints require auth against the actual Windows receiver before finalizing. Do not guess or break old receivers.
- **WebView vs native transport:** if keeping the remote UI in WebView for Phase 1, ensure the native bridge exposes only remote methods and never Emby credentials; moving transport to Kotlin can be incremental, but protocol tests must exist regardless.
- **Token refresh/re-pair behavior:** receiver tokens may expire; define clear handling (prompt PIN re-pair; never auto-fallback to Emby credentials).
- **Cleartext/security tradeoff:** LAN `ws://` is existing behavior; report the limitation and plan optional wss/token hardening supported by the desktop receiver rather than silently disabling TLS verification or blocking legacy receivers.

---

## Appendix A — Verification commands run

```text
gradle --offline --no-daemon clean assembleDebug   # BUILD SUCCESSFUL
gradle --offline --no-daemon lintDebug             # BUILD SUCCESSFUL; 63 warnings, 0 errors
```

- Build artifact: `app/build/outputs/apk/debug/app-debug.apk`
- Lint report: `app/build/reports/lint-results-debug.html` / `.txt` / `.xml`
- Imported documentation folder: `EMBY Theater APP REA Invastigation Docs/` (92 files, 862,262 bytes; original upstream folder name preserved; untracked in the current workspace)
- No existing application/documentation files were modified by this assessment.

## Appendix B — Assessment boundaries and assumptions

- This assessment is based on the current workspace source, the imported REA documentation, and successful local debug build/lint runs. No live desktop receiver or Emby server was exercised during this pass.
- The Windows desktop receiver protocol is inferred from the existing Android client code; its current desktop implementation should be treated as the authoritative compatibility contract and verified before Phase 1 coding.
- The proposed native UI/playback architecture is a target design, not an implemented change. It deliberately keeps the current WebView remote and current video player usable until each replacement is proven.
- Emby branding/assets/reference source were not copied. Any future launcher branding/assets require their own approved legal/product decision.

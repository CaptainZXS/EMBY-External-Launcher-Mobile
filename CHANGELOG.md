# Changelog — EMBY External Launcher for Android

## 2.0.5 — 2026-12-27 (versionCode 9)

Release: https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/tag/v2.0.5
Download: https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases/download/v2.0.5/Emby.External.Laucher.v2.0.5.apk

### Added
- **Three connection paths** on the login screen: Create New Server, Connect Standalone Server,
  and the existing Emby Server connection flow.
- **Connect Standalone Server** (`StandaloneConnectScreen`): address input, automatic local
  discovery (loopback port 8098, UDP 7359 standalone replies, Emby discovery), `/System/Info/Public`
  connection test and server identification, shared sign-in and profile persistence.
- **Server type identification:** preflight reads `ProductName`/`ServerType` (`isStandalone`,
  `platform`), persisted in profiles with `isStandalone`/`isLocalServer` and shown as
  "Standalone Server" / "Emby Server" labels.
- **Unified active-server integration:** Home, Libraries, Landscape Shorts, Portrait Shorts,
  Details, Search, playback, Continue Watching, Recently Added, Favorites and artwork all
  consume the single active server through `EmbyRepository`/`ShortsRepository` and its
  Emby-compatible adapter; switching servers rekeys the scaffold and clears server-specific
  caches (`serverId|userId`).
- **Android-hosted standalone server** integrated in-app (`ServerSetupFlow` + dashboard):
  `ServerForegroundService` (`dataSync`), SAF persisted folder permissions, SQLite schema v2,
  MediaMetadataRetriever/MediaExtractor metadata, manual 65%-timeline artwork, seekable
  AssetFileDescriptor streaming, UDP 7359 discovery and full Emby-compatible adapter
  (persisted playback progress/favorites/played, DirectStreamUrl, Resume/Latest/Filters).
- **Automatic local startup:** when a local server is configured, the foreground service starts
  on launch and the saved local session opens Home directly, skipping startup setup.
- **Settings → Standalone Media Server** management page with Start/Stop/Restart and
  Local/Emby server switching.

### Fixed
- Local server detector now probes port 8098 alongside Emby ports; standalone discovery
  carries product identity.
- Playback progress and favorites persist on the server and appear in Continue Watching.
- Standalone stream/Range playback accepts `X-Emby-Token` / `api_key`; WebSocket upgrade
  returns 404 rather than 401 so sessions are not falsely rejected.
- Server setup/management uses existing `EmbyDesign` tokens, back stack and top bar; no
  separate browser dashboard.

### Verified
- Android debug build, lint (0 errors) and unit tests: 264 tests, 0 failures, 13 skipped
  (pre-existing live desktop-receiver integration tests requiring an external harness).
- Standalone server acceptance harness (Windows reference): 53 passed, 0 failed.
- Android client protocol check against a live Windows-hosted standalone server: 23 passed,
  0 failed (preflight, login, Views, Home fallback, library query, portrait/landscape
  metadata, artwork tags, search, Latest, NextUp, PlaybackInfo, Range 206, playback
  progress/Continue Watching, favorites, played, UDP discovery).

### Limitations
- Android hosting requires a foreground service; artwork/metadata quality depends on device
  codecs and SAF provider seekability. No server-side transcoding; `/embywebsocket` not
  implemented in v1.
- Interactive on-device UI/gesture/playback/backgrounding tests were not executed (no Android
  device or emulator attached).

### Notes
- Historical releases remain available at https://github.com/CaptainZXS/EMBY-External-Launcher-Mobile/releases.

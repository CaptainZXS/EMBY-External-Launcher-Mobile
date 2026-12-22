# Persistent Storage, Offline Fallback, Reconnection & Local Media Engine (Android)

> **Standalone repository note:** This document is maintained in the standalone `EMBY-External-Launcher-Mobile` repository. In the standalone project Java/Kotlin sources live under `app/src/main/java/com/mediaremote/app/` (the `android/app/...` paths below refer to the equivalent files transferred from the desktop monorepo iOS/Android folder). The standalone Jetpack Compose 2.0.0 UI, Shorts pipeline, design engine, remote control, and existing session reliability are preserved; the persistence/offline engine is integrated into `EmbyLauncherApp`/`AppContainer`, `EmbyRepository`, `PlayerActivity`, `LauncherActivity` (Offline route + cached offline Home), and `SettingsScreen` (Offline Storage section).

This document describes the Android launcher's centralized persistence, offline-first startup, encrypted credential/metadata storage, artwork cache, playback queue, Continue Watching cache, automatic server recovery, and local Emby/media indexing engine.

## 1. Storage architecture

All persistent state lives in Android private application storage and survives ordinary restarts, force-stop, device restart and normal APK updates (`android:allowBackup="false"`, no public storage writes):

```text
filesDir/
├── cache/artwork/<account-hash>/<cache-key>.img   # persistent artwork cache (isolated per account)
├── backups/
│   ├── launcher-pre-upgrade-vN-*.db               # DB backup before migration
│   ├── launcher-corrupt-*.db                      # corrupt DB copies preserved on recovery
│   └── credentials-undecryptable-*.txt            # encrypted blob backup on key invalidation
└── media/                                         # optional app-private accessible media folder

databases/
└── launcher.db                                    # single centralized SQLite database (WAL)

shared_prefs/
├── media_remote_secure                            # Keystore-encrypted Emby account record
├── media_remote_launcher_prefs                    # native offline/discovery preferences
└── media_remote_emby_client                       # device id

WebView localStorage (existing, preserved)
└── mediaRemote.connection.v2 / UI personalization # non-secret UI preferences/selected host
```

### Central SQLite database (`LauncherDatabase.kt`, `LauncherRepository.kt`)

Tables in `database/launcher.db`:

| Table | Purpose |
| --- | --- |
| `libraries` | Cached Emby libraries (`Id`, `Name`, type, collection type, child count, raw JSON, updated time) |
| `items` | Cached media metadata: item/server/user identity, name, original title, encrypted original filename/overview/raw JSON, release date/year, runtime, genres, rating, media type, series/season/episode, folder/playable flags, image tags, watched status, playback positions |
| `continue_watching` | Cached Continue Watching entries (position, runtime, percent, last played, source `emby`/`local`, series/season/episode) |
| `playback_state` | Local recovery playback state per item/account (latest local position, runtime, completed, pending flag) |
| `pending_playback` | Queued playback reports not yet acknowledged by Emby (endpoint, payload, attempts, last error) |
| `local_directories` | User-granted SAF tree URIs / app media folders with access status, error, last scan, indexed count |
| `local_files` | Indexed local media files (document/file URI, tree URI, display name, encrypted relative path, MIME, size, last modified, media type, parsed title/year/season/episode) |
| `local_mappings` | Account-scoped Emby item ↔ local file mapping (method, verified flag, confidence) |
| `artwork_entries` | Reserved artwork index metadata table (disk files are addressed by deterministic cache keys) |
| `sync_meta` | Last sync/scan timestamps and background job results |

- Account isolation: every query/write is scoped by `account_key = serverId|userId` (or `local|local` when no Emby profile exists). Libraries, items, Continue Watching, playback state, pending reports and local mappings cannot leak across accounts.
- Transactions are used for library/Continue Watching/local file/mapping/playback updates. Playback operations are coalesced (latest pending `progress` per item; `stopped` replaces pending progress; duplicate `started` rows are avoided).
- Corruption recovery: `LauncherDatabase` preserves backup copies of the DB before upgrades and on corruption instead of silently deleting data, uses a non-destructive `DatabaseErrorHandler`, and reports errors in diagnostics (`stats.databaseError`). Operations catch SQLite errors and keep the rest of the app usable.
- `enableWriteAheadLogging()` is enabled on configure.

## 2. Encrypted credential storage

- The standalone 2.0.0 multi-profile `EmbySessionStore` + `SecretStore` remain the single credential store and Keystore-backed AES-256-GCM (`AES/GCM/NoPadding`) token/PIN encryption is preserved. Profile metadata (`serverUrl`, `serverName`, `serverId`, `serverVersion`, `userId`, `userName`, timestamps) lives in private SharedPreferences without secrets; access tokens are encrypted per profile in `SecretStore` (`emby_token_<profileKey>`).
- Passwords are used only for the sign-in request and are not persisted in the standalone 2.0.0 flow; an expired/revoked token therefore opens the existing one-tap re-authentication/sign-in screen (the saved profile/server remains prefilled). Tokens/PINs are never stored in plaintext, never logged, never exposed to UI models, and the legacy `media_remote_secure/emby_session_v1` blob is migrated on first launch.
- Network failures never clear tokens or profiles; only explicit logout or a server `401/403` for the current token expires the active token. Existing logout semantics (clear active token locally first, best-effort `POST /Sessions/Logout`, keep other profiles/preferences) are preserved.

## 3. User-specific metadata encryption

`LocalCipher.kt` uses a separate Android Keystore AES-256-GCM key (`media_remote_launcher_metadata_key`) to encrypt user-specific fields in SQLite:

- full raw Emby item JSON (`items.raw_cipher`),
- item overview (`items.overview_cipher`),
- original filenames/paths (`items.original_filename`),
- local relative file paths (`local_files.relative_path_cipher`).

Ciphertext uses `v1:` Base64(iv+ciphertext). Decryption failures return null/fallback safely; key invalidation recreation is handled on new writes. Searchable display fields (item name/title, year, type, series/season/episode) remain plaintext in the private database to support offline queries and matching. Credentials remain in the dedicated Keystore store.

## 4. Artwork cache

`ArtworkStore.kt`:

- Persistent private storage `filesDir/cache/artwork/<sha256(accountKey)>/<cacheKey>.img` (account-isolated).
- Deterministic cache key includes account, item id, artwork type, index, server image tag and requested width → cache versioning/invalidation follows Emby image tags and sizes.
- Lookup order in `MainActivity`: memory LRU → persistent disk cache → network fetch (with same-host redirect/token safety) → write disk cache + memory LRU.
- Integrity validation (`sniffImageMime` JPEG/PNG/GIF/WebP/BMP); corrupted files are deleted and treated as cache misses so they are refetched; no crash.
- Atomic writes via temp file + rename.
- Bounded cleanup (max ~160 MB / 4000 files, oldest-mtime eviction).
- When the server is offline/runtime session absent, the artwork proxy and `getEmbyImage` bridge serve cached artwork for the stored account key (including cached Continue Watching posters and cached library items).
- On refresh, memory LRU is cleared while disk cache survives so offline artwork remains available; server tag changes naturally produce new cache entries and old entries are pruned by size.
- Artwork files are unencrypted in private storage (no meaningful privacy benefit vs. performance), protected by app sandbox and account-separated directories.

## 5. Playback history, pending reports and Continue Watching

### Source of truth

- Emby is authoritative for server-managed watched status, user data, playback position and Continue Watching once its data is newer/acknowledged.
- Local storage provides immediate display, offline fallback, recovery from failed reports and temporary synchronization while disconnected. Locally pending positions newer than server data are preserved until acknowledged and never permanently overwritten by stale Emby responses.

### Reporting flow (`PlayerActivity.kt`, `PlaybackReporter.kt`)

1. Player start/progress/pause/resume/stop/completion calls `PlaybackReporter.submit`.
2. `LauncherRepository.recordPlaybackEvent` persists locally in one transaction: updates `playback_state`, cached item user data, Continue Watching (add/update/remove on completion) and enqueues/coalesces a `pending_playback` row.
3. If an active matching runtime session exists, the report is sent asynchronously to Emby (`/Sessions/Playing`, `/Sessions/Playing/Progress`, `/Sessions/Playing/Stopped`).
4. Only a 2xx Emby response acknowledges/deletes the pending row (`acknowledgePending`, clearing `pending` when no ops remain).
5. Failures (network timeout, offline, 401/403, 5xx) keep the pending row with attempts/error; `EmbySyncEngine.flushPendingPlayback` retries in order after reconnection/sync/background job.
6. Progress operations are coalesced to the latest position per account/item; obsolete progress is removed on stop; duplicate reports are avoided. Local/unknown items (`local:*`) are persisted locally but never sent to Emby as a valid item unless mapped to a real Emby item id.

### Continue Watching

- Online sync fetches `GET /Users/{userId}/Items/Resume?Limit=24&Fields=...`, saves the items, and rebuilds `continue_watching` authoritatively while preserving locally pending positions and locally played pending entries.
- Home renders `#continueWatchingSection` immediately from `getCachedHome()`/startup state `cached.continueWatching` (no network required), showing cached artwork (through the persistent artwork cache), resume progress bar, series/season/episode text, and pending-sync badge.
- Tapping a card opens `PlayerActivity` with the cached resume position (`openPlayerWithPosition`); the player prefers a locally mapped accessible file, otherwise streams from Emby when online, or shows a clear offline explanation if neither is available.

## 6. Offline-first startup and behavior

`EmbyStartupCoordinator` remains the single startup state machine, extended with offline-first integration:

1. Native startup loads persisted account/profile and local database; `MainActivity` exposes `getCachedHome`, `getOfflineLibrary`, `getCachedLibraries`, `getCachedItems`, preferences and local-server info.
2. With the offline engine present, cached Home/Continue Watching is rendered immediately while backend checks server availability. Reconnect status is shown as a subtle non-blocking banner, not a full-screen spinner (no profile/cache keeps the original first-run/setup/progress path).
3. When available: fresh runtime session → background sync (`EmbySyncEngine.syncRuntime`) → `dashboard_loaded` update refreshes cached Home/Offline/settings.
4. When unavailable: Home remains usable with a non-blocking banner showing **“Can't reach your Emby server”** and **“Your saved server is currently unavailable. Start the server and try again.”** plus **Retry** and **Offline** actions; saved accounts/profile/cache/artwork/credentials are never deleted. Cached library browsing (`library.js` offline source via `getCachedLibraries`/`getCachedItems`) and cached artwork remain available; actions needing live Emby show clear messages/player explanation.
5. Local database/networking never runs on the UI thread for heavy work; artwork loads asynchronously with request dedupe/locks; library grid rendering/lazy artwork behavior is preserved.

## 7. Automatic server detection, reconnection and IP recovery

- Saved endpoint probe: `GET /System/Info/Public` with short timeouts (3 s connect / 4 s read).
- On failure or identity mismatch, when **Automatically Detect Server** preference is enabled (`LauncherPreferences.autoDiscoveryEnabled`, default true), the coordinator:
  1. probes loopback local server candidates only (`LocalServerDetector`: `127.0.0.1:8096`, `127.0.0.1:8097`; 0.7 s/1.2 s timeouts) and never treats LAN/remote hosts as local;
  2. performs LAN UDP 7359 discovery (best effort);
  3. probes discovered candidates and compares stable Emby server `Id` (never IP alone);
  4. updates saved endpoint when the same server id is found, preserving account/token/credentials;
  5. if the saved address is now a different server and saved id is not found, emits `auth_required` with `SERVER_IDENTITY_MISMATCH` and sends no credentials to the wrong server.
- When automatic detection is disabled, saved-endpoint checks and manual discovery/login still work; background discovery is skipped.
- Reconnection:
  - `MainActivity` registers `ConnectivityManager.registerDefaultNetworkCallback`; network availability immediately triggers `startupCoordinator.onNetworkAvailable()` and local-server detection (debounced).
  - After `server_unavailable`, coordinator schedules automatic retries with exponential backoff (3 s, 6 s, 12 s, 24 s, 45 s, 60 s cap), reset on ready/manual reconnect; cancelled on logout/shutdown. No continuous scanning.
  - Deferred background work uses Android `JobScheduler` (`EmbyBackgroundJobService`, network-constrained `NETWORK_TYPE_ANY`, persisted, ~15 min minimum latency), because the project builds offline and the cached WorkManager artifacts did not resolve offline. It runs pending playback retry, metadata/resume/library sync, local indexing/mapping and lightweight local-server detection without touching the active runtime session.
  - `LocalServerDetector` results (detected/url/id/name/matchesSavedServer) are persisted in preferences and shown in Settings → Offline Storage diagnostics.

## 8. Local Emby detection & Offline library engine

### Local server detection

- Loopback-only probes with short timeouts; never mistakes a remote server for local.
- Verifies Emby public identity (`Id`, `ServerName`), returns endpoint/version and whether it matches the saved account's server id.
- If a local server matches the saved server id during endpoint resolution, it can become the recovered endpoint. A different local server is reported to the UI but credentials are not shared automatically.
- Important scoped-storage constraint: an Emby server running on the same Android device still cannot have its filesystem media paths assumed readable by this app. Media availability is determined separately via app-accessible folders and user-granted SAF trees.

### SAF media directories & matching

- Settings → Offline Storage provides **Add Media Folder** (`ACTION_OPEN_DOCUMENT_TREE` system picker), **Rescan Folders**, per-directory **Change**/**Remove**, access status/index counts, and diagnostics (indexed/accessible folders, media files, matched/unmatched/verified counts, artwork cache size, DB size, last scan/sync, access/database errors).
- `MainActivity.onActivityResult` takes persistable read permission (`takePersistableUriPermission`) so access survives restarts; removal releases it. Revoked permissions mark the directory inaccessible with a clear error while preserving previously indexed metadata.
- `LocalMediaIndexer` walks SAF document trees via `DocumentsContract` (depth/size limits, hidden folders skipped), indexes video/audio files with parsed title/year/season/episode hints directly by URI; media files are never copied into app storage.
- App-private media folders (`Android/data/<pkg>/files/Media` etc. and `files/media`) are auto-detected when readable; public shared storage is not scanned directly (scoped storage respected, no root/permission bypass).
- Matching pipeline:
  1. exact original filename or path basename match (verified, confidence 1.0),
  2. normalized filename match (verified, 0.9),
  3. series + season + episode match (verified, 0.95),
  4. title + year match (unverified, 0.6).
  Ambiguous/multiple candidates are left unmatched; one local file per Emby item; unmatched files remain listed locally with no misleading Emby metadata.

### Offline section

- Home entry **Offline** opens `#offlineView`; reads only local DB/artwork cache (no network calls for basic browsing).
- Groups local files either **By Library** (matched Emby library name from cache + “Unmatched local files”) or **By Folder** (relative folder path browser toggle); shows cached posters/artwork (via artwork cache) for verified/unverified matched metadata, badges (Verified match / Unverified match / Local · unmatched), folder/relative path hints, resume ticks and summary chips; tapping a card plays directly from the stored URI via `PlayerActivity` (`EXTRA_LOCAL_URI`), preserving controls/subtitles/audio and local playback persistence. Each card also has a **Details** action opening an offline details panel (match verification/method, cached overview/series/episode info, saved resume position, folder path, local size, Play button). Network-only items are not presented as locally available.
- External/SD/USB storage mount, eject, unmount and removal broadcasts trigger a background re-index/mapping refresh; revoked SAF permissions mark the folder inaccessible while preserving prior metadata and show a clear error.
- Local playback prefers the mapped local file over Emby streaming when accessible; reports progress through the same offline playback queue and syncs when the correct server/account is online.
- Sync between Emby and Offline: after online sync, library metadata is refreshed, mappings rebuilt, pending playback flushed, locally indexed files preserved even if individual requests fail; Emby never deletes local file index or valid directory grants.

## 9. Synchronization policy & reconciliation

| Data | Primary source | Offline behavior | Conflict rule |
| --- | --- | --- | --- |
| Credentials | Keystore local | Retain securely | Only explicit logout/rejected creds clear |
| Server identity | Emby + saved record | Last known id | Stable id must match before credential use |
| Server endpoint | Discovery + saved config | Try saved endpoint | Update only on verified identity |
| Library metadata | Emby | Cached DB | Failed individual requests keep cache |
| Artwork | Emby | Persistent disk cache | Window LRU cleared on refresh, disk retained; tags version keys |
| Watched status | Emby | Last synced local | Server updates when no pending local state |
| Playback position | Emby | Local latest position | Pending local position overlays stale server until ack |
| Continue Watching | Emby | Cached table + pending locals | Server list replaces non-pending stale rows; pending kept |
| Pending reports | Local DB | Retained | Delete only on 2xx ack |
| Preferences/personalization | Local storage/SharedPreferences | Fully available | Local authoritative |

## 10. Account isolation

- All cached metadata, Continue Watching, playback state, pending reports, local mappings are keyed by `serverId|userId`.
- Local directories/files are device-level, but mappings are account-scoped; playback/account sync uses current runtime/stored account only.
- On logout, runtime session is cleared and UI cached Continue Watching is cleared; next sign-in/adoption reloads the correct account's cache. Background sync verifies stored account/runtime identity before flushing pending operations.
- Artwork cache directories are hashed per account key; `getEmbyImage`/proxy uses active or stored account key only.

## 11. Recovery and migration

- DB schema versioning via `SQLiteOpenHelper`; pre-upgrade backup to `filesDir/backups/`; additive migration hooks ready.
- Corrupt DB: backup copies preserved (`launcher-corrupt-*.db`, original renamed) and recreated only to restore operability; error surfaced in diagnostics.
- Corrupt artwork: magic-byte validation removes bad file, triggers placeholder/refetch.
- Undecryptable/corrupt credentials: no crash; encrypted blob backed up before reset.
- Failed metadata/artwork/playback requests never delete known-good data; stale pending ops remain.
- Existing accounts/settings: `mediaRemote.connection.v2` localStorage and encrypted `emby_session_v1` blob remain compatible; legacy tokens still restore; existing per-item/global preferences untouched.

## 12. Relevant source files

| Area | File |
| --- | --- |
| Startup/session coordinator, IP recovery, auto reconnect | `android/app/src/main/java/com/mediaremote/app/EmbyStartupCoordinator.kt` |
| Encrypted account/credentials | `EmbySessionStore.kt`, `EmbyAuthClient.kt` |
| Encrypted metadata fields | `LocalCipher.kt` |
| SQLite schema | `LauncherDatabase.kt` |
| Repository/cache/playback/offline queries | `LauncherRepository.kt` |
| Persistent artwork cache | `ArtworkStore.kt` |
| Preferences | `LauncherPreferences.kt` |
| Sync/reconciliation & background sync | `EmbySyncEngine.kt`, `LauncherApp.kt`, `PlaybackReporter.kt` |
| Local server loopback detection | `LocalServerDetector.kt` |
| SAF indexer + matching pipeline | `LocalMediaIndexer.kt` |
| Native bridge, artwork proxy/cache, SAF picker, network callback | `MainActivity.kt` |
| Player local/offline playback & reporting | `PlayerActivity.kt` |
| UI (cached Home/Continue Watching, banner, Offline section, settings) | `assets/www/app.js`, `library.js`, `index.html`, `styles.css` |

## 13. Testing and verification status

- Automated Node logic/UI tests (mocked native bridge, deterministic):
  - `tests/RemoteLibraryTests/startup_session.test.js` (7)
  - `tests/RemoteLibraryTests/persistence_offline_engine.test.js` (6 new checks: offline startup cached Home/banner, unavailable Retry, Offline section/matched/unmatched/local playback, Offline Storage settings/SAF actions/diagnostics/local-server status, cached library offline fallback, static architecture checks)
  - Existing suites (`native_auth_player`, `connection_wizard`, `remote_library`, `live_background`, `live_background_ui`, `library_refresh`).
- Build: Kotlin compile + Debug/Release APK build verified locally (offline Gradle).
- Real Emby server verification: local Emby 4.10.2.0 endpoint checks were performed previously for `/System/Info/Public` (200 with stable id), invalid token `/Users/{id}` (401), invalid `AuthenticateByName` (401), logout invalid token (401). No authenticated real-account sync test or physical-device/emulator instrumentation test was possible in this environment because no Android device/emulator is attached; all device-storage/SAF/player/background-job behavior is implemented per platform APIs and covered by deterministic mocked-bridge/static tests, not claimed as hardware-verified.

## 14. Known limitations / assumptions

- Remembered-password silent reauthentication is intentionally not enabled in this standalone port: the 2.0.0 flow retains encrypted tokens/PINs only, not passwords; expired tokens require re-entering the password on the existing sign-in screen (saved profile/server prefilled). The legacy desktop-monorepo Android app did not have this standalone 2.0.0 constraint.
- Whole-database encryption is not used; sensitive user-specific metadata fields are AES-GCM encrypted, while display/query fields (titles, years, types) remain in the private app database.
- The legacy WebView remote-only assets and `MainActivity` remote mode from the 2.0.0 repository were preserved as-is to avoid regressing standalone remote-only behavior; the new offline-first Home/Offline/Offline Storage/library features are implemented in the primary Jetpack Compose 2.0.0 launcher.
- Android scoped storage prevents automatic reading of arbitrary public folders or another server's filesystem; SAF grants or app-private media folders are required for local files. A local Emby server's on-device media directories still need SAF/app-accessible access.
- SAF tree permission revocation is detected on scan/playback; indexed entries are retained until access is restored.
- Matching uses filename/path/episode/title+year heuristics because Emby item IDs are not embedded in local filenames; ambiguous matches remain unmarked.
- Offline playback reports for unmatched `local:*` items are stored locally and not sent to Emby; matched local items use the real Emby item ID and sync when online.
- Automatic reconnect runs while the app process is alive; deferred background sync runs via JobScheduler (~15+ min, network constrained). If the OS kills the job, the persisted job is rescheduled by JobScheduler/next app launch.

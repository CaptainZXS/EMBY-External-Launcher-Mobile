# EMBY External Launcher Joined — Investigation, Security & Remediation Report

Date: 2026-12-27
Repositories: `EMBY-External-Launcher` (Windows Desktop) and `EMBY-External-Launcher Android`.

## Prioritized findings

### FIND-01 — Critical — Android folder registration always failed with "Folder name and reference are required."
- **Platform/component:** Android dashboard (`ServerFlowState.kt`, `ServerSetupScreen.kt`) → `/api/v1/folders` → `StandaloneServerHost.kt`.
- **Evidence / root cause:** after `OpenDocumentTree`, `ServerFlowState.registerFolder()` built `FolderRequest("", uri.toString(), "saf")` with an empty `name`. The server validated `if (body.name.isBlank() || body.reference.isBlank()) throw 400 "Folder name and reference are required."` before deriving the SAF display name. The UI had no name field, so every SAF selection was rejected. The Windows server also rejected blank names, although the Windows picker derived a name client-side.
- **Reproduction:** create a server on Android → open dashboard → Add folder(s) → choose a folder → error banner, no folder registered.
- **Fix:**
  - Client persists the URI permission, resolves `SafFolderStore.displayName()` (with decoded last-path-segment fallback), opens a review dialog with editable display name, and submits `{name, reference, kind:"saf"}`.
  - Server accepts optional `name`, requires `reference` + `kind:"saf"` + persisted read permission, and derives a non-empty name when omitted (`StandaloneServerHost.kt:457-471`).
  - Windows contract aligned: blank name derives from the normalized directory path (`StandaloneServerHost.cs:620-639`).
  - Added `PUT /api/v1/folders/{id}` and dashboard rename UI on both platforms.
- **Regression tests:** Windows acceptance: blank-name folder derives display name; empty/nonexistent/wrong-kind rejected; folder rename works and blank rename rejected. Android contract tests cover `FolderRequest` serialization/blank name and display-name helpers.

### FIND-02 — High — Server creation did not land on Home and used unreliable/incomplete activation.
- **Platform/component:** Windows `ServerSetupViewModel.InitializeAsync()` called `_main.OpenServerDashboard()`; Android `ServerFlowState.initialize()` navigated to the internal management dashboard and never signed the app client in. Windows profile-connect failures were swallowed and still reported success.
- **Affected files:** `ServerSetupViewModel.cs` (old navigation/profile try-catch), `ServerFlowState.kt`, `ServerSetupScreen.kt`, `LauncherActivity.kt`, `LauncherViewModels.kt`.
- **Fix:**
  - Stage One now performs: validate → data directory → schema → administrator/config → engine start → HTTP verification → register saved connection + set active → sign in via existing Emby-compatible client.
  - Windows `RegisterLocalProfileAsync()` now throws on failed sign-in and `InitializeAsync()` calls `_main.OnConnectedAsync(preferHome: true)`, which refreshes Home and navigates to Home.
  - Android adds `connectLocalStandaloneServerForSetup()` (uses existing `EmbyRepository.login`, encrypted session store, profile activation, cache clearing); `ServerFlowState.initialize()` awaits it as its 7th step. When the session becomes Active, `LauncherActivity` closes the setup overlay and the Home scaffold is displayed.
  - Failed post-creation sign-in is surfaced as an error with an "open dashboard" recovery path; no false success.
- **Regression tests:** Android unit suite, compile; Windows WPF view layout test; server acceptance HTTP verification.

### FIND-03 — High — Android "no such table: users" database initialization failure.
- **Root cause (verified in code / schema behavior):** `SQLiteOpenHelper.onCreate/onUpgrade` executed multi-statement SQL scripts via Android `SQLiteDatabase.execSQL()`, which runs only the first statement. Only `server_state` and `user_item_data` were created; `users` and other tables were absent while `schema_version` recorded 1 and 2. `ServerManager.createServer()` then called `database.countUsers()` → `SELECT COUNT(*) FROM users` → `no such table: users`.
- **Fix (in place and verified):** `ServerDatabase.kt` migrations are per-statement lists (`MIGRATION_V1_STATEMENTS`, `MIGRATION_V2_STATEMENTS`, v3 column checks); `onCreate`/`onUpgrade`/`onOpen` repair partial legacy databases and `verifySchema()` checks all required tables before administrator creation. Windows `ServerDatabase.Migrate()` performs the equivalent idempotent base migration + column repair and `VerifySchema()`.
- **Regression tests:** Windows acceptance: fresh schema, administrator creation, partial legacy DB missing `users` repair, v2→v3 upgrade. Android unit tests assert single-statement migrations, all required tables, v3 columns, JSON defaults.

### FIND-04 — High — Android `server.json` saved to wrong directory; restart could not reconnect / offered duplicate creation.
- **Root cause:** `StandaloneServerHost.serverDir()` returned `File(artworkDir().parentFile, "server")` → `<filesDir>/server/server`, while `ServerManager` read `<filesDir>/server/server.json`. On process restart config looked uninitialized despite an existing server/admin.
- **Fix:** `serverDir()` now returns `<filesDir>/server`; `ServerManager` recovers config from legacy location or from SQLite administrator/state (`recoverConfigurationIfNeeded()`), saves config, and `prepareStorage()` re-runs recovery. Windows `ServerManager.RecoverConfigurationIfNeeded()` added for interrupted initialization where admin exists but `server.json` was not persisted.
- **Regression tests:** Windows acceptance includes "interrupted initialization recovers config from administrator"; Android manager recovery covered by unit compile/tests and prior release tests.

### FIND-05 — High security — No brute-force protection on login endpoints.
- **Evidence:** `/api/v1/auth/login` and `/Users/AuthenticateByName` in both hosts verified PBKDF2 hashes without attempt throttling.
- **Fix:** per-username sliding window (10 failed attempts per 60 s); API and Emby login endpoints return `429 TOO_MANY_REQUESTS` while limited; successful login clears the counter; bounded map size. Both hosts updated (`StandaloneServerHost.cs:263-292, 548, 1097`; `StandaloneServerHost.kt:253-276, 389, 405`); HTTP 429 reason added.
- **Regression tests:** Windows acceptance performs 10 failed logins, confirms 11th returns 429, and later successful logins succeed after restart; Emby login continued to pass.

### FIND-06 — High security — Query-string tokens accepted on all API/management endpoints.
- **Evidence:** `ExtractToken` returned `?token=` / `?api_key=` regardless of path, exposing bearer tokens in URLs/proxy logs for management calls.
- **Fix:** both hosts only accept query credentials for media/artwork element paths (`/api/v1/items/{id}/stream|artwork`, `/Videos/...`, `/Audio/...`, `/Items/.../Images|Download|File|stream`); all API/management endpoints require `Authorization`/`X-Emby-Token` headers. `allowsQueryToken` shared helper + tests. Browser/media clients still work.
- **Regression tests:** Windows acceptance: `/api/v1/libraries?token=...` → 401; stream with query token → 200; existing `X-Emby-Token` stream/artwork tests pass. Android unit test verifies helper and `HttpRequest.token()` behavior.

### FIND-07 — Medium security — Initialization race / partially initialized server state.
- **Evidence:** concurrent `/api/v1/setup/initialize` requests could both pass `countUsers()==0`; Windows had no recovery if config save failed after admin creation; Android config could be mutated before save.
- **Fix:** initialization serialized with a lock/semaphore on both hosts; duplicate check includes `config.initialized`; Windows resets `_config.Initialized` on save failure and recovers from SQLite next start; Android recovery in `ServerManager.prepareStorage()`. Creation flow verifies persisted config exists and HTTP public info matches.
- **Regression tests:** Windows acceptance restart/recovery checks and concurrent-safe initialization code; Android `createServer` verification.

### FIND-08 — Medium — Folder display names could not be reviewed/edited before or after registration.
- **Fix:** both dashboards now present a pending-folder review/rename step before registration; folder rows support rename via `PUT /api/v1/folders/{id}`; removal remains supported. Android review dialog shows the SAF URI and editable name; Windows shows path + editable name.
- **Regression tests:** Windows acceptance folder rename/blank-name tests; Android UI compiled with dialog + contract tests.

### FIND-09 — Medium — Server start/restart errors were swallowed on Android dashboard.
- **Evidence:** `ServerFlowState.setRunning/restart` only called `ServerForegroundService.start` and later read `manager.isRunning`; port-bind failures happened in a service thread and were caught silently.
- **Fix:** dashboard now starts/stops `ServerManager` directly on the IO dispatcher (surfacing bind/SocketException messages) while also coordinating the foreground service; `start()`/`stop()` remain synchronized/idempotent.
- **Regression tests:** Android build + unit suite; behavior path audited.

### FIND-10 — Medium — API contract drift between Android and Windows server engines.
- **Evidence:** Windows `POST /libraries/{id}/scan` returned `ScanProgressDto`, Android returned `ScanIdDto`; artwork POST returned `ArtworkJobDto` vs `ArtworkJobIdDto`.
- **Fix:** Android now returns full `ScanProgressDto`/`ArtworkJobDto` matching Windows and the documented contract; clients still deserialize the fields they need.
- **Regression tests:** Android unit suite; Windows acceptance endpoints unchanged/passing.

### FIND-11 — Low/Medium — Stage One collected nonessential fields (server name plus previously removed library fields).
- **Fix:** remaining Stage One pages collect only administrator username/password/confirm, port, local-network-only toggle and data directory; server name defaults to "My Media Server" and is displayed for an existing server. Android/Windows Stage Two dashboard holds folder/library/scan/artwork management.
- **Regression tests:** compile + WPF view layout test + Android build.

### FIND-12 — Low — SAF display-name fallback could return percent-encoded text.
- **Fix:** `SafFolderStore.displayName()` decodes the tree document path segment with `Uri.decode` and falls back safely to "Media folder".

## Security audit summary (verified state after remediation)
- **Passwords:** never stored plaintext; server uses PBKDF2-HMAC-SHA256 (210,000 iterations, per-user random salt) on both engines (`ServerCrypto`), verified by tests.
- **Tokens:** 32 random bytes, base64url; only SHA-256 hash stored in SQLite; expiry enforced; logout revokes token; local dashboard admin token is in-memory and issued server-side via DB (`EnsureLocalAdminToken`), never trusted from UI alone.
- **Endpoint auth:** all `/api/v1` management endpoints and Emby endpoints require a valid token except public info, setup (only while uninitialized, locked), login, and static browser assets. Query-string tokens restricted to media/artwork endpoints.
- **Credential storage:** Windows uses DPAPI-protected credential store (`CredentialBundle`); Android uses Android Keystore AES-256-GCM encrypted session/remembered credential store (`EmbySessionStore`). Profiles in SharedPreferences contain no secrets.
- **Logging:** reviewed server/app logs — no passwords, API keys or tokens are logged; server errors return generic auth errors. Browser uses `sessionStorage` for token; media URLs still need query tokens for `<video>`/`<img>` elements (documented limitation).
- **Network boundary:** default `localNetworkOnly=true` rejects non-LAN/non-loopback clients with `403 NETWORK_RESTRICTED`; LAN clients connect over HTTP (no TLS in standalone server — existing architecture limitation, appropriate for trusted private LAN only; do not expose to public internet).
- **Rate limiting:** added login attempt throttle (FIND-05).
- **Initialization atomicity/recovery:** improved (FIND-07), with tests.

## Tests actually executed
- **Windows server acceptance (`EMBY_TEST_SERVER_ONLY=1`): 76 passed, 0 failed** — fresh DB complete schema, admin creation, partial-DB repair, v2→v3 migration, interrupted-init recovery, server init/restart/persistence, auth, rate limiting, query-token restriction, folder blank-name derivation/validation/rename, multiple libraries/settings, scan/metadata/artwork, Emby compatibility endpoints.
- **Windows WPF layout check (`EMBY_TEST_SERVER_WINDOW=1`): PASS** — ServerSetupView and ServerDashboardView load/lay out with app theme; engine has no Window.
- **Windows Debug publish:** succeeded → `artifacts/debug/EmbyLauncher.App.exe`.
- **Android:** `assembleDebug testDebugUnitTest` succeeded; **268 tests, 0 failures, 13 skipped**.
- **Android debug APK:** `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (24,150,284 bytes, SHA-256 `2D5944D57A8418C8F3D301B19B09F1BB77B95C797640EC0C64C0B7DE83FDC560`).

## Known remaining limitations
- No physical Android device/emulator connected (`adb devices` empty): on-device SAF picker flow, real install, foreground-service lifecycle, restart reconnect and real cross-device Android↔Windows integration could not be executed; these were verified by code paths, unit/contract tests and successful APK build only.
- Cross-platform live integration tests (Android hosting → Windows client and vice versa) not executed for the same reason; both engines share the verified `/api/v1` + Emby contract and Windows acceptance tests exercise the server/client endpoints.
- Windows GUI end-to-end click-through (native folder picker, creation→Home visual check) was validated by compilation, WPF XAML layout loading and backend acceptance, not automated GUI interaction.
- Standalone server serves plain HTTP on LAN; suitable for private/local networks only. No TLS termination built into the server engine.
- Media/artwork element URLs may carry a token query parameter for browser/player compatibility; API endpoints do not.
- Android SAF grants one tree per picker invocation; multiple folders require repeated picks.

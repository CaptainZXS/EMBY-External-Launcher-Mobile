# 07 — Fix Implementation Log

All fixes are evidence-based, preserve existing functionality/architecture, and were built and tested after each batch. Verification commands (project root, JDK 21, Gradle 8.13):
`gradle --offline --no-daemon --max-workers=2 assembleDebug testDebugUnitTest lintDebug`.

## Batch 1 — Lint blockers, Remote Controller navigation, crash guard, Critical/High data & network defects

| Finding IDs | Severity | Fix & affected files | Verification |
| --- | --- | --- | --- |
| LINT-01 | High | Added optional `<uses-feature android:name="android.hardware.camera" required="false" />` in `AndroidManifest.xml`. | lintDebug: 0 errors (was 2). |
| LINT-02 | High | `remote/ui/RemoteQrScannerScreen.kt`: explicit `ContextCompat.checkSelfPermission(CAMERA)` before `openCamera`, dedicated `SecurityException` catch and user-facing error callback; preserved outer try/catch. | lintDebug: 0 MissingPermission errors. |
| UI-01 | High | `remote/ui/RemoteControllerScreen.kt`: replaced single `route` state with `backStack: List<RemoteRoute>`, `push`/`pop` helpers and `BackHandler(enabled = backStack.size > 1)`; QR connect resets stack to `Home`. | Compiles; no unit test for Activity navigation (device unavailable). |
| UI-04 | High | `remote/ui/RemoteControllerActivity.kt` + `RemoteKeyBindingsScreen.kt`: added `LocalRemoteKeyCapture` `AtomicBoolean`; while a key slot is capturing, `onKeyDown` emits and returns `true` so Back can be bound instead of finishing the Activity; `DisposableEffect` clears the flag. | Compiles; runtime capture requires device verification. |
| UI-08 | High | `remote/ui/RemoteControllerScreen.kt`: applied `.navigationBarsPadding()` to the root `Box` after background so all remote sub-screens and toast respect system navigation insets. | Compiles; visual verification pending device. |
| UI-05 | High | `MainActivity.kt:onDestroy`: guarded WebView cleanup with `if (::webView.isInitialized)` so `EXTRA_REMOTE_ONLY` early-finish no longer crashes. | Compiles. |
| A-01 / BUG (Critical) | Critical | `OfflinePlaybackReporter.kt`: return immediately for `itemId.startsWith("local:")` before `recordPlaybackEvent`; `LauncherRepository.pendingPlayback`: exclude `local:%` and `attempts >= 10`; added `discardLocalPendingPlayback()` and invoked from `OfflineSyncEngine.flushPendingPlayback()` to purge legacy poisoned rows. | 197 unit tests pass; build + lint pass. |
| A-03 | High | `OfflineEngineJobService.kt`: call `jobFinished(params, false)` before `schedule(this)` so `getPendingJob(JOB_ID)` no longer sees the executing job and periodic rescheduling works. | Compiles; JobScheduler behavior requires device verification. |
| A-04 | High | `LauncherDatabase.kt:handleCorruption`: call `closeSafe()` before moving files; back up and rename `.db`, `-wal`, `-shm` siblings with matching timestamp to prevent stale WAL replay. | Compiles. |
| A-05 | High | `OfflineSyncEngine.fetchLibraryItems` + `LauncherRepository.pruneStaleLibraryItems`: track full pagination completion (`complete`) before setting `library_sync_complete` and delete stale cached items for that library. | Compiles. |
| A-07 | Medium | `ShortsRepository.kt`: converted all 9 `_state.value = ...` read-modify-write mutations to atomic `_state.update { ... }`. | 197 unit tests pass (incl. ShortsPipelineTest). |
| A-08 | Medium | `ShortsPlaybackController.kt`: `prefetchJobs` → `ConcurrentHashMap`; synchronized `infoCache.containsKey` check. | Compiles; 197 unit tests pass. |
| API-10 / SEC-10 | Medium | `LocalCipher.kt`: delete/recreate Keystore key only on `InvalidKeyException` (incl. `KeyPermanentlyInvalidatedException`), not on generic exceptions; avoids mass metadata loss. | Compiles. |
| API-03 / SEC-03 | High | `EmbyHttpClient.kt` + `EmbyAuthClient.kt`: redirect guard now requires exact scheme+host+port match against the original URL and no `userInfo`; credentials never replayed to another port or downgraded scheme. | Compiles; 197 unit tests pass. |
| API-14 / BUG-08 | Medium | `EmbyHttpClient.kt` + `EmbyAuthClient.kt`: `readLimited` throws `ResponseTooLargeException` mapped to `RESPONSE_TOO_LARGE` with user-facing message instead of silently returning truncated JSON; added messages for `TOO_MANY_REDIRECTS`/`UNSAFE_REDIRECT`. | Compiles; 197 unit tests pass. |
| API-04 / SEC-04 | High | `PlayerActivity.kt`: `trustedMediaUrl()` enforces configured-server origin (scheme/host/port, no userinfo) for absolute `DirectStreamUrl`/`TranscodingUrl`/`DeliveryUrl`; `setAllowCrossProtocolRedirects(false)`. | Compiles; 197 unit tests pass. |

### Batch 1 verification

- First Gradle run failed on a brace mismatch introduced during the `RemoteQrScannerScreen.kt` edit; corrected by closing the outer `try` with a `catch` and rerunning.
- **Final Batch 1 result:** `BUILD SUCCESSFUL`; debug APK produced at `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk`; **197 unit tests passed, 0 failed, 0 errors** (17 suites); **lintDebug 0 errors** (baseline 2 errors).
- Logs: `PROJECT_AUDIT/baseline_unit_tests.log`, `baseline_lint.log`, `verify_batch1.log`.

## Batch 2 — Functional/accessibility high issues & remote pairing/network hardening

| Finding IDs | Severity | Fix & affected files | Verification |
| --- | --- | --- | --- |
| UI-02 / BUG-03 | High | `LauncherActivity.kt`: added global search `EmbyIconButton` (`Icons.Rounded.Search`) in `EmbyTopBar.actions` navigating to `Routes.SEARCH`; updated `EmbyTopBar` KDoc. `SearchScreen` is now reachable. | Compiles; 198 unit tests pass. |
| UI-06 (partial) | High | `ui/design/EmbyComponents.kt`: `EmbyIconButton` default `size` raised from 42.dp to `EmbyDesign.sizes.minTouchTarget` (48.dp). Other screens' smaller explicit sizes remain documented in `08_REMAINING_ISSUES.md`. | Compiles; 198 unit tests pass. |
| UI-03 / BUG-04 | High | `ui/ShortsScreen.kt`: `ShortsPlaylistDialog` scrim moved to a separate `matchParentSize()` sibling with its own dismiss semantics, so TalkBack no longer merges all dialog controls into one node. | Compiles. |
| UI-07 / BUG (no-op buttons) | High | `ui/design/EmbyComponents.kt`: `EmbyChip.onClick` is now nullable and clickable semantics are applied only when non-null; removed no-op `onClick = {}` from `Components.GenreChip`, `OfflineScreens` status chips, and `NavigationBarSettings` disabled chip. | Compiles; 198 unit tests pass. |
| BUG-06 / UI-10 | Medium | `remote/ui/RemotePairingScreen.kt`: added local `embyFormError` shown inside the Emby account sign-in card instead of the distant manual-address card. | Compiles. |
| BUG-07 / UI-09 | Medium | `ui/LibraryScreens.kt` + `LauncherActivity.kt`: added `canNavigateBack` parameter (derived from nested `parentId`), driving both `BackHandler` and `LibraryContextToolbar.showBack` instead of the always-false `state.stack.size > 1` check for NavController destinations. | Compiles; 198 unit tests pass. |
| UI-13 (contrast) | Medium | `ShortsScreen.kt` sort icon alpha 0.35→0.55; `SettingsScreen.kt` logout border → `EmbyDesign.colors.error.copy(alpha = 0.65f)`; `DesignEngine.kt` + `res/values/colors.xml` `textMuted` `#7A8794`→`#8A97A4` (≥4.5:1 on `surfaceHigh`), `DesignEngineTest.kt` updated. | 198 unit tests pass (incl. DesignEngineTest); 0 lint errors. |
| API-07 / SEC-07 | High | `RemoteHttpClient.normalizeBaseUrl` now rejects userinfo, path, query, fragment, whitespace and invalid host characters; `RemotePairingInfo.sanitizeHost` validates QR/manual hosts; `RemotePairingInfo.isLocalNetworkHost` limits targets to loopback/RFC1918/IPv6 ULA/link-local; `RemoteSessionController.connect` enforces both. Added regression test `receiverHostValidationRejectsUserinfoPathsAndPublicHosts`. | 198 unit tests pass (was 197). |
| API-08 / SEC-08 | High | `RemoteSessionController.launchConnection`: fail closed when saved trusted fingerprint conflicts with QR `expectedFingerprint`, or when observed cert conflicts with pairing-info/QR fingerprint; no TOFU prompt on mismatch. | 198 unit tests pass (incl. RemoteReceiverIntegrationTest, RemoteSessionControllerTest). |
| API-09 / SEC-09 | Medium | `RemoteSessionController.launchConnection`: pin only `secureStore.trustedFingerprint(target.connectionKey)` instead of the global union of all fingerprints; removed unused `trustedFingerprints()`. | 198 unit tests pass. |

### Batch 2 verification
`BUILD SUCCESSFUL`; 198 unit tests, 0 failures, 0 errors; lintDebug 0 errors. Log: `PROJECT_AUDIT/verify_batch2.log`.

## Batch 3 — Additional confirmed security, state and accessibility fixes

| Finding IDs | Severity | Fix & affected files | Verification |
| --- | --- | --- | --- |
| API-11 / SEC-11 | Medium | `MainActivity.saveEmbySessionInternal`: validates via `EmbyUrlUtils.normalizeServerUrl` and sets `embySession` only after `embyStore.save(session)` succeeds. | Compiles; 198 unit tests pass. |
| API-12 / SEC-12 | Medium | `SecretStore.keys()` added; `RemoteSecureStore.clearAll()` removes every `remote|conn|*` entry, not just `last_connection_key`. | Compiles; 198 unit tests pass. |
| A-09 | Medium | `OfflineViewModels.kt`: serialized mutating operations with a `Mutex` and switched state assignments to `_state.update`, preventing busy/message clobber from concurrent rescan/add/remove/refresh. | Compiles; 198 unit tests pass. |
| UI-11 (partial) | Medium | `HomeScreen.HomeLoadingSkeleton`: honors `Settings.Global.ANIMATOR_DURATION_SCALE == 0` (system Remove animations) by holding a static placeholder alpha. Other fades remain documented in `08_REMAINING_ISSUES.md`. | Compiles. |
| API-21 / A-15 | Low | `EmbyRepository.getViews`: removed empty dead `offlineCache?.let` block; caching is owned by `OfflineSyncEngine.fetchLibraries`. | Compiles; 198 unit tests pass. |
| UI-16 (partial) | Medium | `CustomizeHomeScreen.ReorderableSectionRow`: added `CustomAccessibilityAction` "Move up"/"Move down" and raised drag handle hit box to `minTouchTarget` (48.dp). | Compiles. |

### Batch 3 & final verification
- `gradle --offline --no-daemon --max-workers=2 assembleDebug testDebugUnitTest lintDebug`: **BUILD SUCCESSFUL**, **198 unit tests passed, 0 failed, 0 errors**, **lintDebug 0 errors** (`PROJECT_AUDIT/verify_batch3.log`).
- `androidbuild.build_app` + `get_apk_path`: **Build succeeded**, APK at `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (24,694,260 bytes).
- No device/emulator connected (`androidbuild.doctor`: 0 devices); app was **not** launched, and no runtime screenshots were captured.

## Batch 4 — Player chrome/navigation, content-first Library, direct playback

| Area / finding | Severity | Fix & affected files | Verification |
| --- | --- | --- | --- |
| Bottom navigation during playback | High | `LauncherActivity.kt`: introduced `isPlayerRoute` for `Routes.SHORTS`/`Routes.HORIZONTAL`; the floating `EmbyFloatingNavBar`, top bar, drawer gestures and bottom-navigation content reserve are removed while any player route is active (`contentBottomInset = 0.dp`), and restored from the route state on exit. `PlayerActivity` is a separate opaque full-screen Activity with no app nav bar. | Debug build succeeded; 201 unit tests pass; lint 0 errors. Runtime gesture/rotation verification requires the manual device pass (no device/emulator attached). |
| In-app back buttons in players | High | `PlayerActivity.kt` + `res/layout/activity_player.xml`: removed the `backBtn` and error-overlay `Close` button and their listeners; existing `onBackPressed()` remains the system back/swipe-back exit (portrait and landscape). `ui/ShortsScreen.kt`: removed the Shorts top-bar Close button, empty-state Close button, landscape top-bar Back arrow and end-page Back buttons; `BackHandler` now always exits to the previous screen in both orientations (playlist-picker `BackHandler` still dismisses the dialog first). | Build succeeded; 201 unit tests pass; lint 0 errors. Device swipe-back/gesture conflict QA pending. |
| Library navigation content-first | High | `LauncherViewModels.kt`: `LibrariesUiState.selectedViewId` + `LibrariesViewModel.selectView()` and default selection via `LibraryInteractionRules.defaultLibraryViewId` (prefers video libraries). `ui/LibraryScreens.kt`: `LibrariesScreen` now embeds the real `LibraryBrowserScreen`/`MusicBrowserScreen` for the selected library with a compact library/folder chips row; folders still push real `library/...&parentId=...` routes and back returns to the content-first library. Existing loading/error/empty/sort/filter/search/paging paths are reused. | Build succeeded; `LibraryInteractionTest` 3 checks pass (201 total). |
| Redundant View button | Medium | `ui/LibraryScreens.kt`: removed the grid/list view-mode toggle `EmbyIconButton` from `LibraryContextToolbar` and its `onToggleView` callback; removed the unused `LibraryViewModel.toggleViewMode()`. Layout mode remains controlled by Settings → Playback → Grid library layout (`preferences.gridView`), and the title gets the reclaimed toolbar space. | Build succeeded; lint 0 errors. |
| Direct video playback | High | New `LibraryInteraction.kt`: pure `LibraryInteractionRules.actionFor()` (folder → browse, playable → play, other → details) and `playbackQueueFor()` (episodes/album tracks keep visible queue). `ui/LibraryScreens.kt`, `ui/HomeScreen.kt`, `ui/SearchScreen.kt` and `LauncherActivity.kt`: tapping a playable media card/list row launches `PlayerActivity` directly with item ID, queue and title; existing PlayerActivity resolution/resume/streaming/reporting/orientation/error handling is unchanged. Long-press on playable cards/list rows opens the existing Details screen (`combinedClickable` in `ui/Components.kt` + `MatteCard` in `ui/design/EmbyComponents.kt`), preserving item information/actions. Folder and non-playable container (Series/Season/Album) navigation is unchanged. | Build succeeded; 201 unit tests pass (new `LibraryInteractionTest`); lint 0 errors. Device playback/queue/long-press QA pending. |

### Batch 4 verification
- `androidbuild.build_app` (debug, module `app`): **Build succeeded**; APK at `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (24,692,446 bytes, SHA-256 `FAC90408CECEA100C781F16DCD9753771EC5A911CFB8D0270DB3D6E0C7D876DC`).
- `androidbuild.test_app` (debug): **201 total, 201 passed, 0 failed, 0 skipped** (18 suites; +3 new `LibraryInteractionTest` cases).
- `androidbuild.lint` (debug): **Lint passed**, **0 errors** (186 warnings, 7 hints).
- Re-ran the full build/test/lint cycle after a final layout-hardening edit to the content-first library wrapper; all checks clean.
- Device/emulator: `androidbuild.doctor` reported **0 connected devices**, so the app was **not** installed/launched and no runtime screenshots were taken. Interactive verification list is recorded in `PROJECT_AUDIT/08_REMAINING_ISSUES.md`.

## Batch 5 — Android ↔ PC Remote connection & QR pairing

Audited against `ANDROID_IMPLEMENTATION.md`, `remote-protocol.json`, the real desktop `EmbyRemoteServer.cs`/`RemoteViewModel.cs`, and tested against the real receiver harness built from `EmbyLauncher.Core` (not mocked responses).

| Root cause | Fix & affected files | Verification |
| --- | --- | --- |
| Real desktop QR payload is indented PascalCase JSON; `{}`/incomplete payloads were accepted, URL-derived host/port/scheme/tls were not inferred, PIN validity was unchecked. | `remote/data/RemoteJson.kt`, `remote/domain/RemoteProtocol.kt`: strict case-insensitive parser for direct QR and `/api/pairing-info` envelope, URL fallback for host/port/scheme/TLS, explicit port validation, `validationError()` for service/host/local-network/port/PIN. | 32 remote tests + 213 total pass; actual desktop pairing payload parsed; actual QRCoder QR PNG decoded by ZXing path. |
| Camera2 scanner used maximum (12MP) YUV size, updated Compose state off main thread, stopped permanently after first invalid QR, no permission resume/retry, potential TextureView lifecycle race. | `remote/ui/RemoteQrScannerScreen.kt`, new `remote/data/RemoteQrDecoder.kt`: bounded 720p-class resolution, throttled Y-plane decode with main-thread callbacks, continuous rescan after invalid codes with cooldown, permission resume + settings button, camera retry, deterministic remembered TextureView, AF mode selection, clean surface/reader/camera/surface release. | QR decoder unit tests + actual desktop QRCoder PNG decode; build/lint pass. Hardware camera scan requires device QA (`REM-26`). |
| Manual pairing could not parse `host:port`, uppercase schemes or IPv6; no TLS switch for LAN receivers; PIN not validated as 8 digits; connection screen still showed UDP discovery and Emby login. | New `remote/domain/RemoteAddress.kt`; `remote/ui/RemotePairingScreen.kt`: focused QR + manual address/port/8-digit PIN + TLS switch + saved-session reconnect; removed discovery/Emby flows from connection screen. | `RemoteAddressParser` tests + real manual PIN connect/reconnect test against receiver; 213 tests pass. |
| Pinned TLS client still enforced SAN hostname checks; saved TLS metadata lost on token save; TLS trusted-certificate change left no path to accept new scanned QR fingerprint. | `remote/data/RemoteHttpClient.kt` (fingerprint-pinned hostname verifier), `remote/controller/RemoteSessionController.kt` (full connection metadata persistence, TOFU re-verification for changed QR fingerprint). | Real TLS receiver tests (TOFU prompt, pinned WSS, QR fingerprint, reconnect) pass; actual receiver cert fingerprint verified. |
| Failed initial connects retried silently; handshake events processed twice; auth-modes-disabled PIN still sent; clean server close/ping failure left stale CONNECTED; PIN sessions had no saved reconnect metadata; rate-limit auto-retried. | `remote/data/RemoteWebSocketTransport.kt` (fail-fast open with failure detail, stale-socket generation guard, close event), `remote/controller/RemoteSessionController.kt` (single-consumer handshake events, clear NETWORK_ERROR/unsupported PIN errors, allowed-auth selection, reconnect vs initial failure policy, PIN/token metadata persistence, proper close detection), `remote/domain/RemoteProtocol.kt` (prefer server error text). | Real bad-PIN, unreachable-port, wrong-public-address, command/mouse delivery, TLS TOFU and disconnect/reconnect tests pass; receiver log confirms `KEY`/`MOUSE`/`RELEASE_ALL` handling. |

### Batch 5 verification (repeated cycles)
- `androidbuild.build_app` debug: **succeeded**; APK `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk` (24,692,446 bytes; SHA-256 `1BED0209CF67059CA63F196836DE5A0DF70653A36397FF93F8FE756F4C4F827C`).
- `androidbuild.test_app` full suite: **213 total, 213 passed, 0 failed**; remote suite run 3 times: **36 passed** each time.
- `androidbuild.lint` debug: **passed, 0 errors** (187 warnings, 7 hints).
- Real receiver tests: actual desktop Core receiver harness on ports 18765 (plain) and 18766 (TLS), actual `/api/pairing-info` payload, bad PIN, manual PIN via parser, wrong/unreachable address, TLS TOFU/fingerprint, QR-payload connect, command + mouse delivery and disconnect/reconnect; receiver log confirmed dispatches. Actual QRCoder-generated desktop QR PNG (615-byte PascalCase pairing JSON) decoded successfully with the same ZXing decoder path.
- Actual desktop WPF app was not opened; receiver harness instantiates the real `EmbyRemoteServer` Core implementation. No Android device/emulator attached, so camera hardware scanning and touch UI need device QA (`REM-26`).

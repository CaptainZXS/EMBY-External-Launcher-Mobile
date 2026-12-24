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

# 05 — Bugs, Errors & Build Problems

Severity and source evidence for confirmed defects. Runtime crash paths are marked *code-path confirmed* where no device was available to reproduce interactively.

## Build & lint (baseline, before fixes)

| ID | Severity | Symptom | Evidence | Root cause & recommended correction |
| --- | --- | --- | --- | --- |
| LINT-01 | High | `lintDebug` fails (2 errors, 185 warnings, 7 hints) | `PROJECT_AUDIT/baseline_lint.log`, `app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt:211` | `AndroidManifest.xml:6` declares `CAMERA` without `<uses-feature android:name="android.hardware.camera" required="false">` (`PermissionImpliesUnsupportedChromeOsHardware`). Add the optional feature tag. |
| LINT-02 | High | `lintDebug` fails | `lint-results-debug.txt:1` | `remote/ui/RemoteQrScannerScreen.kt:254` calls `manager.openCamera(...)` without explicit `checkSelfPermission` or `SecurityException` catch (`MissingPermission`); can crash on permission revocation. Check permission immediately before opening and handle `SecurityException`. |

Baseline `testDebugUnitTest`: **197 passed, 0 failed** (17 suites). `androidbuild.build_app`: **successful**.

## Confirmed runtime / logic defects

| ID | Severity | Affected | Evidence | Root cause / reproduction / correction |
| --- | --- | --- | --- | --- |
| BUG-01 | High | Remote Controller back navigation | `RemoteControllerScreen.kt:94,120-162`, `RemoteControllerActivity.kt:43-46` | Single `mutableStateOf<RemoteRoute>` + no `BackHandler`; Back exits Activity from Settings/KeyBindings/Pairing/QR. Use a route stack with `BackHandler`. |
| BUG-02 | High | Key-binding capture | `RemoteControllerActivity.kt:43-46`, `RemoteKeyBindingsScreen.kt:73-85` | `onKeyDown` emits then returns `super`, so Back finishes Activity. Consume captured key when capture is active. |
| BUG-03 | High | Search feature | `LauncherActivity.kt:146,828-833,942`, `EmbyComponents.kt:576-579` | `Routes.SEARCH` is never navigated to; `SearchScreen`/`SearchViewModel` unreachable. Add top-bar search entry point. |
| BUG-04 | High | Playlist dialog TalkBack | `ShortsScreen.kt:2176-2185` | `.clickable` on full-screen parent sets `mergeDescendants=true`, collapsing all dialog controls into one node. Separate scrim dismiss click from dialog card. |
| BUG-05 | High | Legacy `MainActivity` crash | `MainActivity.kt:839-846,1245-1255` | `EXTRA_REMOTE_ONLY` calls `finish()` before `lateinit webView` initialized; `onDestroy` unconditionally calls `webView.removeJavascriptInterface` → `UninitializedPropertyAccessException`. Guard with `::webView.isInitialized`. |
| BUG-06 | Medium | Remote Emby sign-in errors | `RemotePairingScreen.kt:195,220-283` | `formError` rendered only in manual-address card, not in expanded Emby sign-in card. Show local error inside sign-in card. |
| BUG-07 | Medium | Nested library back controls | `LibraryScreens.kt:400-422,618-629`, `LauncherActivity.kt:887-896` | `state.stack.size > 1` always false for nested NavController destinations (fresh VM, stack=1); dead `BackHandler` and toolbar back arrow. Pass `canNavigateBack` from NavController. |
| BUG-08 | Medium | Response truncation | `EmbyHttpClient.kt:183-195`, `EmbyAuthClient.kt:328-340` | Exceeding 8 MiB/2 MiB caps breaks stream and returns partial JSON; parsing fails or yields inconsistent data. Emit explicit `RESPONSE_TOO_LARGE`. |
| BUG-09 | Medium | 403 expiry mismatch | `EmbyRepository.kt:496-508,1847-1851`, `EmbyModels.kt:16`, `EmbyAuthClient.kt:158-161` | Restore deletes token on 403; normal calls treat only 401 as unauthorized, so 403 serves offline cache. Unify 401/403 policy. |
| BUG-10 | Medium | LocalCipher key destruction | `LocalCipher.kt:28-47,83-88` | Any encrypt exception deletes Keystore key → all previously encrypted metadata fields become undecryptable (`decrypt` returns null). Restrict key recreation to provable invalidation. |
| BUG-11 | Medium | Dead offline cache block | `EmbyRepository.kt:908-920` | `offlineCache?.let { ... }` empty comment; views never cached on first load. Call cache save or remove dead code. |
| BUG-12 | Low | Redirect error message / search `..` | `EmbyHttpClient.kt:162-181`, `MainActivity.kt:563-615` | `TOO_MANY_REDIRECTS` has no user-facing explanation; `isSafePath` rejects `..` in search terms and allows `#`/query in path. |

## Suspected / unverified problems (require device or live server)

- Runtime overlap/clipping on 320dp, 3-button navigation, cutout and foldable displays (UI-08, UI-14).
- TalkBack traversal behavior on Shorts playlist dialog and nested clickable Offline rows (UI-03, UI-19).
- Actual Emby server compatibility for `/HomeSections`, `/Items/Filters`, `/PlaybackInfo` responses (no live server).
- Media3 resource cleanup and playback progress reporting under process death (no instrumented tests / device run).

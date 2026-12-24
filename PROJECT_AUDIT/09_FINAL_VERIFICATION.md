# 09 — Final Verification & Audit Conclusion

**Date:** 2026-12-24
**Scope:** full source/build/test/lint audit + three batches of verified fixes
**Workspace:** `PROJECT_AUDIT/` (00–09 + build/lint logs)

## Overall application health

**Moderate — functional core with significant security/protocol debt.** The app compiles cleanly,
ships 198 passing unit tests and now passes Android Lint with **0 errors** (baseline: 2 errors).
The single-module architecture is coherent for its size, `EmbyDesign` is a genuine single source of
visual truth where adopted, session persistence/encryption and offline-first caching are
substantial, and the remote command whitelist/rate limiting is well implemented. However, token
binding to unauthenticated server identity, LAN cleartext defaults, remote pairing-PIN exposure,
and several playback/offline queue defects remain for backend/protocol-level follow-up (see `08`).

## Backend / API integration status

- **Inventory:** 20+ Emby REST endpoints, UDP 7359 discovery + loopback detection, playback
  reporting, offline sync, and the Windows remote receiver HTTP/WebSocket protocol — traced in `02`.
- **Fixed:** same-origin redirect guard in `EmbyHttpClient`/`EmbyAuthClient` (credentials no longer
  replayed to another port/scheme); explicit `RESPONSE_TOO_LARGE` instead of truncated JSON;
  ExoPlayer media/subtitle absolute URLs restricted to configured server origin with cross-protocol
  redirects disabled; local/offline playback permanently excluded from the pending Emby report queue
  with legacy poisoned rows purged and retry attempts capped at 10; remote receiver host validation
  (no userinfo/path/query, private/loopback only), TOFU fail-closed on fingerprint conflicts,
  per-receiver TLS pinning, and full secret cleanup on remote logout.
- **Remaining:** unauthenticated server identity binding (REM-01), cleartext LAN defaults (REM-02),
  PIN in unauthenticated `/api/pairing-info` requiring receiver protocol change (REM-03),
  cleartext LAN credential auth (REM-04), Media3 same-protocol redirect header scoping (REM-05),
  Shorts playback report session identity (REM-06), and duplicated player HTTP stack (REM-07).

## Frontend / UI/UX status

- **Fixed:** baseline lint blockers (optional camera feature + permission-guarded `openCamera`);
  Remote Controller back stack with `BackHandler` and Back-key capture consumption; remote
  navigation-bar insets; legacy `MainActivity.onDestroy` crash guard; global Search entry point;
  Shorts playlist dialog TalkBack semantics; dead `Role.Button` chips removed; nested library
  contextual back controls; Emby sign-in error shown in the correct card; contrast improvements
  (sort icon alpha, logout border, `textMuted` token + XML color); shared `EmbyIconButton` 48.dp
  default; reduce-motion handling for Home skeleton; TalkBack move up/down actions on Customize Home.
- **Remaining:** other sub-48dp controls, broader animation/token cleanup, responsive overflow and
  cutout verification, Shorts immersive nav bar, offline row semantics, Settings section navigation
  (REM-16..REM-20) — all requiring device visual/TalkBack QA.

## Confirmed issues discovered (summary)

| Category | Count | Highlights |
| --- | --- | --- |
| Lint / build | 2 | `CAMERA` feature tag missing; `MissingPermission` on `openCamera` |
| Critical | 1 | Local playback queue poisoning (`A-01`) |
| High | 20+ | Spoofable token identity, cleartext traffic, redirect/PIN leaks, Shorts reports, job one-shot reschedule, DB/WAL corruption recovery, cache truncation, Remote Controller back stack, dead Search, TalkBack dialog merge, touch targets, insets |
| Medium / Low | 40+ | Contrast, state races, retry caps, dead code, responsiveness, protocol gaps |

## Issues successfully fixed

35 finding entries across 3 batches, documented with affected files and verification in
`07_FIX_IMPLEMENTATION_LOG.md`. All Critical/High items that could be corrected safely without
backend protocol changes, product decisions, or high-risk playback rewrites were implemented.

## Build & test results

| Check | Baseline | Final | Evidence |
| --- | --- | --- | --- |
| `gradle --offline --no-daemon --max-workers=2 assembleDebug` | success | **success** | `final_verification.log` |
| `gradle --offline --no-daemon --max-workers=2 testDebugUnitTest` | 197 passed, 0 failed | **198 passed, 0 failed, 0 errors** (17 suites; +1 new host-validation test) | `final_verification.log`, `app/build/test-results/testDebugUnitTest/` |
| `gradle --no-daemon --max-workers=2 lintDebug` | **FAILED: 2 errors**, 185 warnings, 7 hints | **BUILD SUCCESSFUL: 0 errors** | `baseline_lint.log`, `final_verification.log`, `lint-results-debug.txt` |
| `androidbuild.build_app` / `get_apk_path` | success | **success** | MCP `@asjackson/androidbuild-mcp@0.1.1` |
| Instrumented tests / device screenshots | none (`androidTest` sources absent; 0 devices) | **not executed** (no authorized device) | `androidbuild.doctor`: 0 connected devices |
| App launch | — | **not launched** (per instruction) | APK generation only |

**Debug APK:** `app/build/outputs/apk/debug/EMBY-External-Launcher-debug.apk`
(24,694,260 bytes; SHA-256 `3DBE67787D6409A85047A9556CE7341884A014BD8A869503660C47A90C322C8A`)

## Remaining risks and technical debt

See `08_REMAINING_ISSUES.md` (REM-01..REM-24). Highest priorities:
1. REM-01/02 — bind Emby tokens to TLS certificate identity and prefer HTTPS / warn on HTTP.
2. REM-03/04 — update receiver protocol + TLS requirement so PIN/password never cross unverified links.
3. REM-06/07 — unify playback reporting and PlayerActivity HTTP/resolver onto one cancellable path.
4. REM-13/14 — complete offline pagination/mapping uniqueness and `ShortsIndexStore` migrations.
5. Device visual QA on compact phones, 3-button nav, cutout/foldable and landscape displays; no
   runtime verification was possible in this environment.

## Audit conclusion

Static audit and three iterative fix/verify cycles completed. The build, all 198 unit tests, and
Android Lint (0 errors) are clean, and the debug APK was regenerated. Runtime/device verification
and backend protocol changes remain for manual follow-up; no unexecuted test or visual check is
reported as passed.

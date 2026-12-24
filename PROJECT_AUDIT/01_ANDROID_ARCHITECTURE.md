# 01 — Android Architecture Audit

## Structure & build configuration

Single Gradle module `:app` (`app/build.gradle.kts:32-95`, `settings.gradle.kts`):
- `namespace = com.mediaremote.app`, `applicationId = com.mediaremote.app`, `minSdk = 24`, `targetSdk = 34`, `compileSdk = 36`, Java/Kotlin JVM target 17, Compose compiler extension 1.5.8 with Kotlin 1.9.22, AGP 8.11.0, Gradle 8.13.
- Release signing reads `keystore.properties` or `EMBY_RELEASE_*` env vars (`app/build.gradle.kts:9-30,52-62`); no secrets committed.
- Dependencies (`app/build.gradle.kts:111-141`): Compose BOM 2024.02.02, Material 3, Navigation Compose 2.7.7, lifecycle-runtime-compose 2.7.0, coroutines 1.7.3, Coil 2.6.0, Media3 ExoPlayer/HLS/UI 1.7.1, Gson 2.11.0, OkHttp 4.12.0, ZXing core 3.5.3, JUnit 4.13.2 + org.json + coroutines-test. No Hilt/DI framework, no Room (custom SQLite via `android.database.sqlite`), no Retrofit (custom `HttpURLConnection` clients), no WorkManager (JobScheduler).
- APK outputs renamed in `androidComponents` hook (`app/build.gradle.kts:97-109`): `EMBY-External-Launcher-debug.apk` / `EMBY-External-Launcher-release.apk` (or `-unsigned`).

## Components & manifest

`app/src/main/AndroidManifest.xml`:
- Application `EmbyLauncherApp`, `allowBackup=false`, `supportsRtl=true`, `usesCleartextTraffic=true` (`:20`, no `networkSecurityConfig` — see F-01).
- Activity `LauncherActivity` exported with two `MAIN/LAUNCHER` aliases for runtime app-icon switching (`:27-63`); `PlayerActivity`, `MainActivity` (legacy WebView Remote), `remote.ui.RemoteControllerActivity` all `exported=false`; `OfflineEngineJobService` guarded by `BIND_JOB_SERVICE` (`:90-93`).
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` (`:6`, missing `<uses-feature>` — AUD-LINT-01), `VIBRATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`.

## Layering

```
UI / Compose  →  ViewModels (LauncherViewModels, ShortsViewModel, OfflineViewModels,
                             RemoteControllerViewModel, NavigationViewModel)
              →  Repositories (EmbyRepository, LauncherRepository, ShortsRepository,
                               OfflineCacheProvider, RemoteSessionController)
              →  Data sources / stores (EmbyHttpClient, EmbyAuthClient, DiscoveryClient,
                                        LauncherDatabase, ArtworkStore, EmbySessionStore,
                                        LocalCipher, RemoteHttpClient, RemoteWebSocketTransport)
```

- `EmbyLauncherApp.kt:43-...` constructs `AppContainer` (manual DI) and exposes `RemoteSessionController` app-wide; `EmbyLauncherApp` also restores sessions and schedules background sync.
- `LauncherActivity.kt:200-919` holds the Compose root, session state (`collectAsStateWithLifecycle`), `NavHost` with routes `HOME`, `LIBRARIES`, `SETTINGS`, `OFFLINE`, `CUSTOMIZE_HOME`, `SEARCH`, `SHORTS`, `HORIZONTAL`, `library/{viewId}`, `details/{itemId}`, plus dynamic `NavCustomization.kt` bottom bar slots and `EmbyInsets`/`LocalEmbyContentBottomInset`.
- Three UI stacks coexist: Jetpack Compose launcher, XML/View-based `PlayerActivity` (`res/layout/activity_player.xml`), and WebView `MainActivity` (`assets/www/*`) whose legacy remote bridge is now largely unreachable (`MainActivity.kt:839-846`, `LauncherActivity` never starts it; native Compose Remote controller is used instead).

## Architecture observations

| ID | Severity | Area | Evidence | Assessment |
| --- | --- | --- | --- | --- |
| A-01 | Medium | Monolithic layering | `EmbyRepository.kt` (1870 lines), `LauncherViewModels.kt` (1723), `LauncherActivity.kt` (919), `PlayerActivity.kt` (1742), `ShortsScreen.kt` (2532) | Single-module manual DI with very large classes; UI imports `org.json`/URL building in multiple Activities (`MainActivity`, `PlayerActivity`) bypassing `EmbyHttpClient`. High regression risk; no rewrite attempted. |
| A-02 | Low | Duplicate HTTP stacks | `EmbyHttpClient.kt`, `EmbyAuthClient.kt`, `MainActivity.performEmbyRequest:563-615`, `PlayerActivity.embyJson:808-844`, `remote/data/RemoteHttpClient.kt` | Five HTTP paths with different redirect, timeout and header semantics; confirmed divergence in F-03, F-18. |
| A-03 | Low | Deprecated/legacy UI paths | `ui/Components.kt` (702 lines) legacy wrapper alongside `ui/design/EmbyComponents.kt`; `MainActivity` WebView bridge | Kept for compatibility; do not remove without auditing all callers. |
| A-04 | Medium | Build/lint quality | `PROJECT_AUDIT/baseline_lint.log` | Baseline lint fails with 2 errors, 185 warnings, 7 hints (see `05_BUGS_AND_ERRORS.md`). |
| A-05 | Low | Test coverage | 17 unit-test suites, 197 tests; no `androidTest` instrumentation sources | Unit tests cover pure logic (URL utils, design tokens, nav customization, repository parsing, shorts pipelines, remote protocol); Activities/Compose UI/XML player have no automated UI tests; runtime behavior on device unverified. |

## Lifecycle & state discipline (verified controls)

- `LauncherActivity.kt:200,624` and other Compose roots use `collectAsStateWithLifecycle`.
- `EmbyDesign` (`ui/theme/DesignEngine.kt`) is the single visual token source; `ui/design/EmbyComponents.kt` provides shared components.
- `OfflineEngineJobService` is the only service; no exported broadcast receivers; no content providers.

Detailed per-subsystem findings continue in `02`–`06`.

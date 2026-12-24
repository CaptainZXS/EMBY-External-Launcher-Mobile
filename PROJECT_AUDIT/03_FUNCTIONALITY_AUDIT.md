# 03 — Functionality Audit (screen-by-screen / feature-by-feature)

Status legend: **Verified in source** = code path traced; **Unverified at runtime** = no device/live Emby server available, so behavior depends on backend responses not exercised here.

## Screen & feature matrix

| Screen / feature | Entry point | Data path | Status / evidence |
| --- | --- | --- | --- |
| Login / server selection (`AuthScreen.kt`) | `LauncherActivity` when no active session | `DiscoveryClient` UDP 7359 → `EmbyAuthClient.preflight`/`authenticate` → `EmbySessionStore` | Verified in source. Security gaps API-01/02/16/17; error mapping 403 `FORBIDDEN_USER` (`EmbyAuthClient.kt:158-161`). |
| Offline / reconnect (`OfflineScreens.kt`) | session restore failure | `LauncherRepository` + `OfflineCacheProvider` + `OfflineSyncEngine` | Verified in source. `getViews()` empty offline-cache block (API-21). |
| Home (`HomeScreen.kt`) | `Routes.HOME` | `LauncherViewModels.HomeViewModel` → `EmbyRepository.loadHome` → offline cache fallback | Verified in source. Infinite skeleton pulse ignores reduce-motion (UI-11); meta pill row overflow risk (UI-14). |
| Libraries / folders (`LibraryScreens.kt`) | bottom nav → `Routes.LIBRARIES`, `Routes.LIBRARY_PATTERN` | `LibraryViewModel` → `/Users/{id}/Views`, `/Items` | Nested folder uses fresh VM with `stack.size == 1`, so contextual back button/dead BackHandler never activate (UI-09). |
| Details (`DetailsScreen.kt`) | `Routes.DETAILS_PATTERN` | `DetailsViewModel` → `/Items/{id}`, `/Seasons`, `/Episodes`, `/Similar` | Genre chips are dead `Role.Button` no-ops (UI-07); 300dp fixed hero (UI-14). |
| Search (`SearchScreen.kt`) | **none** | `SearchViewModel` → `/Items` | **Dead feature:** `Routes.SEARCH` has a `composable` (`LauncherActivity.kt:828-833`) but no navigation call anywhere (UI-02). |
| Shorts / Horizontal (`ShortsScreen.kt`) | bottom nav `SHORTS` / `HORIZONTAL` | `ShortsViewModel`, `ShortsRepository`, `ShortsScanner`, `ShortsPlaybackController` | Landscape "Add to Playlist" dialog semantics collapse TalkBack tree (UI-03); reduce-motion ignored; ~40 inline color literals; sort icon contrast 2.63:1. |
| Settings (`SettingsScreen.kt`) | bottom nav `SETTINGS` | `AppPreferences`, `LauncherRepository`, `SessionStore`, `NavCustomization`, `ShortsSettings` | Single 1100+ line scroll column (UI-20); destructive border contrast 1.44:1 (UI-13); dead chips (UI-07). |
| Customize Navigation (`NavigationBarSettings.kt`) | Settings | `NavCustomization` (`nav_layout_v1` SharedPreferences) | Verified; TalkBack custom move actions present. Disabled `"x / 5 shown"` chip still exposes no-op button (UI-07). |
| Customize Home (`CustomizeHomeScreen.kt`) | Settings | `HomeCustomization` | Drag reorder has no accessibility move alternative (UI-16); 44dp drag handle (UI-06). |
| Customize Offline Storage (`OfflineScreens.kt`) | Settings → Offline Storage | `LocalMediaIndexer`, SAF `ACTION_OPEN_DOCUMENT_TREE` | Dead status chips (UI-07); nested clickable row/misleading details chip (UI-19); non-scrolling chip row (UI-14). |
| Native Player (`PlayerActivity.kt`, `activity_player.xml`) | playback intents | `PlaybackResolver`, `EmbyHttpClient`, Media3 ExoPlayer, `OfflinePlaybackReporter` | Token leak on absolute/cross-origin media URLs (API-04); missing TalkBack button roles on XML `TextView` buttons (UI-18); 320dp third control row ≈334dp (UI-14). |
| WebView Remote (`MainActivity.kt`, `assets/www/*`) | **not started anywhere** | legacy JS bridge + Emby REST | Dead shell; `onDestroy()` crashes when started with `EXTRA_REMOTE_ONLY` (UI-05); JS session injection (API-11). |
| Native Remote Controller (`remote/ui/*`) | sidebar Remote entry / shortcut | `RemoteSessionController`, `RemoteHttpClient`, `RemoteWebSocketTransport`, `RemoteJson` | No back stack → system Back exits Activity from every sub-screen (UI-01); Back key capture finishes Activity (UI-04); bottom nav insets ignored (UI-08); Emby sign-in errors shown off-screen (UI-10); security gaps API-05..09/12/13. |
| Offline engine / background sync | session activation / `JobScheduler` | `OfflineSyncEngine`, `OfflineEngineJobService`, `LauncherDatabase`, `ArtworkStore` | Verified in source. See `08_REMAINING_ISSUES.md` for runtime verification limitations. |
| App icon style | Settings | `AppIconStyle`, `PackageManager` aliases | Verified by `AppIconStyleTest`. |

## Confirmed functional defects (prioritized)

- **UI-01 · High** — Remote Controller has no back stack; system Back finishes the Activity from Touchpad/Settings/KeyBindings/Pairing/QR Scanner (`RemoteControllerScreen.kt:94,120-162`, `RemoteControllerActivity.kt:43-46`).
- **UI-02 · High** — `SearchScreen` unreachable (`LauncherActivity.kt:146,828-833,942`, `EmbyComponents.kt:576-579`).
- **UI-03 · High** — Playlist dialog merges all TalkBack nodes into "Dismiss playlist picker" (`ShortsScreen.kt:2176-2185`).
- **UI-04 · High** — Physical Back key capture finishes Remote Controller instead of binding (`RemoteControllerActivity.kt:43-46`, `RemoteKeyBindingsScreen.kt:73-85`).
- **UI-05 · High** — `MainActivity.onDestroy()` crashes on `EXTRA_REMOTE_ONLY` via uninitialized `lateinit webView` (`MainActivity.kt:839-846,1245-1255`), though legacy shell is currently unreachable.
- **UI-07 · High** — Dead clickable `EmbyChip` no-ops expose `Role.Button` (`Components.kt:690-697`, `OfflineScreens.kt:89-91`, `NavigationBarSettings.kt:160-165`).
- **UI-09 · Medium** — Nested library contextual back button and `BackHandler` dead due to `state.stack.size > 1` gate (`LibraryScreens.kt:400-422,618-629`).
- **UI-10 · Medium** — Emby sign-in validation error rendered in other card (`RemotePairingScreen.kt:195,220-283`).

## Unverified assumptions

- Actual Emby server responses (auth, `/HomeSections`, `/PlaybackInfo`, `/Items/Filters`, playback reporting) were not exercised against a live server.
- Runtime layout clipping on 320dp/cutout/foldable displays and TalkBack behavior were not verified on a device (`androidbuild.doctor`: 0 connected devices).

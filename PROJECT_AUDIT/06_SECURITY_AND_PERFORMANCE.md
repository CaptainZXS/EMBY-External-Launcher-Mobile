# 06 — Security & Performance Audit

## Security posture

### Verified controls
- `EmbySessionStore.kt:52-132`: Keystore AES-256-GCM with per-entry AAD; exact-token checks prevent stale 401/logout resurrection (`EmbyRepository.kt:1693-1712,1856-1872`).
- `AndroidManifest.xml`: no exported services/receivers/providers; only `MAIN/LAUNCHER` aliases exported; `OfflineEngineJobService` guarded by `BIND_JOB_SERVICE`; `allowBackup=false`.
- `RemoteSessionController.kt:604-661` + `RemoteRateLimiter.kt`: canonical command whitelist + receiver catalog check + local rate limiting (45/30 general, 240/180 mouse) consistent with `remote-protocol.json:94,167`; held-mouse release on disconnect/background (`:668-674,723-725`).
- `RemoteJson.kt:228-284`: null-safe Gson decoding; `EmbyModels.kt:763-794`: defensive `org.json` helpers.
- `MainActivity.kt`: `allowFileAccess=false`, `allowContentAccess=false`, `MIXED_CONTENT_NEVER_ALLOW`, WebView debugging gated on `debuggable`.

### Confirmed vulnerabilities / risks

| ID | Severity | Finding | Evidence | Correction |
| --- | --- | --- | --- | --- |
| SEC-01 | Critical (code path) | Token sent to spoofable server identity (`Id` string from unauthenticated `/System/Info/Public`, no TLS binding) | `EmbyRepository.kt:410-430,445-467,538-658`, `EmbyAuthClient.kt:96-110` | Bind identity to TLS cert fingerprint; require HTTPS + user acceptance for token-bearing requests. |
| SEC-02 | High | Global cleartext traffic + `http://` default for passwords/tokens | `AndroidManifest.xml:20`, `EmbyUrlUtils.kt:15-20`, `EmbyAuthClient.kt:374-392` | Add `networkSecurityConfig` restricting cleartext to private/loopback; prefer HTTPS; warn on HTTP. |
| SEC-03 | High | Token replayed on same-host, arbitrary-port redirects | `EmbyHttpClient.kt:97,120-133`, `EmbyAuthClient.kt:253,271-289`, `MainActivity.kt:1029,1042-1055` | Require exact scheme+host+port match and strip credentials on redirect. |
| SEC-04 | High | ExoPlayer leaks `X-Emby-Token` to arbitrary absolute/redirect media hosts; HTTPS→HTTP downgrade allowed | `PlayerActivity.kt:404-419,714-774`, `EmbyModels.kt:669-672`, `PlaybackResolver.kt:66-108,141-146` | Enforce configured-origin allowlist for media URLs and redirects; scope token header. |
| SEC-05 | High | Remote pairing PIN fetched over accept-all-cert TLS (`inspectionClient`) | `RemoteHttpClient.kt:53-55,61,73-92,232-241`, `remote-protocol.json:17,47,56` | Remove PIN from unverified pairing-info or require out-of-band fingerprint verification first. |
| SEC-06 | High | Cleartext PIN/password/token on non-loopback LAN; spoofed UDP discovery controls `tls=false` | `RemoteSessionController.kt:99-115,213-232,380-398`, `RemoteDiscoveryDataSource.kt:39` | Reject public hosts; require `wss://` + TOFU for non-loopback; refuse credential auth over cleartext LAN. |
| SEC-07 | High | Unvalidated QR/manual host (`userinfo@host`, `host:port/path`) enables credential exfiltration | `RemotePairingScreen.kt:202-213,265-273`, `RemoteJson.kt:99-132`, `RemoteProtocol.kt:194-207` | Strict host parser + private/loopback scope validation. |
| SEC-08 | High | TOFU bypass on QR/observed/pairing-info fingerprint mismatch | `RemoteSessionController.kt:258-300,586-595`, `RemoteHttpClient.kt:93-123` | Fail closed on any mismatch; scope trust per connection key (see SEC-09). |
| SEC-09 | Medium | Global TLS fingerprint pool instead of per-receiver pin | `RemoteHttpClient.kt:242-259`, `RemoteSecureStore.kt:86-92` | Pass only target connection's trusted fingerprint. |
| SEC-10 | Medium | `LocalCipher.encrypt` deletes Keystore key on any exception → mass metadata loss | `LocalCipher.kt:28-47,83-88` | Recreate key only on provable invalidation; migrate explicitly. |
| SEC-11 | Medium | JS bridge in-memory unvalidated `EmbySession` + no CSP/subresource restriction | `MainActivity.kt:328-342,528-556,563-590,889-895,1161-1209` | Validate URL before assigning session; CSP + restrict subresources. |
| SEC-12 | Medium | Remote logout clears only last receiver secrets and may not revoke server token | `RemoteSecureStore.kt:65-69`, `RemoteSessionController.kt:179,681-693`, `RemoteHttpClient.kt:156-163` | Clear all `remote|conn|*`; TOFU client for revocation; send WS logout. |
| SEC-13 | Medium | Pairing PIN persisted and auto-used on startup | `RemoteSecureStore.kt:18-34`, `RemoteSessionController.kt:196-210,562-575` | Do not auto-authenticate with PIN; use opaque token only. |

Permissions requested: `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`, `VIBRATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` (`AndroidManifest.xml:4-10`). `CAMERA` requires optional `<uses-feature>` declaration (LINT-01); no dangerous permission is requested outside QR scanning.

## Performance & stability observations

- **Confirmed:** response caps truncate streams without explicit error (BUG-08); `PlayerActivity.embyJson`/`embyPostNoContent` and `LocalServerDetector` call `readBytes()` without a bound (`PlayerActivity.kt:808-867`, `LocalServerDetector.kt:48`) — unbounded allocation on malicious/huge responses.
- **Confirmed:** `RemoteWebSocketTransport.kt:35` `eventChannel` capacity 64 drops events under flood; `RemoteSessionController.kt:429,366-368` can process a `ready` event twice.
- **Confirmed:** no `isReduceMotionEnabled` handling (UI-11); infinite `infiniteRepeatable` skeleton pulse on Home (`HomeScreen.kt:376-384`) runs regardless of user preference/battery state.
- **Confirmed:** large composables (`ShortsScreen.kt` 2532 lines, `LibraryScreens.kt` 1439 lines) with many inline literals; repeated recomposition risk if lazy-list keys/contentType are missing — not exhaustively audited line-by-line (see `08_REMAINING_ISSUES.md`).
- **Potential (unverified):** Coil image memory footprint, Media3 player release on configuration change, SQLite WAL growth, and background `JobScheduler` frequency need device profiling; no profiling was performed.

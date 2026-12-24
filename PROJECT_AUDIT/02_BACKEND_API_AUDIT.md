# 02 — Backend / API Integration Audit

## Endpoint inventory (verified from source)

### Emby REST (`X-Emby-Token` except preflight/auth; client headers from `EmbyHttpClient.kt:58-65`)

| Method & path | Caller / lines | Purpose |
| --- | --- | --- |
| `GET /System/Info/Public` | `EmbyAuthClient.kt:88`, `LocalServerDetector.kt:37` | Server identity `Id`/`ServerName`, preflight, loopback detection |
| `POST /Users/AuthenticateByName` | `EmbyAuthClient.kt:137-151` | Username/password auth (`X-Emby-Authorization`, JSON `Username`/`Pw`) |
| `GET /Users/{id}` | `EmbyAuthClient.kt:190`, `EmbyRepository.kt:465,876` | Token validation / user info |
| `POST /Sessions/Logout` | `EmbyRepository.kt:834` | Server-side token revocation |
| `GET /Users/{id}/Views`, `/Items`, `/Items/{id}`, `/Items/Resume`, `/Items/Latest`, `/HomeSections`, `/Sections/{sectionId}/Items` | `EmbyRepository.kt:890-1495` | Home, libraries, details, Continue Watching, sections |
| `POST|DELETE /FavoriteItems/{id}`, `/PlayedItems/{id}` | `EmbyRepository.kt` | Favorite/played toggles |
| `GET /Items/Filters`, `/Genres`, `/Items/{id}/Similar`, `/Shows/{id}/Seasons`, `/Shows/{id}/Episodes`, `/Shows/NextUp`, `/Playlists/{id}/Items` | `EmbyRepository.kt:941-1645` | Filter chips, similar, seasons/episodes, next up, playlists |
| `POST /Playlists`, `POST /Playlists/{id}/Items` | `EmbyRepository.kt` | Create playlist / add item |
| `POST /Items/{id}/PlaybackInfo` | `EmbyRepository.kt` | Media sources / direct stream / transcoding URLs |
| `POST /Library/Refresh` | `EmbyRepository.kt:1645` | Server library refresh |
| `POST /Sessions/Playing`, `/Progress`, `/Stopped` | `PlaybackReports.kt:6-9`, `OfflinePlaybackReporter.kt:50`, `OfflineSyncEngine.kt:152`, `PlayerActivity.kt:891-956` | Playback progress reporting |
| Media/artwork GETs (token in header) | `MainActivity.kt:994-1030`, `PlayerActivity.kt:714-774,816,855`, `PlaybackResolver.kt:66-146` | Images, subtitles, HLS segments, direct media |

Discovery: UDP 7359 `"who is EmbyServer?"` (`DiscoveryClient.kt:25-54`, `MainActivity.kt:619-695`); loopback-only `127.0.0.1:8096/8097` public-info probe (`LocalServerDetector.kt:33-37`).

### Remote receiver (`Origin: http://appassets.local`)

| Endpoint / transport | Caller / lines | Status |
| --- | --- | --- |
| `GET /api/pairing-info` | `RemoteHttpClient.kt:74` | Used by pairing (includes `pairing.pin`) |
| `POST /api/auth` | `RemoteHttpClient.kt:140` | Implemented, no caller (Bearer via WS used instead) |
| `POST /api/logout` (Bearer) | `RemoteHttpClient.kt:158` | Called fire-and-forget, often with reject-TLS client |
| UDP 8765 `"who is EmbyLauncherRemote?"` | `RemoteDiscoveryDataSource.kt:39` | Discovery; attacker-controlled `tls`/`port` fields |
| WS `/ws` (`auth`, `status`, `ping`, `bindings`, `command`, `mouse`) | `RemoteWebSocketTransport.kt:48-51`, `RemoteSessionController.kt` | Active command channel |

Protocol reference: `remote-protocol.json`. Command whitelist + rate limiting (`RemoteSessionController.kt:604-661`, `RemoteRateLimiter.kt`) are implemented and match the protocol.

## Findings

### API-01 · Critical · CONFIRMED (code path) / SUSPECTED (LAN exploitability)
**Saved Emby token sent to spoofable server identity.** `EmbyRepository.kt:410-430,445-467,538-658`, `EmbyAuthClient.kt:96-110`. "Stable server ID" is the unauthenticated string `Id` from `GET /System/Info/Public`, with no TLS or certificate binding. `restoreSession` → `validateTokenAt` sends `X-Emby-Token` to a rediscovered URL whose public-info `Id` matches. An attacker on the same LAN can answer UDP 7359 or MITM HTTP with the saved `Id` and collect the long-lived token. **Recommended:** require HTTPS + user-accepted certificate fingerprint bound to `serverId` before sending token-bearing requests; warn/block on HTTP for token use. **Risk:** may break existing HTTP-only LAN setups unless an explicit user opt-in/acceptance flow is added.

### API-02 · High · CONFIRMED
**Global cleartext traffic + default `http://` for credentials.** `AndroidManifest.xml:20` (`usesCleartextTraffic="true"`, no `networkSecurityConfig`), `EmbyUrlUtils.kt:15-20`, `EmbyAuthClient.kt:374-392`. Scheme-less addresses default to `http://`, so `POST /Users/AuthenticateByName` (password) and `X-Emby-Token` traverse LAN unencrypted. **Recommended:** add `networkSecurityConfig` restricting cleartext to private/loopback ranges, prefer `https://`, surface HTTP security warning.

### API-03 · High · CONFIRMED
**`X-Emby-Token` replayed on same-host, arbitrary-port redirects.** `EmbyHttpClient.kt:97,120-133`, `EmbyAuthClient.kt:253,271-289`, `MainActivity.kt:1029,1042-1055`. Redirect guard checks only `next.host == url.host` and blocks HTTPS→HTTP; a redirect to `http://<same-ip>:<other-port>/...` keeps `headers`. **Repro:** server returns `302` to another port on the same host. **Recommended:** require exact scheme+host+port match (or same-port HTTPS upgrade) and strip credentials on any redirect.

### API-04 · High · CONFIRMED
**ExoPlayer data sources leak `X-Emby-Token` to arbitrary server-specified hosts and allow HTTPS→HTTP downgrade.** `PlayerActivity.kt:404-419,714-774`, `EmbyModels.kt:669-672`, `PlaybackResolver.kt:66-108,141-146`. `jointServerUrl` returns absolute `DirectStreamUrl`/`TranscodingUrl`/`DeliveryUrl` verbatim; `DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)` attaches the token to all requests including cross-origin redirects, with `setAllowCrossProtocolRedirects(true)`. **Recommended:** allow absolute media/subtitle URLs only when scheme+host+port match the configured server origin; disable cross-protocol redirects; attach token only to configured-origin requests (custom `HttpDataSource` interceptor).

### API-05 · High · CONFIRMED
**Remote pairing PIN exposed to MITM during first TLS TOFU fetch.** `RemoteHttpClient.kt:53-55,61,73-92,232-241`, `remote-protocol.json:17,47,56`. `inspectionClient` accepts all certificates and disables hostname verification, yet `/api/pairing-info` returns `pairing.pin` — contradicting the comment that it is credential-free. **Recommended:** do not transmit PIN in unauthenticated pairing-info; require QR/out-of-band fingerprint verification before fetching PIN, or fetch fingerprint-only over TOFU.

### API-06 · High · CONFIRMED
**Cleartext PIN / Emby password / remote token on non-loopback LAN.** `RemoteSessionController.kt:99-115,213-232,380-398`, `RemoteJson.kt:80-96`, `RemotePairingScreen.kt:159,212`, `remote-protocol.json:61,155`. `connect()` only checks non-blank host and port range; unauthenticated UDP discovery replies dictate `tls=false`, so spoofed discovery + user PIN sends `auth` over `ws://`. **Recommended:** reject public/non-private hosts, require `wss://` + TOFU for non-loopback, refuse PIN/password auth over cleartext LAN.

### API-07 · High · CONFIRMED
**Unvalidated host from QR/manual entry allows credential exfiltration and malformed URLs.** `RemotePairingScreen.kt:202-213,265-273`, `RemoteJson.kt:99-132`, `RemoteProtocol.kt:194-207`, `RemoteSessionController.kt:213-232`, `RemoteHttpClient.kt:192-217`. `effectiveHost` uses QR `address` verbatim; `normalizeBaseUrl` blocks only whitespace/`\`, allowing `evil.com@127.0.0.1:8765` or `attacker.com:9000/x`. **Repro:** QR `{"address":"attacker.com:9000/x"}` → app sends `/api/pairing-info` and `auth` credentials there. **Recommended:** strict host parser (IP literal or RFC hostname only, no userinfo/path/query), enforce private/loopback scope.

### API-08 · High · CONFIRMED
**TOFU fingerprint checks bypassed in `RemoteSessionController`.** `RemoteSessionController.kt:258-300,586-595`, `RemoteHttpClient.kt:93-123`. (a) `known` returns `trusted` even when it conflicts with QR `expectedFingerprint`; (b) when observed cert differs from pairing-info fingerprint, controller only rejects if `expected != null`, otherwise prompts acceptance of the observed (MITM) cert. **Recommended:** fail closed on any QR/observed/pairing-info fingerprint mismatch; scope trust per connection key.

### API-09 · Medium · CONFIRMED
**Global TLS fingerprint pool instead of per-receiver pinning.** `RemoteHttpClient.kt:242-259`, `RemoteSessionController.kt:303,345`, `RemoteSecureStore.kt:86-92`. `httpClientFactory(trustedFingerprints())` accepts any one of all saved fingerprints. **Recommended:** pass only `secureStore.trustedFingerprint(target.connectionKey)`.

### API-10 · Medium · CONFIRMED
**`LocalCipher.encrypt` deletes the Keystore key on any exception.** `LocalCipher.kt:28-47,83-88`. Catch-all deletes `media_remote_launcher_metadata_key` and generates a new one, re-encrypting only the current value; all previously encrypted DB fields become permanently undecryptable (`decrypt` returns `null`, `:60-62`). **Recommended:** only recreate on provable `InvalidKeyException`/key invalidation; never silently destroy an existing key on transient errors.

### API-11 · Medium · CONFIRMED
**JS bridge can inject an in-memory `EmbySession` with an unvalidated URL.** `MainActivity.kt:328-342,528-556,563-590`, `EmbySessionStore.kt:309`. `saveEmbySession()` sets `embySession = session` before `embyStore.save()` normalizes/validates the URL; invalid URLs persist in memory and receive `X-Emby-Token` on subsequent requests. WebView has no CSP and allows external subresources (`:889-895`). **Recommended:** normalize via `EmbyUrlUtils.normalizeServerUrl` first, assign only after successful save, add CSP and restrict subresources.

### API-12 · Medium · CONFIRMED
**Remote logout clears only one receiver's secrets and may fail server-side revocation.** `RemoteSecureStore.kt:65-69`, `RemoteSessionController.kt:179,681-693`, `RemoteHttpClient.kt:156-163`. `clearAll()` removes only `last_connection_key`; `postLogout` uses reject-TLS `httpClient` for a saved receiver not connected in this process; WS `{"type":"logout"}` never sent. **Recommended:** clear all `remote|conn|*` entries; construct TOFU client before revocation; send WS logout before closing.

### API-13 · Medium · CONFIRMED
**Long-lived pairing PIN persisted and auto-used on startup.** `RemoteSecureStore.kt:18-34`, `RemoteSessionController.kt:196-210,562-575`. Auto-connect sends the static PIN on every start even with no token (cleartext if `tls=false`), while `remote-protocol.json:169` expects opaque token auth. **Recommended:** persist PIN only for explicit re-pair; never auto-authenticate with PIN.

### API-14 · Medium · CONFIRMED
**Response truncation returns partial JSON instead of an explicit error.** `EmbyHttpClient.kt:183-195` (8 MiB), `EmbyAuthClient.kt:328-340` (2 MiB): `if (total > limit) break` returns truncated body. **Recommended:** emit `RESPONSE_TOO_LARGE` and abort the stream.

### API-15 · Medium · CONFIRMED
**Inconsistent 403 expiry semantics.** `EmbyRepository.kt:496-508` treats 403 as expired (deletes token), while `requestBody:1847-1851` and `ApiResult.Error.unauthorized` (`EmbyModels.kt:16`) handle only 401; `EmbyAuthClient.kt:158-161` maps 403 to `FORBIDDEN_USER`. **Recommended:** unify 401/403 handling across restore and normal API calls.

### API-16 · Medium · CONFIRMED
**URL normalization allows arbitrary public/link-local hosts; discovery identity unauthenticated.** `EmbyUrlUtils.kt:11-36`, `EmbyAuthClient.kt:374-396`, `DiscoveryClient.kt:165-187`, `EmbyRepository.kt:579-657`. `preflight` accepts any JSON with `Id`+`ServerName`; UDP 7359 `Address` is unauthenticated. **Recommended:** restrict target hosts to expected LAN ranges and bind identity to TLS certificate.

### API-17 · Low · CONFIRMED
**Three divergent URL normalizers.** `EmbyAuthClient.kt:374-396` (Android `Uri`, no `..` rejection) vs `EmbyUrlUtils.kt:11-36` (`java.net.URI`, rejects `..`, lowercases host) vs `MainActivity.kt:731-749` (neither). A URL accepted by preflight can fail later storage normalization (`EmbySessionStore.kt:309`). **Recommended:** single shared normalizer.

### API-18 · Low · CONFIRMED
**HTTP robustness gaps.** No retries for transient transport failures (`EmbyHttpClient.kt:80-138`, ≤2 redirects); `isSafePath` (`:174-181`) rejects any `..` in path (breaks search terms containing `..`) and allows `#`/query; `TOO_MANY_REDIRECTS` lacks user message (`:162-172`); `MainActivity.performEmbyRequest:563-615` returns 3xx bodies raw; `PlayerActivity.embyJson:808-844`/`embyPostNoContent:846-867` bypass `EmbyHttpClient` with unbounded `readBytes()`; `LocalServerDetector.kt:48` reads unbounded response. **Recommended:** unified bounded client with clear status mapping.

### API-19 · Low · CONFIRMED
**WebView hardening gaps (no active intent injection found).** `MainActivity.kt:863-929,1161-1209`; `AndroidManifest.xml:27-93`. Correct: non-exported, `allowFileAccess=false`, `allowContentAccess=false`, `MIXED_CONTENT_NEVER_ALLOW`, `allowBackup=false`. Gaps: no CSP, external subresources allowed, `safeBrowsingEnabled=false` (`:879`), JS bridges exposed.

### API-20 · Low · CONFIRMED
**Incomplete remote protocol integrations.** `remote-protocol.json:21-25,60,169` vs source: `/api/status`, `/api/command`, `/api/player`, `/api/play`, `/api/live/*` endpoints and WS `playerSettings`, `setPlayerSettings`, `playItem`, `logout` have decoders/methods but no callers; `RESPONSE_TIMEOUT_MS` (`RemoteProtocol.kt:29`) unused; delegated `ready.emby.accessToken` stored (`RemoteSessionController.kt:477-481`) but never used to populate native `EmbySessionStore`; `RemoteProtocol.kt:167-168` omits `formatHost` for IPv6.

### API-21 · Low · CONFIRMED
**Dead offline-cache block in `getViews()`.** `EmbyRepository.kt:908-920`: `offlineCache?.let { cache -> // Views are also persisted by OfflineSyncEngine... }` is empty; views are not cached on first successful load so `cachedLibraries()` is empty until `OfflineSyncEngine.fetchLibraries` runs.

### API-22 · Low · CONFIRMED
**Minor inconsistencies / race conditions.** `RemoteSessionController.kt:429,366-368` may call `handleReady` twice for one `ready` event; `RemoteWebSocketTransport.kt:35` `eventChannel` capacity 64 drops events under flood; `EmbyAuthClient.kt:131,148` hardcodes `Version="1.0.0"` vs `EmbyHttpClient.VERSION="2.0.0"`; `EmbyRepository.kt:1143` passes `SeriesId` without `EmbyFormat.encode`.

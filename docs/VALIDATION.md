# 0.2.0 Real-Device Validation

Date: 2026-11-15. Device: Xiaomi 23046RP50C / liuqin, arm64-v8a, Android 17, Linux 5.10.237-Fuutao, KernelSU. No `/sys/kernel/btf/vmlinux`; runs non-CO-RE.

Final build `assembleDebug / testDebugUnitTest / lintDebug` succeeded with 8 passing tests, Lint 0 errors, and 10 dependency-update notices. After stopping, status returned to IDLE and both eCapture and APK probe processes exited completely; restarting resumed capture cleanly.

[Final real-device screen: Bilibili requests](screenshots/bilibili-real-device.png).

## Identified & Fixed

- 0.1.0 did not bundle the eCapture binary; 0.2.0 ships v2.11.0 arm64 in the APK and executes the engine from `nativeLibraryDir`.
- Legacy JSON event assumptions did not match current eCapture; migrated to the official eCaptureQ Protobuf WebSocket.
- Previously only matched the legacy module-ready log; now waits for both probe ready and WebSocket ready.
- Newer WebSocket requires an `Origin` header; added the proper `Origin` to fix HTTP 403.
- Default Android probe selection previously fell back to an older version; now explicitly selects `boringssl_a_17` based on actual Android version.
- Current device lacks BTF; automatically uses non-CO-RE.
- Previously `Activity.onStop` halted capture; moved to an app-level controller and foreground service.
- Bilibili maps its bundled TLS library directly from `split_config.arm64_v8a.apk`, bypassing the system Conscrypt probe; added a ZIP/ELF file-offset adapter reusing eCapture's existing BPF programs.
- eBPF `comm` is a thread name; added a Root procfs PID / UID inventory and PackageManager app attribution so thread names are no longer displayed as app names.

## Real Network Verification

`Send test request` only issues a network call via `HttpsURLConnection` without fabricating records. Its unique marker is re-captured from eBPF plaintext events, proving the end-to-end request-to-event path works.

Reproducible verification (with debug APK installed):

```sh
python3 scripts/verify-device.py --serial <device-serial> --background \
  --evidence docs/evidence/real-capture-background.json
```

This script drives the session through the debug entry point protected by `android.permission.DUMP`, waits for native ready, sends a real request, and checks mode `ECAPTURE`, unique GET path, HTTP 200, and the Example Domain response body. Evidence retains only public `example.com` traffic from the test process.

## Bilibili

Installed app: `com.bilibili.app.in` 6.8.0, UID 10311.

Actual library: `split_config.arm64_v8a.apk!/lib/arm64-v8a/libssl.so`.

Device probe logs confirmed all 4 programs attached across 8 CPUs: `SSL_read` entry/return offset `0x75341d8`, `SSL_write` entry/return offset `0x7534504`.

After launching the app and pulling to refresh, the snapshot held 130 Bilibili events, 128 identified as HTTP/2, with 7 HTTP 200 and 1 HTTP 206 responses parsed. Readable requests included:

- `POST api.bilibili.com/x/push/token`
- `POST cm.bilibili.com/cm/api/conversion/mobile/v2`

Record attribution showed the real app name `bilibili`, package `com.bilibili.app.in`, UID 10311, and system app icon. The raw thread name is kept separately.

On a final refresh of the installed build, 70 Bilibili events arrived (68 HTTP/2, 6 HTTP 200). Readable endpoints in this pass included `POST grpc.biliapi.net/bilibili.app.interface.v1.Search/DefaultWords`. Summary saved in [final Bilibili metadata evidence](evidence/bilibili-final-summary.json).

No Bilibili request headers, Cookies, user identifiers, or bodies are stored in the repository; only summaries and query-stripped endpoint paths are kept.

## Limitations

Subsequent HPACK dynamic-table dependencies, gRPC Protobuf bodies, and cross-event fragments in Bilibili were not completely reassembled; affected records display protocol frames and raw bytes without guessing domains.

The current Xiaomi system disables wakelocks and freezes event reception after locking the screen, so continuous screen-off capture failed. Foreground-service capture after switching to the launcher and Bilibili passed.


## 2026-11-15 · 0.3.0 Connection Reassembly & Interaction

### Automated Checks
- `native/apk-uprobes/build.sh`: clang BPF compilation and Go arm64 adapter build passed.
- `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passed; 23 tests, 0 failures / 0 errors, lint 0 errors.
- New coverage: cross-event frame headers, `HEADERS` + `CONTINUATION`, HPACK cross-stream dynamic tables, connection isolation, mid-connection attach, missing sequence numbers, standalone fragmented preface, `PUSH_PROMISE` target streams, byte-by-byte HTTP/1 reads, chunked fragmentation, gzip / Brotli / gRPC / Protobuf / decompression cap, conversions, and cURL quoting.

### Native Channel
- Custom arm64 BPF program collects PID, TID, UID, SSL pointer, generation, direction, and sequence order instead of relying on upstream thread UUIDs as connection identity.
- The local kernel rejected a per-CPU scratch map above its limit and required explicit length masks. Adjusted to 24 KB per chunk and up to 8 chunks per call; passed the device verifier and received real bytes.
- Attaches `SSL_new / SSL_free`, scans all uncompressed arm64 ELFs and separately mapped `.so` files in APKs including `_ex` APIs; pre-attaches the target app's installed APK when selected, and passes the target UID to both eCapture and the connection probe.

### Real Traffic
- System HTTPS: background access to `example.com` captured the random-marker request, HTTP 200, and Example Domain body via eBPF, correlated as an HTTP/1 connection. Evidence: `docs/evidence/v3-self-background.json` (public self-check traffic only).
- First Bilibili connection-reassembly check: 130 records, 124 HTTP/2 with correlated requests/responses, 637,739 bytes of raw response body.
- With Bilibili targeted, all 2,000 legacy events had UID 10311 and self-check requests emitted simultaneously by NetGuard did not enter the list. That run exposed byte-by-byte HTTP/1 read fragmentation, prompting HTTP/1 reassembly.
- Follow-up run after HTTP/1 fix: 117 packets (113 HTTP/2, 4 HTTP/1.1); all HTTP/2 requests/responses correlated, all belonging to target UID 10311, 1,468,395 bytes of raw response body, zero context warnings. 37 responses showed gRPC / Protobuf field previews.
- Added Brotli decompression after encountering real Brotli responses in this pass; body-cap truncation and decompression failures remain explicitly marked without fabricating readable output.
- Device testing also revealed the soft keyboard covering conversion buttons; actions are now pinned to the bottom and the keyboard dismisses after conversion.

### Test Scope
- Automated actions were launching/reopening Bilibili, refreshing, and local self-checks; no chats, comments, or purchases were performed.
- The Xiaomi screen-off freeze remains unresolved; continuous locked-screen capture is not claimed.
- Not promised: QUIC / HTTP/3, hidden-symbol or static TLS libraries, separate isolated UIDs, unlimited body sizes, or full business Protobuf schemas.
- Manual acceptance steps are in `docs/MANUAL_TEST.md`; reminder rules and follow-up conventions are in root `AGENTS.md`.

- Extra app-picker compatibility check: `QUERY_ALL_PACKAGES` was granted, yet on this OS/environment both `getInstalledPackages` and `getInstalledApplications` returned only self (1 entry each); checking Bilibili's `INTERNET` permission by known package name returned `GRANTED`. Added a Root `cmd package list packages -U` fallback, then queried PackageManager for real icons, names, and UIDs without changing global package visibility settings.

- Final cross-CPU ordering: buffers by connection/direction sequence number for up to 250 ms and merges output per connection order; merges unknown TLS fragments into one record per connection and direction to cut spam. Final run statistics are saved in `docs/evidence/v3-bilibili-summary.json` without Cookies, tokens, full query parameters, or private bodies.
- Device UI click-through passed: Tools JSON formatting, Base64 encoding (clickable while keyboard is open); Root fallback app picker; packet response JSON, Hex, Base64, connection, and stream info.

### Final Delivery Sample
- Last controlled capture: 146 Bilibili packets (142 HTTP/2 + 4 HTTP/1.1); all 142 HTTP/2 records paired requests with responses; 145 HTTP 200 and 1 HTTP 301.
- All records belonged to target UID 10311; retained raw response body totaled 1,643,742 bytes. 36 gRPC message previews, 21 Brotli responses, 0 Brotli preview decompression failures, and no decode-context warnings in that run. Body retention caps are still marked by truncation flags rather than claiming unlimited bodies.
- After stopping, `ps` verified both eCapture and the connection adapter exited. 23 unit tests passed, lint 0 errors and 10 dependency/toolchain update notices.
- Final independent exclusion test: under Bilibili target UID mode, NetGuard's real HTTPS request returned 200; checking all 146 retained records (below the 2,000 limit) confirmed every record had UID 10311 with zero NetGuard or random-marker self-check requests. Evidence: `docs/evidence/v3-uid-filter.json`.
- Installed latest APK as 0.3.0. Left capture stopped with captured packets retained; device detail view showed an HTTP/2 + Brotli JSON response. Screenshot `docs/screenshots/v3-http2-brotli-response.png` shows only a public time endpoint with no request Cookies or tokens.


## 2026-11-16 · 0.4.0 Current Status

- `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passed with 35 tests, 0 failures. New coverage: domain boundaries / IDN / port normalization, combined filtering, body type detection, charset/BOM, repeated form values, Multipart, XML external-entity rejection, JSON Lines, and SSE.
- Initial 0.4.0 real Bilibili capture: 118 records across 15 domains (115 HTTP/2, 3 HTTP/1.1); responses included JSON, gRPC, HTML, text, and AVIF images. Summary stats only; no raw packets uploaded.
- Local HTTPS regression server and debug request entry were implemented, but end-to-end device regression across all ten response types is incomplete; writing the app-private certificate failed and the device later disconnected. Server stopped; system CA, global trust, and battery settings were untouched.
- Latest preview/domain interaction, image decoding, HTML/SVG offline rendering, and filtered exports remain pending device acceptance. Unit tests must not be treated as proof these UI interactions passed.


## 2026-11-28 · 0.5.0 Interaction Streamlining, Performance & Collaboration

### Automated Checks
- `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passed with 0 compiler warnings and 0 lint errors.
- New unit test coverage:
  - `TlsStreamParserTest.recordsDurationAndRetainsLargeBodiesUpTo512KB`: real HTTP/2 `durationMs` calculation and untruncated retention of a 120 KB body (body cap raised from 64 KB to 512 KB, decompression cap from 256 KB to 1 MB).
  - `HarExporterTest`: standard HAR 1.2 output, HTTP/2 pseudo-header filtering, query params, and Base64 encoding for text/images.
  - `WebInspectorServerTest`: 6-digit random passcode auth (401 when unauthorized), `/health`, `/api/packets`, `/api/packet` (including cURL), `/api/har` download, and `POST /api/clear`.
  - `PacketReplayTest`: extracting replayable requests from captured packets, filtering pseudo/hop-by-hop headers, sending a real POST to a local loopback server, verifying response, and rejecting invalid protocols.

### Failing / Pending Real-Device Acceptance
- `adb devices` currently detects no connected device; the following UI and Root behaviors have not yet passed end-to-end device verification:
  - One-tap cold restart of target app (`am force-stop` + launch) and the "auto cold restart when ready" flow;
  - Starting desktop **Web Inspector** on the phone and inspecting packets / downloading HAR from a desktop browser over LAN Wi-Fi and `adb forward`;
  - Live ongoing-notification count updates and quick **Clear** action, batched refresh smoothness under heavy traffic, and editing/replaying real external endpoints from the detail view.


## 2026-11-29 · Material 3 (Monet Color / Icons / Merged Analysis), HTTP/2 Capture Fixes & OkHttp Replay

### Automated Verification
- **Native eBPF adapter**: Rebuilt [tls_bpf.o](file:///Users/ziyizheng/Other/vibe/utap/native/apk-uprobes/tls_bpf.o) and [libapkprobes.so](file:///Users/ziyizheng/Other/vibe/utap/app/src/main/jniLibs/arm64-v8a/libapkprobes.so) using NDK clang + Go arm64 (`0` CO-RE relocations, max direct stack offset `104` bytes, `go vet ./...` passed). Added `SSL_set_tlsext_host_name` / `SSL_ctrl` SNI events, `--libdir` pre-attachment, and 250 ms startup fast polling.
- **Full build / unit tests / Lint**: `:app:clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` all passed; 71 JUnit unit tests, 0 failures, 0 skipped; Kotlin/Compose 0 compiler warnings; Lint 0 errors and 9 warnings (existing dependency-update notices; redundant `mipmap-anydpi-v26` directory warning eliminated).
- **New test coverage**:
  - HTTP/2: skipping `ALTSVC` / `ORIGIN` / `PRIORITY_UPDATE` and unknown extension frames without corrupting HPACK, standalone 24-byte preface, syncing peer `SETTINGS_HEADER_TABLE_SIZE` / `SETTINGS_MAX_FRAME_SIZE`, access-order LRU retention for active connections, partial mid-connection HPACK static/literal header decoding (without cross-connection guessing), and `host` header plus same-connection TLS SNI fallback.
  - OkHttp replay: text and Base64 binary/Protobuf body modes, stripping `Content-Encoding` and HTTP/2 hop-by-hop headers after decompression, `:scheme: http`, forced HTTP/1.1 and automatic H2/H1 negotiation, redirect toggle, local TLS 1.3 loopback verification, and cURL export.
  - Appearance & merged Analysis: exact package/app-name filtering, merged Analysis metrics (HTTP/2 share, average latency, deduplicated errors, response-first content-type grouping) and filter-state restoration; WCAG AA contrast checks (fallback palette minimum 4.99:1, dynamic palette semantic foreground minimum 5.47:1).

### Failing / Pending Real-Device Acceptance
- Repeated `adb devices` checks showed no connected device; the following items remain unverified end-to-end on real hardware:
  - Linux 5.10 eBPF verifier loading the updated `tls_bpf.o` (with `SSL_set_tlsext_host_name` / `SSL_ctrl` SNI probes) and real target-app HTTP/2 capture results (confirming significant reduction in "unknown destination");
  - Monet dynamic colors when changing wallpapers on Android 12+ and themed launcher icon (`<monochrome>`) rendering on Android 13+;
  - Two-pane layout of the merged Analysis tab on phones/wide tablets, click-through to filtered capture, and editing/creating/replaying real external endpoints via the OkHttp UI.

## 2026-11-29 · 0.6.1 Live Capture Notification

- `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebug` all passed. 77 unit tests passed, 0 skipped, 0 compiler warnings. Lint 0 errors with 9 dependency-version notices.
- Added 6 JVM tests covering default-off auto cold restart, vendor detection, pill count boundaries, HyperOS templates and JSON escaping, attach hints, and byte summaries when record counts are unchanged.
- Local API 36.0 SDK supports `setShortCriticalText`. The capture service requests promotion using the standard `android.requestPromotedOngoing` extra. HyperOS sends both `param_v2.param_island` and icons; Flyme sends capsule parameters as well. [Android Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update) · [Xiaomi HyperOS Developer Guide](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)
- Both APKs verified as version `0.6.1 (7)`, live-update permission, and launcher icon `monochrome` layer. `apksigner verify` passed; local Release uses the project fallback Android Debug certificate. The test reminder broadcast exists only in the Debug APK.
- `adb devices` was empty, so nothing was installed or sounded. Pending device checks: default launch behavior, live-update permission status refresh, per-vendor island elevation/dismissal, silent timer and stat updates, and Monet launcher icon rendering.

## 2026-11-30 · 0.6.2 Capture Screen Interaction

- `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebug` all passed. 79 unit tests passed, 0 failures, 0 skipped. Two new tests verify domain grouping, in-group order, most-recent-request sorting, and filtered group total bytes and error markers.
- Kotlin / Compose compiler warnings: 0. Lint: 0 errors and 9 existing version notices (8 dependency updates, 1 Gradle update).
- Debug and Release APKs both verified as `0.6.2 (8)` with valid signatures. Local Release uses the project fallback Android Debug certificate. The test reminder broadcast appears only in the Debug manifest.
- `adb devices -l` was empty; nothing installed or sounded. Top-bar app picker, FAB start/stop real capture, domain expansion, long-press haptics, and menu actions remain pending device acceptance.

## 2026-12-03 · 0.7.0 ProxyPin-Parity Capabilities & UI Upgrade (Milestones 1–4, excluding online MITM modification)

### Automated Verification
- **Full build / unit tests / Lint**: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebug --console=plain` all passed; **162 JUnit unit tests passed** (0 failures, 0 skipped; +83 over 0.6.2's 79); Lint and `lintVitalRelease` both reported **0 errors and 9 existing dependency-version notices** (0 new warnings). Debug (`73 MB`) and Release (`55 MB`) APKs verified as `0.7.0 (9)`, with the Release manifest confirmed free of any debug/test broadcast entry points.
- **New core modules & unit test coverage**:
  - **Milestone 1 (Persistence & capture list experience)**: `HarImporter` (bidirectional HAR 1.2 / uTap JSON / Favorites JSON import), `CaptureHistoryStore` (atomic disk persistence of historical sessions and 7-day / 30-day / forever auto-archive cleanup), `FavoritesStore` (favorites with JSON import/export), `HighlightRules` (5-color keyword/regex highlights + per-row color tagging + dim read state), and `RequestFilter` (regex/case/latency & status code ranges); Compose UI adds segmented **All Requests / Domains** double-tap-to-top toggle, colored HTTP method badges, response type chips, async cached image thumbnails, multi-select batch export/delete, and AMOLED black mode.
  - **Milestone 2 (Inspector detail, Diff & auto-decryption)**: `CookieParser` (structured `Cookie` / `Set-Cookie` dedicated tab), `CodeGenerator` (cURL / Python `requests` / JS `fetch` / Kotlin `OkHttp` / Raw HTTP), `TextDiff` (LCS line-by-line diff for dual-packet list Diff, Replay vs. original response Diff, and toolbox text Diff), and `RequestCrypto` (view-only AES-128/192/256 CBC/ECB/GCM, PKCS7/ZeroPadding, prefixed IV, and JSON field-path auto-decryption without modifying packets); detail view adds prev/next & regex find, word wrap, system share, single-item HAR export, and Save Body as attachment.
  - **Milestone 3 (Grouped toolbox, Composer upgrade & Picture-in-Picture)**: `CurlParser` (clipboard auto-detection and cURL import), `ToolboxEngine` (12 grouped tools: HTTP builder, real OkHttp WebSocket client, scheduled replay jobs, chained encode/decode, text diff, AES, Hash/HMAC, JWT, timestamp, regex tester, Unicode, and QR code generator), `ReplayScheduler` (pausable/resumable/cancellable scheduled batch replay), Composer URL↔Query Params bidirectional sync and form key-value editing, plus Android PiP live-capture floating window (API 31+ `setAutoEnterEnabled` and `setSourceRectHint` support).
  - **Milestone 4 (Side-channel WebSocket frame decoding, Root non-MITM domain blocking & Web Inspector 2.0)**: `WebSocketFrameParser` + `TlsStreamParser` (RFC 6455 bidirectional frame decoding and timeline tab after HTTP `101 Upgrade: websocket`), `DomainBlockManager` (dedicated `UTAP_BLOCK` iptables/ip6tables chain scoped to target UID, forcibly exempting loopback and private LAN ranges, cleaned up automatically on capture stop), `QrCodeEncoder` (pure Kotlin ISO/IEC 18004 V1–V10 ECC-M QR codes verified against 12 reference matrix SHA-256 digests), and Web Inspector 2.0 (filtered HAR/JSON export, browser-triggered replay, multi-language code/Cookies/WebSocket display, and direct LAN QR-code connection).

### Failing / Pending Real-Device Acceptance
- Repeated `adb devices -l` checks showed no connected device; APKs were not installed and no test reminder sound was triggered. The following UI and Root/kernel behaviors require real-device verification once connected:
  - Verify RFC 6455 bidirectional plaintext WebSocket frame decoding and timeline display after HTTP `101` upgrade under real target-app eBPF capture;
  - Enable Domain Blocking under Root and verify the `UTAP_BLOCK` chain applies to the target UID and cleans up cleanly when toggled off or when capture stops;
  - Dual-tab capture list, image thumbnails, 5-color highlights / multi-select Diff, AMOLED black mode, and automatic/manual Android PiP transitions;
  - Historical session save/review, importing external `.har` files (including ProxyPin / Chrome exports), Favorites, and AES auto-decryption rules;
  - Desktop Web Inspector QR-code direct connection, filtered HAR export from browser, and remote replay.

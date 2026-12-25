# uTap

<p>
  <a href="https://github.com/zhengziyi0117/utap/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/zhengziyi0117/utap/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/zhengziyi0117/utap/releases"><img alt="Release" src="https://img.shields.io/github/v/release/zhengziyi0117/utap?label=release"></a>
  <img alt="Android 9+ arm64 Root" src="https://img.shields.io/badge/Android-9%2B%20%C2%B7%20arm64%20%C2%B7%20Root-2463D4">
</p>

**Native Android Root eBPF Certificate-Free TLS Packet Capture Tool** (uprobe + Tap).

Capture plaintext TLS traffic directly on your phone without installing a system CA certificate, occupying the VPN slot (no conflicts with proxy apps), or injecting Frida into target processes. Filter, decode, edit and replay requests, and inspect everything live on a desktop browser.

---

## What Problem It Solves

Debugging or analyzing network requests on modern Android usually hits three pain points:

* **Proxy / VPN mode (Charles / Reqable / PCAPdroid)**: Requires installing a system CA certificate, breaks easily under SSL Pinning / mutual TLS, and occupies Android's VPN slot (conflicting with proxy tools).
* **Process injection mode (Frida)**: Injects a shared library into the target app, easily triggering anti-debugging or risk-control crashes, and is primarily CLI-driven.
* **Pure CLI eBPF tools (eCapture CLI)**: Strong certificate-free capability, but on mobile requires typing commands manually, finding `.so` paths, and setting up `adb forward`, lacking a comfortable mobile workflow.

**uTap** combines **side-channel eBPF capture** with a **native mobile packet-inspection UX and desktop browser collaboration**: pick an app, tap Start, and begin capturing—keeping non-invasive, certificate-free advantages while feeling close to Reqable / DevTools in daily use.

---

## Core Features

### Capture & Target Control
* **Per-app UID filtering**: Lists installed apps on the device (real icons, names, package names) and captures both the main process and child processes by UID; falls back to the Root package list on ROMs that restrict package visibility.
* **One-tap cold restart of target app**: Automatically (or manually via one tap while running) cold-restarts the target app once probes are ready, establishing fresh TLS connections so HTTP/2 HPACK dynamic tables are not incomplete from mid-session attachment.
* **Live attach status**: Displays currently attached TLS shared libraries, capture duration, and live throughput; the ongoing notification shows the captured count with quick Clear and Stop actions.

### Protocol Reassembly & Body Preview
* **HTTP/2 & HTTP/1.1 reassembly**: Isolates connections by `PID + SSL* + generation`, maintains per-direction HPACK dynamic tables, and pairs requests with responses by `stream`; supports fragmented HTTP/1 headers, chunked encoding, and real `durationMs` timing.
* **Multi-format decoding & preview**: Retains up to **512 KB** of body per direction with automatic **gzip / deflate / Brotli** decompression (up to **1 MB**); includes a collapsible JSON tree (one-tap expand 2 levels, tap leaf to copy value), XML indentation, image rendering, forms, Multipart, JSON Lines, SSE, gRPC and schema-less Protobuf field previews, plus offline HTML / SVG rendering with JS and external network access disabled.
* **Local encode/decode toolbox**: Built-in chained conversions for JSON / Base64 / URL / Hex / Gzip / Brotli / Protobuf. All processing stays local.

### Filtering, Replay & Cross-Device Collaboration
* **Multi-dimensional combined filtering**: Supports multi-select/exclude domains (with subdomain boundary matching), content type, status code group, HTTP method, protocol, errors/truncated only, search scope (URL/Header/Body/All), and sorting; clicking items in Traffic ranking or the app list jumps directly to filtered capture view.
* **Native request editing & replay**: One-tap Copy cURL / URL from the detail top bar, or open the edit/replay sheet to modify Method / URL / Headers / Body and send a real request (without hiding 301/302 redirects), visually comparing response status codes and bodies.
* **Standard HAR 1.2 export & desktop Web Inspector**: Export standard `.har` (compatible with Chrome DevTools / Charles / Proxyman / Reqable) and JSON; built-in zero-dependency local HTTP server (protected by a 6-digit random passcode) supporting same-Wi-Fi browser access or `adb forward` for real-time three-pane inspection, search, cURL copy, and HAR download on desktop.

---

## How It Works

```text
Target App (Java Conscrypt / APK-bundled BoringSSL / standalone .so)
        │  SSL_new / SSL_read(_ex) / SSL_write(_ex) / SSL_free
        ▼
[ Kernel-space eBPF Uprobe ]
  ├── eCapture v2.11.0 ── System TLS probes and runtime status
  └── Custom arm64 APK Uprobe (native/apk-uprobes)
        • Scans uncompressed arm64 ELFs inside target APKs and /proc/<pid>/maps
        • Attaches in-place via ZIP data offset + ELF PT_LOAD offset without unpacking/modifying APKs
        • Emits events with PID / TID / UID / SSL* / generation / seq via perf buffer
        • Reorders across CPUs by sequence number and streams over stdout
        ▼
[ Android App Layer (Kotlin + Jetpack Compose) ]
  ├── TlsStreamParser ── Reassembles HTTP/2 (HPACK + stream) and HTTP/1.1 per connection & direction
  ├── CaptureController ── Incremental caching + batched UI updates to stay smooth under heavy traffic
  ├── BodyPreview / Replay / HarExporter ── Decompression previews, edit/replay, and HAR 1.2 export
  └── WebInspectorServer ── Passcode-protected local HTTP server for live desktop browser inspection
```

* Compatible with non-CO-RE Android kernels without `/sys/kernel/btf/vmlinux` (verified on Linux 5.10 + KernelSU hardware).
* All capture, decoding, tool conversions, and exports happen locally on the device; no plaintext traffic is uploaded.

---

## Quick Start

### 1. Download & Install
Download the latest `uTap-*-arm64-release.apk` from [GitHub Releases](https://github.com/zhengziyi0117/utap/releases) and install it on a rooted (KernelSU / Magisk / APatch) `arm64` Android 9+ device.

### 2. Start Capturing
1. Open **uTap** and grant Root and notification permissions.
2. Tap the app pill at the top to choose a target app, then tap **Start**.
3. Once probes are ready (if auto cold-restart is enabled), the target app reopens automatically; use it normally and view plaintext requests in uTap.
4. For desktop inspection, tap the computer icon at the top to enable **Web Inspector**, then open the LAN link in your browser or run the shown `adb forward` command.

---

## Local Build & Testing

Requirements: Android SDK 36, JDK 17 / 21; to rebuild the native Go / BPF adapter, you also need Go 1.25+ and `clang` with a BPF backend.

```sh
# 1. Optional: rebuild the native arm64 uprobe adapter
native/apk-uprobes/build.sh

# 2. Run unit tests, Lint, and assemble APKs
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain

# 3. Install and launch
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.utap/.MainActivity
```

> To sign GitHub Actions releases with your own production certificate, configure `UTAP_KEYSTORE_BASE64`, `UTAP_KEYSTORE_PASSWORD`, `UTAP_KEY_ALIAS`, and `UTAP_KEY_PASSWORD` under repository **Settings → Secrets and variables → Actions** (when unset, the release workflow falls back to a default signing key so the APK can be installed directly).

---

## Known Boundaries

* Only captures TLS plaintext from attached public SSL APIs (`SSL_read / SSL_write / SSL_read_ex / SSL_write_ex`); does not currently cover **QUIC / HTTP/3**, statically linked or symbol-stripped libraries (e.g., some Cronet / Flutter bundled stacks), Go TLS, or separate isolated UID processes.
* Single SSL calls capture up to 192 KB (in 8 chunks); per-direction body retention is capped at 512 KB, raw frames at 64 KB, decompression at 1 MB, and in-memory history at 2,000 entries / 48 MB. Truncation is explicitly marked on affected records.
* WebSocket frame decoding limitations and `CONNECT/101` upgrades may vary by target; aggressive ROM screen-off freezing policies can pause reception while locked (uTap does not alter global SELinux or system battery-saver settings).

See [docs/VALIDATION.md](docs/VALIDATION.md) for detailed validation records and [docs/INTERACTION.md](docs/INTERACTION.md) for interaction design notes.

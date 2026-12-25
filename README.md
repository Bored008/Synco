<div align="center">

<img src="docs/design/synco-logo.svg" alt="Synco logo" width="76" />

# Synco

**One phone plays. Every paired earbud stays in sync.**

Stream low-latency stereo audio from one host phone to multiple listener phones over Wi-Fi or a mobile hotspot, using **Kotlin Multiplatform**, **Compose Multiplatform**, **Google Oboe (AAudio)**, and **libopus `v1.5.2`**.

[![CI](https://github.com/Bored008/Synco/actions/workflows/ci.yml/badge.svg)](https://github.com/Bored008/Synco/actions/workflows/ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-7F52FF?logo=kotlin&logoColor=white)
![Compose Multiplatform](https://img.shields.io/badge/Compose%20Multiplatform-1.7.3-4285F4?logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/Android-API%2029%E2%80%9335-3DDC84?logo=android&logoColor=white)
![C++17](https://img.shields.io/badge/C%2B%2B-17%20%7C%20Oboe%20%2B%20Opus-00599C?logo=cplusplus&logoColor=white)

</div>

---

## Screenshots

Live room capture alongside the **Tune** and **Profile** views implementing [docs/design/DESIGN.md](docs/design/DESIGN.md) and the transparent vector emblem [docs/design/synco-logo.svg](docs/design/synco-logo.svg).

| Home — Live Room & DJ Switch | Tune — Latency Graph & Controls | Profile — Identity & Updates |
| :---: | :---: | :---: |
| <img src="docs/screenshots/dashboard-live.png" alt="Synco live home screen with QR code and DJ member badges" width="240" /> | <img src="docs/screenshots/tune-tab.jpg" alt="Synco Tune tab with live latency graph, earbud trim, and audio controls" width="240" /> | <img src="docs/screenshots/profile-tab.jpg" alt="Synco Profile tab with avatar editor and What's New updates" width="240" /> |

---

## What it does

- **1-to-N synced playback** over local Wi-Fi or a phone hotspot (no internet needed).
- **Pass the Aux (DJ switching)** — long-press any member avatar to hand them the DJ role (or remove them). The host mutes its own capture while another device is DJ, plays the DJ's audio locally with a bounded `100 ms` buffer (and relays it to any other listeners), and restores host audio automatically when reclaiming DJ.
- **Dual-mode pairing & one-tap Rejoin** — instant `synco://` QR code pass with a one-tap **Copy** chip, optional ephemeral local-only hotspot (`WifiManager.startLocalOnlyHotspot` + `WifiNetworkSpecifier`) that closes when the room ends, `NsdManager` (`_synco._tcp.`) discovery, and **Rejoin** for returning listeners.
- **Shared audio focus, ducking & auto-resume** — powered by `AudioFocusStateMachine` and `ExclusiveAudioFocusController` on both host (remote-DJ playback) and listeners. Yields automatically when another media app plays, flushes stale PCM and auto-resumes when idle, and **ducks** to `25%` on short notifications instead of cutting out completely.
- **Live Latency & DJ Packet Jitter graphs** — the **Tune** tab shows network round-trip delay (`LATENCY GRAPH`) on listeners and RFC 3550-style packet arrival variation (`DJ PACKET JITTER`) on hosts receiving from a remote DJ, with a `20 ms` reference line, quality badge (`Smooth` / `Good` / `Unstable`), and min/avg/max readouts.
- **Tight clock alignment & drift correction** — 8-probe UDP bursts feeding a double-precision **2D Kalman filter** (`offset` + `drift`), lock-free SPSC ring buffer (`32768` samples ≈ `341 ms`), and linear resampler clamped to `±0.5%` (`[0.995, 1.005]`).
- **Real Opus compression** (`48 kHz`, stereo, `10 ms` frames, `128 kbps`, restricted low-delay) statically linked from `libopus v1.5.2`.
- **Per-device earbud trim** (`-500..+500 ms`) to cancel SBC, AAC, aptX, and LDAC Bluetooth latency differences.
- **Local profiles & live Room Members** — display name (used for room name, NSD, QR link, and `Rejoin:` instead of hardware model numbers) + curated circular avatar colors, live member count with `HOST` and `DJ` badges, and adaptive monochrome Android 13+ launcher icon.
- **Windows Desktop Companion (`synco-desktop`)** — standalone native Rust app with **pre-volume Windows process loopback** (laptop speakers at `0%` or muted while connected phones keep playing at full independent volume), live **Stream Jitter / DJ Packet Jitter / Latency Graph** with `Min` / `Avg` / `Max` / `Jitter` / `Current ms`, self-host filtering in **Nearby Rooms**, zero console window in release `.exe`, and platform-scoped update notifications.
- **Independent paired releases & updaters** — every GitHub Release includes **both** the Android APK and Windows Desktop EXE. When only one platform changes, the unchanged binary and version are carried forward as-is, and only the updated platform shows an in-app update popup.

---

## 🏗️ System architecture

```mermaid
flowchart TD
    subgraph Shared["Shared KMP Module (shared/)"]
        SharedUI["Compose Multiplatform UI<br/>SyncoScreen · TuneTab · ProfileTab<br/>RoomMembersCard · LatencyGraphCard"]:::shared
        SharedProto["Protocol & Clock Sync<br/>WireProtocol · ControlMessage · RoomLink<br/>KalmanClockSync · HostLatencyTracker"]:::shared
        SharedFocus["Shared Audio Focus<br/>AudioFocusStateMachine<br/>FULL / DUCKED / MUTED"]:::shared
    end

    subgraph Android["Android App (androidApp/src/main/java/com/synco/)"]
        AndroidUI["MainActivity · SyncoApp<br/>UpdateDialog · AppUpdater"]:::android
        AndroidSvc["Foreground Services<br/>HostAudioService · ListenerAudioService<br/>RemoteDjRelay · DjUplinkController"]:::android
        AndroidNet["Networking & Pairing<br/>TcpControlServer / Client<br/>UdpAudioTransport · UdpSync<br/>NsdDiscovery · QrCodeGenerator · Hotspot"]:::android
        AndroidCap["Capture & Focus<br/>AudioCaptureSource<br/>ExclusiveAudioFocusController"]:::android
        JniBridge["NativeAudioBridge (JNI)"]:::android
    end

    subgraph Native["Native C++ Engine (androidApp/src/main/cpp/)"]
        OpusCpp["opus_codec<br/>libopus v1.5.2 (48 kHz / 10 ms)"]:::native
        RingBuf["SpscRingBuffer (32768)<br/>+ DriftResampler (±0.5%)"]:::native
        Oboe["OboePlayer (AAudio)<br/>Low-Latency Output"]:::native
    end

    subgraph Desktop["Windows Desktop Companion (synco-desktop/crates/)"]
        DeskApp["synco-app (eframe / egui)<br/>UI · config.json · updater"]:::desktop
        DeskNet["synco-net<br/>host_engine · listener_engine<br/>tcp · udp_sync · discovery"]:::desktop
        DeskAudio["synco-audio<br/>win_loopback · audiopus<br/>cpal playback · volume"]:::desktop
        DeskCore["synco-core<br/>wire_protocol · control_message<br/>clock_sync · resampler · room_link"]:::desktop
    end

    subgraph iOS["iOS Shell (iosApp/)"]
        IosShell["iOSApp.swift · ContentView.swift<br/>MainViewController bridge"]:::ios
    end

    subgraph Wire["LAN Wire Protocol (Wi-Fi / Hotspot)"]
        NetPlane["TCP :49152 Control (JSON)<br/>UDP :49153 Clock Sync (32 B)<br/>UDP :49154 Opus Audio (<=1500 B)<br/>mDNS (_synco._tcp.) · synco:// QR"]:::net
    end

    subgraph CI["CI / CD (.github/workflows/)"]
        CiFlow["ci.yml<br/>Gradle Test · APK · Desktop EXE<br/>Paired GitHub Releases"]:::ci
    end

    AndroidUI --> SharedUI
    AndroidSvc --> SharedProto
    AndroidSvc --> SharedFocus
    AndroidSvc --> AndroidNet
    AndroidSvc --> AndroidCap
    AndroidCap --> JniBridge
    AndroidSvc --> JniBridge
    JniBridge --> OpusCpp
    OpusCpp --> RingBuf
    RingBuf --> Oboe

    IosShell --> SharedUI

    DeskApp --> DeskNet
    DeskApp --> DeskAudio
    DeskNet --> DeskCore
    DeskAudio --> DeskCore

    AndroidNet <-->|"TCP / UDP / mDNS"| NetPlane
    DeskNet <-->|"TCP / UDP / mDNS"| NetPlane

    CiFlow -.->|"builds & releases"| AndroidUI
    CiFlow -.->|"builds & releases"| DeskApp

    click SharedUI "https://github.com/Bored008/Synco/tree/main/shared/src/commonMain/kotlin/com/synco/ui" "Shared Compose UI"
    click SharedProto "https://github.com/Bored008/Synco/tree/main/shared/src/commonMain/kotlin/com/synco/protocol" "Shared Protocol & Kalman Sync"
    click SharedFocus "https://github.com/Bored008/Synco/tree/main/shared/src/commonMain/kotlin/com/synco/audio" "Shared Audio Focus"
    click AndroidUI "https://github.com/Bored008/Synco/tree/main/androidApp/src/main/java/com/synco" "Android App Entry"
    click AndroidSvc "https://github.com/Bored008/Synco/tree/main/androidApp/src/main/java/com/synco/service" "Android Services & DJ Relay"
    click AndroidNet "https://github.com/Bored008/Synco/tree/main/androidApp/src/main/java/com/synco/network" "Android Network & Pairing"
    click AndroidCap "https://github.com/Bored008/Synco/tree/main/androidApp/src/main/java/com/synco/capture" "Android Audio Capture"
    click JniBridge "https://github.com/Bored008/Synco/blob/main/androidApp/src/main/java/com/synco/audio/NativeAudioBridge.kt" "JNI Bridge"
    click OpusCpp "https://github.com/Bored008/Synco/tree/main/androidApp/src/main/cpp" "Native C++ Engine"
    click RingBuf "https://github.com/Bored008/Synco/blob/main/androidApp/src/main/cpp/ring_buffer.h" "SPSC Ring Buffer"
    click Oboe "https://github.com/Bored008/Synco/blob/main/androidApp/src/main/cpp/oboe_player.cpp" "Oboe Player"
    click DeskApp "https://github.com/Bored008/Synco/tree/main/synco-desktop/crates/synco-app" "Desktop UI Crate"
    click DeskNet "https://github.com/Bored008/Synco/tree/main/synco-desktop/crates/synco-net" "Desktop Net Crate"
    click DeskAudio "https://github.com/Bored008/Synco/tree/main/synco-desktop/crates/synco-audio" "Desktop Audio Crate"
    click DeskCore "https://github.com/Bored008/Synco/tree/main/synco-desktop/crates/synco-core" "Desktop Core Crate"
    click IosShell "https://github.com/Bored008/Synco/tree/main/iosApp/iosApp" "iOS SwiftUI Shell"
    click NetPlane "https://github.com/Bored008/Synco/blob/main/docs/architecture.md" "Wire Protocol Spec"
    click CiFlow "https://github.com/Bored008/Synco/blob/main/.github/workflows/ci.yml" "CI Workflow"

    classDef shared fill:#dbeafe,stroke:#2563eb,stroke-width:1.5px,color:#1e3a8a
    classDef android fill:#dcfce7,stroke:#16a34a,stroke-width:1.5px,color:#14532d
    classDef native fill:#ffedd5,stroke:#ea580c,stroke-width:1.5px,color:#7c2d12
    classDef desktop fill:#f3e8ff,stroke:#9333ea,stroke-width:1.5px,color:#581c87
    classDef ios fill:#f1f5f9,stroke:#64748b,stroke-width:1.5px,color:#1e293b
    classDef net fill:#ffe4e6,stroke:#e11d48,stroke-width:1.5px,color:#881337
    classDef ci fill:#ccfbf1,stroke:#0d9488,stroke-width:1.5px,color:#134e4a
```

Full module ownership and design notes live in [docs/architecture.md](docs/architecture.md). Interactive repo map: [gitdiagram.com/Bored008/Synco](https://gitdiagram.com/Bored008/Synco).

---

## 🔌 Wire protocol

| Plane | Transport & Port | Format | Purpose |
| :--- | :--- | :--- | :--- |
| **Control** | TCP `49152` | 4-byte BE length + UTF-8 JSON | `HELLO`, `WELCOME`, `JOIN`, `LEAVE`, `ROOM_STATE`, `SET_CLIENT_DELAY`, `SET_AUDIO_SOURCE`, `KICK` |
| **Clock sync** | UDP `49153` | 32-byte fixed binary (BE) | 8-probe bursts (`T1..T4`) for Kalman offset & drift estimation |
| **Audio** | UDP `49154` | 20-byte header + Opus (`<= 1500 B`) | Timestamped 48 kHz stereo frames with `KEYFRAME` and `SILENCE` flags |

### Sync packet (`32 B`, port `49153`)
```text
[0..3]   uint32  magic = 0x53594E43 ("SYNC")
[4..7]   uint32  seq
[8..15]  int64   t1_client_send_us
[16..23] int64   t2_host_recv_us
[24..31] int64   t3_host_send_us
```

### Audio header (`20 B`, port `49154`)
```text
[0..1]   uint16  magic = 0x4155 ("AU")
[2]      uint8   version = 1
[3]      uint8   flags (bit 0: keyframe, bit 1: silence)
[4..7]   uint32  seq
[8..15]  int64   target_play_time_us
[16..17] uint16  payload_len
[18..19] uint16  frame_duration_samples (480 @ 48 kHz / 10 ms)
[20..]   bytes   Opus payload
```

### Fallback room link
```text
synco://<host>:<port>?pin=<pin>&name=<percentEncodedName>
```
Port defaults to `49152` when omitted. Supports IPv4, hostnames, and bracketed IPv6.

---

## 📦 How to install

### Option 1: Install the debug APK on Android phones (API 29+)
1. Build the APK (see [Build and test](#-build-and-test)) or download it from your latest [GitHub Actions run](https://github.com/Bored008/Synco/actions).
2. Enable **Developer options → USB debugging** on each phone.
3. Install over ADB:
   ```bash
   adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
   adb shell am start -n com.synco/.MainActivity
   ```
   Or copy `androidApp-debug.apk` to the phone and open it to sideload.

### Option 2: Android Studio
1. Open the repo root in Android Studio.
2. Make sure **SDK Platform 35**, **NDK (side by side)**, and **CMake 3.22.1** are installed under **Settings → Languages & Frameworks → Android SDK**.
3. Click **Sync Project with Gradle Files**, then press **Run**.

### Option 3: Windows Desktop Companion (`synco-desktop`)
Download **`Synco-Desktop.exe`** directly from the [latest GitHub Release](https://github.com/Bored008/Synco/releases/latest) (pairs with `Synco-v<version>.apk` in the same release). The release binary runs as a clean native window with no background terminal.

To build from source instead:

```powershell
cd synco-desktop
# Build & test (requires Rustup, VS 2022 Build Tools + Windows SDK, and CMake)
$env:CMAKE_POLICY_VERSION_MINIMUM = "3.5"
cargo test --workspace
cargo build --release
.\target\release\synco-app.exe
```

#### Independent APK & EXE Versioning
Every release carries both platform binaries alongside explicit per-platform version tags (`Android-Version`/`Android-SHA` and `Desktop-Version`/`Desktop-SHA`):
- Changing only `synco-desktop/` bumps **Desktop** and carries the previous **Android APK** unchanged (update popup appears only on Desktop).
- Changing only `androidApp/` or `shared/` bumps **Android** and carries the previous **Desktop EXE** unchanged (update popup appears only on Android).

---

## 🚀 How to use

1. **Connect phones to the same network.** Put all phones on one Wi-Fi router, enable the host's mobile hotspot, or turn on the built-in temporary hotspot toggle before hosting.
2. **Set your profile (optional).** Open the **Profile** tab to choose a display name and avatar color. This name is used for your room, QR code, and listeners' `Rejoin:` button.
3. **Start the host.** Tap **Host Room**, allow microphone/notification permissions, and approve the Android audio capture prompt. Share the QR code or tap **Copy** on the `synco://` link chip.
4. **Join from listener phones.** Tap the center **Scan** button to scan the host's QR code, pick the discovered room in **Join a Room**, paste the `synco://` link manually, or tap **Rejoin** for your last room.
5. **Pass the Aux & tune playback.** Long-press any member avatar in the **Members** box to switch DJ or remove them. Open the **Tune** tab to check the live **Latency Graph** / **DJ Packet Jitter**, adjust **Earbud Latency Trim** (`-500..+500 ms`), and toggle **Exclusive audio** or **Stop on disconnect**.

---

## 🛠️ Build and test

**Requirements:** JDK `17`, Gradle `8.13`, Android SDK Platform `35`, NDK (side by side), and CMake `3.22.1`.

```bash
# Run shared KMP unit tests (pure Kotlin)
gradle :shared:testDebugUnitTest --no-daemon

# Build Android debug APK (fetches and statically links libopus v1.5.2)
gradle :androidApp:assembleDebug --no-daemon
```

Output APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk` (`arm64-v8a`, `armeabi-v7a`, `x86_64`).

---

## 📁 Project layout

```text
Synco/
├── shared/                      # KMP + Compose Multiplatform (Android & iOS)
│   ├── src/commonMain/kotlin/com/synco/
│   │   ├── audio/               # AudioFocusStateMachine (FULL / DUCKED / MUTED)
│   │   ├── protocol/            # WireProtocol, ControlMessage, KalmanClockSync, HostLatencyTracker, RoomLink, RoomMember, LatencyTelemetry
│   │   └── ui/                  # SyncoScreen, SyncoTheme, SyncoLogo (Compose)
│   ├── src/commonTest/kotlin/   # Pure Kotlin unit tests (focus, latency, protocol, Kalman)
│   └── src/iosMain/kotlin/      # MainViewController bridge for SwiftUI
├── androidApp/                  # Android app, services, discovery, capture
│   ├── src/main/java/com/synco/
│   │   ├── audio/               # NativeAudioBridge (JNI), ExclusiveAudioFocusController
│   │   ├── capture/             # AudioCaptureSource (AudioPlaybackCapture, 40 ms floor)
│   │   ├── network/             # TcpControl, UdpAudio, UdpSync, NsdDiscovery, QrCodeGenerator, EphemeralHotspotManager
│   │   ├── service/             # HostAudioService, ListenerAudioService
│   │   └── update/              # AppUpdater (versioned GitHub Releases + What's New)
│   └── src/main/cpp/            # CMake + Oboe 1.9.3 + libopus v1.5.2 + SPSC (32768) + resampler + JNI
├── synco-desktop/               # Standalone Rust desktop companion (Host, Listener & DJ uplink)
│   └── crates/
│       ├── synco-core/          # Wire protocol (BE), ControlMessage JSON, RoomLink URI, Kalman, resampler, jitter
│       ├── synco-audio/         # audiopus (48 kHz / 10 ms), WASAPI loopback capture, cpal playback
│       ├── synco-net/           # TCP control, UDP sync/audio, mDNS, QR, host & listener engines
│       └── synco-app/           # eframe/egui desktop UI & %APPDATA%\Synco\config.json persistence
├── iosApp/                      # SwiftUI wrapper hosting SyncoShared (needs macOS + Xcode)
├── docs/
│   ├── architecture.md
│   ├── design/                  # DESIGN.md, synco-logo.svg, qr-ephemeral-hotspot-note.md
│   └── screenshots/             # dashboard-live.png, tune-tab.jpg, profile-tab.jpg
└── .github/workflows/ci.yml
```

---

## 🩺 Troubleshooting

| Symptom | Likely cause | Fix |
| :--- | :--- | :--- |
| Host streams silence | App blocks `AudioPlaybackCapture` (DRM) | Switch audio source or test with a non-DRM app (e.g. local player). |
| Room does not appear in list | Hotspot or router blocks mDNS multicast | Paste the host IP or `synco://` link manually and tap **Join Room**. |
| One earbud pair sounds late | Bluetooth codec latency differs (SBC vs aptX/LDAC) | Adjust that listener's **Earbud Latency Trim** slider. |
| Windows CMake fails deleting `_deps` | Read-only `.git` packfile in `FetchContent` cache | Clear read-only attributes on `androidApp\.cxx\...\_deps` and rebuild. |
| `DefaultArtifactPublicationSet` error | Android Studio picked Gradle 9 instead of 8.13 | Sync with `gradle/wrapper/gradle-wrapper.properties` pinned to `8.13`. |

---

## 🧭 Status and roadmap

- **Android app:** Built with `Oboe + Opus`, shared unit tests passing, CI workflow on Gradle `8.13` / AGP `8.13.2`, versioned GitHub Releases + rolling `latest` prerelease with plain-English **What's New** notes.
- **Shipped UI & room features:** Transparent `SyncoLogo` + adaptive monochrome icon, `Home / Host / Scan / Tune / Profile` bottom bar, QR + ephemeral hotspot pairing, one-tap **Rejoin**, **Profile** editor (display name & avatar colors), live **Room Members** with `HOST`/`DJ` badges, **Pass the Aux** DJ switching, shared audio-focus/ducking/auto-resume controller, bounded remote-DJ buffer (`100 ms` cap), and live **Latency Graph** / **DJ Packet Jitter** in **Tune**.
- **Windows desktop companion (Rust):** Built in `synco-desktop/` (windowed release `.exe` with no console, pre-volume Windows process loopback capture, independent device volume, live Stream Jitter / Latency Graph with Min/Avg/Max/Jitter, self-host filtering, DJ uplink, QR pairing, mDNS discovery, and Desktop-scoped update checks).
- **Next — Live hardware tuning:** Test PC Host (Spotify) → Phone, Phone Host → PC, and remote-DJ handoff on real LAN/hotspot hardware and tune playout delay across Bluetooth earbuds.
- **Next — iOS audio backend (v2):** Native `AVAudioEngine` playback in `iosApp/` (requires macOS + Xcode for `.ipa` builds).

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

UI screens designed in Stitch using [docs/design/DESIGN.md](docs/design/DESIGN.md) and the transparent vector emblem [docs/design/synco-logo.svg](docs/design/synco-logo.svg). The current Compose dashboard in `shared/src/commonMain/kotlin/com/synco/ui/` implements the logo header, separate Host and Join cards, collapsible manual `synco://` input, earbud latency trim card, and `HOME` / `HOST` / `JOIN` bottom bar. The QR pass and ephemeral hotspot screens are the v2 design target documented in [docs/design/qr-ephemeral-hotspot-note.md](docs/design/qr-ephemeral-hotspot-note.md).

| Dashboard | Host Room & QR Pass (v2) | Join Room & QR Scan (v2) |
| :---: | :---: | :---: |
| <img src="docs/screenshots/dashboard.png" alt="Synco dashboard screen" width="240" /> | <img src="docs/screenshots/host-qr.png" alt="Synco host room QR pass screen" width="240" /> | <img src="docs/screenshots/join-scan.png" alt="Synco join room QR scanner screen" width="240" /> |

---

## What it does

- **1-to-N synced playback** over local Wi-Fi or a phone hotspot (no internet needed).
- **Tight clock alignment** with 8-probe UDP bursts feeding a double-precision **2D Kalman filter** (`offset` + `drift`).
- **Smooth drift correction** via a lock-free SPSC ring buffer and linear resampler clamped to `±0.5%` (`[0.995, 1.005]`).
- **Real Opus compression** (`48 kHz`, stereo, `20 ms` frames, `128 kbps`, in-band FEC and PLC) statically linked from `libopus v1.5.2`.
- **Per-device earbud trim** (`-500..+500 ms`) to cancel SBC, AAC, aptX, and LDAC Bluetooth latency differences.
- **Hotspot-safe discovery** using Android `NsdManager` (`_synco._tcp.`) with a `synco://` fallback link when multicast is blocked.
- **Resilient networking** with `TCP_NODELAY`, `WIFI_MODE_FULL_LOW_LATENCY`, exponential-backoff auto-reconnect (`500 ms` to `8 s`), and `ACTION_AUDIO_BECOMING_NOISY` muting.

---

## 🏗️ System architecture

```mermaid
flowchart LR
    subgraph Host["📱 Host Phone"]
        SRC["AudioPlaybackCapture<br/>(MEDIA / GAME / UNKNOWN<br/>+ DRM silence check)"]
        ENC["Opus Encoder<br/>(48 kHz stereo, 20 ms,<br/>128 kbps, FEC)"]
        CLK["Monotonic Clock<br/>(System.nanoTime / 1000)"]
        TX["TcpControlServer :49152<br/>UdpSyncResponder :49153<br/>UdpAudioTransport :49154"]
        SRC --> ENC --> TX
        CLK --> TX
    end

    subgraph Net["📶 Wi-Fi LAN / Hotspot"]
        DISC["NsdManager (_synco._tcp.)<br/>+ synco:// link fallback"]
    end

    subgraph Listener["📱 Listener Phone (1..N)"]
        RX["UdpAudioTransport<br/>+ Control Reconnect"]
        SYNC["UdpSyncClient (8-probe)<br/>+ 2D Kalman Filter"]
        DEC["Opus Decoder<br/>(+ bounded PLC)"]
        RB["Lock-Free SPSC<br/>Ring Buffer"]
        RS["Drift Resampler<br/>(±0.5% clamped)"]
        OUT["Oboe / AAudio<br/>(Low-Latency Output)"]
        BT["🎧 Any BT / Wired<br/>Earbuds"]
        RX --> DEC --> RB --> RS --> OUT --> BT
        SYNC --> RS
    end

    TX -->|"UDP Audio (<=1500 B)"| RX
    TX <-->|"UDP Sync (T1..T4)"| SYNC
    Host <-->|"Register"| DISC
    DISC <-->|"Discover"| Listener
```

Full module ownership and design notes live in [docs/architecture.md](docs/architecture.md).

---

## 🔌 Wire protocol

| Plane | Transport & Port | Format | Purpose |
| :--- | :--- | :--- | :--- |
| **Control** | TCP `49152` | 4-byte BE length + UTF-8 JSON | `HELLO`, `WELCOME`, `JOIN`, `LEAVE`, `ROOM_STATE`, `SET_CLIENT_DELAY` |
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
[18..19] uint16  frame_duration_samples (960 @ 48 kHz / 20 ms)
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

---

## 🚀 How to use

1. **Connect phones to the same network.** Put all phones on one Wi-Fi router, or turn on the mobile hotspot on the host phone and connect the listeners to it.
2. **Start the host.** Open Synco on the host phone, tap **Host Room**, allow microphone/notification permissions, and approve the Android audio capture prompt.
3. **Note the room link.** Synco advertises `_synco._tcp.` over mDNS and displays a `synco://` fallback link on the host screen.
4. **Join from listener phones.** Open Synco on each listener phone:
   - Tap the discovered room in the **Join a Room** card, **or**
   - Expand **Enter host IP or synco:// link** inside the **Join a Room** card (also expanded by default on the **Join** tab), paste the host IP or `synco://...` link, then tap **Join Room**.
5. **Play audio and tune earbuds.** Start music or a video on the host phone. Playback starts once each listener's Kalman filter converges. If one pair of Bluetooth earbuds lags behind another, adjust its **Earbud Latency Trim** slider (`-50 ms`, `Reset`, `+50 ms`, or drag `-500..+500 ms`).

---

## 🛠️ Build and test

**Requirements:** JDK `17`, Gradle `8.13`, Android SDK Platform `35`, NDK (side by side), and CMake `3.22.1`.

```bash
# Run shared KMP unit tests (20 tests, pure Kotlin)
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
│   │   ├── protocol/            # WireProtocol, ControlMessage, KalmanClockSync, RoomLink
│   │   └── ui/                  # SyncoScreen, SyncoTheme, SyncoLogo (Compose)
│   ├── src/commonTest/kotlin/   # 20 unit tests (zero platform dependencies)
│   └── src/iosMain/kotlin/      # MainViewController bridge for SwiftUI
├── androidApp/                  # Android app, services, discovery, capture
│   ├── src/main/java/com/synco/
│   │   ├── audio/               # NativeAudioBridge (JNI)
│   │   ├── capture/             # AudioCaptureSource (AudioPlaybackCapture)
│   │   ├── network/             # TcpControl, UdpAudio, UdpSync, NsdDiscovery
│   │   └── service/             # HostAudioService, ListenerAudioService
│   └── src/main/cpp/            # CMake + Oboe 1.9.3 + libopus v1.5.2 + SPSC + resampler + JNI
├── iosApp/                      # SwiftUI wrapper hosting SyncoShared (needs macOS + Xcode)
├── docs/
│   ├── architecture.md
│   ├── design/                  # DESIGN.md, synco-logo.svg, qr-ephemeral-hotspot-note.md
│   └── screenshots/             # dashboard.png, host-qr.png, join-scan.png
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

- **Android v1:** Built with `Oboe + Opus`, 20/20 shared unit tests passing, CI workflow configured on Gradle `8.13` / AGP `8.13.2`.
- **Dashboard redesign:** Applied `SyncoTheme`, transparent 8-fold `SyncoLogo`, separate Host and Join cards, collapsible manual `synco://` input, and `HOME` / `HOST` / `JOIN` bottom bar.
- **Next — Live 2-phone tuning:** Measure real inter-device skew and tune the `80 ms` playout buffer across Bluetooth earbuds.
- **Next — QR + Ephemeral Hotspot (v2):** Implement `WifiManager.startLocalOnlyHotspot()` + `WifiNetworkSpecifier` pairing per [docs/design/qr-ephemeral-hotspot-note.md](docs/design/qr-ephemeral-hotspot-note.md).
- **Next — Windows sender (v2):** Rust/`cpal` WASAPI loopback sender compatible with the same wire protocol.
- **Next — iOS audio backend (v2):** Native `AVAudioEngine` playback in `iosApp/` (requires macOS + Xcode for `.ipa` builds).

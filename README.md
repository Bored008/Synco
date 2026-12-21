# Synco

[![CI](https://github.com/Bored008/Synco/actions/workflows/ci.yml/badge.svg)](https://github.com/Bored008/Synco/actions/workflows/ci.yml)

Stream audio from one host phone to multiple listener phones over Wi-Fi or a mobile hotspot, with each listener playing to its own paired Bluetooth or wired earbuds in tight sync.

Synco is built with **Kotlin Multiplatform (KMP)**, **Compose Multiplatform**, and a native **C++ / Oboe (AAudio) + libopus `v1.5.2`** engine.

## How it works

- **Control plane (TCP `49152`).** 4-byte big-endian length-prefixed UTF-8 JSON (`HELLO`, `WELCOME`, `JOIN`, `LEAVE`, `ROOM_STATE`, `SET_CLIENT_DELAY`) with `TCP_NODELAY` and exponential-backoff reconnect (`500 ms` to `8 s`).
- **Clock sync plane (UDP `49153`).** 32-byte binary probes in 8-probe bursts feed a double-precision 2D Kalman filter (`[offset, drift]`). Playback waits until the filter converges.
- **Audio plane (UDP `49154`).** 20-byte header + 48 kHz stereo Opus frame (`<= 1500 B`, 20 ms frames, default `128 kbps`, in-band FEC and PLC).
- **Per-device trim.** Each listener has a `-500..+500 ms` earbud latency slider to cancel SBC/AAC/aptX/LDAC codec delay differences.
- **Drift control.** A lock-free SPSC ring buffer and linear resampler clamped to `±0.5%` (`[0.995, 1.005]`) absorb small clock skew without glitches.
- **Discovery.** Android `NsdManager` (`_synco._tcp.`) with a `synco://<host>:<port>?pin=<pin>&name=<name>` link fallback for hotspots that block multicast.

Full design and byte layouts live in [docs/architecture.md](docs/architecture.md).

## Project layout

```text
Synco/
├── shared/          # KMP + Compose Multiplatform (Android & iOS)
│   ├── commonMain/  # WireProtocol, ControlMessage, KalmanClockSync, RoomLink, SyncoScreen
│   ├── commonTest/  # 20 unit tests (pure Kotlin, zero platform dependencies)
│   └── iosMain/     # MainViewController bridge for SwiftUI
├── androidApp/      # Android app, foreground services, NsdDiscovery, AudioPlaybackCapture
│   └── src/main/cpp # CMake + Oboe 1.9.3 + libopus v1.5.2 (FetchContent) + SPSC + resampler + JNI
├── iosApp/          # SwiftUI wrapper hosting SyncoShared (requires macOS + Xcode)
└── .github/workflows/ci.yml
```

## Build and test

**Requirements:** JDK `17`, Gradle `8.11.1` (pinned in `gradle/wrapper/gradle-wrapper.properties`), Android SDK Platform `35`, NDK (side by side), and CMake `3.22.1`.

```bash
# Run shared KMP unit tests (20 tests)
gradle :shared:testDebugUnitTest --no-daemon

# Build Android debug APK (fetches and statically links libopus v1.5.2)
gradle :androidApp:assembleDebug --no-daemon
```

The debug APK is written to `androidApp/build/outputs/apk/debug/androidApp-debug.apk` (`arm64-v8a`, `armeabi-v7a`, and `x86_64`).

To install on a connected device or emulator:

```bash
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb shell am start -n com.synco/.MainActivity
```

## Current status

- **Android v1:** Built, verified running on `emulator-5554` with `Oboe + Opus` loaded, 20/20 shared unit tests passing.
- **iOS:** Shared KMP framework (`SyncoShared`) and SwiftUI wrapper (`iosApp/`) are scaffolded. Native `AVAudioEngine` playback and `.ipa` signing require macOS and Xcode.

## Roadmap

- Live 2-phone Bluetooth earbud latency tuning over Wi-Fi/hotspot
- Visual QR code display on host and camera scan on listener
- Optional Windows host sender (Rust/`cpal` WASAPI loopback)
- iOS `AVAudioEngine` playback backend

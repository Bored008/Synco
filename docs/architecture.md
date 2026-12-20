# Synco — Architecture & Implementation Plan

> Stream audio from **1 host phone** (or optional PC) to **N listener phones** (2, 5, 20+) over Wi-Fi / Hotspot / Wi-Fi Direct, where each phone plays to its own paired Bluetooth or wired earbuds in tight synchronization (~5–15 ms inter-device skew, ~40–80 ms end-to-end latency on LAN/Hotspot).

## 1. Design Decisions & Ownership

Each piece of state has **one owner**:

| State / Responsibility | Owner | Notes |
| :--- | :--- | :--- |
| Room membership, playback state, per-client delay trim | `HostAudioService` | Authoritative state pushed over TCP control (`49152`). |
| Monotonic host clock (`CLOCK_MONOTONIC`) | Host (`System.nanoTime()` / `clock_gettime`) | Single timeline for all `target_play_time_us` stamps. |
| Client-to-host clock offset & drift (`[offset_us, drift_ppm]`) | `KalmanClockSync` | 2D double-precision Kalman filter fed by 8-probe UDP bursts (`49153`). |
| Decoded PCM buffering between decode thread and audio callback | `SpscRingBuffer` (C++) | Lock-free single-producer/single-consumer ring buffer; zero allocations on audio thread. |
| Drift compensation (`±0.5%` clamped) | `DriftResampler` (C++) | Smoothly tracks small skew (`±1–15 ms`); hard re-anchor only for jumps `>20 ms`. |
| Bluetooth earbud delay trim (`-500..+500 ms`) | Per-listener `earbud_offset_ms` | Applied when computing `local_play_us` before playback scheduling. |
| Audio capture (host) | `AudioCaptureSource` | `AudioPlaybackCapture` (`USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`) + DRM silence detection. |
| Audio output (listener) | `OboePlayer` (C++) | AAudio-backed low-latency output via Google Oboe. |

## 2. Wire Protocol Specification (v1)

### A. Control Plane — TCP Port `49152`
- Socket options: `setTcpNoDelay(true)`, `setPerformancePreferences(0, 2, 0)`.
- Framing: 4-byte big-endian `uint32` length prefix + UTF-8 JSON payload.
- Messages:
  - `HELLO` / `WELCOME`: `{ roomId, hostName, sampleRate: 48000, channels: 2, frameMs: 20, opusBitrate: 128000, targetPlayDelayMs: 80 }`
  - `JOIN` / `LEAVE`: `{ clientId, deviceName, udpAudioPort, earbudOffsetMs }`
  - `ROOM_STATE`: `{ playing, globalGain, clients[] }`
  - `SET_CLIENT_DELAY`: `{ clientId, earbudOffsetMs }` (`-500..+500`)

### B. Clock Sync Plane — UDP Port `49153` (32-byte Fixed Binary, Big-Endian)
Every ~10 s (and immediately on join), listener sends an **8-probe back-to-back burst**:
```text
[0..3]   uint32  magic = 0x53594E43 ("SYNC")
[4..7]   uint32  seq
[8..15]  int64   t1_client_send_us
[16..23] int64   t2_host_recv_us
[24..31] int64   t3_host_send_us
```
On receipt at `t4_client_recv_us`:
- `maxErrorUs = ((t4 - t1) - (t3 - t2)) / 2.0` (keep only `> 0`)
- `offsetUs = ((t2 - t1) + (t3 - t4)) / 2.0`
- Select the **lowest-`maxErrorUs`** probe in the 8-probe burst and update `KalmanClockSync`.
- Playback starts only once the filter converges.

### C. Audio Plane — UDP Port `49154` (20-byte Header + Opus Payload, `<= 1500 B`)
```text
[0..1]   uint16  magic = 0x4155 ("AU")
[2]      uint8   version = 1
[3]      uint8   flags (bit 0: keyframe/reset, bit 1: silence)
[4..7]   uint32  seq
[8..15]  int64   target_play_time_us
[16..17] uint16  payload_len
[18..19] uint16  frame_duration_samples (e.g. 960 for 20 ms @ 48 kHz)
[20..]   bytes   Opus payload
```

Listener playback rule:
- `local_play_us = target_play_time_us - kalman_offset_us + earbud_offset_us`
- Small drift (`±1–15 ms`): clamped `±0.5%` adaptive resampler (`[0.995, 1.005]`).
- Large jump (`>20 ms`): fast-drop / re-anchor ring buffer.
- Missing packet: Opus PLC (`opus_decode(..., nullptr, 0, ...)`).

## 3. Android Platform Requirements

- Foreground service types (API 34+): `mediaPlayback`, `mediaProjection`, `microphone`.
- Runtime permissions: `POST_NOTIFICATIONS`, `RECORD_AUDIO`, `NEARBY_WIFI_DEVICES` (API 33+).
- Power & network locks: `PowerManager.WakeLock` + `WifiManager.WIFI_MODE_FULL_LOW_LATENCY` (API 29+).
- Audio safety: listen for `ACTION_AUDIO_BECOMING_NOISY` to pause/mute gracefully.
- Discovery: `NsdManager` (mDNS) + QR code fallback (`host_ip:port + room_pin`) for hotspots blocking multicast.

## 4. Module Layout (Kotlin Multiplatform)

```text
c:\Project\Audiorelay_new\
├── docs/architecture.md
├── shared/                              # KMP + Compose Multiplatform (Android + iOS)
│   ├── build.gradle.kts
│   └── src/
│       ├── commonMain/kotlin/com/synco/
│       │   ├── protocol/
│       │   │   ├── WireProtocol.kt      # Pure Kotlin big-endian pack/unpack
│       │   │   └── KalmanClockSync.kt   # 2D Kalman clock offset & drift filter
│       │   └── ui/
│       │       └── SyncoScreen.kt    # Shared Compose M3 UI
│       └── iosMain/kotlin/com/synco/
│           └── MainViewController.kt    # SwiftUI host bridge
├── androidApp/                          # Android app + C++ Oboe/AAudio engine
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/synco/
│       │   ├── MainActivity.kt
│       │   ├── SyncoApp.kt
│       │   ├── audio/NativeAudioBridge.kt
│       │   └── service/
│       │       ├── HostAudioService.kt
│       │       └── ListenerAudioService.kt
│       └── cpp/
│           ├── CMakeLists.txt
│           ├── wire_protocol.h
│           ├── ring_buffer.h
│           ├── resampler.h
│           ├── oboe_player.h / .cpp
│           └── jni_bridge.cpp
├── iosApp/                              # SwiftUI wrapper (requires macOS + Xcode to build .ipa)
│   └── iosApp/
│       ├── iOSApp.swift
│       └── ContentView.swift
├── gradle/libs.versions.toml
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
└── local.properties
```

## 5. Phased Roadmap

1. **Phase 0 — Tooling & Research (Done):** AudioRelay `0.26.1` internals mapped.
2. **Phase 1 — Android Scaffold + Native Core (Current):** Gradle + Compose M3 + FGS manifest + CMake/Oboe/SPSC/resampler + wire protocol + 2D Kalman sync.
3. **Phase 2 — 1-to-1 LAN Stream:** TCP control + UDP audio + `AudioPlaybackCapture` (`MEDIA`/`GAME`/`UNKNOWN`) with DRM silence detection + `libopus` encode/decode.
4. **Phase 3 — 1-to-N Fan-Out + Sync:** 8-probe burst UDP sync, convergence gate, adaptive resampler tuning, PLC, per-listener earbud offset slider.
5. **Phase 4 — Hotspot Reliability & Polish:** `NsdManager` + QR fallback, `WIFI_MODE_FULL_LOW_LATENCY`, `ACTION_AUDIO_BECOMING_NOISY`, auto-reconnect, M3 UI polish.
6. **Phase 5 — Optional v2:** Windows sender (Rust/`cpal` WASAPI loopback) + BLE Audio / Auracast hybrid mode.
